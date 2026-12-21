#include <android/bitmap.h>
#include <jni.h>
#include <opus.h>
#include <rlottie.h>
#include <cstdint>
#include <string>

extern "C" {
JNIEXPORT jlong JNICALL Java_org_hologram_messenger_util_NativeMedia_openLottie(JNIEnv *env, jclass, jbyteArray json) {
    if (!json) return 0;
    jsize size = env->GetArrayLength(json);
    if (size < 2 || size > 1024 * 1024) return 0;
    std::string data(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(json, 0, size, reinterpret_cast<jbyte *>(&data[0]));
    auto animation = rlottie::Animation::loadFromData(std::move(data), "", "", false);
    if (!animation || animation->totalFrame() == 0 || animation->totalFrame() > 1200) return 0;
    return reinterpret_cast<jlong>(animation.release());
}

JNIEXPORT jint JNICALL Java_org_hologram_messenger_util_NativeMedia_lottieFrames(JNIEnv *, jclass, jlong handle) {
    auto *animation = reinterpret_cast<rlottie::Animation *>(handle);
    return animation ? static_cast<jint>(animation->totalFrame()) : 0;
}

JNIEXPORT jdouble JNICALL Java_org_hologram_messenger_util_NativeMedia_lottieRate(JNIEnv *, jclass, jlong handle) {
    auto *animation = reinterpret_cast<rlottie::Animation *>(handle);
    return animation ? animation->frameRate() : 0;
}

JNIEXPORT jboolean JNICALL Java_org_hologram_messenger_util_NativeMedia_drawLottie(JNIEnv *env, jclass, jlong handle,
                                                                                jint frame, jobject bitmap) {
    auto *animation = reinterpret_cast<rlottie::Animation *>(handle);
    AndroidBitmapInfo info;
    if (!animation || !bitmap || frame < 0 || static_cast<size_t>(frame) >= animation->totalFrame()
            || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS
            || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 || info.width > 256 || info.height > 256) return JNI_FALSE;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return JNI_FALSE;
    rlottie::Surface surface(static_cast<uint32_t *>(pixels), info.width, info.height, info.stride);
    animation->renderSync(static_cast<size_t>(frame), surface);
    // rlottie produces premultiplied ARGB words; Android stores RGBA bytes on ARM.
    for (uint32_t y = 0; y < info.height; ++y) {
        auto *row = reinterpret_cast<uint32_t *>(static_cast<uint8_t *>(pixels) + y * info.stride);
        for (uint32_t x = 0; x < info.width; ++x) {
            uint32_t c = row[x];
            row[x] = (c & 0xff00ff00u) | ((c & 0xffu) << 16) | ((c & 0xff0000u) >> 16);
        }
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL Java_org_hologram_messenger_util_NativeMedia_closeLottie(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<rlottie::Animation *>(handle);
}

JNIEXPORT jlong JNICALL Java_org_hologram_messenger_util_NativeMedia_openVoiceEncoder(JNIEnv *, jclass) {
    int error;
    OpusEncoder *encoder = opus_encoder_create(16000, 1, OPUS_APPLICATION_VOIP, &error);
    if (!encoder || error != OPUS_OK) {
        if (encoder) opus_encoder_destroy(encoder);
        return 0;
    }
    opus_encoder_ctl(encoder, OPUS_SET_BITRATE(24000));
    opus_encoder_ctl(encoder, OPUS_SET_COMPLEXITY(4));
    return reinterpret_cast<jlong>(encoder);
}

JNIEXPORT jint JNICALL Java_org_hologram_messenger_util_NativeMedia_voiceLookahead(JNIEnv *, jclass, jlong handle) {
    int samples = 0;
    if (handle) opus_encoder_ctl(reinterpret_cast<OpusEncoder *>(handle), OPUS_GET_LOOKAHEAD(&samples));
    return samples;
}

JNIEXPORT jint JNICALL Java_org_hologram_messenger_util_NativeMedia_encodeVoice(JNIEnv *env, jclass, jlong handle,
                                                                             jshortArray input, jbyteArray output) {
    if (!handle || !input || !output || env->GetArrayLength(input) < 320 || env->GetArrayLength(output) < 1275) return -1;
    opus_int16 pcm[320];
    unsigned char packet[1275];
    env->GetShortArrayRegion(input, 0, 320, pcm);
    int size = opus_encode(reinterpret_cast<OpusEncoder *>(handle), pcm, 320, packet, sizeof(packet));
    if (size > 0) env->SetByteArrayRegion(output, 0, size, reinterpret_cast<const jbyte *>(packet));
    return size;
}

JNIEXPORT void JNICALL Java_org_hologram_messenger_util_NativeMedia_closeVoiceEncoder(JNIEnv *, jclass, jlong handle) {
    if (handle) opus_encoder_destroy(reinterpret_cast<OpusEncoder *>(handle));
}

JNIEXPORT jlong JNICALL Java_org_hologram_messenger_util_NativeMedia_openVoiceDecoder(JNIEnv *, jclass) {
    int error;
    OpusDecoder *decoder = opus_decoder_create(16000, 1, &error);
    if (!decoder || error != OPUS_OK) {
        if (decoder) opus_decoder_destroy(decoder);
        return 0;
    }
    return reinterpret_cast<jlong>(decoder);
}

JNIEXPORT jint JNICALL Java_org_hologram_messenger_util_NativeMedia_decodeVoice(JNIEnv *env, jclass, jlong handle,
                                                                             jbyteArray input, jint size, jshortArray output) {
    if (!handle || !input || !output || size <= 0 || size > env->GetArrayLength(input)
            || env->GetArrayLength(output) < 1920) return -1;
    jbyte *packet = env->GetByteArrayElements(input, nullptr);
    if (!packet) return -1;
    opus_int16 samples[1920];
    int count = opus_decode(reinterpret_cast<OpusDecoder *>(handle), reinterpret_cast<const unsigned char *>(packet),
                            size, samples, 1920, 0);
    env->ReleaseByteArrayElements(input, packet, JNI_ABORT);
    if (count > 0) env->SetShortArrayRegion(output, 0, count, samples);
    return count;
}

JNIEXPORT void JNICALL Java_org_hologram_messenger_util_NativeMedia_closeVoiceDecoder(JNIEnv *, jclass, jlong handle) {
    if (handle) opus_decoder_destroy(reinterpret_cast<OpusDecoder *>(handle));
}
}
