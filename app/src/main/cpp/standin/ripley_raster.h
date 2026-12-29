/* ripley_raster.h -- RIPley's own line, ellipse, fill-pattern and flood-fill rasterising (patch items 16 to 18, 22).
 *
 * Included once, inside RIPlib's src/drawing.c (patches/riplib-provenance.cmake), so it can use that file's static
 * state. All of it is original RIPley code. The rules were worked out by comparing our renders with screens of
 * RIPterm 1.54 (640x350); nothing here is taken from another program's code or data files.
 *
 * Source rows: RIP coordinates have 350 rows and the frame has 400, so source row s owns the frame rows
 * (s * 8) / 7 to ((s + 1) * 8) / 7 - 1. RIPterm steps lines, fills and patterns in source rows, and small touch-up
 * fills in real RIP art only land where they should if we do the same.
 */
#ifndef RIPLEY_RASTER_H
#define RIPLEY_RASTER_H

/* Built-in fill patterns, indexed by RIP fill style minus one (style 1 is solid; style 12 is the user pattern).
 * Read off a RIPterm 1.54 screen: each style drawn as an 81x41 bar, and every pixel of the bar agrees with the 8x8
 * cell below at (x & 7, source row & 7), most significant bit first. */
static const uint8_t fill_patterns[11][8] = {
    {0xFF,0xFF,0xFF,0xFF,0xFF,0xFF,0xFF,0xFF}, /*  1 solid */
    {0xFF,0xFF,0x00,0x00,0xFF,0xFF,0x00,0x00}, /*  2 horizontal stripes, two rows each */
    {0x01,0x02,0x04,0x08,0x10,0x20,0x40,0x80}, /*  3 thin slash */
    {0xE0,0xC1,0x83,0x07,0x0E,0x1C,0x38,0x70}, /*  4 thick slash */
    {0xF0,0x78,0x3C,0x1E,0x0F,0x87,0xC3,0xE1}, /*  5 thick backslash */
    {0xA5,0xD2,0x69,0xB4,0x5A,0x2D,0x96,0x4B}, /*  6 light backslash */
    {0xFF,0x88,0x88,0x88,0xFF,0x88,0x88,0x88}, /*  7 grid */
    {0x81,0x42,0x24,0x18,0x18,0x24,0x42,0x81}, /*  8 crossed diagonals */
    {0xCC,0x33,0xCC,0x33,0xCC,0x33,0xCC,0x33}, /*  9 interleaved */
    {0x80,0x00,0x08,0x00,0x80,0x00,0x08,0x00}, /* 10 wide dots */
    {0x88,0x00,0x22,0x00,0x88,0x00,0x22,0x00}, /* 11 close dots */
};

/* Source row that owns frame row y. */
static inline int ripley_src_row(int y) {
    return (g_height == 400u && y >= 0) ? (7 * y + 6) / 8 : y;
}

/* A 1-pixel line between frame points whose rows came from scale_y(), stepped in source rows.
 *
 * RIPterm draws a line from its upper end to its lower end whatever order the stream gives, and an exact tie in the
 * error term moves the minor axis. Stepping from the first end instead put single pixels one place off on lines given
 * bottom-up, and a one-pixel hole is all a flood fill needs. Each frame pixel is written once, so XOR stays correct. */
static void ripley_line(int x0, int fy0, int x1, int fy1) {
    int y0 = (fy0 >= 0) ? (7 * fy0 + 7) / 8 : -((7 * -fy0) / 8);
    int y1 = (fy1 >= 0) ? (7 * fy1 + 7) / 8 : -((7 * -fy1) / 8);
    if (y1 < y0) {
        int t = x0; x0 = x1; x1 = t;
        t = y0; y0 = y1; y1 = t;
    }
    const int dx = abs(x1 - x0), dy = y1 - y0, stx = (x0 <= x1) ? 1 : -1;
    const bool xmajor = dx >= dy;
    const int major = xmajor ? dx : dy, minor = xmajor ? dy : dx;
    int err = 2 * minor - major, cx = x0, cy = y0, lo = 32767, hi = -32768;

    for (int i = 0; i <= major; i++) {
        if (((g_line_pattern >> (i & 15)) & 1) && cy >= 0 && cx >= g_clip_x0 && cx <= g_clip_x1) {
            int r0 = (cy * 8) / 7, r1 = ((cy + 1) * 8) / 7 - 1;
            if (r0 < g_clip_y0) r0 = g_clip_y0;
            if (r1 > g_clip_y1) r1 = g_clip_y1;
            for (int r = r0; r <= r1; r++) {
                uint8_t *p = &g_fb[r * g_pitch + cx];
                *p = apply_write_mode(*p, g_color);
                if (r < lo) lo = r;
                if (r > hi) hi = r;
            }
        }
        if (err >= 0) {
            if (xmajor) cy++; else cx += stx;
            err -= 2 * major;
        }
        err += 2 * minor;
        if (xmajor) cx += stx; else cy++;
    }
    if (lo <= hi) mark_dirty((int16_t)lo, (int16_t)hi);
}

