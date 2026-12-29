#!/usr/bin/env python3
"""For every artifact in gradle/verification-metadata.xml, fetch the publisher's detached signature (<file>.asc) from the
repository that serves it and record the ISSUER fingerprint named in the signature packet (v4 issuer-fingerprint subpacket 33,
else the 16-hex issuer key id, subpacket 16). This is a survey, NOT a verification: no signature is checked here.
Output TSV: component, artifact, repository, issuer (40 hex, 16 hex, NONE for 404, ERR:...), served-name.
Pure Python; the .asc files are untrusted data and are only parsed, never executed."""
import argparse, base64, glob, json, os, re
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from urllib import request, error

BASE = {"google": "https://dl.google.com/dl/android/maven2", "mavenCentral": "https://repo1.maven.org/maven2",
        "gradlePluginPortal": "https://plugins.gradle.org/m2"}

def served(cache, g, a, v, name):
    for m in glob.glob(os.path.join(cache, g, a, v, "*", f"{a}-{v}.module")):
        try: j = json.load(open(m, encoding="utf-8"))
        except Exception: continue
        for var in j.get("variants", []):
            for f in var.get("files", []):
                if f.get("name") == name: return f.get("url", name)
    return name

def issuer(asc):
    t = re.search(r"-----BEGIN PGP SIGNATURE-----(.*?)-----END PGP SIGNATURE-----", asc, re.S)
    if not t: return "ERR:not-armored"
    lines = [l for l in t.group(1).strip().splitlines() if l and not l.startswith("=") and ":" not in l]
    b = base64.b64decode("".join(lines))
    h = b[0]
    if h & 0x40:
        l = b[1]; off = 2 if l < 192 else (3 if l < 224 else 6)
    else:
        off = 1 + (1, 2, 4)[h & 3]
    body = b[off:]
    if body[0] == 3: return body[7:15].hex().upper()     # v3: the issuer key id has a fixed place
    if body[0] != 4: return "ERR:sig-v%d" % body[0]
    hl = int.from_bytes(body[4:6], "big"); hashed = body[6:6 + hl]
    ul = int.from_bytes(body[6 + hl:8 + hl], "big"); unhashed = body[8 + hl:8 + hl + ul]
    fp = kid = None
    for area in (hashed, unhashed):
        i = 0
        while i < len(area):
            l = area[i]; i += 1
            if l >= 192 and l < 255: l = ((l - 192) << 8) + area[i] + 192; i += 1
            elif l == 255: l = int.from_bytes(area[i:i+4], "big"); i += 4
            typ = area[i] & 0x7F; data = area[i+1:i+l]; i += l
            if typ == 33 and data[0] == 4: fp = data[1:21].hex().upper()
            elif typ == 16: kid = data.hex().upper()
    return fp or kid or "ERR:no-issuer"

def one(a):
    cache, rm, g, n, v, name = a
    key = f"{g}:{n}:{v}"; repo = rm.get(key, "")
    base = BASE.get(repo)
    if not base: return (key, name, repo, "ERR:no-repo", "")
    s = served(cache, g, n, v, name)
    url = f"{base}/{g.replace('.', '/')}/{n}/{v}/{s}.asc"
    try:
        with request.urlopen(request.Request(url, headers={"User-Agent": "supply-chain-survey"}), timeout=30) as r:
            return (key, name, repo, issuer(r.read().decode("ascii", "replace")), s)
    except error.HTTPError as e:
        return (key, name, repo, "NONE" if e.code == 404 else f"ERR:http{e.code}", s)
    except Exception as e:
        return (key, name, repo, "ERR:" + type(e).__name__, s)

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--metadata", required=True); ap.add_argument("--repo-map", required=True); ap.add_argument("--out", required=True)
    ap.add_argument("--cache", default=os.path.expanduser("~/.gradle/caches/modules-2/files-2.1"))
    o = ap.parse_args()
    t = ET.parse(o.metadata).getroot(); ns = re.match(r"\{.*\}", t.tag).group(0)
    rm = json.load(open(o.repo_map)); jobs = []
    for c in t.iter(f"{ns}component"):
        for art in c.findall(f"{ns}artifact"):
            jobs.append((o.cache, rm, c.get("group"), c.get("name"), c.get("version"), art.get("name")))
    with ThreadPoolExecutor(8) as ex: res = sorted(ex.map(one, jobs))
    with open(o.out, "w", newline="\n") as f:
        for r in res: f.write("\t".join(r) + "\n")
    from collections import Counter
    print(len(res), "artifacts; none:", sum(r[3] == "NONE" for r in res), "errors:", sum(r[3].startswith("ERR") for r in res),
          "distinct issuers:", len({r[3] for r in res if not r[3].startswith(("ERR", "NONE"))}))

if __name__ == "__main__":
    main()
