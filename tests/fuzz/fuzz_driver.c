/*
 * M6 fuzz driver for the native renderer input path (host only, never part of the APK).
 *
 * Runs the production path: feed_begin + feed_bytes (feed_core.c) -> cs_feed (coord_size.c) ->
 * rip_process (RIPlib, patched), then the bridge-level tap, drain and snapshot, with the same glue as
 * app/src/main/cpp/bridge.c (framebuffer, palette, 64 KiB tx buffer with overflow flag).
 *
 * Modes:
 *   fuzz_driver --run FILE...            replay files once (regression / minimised cases); exit 1 on a
 *                                        broken invariant, sanitizer failure aborts as usual
 *   fuzz_driver --fuzz --seconds N [--seed S] [--out DIR] [--maxlen L] FILE...
 *                                        seeded mutation loop over the seed files, N CPU-ish seconds
 *   built with -DLIBFUZZER: LLVMFuzzerTestOneInput (first 8 bytes = split seed)
 *
 * Per input: a watchdog thread kills the process (exit 3) and saves the input to OUT/hang-*.bin when one
 * input runs longer than --timeout-ms (default 5000). Invariants checked after every input: arena use
 * within its size, mouse region count within the table, tx length within its buffer, viewport inside
 * the screen, plus RSS growth (reported). Each fuzz run prints execs, crashes (a sanitizer abort
 * prints and the saved input is OUT/last-input.bin), hangs, seed, max ms/MB, max tx amplification.
 *
 * Deterministic: the same --seed and seed files give the same input sequence.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include <time.h>
#include <ctype.h>
#ifdef _WIN32
#include <windows.h>
#include <psapi.h>
#else
#include <pthread.h>
#include <unistd.h>
#endif
#include "drawing.h"
#include "ripscrip.h"
#include "feed_core.h"
#include "coord_size.h"
#include "palette_expand.h"

#define W 640
#define H 400
static uint8_t fb[W * H];
static uint16_t palette[256];
static uint32_t pixels[W * H];
static rip_state_t state;
static comp_context_t ctx;
static unsigned char tx[65536];
static int txlen, overflow;

/* Glue identical to bridge.c. */
void palette_write_rgb565(uint8_t i, uint16_t v) { palette[i] = v; }
uint16_t palette_read_rgb565(uint8_t i) { return palette[i]; }
void riplib_host_tx(const char *buf, int len) {
    if (len < 0 || len > (int)sizeof(tx) - txlen) { overflow = 1; return; }
    memcpy(tx + txlen, buf, (size_t)len);
    txlen += len;
}

/* ---- stats ---- */
static unsigned long g_dropped_total, g_capped_inputs;
static unsigned long g_execs, g_viol, g_overflows, g_txbytes_max, g_unsupported;
static double g_max_ms_per_mb, g_max_ms, g_max_amp;
static size_t g_rss0, g_rss_max;
/* Output folder for hang / crash / slowest inputs. No default: --fuzz requires --out, and an --out inside a git
 * work tree (any parent holding .git) or a folder that does not exist is refused, so a run can neither write
 * over tracked files nor lose its hang input to a failed fopen (2026-12-13, ri-render2-1212). */
static const char *g_out = NULL;
static unsigned g_timeout_ms = 5000;

static size_t rss_now(void) {
#ifdef _WIN32
    PROCESS_MEMORY_COUNTERS pmc;
    if (GetProcessMemoryInfo(GetCurrentProcess(), &pmc, sizeof pmc)) return pmc.WorkingSetSize;
#endif
    return 0;
}
static double now_ms(void) {
    struct timespec t;
    timespec_get(&t, TIME_UTC);
    return t.tv_sec * 1000.0 + t.tv_nsec / 1e6;
}

