/*
 * sec-chain task 3: host-side test of app/src/main/cpp/bridge.c itself, with a fake JNIEnv.
 * bridge.c is compiled unmodified (jni.h from the NDK sysroot, headers only); the fake env models what the
 * bridge relies on: array copies handed out by Get<Byte>ArrayElements, Release, New/Set array, FindClass/ThrowNew.
 * It records pending exceptions, counts Get/Release pairs and live local arrays, and can make allocation fail.
 *
 * Output: PASS / FAIL lines, exit 0 / 1. Run under ASan+UBSan for memory errors (build_sec.sh ... san).
 * The "threads" test is a lost-update detector: it fails on a build whose lock calls are removed (see
 * docs/SEC-CHAIN-STATUS.md for the planted-defect run). It is not a proof of absence of races: no TSan on this host.
 */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <pthread.h>
#include <jni.h>

#define W 640
#define H 400
JNIEXPORT void JNICALL Java_com_barelybooting_rip_NativeRip_reset(JNIEnv *, jclass);
JNIEXPORT void JNICALL Java_com_barelybooting_rip_NativeRip_feed(JNIEnv *, jclass, jbyteArray);
JNIEXPORT void JNICALL Java_com_barelybooting_rip_NativeRip_tap(JNIEnv *, jclass, jint, jint);
JNIEXPORT void JNICALL Java_com_barelybooting_rip_NativeRip_snapshot(JNIEnv *, jclass, jintArray);
JNIEXPORT jbyteArray JNICALL Java_com_barelybooting_rip_NativeRip_drain(JNIEnv *, jclass);
JNIEXPORT jboolean JNICALL Java_com_barelybooting_rip_NativeRip_unsupported(JNIEnv *, jclass);
JNIEXPORT jlong JNICALL Java_com_barelybooting_rip_NativeRip_skippedRows(JNIEnv *, jclass);
JNIEXPORT jint JNICALL Java_com_barelybooting_rip_NativeRip_checkUserFile(JNIEnv *, jclass, jstring, jbyteArray);
JNIEXPORT jint JNICALL Java_com_barelybooting_rip_NativeRip_setUserFiles(JNIEnv *, jclass, jobjectArray, jobjectArray);

/* ---- fake JNI ------------------------------------------------------------------------------ */
typedef struct { int len; int elem; void *data; } arr_t;
static __thread char pending[64];      /* pending exception class, per thread like the real VM */
static __thread char pending_msg[96];
static volatile long n_gets, n_releases, live_new;
static volatile int fail_get, fail_new;

