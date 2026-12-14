/* ripley_standin_icons.h -- RIPley stand-in icon tables. Hand-written. EMPTY BY DESIGN.
 *
 * RIPlib's built-in icon tables (95 BMP icons, 3 ICN icons) are not compiled into RIPley
 * (docs/PATCH-LAYER.md, D-012/D-018). No independently licensed icon set in the RIPscrip .ICN
 * layout has been verified for this build, so the built-in tables hold no entries. Icons a BBS
 * delivers at run time still load through RIPlib's runtime cache.
 */
#pragma once
#include <stdint.h>

typedef struct {
    const char    *filename;  /* uppercase, no extension */
    const uint8_t *pixels;    /* 8bpp top-down, palette indices */
    uint16_t       width;
    uint16_t       height;
} rip_icon_entry_t;

#define RIP_ICON_COUNT 0
#define RIP_ICN_COUNT  0

/* ISO C has no zero-length arrays; one inert entry keeps the declarations valid. Every loop that
 * reads these tables runs RIP_*_COUNT (0) times, so the entry is never read. */
static const rip_icon_entry_t rip_icon_table[1] = { { "", NULL, 0, 0 } };
static const rip_icon_entry_t rip_icn_table[1]  = { { "", NULL, 0, 0 } };
