/* Both-ways drive for objsize_check.h: build with -include objsize_check.h -O1.
 * `objsize_selftest ok` must exit 0; `objsize_selftest bad` must abort with M6-OBJSIZE (an intra-struct
 * overflow that ASan alone does not report, because it stays inside the allocation). */
#include <string.h>
#include <stdlib.h>
struct S { char a[8]; char b[8]; };
int main(int argc, char **argv) {
    struct S *s = malloc(sizeof *s);
    size_t n = argc > 1 && argv[1][0] == 'b' ? 12 : 8;
    memset(s, 0, sizeof *s);
    memcpy(s->a, "AAAAAAAAAAAAAAAA", n);
    free(s);
    return 0;
}