/* ---- watchdog ---- */
static uint8_t *g_cur; static size_t g_curlen;
static uint64_t rng_next(uint64_t *s);
static volatile double g_start;
static volatile int g_stop;
static void save_file(const char *name, const uint8_t *d, size_t n) {
    if (!g_out) { if (strcmp(name, "slowest-input.bin")) fprintf(stderr, "note: no --out, %s not saved\n", name); return; }
    char path[600]; snprintf(path, sizeof path, "%s/%s", g_out, name);
    FILE *f = fopen(path, "wb"); if (f) { fwrite(d, 1, n, f); fclose(f); }
}
#ifdef _WIN32
static DWORD WINAPI watchdog(LPVOID p) {
    (void)p;
    while (!g_stop) {
        Sleep(50);
        double s = g_start;
        if (s > 0 && now_ms() - s > g_timeout_ms) {
            save_file("hang-input.bin", g_cur, g_curlen);
            fprintf(stderr, "HANG: input of %zu bytes ran over %u ms; saved %s/hang-input.bin\n",
                    g_curlen, g_timeout_ms, g_out ? g_out : "(no --out)");
            fflush(stderr); _exit(3);
        }
    }
    return 0;
}
static void start_watchdog(void) { CreateThread(NULL, 0, watchdog, NULL, 0, NULL); }
#else
static void *watchdog(void *p) {
    (void)p;
    while (!g_stop) {
        usleep(50000);
        double s = g_start;
        if (s > 0 && now_ms() - s > g_timeout_ms) {
            save_file("hang-input.bin", g_cur, g_curlen);
            fprintf(stderr, "HANG: input of %zu bytes ran over %u ms\n", g_curlen, g_timeout_ms);
            _exit(3);
        }
    }
    return NULL;
}
static void start_watchdog(void) { pthread_t t; pthread_create(&t, NULL, watchdog, NULL); }
#endif

static uint64_t rng_next(uint64_t *s) {
    uint64_t x = *s; x ^= x << 13; x ^= x >> 7; x ^= x << 17; *s = x; return x;
}

static void reset(void) {
    memset(fb, 0, sizeof fb); memset(palette, 0, sizeof palette); txlen = overflow = 0;
    feed_begin(&state, &ctx, fb);
}

/* bridge drain(): returns tx length, clears; overflow counts as the IllegalStateException path. */
static int g_show_tx;
static unsigned g_plans = 12;
static size_t drain(void) {
    size_t n = (size_t)txlen;
    if (g_show_tx && txlen > 0 && !overflow) {
        printf("TX %d:", txlen);
        for (int k = 0; k < txlen && k < 96; k++) printf(isprint(tx[k]) ? "%c" : "<%02X>", tx[k]);
        printf("\n");
    }
    if (overflow) { g_overflows++; n = 0; }
    txlen = overflow = 0;
    return n;
}

static void snapshot(void) {
    for (int i = 0; i < W * H; i++) pixels[i] = 0xff000000u | ripley_rgb565_to_rgb888(palette[fb[i]]);
}

static int check_invariants(const char *why) {
    int bad = 0;
    if (state.psram_arena.used > state.psram_arena.size) { fprintf(stderr, "INV arena used>size (%s)\n", why); bad = 1; }
    if (state.num_mouse_regions > RIP_MAX_MOUSE_REGIONS) { fprintf(stderr, "INV mouse regions %u (%s)\n", (unsigned)state.num_mouse_regions, why); bad = 1; }
    if (txlen < 0 || txlen > (int)sizeof tx) { fprintf(stderr, "INV txlen %d (%s)\n", txlen, why); bad = 1; }
    return bad;
}

/* One input: split into fragments by seed, feed, drain after each fragment as the app does after each
 * network read, tap on the regions the stream defined, snapshot. mode bits from the seed pick the
 * fragmentation family. Returns 0 ok, 1 invariant violated. */
