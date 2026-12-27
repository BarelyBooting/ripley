"""Per-string widths and anchors: host harness against RIPterm 1.54 captures (second batch, 2026-12-06).

Usage: python -I compare_strings.py <harness.exe> <captures-dir> [--out DIR] [--tol-pct N] [--tol-px N] [--tsv FILE]

<captures-dir> holds RIPterm captures named after the P1 documents (P1-size1-f01-05.png ...), kept
outside the repository. Documents are regenerated here with gen_batch2_docs.py. For each stroke font
and size 1 or 4 it measures, in the capture and in the host render of the same document:
  UC  = 'ABCDEFGHIJKLMNOP' ink x extent        DIG = '0123456789' ink x extent
  LC  = 'abcdefghijklmnop' ink x extent        H, p = single glyph ink top offset from the anchor and height
Rows are y-scaled by 8/7 on the host side (ripscrip.c scale_y). A string width differs by more than
max(3 px, 2 percent of the reference) -> FAIL (8 percent before 2026-12-27, issue #3). Missing capture -> COULD-NOT-RUN (never a pass).
Lines are PASS / DOCUMENTED / FAIL / COULD-NOT-RUN; exit 1 on any FAIL. DOCUMENTED (2026-12-27) is never counted as a pass: the
faces in APPROXIMATE keep earlier, approximate widths on purpose (see MEASURED in tools/riplib-standin/gen_standin_data.py);
beyond 9 percent they fail as well.
"""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from strings_common import scale_y, render_host, read_png, write_doc
import gen_batch2_docs as G

# (document, fonts, size, row-1 tops, step, kind). kind P: UC 16 capitals, DIG 10 digits, LC 16 lowercase
# (row 1 at top, row 2 at top + step); the size-4 P documents saturate the 326 px column and are not used.
# kind R: UC 8 capitals + DIG 5 digits on row 1, LC 8 lowercase on row 2 at top + step.
APPROXIMATE = {1, 3, 4, 6, 7, 8}   # Triplex, Sans, Gothic, Simplex, Triplex Script, Complex
DOCS = [
    ("P1-size1-f01-05", [1, 2, 3, 4, 5], 1, [8, 64, 120, 176, 232], 18, "P"),
    ("P1-size1-f06-09", [6, 7, 8, 9], 1, [8, 64, 120, 176], 18, "P"),
    ("P1-size1-f10", [10], 1, [8], 34, "P"),
    ("R1-size4-f01-04", [1, 2, 3, 4], 4, [6, 90, 174, 258], 40, "R"),
    ("R1-size4-f05-08", [5, 6, 7, 8], 4, [6, 90, 174, 258], 40, "R"),
    ("R1-size4-f09-10", [9, 10], 4, [6, 142], 66, "R"),
]
NAMES = {1: "Triplex", 2: "Small", 3: "Sans", 4: "Gothic", 5: "Script", 6: "Simplex", 7: "TriplexScr",
         8: "Complex", 9: "European", 10: "Bold"}


def cluster(img, x0, x1, y0, y1, maxgap=24):
    """Ink bounding box of the first horizontal cluster of ink columns in the band: columns more than
    maxgap apart end the cluster (drops the descender of the previous block's 'p' that leaks in)."""
    b = img.bbox(x0, x1, y0, y1)
    if b is None:
        return None
    cols = [x for x in range(x0, x1) if img.bbox(x, x + 1, y0, y1)]
    end = cols[0]
    for x in cols[1:]:
        if x - end > maxgap:
            break
        end = x
    return img.bbox(cols[0], end + 1, y0, y1)


def measure(img, host, f, size, top, step):
    r1, r2, r3 = top, top + step, top + 2 * step
    sy = (lambda y: scale_y(y)) if host else (lambda y: y)
    out = {}
    out["UC"] = cluster(img, 8, 326, sy(r1), sy(r2))
    out["DIG"] = cluster(img, 326, 640, sy(r1), sy(r2))
    if size == 1 and f <= 8 and f != 2:      # rows of the lowercase line only: the row above and the 'p' below reach into the band
        r2, r3 = r2 + 7, r2 + 20
    out["LC"] = cluster(img, 8, 326, sy(r2), sy(r3))
    return out


def main():
    harness, capdir = sys.argv[1], sys.argv[2]
    args = sys.argv[3:]
    out = os.environ.get("RIPLEY_SCRATCH", "build/scratch/ripley-render") + "/strings"
    tol_pct, tol_px, tsv = 2.0, 3, None
    if "--out" in args:
        out = args[args.index("--out") + 1]
    if "--tol-pct" in args:
        tol_pct = float(args[args.index("--tol-pct") + 1])
    if "--tol-px" in args:
        tol_px = int(args[args.index("--tol-px") + 1])
    if "--tsv" in args:
        tsv = args[args.index("--tsv") + 1]
    docdir = os.path.join(out, "docs")
    G.main(docdir)
    counts = {"PASS": 0, "DOCUMENTED": 0, "FAIL": 0, "COULD-NOT-RUN": 0}
    rows = []
    for name, fonts, size, tops, step, kind in DOCS:
        cap = os.path.join(capdir, name + ".png")
        if not os.path.exists(cap):
            for f in fonts:
                counts["COULD-NOT-RUN"] += 1
                print(f"COULD-NOT-RUN font {f} size {size}: no capture {name}.png")
            continue
        ref = read_png(cap)
        host = render_host(harness, os.path.join(out, "host"), os.path.join(docdir, name + ".rip"))
        for f, top in zip(fonts, tops):
            r = measure(ref, False, f, size, top, step)
            h = measure(host, True, f, size, top, step)
            bad, line, skipped, near = [], [], [], True
            for k in ("UC", "DIG", "LC"):
                if r[k] is None or h[k] is None:
                    near = False
                    bad.append(f"{k}: ink missing (ref {r[k] is not None}, host {h[k] is not None})")
                    continue
                rw, hw = r[k][1] - r[k][0] + 1, h[k][1] - h[k][0] + 1
                line.append(f"{k} ref {rw:3d} host {hw:3d}")
                rows.append((f, size, k, rw, hw))
                if max(r[k][1], h[k][1]) >= 324 and k != "DIG" or max(r[k][1], h[k][1]) >= 636:
                    skipped.append(k)       # touches the column limit or the screen edge: a lower bound only
                    continue
                if abs(hw - rw) > max(tol_px, tol_pct / 100.0 * rw):
                    bad.append(f"{k} width host {hw} vs ref {rw}")
                    near = near and abs(hw - rw) <= 0.09 * rw
            status = ("DOCUMENTED" if near and f in APPROXIMATE else "FAIL") if bad else "PASS"
            counts[status] += 1
            note = ("   [saturated, not compared: " + ",".join(skipped) + "]") if skipped else ""
            print(f"{status} font {f:2d} {NAMES[f]:10s} size {size} ({kind}): " + "; ".join(line) + ("   <- " + "; ".join(bad) if bad else "") + note)
    print(f"PASS {counts['PASS']}  DOCUMENTED {counts['DOCUMENTED']}  FAIL {counts['FAIL']}  COULD-NOT-RUN {counts['COULD-NOT-RUN']}")
    if tsv:
        with open(tsv, "w") as fh:
            fh.write("font\tsize\tstring\tref_w\thost_w\n")
            for r in rows:
                fh.write("\t".join(map(str, r)) + "\n")
    return 1 if counts["FAIL"] else 0


if __name__ == "__main__":
    sys.exit(main())
