/*
 * Shared feed loop for the RIPlib renderer. Used by the JNI bridge (bridge.c) and by the host
 * harness (tests/native-host/rip_harness.c), so the two cannot diverge in how they split input.
 *
 * Pure C: no JNI, no globals, no allocation.
 */
#ifndef FEED_CORE_H
#define FEED_CORE_H

#include <stddef.h>
#include <stdint.h>
#include "ripscrip.h"

/* Largest slice of input handed to the parser in one pass. Input of any length is consumed in
 * slices of at most this size. No byte is dropped, ever (see docs/M3-ROOT-CAUSE.md). */
#define FEED_CHUNK ((size_t)8192)

/* Framebuffer geometry shared by the bridge and the harness. */
#define FEED_W 640
#define FEED_H 400

/* Feed exactly n bytes of RIPscrip stream into the parser, one rip_process() call per byte.
 * bytes may be NULL only when n is 0. */
void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n);

/* Start a new stream on the FEED_W x FEED_H framebuffer fb. The caller clears fb and its palette
 * first. This rewinds the PSRAM arena before RIPlib re-initialises the state. rip_init_first()
 * keeps the arena block but not its allocation pointer, so without the rewind every stream leaks
 * its arena use, and a later stream's image allocation fails and renders differently
 * (docs/M3-QUALIFICATION.md, finding F-ARENA). */
void feed_begin(rip_state_t *s, comp_context_t *ctx, uint8_t *fb);

/* Work budget (sec-chain, replaces the M6 wall-clock bucket; docs/M6-NATIVE-FUZZ.md "Work budget").
 * A hostile stream can make a few bytes cost milliseconds: a full-screen RIP_PIE_SLICE (15 bytes) tests every pixel
 * of the clipped box with an angle computation, about 8 ms, or about 500 s per MB. The M6 cap measured wall time and
 * dropped input while a bucket was empty. That is load-dependent (a slow or preempted device, or one byte per feed
 * call, empties it on legitimate art) and a dropped byte desynchronises the parser, so it is gone: NO INPUT BYTE IS EVER
 * DROPPED, and nothing here reads a clock.
 * Instead the patched RIPlib calls ripley_work_charge(units) before testing each row of a pie fill (units = pixels in
 * the row). Credit starts at FEED_WORK_INITIAL, gains FEED_WORK_PER_BYTE for every input byte the parser consumes
 * (counted at the parser, so it is independent of how the input is split into calls) and is capped at FEED_WORK_MAX.
 * When a row costs more than the credit, that fill stops: the rest of that command's pixels are not drawn, its bytes are
 * still consumed, and the parser is in the same state as if it had been drawn. The result depends only on the byte
 * stream. Skipped rows are counted (feed_skipped_rows) so the app can say so. Worst case after the budget is spent:
 * about FEED_WORK_PER_BYTE pixel tests per input byte, roughly 2 s per MB on a PC.
 * feed_set_limits(0, 0) turns the budget off (measurement and tests only). */
/* 2026-12-13 (general work budget, patch item 14): every pixel-writing primitive is now charged, not only pies, so the
 * constants were lowered: worst legitimate corpus file PRELOG.RIP uses 0.68 M units against 4 M initial credit (the
 * corpus maximum was 8 % of the old allowance); tests/sec/work_bound_test.c measures the hostile cost per MB and per
 * 4096-byte call. Was 8000000 / 64 / 32000000. */
/* 2026-12-28: the starting credit was 4000000. A fill of the whole screen costs about 460000, so a small file with nine
 * of them ran dry and its last fill stopped half-way; 3 of 1791 real screens did. The rate per byte and the ceiling,
 * which bound a hostile stream, are unchanged, and tests/sec/work_bound_test.c passes with the same bounds. */
#define FEED_WORK_INITIAL 8000000
#define FEED_WORK_PER_BYTE 32
#define FEED_WORK_MAX 16000000
/* Idle time after which the credit is restored to FEED_WORK_INITIAL (feed_core.c, recovery after a hostile burst). */
#define FEED_IDLE_REFILL_MS 1000
void feed_set_limits(int initial_units, int per_byte_units);
/* Always 0: input bytes are never dropped. Kept so older callers still link. */
unsigned long feed_dropped_bytes(void);
/* Pie-fill rows skipped for lack of credit since the last feed_begin(). 0 for every legitimate corpus file. */
unsigned long feed_skipped_rows(void);
/* Total pixel tests charged since feed_begin() (also counted while the budget is off). */
unsigned long long feed_work_used(void);
/* Charge hook called by the patched RIPlib. Returns 0 when the caller must skip the work. */
int ripley_work_charge(int units);
/* Debit hook: work already done that could not be skipped; the credit may go negative. */
void ripley_work_debit(int units);

#endif