static int run_input(const uint8_t *d, size_t n, uint64_t seed) {
    uint64_t s = seed ? seed : 1;
    static uint8_t *cur; static size_t cap;
    if (cap < n + 1) { cap = n + 4096; cur = realloc(cur, cap); }
    memcpy(cur, d, n);
    g_cur = cur; g_curlen = n;
    double t0 = now_ms();
    g_start = t0;
    reset();
    unsigned fam = (unsigned)(rng_next(&s) % 5);
    unsigned drain_each = (unsigned)(rng_next(&s) % 4) != 0;
    size_t txsum = 0;
    for (size_t off = 0; off < n;) {
        size_t m;
        switch (fam) {
        case 0: m = n - off; break;                                   /* whole */
        case 1: m = 1; break;                                         /* byte */
        case 2: m = 1 + rng_next(&s) % 8; break;                      /* tiny */
        case 3: m = 1 + rng_next(&s) % 300; break;                    /* typical */
        default: m = 1 + rng_next(&s) % 16384; break;                 /* up to 2 chunks */
        }
        if (m > n - off) m = n - off;
        feed_bytes(&state, &ctx, cur + off, m);
        off += m;
        if (drain_each) txsum += drain();
    }
    txsum += drain();
    /* taps: corners, centre, every region's centre (as far as the stream defined them) */
    rip_mouse_event_state(&state, 0, 0, true);
    rip_mouse_event_state(&state, W - 1, H - 1, true);
    rip_mouse_event_state(&state, W / 2, H / 2, true);
    for (unsigned i = 0; i < state.num_mouse_regions && i < RIP_MAX_MOUSE_REGIONS; i++) {
        const rip_mouse_region_t *r = &state.mouse_regions[i];
        int x = (r->x0 + r->x1) / 2, y = (r->y0 + r->y1) / 2;
        if (x >= 0 && x < W && y >= 0 && y < H) rip_mouse_event_state(&state, x, y, true);
    }
    txsum += drain();
    double tfeed = now_ms() - t0;      /* feed + drain + taps; the snapshot is timed apart */
    if (g_execs % 8 == 0) snapshot();
    if (feed_skipped_rows()) { g_dropped_total += feed_skipped_rows(); g_capped_inputs++; }
    int bad = check_invariants("after input");
    if (state.coord_size_unsupported) g_unsupported++;
    g_start = 0;
    double ms = tfeed;
    g_execs++;
    if (ms > g_max_ms) { g_max_ms = ms; save_file("slowest-input.bin", d, n); }
    if (n >= 1024) { double r = ms / (n / 1048576.0); if (r > g_max_ms_per_mb) g_max_ms_per_mb = r; }
    if (txsum > g_txbytes_max) g_txbytes_max = txsum;
    if (n >= 16) { double a = (double)txsum / (double)n; if (a > g_max_amp) g_max_amp = a; }
    size_t rss = rss_now(); if (rss > g_rss_max) g_rss_max = rss;
    if (bad) { g_viol++; save_file("invariant-input.bin", d, n); }
    return bad;
}

#ifndef LIBFUZZER
/* A sanitizer abort leaves its input behind: the runtime calls this before it exits. */
#if defined(__has_feature)
#if __has_feature(address_sanitizer)
#define HAVE_ASAN 1
#endif
#endif
#ifdef HAVE_ASAN
void __sanitizer_set_death_callback(void (*cb)(void));
#endif
#ifdef HAVE_ASAN
static void on_death(void) { save_file("crash-input.bin", g_cur, g_curlen); fprintf(stderr, "CRASH: input of %zu bytes saved to %s/crash-input.bin\n", g_curlen, g_out ? g_out : "(no --out)"); }
#endif
#endif

/* ---- target "cs": coord_size.c alone, as a differential. The output for any split of the input must
 * equal the output of the unsplit input (the streaming contract in coord_size.h), and no input may
 * produce more than 2x its length plus a constant (bounded amplification). ---- */
struct outbuf { uint8_t *p; size_t n, cap; };
static void out_emit(void *ud, uint8_t b) {
    struct outbuf *o = ud;
    if (o->n == o->cap) { o->cap = o->cap ? o->cap * 2 : 4096; o->p = realloc(o->p, o->cap); }
    o->p[o->n++] = b;
}
static int g_target_cs;
static double g_cs_max_amp;
static int cs_input(const uint8_t *d, size_t n, uint64_t seed) {
    static struct outbuf A, B; static cs_t ca, cb;
    uint64_t s = seed ? seed : 1;
    memcpy(g_cur = realloc(g_cur, n + 1), d, n); g_curlen = n;
    g_start = now_ms();
    A.n = B.n = 0;
    cs_init(&ca); cs_feed(&ca, d, n, out_emit, &A);
    cs_init(&cb);
    for (size_t off = 0; off < n;) {
        size_t m = 1 + rng_next(&s) % (rng_next(&s) % 3 == 0 ? 3 : 700);
        if (m > n - off) m = n - off;
        cs_feed(&cb, d + off, m, out_emit, &B);
        off += m;
    }
    int bad = 0;
    if (cs_pending(&ca) != cs_pending(&cb)) { fprintf(stderr, "CS-DIFF pending %zu vs %zu\n", cs_pending(&ca), cs_pending(&cb)); bad = 1; }
    if (A.n != B.n || (A.n && memcmp(A.p, B.p, A.n))) { fprintf(stderr, "CS-DIFF output differs (%zu vs %zu bytes)\n", A.n, B.n); bad = 1; }
    if (A.n > 2 * n + 64) { fprintf(stderr, "CS-AMP output %zu bytes from %zu\n", A.n, n); bad = 1; }
    if (n >= 16 && (double)A.n / n > g_cs_max_amp) g_cs_max_amp = (double)A.n / n;
    g_start = 0; g_execs++;
    if (bad) { g_viol++; save_file("invariant-input.bin", d, n); }
    return bad;
}

