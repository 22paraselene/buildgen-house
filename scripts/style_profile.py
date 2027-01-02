"""Extract descriptive style evidence from a local MineColonies pack. Python 3.11+."""

import argparse
import gzip
import hashlib
import json
import re
import sys
import zipfile
import zlib
from collections import Counter, defaultdict
from pathlib import Path

from structurize_nbt import blueprint

DO = "domum_ornamentum:"
SLOPES = {DO + n for n in ("shingle", "shingle_flat", "shingle_flat_lower")}
RIDGE = DO + "shingle_slab"
OAK = "minecraft:block/oak_planks"
DARK = "minecraft:block/dark_oak_planks"
CLAY = "minecraft:block/clay"
AXES = {"east": (1, 0), "west": (-1, 0), "north": (0, -1), "south": (0, 1)}
LIGHTS = {"minecraft:lantern", "minecraft:soul_lantern"}
IGNORE = {"minecraft:" + n for n in ("air", "cave_air", "void_air", "structure_void")}
MAX_ENTRY = 8 << 20


def contiguous(values):
    """Inclusive runs. Positions are produced in ascending Y order."""
    start = last = values[0]
    for y in values[1:]:
        if y != last + 1:
            yield start, last
            start = y
        last = y
    yield start, last


def measure_grid(posts, lamps, stats):
    # Count only the nearest aligned neighbour in each positive direction.
    # A continuous log wall must not produce a series of longer fictitious bays.
    runs = {pos: list(contiguous(ys)) for pos, ys in posts.items()}
    for (x, z), column in runs.items():
        for lo, hi in column:
            if hi - lo < 2:
                continue
            stats["pillarHeight"][hi - lo + 1] += 1
            for dx, dz in [(1, 0), (0, 1)]:
                for distance in range(1, 13):
                    other = runs.get((x + dx * distance, z + dz * distance), ())
                    if any(min(hi, b) - max(lo, a) >= 2 for a, b in other):
                        if distance >= 2:
                            stats["bay"][distance] += 1
                        break
    for x, y, z in lamps:
        for dx, dz in [(1, 0), (0, 1)]:
            for distance in range(1, 13):
                if (x + distance * dx, y, z + distance * dz) in lamps:
                    stats["lampSpacing"][distance] += 1
                    break


def analyze(raw):
    dims, ids, palette, textures = blueprint(raw)
    width, height, depth = dims
    states = [(p["Name"], p.get("Properties", {})) for p in palette]
    stats = defaultdict(Counter)
    posts = defaultdict(list)
    lamps = set()
    floors = set()
    missing = 0

    def at(x, y, z):
        if 0 <= x < width and 0 <= y < height and 0 <= z < depth:
            return states[ids[(y * depth + z) * width + x]]
        return None, {}

    counts = Counter(ids)
    for index, count in counts.items():
        name, _ = states[index]
        if name not in IGNORE and not name.startswith(("structurize:", "minecolonies:blockhut")):
            stats["blocks"][name] += count

    for i, index in enumerate(ids):
        name, props = states[index]
        if name in IGNORE or name.startswith("structurize:"):
            continue
        x, y, z = i % width, i // (width * depth), (i // width) % depth
        texture = textures.get(i, {})
        if name in SLOPES or name == RIDGE:
            face, base = (OAK, DARK) if name == RIDGE else (CLAY, OAK)
            top, support = texture.get(face) or "?", texture.get(base) or "?"
            missing += int("?" in (top, support))
            stats["tileShape"][name] += 1
            stats["tilePair"][f"{top} + {support}"] += 1
            facing = props.get("facing")
            if (name in (DO + "shingle", DO + "shingle_flat_lower") and facing in AXES
                    and props.get("half") == "bottom" and props.get("shape") == "straight"):
                dx, dz = AXES[facing]
                steep = name == DO + "shingle"
                other, q = at(x + dx, y + int(steep), z + dz)
                if other == (name if steep else DO + "shingle_flat") and all(
                    q.get(k) == props[k] for k in ("facing", "shape", "half")
                ):
                    stats["pitchPair"]["1:1" if steep else "1:2"] += 1
        elif name in (DO + "blockpaperwall", DO + "blocktiledpaperwall"):
            stats["windowPair"][f"{texture.get(OAK, '?')} + {texture.get(DARK, '?')}"] += 1
        elif name in LIGHTS:
            lamps.add((x, y, z))
            stats["lanternHanging"][props.get("hanging", "?")] += 1
        elif name.endswith(("_log", "_wood", "_stem", "_hyphae")):
            if props.get("axis") == "y":
                posts[x, z].append(y)
                stats["upright"][name] += 1
            elif props.get("axis") in ("x", "z"):
                stats["beam"][name] += 1
        elif name == DO + "post":
            stats["postMaterial"][texture.get(OAK, "?")] += 1
        elif ((name.endswith("_door") and props.get("half") == "lower")
              or (name.endswith("_bed") and props.get("part") == "foot")):
            floors.add(y)

    measure_grid(posts, lamps, stats)
    levels = sorted(floors)
    for low, high in zip(levels, levels[1:]):
        if 3 <= high - low <= 10:
            stats["floorGap"][high - low] += 1
    return {"dims": dims, "missingTileTextures": missing, "stats": dict(stats)}


