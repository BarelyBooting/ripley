/* ripley_button.h -- RIP_BUTTON (|1U) for RIPley's patched RIPlib (patch 27, 2026-12-27).
 *
 * RIPlib drew one kind of button: a face with a bevel inside it and the label in the middle. This draws the three kinds of
 * the 1.54 text (icon, clipboard, plain) with their effects. Where the text leaves room, the numbers were measured in
 * RIPterm 1.54 with our own scenes:
 *   - a clipboard or icon button has the size of its picture, whatever the style or x1,y1 say; without a clipboard
 *     nothing is drawn;
 *   - a plain button has the style's size, or goes from x0,y0 up to, not including, x1,y1 (corners in any order, so with
 *     no size at all it reaches back to 0,0 as in RIPterm 1.54; it does not take the size of its label);
 *   - bevel and recess lie around the box, sunken and chisel in it; corner_col is on the corners of every ring;
 *   - the capitals of a centred label are centred; beside the button they stand 8 pixels away and a little lower.
 * RIPterm draws a missing icon as a box with its name and no label. We draw a box with the label: it says what to tap.
 * Included once, in ripscrip.c, above execute_rip_command(). Coordinates are source rows (350) until they are drawn. */
#ifndef RIPLEY_BUTTON_H
#define RIPLEY_BUTTON_H

extern int ripley_work_charge(int units);   /* feed_core.c */

static void rb_bar(rip_state_t *s, int x0, int y0, int x1, int y1, int color) {
    if (y0 < 0) y0 = 0;
    if (x1 < x0 || y1 < y0) return;
    const int16_t top = scale_y((int16_t)y0);
    draw_set_color(s->palette[color & 15]);
    draw_rect((int16_t)x0, top, (int16_t)(x1 - x0 + 1), (int16_t)(scale_y1((int16_t)y1) - top + 1), true);
}

static void rb_frame(rip_state_t *s, int x0, int y0, int x1, int y1, int top_left, int bottom_right, int corner) {
    rb_bar(s, x0, y0, x1, y0, top_left);
    rb_bar(s, x0, y0, x0, y1, top_left);
    rb_bar(s, x0, y1, x1, y1, bottom_right);
    rb_bar(s, x1, y0, x1, y1, bottom_right);
    if (corner < 0) return;
    rb_bar(s, x0, y0, x0, y0, corner);
    rb_bar(s, x1, y0, x1, y0, corner);
    rb_bar(s, x0, y1, x0, y1, corner);
    rb_bar(s, x1, y1, x1, y1, corner);
}

static void rb_chisel(rip_state_t *s, int x0, int y0, int x1, int y1, const rip_button_style_t *bs) {
    static const short row[9][3] = {{300, 13, 9}, {250, 11, 8}, {200, 10, 7}, {150, 8, 6}, {75, 7, 5}, {40, 6, 5}, {25, 4, 3}, {12, 3, 2}, {0, 1, 1}};
    int i = 0;
    while (y1 - y0 + 1 < row[i][0]) i++;
    const int ix = row[i][1], iy = row[i][2];
    if (x1 - x0 < 2 * ix + 2 || y1 - y0 < 2 * iy + 2) return;
    rb_frame(s, x0 + ix + 1, y0 + iy + 1, x1 - ix, y1 - iy, bs->bright, bs->bright, -1);
    rb_frame(s, x0 + ix, y0 + iy, x1 - ix - 1, y1 - iy - 1, bs->dark, bs->dark, -1);
    rb_bar(s, x1 - ix, y0 + iy, x1 - ix, y0 + iy, bs->dark);
    rb_bar(s, x0 + ix, y1 - iy, x0 + ix, y1 - iy, bs->dark);
}

/* Height of the capital H in font units, which is what RIPterm centres. The font's own `top` can be higher, as in our stand-ins. */
static int rb_cap(const bgi_font_t *f) {
    int high = 0;
    const int i = 'H' - f->first_char;
    if (i >= 0 && i < f->num_chars) {
        const uint8_t *p = f->strokes + (f->offsets[2 * i] | f->offsets[2 * i + 1] << 8), *end = f->data + f->data_size;
        for (; p + 1 < end && ((p[0] | p[1]) & 0x80); p += 2) {
            const int y = (p[1] & 127) - ((p[1] & 64) << 1);
            if (y > high) high = y;
        }
    }
    return high ? high : f->top;
}

