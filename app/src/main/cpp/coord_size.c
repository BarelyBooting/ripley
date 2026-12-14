/*
 * Coordinate-size normaliser. See coord_size.h for the contract.
 *
 * Framing follows RIPscrip 2.0 1.1 (protocol syntax): a command starts with `!|` at the start of a
 * line (or SOH/STX, rule 12); `|` separates commands in a frame (rule 4); a backslash before a line
 * break continues the command (rules 5, 13); backslash-! backslash-| and double backslash are escape
 * pairs (rule 11); CR or LF ends the frame. Rule 10: the last numeric parameter may drop leading
 * zeros. Rule 15: a command with too much or too little data is discarded up to the next bar.
 */
#include <stdint.h>
#include <string.h>
#include "coord_size.h"
#include "coord_size_table.h"

enum { ST_IDLE, ST_BANG, ST_FRAME };
enum { MODE_BUFFER, MODE_PASS, MODE_DROP };
enum { ERR_OK = 0, ERR_MALFORMED, ERR_RANGE };

static const char DIG36[] = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";

/* Value of one digit in the current base, or -1 if the byte is not a digit.
 * Base 36 accepts lower case as RIPlib's decoder does (rip_mega_digit). Base 64 uses the 2.0
 * UltraNum alphabet (bbs-land 2.0 1.2, Numerical Parameters). */
static int digit_val(uint8_t c, int b64) {
    if (c >= '0' && c <= '9') return c - '0';
    if (c >= 'A' && c <= 'Z') return c - 'A' + 10;
    if (b64) {
        if (c >= 'a' && c <= 'z') return c - 'a' + 36;
        if (c == '#') return 62;
        if (c == '&') return 63;
        return -1;
    }
    if (c >= 'a' && c <= 'z') return c - 'a' + 10;
    return -1;
}

static void reset_body(cs_t *c) {
    c->raw_len = 0;
    c->sem_len = 0;
    c->hs = 0;
    c->mode = MODE_BUFFER;
    c->esc = 0;
    c->cont_cr = 0;
}

static int identity_mode(const cs_t *c) { return c->size == 2 && !c->base64; }

static void emit_raw(cs_t *c, cs_emit_fn e, void *ud) {
    for (uint16_t k = 0; k < c->raw_len; k++) e(ud, c->raw[k]);
}

/* Append one raw byte of the command body. In MODE_BUFFER it is kept; in MODE_PASS it is emitted
 * at once; in MODE_DROP it is discarded. A full buffer is an overflow: an identity command is
 * passed through unchanged, any other command is discarded (rule 15). */
static void raw_add(cs_t *c, uint8_t b, cs_emit_fn e, void *ud) {
    if (c->mode == MODE_PASS) { e(ud, b); return; }
    if (c->mode == MODE_DROP) return;
    if (c->raw_len >= CS_CMD_MAX) {
        if (identity_mode(c)) {
            emit_raw(c, e, ud);
            c->raw_len = 0;
            c->sem_len = 0;
            c->mode = MODE_PASS;
            e(ud, b);
        } else {
            c->n_drop_overflow++;
            c->mode = MODE_DROP;
        }
        return;
    }
    c->raw[c->raw_len++] = b;
}

static void sem_add(cs_t *c, uint8_t b) {
    if (c->mode != MODE_BUFFER) return;
    if (c->sem_len < CS_CMD_MAX) c->sem[c->sem_len++] = b;
}

/* Read one XY field at *pos. A non-last field is exactly `size` digits. The last field may drop
 * leading zeros (rule 10): it takes up to `size` digits and nothing may follow it. The value is
 * written as two base-36 digits. A value above CS_MAX_VALUE is refused, never clamped (owner
 * decision, 2026-11-30: clamping distorts shapes). */
