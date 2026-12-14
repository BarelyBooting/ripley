"""Scenarios and the menu. Every scenario takes a Session and returns when done; Gone propagates.
Parameters come from `--param name=value`; each scenario's defaults are in its docstring."""
import time

from . import gen
from .gen import ESC, CRLF, cp437
from .labcore import hx, sha
from .session import Gone

REGISTRY = {}


def scenario(name):
    def deco(f):
        REGISTRY[name] = f
        return f
    return deco


def say(s, text, colour=None):
    pre = ESC + b"[%sm" % colour.encode() if colour else b""
    post = ESC + b"[0m" if colour else b""
    s.send(pre + (text.encode("cp437", "replace") if isinstance(text, str) else text) + post + CRLF, log=False)


def mark(s, scen, phase, **kw):
    s.ev("scenario", name=scen, phase=phase, **kw)


# ------------------------------------------------------------------ welcome / detection
def welcome_and_detect(s):
    lab = s.lab
    s.send(ESC + b"[!", label="rip-probe")
    reply = s.drain(quiet=0.4, maxwait=lab.rip_wait)
    s.rip = reply.startswith(b"RIPSCRIP")
    s.ev("rip_detect", probe_hex="1b5b21", reply_hex=hx(reply), reply_len=len(reply),
         reply_ascii=reply.decode("latin-1").encode("ascii", "replace").decode(), supported=s.rip)
    bar = "═" * 46
    o = bytearray(ESC + b"[0m" + ESC + b"[2J" + ESC + b"[H")
    o += ESC + b"[1;36m" + cp437("╔" + bar + "╗") + CRLF
    o += cp437("║") + ESC + b"[1;33m" + cp437("  RIPley LAB BBS  (controlled test system)     ") + ESC + b"[1;36m" + cp437("║") + CRLF
    o += cp437("╚" + bar + "╝") + ESC + b"[0m" + CRLF
    o += b"protocol : %s   conn %d" % (s.kind.encode(), s.cid) + CRLF
    o += b"terminal : %s   window %dx%d" % ((s.ttype or "(none offered)").encode("latin-1", "replace"), s.cols, s.rows) + CRLF
    o += b"RIP probe: " + (b"supported (%s)" % reply.strip()[:20] if s.rip else b"no RIPSCRIP reply") + CRLF + CRLF
    s.send(bytes(o), label="welcome")


MENU = [
    ("A", "a.ansi", "ANSI / CP437 art, scrolling, resize"),
    ("B", "b.rip", "RIP: hit-test screen, synthetic files"),
    ("C", "c.mixed", "mixed ANSI + RIP stream"),
    ("D", "d.frag", "fragmentation and slow connections"),
    ("E", "e.interrupt", "interrupted streams, half-open, reset"),
    ("F", "f.long", "long session with heartbeat"),
    ("G", "g.door", "door-game style full-screen app"),
    ("H", "h.hostile", "hostile content generators (lab only)"),
    ("Q", None, "quit"),
]
SUBMENUS = {
    "b": [("1", "b.rip"), ("2", "b.synthetic"), ("3", "b.ripterm-ref")],
    "d": [("1", "d.frag-1byte"), ("2", "d.frag-random"), ("3", "d.frag-4096"), ("4", "d.frag-8191"), ("5", "d.frag-8192"),
          ("6", "d.frag-8193"), ("7", "d.slow-30cps"), ("8", "d.slow-300cps")],
    "e": [("1", "e.close-mid-rip"), ("2", "e.close-mid-esc"), ("3", "e.rst-mid-rip"), ("4", "e.half-open"),
          ("5", "e.idle-timeout"), ("6", "e.disconnect-after"), ("7", "e.rst")],
    "h": [("1", "h.1"), ("2", "h.2"), ("3", "h.3"), ("4", "h.4"), ("5", "h.5"), ("6", "h.6"), ("7", "h.7"), ("8", "h.8"),
          ("9", "h.9"), ("0", "h.all")],
}
DIRECT = {"a": "a.ansi", "c": "c.mixed", "f": "f.long", "g": "g.door", "b": "b.rip", "d": "d.frag-random", "e": "e.close-mid-rip", "h": "h.all"}


