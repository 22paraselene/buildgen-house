"""Read-only BuildGen material preflight. Python 3.11+, no Java or mod execution."""
from __future__ import annotations

import argparse
from collections import defaultdict
from copy import deepcopy
from difflib import get_close_matches
import html
import json
from pathlib import Path
import re
import tomllib
from zipfile import BadZipFile, ZipFile

CONFIG = Path(__file__).resolve().parents[1] / "mod/src/main/resources/buildgen/configs"
RESOURCE = re.compile(
    r"(?P<base>assets|data)/(?P<ns>[a-z0-9_.-]+)/"
    r"(?P<kind>blockstates|models/block|lang|tags/blocks?)/(?P<path>[a-z0-9_./-]+)\.json"
)
METADATA = {"META-INF/neoforge.mods.toml", "META-INF/mods.toml", "fabric.mod.json"}
MAX_ENTRY = 8 << 20
MAX_TOTAL = 256 << 20


def qualify(value):
    return value if ":" in value else "minecraft:" + value


def namespace(value):
    return value.partition(":")[0]


def selectors(state):
    """Only what the model selects on. Missing properties may still exist at runtime."""
    props, models = defaultdict(set), set()

    def condition(key, value):
        if key in {"OR", "AND"}:
            for group in value:
                for k, v in group.items():
                    condition(k, v)
        elif isinstance(value, (str, int)):
            props[key].update(str(value).lower().lstrip("!").split("|"))

    def add_model(obj):
        for variant in obj if isinstance(obj, list) else [obj]:
            if isinstance(variant.get("model"), str):
                models.add(qualify(variant["model"]))

    for key, variant in state.get("variants", {}).items():
        for pair in key.split(","):
            if "=" in pair:
                condition(*pair.split("=", 1))
        add_model(variant)
    for part in state.get("multipart", []):
        for k, v in part.get("when", {}).items():
            condition(k, v)
        add_model(part["apply"])
    return {k: sorted(v) for k, v in sorted(props.items())}, sorted(models)


class Catalog:
    def __init__(self):
        self.blocks, self.models, self.labels = {}, {}, {}
        self.tags = defaultdict(list)
        self.mods, self.problems = [], set()
        self.external = defaultdict(set)
        self.sources = set()
        self.remaining = MAX_TOTAL

    def read(self, path):
        """Use only named JSON resources and loader metadata. Never unpack an archive."""
        with ZipFile(path) as jar:
            if len(jar.infolist()) > 200_000:
                raise ValueError(f"{path.name}: too many entries")
            for entry in sorted(jar.infolist(), key=lambda e: e.filename):
                name = entry.filename
                m = RESOURCE.fullmatch(name)
                if not m and name not in METADATA:
                    continue
                if m and m["kind"] == "lang" and m["path"] not in {"en_us", "zh_cn"}:
                    continue
                limit = min(MAX_ENTRY, self.remaining)
                if entry.file_size > limit:
                    raise ValueError(f"{path.name}: resource budget exceeded at {name}")
                with jar.open(entry) as stream:
                    raw_bytes = stream.read(limit + 1)
                if len(raw_bytes) > limit:
                    raise ValueError(f"{path.name}: resource budget exceeded at {name}")
                self.remaining -= len(raw_bytes)
                try:
                    raw = raw_bytes.decode("utf-8-sig")
                    doc = tomllib.loads(raw) if name.endswith(".toml") else json.loads(raw)
                    if not m:
                        for mod in doc.get("mods", [doc]):
                            key = mod.get("modId", mod.get("id"))
                            if isinstance(key, str) and key:
                                self.mods.append(dict(file=path.name, id=key, version=mod.get("version")))
                                self.sources.add(key)
                    else:
                        self.add(m, doc, path.name)
                except (KeyError, ValueError, TypeError, AttributeError, RecursionError) as exc:
                    self.problems.add(f"{path.name} / {name}: {type(exc).__name__}")

    def add(self, match, doc, source):
        ns, kind, name = match["ns"], match["kind"], match["path"]
        key = ns + ":" + name
        if kind.startswith("tags/") and match["base"] == "data":
            values = []
            for entry in doc["values"]:
                item = entry if isinstance(entry, str) else entry["id"]
                if not isinstance(item, str):
                    raise ValueError("Invalid tag member")
                required = isinstance(entry, str) or entry.get("required", True)
                values.append((item, required))
            self.tags[key].append((source, doc.get("replace", False), values))
        elif match["base"] == "assets":
            if kind == "lang":
                for k, v in doc.items():
                    if k.startswith("block.") and isinstance(v, str):
                        self.labels[k, name] = v
            elif kind == "models/block":
                self.models[ns + ":block/" + name] = {
                    "parent": doc.get("parent"), "loader": doc.get("loader"),
                    "elements": len(doc.get("elements", [])),
                }
            elif kind == "blockstates":
                props, models = selectors(doc)
                if key in self.blocks:
                    self.problems.add(f"重复方块资源 {key}: {self.blocks[key]['file']}, {source}")
                self.blocks[key] = dict(file=source, properties=props, models=models)
                self.sources.add(ns)

    def expand(self):
        """Resolve nested references, including contributions from a different namespace."""
        cache = {}

        def visit(key, chain):
            if key in cache:
                return cache[key]
            if key in chain or len(chain) >= 64:
                self.problems.add("标签循环或过深: " + " -> ".join((*chain, key)))
                return set()
            entries = self.tags.get(key, [])
            if len(entries) > 1 and any(replace for _, replace, _ in entries):
                self.problems.add(f"标签 {key} 有 replace，实际加载顺序待确认")
            ids = set()
            for _, replace, values in entries:
                if replace:
                    ids.clear()
                    self.external.pop(key, None)
                for value, required in values:
                    ref = qualify(value.removeprefix("#"))
                    if value.startswith("#"):
                        if required and ref not in self.tags:
                            self.external[key].add("#" + ref)
                        ids.update(visit(ref, (*chain, key)))
                        if ref in self.external:
                            self.external[key].update(self.external[ref])
                    else:
                        if required and not self.available(ref):
                            self.external[key].add(ref)
                        ids.add(ref)
            cache[key] = ids
            return ids

        return {tag: sorted(visit(tag, ())) for tag in sorted(self.tags)}

    def available(self, block):
        return block.startswith("minecraft:") or block in self.blocks


