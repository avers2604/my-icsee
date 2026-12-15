#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define MAX_PACKED (1024 * 1024)
#define MAX_OUTPUT (2 * 1024 * 1024 + 4)

extern int32_t myicsee_hevc_frame(const uint8_t *input, size_t length, int32_t count,
                                 uint8_t *output, size_t capacity);

JNIEXPORT jbyteArray JNICALL Java_myicsee_core_HevcFrameNative_assemble(
        JNIEnv *env, jclass type, jbyteArray packed, jint count) {
    (void)type;
    if (packed == NULL || count < 1 || count > 64) return NULL;
    jsize length = (*env)->GetArrayLength(env, packed);
    if (length < 4 || length > MAX_PACKED) return NULL;
    uint8_t *input = malloc((size_t)length);
    if (input == NULL) return NULL;
    (*env)->GetByteArrayRegion(env, packed, 0, length, (jbyte *)input);
    if ((*env)->ExceptionCheck(env)) { free(input); return NULL; }
    // Payload bytes cannot exceed the input. Allow one start code per 256 NALs and timestamp.
    size_t capacity = (size_t)length + 4 + 4 * 256;
    if (capacity > MAX_OUTPUT) capacity = MAX_OUTPUT;
    uint8_t *output = calloc(capacity, 1);
    if (output == NULL) { free(input); return NULL; }
    int32_t written = myicsee_hevc_frame(input, (size_t)length, count, output, capacity);
    free(input);
    if (written <= 0 || (size_t)written > capacity) { free(output); return NULL; }
    jbyteArray result = (*env)->NewByteArray(env, (jsize)written);
    if (result != NULL && !(*env)->ExceptionCheck(env)) {
        (*env)->SetByteArrayRegion(env, result, 0, (jsize)written, (const jbyte *)output);
    }
    free(output);
    return (*env)->ExceptionCheck(env) ? NULL : result;
}
