#!/usr/bin/env python3
"""Generate a CycloneDX 1.5 JSON SBOM for RIPley from Gradle's own resolution output.

Inputs (all read-only):
  --deps       JSON written by tools/supply-chain/dump-deps.init.gradle.kts (resolved graph per configuration)
  --metadata   gradle/verification-metadata.xml (component universe incl. build tooling, recorded sha256)
  --cache      Gradle modules cache (files-2.1), used to read POM licences (with parent chain)
  --repo-map   JSON {gid:artifact:version -> repository}; make it with --probe-repos (network, HEAD requests only)
  --overrides  tools/supply-chain/licence-overrides.json (manual licence statements, each with a reason)
Output: --out SBOM JSON, --report plain-text summary with counts and findings (derived, not typed).

No plugin is added to the app build: the dump is an init script passed with -I, and this script runs outside Gradle.
Run it with `python -I`. The SBOM carries no timestamp unless --timestamp is given, so the same inputs give the same bytes.
"""
import argparse, glob, hashlib, json, os, re, sys, uuid
import xml.etree.ElementTree as ET
from concurrent.futures import ThreadPoolExecutor
from urllib import request, error

REPOS = [("google", "https://dl.google.com/dl/android/maven2"),
         ("mavenCentral", "https://repo1.maven.org/maven2"),
         ("gradlePluginPortal", "https://plugins.gradle.org/m2")]

ROLE_RULES = [  # (regex on configuration name, role); first match wins per configuration
    (r"^releaseRuntimeClasspath$", "release-runtime"),
    (r"^releaseCompileClasspath$", "release-compile"),
    (r"^debugRuntimeClasspath$|^debugCompileClasspath$", "debug"),
    (r"UnitTest(Runtime|Compile)Classpath$", "unit-test"),
    (r"AndroidTest(Runtime|Compile)Classpath$", "android-test"),
    (r"[Ll]int", "lint-tool"),
    (r"^kotlin|ComposeMapping|kotlin-extension", "kotlin-compiler-tooling"),
    (r"unified-test-platform", "test-platform-tooling"),
]
# release APK content = release runtime classpath only
IN_APK_ROLES = {"release-runtime"}

def read_pom(path):
    t = ET.parse(path).getroot()
    ns = re.match(r"\{.*\}", t.tag)
    ns = ns.group(0) if ns else ""
    return t, ns

def cache_files(cache, g, a, v, ext):
    return glob.glob(os.path.join(cache, g, a, v, "*", f"{a}-{v}.{ext}"))

def pom_licences(cache, g, a, v, depth=0, trail=None):
    """Return (list of (name,url), source) following <parent> up to 6 levels."""
    trail = trail or f"{g}:{a}:{v}"
    ps = cache_files(cache, g, a, v, "pom")
    if not ps:
        return [], f"no POM in cache for {g}:{a}:{v}"
    t, ns = read_pom(ps[0])
    lic = []
    for l in t.findall(f"{ns}licenses/{ns}license"):
        n = l.findtext(f"{ns}name") or ""
        u = l.findtext(f"{ns}url") or ""
        lic.append((" ".join(n.split()), " ".join(u.split())))
    if lic:
        return lic, ("POM of " + trail if depth == 0 else f"parent POM {g}:{a}:{v}")
    p = t.find(f"{ns}parent")
    if p is not None and depth < 6:
        pg, pa, pv = (p.findtext(f"{ns}{k}") for k in ("groupId", "artifactId", "version"))
        if pg and pa and pv:
            return pom_licences(cache, pg, pa, pv, depth + 1, trail)
    return [], f"POM of {trail} names no licence and no parent that does"

