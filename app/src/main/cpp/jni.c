// JNI bindings for com.pietro.aereiradar.Receiver
#include <jni.h>
#include <android/log.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
#include "core.h"

#define JNI(ret, name) JNIEXPORT ret JNICALL Java_com_pietro_aereiradar_Receiver_##name

#define LOG_LIMIT (256 * 1024)

static pthread_mutex_t log_lock = PTHREAD_MUTEX_INITIALIZER;
static char log_path[512];

// The system log is overwritten within a minute on a busy phone: keep our own copy, at most two files of LOG_LIMIT.
static void log_to_file(const char *line)
{
    pthread_mutex_lock(&log_lock);
    FILE *f = log_path[0] ? fopen(log_path, "a") : NULL;
    if (f) {
        char when[32];
        struct tm tm;
        time_t now = time(NULL);
        localtime_r(&now, &tm);
        strftime(when, sizeof when, "%m-%d %H:%M:%S", &tm);
        fprintf(f, "%s %s%s", when, line, strchr(line, '\n') ? "" : "\n");
        long size = ftell(f);
        fclose(f);
        if (size > LOG_LIMIT) {
            char old[520];
            snprintf(old, sizeof old, "%s.old", log_path);
            rename(log_path, old);
        }
    }
    pthread_mutex_unlock(&log_lock);
}

// librtlsdr and dump1090 report on stderr: forward it to logcat and to our file.
static void *stderr_pump(void *arg)
{
    FILE *f = fdopen((int)(intptr_t)arg, "r");
    char line[512];
    while (f && fgets(line, sizeof line, f)) {
        __android_log_write(ANDROID_LOG_INFO, "AereiRadar", line);
        log_to_file(line);
    }
    return NULL;
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void)vm; (void)reserved;
    int p[2];
    pthread_t t;
    if (pipe(p) == 0 && dup2(p[1], STDERR_FILENO) >= 0) {
        setvbuf(stderr, NULL, _IOLBF, 0);
        if (pthread_create(&t, NULL, stderr_pump, (void *)(intptr_t)p[0]) == 0) pthread_detach(t);
    }
    return JNI_VERSION_1_6;
}

JNI(jint, nativeStart)(JNIEnv *env, jobject self, jint fd) { (void)env; (void)self; return core_start_fd(fd); }

JNI(jint, nativeStartFile)(JNIEnv *env, jobject self, jstring path)
{
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return -1;
    int r = core_start_file(p, true);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return r;
}

JNI(void, nativeLogFile)(JNIEnv *env, jobject self, jstring path)
{
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return;
    pthread_mutex_lock(&log_lock);
    snprintf(log_path, sizeof log_path, "%s", p);
    pthread_mutex_unlock(&log_lock);
    (*env)->ReleaseStringUTFChars(env, path, p);
}

JNI(void, nativeLog)(JNIEnv *env, jobject self, jstring text)
{
    (void)self;
    const char *p = (*env)->GetStringUTFChars(env, text, NULL);
    if (!p) return;
    fprintf(stderr, "%s\n", p);
    (*env)->ReleaseStringUTFChars(env, text, p);
}

JNI(void, nativeStop)(JNIEnv *env, jobject self) { (void)env; (void)self; core_stop(); }

JNI(void, nativeSetPosition)(JNIEnv *env, jobject self, jdouble lat, jdouble lon)
{
    (void)env; (void)self;
    core_set_position(lat, lon);
}

JNI(jstring, nativeError)(JNIEnv *env, jobject self) { (void)self; return (*env)->NewStringUTF(env, core_error()); }

JNI(jstring, nativeSnapshot)(JNIEnv *env, jobject self)
{
    (void)self;
    char *s = core_snapshot();
    jstring r = (*env)->NewStringUTF(env, s ? s : "{}");
    free(s);
    return r;
}