def read_json(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def token(path, words, prefix=False):
    # Longest first so dark_oak does not become oak, or light_blue become blue.
    for word in sorted(words, key=len, reverse=True):
        matches = path.startswith(word + "_") if prefix else f"_{word}_" in f"_{path}_"
        if matches:
            return word
    return None


def mapping_key(block, mappings):
    if block in mappings:
        return block
    for key in mappings:
        start, star, end = key.partition("*")
        if star and len(start) + len(end) <= len(block) and block.startswith(start) and block.endswith(end):
            return key
    return None


def state_review(props, mapping):
    notes = []
    for key, rule in mapping.items():
        values = set(rule["map"].values()) if isinstance(rule, dict) else {rule}
        if key not in props:
            notes.append(f"{key} 未在模型条件中出现")
        else:
            diff = [v for v in values if not v.startswith("$") and v not in props[key]]
            if diff:
                notes.append(f"{key} 未见取值 {','.join(sorted(diff))}")
    return notes


# Hints for review, never an automatic declaration of block functionality.
HINTS = {
    "WALL_CUPBOARD": ("wall_cupboard", "wall_cabinet"),
    "COUNTER": ("counter", "cabinet"), "WARDROBE": ("wardrobe",),
    "TABLE_LAMP": ("table_lamp",), "DESK": ("desk",), "TABLE": ("table",),
    "TALL_STOOL": ("tall_stool",), "STOOL": ("stool",), "CHAIR": ("chair",),
    "DRAWER": ("drawer",), "BOOKSHELF": ("bookshelf",), "BENCH": ("bench",),
    "SOFA": ("sofa", "couch"), "CURTAIN": ("curtain",), "STOVE": ("stove",),
    "ROOF_SHALLOW_LOWER": ("upper_lower_roof",), "ROOF_SHALLOW_UPPER": ("lower_roof",),
    "ROOF_STEEP_UPPER": ("upper_steep_roof",), "ROOF_STEEP_LOWER": ("steep_roof",),
    "ROOF_ATTIC": ("attic_roof",), "ROOF_TOP": ("top_roof", "ridge"),
    "ROOF_SLOPE": ("roof", "shingle"),
}


def hint(path):
    for slot, suffixes in HINTS.items():
        if any(path == s or path.endswith("_" + s) for s in suffixes):
            return slot
    return None


def candidate_edit(rule, tier, kind, candidate):
    """A separate slot draft, preserving scope, lower tiers and existing version aliases."""
    draft = deepcopy(rule)
    items = draft["tiers"][tier - 1].setdefault(kind, [])
    if candidate not in items:
        items.append(candidate)
    return draft


def missing_reference(slot, rank, kind, key, rule, tags, catalog, reverse):
    is_tag = kind == "tags"
    ns = namespace(key)
    issue = dict(slot=slot, tier=rank, kind=kind, ref=key)
    if is_tag and key in catalog.blocks:
        issue.update(reason="配置把方块 ID 用作标签", alternatives=[
            t for t in reverse[key] if namespace(t) == ns])
    else:
        candidates = tags if is_tag else catalog.blocks
        near = get_close_matches(key.split(":", 1)[1],
                                 [t.split(":", 1)[1] for t in candidates
                                  if namespace(t) == ns], n=3, cutoff=0.75)
        issue.update(reason="未发现标签" if is_tag else "未发现方块资源",
                     alternatives=[ns + ":" + x for x in near])
    if is_tag and len(issue["alternatives"]) == 1 and tags[issue["alternatives"][0]]:
        alternative = issue["alternatives"][0]
        issue["reviewDraft"] = candidate_edit(rule, rank, kind, alternative)
    return issue


def audit(catalog, config, style, wood=None, dye=None):
    common = read_json(config / "materials/common.json")
    style_dir = config / "styles" / style
    material = read_json(style_dir / "material.json")
    pack = read_json(style_dir / "pack.json")
    mappings = read_json(config / "state_mappings.json")["mappings"]
    colors = read_json(config / "colors.json")["families"]
    stones = common["families"]["stone"]["variants"]
    roles = material.get("materialRoles", {})
    wood = wood or roles.get("default") or (pack.get("wood") or ["oak"])[0]
    dye = dye or (pack.get("colors") or colors["dye"])[0]
    if wood not in colors["wood"] or dye not in colors["dye"]:
        raise ValueError("Unknown vanilla wood / dye")
    tags = catalog.expand()
    rules = common["slots"] | material["slots"]
    for slot in sorted(common.get("slotRoles", {}).keys() - rules.keys()):
        catalog.problems.add(f"slotRoles 引用未定义槽 {slot}")
    reverse = defaultdict(list)
    for tag, ids in tags.items():
        for block in ids:
            reverse[block].append(tag)

    slots, issues = {}, []
    used = defaultdict(set)
    absent = set()
    for slot, rule in sorted(rules.items()):
        if "family" in rule:
            continue  # Family shape synthesis belongs to the Java resolver.
        pinned = "id" in rule
        tiers = [{"ids": [rule["id"]]}] if pinned else rule["tiers"]
        role = common.get("slotRoles", {}).get(slot) if slot not in material["slots"] else None
        if slot.startswith("ROOF_"):
            role = "roof"
        slot_wood = roles.get(role, wood)
        pools = []
        seen = {}
        for rank, tier in enumerate(tiers, 1):
            pool = set()
            refs = [(k, item) for k in ("ids", "templates", "tags") for item in tier.get(k, [])]
            for kind, item in refs:
                key = qualify(item.replace("{wood}", slot_wood).replace("{color}", dye))
                is_tag = kind == "tags"
                found = key in tags if is_tag else catalog.available(key)
                if not found:
                    ns = namespace(key)
                    if ns != "minecraft" and ns not in catalog.sources:
                        absent.add(ns)
                        continue
                    issues.append(missing_reference(slot, rank, kind, key, rule, tags, catalog, reverse))
                    continue
                if is_tag and not tags[key]:
                    catalog.problems.add(f"{slot} 引用空标签 {key}")
                if is_tag and key in catalog.external:
                    catalog.problems.add(f"{slot} 使用的标签 {key} 含未解析的外部引用")
                for block in tags[key] if is_tag else [key]:
                    if not catalog.available(block):
                        continue
                    used[block].add(slot)
                    path = block.split(":", 1)[1]
                    if not pinned and token(path, colors["wood"]) not in {None, slot_wood}:
                        continue
                    if not pinned and slot in common.get("styleColorSlots", []):
                        if token(path, colors["dye"], prefix=True) not in {None, dye}:
                            continue
                    if block in seen:
                        catalog.problems.add(f"{slot} 重复候选 {block}: {seen[block]} / {rank}:{key}")
                    seen[block] = f"{rank}:{key}"
                    pool.add(block)
            pools.append(sorted(pool))
        winner = next((i for i, pool in enumerate(pools, 1) if pool), None)
        slots[slot] = dict(scope=rule.get("scope", "house"), wood=slot_wood, pools=pools,
                           winner=winner, pinned=pinned)

    inventory, suggestions = describe(catalog, colors, stones, mappings, reverse, slots, used)
    return dict(style=style, wood=wood, dye=dye, mods=catalog.mods, absent=sorted(absent),
                issues=issues, warnings=sorted(catalog.problems), slots=slots, blocks=inventory,
                models=dict(sorted(catalog.models.items())), tags=tags, suggestions=suggestions,
                external={k: sorted(v) for k, v in sorted(catalog.external.items())})


def describe(catalog, colors, stones, mappings, reverse, slots, used):
    suggestions = []
    inventory = {}
    for block, info in sorted(catalog.blocks.items()):
        ns, path = block.split(":", 1)
        translation = "block." + ns + "." + path.replace("/", ".")
        rule = mapping_key(block, mappings)
        props = info["properties"]
        review = state_review(props, mappings[rule]) if rule else []
        if not rule and "facing" in props and used[block]:
            review.append("检测到朝向，需核对宿主如何设置")
        category = hint(path)
        if (category in slots and not used[block] and ns != "minecraft"
                and not slots[category]["pinned"] and "/" not in path):
            # Propose one ID at a time, never replace a complete tier or its fallback.
            proposal = dict(slot=category, id=block, tags=reverse[block], mapping=rule)
            if category.startswith("ROOF_"):
                proposal["check"] = "屋面系列、坡度和方块实体需一起核对"
            else:
                proposal["candidate"] = {"ids": [block]}
            suggestions.append(proposal)
        inventory[block] = dict(
            **info, tags=reverse[block], slots=sorted(used[block]), mapping=rule, review=review,
            wood=token(path, colors["wood"]), stone=token(path, stones),
            dye=token(path, colors["dye"], prefix=True),
            labels={lang: catalog.labels[translation, lang] for lang in ("en_us", "zh_cn")
                    if (translation, lang) in catalog.labels})
    return inventory, suggestions


def md(value):
    # Resource names are untrusted, even in a report viewed in a Markdown editor.
    escaped = html.escape(" ".join(str(value).split()))
    return re.sub(r"([\\`|*\[\]#!])", r"\\\1", escaped)


def report(data):
    lines = ["# BuildGen 建材兼容预检", "",
             f"风格 {md(data['style'])} · 默认木种 {md(data['wood'])} · 染色样本 {md(data['dye'])}",
             f"共发现 {len(data['blocks'])} 份方块状态、{len(data['tags'])} 个方块标签。"
             f"配置引用待查 {len(data['issues'])} 条，新增候选 {len(data['suggestions'])} 项。", "",
             "静态资源估算。假设原版字面 ID 可用，按文件顺序合并标签。"
             "不含材料族合成、建筑覆盖、种子抽样和瓦件系列联动。模型条件不等于注册表属性。", "",
             "## 配置引用待查", ""]
    for i in data["issues"]:
        alternatives = "、".join(map(md, i["alternatives"])) or "需要手动核对"
        lines.append(f"- {md(i['slot'])} 第 {i['tier']} 层 · {i['reason']} "
                     f"{md(i['ref'])}。相关资源：{alternatives}")
    if not data["issues"]:
        lines.append("扫描范围内未发现悬空引用。")
    lines += ["", "输入：" + ("、".join(map(md, data.get("files", []))) or "无额外 JAR"),
              "未提供的命名空间：" + ("、".join(map(md, data["absent"])) or "无"),
              "", "## 分层候选", "", "仅列分层槽。每层显示通过筛选的数量，首个非空层优先。"
              "空槽可能是可选装饰。", "",
              "| 槽 | 作用域 | 各层数量 | 首选层 | 首选候选（最多四项） |",
              "| --- | --- | --- | --- | --- |"]
    for slot, plan in data["slots"].items():
        if plan["pinned"]:
            continue
        pools, winner = plan["pools"], plan["winner"]
        preview = "、".join(map(md, pools[winner-1][:4])) if winner else "无候选"
        sizes = " → ".join(str(len(p)) for p in pools)
        lines.append(f"| {md(slot)} | {md(plan['scope'])} | {sizes} | {winner or '—'} | {preview} |")
    lines += ["", "## 状态与数据质量", ""]
    by_rule = defaultdict(list)
    for block, entry in data["blocks"].items():
        for note in entry["review"]:
            by_rule[entry["mapping"] or "无映射", note].append(block)
    for (key, note), ids in sorted(by_rule.items()):
        lines.append(f"- {md(key)} · {md(note)}，共 {len(ids)} 种，例如 {md(ids[0])}")
    lines.extend("- " + md(w) for w in data["warnings"][:50])
    lines += ["", f"另有 {len(data['external'])} 个标签包含未提供的外部引用，详见 audit.json 的 external。",
              "", "## 新增候选待人工复核", "",
              "按名称归类，不代表尺寸、朝向、交互或连接已经兼容。候选片段见 suggestions.json。", ""]
    grouped = defaultdict(list)
    for row in data["suggestions"]:
        grouped[row["slot"]].append(row["id"])
    for slot, ids in sorted(grouped.items()):
        lines.append(f"- {md(slot)} · {len(ids)} 种，例如 {md(ids[0])}")
    return "\n".join(lines) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("inputs", nargs="+", type=Path, help="JAR file or non-recursive mods directory")
    parser.add_argument("--config", type=Path, default=CONFIG)
    parser.add_argument("--style", default="plains")
    parser.add_argument("--wood", help="Sample default for unbound wood roles")
    parser.add_argument("--dye", help="Sample vanilla dye, e.g. light_blue")
    parser.add_argument("--out", type=Path, required=True, help="New or empty output directory")
    parser.add_argument("--strict", action="store_true", help="Exit 1 for unresolved references or warnings")
    args = parser.parse_args(argv)
    if not re.fullmatch("[a-z0-9_-]+", args.style):
        parser.error("Invalid style")
    try:
        files = set()
        for source in args.inputs:
            if source.is_dir():
                files.update(f.resolve() for f in source.iterdir() if f.is_file() and f.suffix.lower() == ".jar")
            elif source.is_file() and source.suffix.lower() == ".jar":
                files.add(source.resolve())
            else:
                parser.error(f"Not a JAR or directory: {source}")
        if args.out.exists() and (not args.out.is_dir() or any(args.out.iterdir())):
            parser.error("Use a new or empty output directory")
        catalog = Catalog()
        for path in sorted(files, key=lambda f: (f.name, str(f))):
            catalog.read(path)
        data = audit(catalog, args.config, args.style, args.wood, args.dye)
        data["files"] = sorted(f.name for f in files)
        summary = report(data)
        suggestions = data.pop("suggestions")
        outputs = {
            "report.md": summary,
            "audit.json": json.dumps(data, ensure_ascii=False, indent=2),
            "suggestions.json": json.dumps(suggestions, ensure_ascii=False, indent=2),
        }
        args.out.mkdir(parents=True, exist_ok=True)
        for name, body in outputs.items():
            with (args.out / name).open("x", encoding="utf-8", newline="\n") as out:
                out.write(body)
        print(f"JARs={len(files)} blocks={len(data['blocks'])} issues={len(data['issues'])} "
              f"warnings={len(data['warnings'])} suggestions={len(suggestions)} -> {args.out}")
        return int(args.strict and bool(data["issues"] or data["warnings"]))
    except (OSError, BadZipFile, ValueError, KeyError, TypeError, RuntimeError) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    raise SystemExit(main())
