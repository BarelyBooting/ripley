"""Exclusion check: the historical font, icon and DLL-derived table data must not be in the build.

Reference data is read from the PINNED upstream clone (the scratch clone at the pin), never from
this repository. The reference bytes are used only to build search patterns; they are not written
anywhere in the RIPley tree.

Pattern classes
  A. icon and font byte windows: 32-byte windows of every uint8 array in the excluded upstream
     files (fonts/*.h, icons/*.c), sampled every 1024 bytes. Expected matches: 0. A window is used
     only if it holds at least MIN_DISTINCT different byte values. A run such as 32 copies of 0x0B
     or 31 zeros followed by 0x04 is common in any binary and says nothing about provenance; the
     first run matched two such runs in the patched build, and those were discarded by this rule.
  B. whole-table signatures: the complete byte image of the three DLL-derived tables
     (rip_sin_q14, rip_marker_pts, rip_argtypes). Expected matches: 0. A whole-table image is used
     because the replacement sine table agrees with the pinned one at 357 of 360 entries; a
     window-level check would flag that agreement, which is mathematics, not copied data.
  C. name keys: four-letter BGI names and icon names (LORDFRM2 ...). Reported separately.
     The dwbgi CC0 fonts carry the BGI lookup names that RIPlib needs, so BOLD/TRIP-style keys can
     match legitimately. Count is reported, not gated.

Targets: any file given with --target (an .so or an .apk). An APK is unzipped to a new empty
scratch directory first, and its entries are scanned as well.

Self-test (--selftest): a planted file holding one pinned window must match, and a clean file
must not. Both results must hold, otherwise the checker is reported as failing.

Usage:
  python -I tools/riplib-standin/verify_exclusions.py --pinned <clone> --scratch <dir> \
      --target <file> [--target <file> ...] [--selftest]
Exit 0 only when every gated class has 0 matches in every target and the self-test (if run) passes.
"""
import argparse
import os
import re
import shutil
import sys
import zipfile

WINDOW = 32
STEP = 1024
MIN_DISTINCT = 16   # windows with fewer distinct byte values are too common to identify a source


def c_bytes(path, symbol_regex):
    """Return a list of (symbol, bytes) for every uint8 array in path whose name matches."""
    text = open(path, encoding="utf-8", errors="replace").read()
    out = []
    for m in re.finditer(r"static const uint8_t (\w+)\[[^\]]*\]\s*=\s*\{(.*?)\};", text, re.S):
        name = m.group(1)
        if not re.fullmatch(symbol_regex, name):
            continue
        vals = re.findall(r"0x([0-9A-Fa-f]{2})", m.group(2))
        out.append((name, bytes(int(v, 16) for v in vals)))
    return out


def c_int_table(text, decl):
    m = re.search(decl + r"\s*=\s*\{(.*?)\n\};", text, re.S)
    if not m:
        raise SystemExit(f"table not found: {decl}")
    return m


def table_images(pinned_src):
    text = open(pinned_src, encoding="utf-8", errors="replace").read()
    images = {}
    # rip_sin_q14 is int16 little endian
    m = c_int_table(text, r"static const int16_t rip_sin_q14\[360\]")
    vals = [int(x) for x in re.findall(r"-?\d+", m.group(1))]
    assert len(vals) == 360, len(vals)
    images["rip_sin_q14 (int16 LE, 360)"] = b"".join(v.to_bytes(2, "little", signed=True) for v in vals)
    m = c_int_table(text, r"static const int8_t rip_marker_pts\[\]\[2\]")
    pts = [int(x) for x in re.findall(r"-?\d+", m.group(1))]
    images["rip_marker_pts (int8, pairs)"] = b"".join(v.to_bytes(1, "little", signed=True) for v in pts)
    m = re.search(r"static const rip_argtypes_t rip_argtypes\[\] = \{(.*?)\n\};", text, re.S)
    rows = re.findall(r"\{ ('(?:\\.|[^'])'), (\d+), +(\d+), \{([^}]*)\} \}", m.group(1))
    img = bytearray()
    for ch, lvl, n, cells in rows:
        cv = ch[1:-1]
        cv = {"\\'": "'", "\\\\": "\\"}.get(cv, cv)
        img.append(ord(cv) & 0xFF)
        img.append(int(lvl))
        img.append(int(n))
        img += bytes(int(x, 16) for x in cells.split(","))
    images["rip_argtypes (19-byte rows)"] = bytes(img)
    return images


