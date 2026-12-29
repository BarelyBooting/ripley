/* ripley_bezier.h -- the points of a |Z curve, with the rounding of RIPterm 1.54 (patch item 8).
 *
 * Included by RIPlib's src/ripscrip.c (patches/riplib-provenance.cmake). All of it is original RIPley code.
 *
 * RIPterm works in floating point and cuts the result off to a whole pixel, so a curve that runs straight along x 394
 * lands on 393 wherever the sum comes out a hair short. Outlines in real art touch such curves, and one pixel is enough
 * for a fill to leak. The order of the arithmetic was found by drawing 216 random curves of our own in RIPterm 1.54 and
 * comparing orders of evaluation: this one gives every pixel of all 216; the rule used before had 3240 wrong
 * (2026-12-28).
 *
 *   t starts at 1/n and grows by 1/n while it is below 1; then a last segment goes to the end point itself.
 *   u = 1 - t, t * t, u * u, 3 * t, 3 * t * t and the four weights are stored as doubles; everything in between is held
 *   in an x87 register with a 64-bit mantissa. The weight of the start point is u * u * u without the stored square.
 *
 * No such register exists on ARM, so the products and sums are done on integers here: every device draws the same.
 */
#ifndef RIPLEY_BEZIER_H
#define RIPLEY_BEZIER_H

#include <stdint.h>
#include <string.h>

typedef struct { uint64_t m; int e; } ripley_x87_t;   /* m * 2^e, not negative; bit 63 of m is set, or m is 0 */

/* `m` plus the part `lo` / 2^64 that fell off below it, rounded to nearest, ties to even. */
static ripley_x87_t ripley_x87_round(uint64_t m, uint64_t lo, int e) {
    ripley_x87_t r = {m, e};
    if (lo > (1ull << 63) || (lo == (1ull << 63) && (m & 1)))
        if (++r.m == 0) { r.m = 1ull << 63; r.e++; }
    return r;
}

/* From a double: 0, or a normal one above 0. */
static ripley_x87_t ripley_x87_of(double v) {
    uint64_t b;
    ripley_x87_t r = {0, 0};
    memcpy(&b, &v, sizeof b);
    if (b >> 52) { r.m = (b << 11) | (1ull << 63); r.e = (int)(b >> 52 & 0x7FF) - 1086; }
    return r;
}

/* What is left after a store to a double: 53 bits. */
static ripley_x87_t ripley_x87_store(ripley_x87_t a) {
    ripley_x87_t r = ripley_x87_round(a.m >> 11, a.m << 53, a.e);
    if (r.m >> 53) { r.m >>= 1; r.e++; }              /* rounded up to the next power of two */
    r.m <<= 11;
    return r;
}

static ripley_x87_t ripley_x87_mul(ripley_x87_t a, ripley_x87_t b) {
    const uint64_t al = (uint32_t)a.m, ah = a.m >> 32, bl = (uint32_t)b.m, bh = b.m >> 32;
    const uint64_t ll = al * bl, lh = al * bh, hl = ah * bl;
    const uint64_t mid = (ll >> 32) + (uint32_t)lh + (uint32_t)hl;
    uint64_t hi = ah * bh + (lh >> 32) + (hl >> 32) + (mid >> 32), lo = mid << 32 | (uint32_t)ll;
    int e = a.e + b.e + 64;
    if (!a.m || !b.m) { const ripley_x87_t zero = {0, 0}; return zero; }
    if (!(hi >> 63)) { hi = hi << 1 | lo >> 63; lo <<= 1; e--; }
    return ripley_x87_round(hi, lo, e);
}

static ripley_x87_t ripley_x87_add(ripley_x87_t a, ripley_x87_t b) {
    if (!a.m) return b;
    if (!b.m) return a;
    if (a.e < b.e) { const ripley_x87_t t = a; a = b; b = t; }
    const int d = a.e - b.e;
    const uint64_t part = d > 63 ? 0 : b.m >> d;
    uint64_t hi = a.m + part, lo = d == 0 ? 0 : d > 64 ? 1 : d == 64 ? b.m : b.m << (64 - d);
    int e = a.e;
    if (hi < part) { lo = lo >> 1 | (lo & 1) | hi << 63; hi = hi >> 1 | 1ull << 63; e++; }
    return ripley_x87_round(hi, lo, e);
}

/* One coordinate at 0 < t < 1; c holds that coordinate of the four control points (0 to 1295). */
static int16_t ripley_bezier_at(double time, const int c[4]) {
    const ripley_x87_t t = ripley_x87_of(time), u = ripley_x87_of(1.0 - time), three = ripley_x87_of(3.0);
    const ripley_x87_t t2 = ripley_x87_store(ripley_x87_mul(t, t)), u2 = ripley_x87_store(ripley_x87_mul(u, u));
    const ripley_x87_t w[4] = {
        ripley_x87_store(ripley_x87_mul(ripley_x87_mul(u, u), u)),
        ripley_x87_store(ripley_x87_mul(ripley_x87_store(ripley_x87_mul(three, t)), u2)),
        ripley_x87_store(ripley_x87_mul(ripley_x87_store(ripley_x87_mul(three, t2)), u)),
        ripley_x87_store(ripley_x87_mul(t2, t)),
    };
    ripley_x87_t sum = {0, 0};
    for (int i = 0; i < 4; i++) sum = ripley_x87_add(sum, ripley_x87_mul(w[i], ripley_x87_of((double)c[i])));
    return (!sum.m || sum.e <= -64) ? 0 : (int16_t)(sum.m >> -sum.e);
}

#endif
