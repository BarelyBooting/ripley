#!/usr/bin/env python3
"""Compare every sha256 recorded in gradle/verification-metadata.xml with (a) the file in the local Gradle cache and
(b) the publisher's checksum sidecar on the repository that serves it. Read-only; HTTP GET of tiny sidecar files only.

Levels per artifact (strongest that holds):
  SIDECAR-SHA256  recorded == local file sha256 == publisher <file>.sha256
  SIDECAR-SHA1    recorded == local file sha256, and local file sha1 == publisher <file>.sha1 (weaker: sha1)
  LOCAL-ONLY      recorded == local file sha256, no publisher sidecar found (trust on first use)
  MISMATCH        recorded != local file, or local != sidecar            (a finding)
  NO-LOCAL-FILE   artifact not in the cache (could not run: not a pass)
Sidecars come from the same host as the file, so this detects corruption and a stale/divergent cache or a metadata
typo; it does not defend against a compromised repository. Run: python -I check_sidecars.py --metadata ... --repo-map ... --out result.tsv
"""
import argparse, glob, hashlib, json, os, re
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from urllib import request, error

BASE = {"google": "https://dl.google.com/dl/android/maven2", "mavenCentral": "https://repo1.maven.org/maven2",
        "gradlePluginPortal": "https://plugins.gradle.org/m2"}

def fetch(url):
    try:
        with request.urlopen(request.Request(url, headers={"User-Agent": "supply-chain-check"}), timeout=30) as r:
            return r.read().decode("ascii", "replace").strip().split()[0].lower()
    except error.HTTPError:
        return None
    except Exception as e:
        return "ERR:" + type(e).__name__

def hashes(path):
    a, b = hashlib.sha256(), hashlib.sha1()
    with open(path, "rb") as f:
        for c in iter(lambda: f.read(1 << 20), b""):
            a.update(c); b.update(c)
    return a.hexdigest(), b.hexdigest()

def served_name(cache, g, a, v, name):
    """Gradle keys some artifacts by the module-metadata logical name (ui.aar); the repository serves a different file name."""
    for m in glob.glob(os.path.join(cache, g, a, v, "*", f"{a}-{v}.module")):
        try:
            j = json.load(open(m, encoding="utf-8"))
        except Exception:
            continue
        for var in j.get("variants", []):
            for f in var.get("files", []):
                if f.get("name") == name:
                    return f.get("url", name)
    return name

def one(args):
    cache, repo_map, g, a, v, name, rec = args
    key = f"{g}:{a}:{v}"
    fs = glob.glob(os.path.join(cache, g, a, v, "*", name))
    if not fs:
        return (key, name, "NO-LOCAL-FILE", "")
    s256, s1 = hashes(fs[0])
    if s256 != rec:
        return (key, name, "MISMATCH", "recorded differs from the local cache file")
    repo = repo_map.get(key, "")
    base = BASE.get(repo)
    if not base:
        return (key, name, "LOCAL-ONLY", f"repository unknown ({repo})")
    url = f"{base}/{g.replace('.', '/')}/{a}/{v}/{served_name(cache, g, a, v, name)}"
    p256 = fetch(url + ".sha256")
    if p256 and not p256.startswith("ERR") and re.fullmatch(r"[0-9a-f]{64}", p256):
        return (key, name, "SIDECAR-SHA256" if p256 == s256 else "MISMATCH", url + ".sha256" if p256 == s256 else "publisher sha256 differs: " + url)
    p1 = fetch(url + ".sha1")
    if p1 and re.fullmatch(r"[0-9a-f]{40}", p1):
        return (key, name, "SIDECAR-SHA1" if p1 == s1 else "MISMATCH", url + ".sha1" if p1 == s1 else "publisher sha1 differs: " + url)
    return (key, name, "LOCAL-ONLY", "no sidecar at " + url if not (p256 or "").startswith("ERR") else "network error")

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--metadata", required=True); ap.add_argument("--repo-map", required=True)
    ap.add_argument("--cache", default=os.path.expanduser("~/.gradle/caches/modules-2/files-2.1")); ap.add_argument("--out", required=True)
    o = ap.parse_args()
    t = ET.parse(o.metadata).getroot(); ns = re.match(r"\{.*\}", t.tag).group(0)
    rm = json.load(open(o.repo_map))
    jobs = []
    for c in t.iter(f"{ns}component"):
        for art in c.findall(f"{ns}artifact"):
            s = art.find(f"{ns}sha256")
            if s is not None:
                jobs.append((o.cache, rm, c.get("group"), c.get("name"), c.get("version"), art.get("name"), s.get("value")))
    with ThreadPoolExecutor(8) as ex:
        res = sorted(ex.map(one, jobs))
    with open(o.out, "w", newline="\n") as f:
        for r in res:
            f.write("\t".join(r) + "\n")
    from collections import Counter
    print(len(res), "artifacts;", dict(Counter(r[2] for r in res)))

if __name__ == "__main__":
    main()
