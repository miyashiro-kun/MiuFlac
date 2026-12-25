#include <jni.h>
#include <stdlib.h>
#define MINIMP3_FLOAT_OUTPUT
#define MINIMP3_IMPLEMENTATION
#include "minimp3_ex.h"

JNIEXPORT jfloatArray JNICALL
Java_com_ian_miuflac_Decoder_decodeMp3(JNIEnv *env, jobject self, jbyteArray data, jintArray info) {
    jsize len = (*env)->GetArrayLength(env, data);
    jbyte *in = (*env)->GetByteArrayElements(env, data, NULL);
    mp3dec_t dec;
    mp3dec_file_info_t f = {0};
    int err = mp3dec_load_buf(&dec, (const uint8_t *)in, len, &f, NULL, NULL);
    (*env)->ReleaseByteArrayElements(env, data, in, JNI_ABORT);
    jfloatArray out = NULL;
    if (!err && f.samples > 0) {
        out = (*env)->NewFloatArray(env, (jsize)f.samples);
        if (out) {
            (*env)->SetFloatArrayRegion(env, out, 0, (jsize)f.samples, f.buffer);
            jint v[2] = {f.hz, f.channels};
            (*env)->SetIntArrayRegion(env, info, 0, 2, v);
        }
    }
    free(f.buffer);
    return out;
}
