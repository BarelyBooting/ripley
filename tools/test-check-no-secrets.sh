#!/usr/bin/env bash
# Drives tools/check-no-secrets-staged.sh both ways in a throwaway repo (scratch, deleted afterwards).
set -eu
here=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${RIPLEY_SCRATCH:-build/scratch/ripley-release}/secrettest.XXXXXX")
trap 'rm -rf "$T"' EXIT
cd "$T"; git init -q .; git config user.email t@t; git config user.name t
fail=0
expect() { # expect <pass|fail> <label>
  if bash "$here/check-no-secrets-staged.sh" >/dev/null; then r=pass; else r=fail; fi
  if [ "$r" = "$1" ]; then echo "ok   $2 -> $r"; else echo "WRONG $2 -> $r (wanted $1)"; fail=1; fi
  git reset -q; rm -f -- *
}
echo "hello" > a.txt; git add a.txt;                                  expect pass "plain file"
echo "x" > my.jks; git add -f my.jks;                                 expect fail "keystore by name"
B='-----BEGIN PRIV''ATE KEY-----'; printf -- '%s
abc
' "$B" > n.txt; git add n.txt; expect fail "PEM block in innocuous name"
K='store''Password'; echo "${K}=hunter22" > g.txt; git add g.txt;                 expect fail "password assignment"
echo 'read -r -s -p x RIPLEY_DEVKEY_PASS' > ok.sh; git add ok.sh;     expect pass "script mentioning the variable without a value"
echo 'x="${RIPLEY_DEVKEY_PASS:-}"' > ok3.sh; git add ok3.sh;            expect pass "parameter expansion with default"
echo 'ks-pass env:RIPLEY_DEVKEY_PASS' > ok2.sh; git add ok2.sh;       expect pass "env reference"
exit $fail