static jsize f_GetArrayLength(JNIEnv *e, jarray a) { (void)e; return ((arr_t *)a)->len; }
static jbyte *f_GetByteArrayElements(JNIEnv *e, jbyteArray a, jboolean *c) {
    (void)e; (void)c;
    if (fail_get) { strcpy(pending, "java/lang/OutOfMemoryError"); return NULL; }
    arr_t *x = (arr_t *)a;
    jbyte *copy = malloc((size_t)x->len);          /* exactly len bytes: ASan flags any read past the end */
    memcpy(copy, x->data, (size_t)x->len);
    __sync_fetch_and_add(&n_gets, 1);
    return copy;
}
static void f_ReleaseByteArrayElements(JNIEnv *e, jbyteArray a, jbyte *p, jint mode) {
    (void)e; (void)a;
    if (mode != JNI_ABORT) { fprintf(stderr, "bridge released with mode %d (a copy-back would write the input array)\n", (int)mode); abort(); }
    free(p);
    __sync_fetch_and_add(&n_releases, 1);
}
static jbyteArray f_NewByteArray(JNIEnv *e, jsize n) {
    (void)e;
    if (fail_new) { strcpy(pending, "java/lang/OutOfMemoryError"); return NULL; }
    arr_t *x = malloc(sizeof *x);
    x->len = n; x->elem = 1; x->data = calloc((size_t)n + 1, 1);
    __sync_fetch_and_add(&live_new, 1);
    return (jbyteArray)x;
}
static void f_SetByteArrayRegion(JNIEnv *e, jbyteArray a, jsize s, jsize l, const jbyte *b) {
    (void)e;
    arr_t *x = (arr_t *)a;
    if (s < 0 || l < 0 || s + l > x->len) { fprintf(stderr, "SetByteArrayRegion out of bounds %d+%d>%d\n", s, l, x->len); abort(); }
    memcpy((char *)x->data + s, b, (size_t)l);
}
static void f_SetIntArrayRegion(JNIEnv *e, jintArray a, jsize s, jsize l, const jint *b) {
    (void)e;
    arr_t *x = (arr_t *)a;
    if (s < 0 || l < 0 || s + l > x->len) { fprintf(stderr, "SetIntArrayRegion out of bounds\n"); abort(); }
    memcpy((jint *)x->data + s, b, (size_t)l * sizeof(jint));
}
static jclass f_FindClass(JNIEnv *e, const char *n) { (void)e; return (jclass)strdup(n); }
static jint f_ThrowNew(JNIEnv *e, jclass c, const char *m) {
    (void)e;
    if (pending[0]) { fprintf(stderr, "ThrowNew while an exception is already pending (%s)\n", pending); abort(); }
    strncpy(pending, (const char *)c, sizeof pending - 1);
    strncpy(pending_msg, m, sizeof pending_msg - 1);
    return 0;
}
static void f_DeleteLocalRef(JNIEnv *e, jobject o) { (void)e; free(o); }

/* Strings are arr_t of plain ASCII; an object array is an arr_t of arr_t pointers, handed out as fresh local references. */
static jsize f_GetStringLength(JNIEnv *e, jstring s) { (void)e; return ((arr_t *)s)->len; }
static void f_GetStringUTFRegion(JNIEnv *e, jstring s, jsize at, jsize n, char *out) { (void)e; memcpy(out, (char *)((arr_t *)s)->data + at, (size_t)n); }
static jobject f_GetObjectArrayElement(JNIEnv *e, jobjectArray a, jsize i) {
    (void)e;
    arr_t *x = ((arr_t **)((arr_t *)a)->data)[i];
    if (!x) return NULL;
    arr_t *ref = malloc(sizeof *ref);
    *ref = *x;
    return (jobject)ref;
}
static jboolean f_ExceptionCheck(JNIEnv *e) { (void)e; return pending[0] ? JNI_TRUE : JNI_FALSE; }

static struct JNINativeInterface fake;
static const struct JNINativeInterface *fake_p = &fake;
static JNIEnv *env = (JNIEnv *)&fake_p;

static void init_env(void) {
    memset(&fake, 0, sizeof fake);
    fake.GetArrayLength = f_GetArrayLength;
    fake.GetByteArrayElements = f_GetByteArrayElements;
    fake.ReleaseByteArrayElements = f_ReleaseByteArrayElements;
    fake.NewByteArray = f_NewByteArray;
    fake.SetByteArrayRegion = f_SetByteArrayRegion;
    fake.SetIntArrayRegion = f_SetIntArrayRegion;
    fake.FindClass = f_FindClass;
    fake.ThrowNew = f_ThrowNew;
    fake.DeleteLocalRef = f_DeleteLocalRef;
    fake.GetStringLength = f_GetStringLength;
    fake.GetStringUTFLength = f_GetStringLength;
    fake.GetStringUTFRegion = f_GetStringUTFRegion;
    fake.GetObjectArrayElement = f_GetObjectArrayElement;
    fake.ExceptionCheck = f_ExceptionCheck;
}

static arr_t *mk(int len, int elem, const void *src) {
    arr_t *x = malloc(sizeof *x);
    x->len = len; x->elem = elem; x->data = malloc((size_t)len * (size_t)elem + 1);
    if (src) memcpy(x->data, src, (size_t)len * (size_t)elem); else memset(x->data, 0, (size_t)len * (size_t)elem);
    return x;
}
static void del(arr_t *x) { free(x->data); free(x); }

