#!/usr/bin/env python3
"""Per-artifact evidence level, derived from the survey files, split by role (release-runtime vs everything else).
Levels: SIG-APPROVED (publisher signature by a key in trusted-keys.json for an approved group),
        SIG-UNVERIFIED-KEY (signed, but the key is not confirmed from a publisher-controlled source: checksum-only in practice),
        UNSIGNED (no .asc on the serving repository).  Orthogonal checksum level: SIDECAR-SHA256 / SIDECAR-SHA1 / LOCAL-ONLY.
Usage: python -I evidence_levels.py --sbom docs/release/sbom.cdx.json --sigsurvey ... --sidecars ... --spec trusted-keys.json"""
import argparse, json, re, collections

def main():
    a = argparse.ArgumentParser()
    for k in ("sbom", "sigsurvey", "sidecars", "spec"): a.add_argument("--" + k, required=True)
    o = a.parse_args()
    spec = json.load(open(o.spec))
    ap = [(set(k["signing_subkeys"]), [g if g.startswith("^") else re.escape(g) for g in k["groups"]]) for k in spec["keys"]]
    inapk = {}
    for c in json.load(open(o.sbom))["components"]:
        if "purl" in c and c["purl"].startswith("pkg:maven"):
            p = {x["name"]: x["value"] for x in c["properties"]}
            inapk[f'{c["group"]}:{c["name"]}:{c["version"]}'] = p["ripley:in-apk"] == "true"
    sc = {(l.split("\t")[0], l.split("\t")[1]): l.split("\t")[2] for l in open(o.sidecars)}
    cnt = collections.Counter()
    for l in open(o.sigsurvey):
        k, n, repo, i, s = l.rstrip("\n").split("\t"); g = k.split(":")[0]
        if i == "NONE": sig = "UNSIGNED"
        elif i.startswith("ERR"): sig = "SIG-ERROR"
        elif any((f == i or (len(i) == 16 and f.endswith(i))) and any(re.fullmatch(p, g) for p in pats) for f, pats in ap for f in f): sig = "SIG-APPROVED"
        else: sig = "SIG-UNVERIFIED-KEY"
        cnt[("release-runtime" if inapk.get(k) else "other", sig, sc.get((k, n), "?"))] += 1
    tot = collections.Counter()
    for (r, s, c), n in sorted(cnt.items()):
        print(f"{r:16} {s:20} {c:15} {n}"); tot[(r, s)] += n
    print()
    for (r, s), n in sorted(tot.items()): print(f"TOTAL {r:16} {s:20} {n}")
    print("TOTAL artifacts", sum(cnt.values()))

if __name__ == "__main__":
    main()