def readkey(s, timeout=60.0):
    """One keystroke byte, ignoring NUL/LF after CR. None on EOF or timeout."""
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        d = s.recv(0.5)
        if d is None:
            raise Gone()
        if d:
            d = d.replace(b"\x00", b"")
            if d:
                s.pending = d[1:] + s.pending
                return d[:1]
    return None


def run_menu(s):
    lab = s.lab
    while True:
        o = bytearray()
        for k, name, text in MENU:
            o += ESC + b"[1;33m[" + k.encode() + b"]" + ESC + b"[0m " + text.encode() + CRLF
        o += CRLF + b"Press a key: "
        s.send(bytes(o), label="menu")
        k = readkey(s, timeout=lab.p("menu_timeout", 120.0))
        if k is None:
            say(s, "menu timeout")
            return
        key = k.decode("latin-1").lower()
        s.ev("menu_key", key=key)
        if key == "q":
            say(s, "bye", "1;36")
            return
        if key in SUBMENUS:
            say(s, "")
            for sk, sn in SUBMENUS[key]:
                say(s, "  [%s] %s" % (sk, sn))
            s.send(b"variant: ", log=False)
            sk = readkey(s, timeout=60.0)
            name = dict(SUBMENUS[key]).get((sk or b"").decode("latin-1"))
            if name is None:
                say(s, "no such variant")
                continue
        elif key in DIRECT:
            name = DIRECT[key]
        else:
            say(s, "unknown key")
            continue
        run_scenario(s, name)
        say(s, "")
        say(s, "scenario %s finished" % name, "1;32")


def run_scenario(s, name):
    f = REGISTRY.get(name)
    if f is None:
        s.ev("scenario", name=name, phase="unknown")
        say(s, "unknown scenario " + name)
        return
    mark(s, name, "start")
    try:
        f(s, name)
    finally:
        if not s.closed:
            mark(s, name, "end")


def run_lab_session(s):
    """Entry for both servers once the transport is ready."""
    lab = s.lab
    try:
        if lab.scenario == "e.rst":
            mark(s, "e.rst", "start")
            s.reset()
            return
        welcome_and_detect(s)
        if lab.scenario:
            run_scenario(s, lab.scenario)
            time.sleep(lab.p("linger", 0.5))
            s.close()
        else:
            run_menu(s)
            s.close()
    except Gone:
        s.ev("session_gone")
    except Exception as e:  # a lab bug must show in the log, not vanish
        s.ev("lab_error", err=repr(e))
        s.close()


# ------------------------------------------------------------------ (a)
@scenario("a.ansi")
def a_ansi(s, name):
    """Send the ANSI page. Then, if `resize_secs` > 0 (default 0), redraw a border frame on every NAWS / window-change."""
    art = gen.ansi_art(rows=s.rows, cols=s.cols)
    s.ev("stream", name="ansi", len=len(art), sha256=sha(art), rows=s.rows, cols=s.cols)
    s.send(art, label="ansi-art")
    if s.lab.p("resize_secs", 0.0) > 0:
        mark(s, name, "resize-watch")
        a_ansi_resize_only(s, name)


@scenario("a.resize")
def a_resize(s, name):
    """Border frame fitted to the current size, redrawn on every resize, for resize_secs (default 60)."""
    s.lab.params.setdefault("resize_secs", "60")
    s.send(gen.resize_frame(s.cols, s.rows), label="resize-frame")
    a_ansi_resize_only(s, name)


def a_ansi_resize_only(s, name):
    last = (s.cols, s.rows)
    end = time.monotonic() + s.lab.p("resize_secs", 60.0)
    while time.monotonic() < end:
        d = s.recv(0.25)
        if d is None:
            raise Gone()
        if (s.cols, s.rows) != last:
            last = (s.cols, s.rows)
            s.ev("resize_redraw", cols=last[0], rows=last[1])
            s.send(gen.resize_frame(*last), label="resize-frame")