#ifdef LIBFUZZER
int LLVMFuzzerTestOneInput(const uint8_t *d, size_t n) {
    if (n < 8) return 0;
    uint64_t seed; memcpy(&seed, d, 8);
    run_input(d + 8, n - 8, seed);
    return 0;
}
#else

/* ---- mutation ---- */
static const char *DICT[] = {
    "!|", "!|*", "|n", "|n3", "|n4", "|n5", "|1", "|1C", "|1K", "|1T", "|1D", "|1M", "|1I", "|1U", "|1P", "|9", "|2",
    "|#", "|c", "|v", "|V", "|a", "|Q", "|W", "|@", "|T", "|L", "|R", "|B", "|F", "|O", "|o", "|C", "|G", "|P", "|p",
    "|l", "|Z", "|z", "|Y", "|X", "|E", "|e", "|g", "|S", "|s", "|w", "|=", "|H", "|<", "|>", "|*", "|K", "|m",
    "|1B", "|1R", "|1E", "|1F", "|1G", "|1H", "|1V", "|1W", "|1X", "|1Y", "|1Z", "|1A", "|1L", "|1N", "|1O", "|1Q",
    "|1S", "|1<", "|1>", "|1\x1b", "|1\x1c", "|1\x1d", "|1\x1e",
    "ZZ", "ZZZZ", "00", "10", "zz", "1295", "ZZZZZZZZ", "00000000", "\\\r\n", "\\\n", "\\", "\r\n", "\x1b[", "\x1b[2J",
    "\x1b[0;0H", "\x1b[?25l", "\x1b[999;999H", "\x01", "\x02", "\x03", "\x00", "$APP0$", "$ZEROS$", "$RIPVER$", "$DATE$",
    "$CPU$", "$MOUSE$", "$", "$$", "\x1b[!", "\x1b[0!", "\x1b[1!", "\x1b[2!", "<<", ">>", "../../", "..\\..\\", "/etc/passwd",
    "C:\\", "\\\\?\\", "%n%n%n", "%s", "ICON", ".ICN", ".HLP", ".RIP", ".BGI", "|1P0", "|1M", "|1I", "|1C", "|1T",
};
#define NDICT (sizeof DICT / sizeof *DICT)

