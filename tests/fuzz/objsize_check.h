/* Forced include for the M6 sanitizer build (clang only): intra-object overflow check.
 *
 * ASan sees only the whole allocation. RIPlib keeps its parser state, command buffer, variable tables
 * and mouse regions in ONE struct (rip_state_t), so a memcpy that runs past one member into the next is
 * invisible to ASan. __builtin_object_size(dst, 1) gives the size of the closest enclosing member, so
 * these wrappers abort when a copy is longer than the member it targets. Needs -O1 or higher.
 * Driven both ways by objsize_selftest.c (expected: aborts) and by the clean fuzz runs (expected: silent).
 */
#ifndef M6_OBJSIZE_CHECK_H
#define M6_OBJSIZE_CHECK_H
#include <string.h>
#include <stdio.h>
#include <stdlib.h>
static inline void m6_objsize_fail(const char *what, unsigned long long n, unsigned long long have, const char *file, int line) {
    fprintf(stderr, "M6-OBJSIZE: %s of %llu bytes into a %llu-byte member at %s:%d\n", what, n, have, file, line);
    abort();
}
#define M6_CHK(what, d, n, call) ({ \
    size_t m6_o = __builtin_object_size((d), 1); size_t m6_n = (size_t)(n); \
    if (m6_o != (size_t)-1 && m6_n > m6_o) m6_objsize_fail(what, m6_n, m6_o, __FILE__, __LINE__); \
    call; })
#define memcpy(d, s, n)  M6_CHK("memcpy", d, n, memcpy((d), (s), (n)))
#define memmove(d, s, n) M6_CHK("memmove", d, n, memmove((d), (s), (n)))
#define memset(d, c, n)  M6_CHK("memset", d, n, memset((d), (c), (n)))
#define strcpy(d, s)    M6_CHK("strcpy", d, strlen(s) + 1, strcpy((d), (s)))
#endif
