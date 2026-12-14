#!/usr/bin/env bash
# Build the M6 fuzz driver against a patched RIPlib checkout, with ASan+UBSan (must be together).
# Usage: RIPLIB_DIR=<patched checkout> bash tests/fuzz/build_fuzz.sh <out.exe> [unsan|libfuzzer]
#   default: -fsanitize=address,undefined -fno-sanitize-recover=all
#   unsan:   no sanitizers, -O2 (timing / throughput measurement)
#   libfuzzer: -fsanitize=fuzzer,address,undefined, entry LLVMFuzzerTestOneInput
# CS_SRC / FEED_CORE override the glue sources (planted-defect mutants for the guards).
# Needs clang on PATH (the LLVM bin directory) and, to RUN a sanitized build, the ASan runtime DLL dir on PATH
# (LLVM's lib\clang\<version>\lib\windows).
set -eu
out="${1:?output path}"; mode="${2:-san}"
here="$(cd "$(dirname "$0")" && pwd)"; root="$(cd "$here/../.." && pwd)"
RIPLIB_DIR="${RIPLIB_DIR:?RIPLIB_DIR required}"
pin=cc1186c9b012e56566a1f1b8d3ff788a85821ee8
[ "$(git -C "$RIPLIB_DIR" rev-parse HEAD)" = "$pin" ] || { echo "COULD-NOT-RUN: RIPlib not at pin"; exit 3; }
[ -f "$RIPLIB_DIR/.ripley-patch-stamp" ] || { echo "COULD-NOT-RUN: checkout is not the patched tree"; exit 3; }
case "$mode" in
  san)       SAN="-O1 -g -fsanitize=address,undefined -fno-sanitize-recover=all -fno-omit-frame-pointer -include $here/objsize_check.h";;
  unsan)     SAN="-O2 -g";;
  libfuzzer) SAN="-O1 -g -fsanitize=fuzzer,address,undefined -fno-sanitize-recover=all -DLIBFUZZER -include $here/objsize_check.h";;
esac
SRC="$RIPLIB_DIR/src"
# shellcheck disable=SC2086
${CC:-clang} $SAN -Wall -Wextra -std=c11 -D_CRT_SECURE_NO_WARNINGS ${EXTRA_CFLAGS:-} \
  -I "$RIPLIB_DIR/include" -I "$SRC" -I "$root/app/src/main/cpp" -I "$root/app/src/main/cpp/standin" \
  "$here/fuzz_driver.c" "${FEED_CORE:-$root/app/src/main/cpp/feed_core.c}" "${CS_SRC:-$root/app/src/main/cpp/coord_size.c}" \
  "$SRC"/drawing.c "$SRC"/bgi_font.c "$SRC"/ripscrip.c "$SRC"/ripscrip2.c "$SRC"/rip_icons.c "$SRC"/rip_icn.c \
  "$SRC"/rip_preproc.c "$SRC"/rip_variables.c "$SRC"/rip_clipboard.c "$SRC"/riplib_version.c \
  -lpsapi -o "$out"
