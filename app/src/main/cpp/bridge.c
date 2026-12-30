#include <jni.h>
#include <stdint.h>
#include <stdbool.h>
#include <string.h>
#include <pthread.h>
#include "drawing.h"
#include "ripscrip.h"
#include "feed_core.h"
#include "palette_expand.h"
#include "standin/ripley_user_files.h"
#define W 640
#define H 400
/*
 * Threading and lifetime (sec-chain, docs/SEC-CHAIN-STATUS.md). There is one native session, held in the statics
 * below; NativeRip is a Kotlin object and passes no handle, so "use after close" cannot happen across sessions:
 * reset() rewinds the one state. Kotlin serialises every call under SessionViewModel.engine. As defence in depth
 * every entry point also takes `lock`, so a caller that forgets the engine lock gets serialised calls instead of a
 * data race on fb / tx / the parser. Each entry point takes the lock once and never calls another, so a plain
 * (non-recursive) mutex is enough. Nothing here blocks while holding it except feed_bytes (bounded by the F2 cap).
 * Calls before the first reset() are ignored (the statics are zeroed, which is not a usable parser state).
 */
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static bool ready;
static uint8_t fb[W*H];
static uint16_t palette[256];
static jint pixels[W*H];
static rip_state_t state;
static comp_context_t ctx;
static unsigned char tx[65536];
static int txlen, overflow;
void palette_write_rgb565(uint8_t i,uint16_t v){palette[i]=v;}
uint16_t palette_read_rgb565(uint8_t i){return palette[i];}
void riplib_host_tx(const char *buf,int len){if(len<0||len>(int)sizeof(tx)-txlen){overflow=1;return;} memcpy(tx+txlen,buf,len);txlen+=len;}
#define JNI_FN(name) Java_com_barelybooting_rip_NativeRip_##name
static void throw_new(JNIEnv *e,const char *cls,const char *msg){
    jclass ex=(*e)->FindClass(e,cls);
    if(ex){(*e)->ThrowNew(e,ex,msg);(*e)->DeleteLocalRef(e,ex);}
    /* FindClass failing leaves its own pending exception (NoClassDefFoundError); that is reported instead. */
}
JNIEXPORT void JNICALL JNI_FN(reset)(JNIEnv *e,jclass c){
    (void)e;(void)c;
    pthread_mutex_lock(&lock);
    memset(fb,0,sizeof fb); memset(palette,0,sizeof palette); txlen=overflow=0;
    feed_begin(&state,&ctx,fb);
    ready=true;
    pthread_mutex_unlock(&lock);
}
JNIEXPORT void JNICALL JNI_FN(feed)(JNIEnv *e,jclass c,jbyteArray bytes){
    /* The split into pieces lives in feed_bytes(), shared with the host harness. Oversized input
       used to be dropped silently, which left the frame blank (see docs/M3-ROOT-CAUSE.md).
       The array is read in place (no copy into a fixed stack buffer), so no jsize offset arithmetic
       is needed here. On allocation failure a Java exception is already pending: return. */
    (void)c;
    if(!bytes){throw_new(e,"java/lang/NullPointerException","bytes");return;}
    jsize n=(*e)->GetArrayLength(e,bytes);
    if(n<=0)return;
    jbyte *data=(*e)->GetByteArrayElements(e,bytes,NULL);
    if(!data)return;
    pthread_mutex_lock(&lock);
    if(ready)feed_bytes(&state,&ctx,(const uint8_t *)data,(size_t)n);
    pthread_mutex_unlock(&lock);
    (*e)->ReleaseByteArrayElements(e,bytes,data,JNI_ABORT);
}
/*
 * riplib retires a non-toggle mouse region after its first click (r->active=false, "one-shot"). Real RIP terminals keep
 * a button live until the scene replaces it, and a BBS that does not redraw after a command (paging, a menu that stays)
 * would be dead to a second tap. Re-arm every region the click retired, except when a radio group is on screen, where
 * riplib's deselect-the-others logic uses the same flag.
 */