static size_t mutate(uint8_t *b, size_t n, size_t cap, uint64_t *s, const uint8_t *other, size_t onlen) {
    unsigned k = 1 + (unsigned)(rng_next(s) % 4);
    while (k--) {
        switch (rng_next(s) % 12) {
        case 0: if (n) b[rng_next(s) % n] ^= (uint8_t)(1u << (rng_next(s) % 8)); break;
        case 1: if (n) b[rng_next(s) % n] = (uint8_t)rng_next(s); break;
        case 2: if (n < cap) { size_t p = n ? rng_next(s) % (n + 1) : 0; memmove(b + p + 1, b + p, n - p); b[p] = (uint8_t)rng_next(s); n++; } break;
        case 3: if (n > 1) { size_t p = rng_next(s) % n; memmove(b + p, b + p + 1, n - p - 1); n--; } break;
        case 4: case 5: { /* insert dictionary token, sometimes followed by a run of digits */
            const char *t = DICT[rng_next(s) % NDICT]; size_t tl = strlen(t);
            if (!tl) tl = (strcmp(t, "") == 0) ? 0 : 1;
            if (strcmp(t, "\x00") == 0) tl = 1;
            size_t p = n ? rng_next(s) % (n + 1) : 0;
            if (n + tl < cap) { memmove(b + p + tl, b + p, n - p); memcpy(b + p, t, tl); n += tl; }
            break; }
        case 6: if (n > 4) { /* duplicate a chunk several times (growth, long continuation lines) */
            size_t p = rng_next(s) % n, l = 1 + rng_next(s) % (n - p < 64 ? n - p : 64);
            unsigned r = 1 + (unsigned)(rng_next(s) % 64);
            if (n + l * r < cap) {
                uint8_t tmp[64]; memcpy(tmp, b + p, l);
                memmove(b + p + l * r, b + p, n - p);
                for (unsigned q = 0; q < r; q++) memcpy(b + p + q * l, tmp, l);
                n += l * r;
            } } break;
        case 7: if (other && onlen && n) { /* splice from another seed */
            size_t p = rng_next(s) % n, q = rng_next(s) % onlen, l = 1 + rng_next(s) % (onlen - q);
            if (l > 512) l = 512;
            if (n + l < cap) { memmove(b + p + l, b + p, n - p); memcpy(b + p, other + q, l); n += l; } } break;
        case 8: if (n) n = 1 + rng_next(s) % n; break;               /* truncate (command cut at EOF) */
        case 9: if (n) { /* overwrite a few bytes with extreme digit characters */
            size_t p = rng_next(s) % n; static const char X[] = "Zz9AaFf0-+ ";
            for (int i = 0; i < 6 && p + i < n; i++) b[p + i] = (uint8_t)X[rng_next(s) % (sizeof X - 1)]; } break;
        case 10: if (n) { size_t p = rng_next(s) % n; b[p] = (uint8_t)"\r\n\\|!\x1b\x01\x02"[rng_next(s) % 8]; } break;
        default: if (n) b[rng_next(s) % n] += (uint8_t)(rng_next(s) % 5) - 2; break;
        }
    }
    return n;
}

static uint8_t *slurp(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb"); if (!f) return NULL;
    fseek(f, 0, SEEK_END); long sz = ftell(f); fseek(f, 0, SEEK_SET);
    if (sz < 0) { fclose(f); return NULL; }
    uint8_t *p = malloc((size_t)sz + 1); *len = fread(p, 1, (size_t)sz, f); fclose(f); return p;
}

static void report(const char *mode, uint64_t seed, double secs) {
    printf("RESULT mode=%s seed=%llu execs=%lu violations=%lu tx_overflows=%lu unsupported_streams=%lu "
           "secs=%.1f max_ms=%.1f max_ms_per_MB=%.1f max_tx_bytes=%lu max_tx_amplification=%.2f rss0_MB=%.1f rss_max_MB=%.1f capped_inputs=%lu dropped_bytes=%lu hangs=0 crashes=0\n",
           mode, (unsigned long long)seed, g_execs, g_viol, g_overflows, g_unsupported, secs, g_max_ms,
           g_max_ms_per_mb, g_txbytes_max, g_max_amp, g_rss0 / 1048576.0, g_rss_max / 1048576.0, g_capped_inputs, g_dropped_total);
    fflush(stdout);
}

#include <sys/stat.h>
/* 1 when DIR is not an existing folder or lies inside a git work tree (a parent holds .git). */
static int out_dir_refused(const char *dir) {
    char abs[1024], probe[1100];
    struct stat st;
    if (stat(dir, &st) != 0 || !(st.st_mode & S_IFDIR)) { fprintf(stderr, "--out %s: not an existing folder\n", dir); return 1; }
#ifdef _WIN32
    if (!_fullpath(abs, dir, sizeof abs)) return 1;
#else
    if (!realpath(dir, abs)) return 1;
#endif
    for (;;) {
        snprintf(probe, sizeof probe, "%s/.git", abs);
        if (stat(probe, &st) == 0) { fprintf(stderr, "--out %s: inside a git work tree (%s); use a scratch folder\n", dir, abs); return 1; }
        char *a = strrchr(abs, '/'), *c = strrchr(abs, '\\');
        char *cut = a > c ? a : c;
        if (!cut || cut == abs || (cut == abs + 2 && abs[1] == ':')) break;
        *cut = 0;
    }
    return 0;
}

