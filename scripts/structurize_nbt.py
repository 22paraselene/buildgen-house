"""Small read-only Java NBT reader for gzip-compressed Structurize v1 blueprints."""

import gzip
import io
import math
import struct
from array import array
from functools import lru_cache

MAX_NBT = 32 << 20
MAX_CELLS = 2_000_000


def read_nbt(raw):
    with gzip.GzipFile(fileobj=io.BytesIO(raw)) as stream:
        data = stream.read(MAX_NBT + 1)
    if len(data) > MAX_NBT:
        raise ValueError("NBT exceeds size limit")
    stream = io.BytesIO(data)
    budget = 1_000_000

    def take(size):
        if not 0 <= size <= len(data) - stream.tell():
            raise ValueError("invalid NBT length")
        return stream.read(size)

    def number(fmt):
        return struct.unpack(">" + fmt, take(struct.calcsize(">" + fmt)))[0]

    @lru_cache(maxsize=1024)
    def decode(value):
        # Java writeUTF encodes NUL and supplementary characters differently.
        text = value.replace(b"\xc0\x80", b"\0").decode("utf8", "surrogatepass")
        if text.isascii():
            return text
        return text.encode("utf-16", "surrogatepass").decode("utf-16")

    def string():
        return decode(take(number("H")))

    def tag(kind, depth=0):
        nonlocal budget
        budget -= 1
        if depth > 64 or budget < 0:
            raise ValueError("excessive NBT nesting or tag count")
        if 1 <= kind <= 6:
            return number(" bhiqfd"[kind])
        if kind in (7, 11, 12):
            return take({7: 1, 11: 4, 12: 8}[kind] * number("i"))
        if kind == 8:
            return string()
        if kind == 9:
            subtype, size = number("B"), number("i")
            if not 0 <= size <= budget:
                raise ValueError("invalid NBT list size")
            return [tag(subtype, depth + 1) for _ in range(size)]
        if kind == 10:
            result = {}
            while child := number("B"):
                key = string()
                if key in result:
                    raise ValueError("duplicate NBT key")
                result[key] = tag(child, depth + 1)
            return result
        raise ValueError(f"unknown NBT tag {kind}")

    if number("B") != 10:
        raise ValueError("expected compound root")
    string()
    result = tag(10)
    if stream.read(1):
        raise ValueError("trailing NBT data")
    return result


def blueprint(raw):
    data = read_nbt(raw)
    if data.get("version") != 1:
        raise ValueError("expected Structurize v1")
    dims = tuple(data["size_" + k] for k in "xyz")
    if any(type(n) is not int or n < 1 for n in dims):
        raise ValueError("invalid dimensions")
    size = math.prod(dims)
    # Two unsigned palette indices per big-endian int, high half first.
    blocks = data["blocks"]
    if size > MAX_CELLS or len(blocks) != 4 * ((size + 1) // 2):
        raise ValueError("invalid or excessive blueprint volume")
    ids = array("H", (i for i, in struct.iter_unpack(">H", blocks)))
    if size % 2:
        ids.pop()
    palette = data["palette"]
    if max(ids) >= len(palette):
        raise ValueError("invalid palette index")
    textures = {}
    for tile in data.get("tile_entities", []):
        if tile.get("textureData"):
            x, y, z = (tile[k] for k in "xyz")
            if not all(0 <= v < n for v, n in zip((x, y, z), dims)):
                raise ValueError("texture outside blueprint")
            textures[(y * dims[2] + z) * dims[0] + x] = tile["textureData"]
    return dims, ids, palette, textures
