/*
 * P1 fuzz hang (2026-12-13, ri-render2-1212): drawing.c clip_line() is Cohen-Sutherland in int16_t. When the two end
 * points are more than 32767 apart, dx or dy wraps, the intersection lands on the wrong side and the loop never ends.
 * The fuzz hang reached it through stroke text: RIP_EXTENDED_FONT_STYLE (|y) sets a 650 % character spacing, a global
 * that survives feed_begin(), and a long vertical size-10 text then walks its pen past int16 (fixture
 * tests/fuzz/regress/hang-clip-line-overflow.rip). Patch item 13 moved glyphs off clip_line, but draw_line_frame()
 * and the thick-line path still use it.
 *   clip_line_test   -> draws lines with far-apart end points through draw_line_frame(); prints PASS and exits 0.
 * Run it under a timeout: a hang IS the failure (the runner reports it).
 * Build (host clang, patched RIPlib checkout R):
 *   clang -O1 -IR/include -IR/src -Iapp/src/main/cpp -Iapp/src/main/cpp/standin tests/sec/clip_line_test.c R/src/drawing.c -o clip.exe
 *   timeout 10 ./clip.exe   (rc 0 + PASS line; 124 = hang = FAIL)
 * Driven both ways 2026-12-13: unpatched clip_line hangs on line 3 (rc 124); patch 15 prints PASS (rc 0).
 */
#include <stdio.h>
#include <stdint.h>
#include "drawing.h"
int ripley_work_charge(int units) { (void)units; return 1; }
void ripley_work_debit(int units) { (void)units; }
static uint8_t fb[640 * 400];
int main(void) {
    static const int16_t L[][4] = {
        { -32768, 10, 32767, 20 }, { 10, -32768, 20, 32767 }, { -30000, -30000, 30000, 30000 },
        { 32767, 100, -32768, 101 }, { -20000, 399, 20000, -1 }, { 639, -32768, 0, 32767 },
    };
    draw_init(fb, 640, 640, 400);
    draw_set_color(15);
    for (unsigned i = 0; i < sizeof L / sizeof L[0]; i++) {
        draw_line_frame(L[i][0], L[i][1], L[i][2], L[i][3]);
        printf("line %u returned\n", i);
        fflush(stdout);
    }
    printf("PASS clip_line_test: every far-apart line returned\n");
    return 0;
}
