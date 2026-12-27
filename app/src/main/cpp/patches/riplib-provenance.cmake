# riplib-provenance.cmake -- RIPley provenance edits to a RIPlib checkout (pinned commit cc1186c9).
#
# Run by FetchContent as PATCH_COMMAND, with the current directory set to the riplib source dir:
#   cmake -DRIPLEY_STANDIN_DIR=<app/src/main/cpp/standin> -P riplib-provenance.cmake
#
# Why a CMake script and not a git patch: a git diff would carry every removed line, which is
# the historical font, icon and DLL-derived data, into this repository. This script names only
# anchors (short text that stays in the upstream file) and deletes by range, so the removed data
# never enters the RIPley tree or its history. Every anchor must match exactly once, or the
# configure step fails, so a different upstream revision cannot be patched silently.
#
# Edits (see docs/PATCH-LAYER.md):
#   CMakeLists.txt : icon sources and the fonts/ and icons/ include dirs and install rules removed;
#                    the RIPley stand-in include dir added.
#   src/ripscrip.c : BGI font and CP437 includes replaced by ripley_standin_data.h; the
#                    DLL-derived rip_sin_q14, rip_marker_pts/glyph and rip_argtypes removed;
#                    ripley_derived_tables.h included in their place.
#   src/rip_icons.c: icon data includes replaced by ripley_standin_icons.h.
#   fonts/, icons/ : deleted from the checkout (not compiled; not in the APK).

cmake_minimum_required(VERSION 3.22)

if(NOT RIPLEY_STANDIN_DIR)
    message(FATAL_ERROR "riplib-provenance: RIPLEY_STANDIN_DIR must be given with -D")
endif()

# The working directory is the riplib checkout.
get_filename_component(_rp_root "." ABSOLUTE)

# rp_count(<text> <needle> <out>): number of non-overlapping occurrences of needle in text.
function(rp_count text needle out)
    set(n 0)
    set(rest "${text}")
    string(LENGTH "${needle}" nl)
    while(TRUE)
        string(FIND "${rest}" "${needle}" p)
        if(p EQUAL -1)
            break()
        endif()
        math(EXPR n "${n} + 1")
        math(EXPR cut "${p} + ${nl}")
        string(SUBSTRING "${rest}" ${cut} -1 rest)
    endwhile()
    set(${out} ${n} PARENT_SCOPE)
endfunction()

# rp_join(<out> <part>...): concatenates its parts. Adjacent quoted strings are separate
# arguments in CMake, so every multi-line anchor or replacement is built through this.
function(rp_join out)
    set(s "")
    math(EXPR last "${ARGC} - 1")
    if(last GREATER 0)
        foreach(i RANGE 1 ${last})
            set(s "${s}${ARGV${i}}")
        endforeach()
    endif()
    set(${out} "${s}" PARENT_SCOPE)
endfunction()

# rp_replace_once(<file-var> <old> <new> <label>): replace the single occurrence of old.
function(rp_replace_once path old new label)
    file(READ "${path}" t)
    rp_count("${t}" "${old}" n)
    if(NOT n EQUAL 1)
        message(FATAL_ERROR "riplib-provenance: ${label}: anchor found ${n} times in ${path}, expected 1")
    endif()
    string(FIND "${t}" "${old}" p)
    string(LENGTH "${old}" ol)
    math(EXPR after "${p} + ${ol}")
    string(SUBSTRING "${t}" 0 ${p} head)
    string(SUBSTRING "${t}" ${after} -1 tail)
    file(WRITE "${path}" "${head}${new}${tail}")
endfunction()

# rp_cut(<path> <start> <mid> <end> <new> <label>): replace text from start through the end of
# the first <end> found after <mid> (which must itself follow the unique <start>) by <new>.
# Pass an empty <mid> to take the first <end> after <start>.
function(rp_cut path start mid end new label)
    file(READ "${path}" t)
    rp_count("${t}" "${start}" n)
    if(NOT n EQUAL 1)
        message(FATAL_ERROR "riplib-provenance: ${label}: start anchor found ${n} times, expected 1")
    endif()
    string(FIND "${t}" "${start}" s)
    string(SUBSTRING "${t}" ${s} -1 tail_from_s)
    set(from_pos ${s})
    if(NOT "${mid}" STREQUAL "")
        string(FIND "${tail_from_s}" "${mid}" m_rel)
        if(m_rel EQUAL -1)
            message(FATAL_ERROR "riplib-provenance: ${label}: middle anchor missing")
        endif()
        math(EXPR from_pos "${s} + ${m_rel}")
        string(SUBSTRING "${t}" ${from_pos} -1 tail_from_s)
    endif()
    string(FIND "${tail_from_s}" "${end}" e_rel)
    if(e_rel EQUAL -1)
        message(FATAL_ERROR "riplib-provenance: ${label}: end anchor missing")
    endif()
    string(LENGTH "${end}" el)
    math(EXPR end_abs "${from_pos} + ${e_rel} + ${el}")
    string(SUBSTRING "${t}" 0 ${s} head)
    string(SUBSTRING "${t}" ${end_abs} -1 tail)
    file(WRITE "${path}" "${head}${new}${tail}")
endfunction()

# ---- CMakeLists.txt ---------------------------------------------------------------------------
set(_cm "${_rp_root}/CMakeLists.txt")
rp_join(_old "    src/riplib_version.c\n" "    icons/rip_icons_data.c\n" "    icons/rip_icns_data.c\n" ")\n")
rp_join(_new "    src/riplib_version.c\n" ")\n")
rp_replace_once("${_cm}" "${_old}" "${_new}" "CMake sources")

rp_join(_new
    "add_library(riplib::riplib ALIAS riplib)\n"
    "\n"
    "# RIPley patch: stand-in data headers come from the RIPley tree, not from fonts/ or icons/.\n"
    "if(NOT RIPLIB_STANDIN_DIR)\n"
    "    message(FATAL_ERROR \"RIPLIB_STANDIN_DIR must be set by the RIPley build\")\n"
    "endif()\n"
    "target_include_directories(riplib PRIVATE \"\${RIPLIB_STANDIN_DIR}\")\n")
rp_replace_once("${_cm}" "add_library(riplib::riplib ALIAS riplib)\n" "${_new}" "CMake alias")

rp_join(_old
    "    \$<BUILD_INTERFACE:\${CMAKE_CURRENT_SOURCE_DIR}/fonts>\n"
    "    \$<BUILD_INTERFACE:\${CMAKE_CURRENT_SOURCE_DIR}/icons>\n")
rp_replace_once("${_cm}" "${_old}" "" "CMake public include dirs")

rp_join(_old
    "    install(DIRECTORY fonts/\n"
    "        DESTINATION \${CMAKE_INSTALL_INCLUDEDIR}\n"
    "        FILES_MATCHING PATTERN \"*.h\"\n"
    "    )\n"
    "    install(DIRECTORY icons/\n"
    "        DESTINATION \${CMAKE_INSTALL_INCLUDEDIR}\n"
    "        FILES_MATCHING PATTERN \"*.h\"\n"
    "    )\n")
rp_replace_once("${_cm}" "${_old}" "" "CMake install rules")

# ---- src/ripscrip.c ---------------------------------------------------------------------------
set(_rs "${_rp_root}/src/ripscrip.c")
foreach(_font trip litt sans goth scri simp tscr lcom euro bold)
    rp_replace_once("${_rs}" "#include \"font_bgi_${_font}.h\"\n" "" "font include ${_font}")
endforeach()
rp_replace_once("${_rs}"
    "#include \"font_cp437_8x16.h\"\n"
    "#include \"ripley_standin_data.h\"  /* RIPley stand-in fonts and 8x16 bitmap font */\n#include \"ripley_charsize.h\"     /* RIPley patch: BGI charsize table */\n"
    "cp437 include")

rp_join(_new
    " * The Q14 sine table is generated by the RIPley patch as trunc(16384 * sin(a deg)) and\n"
    " * lives in ripley_derived_tables.h.  It is pure mathematics: no table is transcribed\n"
    " * from a binary.  Cosine is sin(a + 90), as before. */\n")
rp_cut("${_rs}"
    " * The table below is the driver's own Q14 sine table, transcribed verbatim"
    ""
    "serves both with a worst-case error of 1/16384 of a radius. */\n"
    "${_new}"
    "sine comment")

rp_cut("${_rs}"
    "static const int16_t rip_sin_q14[360] = {"
    ""
    "\n};\n"
    "#include \"ripley_derived_tables.h\"  /* rip_sin_q14, marker outlines, argument types */\n"
    "sine table")

rp_cut("${_rs}"
    "/* Generated by scripts/dll-marker-glyphs.py -- do not edit by hand."
    "static const struct { uint16_t off; uint8_t n; } rip_marker_glyph[36] = {"
    "\n};\n"
    ""
    "marker outlines")
rp_replace_once("${_rs}"
    "Marker 0 has no outline in the driver's table:"
    "Marker 0 has no outline in the marker table:"
    "marker comment")

rp_cut("${_rs}"
    "/* Generated by scripts/dll-argtypes.py -- do not edit by hand."
    ""
    "#define RIP_ARGTYPES_COUNT 56\n"
    "/* Argument types: see ripley_derived_tables.h (RIPley patch). */\n"
    "argument types")

# ---- src/ripscrip.c: graphics-text font 0 (docs/FONT-METRICS.md, section 11) --------------------
# Font 0 is an 8x8 cell, magnified exactly by the font size, anchored at the top of the cell
# (RIPterm 1.54 measurements, docs/RIPTERM-REFERENCE-2026-12-06.md items 3). Only RIP_TEXT and
# RIP_TEXT_XY (rip_render_text) change; the text window, buttons and region text keep the 16-row cell.
rp_join(_new
    "/* RIPley patch: graphics-text font 0 is an 8x8 cell (cp437_8x8, bit 0 = leftmost pixel), magnified\n"
    " * exactly by the font size.  Size 1 goes through draw_text as before; larger sizes draw each set\n"
    " * source pixel as a size-by-size block.  Size is clamped to 10 like the stroke fonts. */\n"
    "static int16_t ripley_f0_size(uint8_t size) {\n"
    "    return size == 0 ? 1 : (size > 10 ? 10 : size);\n"
    "}\n"
    "\n"
    "static void ripley_font0_text(int16_t x, int16_t y, const char *str, int len,\n"
    "                              uint8_t size, uint8_t fg) {\n"
    "    int16_t n = ripley_f0_size(size);\n"
    "    if (n == 1) {\n"
    "        draw_text(x, y, str, len, cp437_8x8, 8, fg, 0xFF);\n"
    "        return;\n"
    "    }\n"
    "    draw_set_color(fg);\n"
    "    for (int i = 0; i < len; i++) {\n"
    "        int16_t cx = (int16_t)(x + i * 8 * n);\n"
    "        if (cx > 639 || cx + 8 * n <= 0) continue;\n"
    "        for (int row = 0; row < 8; row++) {\n"
    "            uint8_t bits = cp437_8x8[((uint16_t)(uint8_t)str[i] << 3) | (uint16_t)row];\n"
    "            for (int bit = 0; bit < 8; bit++) {\n"
    "                if (!((bits >> bit) & 1)) continue;\n"
    "                for (int dy = 0; dy < n; dy++)\n"
    "                    draw_hline((int16_t)(cx + bit * n), (int16_t)(y + row * n + dy), n);\n"
    "            }\n"
    "        }\n"
    "    }\n"
    "}\n"
    "\n"
    "/* Unescape, variable-expand, justify, and render a text parameter at the")
rp_replace_once("${_rs}"
    "/* Unescape, variable-expand, justify, and render a text parameter at the"
    "${_new}"
    "font 0 helper")

rp_join(_old
    "                 : (int16_t)(tlen * 8);\n"
    "    int16_t th = stroke ? (int16_t)(bgi_fonts[fid].top * fscale) : 16;\n")
