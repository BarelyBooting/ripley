/*
 * Coordinate-size normaliser for RIPscrip 2.x `|n` (RIP_SET_COORDINATE_SIZE, v2.A1).
 *
 * Sits between the byte stream and RIPlib's rip_process(). RIPlib reads every coordinate as two
 * MegaNum digits at fixed offsets, so a stream that sets a size other than 2 is rewritten here:
 * every :XY field is re-encoded to two digits and `|n` is rewritten to `|n2`, so RIPlib never sees
 * a size other than 2 and never runs its own width code.
 *
 * Pure C: no allocation, no globals, no JNI. Shared by bridge.c (via feed_core.c) and the host
 * harness, so both builds run the same code. The layout table is generated from the 2.0 command
 * reference (coord_size_table.h, tools/coord-size/gen_coord_table.py).
 *
 * Streaming: the output for any split of the input equals the output for the unsplit input. A byte
 * of a RIP command is withheld only while the command is incomplete (see cs_pending).
 */
#ifndef COORD_SIZE_H
#define COORD_SIZE_H

#include <stddef.h>
#include <stdint.h>

/* Longest command body held at once. A longer command with 2-digit coordinates is passed on as it comes
 * (rule 15); RIPlib's own cmd_buf (ripscrip.h) holds 2304 bytes. */
#define CS_CMD_MAX 1024
/* Largest value two MegaNum digits can carry (RIPlib's fixed coordinate field). */
#define CS_MAX_VALUE 1295

typedef void (*cs_emit_fn)(void *ud, uint8_t b);

typedef struct {
    /* Counters. Each drop is one command. */
    unsigned long n_size_cmds;        /* |n commands seen (rewritten or not)        */
    unsigned long n_rewritten;        /* commands with XY fields re-encoded         */
    unsigned long n_drop_malformed;   /* field count, digits or extra data wrong    */
    unsigned long n_drop_range;       /* an XY value above CS_MAX_VALUE             */
    unsigned long n_drop_unknown;     /* command not in the 2.0 table, size not 2   */
    unsigned long n_drop_layout;      /* command with a variable XY layout (poly-bezier) */
    unsigned long n_drop_base64;      /* base 64 with a non-XY numeric field        */
    unsigned long n_drop_overflow;    /* command longer than CS_CMD_MAX             */

    /* Framing state. */
    int st;                           /* ST_IDLE, ST_BANG or ST_FRAME              */
    int bol;                          /* at the start of a line                    */
    uint8_t held;                     /* the withheld '!' or SOH/STX               */
    int hs;                           /* header: 0 first byte, 1 level digits, 2 command known */
    int mode;                         /* MODE_BUFFER, MODE_PASS or MODE_DROP       */
    int esc;                          /* previous byte in the command was a backslash */
    int cont_cr;                      /* a continuation CR was seen; LF may follow */

    /* Coordinate state. */
    unsigned size;                    /* 2..5, the width of :XY fields             */
    int base64;                       /* RIP_SET_BASE_MATH 64 in force             */

    /* Command body: raw bytes (as received) and semantic bytes (no continuations). */
    uint8_t raw[CS_CMD_MAX];
    uint16_t raw_len;
    uint8_t sem[CS_CMD_MAX];
    uint16_t sem_len;
    uint8_t out[CS_CMD_MAX + 16];
} cs_t;

/* Reset to the start of a stream: size 2, base 36, at the start of a line. */
void cs_init(cs_t *c);

/* Normalise n bytes. Every output byte is passed to emit(ud, byte), in order. */
void cs_feed(cs_t *c, const uint8_t *p, size_t n, cs_emit_fn emit, void *ud);

/* Number of input bytes withheld and not yet emitted (0 at a command boundary). */
size_t cs_pending(const cs_t *c);

#endif