/*
 * RIPscrip writes control keys in host commands as ^A..^Z (^M is Enter). riplib forwards the command text verbatim, so a
 * board whose button says "R^M" received the two characters and answered "Invalid command". Expand the bytes this click
 * appended to the transmit buffer (only those: query responses elsewhere may carry a literal caret). A caret that is not
 * followed by @..Z or a..z stays as it is.
 */
static void expand_caret(int from){
    int w=from;
    for(int r=from;r<txlen;r++){
        unsigned char ch=tx[r];
        if(ch=='^'&&r+1<txlen){
            unsigned char n=tx[r+1];
            if((n>='@'&&n<='Z')||(n>='a'&&n<='z')){tx[w++]=(unsigned char)(n&0x1f);r++;continue;}
        }
        tx[w++]=ch;
    }
    txlen=w;
}
static void tap_keep_live(int x,int y){
    uint8_t was[RIP_MAX_MOUSE_REGIONS];
    int n=state.num_mouse_regions; if(n>RIP_MAX_MOUSE_REGIONS)n=RIP_MAX_MOUSE_REGIONS;
    int radio=0;
    for(int i=0;i<n;i++){was[i]=state.mouse_regions[i].active?1:0; if(state.mouse_regions[i].flags&RIP_MF_RADIO)radio=1;}
    int tx0=txlen;
    rip_mouse_event_state(&state,x,y,true);
    /* riplib ends every host command with a CR of its own. RIPterm (1.54 and 2.30, measured) sends the command as it
     * stands, with Enter only where it says ^M; an added Enter would answer the board's next prompt with an empty line. */
    if(txlen>tx0&&tx[txlen-1]=='\r')txlen--;
    expand_caret(tx0);
    if(radio)return;
    for(int i=0;i<n;i++){
        rip_mouse_region_t *r=&state.mouse_regions[i];
        if(was[i]&&!r->active&&!(r->flags&RIP_MF_TOGGLE))r->active=true;
    }
}
JNIEXPORT void JNICALL JNI_FN(tap)(JNIEnv *e,jclass c,jint x,jint y){
    (void)e;(void)c;
    pthread_mutex_lock(&lock);
    if(ready&&x>=0&&x<W&&y>=0&&y<H)tap_keep_live(x,y);
    pthread_mutex_unlock(&lock);
}
JNIEXPORT void JNICALL JNI_FN(snapshot)(JNIEnv *e,jclass c,jintArray dst){
    (void)c;
    if(!dst){throw_new(e,"java/lang/NullPointerException","dst");return;}
    if((*e)->GetArrayLength(e,dst)!=W*H){throw_new(e,"java/lang/IllegalArgumentException","snapshot array must hold 640*400 ints");return;}
    pthread_mutex_lock(&lock);
    for(int i=0;i<W*H;i++)pixels[i]=(jint)(0xff000000u|ripley_rgb565_to_rgb888(palette[fb[i]]));
    (*e)->SetIntArrayRegion(e,dst,0,W*H,pixels);
    pthread_mutex_unlock(&lock);
}
JNIEXPORT jbyteArray JNICALL JNI_FN(drain)(JNIEnv *e,jclass c){
    (void)c;
    jbyteArray a=NULL;
    pthread_mutex_lock(&lock);
    if(overflow){
        txlen=overflow=0;
        pthread_mutex_unlock(&lock);
        throw_new(e,"java/lang/IllegalStateException","RIP response overflow");
        return NULL;
    }
    int n=txlen;
    txlen=0;
    if(n>0){
        a=(*e)->NewByteArray(e,n);
        if(a)(*e)->SetByteArrayRegion(e,a,0,n,(const jbyte*)tx);
    }
    pthread_mutex_unlock(&lock);
    return a;
}
JNIEXPORT jboolean JNICALL JNI_FN(unsupported)(JNIEnv *e,jclass c){
    (void)e;(void)c;
    pthread_mutex_lock(&lock);
    jboolean r=ready&&state.coord_size_unsupported?JNI_TRUE:JNI_FALSE;
    pthread_mutex_unlock(&lock);
    return r;
}
/* Pie-fill rows skipped by the work budget (feed_core.h) since the last reset(). 0 for every legitimate stream; input bytes are never dropped. */
JNIEXPORT jlong JNICALL JNI_FN(skippedRows)(JNIEnv *e,jclass c){
    (void)e;(void)c;
    pthread_mutex_lock(&lock);
    jlong r=(jlong)feed_skipped_rows();
    pthread_mutex_unlock(&lock);
    return r;
}
/*
 * The user's own fonts and icons (issue #6, standin/ripley_user_files.h). The files come from the picker, so they are
 * untrusted: every check is in ripley_user_file_check(), and a file it refuses is never stored. They outlive reset().
 */
