/*
 * P1 (2026-12-13, rc4 gate): icon and clipboard memory is bounded.
 *
 *   mem_bound_test [MB]
 *
 * Hostile streams that exercise every command that stores or moves pixels through the clipboard or the icon cache
 * (RIP_GET_IMAGE |1C, RIP_PUT_IMAGE |1P, RIP_COPY_REGION |1G, RIP_LOAD_ICON |1I, RIP_WRITE_ICON |1W), each with
 * oversized, reversed, out-of-screen and extreme coordinates, many distinct and very long icon names, and many
 * repetitions. Each stream is fed in 4096-byte calls through feed_bytes() (the app's read size). Claims per stream:
 * peak working-set growth stays within MAX_RSS_MB (default 16 MB) over a baseline taken after one warm-up pass, and
 * a valid command straight afterwards still renders (the parser is in sync and the renderer did not die).
 * The fixed cap that makes this true: the clipboard and icon cache live in one fixed 1 MiB arena
 * (RIP_PSRAM_ARENA_SIZE) and any transient copy is limited to RIP_CLIPBOARD_MAX (640*400) bytes.
 * Output PASS / FAIL lines; exit 0 all pass, 1 any fail. A crash (nonzero exit by signal) is a failure too.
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
static double peak_mb(void) { PROCESS_MEMORY_COUNTERS p; return GetProcessMemoryInfo(GetCurrentProcess(), &p, sizeof p) ? (double)p.PeakWorkingSetSize / 1048576.0 : 0; }
#else
#include <sys/resource.h>
static double peak_mb(void) { struct rusage u; getrusage(RUSAGE_SELF, &u); return (double)u.ru_maxrss / 1024.0; }
#endif

#define W 640
#define H 400
#define MAX_RSS_MB 16.0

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

/* Coordinates that matter: in range, on the edge, past the screen, the largest two-digit value, zero, reversed. */
static const int XS[] = { 0, 1, 639, 640, 1000, 1295, 320, 5 };
static const int YS[] = { 0, 1, 399, 400, 1000, 1295, 200, 7 };
#define NXS ((int)(sizeof XS / sizeof XS[0]))

static void unit_get(buf_t *o, int i) {        /* |1C x0 y0 x1 y1 res:1 */
    put(o, "!|1C"); putmn(o, XS[i % NXS]); putmn(o, YS[(i / 3) % NXS]); putmn(o, XS[(i / 5 + 3) % NXS]); putmn(o, YS[(i / 7 + 2) % NXS]); put(o, "0\r\n");
}
static void unit_put(buf_t *o, int i) {        /* |1P x y mode res */
    put(o, "!|1P"); putmn(o, XS[i % NXS]); putmn(o, YS[(i / 3) % NXS]); putmn(o, i % 5); put(o, "0\r\n");
}
static void unit_copy(buf_t *o, int i) {       /* |1G x0 y0 x1 y1 res dx dy */
    put(o, "!|1G"); putmn(o, XS[i % NXS]); putmn(o, YS[(i / 3) % NXS]); putmn(o, XS[(i / 5 + 4) % NXS]); putmn(o, YS[(i / 7 + 5) % NXS]);
    put(o, "00"); putmn(o, XS[(i / 2) % NXS]); putmn(o, YS[(i / 4) % NXS]); put(o, "\r\n");
}
static void unit_copyscaled(buf_t *o, int i) { /* !|, sx0 sy0 sx1 sy1 dx0 dy0 dx1 dy1 res res: scaled copy through the transient scratch buffer */
    put(o, "!|,"); putmn(o, XS[i % NXS]); putmn(o, YS[(i / 3) % NXS]); putmn(o, XS[(i / 5 + 4) % NXS]); putmn(o, YS[(i / 7 + 5) % NXS]);
    putmn(o, XS[(i / 2) % NXS]); putmn(o, YS[(i / 4) % NXS]); putmn(o, XS[(i / 11 + 1) % NXS]); putmn(o, YS[(i / 13 + 2) % NXS]); put(o, "0000\r\n");
}
static void unit_loadicon(buf_t *o, int i) {   /* |1I x y mode clipboard res filename; long and distinct names */
    char name[160]; int n = 8 + (i % 140);
    for (int k = 0; k < n; k++) name[k] = (char)('A' + (i + k) % 26);
    name[n] = 0;
    put(o, "!|1I"); putmn(o, XS[i % NXS]); putmn(o, YS[(i / 3) % NXS]); putmn(o, 0); put(o, (i & 1) ? "1" : "0"); put(o, "00"); put(o, name); put(o, "\r\n");
}
static void unit_writeicon(buf_t *o, int i) {  /* |1W res filename: grab a region then cache it under many names */
    char name[96]; snprintf(name, sizeof name, "ICON%06d.ICN", i);
    unit_get(o, i);
    put(o, "!|1W0"); put(o, name); put(o, "\r\n");
}
typedef void (*unit_fn)(buf_t *, int);
static const struct { const char *name; unit_fn fn; } STREAMS[] = {
    { "getimage", unit_get }, { "putimage", unit_put }, { "copyregion", unit_copy },
    { "copyscaled", unit_copyscaled }, { "loadicon", unit_loadicon }, { "writeicon", unit_writeicon },
};

