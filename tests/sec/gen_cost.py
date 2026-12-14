#!/usr/bin/env python3
"""Generate ~100 KB hostile-cost streams, one drawing command type each, with extreme parameters.
Usage: python -I tests/sec/gen_cost.py <outdir>
Used to measure ms per MB of each primitive with the work budget off (docs/M6-NATIVE-FUZZ.md "Work budget").
"""
import os, sys
D = '0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ'
mn = lambda v: D[v // 36 % 36] + D[v % 36]
head = '!|*\r\n!|S0101\r\n!|c0F\r\n'
cmds = {
    'pie_r1295':      'I' + mn(320) + mn(200) + mn(0) + mn(360) + mn(1295),
    'ovpie_big':      'i' + mn(320) + mn(200) + mn(0) + mn(360) + mn(1295) + mn(1295),
    'arc_r1295':      'A' + mn(320) + mn(200) + mn(0) + mn(360) + mn(1295),
    'circle_r1295':   'C' + mn(320) + mn(200) + mn(1295),
    'oval_big':       'O' + mn(320) + mn(200) + mn(0) + mn(360) + mn(1295) + mn(1295),
    'filloval_big':   'o' + mn(320) + mn(200) + mn(1295) + mn(1295),
    'ovalarc_big':    'V' + mn(320) + mn(200) + mn(0) + mn(360) + mn(1295) + mn(1295),
    'bezier':         'Z' + mn(0) + mn(0) + mn(639) + mn(399) + mn(0) + mn(399) + mn(639) + mn(0) + mn(1295),
    'line_long':      'L' + mn(0) + mn(0) + mn(639) + mn(399),
    'rect':           'R' + mn(0) + mn(0) + mn(639) + mn(399),
    'bar':            'B' + mn(0) + mn(0) + mn(639) + mn(399),
    'floodfill':      'F' + mn(100) + mn(100) + mn(15),
}
out = sys.argv[1]
os.makedirs(out, exist_ok=True)
for name, c in cmds.items():
    line = '!|' + c + '\r\n'
    body = head + line * (100000 // len(line))
    open(os.path.join(out, 'w_%s.rip' % name), 'wb').write(body.encode())
print(sorted(os.listdir(out)))
