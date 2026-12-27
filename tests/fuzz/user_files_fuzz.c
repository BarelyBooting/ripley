/*
 * Fuzzer for the user's own font and icon files (issue #6): parser, store and the drawing that follows.
 *
 *   user_files_fuzz SECONDS SEED [FILE.CHR|FILE.ICN ...]
 *
 * Build it with tests/sec/build_sec.sh (mode "san", CC=clang) against the patched RIPlib. Starting from a small font and
 * an icon made here, plus any files given, it damages bytes, sizes and lengths, hands each result over in an allocation
 * of exactly its own size (so ASan sees a read one byte past the end), and draws text and icons with whatever is
 * accepted. A sanitizer report ends the process. The summary counts accepted and refused files: a run that refused or
 * accepted everything tested half of the code and counts as a failure.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "drawing.h"
#include "ripscrip.h"
#include "feed_core.h"
#include "ripley_user_files.h"

static uint8_t fb[640 * 400];
static uint16_t palette[256];
static rip_state_t state;
static comp_context_t ctx;
void palette_write_rgb565(uint8_t i, uint16_t v) { palette[i] = v; }
uint16_t palette_read_rgb565(uint8_t i) { return palette[i]; }
void riplib_host_tx(const char *buf, int len) { (void)buf; (void)len; }

static uint64_t rng;
static uint32_t rnd(uint32_t n) { rng ^= rng << 13; rng ^= rng >> 7; rng ^= rng << 17; return (uint32_t)(rng >> 16) % n; }

typedef struct { uint8_t *d; int n; int font; } seed_t;
static seed_t seeds[256];
static int nseeds;

static void add_seed(const uint8_t *d, int n, int font) {
    if (nseeds == 256 || n < 1) return;
    seeds[nseeds].d = (uint8_t *)malloc((size_t)n);
    memcpy(seeds[nseeds].d, d, (size_t)n);
    seeds[nseeds].n = n;
    seeds[nseeds++].font = font;
}

static void make_seeds(void) {
    static uint8_t b[4096];
    const int n = 200, strokes = 16 + 3 * n;
    memset(b, 0, sizeof b);
    memcpy(b, "PK\x08\x08" "fuzz font\x1a", 14);
    b[14] = 128;                                 /* head */
    memcpy(b + 16, "TRIP", 4);
    const int body = strokes + n * 8;
    b[20] = (uint8_t)body; b[21] = (uint8_t)(body >> 8);
    uint8_t *q = b + 128;
    q[0] = '+'; q[1] = (uint8_t)n; q[4] = 32; q[5] = (uint8_t)strokes; q[6] = (uint8_t)(strokes >> 8); q[8] = 30; q[10] = 0xF9;
    for (int i = 0; i < n; i++) {
        q[16 + 2 * i] = (uint8_t)(8 * i); q[17 + 2 * i] = (uint8_t)((8 * i) >> 8);
        q[16 + 2 * n + i] = 20;
        uint8_t *g = q + strokes + 8 * i;
        g[0] = 0x80; g[1] = 0; g[2] = 0x80 | 20; g[3] = 0x80 | 30; g[4] = (uint8_t)(0x80 | (i & 127)); g[5] = 0x80 | 64;
    }
    add_seed(b, 128 + body, 1);
    memset(b, 0x5A, sizeof b);
    b[0] = 40; b[1] = 0; b[2] = 24; b[3] = 0;    /* 41 x 25 */
    add_seed(b, 4 + 6 * 4 * 25 + 2, 0);
    /* Two rows too tall for the screen and complete otherwise: only the size limit stands between it and the drawing. */
    static uint8_t tall[4 + 320 * 352];
    memset(tall, 0x33, sizeof tall);
    tall[0] = 0x7F; tall[1] = 2; tall[2] = 0x5F; tall[3] = 1;
    add_seed(tall, (int)sizeof tall, 0);
}