/* Circles, ovals, arcs and pie slices, in source rows (patch item 22).
 *
 * RIPterm's outline is the midpoint ellipse, walked from the top: column by column while the slope is below 1, then row
 * by row. Two things make it differ from the textbook, and both show: the ratio of the squared radii is kept as a whole
 * number of hundredths, cut off, so a large oval bulges by a pixel in places; and the midpoint tests carry a constant of
 * one half where the exact value is a quarter. Read off 280 ovals and circles of our own (radii 1 to 198) drawn by
 * RIPterm 1.54, every one of which this walk matches pixel for pixel (2026-12-28). An outline that is a pixel off lets
 * the touch-up fills next to it leak. */
static int16_t pixel_angle(int16_t dx, int16_t dy);
static bool angle_in_range(int16_t angle, int16_t start, int16_t end);
static void sincos_deg(int16_t deg, int16_t *out_s, int16_t *out_c);

/* One source row of an ellipse, from column x0 to x1: every frame row it owns. */
static void ripley_ellipse_span(int x0, int x1, int ys) {
    if (ys < 0 || ys > 32767 / 8 || x1 < g_clip_x0 || x0 > g_clip_x1) return;
    if (x0 < g_clip_x0) x0 = g_clip_x0;
    if (x1 > g_clip_x1) x1 = g_clip_x1;
    for (int y = (ys * 8) / 7; y <= ((ys + 1) * 8) / 7 - 1; y++) fill_span((int16_t)x0, (int16_t)y, (int16_t)(x1 - x0 + 1));
}

static bool ripley_ellipse_has(int dx, int dy, int rx, int ry, int start, int end) {
    if (end - start >= 360) return true;
    /* The angle of the circle this ellipse is a squeezed copy of, which is also where the radii of a slice end. */
    const float deg = atan2f((float)-dy * (float)rx, (float)dx * (float)ry) * (180.0f / 3.14159265f);
    return angle_in_range((int16_t)((int)(deg + 360.5f) % 360), (int16_t)start, (int16_t)end);
}

static void ripley_ellipse_dot(int cx, int cy, int dx, int dy, int rx, int ry, int start, int end) {
    if (cy + dy < 0 || !ripley_ellipse_has(dx, dy, rx, ry, start, end)) return;
    for (int y = ((cy + dy) * 8) / 7; y <= ((cy + dy + 1) * 8) / 7 - 1; y++) put_pixel((int16_t)(cx + dx), (int16_t)y);
}

/* cx, cy, rx, ry in RIP coordinates (0 to 1295). `slice` adds the two radii of a pie; `fill` paints the area in the
 * current colour and pattern instead of drawing the outline. */
