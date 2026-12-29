"""M3 correction qualification runner (see docs/M3-QUALIFICATION.md).

Usage:
  python -I tests/native-host/qualify_m3.py --harness <rip_harness.exe> --corpus <dir> \
      --work <scratch-dir> [--png-dir <dir>] [--mutants <build-script-dir>]

Every check ends in exactly one verdict: PASS, FAIL, or COULD-NOT-RUN. COULD-NOT-RUN is never
counted as PASS. The planted-defect self-tests report DETECTED when the guard fails as it must, and
MISSED when it does not; a MISSED self-test is a FAIL of the guard.

Sections:
  boundary     synthetic fixtures at 0,1,4095,4096,4097,8191,8192,8193 (+16384, mixed ANSI)
               whole vs byte vs fixed:1 invariance, and the full framebuffer vs an independent model
  shapes       hand-checked line / bar / pixel fixture, per-point framebuffer index
  corpus       every private .RIP sample: whole vs byte, fixed sizes, 5 seeded random plans,
               split-token plans (command, parameter, ESC), interruption and reset plans
  golden       tests/native-host/check_golden.py against the 33-row manifest, plus its planted row
  selftest     planted wrong expectations and planted defects in the feed loop (mutants)

The corpus is read only. Its files are never copied into the repo, and its renders stay in the
scratch directory.
"""
import argparse
import os
import re
import shutil
import struct
import subprocess
import sys
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import make_synthetic as synth  # noqa: E402

PASS, FAIL, CNR = "PASS", "FAIL", "COULD-NOT-RUN"
BASH = shutil.which("bash") or "bash"  # overridden by --bash in main()
RESULTS = []  # (section, name, verdict, detail)
W, H = 640, 400
BOUNDARY_SIZES = (0, 1, 4095, 4096, 4097, 8191, 8192, 8193)
CORPUS_PLANS = ("byte", "fixed:1", "fixed:2", "fixed:3", "fixed:7", "fixed:64", "fixed:4096",
                "fixed:8192", "rand:1", "rand:2", "rand:3", "rand:4", "rand:5")
LINE_RE = re.compile(
    r"^(\S+) (\S+) (\d+) fbpal=(\w+) tx=(\d+):(\w+) state=(\w+) unsup=(\d) px=(\d+) "
    r"vp=(\S+) mouse=(\d+)(?: probe=(.*))?$")


def record(section, name, verdict, detail=""):
    assert verdict in (PASS, FAIL, CNR)
    if verdict == CNR and detail.startswith("SANITIZER"):
        verdict = FAIL  # a memory or UB report is a defect, never a could-not-run
    RESULTS.append((section, name, verdict, detail))
    if verdict != PASS:
        print(f"  {verdict} [{section}] {name}: {detail}")


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, **kw)


SANITIZER_MARKERS = ("AddressSanitizer", "runtime error:", "LeakSanitizer", "UndefinedBehaviorSanitizer")


def harness_lines(harness, args):
    """Run the harness; return (lines, error). error is set when the run itself did not work.
    A sanitizer report on stderr is a defect, not a failure to run: its error text starts with
    SANITIZER, and record() turns a COULD-NOT-RUN carrying that prefix into FAIL."""
    p = run([harness] + args)
    report = [m for m in SANITIZER_MARKERS if m in p.stderr]
    if report:
        return None, f"SANITIZER {report}: {p.stderr[-400:]}"
    if p.returncode != 0:
        return None, f"harness exit {p.returncode}: {p.stdout[-300:]} {p.stderr[-300:]}"
    return p.stdout.splitlines(), None


def parse_plan_lines(lines):
    out = {}
    for ln in lines:
        m = LINE_RE.match(ln)
        if not m:
            continue
        plan = m.group(2)
        out[plan] = {
            "len": int(m.group(3)), "fbpal": m.group(4), "tx": m.group(5) + ":" + m.group(6),
            "state": m.group(7), "unsup": m.group(8), "px": m.group(9), "vp": m.group(10),
            "mouse": m.group(11), "probe": m.group(12),
        }
    return out


def fingerprint_fields(d):
    return (d["fbpal"], d["tx"], d["state"], d["unsup"], d["px"], d["vp"], d["mouse"])


