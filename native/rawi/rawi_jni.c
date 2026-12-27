/* JNI bridge of the Rawi diacritizer: org.pbt.fasih.RawiNative */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "rawi.h"

JNIEXPORT jlong JNICALL
Java_org_pbt_fasih_RawiNative_nativeOpen(JNIEnv *env, jclass clazz, jstring path, jint threads) {
    (void)clazz;
    if (!path) return 0;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) return 0;
    rawi *m = rawi_open(p, threads);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return (jlong)(intptr_t)m;
}

JNIEXPORT jint JNICALL
Java_org_pbt_fasih_RawiNative_nativeVocabSize(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env; (void)clazz;
    return (jint)rawi_vocab_size((const rawi *)(intptr_t)handle);
}

JNIEXPORT jint JNICALL
Java_org_pbt_fasih_RawiNative_nativeStops(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return (jint)rawi_stops();
}

JNIEXPORT void JNICALL
Java_org_pbt_fasih_RawiNative_nativeStop(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    rawi_stop();
}

/* Returns 0, 1 when it was stopped, or a negative error (see rawi_run_until; -4: the arrays are shorter than n). conf may
 * be null. */
JNIEXPORT jint JNICALL
Java_org_pbt_fasih_RawiNative_nativeRun(JNIEnv *env, jclass clazz, jlong handle, jlongArray ids, jint n,
                                        jintArray cls, jfloatArray conf, jint stops) {
    (void)clazz;
    rawi *m = (rawi *)(intptr_t)handle;
    if (!m || !ids || !cls || n < 0) return -1;
    if ((*env)->GetArrayLength(env, ids) < n || (*env)->GetArrayLength(env, cls) < n
        || (conf && (*env)->GetArrayLength(env, conf) < n)) return -4;
    if (n == 0) return 0;
    jlong *in = (*env)->GetLongArrayElements(env, ids, NULL);
    jint *out = (*env)->GetIntArrayElements(env, cls, NULL);
    jfloat *cf = conf ? (*env)->GetFloatArrayElements(env, conf, NULL) : NULL;
    int rc = -3;
    if (in && out && (!conf || cf)) {
        rc = rawi_run_until(m, (const int64_t *)in, (uint32_t)n, (int32_t *)out, (float *)cf, (int32_t)stops);
    }
    if (cf) (*env)->ReleaseFloatArrayElements(env, conf, cf, rc == 0 ? 0 : JNI_ABORT);
    if (out) (*env)->ReleaseIntArrayElements(env, cls, out, rc == 0 ? 0 : JNI_ABORT);
    if (in) (*env)->ReleaseLongArrayElements(env, ids, in, JNI_ABORT);
    return rc;
}

JNIEXPORT void JNICALL
Java_org_pbt_fasih_RawiNative_nativeClose(JNIEnv *env, jclass clazz, jlong handle) {
    (void)env; (void)clazz;
    rawi_close((rawi *)(intptr_t)handle);
}