static int fails;
static void check(bool ok, const char *what, const char *detail) {
    printf("%s %s %s\n", ok ? "PASS" : "FAIL", what, detail); if (!ok) fails++;
}

static void feed_all(const buf_t *o) {
    for (size_t off = 0; off < o->n; ) { size_t m = o->n - off < 4096 ? o->n - off : 4096; feed_bytes(&state, &ctx, (const uint8_t *)o->b + off, m); off += m; }
}

static void run_stream(const char *name, unit_fn fn, size_t bytes) {
    buf_t o = {0};
    put(&o, "!|*\r\n");
    for (int i = 0; o.n < bytes; i++) fn(&o, i);
    reset();
    feed_set_limits(FEED_WORK_INITIAL, FEED_WORK_PER_BYTE);
    buf_t warm = {0}; put(&warm, "!|*\r\n"); for (int i = 0; i < 200; i++) fn(&warm, i);   /* warm-up: arena and caches allocated once */
    feed_all(&warm);
    double rss0 = peak_mb();
    feed_all(&o);
    double grew = peak_mb() - rss0;
    char d[160]; snprintf(d, sizeof d, "%s: %.2f MB of input, working-set growth %.2f MB (limit %.0f)", name, (double)o.n / 1048576.0, grew, MAX_RSS_MB);
    check(grew <= MAX_RSS_MB, "memory bound", d);
    /* parser still in sync: a valid fill renders after the hostile stream */
    memset(fb, 0, sizeof fb);
    const char *bar = "\r\n!|*|v00000HR9W|c0F|B0000AAAA\r\n";
    feed_bytes(&state, &ctx, (const uint8_t *)bar, strlen(bar));
    int lit = 0; for (size_t i = 0; i < sizeof fb; i++) lit += fb[i] == 247;   /* the bar, in the default fill colour 7; |* alone leaves 240 */
    snprintf(d, sizeof d, "%s: valid bar renders after the stream (%d pixels)", name, lit);
    check(lit > 0, "recovery", d);
    free(o.b); free(warm.b);
}

int main(int argc, char **argv) {
    double mb = argc > 1 ? atof(argv[1]) : 2.0;
    for (size_t k = 0; k < sizeof STREAMS / sizeof STREAMS[0]; k++) run_stream(STREAMS[k].name, STREAMS[k].fn, (size_t)(mb * 1048576.0));
    printf("%s mem_bound_test: %d failure(s)\n", fails ? "FAIL" : "PASS", fails);
    return fails ? 1 : 0;
}
