/* PLANTED DEFECT (test fixture, never built into the app): the first byte of every internal
 * FEED_CHUNK slice after the first is lost within one call. Only a stream longer than FEED_CHUNK
 * reaches it, so the chunk-boundary test must place streams across that boundary. */
#include "drawing.h"
#include "feed_core.h"

void feed_bytes(rip_state_t *s, void *ctx, const uint8_t *bytes, size_t n) {
    size_t off = 0;
    while (off < n) {
        size_t rest = n - off;
        size_t m = rest < FEED_CHUNK ? rest : FEED_CHUNK;
        for (size_t i = 0; i < m; i++) {
            if (i == 0 && off > 0) continue;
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
