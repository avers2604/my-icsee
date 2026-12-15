#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define MAX_PACKED (1024 * 1024)
#define MAX_COUNT 64
#define RECORD 16

extern int32_t myicsee_rtp_batch(const uint8_t *input, size_t length, int32_t count,
                                 int32_t pt, int64_t ssrc, uint8_t *output, size_t output_length);

JNIEXPORT jbyteArray JNICALL Java_myicsee_probe_BatchProbe_parseBatch(
        JNIEnv *env, jclass type, jbyteArray packed, jint count, jint pt, jlong ssrc) {
    (void)type;
    if (packed == NULL || count < 1 || count > MAX_COUNT) return NULL;
    jsize length = (*env)->GetArrayLength(env, packed);
    if (length < 4 || length > MAX_PACKED) return NULL;
    uint8_t *input = malloc((size_t)length);
    if (input == NULL) return NULL;
    (*env)->GetByteArrayRegion(env, packed, 0, length, (jbyte *)input);
    if ((*env)->ExceptionCheck(env)) { free(input); return NULL; }
    uint8_t output[MAX_COUNT * RECORD] = {0};
    size_t output_length = (size_t)count * RECORD;
    int32_t ok = myicsee_rtp_batch(input, (size_t)length, count, pt, ssrc, output, output_length);
    free(input);
    if (ok != 1) return NULL;
    jbyteArray result = (*env)->NewByteArray(env, (jsize)output_length);
    if (result == NULL || (*env)->ExceptionCheck(env)) return NULL;
    (*env)->SetByteArrayRegion(env, result, 0, (jsize)output_length, (const jbyte *)output);
    if ((*env)->ExceptionCheck(env)) return NULL;
    return result;
}
