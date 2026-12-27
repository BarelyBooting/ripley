# apply-patch.cmake -- idempotent, stamped application of riplib-provenance.cmake (2026-12-06).
#
#   cmake -DRIPLEY_STANDIN_DIR=<dir> -DRIPLEY_PIN=<commit> -DRIPLEY_PATCH_STAMP=<sha256> -P apply-patch.cmake
# Current directory: the RIPlib source dir (a checkout made by FetchContent; never the pinned scratch clone).
#
# Why: FetchContent runs PATCH_COMMAND only when it first populates a checkout, so an edit to the patch
# script or to the stand-in headers never reached an existing build directory (found 2026-12-06: the APK
# and the device tests ran the old patch state). Rules here:
#   1. HEAD must equal the pin, or the configure step fails.
#   2. If the checkout carries the same stamp, nothing is re-patched (only the marker check runs).
#   3. Otherwise the checkout is restored to the pin (checkout -- . and clean -fdx), patched from
#      pristine, and stamped.
#   4. Whatever happened, the expected markers must be present, or the configure step fails.
foreach(v RIPLEY_STANDIN_DIR RIPLEY_PIN RIPLEY_PATCH_STAMP)
    if(NOT ${v})
        message(FATAL_ERROR "apply-patch: ${v} must be given with -D")
    endif()
endforeach()
find_program(GIT_EXE git REQUIRED)
get_filename_component(here "." ABSOLUTE)
function(git_run)
    execute_process(COMMAND "${GIT_EXE}" ${ARGN} WORKING_DIRECTORY "${here}"
        RESULT_VARIABLE rc OUTPUT_VARIABLE out ERROR_VARIABLE err OUTPUT_STRIP_TRAILING_WHITESPACE)
    if(NOT rc EQUAL 0)
        message(FATAL_ERROR "apply-patch: git ${ARGN} failed in ${here}: ${err}")
    endif()
    set(GIT_OUT "${out}" PARENT_SCOPE)
endfunction()

# Refuse to restore anything that is not a RIPlib checkout of its own (the restore deletes files).
if(NOT EXISTS "${here}/.git" OR NOT EXISTS "${here}/src/ripscrip.c")
    message(FATAL_ERROR "apply-patch: ${here} is not a RIPlib checkout")
endif()
git_run(rev-parse HEAD)
if(NOT GIT_OUT STREQUAL RIPLEY_PIN)
    message(FATAL_ERROR "apply-patch: checkout HEAD ${GIT_OUT} is not the pin ${RIPLEY_PIN}")
endif()

set(stamp_file "${here}/.ripley-patch-stamp")
set(have "")
if(EXISTS "${stamp_file}")
    file(READ "${stamp_file}" have)
    string(STRIP "${have}" have)
endif()
if(have STREQUAL RIPLEY_PATCH_STAMP)
    message(STATUS "riplib patch: stamp ${RIPLEY_PATCH_STAMP} unchanged, not re-patched")
else()
    message(STATUS "riplib patch: stamp changed (was '${have}'), restoring the pin and re-patching")
    git_run(checkout -- .)
    git_run(clean -fdx)
    include("${CMAKE_CURRENT_LIST_DIR}/riplib-provenance.cmake")
    file(WRITE "${stamp_file}" "${RIPLEY_PATCH_STAMP}\n")
endif()

# Marker self-check: a checkout without the current patch can never build silently.
file(READ "${here}/src/ripscrip.c" body_rs)
foreach(m "ripley_font0_text" "ripley_region_line" "ripley_charsize.h"
          "ripley_cs(ripley_font(fid)->top - ripley_font(fid)->bottom, fscale)"
          "RIPley patch: font 0 is an 8x8 cell)"
          "RIPley patch: line pattern bit 0 first")
    string(FIND "${body_rs}" "${m}" pos)
    if(pos EQUAL -1)
        message(FATAL_ERROR "apply-patch: marker missing in src/ripscrip.c: ${m} (stale or unpatched checkout)")
    endif()
endforeach()
file(READ "${here}/src/drawing.c" body_dw)
string(FIND "${body_dw}" "RIPley patch: a span of 360 degrees" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/drawing.c: angle span (stale or unpatched checkout)")
endif()
string(FIND "${body_dw}" "RIPley patch: XOR the 4-bit index" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/drawing.c: XOR on palette slots (stale or unpatched checkout)")
endif()
file(READ "${here}/src/bgi_font.c" body_bf)
string(FIND "${body_bf}" "ripley_cs(" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/bgi_font.c: ripley_cs( (stale or unpatched checkout)")
endif()
file(READ "${here}/src/rip_variables.c" body_rv)
string(FIND "${body_rv}" "RIPLEY_HOST_ONLY_TX(prompt_buf" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/rip_variables.c: RIPLEY_HOST_ONLY_TX (stale or unpatched checkout)")
endif()
file(READ "${here}/src/drawing.c" body_dr)
string(FIND "${body_dr}" "RIPley patch (sec-chain): work budget" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/drawing.c: sec-chain work budget (stale or unpatched checkout)")
endif()
string(FIND "${body_rs}" "RIPley patch (sec-chain): RipMux alone answers ESC[!" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/ripscrip.c: sec-chain ESC[! patch (stale or unpatched checkout)")
endif()
string(FIND "${body_rs}" "RIPley patch (M6): no audio path" pos)
if(pos EQUAL -1)
    message(FATAL_ERROR "apply-patch: marker missing in src/ripscrip.c: M6 audio patch (stale or unpatched checkout)")
endif()
foreach(m "RIPley patch 16 to 18" "ripley_line(x0, y0, x1, y1);" "RIPley patch 17 */")
    string(FIND "${body_dr}" "${m}" pos)
    if(pos EQUAL -1)
        message(FATAL_ERROR "apply-patch: marker missing in src/drawing.c: ${m} (stale or unpatched checkout)")
    endif()
endforeach()
foreach(m "RIPley patch 17: ripley_raster.h keeps the RIP order" "RIPley patch 19: true from" "RIPley patch 20: solid face" "RIPley patch 21: last frame row"
        "RIPley patch 22: ripley_raster.h" "RIPley patch 23 " "RIPley patch 24: true when" "bs->height > 0) {   /* RIPley patch 25" "ripley_font(fid)->strokes);   /* RIPley patch 26 */")
    string(FIND "${body_rs}" "${m}" pos)
    if(pos EQUAL -1)
        message(FATAL_ERROR "apply-patch: marker missing in src/ripscrip.c: ${m} (stale or unpatched checkout)")
    endif()
endforeach()
if(NOT EXISTS "${RIPLEY_STANDIN_DIR}/ripley_charsize.h")
    message(FATAL_ERROR "apply-patch: ${RIPLEY_STANDIN_DIR}/ripley_charsize.h missing")
endif()
if(EXISTS "${here}/fonts")
    message(FATAL_ERROR "apply-patch: fonts/ still present in the checkout (historical data not removed)")
endif()
message(STATUS "riplib patch: markers present")
