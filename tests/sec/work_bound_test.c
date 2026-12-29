/*
 * P1 (2026-12-13, ri-render2-1212): a general work bound. Hostile or malformed RIP streams must not be able to make
 * the renderer spend unbounded CPU or memory, whatever drawing operation they use, not only pie fills.
 *
 *   work_bound_test [MB [legitimate.rip ...]]
 *
 * Synthetic worst-case streams, each fed in 4096-byte calls (the app's read size) through feed_bytes() with the
 * default work budget (feed_core.h):
 *   flood     full-screen flood fills, alternating fill colours so every fill repaints the screen
 *   erase     RIP_ERASE_VIEW / RIP_ERASE_WINDOW / RIP_RESET_WINDOWS repeated (full-screen clears)
 *   polyline  thick (3-pixel) polylines zig-zagging corner to corner
 *   text      the longest text commands at size 10, stroke (Bold) and bitmap font 0
 *   nested    viewport and text-window changes, each followed by an erase and a fill inside it
 *   mixed     all of the above interleaved, 10 MB (scaled by the MB argument, default 1 MB per stream, 10 MB mixed)
 * Times are CPU time of the feeding thread. Claims per stream: total time within BOUND_S_PER_MB seconds per MB; no single 4096-byte call over MAX_CALL_S; peak
 * working set grows by at most MAX_RSS_MB; a valid command straight after renders (parser in sync). A stream that
 * passes its time bound is stopped there and reported FAIL (so the run on unbounded code ends in bounded time too).
 *   longcmd   one RIP command that never ends; longtext one text command that never ends (parse-buffer growth)
 *   flood-bytewise  the flood stream fed one byte per call (no frame boundaries at all)
 *   polygon   filled polygons of 512 points, every edge from top to bottom
 * Recovery: for each legitimate file given, after 256 KB of hostile fills and a pause of FEED_IDLE_REFILL_MS, the file
 * renders exactly as on a fresh session. No files = COULD-NOT-RUN (counted as a failure, never a pass).
 * Output: PASS / FAIL / INFO lines. Exit 0 all pass, 1 any fail.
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
#include <psapi.h>
/* CPU time of this thread, not wall time: the claim is about the work the renderer does, and other jobs on the machine
 * must not make it pass or fail. Resolution about 16 ms on Windows, well under the bounds. */
static double now_s(void) { FILETIME c, e, k, u; GetThreadTimes(GetCurrentThread(), &c, &e, &k, &u);
    return ((double)(((unsigned long long)k.dwHighDateTime << 32) | k.dwLowDateTime) + (double)(((unsigned long long)u.dwHighDateTime << 32) | u.dwLowDateTime)) / 1e7; }
static double peak_mb(void) { PROCESS_MEMORY_COUNTERS p; return GetProcessMemoryInfo(GetCurrentProcess(), &p, sizeof p) ? (double)p.PeakWorkingSetSize / 1048576.0 : 0; }
#else
#include <time.h>
#include <sys/resource.h>
static double now_s(void) { struct timespec t; clock_gettime(CLOCK_THREAD_CPUTIME_ID, &t); return (double)t.tv_sec + (double)t.tv_nsec / 1e9; }
static double peak_mb(void) { struct rusage u; getrusage(RUSAGE_SELF, &u); return (double)u.ru_maxrss / 1024.0; }
#endif

#define W 640
#define H 400
#define BOUND_S_PER_MB 2.0     /* host, -O2: seconds of feed time per MB of hostile input */
#define MAX_CALL_S 0.25        /* host, -O2: one 4096-byte feed call (one network read) */
#define MAX_RSS_MB 32.0        /* peak working-set growth over the whole stream */

static uint8_t fb[W * H];
static uint16_t palette[256];
static rip_state_t state;
static comp_context_t ctx;
static unsigned char tx[65536];
static int txlen;
void palette_write_rgb565(uint8_t i, uint16_t v) { palette[i] = v; }
uint16_t palette_read_rgb565(uint8_t i) { return palette[i]; }
void riplib_host_tx(const char *buf, int len) {
    if (len < 0 || len > (int)sizeof(tx) - txlen) return;
    memcpy(tx + txlen, buf, (size_t)len); txlen += len;
}
static void reset(void) { memset(fb, 0, sizeof fb); memset(palette, 0, sizeof palette); txlen = 0; feed_begin(&state, &ctx, fb); }