static int fails;
static void check(int ok, const char *what) { printf("%s %s\n", ok ? "PASS" : "FAIL", what); if (!ok) fails++; }
static void clear_pending(void) { pending[0] = pending_msg[0] = 0; }

#define RESET() Java_com_barelybooting_rip_NativeRip_reset(env, NULL)
#define FEED(a) Java_com_barelybooting_rip_NativeRip_feed(env, NULL, (jbyteArray)(a))
#define DRAIN() Java_com_barelybooting_rip_NativeRip_drain(env, NULL)

static void feed_str(const char *s, size_t n) { arr_t *a = mk((int)n, 1, s); FEED(a); del(a); }

/* Drain and return the TX length, freeing the array. -1 = NULL result. */
static int drain_len(void) {
    jbyteArray r = DRAIN();
    if (!r) return -1;
    int n = ((arr_t *)r)->len;
    del((arr_t *)r);
    __sync_fetch_and_sub(&live_new, 1);
    return n;
}

#define QUERY "!|1F000000absent.icn\r\n"   /* a file query: the protocol reply is "0\r", 2 bytes */

static volatile int stop_threads;
static volatile long fed_units;
static void *feeder(void *u) {
    (void)u;
    for (int i = 0; i < 30000 && !stop_threads; i++) { feed_str(QUERY, sizeof QUERY - 1); __sync_fetch_and_add(&fed_units, 1); }
    return NULL;
}
static volatile long drained_bytes;
static void *drainer(void *u) {
    (void)u;
    while (!stop_threads) { int n = drain_len(); if (n > 0) __sync_fetch_and_add(&drained_bytes, n); }
    return NULL;
}
static void *snapper(void *u) {
    (void)u;
    arr_t *px = mk(W * H, 4, NULL);
    while (!stop_threads) { Java_com_barelybooting_rip_NativeRip_snapshot(env, NULL, (jintArray)px); Java_com_barelybooting_rip_NativeRip_tap(env, NULL, 10, 10); }
    del(px);
    return NULL;
}

/* 6. The user's own fonts and icons (issue #6): codes, the swap of the whole set, and what a bad call leaves behind. */
static void user_files(void) {
    #define CHECK_FILE(n, d) Java_com_barelybooting_rip_NativeRip_checkUserFile(env, NULL, (jstring)(n), (jbyteArray)(d))
    #define SET_FILES(n, d) Java_com_barelybooting_rip_NativeRip_setUserFiles(env, NULL, (jobjectArray)(n), (jobjectArray)(d))
    static const char red[] = "\x07\0\x07\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0" "\0\xFF\0\0";
    static const char ask[] = "!|*|1I000000000OWN\r\n";
    static jint shot[W * H];
    arr_t out = {W * H, 4, shot};
    arr_t *name = mk(7, 1, "OWN.ICN"), *data = mk(36, 1, red), *cut = mk(35, 1, red), *none = mk(0, 1, NULL);
    arr_t *big = mk(131073, 1, NULL), *longname = mk(200, 1, NULL), *path = mk(10, 1, "../OWN.ICN");
    memset(longname->data, 'A', 200);
    check(CHECK_FILE(name, data) == 0 && CHECK_FILE(name, cut) == 4 && CHECK_FILE(name, none) == 3 && CHECK_FILE(name, big) == 3, "checkUserFile answers with the parser's code");
    check(CHECK_FILE(longname, data) == 1 && CHECK_FILE(path, data) == 1 && CHECK_FILE(NULL, data) == 1 && CHECK_FILE(name, NULL) == 1 && !pending[0], "a bad name or a null is refused without an exception");
    arr_t *n2[2] = {name, name}, *d2[2] = {cut, data};
    arr_t *names = mk(2, sizeof(void *), n2), *files = mk(2, sizeof(void *), d2), *one = mk(1, sizeof(void *), d2);
    long g0 = n_gets, r0 = n_releases;
    #define PIXEL() (RESET(), feed_str(ask, sizeof ask - 1), Java_com_barelybooting_rip_NativeRip_snapshot(env, NULL, (jintArray)&out), (unsigned)shot[W + 1] & 0xffffff)
    const unsigned before = PIXEL();
    check(SET_FILES(names, files) == 1, "setUserFiles counts the good file and drops the bad one");
    check((PIXEL() >> 16) > 0x80 && PIXEL() != before, "the file is used and outlives reset()");
    check(SET_FILES(names, NULL) == 0 && strcmp(pending, "java/lang/NullPointerException") == 0, "setUserFiles(null) raises NullPointerException");
    clear_pending();
    check(SET_FILES(names, one) == 0 && strcmp(pending, "java/lang/IllegalArgumentException") == 0, "names and files of different length raise IllegalArgumentException");
    clear_pending();
    check(PIXEL() != before, "a refused call leaves the set alone");
    fail_get = 1;
    check(SET_FILES(names, files) == 0 && strcmp(pending, "java/lang/OutOfMemoryError") == 0, "no memory stops the loop with the VM's exception pending");
    fail_get = 0; clear_pending();
    names->len = files->len = 0;
    check(SET_FILES(names, files) == 0 && PIXEL() == before, "an empty set brings the stand-ins back");
    check(n_gets - g0 == n_releases - r0, "every Get of a file is released");
    del(name); del(data); del(cut); del(none); del(big); del(longname); del(path); del(names); del(files); del(one);
}