int main(int argc, char **argv) {
    static const char *font_names[] = {"TRIP.CHR", "LITT.CHR", "SANS.CHR", "GOTH.CHR", "SCRI.CHR", "SIMP.CHR", "TSCR.CHR", "LCOM.CHR", "EURO.CHR", "BOLD.CHR"};
    static const char *icon_names[] = {"OWN.ICN", "OWN.HIC", "OWN.MSK", "A.ICN", "B.ICN"};
    if (argc < 3) { fprintf(stderr, "usage: user_files_fuzz SECONDS SEED [FILE...]\n"); return 2; }
    const double seconds = atof(argv[1]);
    rng = strtoull(argv[2], NULL, 10) * 0x9E3779B97F4A7C15ull + 1;
    make_seeds();
    for (int i = 3; i < argc; i++) {
        static uint8_t buf[RIPLEY_UF_MAX_FILE + 1];
        FILE *f = fopen(argv[i], "rb");
        if (!f) continue;
        const int n = (int)fread(buf, 1, sizeof buf, f);
        fclose(f);
        add_seed(buf, n, strstr(argv[i], ".CHR") != NULL || strstr(argv[i], ".chr") != NULL);
    }
    unsigned long tried[2] = {0, 0}, good[2] = {0, 0};
    const time_t t0 = time(NULL);
    for (unsigned long k = 0; (k & 63) || difftime(time(NULL), t0) < seconds; k++) {
        if (rnd(200) == 0) ripley_user_files_clear();
        const seed_t *s = &seeds[rnd((uint32_t)nseeds)];
        int n = s->n;
        if (rnd(4) == 0) n = (int)rnd((uint32_t)s->n + 1);
        else if (rnd(8) == 0) n = s->n + (int)rnd(5);
        uint8_t *d = (uint8_t *)malloc((size_t)(n ? n : 1));
        for (int i = 0; i < n; i++) d[i] = i < s->n ? s->d[i] : (uint8_t)rnd(256);
        for (int hits = (int)rnd(6); hits > 0 && n > 0; hits--) {
            /* The headers and tables are a small part of a real file, so aim there most of the time. */
            const int near = s->font ? (rnd(2) ? 24 : 160) : 4;
            const int at = (int)rnd((uint32_t)(rnd(4) && near < n ? near : n)), at2 = s->font && rnd(3) == 0 && 144 + 640 < n ? 128 + (int)rnd(640) : at;
            static const uint8_t odd[] = {0, 1, 0x7F, 0x80, 0xFF, 0x1A, '+'};
            d[at2] = rnd(2) ? odd[rnd(sizeof odd)] : (uint8_t)rnd(256);
        }
        const char *name = s->font ? font_names[rnd(10)] : icon_names[rnd(5)];
        const int r = ripley_user_file_add(name, d, n);
        free(d);
        tried[s->font]++;
        if (r != RIPLEY_UF_OK) continue;
        good[s->font]++;
        feed_begin(&state, &ctx, fb);
        char text[2048];
        int t = 0;
        #define PUT(...) t += snprintf(text + t, sizeof text - (size_t)t, __VA_ARGS__)
        PUT("!|*|c0F");
        for (int i = 1; i <= 10; i++) {
            PUT("|Y0%c0%c0%c00|@%c%c%c%cAz9 ~", i < 10 ? '0' + i : 'A', '0' + (int)rnd(4), "123456789A"[rnd(10)],
                "0AH"[rnd(3)], "0Z"[rnd(2)], "059"[rnd(3)], "0Z"[rnd(2)]);
            for (int c = 0; c < 12; c++) {
                const int ch = 33 + (int)rnd(222);
                if (ch != '|' && ch != '\\' && ch != '$') text[t++] = (char)ch;
            }
        }
        for (int i = 0; i < 5; i++) PUT("|1I%c%c%c%c0%c%c00%s", "0HZ"[rnd(3)], "0Z"[rnd(2)], "09Z"[rnd(3)], (char)('0' + rnd(10)), (char)('0' + rnd(5)), (char)('0' + rnd(2)), icon_names[i]);
        PUT("|1P0000%c00|1U0A0A5050000%cOWN<>Label<>x|#|#|#\r\n", (char)('0' + rnd(5)), '0');
        feed_bytes(&state, &ctx, (const uint8_t *)text, (size_t)t);
    }
    printf("fonts %lu tried %lu accepted; icons %lu tried %lu accepted; seeds %d\n", tried[1], good[1], tried[0], good[0], nseeds);
    ripley_user_files_clear();
    for (int f = 0; f < 2; f++)
        if (good[f] == 0 || good[f] == tried[f]) { printf("FAIL one kind was all accepted or all refused\n"); return 1; }
    printf("PASS no sanitizer report\n");
    return 0;
}