SPDX = [  # (regex over name+" "+url lowercased, spdx id)
    (r"apache.*2|apache-2|apache license, version 2", "Apache-2.0"),
    (r"eclipse public license.*2\.0|epl-2\.0|epl-v20", "EPL-2.0"),
    (r"eclipse public license.*1\.0|epl-1\.0|epl-v10", "EPL-1.0"),
    (r"eclipse distribution license|edl", "BSD-3-Clause"),
    (r"revised bsd|new bsd|bsd-3|3-clause|bsd 3|modified bsd|bsd license", "BSD-3-Clause"),
    (r"\bisc\b", "ISC"),
    (r"bouncy ?castle", "MIT"),   # Bouncy Castle Licence is MIT-style; recorded as MIT with a note
    (r"\bmit\b", "MIT"),
    (r"cddl|common development", "CDDL-1.0"),
    (r"lgpl|lesser general", "LGPL-2.1-or-later"),
    (r"gpl|general public", "GPL-2.0-only"),
    (r"mpl 1\.1|mpl-1\.1|mozilla public license,? (version )?1\.1", "MPL-1.1"),
    (r"mozilla|mpl", "MPL-2.0"),
    (r"public domain|cc0", "CC0-1.0"),
]
COPYLEFT = {"CDDL-1.0", "LGPL-2.1-or-later", "GPL-2.0-only", "MPL-1.1", "MPL-2.0", "EPL-1.0", "EPL-2.0"}

def to_spdx(lics):
    out = []
    for n, u in lics:
        key = (n + " " + u).lower()
        for rx, sid in SPDX:
            if re.search(rx, key):
                out.append(sid); break
        else:
            out.append(None)
    return out

def sha256_of(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()

def load_metadata(path):
    t = ET.parse(path).getroot()
    ns = re.match(r"\{.*\}", t.tag).group(0)
    comps = {}
    for c in t.iter(f"{ns}component"):
        key = f"{c.get('group')}:{c.get('name')}:{c.get('version')}"
        arts = {}
        for a in c.findall(f"{ns}artifact"):
            s = a.find(f"{ns}sha256")
            arts[a.get("name")] = (s.get("value"), s.get("origin", "")) if s is not None else (None, "")
        comps[key] = arts
    return comps

def probe(key):
    g, a, v = key.split(":")
    rel = f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}"
    for name, base in REPOS:
        for ext in ("pom", "module"):
            try:
                r = request.Request(f"{base}/{rel}.{ext}", method="HEAD", headers={"User-Agent": "supply-chain-probe"})
                with request.urlopen(r, timeout=30) as resp:
                    if resp.status == 200:
                        return key, name
            except error.HTTPError:
                continue
            except Exception as e:  # network error: record it, do not guess
                return key, f"PROBE-ERROR:{type(e).__name__}"
    return key, "NOT-FOUND"

