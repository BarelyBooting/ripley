#!/usr/bin/env bash
# Shows that dependency verification accepts the right artifacts and refuses wrong ones. Run it after changing the keys.
# Usage: bash tools/supply-chain/run-verification-experiments.sh <new empty directory>
# Needs JAVA_HOME (JDK 25), ANDROID_HOME and, for signatures not fetched before, the network. Each case is a copy of HEAD.
#   good        the committed files                                                 must PASS
#   wrongkey    the trusted key ids altered                                         must FAIL
#   badsha      wrong sha256 for kotlin-stdlib, whose signing key is ignored        must FAIL
#   badsigned   wrong sha256 for an androidx artifact, whose signature is good      must FAIL
#   unknownkey  the entry for Kotlin's key taken off the ignored list               must FAIL
set -u
R=${1:?new empty directory}; W=$(cd "$(dirname "$0")/../.." && pwd)
[ -z "$(ls -A "$R" 2>/dev/null)" ] || { echo "the directory must be empty"; exit 2; }
: "${JAVA_HOME:?}" "${ANDROID_HOME:?}"
bad=0
for c in good wrongkey badsha badsigned unknownkey; do
  mkdir -p "$R/$c"; git -C "$W" archive HEAD | tar -x -C "$R/$c"
  python -I - "$R/$c/gradle/verification-metadata.xml" "$c" <<'PY' || exit 2
import re, sys
p, case = sys.argv[1:]
s = t = open(p, encoding="utf-8", newline="").read()
def sha(name):
    # Every version of it: the file also lists versions this build only considers and never loads.
    return re.sub(r'(<artifact name="' + name + r'">\s*<sha256 value=")(.)', lambda m: m[1] + ("0" if m[2] != "0" else "1"), s)
if case == "wrongkey": t = re.sub(r'(<trusted-key id=")(.)', lambda m: m[1] + ("1" if m[2] != "1" else "2"), s)
if case == "badsha": t = sha(r"kotlin-stdlib-[0-9.]+\.jar")
if case == "badsigned": t = sha(r"activity-[0-9.]+\.aar")
if case == "unknownkey": t = re.sub(r'\s*<ignored-key id="6A0975F8B1127B83"[^>]*>', "", s)
if case != "good" and t == s: sys.exit("could not make the case " + case)
open(p, "w", encoding="utf-8", newline="").write(t)
PY
  (cd "$R/$c" && ./gradlew --console=plain :app:checkDebugAarMetadata :app:compileDebugUnitTestKotlin > "$R/$c.log" 2>&1); rc=$?
  # A refusal counts only when verification is what refused.
  if [ $rc = 0 ]; then got=PASS; elif grep -q "Dependency verification failed" "$R/$c.log"; then got=FAIL; else got=COULD-NOT-RUN; fi
  want=FAIL; [ $c = good ] && want=PASS
  [ $got = $want ] || bad=1
  echo "$c: $got (must $want)"
done
echo "logs: $R/*.log"
exit $bad
