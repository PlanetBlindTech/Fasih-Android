#include <jni.h>

#include "unpack.h"

JNIEXPORT jint JNICALL
Java_org_pbt_fasih_NativeUnpacker_unpack(JNIEnv *env, jclass type, jobject data, jint size, jint part, jint fd) {
    (void) type;
    const uint8_t *bytes = (*env)->GetDirectBufferAddress(env, data);
    if (!bytes || size < 0 || (*env)->GetDirectBufferCapacity(env, data) < size) {
        return -1;
    }
    return fz_unpack(bytes, (size_t) size, part, fd);
}
