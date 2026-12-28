"""
Cuts a region out of a Protomaps daily build (PMTiles v3) with HTTP range requests.

    python tools/extract_map.py out.pmtiles --bbox 19.2,34.7,29.8,41.85 --min 0 --max 9 [--dry-run]

Only the needed byte ranges are downloaded. The data is OpenStreetMap, ODbL: whoever publishes the
result has to credit "© OpenStreetMap contributors", which the app does on the map itself.
"""
import argparse
import gzip
import json
import math
import struct
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

UA = {"User-Agent": "map-extract/1.0"}


def fetch(url, start, length):
    for attempt in range(5):
        try:
            request = urllib.request.Request(url, headers={**UA, "Range": f"bytes={start}-{start + length - 1}"})
            with urllib.request.urlopen(request, timeout=120) as r:
                if r.status != 206:
                    raise IOError(f"expected a partial answer, got {r.status}")
                data = r.read()
            if len(data) != length:
                raise IOError("short read")
            return data
        except Exception as e:
            if attempt == 4:
                raise
            print("  retry:", e, file=sys.stderr)
            time.sleep(2 ** attempt)


def read_varint(b, i):
    shift = value = 0
    while True:
        c = b[i]
        i += 1
        value |= (c & 0x7F) << shift
        if c < 0x80:
            return value, i
        shift += 7


def write_varint(out, v):
    while v >= 0x80:
        out.append((v & 0x7F) | 0x80)
        v >>= 7
    out.append(v)


def decode_directory(raw):
    b = gzip.decompress(raw)
    n, i = read_varint(b, 0)
    ids, runs, lengths, offsets = [], [], [], []
    last = 0
    for _ in range(n):
        d, i = read_varint(b, i)
        last += d
        ids.append(last)
    for target in (runs, lengths):
        for _ in range(n):
            v, i = read_varint(b, i)
            target.append(v)
    for k in range(n):
        v, i = read_varint(b, i)
        offsets.append(offsets[k - 1] + lengths[k - 1] if v == 0 and k > 0 else v - 1)
    return list(zip(ids, runs, lengths, offsets))


def encode_directory(entries):
    out = bytearray()
    write_varint(out, len(entries))
    last = 0
    for e in entries:
        write_varint(out, e[0] - last)
        last = e[0]
    for k in (1, 2):
        for e in entries:
            write_varint(out, e[k])
    for k, e in enumerate(entries):
        previous = entries[k - 1] if k else None
        write_varint(out, 0 if previous and e[3] == previous[3] + previous[2] else e[3] + 1)
    return gzip.compress(bytes(out), 9, mtime=0)


def tile_id(z, x, y):
    acc = ((1 << (2 * z)) - 1) // 3
    d = 0
    s = (1 << z) >> 1
    while s > 0:
        rx = 1 if x & s else 0
        ry = 1 if y & s else 0
        d += s * s * ((3 * rx) ^ ry)
        if ry == 0:
            if rx == 1:
                x = s - 1 - x
                y = s - 1 - y
            x, y = y, x
        x &= s - 1
        y &= s - 1
        s >>= 1
    return acc + d


def wanted_tiles(bbox, zmin, zmax):
    west, south, east, north = bbox
    ids = []
    for z in range(zmin, zmax + 1):
        n = 1 << z

        def column(lon):
            return min(n - 1, max(0, int((lon + 180) / 360 * n)))

        def row(lat):
            r = math.radians(lat)
            return min(n - 1, max(0, int((1 - math.log(math.tan(r) + 1 / math.cos(r)) / math.pi) / 2 * n)))

        for x in range(column(west), column(east) + 1):
            for y in range(row(north), row(south) + 1):
                ids.append(tile_id(z, x, y))
    return sorted(ids)