void ripley_ellipse(int cx, int cy, int rx, int ry, int start, int end, bool slice, bool fill) {
    if (!draw_ready() || rx < 0 || ry < 0 || rx > 1295 || ry > 1295 || abs(cx) > 1295 || abs(cy) > 1295) return;
    if (!ripley_work_charge(4 * (rx + ry) + 4)) return;
    if (slice && rx == 0 && ry == 0) { ripley_ellipse_dot(cx, cy, 0, 0, 1, 1, 0, 360); return; }
    if (rx == 0) rx = 1;                                    /* a flat oval is still a closed outline three rows high */
    if (ry == 0) ry = 1;
    /* Pie slices only: RIPterm 1.54 swaps the angles when the start is the larger one, so 180 to 0 is the upper half
     * and 270 to 90 the left one. A start of 360 is 0 first. Arcs are not swapped: they run on through 0. */
    if (slice && start > end) {
        start %= 360;
        if (start > end) { const int s = start; start = end; end = s; }
    }
    int16_t edge[1296];                                     /* fill: outermost outline column of each row */
    const int64_t a2 = (int64_t)rx * rx, b2 = (int64_t)ry * ry;
    const int64_t wx = a2 >= b2 ? 100 : 100 * b2 / a2, wy = a2 >= b2 ? 100 * a2 / b2 : 100;   /* wx x^2 + wy y^2 = k */
    const int64_t k = 100 * (a2 >= b2 ? a2 : b2);
    int64_t x = 0, y = ry, d = 2 * (wx + wy * (y * y - y) - k) + wy;   /* twice the test, so that the half is whole */
    for (bool rows = false; y >= 0;) {
        if (!rows && wx * x >= wy * y) {
            rows = true;
            d = 2 * (wx * (x * x + x) + wy * (y - 1) * (y - 1) - k) + wx;
        }
        edge[y] = (int16_t)x;                               /* x never shrinks: the last one of a row is the outermost */
        if (!fill)
            for (int q = 0; q < 4; q++) ripley_ellipse_dot(cx, cy, (int)((q & 1) ? -x : x), (int)((q & 2) ? -y : y), rx, ry, start, end);
        const bool right = !rows || d <= 0, up = rows || d >= 0;
        if (rows) {
            if (right) { x++; d += 4 * wx * x; }
            y--;
            d -= 2 * wy * (2 * y - 1);
        } else {
            if (up) { y--; d -= 4 * wy * y; }
            x++;
            d += 2 * wx * (2 * x + 1);
        }
    }
    if (fill) {
        const bool whole = end - start >= 360;
        for (int dy = -ry; dy <= ry; dy++) {
            const int ys = cy + dy, w = edge[abs(dy)];
            if (ys < 0 || (ys * 8) / 7 > g_clip_y1 || ((ys + 1) * 8) / 7 - 1 < g_clip_y0) continue;
            if (whole) { ripley_ellipse_span(cx - w, cx + w, ys); continue; }
            const int l = (cx - w < g_clip_x0) ? g_clip_x0 : cx - w, r = (cx + w > g_clip_x1) ? g_clip_x1 : cx + w;
            if (r < l) continue;
            if (!ripley_work_charge(r - l + 1)) break;
            for (int px = l, from = -1; px <= r + 1; px++) {
                const bool in = px <= r && ripley_ellipse_has(px - cx, dy, rx, ry, start, end);
                if (in && from < 0) from = px;
                if (!in && from >= 0) { ripley_ellipse_span(from, px - 1, ys); from = -1; }
            }
        }
    } else if (slice) {
        for (int i = 0; i < 2; i++) {
            int16_t s, c;
            sincos_deg((int16_t)(i ? end : start), &s, &c);
            /* Both offsets are rounded down, not towards 0 (30 sides of our own ovals, RIPterm 1.54, 2026-12-28). */
            const int ex = (rx * c - (c < 0 ? 1023 : 0)) / 1024, ey = (ry * s - (s < 0 ? 1023 : 0)) / 1024;
            draw_line((int16_t)cx, (int16_t)((cy * 8) / 7), (int16_t)(cx + ex), (int16_t)(((cy - ey) * 8) / 7));
        }
    }
    int lo = ((cy - ry) * 8) / 7 - 1, hi = ((cy + ry + 1) * 8) / 7;
    if (lo < g_clip_y0) lo = g_clip_y0;
    if (hi > g_clip_y1) hi = g_clip_y1;
    if (lo <= hi) mark_dirty((int16_t)lo, (int16_t)hi);
}

/* Moves the source rows ys0 to ys1 of columns x0 to x1 up by `by` rows and clears what opens at the bottom (patch item
 * 29). Row by row, because not every source row owns the same number of frame rows. */
