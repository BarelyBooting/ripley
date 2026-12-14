/* Test-only pthread subset over Win32, for building tests/sec with clang's MSVC target (ASan+UBSan), which has no
 * pthread.h. Covers only what bridge.c and tests/sec/bridge_host_test.c use. Not for the Android build. */
#ifndef SEC_PTHREAD_SHIM_H
#define SEC_PTHREAD_SHIM_H
#include <windows.h>
typedef SRWLOCK pthread_mutex_t;
#define PTHREAD_MUTEX_INITIALIZER SRWLOCK_INIT
static inline int pthread_mutex_lock(pthread_mutex_t *m) { AcquireSRWLockExclusive(m); return 0; }
static inline int pthread_mutex_unlock(pthread_mutex_t *m) { ReleaseSRWLockExclusive(m); return 0; }
typedef struct { HANDLE h; void *(*fn)(void *); void *arg; } pthread_t;
static DWORD WINAPI sec_pthread_tramp(LPVOID p) { pthread_t *t = (pthread_t *)p; t->fn(t->arg); return 0; }
static inline int pthread_create(pthread_t *t, void *attr, void *(*fn)(void *), void *arg) {
    (void)attr; t->fn = fn; t->arg = arg; t->h = CreateThread(NULL, 0, sec_pthread_tramp, t, 0, NULL); return t->h ? 0 : 1;
}
static inline int pthread_join(pthread_t t, void *r) { (void)r; WaitForSingleObject(t.h, INFINITE); CloseHandle(t.h); return 0; }
#endif
