/* ripley_user_files_impl.h -- parser and store for ripley_user_files.h. Included once, by RIPlib's ripscrip.c.
 *
 * RIPley's own code. The .ICN layout is the one in the RIPscrip 1.54 text (header of two words, then four bit planes a
 * row, highest first, then unused bytes at the end); RIPlib's rip_icn.c reads another order and is not used. The .CHR
 * layout is the public BGI one that RIPlib's bgi_font.c documents.
 *
 * Every number in a file is hostile until checked. A font is accepted only when each of its characters has been walked
 * to its end mark inside the file, so the renderer never meets an offset that was not looked at here. RIPlib's own
 * bgi_font_parse() searches for the header and accepts more, so it is not used either. */
#ifndef RIPLEY_USER_FILES_IMPL_H
#define RIPLEY_USER_FILES_IMPL_H

#include <stdlib.h>
#include "ripley_user_files.h"

#define UF_NAME_MAX   12                    /* NAME8.EXT */
#define UF_MAX_POINTS 1024                  /* per character; the busiest one measured has 434 */

typedef struct {
    char     name[UF_NAME_MAX + 1];
    uint8_t *data;
    int      size;
} uf_file_t;

static uf_file_t uf_font_file[BGI_FONT_COUNT];
static bgi_font_t uf_font[BGI_FONT_COUNT];
static uf_file_t uf_icon[RIPLEY_UF_MAX_ICONS];
static int uf_icons, uf_total;

extern int ripley_work_charge(int units);   /* feed_core.c */

static int uf_u16(const uint8_t *p) { return p[0] | (p[1] << 8); }

/* Upper-cases NAME.EXT into out. The characters are the ones DOS allowed in a file name. False for anything else. */
static bool uf_name(const char *in, int len, char out[UF_NAME_MAX + 1]) {
    int dot = -1;
    if (!in || len < 1 || len > UF_NAME_MAX) return false;
    for (int i = 0; i < len; i++) {
        char c = in[i];
        if (c >= 'a' && c <= 'z') c = (char)(c - 32);
        if (c == '.') {
            if (dot >= 0) return false;
            dot = i;
        } else if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || (c && strchr("!#$%&'()-@^_`{}~", c)))) {
            return false;
        }
        out[i] = c;
    }
    out[len] = '\0';
    return dot >= 1 && dot <= 8 && len - dot == 4;
}

/* The font number RIPscrip gives this file name, or 0. */
static int uf_font_slot(const char *name) {
    static const char base[BGI_FONT_COUNT][5] = {"", "TRIP", "LITT", "SANS", "GOTH", "SCRI", "SIMP", "TSCR", "LCOM", "EURO", "BOLD"};
    for (int i = 1; i < BGI_FONT_COUNT; i++)
        if (memcmp(name, base[i], 4) == 0 && name[4] == '.') return i;
    return 0;
}

static bool uf_parse_font(const uint8_t *d, int size, bgi_font_t *f) {
    int z = 4;
    if (size < 64 || memcmp(d, "PK\x08\x08", 4) != 0) return false;
    while (z < 256 && z + 17 < size && d[z] != 0x1A) z++;       /* description text, then the prefix */
    if (z >= 256 || z + 17 >= size) return false;
    const int head = uf_u16(d + z + 1), body = uf_u16(d + z + 7);
    if (head < z + 9 || head > 1024 || body < 16 || head + body > size) return false;

    const uint8_t *b = d + head;                                /* everything below stays inside b[0 .. body) */
    const int n = uf_u16(b + 1), first = b[4], strokes = uf_u16(b + 5);
    if (b[0] != '+' || n < 1 || first + n > 256 || strokes < 16 + 3 * n || strokes >= body) return false;
    const int top = (int8_t)b[8], base = (int8_t)b[9], bottom = (int8_t)b[10];
    if (top < 1 || top > 100 || bottom > 0 || bottom < -100) return false;

    const uint8_t *offsets = b + 16, *widths = offsets + 2 * n;
    for (int i = 0; i < n; i++) {
        int p = strokes + uf_u16(offsets + 2 * i), points = 0;
        if (widths[i] > 127) return false;                      /* coordinates have 7 bits, so no glyph is wider */
        for (;; p += 2) {
            if (p + 1 >= body || ++points > UF_MAX_POINTS) return false;
            if (!((b[p] | b[p + 1]) & 0x80)) break;             /* both flags clear: end of the character */
        }
    }
    memset(f, 0, sizeof *f);
    f->data = b;
    f->data_size = body;
    f->num_chars = (uint16_t)n;
    f->first_char = (uint8_t)first;
    f->top = (int16_t)top;
    f->baseline = (int16_t)base;
    f->bottom = (int16_t)bottom;
    f->offsets = offsets;
    f->widths = widths;
    f->strokes = b + strokes;
    return true;
}

static bool uf_parse_icon(const uint8_t *d, int size, int *w, int *h) {
    if (size < 8) return false;
    *w = uf_u16(d) + 1;
    *h = uf_u16(d + 2) + 1;
    if (*w > 640 || *h > 350) return false;
    const int need = 4 + ((*w + 7) / 8) * 4 * *h;
    return size >= need && size <= need + 2;                    /* the unused bytes at the end */
}

