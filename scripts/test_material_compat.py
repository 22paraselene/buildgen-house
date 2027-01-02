"""Offline fixtures only. Run with python -B -m unittest discover -s scripts -p test_material_compat.py."""
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from zipfile import ZipFile

import material_compat as scan


class MaterialCompatTest(unittest.TestCase):
    def setUp(self):
        tmp = TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.mods = self.root / "mods"
        self.mods.mkdir()
        self.config = self.root / "config"
        self.put("colors.json", {"families": {"wood": ["oak", "dark_oak"], "dye": ["blue", "light_blue"]}})
        self.put("state_mappings.json", {"mappings": {}})
        self.put("styles/plains/pack.json", {"wood": ["oak"]})
        self.put("styles/plains/material.json", {"slots": {}})
        self.set_slots({
            "WARDROBE": {"scope": "component", "tiers": [
                {"tags": ["mcwfurnitures:wardrobe"]},
                {"tags": ["farmersdelight:cabinets/wooden"]},
                {"ids": ["minecraft:barrel"]},
            ]},
            "COUNTER": {"tiers": [{"tags": ["mcwfurnitures:oak_cupboard_counter"]}]},
        })

    def put(self, name, data):
        p = self.config / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(data), encoding="utf-8")

    def set_slots(self, slots):
        self.put("materials/common.json", {
            "families": {"stone": {"variants": ["stone", "stone_bricks"]}},
            "slots": slots, "styleColorSlots": ["CHAIR"],
        })

    def jar(self, name, entries):
        path = self.mods / (name + ".jar")
        with ZipFile(path, "w") as z:
            for key, value in entries.items():
                z.writestr(key, value if isinstance(value, bytes) else json.dumps(value))
        return path

    def run_scan(self, *jars, **options):
        cat = scan.Catalog()
        for file in jars:
            cat.read(file)
        return scan.audit(cat, self.config, "plains", **options)

    def test_two_real_world_aliases_do_not_mutate_the_config(self):
        path = self.jar("mcw", {
            "assets/mcwfurnitures/blockstates/oak_wardrobe.json": {},
            "assets/mcwfurnitures/blockstates/oak_cupboard_counter.json": {},
            "data/mcwfurnitures/tags/block/wadrobe.json": {"values": ["mcwfurnitures:oak_wardrobe"]},
            "data/mcwfurnitures/tags/block/cupboard_counter.json": {
                "values": ["mcwfurnitures:oak_cupboard_counter"]},
        })
        source = self.config / "materials/common.json"
        original = source.read_bytes()
        result = self.run_scan(path)
        issues = {i["slot"]: i for i in result["issues"]}
        self.assertEqual(issues["COUNTER"]["alternatives"], ["mcwfurnitures:cupboard_counter"])
        self.assertEqual(issues["WARDROBE"]["alternatives"], ["mcwfurnitures:wadrobe"])
        draft = issues["WARDROBE"]["reviewDraft"]
        self.assertEqual(draft["scope"], "component")
        self.assertEqual(draft["tiers"][-1], {"ids": ["minecraft:barrel"]})
        self.assertEqual(source.read_bytes(), original)
        self.assertEqual(result["slots"]["WARDROBE"]["winner"], 3)
        self.set_slots({"WARDROBE": draft})
        self.assertEqual(self.run_scan(path)["slots"]["WARDROBE"]["winner"], 1)
        self.assertEqual(self.run_scan()["slots"]["WARDROBE"]["winner"], 3)

    def test_multi_tier_nested_tags_and_empty_installation(self):
        plain = self.run_scan()
        self.assertEqual(plain["issues"], [])
        self.assertEqual(plain["slots"]["WARDROBE"]["winner"], 3)
        self.assertIsNone(plain["slots"]["COUNTER"]["winner"])
        kitchen = self.jar("kitchen", {
            "assets/farmersdelight/blockstates/oak_cabinet.json": {},
            "data/farmersdelight/tags/block/cabinets/wooden.json": {"values": [
                "#base:cabinets", {"id": "#base:optional", "required": False}]},
            "data/base/tags/blocks/cabinets.json": {"values": ["farmersdelight:oak_cabinet"]},
        })
        furniture = self.jar("mcw", {
            "assets/mcwfurnitures/blockstates/oak_wardrobe.json": {},
            "data/mcwfurnitures/tags/block/wardrobe.json": {"values": ["mcwfurnitures:oak_wardrobe"]},
        })
        self.assertEqual(self.run_scan(kitchen)["slots"]["WARDROBE"]["winner"], 2)
        both = self.run_scan(furniture, kitchen)
        self.assertEqual(both["slots"]["WARDROBE"]["winner"], 1)
        self.assertEqual(both["external"], {})
        self.assertEqual(self.run_scan(furniture, kitchen, wood="dark_oak")["slots"]["WARDROBE"]["winner"], 3)

    def test_wood_dye_role_and_template(self):
        self.set_slots({
            "CHAIR": {"tiers": [{"tags": ["a:chairs"]}, {"templates": ["minecraft:{wood}_stairs"]}]},
            "BED": {"tiers": [{"templates": ["minecraft:{color}_bed"]}]},
        })
        ids = ["oak_chair", "dark_oak_chair", "blue_chair", "light_blue_chair"]
        path = self.jar("a", {
            **{f"assets/a/blockstates/{name}.json": {} for name in ids},
            "data/a/tags/block/chairs.json": {"values": ["a:"+name for name in ids]},
        })
        plans = self.run_scan(path, dye="light_blue")["slots"]
        self.assertEqual(plans["CHAIR"]["pools"], [
            ["a:light_blue_chair", "a:oak_chair"], ["minecraft:oak_stairs"]])
        self.assertEqual(plans["BED"]["pools"], [["minecraft:light_blue_bed"]])
        self.assertIsNone(scan.token("cloak", ["oak"]))

    def test_state_evidence_and_matching_precedence(self):
        self.put("state_mappings.json", {"mappings": {
            "a:*": {"facing": "south"}, "a:*_chair": {},
            "a:oak_chair": {"facing": "up", "part": {"var": "$half", "map": {"bottom": "leg"}}},
        }})
        path = self.jar("a", {
            "assets/a/blockstates/oak_chair.json": {
                "variants": {"facing=north": [{"model": "a:block/oak_chair"}]},
                "multipart": [{"when": {"OR": [{"part": "leg|back"}, {"part": "seat"}]}, "apply": {}}],
            },
            "assets/a/models/block/oak_chair.json": {"parent": "a:block/base"},
            "assets/a/lang/zh_cn.json": {"block.a.oak_chair": "椅子"},
            "assets/a/blockstates/stone_bricks_chair.json": {},
        })
        report = self.run_scan(path)
        chair = report["blocks"]["a:oak_chair"]
        self.assertEqual(chair["models"], ["a:block/oak_chair"])
        self.assertEqual(report["models"]["a:block/oak_chair"]["parent"], "a:block/base")
        self.assertEqual(chair["labels"]["zh_cn"], "椅子")
        self.assertEqual(chair["review"], ["facing 未见取值 up"])
        self.assertEqual(report["blocks"]["a:stone_bricks_chair"]["mapping"], "a:*")
        self.assertEqual(report["blocks"]["a:stone_bricks_chair"]["stone"], "stone_bricks")

    def test_cycle_replace_and_invalid_resource(self):
        jar = self.jar("a", {
            "data/a/tags/block/x.json": {"values": ["#a:y"]},
            "data/a/tags/block/y.json": {"values": ["#a:x"]},
            "data/a/tags/block/z.json": {"values": ["minecraft:stone"]},
            "assets/a/blockstates/bad.json": b"{",
            "../unsafe": b"never extract",
        })
        override = self.jar("b", {
            "data/a/tags/block/z.json": {"replace": True, "values": ["minecraft:barrel"]},
        })
        result = self.run_scan(jar, override)
        self.assertEqual(result["tags"]["a:z"], ["minecraft:barrel"])
        self.assertTrue(any("循环" in msg for msg in result["warnings"]))
        self.assertTrue(any("bad.json" in msg for msg in result["warnings"]))
        self.assertFalse((self.root / "unsafe").exists())

    def test_same_tier_mixes_sources_and_deduplicates(self):
        self.set_slots({"TABLE": {"scope": "component", "tiers": [
            {"ids": ["a:oak_table", "minecraft:barrel"], "tags": ["a:tables"]},
            {"ids": ["minecraft:scaffolding"]},
        ]}})
        jar = self.jar("a", {
            "assets/a/blockstates/oak_table.json": {},
            "data/a/tags/block/tables.json": {"values": ["a:oak_table"]},
        })
        report = self.run_scan(jar)
        self.assertEqual(report["slots"]["TABLE"]["pools"][0], ["a:oak_table", "minecraft:barrel"])
        self.assertTrue(any("重复" in msg for msg in report["warnings"]))

    def test_roof_family_is_review_only_and_role_wins(self):
        self.put("styles/plains/material.json", {
            "materialRoles": {"roof": "dark_oak"},
            "slots": {"ROOF_SLOPE": {"tiers": [{"templates": ["minecraft:{wood}_stairs"]}]}},
        })
        jar = self.jar("a", {"assets/a/blockstates/oak_roof.json": {}})
        report = self.run_scan(jar, wood="oak")
        self.assertEqual(report["slots"]["ROOF_SLOPE"]["pools"], [["minecraft:dark_oak_stairs"]])
        self.assertNotIn("candidate", report["suggestions"][0])

    def test_cli_candidates_strict_and_no_overwrite(self):
        self.set_slots({"TABLE": {"tiers": [{"tags": ["a:tables"]}, {"ids": ["minecraft:scaffolding"]}]}})
        self.jar("a", {"assets/a/blockstates/oak_table.json": {}})
        out = self.root / "out"
        args = [str(self.mods), "--config", str(self.config), "--out", str(out), "--strict"]
        with redirect_stdout(StringIO()), redirect_stderr(StringIO()):
            self.assertEqual(scan.main(args), 1)
            self.assertEqual(scan.read_json(out / "suggestions.json")[0]["candidate"], {"ids": ["a:oak_table"]})
            with self.assertRaises(SystemExit):
                scan.main(args)


if __name__ == "__main__":
    unittest.main()