static int read_xy(cs_t *c, uint16_t L, uint16_t *pos, int last, uint8_t *O, uint16_t *o) {
    const uint8_t *S = c->sem;
    int b64 = c->base64;
    uint64_t base = b64 ? 64 : 36;
    uint64_t v = 0;
    unsigned w = c->size;
    unsigned d = 0;
    if (last) {
        while (d < w && *pos < L) {
            int dv = digit_val(S[*pos], b64);
            if (dv < 0) break;
            v = v * base + (uint64_t)dv;
            (*pos)++;
            d++;
        }
        if (d == 0) return ERR_MALFORMED;
        if (*pos < L) return ERR_MALFORMED;
    } else {
        if ((uint32_t)*pos + w > L) return ERR_MALFORMED;
        for (d = 0; d < w; d++) {
            int dv = digit_val(S[*pos], b64);
            if (dv < 0) return ERR_MALFORMED;
            v = v * base + (uint64_t)dv;
            (*pos)++;
        }
    }
    if (v > CS_MAX_VALUE) return ERR_RANGE;
    O[(*o)++] = (uint8_t)DIG36[v / 36];
    O[(*o)++] = (uint8_t)DIG36[v % 36];
    return ERR_OK;
}

/* Walk one table layout (tokens XY, Fn, CM, TXT, VL) over S[pos..L) and write the normalised
 * arguments to O. Returns an ERR_* code. */
static int rewrite_args(cs_t *c, const char *spec, uint16_t L, uint16_t pos, uint8_t *O, uint16_t *o) {
    const uint8_t *S = c->sem;
    const char *p = spec;
    while (*p) {
        char tok[8];
        int n = 0;
        while (*p && *p != ' ' && n < 7) tok[n++] = *p++;
        tok[n] = '\0';
        while (*p == ' ') p++;
        int last = (*p == '\0');
        int rc = ERR_OK;

        if (strcmp(tok, "XY") == 0) {
            rc = read_xy(c, L, &pos, last, O, o);
        } else if (tok[0] == 'F') {
            unsigned w = (unsigned)(tok[1] - '0');
            unsigned rest = (unsigned)(L - pos);
            unsigned k = last ? (rest < w ? rest : w) : w;
            if ((uint32_t)pos + k > L) return ERR_MALFORMED;
            for (unsigned q = 0; q < k; q++) O[(*o)++] = S[pos + q];
            pos = (uint16_t)(pos + k);
        } else if (strcmp(tok, "CM") == 0) {
            if (!last) return ERR_MALFORMED;
            while (pos < L) O[(*o)++] = S[pos++];
        } else if (strcmp(tok, "TXT") == 0) {
            while (pos < L) O[(*o)++] = S[pos++];
        } else if (strcmp(tok, "VL") == 0) {
            /* npoints:2, then npoints pairs of XY: 2 * count XY fields. */
            if ((uint32_t)pos + 2 > L) return ERR_MALFORMED;
            int hi = digit_val(S[pos], c->base64), lo = digit_val(S[pos + 1], c->base64);
            if (hi < 0 || lo < 0) return ERR_MALFORMED;
            uint32_t count = (uint32_t)(hi * (c->base64 ? 64 : 36) + lo);
            pos = (uint16_t)(pos + 2);
            if (count > CS_MAX_VALUE) return ERR_RANGE;
            O[(*o)++] = (uint8_t)DIG36[count / 36];
            O[(*o)++] = (uint8_t)DIG36[count % 36];
            uint32_t fields = count * 2;
            if (fields == 0 && pos != L) return ERR_MALFORMED;
            for (uint32_t f = 0; f < fields; f++) {
                int l2 = last && (f + 1 == fields);
                rc = read_xy(c, L, &pos, l2, O, o);
                if (rc != ERR_OK) return rc;
            }
        } else {
            return ERR_MALFORMED;
        }
        if (rc != ERR_OK) return rc;
    }
    if (pos != L) return ERR_MALFORMED;  /* rule 15: too much data */
    return ERR_OK;
}

/* Layout flags of a table spec: XY present, and a numeric field other than XY present. */
static void layout_flags(const char *spec, int *has_xy, int *has_other_num) {
    *has_xy = (strstr(spec, "XY") != NULL) || (strstr(spec, "VL") != NULL);
    *has_other_num = (strcmp(spec, "UNS") == 0);   /* unknown layout: treat as numeric */
    const char *p = spec;
    while (*p) {
        if (*p == 'F' || (p[0] == 'C' && p[1] == 'M') || (p[0] == 'V' && p[1] == 'L')) *has_other_num = 1;
        while (*p && *p != ' ') p++;
        while (*p == ' ') p++;
    }
}

