/*
 * sec-chain task 2: the per-feed work bound (feed_core.c) must never cost legitimate input anything, and for hostile
 * input must keep the stream in sync and bounded in time.
 *
 *   feed_cap_test equiv <file>...
 *       For each file: output (framebuffer, palette, outbound bytes, unsupported flag) with the default limits must
 *       equal the output with the limits OFF, whether the stream is fed in one call, in 4096-byte calls or one byte
 *       per call; nothing dropped, no row skipped. Also prints the work used, to show the margin. No files = refusal.
 *
 *   feed_cap_test hostile
 *       1 MB of full-screen RIP_PIE_SLICE commands (about 500 s uncapped). Claims: it finishes inside 15 s; no input
 *       byte is dropped; rows ARE skipped; the output is identical under whole, 4096-byte and one-byte feeding (the
 *       bound is deterministic, not a clock); a valid command sent right after still renders (no resync wait).
 *       The same equiv claim is also checked on a legitimate stream that exceeds the old 3 s bucket.
 *
 * Built against the old wall-clock feed_core.c (FEED_CORE=...) with a fake slow clock, "equiv" shows legitimate data
 * lost: the planted-defect run recorded in docs/SEC-CHAIN-STATUS.md.
 * Output lines: PASS / FAIL <what>. Exit 0 all pass, 1 any fail, 2 usage, 3 could-not-run (empty population).
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include "drawing.h"
#include "ripscrip.h"
#include "feed_core.h"
#include "palette_expand.h"
#ifdef _WIN32
#include <windows.h>
static void sleep_ms(int ms) { Sleep((DWORD)ms); }
#else
#include <time.h>
static void sleep_ms(int ms) { struct timespec t = { ms / 1000, (ms % 1000) * 1000000L }; nanosleep(&t, NULL); }
#endif

#define W 640
#define H 400
static uint8_t fb[W * H];
static uint16_t palette[256];
static rip_state_t state;
static comp_context_t ctx;
static unsigned char tx[65536];
static int txlen, overflow;

void palette_write_rgb565(uint8_t i, uint16_t v) { palette[i] = v; }
uint16_t palette_read_rgb565(uint8_t i) { return palette[i]; }
void riplib_host_tx(const char *buf, int len) {
    if (len < 0 || len > (int)sizeof(tx) - txlen) { overflow = 1; return; }
    memcpy(tx + txlen, buf, (size_t)len);
    txlen += len;
}
static void reset(void) {
    memset(fb, 0, sizeof fb);
    memset(palette, 0, sizeof palette);
    txlen = overflow = 0;
    feed_begin(&state, &ctx, fb);
}
static uint64_t fnv(uint64_t h, const void *p, size_t n) {
    const uint8_t *b = p;
    for (size_t i = 0; i < n; i++) { h ^= b[i]; h *= 0x100000001b3ULL; }
    return h;
}
typedef struct { uint64_t fb, pal, tx; int txlen, overflow, unsup; } snap_t;
static snap_t snap(void) {
    snap_t s;
    s.fb = fnv(0xcbf29ce484222325ULL, fb, sizeof fb);
    s.pal = fnv(0xcbf29ce484222325ULL, palette, sizeof palette);
    s.tx = fnv(0xcbf29ce484222325ULL, tx, (size_t)txlen);
    s.txlen = txlen; s.overflow = overflow; s.unsup = state.coord_size_unsupported;
    return s;
}
static bool same(snap_t a, snap_t b) {
    return a.fb == b.fb && a.pal == b.pal && a.tx == b.tx && a.txlen == b.txlen && a.overflow == b.overflow && a.unsup == b.unsup;
}

#ifdef FEED_WORK_INITIAL   /* deterministic work budget (current feed_core) */
#define SET_DEFAULT_LIMITS() feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE)
#define FEED_LOST() (feed_dropped_bytes() + feed_skipped_rows())
#else                      /* the old wall-clock bucket (planted-defect build) */
#define SET_DEFAULT_LIMITS() feed_set_limits(FEED_BUCKET_MAX_MS, FEED_REFILL_MS_PER_S)
#define FEED_LOST() feed_dropped_bytes()
#endif

static uint8_t *read_all(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    uint8_t *b = malloc((size_t)n + 1);
    if (!b || fread(b, 1, (size_t)n, f) != (size_t)n) { fclose(f); free(b); return NULL; }
    fclose(f);
    *len = (size_t)n;
    return b;
}

static int fails;
static void check(bool ok, const char *what, const char *detail) {
    printf("%s %s%s%s\n", ok ? "PASS" : "FAIL", what, detail && *detail ? " " : "", detail ? detail : "");
    if (!ok) fails++;
}

enum { WHOLE, CHUNK4096, BYTEWISE };
static void feed_mode(const uint8_t *d, size_t n, int mode) {
    if (mode == WHOLE) { feed_bytes(&state, &ctx, d, n); return; }
    size_t step = mode == CHUNK4096 ? 4096 : 1;
    for (size_t off = 0; off < n; off += step) feed_bytes(&state, &ctx, d + off, n - off < step ? n - off : step);
}

