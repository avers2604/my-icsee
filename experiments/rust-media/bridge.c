#include "MediaLab.h"
#include <stddef.h>

extern void pack_rgb(const jint *, jbyte *, size_t, size_t);
extern void encode_alaw(const jshort *, jbyte *);
extern void decode_alaw(const jbyte *, jshort *);
extern jint random_access(const jbyte *, size_t, jint);
extern size_t merge_units(const jlong *, size_t, const jlong *, size_t, jint *);

static void invalid(JNIEnv *env) {
    jclass cls = (*env)->FindClass(env, "java/lang/IllegalArgumentException");
    if (cls) (*env)->ThrowNew(env, cls, "Invalid media buffer");
}

// The private Java caller supplies a writable, non-aliased direct byte buffer.
// JNI calls and allocation stay outside the optional critical section.
JNIEXPORT void JNICALL Java_MediaLab_rgb(JNIEnv *env, jclass type, jintArray src,
                                         jobject dst, jint w, jint h, jboolean critical) {
    (void)type;
    if (!src || !dst || w < 1 || h < 1 || w > 320 || h > 320 ||
        (*env)->GetArrayLength(env, src) != w*h ||
        (*env)->GetDirectBufferCapacity(env, dst) != 320*320*3) {
        invalid(env);
        return;
    }
    jbyte *canvas = (*env)->GetDirectBufferAddress(env, dst);
    if (!canvas) {
        invalid(env);
        return;
    }
    jint *pixels = critical ? (*env)->GetPrimitiveArrayCritical(env, src, NULL)
                            : (*env)->GetIntArrayElements(env, src, NULL);
    if (!pixels) return;
    pack_rgb(pixels, canvas, (size_t)w, (size_t)h);
    if (critical) (*env)->ReleasePrimitiveArrayCritical(env, src, pixels, JNI_ABORT);
    else (*env)->ReleaseIntArrayElements(env, src, pixels, JNI_ABORT);
}

JNIEXPORT jbyteArray JNICALL Java_MediaLab_encode(JNIEnv *env, jclass type, jshortArray src) {
    (void)type;
    if (!src || (*env)->GetArrayLength(env, src) != 320) {
        invalid(env);
        return NULL;
    }
    jshort samples[320];
    jbyte encoded[320];
    (*env)->GetShortArrayRegion(env, src, 0, 320, samples);
    if ((*env)->ExceptionCheck(env)) return NULL;
    encode_alaw(samples, encoded);
    jbyteArray dst = (*env)->NewByteArray(env, 320);
    if (dst) (*env)->SetByteArrayRegion(env, dst, 0, 320, encoded);
    return dst;
}

JNIEXPORT jshortArray JNICALL Java_MediaLab_decode(JNIEnv *env, jclass type, jbyteArray src) {
    (void)type;
    if (!src || (*env)->GetArrayLength(env, src) != 320) {
        invalid(env);
        return NULL;
    }
    jbyte encoded[320];
    jshort samples[320];
    (*env)->GetByteArrayRegion(env, src, 0, 320, encoded);
    if ((*env)->ExceptionCheck(env)) return NULL;
    decode_alaw(encoded, samples);
    jshortArray dst = (*env)->NewShortArray(env, 320);
    if (dst) (*env)->SetShortArrayRegion(env, dst, 0, 320, samples);
    return dst;
}

JNIEXPORT jboolean JNICALL Java_MediaLab_key(JNIEnv *env, jclass type, jbyteArray src,
                                            jboolean hevc, jboolean critical) {
    (void)type;
    if (!src) {
        invalid(env);
        return JNI_FALSE;
    }
    jsize n = (*env)->GetArrayLength(env, src);
    if (n < 4) return JNI_FALSE;
    if (n > 2*1024*1024) {
        invalid(env);
        return JNI_FALSE;
    }
    jbyte *bytes = critical ? (*env)->GetPrimitiveArrayCritical(env, src, NULL)
                            : (*env)->GetByteArrayElements(env, src, NULL);
    if (!bytes) return JNI_FALSE;
    jint answer = random_access(bytes, (size_t)n, hevc);
    if (critical) (*env)->ReleasePrimitiveArrayCritical(env, src, bytes, JNI_ABORT);
    else (*env)->ReleaseByteArrayElements(env, src, bytes, JNI_ABORT);
    return answer ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jintArray JNICALL Java_MediaLab_merge(JNIEnv *env, jclass type,
                                               jlongArray video, jlongArray audio) {
    (void)type;
    if (!video || !audio) {
        invalid(env);
        return NULL;
    }
    jsize v = (*env)->GetArrayLength(env, video), a = (*env)->GetArrayLength(env, audio);
    if (v > 4096 || a > 4096 - v) {
        invalid(env);
        return NULL;
    }
    jlong times[4096];
    jint order[4096];
    if (v) (*env)->GetLongArrayRegion(env, video, 0, v, times);
    if ((*env)->ExceptionCheck(env)) return NULL;
    if (a) (*env)->GetLongArrayRegion(env, audio, 0, a, times + v);
    if ((*env)->ExceptionCheck(env)) return NULL;
    size_t count = merge_units(times, (size_t)v, times + v, (size_t)a, order);
    jintArray dst = (*env)->NewIntArray(env, (jsize)count);
    if (dst && count) (*env)->SetIntArrayRegion(env, dst, 0, (jsize)count, order);
    return dst;
}