int main(void) {
    init_env();

    /* 1. Use before the first reset(): ignored, no crash. */
    arr_t *a = mk(5, 1, "hello");
    FEED(a); del(a);
    check(drain_len() == -1 && !pending[0], "feed/drain before reset are ignored without a crash or an exception");
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, 5, 5);
    check(Java_com_barelybooting_rip_NativeRip_unsupported(env, NULL) == JNI_FALSE, "unsupported() before reset is false");

    RESET();

    /* 2. Null and wrong-size arguments raise an exception and touch nothing. */
    FEED(NULL);
    check(strcmp(pending, "java/lang/NullPointerException") == 0, "feed(null) raises NullPointerException");
    clear_pending();
    Java_com_barelybooting_rip_NativeRip_snapshot(env, NULL, NULL);
    check(strcmp(pending, "java/lang/NullPointerException") == 0, "snapshot(null) raises NullPointerException");
    clear_pending();
    arr_t *shortarr = mk(100, 4, NULL);
    memset(shortarr->data, 0x5a, 400);
    Java_com_barelybooting_rip_NativeRip_snapshot(env, NULL, (jintArray)shortarr);
    check(strcmp(pending, "java/lang/IllegalArgumentException") == 0 && ((uint8_t *)shortarr->data)[0] == 0x5a, "snapshot with a short array raises IllegalArgumentException and writes nothing");
    clear_pending(); del(shortarr);

    /* 3. Get/Release pairing, empty input, allocation failure. */
    long g0 = n_gets, r0 = n_releases;
    arr_t *empty = mk(0, 1, NULL);
    FEED(empty); del(empty);
    check(n_gets == g0 && n_releases == r0 && !pending[0], "empty input takes no elements and raises nothing");
    fail_get = 1;
    arr_t *x = mk(10, 1, "0123456789");
    FEED(x); del(x);
    check(strcmp(pending, "java/lang/OutOfMemoryError") == 0 && n_gets == g0 && n_releases == r0, "GetByteArrayElements failure returns with the VM's exception left pending and no release");
    fail_get = 0; clear_pending();
    feed_str(QUERY, sizeof QUERY - 1);
    check(n_gets == g0 + 1 && n_releases == r0 + 1, "every successful Get is matched by one Release (JNI_ABORT)");

    /* 4. drain returns exactly the TX bytes, within bounds, then NULL. */
    int n = drain_len();
    check(n == 2, "a file query is answered by exactly 2 bytes");
    check(drain_len() == -1, "a second drain returns NULL (nothing to send)");
    fail_new = 1;
    feed_str(QUERY, sizeof QUERY - 1);
    jbyteArray r = DRAIN();
    check(r == NULL && strcmp(pending, "java/lang/OutOfMemoryError") == 0, "NewByteArray failure returns NULL with the VM's exception pending");
    fail_new = 0; clear_pending();
    check(drain_len() == -1, "after a failed drain the TX buffer was cleared (no stale replay)");

    /* 5. Overflow: reply volume beyond the 64 KiB buffer is reported once, then the buffer works again. */
    {
        size_t unit = sizeof QUERY - 1, count = 40000, len = unit * count;
        char *big = malloc(len);
        for (size_t i = 0; i < count; i++) memcpy(big + i * unit, QUERY, unit);
        arr_t *b = mk((int)len, 1, big);
        FEED(b); del(b); free(big);
        jbyteArray o = DRAIN();
        check(o == NULL && strcmp(pending, "java/lang/IllegalStateException") == 0, "reply overflow raises IllegalStateException from drain");
        clear_pending();
        check(drain_len() == -1, "overflow flag and buffer are cleared by the throwing drain");
        feed_str(QUERY, sizeof QUERY - 1);
        check(drain_len() == 2, "replies work again after an overflow");
    }

    /* 6. Detect probe reaches no reply from the renderer (task 1 through the real bridge). */
    RESET();
    feed_str("\x1b[!", 3);
    feed_str("!|*|$\\\n\x1b[!", 10);
    check(drain_len() == -1, "ESC[! produces no outbound bytes from the bridge");
    check(Java_com_barelybooting_rip_NativeRip_skippedRows(env, NULL) == 0, "skippedRows() is 0 after ordinary input");

    /* 7. Repeated reset, tap bounds, snapshot content. */
    for (int i = 0; i < 200; i++) { RESET(); feed_str("!|c0F|R0A0AHA90\r\n", 17); }
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, -1, 5);
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, 5, -1);
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, W, 5);
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, 5, H);
    Java_com_barelybooting_rip_NativeRip_tap(env, NULL, 2147483647, -2147483647 - 1);
    arr_t *px = mk(W * H, 4, NULL);
    Java_com_barelybooting_rip_NativeRip_snapshot(env, NULL, (jintArray)px);
    check(((uint32_t *)px->data)[0] >> 24 == 0xff && !pending[0], "reset/tap at the bounds and int extremes/snapshot do not crash; pixels are opaque");
    del(px);

    /* 8. Large input (not truncated by a jsize or size_t conversion): 8 MB of text lines, no crash. */
    RESET();
    {
        size_t len = 8u << 20;
        char *big = malloc(len);
        memset(big, 'a', len);
        for (size_t i = 79; i < len; i += 80) big[i] = '\n';
        arr_t *b = mk((int)len, 1, big);
        FEED(b); del(b); free(big);
        check(!pending[0], "an 8 MiB feed completes without an exception");
    }

    /* 9. Threads: feeder + drainer + snapshot/tap on one session. Every reply byte must arrive exactly once. */
    RESET();
    clear_pending();
    pthread_t t1, t2, t3, t4;
    fed_units = 0; drained_bytes = 0; stop_threads = 0;
    pthread_create(&t1, NULL, feeder, NULL);
    pthread_create(&t2, NULL, drainer, NULL);
    pthread_create(&t3, NULL, snapper, NULL);
    pthread_create(&t4, NULL, drainer, NULL);
    pthread_join(t1, NULL);
    stop_threads = 1;
    pthread_join(t2, NULL); pthread_join(t3, NULL); pthread_join(t4, NULL);
    {
        int tail = drain_len();
        long total = drained_bytes + (tail > 0 ? tail : 0);
        char msg[160];
        snprintf(msg, sizeof msg, "threads: %ld queries fed, %ld reply bytes expected, %ld received", fed_units, fed_units * 2, total);
        check(total == fed_units * 2, msg);
    }

    user_files();
    printf("bridge_host_test fails=%d\n", fails);
    return fails ? 1 : 0;
}
