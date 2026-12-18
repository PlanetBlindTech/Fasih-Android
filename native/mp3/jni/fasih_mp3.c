/*
 * Fasih for Android: MP3 for "Convert text to audio", through LAME's libmp3lame (LGPL; see lame/COPYING).
 * 16-bit mono PCM in, constant-bit-rate MP3 frames out; the Java side writes them to the file.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "lame.h"

JNIEXPORT jlong JNICALL
Java_org_pbt_fasih_Mp3Encoder_nativeOpen(JNIEnv *env, jclass cls, jint rate, jint kbps) {
    (void) env;
    (void) cls;
    lame_global_flags *gf = lame_init();
    if (gf == NULL) {
        return 0;
    }
    lame_set_num_channels(gf, 1);
    lame_set_mode(gf, MONO);
    lame_set_in_samplerate(gf, rate);
    lame_set_out_samplerate(gf, rate);
    lame_set_brate(gf, kbps);
    lame_set_VBR(gf, vbr_off);
    lame_set_quality(gf, 5);
    /* No Xing/Info frame: it could only be finished by rewriting the start of the file. */
    lame_set_bWriteVbrTag(gf, 0);
    if (lame_init_params(gf) < 0) {
        lame_close(gf);
        return 0;
    }
    return (jlong) (intptr_t) gf;
}

/* Encodes count samples; answers the bytes written into out, or a negative LAME error. */
JNIEXPORT jint JNICALL
Java_org_pbt_fasih_Mp3Encoder_nativeEncode(JNIEnv *env, jclass cls, jlong handle, jshortArray pcm, jint count,
                                          jbyteArray out) {
    (void) cls;
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf == NULL || count < 0) {
        return -100;
    }
    jsize pcmLen = (*env)->GetArrayLength(env, pcm);
    jsize outLen = (*env)->GetArrayLength(env, out);
    if (count > pcmLen) {
        return -101;
    }
    /* LAME's own bound for the output: 1.25 * samples + 7200. */
    if ((jlong) outLen < (jlong) count * 5 / 4 + 7200) {
        return -102;
    }
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    if (in == NULL || o == NULL) {
        if (in) (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
        if (o) (*env)->ReleaseByteArrayElements(env, out, o, JNI_ABORT);
        return -103;
    }
    int n = lame_encode_buffer(gf, in, in, count, (unsigned char *) o, outLen);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint JNICALL
Java_org_pbt_fasih_Mp3Encoder_nativeFlush(JNIEnv *env, jclass cls, jlong handle, jbyteArray out) {
    (void) cls;
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf == NULL) {
        return -100;
    }
    jsize outLen = (*env)->GetArrayLength(env, out);
    if (outLen < 7200) {
        return -102;
    }
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    if (o == NULL) {
        return -103;
    }
    int n = lame_encode_flush(gf, (unsigned char *) o, outLen);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT void JNICALL
Java_org_pbt_fasih_Mp3Encoder_nativeClose(JNIEnv *env, jclass cls, jlong handle) {
    (void) env;
    (void) cls;
    lame_global_flags *gf = (lame_global_flags *) (intptr_t) handle;
    if (gf != NULL) {
        lame_close(gf);
    }
}
