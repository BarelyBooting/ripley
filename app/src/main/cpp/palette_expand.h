/* palette_expand.h -- RGB565 to 8-bit-per-channel expansion for snapshots (2026-12-06).
 *
 * RIPlib stores its palette as RGB565 (palette_write_rgb565). The 64-entry master palette is
 * R = 85*b5 + 170*b2, G = 85*b4 + 170*b1, B = 85*b3 + 170*b0 (RIPterm 1.54, measured, 64 of 64;
 * docs/RIPTERM-REFERENCE-2026-12-06.md item 6). RIPlib's ega64_to_rgb565 converts 0x55 and 0xAA by
 * shifting (0x55 >> 3 = 10, 0xAA >> 3 = 21), and the old snapshot expanded v * 255 / 31, giving
 * 82 and 172 (R and B) instead of 85 and 170: 48 of the 64 master entries were off by 2 or 3.
 * Green was already exact (6 bits: 21 * 255 / 63 = 85, 42 * 255 / 63 = 170).
 *
 * The fix is at expansion, not in the stored value: the framebuffer palette stays RGB565, so the
 * golden hash (framebuffer plus palette words) does not move. The 5-bit levels 10 and 21 expand to
 * 85 and 170; every other level keeps v * 255 / 31. Both exceptions lie inside the 8-bit values
 * that quantise to that level (80..87 and 168..175), so expand(x >> 3) >> 3 == x >> 3 still holds
 * for every 8-bit x, and no other palette value moves by more than the 565 quantisation already did.
 * Define RIPLEY_PALETTE_LEGACY to get the old expansion (used to show the check can fail).
 */
#ifndef RIPLEY_PALETTE_EXPAND_H
#define RIPLEY_PALETTE_EXPAND_H
#include <stdint.h>

static inline unsigned ripley_expand5(unsigned v) {
#ifndef RIPLEY_PALETTE_LEGACY
    if (v == 10) return 85;
    if (v == 21) return 170;
#endif
    return v * 255 / 31;
}

static inline unsigned ripley_expand6(unsigned v) {
    return v * 255 / 63;
}

/* Returns 0x00RRGGBB. */
static inline uint32_t ripley_rgb565_to_rgb888(uint16_t p) {
    unsigned r = (p >> 11) & 31, g = (p >> 5) & 63, b = p & 31;
    return (ripley_expand5(r) << 16) | (ripley_expand6(g) << 8) | ripley_expand5(b);
}
#endif
