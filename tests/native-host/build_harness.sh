#!/usr/bin/env bash
# Build the host harness against the pinned RIPlib tree.
#
# Usage: tests/native-host/build_harness.sh <output-exe>
# Environment:
#   RIPLIB_DIR   RIPlib checkout (default: the RIPley work tree copy). Must be at the pinned commit.
#   CC           C compiler (default: gcc). clang works too, e.g. CC=clang.
#   EXTRA_CFLAGS extra flags, e.g. the sanitizer set.
#   LDLIBS       link libraries (default -lm). Empty for the MSVC clang target, where libm is in the UCRT.
#   FEED_CORE    feed loop source to compile (default app/src/main/cpp/feed_core.c). Used only by the
#                planted-defect mutants in qualify_m3.py.
# Exit: 0 built; 3 could-not-run (RIPlib missing or not at the pin); other non-zero = build failure.
set -u
PIN=cc1186c9b012e56566a1f1b8d3ff788a85821ee8
RIPLIB_DIR="${RIPLIB_DIR:-work-riplib/riplib-v2.0.1}"
CC="${CC:-gcc}"
out="${1:?output path required}"
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"

head="$(git -C "$RIPLIB_DIR" rev-parse HEAD 2>/dev/null)" || { echo "COULD-NOT-RUN: no RIPlib checkout at $RIPLIB_DIR"; exit 3; }
[ "$head" = "$PIN" ] || { echo "COULD-NOT-RUN: RIPlib HEAD $head is not the pin $PIN"; exit 3; }

# The patched checkout (docs/PATCH-LAYER.md) has no icons/ data sources; the stand-in headers
# live in app/src/main/cpp/standin. The pinned tree keeps the original icon data files.
ICON_SOURCES=""
if [ -f "$RIPLIB_DIR/icons/rip_icons_data.c" ]; then
  ICON_SOURCES="$RIPLIB_DIR/icons/rip_icons_data.c $RIPLIB_DIR/icons/rip_icns_data.c"
fi
# shellcheck disable=SC2086
"$CC" -O1 -g -Wall -Wextra -std=c11 ${EXTRA_CFLAGS:-} \
  -I "$RIPLIB_DIR/include" -I "$RIPLIB_DIR/src" -I "$RIPLIB_DIR/fonts" -I "$RIPLIB_DIR/icons" \
  -I "$root/app/src/main/cpp" -I "$root/app/src/main/cpp/standin" \
  "$here/rip_harness.c" "${FEED_CORE:-$root/app/src/main/cpp/feed_core.c}" "$root/app/src/main/cpp/coord_size.c" \
  "$RIPLIB_DIR"/src/drawing.c "$RIPLIB_DIR"/src/bgi_font.c "$RIPLIB_DIR"/src/ripscrip.c \
  "$RIPLIB_DIR"/src/ripscrip2.c "$RIPLIB_DIR"/src/rip_icons.c "$RIPLIB_DIR"/src/rip_icn.c \
  "$RIPLIB_DIR"/src/rip_preproc.c "$RIPLIB_DIR"/src/rip_variables.c "$RIPLIB_DIR"/src/rip_clipboard.c \
  "$RIPLIB_DIR"/src/riplib_version.c \
  $ICON_SOURCES \
  ${LDLIBS-"-lm"} -o "$out"