static bool user_file_name(JNIEnv *e,jstring name,char out[64]){
    out[0]=0;
    if(!name)return false;
    jsize u=(*e)->GetStringUTFLength(e,name);
    if(u<1||u>=64)return false;
    (*e)->GetStringUTFRegion(e,name,0,(*e)->GetStringLength(e,name),out);
    out[u]=0;
    return true;
}
/* The RIPLEY_UF_* code for one file; stores it when `keep`. The size is looked at before any byte is copied. */
static int user_file(JNIEnv *e,jstring name,jbyteArray bytes,bool keep){
    char n[64];
    if(!bytes||!user_file_name(e,name,n))return RIPLEY_UF_NAME;
    jsize len=(*e)->GetArrayLength(e,bytes);
    if(len<1||len>RIPLEY_UF_MAX_FILE)return RIPLEY_UF_SIZE;
    jbyte *data=(*e)->GetByteArrayElements(e,bytes,NULL);
    if(!data)return RIPLEY_UF_FULL;
    int r=keep?ripley_user_file_add(n,(const uint8_t *)data,(int)len):ripley_user_file_check(n,(const uint8_t *)data,(int)len);
    (*e)->ReleaseByteArrayElements(e,bytes,data,JNI_ABORT);
    return r;
}
JNIEXPORT jint JNICALL JNI_FN(checkUserFile)(JNIEnv *e,jclass c,jstring name,jbyteArray bytes){
    (void)c;
    pthread_mutex_lock(&lock);
    int r=user_file(e,name,bytes,false);
    pthread_mutex_unlock(&lock);
    return r;
}
/* Replaces the whole set in one step, so a frame never sees half of it. Returns how many files are in use. */
JNIEXPORT jint JNICALL JNI_FN(setUserFiles)(JNIEnv *e,jclass c,jobjectArray names,jobjectArray files){
    (void)c;
    if(!names||!files){throw_new(e,"java/lang/NullPointerException","names and files");return 0;}
    jsize n=(*e)->GetArrayLength(e,names);
    if((*e)->GetArrayLength(e,files)!=n){throw_new(e,"java/lang/IllegalArgumentException","one name for each file");return 0;}
    int used=0;
    pthread_mutex_lock(&lock);
    ripley_user_files_clear();
    for(jsize i=0;i<n&&i<RIPLEY_UF_MAX_ICONS+16;i++){
        jstring name=(jstring)(*e)->GetObjectArrayElement(e,names,i);
        jbyteArray data=(jbyteArray)(*e)->GetObjectArrayElement(e,files,i);
        if(user_file(e,name,data,true)==RIPLEY_UF_OK)used++;
        if(name)(*e)->DeleteLocalRef(e,name);
        if(data)(*e)->DeleteLocalRef(e,data);
        if((*e)->ExceptionCheck(e))break;
    }
    pthread_mutex_unlock(&lock);
    return used;
}
