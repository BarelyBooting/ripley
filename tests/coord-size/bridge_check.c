/*
 * Production-path check: drives the JNI entry points of app/src/main/cpp/bridge.c with a fake
 * JNIEnv, host gcc, no JVM. Compared with the host harness (tests/native-host/rip_harness.c), which
 * links the same feed_core.c and coord_size.c. Both print the same framebuffer digest, so the two
 * builds can be compared stream by stream (tests/coord-size/check_bridge.py).
 *
 * Usage: bridge_check FILE...   prints "BRIDGE <name> fnv=<hex> unsup=<0|1>" per file.
 */
#include "bridge.c"   /* the production JNI file, unchanged; provides fb, palette, the JNI functions */
#include <stdio.h>
#include <stdlib.h>

typedef struct {
    jsize len;
    jbyte *data;
} fake_arr;

static jsize fake_len(JNIEnv *env, jarray a) { (void)env; return ((fake_arr *)a)->len; }

static jbyte *fake_get(JNIEnv *env, jbyteArray a, jboolean *is_copy) {
    (void)env;
    if (is_copy) *is_copy = 0;
    return ((fake_arr *)a)->data;
}

static void fake_release(JNIEnv *env, jbyteArray a, jbyte *p, jint mode) {
    (void)env; (void)a; (void)p; (void)mode;
}

static uint64_t fnv1a(uint64_t h, const void *p, size_t n) {
    const uint8_t *b = p;
    for (size_t i = 0; i < n; i++) { h ^= b[i]; h *= 0x100000001b3ULL; }
    return h;
}

int main(int argc, char **argv) {
    struct JNINativeInterface_ table;
    memset(&table, 0, sizeof table);
    table.GetArrayLength = fake_len;
    table.GetByteArrayElements = fake_get;
    table.ReleaseByteArrayElements = fake_release;
    const struct JNINativeInterface_ *inner = &table;
    JNIEnv *env = (JNIEnv *)&inner;

    for (int a = 1; a < argc; a++) {
        FILE *f = fopen(argv[a], "rb");
        if (!f) { printf("BRIDGE %s unreadable\n", argv[a]); continue; }
        size_t cap = 65536, len = 0;
        uint8_t *data = malloc(cap);
        size_t got;
        while ((got = fread(data + len, 1, cap - len, f)) > 0) {
            len += got;
            if (len == cap) { cap *= 2; data = realloc(data, cap); }
        }
        fclose(f);

        Java_com_barelybooting_rip_NativeRip_reset(env, NULL);
        fake_arr arr = { (jsize)len, (jbyte *)data };
        Java_com_barelybooting_rip_NativeRip_feed(env, NULL, (jbyteArray)&arr);

        uint64_t h = 0xcbf29ce484222325ULL;
        h = fnv1a(h, fb, sizeof fb);
        h = fnv1a(h, palette, sizeof palette);
        jboolean unsup = Java_com_barelybooting_rip_NativeRip_unsupported(env, NULL);
        const char *base = argv[a];
        const char *slash = strrchr(base, '/');
        const char *bslash = strrchr(base, '\\');
        if (bslash && (!slash || bslash > slash)) slash = bslash;
        printf("BRIDGE %s fnv=%016llx unsup=%d\n", slash ? slash + 1 : base, (unsigned long long)h, unsup ? 1 : 0);
        free(data);
    }
    return 0;
}