# ------------------------------------------------------------------ (b)
def _watch_rx(s, secs, label):
    """Log everything the client sends for `secs` (returns total bytes)."""
    end = time.monotonic() + secs
    total = 0
    while time.monotonic() < end and not s.lab.stop.is_set():
        d = s.recv(0.25)
        if d is None:
            raise Gone()
        total += len(d)
    s.ev("watch_end", label=label, rx_bytes=total)
    return total


@scenario("b.rip")
def b_rip(s, name):
    """RIP hit-test screen. Logs `rip_layout`, then every byte the client sends (a tap on a region sends the
    region's text). `watch_secs` default 120."""
    scene = gen.rip_hit_screen()
    s.ev("rip_layout", **gen.layout_dict())
    s.ev("stream", name="rip-hit", len=len(scene), sha256=sha(scene))
    s.send(scene, label="rip-hit-screen")
    _watch_rx(s, s.lab.p("watch_secs", 120.0), "rip-hit")


def _send_files(s, name, prefix):
    files = [(r, b) for r, b in gen.repo_rip_files(s.lab.repo_root) if prefix in r]
    s.ev("file_list", n=len(files), files=[r for r, _ in files])
    for rel, b in files:
        s.send(b"!|*" + CRLF, log=False)
        s.send(b, label=rel)
        s.ev("stream", name=rel, len=len(b), sha256=sha(b))
        d = s.drain(quiet=0.2, maxwait=s.lab.p("file_gap", 1.0))
        if d:
            s.ev("rx_after_file", file=rel, len=len(d), hex=hx(d))
        s.send(CRLF, log=False)


@scenario("b.synthetic")
def b_syn(s, name):
    """Every tests/native-host/synthetic/*.rip, one after another (file_gap default 1.0 s)."""
    _send_files(s, name, "native-host/synthetic")


@scenario("b.ripterm-ref")
def b_ref(s, name):
    """Every tests/ripterm-ref/docs/*.rip, one after another."""
    _send_files(s, name, "ripterm-ref/docs")


# ------------------------------------------------------------------ (c)
@scenario("c.mixed")
def c_mixed(s, name):
    """Mixed ANSI + RIP stream in one write."""
    m = gen.mixed_stream()
    s.ev("stream", name="mixed", len=len(m), sha256=sha(m))
    s.send(m, label="mixed")
    s.ev("rx_after", hex=hx(s.drain(0.5, 2.0)))


# ------------------------------------------------------------------ (d)
def _frag(s, name, mode, n=1, delay=0.0, cps=0.0):
    lab = s.lab
    data = gen.stream_by_name(lab.p("stream", "all"), lab.repo_root)
    wire_len = len(s._frame(data))
    seed = lab.p("seed", 1)
    sizes = gen.plan_sizes(wire_len, mode, n=n, seed=seed, lo=lab.p("lo", 1), hi=lab.p("hi", 64))
    s.ev("frag_plan", scenario=name, mode=mode, n=n, seed=seed, stream=lab.p("stream", "all"), app_len=len(data),
         wire_len=wire_len, writes=len(sizes), plan_sha=gen.plan_digest(sizes), sha256=sha(data), delay=delay, cps=cps)
    s.ev("stream", name="frag", len=len(data), sha256=sha(data))
    dly = (lambda sz: sz / cps) if cps > 0 else delay
    t = time.monotonic()
    s.send(data, sizes=sizes, delay=dly, label=name)
    s.ev("frag_done", seconds=round(time.monotonic() - t, 3))
    s.send(CRLF + b"FRAG-DONE " + sha(data)[:16].encode() + CRLF, log=False)


@scenario("d.frag-1byte")
def d1(s, name):
    """1-byte writes; delay param (default 0)."""
    _frag(s, name, "fixed", 1, s.lab.p("delay", 0.0))


@scenario("d.frag-random")
def d2(s, name):
    """Seeded random write sizes lo..hi (default 1..64, seed 1); delay param (default 0.002)."""
    _frag(s, name, "random", delay=s.lab.p("delay", 0.002))


