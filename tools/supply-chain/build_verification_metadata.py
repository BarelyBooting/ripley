#!/usr/bin/env python3
"""Derive a candidate gradle/verification-metadata.xml from the committed one plus facts, never from Gradle's own rewrite.

  * keeps every sha256 entry (value and origin text unchanged) EXCEPT, with --drop-signed, the entries of artifacts whose
    publisher signature was issued by a key in the approved list (trusted-keys.json) for an approved group; those are then
    verified by signature alone (a checksum entry would let Gradle accept the artifact without checking the signature if
    Gradle's checksum-first order applies; see docs/release/SUPPLY-CHAIN.md for the measured behaviour);
  * writes verify-signatures true, keyring-format armored, key-servers disabled and a <trusted-keys> block from the approved list;
  * optional --rename-ui-test applies the rename proposed in docs/D-020-DEPENDENCY-VERIFICATION.md (measured to be WRONG, see SUPPLY-CHAIN-STATUS.md).
Inputs: --sigsurvey (tools/supply-chain/survey_signatures.py output). Line-based, relies on Gradle's regular 3-space layout."""
import argparse, json, re

def approved(spec):
    out = []
    for k in spec["keys"]:
        pats = [(g if g.startswith("^") else re.escape(g)) for g in k["groups"]]
        out.append((set(k["signing_subkeys"]), pats))
    return out

def covered(group, issuer, ap):
    for fps, pats in ap:
        if any(f == issuer or (len(issuer) == 16 and f.endswith(issuer)) for f in fps) and any(re.fullmatch(p, group) for p in pats):
            return True
    return False

def main():
    a = argparse.ArgumentParser()
    a.add_argument("--metadata", required=True); a.add_argument("--sigsurvey", required=True); a.add_argument("--spec", required=True)
    a.add_argument("--out", required=True); a.add_argument("--drop-signed", action="store_true"); a.add_argument("--rename-ui-test", action="store_true")
    a.add_argument("--no-signatures", action="store_true", help="keep verify-signatures false (checksum-only variant)")
    o = a.parse_args()
    spec = json.load(open(o.spec)); ap = approved(spec)
    iss = {}
    for l in open(o.sigsurvey):
        k, n, repo, i, s = l.rstrip("\n").split("\t"); iss[(k, n)] = i
    src = open(o.metadata, encoding="utf-8").read().splitlines()
    out, i, dropped, kept, comp_hdr = [], 0, 0, 0, None
    # configuration block
    cfg = ["   <configuration>", "      <verify-metadata>true</verify-metadata>",
           "      <verify-signatures>%s</verify-signatures>" % ("false" if o.no_signatures else "true")]
    if not o.no_signatures:
        cfg += ["      <keyring-format>armored</keyring-format>", "      <key-servers enabled=\"false\"/>", "      <trusted-keys>"]
        for k in spec["keys"]:
            for fp in k["signing_subkeys"]:
                cfg.append('         <trusted-key id="%s">' % fp)
                for g in k["groups"]:
                    rx = g.startswith("^")
                    cfg.append('            <trusting group="%s"%s/>' % (g, ' regex="true"' if rx else ""))
                cfg.append("         </trusted-key>")
        cfg.append("      </trusted-keys>")
    cfg.append("   </configuration>")
    state = "pre"; buf = []
    while i < len(src):
        l = src[i]
        if state == "pre":
            if l.strip() == "<configuration>":
                while src[i].strip() != "</configuration>": i += 1
                out += cfg; i += 1; continue
            out.append(l); i += 1
            if l.strip() == "<components>": state = "comps"
            continue
        m = re.match(r'      <component group="([^"]+)" name="([^"]+)" version="([^"]+)">', l)
        if m:
            key = f"{m.group(1)}:{m.group(2)}:{m.group(3)}"; grp = m.group(1); comp = [l]; arts = []; i += 1
            while src[i].strip() != "</component>":
                m2 = re.match(r'         <artifact name="([^"]+)">', src[i]); blk = [src[i]]; i += 1
                while src[i].strip() != "</artifact>": blk.append(src[i]); i += 1
                blk.append(src[i]); i += 1
                name = m2.group(1)
                if o.rename_ui_test and key.startswith("androidx.compose.ui:ui-test") and name in ("ui-test.aar", "ui-test-junit4.aar"):
                    new = {"ui-test.aar": "ui-test-android-1.13.0.aar", "ui-test-junit4.aar": "ui-test-junit4-android-1.13.0.aar"}[name]
                    blk[0] = blk[0].replace(name, new); name = new
                if (not o.no_signatures) and o.drop_signed and covered(grp, iss.get((key, name), "NONE"), ap):
                    dropped += 1; continue
                kept += 1; arts += blk
            i += 1
            if arts: out += comp + arts + ["      </component>"]
            continue
        out.append(l); i += 1
    open(o.out, "w", encoding="utf-8", newline="\n").write("\n".join(out) + "\n")
    print("artifact entries kept:", kept, "dropped (signature-covered):", dropped)

if __name__ == "__main__":
    main()