def ppm_to_png(ppm_path, png_path):
    data = open(ppm_path, "rb").read()
    parts = data.split(b"\n", 3)
    w, h = map(int, parts[1].split())
    pix = parts[3]
    raw = b"".join(b"\x00" + pix[y * w * 3:(y + 1) * w * 3] for y in range(h))

    def chunk(tag, body):
        return struct.pack(">I", len(body)) + tag + body + struct.pack(">I", zlib.crc32(tag + body) & 0xFFFFFFFF)

    png = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9)) + chunk(b"IEND", b""))
    with open(png_path, "wb") as f:
        f.write(png)


def expected_fb(count, planted_extra=0):
    fb = bytearray([240]) * (W * H)   # an empty screen is palette slot 0
    for x, y, idx in synth.expected_units(count + planted_extra):
        fb[y * W + x] = idx
    return bytes(fb)


def dump_frame(harness, fixture, outdir):
    """Return the framebuffer bytes after a whole-input feed, or None (could not run)."""
    lines, err = harness_lines(harness, ["--dump", outdir, fixture])
    if err:
        return None, err
    path = os.path.join(outdir, os.path.basename(fixture) + ".fb")
    if not os.path.exists(path):
        return None, "no .fb written"
    return open(path, "rb").read(), None


def diff_summary(a, b):
    n = sum(1 for x, y in zip(a, b) if x != y)
    first = next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), None)
    return f"{n} bytes differ, first at index {first} (x={first % W if first is not None else '-'}, " \
           f"y={first // W if first is not None else '-'})"


# ---------------------------------------------------------------- boundary

def check_boundary(harness, fixdir):
    section = "boundary"
    names = [f"pixels-{n}.rip" for n in BOUNDARY_SIZES] + ["pixels-16384.rip", "mixed-ansi.rip"]
    for name in names:
        path = os.path.join(fixdir, name)
        if not os.path.exists(path):
            record(section, name, CNR, "fixture missing")
            continue
        lines, err = harness_lines(harness, ["--plans", "whole;byte;fixed:1", path])
        if err:
            record(section, name + " invariance", CNR, err)
            continue
        plans = parse_plan_lines(lines)
        if set(plans) != {"whole", "byte", "fixed:1"}:
            record(section, name + " invariance", CNR, f"plans missing from output: {sorted(plans)}")
            continue
        bad = [p for p in ("byte", "fixed:1") if fingerprint_fields(plans[p]) != fingerprint_fields(plans["whole"])]
        record(section, name + " invariance (whole=byte=fixed:1)", FAIL if bad else PASS,
               "differs: " + ",".join(bad) if bad else "")

        count = {"mixed-ansi.rip": 600, "pixels-16384.rip": synth.pixel_stream(16384)[1]}.get(name)
        if count is None:
            m = re.match(r"pixels-(\d+)\.rip", name)
            count = synth.pixel_stream(int(m.group(1)))[1]
        fb, err = dump_frame(harness, path, os.path.join(fixdir, "dump"))
        if err:
            record(section, name + " model", CNR, err)
            continue
        want = expected_fb(count)
        record(section, f"{name} framebuffer == model ({count} units)", PASS if fb == want else FAIL,
               "" if fb == want else diff_summary(fb, want))


# ---------------------------------------------------------------- shapes

def check_shapes(harness, fixdir):
    section = "shapes"
    path = os.path.join(fixdir, "shapes.rip")
    _, pts = synth.shapes_stream()
    probe = "/".join(f"{x},{y}" for x, y, _ in pts)
    lines, err = harness_lines(harness, ["--plans", "whole", "--probe", probe, path])
    if err:
        for x, y, want in pts:
            record(section, f"({x},{y}) == {want}", CNR, err)
        return
    plans = parse_plan_lines(lines)
    got = {}
    if "whole" in plans and plans["whole"]["probe"]:
        for item in plans["whole"]["probe"].split("/"):
            xy, val = item.split(":")
            got[tuple(map(int, xy.split(",")))] = val
    for x, y, want in pts:
        g = got.get((x, y))
        record(section, f"pixel ({x},{y}) == {want}", PASS if g == str(want) else FAIL,
               f"got {g}" if g != str(want) else "")


# ---------------------------------------------------------------- splits (synthetic)

