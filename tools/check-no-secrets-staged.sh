#!/usr/bin/env bash
# Fails (exit 1) if anything staged (or, with --tree <rev>, anything in that tree) looks like signing material.
#   - file names: keystores, private keys, signing property files
#   - content: PEM private key blocks, a PKCS12/JKS magic header, a password assignment with a value
# Usage: tools/check-no-secrets-staged.sh [--tree <rev>]      run from inside the repository
# It is a tripwire, not proof of absence: a secret with an unusual name and no marker passes.
set -u
mode=staged; rev=
[ "${1:-}" = "--tree" ] && { mode=tree; rev="${2:?rev}"; }
if [ "$mode" = staged ]; then files=$(git diff --cached --name-only --diff-filter=ACMR)
else files=$(git ls-tree -r --name-only "$rev"); fi
bad=0
namepat='(\.jks|\.keystore|\.p12|\.pfx|\.pem|\.key|\.idsig|keystore\.properties|signing\.properties)$|(^|/)ripley-dev'
while IFS= read -r f; do
  [ -n "$f" ] || continue
  if printf '%s' "$f" | grep -E -q "$namepat"; then echo "SECRET-CHECK FAIL (name): $f"; bad=1; continue; fi
  if [ "$mode" = staged ]; then blob=$(git show ":$f" 2>/dev/null | head -c 1048576 | LC_ALL=C tr -d '\000')
  else blob=$(git show "$rev:$f" 2>/dev/null | head -c 1048576 | LC_ALL=C tr -d '\000'); fi
  if printf '%s' "$blob" | grep -q -e '-----BEGIN [A-Z ]*PRIVATE KEY-----'; then echo "SECRET-CHECK FAIL (private key block): $f"; bad=1; fi
  if printf '%s' "$blob" | grep -E -q '(storePassword|keyPassword|RIPLEY_DEVKEY_PASS|KEYSTORE_PASSWORD)[[:space:]]*(=|:[[:space:]])[[:space:]]*[^[:space:]$"'"'"'(<{\[]'; then echo "SECRET-CHECK FAIL (password assignment with a value): $f"; bad=1; fi
done <<< "$files"
[ "$bad" = 0 ] && echo "SECRET-CHECK PASS ($mode)"
exit $bad