static const cs_row_t *find_row(int level, int cmd, int sub) {
    if (sub) return NULL;
    for (unsigned i = 0; i < CS_TABLE_COUNT; i++) {
        if (cs_table[i].level == level && cs_table[i].cmd == cmd) return &cs_table[i];
    }
    return NULL;
}

/* Process one complete command body (raw and sem). Emits the command output; the caller emits the
 * terminator. */
static void process(cs_t *c, cs_emit_fn e, void *ud) {
    const uint8_t *S = c->sem;
    uint16_t L = c->sem_len;
    int identity = identity_mode(c);
    int level = 0, sub = 0, cmd;
    uint16_t i = 0;

    if (L == 0) { emit_raw(c, e, ud); return; }
    if (S[0] >= '1' && S[0] <= '9') {
        level = S[0] - '0';
        i = 1;
        while (i < L && S[i] >= '0' && S[i] <= '9') { sub = 1; i++; }
    }
    if (i >= L) {
        if (identity) emit_raw(c, e, ud); else c->n_drop_malformed++;
        return;
    }
    cmd = S[i];
    i++;

    /* State-changing commands, handled before the identity shortcut. */
    if (level == 0 && !sub && cmd == '*') {          /* RIP_RESET_WINDOWS: size and base back to default (2.0 1.2, 1.3) */
        c->size = 2;
        c->base64 = 0;
        emit_raw(c, e, ud);
        return;
    }
    if (level == 0 && !sub && cmd == 'n') {          /* RIP_SET_COORDINATE_SIZE (2.0 1.2) */
        c->n_size_cmds++;
        if (i >= L) { c->size = 2; emit_raw(c, e, ud); return; }
        uint8_t d = S[i];
        c->size = (d >= '2' && d <= '5') ? (unsigned)(d - '0') : 2;   /* other values mean 2 (1.2) */
        if (d == '2') { emit_raw(c, e, ud); return; }
        /* RIPlib must keep seeing width 2, so the digit is written as 2. */
        uint16_t o = 0;
        for (uint16_t k = 0; k < i; k++) c->out[o++] = S[k];
        c->out[o++] = '2';
        for (uint16_t k = (uint16_t)(i + 1); k < L; k++) c->out[o++] = S[k];
        for (uint16_t k = 0; k < o; k++) e(ud, c->out[k]);
        return;
    }
    if (level == 0 && !sub && cmd == 'J') {          /* RIP_SET_BASE_MATH: 36 or 64, else 36 (2.0 1.2) */
        int hi = (i < L) ? digit_val(S[i], 0) : -1;
        int lo = (i + 1 < L) ? digit_val(S[i + 1], 0) : -1;
        c->base64 = (hi >= 0 && lo >= 0 && hi * 36 + lo == 64) ? 1 : 0;
        emit_raw(c, e, ud);
        return;
    }

    if (identity) { emit_raw(c, e, ud); return; }

    const cs_row_t *row = find_row(level, cmd, sub);
    if (!row) { c->n_drop_unknown++; return; }

    int has_xy, has_other;
    layout_flags(row->spec, &has_xy, &has_other);
    if (strcmp(row->spec, "UNSXY") == 0) {          /* variable XY layout not in the table */
        c->n_drop_layout++;
        return;
    }
    if (c->base64 && has_other) {                   /* base 64 non-XY numerics are not converted */
        c->n_drop_base64++;
        return;
    }
    if (!has_xy) {                                  /* no coordinate: the width does not change it */
        emit_raw(c, e, ud);
        return;
    }

    uint16_t o = 0;
    for (uint16_t k = 0; k < i; k++) c->out[o++] = S[k];
    int rc = rewrite_args(c, row->spec, L, i, c->out, &o);
    if (rc == ERR_OK) {
        for (uint16_t k = 0; k < o; k++) e(ud, c->out[k]);
        c->n_rewritten++;
    } else if (rc == ERR_RANGE) {
        c->n_drop_range++;
    } else {
        c->n_drop_malformed++;
    }
}

