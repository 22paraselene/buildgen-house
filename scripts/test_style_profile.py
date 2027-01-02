"""Self-contained fixtures. No Minecraft installation or third-party assets."""

import contextlib
import gzip
import io
import json
import struct
import tempfile
import unittest
import zipfile
from pathlib import Path

import style_profile as tool
from structurize_nbt import blueprint, read_nbt


def string(value):
    data = value.encode()
    return struct.pack(">H", len(data)) + data


def compound(fields):
    return b"".join(bytes([kind]) + string(name) + raw for kind, name, raw in fields) + b"\0"


def strings(items):
    return compound((8, k, string(v)) for k, v in items.items())


def compounds(items):
    return struct.pack(">Bi", 10, len(items)) + b"".join(items)


def fixture(states, ids, dims=None, textures=(), version=1):
    palette = [compound([(8, "Name", string(n)), (10, "Properties", strings(p))])
               for n, p in states]
    tiles = []
    for xyz, mats in textures:
        fields = [(3, k, struct.pack(">i", v)) for k, v in zip("xyz", xyz)]
        tiles.append(compound(fields + [(10, "textureData", strings(mats))]))
    sizes = dims or (len(ids), 1, 1)
    body = [(2, "size_" + k, struct.pack(">h", v)) for k, v in zip("xyz", sizes)]
    packed = ids + [65535] * (len(ids) % 2)
    body.extend([
        (1, "version", bytes([version])),
        (9, "palette", compounds(palette)),
        (9, "tile_entities", compounds(tiles)),
        (11, "blocks", struct.pack(">i", len(packed) // 2) + struct.pack(f">{len(packed)}H", *packed)),
    ])
    return gzip.compress(b"\x0a\0\0" + compound(body), mtime=0)


AIR = ("minecraft:air", {})
LOG = ("minecraft:oak_log", {"axis": "y"})
LAMP = ("minecraft:lantern", {"hanging": "true"})
STRAIGHT = {"shape": "straight", "half": "bottom", "facing": "east"}


class ProfileTest(unittest.TestCase):
    def test_odd_volume_and_padding(self):
        raw = fixture([AIR, LOG], [1, 0, 1])
        self.assertEqual(list(blueprint(raw)[1]), [1, 0, 1])
        self.assertEqual(tool.analyze(raw)["stats"]["blocks"], {"minecraft:oak_log": 2})

    def test_invalid_inputs(self):
        for raw in (fixture([AIR], [1]), fixture([AIR], [0], (4, 1, 1)),
                    fixture([AIR], [0], version=2), gzip.compress(b"\x0a\0\0\0trailing")):
            with self.subTest(raw=raw), self.assertRaises(ValueError):
                blueprint(raw)

    def test_java_text(self):
        raw = b"\x0a\0\0\x08\0\x01x\0\x08\xc0\x80\xed\xa0\xbd\xed\xb8\x80\0"
        self.assertEqual(read_nbt(gzip.compress(raw))["x"], "\0😀")

    def test_ridge_uses_different_slots_and_missing_is_explicit(self):
        slope = (tool.DO + "shingle_flat", STRAIGHT)
        raw = fixture([slope, (tool.RIDGE, {})], [0, 1, 0], textures=[
            ((0, 0, 0), {tool.CLAY: "tile", tool.OAK: "wood"}),
            ((1, 0, 0), {tool.OAK: "tile", tool.DARK: "wood"}),
        ])
        row = tool.analyze(raw)
        self.assertEqual(row["stats"]["tilePair"], {"tile + wood": 2, "? + ?": 1})
        self.assertEqual(row["missingTileTextures"], 1)

    def test_pitch_needs_adjacent_matching_states(self):
        upper = tool.DO + "shingle_flat"
        states = [(tool.DO + "shingle_flat_lower", STRAIGHT), (upper, STRAIGHT),
                  (upper, dict(STRAIGHT, facing="west")), ("another:shingle", STRAIGHT)]
        stats = tool.analyze(fixture(states, [0, 1, 0, 2, 3]))["stats"]
        self.assertEqual(stats["pitchPair"], {"1:2": 1})
        self.assertNotIn("another:shingle", stats["tileShape"])
        raw = fixture([(tool.DO + "shingle", STRAIGHT), AIR], [0, 1, 1, 0], (2, 2, 1))
        self.assertEqual(tool.analyze(raw)["stats"]["pitchPair"], {"1:1": 1})

    def test_column_overlap_and_lamp_height(self):
        states = [AIR, LOG, LAMP, ("minecraft:oak_log", {"axis": "z"})]
        raw = fixture(states, [1, 2, 3, 2, 1, 0, 1] + [1, 0, 2, 0, 1, 0, 1]
                      + [1, 0, 0, 0, 1, 0, 0], (7, 3, 1))
        stats = tool.analyze(raw)["stats"]
        self.assertEqual(stats["bay"], {4: 1})
        self.assertEqual(stats["lampSpacing"], {2: 1})
        self.assertEqual(stats["beam"], {"minecraft:oak_log": 1})

    def test_do_details_and_storey_hints(self):
        states = [AIR, (tool.DO + "blockpaperwall", {}), (tool.DO + "post", {}),
                  ("minecraft:oak_door", {"half": "lower"}),
                  ("minecraft:oak_door", {"half": "upper"}),
                  ("minecraft:white_bed", {"part": "foot"})]
        raw = fixture(states, [3, 4, 1, 2, 0, 5], (1, 6, 1), textures=[
            ((0, 2, 0), {tool.OAK: "frame", tool.DARK: "paper"}),
            ((0, 3, 0), {tool.OAK: "wood"}),
        ])
        stats = tool.analyze(raw)["stats"]
        self.assertEqual(stats["windowPair"], {"frame + paper": 1})
        self.assertEqual(stats["postMaterial"], {"wood": 1})
        self.assertEqual(stats["floorGap"], {5: 1})

    def test_bad_chart_leaves_no_partial_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, out = Path(tmp) / "pack.zip", Path(tmp) / "result"
            with zipfile.ZipFile(source, "w") as archive:
                archive.writestr("v/pack.json", "{}")
                archive.writestr("v/a.blueprint", fixture([LOG], [0]))
                archive.writestr("v/b.blueprint", b"invalid")
            err = io.StringIO()
            with contextlib.redirect_stderr(err), self.assertRaises(SystemExit):
                tool.main([str(source), "--style", "v", "--out", str(out)])
            self.assertIn("b.blueprint", err.getvalue())
            self.assertFalse(out.exists())

    def test_levels_auxiliary_duplicates_and_coverage(self):
        with io.BytesIO() as data, zipfile.ZipFile(data, "w") as archive:
            archive.writestr("a/村/pack.json", "{}")
            archive.writestr("b/村庄/pack.json", "{}")
            archive.writestr("b/村庄/other.blueprint", b"ignored")
            for name, size in [("A1", 1), ("A2", 3), ("B2", 2), ("C", 3),
                               ("decorations/shop", 4), ("infrastructure/path", 5)]:
                archive.writestr(f"a/村/{name}.blueprint", fixture([LOG], [0] * size))
            result = tool.profile(archive, "村")
        self.assertEqual((result["count"], result["samples"]), (6, 2))
        self.assertEqual(result["totals"]["blocks"]["minecraft:oak_log"], 5)
        self.assertEqual(result["coverage"]["blocks"]["minecraft:oak_log"], 2)
        self.assertEqual([r["excluded"] for r in result["blueprints"]],
                         ["lowerLevel", None, None, "duplicate", "auxiliary", "auxiliary"])

    def test_ambiguous_or_absent_style(self):
        with io.BytesIO() as data, zipfile.ZipFile(data, "w") as archive:
            for root in ["x", "y"]:
                archive.writestr(root + "/v/pack.json", "{}")
            for style in ["v", "missing"]:
                with self.assertRaises(ValueError):
                    tool.profile(archive, style)

    def test_cli_keeps_input_and_existing_output(self):
        with tempfile.TemporaryDirectory() as tmp:
            source, out = Path(tmp) / "pack.jar", Path(tmp) / "report"
            with zipfile.ZipFile(source, "w") as archive:
                archive.writestr("v/pack.json", "{}")
                archive.writestr("v/home.blueprint", fixture([LOG], [0]))
            initial = source.read_bytes()
            args = [str(source), "--style", "v", "--out", str(out)]
            with contextlib.redirect_stdout(io.StringIO()):
                tool.main(args)
            saved = (out / "profile.json").read_bytes()
            self.assertEqual(json.loads(saved)["samples"], 1)
            with contextlib.redirect_stderr(io.StringIO()), self.assertRaises(SystemExit):
                tool.main(args)
            self.assertEqual(saved, (out / "profile.json").read_bytes())
            self.assertEqual(source.read_bytes(), initial)
            self.assertEqual(sorted(p.name for p in out.iterdir()), ["profile.json", "summary.txt"])


if __name__ == "__main__":
    unittest.main()
