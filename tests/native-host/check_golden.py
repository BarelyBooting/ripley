"""Compare host-harness renders against the regression golden manifest.

Usage: python check_golden.py <harness.exe> <corpus-dir> <golden.tsv> [--expect-wrong-hash]

Exit 0: every listed file matches. Exit 1: a mismatch, a missing input, or a harness failure.
--expect-wrong-hash: plant a wrong expected hash on the first row that PASSES in this run and require the checker
  to FAIL that row. This is the both-ways drive for the guard: a checker that can never fail proves nothing.
  (Corrected 2026-12-13: the plant used to go on row 0 whatever its state, so on a tree where row 0 already
  failed the control went "red" without showing anything. No passing row = COULD-NOT-RUN for the control.)
Results are reported as PASS, FAIL, or COULD-NOT-RUN, kept separate.

Summary (2026-12-13, owner's reporting rule): four separate counts.
  actual passes          hash matches and the row carries no marker
  documented differences hash matches, and the row is marked "# DOCUMENTED DIFFERENCE ...: NAME." (an accepted,
                         owner-ruled difference from RIPterm 1.54; never counted as a pass)
  unresolved failures    hash mismatch, or the row is marked "# KNOWN DEFECT ...: NAME." (our render is pinned as a
                         regression check but is known to be wrong)
  not tested             input missing or no harness output
A marker comment applies to the row named in it. The exit status still follows the hashes only (regression gate).
"""
import re
import hashlib
import os
import subprocess
import sys


MARKS = {}


def load(path):
    rows = []
    for line in open(path, encoding="utf-8"):
        m = re.match(r"# (DOCUMENTED DIFFERENCE|KNOWN DEFECT) [^:]*: (\S+\.RIP)\.", line)
        if m:
            MARKS[m.group(2)] = m.group(1)
        if not line.strip() or line.startswith("#"):
            continue
        sha, name, nbytes, fnv, tx, px = line.rstrip("\n").split("\t")
        rows.append({"sha": sha, "name": name, "bytes": nbytes, "fnv": fnv, "tx": tx, "px": px})
    return rows


def main():
    harness, corpus, golden = sys.argv[1], sys.argv[2], sys.argv[3]
    plant = "--expect-wrong-hash" in sys.argv
    rows = load(golden)
    if not rows:
        print("COULD-NOT-RUN: empty golden manifest")
        return 1
    results = {"PASS": 0, "FAIL": 0, "COULD-NOT-RUN": 0}
    paths = []
    for r in rows:
        p = os.path.join(corpus, r["name"])
        if not os.path.exists(p):
            results["COULD-NOT-RUN"] += 1
            print(f"COULD-NOT-RUN {r['name']}: input not present in corpus")
            continue
        if hashlib.sha256(open(p, "rb").read()).hexdigest() != r["sha"]:
            results["FAIL"] += 1
            print(f"FAIL {r['name']}: input differs from the manifest")
            continue
        paths.append((r, p))
    proc = subprocess.run([harness] + [p for _, p in paths], capture_output=True, text=True)
    if proc.returncode not in (0, 1):
        print(f"COULD-NOT-RUN: harness exited {proc.returncode}")
        return 1
    got = {}
    for line in proc.stdout.splitlines():
        parts = line.split()
        got[os.path.basename(parts[0])] = parts
    printed = []

    def matches(r, g):
        return g[2] == r["fnv"] and g[3] == r["tx"] and g[-1] == "px=" + r["px"] and g[5] == "1"

    planted = None
    if plant:
        for r, p in paths:
            g = got.get(r["name"])
            if g is not None and matches(r, g) and r["name"] not in MARKS:
                planted = r["name"]
                r["fnv"] = format(int(r["fnv"], 16) ^ 1, "016x")   # one bit off the real pin
                print(f"PLANTED wrong hash on passing row {planted}: expected fnv now {r['fnv']}")
                break
        if planted is None:
            print("COULD-NOT-RUN: negative control: no passing row to plant on")
            return 1
    for r, p in paths:
        g = got.get(r["name"])
        if g is None:
            results["COULD-NOT-RUN"] += 1
            print(f"COULD-NOT-RUN {r['name']}: no harness output")
            continue
        ok = matches(r, g)
        if ok:
            results["PASS"] += 1
        else:
            results["FAIL"] += 1
            printed.append(f"FAIL {r['name']}: got fnv={g[2]} tx={g[3]} {g[-1]} repeat={g[5]}; expected fnv={r['fnv']} tx={r['tx']} px={r['px']}")
            print(printed[-1])
    print(f"PASS {results['PASS']}  FAIL {results['FAIL']}  COULD-NOT-RUN {results['COULD-NOT-RUN']}")
    failed = {l.split()[1].rstrip(":") for l in printed}
    tested = {r["name"] for r, p in paths if got.get(r["name"]) is not None}
    names = [r["name"] for r in rows]
    docd = [n for n in names if n in tested and n not in failed and MARKS.get(n) == "DOCUMENTED DIFFERENCE"]
    unres = [n for n in names if n in failed or (n in tested and MARKS.get(n) == "KNOWN DEFECT")]
    actual = [n for n in names if n in tested and n not in failed and n not in MARKS]
    untested = [n for n in names if n not in tested]
    print(f"SUMMARY actual passes {len(actual)} | documented differences {len(docd)} ({' '.join(docd)}) | "
          f"unresolved failures {len(unres)} ({' '.join(unres)}) | not tested {len(untested)}")
    if plant:
        # The planted row, which passed with its real pin, must now be reported as a FAIL.
        hit = any(line.startswith(f"FAIL {planted}:") for line in printed)
        print(f"NEGATIVE CONTROL {'RED as required' if hit else 'DID NOT GO RED'}: {planted}")
        return 0 if hit else 1
    return 0 if results["FAIL"] == 0 and results["COULD-NOT-RUN"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