for _n in (4096, 8191, 8192, 8193):
    def _mk(n):
        def f(s, name):
            _frag(s, name, "fixed", n, s.lab.p("delay", 0.0))
        f.__doc__ = "%d-byte writes (read-size boundary cases for the app's 4096-byte reads)." % n
        return f
    REGISTRY["d.frag-%d" % _n] = _mk(_n)


@scenario("d.slow-30cps")
def d3(s, name):
    """300-baud-like: 30 characters per second, in 1..8 byte writes (seeded)."""
    s.lab.params.setdefault("hi", "8")
    s.lab.params.setdefault("stream", "mixed")
    _frag(s, name, "random", cps=s.lab.p("cps", 30.0))


@scenario("d.slow-300cps")
def d4(s, name):
    """Fast-modem-like: 300 characters per second, in 1..64 byte writes (seeded)."""
    s.lab.params.setdefault("stream", "all")
    _frag(s, name, "random", cps=s.lab.p("cps", 300.0))


@scenario("d.frag")
def d_default(s, name):
    d2(s, name)


# ------------------------------------------------------------------ (e)
@scenario("e.close-mid-rip")
def e1(s, name):
    """Send an incomplete RIP command, then close gracefully (FIN)."""
    s.send(b"before-cut " + gen.partial_rip(), label="partial-rip")
    time.sleep(s.lab.p("pause", 0.3))
    s.close()


@scenario("e.rst-mid-rip")
def e3(s, name):
    """Send an incomplete RIP command, then reset (RST)."""
    s.send(b"before-cut " + gen.partial_rip(), label="partial-rip")
    time.sleep(s.lab.p("pause", 0.3))
    s.reset()


@scenario("e.close-mid-esc")
def e2(s, name):
    """Send an incomplete ESC sequence, then close gracefully."""
    s.send(gen.partial_esc(), label="partial-esc")
    time.sleep(s.lab.p("pause", 0.3))
    s.close()


@scenario("e.half-open")
def e4(s, name):
    """Send a line, then go silent but keep the socket open and keep reading. `secs` default 3600."""
    s.send(b"half-open: server goes silent now" + CRLF, label="half-open")
    _watch_rx(s, s.lab.p("secs", 3600.0), "half-open")


@scenario("e.idle-timeout")
def e5(s, name):
    """Prompt, then close if the client sends nothing for `idle` seconds (default 30)."""
    idle = s.lab.p("idle", 30.0)
    s.send(b"idle test: type something within %d s" % idle + CRLF, label="idle-prompt")
    last = time.monotonic()
    while time.monotonic() - last < idle:
        d = s.recv(0.25)
        if d is None:
            raise Gone()
        if d:
            last = time.monotonic()
    s.ev("idle_timeout_fired", idle=idle)
    say(s, "idle timeout")
    s.close()


@scenario("e.disconnect-after")
def e6(s, name):
    """Print a dot per second, close after `secs` (default 10)."""
    n = s.lab.p("secs", 10.0)
    end = time.monotonic() + n
    while time.monotonic() < end:
        s.send(b".", log=False)
        d = s.recv(1.0)
        if d is None:
            raise Gone()
    s.ev("disconnect_after_fired", secs=n)
    s.close()


@scenario("e.rst")
def e7(s, name):
    """Reset the connection now. With --scenario e.rst the reset happens at accept, before any bytes."""
    s.reset()


@scenario("e.interrupt")
def e_default(s, name):
    e1(s, name)


# ------------------------------------------------------------------ (f)
@scenario("f.long")
def f_long(s, name):
    """`hours` (default 1.0) of low-rate output: one line every `period` s (default 10); a `heartbeat` log record every
    `hb` s (default 60) with bytes sent and received. Stops early when the client leaves."""
    lab = s.lab
    hours, period, hb = lab.p("hours", 1.0), lab.p("period", 10.0), lab.p("hb", 60.0)
    start = time.monotonic()
    end = start + hours * 3600
    nxt_line = start
    nxt_hb = start + hb
    n = 0
    while time.monotonic() < end and not lab.stop.is_set():
        t = time.monotonic()
        if t >= nxt_line:
            n += 1
            nxt_line += period
            s.send(("tick %d  t+%ds" % (n, int(t - start))).encode() + CRLF, log=False)
        if t >= nxt_hb:
            nxt_hb += hb
            s.ev("heartbeat", n=n, elapsed=int(t - start), tx_total=s.tx_total, rx_total=s.rx_total)
        d = s.recv(min(0.5, max(0.01, nxt_line - time.monotonic())))
        if d is None:
            raise Gone()
    s.ev("long_done", ticks=n, elapsed=int(time.monotonic() - start))