static const char D36[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
typedef struct { char *b; size_t n, cap; } buf_t;
static void put(buf_t *o, const char *s) {
    size_t l = strlen(s);
    if (o->n + l + 1 > o->cap) { o->cap = (o->n + l + 1) * 2; o->b = realloc(o->b, o->cap); }
    memcpy(o->b + o->n, s, l); o->n += l; o->b[o->n] = 0;
}
static void putmn(buf_t *o, int v) { char t[3] = { D36[v / 36 % 36], D36[v % 36], 0 }; put(o, t); }

/* One unit of each hostile pattern; i varies colours and sizes. */
static void unit_flood(buf_t *o, int i) {
    put(o, "!|S01"); putmn(o, 1 + i % 14); put(o, "|F"); putmn(o, 320); putmn(o, 175); putmn(o, 15); put(o, "\r\n");
}
static void unit_erase(buf_t *o, int i) {
    (void)i; put(o, "!|e|E|*|e|E|*|e|E|*|e|E|*\r\n");
}
static void unit_polyline(buf_t *o, int i) {
    put(o, "!|=00000003|c"); putmn(o, 1 + i % 15); put(o, "|l"); putmn(o, 64);
    for (int k = 0; k < 64; k++) { putmn(o, (k & 1) ? 639 : 0); putmn(o, (k & 2) ? 349 : 0); }
    put(o, "\r\n");
}
static void unit_text(buf_t *o, int i) {
    put(o, (i & 1) ? "!|Y0A000A00|c0E|@0000" : "!|Y00000A00|c0E|@0000");
    for (int k = 0; k < 200; k++) put(o, "W");
    put(o, "\r\n");
}
static void unit_nested(buf_t *o, int i) {
    int a = i % 40;
    put(o, "!|v"); putmn(o, a); putmn(o, a); putmn(o, 639 - a); putmn(o, 349 - a);
    put(o, "|w"); putmn(o, a % 10); putmn(o, a % 5); putmn(o, 79 - a % 10); putmn(o, 42 - a % 5); put(o, "10");
    put(o, "|e|E|S01"); putmn(o, 1 + i % 14); put(o, "|F"); putmn(o, 320); putmn(o, 175); putmn(o, 15); put(o, "\r\n");
}
/* Parse-queue growth: one RIP command that never ends (no '|', no line end), and one endless text command. */
static void unit_longcmd(buf_t *o, int i) {
    if (i == 0) put(o, "!|1T00000000");
    put(o, "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ");
}
static void unit_longtext(buf_t *o, int i) {
    if (i == 0) put(o, "!|Y0A000A00|@0000");
    put(o, "WWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWWW");
}
/* Patch item 30: a filled polygon with as many points as are allowed, every edge crossing the whole height. */
static void unit_polygon(buf_t *o, int i) {
    put(o, "!|S01"); putmn(o, 1 + i % 14); put(o, "|p"); putmn(o, 512);
    for (int k = 0; k < 512; k++) { putmn(o, (k * 37) % 640); putmn(o, (k & 1) ? 349 : 0); }
    put(o, "\r\n");
}
typedef void (*unit_fn)(buf_t *, int);
static const unit_fn UNITS[] = { unit_flood, unit_erase, unit_polyline, unit_text, unit_nested, unit_longcmd, unit_longtext, unit_polygon };
static const char *NAMES[] = { "flood", "erase", "polyline", "text", "nested", "longcmd", "longtext", "polygon" };
#define NKINDS 8

static int fails;
static void check(bool ok, const char *what, const char *detail) {
    printf("%s %s %s\n", ok ? "PASS" : "FAIL", what, detail ? detail : "");
    if (!ok) fails++;
}

static void run_stream(const char *name, int kind, size_t bytes, size_t call) {
    buf_t o = {0};
    put(&o, "!|*\r\n");
    for (int i = 0; o.n < bytes; i++) UNITS[kind >= 0 ? kind : i % 5](&o, kind >= 0 ? i : i / 5);
    reset();
    feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE);
    const double mb = (double)o.n / 1048576.0, bound = BOUND_S_PER_MB * (mb < 1.0 ? 1.0 : mb);
    double rss0 = peak_mb(), t0 = now_s(), worst = 0;
    size_t off = 0;
    bool stopped = false;
    while (off < o.n) {
        size_t m = o.n - off < call ? o.n - off : call;
        double c0 = now_s();
        feed_bytes(&state, &ctx, (const uint8_t *)o.b + off, m);
        double dc = now_s() - c0;
        if (dc > worst) worst = dc;
        off += m;
        if (now_s() - t0 > bound) { stopped = true; break; }
    }
    double secs = now_s() - t0, rss = peak_mb() - rss0;
    char det[256];
    snprintf(det, sizeof det, "%s: %zu of %zu bytes in %.2f s (bound %.1f s), worst call %.3f s, peak RSS +%.1f MB, work_used=%llu skipped=%lu",
             name, off, o.n, secs, bound, worst, rss, feed_work_used(), feed_skipped_rows());
    printf("INFO %s\n", det);
    check(!stopped && secs <= bound, "bounded total time", det);
    check(worst <= MAX_CALL_S, "bounded time per 4096-byte call", det);
    check(rss <= MAX_RSS_MB, "bounded memory", det);
    /* parser in sync: a solid bar straight after renders */
    const char *bar = "!|S0104|B3434464A\r\n";
    feed_bytes(&state, &ctx, (const uint8_t *)"\r\n!|*|v00000HR9W\r\n", 18);
    feed_bytes(&state, &ctx, (const uint8_t *)bar, strlen(bar));
    check(fb[140 * W + 140] != 0, "a valid command straight after renders", name);
    free(o.b);
}

