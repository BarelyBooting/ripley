#!/usr/bin/env bash
# Reproduces the Gradle experiments that decide whether the signed candidate metadata may replace gradle/verification-metadata.xml.
# Usage: bash tools/supply-chain/run-verification-experiments.sh <scratch-root>   (scratch-root must be a new empty directory)
# Needs the heavy lock; waits up to 25 minutes for it. Resolution only: no app build, no emulator. Every Gradle run is --offline
# except the write-verification runs, which add network for signature keys. Results are the *.log files; read them, then judge:
#   rename      expect FAIL if the 'ui-test' keys must keep their logical names, PASS if the rename is right
#   signed      the candidate (signature + remaining checksums)           expect PASS
#   wrongkey    candidate with all four Google key ids altered             expect FAIL (signature check is enforced)
#   keepwrong   candidate that KEEPS sha256 for signed artifacts, wrong keys   PASS means a checksum entry bypasses the signature
#   badsha      candidate with one checksum-only artifact's sha256 altered expect FAIL
#   trim        build file without core-ktx and lifecycle-viewmodel-compose   compare resolved sets with the baseline
set -u
R=${1:?scratch root}; W=$(cd "$(dirname "$0")/../.." && pwd)
[ -z "$(ls -A "$R" 2>/dev/null)" ] || { echo "scratch root must be empty"; exit 2; }
S=$W/tools/supply-chain; INIT=$S/dump-deps.init.gradle.kts
export JAVA_HOME=${JAVA_HOME:?set JAVA_HOME to a JDK 25} ANDROID_HOME=${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}
mk() { mkdir -p "$R/$1"; (cd "$W" && git archive HEAD | tar -x -C "$R/$1"); }
for d in rename signed wrongkey keepwrong badsha trim; do mk $d; done
python -I "$S/build_verification_metadata.py" --metadata "$W/gradle/verification-metadata.xml" --sigsurvey "$W/evidence/supply-chain/sigsurvey-2026-12-06.tsv" --spec "$S/trusted-keys.json" --out "$R/cand-drop.xml" --drop-signed
python -I "$S/build_verification_metadata.py" --metadata "$W/gradle/verification-metadata.xml" --sigsurvey "$W/evidence/supply-chain/sigsurvey-2026-12-06.tsv" --spec "$S/trusted-keys.json" --out "$R/cand-keep.xml"
python -I - "$R" <<'PY'
import re, sys
R = sys.argv[1] + "/"
rd = lambda p: open(R + p, encoding="utf-8").read()
def wr(p, s): open(R + p, "w", encoding="utf-8", newline="").write(s)
bog = {"0E225917414670F4442C250DFD533C07C264648F": "1", "0F06FF86BEEAF4E71866EE5232EE5355A6BC6E42": "1",
       "A5F483CD733A4EBAEA378B2AE88979FB9B30ACF2": "B", "8461EFA0E74ABAE010DE66994EB27DB2A3B88B8B": "9"}
def wrong(s):
    for k, c in bog.items(): s = s.replace('trusted-key id="%s"' % k, 'trusted-key id="%s"' % (c + k[1:]))
    return s
wr("rename/gradle/verification-metadata.xml", rd("rename/gradle/verification-metadata.xml").replace('<artifact name="ui-test.aar">', '<artifact name="ui-test-android-1.13.0.aar">').replace('<artifact name="ui-test-junit4.aar">', '<artifact name="ui-test-junit4-android-1.13.0.aar">'))
wr("signed/gradle/verification-metadata.xml", rd("cand-drop.xml"))
wr("wrongkey/gradle/verification-metadata.xml", wrong(rd("cand-drop.xml")))
wr("keepwrong/gradle/verification-metadata.xml", wrong(rd("cand-keep.xml")))
s = rd("cand-drop.xml"); m = re.search(r'(name="kotlin-stdlib" version="2.4.21">\s*<artifact name="kotlin-stdlib-2.4.21.jar">\s*<sha256 value=")(.)', s)
wr("badsha/gradle/verification-metadata.xml", s[:m.end(1)] + ("0" if m.group(2) != "0" else "1") + s[m.end(2):])
b = rd("trim/app/build.gradle.kts")
for l in ("    implementation(libs.androidx.core.ktx)\n", "    implementation(libs.androidx.lifecycle.viewmodel.compose)\n"): b = b.replace(l, "")
wr("trim/app/build.gradle.kts", b)
PY
for d in signed wrongkey keepwrong badsha; do cp "$S/proposed/verification-keyring.keys" "$R/$d/gradle/"; done
cd "$W"
for i in $(seq 1 25); do bash tools/lock.sh acquire heavy "RIPley supply-chain: verification experiments (resolution only)" 1 && got=1 && break; sleep 60; done
[ "${got:-0}" = 1 ] || { echo "LOCK NOT ACQUIRED: experiments could-not-run"; exit 3; }
trap 'bash tools/lock.sh release heavy' EXIT
for d in rename signed wrongkey keepwrong badsha trim; do
  (cd "$R/$d" && ./gradlew -I "$INIT" supplyChainDump -PsupplyChainOut="$R/$d.deps.json" -PsupplyChainFiles=true --console=plain --offline > "$R/$d.log" 2>&1; echo "rc=$?" >> "$R/$d.log")
done
echo "logs: $R/*.log"
