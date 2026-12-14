/*
 * Test driver for the coordinate-size normaliser (app/src/main/cpp/coord_size.c). Host-only.
 *
 *   cs_run FILE [OUT]              normalise FILE whole; output to OUT (binary) or stdout
 *   cs_run FILE --every            every single split offset (two chunks) against the whole output
 *   cs_run FILE --bytewise         one byte per chunk against the whole output
 *   cs_run FILE --random K SEED    K random multi-split plans from a seeded generator
 *
 * Whole-mode counters go to stderr. Split modes print one line to stdout; the Python runner decides
 * PASS or FAIL from the numbers. Output to stdout in whole mode is text mode on Windows, so the
 * runner always passes OUT.
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "coord_size.h"

typedef struct {
    uint8_t *p;
    size_t n, cap;
} buf_t;

static void push(void *ud, uint8_t b) {
    buf_t *s = (buf_t *)ud;
    if (s->n == s->cap) {
        s->cap = s->cap ? s->cap * 2 : 4096;
        s->p = (uint8_t *)realloc(s->p, s->cap);
        if (!s->p) { fprintf(stderr, "out of memory\n"); exit(2); }
    }
    s->p[s->n++] = b;
}

static uint8_t *read_file(const char *path, size_t *n) {
    FILE *f = fopen(path, "rb");
    if (!f) { fprintf(stderr, "cannot open %s\n", path); exit(2); }
    size_t cap = 65536, len = 0;
    uint8_t *p = (uint8_t *)malloc(cap);
    size_t got;
    while ((got = fread(p + len, 1, cap - len, f)) > 0) {
        len += got;
        if (len == cap) { cap *= 2; p = (uint8_t *)realloc(p, cap); }
    }
    fclose(f);
    *n = len;
    return p;
}

/* Feed the input in chunks cut at the given sorted offsets, into a fresh normaliser. */
static void run_cut(const uint8_t *in, size_t n, const size_t *cuts, size_t nc, buf_t *out, cs_t *c) {
    size_t from = 0;
    cs_init(c);
    for (size_t k = 0; k <= nc; k++) {
        size_t to = (k < nc) ? cuts[k] : n;
        cs_feed(c, in + from, to - from, push, out);
        from = to;
    }
}

static uint64_t rng_state;
static uint64_t rng(void) {
    rng_state ^= rng_state << 13;
    rng_state ^= rng_state >> 7;
    rng_state ^= rng_state << 17;
    return rng_state;
}

static int cmp_size(const void *a, const void *b) {
    size_t x = *(const size_t *)a, y = *(const size_t *)b;
    return (x > y) - (x < y);
}

static int same(const buf_t *a, const buf_t *b) {
    return a->n == b->n && (a->n == 0 || memcmp(a->p, b->p, a->n) == 0);
}

int main(int argc, char **argv) {
    if (argc < 2) { fprintf(stderr, "usage: cs_run FILE [OUT|--every|--bytewise|--random K SEED]\n"); return 2; }
    size_t n = 0;
    uint8_t *in = read_file(argv[1], &n);
    cs_t *c = (cs_t *)malloc(sizeof(cs_t));
    buf_t whole = {0}, part = {0};
    run_cut(in, n, NULL, 0, &whole, c);

    if (argc == 2 || (argc >= 3 && argv[2][0] != '-')) {
        if (argc >= 3) {
            FILE *of = fopen(argv[2], "wb");
            if (!of) { fprintf(stderr, "cannot write output\n"); return 2; }
            fwrite(whole.p, 1, whole.n, of);
            fclose(of);
        } else {
            fwrite(whole.p, 1, whole.n, stdout);
        }
        fprintf(stderr,
                "COUNTS size_cmds=%lu rewritten=%lu drop_malformed=%lu drop_range=%lu drop_unknown=%lu "
                "drop_layout=%lu drop_base64=%lu drop_overflow=%lu pending=%zu\n",
                c->n_size_cmds, c->n_rewritten, c->n_drop_malformed, c->n_drop_range, c->n_drop_unknown,
                c->n_drop_layout, c->n_drop_base64, c->n_drop_overflow, cs_pending(c));
        return 0;
    }

    const char *mode = argv[2];
    size_t splits = 0, mism = 0;
    if (strcmp(mode, "--every") == 0) {
        for (size_t i = 0; i <= n; i++) {
            size_t cut[1] = { i };
            part.n = 0;
            run_cut(in, n, cut, 1, &part, c);
            splits++;
            if (!same(&part, &whole)) mism++;
        }
        printf("EVERY splits=%zu mismatches=%zu whole=%zu\n", splits, mism, whole.n);
    } else if (strcmp(mode, "--bytewise") == 0) {
        part.n = 0;
        cs_init(c);
        for (size_t i = 0; i < n; i++) cs_feed(c, in + i, 1, push, &part);
        splits = 1;
        mism = same(&part, &whole) ? 0 : 1;
        printf("BYTEWISE chunks=%zu mismatches=%zu\n", n, mism);
    } else if (strcmp(mode, "--random") == 0 && argc >= 5) {
        size_t K = (size_t)strtoul(argv[3], NULL, 10);
        rng_state = (uint64_t)strtoull(argv[4], NULL, 10) * 2654435761u + 1;
        for (size_t t = 0; t < K; t++) {
            size_t nc = (size_t)(rng() % 8) + 1;
            size_t cuts[8];
            for (size_t q = 0; q < nc; q++) cuts[q] = n ? (size_t)(rng() % (n + 1)) : 0;
            qsort(cuts, nc, sizeof(size_t), cmp_size);
            part.n = 0;
            run_cut(in, n, cuts, nc, &part, c);
            splits++;
            if (!same(&part, &whole)) mism++;
        }
        printf("RANDOM plans=%zu mismatches=%zu seed=%s\n", splits, mism, argv[4]);
    } else {
        fprintf(stderr, "unknown mode\n");
        return 2;
    }
    free(in);
    free(whole.p);
    free(part.p);
    free(c);
    return 0;
}
