#include <jni.h>
#include <lame.h>
#define FN(n) Java_com_ian_miuflac_Mp3_##n

JNIEXPORT jlong JNICALL FN(open)(JNIEnv *e, jobject o, jint rate, jint ch, jint kbps) {
    lame_t l = lame_init();
    lame_set_in_samplerate(l, rate);
    lame_set_num_channels(l, ch);
    lame_set_brate(l, kbps);
    lame_set_quality(l, 2);
    lame_set_bWriteVbrTag(l, 0);
    if (lame_init_params(l) < 0) { lame_close(l); return 0; }
    return (jlong)(intptr_t)l;
}
JNIEXPORT jint JNICALL FN(encode)(JNIEnv *e, jobject o, jlong h, jfloatArray left, jfloatArray right,
                                  jint off, jint n, jbyteArray out) {
    jfloat *a = (*e)->GetFloatArrayElements(e, left, NULL);
    jfloat *b = (*e)->GetFloatArrayElements(e, right, NULL);
    jbyte *d = (*e)->GetByteArrayElements(e, out, NULL);
    int r = lame_encode_buffer_ieee_float((lame_t)(intptr_t)h, a + off, b + off, n,
                                          (unsigned char *)d, (*e)->GetArrayLength(e, out));
    (*e)->ReleaseByteArrayElements(e, out, d, 0);
    (*e)->ReleaseFloatArrayElements(e, left, a, JNI_ABORT);
    (*e)->ReleaseFloatArrayElements(e, right, b, JNI_ABORT);
    return r;
}
JNIEXPORT jint JNICALL FN(flush)(JNIEnv *e, jobject o, jlong h, jbyteArray out) {
    jbyte *d = (*e)->GetByteArrayElements(e, out, NULL);
    int r = lame_encode_flush((lame_t)(intptr_t)h, (unsigned char *)d, (*e)->GetArrayLength(e, out));
    (*e)->ReleaseByteArrayElements(e, out, d, 0);
    lame_close((lame_t)(intptr_t)h);
    return r;
}