def styles(archive):
    roots = defaultdict(list)
    for name in archive.namelist():
        parts = name.split("/")
        if len(parts) >= 2 and parts[-1] == "pack.json":
            roots[parts[-2]].append(name[:-len("pack.json")])
    return roots


def grouped(paths):
    """Recognise level chains only if the same directory and stem have levels 1 and 2."""
    names = set(paths)
    chains = defaultdict(list)
    for path in sorted(names):
        stem = path.removesuffix(".blueprint")
        match = re.fullmatch(r"(.+?)([1-5])", stem)
        if match and all(match[1] + n + ".blueprint" in names for n in ("1", "2")):
            chains[match[1], True].append((int(match[2]), path))
        else:
            chains[stem, False].append((None, path))
    return chains.values()


def profile(archive, style):
    roots = styles(archive).get(style, [])
    if len(roots) != 1:
        raise ValueError(f"需要唯一的 {style}/pack.json，发现 {len(roots)} 个")
    root = roots[0]
    paths = [name[len(root):] for name in archive.namelist()
             if name.startswith(root) and name.endswith(".blueprint")]
    if not paths or len(paths) != len(set(paths)):
        raise ValueError("该风格缺少蓝图或含重复路径")
    rows, seen = [], set()
    totals, coverage = defaultdict(Counter), defaultdict(Counter)
    for group in grouped(paths):
        for level, path in group:
            entry = archive.getinfo(root + path)
            if entry.file_size > MAX_ENTRY:
                raise ValueError(f"{path}: oversized entry")
            try:
                with archive.open(entry) as stream:
                    raw = stream.read(MAX_ENTRY + 1)
                if len(raw) > MAX_ENTRY:
                    raise ValueError(f"{path}: oversized entry")
                row = analyze(raw)
            except (ValueError, TypeError, KeyError, IndexError, AttributeError, EOFError,
                    gzip.BadGzipFile, zlib.error, zipfile.BadZipFile) as exc:
                raise ValueError(f"{path}: {exc}") from exc
            digest = hashlib.sha256(raw).hexdigest()
            if path.split("/")[0].lower() in ("decorations", "infrastructure"):
                reason = "auxiliary"
            elif (level, path) != group[-1]:
                reason = "lowerLevel"
            elif digest in seen:
                reason = "duplicate"
            else:
                reason = None
                seen.add(digest)
                for field, counter in row["stats"].items():
                    totals[field].update(counter)
                    coverage[field].update(counter.keys())
            rows.append(dict(path=path, level=level, excluded=reason, **row))
    return {"style": style, "count": len(rows), "samples": len(seen), "totals": totals,
            "coverage": coverage, "blueprints": rows}


def summary(result):
    lines = [f"{result['style']} · {result['count']} 张蓝图，{result['samples']} 张主样本",
             "各项依次列出观测数、覆盖样本数。仅为形制线索，需手工核对。"]
    missing = sum(row["missingTileTextures"] for row in result["blueprints"])
    lines.append(f"全部蓝图中缺瓦面或瓦底材质的格数 {missing}（? 表示未知）")
    labels = {
        "blocks": "主要方块", "upright": "竖向原木", "beam": "水平原木",
        "postMaterial": "DO 柱材", "pillarHeight": "候选柱高", "bay": "候选柱距",
        "floorGap": "门床层位差", "windowPair": "纸窗框与内填", "tileShape": "DO 瓦件",
        "tilePair": "瓦面与瓦底", "pitchPair": "坡面相邻对", "lanternHanging": "灯笼悬挂",
        "lampSpacing": "同高灯距",
    }
    for field, title in labels.items():
        counts = result["totals"].get(field)
        if counts:
            lines.append(f"\n{title}（{field}）")
            for key, count in counts.most_common(8):
                lines.append(f"  {key}    {count}    {result['coverage'][field][key]}")
    return "\n".join(lines) + "\n"


def main(argv=None):
    parser = argparse.ArgumentParser(description="离线提取 MineColonies 的建筑风格线索")
    parser.add_argument("jar", type=Path, help="本地 JAR 或 ZIP")
    parser.add_argument("--style", help="指定 pack.json 所在目录名，省略时列出可选风格")
    parser.add_argument("--out", type=Path, help="新建的报告目录")
    args = parser.parse_args(argv)
    if (args.style is None) != (args.out is None):
        parser.error("--style 与 --out 须一起使用")
    try:
        with zipfile.ZipFile(args.jar) as archive:
            if args.style is None:
                for style in sorted(styles(archive)):
                    print(style)
                return
            if args.out.exists():
                raise ValueError("请指定尚不存在的输出目录")
            result = profile(archive, args.style)
        report = summary(result)
        data = json.dumps(result, ensure_ascii=False, sort_keys=True, indent=2)
        args.out.mkdir(parents=True, exist_ok=False)
        (args.out / "profile.json").write_text(data + "\n", encoding="utf8")
        (args.out / "summary.txt").write_text(report, encoding="utf8")
        print(report.splitlines()[0])
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile) as exc:
        parser.error(str(exc))


if __name__ == "__main__":
    main()