# ------------------------------------------------------------------ (g)
KEYS = {b"\x1b[A": "UP", b"\x1b[B": "DOWN", b"\x1b[C": "RIGHT", b"\x1b[D": "LEFT", b"\x1b[H": "HOME", b"\x1b[F": "END",
        b"\x1b[Z": "SHIFT-TAB", b"\x1bOA": "UP", b"\x1bOB": "DOWN", b"\x1bOC": "RIGHT", b"\x1bOD": "LEFT",
        b"\x1bOP": "F1", b"\x1bOQ": "F2", b"\x1bOR": "F3", b"\x1bOS": "F4",
        b"\x1b[11~": "F1", b"\x1b[12~": "F2", b"\x1b[13~": "F3", b"\x1b[14~": "F4", b"\x1b[15~": "F5", b"\x1b[17~": "F6",
        b"\x1b[18~": "F7", b"\x1b[19~": "F8", b"\x1b[20~": "F9", b"\x1b[21~": "F10", b"\x1b[23~": "F11", b"\x1b[24~": "F12",
        b"\x1b[1~": "HOME", b"\x1b[2~": "INSERT", b"\x1b[3~": "DELETE", b"\x1b[4~": "END", b"\x1b[5~": "PGUP", b"\x1b[6~": "PGDN"}
SIMPLE = {0x09: "TAB", 0x0D: "ENTER", 0x03: "CTRL-C", 0x1B: "ESC", 0x7F: "DEL/BACKSPACE", 0x08: "BACKSPACE", 0x04: "CTRL-D",
          0x1A: "CTRL-Z", 0x0A: "LF"}


def parse_keys(buf, final):
    """Split a byte buffer into (name, bytes) keys. A trailing incomplete ESC sequence stays in the rest unless `final`."""
    out = []
    i = 0
    while i < len(buf):
        b = buf[i]
        if b == 0 and i > 0 and buf[i - 1] == 0x0D:
            out.append(("NUL-after-CR", bytes([b])))
            i += 1
            continue
        if b == 0x1B:
            rest = buf[i:]
            hit = None
            for seq in sorted(KEYS, key=len, reverse=True):
                if rest.startswith(seq):
                    hit = seq
                    break
            if hit:
                out.append((KEYS[hit], hit))
                i += len(hit)
                continue
            if len(rest) > 1 and not final and (rest[1:2] in (b"[", b"O")) and len(rest) < 6:
                return out, buf[i:]
            if len(rest) == 1 and not final:
                return out, buf[i:]
            out.append(("ESC", b"\x1b") if len(rest) == 1 or rest[1:2] not in (b"[", b"O") else ("ESC-SEQ-UNKNOWN", rest[:2]))
            i += 1 if len(rest) == 1 or rest[1:2] not in (b"[", b"O") else 2
            continue
        if b in SIMPLE:
            out.append((SIMPLE[b], bytes([b])))
        elif 0x20 <= b < 0x7F:
            out.append(("'%s'" % chr(b), bytes([b])))
        else:
            out.append(("BYTE-%02X" % b, bytes([b])))
        i += 1
    return out, b""


