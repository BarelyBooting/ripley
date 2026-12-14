"""Compare two zip-format artifacts (APK, AAB) entry by entry and report exactly what differs.

Usage: python -I tools/compare-zips.py A B
Prints the whole-file SHA-256 of each, then: entries only in one, entries whose bytes differ
(CRC-32 and size), and entries whose bytes are identical but whose zip metadata differs
(timestamp, compression method, extra field, external attributes). For byte-different entries it
prints the first differing offset of the uncompressed content. Exit 0 if the files are byte-identical,
1 if not, 2 on usage error.
"""
import hashlib
import sys
import zipfile


def sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main(a, b):
    ha, hb = sha(a), sha(b)
    print(f"A {a}\n  sha256 {ha}\nB {b}\n  sha256 {hb}")
    if ha == hb:
        print("RESULT IDENTICAL (byte for byte)")
        return 0
    za, zb = zipfile.ZipFile(a), zipfile.ZipFile(b)
    ia = {i.filename: i for i in za.infolist()}
    ib = {i.filename: i for i in zb.infolist()}
    only_a = sorted(set(ia) - set(ib))
    only_b = sorted(set(ib) - set(ia))
    print(f"entries: A={len(ia)} B={len(ib)} only-in-A={len(only_a)} only-in-B={len(only_b)}")
    for n in only_a:
        print("  only in A:", n)
    for n in only_b:
        print("  only in B:", n)
    order_same = [i.filename for i in za.infolist()] == [i.filename for i in zb.infolist()]
    print("entry order identical:", order_same)
    content_diff, meta_diff = [], []
    for n in sorted(set(ia) & set(ib)):
        x, y = ia[n], ib[n]
        if x.CRC != y.CRC or x.file_size != y.file_size:
            da, db = za.read(n), zb.read(n)
            off = next((k for k in range(min(len(da), len(db))) if da[k] != db[k]), min(len(da), len(db)))
            content_diff.append((n, x.file_size, y.file_size, off))
        elif (x.date_time, x.compress_type, x.extra, x.external_attr, x.create_system, x.flag_bits) != \
             (y.date_time, y.compress_type, y.extra, y.external_attr, y.create_system, y.flag_bits):
            meta_diff.append((n, x.date_time, y.date_time, x.compress_type, y.compress_type))
    print(f"entries with different content: {len(content_diff)}")
    for n, sa, sb, off in content_diff:
        print(f"  CONTENT {n}: size {sa} vs {sb}, first differing byte at {off}")
    print(f"entries with identical content but different zip metadata: {len(meta_diff)}")
    for n, da, db, ca, cb in meta_diff[:50]:
        print(f"  META {n}: time {da} vs {db}, method {ca} vs {cb}")
    print("RESULT DIFFERENT")
    return 1


if __name__ == "__main__":
    if len(sys.argv) != 3:
        print(__doc__)
        sys.exit(2)
    sys.exit(main(sys.argv[1], sys.argv[2]))