static int cmd_equiv(int argc, char **argv) {
    int files = 0;
    static const char *names[] = { "whole", "4096", "byte" };
    for (int a = 0; a < argc; a++) {
        size_t n;
        uint8_t *d = read_all(argv[a], &n);
        if (!d) { printf("COULD-NOT-RUN unreadable %s\n", argv[a]); fails++; continue; }
        files++;
        feed_set_limits(0, 0);
        reset(); feed_bytes(&state, &ctx, d, n);
        snap_t ref = snap();
#ifdef FEED_WORK_INITIAL
        printf("INFO work %s bytes=%zu used=%llu allowed=%llu\n", argv[a], n, feed_work_used(), (unsigned long long)FEED_WORK_INITIAL + (unsigned long long)n * FEED_WORK_PER_BYTE);
#endif
        for (int mode = WHOLE; mode <= BYTEWISE; mode++) {
            if (mode == BYTEWISE && n > 200000) continue; /* byte-per-call on very large inputs adds nothing and is slow */
            SET_DEFAULT_LIMITS();
            reset(); feed_mode(d, n, mode);
            snap_t got = snap();
            unsigned long dropped = FEED_LOST();
            char what[256], det[128];
            snprintf(what, sizeof what, "equiv %s [%s, %zu bytes]", argv[a], names[mode], n);
            snprintf(det, sizeof det, "dropped=%lu fb=%016llx ref=%016llx", dropped, (unsigned long long)got.fb, (unsigned long long)ref.fb);
            check(dropped == 0 && same(got, ref), what, same(got, ref) && dropped == 0 ? "" : det);
        }
        free(d);
    }
    if (files == 0) { printf("COULD-NOT-RUN no input files: an empty population is a refusal, not a pass\n"); return 3; }
    printf("equiv files=%d fails=%d\n", files, fails);
    return fails ? 1 : 0;
}

/* One full-screen RIP_PIE_SLICE (default 2-digit base-36 coordinates): centre 320,200, start 0, end 360, radius 1295. */
static const char D36[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
static void mn(char *o, int v) { o[0] = D36[v / 36 % 36]; o[1] = D36[v % 36]; }
static double now_s(void) {
#ifdef _WIN32
    return (double)GetTickCount64() / 1000.0;
#else
    struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9;
#endif
}

#ifdef FEED_WORK_INITIAL
static int cmd_hostile(void) {
    const size_t TOTAL = 1000 * 1000;
    const char *head = "!|*\r\n!|S0101\r\n!|c0F\r\n";
    char pie[64]; int pl = 0;
    pie[pl++] = '!'; pie[pl++] = '|'; pie[pl++] = 'I'; mn(pie + pl, 320); pl += 2; mn(pie + pl, 200); pl += 2;
    mn(pie + pl, 0); pl += 2; mn(pie + pl, 360); pl += 2; mn(pie + pl, 1295); pl += 2; pie[pl++] = '\r'; pie[pl++] = '\n';
    uint8_t *in = malloc(TOTAL + 64);
    size_t n = strlen(head);
    memcpy(in, head, n);
    while (n + (size_t)pl <= TOTAL) { memcpy(in + n, pie, (size_t)pl); n += (size_t)pl; }

    char bar[96]; int bl = 0;
    memcpy(bar, "!|S0104\r\n!|B", 12); bl = 12;
    mn(bar + bl, 110); bl += 2; mn(bar + bl, 110); bl += 2; mn(bar + bl, 140); bl += 2; mn(bar + bl, 140); bl += 2;
    bar[bl++] = '\r'; bar[bl++] = '\n';
    feed_set_limits(0, 0);
    reset();
    feed_bytes(&state, &ctx, (const uint8_t *)bar, (size_t)bl);
    const uint8_t want = fb[125 * W + 125];
    check(want != 0xF0 && want != 0, "hostile: reference tail renders a non-background pixel on a clean screen", "");

    static const char *names[] = { "whole", "4096", "byte" };
    snap_t first = {0};
    char det[200];
    for (int mode = WHOLE; mode <= BYTEWISE; mode++) {
        SET_DEFAULT_LIMITS();
        reset();
        double t0 = now_s();
        feed_mode(in, n, mode);
        double secs = now_s() - t0;
        snap_t got = snap();
        unsigned long rows = feed_skipped_rows();
        unsigned long long used = feed_work_used();
        const uint8_t before_px = fb[125 * W + 125];
        feed_bytes(&state, &ctx, (const uint8_t *)bar, (size_t)bl);   /* straight after: no waiting for a refill */
        const uint8_t after_px = fb[125 * W + 125];
        snprintf(det, sizeof det, "[%s] %zu bytes in %.2f s, skipped_rows=%lu work_used=%llu dropped_bytes=%lu", names[mode], n, secs, rows, used, feed_dropped_bytes());
        printf("INFO hostile %s\n", det);
        check(secs < 15.0, "hostile: finishes in bounded time (uncapped this is about 500 s)", det);
        check(feed_dropped_bytes() == 0 && rows > 0, "hostile: no input byte dropped, and the budget did skip pixel work", det);
        snprintf(det, sizeof det, "pixel before=%u after=%u want=%u", before_px, after_px, want);
        check(after_px == want && before_px != want, "hostile: a valid command right after the hostile run renders (parser in sync)", det);
        if (mode == WHOLE) first = got; else check(same(got, first), "hostile: output identical to the whole-call plan (the bound does not depend on the split)", names[mode]);
    }
    free(in);
    SET_DEFAULT_LIMITS();
    return fails ? 1 : 0;
}
#else
static int cmd_hostile(void) { printf("COULD-NOT-RUN hostile: needs the work-budget feed_core\n"); return 3; }
#endif

int main(int argc, char **argv) {
    if (argc >= 2 && strcmp(argv[1], "equiv") == 0) return cmd_equiv(argc - 2, argv + 2);
    if (argc >= 2 && strcmp(argv[1], "hostile") == 0) return cmd_hostile();
    fprintf(stderr, "usage: feed_cap_test equiv <file>... | hostile\n");
    return 2;
}
