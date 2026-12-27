/* ripley_raster.h -- RIPley's own line, fill-pattern and flood-fill rasterising (patch items 16 to 18).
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

/* Flood fill over source rows. A cell is one column of one source row (with a frame height other than 400, one frame
 * row); it is border if any of its frame rows holds the border colour.
 *
 * The unit of work is a run: the widest stretch of cells around a point that holds no border. A run is painted whole,
 * across pixels that already have the fill colour, and then the runs that touch it above and below are queued. A run
 * whose every pixel already has the fill colour is left alone, pattern or not: that is what stops RIPterm at an earlier
 * fill of the same colour.
 *
 * Screen edge: a run one pixel wide in the first or last column of the clip area is not entered from the row above or
 * below. Art drawn to x 638 or from x 1 leaves such a column open past its outline, and RIPterm does not leak there.
 *
 * Every run is marked when it is scanned, painted or not, so each cell is scanned as part of a run at most once and
 * the work is bounded by the screen, whatever the picture. Each scanned cell is charged before it is written. */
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

    stack[top++] = (flood_entry_t){x, (int16_t)ripley_src_row(y)};
    while (top > 0 && !stop) {
        const flood_entry_t e = stack[--top];
        ripley_row_t row;
        if (!ripley_fill_row(e.y, pat, &row) || !ripley_fill_open(&row, e.x, border_color)) continue;
        int lx = e.x, rx = e.x;
        while (lx > g_clip_x0 && ripley_fill_open(&row, lx - 1, border_color)) lx--;
        while (rx < g_clip_x1 && ripley_fill_open(&row, rx + 1, border_color)) rx++;
        if (row.r0 < dirty_y0) dirty_y0 = row.r0;
        if (row.r1 > dirty_y1) dirty_y1 = row.r1;

        bool enter = false;
        for (int cx = lx; cx <= rx && !enter; cx++)
            for (int r = row.r0; r <= row.r1; r++)
                if (g_fb[r * g_pitch + cx] != on) enter = true;
        for (int cx = lx; cx <= rx; cx++) {
            if (++cells > RIPLEY_FILL_CELL_CAP || !ripley_work_charge(2)) { stop = true; break; }
            const uint8_t c = (row.bits & (0x80 >> (cx & 7))) ? on : off;
            for (int r = row.r0; r <= row.r1; r++) {
                if (enter) g_fb[r * g_pitch + cx] = c;
                flood_mark_set((int16_t)cx, (int16_t)r);
            }
        }
        if (!enter || stop) continue;

        for (int d = -1; d <= 1; d += 2) {
            ripley_row_t next;
            if (!ripley_fill_row(e.y + d, pat, &next)) continue;
            bool in_run = false;
            for (int cx = lx; cx <= rx; cx++) {
                const bool open = ripley_fill_open(&next, cx, border_color);
                if (open && !in_run) {
                    const bool edge = (cx == g_clip_x0 && (cx == g_clip_x1 || !ripley_fill_open(&next, cx + 1, border_color)))
                                   || (cx == g_clip_x1 && (cx == g_clip_x0 || !ripley_fill_open(&next, cx - 1, border_color)));
                    if (!edge && ensure_flood_stack_capacity(&stack, &stack_capacity, top + 1u, stack_local))
                        stack[top++] = (flood_entry_t){(int16_t)cx, (int16_t)(e.y + d)};
                }
                in_run = open;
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