void ripley_scroll(int x0, int ys0, int x1, int ys1, int by, uint8_t colour) {
    if (!draw_ready() || x0 < 0 || x1 >= (int)g_width || x1 < x0 || ys0 < 0 || ys1 > 349 || by < 1) return;
    if (!ripley_work_charge((x1 - x0 + 1) * (ys1 - ys0 + 1) / 4)) return;
    for (int ys = ys0; ys <= ys1; ys++)
        for (int r = (ys * 8) / 7; r < ((ys + 1) * 8) / 7 && r < (int)g_height; r++) {
            if (ys + by <= ys1) memmove(&g_fb[r * g_pitch + x0], &g_fb[((ys + by) * 8) / 7 * g_pitch + x0], (size_t)(x1 - x0 + 1));
            else memset(&g_fb[r * g_pitch + x0], colour, (size_t)(x1 - x0 + 1));
        }
    mark_dirty((int16_t)((ys0 * 8) / 7), (int16_t)(((ys1 + 1) * 8) / 7 - 1));
}

/* Flood fill over source rows. A cell is one column of one source row (with a frame height other than 400, one frame
 * row); it is border if any of its frame rows holds the border colour.
 *
 * The unit of work is a run: the widest stretch of cells around a point that holds no border. A run is painted whole,
 * across pixels that already have the fill colour, and then the runs that touch it above and below are queued.
 *
 * A touching run is entered only if at least one of the pixels where the two touch differs from what the pattern puts
 * there. That is how RIPterm knows its own work, and it has side effects that pictures depend on: a solid fill stops at
 * an earlier fill of the same colour, and a dotted fill on a black ground does not get through a one-pixel gap where
 * the pattern is black anyway. Measured on 550 small chambers of our own (2026-12-28). A run that is turned down stays
 * open: it can still be entered from somewhere else. The row the fill starts in is always painted.
 *
 * A fill in the background colour, which leaves no pattern to see, does not turn round: what spreads up from the seed
 * row only goes on up, and what spreads down only down, so a pocket behind a corner stays as it was. RIPterm does this
 * whatever the border and the style; seven charts of nine shapes (forks, U-turns, a ring, a snake), 2026-12-28.
 *
 * Screen edge: a run one pixel wide in the first or last column of the clip area is not entered from the row above or
 * below. Art drawn to x 638 or from x 1 leaves such a column open past its outline, and RIPterm does not leak there.
 *
 * Every run is marked when it is painted, so each cell is painted at most once and looked at once from above and once
 * from below, and the work is bounded by the screen, whatever the picture. Each cell is charged before it is written. */
typedef struct {
    int16_t r0, r1;       /* frame rows of the source row, clipped */
    uint8_t bits;         /* pattern bits of this row */
} ripley_row_t;

static bool ripley_fill_row(int ys, const uint8_t *pat, ripley_row_t *row) {
    const bool scaled = (g_height == 400u);
    if (ys < 0 || ys >= (scaled ? 350 : (int)g_height)) return false;
    int r0 = scaled ? (ys * 8) / 7 : ys, r1 = scaled ? ((ys + 1) * 8) / 7 - 1 : ys;
    if (r0 < g_clip_y0) r0 = g_clip_y0;
    if (r1 > g_clip_y1) r1 = g_clip_y1;
    row->r0 = (int16_t)r0; row->r1 = (int16_t)r1; row->bits = pat[ys & 7];
    return r0 <= r1;
}

static inline bool ripley_fill_open(const ripley_row_t *row, int x, uint8_t border) {
    if (flood_mark_get((int16_t)x, row->r0)) return false;
    for (int r = row->r0; r <= row->r1; r++)
        if (g_fb[r * g_pitch + x] == border) return false;
    return true;
}

/* Whether column x of the row already looks as the fill would leave it. */
static inline bool ripley_fill_done(const ripley_row_t *row, int x, uint8_t on, uint8_t off) {
    const uint8_t c = (row->bits & (0x80 >> (x & 7))) ? on : off;
    for (int r = row->r0; r <= row->r1; r++)
        if (g_fb[r * g_pitch + x] != c) return false;
    return true;
}

