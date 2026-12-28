/*
 * Host harness for the RIPlib renderer, used by M3 golden and qualification tests.
 *
 * The glue below is the same as app/src/main/cpp/bridge.c, with the JNI layer removed: the same
 * 640x400 framebuffer, palette, output buffer, and feed loop (feed_bytes in feed_core.c, which is
 * shared with bridge.c). Build with tests/native-host/build_harness.sh.
 *
 * Modes:
 *   rip_harness <file.rip> ...
 *       Golden mode (unchanged format). One line per file:
 *       <file> <bytes> <fnv1a64-of-framebuffer+palette> <tx-bytes> <unsupported 0|1> <repeat-match 0|1> px=N
 *
 *   rip_harness --plans "<plan>;<plan>;..." <file.rip> ...
 *       Feeding-plan mode. For each file and each plan, one line:
 *       <file> <plan> <bytes> fbpal=<hex> tx=<n>:<hex> state=<hex> unsup=<0|1> px=<n> vp=<x0,y0,x1,y1> mouse=<n>
 *       Plans (the stream is always reset first):
 *         whole                 one feed_bytes call over the whole input
 *         byte                  one feed_bytes call per byte
 *         fixed:N               consecutive slices of N bytes
 *         rand:SEED             slices of pseudo-random length 1..16384 from a fixed xorshift seed
 *         split:a,b,...         cut at the given absolute offsets, ascending; a cut at or below the
 *                               current position is ignored (no byte is skipped: the rest is fed last)
 *         splitfile:PATH       cut at the offsets listed one per line in PATH (decimal)
 *         reset-after:OFF       feed [0,OFF), reset the state, then feed the whole input
 *
 *       With --probe "x,y/x,y/...", the line also reports the framebuffer index at each point
 *       (probe=x,y:index/... ; "oob" for a point outside the screen).
 *       With --rects it ends with the mouse fields, rect=x0,y0,x1,y1 in frame rows.
 *
 *   rip_harness --dump DIR <file.rip> ...
 *       After a whole-input feed, writes DIR/<basename>.fb (the raw framebuffer, one palette index
 *       per byte, 640x400 row-major) and DIR/<basename>.ppm (colours from the palette the stream
 *       set, RGB565 expanded to 8 bits per channel with palette_expand.h). Prints each path written.
 *
 *   --user FILE before the files adds a font or icon the user imported (repeatable).
 *
 * Exit status: 1 if any file is unreadable or a golden-mode repeat differs; 2 on bad arguments.
 * The harness cannot detect memory errors itself; build with sanitizers for that (see
 * docs/M3-QUALIFICATION.md).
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
#include "standin/ripley_user_files.h"

#define W 640
#define H 400

static uint8_t fb[W * H];
static uint16_t palette[256];
static rip_state_t state;
static comp_context_t ctx;
static unsigned char tx[65536];
static int txlen, overflow;
static const char *probe_spec;   /* --probe "x,y/x,y/...", or NULL */
static bool show_rects;          /* --rects */

/* Glue required by RIPlib, as in bridge.c. */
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

static uint64_t fnv1a(uint64_t h, const void *p, size_t n) {
    const uint8_t *b = p;
    for (size_t i = 0; i < n; i++) { h ^= b[i]; h *= 0x100000001b3ULL; }
    return h;
}

static size_t nonzero_pixels(void) {
    size_t n = 0;
    for (size_t i = 0; i < sizeof fb; i++) n += fb[i] != 0;
    return n;
}

static uint64_t hash_screen(void) {
    uint64_t h = 0xcbf29ce484222325ULL;
    h = fnv1a(h, fb, sizeof fb);
    h = fnv1a(h, palette, sizeof palette);
    return h;
}

static uint64_t hash_tx(void) {
    return fnv1a(0xcbf29ce484222325ULL, tx, (size_t)txlen);
}