def main():
    a = argparse.ArgumentParser()
    a.add_argument("out")
    a.add_argument("--url", default="https://build.protomaps.com/20261221.pmtiles")
    a.add_argument("--bbox", required=True)
    a.add_argument("--min", type=int, default=0)
    a.add_argument("--max", type=int, required=True)
    a.add_argument("--dry-run", action="store_true")
    args = a.parse_args()
    bbox = [float(v) for v in args.bbox.split(",")]

    head = fetch(args.url, 0, 16384)
    assert head[:7] == b"PMTiles" and head[7] == 3
    f = struct.unpack("<11Q", head[8:96])
    root_off, root_len, meta_off, meta_len, leaf_off, _, data_off = f[:7]
    assert head[97] == 2, "directories must be gzip"
    tile_compression, tile_type = head[98], head[99]
    ids = wanted_tiles(bbox, args.min, args.max)
    wanted = set(ids)
    print(f"{len(ids)} tiles in the box")

    found = []

    def scan(entries):
        """Keeps the entries that cover a wanted tile and returns the leaves to open next."""
        import bisect
        leaves = []
        for k, (tid, run, length, offset) in enumerate(entries):
            if run == 0:
                end = entries[k + 1][0] if k + 1 < len(entries) else 1 << 62
                p = bisect.bisect_left(ids, tid)
                if p < len(ids) and ids[p] < end:
                    leaves.append((offset, length))
            else:
                for t in range(tid, tid + run) if run < 1 << 20 else ():
                    if t in wanted:
                        found.append((t, offset, length))
        return leaves

    leaves = scan(decode_directory(head[root_off:root_off + root_len]))
    pool = ThreadPoolExecutor(6)
    while leaves:
        nxt = []
        for raw in pool.map(lambda l: fetch(args.url, leaf_off + l[0], l[1]), leaves):
            nxt += scan(decode_directory(raw))
        leaves = nxt
    found.sort()
    unique = sorted({(o, l) for _, o, l in found})
    total = sum(l for _, l in unique)
    print(f"{len(found)} tiles present, {total / 1e6:.1f} MB")
    if args.dry_run:
        return

    # Neighbouring ranges are read in one request, throwing away small gaps.
    groups = []
    for o, l in unique:
        if groups and o - groups[-1][1] < 65536 and o + l - groups[-1][0] < 8 << 20:
            groups[-1][1] = o + l
        else:
            groups.append([o, o + l])
    blobs = {}
    done = 0
    index = 0
    for (start, end), raw in zip(groups, pool.map(lambda g: fetch(args.url, data_off + g[0], g[1] - g[0]), groups)):
        while index < len(unique) and unique[index][0] < end:
            o, l = unique[index]
            blobs[o] = raw[o - start:o - start + l]
            index += 1
        done += 1
        if done % 50 == 0:
            print(f"  {done}/{len(groups)} requests")

    data = bytearray()
    placed = {}
    entries = []
    for t, o, l in found:
        if o not in placed:
            placed[o] = len(data)
            data += blobs[o]
        at = placed[o]
        last = entries[-1] if entries else None
        if last and last[3] == at and last[0] + last[1] == t:
            last[1] += 1
        else:
            entries.append([t, 1, l, at])

    root = encode_directory(entries)
    leaf_bytes = b""
    if len(root) > 16384 - 127:
        size = 4096
        while True:
            leaf_bytes, tops = b"", []
            for k in range(0, len(entries), size):
                leaf = encode_directory(entries[k:k + size])
                tops.append([entries[k][0], 0, len(leaf), len(leaf_bytes)])
                leaf_bytes += leaf
            root = encode_directory(tops)
            if len(root) <= 16384 - 127:
                break
            size *= 2
    metadata = json.loads(gzip.decompress(fetch(args.url, meta_off, meta_len)))
    meta = gzip.compress(json.dumps(metadata, ensure_ascii=False).encode(), 9, mtime=0)
    r = 127
    m = r + len(root)
    lv = m + len(meta)
    d = lv + len(leaf_bytes)
    e7 = [int(v * 1e7) for v in bbox]
    header = b"PMTiles\x03" + struct.pack(
        "<11Q", r, len(root), m, len(meta), lv, len(leaf_bytes), d, len(data), len(found), len(entries), len(placed)
    ) + bytes([1, 2, tile_compression, tile_type, args.min, args.max]) + struct.pack("<4i", *e7) + bytes(
        [min(args.max, max(args.min, 7))]) + struct.pack("<2i", (e7[0] + e7[2]) // 2, (e7[1] + e7[3]) // 2)
    assert len(header) == 127
    with open(args.out, "wb") as out:
        for part in (header, root, meta, leaf_bytes, bytes(data)):
            out.write(part)
    print(f"wrote {args.out}: {(d + len(data)) / 1e6:.1f} MB")


main()