/* One run of label text; `top` is the source row of the top of the capitals, `cap` their height. */
static int rb_text(rip_state_t *s, const bgi_font_t *f, int size, int x, int top, int cap, const char *t, int n, int color, bool draw) {
    if (!f) {
        if (draw) ripley_font0_text((int16_t)x, scale_y((int16_t)top), t, n, (uint8_t)size, s->palette[color & 15]);
        return n * 8 * size;
    }
    if (draw) bgi_font_draw_string_ex(f, (int16_t)x, scale_y((int16_t)(top + cap - 1)), t, n, (uint8_t)size, s->palette[color & 15], 0, s->font_attrib);
    return n ? bgi_font_string_width(f, t, n, (uint8_t)size) : 0;
}

static void rb_label(rip_state_t *s, const rip_button_style_t *bs, const char *t, int n, int hotkey, int x0, int y0, int x1, int y1, int bevel) {
    const bool stroke = s->font_id > 0 && s->font_id < BGI_FONT_COUNT && bgi_fonts_loaded && ripley_font(s->font_id)->strokes;
    const bgi_font_t *f = stroke ? ripley_font(s->font_id) : NULL;
    const int size = ripley_f0_size(s->font_size);
    const int cap = f ? ripley_cs(rb_cap(f), (unsigned)size) + 1 : 7 * size;
    int low = 0;
    while (low < n && !strchr("Qgjpqy", t[low] ? t[low] : ' ')) low++;
    const int drop = low == n ? 0 : f ? ripley_cs(-f->bottom, (unsigned)size) : size;   /* only when the label has a descender */
    const int tall = bs->flags & 8192 ? cap + drop : cap, recess = bs->flags & 16 ? 2 : 0, inset = bs->flags & 8 ? 20 : 10;
    const int w = rb_text(s, f, size, 0, 0, cap, t, n, 0, false);
    int x = bs->flags2 & 8 ? x0 + inset : bs->flags2 & 16 ? x1 + 1 - inset - w : x0 + (x1 - x0 + 1 - w) / 2;
    const int half = f ? ripley_cs(rb_cap(f) + 1, (unsigned)size) : cap;   /* RIPterm centres by this: one less at size 2 */
    int y = y0 + (y1 - y0 + 1 - half - (tall - cap)) / 2;
    if (bs->orient == 0) y = y0 - bevel - 6 - tall;
    if (bs->orient == 4) y = y1 + bevel + 2 * recess + 2;
    if (bs->orient == 1 || bs->orient == 3) {
        x = bs->orient == 1 ? x0 - bevel - recess - 8 - w : x1 + bevel + recess + 8;
        y = y0 + (y1 - y0 + 1 - cap) / 2 + 1 + drop / 2;
    }
    if (bs->flags & 32) (void)rb_text(s, f, size, x + 1, y + 1, cap, t, n, bs->dback, true);
    (void)rb_text(s, f, size, x, y, cap, t, n, bs->dfore, true);
    int at = 0;
    while (at < n && ((uint8_t)t[at] | 32) != (hotkey | 32)) at++;
    if (hotkey <= 32 || hotkey > 254 || at == n) return;
    const int kx = x + rb_text(s, f, size, 0, 0, cap, t, at, 0, false), kw = rb_text(s, f, size, 0, 0, cap, t + at, 1, 0, false);
    if (bs->flags2 & 2) (void)rb_text(s, f, size, kx, y, cap, t + at, 1, bs->uline_col, true);
    if (bs->flags & 2048) {
        const int line = y + cap + 1 + (at >= low && strchr("Qgjpqy", t[at]) ? drop + (f ? 0 : size) : 0);
        rb_bar(s, kx, line, kx + kw - 2, line, bs->uline_col);
    }
}