void draw_flood_fill(int16_t x, int16_t y, uint8_t border_color) {
    if (!draw_ready()) return;
    if (x < g_clip_x0 || x > g_clip_x1 || y < g_clip_y0 || y > g_clip_y1) return;
    if (g_fb[y * g_pitch + x] == border_color || !ensure_flood_marks()) return;

    static const uint8_t solid[8] = {0xFF,0xFF,0xFF,0xFF,0xFF,0xFF,0xFF,0xFF};
    const uint8_t *pat = (g_fill_pattern >= 1 && g_fill_pattern <= 10) ? fill_patterns[g_fill_pattern]
                       : (g_fill_pattern == 11) ? user_pattern : solid;
    const uint8_t on = g_color, off = g_fill_color;
    flood_entry_t stack_local[FLOOD_STACK_SIZE];
    flood_entry_t *stack = stack_local;
    size_t stack_capacity = FLOOD_STACK_SIZE, top = 0;
    long cells = 0;
    int dirty_y0 = y, dirty_y1 = y;
    bool stop = false;

    enum { UP = 4096, DOWN = 8192 };                        /* on top of a row number: which way the fill was going */
    stack[top++] = (flood_entry_t){x, (int16_t)ripley_src_row(y)};
    while (top > 0 && !stop) {
        flood_entry_t e = stack[--top];
        const int way = e.y & (UP | DOWN);
        e.y &= UP - 1;
        ripley_row_t row;
        if (!ripley_fill_row(e.y, pat, &row) || !ripley_fill_open(&row, e.x, border_color)) continue;
        int lx = e.x, rx = e.x;
        while (lx > g_clip_x0 && ripley_fill_open(&row, lx - 1, border_color)) lx--;
        while (rx < g_clip_x1 && ripley_fill_open(&row, rx + 1, border_color)) rx++;
        if (row.r0 < dirty_y0) dirty_y0 = row.r0;
        if (row.r1 > dirty_y1) dirty_y1 = row.r1;

        for (int cx = lx; cx <= rx; cx++) {
            if (++cells > RIPLEY_FILL_CELL_CAP || !ripley_work_charge(2)) { stop = true; break; }
            const uint8_t c = (row.bits & (0x80 >> (cx & 7))) ? on : off;
            for (int r = row.r0; r <= row.r1; r++) {
                g_fb[r * g_pitch + cx] = c;
                flood_mark_set((int16_t)cx, (int16_t)r);
            }
        }
        if (stop) break;

        for (int d = -1; d <= 1; d += 2) {
            ripley_row_t next;
            if (on == off && way == (d < 0 ? DOWN : UP)) continue;
            if (!ripley_fill_row(e.y + d, pat, &next)) continue;
            for (int cx = lx; cx <= rx; cx++) {
                if (!ripley_fill_open(&next, cx, border_color)) continue;
                const int from = cx;
                bool todo = next.bits == 0;             /* a row the pattern leaves empty is always entered */
                for (; cx <= rx && ripley_fill_open(&next, cx, border_color); cx++)
                    if (!ripley_fill_done(&next, cx, on, off)) todo = true;
                const bool edge = (from == g_clip_x0 && (from == g_clip_x1 || !ripley_fill_open(&next, from + 1, border_color)))
                               || (from == g_clip_x1 && (from == g_clip_x0 || !ripley_fill_open(&next, from - 1, border_color)));
                if (todo && !edge && ensure_flood_stack_capacity(&stack, &stack_capacity, top + 1u, stack_local))
                    stack[top++] = (flood_entry_t){(int16_t)from, (int16_t)((e.y + d) | (d < 0 ? UP : DOWN))};
            }
        }
    }

    /* The marks must be cleared even when the credit is spent, so this is debited, not charged. */
    ripley_work_debit((int)(((long)(dirty_y1 - dirty_y0 + 1) * (long)(g_clip_x1 - g_clip_x0 + 1)) / 16));
    for (int r = dirty_y0; r <= dirty_y1; r++)
        for (int cx = g_clip_x0; cx <= g_clip_x1; cx++)
            flood_mark_clear((int16_t)cx, (int16_t)r);
    mark_dirty((int16_t)dirty_y0, (int16_t)dirty_y1);
    if (stack != stack_local) free(stack);
}

#endif
