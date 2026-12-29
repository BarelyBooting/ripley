/*
 * Shared feed loop. See feed_core.h.
 *
 * Offsets advance by the slice actually processed (m), not by FEED_CHUNK, so no size_t addition
 * can overflow and the loop terminates for any n. No input byte is ever dropped; the work budget (feed_core.h) can only
 * skip pixel work inside one command.
 */
#if !defined(_WIN32) && !defined(_POSIX_C_SOURCE)
#define _POSIX_C_SOURCE 200809L   /* clock_gettime under -std=c11 */
#endif
#include <string.h>
#include "drawing.h"
#include "feed_core.h"
#include "coord_size.h"
#ifdef _WIN32
#include <windows.h>
static long long feed_now_ms(void) { return (long long)GetTickCount64(); }
#else
#include <time.h>
static long long feed_now_ms(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (long long)t.tv_sec * 1000 + t.tv_nsec / 1000000; }
#endif

/* Normaliser state for the stream in progress. Reset by feed_begin. Shared with the host harness
 * through this file, so both builds run the same width handling (coord_size.c). */
static cs_t g_cs;

struct feed_sink { rip_state_t *s; void *ctx; };

static void emit_to_rip(void *ud, uint8_t b) {
    struct feed_sink *k = (struct feed_sink *)ud;
    rip_process(k->s, k->ctx, b);
}

/* Deterministic work budget (see feed_core.h). Credit is in "pixel tests": one unit per candidate pixel in a
 * pie / oval-pie fill row. It depends only on the bytes the parser has consumed and the commands it has run, never on
 * a clock, so the same stream renders the same pixels under every split, on every machine and under any load. */
static long long g_credit = FEED_WORK_INITIAL, g_init = FEED_WORK_INITIAL, g_per_byte = FEED_WORK_PER_BYTE;
static unsigned long g_skipped_rows;
static unsigned long long g_used;

void feed_set_limits(int initial_units, int per_byte_units) {
    g_init = initial_units;
    g_per_byte = per_byte_units;
    g_credit = initial_units;
}
unsigned long feed_dropped_bytes(void) { return 0; }   /* input bytes are never dropped */
unsigned long feed_skipped_rows(void) { return g_skipped_rows; }
unsigned long long feed_work_used(void) { return g_used; }

/* Called by the patched RIPlib (drawing.c) before it tests a row of pixels. Returns 0 when the budget is spent;
 * the caller then skips the rest of that fill. The parser keeps consuming the command's bytes either way. */
int ripley_work_charge(int units) {
    if (units <= 0) return 1;
    g_used += (unsigned long long)units;
    if (g_init <= 0) return 1;                      /* budget off */
    if (g_credit < units) { g_skipped_rows++; return 0; }
    g_credit -= units;
    return 1;
}

/* Work that must happen even when the credit is spent (a flood fill must clear the marks it set) is debited after the
 * fact: the credit may go negative, down to -FEED_WORK_MAX, so the following work is skipped until bytes repay it. */
void ripley_work_debit(int units) {
    if (units <= 0) return;
    g_used += (unsigned long long)units;
    if (g_init <= 0) return;
    g_credit -= units;
    if (g_credit < -(long long)FEED_WORK_MAX) g_credit = -(long long)FEED_WORK_MAX;
}

static void emit_counted(void *ud, uint8_t b) {
    if (g_init > 0) {
        g_credit += g_per_byte;
        if (g_credit > FEED_WORK_MAX) g_credit = FEED_WORK_MAX;
    }
    emit_to_rip(ud, b);
}

/* Recovery after a hostile burst (2026-12-13): when the input has been idle for FEED_IDLE_REFILL_MS, the credit is
 * raised back to the initial grant, so the next screen a legitimate server sends after a pause renders in full. A stream
 * with no pauses gets nothing extra, so the per-byte bound holds; a hostile server that pauses gets at most one initial
 * grant per pause. This is the only clock read: legitimate content never exhausts the credit, so its output stays
 * independent of timing and of how the input is split (feed_cap_test equiv). */
static long long g_last_ms;
void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    struct feed_sink sink = { s, ctx };
    long long t = feed_now_ms();
    if (g_init > 0 && g_last_ms != 0 && t - g_last_ms >= FEED_IDLE_REFILL_MS && g_credit < g_init) g_credit = g_init;
    size_t off = 0;
    while (off < n) {
        size_t rest = n - off;
        size_t m = rest < FEED_CHUNK ? rest : FEED_CHUNK;
        cs_feed(&g_cs, bytes + off, m, emit_counted, &sink);
        off += m;
    }
    g_last_ms = feed_now_ms();
}

/* bgi_font.c keeps the |y character spacing in a static that rip_init_first() does not touch, so a value set by one
 * session (or one fuzz input) leaked into the next (P1 fuzz hang, 2026-12-13). A new session starts at 100 %. */
void bgi_font_set_char_spacing(uint16_t pct);
void feed_begin(rip_state_t *s, comp_context_t *ctx, uint8_t *fb) {
    bgi_font_set_char_spacing(100);
    psram_arena_reset(&s->psram_arena);
    draw_init(fb, FEED_W, FEED_W, FEED_H);
    ctx->target = fb;
    cs_init(&g_cs);
    g_credit = g_init;
    g_skipped_rows = 0;
    g_used = 0;
    g_last_ms = 0;
    rip_init_first(s);
    /* An empty screen is RIP colour 0, which lives in a palette slot, not frame value 0. With 0 here a fill whose
     * border is colour 0 ran out over every part of the screen nothing had been drawn on. */
    memset(fb, s->palette[0], (size_t)FEED_W * FEED_H);
    rip_activate(s);
}
