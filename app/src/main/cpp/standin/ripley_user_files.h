/* ripley_user_files.h -- fonts (.CHR) and icons (.ICN, .MSK, .HIC) the user brought along (issue #6).
 *
 * RIPley ships none of these files. The user picks files of their own; Kotlin keeps them in app-private storage and
 * hands the bytes over here. The code is in ripley_user_files_impl.h, which RIPlib's ripscrip.c includes, so every
 * build that has the renderer has the same parser.
 *
 * Not thread safe: bridge.c calls these under its lock, like everything else that touches the renderer. */
#ifndef RIPLEY_USER_FILES_H
#define RIPLEY_USER_FILES_H

#include <stdint.h>

#define RIPLEY_UF_MAX_FILE  131072          /* one file; a full-screen icon is 112006 bytes */
#define RIPLEY_UF_MAX_TOTAL (3 * 1024 * 1024)
#define RIPLEY_UF_MAX_ICONS 512

/* Results. RipFiles.kt has the same numbers. */
enum {
    RIPLEY_UF_OK = 0,
    RIPLEY_UF_NAME = 1,      /* not NAME.CHR, .ICN, .MSK or .HIC with a DOS name of 1 to 8 characters */
    RIPLEY_UF_FONT = 2,      /* a .CHR name RIPscrip has no font number for */
    RIPLEY_UF_SIZE = 3,      /* empty, or larger than RIPLEY_UF_MAX_FILE */
    RIPLEY_UF_DAMAGED = 4,   /* the contents are not what the name says */
    RIPLEY_UF_FULL = 5       /* over the total size or number of icons, or no memory */
};

/* Would this file be accepted? Stores nothing. `name` is NUL-terminated. */
int ripley_user_file_check(const char *name, const uint8_t *data, int size);
/* Checks and stores a copy, replacing a file of the same name. */
int ripley_user_file_add(const char *name, const uint8_t *data, int size);
/* Back to the stand-ins. */
void ripley_user_files_clear(void);

#endif
