#include <jni.h>
#include <stdint.h>
#include <stddef.h>
#include "opus.h"

#ifndef OPUS4J_EXPORT
#define OPUS4J_EXPORT JNIEXPORT
#endif

OPUS4J_EXPORT jstring JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_getVersionString(JNIEnv *env, jclass cls) {
    (void)cls;
    const char *ver = opus_get_version_string();
    return (*env)->NewStringUTF(env, ver != NULL ? ver : "");
}

OPUS4J_EXPORT jstring JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_strerror(JNIEnv *env, jclass cls, jint errorCode) {
    (void)cls;
    const char *msg = opus_strerror((int)errorCode);
    return (*env)->NewStringUTF(env, msg != NULL ? msg : "unknown error");
}

OPUS4J_EXPORT jlong JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_createEncoder(
        JNIEnv *env, jclass cls, jint sampleRate, jint channels, jint application, jintArray errorOut) {
    (void)cls;
    int err = OPUS_OK;
    OpusEncoder *enc = opus_encoder_create((opus_int32)sampleRate, (int)channels, (int)application, &err);
    if (errorOut != NULL) {
        jint jerr = (jint)err;
        (*env)->SetIntArrayRegion(env, errorOut, 0, 1, &jerr);
    }
    return (jlong)(intptr_t)enc;
}

