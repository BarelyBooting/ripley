#!/usr/bin/env python3
"""Second, independent check of one detached PGP signature (RSA, v4) against a key taken from a publisher-published keyring file.
Pure Python (hashlib + pow), no gpg, no Gradle: used because gpg cannot import the Google keys (no user IDs) and a Gradle pass
needs a second differently-shaped measurement. Verifies only: signature made by the signing (sub)key whose fingerprint is given,
RSA PKCS#1 v1.5 over the file digest. Does not evaluate key validity, expiry or revocation.
Usage: python -I verify_rsa_sig.py KEYRING.txt FINGERPRINT FILE FILE.asc   -> exit 0 and 'GOOD', else exit 1 'BAD'"""
import base64, hashlib, re, sys, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from keyring_fprs import packets

def mpi(b, i):
    bits = int.from_bytes(b[i:i+2], "big"); n = (bits + 7) // 8
    return int.from_bytes(b[i+2:i+2+n], "big"), i + 2 + n

def dearmor(t, kind):
    m = re.search(r"-----BEGIN PGP %s-----(.*?)-----END PGP %s-----" % (kind, kind), t, re.S)
    return base64.b64decode("".join(l for l in m.group(1).strip().splitlines() if l and not l.startswith("=") and ":" not in l))

DER = {8: bytes.fromhex("3031300d060960864801650304020105000420"), 10: bytes.fromhex("3051300d060960864801650304020305000440"), 9: bytes.fromhex("3041300d060960864801650304020205000430")}
HASH = {8: hashlib.sha256, 10: hashlib.sha512, 9: hashlib.sha384}

def find_key(ring, fp):
    for blk in re.findall(r"-----BEGIN PGP PUBLIC KEY BLOCK-----.*?-----END PGP PUBLIC KEY BLOCK-----", ring, re.S):
        for tag, body in packets(dearmor(blk, "PUBLIC KEY BLOCK")):
            if tag in (6, 14) and body[0] == 4 and hashlib.sha1(b"\x99" + len(body).to_bytes(2, "big") + body).hexdigest().upper() == fp:
                assert body[5] == 1, "not RSA"
                n, i = mpi(body, 6); e, _ = mpi(body, i)
                return n, e
    raise SystemExit("key not found in keyring")

def main(ringp, fp, filep, ascp):
    n, e = find_key(open(ringp, encoding="utf-8").read(), fp.upper())
    sig = dearmor(open(ascp, encoding="utf-8").read(), "SIGNATURE")
    (tag, body), = list(packets(sig))
    assert tag == 2 and body[0] == 4 and body[1] == 0 and body[2] == 1, "need v4 binary-doc RSA signature"
    hal = body[3]; hl = int.from_bytes(body[4:6], "big"); hashed = body[6:6+hl]
    ul = int.from_bytes(body[6+hl:8+hl], "big"); rest = body[8+hl+ul:]
    left16 = rest[:2]; s, _ = mpi(rest, 2)
    h = HASH[hal]()
    with open(filep, "rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""): h.update(c)
    trailer = body[:6+hl]; h.update(trailer + b"\x04\xff" + len(trailer).to_bytes(4, "big"))
    d = h.digest()
    k = (n.bit_length() + 7) // 8
    em = pow(s, e, n).to_bytes(k, "big")
    want = b"\x00\x01" + b"\xff" * (k - len(DER[hal]) - len(d) - 3) + b"\x00" + DER[hal] + d
    ok = em == want and d[:2] == left16
    print("GOOD" if ok else "BAD", "hash", hal, "key", fp[-16:])
    sys.exit(0 if ok else 1)

if __name__ == "__main__":
    main(*sys.argv[1:5])