/* Hash the RIPlib state the public header exposes: viewport, mouse regions, delay request,
 * unsupported-coordinate flag, and the current drawing style. Each field is hashed on its own, so
 * struct padding never enters the digest. Pointer-valued fields (PSRAM arena, upload buffer) are
 * not hashed. See docs/M3-QUALIFICATION.md for what is and is not covered. */
static uint64_t hash_state(void) {
    uint64_t h = 0xcbf29ce484222325ULL;
    h = fnv1a(h, &state.vp_x0, sizeof state.vp_x0);
    h = fnv1a(h, &state.vp_y0, sizeof state.vp_y0);
    h = fnv1a(h, &state.vp_x1, sizeof state.vp_x1);
    h = fnv1a(h, &state.vp_y1, sizeof state.vp_y1);
    h = fnv1a(h, &state.num_mouse_regions, sizeof state.num_mouse_regions);
    for (unsigned i = 0; i < state.num_mouse_regions && i < RIP_MAX_MOUSE_REGIONS; i++) {
        const rip_mouse_region_t *m = &state.mouse_regions[i];
        h = fnv1a(h, &m->x0, sizeof m->x0);
        h = fnv1a(h, &m->y0, sizeof m->y0);
        h = fnv1a(h, &m->x1, sizeof m->x1);
        h = fnv1a(h, &m->y1, sizeof m->y1);
        h = fnv1a(h, &m->flags, sizeof m->flags);
        h = fnv1a(h, &m->hotkey, sizeof m->hotkey);
        h = fnv1a(h, &m->event_code, sizeof m->event_code);
        h = fnv1a(h, &m->text_len, sizeof m->text_len);
        if (m->text_len <= sizeof m->text) h = fnv1a(h, m->text, m->text_len);
    }
    h = fnv1a(h, &state.delay_ticks, sizeof state.delay_ticks);
    h = fnv1a(h, &state.coord_size_unsupported, sizeof state.coord_size_unsupported);
    h = fnv1a(h, &state.draw_color, sizeof state.draw_color);
    h = fnv1a(h, &state.fill_color, sizeof state.fill_color);
    h = fnv1a(h, &state.fill_pattern, sizeof state.fill_pattern);
    h = fnv1a(h, &state.line_thick, sizeof state.line_thick);
    return h;
}

static uint8_t *read_all(const char *path, size_t *len) {
    FILE *f = fopen(path, "rb");
    if (!f) return NULL;
    fseek(f, 0, SEEK_END);
    long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (sz < 0) { fclose(f); return NULL; }
    uint8_t *buf = malloc((size_t)sz + 1);
    if (!buf) { fclose(f); return NULL; }
    size_t got = fread(buf, 1, (size_t)sz, f);
    fclose(f);
    *len = got;
    return buf;
}

static const char *basename_of(const char *path) {
    const char *slash = strrchr(path, '/');
    const char *back = strrchr(path, '\\');
    if (back && (!slash || back > slash)) slash = back;
    return slash ? slash + 1 : path;
}

/* Deterministic generator for rand:SEED. xorshift64 with a fixed non-zero start. */
static uint64_t rng_next(uint64_t *s) {
    uint64_t x = *s;
    x ^= x << 13; x ^= x >> 7; x ^= x << 17;
    *s = x;
    return x;
}