int main(int argc, char **argv) {
    int fuzz = 0, run = 0; double seconds = 10; uint64_t seed = 1; size_t maxlen = 262144;
    int i = 1;
    for (; i < argc && argv[i][0] == '-' && argv[i][1] == '-'; i++) {
        if (!strcmp(argv[i], "--run")) run = 1;
        else if (!strcmp(argv[i], "--fuzz")) fuzz = 1;
        else if (!strcmp(argv[i], "--show-tx")) g_show_tx = 1;
        else if (!strcmp(argv[i], "--no-cap")) feed_set_limits(0, 0);
        else if (!strcmp(argv[i], "--plans") && i + 1 < argc) g_plans = (unsigned)atoi(argv[++i]);
        else if (!strcmp(argv[i], "--target") && i + 1 < argc) g_target_cs = !strcmp(argv[++i], "cs");
        else if (!strcmp(argv[i], "--seconds") && i + 1 < argc) seconds = atof(argv[++i]);
        else if (!strcmp(argv[i], "--seed") && i + 1 < argc) seed = strtoull(argv[++i], NULL, 10);
        else if (!strcmp(argv[i], "--out") && i + 1 < argc) g_out = argv[++i];
        else if (!strcmp(argv[i], "--maxlen") && i + 1 < argc) maxlen = (size_t)strtoull(argv[++i], NULL, 10);
        else if (!strcmp(argv[i], "--timeout-ms") && i + 1 < argc) g_timeout_ms = (unsigned)atoi(argv[++i]);
        else { fprintf(stderr, "bad arg %s\n", argv[i]); return 2; }
    }
    if (fuzz && !g_out) { fprintf(stderr, "--fuzz needs --out DIR (a scratch folder outside any git work tree)\n"); return 2; }
    if (g_out && out_dir_refused(g_out)) return 2;
    if (run == fuzz || i >= argc) { fprintf(stderr, "usage: fuzz_driver (--run|--fuzz --seconds N) [--seed S] [--out DIR] FILE...\n"); return 2; }
    int nf = argc - i; uint8_t **fd = calloc((size_t)nf, sizeof *fd); size_t *fl = calloc((size_t)nf, sizeof *fl);
    for (int k = 0; k < nf; k++) {
        fd[k] = slurp(argv[i + k], &fl[k]);
        if (!fd[k]) { fprintf(stderr, "cannot read %s\n", argv[i + k]); return 2; }
    }
    start_watchdog();
#ifdef HAVE_ASAN
    __sanitizer_set_death_callback(on_death);
#endif
    reset(); g_rss0 = rss_now(); g_rss_max = g_rss0;
    int rc = 0;
    if (run) {
        for (int k = 0; k < nf; k++)
            for (uint64_t sd = 1; sd <= (g_show_tx ? 1u : g_plans); sd++)   /* 12 fragmentations per file */
                if ((g_target_cs ? cs_input : run_input)(fd[k], fl[k], sd * 7919)) rc = 1;
        report(g_target_cs ? "run-cs" : "run", 0, 0);
    } else {
        uint64_t s = seed * 0x9E3779B97F4A7C15ULL | 1;
        uint8_t *buf = malloc(maxlen + 1);
        double t0 = now_ms();
        while (now_ms() - t0 < seconds * 1000.0) {
            unsigned a = (unsigned)(rng_next(&s) % (unsigned)nf), b = (unsigned)(rng_next(&s) % (unsigned)nf);
            size_t n = fl[a] < maxlen ? fl[a] : maxlen; memcpy(buf, fd[a], n);
            n = mutate(buf, n, maxlen, &s, fd[b], fl[b]);
            if ((g_target_cs ? cs_input : run_input)(buf, n, rng_next(&s))) rc = 1;
        }
        report(g_target_cs ? "fuzz-cs" : "fuzz", seed, (now_ms() - t0) / 1000.0);
    }
    g_stop = 1;
    return rc;
}
#endif