def check_synthetic_splits(harness, fixdir, workdir):
    """Split-token, interruption and reset plans on the synthetic fixtures, including the mixed
    ANSI/RIP stream (cuts inside ESC sequences as well as inside RIP commands)."""
    section = "splits"
    cutdir = os.path.join(workdir, "cuts-synth")
    os.makedirs(cutdir, exist_ok=True)
    for fname in ("mixed-ansi.rip", "pixels-8193.rip", "shapes.rip"):
        path = os.path.join(fixdir, fname)
        data = open(path, "rb").read()
        mid = min(data.find(b"|", len(data) // 2) + 2, len(data)) if b"|" in data else len(data) // 2
        plan_list = [f"reset-after:{mid}", f"split:{mid}"]
        for kind in ("command", "param", "esc", "digit"):
            cpath = os.path.join(cutdir, f"{fname}.{kind}.txt").replace("\\", "/")
            write_cuts(cpath, split_cuts(data, kind))
            plan_list.append(f"splitfile:{cpath}")
        lines, err = harness_lines(harness, ["--plans", ";".join(["whole"] + plan_list), path])
        if err:
            record(section, fname, CNR, err)
            continue
        plans = parse_plan_lines(lines)
        if "whole" not in plans:
            record(section, fname, CNR, "no whole-plan line")
            continue
        base = fingerprint_fields(plans["whole"])
        for p in plan_list:
            if p not in plans:
                record(section, f"{fname} {p}", CNR, "no output line")
                continue
            ok = fingerprint_fields(plans[p]) == base
            if p.startswith("splitfile:"):
                label = "splitfile:" + os.path.basename(p).split(".")[-2]
            elif p.startswith("split:"):
                label = f"interrupt-split:{mid}"
            else:
                label = p
            record(section, f"{fname} {label} == whole", PASS if ok else FAIL,
                   "" if ok else f"whole={base} plan={fingerprint_fields(plans[p])}")


# ---------------------------------------------------------------- corpus

def split_cuts(data, kind):
    n = len(data)
    cuts = set()
    for i, b in enumerate(data):
        if kind == "command" and b in (0x21, 0x7C):  # '!' and '|'
            cuts.update(c for c in (i + 1, i + 2) if 0 < c < n)
        elif kind == "param" and b == 0x7C:  # inside the first two-digit parameter after '|'
            cuts.update(c for c in (i + 2, i + 3, i + 4) if 0 < c < n)
        elif kind == "esc" and b == 0x1B:  # inside an ESC [ sequence
            cuts.update(c for c in (i + 1, i + 2) if 0 < c < n)
        elif kind == "digit" and chr(b).isalnum() and i + 1 < n and chr(data[i + 1]).isalnum():
            cuts.add(i + 1)  # inside a multi-character token: multi-digit base-36 parameter or word
    return sorted(cuts)


def write_cuts(path, cuts):
    with open(path, "w", encoding="ascii") as f:
        for c in cuts:
            f.write(f"{c}\n")


def check_corpus(harness, corpus, workdir):
    section = "corpus"
    files = sorted(f for f in os.listdir(corpus) if f.upper().endswith(".RIP"))
    if not files:
        record(section, "corpus population", CNR, f"no .RIP files in {corpus}")
        return
    print(f"  corpus population: {len(files)} .RIP files (os.listdir, suffix .RIP)")
    cutdir = os.path.join(workdir, "cuts")
    os.makedirs(cutdir, exist_ok=True)
    total_checks = 0
    for fname in files:
        path = os.path.join(corpus, fname)
        data = open(path, "rb").read()
        n = len(data)
        mid = data.find(b"|", n // 2)
        mid = (mid + 2) if mid >= 0 else n // 2  # interruption point: inside a command
        mid = min(mid, n)
        plan_list = list(CORPUS_PLANS) + [f"reset-after:{mid}", f"split:{mid}"]
        for kind in ("command", "param", "esc", "digit"):
            cpath = os.path.join(cutdir, f"{fname}.{kind}.txt").replace("\\", "/")
            write_cuts(cpath, split_cuts(data, kind))
            plan_list.append(f"splitfile:{cpath}")
        lines, err = harness_lines(harness, ["--plans", ";".join(["whole"] + plan_list), path])
        if err:
            record(section, fname, CNR, err)
            continue
        plans = parse_plan_lines(lines)
        if "whole" not in plans:
            record(section, fname, CNR, "no whole-plan line")
            continue
        base = fingerprint_fields(plans["whole"])
        for p in plan_list:
            total_checks += 1
            if p not in plans:
                record(section, f"{fname} {p}", CNR, "no output line")
                continue
            label = p
            if p.startswith("splitfile:"):
                label = "splitfile:" + os.path.basename(p).split(".")[-2]
            if p.startswith("reset-after:"):
                label = f"reset-after:{mid}"
            if p.startswith("split:"):
                label = f"interrupt-split:{mid}"
            ok = fingerprint_fields(plans[p]) == base
            record(section, f"{fname} {label} == whole", PASS if ok else FAIL,
                   "" if ok else f"whole={base} plan={fingerprint_fields(plans[p])}")
    print(f"  corpus checks run: {total_checks}")


def render_png(harness, corpus, names, outdir):
    os.makedirs(outdir, exist_ok=True)
    for name in names:
        path = os.path.join(corpus, name)
        lines, err = harness_lines(harness, ["--dump", outdir, path])
        if err:
            print(f"  COULD-NOT-RUN render {name}: {err}")
            continue
        ppm = os.path.join(outdir, name + ".ppm")
        ppm_to_png(ppm, os.path.join(outdir, name + ".png"))
        os.remove(ppm)
        print(f"  rendered {os.path.join(outdir, name + '.png')}")


# ---------------------------------------------------------------- golden

def check_golden(harness, corpus):
    section = "golden"
    golden = os.path.join(HERE, "golden-somerips.tsv")
    chk = os.path.join(HERE, "check_golden.py")
    p = run([sys.executable, "-I", chk, harness, corpus, golden])
    summary = [ln for ln in p.stdout.splitlines() if ln.startswith("PASS ")]
    if not summary:
        record(section, "golden manifest", CNR, p.stdout[-300:] + p.stderr[-300:])
        return
    m = re.match(r"PASS (\d+)\s+FAIL (\d+)\s+COULD-NOT-RUN (\d+)", summary[-1])
    npass, nfail, ncnr = map(int, m.groups())
    print(f"  golden rows: PASS {npass} FAIL {nfail} COULD-NOT-RUN {ncnr}")
    record(section, "golden manifest (33 rows, derived by check_golden.py)",
           PASS if (p.returncode == 0 and nfail == 0 and ncnr == 0) else (CNR if ncnr else FAIL),
           summary[-1])
    # Order independence: the golden set rendered forward and reversed in one process each must agree
    # row by row. Before the F-ARENA fix this failed, because earlier streams exhausted the arena.
    names = []
    with open(golden, encoding="utf-8") as f:
        for ln in f:
            cols = ln.rstrip("\n").split("\t")
            if len(cols) == 6 and not ln.startswith("#") and cols[0] != "input_sha256":
                names.append(cols[1])
    paths = [os.path.join(corpus, n) for n in names]
    fwd, e1 = harness_lines(harness, ["--plans", "whole"] + paths)
    rev, e2 = harness_lines(harness, ["--plans", "whole"] + paths[::-1])
    if e1 or e2:
        record(section, "golden order independence", CNR, e1 or e2)
    else:
        # Key by file name (the plan is always "whole" here).
        fmap, rmap = {}, {}
        for ln in fwd:
            m = LINE_RE.match(ln)
            if m:
                fmap[m.group(1)] = fingerprint_fields(parse_plan_lines([ln])["whole"])
        for ln in rev:
            m = LINE_RE.match(ln)
            if m:
                rmap[m.group(1)] = fingerprint_fields(parse_plan_lines([ln])["whole"])
        for n in names:
            ok = n in fmap and n in rmap and fmap[n] == rmap[n]
            record(section, f"{n} forward == reversed order", PASS if ok else FAIL,
                   "" if ok else f"forward={fmap.get(n)} reversed={rmap.get(n)}")
    # Planted row: the checker must fail.
    p2 = run([sys.executable, "-I", chk, harness, corpus, golden, "--expect-wrong-hash"])
    detected = p2.returncode == 0 and "FAIL 1" in p2.stdout
    record("selftest", "golden checker with planted wrong hash -> DETECTED", PASS if detected else FAIL,
           p2.stdout.strip().splitlines()[-1] if p2.stdout.strip() else p2.stderr[-200:])


# ---------------------------------------------------------------- self-tests

def selftest_planted_expectations(harness, fixdir):
    section = "selftest"
    # A planted wrong expectation on a real shape pixel: the comparison must FAIL.
    path = os.path.join(fixdir, "shapes.rip")
    lines, err = harness_lines(harness, ["--plans", "whole", "--probe", "30,34", path])
    if err:
        record(section, "planted shape expectation", CNR, err)
        return
    got = parse_plan_lines(lines)["whole"]["probe"].split(":")[1]
    planted = 245  # the true value is 244
    record(section, "planted shape expectation (30,34)==245 -> DETECTED",
           PASS if got != str(planted) else FAIL, f"harness value {got}, planted {planted}")
    # A planted extra unit in the framebuffer model: the exact comparison must FAIL.
    dumpdir = os.path.join(fixdir, "dump")
    fb, err = dump_frame(harness, os.path.join(fixdir, "pixels-4096.rip"), dumpdir)
    if err:
        record(section, "planted model (+1 unit) -> DETECTED", CNR, err)
        return
    wrong = expected_fb(synth.pixel_stream(4096)[1], planted_extra=1)
    record(section, "planted model (+1 unit) -> DETECTED", PASS if fb != wrong else FAIL,
           "comparison distinguishes the planted model" if fb != wrong else "planted model matched")


def build_mutant(build_script, name, source, workdir):
    """Compile a harness whose feed loop is `source`. Returns the exe path or None."""
    src = os.path.join(workdir, f"mutant-{name}.c")
    with open(src, "w", encoding="utf-8", newline="\n") as f:
        f.write(source)
    exe = os.path.join(workdir, f"harness-{name}.exe")
    env = dict(os.environ, FEED_CORE=src.replace("\\", "/"))
    # Launch Git Bash by its full path: a bare "bash" resolves to WSL's bash.exe on this machine.
    p = run([BASH, build_script, exe.replace("\\", "/")], env=env)
    return exe if p.returncode == 0 and os.path.exists(exe) else None


# Planted defects are spliced into the real feed_core.c: the replacement feed_bytes body goes where the
# real one is, so the mutant always tracks the current file (feed_begin and the header stay as they are).
MUTANT_OVER_CHUNK_BODY = '''void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    /* Planted defect: the pre-M3 behaviour. Input longer than FEED_CHUNK is dropped whole. */
    if (n > FEED_CHUNK) return;
    for (size_t i = 0; i < n; i++) rip_process(s, ctx, bytes[i]);
}
'''

MUTANT_BOUNDARY_BYTE_BODY = '''void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    /* Planted defect: the last byte of every internal FEED_CHUNK slice is dropped. */
    size_t off = 0;
    while (off < n) {
        size_t rest = n - off;
        size_t m = rest < FEED_CHUNK ? rest : FEED_CHUNK;
        size_t lim = (off + m < n) ? m - 1 : m;
        for (size_t i = 0; i < lim; i++) rip_process(s, ctx, bytes[off + i]);
        off += m;
    }
}
'''


def mutate_core(body):
    """Return feed_core.c with its feed_bytes() replaced by `body`."""
    core = os.path.join(HERE, "..", "..", "app", "src", "main", "cpp", "feed_core.c")
    src = open(core, encoding="utf-8").read()
    i = src.index("void feed_bytes(")
    j = src.index("void feed_begin(")
    return src[:i] + body + "\n" + src[j:]


def selftest_mutants(harness, build_script, fixdir, corpus, workdir):
    section = "selftest"
    if not build_script:
        record(section, "mutant builds", CNR, "no build script given")
        return
    # Mutant 3: the F-ARENA fix removed (feed_begin no longer rewinds the arena). The same five-stream
    # sequence that exposed the defect must now disagree with a single fresh run.
    core = os.path.join(HERE, "..", "..", "app", "src", "main", "cpp", "feed_core.c")
    src = open(core, encoding="utf-8").read()
    mut_src = src.replace("    psram_arena_reset(&s->psram_arena);\n", "")
    lthouse = os.path.join(corpus, "LTHOUSE.RIP")
    m3 = build_mutant(build_script, "no-arena-rewind", mut_src, workdir) if mut_src != src else None
    if mut_src == src:
        record(section, "no-arena-rewind mutant source edit", FAIL, "rewind line not found in feed_core.c")
    elif not m3:
        record(section, "no-arena-rewind mutant builds", CNR, "build failed")
    elif not os.path.exists(lthouse):
        record(section, "no-arena-rewind mutant on LTHOUSE sequence", CNR, "LTHOUSE.RIP not in corpus")
    else:
        lines, err = harness_lines(m3, ["--plans", "whole;byte;fixed:1;fixed:2;fixed:3", lthouse])
        if err:
            record(section, "no-arena-rewind mutant -> DETECTED", CNR, err)
        else:
            pl = parse_plan_lines(lines)
            detected = fingerprint_fields(pl["fixed:3"]) != fingerprint_fields(pl["whole"])
            record(section, "no-arena-rewind mutant (fixed:3 after four streams vs whole) -> DETECTED",
                   PASS if detected else FAIL, "fingerprints differ" if detected else "mutant not detected")
    # Mutant 1: over-limit input dropped (the original M3 defect). Boundary check must FAIL at 8193.
    m1 = build_mutant(build_script, "over-chunk", mutate_core(MUTANT_OVER_CHUNK_BODY), workdir)
    if not m1:
        record(section, "mutant over-chunk builds", CNR, "build failed")
    else:
        want = expected_fb(synth.pixel_stream(8193)[1])
        fb, err = dump_frame(m1, os.path.join(fixdir, "pixels-8193.rip"), os.path.join(fixdir, "dump"))
        if err:
            record(section, "over-chunk mutant on 8193 -> DETECTED", CNR, err)
        else:
            record(section, "over-chunk mutant on pixels-8193 -> DETECTED", PASS if fb != want else FAIL,
                   "framebuffer differs from model" if fb != want else "mutant not detected")
        fb, err = dump_frame(m1, os.path.join(fixdir, "pixels-8192.rip"), os.path.join(fixdir, "dump"))
        want8192 = expected_fb(synth.pixel_stream(8192)[1])
        record(section, "over-chunk mutant on pixels-8192 unchanged (control)",
               PASS if (not err and fb == want8192) else (CNR if err else FAIL),
               "" if (not err and fb == want8192) else "control changed")
    # Mutant 2: last byte of each internal slice dropped. Fragmentation (whole vs byte) must FAIL.
    m2 = build_mutant(build_script, "boundary-byte", mutate_core(MUTANT_BOUNDARY_BYTE_BODY), workdir)
    if not m2:
        record(section, "mutant boundary-byte builds", CNR, "build failed")
    else:
        lines, err = harness_lines(m2, ["--plans", "whole;byte", os.path.join(fixdir, "pixels-8193.rip")])
        if err:
            record(section, "boundary-byte mutant -> DETECTED", CNR, err)
        else:
            pl = parse_plan_lines(lines)
            detected = fingerprint_fields(pl["whole"]) != fingerprint_fields(pl["byte"])
            record(section, "boundary-byte mutant (whole vs byte on pixels-8193) -> DETECTED",
                   PASS if detected else FAIL, "fingerprints differ" if detected else "mutant not detected")
    # Mutant 4: loses a byte across a call boundary between alphanumerics. Only the split plan can see it.
    # Control: the real feed loop must agree with whole on the same cuts.
    m4 = build_mutant(build_script, "digit-cross-call",
                      mutate_core(MUTANT_DIGIT_CROSS_CALL_BODY).replace(
                          '#include "drawing.h"', '#include <ctype.h>\n#include "drawing.h"', 1), workdir)
    if not m4:
        record(section, "mutant digit-cross-call builds", CNR, "build failed")
    elif not os.path.exists(lthouse):
        record(section, "digit-cross-call mutant on BILL cuts", CNR, "corpus file not present")
    else:
        bill = os.path.join(corpus, "BILL.RIP")
        if not os.path.exists(bill):
            bill = lthouse
        dcut = os.path.join(workdir, "digit-cuts-mutant.txt").replace("\\", "/")
        with open(bill, "rb") as f:
            write_cuts(dcut, split_cuts(f.read(), "digit"))
        plan = f"splitfile:{dcut}"
        lines, err = harness_lines(m4, ["--plans", f"whole;{plan}", bill])
        if err:
            record(section, "digit-cross-call mutant -> DETECTED", CNR, err)
        else:
            pl = parse_plan_lines(lines)
            detected = fingerprint_fields(pl[plan]) != fingerprint_fields(pl["whole"])
            record(section, "digit-cross-call mutant (digit splitfile vs whole) -> DETECTED",
                   PASS if detected else FAIL, "fingerprints differ" if detected else "mutant not detected")
        lines, err = harness_lines(harness, ["--plans", f"whole;{plan}", bill])
        if err:
            record(section, "digit-cross-call control (real feed loop, digit splitfile) == whole", CNR, err)
        else:
            pl = parse_plan_lines(lines)
            ok = fingerprint_fields(pl[plan]) == fingerprint_fields(pl["whole"])
            record(section, "digit-cross-call control (real feed loop, digit splitfile) == whole",
                   PASS if ok else FAIL, "" if ok else "real loop differs on digit cuts")


# Planted defect that only a split between two feed_bytes() calls can expose: the first byte of a call is
# lost when the previous call ended with an alphanumeric and this one starts with one. Within-call
# boundaries are untouched, so the boundary and whole-vs-byte checks cannot see it; the digit-split plan can.
MUTANT_DIGIT_CROSS_CALL_BODY = '''void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    static uint8_t prev = 0;
    size_t start = 0;
    if (n > 0 && isalnum(prev) && isalnum(bytes[0])) start = 1;
    if (n > 0) prev = bytes[n - 1];
    size_t off = 0;
    while (off < n) {
        size_t rest = n - off;
        size_t m = rest < FEED_CHUNK ? rest : FEED_CHUNK;
        size_t s0 = off == 0 ? start : 0;
        for (size_t i = s0; i < m; i++) rip_process(s, ctx, bytes[off + i]);
        off += m;
    }
}
'''


# ---------------------------------------------------------------- main

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--harness", required=True)
    ap.add_argument("--corpus", required=True)
    ap.add_argument("--work", required=True)
    ap.add_argument("--build-script", default=os.path.join(HERE, "build_harness.sh"))
    ap.add_argument("--png-dir")
    ap.add_argument("--png-corpus", nargs="*", default=[])
    ap.add_argument("--png-synth-dir")
    ap.add_argument("--skip-corpus", action="store_true")
    ap.add_argument("--bash", help="Git Bash path (default: shutil.which('bash'))")
    args = ap.parse_args()
    global BASH
    if args.bash:
        BASH = args.bash

    os.makedirs(args.work, exist_ok=True)
    fixdir = os.path.join(args.work, "fixtures")
    if os.path.isdir(fixdir):
        shutil.rmtree(fixdir)
    synth.write_all(fixdir)
    os.makedirs(os.path.join(fixdir, "dump"), exist_ok=True)
    print(f"harness: {args.harness}")
    print(f"corpus:  {args.corpus}")
    print("== boundary")
    check_boundary(args.harness, fixdir)
    print("== shapes")
    check_shapes(args.harness, fixdir)
    print("== splits (synthetic)")
    check_synthetic_splits(args.harness, fixdir, args.work)
    if not args.skip_corpus:
        print("== corpus")
        check_corpus(args.harness, args.corpus, args.work)
    print("== golden")
    check_golden(args.harness, args.corpus)
    print("== selftest")
    selftest_planted_expectations(args.harness, fixdir)
    selftest_mutants(args.harness, args.build_script, fixdir, args.corpus, args.work)
    if args.png_synth_dir:
        print("== png (synthetic)")
        render_png(args.harness, fixdir, ["shapes.rip", "pixels-8193.rip", "mixed-ansi.rip"], args.png_synth_dir)
    if args.png_dir and args.png_corpus:
        print("== png (corpus, scratch only)")
        render_png(args.harness, args.corpus, args.png_corpus, args.png_dir)

    print("== totals (counted from RESULTS in this run)")
    sections = sorted({r[0] for r in RESULTS})
    for s in sections:
        rs = [r for r in RESULTS if r[0] == s]
        c = {v: sum(1 for r in rs if r[2] == v) for v in (PASS, FAIL, CNR)}
        print(f"  {s}: PASS {c[PASS]} FAIL {c[FAIL]} COULD-NOT-RUN {c[CNR]}  (checks {len(rs)})")
    c = {v: sum(1 for r in RESULTS if r[2] == v) for v in (PASS, FAIL, CNR)}
    print(f"  ALL: PASS {c[PASS]} FAIL {c[FAIL]} COULD-NOT-RUN {c[CNR]}  (checks {len(RESULTS)})")
    return 0 if (c[FAIL] == 0 and c[CNR] == 0) else 1


if __name__ == "__main__":
    sys.exit(main())