OPUS4J_EXPORT void JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_destroyEncoder(JNIEnv *env, jclass cls, jlong encoder) {
    (void)env;
    (void)cls;
    if (encoder != 0) {
        opus_encoder_destroy((OpusEncoder *)(intptr_t)encoder);
    }
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encoderCtl(
        JNIEnv *env, jclass cls, jlong encoder, jint request, jint value) {
    (void)env;
    (void)cls;
    if (encoder == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_encoder_ctl((OpusEncoder *)(intptr_t)encoder, (int)request, (opus_int32)value);
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encoderCtlNoArg(
        JNIEnv *env, jclass cls, jlong encoder, jint request) {
    (void)env;
    (void)cls;
    if (encoder == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_encoder_ctl((OpusEncoder *)(intptr_t)encoder, (int)request);
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encoderCtlGet(
        JNIEnv *env, jclass cls, jlong encoder, jint request, jintArray outValue) {
    (void)cls;
    if (encoder == 0 || outValue == NULL) {
        return OPUS_BAD_ARG;
    }
    opus_int32 val = 0;
    int rc = opus_encoder_ctl((OpusEncoder *)(intptr_t)encoder, (int)request, &val);
    if (rc == OPUS_OK) {
        jint jval = (jint)val;
        (*env)->SetIntArrayRegion(env, outValue, 0, 1, &jval);
    }
    return (jint)rc;
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encodeAddress(
        JNIEnv *env, jclass cls, jlong encoder, jlong pcmAddr, jint frameSize, jlong outAddr, jint maxOutBytes) {
    (void)env;
    (void)cls;
    if (encoder == 0 || pcmAddr == 0 || outAddr == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_encode(
        (OpusEncoder *)(intptr_t)encoder,
        (const opus_int16 *)(intptr_t)pcmAddr,
        (int)frameSize,
        (unsigned char *)(intptr_t)outAddr,
        (opus_int32)maxOutBytes
    );
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encodeFloatAddress(
        JNIEnv *env, jclass cls, jlong encoder, jlong pcmAddr, jint frameSize, jlong outAddr, jint maxOutBytes) {
    (void)env;
    (void)cls;
    if (encoder == 0 || pcmAddr == 0 || outAddr == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_encode_float(
        (OpusEncoder *)(intptr_t)encoder,
        (const float *)(intptr_t)pcmAddr,
        (int)frameSize,
        (unsigned char *)(intptr_t)outAddr,
        (opus_int32)maxOutBytes
    );
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_encodeBuffer(
        JNIEnv *env, jclass cls,
        jlong encoder, jobject pcmBuf, jint pcmOffsetBytes, jint frameSize,
        jobject outBuf, jint outOffsetBytes, jint maxOutBytes) {
    (void)cls;
    if (encoder == 0 || pcmBuf == NULL || outBuf == NULL) {
        return OPUS_BAD_ARG;
    }
    const uint8_t *pcmBase = (const uint8_t *)(*env)->GetDirectBufferAddress(env, pcmBuf);
    uint8_t *outBase = (uint8_t *)(*env)->GetDirectBufferAddress(env, outBuf);
    if (pcmBase == NULL || outBase == NULL) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_encode(
        (OpusEncoder *)(intptr_t)encoder,
        (const opus_int16 *)(pcmBase + pcmOffsetBytes),
        (int)frameSize,
        (unsigned char *)(outBase + outOffsetBytes),
        (opus_int32)maxOutBytes
    );
}

OPUS4J_EXPORT jlong JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_createDecoder(
        JNIEnv *env, jclass cls, jint sampleRate, jint channels, jintArray errorOut) {
    (void)cls;
    int err = OPUS_OK;
    OpusDecoder *dec = opus_decoder_create((opus_int32)sampleRate, (int)channels, &err);
    if (errorOut != NULL) {
        jint jerr = (jint)err;
        (*env)->SetIntArrayRegion(env, errorOut, 0, 1, &jerr);
    }
    return (jlong)(intptr_t)dec;
}

OPUS4J_EXPORT void JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_destroyDecoder(JNIEnv *env, jclass cls, jlong decoder) {
    (void)env;
    (void)cls;
    if (decoder != 0) {
        opus_decoder_destroy((OpusDecoder *)(intptr_t)decoder);
    }
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decoderCtl(
        JNIEnv *env, jclass cls, jlong decoder, jint request, jint value) {
    (void)env;
    (void)cls;
    if (decoder == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_decoder_ctl((OpusDecoder *)(intptr_t)decoder, (int)request, (opus_int32)value);
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decoderCtlNoArg(
        JNIEnv *env, jclass cls, jlong decoder, jint request) {
    (void)env;
    (void)cls;
    if (decoder == 0) {
        return OPUS_BAD_ARG;
    }
    return (jint)opus_decoder_ctl((OpusDecoder *)(intptr_t)decoder, (int)request);
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decoderCtlGet(
        JNIEnv *env, jclass cls, jlong decoder, jint request, jintArray outValue) {
    (void)cls;
    if (decoder == 0 || outValue == NULL) {
        return OPUS_BAD_ARG;
    }
    opus_int32 val = 0;
    int rc = opus_decoder_ctl((OpusDecoder *)(intptr_t)decoder, (int)request, &val);
    if (rc == OPUS_OK) {
        jint jval = (jint)val;
        (*env)->SetIntArrayRegion(env, outValue, 0, 1, &jval);
    }
    return (jint)rc;
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decodeAddress(
        JNIEnv *env, jclass cls, jlong decoder, jlong inAddr, jint inLen, jlong pcmOutAddr, jint frameSize, jint decodeFec) {
    (void)env;
    (void)cls;
    if (decoder == 0 || pcmOutAddr == 0) {
        return OPUS_BAD_ARG;
    }
    const unsigned char *inPtr = inAddr != 0 ? (const unsigned char *)(intptr_t)inAddr : NULL;
    return (jint)opus_decode(
        (OpusDecoder *)(intptr_t)decoder,
        inPtr,
        (opus_int32)inLen,
        (opus_int16 *)(intptr_t)pcmOutAddr,
        (int)frameSize,
        (int)decodeFec
    );
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decodeFloatAddress(
        JNIEnv *env, jclass cls, jlong decoder, jlong inAddr, jint inLen, jlong pcmOutAddr, jint frameSize, jint decodeFec) {
    (void)env;
    (void)cls;
    if (decoder == 0 || pcmOutAddr == 0) {
        return OPUS_BAD_ARG;
    }
    const unsigned char *inPtr = inAddr != 0 ? (const unsigned char *)(intptr_t)inAddr : NULL;
    return (jint)opus_decode_float(
        (OpusDecoder *)(intptr_t)decoder,
        inPtr,
        (opus_int32)inLen,
        (float *)(intptr_t)pcmOutAddr,
        (int)frameSize,
        (int)decodeFec
    );
}

OPUS4J_EXPORT jint JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_decodeBuffer(
        JNIEnv *env, jclass cls,
        jlong decoder, jobject inBuf, jint inOffsetBytes, jint inLen,
        jobject pcmOutBuf, jint pcmOutOffsetBytes, jint frameSize, jint decodeFec) {
    (void)cls;
    if (decoder == 0 || pcmOutBuf == NULL) {
        return OPUS_BAD_ARG;
    }
    uint8_t *pcmBase = (uint8_t *)(*env)->GetDirectBufferAddress(env, pcmOutBuf);
    if (pcmBase == NULL) {
        return OPUS_BAD_ARG;
    }
    const unsigned char *inPtr = NULL;
    if (inBuf != NULL) {
        const uint8_t *inBase = (const uint8_t *)(*env)->GetDirectBufferAddress(env, inBuf);
        if (inBase == NULL) {
            return OPUS_BAD_ARG;
        }
        inPtr = (const unsigned char *)(inBase + inOffsetBytes);
    }
    return (jint)opus_decode(
        (OpusDecoder *)(intptr_t)decoder,
        inPtr,
        (opus_int32)inLen,
        (opus_int16 *)(pcmBase + pcmOutOffsetBytes),
        (int)frameSize,
        (int)decodeFec
    );
}

OPUS4J_EXPORT jlong JNICALL
Java_io_github_lajczik_opus4j_JniOpusBackend_directBufferAddress(JNIEnv *env, jclass cls, jobject buf) {
    (void)cls;
    if (buf == NULL) {
        return 0;
    }
    return (jlong)(intptr_t)(*env)->GetDirectBufferAddress(env, buf);
}