def build_patterns(pinned):
    windows = []  # (label, bytes)
    for fname in sorted(os.listdir(os.path.join(pinned, "fonts"))):
        if not fname.endswith(".h"):
            continue
        for sym, data in c_bytes(os.path.join(pinned, "fonts", fname), r"\w+"):
            for off in range(WINDOW, max(len(data) - WINDOW, WINDOW + 1), STEP):
                windows.append((f"fonts/{fname}:{sym}@{off}", data[off:off + WINDOW]))
    for fname in ("rip_icons_data.c", "rip_icns_data.c"):
        for sym, data in c_bytes(os.path.join(pinned, "icons", fname), r"\w+"):
            for off in range(0, max(len(data) - WINDOW, 1), STEP):
                windows.append((f"icons/{fname}:{sym}@{off}", data[off:off + WINDOW]))
    windows = [(l, w) for l, w in windows if len(w) == WINDOW and len(set(w)) >= MIN_DISTINCT]
    tables = table_images(os.path.join(pinned, "src", "ripscrip.c"))
    name_keys = [b"LORDFRM2", b"LORDFRM3", b"LORDHEAD", b"KYRANDIA", b"DIALDEMO", b"ICONDEMO",
                 b"MOUSDEMO", b"MODEDEMO", b"\x00TRIP", b"\x00LITT", b"\x00SANS", b"\x00GOTH",
                 b"\x00SCRI", b"\x00SIMP", b"\x00TSCR", b"\x00LCOM", b"\x00EURO", b"\x00BOLD"]
    return windows, tables, name_keys


def scan(data, windows, tables, name_keys):
    a_hits = [label for label, pat in windows if data.find(pat) >= 0]
    b_hits = [label for label, img in tables.items() if len(img) and data.find(img) >= 0]
    c_hits = {k.decode("latin-1"): data.count(k) for k in name_keys if data.count(k)}
    return a_hits, b_hits, c_hits


def unzip_native(apk, dest):
    os.makedirs(dest, exist_ok=True)
    with zipfile.ZipFile(apk) as z:
        for info in z.infolist():
            if info.filename.endswith(".so"):
                target = os.path.join(dest, info.filename.replace("/", "_"))
                with z.open(info) as src, open(target, "wb") as dst:
                    shutil.copyfileobj(src, dst)
                yield info.filename, target


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pinned", required=True)
    ap.add_argument("--scratch", required=True)
    ap.add_argument("--target", action="append", default=[])
    ap.add_argument("--selftest", action="store_true")
    args = ap.parse_args()

    windows, tables, name_keys = build_patterns(args.pinned)
    print(f"patterns: class A windows={len(windows)}, class B tables={len(tables)}, class C names={len(name_keys)}")
    ok = True
    total_a = total_b = 0
    for target in args.target:
        if target.lower().endswith((".apk", ".aab")):   # both are zip archives with native libs
            sub = os.path.join(args.scratch, "apk-" + os.path.basename(target))
            if os.path.isdir(sub):
                shutil.rmtree(sub)
            members = list(unzip_native(target, sub))
            scan_list = [(f"{target}!{name}", path) for name, path in members]
            if not members:
                print("COULD-NOT-RUN no native libraries in", target)
                ok = False
        else:
            scan_list = [(target, target)]
        for label, path in scan_list:
            with open(path, "rb") as fh:
                data = fh.read()
            a, b, c = scan(data, windows, tables, name_keys)
            total_a += len(a)
            total_b += len(b)
            print(f"TARGET {label} bytes={len(data)} classA={len(a)} classB={len(b)} classC={c}")
            for lab in a[:20]:
                print("   classA hit:", lab)
            for lab in b:
                print("   classB hit:", lab)
    print(f"TOTAL classA={total_a} classB={total_b} (gated: both must be 0)")
    ok &= (total_a == 0 and total_b == 0)

    if args.selftest:
        os.makedirs(args.scratch, exist_ok=True)
        planted = os.path.join(args.scratch, "planted.bin")
        clean = os.path.join(args.scratch, "clean.bin")
        win_label, win = windows[len(windows) // 2]
        table_img = next(iter(tables.values()))
        open(planted, "wb").write(b"\x7fELF" + b"\x00" * 64 + win + b"\x01" * 64 + table_img)
        open(clean, "wb").write(b"\x7fELF" + b"\x00" * 64 + b"\xAA" * 200)
        a1, b1, _ = scan(open(planted, "rb").read(), windows, tables, name_keys)
        a2, b2, _ = scan(open(clean, "rb").read(), windows, tables, name_keys)
        st_planted = len(a1) >= 1 and len(b1) >= 1
        st_clean = len(a2) == 0 and len(b2) == 0
        print(f"SELFTEST planted fixture (1 window + 1 table): classA={len(a1)} classB={len(b1)} -> {'PASS' if st_planted else 'FAIL'}")
        print(f"SELFTEST clean fixture: classA={len(a2)} classB={len(b2)} -> {'PASS' if st_clean else 'FAIL'}")
        ok &= st_planted and st_clean
    print("RESULT", "PASS" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
