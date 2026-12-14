/* PLANTED DEFECT (test fixture, never built into the app): the first byte of every feed call
 * after the first is lost, as a bridge that re-reads one byte per call would do. The split-
 * invariance test must report FAIL for this build. */
#include "drawing.h"
#include "feed_core.h"

void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    static int calls = 0;
    int skip_first = calls++ > 0;
    size_t off = 0;
    while (off < n) {
        size_t rest = n - off;
        size_t m = rest < FEED_CHUNK ? rest : FEED_CHUNK;
        for (size_t i = 0; i < m; i++) {
            if (skip_first && off == 0 && i == 0) continue;
            rip_process(s, ctx, bytes[off + i]);
        }
        off += m;
    }
}

void feed_begin(rip_state_t *s, comp_context_t *ctx, uint8_t *fb) {
    psram_arena_reset(&s->psram_arena);
    draw_init(fb, FEED_W, FEED_W, FEED_H);
    ctx->target = fb;
    rip_init_first(s);
    rip_activate(s);
}