static uint8_t *read_all(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    uint8_t *b = malloc((size_t)n + 1);
    if (!b || fread(b, 1, (size_t)n, f) != (size_t)n) { fclose(f); free(b); return NULL; }
    fclose(f); *len = (size_t)n; return b;
}
static uint64_t fb_hash(void) { uint64_t h = 0xcbf29ce484222325ULL; for (size_t i = 0; i < sizeof fb; i++) { h ^= fb[i]; h *= 0x100000001b3ULL; } return h; }
static void sleep_ms(int ms) {
#ifdef _WIN32
    Sleep((DWORD)ms);
#else
    struct timespec t = { ms / 1000, (ms % 1000) * 1000000L }; nanosleep(&t, NULL);
#endif
}
/* Recovery: after a hostile burst has spent the credit, a legitimate screen sent after a pause renders exactly as on a
 * fresh session (same framebuffer hash). Without the pause it may be cut short; that is reported as INFO. */
static void recovery(int nfiles, char **files) {
    if (nfiles <= 0) { printf("COULD-NOT-RUN recovery: no legitimate files given\n"); fails++; return; }
    buf_t o = {0};
    put(&o, "!|*\r\n");
    for (int i = 0; o.n < 262144; i++) unit_flood(&o, i);
    for (int k = 0; k < nfiles; k++) {
        size_t n; uint8_t *d = read_all(files[k], &n);
        if (!d) { printf("COULD-NOT-RUN recovery: unreadable %s\n", files[k]); fails++; continue; }
        reset(); feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE);
        feed_bytes(&state, &ctx, (const uint8_t *)"!|*\r\n", 5); feed_bytes(&state, &ctx, d, n);
        uint64_t want = fb_hash();
        reset(); feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE);
        feed_bytes(&state, &ctx, (const uint8_t *)o.b, o.n);
        feed_bytes(&state, &ctx, (const uint8_t *)"!|*\r\n", 5); feed_bytes(&state, &ctx, d, n);
        uint64_t nopause = fb_hash();
        reset(); feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE);
        feed_bytes(&state, &ctx, (const uint8_t *)o.b, o.n);
        sleep_ms(FEED_IDLE_REFILL_MS + 100);
        feed_bytes(&state, &ctx, (const uint8_t *)"!|*\r\n", 5); feed_bytes(&state, &ctx, d, n);
        uint64_t paused = fb_hash();
        const char *nm = strrchr(files[k], '/'); nm = nm ? nm + 1 : files[k];
        printf("INFO recovery %s: without a pause the screen is %s\n", nm, nopause == want ? "complete" : "cut short");
        check(paused == want, "recovery: after a hostile burst and a pause, a legitimate screen renders as on a fresh session", nm);
        free(d);
    }
    free(o.b);
}

int main(int argc, char **argv) {
    double mb = argc > 1 ? atof(argv[1]) : 1.0;
    for (int k = 0; k < NKINDS; k++) run_stream(NAMES[k], k, (size_t)(mb * 1048576.0), 4096);
    run_stream("mixed", -1, (size_t)(mb * 10.0 * 1048576.0), 4096);
    /* continuous stream with no frame boundaries: the same hostile flood fed one byte per call */
    run_stream("flood-bytewise", 0, (size_t)(mb * 262144.0), 1);
    recovery(argc - 2, argv + 2);
    printf("%s work_bound_test: %d failure(s)\n", fails ? "FAIL" : "PASS", fails);
    return fails ? 1 : 0;
}