int ripley_user_file_check(const char *name, const uint8_t *data, int size) {
    char key[UF_NAME_MAX + 1];
    bgi_font_t f;
    int w, h;
    if (!name || !uf_name(name, (int)rip_strnlen(name, UF_NAME_MAX + 1), key)) return RIPLEY_UF_NAME;
    const char *ext = strchr(key, '.');
    const bool font = strcmp(ext, ".CHR") == 0;
    if (!font && strcmp(ext, ".ICN") != 0 && strcmp(ext, ".MSK") != 0 && strcmp(ext, ".HIC") != 0) return RIPLEY_UF_NAME;
    if (font && !uf_font_slot(key)) return RIPLEY_UF_FONT;
    if (!data || size < 1 || size > RIPLEY_UF_MAX_FILE) return RIPLEY_UF_SIZE;
    return (font ? uf_parse_font(data, size, &f) : uf_parse_icon(data, size, &w, &h)) ? RIPLEY_UF_OK : RIPLEY_UF_DAMAGED;
}

static uf_file_t *uf_find_icon(const char *key) {
    for (int i = 0; i < uf_icons; i++)
        if (strcmp(uf_icon[i].name, key) == 0) return &uf_icon[i];
    return NULL;
}

int ripley_user_file_add(const char *name, const uint8_t *data, int size) {
    const int r = ripley_user_file_check(name, data, size);
    if (r != RIPLEY_UF_OK) return r;
    char key[UF_NAME_MAX + 1];
    uf_name(name, (int)strlen(name), key);
    const bool font = strcmp(strchr(key, '.'), ".CHR") == 0;
    uf_file_t *f = font ? &uf_font_file[uf_font_slot(key)] : uf_find_icon(key);
    const bool fresh = f == NULL;
    if (fresh && uf_icons >= RIPLEY_UF_MAX_ICONS) return RIPLEY_UF_FULL;
    if (uf_total - (fresh ? 0 : f->size) + size > RIPLEY_UF_MAX_TOTAL) return RIPLEY_UF_FULL;
    uint8_t *copy = (uint8_t *)malloc((size_t)size);
    if (!copy) return RIPLEY_UF_FULL;
    memcpy(copy, data, (size_t)size);
    if (fresh) {
        f = &uf_icon[uf_icons++];
        memset(f, 0, sizeof *f);
    }
    uf_total += size - f->size;
    free(f->data);
    memcpy(f->name, key, sizeof key);
    f->data = copy;
    f->size = size;
    if (font) (void)uf_parse_font(copy, size, &uf_font[uf_font_slot(key)]);   /* again, so it points into the copy */
    return RIPLEY_UF_OK;
}

void ripley_user_files_clear(void) {
    for (int i = 0; i < BGI_FONT_COUNT; i++) free(uf_font_file[i].data);
    for (int i = 0; i < uf_icons; i++) free(uf_icon[i].data);
    memset(uf_font_file, 0, sizeof uf_font_file);
    memset(uf_font, 0, sizeof uf_font);
    memset(uf_icon, 0, sizeof uf_icon);
    uf_icons = uf_total = 0;
}

/* The font to draw with: the user's, or the stand-in. `id` is below BGI_FONT_COUNT. */
static const bgi_font_t *ripley_font(int id) { return uf_font[id].strokes ? &uf_font[id] : &bgi_fonts[id]; }

/* A user icon as frame pixels for an image whose top is source row `ys`: palette applied, 350 rows stretched to 400 the
 * way lines and fills are. The name comes from the BBS; without an extension it means .ICN (1.54). The pixels are good
 * until the next call: callers draw or copy them at once. */
static bool ripley_user_icon(rip_state_t *s, const char *name, int len, int ys, rip_icon_t *out) {
    static uint8_t frame[640 * 400 + 640];
    char raw[UF_NAME_MAX + 1], key[UF_NAME_MAX + 1];
    int w, h, rows = 0;
    if (uf_icons == 0 || !name || len < 1 || len > UF_NAME_MAX) return false;
    memcpy(raw, name, (size_t)len);
    if (!memchr(raw, '.', (size_t)len)) {
        if (len > 8) return false;
        memcpy(raw + len, ".ICN", 4);
        len += 4;
    }
    if (!uf_name(raw, len, key)) return false;
    const uf_file_t *f = uf_find_icon(key);
    if (!f || !uf_parse_icon(f->data, f->size, &w, &h)) return false;
    if (!ripley_work_charge(w * h / 4 + 1)) return false;       /* feed_core.h: a stream can ask for this in 15 bytes */
    const int stride = (w + 7) / 8, top = (ys * 8) / 7;
    for (int y = 0; y < h; y++) {
        const uint8_t *p = f->data + 4 + 4 * stride * y;
        for (int end = ((ys + y + 1) * 8) / 7 - top; rows < end; rows++) {
            uint8_t *dst = frame + rows * w;
            for (int x = 0; x < w; x++) {
                const int sh = 7 - (x & 7), b = x >> 3;
                const int c = (((p[b] >> sh) & 1) << 3) | (((p[b + stride] >> sh) & 1) << 2) |
                              (((p[b + 2 * stride] >> sh) & 1) << 1) | ((p[b + 3 * stride] >> sh) & 1);
                dst[x] = s->palette[c];
            }
        }
    }
    out->pixels = frame;
    out->width = (uint16_t)w;
    out->height = (uint16_t)rows;
    return true;
}

#endif
