#!/usr/bin/env python3
"""Rewrite the <configuration> block of gradle/verification-metadata.xml from facts, never from Gradle's own rewrite.
Every other byte of the file, all sha256 entries included, stays as it is.

  * trusted-keys: only the keys in trusted-keys.json, for their groups. Each was read from a publisher-controlled source.
  * ignored-keys: every other key that signs one of our artifacts, according to the survey. "Ignored" is Gradle's word for
    "this signature proves nothing to us": the artifact then has to pass its sha256. Never move a key from here to
    trusted-keys.json because a build asks for it; confirm its fingerprint with the publisher first.

Measured with Gradle 9.9.3 (run-verification-experiments.sh): an artifact signed with a trusted key must pass BOTH its
signature and its sha256, and a signature by a key that is neither trusted nor ignored fails the build. Gradle names a key
that is not in the keyring by its last 16 hex digits, so ignored keys are written that way.

Usage: python -I build_verification_metadata.py --metadata gradle/verification-metadata.xml --sigsurvey <survey_signatures.py output>
           --spec trusted-keys.json --out <file> [--unsigned-list <file>]"""
import argparse, json, re


def main():
    a = argparse.ArgumentParser()
    for k in ("metadata", "sigsurvey", "spec", "out"): a.add_argument("--" + k, required=True)
    a.add_argument("--unsigned-list", help="also write the artifacts upstream does not sign")
    o = a.parse_args()
    keys = json.load(open(o.spec, encoding="utf-8"))["keys"]
    trusted = {fp for k in keys for fp in k["signing_subkeys"]}
    rows = [l.rstrip("\n").split("\t") for l in open(o.sigsurvey, encoding="utf-8")]
    bad = [r for r in rows if r[3].startswith("ERR")]
    if bad or not rows: raise SystemExit(f"the survey is empty or has {len(bad)} artifacts it could not read: {bad[:3]}")
    src = open(o.metadata, encoding="utf-8", newline="").read()
    want = {(f"{g}:{n}:{v}", art) for g, n, v, body in re.findall(
        r'<component group="([^"]+)" name="([^"]+)" version="([^"]+)">(.*?)</component>', src, re.S)
        for art in re.findall(r'<artifact name="([^"]+)">', body)}
    if want != {(r[0], r[1]) for r in rows}: raise SystemExit("the survey is not of this metadata file; run survey_signatures.py again")
    ignored = sorted({r[3][-16:] for r in rows if r[3] != "NONE"} - {t[-16:] for t in trusted})

    cfg = ["<configuration>", "      <verify-metadata>true</verify-metadata>", "      <verify-signatures>true</verify-signatures>",
           "      <keyring-format>armored</keyring-format>", '      <key-servers enabled="false"/>', "      <ignored-keys>"]
    cfg += [f'         <ignored-key id="{i}" reason="Not confirmed with the publisher; the sha256 decides"/>' for i in ignored]
    cfg += ["      </ignored-keys>", "      <trusted-keys>"]
    for k in keys:
        for fp in k["signing_subkeys"]:
            cfg.append(f'         <trusted-key id="{fp}">')
            cfg += [f'            <trusting group="{g}"' + (' regex="true"' if g.startswith("^") else "") + "/>" for g in k["groups"]]
            cfg.append("         </trusted-key>")
    cfg += ["      </trusted-keys>", "   </configuration>"]
    eol = "\r\n" if "\r\n" in src else "\n"
    out, n = re.subn(r"<configuration>.*?</configuration>", lambda _: eol.join(cfg), src, count=1, flags=re.S)
    if n != 1: raise SystemExit("no <configuration> block")
    open(o.out, "w", encoding="utf-8", newline="").write(out)
    unsigned = [r for r in rows if r[3] == "NONE"]
    if o.unsigned_list:
        with open(o.unsigned_list, "w", encoding="utf-8", newline="\n") as f:
            f.write("# Artifacts with no signature (.asc) in the repository that serves them. Their sha256 is checked as before.\n"
                    "# Written by build_verification_metadata.py --unsigned-list.\n")
            f.writelines(f"{r[0]} {r[1]}\n" for r in unsigned)
    signed = sum(r[3] in trusted or any(t.endswith(r[3]) for t in trusted) for r in rows)
    print(f"{len(rows)} artifacts: {signed} signed with a trusted key, {len(rows) - signed - len(unsigned)} with an ignored key, "
          f"{len(unsigned)} unsigned; {len(ignored)} ignored keys")


if __name__ == "__main__":
    main()