rp_join(_new
    "                 : (int16_t)(tlen * 8 * ripley_f0_size(fscale));\n"
    "    int16_t th = stroke ? (int16_t)ripley_cs(bgi_fonts[fid].top, fscale) : (int16_t)(8 * ripley_f0_size(fscale));\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "font 0 width and height")

rp_join(_new
    "    /* RIPley patch: bitmap font 0 is anchored at the top of its cell (RIPterm 1.54), so the default\n"
    "     * bottom justification applies to stroke text only.  Horizontal stroke text is anchored at the\n"
    "     * top of its text box too: the baseline is anchor + (cap + |descender|) x charsize factor\n"
    "     * (RIPterm 1.54, 20 of 20 measured, docs/FONT-METRICS.md section 12).  Vertical stroke text\n"
    "     * (direction not 0) keeps the earlier placement: its RIPterm placement was not measured. */\n"
    "    if (s->font_vjust == 0 && stroke && s->font_dir == 0)\n"
    "        ty = (int16_t)(ty + ripley_cs(bgi_fonts[fid].top - bgi_fonts[fid].bottom, fscale));\n"
    "    else if (s->font_vjust == 0 && stroke) ty = (int16_t)(ty - th);\n")
rp_replace_once("${_rs}"
    "    if (s->font_vjust == 0)      ty = (int16_t)(ty - th);\n"
    "${_new}"
    "font 0 vertical anchor")

rp_replace_once("${_rs}"
    "        draw_text(tx, ty, vbuf, tlen, cp437_8x16, 16, tc, 0xFF);\n        adv = tw;\n"
    "        ripley_font0_text(tx, ty, vbuf, tlen, fscale, tc);\n        adv = tw;\n"
    "font 0 draw")

# ---- src/ripscrip.c: RIP_REGION_TEXT justify (docs/FONT-METRICS.md, section 11) -------------------
# RIPlib skipped the justify byte (tstart = 1) and never read it, so justify 1 left lines ragged.
# The 1.54 spec (ripscrip/3.1-text-regions.md, RIP_REGION_TEXT) says justify 1 pads each run of spaces
# by about the same number of pixels so the line ends at the right edge of the region. RIPterm 1.54
# puts the last ink column at x1 for a line ending in H (ink columns 0 to 6 of an 8-pixel cell), so the
# line is padded to x1 - x0 + 2 pixels of cell width. Cell and line height stay 8x16 (not measured).
rp_join(_new
    "/* RIPley patch: one RIP_REGION_TEXT line.  justify 0: left-aligned.  justify 1: every run of spaces\n"
    " * between words gets an equal share of the spare pixels (the first runs get the remainder), so the\n"
    " * last ink column lands on x1 (RIPterm 1.54, ink of an 8-pixel cell ends in its column 6). */\n"
    "static void ripley_region_line(int16_t x0, int16_t x1, int16_t y, const char *str, int len,\n"
    "                               int justify, uint8_t fg) {\n"
    "    int end = len;\n"
    "    int gaps = 0;\n"
    "    int i;\n"
    "    int spare;\n"
    "    int extra;\n"
    "    int rem;\n"
    "    int g = 0;\n"
    "    int16_t x = x0;\n"
    "    while (end > 0 && str[end - 1] == ' ') end--;\n"
    "    if (justify) {\n"
    "        i = 0;\n"
    "        while (i < end && str[i] == ' ') i++;\n"
    "        for (; i < end; i++)\n"
    "            if (str[i] == ' ' && str[i - 1] != ' ') gaps++;\n"
    "    }\n"
    "    spare = (int)x1 - (int)x0 + 2 - end * 8;\n"
    "    if (!justify || gaps == 0 || spare <= 0) {\n"
    "        draw_text(x0, y, str, len, cp437_8x16, 16, fg, 0xFF);\n"
    "        return;\n"
    "    }\n"
    "    extra = spare / gaps;\n"
    "    rem = spare % gaps;\n"
    "    i = 0;\n"
    "    while (i < end) {\n"
    "        int j = i;\n"
    "        int is_space = (str[i] == ' ');\n"
    "        while (j < end && (str[j] == ' ') == is_space) j++;\n"
    "        if (is_space) {\n"
    "            if (i > 0) {\n"
    "                x = (int16_t)(x + (j - i) * 8 + extra + (g < rem ? 1 : 0));\n"
    "                g++;\n"
    "            } else {\n"
    "                x = (int16_t)(x + (j - i) * 8);\n"
    "            }\n"
    "        } else {\n"
    "            draw_text(x, y, str + i, j - i, cp437_8x16, 16, fg, 0xFF);\n"
    "            x = (int16_t)(x + (j - i) * 8);\n"
    "        }\n"
    "        i = j;\n"
    "    }\n"
    "}\n"
    "\n"
    "/* Unescape, variable-expand, justify, and render a text parameter at the")
rp_replace_once("${_rs}"
    "/* Unescape, variable-expand, justify, and render a text parameter at the"
    "${_new}"
    "region text helper")

rp_join(_old
    "                    draw_text(s->text_block.x0, s->text_block.cur_y,\n"
    "                              vbuf, tlen, cp437_8x16, 16, tc, 0xFF);\n")
rp_join(_new
    "                    ripley_region_line(s->text_block.x0, s->text_block.x1, s->text_block.cur_y,\n"
    "                                       vbuf, tlen, p[0] == '1', tc);\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "region text call")

# ---- RIP_BUTTON label (render-fidelity, 2026-12-06) -------------------------------------------------
# A button label in font 0 is drawn with the 8x8 cell at the current font size, centred in the button
# (RIPterm 1.54, own document Q4b: label ink rows 326 to 333 in a button 320 to 340, x from 176 =
# 40 + (560 - 36 x 8) / 2). RIPlib used the 16-row Dominus cell at fixed size 1; that is the 1,205-pixel
# difference in FIERO rows 373 to 386. Labels in stroke fonts keep the earlier path: not measured.
rp_replace_once("${_rs}"
    "int16_t label_y = (int16_t)(by0 + (bh - 16) / 2); /* default: label centered */"
    "int16_t label_y = (int16_t)(by0 + (bh - (s->font_id == 0 ? 8 * ripley_f0_size(s->font_size) : 16)) / 2); /* default: label centered (RIPley patch: font 0 is an 8x8 cell) */"
    "button label y")
rp_join(_old
    "                        int16_t tx = (int16_t)(bx0 + (bw - llen * 8) / 2);\n"
    "                        draw_text(tx, label_y, lbuf, llen, cp437_8x16, 16u, tc, 0xFF);\n")
rp_join(_new
    "                        if (s->font_id == 0) {\n"
    "                            int16_t f0n = ripley_f0_size(s->font_size);\n"
    "                            int16_t tx0 = (int16_t)(bx0 + (bw - llen * 8 * f0n) / 2);\n"
    "                            ripley_font0_text(tx0, label_y, lbuf, llen, s->font_size, tc);\n"
    "                        } else {\n"
    "                            int16_t tx = (int16_t)(bx0 + (bw - llen * 8) / 2);\n"
    "                            draw_text(tx, label_y, lbuf, llen, cp437_8x16, 16u, tc, 0xFF);\n"
    "                        }\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "button label draw")

# ---- line patterns (render-fidelity, 2026-12-06) ----------------------------------------------------
# One pattern bit per pixel, bit 0 first. RIPterm 1.54, own document Q5 rows 262 to 298: dotted draws
# at x offsets 2,3,6,7,... (0xCCCC), centre 3 to 6 and 10 to 15 (0xFC78), dashed 3 to 7 and 11 to 15
# (0xF8F8), the user pattern AAAA (a base-36 value, 0x5292) at offsets 1,4,7,9,12,14. RIPlib used the
# bit-reversed dotted and dashed values, 0xE7E7 for centre, and reversed the user pattern.
# The same values are in the techspec 2.1 (BGI constants; SyncTERM tests pattern & (1 << pp)).
rp_join(_old
    "    case 1:  return 0x3333;                /* dotted */\n"
    "    case 2:  return 0xE7E7;                /* center */\n"
    "    case 3:  return 0x1F1F;                /* dashed */\n"
    "    case 4:  return rip_reverse16(user_pat); /* user_pat is MSB-first on wire */\n")
rp_join(_new
    "    case 1:  return 0xCCCC;                /* dotted (RIPley patch: line pattern bit 0 first) */\n"
    "    case 2:  return 0xFC78;                /* center */\n"
    "    case 3:  return 0xF8F8;                /* dashed */\n"
    "    case 4:  return user_pat;              /* user pattern verbatim */\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "line pattern values")
rp_replace_once("${_rs}"
    "static uint16_t rip_reverse16(uint16_t v) {"
    "static inline uint16_t rip_reverse16(uint16_t v) {"
    "line pattern reverse16 unused")

# ---- angle ranges of 360 degrees or more (render-fidelity, 2026-12-06) ------------------------------
# RIP_OVAL with start 0 and end 360 drew a single pixel column: both angles were reduced modulo 360
# before the range test, so start == end. RIPterm 1.54 draws the full ellipse (own document Q5, red
# oval 0 to 360, 1 of 1). A span of 360 or more is now the whole ellipse; a start equal to an end
# below 360 is still a single angle.
set(_dw "${_rp_root}/src/drawing.c")
rp_replace_once("${_dw}"
    "static bool angle_in_range(int16_t angle, int16_t start, int16_t end) {\n"
    "static bool angle_in_range(int16_t angle, int16_t start, int16_t end) {\n    if ((int)end - (int)start >= 360) return true;   /* RIPley patch: a span of 360 degrees or more is the whole circle */\n"
    "angle range")

# ---- src/bgi_font.c: BGI charsize table (docs/FONT-METRICS.md, section 11) -------------------------
# Stroke coordinates and advances are scaled by the BGI charsize ratio, not by the RIP size itself
# (techspecs/3.1-bgi-stroked-fonts.md, "Scaling"). The table is in ripley_charsize.h.
set(_bg "${_rp_root}/src/bgi_font.c")
rp_replace_once("${_bg}"
    "#include \"drawing.h\"\n"
    "#include \"drawing.h\"\n#include \"ripley_charsize.h\"  /* RIPley patch: BGI charsize table */\n"
    "charsize include")
rp_join(_old
    "        int16_t dx = sx * scale;\n"
    "        int16_t dy = sy * scale;\n")
rp_join(_new
    "        int16_t dx = (int16_t)ripley_cs(sx, scale);\n"
    "        int16_t dy = (int16_t)ripley_cs(sy, scale);\n")
rp_replace_once("${_bg}" "${_old}" "${_new}" "charsize stroke scale")
rp_replace_once("${_bg}"
    "    return font->widths[idx] * scale;"
    "    return (int16_t)ripley_cs(font->widths[idx], scale);"
    "charsize advance")
rp_replace_once("${_bg}"
    "        total += font->widths[idx] * scale;"
    "        total += ripley_cs(font->widths[idx], scale);"
    "charsize string width")

# ---- write and put modes on palette slots (render-fidelity, 2026-12-06) -------------------------------
# The framebuffer holds palette slots (RIPLIB_PALETTE_BASE 240 + index). XOR of two slots clears the high
# nibble, so the result left the palette block and drew black: an XOR line, bar or put-image vanished.
# NOT put-image mode complemented the screen; RIPterm 1.54 copies the icon with its index XOR 0xF (own
# document Q8: yellow and red icon over blue show as blue and cyan). Both operate on the 4-bit index now.
# RIPterm also draws RIP_BAR in COPY mode whatever the write mode is (Q7: the XOR and COPY renders are
# identical), as the specification states ("Uses Write Mode: NO"). Other commands marked NO in the
# specification are not changed: not measured.
rp_replace_once("${_dw}"
    "    case DRAW_MODE_XOR:  return (uint8_t)(dst ^ src);\n"
    "    case DRAW_MODE_XOR:  return (uint8_t)((dst ^ src) | (src & 0xF0));   /* RIPley patch: XOR the 4-bit index, keep the palette block */\n"
    "xor on palette slots")
rp_replace_once("${_dw}"
    "    case DRAW_MODE_NOT:  return (uint8_t)(~dst);\n"
    "    case DRAW_MODE_NOT:  return (uint8_t)(src ^ 0x0F);                   /* RIPley patch: inverted source index, screen not read */\n"
    "not put mode")
rp_join(_old
    "            draw_rect(x0, y0,\n"
    "                      (int16_t)(x1 - x0 + 1),\n"
    "                      (int16_t)(y1 - y0 + 1), true);\n"
    "            draw_set_color(s->palette[s->draw_color & 0x0F]);\n"
    "            if (s->fill_pattern == 0)\n")
rp_join(_new
    "            draw_set_write_mode(DRAW_MODE_COPY);   /* RIPley patch: bars ignore the write mode */\n"
    "            draw_rect(x0, y0,\n"
    "                      (int16_t)(x1 - x0 + 1),\n"
    "                      (int16_t)(y1 - y0 + 1), true);\n"
    "            draw_set_write_mode(s->write_mode);\n"
    "            draw_set_color(s->palette[s->draw_color & 0x0F]);\n"
    "            if (s->fill_pattern == 0)\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "bar copy mode")

# ---- host-directed TX markers (M6, docs/M6-NATIVE-FUZZ.md finding F1) --------------------------------
# RIPlib pushes markers meant for an embedded host's sound chip and input form onto the same TX FIFO
# that carries replies to the BBS: BEL for $BEEP$, 0x3D + token + NUL for $BLIP$ $ALARM$ $PHASER$ $MUSIC$
# and for RIP_PLAY_AUDIO / RIP_PLAY_MIDI (the stream's own file name, up to 64 bytes), and 0x3E + variable
# name + NUL for a RIP_QUERY of an unset variable. RIPley has no audio and no input form, and its bridge
# forwards the whole FIFO to the BBS socket, so any RIP content (a posted message, an upload) could make
# the client type those bytes into the user's session. They are dropped here; replies the protocol defines
# (file query, ESC[! detect, query of a set variable, mouse region text) are untouched.
set(_rv "${_rp_root}/src/rip_variables.c")
rp_replace_once("${_rv}"
    "extern void riplib_host_tx(const char *buf, int len);\n"
    "extern void riplib_host_tx(const char *buf, int len);\n/* RIPley patch (M6): host-directed markers are not sent to the BBS. */\n#define RIPLEY_HOST_ONLY_TX(b, n) ((void)(b), (void)(n))\n"
    "host-only tx macro")
rp_replace_once("${_rv}" "riplib_host_tx(\"\\x07\", 1);" "RIPLEY_HOST_ONLY_TX(\"\\x07\", 1);" "host-only BEEP")
rp_replace_once("${_rv}" "riplib_host_tx(\"\\x3D\" \"BLIP\\0\", 6);" "RIPLEY_HOST_ONLY_TX(\"\\x3D\" \"BLIP\\0\", 6);" "host-only BLIP")
rp_replace_once("${_rv}" "riplib_host_tx(\"\\x3D\" \"ALARM\\0\", 7);" "RIPLEY_HOST_ONLY_TX(\"\\x3D\" \"ALARM\\0\", 7);" "host-only ALARM")
rp_replace_once("${_rv}" "riplib_host_tx(\"\\x3D\" \"PHASER\\0\", 8);" "RIPLEY_HOST_ONLY_TX(\"\\x3D\" \"PHASER\\0\", 8);" "host-only PHASER")
rp_replace_once("${_rv}" "riplib_host_tx(\"\\x3D\" \"MUSIC\\0\", 7);" "RIPLEY_HOST_ONLY_TX(\"\\x3D\" \"MUSIC\\0\", 7);" "host-only MUSIC")
rp_replace_once("${_rv}" "riplib_host_tx(prompt_buf, plen);" "RIPLEY_HOST_ONLY_TX(prompt_buf, plen);" "host-only query prompt")
rp_cut("${_rs}" "case 'A': /* RIP_PLAY_AUDIO" "" "            break;\n"
    "case 'A': /* RIP_PLAY_AUDIO -- RIPley patch (M6): no audio path, and the file name is not sent to the BBS. */\n            break;\n"
    "host-only RIP_PLAY_AUDIO")
rp_cut("${_rs}" "case 'Z': /* RIP_PLAY_MIDI" "" "            break;\n"
    "case 'Z': /* RIP_PLAY_MIDI -- RIPley patch (M6): no audio path, and the file name is not sent to the BBS. */\n            break;\n"
    "host-only RIP_PLAY_MIDI")

# ---- ESC[! detect reply (sec-chain task 1, docs/SEC-CHAIN-STATUS.md) -----------------------------------
# RipMux (Kotlin) is the only party that answers an ESC[! probe: it knows the graphics mode the user chose
# (RIPSCRIP015410, RIPSCRIP020000, or none for ANSI only). RIPlib also answers ESC[! from its idle state
# with a fixed "RIPSCRIP032001" plus LF. RipMux hands RIPlib only RIP lines, but the two disagree about where a
# line ends (for example `!|*|$` + backslash + LF), so a stream can leave RIPlib idle in the middle of what
# RipMux still treats as one RIP line; an ESC[! there made RIPlib send a 15-byte reply the user never
# chose, in a mode that may have RIP switched off, with a version other than the chosen one. The reply is
# dropped here. The protocol replies that remain are listed in docs/SEC-CHAIN-STATUS.md.
rp_replace_once("${_rs}"
    "riplib_host_tx(\"RIPSCRIP032001\\n\", 15);"
    "/* RIPley patch (sec-chain): RipMux alone answers ESC[!; no second reply from the renderer. */"
    "host-only ESC[! detect")

# ---- deterministic work budget (sec-chain, feed_core.h) ---------------------------------------------
# Measured cost amplifiers with the budget off (docs/M6-NATIVE-FUZZ.md "Work budget"): pie and oval-pie fills (per-pixel
# atan2f over the clipped box, about 500 to 700 s per MB), and arcs and oval arcs (one atan2f per plotted point, not
# clipped to the screen, about 17 to 22 s per MB). Each is charged to ripley_work_charge() (feed_core.c) in units of one
# pixel test: pie fills per row before the row runs; arcs per command at entry (6 r, 4 (rx + ry): about the number of
# atan2f calls). When the budget is spent the work is skipped and the parser carries on.
set(_dr "${_rp_root}/src/drawing.c")
rp_replace_once("${_dr}"
    "static int16_t pixel_angle(int16_t dx, int16_t dy) {"
    "extern int ripley_work_charge(int units); /* RIPley patch (sec-chain): work budget, feed_core.c */\nstatic int16_t pixel_angle(int16_t dx, int16_t dy) {"
    "work budget decl")
rp_replace_once("${_dr}"
    "void draw_arc(int16_t cx, int16_t cy, int16_t r,\n              int16_t start_deg, int16_t end_deg) {\n    if (r <= 0) return;"
    "void draw_arc(int16_t cx, int16_t cy, int16_t r,\n              int16_t start_deg, int16_t end_deg) {\n    if (r <= 0) return;\n    if (!ripley_work_charge(6 * (int)r)) return; /* RIPley patch (sec-chain): work budget */"
    "work budget arc")
rp_replace_once("${_dr}"
    "void draw_elliptical_arc(int16_t cx, int16_t cy, int16_t rx, int16_t ry,\n                          int16_t start_deg, int16_t end_deg) {\n    if (rx <= 0 || ry <= 0) return;"
    "void draw_elliptical_arc(int16_t cx, int16_t cy, int16_t rx, int16_t ry,\n                          int16_t start_deg, int16_t end_deg) {\n    if (rx <= 0 || ry <= 0) return;\n    if (!ripley_work_charge(4 * ((int)rx + (int)ry))) return; /* RIPley patch (sec-chain): work budget */"
    "work budget elliptical arc")
rp_replace_once("${_dr}"
    "            for (int16_t px = x0; px <= x1; px++) {\n                int16_t ddx = px - cx, ddy = py - cy;"
    "            if (!ripley_work_charge((int)x1 - (int)x0 + 1)) break; /* RIPley patch (sec-chain): work budget */\n            for (int16_t px = x0; px <= x1; px++) {\n                int16_t ddx = px - cx, ddy = py - cy;"
    "work budget pie row")
rp_replace_once("${_dr}"
    "            for (int16_t px = x0; px <= x1; px++) {\n                int64_t ddx = px - cx, ddy = py - cy;"
    "            if (!ripley_work_charge((int)x1 - (int)x0 + 1)) break; /* RIPley patch (sec-chain): work budget */\n            for (int16_t px = x0; px <= x1; px++) {\n                int64_t ddx = px - cx, ddy = py - cy;"
    "work budget elliptical pie row")

# ---- text window, RIP pixel rows, command-line LF (ri-render-1212, 2026-12-12) -----------------------
# 1. RIP_TEXT_WINDOW takes character-cell coordinates (1.54 spec, 1.4-terminal-ansi-view.md: size 0 8x8
#    cells 0-79 x 0-42, 1 7x8 0-90 x 0-42, 2 8x14 0-79 x 0-24, 3 7x14 0-90 x 0-24, 4 16x14 0-39 x 0-24);
#    RIPlib read them as pixels, so the common `w0010271610` (bottom rows 36-42) became an 80x7-pixel
#    window at the top left. All-zero coordinates make the window invisible (spec): text is dropped.
#    A window covering every cell of its size is the full screen (host VT100 path, as before).
# 2. The LF of the CR LF that ends a RIP command line belongs to the command line, not to the text window.
#    RIPlib ended the command on CR and sent the LF to the text window, which scrolled once per line and
#    cleared the last row with raw byte 0 (not palette slot 0): the 80x16 black block at the top left of
#    14 golden rows, which flood fills could not enter.
# 3. The text-window scroll clears with palette slot 0 (the framebuffer holds slots 240..255).
# 4. RIP_PIXEL covers every frame row of its 350-line source row (rows scale_y(y) .. scale_y(y+1)-1).
#    A single row left one frame row in seven empty, so pixel-drawn outlines (FINISHLN, NEWMOUNT,
#    SBBS2) had gaps and flood fills leaked over the whole screen.
set(_rh "${_rp_root}/include/ripscrip.h")
rp_replace_once("${_rh}"
    "    uint8_t  last_char;\n"
    "    uint8_t  last_char;\n    uint8_t  ripley_cmd_eol;   /* RIPley patch: a RIP command ran since the last text byte */\n"
    "state cmd_eol field")
rp_replace_once("${_rs}"
    "    comp_context_t *c = (comp_context_t *)ctx;\n    const char *p = s->cmd_buf;\n"
    "    comp_context_t *c = (comp_context_t *)ctx;\n    const char *p = s->cmd_buf;\n    s->ripley_cmd_eol = 1;   /* RIPley patch: the LF after this line's CR is not text */\n"
    "cmd_eol set")
rp_join(_old
    "        } else if (s->tw_active) {\n"
    "            rip_tw_putchar(s, ch);\n"
    "            s->last_char = ch;\n")
rp_join(_new
    "        } else if (s->tw_active && ch == '\\n' && s->last_char == '\\r' && s->ripley_cmd_eol) {\n"
    "            /* RIPley patch: the LF of a RIP command line's CR LF is not text-window output */\n"
    "            s->ripley_cmd_eol = 0;\n"
    "            s->last_char = ch;\n"
    "        } else if (s->tw_active) {\n"
    "            s->ripley_cmd_eol = 0;\n"
    "            rip_tw_putchar(s, ch);\n"
    "            s->last_char = ch;\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "command-line LF")
rp_join(_old
    "    case 'w': /* RIP_TEXT_WINDOW — pixel coordinates for text region */\n"
    "        if (len >= 10) {\n"
    "            int16_t tw_x0 = mega2(p);\n"
    "            int16_t tw_y0 = mega2(p + 2);\n"
    "            int16_t tw_x1 = mega2(p + 4);\n"
    "            int16_t tw_y1 = mega2(p + 6);\n"
    "            clamp_ega_rect(&tw_x0, &tw_y0, &tw_x1, &tw_y1);\n")
rp_join(_new
    "    case 'w': /* RIP_TEXT_WINDOW — character-cell coordinates (RIPley patch) */\n"
    "        if (len >= 10) {\n"
    "            /* RIPley patch: character-cell coordinates (1.54 spec RIP_TEXT_WINDOW size table) */\n"
    "            static const uint8_t cw_t[5] = {8, 7, 8, 7, 16}, ch_t[5] = {8, 8, 14, 14, 14};\n"
    "            static const uint8_t mx_t[5] = {79, 90, 79, 90, 39}, my_t[5] = {42, 42, 24, 24, 24};\n"
    "            int cx0 = mega2(p), cy0 = mega2(p + 2), cx1 = mega2(p + 4), cy1 = mega2(p + 6);\n"
    "            int csz = mega_digit(p[9]);\n"
    "            if (csz < 0 || csz > 4) csz = 0;\n"
    "            bool tw_none = (cx0 == 0 && cy0 == 0 && cx1 == 0 && cy1 == 0);\n"
    "            bool tw_full = (cx0 == 0 && cy0 == 0 && cx1 >= mx_t[csz] && cy1 >= my_t[csz]);\n"
    "            int16_t tw_x0 = (int16_t)(cx0 * cw_t[csz]);\n"
    "            int16_t tw_y0 = (int16_t)(cy0 * ch_t[csz]);\n"
    "            int16_t tw_x1 = (int16_t)((cx1 + 1) * cw_t[csz] - 1);\n"
    "            int16_t tw_y1 = (int16_t)((cy1 + 1) * ch_t[csz] - 1);\n"
    "            if (tw_full) { tw_x0 = 0; tw_y0 = 0; tw_x1 = 639; tw_y1 = 349; }\n"
    "            clamp_ega_rect(&tw_x0, &tw_y0, &tw_x1, &tw_y1);\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "text window cells")
rp_join(_old
    "            s->tw_active = (s->tw_x0 != 0 || s->tw_y0 != 0 ||\n"
    "                            s->tw_x1 != 639 || s->tw_y1 != 349);\n")
rp_join(_new
    "            s->tw_active = (s->tw_x0 != 0 || s->tw_y0 != 0 ||\n"
    "                            s->tw_x1 != 639 || s->tw_y1 != 349);\n"
    "            if (tw_none) { s->tw_active = true; s->tw_x0 = 1; s->tw_x1 = 0; }   /* RIPley patch: invisible window */\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "text window invisible")
rp_join(_old
    "    const int16_t char_h = 16;\n"
    "\n"
    "    if (ch == '\\r') {\n")
rp_join(_new
    "    const int16_t char_h = 16;\n"
    "\n"
    "    if (s->tw_x1 < s->tw_x0) return;   /* RIPley patch: invisible text window drops text */\n"
    "    if (ch == '\\r') {\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "text window invisible putchar")
rp_join(_old
    "            /* Clear the last line */\n"
    "            draw_set_color(0);\n")
rp_join(_new
    "            /* Clear the last line */\n"
    "            draw_set_color(s->palette[0]);   /* RIPley patch: palette slot 0, not raw byte 0 */\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "text window scroll colour")
rp_replace_once("${_rs}"
    "            draw_pixel(mega2(p), scale_y(mega2(p + 2)));\n"
    "            { int16_t px_ = mega2(p), py_ = mega2(p + 2);   /* RIPley patch: every frame row of the source row */\n              int16_t r0_ = scale_y(py_), r1_ = (int16_t)(scale_y((int16_t)(py_ + 1)) - 1);\n              if (r1_ < r0_) r1_ = r0_;\n              for (int16_t r_ = r0_; r_ <= r1_; r_++) draw_pixel(px_, r_); }\n"
    "pixel rows")

# 6. RIP_FILL over 350-line source rows (drawing.c draw_flood_fill): see the comment in the function. RIPterm 1.54
#    fills in 350 lines; the frame-row fill leaked through rows the 8/7 scale skipped (NEWMOUNT, SBBS2, FINISHLN).
rp_join(_new
    "void draw_flood_fill(int16_t x, int16_t y, uint8_t border_color) {
"
    "    /* RIPley patch: flood fill over 350-line source rows (ri-render-1212). The frame holds 400 rows and
"
    "     * every RIP y is scaled by 8/7, so one source row in seven owns two frame rows. Outlines that close
"
    "     * a region in 350 lines (RIPterm 1.54) reach the frame with a row skipped, and a fill over frame
"
    "     * pixels leaked through (NEWMOUNT, SBBS2, FINISHLN). Here a cell is one column of one source row:
"
    "     * it is a wall if any of its frame rows holds the border colour, or if all of them already hold the
"
    "     * fill colour; open cells are filled 4-connected and every frame row of a filled cell is painted.
"
    "     * With any other frame height the cell is one frame row (the original behaviour). */
"
    "    flood_entry_t stack_local[FLOOD_STACK_SIZE];
"
    "    flood_entry_t *stack = stack_local;
"
    "    size_t stack_capacity = FLOOD_STACK_SIZE;
"
    "    size_t top = 0;
"
    "
"
    "    if (!draw_ready()) return;
"
    "    if (x < g_clip_x0 || x > g_clip_x1 || y < g_clip_y0 || y > g_clip_y1)
"
    "        return;
"
    "
"
    "    uint8_t fill = g_color;
"
    "    uint8_t seed = g_fb[y * g_pitch + x];
"
    "    if (seed == border_color || seed == fill) return;
"
    "    if (!ensure_flood_marks()) return;
"
    "    if (!ensure_flood_stack_capacity(&stack, &stack_capacity, 1u, stack_local))
"
    "        return;
"
    "
"
    "    const bool scaled = (g_height == 400u);
"
    "    int16_t sy = scaled ? (int16_t)((y * 7) / 8) : y;
"
    "    while (scaled && (int16_t)(((sy + 1) * 8) / 7) <= y) sy++;
"
    "    while (scaled && (int16_t)((sy * 8) / 7) > y) sy--;
"
    "    const int16_t ns = scaled ? 350 : (int16_t)g_height;
"
    "
"
    "    stack[top++] = (flood_entry_t){x, sy};
"
    "    int16_t dirty_y0 = y, dirty_y1 = y;
"
    "
"
    "#define RF_R0(ys) (scaled ? (int16_t)(((ys) * 8) / 7) : (int16_t)(ys))
"
    "#define RF_R1(ys) (scaled ? (int16_t)((((ys) + 1) * 8) / 7 - 1) : (int16_t)(ys))
"
    "#define RF_LO(ys) (RF_R0(ys) < g_clip_y0 ? g_clip_y0 : RF_R0(ys))
"
    "#define RF_HI(ys) (RF_R1(ys) > g_clip_y1 ? g_clip_y1 : RF_R1(ys))
"
    "
"
    "    while (top > 0) {
"
    "        flood_entry_t e = stack[--top];
"
    "        int16_t ys = e.y;
"
    "        if (ys < 0 || ys >= ns || RF_LO(ys) > RF_HI(ys)) continue;
"
    "        int16_t r0 = RF_LO(ys), r1 = RF_HI(ys);
"
    "
"
    "        int16_t lx = e.x, rx;
"
    "        /* open(cx): not yet filled by this fill, no border row, not every row already the fill colour */
"
    "#define RF_OPEN(cx, out) do { \\
"
    "            out = !flood_mark_get((cx), r0); \\
"
    "            if (out) { bool allf_ = true; \\
"
    "                for (int16_t rr_ = r0; rr_ <= r1; rr_++) { \\
"
    "                    uint8_t c_ = g_fb[rr_ * g_pitch + (cx)]; \\
"
    "                    if (c_ == border_color) { out = false; break; } \\
"
    "                    if (c_ != fill) allf_ = false; } \\
"
    "                if (out && allf_) out = false; } } while (0)
"
    "        bool ok;
"
    "        RF_OPEN(lx, ok);
"
    "        if (!ok) continue;
"
    "        for (;;) {
"
    "            if (lx <= g_clip_x0) break;
"
    "            RF_OPEN((int16_t)(lx - 1), ok);
"
    "            if (!ok) break;
"
    "            lx--;
"
    "        }
"
    "        if (r0 < dirty_y0) dirty_y0 = r0;
"
    "        if (r1 > dirty_y1) dirty_y1 = r1;
"
    "
"
    "        bool above_started = false, below_started = false;
"
    "        for (rx = lx; rx <= g_clip_x1; rx++) {
"
    "            RF_OPEN(rx, ok);
"
    "            if (!ok) break;
"
    "            for (int16_t rr = r0; rr <= r1; rr++) {
"
    "                g_fb[rr * g_pitch + rx] = fill;
"
    "                flood_mark_set(rx, rr);
"
    "            }
"
    "            for (int d = -1; d <= 1; d += 2) {
"
    "                int16_t ny = (int16_t)(ys + d);
"
    "                bool *started = (d < 0) ? &above_started : &below_started;
"
    "                if (ny < 0 || ny >= ns || RF_LO(ny) > RF_HI(ny)) { *started = false; continue; }
"
    "                int16_t n0 = RF_LO(ny), n1 = RF_HI(ny);
"
    "                bool nopen = !flood_mark_get(rx, n0);
"
    "                if (nopen) {
"
    "                    bool allf = true;
"
    "                    for (int16_t rr = n0; rr <= n1; rr++) {
"
    "                        uint8_t c = g_fb[rr * g_pitch + rx];
"
    "                        if (c == border_color) { nopen = false; break; }
"
    "                        if (c != fill) allf = false;
"
    "                    }
"
    "                    if (nopen && allf) nopen = false;
"
    "                }
"
    "                if (nopen) {
"
    "                    if (!*started &&
"
    "                        ensure_flood_stack_capacity(&stack, &stack_capacity, top + 1u, stack_local)) {
"
    "                        stack[top++] = (flood_entry_t){rx, ny};
"
    "                        *started = true;
"
    "                    }
"
    "                } else {
"
    "                    *started = false;
"
    "                }
"
    "            }
"
    "        }
"
    "#undef RF_OPEN
"
    "    }
"
    "#undef RF_R0
"
    "#undef RF_R1
"
    "#undef RF_LO
"
    "#undef RF_HI
"
    "    /* Second pass: apply fill pattern if active.
")
rp_cut("${_dw}" "void draw_flood_fill(int16_t x, int16_t y, uint8_t border_color) {\n" "" "    /* Second pass: apply fill pattern if active.\n" "${_new}" "flood fill source rows")

# 7. Thin lines in 350-line source rows (drawing.c draw_line): see the comment in the function. The
#    original frame-row line stays as draw_line_frame for stroke-font glyphs and polygon scan spans,
#    which are built in frame rows (measure_ref pins their metrics).
rp_join(_new
    "void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1) {
"
    "    /* RIPley patch: thin lines are rasterised in 350-line source rows (ri-render-1212). Every RIP y is
"
    "     * scaled by 8/7 into the 400-row frame before it reaches here; a line stepped in frame rows passes
"
    "     * through other cells than RIPterm 1.54's line in 350 rows, so the small touch-up fills of real RIP
"
    "     * art (seeds in one- to four-pixel slivers) landed outside their slivers and flooded the screen
"
    "     * (NEWMOUNT, SBBS2). The end rows are mapped back (y = ceil(7Y / 8), exact for scale_y values),
"
    "     * the line is stepped in source rows, and each source pixel paints every frame row it owns.
"
    "     * Each frame pixel is written once, so XOR stays correct. Other frame heights: unchanged. */
"
    "    if (!draw_ready()) return;
"
    "    if (g_height != 400u) { draw_line_frame(x0, y0, x1, y1); return; }
"
    "    {
"
    "        int sx0 = (y0 >= 0) ? (7 * y0 + 7) / 8 : -((7 * -y0) / 8);
"
    "        int sy1 = (y1 >= 0) ? (7 * y1 + 7) / 8 : -((7 * -y1) / 8);
"
    "        int cx = x0, cy = sx0;
"
    "        int dx = abs(x1 - x0), dy = -abs(sy1 - sx0);
"
    "        int stx = (x0 < x1) ? 1 : -1, sty = (sx0 < sy1) ? 1 : -1;
"
    "        int err = dx + dy;
"
    "        uint8_t phase = 0;
"
    "        int16_t lo = 32767, hi = -32768;
"
    "        for (;;) {
"
    "            if (((g_line_pattern >> (phase & 15)) & 1) && cx >= g_clip_x0 && cx <= g_clip_x1) {
"
    "                int r0 = (cy * 8) / 7, r1 = ((cy + 1) * 8) / 7 - 1;
"
    "                if (cy < 0) { r0 = -1; r1 = -2; }
"
    "                if (r1 < r0) r1 = r0;
"
    "                if (r0 < g_clip_y0) r0 = g_clip_y0;
"
    "                if (r1 > g_clip_y1) r1 = g_clip_y1;
"
    "                for (int r = r0; r <= r1; r++) {
"
    "                    uint8_t *p = &g_fb[r * g_pitch + cx];
"
    "                    *p = apply_write_mode(*p, g_color);
"
    "                    if (r < lo) lo = (int16_t)r;
"
    "                    if (r > hi) hi = (int16_t)r;
"
    "                }
"
    "            }
"
    "            if (cx == x1 && cy == sy1) break;
"
    "            phase++;
"
    "            int e2 = 2 * err;
"
    "            if (e2 >= dy) { err += dy; cx += stx; }
"
    "            if (e2 <= dx) { err += dx; cy += sty; }
"
    "        }
"
    "        if (lo <= hi) mark_dirty(lo, hi);
"
    "    }
"
    "}
"
    "
"
    "/* RIPley patch: the original frame-row line. Stroke-font glyphs (bgi_font.c) and the polygon scan spans
"
    " * (ripscrip.c) are built in frame rows and keep it. */
"
    "void draw_line_frame(int16_t x0, int16_t y0, int16_t x1, int16_t y1) {
"
    "    if (!draw_ready()) return;
"
    "    if (!clip_line(&x0, &y0, &x1, &y1)) return;
")
rp_cut("${_dw}" "void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1) {\n" "" "    if (!clip_line(&x0, &y0, &x1, &y1)) return;\n" "${_new}" "line source rows")
set(_dh "${_rp_root}/include/drawing.h")
rp_replace_once("${_dh}" "void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1);\n" "void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1);\nvoid draw_line_frame(int16_t x0, int16_t y0, int16_t x1, int16_t y1);   /* RIPley patch */\n" "draw_line_frame decl")
set(_bf "${_rp_root}/src/bgi_font.c")
rp_replace_once("${_bf}" "#include \"drawing.h\"\n" "#include \"drawing.h\"\n#define draw_line draw_line_frame   /* RIPley patch: glyph strokes stay in frame rows */\n" "bgi_font frame lines")
rp_replace_once("${_rs}" "            draw_line(xs[a], (int16_t)y, xs[a + 1], (int16_t)y);\n" "            draw_line_frame(xs[a], (int16_t)y, xs[a + 1], (int16_t)y);   /* RIPley patch: frame-row span */\n" "scan span frame line")

# ---- Bezier curves in 350-line source rows (ri-render2-1212, 2026-12-12) -----------------------------
# 8. RIP_BEZIER (1.54 spec, 2.2-curves.md): <cnt> is the number of straight segments, computed in double
#    floating point from the integer control points. RIPlib scaled the control points by 8/7 first, ignored
#    <cnt> and flattened adaptively in frame rows, so the joints of curve-drawn outlines landed in other
#    cells than RIPterm's and the small touch-up fills between curves leaked (DRAGON02 command 199
#    `F F46508` filled 121846 frame pixels; FIERO-class leaks). Now the points are computed in source
#    coordinates over <cnt> segments and each segment goes through draw_line with scale_y() ends (exact
#    inverse there). Points are truncated toward zero, and an interior point that computes to an exact
#    integer is taken as just below it: RIPterm 1.54 (DOSBox-X capture of DRAGON02 with W00, prefix 198)
#    draws the vertical curve Z7Z2O7Z2L7Z2I7Z2F at x 286, not 287, between its exact end points. Measured
#    on that prefix: frame mismatch against RIPterm (rows 0-335) 48484 px with
#    RIPlib's curve, 47467 rounding half up, 45977 truncating, 1755 with this rule. The exact RIPterm arithmetic is not known; this is the closest rule tried.
#    <cnt> below 1 keeps RIPlib's adaptive curve.
rp_join(_old
    "            draw_bezier(\n"
    "                mega2(p),      scale_y(mega2(p + 2)),\n"
    "                mega2(p + 4),  scale_y(mega2(p + 6)),\n"
    "                mega2(p + 8),  scale_y(mega2(p + 10)),\n"
    "                mega2(p + 12), scale_y(mega2(p + 14)));\n")
rp_join(_new
    "            int bz_n = (len >= 18) ? mega2(p + 16) : 0;   /* RIPley patch: <cnt> segments in source rows */\n"
    "            if (bz_n >= 1) {\n"
    "                double bzx[4], bzy[4];\n"
    "                for (int bz_i = 0; bz_i < 4; bz_i++) { bzx[bz_i] = mega2(p + 4 * bz_i); bzy[bz_i] = mega2(p + 4 * bz_i + 2); }\n"
    "                int16_t bz_px = (int16_t)bzx[0], bz_py = (int16_t)bzy[0];\n"
    "                for (int bz_k = 1; bz_k <= bz_n; bz_k++) {\n"
    "                    double bz_t = (double)bz_k / (double)bz_n, bz_u = 1.0 - bz_t;\n"
    "                    double bz_a = bz_u * bz_u * bz_u, bz_b = 3.0 * bz_u * bz_u * bz_t, bz_c = 3.0 * bz_u * bz_t * bz_t, bz_d = bz_t * bz_t * bz_t;\n"
    "                    double bz_x = bz_a * bzx[0] + bz_b * bzx[1] + bz_c * bzx[2] + bz_d * bzx[3];\n"
    "                    double bz_y = bz_a * bzy[0] + bz_b * bzy[1] + bz_c * bzy[2] + bz_d * bzy[3];\n"
    "                    int16_t bz_nx = (int16_t)(bz_k == bz_n ? bzx[3] : bz_x - 1e-6), bz_ny = (int16_t)(bz_k == bz_n ? bzy[3] : bz_y - 1e-6);   /* truncated; interior points just below exact integers, ends exact */\n"
    "                    draw_line(bz_px, scale_y(bz_py), bz_nx, scale_y(bz_ny));\n"
    "                    bz_px = bz_nx; bz_py = bz_ny;\n"
    "                }\n"
    "            } else\n"
    "            draw_bezier(\n"
    "                mega2(p),      scale_y(mega2(p + 2)),\n"
    "                mega2(p + 4),  scale_y(mega2(p + 6)),\n"
    "                mega2(p + 8),  scale_y(mega2(p + 10)),\n"
    "                mega2(p + 12), scale_y(mega2(p + 14)));\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "bezier source rows")

# 9. RIP_BUTTON labels use the current font (RIPterm 1.54 captures of MSG5, DRAGON02 W00 and BEAR,
#    2026-12-12: hotkey letters and "Continue" / "Return to Main Menu" are drawn in the stroke font set by the
#    last RIP_FONT_STYLE, centred on the button). RIPlib drew every non-default font label in the 8x16 bitmap
#    font. Now a stroke font draws the label: x centred on the string width, the cap height centred on the
#    face (baseline = top + (height + cap) / 2). The exact RIPterm vertical placement is not measured.
rp_join(_old
    "                            int16_t tx = (int16_t)(bx0 + (bw - llen * 8) / 2);\n"
    "                            draw_text(tx, label_y, lbuf, llen, cp437_8x16, 16u, tc, 0xFF);\n")
rp_join(_new
    "                            uint8_t lfs = s->font_size ? s->font_size : 1;   /* RIPley patch: current stroke font */\n"
    "                            if (s->font_id < BGI_FONT_COUNT && bgi_fonts_loaded && bgi_fonts[s->font_id].strokes) {\n"
    "                                const bgi_font_t *lf = &bgi_fonts[s->font_id];\n"
    "                                int16_t ltw = bgi_font_string_width(lf, lbuf, llen, lfs);\n"
    "                                int16_t lth = (int16_t)ripley_cs(lf->top, lfs);\n"
    "                                bgi_font_draw_string_ex(lf, (int16_t)(bx0 + (bw - ltw) / 2), (int16_t)(by0 + (bh + lth) / 2),\n"
    "                                                        lbuf, llen, lfs, tc, 0, s->font_attrib);\n"
    "                            } else {\n"
    "                            int16_t tx = (int16_t)(bx0 + (bw - llen * 8) / 2);\n"
    "                            draw_text(tx, label_y, lbuf, llen, cp437_8x16, 16u, tc, 0xFF);\n"
    "                            }\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "button label stroke font")

# 10. Thick RIP_LINE (thickness 3) is three 1-pixel lines offset by -1, 0, +1 perpendicular to the major axis
#    (techspecs 2.1-pattern-fill-rasterization.md, BGI behaviour), in 350-line source coordinates. RIPlib
#    stamped a 3x3 square brush in frame rows, which also widened the line along its major axis and
#    overwrote outline pixels past its end points: DRAGON02 line 372 `LBZ5VCC5Z` erased (429..430, 210..211)
#    of the outline around the seed of fill 375, which then flooded 100139 source pixels where RIPterm 1.54
#    fills 24 (capture corpus-DRAGON02-k374.png).
rp_join(_old
    "            if (s->line_thick > 1)\n"
    "                draw_thick_line(x0, y0, x1, y1);\n")
rp_join(_new
    "            if (s->line_thick > 1) {   /* RIPley patch: three offset 1-pixel lines in source coordinates */\n"
    "                int16_t tl_x0 = mega2(p), tl_y0 = mega2(p + 2), tl_x1 = mega2(p + 4), tl_y1 = mega2(p + 6);\n"
    "                bool tl_xmaj = abs(tl_x1 - tl_x0) >= abs(tl_y1 - tl_y0);\n"
    "                for (int tl_o = -1; tl_o <= 1; tl_o++) {\n"
    "                    if (tl_xmaj) {\n"
    "                        if (tl_y0 + tl_o < 0 || tl_y1 + tl_o < 0) continue;   /* off the top: clipped */\n"
    "                        draw_line(tl_x0, scale_y((int16_t)(tl_y0 + tl_o)), tl_x1, scale_y((int16_t)(tl_y1 + tl_o)));\n"
    "                    } else {\n"
    "                        draw_line((int16_t)(tl_x0 + tl_o), y0, (int16_t)(tl_x1 + tl_o), y1);\n"
    "                    }\n"
    "                }\n"
    "            }\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "thick line BGI")

# 11. RIP_BUTTON label orientation and hotkey highlight (1.54 spec 4.2-buttons.md: <orient> 0 above, 1 left,
#    2 centre, 3 right, 4 beneath; flags2 bit 2 highlights the first occurrence of the hotkey character in
#    <uline_col>). RIPlib parsed <orient> and drew every label centred, in <dfore>. RIPterm 1.54 (MAIN5 capture,
#    style 1B..03..flags2 02, uline 0E): the hotkey letter "C" stands right of the button in yellow, ink from
#    x 80 for a button ending at x 70; RL_GAP below is fitted to that (our Triplex size 3 'C' ink-left lands on
#    80). Above/beneath use the same gap vertically; their RIPterm placement is not measured. Stroke fonts only.
rp_join(_old
    "                                bgi_font_draw_string_ex(lf, (int16_t)(bx0 + (bw - ltw) / 2), (int16_t)(by0 + (bh + lth) / 2),\n"
    "                                                        lbuf, llen, lfs, tc, 0, s->font_attrib);\n")
rp_join(_new
    "                                const int16_t RL_GAP = 8;   /* RIPley patch: orientation, fitted to RIPterm MAIN5 */\n"
    "                                int16_t lx = (int16_t)(bx0 + (bw - ltw) / 2), ly = (int16_t)(by0 + (bh + lth) / 2);\n"
    "                                switch (bs->orient) {\n"
    "                                case 0: ly = (int16_t)(by0 - RL_GAP); break;\n"
    "                                case 1: lx = (int16_t)(bx0 - RL_GAP - ltw); break;\n"
    "                                case 3: lx = (int16_t)(bx1 + RL_GAP); break;\n"
    "                                case 4: ly = (int16_t)(by1 + RL_GAP + lth); break;\n"
    "                                default: break;\n"
    "                                }\n"
    "                                bgi_font_draw_string_ex(lf, lx, ly, lbuf, llen, lfs, tc, 0, s->font_attrib);\n"
    "                                int hk = (len >= 10) ? mega2(p + 8) : 0;\n"
    "                                if ((bs->flags2 & 2) && hk > 32) {\n"
    "                                    for (int hi = 0; hi < llen; hi++) {\n"
    "                                        if ((uint8_t)lbuf[hi] == (uint8_t)hk || ((uint8_t)lbuf[hi] ^ 0x20) == (uint8_t)hk) {\n"
    "                                            int16_t hx = (int16_t)(lx + (hi ? bgi_font_string_width(lf, lbuf, hi, lfs) : 0));\n"
    "                                            bgi_font_draw_string_ex(lf, hx, ly, lbuf + hi, 1, lfs, s->palette[bs->uline_col & 0x0F], 0, s->font_attrib);\n"
    "                                            break;\n"
    "                                        }\n"
    "                                    }\n"
    "                                }\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "button label orientation")

# 12. RIP_BEZIER honours the line thickness (1.54 spec 2.2: "Each segment of the Bezier Curve will be drawn using
#    the current line style pattern and thickness"): with thickness 3 each segment is three 1-pixel lines offset
#    across its major axis (item 10). RIPlib drew curves 1 pixel wide whatever the thickness, so outlines that
#    RIPterm draws 3 wide left gaps: GARFIELD sets =00000003 before its outline curves and fill 44 (`F0K4A08`)
#    flooded 191767 frame pixels.
rp_join(_old
    "                    draw_line(bz_px, scale_y(bz_py), bz_nx, scale_y(bz_ny));\n")
rp_join(_new
    "                    if (s->line_thick > 1) {   /* RIPley patch: thick segments as three offset lines */\n"
    "                        bool bz_xm = abs(bz_nx - bz_px) >= abs(bz_ny - bz_py);\n"
    "                        for (int bz_o = -1; bz_o <= 1; bz_o++) {\n"
    "                            if (bz_xm) {\n"
    "                                if (bz_py + bz_o < 0 || bz_ny + bz_o < 0) continue;\n"
    "                                draw_line(bz_px, scale_y((int16_t)(bz_py + bz_o)), bz_nx, scale_y((int16_t)(bz_ny + bz_o)));\n"
    "                            } else {\n"
    "                                draw_line((int16_t)(bz_px + bz_o), scale_y(bz_py), (int16_t)(bz_nx + bz_o), scale_y(bz_ny));\n"
    "                            }\n"
    "                        }\n"
    "                    } else\n"
    "                    draw_line(bz_px, scale_y(bz_py), bz_nx, scale_y(bz_ny));\n")
rp_replace_once("${_rs}" "${_old}" "${_new}" "bezier thickness")

# 13. Stroke text in 350-line source rows. RIPterm 1.54 draws stroke glyphs and places their baseline in its
#    350-line space (captures are 640x350): Bold size 4 at anchor row 6 has ink rows 26..66 (R2a capture), Bold
#    size 2 at anchor 25 rows 39..65 (MSG5). RIPlib (and patch item 7) drew the glyph strokes and added the
#    baseline offset in 400-line frame rows, so every stroke text came out 7/8 of RIPterm's height and offset
#    (ours: rows 23..58 and 37..60), and the MSG5 and BEAR title fills seeded below the shortened letters and
#    flooded the screen. Glyph points are now source rows (origin = the source row of the frame anchor, the
#    exact inverse of scale_y) and are drawn with the source-row draw_line; the justification offset is added
#    in source rows. measure_ref.py V1 now compares source rows, the unit of its RIPterm figures.
rp_replace_once("${_bf}" "#define draw_line draw_line_frame   /* RIPley patch: glyph strokes stay in frame rows */\n"
    "static int16_t rf_src(int16_t fy) { return (int16_t)(fy >= 0 ? (fy * 7 + 7) / 8 : -((-fy * 7) / 8)); }   /* RIPley patch 13: frame row -> source row (inverse of floor(8y/7)) */\nstatic int16_t rf_frm(int16_t sy) { return (int16_t)((sy * 8) / 7); }   /* RIPley patch 13: source row -> frame row (scale_y) */\n" "bgi_font source rows")
rp_replace_once("${_bf}" "    int16_t px = ox, py = oy;  /* pen position */\n" "    int16_t px = ox, py = oy;  /* pen position */\n    const int16_t oys = rf_src(oy);   /* RIPley patch 13 */\n" "bgi_font oys")
rp_replace_once("${_bf}" "                py = oy - dy;  /* BGI Y is inverted */\n" "                py = rf_frm((int16_t)(oys - dy));  /* BGI Y is inverted (RIPley patch 13: source rows) */\n" "bgi move 0")
rp_replace_once("${_bf}" "                py = oy + dx;\n" "                py = rf_frm((int16_t)(oys + dx));\n" "bgi move 3")
rp_replace_once("${_bf}" "                py = oy - dx;\n" "                py = rf_frm((int16_t)(oys - dx));\n" "bgi move 1")
rp_replace_once("${_bf}" "                ny = oy - dy;\n" "                ny = rf_frm((int16_t)(oys - dy));\n" "bgi line 0")
rp_replace_once("${_bf}" "                ny = oy + dx;\n" "                ny = rf_frm((int16_t)(oys + dx));\n" "bgi line 3")
rp_replace_once("${_bf}" "                ny = oy - dx;\n" "                ny = rf_frm((int16_t)(oys - dx));\n" "bgi line 1")
rp_replace_once("${_rs}" "        ty = (int16_t)(ty + ripley_cs(bgi_fonts[fid].top - bgi_fonts[fid].bottom, fscale));\n"
    "        ty = scale_y((int16_t)((ty * 7 + 7) / 8 + ripley_cs(bgi_fonts[fid].top - bgi_fonts[fid].bottom, fscale)));   /* RIPley patch 13: source rows */\n" "text baseline source rows")

# 14. General work budget (P1, 2026-12-13). The deterministic budget of feed_core.c (one credit unit is about one pie
#    pixel test, ~30 ns on the host) charged only pies and arcs, so other primitives were unbounded per input byte:
#    a 16-byte RIP_FILL_STYLE + RIP_FILL pair repaints the whole screen (~6 ms), about 400 s per MB of hostile input
#    (tests/sec/work_bound_test.c, "flood": 1.5 s for one 4096-byte read). Now every primitive that writes pixels charges
#    its work before doing it and skips (or, for a flood fill, stops) when the credit is spent: flood fill 2 units per
#    cell (one column of one source row), lines 1 per 2 steps, spans 1 per 16 pixels (copy mode) or 1 per 2 (other
#    write modes), vertical spans 1 per 4, full-screen clears 1 per 64 pixels, block copies 1 per 16 pixels. One flood
#    fill also stops after RIPLEY_FILL_CELL_CAP cells whatever the credit. Charges depend only on the stream, so the
#    output is the same under any split; legitimate files never run out (feed_cap_test equiv).
rp_replace_once("${_dr}" "static draw_dirty_callback_t g_dirty_cb = NULL;\n"
    "static draw_dirty_callback_t g_dirty_cb = NULL;\nextern int ripley_work_charge(int units); /* RIPley patch 14: general work budget, feed_core.c */\n#define RIPLEY_FILL_CELL_CAP (640L * 400L) /* RIPley patch 14: cells one flood fill may paint */\n" "work budget decl 14")
rp_replace_once("${_dr}" "    uint8_t *row = &g_fb[y * g_pitch];\n    size_t count = (size_t)(uint16_t)(x1 - x0 + 1);\n\n    if (g_write_mode == DRAW_MODE_COPY) {\n"
    "    uint8_t *row = &g_fb[y * g_pitch];\n    size_t count = (size_t)(uint16_t)(x1 - x0 + 1);\n    if (!ripley_work_charge(g_write_mode == DRAW_MODE_COPY ? (int)((count + 15) / 16) : (int)((count + 1) / 2))) return; /* RIPley patch 14 */\n\n    if (g_write_mode == DRAW_MODE_COPY) {\n" "work budget hline")
rp_replace_once("${_dr}" "    if (y1 > g_clip_y1) y1 = g_clip_y1;\n    for (int16_t row = y0; row <= y1; row++) {\n"
    "    if (y1 > g_clip_y1) y1 = g_clip_y1;\n    if (y1 >= y0 && !ripley_work_charge((y1 - y0 + 4) / 4)) return; /* RIPley patch 14 */\n    for (int16_t row = y0; row <= y1; row++) {\n" "work budget vline")
rp_replace_once("${_dr}" "    memset(g_fb, color, (size_t)g_height * (size_t)g_pitch);\n"
    "    if (!ripley_work_charge((int)(((size_t)g_height * (size_t)g_pitch) / 64))) return; /* RIPley patch 14 */\n    memset(g_fb, color, (size_t)g_height * (size_t)g_pitch);\n" "work budget fill screen")
rp_replace_once("${_dr}" "    if (!clip_line(&x0, &y0, &x1, &y1)) return;\n"
    "    if (!clip_line(&x0, &y0, &x1, &y1)) return;\n    if (!ripley_work_charge((abs(x1 - x0) > abs(y1 - y0) ? abs(x1 - x0) : abs(y1 - y0)) / 2 + 1)) return; /* RIPley patch 14 */\n" "work budget line frame")
rp_replace_once("${_dr}" "    if (g_height != 400u) { draw_line_frame(x0, y0, x1, y1); return; }\n"
    "    if (g_height != 400u) { draw_line_frame(x0, y0, x1, y1); return; }\n    if (!ripley_work_charge((abs(x1 - x0) > abs(y1 - y0) ? abs(x1 - x0) : abs(y1 - y0)) / 2 + 1)) return; /* RIPley patch 14 */\n" "work budget line")
rp_replace_once("${_dr}" "        for (rx = lx; rx <= g_clip_x1; rx++) {\n            RF_OPEN(rx, ok);\n            if (!ok) break;\n"
    "        for (rx = lx; rx <= g_clip_x1; rx++) {\n            RF_OPEN(rx, ok);\n            if (!ok) break;\n            if (++rf_cells > RIPLEY_FILL_CELL_CAP || !ripley_work_charge(2)) { top = 0; break; } /* RIPley patch 14 */\n" "work budget flood cell")
rp_replace_once("${_dr}" "    stack[top++] = (flood_entry_t){x, sy};\n"
    "    stack[top++] = (flood_entry_t){x, sy};\n    long rf_cells = 0; /* RIPley patch 14 */\n" "work budget flood counter")
rp_replace_once("${_dr}" "    if (w <= 0 || h <= 0 || !draw_ready()) return;\n"
    "    if (w <= 0 || h <= 0 || !draw_ready()) return;\n    if (!ripley_work_charge((int)(((long)w * (long)h) / 16) + 1)) return; /* RIPley patch 14 */\n" "work budget copy rect")
rp_replace_once("${_dr}" "                         const uint8_t *src) {\n    int16_t dst_x = x;\n"
    "                         const uint8_t *src) {\n    if (w > 0 && h > 0 && !ripley_work_charge((int)(((long)w * (long)h) / 16) + 1)) return; /* RIPley patch 14 */\n    int16_t dst_x = x;\n" "work budget restore region")

# 14b. The flood fill's second pass walks every column of the dirty rows to clear its marks (it cannot be skipped); a
#    tall thin fill makes that a full-screen scan. It is debited after the fill (ripley_work_debit, 1 unit per 16).
rp_replace_once("${_dr}" "static draw_dirty_callback_t g_dirty_cb = NULL;\nextern int ripley_work_charge(int units);"
    "static draw_dirty_callback_t g_dirty_cb = NULL;\nextern void ripley_work_debit(int units); /* RIPley patch 14b */\nextern int ripley_work_charge(int units);" "work debit decl")
rp_replace_once("${_dr}" "    /* Second pass: apply fill pattern if active.\n"
    "    ripley_work_debit((int)(((long)(dirty_y1 - dirty_y0 + 1) * (long)(g_clip_x1 - g_clip_x0 + 1)) / 16)); /* RIPley patch 14b */\n    /* Second pass: apply fill pattern if active.\n" "work debit flood clear")

# 15. clip_line() overflow (P1 fuzz hang, 2026-12-13). See the comment in the replacement. Root cause of the 30 s hang
#    in fuzz run a: |y (RIP_EXTENDED_FONT_STYLE) sets a 650 % character spacing in a static that feed_begin() does not
#    reset; a later long vertical size-10 text walked its pen past int16 and clip_line() looped forever (fixture
#    tests/fuzz/regress/hang-clip-line-overflow.rip). The spacing static is also reset by feed_begin (feed_core.c).
rp_replace_once("${_dr}" "static bool clip_line(int16_t *x0, int16_t *y0, int16_t *x1, int16_t *y1) {
    int oc0 = outcode(*x0, *y0);
    int oc1 = outcode(*x1, *y1);

    for (;;) {
        if ((oc0 | oc1) == 0) return true;
        if ((oc0 & oc1) != 0) return false;

        int oc_out = oc0 ? oc0 : oc1;
        int16_t x, y;
        int16_t dx = (int16_t)(*x1 - *x0);
        int16_t dy = (int16_t)(*y1 - *y0);

        if (oc_out & OC_TOP) {
            x = (int16_t)(*x0 + (int32_t)dx * (g_clip_y0 - *y0) / dy);
            y = g_clip_y0;
        } else if (oc_out & OC_BOTTOM) {
            x = (int16_t)(*x0 + (int32_t)dx * (g_clip_y1 - *y0) / dy);
            y = g_clip_y1;
        } else if (oc_out & OC_RIGHT) {
            y = (int16_t)(*y0 + (int32_t)dy * (g_clip_x1 - *x0) / dx);
            x = g_clip_x1;
        } else {
            y = (int16_t)(*y0 + (int32_t)dy * (g_clip_x0 - *x0) / dx);
            x = g_clip_x0;
        }

        if (oc_out == oc0) {
            *x0 = x; *y0 = y;
            oc0 = outcode(*x0, *y0);
        } else {
            *x1 = x; *y1 = y;
            oc1 = outcode(*x1, *y1);
        }
    }
}

" "static int ripley_oc32(int32_t x, int32_t y) {   /* RIPley patch 15 */
    int code = 0;
    if (x < g_clip_x0) code |= OC_LEFT;
    else if (x > g_clip_x1) code |= OC_RIGHT;
    if (y < g_clip_y0) code |= OC_TOP;
    else if (y > g_clip_y1) code |= OC_BOTTOM;
    return code;
}
/* RIPley patch 15 (P1 fuzz hang, 2026-12-13): the int16_t Cohen-Sutherland loop wrapped dx/dy for end points more
 * than 32767 apart and never ended (tests/sec/clip_line_test.c, line 32767,100 -> -32768,101). Done in 64-bit
 * arithmetic with 32-bit points; every pass moves one end onto a clip edge, so at most 4 passes are needed and the
 * loop is capped at 8 (then the line is dropped). */
static bool clip_line(int16_t *x0, int16_t *y0, int16_t *x1, int16_t *y1) {
    int32_t ax = *x0, ay = *y0, bx = *x1, by = *y1;
    int oc0 = ripley_oc32(ax, ay), oc1 = ripley_oc32(bx, by);
    for (int pass = 0; pass < 8; pass++) {
        if ((oc0 | oc1) == 0) { *x0 = (int16_t)ax; *y0 = (int16_t)ay; *x1 = (int16_t)bx; *y1 = (int16_t)by; return true; }
        if ((oc0 & oc1) != 0) return false;
        int oc_out = oc0 ? oc0 : oc1;
        int64_t dx = (int64_t)bx - ax, dy = (int64_t)by - ay;
        int32_t x, y;
        if (oc_out & OC_TOP)         { y = g_clip_y0; x = (int32_t)(ax + dx * (g_clip_y0 - ay) / dy); }
        else if (oc_out & OC_BOTTOM) { y = g_clip_y1; x = (int32_t)(ax + dx * (g_clip_y1 - ay) / dy); }
        else if (oc_out & OC_RIGHT)  { x = g_clip_x1; y = (int32_t)(ay + dy * (g_clip_x1 - ax) / dx); }
        else                         { x = g_clip_x0; y = (int32_t)(ay + dy * (g_clip_x0 - ax) / dx); }
        if (oc_out == oc0) { ax = x; ay = y; oc0 = ripley_oc32(ax, ay); }
        else               { bx = x; by = y; oc1 = ripley_oc32(bx, by); }
    }
    return false;
}
" "clip_line overflow")

# 16 to 18. Lines, fill patterns and flood fill as RIPterm 1.54 draws them (issues #4 and #5, 2026-12-27). The code is
#    RIPley's own and lives in standin/ripley_raster.h, which drawing.c includes; what replaces what:
#    16. draw_line(): from the upper end to the lower end, ties step the minor axis. Bottom-up lines were a pixel off here
#        and there, and fills leaked through the hole.
#    17. The built-in fill patterns, measured from a RIPterm screen, and their phase: rows count in source rows.
#    18. draw_flood_fill(): runs from border to border, and a run one pixel wide at the screen edge is not entered.
#    Checks: tests/native-host/check_rowmap.py 12 to 17.
rp_cut("${_dr}" "static const uint8_t fill_patterns[11][8] = {" "" "};\n" "" "fill pattern table 17")
rp_cut("${_dr}" "void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1) {" "    if (!ripley_work_charge(" "mark_dirty(lo, hi);\n    }\n}\n"
    "#include \"ripley_raster.h\"   /* RIPley patch 16 to 18 */

void draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1) {
    if (!draw_ready()) return;
    if (g_height != 400u) { draw_line_frame(x0, y0, x1, y1); return; }
    if (!ripley_work_charge((abs(x1 - x0) > abs(y1 - y0) ? abs(x1 - x0) : abs(y1 - y0)) / 2 + 1)) return; /* RIPley patch 14 */
    ripley_line(x0, y0, x1, y1);   /* RIPley patch 16 */
}
" "line 16")
rp_cut("${_dr}" "static int outcode(int16_t x, int16_t y) {" "" "    return code;\n}\n\n" "" "unused outcode 16")
rp_replace_once("${_dr}" "static inline void put_pixel(int16_t x, int16_t y) {\n"
    "static const uint8_t fill_patterns[11][8];   /* RIPley patch 17: ripley_raster.h */
static inline int ripley_src_row(int y);
static inline void put_pixel(int16_t x, int16_t y) {\n" "fill pattern declaration 17")
rp_replace_once("${_dr}" "    uint8_t pat_row = pat[y & 7];\n" "    uint8_t pat_row = pat[ripley_src_row(y) & 7];   /* RIPley patch 17 */\n" "fill pattern phase 17")
rp_cut("${_dr}" "void draw_flood_fill(int16_t x, int16_t y, uint8_t border_color) {" "    mark_dirty(dirty_y0, dirty_y1);" "        free(stack);\n}\n"
    "/* draw_flood_fill(): ripley_raster.h (RIPley patch 18). */\n" "flood fill 18")
rp_cut("${_rs}" "        case 2:  return 4;   /* LINE" "" "        case 12: return 11;"
    "        case 2: case 3: case 4: case 5: case 6: case 7: case 8: case 9: case 10: case 11:
            return (int8_t)(bgi_style - 1);   /* RIPley patch 17: ripley_raster.h keeps the RIP order */
        case 12: return 11;" "fill style map 17")

# 19. Drawing defaults as RIPterm 1.54 (issue #5, owner approval 2026-12-27; docs/RIP-COMPATIBILITY.md lists the evidence):
#    - the draw and fill colours start as 7, not 15, and |* puts them back to 7;
#    - after |*, lines and outlines draw nothing until the next |c (fills, text and pixels do draw);
#    - |W01 draws in copy mode.
rp_replace_once("${_rs}" "    s->draw_color = 15; /* white */\n" "    s->draw_color = 7; /* RIPley patch 19 */\n    ripley_no_pen = false;\n" "default colour 19a")
rp_replace_once("${_rs}" "    s->fill_color = 15; /* Default fill_color is white (15), not black — matches DLL rip_defaults */\n" "    s->fill_color = 7; /* RIPley patch 19 */\n" "default fill 19a")
rp_replace_once("${_rs}" "    s->draw_color = 15;\n    s->back_color = 0;\n    s->write_mode = 0;\n" "    s->draw_color = 7; /* RIPley patch 19 */\n    ripley_no_pen = false;\n    s->back_color = 0;\n    s->write_mode = 0;\n" "default colour 19b")
rp_replace_once("${_rs}" "    s->fill_color = 15;\n    s->font_id = 0;\n" "    s->fill_color = 7; /* RIPley patch 19 */\n    s->font_id = 0;\n" "default fill 19b")
rp_replace_once("${_rs}" "    s->draw_color = 15;\n    s->draw_x = 0; s->draw_y = 0;\n" "    s->draw_color = 7; /* RIPley patch 19 */\n    ripley_no_pen = true;\n    s->draw_x = 0; s->draw_y = 0;\n" "reset colour 19c")
rp_replace_once("${_rs}" "    s->fill_pattern = 1; s->fill_color = 15;\n" "    s->fill_pattern = 1; s->fill_color = 7; /* RIPley patch 19 */\n" "reset fill 19c")
rp_replace_once("${_rs}" "static bool rip_begin_filled_border(rip_state_t *s, uint8_t *saved_mode);\n"
    "static bool rip_begin_filled_border(rip_state_t *s, uint8_t *saved_mode);\nstatic bool ripley_no_pen;   /* RIPley patch 19: true from |* to the next |c, while RIPterm draws no lines or outlines */\n" "pen flag 19")
rp_replace_once("${_rs}" "    if (!s || !saved_mode || !s->filled_borders_enabled)\n" "    if (!s || !saved_mode || !s->filled_borders_enabled || ripley_no_pen)   /* RIPley patch 19 */\n" "no outline 19")
rp_replace_once("${_rs}" "    /* Level 0 commands */\n    switch (s->cmd_char) {\n" "    /* Level 0 commands */\n    if (ripley_no_pen && s->cmd_char && strchr(\"LRCOVAZPl\", s->cmd_char)) return;   /* RIPley patch 19 */\n    switch (s->cmd_char) {\n" "no lines 19")
rp_replace_once("${_rs}" "        if (len >= 2) s->draw_color = mega2(p) & 0x0F;\n" "        if (len >= 2) { s->draw_color = mega2(p) & 0x0F; ripley_no_pen = false; }   /* RIPley patch 19 */\n" "colour ends no pen 19")
rp_replace_once("${_rs}" "            if (wm > 4) wm = 0;\n" "            if (wm > 4 || wm == DRAW_MODE_XOR) wm = 0;   /* RIPley patch 19: RIPterm draws |W01 in copy mode */\n" "write mode 19")

# 20. RIP_BUTTON faces are solid whatever fill style is set (RIPterm 1.54: grey faces under |S0809). RIPlib filled them
#    with the current pattern.
rp_replace_once("${_rs}" "                draw_set_color(surf);\n                draw_rect(bx0, by0, bw, bh, true);\n"
    "                draw_set_color(surf);\n                draw_set_fill_style(0, surf);   /* RIPley patch 20: solid face */\n                draw_rect(bx0, by0, bw, bh, true);\n                apply_session_draw_state(s);\n" "button face 20")

# 21. The bottom edge of a bar, rectangle or image. scale_y1() rounded up, so in six rows of seven the shape reached one
#    frame row into the source row below it (JULY493, LTHOUSE and ZIGPARTY against RIPterm). It now ends on the last
#    frame row its own source row owns; adjacent shapes still touch.
rp_replace_once("${_rs}" "    return (int16_t)((y * 8 + 6) / 7);\n" "    return (int16_t)(((y + 1) * 8) / 7 - 1);   /* RIPley patch 21: last frame row of source row y */\n" "bottom edge 21")
rp_replace_once("${_rp_root}/src/ripscrip2.c" "    return (int16_t)((y * 8 + 6) / 7);\n" "    return (int16_t)(((y + 1) * 8) / 7 - 1);   /* RIPley patch 21 */\n" "bottom edge 21, ports")

# 22. Circles, ovals, arcs and pie slices: RIPterm 1.54 takes a circle's radius as given across and 775/1000 of it down
#    (EGA pixels are taller than wide; radius 40 measured 40 x 31, radius 30 measured 30 x 23), and steps every ellipse in
#    source rows. RIPlib stretched the radius by 8/7 both ways and stepped in frame rows. ripley_ellipse() is RIPley's own
#    (standin/ripley_raster.h).
rp_replace_once("${_rs}" "static bool ripley_no_pen;   /* RIPley patch 19" "/* RIPley patch 22: ripley_raster.h. RIP coordinates; a circle's height is 775/1000 of its width. */
void ripley_ellipse(int cx, int cy, int rx, int ry, int start, int end, bool slice, bool fill);
static int ripley_ry(int r) { return r * 775 / 1000; }
static bool ripley_no_pen;   /* RIPley patch 19" "ellipse declaration 22")
rp_replace_once("${_rs}" "            draw_circle(mega2(p), scale_y(mega2(p + 2)),\n                        scale_y(mega2(p + 4)), false);\n"
    "            ripley_ellipse(mega2(p), mega2(p + 2), mega2(p + 4), ripley_ry(mega2(p + 4)), 0, 360, false, false);   /* RIPley patch 22 */\n" "circle 22")
rp_replace_once("${_rs}" "            int16_t cx = mega2(p), cy = scale_y(mega2(p + 2));
            int16_t sa = mega2(p + 4), ea = mega2(p + 6);
            int16_t rx = mega2(p + 8), ry = scale_y(mega2(p + 10));
            draw_elliptical_arc(cx, cy, rx, ry, sa, ea);
" "            ripley_ellipse(mega2(p), mega2(p + 2), mega2(p + 8), mega2(p + 10), mega2(p + 4), mega2(p + 6), false, false);   /* RIPley patch 22 */\n" "oval 22")
rp_replace_once("${_rs}" "            int16_t cx = mega2(p), cy = scale_y(mega2(p + 2));
            int16_t sa = mega2(p + 4), ea = mega2(p + 6);
            int16_t r = scale_y(mega2(p + 8));
            draw_arc(cx, cy, r, sa, ea);
" "            ripley_ellipse(mega2(p), mega2(p + 2), mega2(p + 8), ripley_ry(mega2(p + 8)), mega2(p + 4), mega2(p + 6), false, false);   /* RIPley patch 22 */\n" "arc 22")
rp_replace_once("${_rs}" "            int16_t cx = mega2(p), cy = scale_y(mega2(p + 2));
            int16_t rx = mega2(p + 4), ry_s = scale_y(mega2(p + 6));
            uint8_t border_mode;
" "            int cx = mega2(p), cy = mega2(p + 2), rx = mega2(p + 4), ry = mega2(p + 6);   /* RIPley patch 22 */
            uint8_t border_mode;
" "filled oval 22")
rp_replace_once("${_rs}" "                draw_ellipse(cx, cy, rx, ry_s, true);\n" "                ripley_ellipse(cx, cy, rx, ry, 0, 360, false, true);\n" "filled oval fill 22")
rp_replace_once("${_rs}" "                draw_ellipse(cx, cy, rx, ry_s, false);\n" "                ripley_ellipse(cx, cy, rx, ry, 0, 360, false, false);\n" "filled oval outline 22")
rp_replace_once("${_rs}" "            int16_t cx = mega2(p), cy = scale_y(mega2(p + 2));
            int16_t sa = mega2(p + 4), ea = mega2(p + 6);
            int16_t r  = scale_y(mega2(p + 8));
" "            int cx = mega2(p), cy = mega2(p + 2), sa = mega2(p + 4), ea = mega2(p + 6);   /* RIPley patch 22 */
            int r = mega2(p + 8);
" "pie 22")
rp_replace_once("${_rs}" "                draw_pie(cx, cy, r, sa, ea, true);\n" "                ripley_ellipse(cx, cy, r, ripley_ry(r), sa, ea, true, true);\n" "pie fill 22")
rp_replace_once("${_rs}" "                draw_pie(cx, cy, r, sa, ea, false);\n" "                ripley_ellipse(cx, cy, r, ripley_ry(r), sa, ea, true, false);\n" "pie outline 22")
rp_replace_once("${_rs}" "            int16_t cx = mega2(p), cy = scale_y(mega2(p + 2));
            int16_t sa = mega2(p + 4), ea = mega2(p + 6);
            int16_t rx = mega2(p + 8), ry_s = scale_y(mega2(p + 10));
            uint8_t border_mode;
" "            int cx = mega2(p), cy = mega2(p + 2), sa = mega2(p + 4), ea = mega2(p + 6);   /* RIPley patch 22 */
            int rx = mega2(p + 8), ry = mega2(p + 10);
            uint8_t border_mode;
" "oval pie 22")
rp_replace_once("${_rs}" "                draw_elliptical_pie(cx, cy, rx, ry_s, sa, ea, true);\n" "                ripley_ellipse(cx, cy, rx, ry, sa, ea, true, true);\n" "oval pie fill 22")
rp_replace_once("${_rs}" "                draw_elliptical_pie(cx, cy, rx, ry_s, sa, ea, false);\n" "                ripley_ellipse(cx, cy, rx, ry, sa, ea, true, false);\n" "oval pie outline 22")

# 23. Two 1.54 argument forms RIPlib did not accept: RIP_COPY_REGION has one destination, the line (x stays), and
#    RIP_WRITE_ICON has a one-digit res before the name.
rp_replace_once("${_rs}" "            if (len >= 14) {\n                int16_t rx0 = mega2(p), ry0 = scale_y(mega2(p + 2));\n"
    "            if (len >= 12) {\n                int16_t rx0 = mega2(p), ry0 = scale_y(mega2(p + 2));\n" "copy region 23a")
rp_replace_once("${_rs}" "                int16_t dest_x = mega2(p + 10);             /* destination X */
                int16_t dest_y = scale_y(mega2(p + 12));    /* destination Y */\n"
    "                int16_t dest_x = (len >= 14) ? mega2(p + 10) : rx0;                    /* RIPley patch 23 */
                int16_t dest_y = scale_y(mega2(p + ((len >= 14) ? 12 : 10)));\n" "copy region 23b")
rp_replace_once("${_rs}" "                    name = p + 2;\n                    name_len -= 2;\n                }\n"
    "                    name = p + 2;\n                    name_len -= 2;\n                } else if (name_len > 1 && p[0] == '0') {   /* RIPley patch 23 */\n                    name = p + 1;\n                    name_len -= 1;\n                }\n" "write icon 23")

# 24. The cursor and erase commands act on the text window RIPlib draws. RIPlib only handed them to a host compositor,
#    which RIPley does not have. Cells are the 8 x 16 frame pixels rip_tw_putchar() uses; the cursor stays inside.
rp_replace_once("${_rs}" "/* ══════════════════════════════════════════════════════════════════
 * MOUSE HIT-TEST" "/* RIPley patch 24: true when the drawn text window is visible and holds at least one cell. */
static bool ripley_tw(const rip_state_t *s) {
    return s->tw_active && s->tw_x1 >= s->tw_x0 + 7 && scale_y1(s->tw_y1) >= scale_y(s->tw_y0) + 15;
}
static void ripley_tw_goto(rip_state_t *s, int col, int row) {
    if (!ripley_tw(s)) return;
    int cols = (s->tw_x1 - s->tw_x0 + 1) / 8, rows = (scale_y1(s->tw_y1) - scale_y(s->tw_y0) + 1) / 16;
    if (col >= cols) col = cols - 1;
    if (row >= rows) row = rows - 1;
    s->tw_cur_x = (int16_t)(s->tw_x0 + 8 * col);
    s->tw_cur_y = (int16_t)(scale_y(s->tw_y0) + 16 * row);
}
/* Solid background from (x0, y0) to (x1, y1), frame rows, whatever fill style is set. */
static void ripley_blank(rip_state_t *s, int x0, int y0, int x1, int y1) {
    if (x1 < x0 || y1 < y0) return;
    draw_set_write_mode(DRAW_MODE_COPY);
    draw_set_color(s->palette[s->back_color & 0x0F]);
    draw_set_fill_style(0, s->palette[s->back_color & 0x0F]);
    draw_rect((int16_t)x0, (int16_t)y0, (int16_t)(x1 - x0 + 1), (int16_t)(y1 - y0 + 1), true);
    apply_session_draw_state(s);
}

/* ══════════════════════════════════════════════════════════════════
 * MOUSE HIT-TEST" "text window helpers 24")
rp_replace_once("${_rs}" "            comp_set_cursor(c, mega2(p), mega2(p + 2));\n" "            comp_set_cursor(c, mega2(p), mega2(p + 2));\n            ripley_tw_goto(s, mega2(p), mega2(p + 2));   /* RIPley patch 24 */\n" "gotoxy 24")
rp_replace_once("${_rs}" "    case 'H': /* RIP_HOME */\n        comp_set_cursor(c, 0, 0);\n" "    case 'H': /* RIP_HOME */\n        comp_set_cursor(c, 0, 0);\n        ripley_tw_goto(s, 0, 0);   /* RIPley patch 24 */\n" "home 24")
rp_replace_once("${_rs}" "        comp_clear_screen(c, 2);\n        break;\n    case 'E':" "        comp_clear_screen(c, 2);
        if (ripley_tw(s)) {   /* RIPley patch 24 */
            ripley_blank(s, s->tw_x0, scale_y(s->tw_y0), s->tw_x1, scale_y1(s->tw_y1));
            ripley_tw_goto(s, 0, 0);
        }
        break;
    case 'E':" "erase window 24")
rp_replace_once("${_rs}" "        comp_clear_line(c, 0);\n" "        comp_clear_line(c, 0);\n        if (ripley_tw(s)) ripley_blank(s, s->tw_cur_x, s->tw_cur_y, s->tw_x1, s->tw_cur_y + 15);   /* RIPley patch 24 */\n" "erase eol 24")
rp_replace_once("${_rs}" "            uint8_t bg = s->palette[s->back_color & 0x0F];
            uint8_t fg = s->palette[s->draw_color & 0x0F];
            draw_set_color(bg);
            draw_rect(s->vp_x0, s->vp_y0,
                      (int16_t)(s->vp_x1 - s->vp_x0 + 1),
                      (int16_t)(s->vp_y1 - s->vp_y0 + 1), true);
            draw_set_color(fg);
" "            ripley_blank(s, s->vp_x0, s->vp_y0, s->vp_x1, s->vp_y1);   /* RIPley patch 24: solid */\n" "erase view 24")

# 25. A button style with a width and a height sets the size of its buttons; |1U then gives only the corner (1.54,
#    RIP_BUTTON_STYLE, and one RIPterm screen). RIPlib read the size and dropped it, so such a button was neither drawn
#    nor tappable.
rp_replace_once("${_rs}" "                int16_t bx1 = mega2(p + 4), by1 = scale_y1(mega2(p + 6));
                rip_button_style_t *bs = &s->button_style;
                uint8_t surf" "                int16_t bx1 = mega2(p + 4), by1 = scale_y1(mega2(p + 6));
                rip_button_style_t *bs = &s->button_style;
                if (bs->width > 0 && bs->height > 0) {   /* RIPley patch 25 */
                    bx1 = (int16_t)(bx0 + bs->width - 1);
                    by1 = scale_y1((int16_t)(mega2(p + 2) + bs->height - 1));
                }
                uint8_t surf" "button size 25")

# 26. Fonts and icons the user imported (issue #6, standin/ripley_user_files*.h). With nothing imported, ripley_font() is
#    the stand-in and ripley_user_icon() is false, so every picture stays as it was. An icon the BBS saved in this session
#    comes first, as it would have replaced the file. RIP_FILE_QUERY does not look here: a board is not told what the user
#    has.
rp_replace_once("${_rs}" "#define bgi_triplex_loaded  bgi_fonts_loaded\n" "#define bgi_triplex_loaded  bgi_fonts_loaded\n#include \"ripley_user_files_impl.h\"   /* RIPley patch 26 */\n" "user files 26")
rp_replace_once("${_rs}" "                   bgi_fonts[fid].strokes);\n" "                   ripley_font(fid)->strokes);   /* RIPley patch 26 */\n" "user font 26a")
rp_replace_once("${_rs}" "? bgi_font_string_width(&bgi_fonts[fid], vbuf" "? bgi_font_string_width(ripley_font(fid), vbuf" "user font 26b")
rp_replace_once("${_rs}" "(int16_t)ripley_cs(bgi_fonts[fid].top, fscale)" "(int16_t)ripley_cs(ripley_font(fid)->top, fscale)" "user font 26c")
rp_replace_once("${_rs}" "ripley_cs(bgi_fonts[fid].top - bgi_fonts[fid].bottom, fscale)" "ripley_cs(ripley_font(fid)->top - ripley_font(fid)->bottom, fscale)" "user font 26d")
rp_replace_once("${_rs}" "adv = bgi_font_draw_string_ex(&bgi_fonts[fid], tx" "adv = bgi_font_draw_string_ex(ripley_font(fid), tx" "user font 26e")
rp_replace_once("${_rs}" "bgi_fonts_loaded && bgi_fonts[s->font_id].strokes) {\n                                const bgi_font_t *lf = &bgi_fonts[s->font_id];"
    "bgi_fonts_loaded && ripley_font(s->font_id)->strokes) {\n                                const bgi_font_t *lf = ripley_font(s->font_id);" "user font 26f")
rp_replace_once("${_rs}" "                    if (rip_icon_lookup(&s->icon_state, path, fname_len, &icon)) {\n                        rip_draw_icon_pixels(s, ix, iy"
    "                    if (rip_icon_lookup(&s->icon_state, path, fname_len, &icon) || ripley_user_icon(s, path, fname_len, mega2(p + 2), &icon)) {   /* RIPley patch 26 */\n                        rip_draw_icon_pixels(s, ix, iy" "user icon 26g")
rp_replace_once("${_rs}" "                    if (rip_icon_lookup(&s->icon_state, icon_name, nlen, &icon)) {\n"
    "                    if (rip_icon_lookup(&s->icon_state, icon_name, nlen, &icon) || ripley_user_icon(s, icon_name, icon_len, mega2(p + 2), &icon)) {   /* RIPley patch 26 */\n" "user icon 26h")

# ---- src/rip_icons.c --------------------------------------------------------------------------
rp_replace_once("${_rp_root}/src/rip_icons.c"
    "#include \"rip_icons_data.h\"\n#include \"rip_icns_data.h\"\n"
    "#include \"ripley_standin_icons.h\"  /* RIPley stand-in: no historical icon data */\n"
    "icon includes")

# ---- historical data trees ---------------------------------------------------------------------
foreach(_dir fonts icons)
    if(NOT IS_DIRECTORY "${_rp_root}/${_dir}")
        message(FATAL_ERROR "riplib-provenance: ${_dir}/ missing: not the pinned layout")
    endif()
    file(REMOVE_RECURSE "${_rp_root}/${_dir}")
endforeach()

message(STATUS "riplib-provenance: applied to ${_rp_root}")