/* p: x0:2 y0:2 x1:2 y1:2 hotkey:2 flags:1 res:1 [icon-file][<>label][<>host-command] */
static void ripley_button(rip_state_t *s, const char *p, int len) {
    const rip_button_style_t *bs = &s->button_style;
    const char *part[3] = {p + 12, p + 12, p + 12};
    int n[3] = {len - 12, 0, 0}, parts = 1;
    for (int i = 0; parts < 3 && i + 1 < n[parts - 1]; i++) {
        if (part[parts - 1][i] != '<' || part[parts - 1][i + 1] != '>') continue;
        part[parts] = part[parts - 1] + i + 2;
        n[parts] = n[parts - 1] - i - 2;
        n[parts - 1] = i;
        parts++;
        i = -1;
    }
    const bool clip = bs->flags & 1, icon_button = !clip && (bs->flags & 128);
    if (parts == 1 && !clip && !icon_button) { part[1] = part[0]; n[1] = n[0]; }   /* RIPlib's reading of a text without <> */

    int x0 = mega2(p), y0 = mega2(p + 2), x1 = mega2(p + 4), y1 = mega2(p + 6);
    if (bs->width > 0 && bs->height > 0) {
        x1 = x0 + bs->width;
        y1 = y0 + bs->height;
    }
    if (x1 < x0) { const int t = x0; x0 = x1; x1 = t; }
    if (y1 < y0) { const int t = y0; y0 = y1; y1 = t; }
    x1--;
    y1--;

    rip_icon_t image = {0};
    bool have = false;
    if (clip) {
        if (!s->clipboard.valid || !s->clipboard.data) return;
        image.pixels = s->clipboard.data;
        image.width = (uint16_t)s->clipboard.width;
        image.height = (uint16_t)s->clipboard.height;
        have = true;
    } else if (icon_button && n[0] > 0) {
        have = rip_icon_lookup(&s->icon_state, part[0], n[0], &image) || ripley_user_icon(s, part[0], n[0], mega2(p + 2), &image);
        if (!have) rip_icon_request_file(&s->icon_state, part[0], n[0]);
    }
    if (clip || icon_button) {
        x0 = mega2(p);
        y0 = mega2(p + 2);
    }
    if (have) {
        x1 = x0 + image.width - 1;
        y1 = (7 * (scale_y((int16_t)y0) + image.height - 1) + 6) / 8;   /* the source row of its last frame row */
    } else if (icon_button) {
        if (x1 < x0 + 31) x1 = x0 + 31;
        if (y1 < y0 + 31) y1 = y0 + 31;
    }

    draw_set_write_mode(DRAW_MODE_COPY);
    draw_set_fill_style(0, 0);
    const int bevel = bs->flags & 512 ? bs->bev_size : 0;
    if (have) draw_restore_region((int16_t)x0, scale_y((int16_t)y0), (int16_t)image.width, (int16_t)image.height, image.pixels);
    else if (icon_button) rb_frame(s, x0, y0, x1, y1, 8, 8, -1);
    else rb_bar(s, x0, y0, x1, y1, bs->surface);
    for (int i = 1; i <= bevel; i++) {   /* a stream can ask for 1295 rings: stop off the screen, or when the work budget is spent */
        if ((x0 - i < 0 && y0 - i < 0 && x1 + i > 639 && y1 + i > 349) || !ripley_work_charge(y1 - y0 + 2 * i + 16)) break;
        rb_frame(s, x0 - i, y0 - i, x1 + i, y1 + i, bs->bright, bs->dark, bs->corner_col);
    }
    if (bs->flags & 16) {
        const int e = bevel + 1;
        rb_frame(s, x0 - e, y0 - e, x1 + e, y1 + e, 0, 0, -1);
        rb_frame(s, x0 - e - 1, y0 - e - 1, x1 + e + 1, y1 + e + 1, bs->dark, bs->bright, bs->corner_col);
    }
    if (bs->flags & 32768) rb_frame(s, x0, y0, x1, y1, bs->dark, bs->bright, bs->corner_col);
    if (bs->flags & 8) rb_chisel(s, x0, y0, x1, y1, bs);
    if (n[1] > 0) {
        char label[128];
        const int ln = unescape_text(part[1], n[1], label, (int)sizeof(label));
        if (ln > 0) rb_label(s, bs, label, ln, mega2(p + 8), x0, y0, x1, y1, bevel);
    }
    if ((mega_digit(p[10]) & 1) && (bs->flags & 1026) == 1026) {   /* drawn as selected: an invertable mouse button */
        draw_set_write_mode(DRAW_MODE_XOR);
        rb_bar(s, x0 - bevel, y0 - bevel, x1 + bevel, y1 + bevel, 15);
    }
    apply_session_draw_state(s);
    draw_set_color(s->palette[s->draw_color & 0x0F]);

    if (n[2] <= 0 || s->num_mouse_regions >= RIP_MAX_MOUSE_REGIONS) return;
    rip_mouse_region_t *r = &s->mouse_regions[s->num_mouse_regions++];
    r->x0 = (int16_t)(x0 - bevel);
    r->y0 = scale_y((int16_t)(y0 - bevel));
    r->x1 = (int16_t)(x1 + bevel);
    r->y1 = scale_y1((int16_t)(y1 + bevel));
    r->flags = RIP_MF_ACTIVE;
    r->hotkey = 0;
    r->icon_path[0] = '\0';
    r->hover = false;
    r->text_len = (uint8_t)(n[2] > 127 ? 127 : n[2]);
    memcpy(r->text, part[2], r->text_len);
    r->active = true;
}

#endif