@scenario("g.door")
def g_door(s, name):
    """Cursor-addressed full-screen mini game: arrows move '@' in a 40x15 field, other keys are named in a log panel.
    Every key is logged (`key` event with hex). 'q' leaves, Ctrl+C is logged and does NOT leave. `secs` default 600."""
    W, H = 40, 15
    x, y = 20, 8
    hist = []

    def draw_static():
        o = bytearray(ESC + b"[0m" + ESC + b"[2J" + ESC + b"[H")
        o += ESC + b"[1;1H" + ESC + b"[1;37;44m" + b"DOOR TEST  arrows move, q quits, anything else is named" + ESC + b"[0m"
        o += ESC + b"[3;1H" + cp437("┌" + "─" * W + "┐")
        for r in range(H):
            o += ESC + b"[%d;1H" % (4 + r) + cp437("│") + ESC + b"[%d;%dH" % (4 + r, W + 2) + cp437("│")
        o += ESC + b"[%d;1H" % (4 + H) + cp437("└" + "─" * W + "┘")
        return bytes(o)

    def at(px, py):
        return ESC + b"[%d;%dH" % (4 + py, 2 + px)

    s.send(draw_static() + at(x, y) + ESC + b"[1;33m@" + ESC + b"[0m", label="door-screen")
    buf = b""
    end = time.monotonic() + s.lab.p("secs", 600.0)
    while time.monotonic() < end:
        d = s.recv(0.15)
        if d is None:
            raise Gone()
        buf += d
        keys, buf = parse_keys(buf, final=(not d))
        for kname, kb in keys:
            s.ev("key", name=kname, hex=kb.hex())
            if kname == "NUL-after-CR":
                continue
            hist = (hist + [kname])[-8:]
            ox, oy = x, y
            if kname == "UP":
                y = max(0, y - 1)
            elif kname == "DOWN":
                y = min(H - 1, y + 1)
            elif kname == "LEFT":
                x = max(0, x - 1)
            elif kname == "RIGHT":
                x = min(W - 1, x + 1)
            o = at(ox, oy) + b" " + at(x, y) + ESC + b"[1;33m@" + ESC + b"[0m"
            o += ESC + b"[%d;1H" % (6 + H) + ESC + b"[K" + b"last keys: " + " ".join(hist).encode("latin-1", "replace")
            o += ESC + b"[%d;1H" % (7 + H) + ESC + b"[K" + b"pos %d,%d" % (x, y)
            s.send(o, log=False)
            if kname == "'q'":
                s.ev("door_quit")
                say(s, "")
                return


# ------------------------------------------------------------------ (h)
def _hostile_run(s, which):
    lab = s.lab
    seed, scale = lab.p("seed", 1), lab.p("scale", 1.0)
    cases = gen.hostile_cases(seed, scale)
    if which != "all":
        cases = [c for c in cases if c[0].startswith("h%s-" % which)]
    chunk = lab.p("chunk", 4096)
    s.ev("hostile_start", seed=seed, scale=scale, cases=[c[0] for c in cases])
    probe_ok = []
    for cname, data in cases:
        before = s.rx_total
        s.drain(0.1, 0.3)
        s.send(data, sizes=gen.plan_sizes(len(s._frame(data)), "fixed", n=chunk), label=cname, delay=lab.p("delay", 0.0))
        reply = s.drain(quiet=lab.p("quiet", 0.5), maxwait=lab.p("maxwait", 6.0))
        s.ev("hostile_case", case=cname, seed=seed, sent_len=len(data), sent_sha256=sha(data), reply_len=len(reply),
             reply_hex=hx(reply, 512), reply_sha256=sha(reply))
        # liveness probe after each case: a client that is still alive and parsing answers ESC[! with RIPSCRIP
        s.send(b"\r\n" + ESC + b"[!", log=False)
        pr = s.drain(quiet=0.4, maxwait=3.0)
        ok = b"RIPSCRIP" in pr
        probe_ok.append(ok)
        s.ev("hostile_probe", after=cname, reply_hex=hx(pr), answered=ok)
    s.ev("hostile_done", probes_answered=sum(probe_ok), probes=len(probe_ok))


for _i in "123456789":
    def _mkh(i):
        def f(s, name):
            _hostile_run(s, i)
        f.__doc__ = "Hostile case h%s (see TESTPLAN). params: seed (1), scale (1.0), chunk (4096)." % i
        return f
    REGISTRY["h.%s" % _i] = _mkh(_i)


@scenario("h.all")
def h_all(s, name):
    """All hostile cases in order, probing client liveness after each."""
    _hostile_run(s, "all")


@scenario("h.hostile")
def h_default(s, name):
    h_all(s, name)