static void run_plan(const char *plan, const uint8_t *data, size_t len) {
    reset();
    if (strcmp(plan, "whole") == 0) {
        feed_bytes(&state, &ctx, data, len);
    } else if (strcmp(plan, "byte") == 0) {
        for (size_t i = 0; i < len; i++) feed_bytes(&state, &ctx, data + i, 1);
    } else if (strncmp(plan, "fixed:", 6) == 0) {
        size_t n = strtoul(plan + 6, NULL, 10);
        if (n == 0) { fprintf(stderr, "bad plan %s\n", plan); exit(2); }
        for (size_t off = 0; off < len; ) {
            size_t m = len - off < n ? len - off : n;
            feed_bytes(&state, &ctx, data + off, m);
            off += m;
        }
    } else if (strncmp(plan, "rand:", 5) == 0) {
        uint64_t s = strtoull(plan + 5, NULL, 10) ^ 0x9E3779B97F4A7C15ULL;
        if (s == 0) s = 1;
        for (size_t off = 0; off < len; ) {
            size_t m = 1 + (size_t)(rng_next(&s) % 16384);
            if (m > len - off) m = len - off;
            feed_bytes(&state, &ctx, data + off, m);
            off += m;
        }
    } else if (strncmp(plan, "split:", 6) == 0) {
        size_t pos = 0;
        const char *p = plan + 6;
        while (*p) {
            char *end;
            unsigned long cut = strtoul(p, &end, 10);
            if (end == p) { fprintf(stderr, "bad plan %s\n", plan); exit(2); }
            if (cut > len) cut = len;
            if (cut > pos) { feed_bytes(&state, &ctx, data + pos, cut - pos); pos = cut; }
            p = *end == ',' ? end + 1 : end;
        }
        if (pos < len) feed_bytes(&state, &ctx, data + pos, len - pos);
    } else if (strncmp(plan, "splitfile:", 10) == 0) {
        FILE *sf = fopen(plan + 10, "r");
        if (!sf) { fprintf(stderr, "cannot open split file %s\n", plan + 10); exit(2); }
        size_t pos = 0;
        unsigned long cut;
        while (fscanf(sf, "%lu", &cut) == 1) {
            if (cut > len) cut = len;
            if (cut > pos) { feed_bytes(&state, &ctx, data + pos, cut - pos); pos = cut; }
        }
        fclose(sf);
        if (pos < len) feed_bytes(&state, &ctx, data + pos, len - pos);
    } else if (strncmp(plan, "reset-after:", 12) == 0) {
        size_t cut = strtoul(plan + 12, NULL, 10);
        if (cut > len) cut = len;
        feed_bytes(&state, &ctx, data, cut);
        reset();
        feed_bytes(&state, &ctx, data, len);
    } else {
        fprintf(stderr, "unknown plan %s\n", plan);
        exit(2);
    }
}

static int dump_frame(const char *dir, const char *path) {
    size_t len = 0;
    uint8_t *data = read_all(path, &len);
    if (!data) return 0;
    run_plan("whole", data, len);
    free(data);
    char out[1024];
    snprintf(out, sizeof out, "%s/%s.fb", dir, basename_of(path));
    FILE *raw = fopen(out, "wb");
    if (!raw) return 0;
    fwrite(fb, 1, sizeof fb, raw);
    fclose(raw);
    printf("%s\n", out);
    snprintf(out, sizeof out, "%s/%s.ppm", dir, basename_of(path));
    FILE *f = fopen(out, "wb");
    if (!f) return 0;
    fprintf(f, "P6\n%d %d\n255\n", W, H);
    for (int i = 0; i < W * H; i++) {
        uint32_t c = ripley_rgb565_to_rgb888(palette[fb[i]]);
        uint8_t rgb[3] = {(uint8_t)(c >> 16), (uint8_t)(c >> 8), (uint8_t)c};
        fwrite(rgb, 1, 3, f);
    }
    fclose(f);
    printf("%s\n", out);
    return 1;
}

/* Print the framebuffer index at each probe point, e.g. probe=10,11:15/100,57:15. */
static void print_probes(void) {
    if (!probe_spec) return;
    printf(" probe=");
    const char *p = probe_spec;
    int first = 1;
    while (*p) {
        long x = 0, y = 0;
        int n = 0;
        if (sscanf(p, "%ld,%ld%n", &x, &y, &n) != 2) { fprintf(stderr, "bad probe %s\n", p); exit(2); }
        if (!first) printf("/");
        first = 0;
        if (x < 0 || x >= W || y < 0 || y >= H) printf("%ld,%ld:oob", x, y);
        else printf("%ld,%ld:%u", x, y, (unsigned)fb[y * W + x]);
        p += n;
        if (*p == '/') p++;
    }
}