def role_of(cfgname):
    for rx, role in ROLE_RULES:
        if re.search(rx, cfgname):
            return role
    return None

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--deps"); ap.add_argument("--metadata", required=True)
    ap.add_argument("--cache", default=os.path.expanduser("~/.gradle/caches/modules-2/files-2.1"))
    ap.add_argument("--repo-map"); ap.add_argument("--overrides")
    ap.add_argument("--probe-repos", action="store_true", help="HEAD every component against google/central/plugin portal; writes --repo-map")
    ap.add_argument("--out"); ap.add_argument("--report"); ap.add_argument("--timestamp")
    ap.add_argument("--app-version", default="0.1.0-alpha"); ap.add_argument("--repo-root", default=".")
    a = ap.parse_args()

    meta = load_metadata(a.metadata)
    if a.probe_repos:
        old = json.load(open(a.repo_map)) if a.repo_map and os.path.exists(a.repo_map) else {}
        todo = [k for k in meta if k not in old or old[k].startswith("PROBE-ERROR")]
        with ThreadPoolExecutor(8) as ex:
            for k, r in ex.map(probe, todo):
                old[k] = r
        json.dump(dict(sorted(old.items())), open(a.repo_map, "w"), indent=1)
        print(f"probed {len(todo)}; map has {len(old)} entries; not-found/errors:",
              sum(1 for v in old.values() if v in ("NOT-FOUND",) or v.startswith("PROBE-ERROR")))
        return

    deps = json.load(open(a.deps))
    repo_map = json.load(open(a.repo_map)) if a.repo_map else {}
    overrides = json.load(open(a.overrides)) if a.overrides else {}

    roles, direct_of, files = {}, {}, {}
    cfg_errors = []
    for c in deps["configurations"]:
        if c.get("error"):
            cfg_errors.append(c["name"]); continue
        r = role_of(c["name"])
        for k in c["components"]:
            roles.setdefault(k, set())
            if r: roles[k].add(r)
        if c["name"] in ("releaseRuntimeClasspath", "debugRuntimeClasspath", "debugUnitTestRuntimeClasspath", "debugAndroidTestRuntimeClasspath"):
            for k in c["direct"]:
                direct_of.setdefault(k, set()).add(c["name"])
        for f in c["files"]:
            k, name, path = f.split("|", 2)
            files.setdefault(k, {})[name] = path
    universe = sorted(set(meta) | set(roles))

    findings, comps = [], []
    unmapped, nolic = [], []
    for k in universe:
        g, n, v = k.split(":")
        rl = set(roles.get(k, set()))
        if not rl:
            rl = {"build-tooling-or-pom-only"}   # in verification metadata, on no project configuration
        lics, src = pom_licences(a.cache, g, n, v)
        spdx = to_spdx(lics) if lics else []
        if k in overrides:
            lics, spdx, src = [(overrides[k]["name"], "")], [overrides[k].get("spdx")], "override: " + overrides[k]["reason"]
        entry_lic = []
        for (nm, url), sid in zip(lics, spdx):
            ent = {"license": {"id": sid}} if sid else {"license": {"name": nm or url}}
            if ent not in entry_lic: entry_lic.append(ent)
            if not sid and k not in overrides: unmapped.append((k, nm, url))
        if not lics: nolic.append((k, src))
        # artifact hash: prefer the file Gradle resolved; else the recorded metadata checksum for the main artifact
        hashes, hsrc = [], None
        main = None
        for name, path in sorted(files.get(k, {}).items()):
            if name.endswith((".jar", ".aar")) and os.path.exists(path):
                main = (name, sha256_of(path)); hsrc = "sha256 of the file Gradle resolved"; break
        if main is None:
            for name, (val, org) in sorted(meta.get(k, {}).items()):
                if name.endswith((".jar", ".aar")) and val:
                    main = (name, val); hsrc = "sha256 recorded in verification-metadata.xml (" + (org or "no origin") + ")"; break
        mism = None
        if main:
            hashes = [{"alg": "SHA-256", "content": main[1]}]
            rec = meta.get(k, {}).get(main[0], (None, ""))[0]
            if rec and rec != main[1]:
                mism = k
        if mism: findings.append(f"HASH MISMATCH resolved file vs metadata: {mism}")
        purl = f"pkg:maven/{g}/{n}@{v}"
        props = [{"name": "ripley:roles", "value": ",".join(sorted(rl))},
                 {"name": "ripley:in-apk", "value": "true" if rl & IN_APK_ROLES else "false"},
                 {"name": "ripley:repository", "value": repo_map.get(k, "not-probed")},
                 {"name": "ripley:licence-source", "value": src},
                 {"name": "ripley:direct-in", "value": ",".join(sorted(direct_of.get(k, [])))}]
        if hsrc: props.append({"name": "ripley:hash-source", "value": hsrc})
        if main: props.append({"name": "ripley:hashed-file", "value": main[0]})
        rec = {"type": "library", "bom-ref": purl, "group": g, "name": n, "version": v, "purl": purl,
               "scope": "required" if rl & IN_APK_ROLES else "optional",
               "properties": props}
        if hashes: rec["hashes"] = hashes
        if entry_lic: rec["licenses"] = entry_lic
        comps.append(rec)

    # Components that are not Maven artifacts. Versions are read from the repo files, not typed.
    root = a.repo_root
    def rd(p): return open(os.path.join(root, p), encoding="utf-8").read()
    gw = re.search(r"gradle-([\d.]+)-bin", rd("gradle/wrapper/gradle-wrapper.properties")).group(1)
    gw_sha = re.search(r"distributionSha256Sum=(\w+)", rd("gradle/wrapper/gradle-wrapper.properties")).group(1)
    bg = rd("app/build.gradle.kts")
    ndk = re.search(r'ndkVersion = "([^"]+)"', bg).group(1)
    cmk = re.search(r'version = "([\d.]+)"\s*\n\s*\}', bg).group(1)
    cm = rd("app/src/main/cpp/CMakeLists.txt")
    pin = re.search(r"GIT_TAG\s+([0-9a-f]{40})", cm)
    other = []
    def comp(name, ver, typ, lic, role, inapk, note, purl=None, hashes=None):
        d = {"type": typ, "bom-ref": purl or f"ripley-other:{name}@{ver}", "name": name, "version": ver,
             "scope": "required" if inapk else "excluded",
             "properties": [{"name": "ripley:roles", "value": role}, {"name": "ripley:in-apk", "value": str(inapk).lower()},
                            {"name": "ripley:note", "value": note}]}
        if purl: d["purl"] = purl
        if lic: d["licenses"] = [{"license": {"id": lic}}]
        if hashes: d["hashes"] = hashes
        other.append(d)
    if pin:
        comp("riplib", pin.group(1), "library", "MIT", "native-code", True,
             "RIPscrip renderer (C), fetched by CMake FetchContent from https://github.com/BradHawthorne/riplib.git at the pinned commit and patched at build time; historical data tables removed (docs/PATCH-LAYER.md)",
             purl=f"pkg:github/bradhawthorne/riplib@{pin.group(1)}")
    comp("Dominus d16cp437.fnt", "unmodified", "data", "OFL-1.1", "bundled-asset", True, "third_party/dominus/ (SIL OFL 1.1, Dimitar Toshkov Zhekov)")
    comp("Atlas 286 8x8 font", "2026", "data", "MIT", "bundled-asset", True, "third_party/atlas-font8x8/, fonts/font0/ (project-authored)")
    comp("dwbgi PO stroke fonts", "repo copy", "data", "CC0-1.0", "bundled-asset", True, "third_party/dwbgi-po/ (DosWorld dwbgi, FONTS/PO.TXT); provenance of the file-to-licence link is flagged unverified in docs/release/LICENCES.md")
    comp("Gradle distribution", gw, "application", "Apache-2.0", "build-toolchain", False,
         f"gradle-wrapper.properties pins distributionSha256Sum={gw_sha}", purl=None,
         hashes=[{"alg": "SHA-256", "content": gw_sha}])
    comp("Android NDK", ndk, "application", None, "build-toolchain", False, "app/build.gradle.kts ndkVersion; licence per SDK package (NDK is Apache-2.0 with LLVM under Apache-2.0 with LLVM exceptions)")
    comp("CMake", cmk, "application", "BSD-3-Clause", "build-toolchain", False, "app/build.gradle.kts externalNativeBuild cmake version")
    jdk = os.environ.get("JAVA_HOME")
    if jdk and os.path.exists(os.path.join(jdk, "release")):
        rel = dict(re.findall(r'(\w+)="([^"]*)"', open(os.path.join(jdk, "release")).read()))
        comp("JDK " + rel.get("IMPLEMENTOR", "unknown"), rel.get("JAVA_RUNTIME_VERSION", rel.get("JAVA_VERSION", "?")), "platform", "GPL-2.0-only WITH Classpath-exception-2.0", "build-toolchain", False, "JAVA_HOME release file; not redistributed")
    other.sort(key=lambda d: d["bom-ref"])

    allc = comps + other
    app_ref = "pkg:generic/com.barelybooting.rip@" + a.app_version
    app_deps = sorted({f"pkg:maven/{k.replace(':','/',1).replace(':','/',1).replace('/', '/', 0)}".replace("/", "/", 0) for k in []})
    dep_list = sorted(f"pkg:maven/{k.split(':')[0]}/{k.split(':')[1]}@{k.split(':')[2]}" for k, cfgs in direct_of.items() if "releaseRuntimeClasspath" in cfgs)
    bom = {
        "bomFormat": "CycloneDX", "specVersion": "1.5", "version": 1,
        "serialNumber": "urn:uuid:" + str(uuid.uuid5(uuid.NAMESPACE_URL, "ripley-sbom:" + hashlib.sha256(json.dumps(allc, sort_keys=True).encode()).hexdigest())),
        "metadata": {"component": {"type": "application", "bom-ref": app_ref, "name": "RIPley", "version": a.app_version,
                                   "group": "com.barelybooting.rip"},
                     "tools": {"components": [{"type": "application", "name": "tools/supply-chain/gen_sbom.py", "version": "1"}]},
                     "properties": [{"name": "ripley:scope", "value": "release APK = ripley:in-apk true; others are test, debug, lint or build tooling"},
                                    {"name": "ripley:dependency-edges", "value": "only the app's direct release dependencies are listed; the resolved flat set per configuration is in the component roles"}]},
        "components": allc,
        "dependencies": [{"ref": app_ref, "dependsOn": dep_list}],
    }
    if a.timestamp: bom["metadata"]["timestamp"] = a.timestamp
    with open(a.out, "w", encoding="utf-8", newline="\n") as f:
        json.dump(bom, f, indent=1, sort_keys=True); f.write("\n")

    # report (all numbers derived here)
    def cnt(pred): return sum(1 for c in comps if pred(c))
    def pr(c, n): return next(p["value"] for p in c["properties"] if p["name"] == n)
    rep = []
    rep.append(f"maven components (universe = verification-metadata + resolved): {len(comps)}")
    rep.append(f"  in release APK (release runtime classpath): {cnt(lambda c: pr(c,'ripley:in-apk')=='true')}")
    rep.append(f"  not in APK: {cnt(lambda c: pr(c,'ripley:in-apk')=='false')}")
    for role in sorted({r for c in comps for r in pr(c,'ripley:roles').split(',')}):
        rep.append(f"  with role {role}: {cnt(lambda c: role in pr(c,'ripley:roles').split(','))}")
    rep.append("repository per component: " + ", ".join(f"{r}={cnt(lambda c: pr(c,'ripley:repository')==r)}" for r in sorted({pr(c,'ripley:repository') for c in comps})))
    rep.append(f"configurations that failed to resolve: {cfg_errors or 'none'}")
    from collections import Counter
    lc = Counter()
    for c in comps:
        inapk = pr(c, "ripley:in-apk")
        for l in c.get("licenses", []):
            lc[(inapk, l["license"].get("id") or "UNMAPPED:" + l["license"]["name"])] += 1
        if not c.get("licenses"): lc[(inapk, "NO-LICENCE-FOUND")] += 1
    rep.append("licence counts (in-apk, spdx): " + "; ".join(f"{i}/{s}={n}" for (i, s), n in sorted(lc.items())))
    rep.append(f"non-Maven components added: {len(other)}")
    rep.append(f"components with unmapped licence names: {len(unmapped)}")
    for u in unmapped: rep.append("  UNMAPPED " + " | ".join(u))
    rep.append(f"components with no licence statement: {len(nolic)}")
    for k, s in nolic:
        rep.append(f"  NOLIC {k} in-apk={ [pr(c,'ripley:in-apk') for c in comps if c['purl']==('pkg:maven/'+k.split(':')[0]+'/'+k.split(':')[1]+'@'+k.split(':')[2])][0] } ({s})")
    cop = [(pr(c,'ripley:in-apk'), c['purl'], l['license'].get('id')) for c in comps for l in c.get('licenses', []) if l['license'].get('id') in COPYLEFT]
    rep.append(f"copyleft-family licences (all roles): {len(cop)}")
    for x in cop: rep.append("  COPYLEFT in-apk=%s %s %s" % x)
    for f in findings: rep.append(f)
    open(a.report, "w").write("\n".join(rep) + "\n")
    print("\n".join(rep))

if __name__ == "__main__":
    main()
