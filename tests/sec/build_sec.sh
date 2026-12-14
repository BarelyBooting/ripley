#!/usr/bin/env bash
# Build a sec-chain host test against the patched RIPlib checkout (same recipe as tests/native-host/build_harness.sh).
# Usage: RIPLIB_DIR=<patched checkout> bash tests/sec/build_sec.sh <source.c> <out.exe> [san]
# Environment: CC (default gcc; use clang with "san" for ASan+UBSan), FEED_CORE (planted-defect mutant of feed_core.c),
#   EXTRA_SRC (extra sources), EXTRA_CFLAGS, LDLIBS. Exit 3 = could-not-run (RIPlib missing, wrong pin, or unpatched).
set -eu
src="${1:?source}"; out="${2:?output}"; mode="${3:-}"
PIN=cc1186c9b012e56566a1f1b8d3ff788a85821ee8
RIPLIB_DIR="${RIPLIB_DIR:?RIPLIB_DIR required}"
here="$(cd "$(dirname "$0")" && pwd)"; root="$(cd "$here/../.." && pwd)"
[ "$(git -C "$RIPLIB_DIR" rev-parse HEAD 2>/dev/null)" = "$PIN" ] || { echo "COULD-NOT-RUN: RIPlib not at the pin"; exit 3; }
[ -f "$RIPLIB_DIR/.ripley-patch-stamp" ] || { echo "COULD-NOT-RUN: checkout is not the patched tree"; exit 3; }
CC="${CC:-gcc}"
SAN="-O1 -g"
[ "$mode" = fast ] && SAN="-O2 -g"
[ "$mode" = san ] && SAN="-O1 -g -fsanitize=address,undefined -fno-sanitize-recover=all -fno-omit-frame-pointer"
SRC="$RIPLIB_DIR/src"
# shellcheck disable=SC2086
"$CC" $SAN -Wall -Wextra -std=c11 -D_CRT_SECURE_NO_WARNINGS ${EXTRA_CFLAGS:-} \
  -I "$RIPLIB_DIR/include" -I "$SRC" -I "$root/app/src/main/cpp" -I "$root/app/src/main/cpp/standin" \
  "$src" ${EXTRA_SRC:-} "${FEED_CORE:-$root/app/src/main/cpp/feed_core.c}" "$root/app/src/main/cpp/coord_size.c" \
  "$SRC"/drawing.c "$SRC"/bgi_font.c "$SRC"/ripscrip.c "$SRC"/ripscrip2.c "$SRC"/rip_icons.c "$SRC"/rip_icn.c \
  "$SRC"/rip_preproc.c "$SRC"/rip_variables.c "$SRC"/rip_clipboard.c "$SRC"/riplib_version.c \
  ${LDLIBS-"-lm"} -o "$out"
