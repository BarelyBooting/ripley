"""Draws RIPley's own world map, the stand-in for the icons WORLD-1.ICN, WORLD-2.ICN and WORLD-3.ICN.

Many MajorBBS and Worldgroup boards open with these three icons, one below the other, as a 640x350 background. Only their
names, places and total size are taken over. The picture comes from Natural Earth's 1:110m land (public domain) in the
Miller projection, whose shape fills a 4:3 screen; the original files were not looked at.

Input:  third_party/naturalearth/ne_110m_land.geojson (SHA-256 below)
Output: app/src/main/resources/com/barelybooting/rip/data/world-map.bin: the pixels of all 350 rows as runs, a byte
        each: two bits for the colour (0 black, 1 light blue 9, 2 white 15) and six for the length less one.
Usage:  python -I tools/world-map/make_world_map.py <repo-root> [--check]
"""
import hashlib
import json
import math
import os
import sys

SHA256 = "9e0729ee253ca7d7a5c4ae9395fb1902264c5377c52e224d13dd85010e2835d9"
W, H = 640, 350
LEFT, TOP, RIGHT, BOTTOM = 8, 8, 632, 342     # the map; black outside
BLACK, SEA, LAND = 0, 1, 2


def miller(lat):
    return 1.25 * math.log(math.tan(math.pi / 4 + 0.4 * math.radians(lat)))


def project(lon, lat):
    top = miller(90)
    return LEFT + (lon + 180) / 360 * (RIGHT - LEFT), TOP + (top - miller(lat)) / (2 * top) * (BOTTOM - TOP)


def draw(rings):
    land = [[False] * W for _ in range(H)]
    for y in range(TOP, BOTTOM):
        cross = []
        for ring in rings:
            for (ax, ay), (bx, by) in zip(ring, ring[1:]):
                if (ay <= y + 0.5) != (by <= y + 0.5):
                    cross.append(ax + (y + 0.5 - ay) * (bx - ax) / (by - ay))
        cross.sort()
        for a, b in zip(cross[::2], cross[1::2]):
            for x in range(max(LEFT, math.ceil(a - 0.5)), min(RIGHT, math.ceil(b - 0.5))):
                land[y][x] = True

    def colour(x, y):
        if not (LEFT <= x < RIGHT and TOP <= y < BOTTOM):
            return BLACK
        if land[y][x]:
            return LAND
        return BLACK if land[y - 1][x] or land[y + 1][x] or land[y][x - 1] or land[y][x + 1] else SEA   # the coast line

    return [colour(x, y) for y in range(H) for x in range(W)]


def pack(px):
    out, i = bytearray(), 0
    while i < len(px):
        n = 1
        while n < 64 and i + n < len(px) and px[i + n] == px[i]:
            n += 1
        out.append(px[i] << 6 | n - 1)
        i += n
    return bytes(out)


def main():
    root = sys.argv[1]
    with open(os.path.join(root, "third_party/naturalearth/ne_110m_land.geojson"), "rb") as f:
        data = f.read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        sys.exit("the land file is not the pinned one")
    rings = []
    for feature in json.loads(data)["features"]:
        g = feature["geometry"]
        for polygon in [g["coordinates"]] if g["type"] == "Polygon" else g["coordinates"]:
            rings += [[project(*p[:2]) for p in ring] for ring in polygon]
    out = pack(draw(rings))
    path = os.path.join(root, "app/src/main/resources/com/barelybooting/rip/data/world-map.bin")
    if "--check" in sys.argv:
        with open(path, "rb") as f:
            sys.exit(0 if f.read() == out else "world-map.bin is not what this script makes")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(out)
    print(len(out), "bytes")


main()
