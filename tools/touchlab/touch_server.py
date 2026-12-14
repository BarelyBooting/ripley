#!/usr/bin/env python3
"""Minimal Telnet server for the touch tests: sends one RIP scene (mouse regions plus a button) and logs every
byte the client sends, as JSON lines. Usage: touch_server.py PORT LOGFILE [spec|nonum]. Binds 127.0.0.1."""
import json, socket, sys, threading, time
D = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"
def mega(n, w=2):
    s = ""
    for _ in range(w):
        s = D[n % 36] + s; n //= 36
    return s
def xy(*v): return "".join(mega(i) for i in v)
def rip(*c): return ("!|" + "|".join(c)).encode("latin-1") + b"\r\n"
REGIONS = [("A", 40, 40, 240, 100, "RGN-A"), ("B", 300, 40, 500, 100, "RGN-B"),
           ("EDGE", 592, 300, 631, 339, "RGN-EDGE")]
BUTTON = ("BTN", 40, 240, 240, 300, "BTN-HOST")
def scene(mode):
    out = [rip("*", "c0F", "S0101")]
    for i, (n, x0, y0, x1, y1, t) in enumerate(REGIONS, 1):
        out.append(rip("c04", "B" + xy(x0, y0, x1, y1), "c0F", "@" + xy(x0 + 6, y0 + 6) + n))
        num = "" if mode == "nonum" else mega(i)   # RIP_MOUSE is "num:2 x0 y0 x1 y1 clk clr res:5 text"
        out.append(rip("1M" + num + xy(x0, y0, x1, y1) + "1" + "0" + "00000" + t))
    n, x0, y0, x1, y1, t = BUTTON
    out.append(rip("1U" + xy(x0, y0, x1, y1) + "00" + "0" + "0" + "<>" + n + "<>" + t))
    return b"".join(out)
def main():
    port, log, mode = int(sys.argv[1]), sys.argv[2], (sys.argv[3] if len(sys.argv) > 3 else "spec")
    srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("127.0.0.1", port)); srv.listen(4)
    lock = threading.Lock()
    def ev(**k):
        with lock, open(log, "a") as f: f.write(json.dumps(dict(ts=time.time(), **k)) + "\n")
    def handle(c, a):
        ev(ev="accept", mode=mode)
        c.sendall(b"\xff\xfb\x01\xff\xfb\x03")  # WILL ECHO, WILL SGA
        time.sleep(0.8); c.sendall(scene(mode)); ev(ev="scene_sent")
        while True:
            try: d = c.recv(4096)
            except OSError: break
            if not d: break
            ev(ev="rx", hex=d.hex(), text=d.decode("latin-1"))
        ev(ev="end")
    while True:
        c, a = srv.accept(); threading.Thread(target=handle, args=(c, a), daemon=True).start()
main()