int main(int argc, char **argv) {
    int failures = 0;
    int a = 1;
    const char *plans = NULL;
    const char *dump_dir = NULL;
    while (a < argc && argv[a][0] == '-' && argv[a][1] == '-') {
        if (strcmp(argv[a], "--plans") == 0 && a + 1 < argc) { plans = argv[a + 1]; a += 2; }
        else if (strcmp(argv[a], "--dump") == 0 && a + 1 < argc) { dump_dir = argv[a + 1]; a += 2; }
        else if (strcmp(argv[a], "--probe") == 0 && a + 1 < argc) { probe_spec = argv[a + 1]; a += 2; }
        else if (strcmp(argv[a], "--rects") == 0) { show_rects = true; a++; }
        else if (strcmp(argv[a], "--user") == 0 && a + 1 < argc) {
            size_t n = 0;
            uint8_t *d = read_all(argv[a + 1], &n);
            /* The user's own font or icon (issue #6), as bridge.c hands it over. Prints the result code. */
            printf("user %s %d\n", basename_of(argv[a + 1]), d ? ripley_user_file_add(basename_of(argv[a + 1]), d, (int)n) : -1);
            free(d);
            a += 2;
        }
        else { fprintf(stderr, "unknown option %s\n", argv[a]); return 2; }
    }

    if (dump_dir) {
        for (; a < argc; a++) {
            if (!dump_frame(dump_dir, argv[a])) { printf("%s COULD-NOT-RUN (dump)\n", argv[a]); failures++; }
        }
        return failures ? 1 : 0;
    }

    for (; a < argc; a++) {
        size_t len = 0;
        uint8_t *data = read_all(argv[a], &len);
        if (!data) {
            printf("%s COULD-NOT-RUN (unreadable)\n", argv[a]);
            failures++;
            continue;
        }
        if (plans) {
            /* Split the ';'-separated plan list by hand (strtok_r and strdup are not in C11). */
            const char *p = plans;
            while (*p) {
                char plan[512];
                size_t k = 0;
                while (*p && *p != ';') {
                    if (k + 1 >= sizeof plan) { fprintf(stderr, "plan too long\n"); exit(2); }
                    plan[k++] = *p++;
                }
                plan[k] = '\0';
                if (*p == ';') p++;
                if (k == 0) continue;
                run_plan(plan, data, len);
                printf("%s %s %zu fbpal=%016llx tx=%d:%016llx state=%016llx unsup=%d px=%zu vp=%d,%d,%d,%d mouse=%u",
                       basename_of(argv[a]), plan, len, (unsigned long long)hash_screen(), txlen,
                       (unsigned long long)hash_tx(), (unsigned long long)hash_state(),
                       state.coord_size_unsupported ? 1 : 0, nonzero_pixels(), state.vp_x0, state.vp_y0,
                       state.vp_x1, state.vp_y1, (unsigned)state.num_mouse_regions);
                print_probes();
                for (int r = 0; show_rects && r < state.num_mouse_regions; r++)
                    printf(" rect=%d,%d,%d,%d", state.mouse_regions[r].x0, state.mouse_regions[r].y0, state.mouse_regions[r].x1, state.mouse_regions[r].y1);
                printf("\n");
            }
            free(data);
            continue;
        }
        /* Golden mode: first run, then a clean-reset repeat that must match exactly. */
        reset();
        feed_bytes(&state, &ctx, data, len);
        uint64_t h1 = hash_screen();
        int tx1 = txlen;
        int unsupported = state.coord_size_unsupported ? 1 : 0;
        reset();
        feed_bytes(&state, &ctx, data, len);
        uint64_t h2 = hash_screen();
        int same = (h1 == h2 && tx1 == txlen) ? 1 : 0;
        printf("%s %zu %016llx %d %d %d px=%zu\n", argv[a], len, (unsigned long long)h1, tx1, unsupported, same,
               nonzero_pixels());
        if (!same) failures++;
        free(data);
    }
    return failures ? 1 : 0;
}
