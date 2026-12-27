"""Release artifact checks for RIPley. Run by tools/release-build.sh; can be run alone.

Each check prints   CHECK <name> PASS|FAIL|COULD-NOT-RUN <detail>
Exit 0: every check PASS. Exit 1: at least one FAIL. Exit 3: no FAIL but at least one COULD-NOT-RUN
(a could-not-run is never a pass). Exit 2: usage.

Expected values are read from the checked-out sources (app/build.gradle.kts, the notices directory),
except the permission list, which is declared below and must be changed deliberately.

Several checks have a built-in self-test: the parser or checker is fed a fixture that must fail and a
fixture that must pass, and the check reports FAIL if either answer is wrong ("selftest" lines).
"""
import argparse
import hashlib
import importlib.util
import os
import re
import shutil
import struct
import subprocess
import sys
import zipfile

# The permission list that is acceptable in the release APK, derived from `aapt2 dump permissions` of the
# first release build of 0.9.0-rc1 (2026-12-06). INTERNET is declared in app/src/main/AndroidManifest.xml.
# <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION is merged in by androidx.core (library manifest),
# it is signature-level and app-private. 0.9.2 adds the two foreground service permissions for SessionService, which
# keeps an open session connected while another app is on screen. Any other entry fails the check.
EXPECTED_PERMISSIONS = {
    "android.permission.INTERNET",
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
    "{appid}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}

results = []


def report(name, status, detail=""):
    results.append((name, status))
    print(f"CHECK {name} {status} {detail}".rstrip(), flush=True)


def run(cmd, **kw):
    return subprocess.run(cmd, capture_output=True, text=True, errors="replace", **kw)


# ---------- parsers (self-tested) ----------

def is_debuggable(text):
    return bool(re.search(r"android:debuggable\([^)]*\)=(true|\(type 0x12\)0xffffffff)", text)) or \
        "application-debuggable" in text or bool(re.search(r"debuggable\s*[:=]\s*true", text, re.I))


def parse_permissions(text):
    # aapt2 dump permissions prints: package: x / uses-permission: name='...' / permission: name
    perms = set(re.findall(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'", text))
    return perms


def elf_load_aligns(data):
    """Return the p_align of every PT_LOAD segment of an ELF64 or ELF32 little-endian file."""
    if data[:4] != b"\x7fELF":
        raise ValueError("not ELF")
    cls = data[4]
    if cls == 2:
        phoff, = struct.unpack_from("<Q", data, 0x20)
        phentsize, phnum = struct.unpack_from("<HH", data, 0x36)
        out = []
        for i in range(phnum):
            o = phoff + i * phentsize
            ptype, = struct.unpack_from("<I", data, o)
            if ptype == 1:
                out.append(struct.unpack_from("<Q", data, o + 0x30)[0])
        return out
    if cls == 1:
        phoff, = struct.unpack_from("<I", data, 0x1C)
        phentsize, phnum = struct.unpack_from("<HH", data, 0x2A)
        out = []
        for i in range(phnum):
            o = phoff + i * phentsize
            ptype, = struct.unpack_from("<I", data, o)
            if ptype == 1:
                out.append(struct.unpack_from("<I", data, o + 0x1C)[0])
        return out
    raise ValueError("bad ELF class")


def fake_elf64(align):
    h = bytearray(64 + 56)
    h[0:4] = b"\x7fELF"; h[4] = 2; h[5] = 1
    struct.pack_into("<Q", h, 0x20, 64)
    struct.pack_into("<HH", h, 0x36, 56, 1)
    struct.pack_into("<I", h, 64, 1)
    struct.pack_into("<Q", h, 64 + 0x30, align)
    return bytes(h)


def stored_data_offset(zf_path, info):
    with open(zf_path, "rb") as f:
        f.seek(info.header_offset)
        h = f.read(30)
        n, m = struct.unpack("<HH", h[26:30])
        return info.header_offset + 30 + n + m


# ---------- checks ----------

def check_parsers_selftest():
    ok = True
    ok &= is_debuggable("A: android:debuggable(0x0101000f)=true") is True
    ok &= is_debuggable("A: android:label(0x01010001)=\"RIPley\"") is False
    ok &= parse_permissions("uses-permission: name='a.B'\nuses-permission: name='c.D'") == {"a.B", "c.D"}
    ok &= all(a >= 16384 for a in elf_load_aligns(fake_elf64(16384)))
    ok &= not all(a >= 16384 for a in elf_load_aligns(fake_elf64(4096)))
    report("parser-selftest", "PASS" if ok else "FAIL",
           "debuggable parser, permission parser and ELF align reader each answered correctly on a positive and a negative fixture" if ok else "a parser gave a wrong answer on its fixture")


def gradle_values(src):
    t = open(os.path.join(src, "app", "build.gradle.kts"), encoding="utf-8").read()
    g = lambda pat: re.search(pat, t).group(1)
    v = {k: int(g(r"val %s = (\d+)" % k)) for k in ("verMajor", "verMinor", "verPatch", "verRc")}
    v["name"] = f"{v['verMajor']}.{v['verMinor']}.{v['verPatch']}" + (f"-rc{v['verRc']}" if v["verRc"] else "")
    v["code"] = v["verMajor"] * 1000000 + v["verMinor"] * 10000 + v["verPatch"] * 100 + (v["verRc"] or 99)
    v["minSdk"] = int(g(r"minSdk = (\d+)"))
    v["targetSdk"] = int(g(r"targetSdk = (\d+)"))
    v["compileSdk"] = int(g(r"version = release\((\d+)\)"))
    v["appid"] = g(r'applicationId = "([^"]+)"')
    return v


def check_badging(apk, aapt2, v):
    r = run([aapt2, "dump", "badging", apk])
    if r.returncode != 0:
        report("apk-badging", "COULD-NOT-RUN", r.stderr[:200]); return None
    t = r.stdout
    pkg = re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'(?: platformBuildVersionName='([^']*)')?(?: platformBuildVersionCode='(\d+)')?(?: compileSdkVersion='(\d+)')?", t)
    msdk = re.search(r"\n(?:min)?[sS]dkVersion:'(\d+)'", t)
    tsdk = re.search(r"\ntargetSdkVersion:'(\d+)'", t)
    comp = re.search(r"compileSdkVersion='(\d+)'", t)
    got = dict(appid=pkg.group(1), code=int(pkg.group(2)), name=pkg.group(3),
               minSdk=int(msdk.group(1)), targetSdk=int(tsdk.group(1)),
               compileSdk=int(comp.group(1)) if comp else None)
    bad = [f"{k}: built {got[k]} configured {v[k]}" for k in ("appid", "code", "name", "minSdk", "targetSdk") if got[k] != v[k]]
    if got["compileSdk"] != v["compileSdk"]:
        bad.append(f"compileSdk: built {got['compileSdk']} configured {v['compileSdk']} (minor level 1 is not visible in badging)")
    report("version-and-sdk-levels", "FAIL" if bad else "PASS",
           "; ".join(bad) if bad else f"applicationId {got['appid']}, versionName {got['name']}, versionCode {got['code']}, minSdk {got['minSdk']}, targetSdk {got['targetSdk']}, compileSdk {got['compileSdk']}")
    return t


def check_debuggable_apk(apk, aapt2, badging):
    r = run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", apk])
    if r.returncode != 0:
        report("apk-not-debuggable", "COULD-NOT-RUN", r.stderr[:200]); return
    d = is_debuggable(r.stdout) or is_debuggable(badging or "")
    report("apk-not-debuggable", "FAIL" if d else "PASS",
           "debuggable flag present" if d else "no debuggable attribute in the APK manifest or badging")


def check_debuggable_aab(aab, java, bundletool):
    if not bundletool:
        report("aab-not-debuggable", "COULD-NOT-RUN", "no bundletool jar given"); return
    r = run([java, "-jar", bundletool, "dump", "manifest", "--bundle", aab])
    if r.returncode != 0:
        report("aab-not-debuggable", "COULD-NOT-RUN", r.stderr[:200]); return
    d = is_debuggable(r.stdout) or "android:debuggable" in r.stdout
    report("aab-not-debuggable", "FAIL" if d else "PASS",
           "debuggable attribute present in the bundle manifest" if d else "no debuggable attribute in the bundle base manifest")


def check_permissions(apk, aapt2, appid, aab, java, bundletool):
    exp = {p.format(appid=appid) for p in EXPECTED_PERMISSIONS}
    r = run([aapt2, "dump", "permissions", apk])
    if r.returncode != 0:
        report("apk-permissions", "COULD-NOT-RUN", r.stderr[:200])
    else:
        got = parse_permissions(r.stdout)
        report("apk-permissions", "PASS" if got == exp else "FAIL",
               f"got {sorted(got)}; expected {sorted(exp)}")
    if bundletool:
        r = run([java, "-jar", bundletool, "dump", "manifest", "--bundle", aab])
        got = set(re.findall(r'android:name="([^"]+)"', "\n".join(l for l in r.stdout.splitlines() if "uses-permission" in l)))
        report("aab-permissions", "PASS" if got == exp else "FAIL", f"got {sorted(got)}; expected {sorted(exp)}")
    else:
        report("aab-permissions", "COULD-NOT-RUN", "no bundletool jar given")


def check_notices(src, apk, aab):
    d = os.path.join(src, "app", "src", "main", "assets", "licences")
    names = sorted(os.listdir(d)) if os.path.isdir(d) else []
    if not names:
        report("notices-in-apk", "FAIL", "source notice directory is empty or missing (an empty population is a refusal)")
        report("notices-in-aab", "FAIL", "same"); return
    for label, path, prefix in (("apk", apk, "assets/licences/"), ("aab", aab, "base/assets/licences/")):
        z = zipfile.ZipFile(path)
        bad = []
        for n in names:
            want = hashlib.sha256(open(os.path.join(d, n), "rb").read()).hexdigest()
            try:
                got = hashlib.sha256(z.read(prefix + n)).hexdigest()
            except KeyError:
                bad.append(f"{n} missing"); continue
            if got != want:
                bad.append(f"{n} differs from source")
        report(f"notices-in-{label}", "FAIL" if bad else "PASS",
               "; ".join(bad) if bad else f"{len(names)} notice files present and byte-equal to source: {', '.join(names)}")


def check_bundle_alignment(aab, java, bundletool):
    if not bundletool:
        report("aab-page-alignment-config", "COULD-NOT-RUN", "no bundletool jar given"); return
    r = run([java, "-jar", bundletool, "dump", "config", "--bundle", aab])
    found = re.findall(r"PAGE_ALIGNMENT_\w+", r.stdout)
    report("aab-page-alignment-config", "PASS" if r.returncode == 0 and found and all(x == "PAGE_ALIGNMENT_16K" for x in found) else "FAIL",
           f"bundletool dump config shows {sorted(set(found)) or 'no alignment entry'} (must be PAGE_ALIGNMENT_16K)")


def check_16k(apk, aab, zipalign):
    # 1. zipalign verification (zip-level alignment of stored native libs)
    r = run([zipalign, "-c", "-P", "16", "-v", "4", apk])
    report("apk-zipalign-16k", "PASS" if r.returncode == 0 else "FAIL",
           f"zipalign -c -P 16 -v 4 exit {r.returncode}" + ("" if r.returncode == 0 else ": " + (r.stdout + r.stderr).strip().splitlines()[-1][:160]))
    # 2. ELF segment alignment, and zip data offset of stored .so
    for label, path, rx in (("apk", apk, r"^lib/[^/]+/.+\.so$"), ("aab", aab, r"^base/lib/[^/]+/.+\.so$")):
        z = zipfile.ZipFile(path)
        sos = [i for i in z.infolist() if re.match(rx, i.filename)]
        if not sos:
            report(f"{label}-elf-16k", "FAIL", "no native libraries found (an empty population is a refusal)"); continue
        bad = []
        for i in sos:
            aligns = elf_load_aligns(z.read(i.filename))
            if not aligns or min(aligns) < 16384:
                bad.append(f"{i.filename}: PT_LOAD p_align {aligns}")
            if label == "apk":
                if i.compress_type != 0:
                    bad.append(f"{i.filename}: compressed in APK (not mmap-able, extractNativeLibs)")
                elif stored_data_offset(path, i) % 16384:
                    bad.append(f"{i.filename}: data offset {stored_data_offset(path, i)} not 16 KB aligned")
        report(f"{label}-elf-16k", "FAIL" if bad else "PASS",
               "; ".join(bad) if bad else f"{len(sos)} libraries, every PT_LOAD p_align >= 16384" + (", stored and 16 KB aligned in the zip" if label == "apk" else ""))


def check_unsigned(apk, aab, apksigner, jarsigner):
    r = run([apksigner, "verify", apk])
    report("apk-is-unsigned", "PASS" if r.returncode != 0 and "Missing" in (r.stdout + r.stderr) else "FAIL",
           (r.stdout + r.stderr).strip()[:160])
    r = run([jarsigner, "-verify", aab])
    report("aab-is-unsigned", "PASS" if "unsigned" in (r.stdout + r.stderr).lower() else "FAIL",
           (r.stdout + r.stderr).strip()[:160])


def check_exclusions(src, apk, aab, pinned, scratch, py):
    ve = os.path.join(src, "tools", "riplib-standin", "verify_exclusions.py")
    if not (pinned and os.path.isdir(pinned)):
        report("exclusions", "COULD-NOT-RUN", "pinned RIPlib clone not given or missing"); return
    head = run(["git", "-C", pinned, "rev-parse", "HEAD"]).stdout.strip()
    pin = re.search(r"cc1186c9b012e56566a1f1b8d3ff788a85821ee8", open(os.path.join(src, "app/src/main/cpp/CMakeLists.txt")).read())
    if not pin or head != pin.group(0):
        report("exclusions", "COULD-NOT-RUN", f"pinned clone HEAD {head} is not the CMake pin"); return
    os.makedirs(scratch, exist_ok=True)
    # Real artifacts, each with the checker's own self-test.
    for label, path in (("apk", apk), ("aab", aab)):
        sub = os.path.join(scratch, "excl-" + label)
        shutil.rmtree(sub, ignore_errors=True)
        r = run([py, "-I", ve, "--pinned", pinned, "--scratch", sub, "--target", path, "--selftest"])
        tail = [l for l in r.stdout.splitlines() if l.startswith(("TOTAL", "SELFTEST", "RESULT", "TARGET"))]
        report(f"exclusions-{label}", "PASS" if r.returncode == 0 else "FAIL", " | ".join(tail)[:600])
    # Negative control on each container format: the same artifact with a planted pinned window must FAIL.
    spec = importlib.util.spec_from_file_location("verify_exclusions", ve)
    mod = importlib.util.module_from_spec(spec); spec.loader.exec_module(mod)
    windows, tables, _ = mod.build_patterns(pinned)
    planted = b"\x7fELF" + b"\x00" * 60 + windows[len(windows) // 3][1] + b"\x01" * 32
    for label, path, member in (("apk", apk, "lib/arm64-v8a/libplanted.so"), ("aab", aab, "base/lib/arm64-v8a/libplanted.so")):
        tam = os.path.join(scratch, f"tampered-{label}.zip.{label}")
        shutil.copyfile(path, tam)
        with zipfile.ZipFile(tam, "a") as z:
            z.writestr(member, planted)
        sub = os.path.join(scratch, "excl-neg-" + label)
        shutil.rmtree(sub, ignore_errors=True)
        r = run([py, "-I", ve, "--pinned", pinned, "--scratch", sub, "--target", tam])
        hit = re.search(r"TOTAL classA=(\d+) classB=(\d+)", r.stdout)
        ok = r.returncode != 0 and hit and int(hit.group(1)) >= 1
        report(f"exclusions-negative-control-{label}", "PASS" if ok else "FAIL",
               f"planted pinned window in a copy of the {label}: checker exit {r.returncode}, {hit.group(0) if hit else 'no TOTAL line'} (must be nonzero exit and classA >= 1)")
        os.remove(tam)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", required=True)
    ap.add_argument("--apk", required=True)
    ap.add_argument("--aab", required=True)
    ap.add_argument("--build-tools", required=True)
    ap.add_argument("--java-home", required=True)
    ap.add_argument("--bundletool")
    ap.add_argument("--pinned")
    ap.add_argument("--scratch", required=True)
    a = ap.parse_args()
    exe = ".exe" if os.name == "nt" else ""
    bat = ".bat" if os.name == "nt" else ""
    aapt2 = os.path.join(a.build_tools, "aapt2" + exe)
    zipalign = os.path.join(a.build_tools, "zipalign" + exe)
    apksigner = os.path.join(a.build_tools, "apksigner" + bat)
    java = os.path.join(a.java_home, "bin", "java" + exe)
    jarsigner = os.path.join(a.java_home, "bin", "jarsigner" + exe)
    v = gradle_values(a.src)
    check_parsers_selftest()
    badging = check_badging(a.apk, aapt2, v)
    check_debuggable_apk(a.apk, aapt2, badging)
    check_debuggable_aab(a.aab, java, a.bundletool)
    check_permissions(a.apk, aapt2, v["appid"], a.aab, java, a.bundletool)
    check_notices(a.src, a.apk, a.aab)
    check_16k(a.apk, a.aab, zipalign)
    check_bundle_alignment(a.aab, java, a.bundletool)
    check_unsigned(a.apk, a.aab, apksigner, jarsigner)
    check_exclusions(a.src, a.apk, a.aab, a.pinned, a.scratch, sys.executable)
    fails = [n for n, s in results if s == "FAIL"]
    cnr = [n for n, s in results if s == "COULD-NOT-RUN"]
    print(f"SUMMARY pass={sum(1 for _, s in results if s == 'PASS')} fail={len(fails)} could-not-run={len(cnr)}")
    if fails:
        print("FAILED:", ", ".join(fails)); return 1
    if cnr:
        print("COULD-NOT-RUN:", ", ".join(cnr)); return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