/* Finish the current command at a terminator (bar, CR or LF). */
static void finish_cmd(cs_t *c, uint8_t term, cs_emit_fn e, void *ud) {
    if (c->mode == MODE_BUFFER) process(c, e, ud);
    e(ud, term);
    reset_body(c);
}

static void frame_byte(cs_t *c, uint8_t b, cs_emit_fn e, void *ud) {
    if (c->cont_cr) {
        c->cont_cr = 0;
        if (b == '\n') { raw_add(c, b, e, ud); return; }   /* CRLF continuation */
    }
    if (c->esc) {
        c->esc = 0;
        if (b == '\r' || b == '\n') {                     /* line continuation: raw only */
            raw_add(c, b, e, ud);
            if (b == '\r') c->cont_cr = 1;
            return;
        }
        if (b == '!' || b == '|' || b == '\\') {          /* escape pair (rule 11) */
            raw_add(c, b, e, ud);
            sem_add(c, '\\');
            sem_add(c, b);
            return;
        }
        sem_add(c, '\\');                                 /* literal backslash: reprocess b */
    }
    if (b == '\\') {
        raw_add(c, b, e, ud);
        c->esc = 1;
        return;
    }
    if (b == '|') {
        finish_cmd(c, b, e, ud);
        return;
    }
    if (b == '\r' || b == '\n') {
        finish_cmd(c, b, e, ud);
        c->st = ST_IDLE;
        c->bol = 1;
        return;
    }
    if (c->hs != 2) {
        /* Header: optional level digits, then the command byte. Decide now whether the body must
         * be buffered. In identity mode only n and J are held; other commands pass at once. */
        if (c->hs == 0 && b >= '1' && b <= '9') {
            raw_add(c, b, e, ud);
            sem_add(c, b);
            c->hs = 1;
            return;
        }
        if (c->hs == 1 && b >= '0' && b <= '9') {
            raw_add(c, b, e, ud);
            sem_add(c, b);
            return;
        }
        c->hs = 2;
        raw_add(c, b, e, ud);
        sem_add(c, b);
        if (identity_mode(c) && c->mode == MODE_BUFFER) {
            int special = (c->sem_len == 1) && (b == 'n' || b == 'J' || b == '*');
            if (!special) {
                emit_raw(c, e, ud);
                c->raw_len = 0;
                c->sem_len = 0;
                c->mode = MODE_PASS;
            }
        }
        return;
    }
    raw_add(c, b, e, ud);
    sem_add(c, b);
}

static void step(cs_t *c, uint8_t b, cs_emit_fn e, void *ud) {
    switch (c->st) {
    case ST_IDLE:
        if (b == 0x01 || b == 0x02 || (b == '!' && c->bol)) {   /* rules 2 and 12 */
            c->held = b;
            c->st = ST_BANG;
            c->bol = 0;
            return;
        }
        e(ud, b);
        c->bol = (b == '\n' || b == '\r');
        return;
    case ST_BANG:
        if (b == '|') {
            e(ud, c->held);
            e(ud, '|');
            c->st = ST_FRAME;
            reset_body(c);
            return;
        }
        e(ud, c->held);
        c->st = ST_IDLE;
        c->bol = 0;
        step(c, b, e, ud);
        return;
    case ST_FRAME:
        frame_byte(c, b, e, ud);
        return;
    }
}

void cs_init(cs_t *c) {
    memset(c, 0, sizeof *c);
    c->st = ST_IDLE;
    c->bol = 1;
    c->size = 2;
    c->base64 = 0;
    reset_body(c);
}

void cs_feed(cs_t *c, const uint8_t *p, size_t n, cs_emit_fn emit, void *ud) {
    for (size_t k = 0; k < n; k++) step(c, p[k], emit, ud);
}

size_t cs_pending(const cs_t *c) {
    size_t n = 0;
    if (c->st == ST_BANG) n += 1;
    if (c->st == ST_FRAME && c->mode == MODE_BUFFER) n += c->raw_len;
    return n;
}
