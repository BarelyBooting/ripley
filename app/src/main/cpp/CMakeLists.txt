cmake_minimum_required(VERSION 3.22.1)
project(barelyrip C)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
include(FetchContent)
set(RIPLIB_INSTALL OFF CACHE BOOL "" FORCE)
set(RIPLIB_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(RIPLIB_ENABLE_DEBUG_DIRECTIVE OFF CACHE BOOL "" FORCE)
# RIPley stand-in data headers (third_party/ data, generated tables) used by the patched riplib.
set(RIPLIB_STANDIN_DIR "${CMAKE_CURRENT_SOURCE_DIR}/standin")
# RIPley provenance edits (docs/PATCH-LAYER.md). A CMake script rather than a git patch: a git diff would
# carry the removed historical data. FetchContent's PATCH_COMMAND runs only at first population, so an
# edit to a patch input never reached an existing build dir (2026-12-06). Patching is therefore done here,
# at every configure, by patches/apply-patch.cmake: restore the pin, re-patch when the input stamp changed,
# and fail if the expected markers are absent.
set(RIPLEY_RIPLIB_PATCH "${CMAKE_CURRENT_SOURCE_DIR}/patches/riplib-provenance.cmake")
set(RIPLEY_RIPLIB_APPLY "${CMAKE_CURRENT_SOURCE_DIR}/patches/apply-patch.cmake")
# Pinned by commit, not tag (M0 finding 3). v2.0.1 resolves to this commit on 2026-11-30.
set(RIPLEY_RIPLIB_PIN cc1186c9b012e56566a1f1b8d3ff788a85821ee8)
if(POLICY CMP0169)
    cmake_policy(SET CMP0169 OLD)  # FetchContent_Populate on its own: patching sits between populate and add_subdirectory
endif()
FetchContent_Declare(riplib
    GIT_REPOSITORY https://github.com/BradHawthorne/riplib.git
    GIT_TAG ${RIPLEY_RIPLIB_PIN}
    GIT_SHALLOW TRUE)
FetchContent_GetProperties(riplib)
if(NOT riplib_POPULATED)
    FetchContent_Populate(riplib)
endif()
# Stamp: SHA-256 over the patch script, the apply script and every file under standin/ (names and contents).
file(GLOB_RECURSE RIPLEY_STANDIN_FILES CONFIGURE_DEPENDS "${RIPLIB_STANDIN_DIR}/*")
list(SORT RIPLEY_STANDIN_FILES)
set(RIPLEY_PATCH_INPUTS "${RIPLEY_RIPLIB_PATCH}" "${RIPLEY_RIPLIB_APPLY}" ${RIPLEY_STANDIN_FILES})
set(_stamp_src "")
foreach(f IN LISTS RIPLEY_PATCH_INPUTS)
    file(SHA256 "${f}" _h)
    get_filename_component(_n "${f}" NAME)
    string(APPEND _stamp_src "${_n}=${_h};")
endforeach()
string(SHA256 RIPLEY_PATCH_STAMP "${_stamp_src}")
# Re-run configure when any input changes (Ninja/Make regenerate through this property).
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS ${RIPLEY_PATCH_INPUTS})
execute_process(
    COMMAND "${CMAKE_COMMAND}" "-DRIPLEY_STANDIN_DIR=${RIPLIB_STANDIN_DIR}" "-DRIPLEY_PIN=${RIPLEY_RIPLIB_PIN}"
            "-DRIPLEY_PATCH_STAMP=${RIPLEY_PATCH_STAMP}" -P "${RIPLEY_RIPLIB_APPLY}"
    WORKING_DIRECTORY "${riplib_SOURCE_DIR}"
    RESULT_VARIABLE _patch_rc)
if(NOT _patch_rc EQUAL 0)
    message(FATAL_ERROR "riplib patch step failed (${_patch_rc}); see the output above")
endif()
add_subdirectory("${riplib_SOURCE_DIR}" "${riplib_BINARY_DIR}")
add_library(barelyrip SHARED bridge.c feed_core.c coord_size.c)
target_link_libraries(barelyrip PRIVATE riplib::riplib)
