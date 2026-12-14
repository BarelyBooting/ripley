#!/usr/bin/env python3
"""List the v4 fingerprints (primary keys and subkeys) in an ASCII-armored PGP keyring file or KEYS file.
Pure Python (no gpg), so it also handles keys without user IDs that gpg --import skips.
Output: one line per key packet: <fingerprint> <primary|sub> <primary-fingerprint>. Input is treated as untrusted data."""
import base64, hashlib, re, sys

def packets(b):
    i = 0
    while i < len(b):
        h = b[i]; i += 1
        if not h & 0x80: raise ValueError("bad packet header")
        if h & 0x40:
            tag = h & 0x3F; l = b[i]; i += 1
            if l < 192: n = l
            elif l < 224: n = ((l - 192) << 8) + b[i] + 192; i += 1
            elif l == 255: n = int.from_bytes(b[i:i+4], "big"); i += 4
            else: raise ValueError("partial length")
        else:
            tag = (h >> 2) & 0x0F; lt = h & 3
            if lt == 3: raise ValueError("indeterminate length")
            sz = (1, 2, 4)[lt]; n = int.from_bytes(b[i:i+sz], "big"); i += sz
        yield tag, b[i:i+n]; i += n

def main(path):
    t = open(path, encoding="utf-8", errors="replace").read()
    for blk in re.findall(r"-----BEGIN PGP PUBLIC KEY BLOCK-----(.*?)-----END PGP PUBLIC KEY BLOCK-----", t, re.S):
        lines = [l for l in blk.strip().splitlines() if l and not l.startswith("=") and ":" not in l]
        raw = base64.b64decode("".join(lines))
        prim = None
        for tag, body in packets(raw):
            if tag in (6, 14) and body[0] == 4:
                fp = hashlib.sha1(b"\x99" + len(body).to_bytes(2, "big") + body).hexdigest().upper()
                if tag == 6: prim = fp
                print(fp, "primary" if tag == 6 else "sub", prim)

if __name__ == "__main__":
    main(sys.argv[1])
