#!/usr/bin/env python3
"""Assemble gradle/verification-keyring.keys from the PUBLISHER-published key files, not from a keyserver.
Each entry in the JSON spec gives: a source file (AOSP androidx keyring, decoded; or an Apache KEYS file), the PRIMARY key
fingerprint to take, and the signing-subkey fingerprints that must be present in it. The script refuses (exit 1) if any
named fingerprint is absent, so a wrong or swapped key cannot be silently included.
Usage: python -I build_keyring.py --spec trusted-keys.json --source NAME=PATH ... --out gradle/verification-keyring.keys
Pure Python; keys are untrusted data and are only parsed."""
import argparse, base64, hashlib, json, re, sys
sys.path.insert(0, __import__("os").path.dirname(__import__("os").path.abspath(__file__)))
from keyring_fprs import packets

def blocks(text):
    return re.findall(r"-----BEGIN PGP PUBLIC KEY BLOCK-----.*?-----END PGP PUBLIC KEY BLOCK-----", text, re.S)

def fps(block):
    lines = [l for l in block.splitlines()[1:-1] if l.strip() and not l.startswith("=") and ":" not in l]
    raw = base64.b64decode("".join(lines))
    out, prim, uids = [], None, []
    for tag, body in packets(raw):
        if tag in (6, 14) and body[0] == 4:
            fp = hashlib.sha1(b"\x99" + len(body).to_bytes(2, "big") + body).hexdigest().upper()
            if tag == 6: prim = fp
            out.append(fp)
        elif tag == 13:
            uids.append(body.decode("utf-8", "replace"))
    return prim, out, uids

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--spec", required=True); ap.add_argument("--source", action="append", default=[]); ap.add_argument("--out", required=True)
    a = ap.parse_args()
    src = dict(s.split("=", 1) for s in a.source)
    spec = json.load(open(a.spec))
    parts, bad = [], 0
    for k in spec["keys"]:
        text = open(src[k["source"]], encoding="utf-8", errors="replace").read()
        hit = None
        for b in blocks(text):
            prim, all_fp, uids = fps(b)
            if prim == k["primary"]: hit = (b, all_fp, uids); break
        if not hit:
            print("MISSING primary", k["primary"], "in", k["source"]); bad += 1; continue
        miss = [s for s in k["signing_subkeys"] if s not in hit[1]]
        if miss:
            print("MISSING subkeys", miss); bad += 1; continue
        head = ["pub    " + k["primary"][-16:]] + [("uid    " + u) for u in hit[2]] + ["sub    " + f[-16:] for f in hit[1] if f != k["primary"]]
        parts.append("\n".join(head) + "\n" + hit[0] + "\n")
    if bad: sys.exit(1)
    open(a.out, "w", encoding="utf-8", newline="\n").write("\n".join(parts))
    print("wrote", a.out, len(parts), "keys")

if __name__ == "__main__":
    main()
