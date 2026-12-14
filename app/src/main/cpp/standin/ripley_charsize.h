/* ripley_charsize.h -- BGI charsize table for RIPley's patched RIPlib (2026-12-06).
 *
 * RIP_FONT_STYLE size 01-0A is passed to BGI settextstyle() as the charsize, which is NOT a linear
 * multiplier. The factor is mult/div, indexed by the RIP size (index 0 is unused and held at 1/1).
 * Source: RIPscrip 1.54 technical reference, techspecs/3.1-bgi-stroked-fonts.md, section "Scaling:
 * RIP size vs. actual magnification" (factors 3/5, 2/3, 3/4, 1, 4/3, 5/3, 2, 5/2, 3, 4 for sizes
 * 1 to 10; size 4 is 1:1). Numeric factors only, per D-027. Measured against RIPterm 1.54
 * (docs/RIPTERM-REFERENCE-2026-12-06.md items 1 and 2): size-1 and size-4 advances and ink height
 * ratio 1.67 to 1.69.
 *
 * Integer scaling truncates toward zero, per value (a coordinate or one glyph advance). That matches
 * the measured advances of 'I' (for example Sans 6 at size 4 gives 3 at size 1, not 3.6) and the
 * measured ink heights (a 21-unit stroke is 13 px at size 1 and 22 px at size 4). The techspec
 * describes text width as sum-then-scale; the RIPterm measurement of a constant glyph pitch does not
 * show that (docs/FONT-METRICS.md, section 11).
 */
#ifndef RIPLEY_CHARSIZE_H
#define RIPLEY_CHARSIZE_H

static inline int ripley_cs(int v, unsigned size) {
    static const unsigned char mul[11] = {1, 3, 2, 3, 1, 4, 5, 2, 5, 3, 4};
    static const unsigned char div[11] = {1, 5, 3, 4, 1, 3, 3, 1, 2, 1, 1};
    if (size > 10) size = 10;
    return v * (int)mul[size] / (int)div[size];
}

#endif
