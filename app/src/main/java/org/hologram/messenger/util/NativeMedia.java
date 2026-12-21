package org.hologram.messenger.util;

import android.graphics.Bitmap;

final class NativeMedia {
    static {
        System.loadLibrary("tdjson");
        System.loadLibrary("tdjni");
    }

    private NativeMedia() {}

    static native long openLottie(byte[] json);
    static native int lottieFrames(long handle);
    static native double lottieRate(long handle);
    static native boolean drawLottie(long handle, int frame, Bitmap bitmap);
    static native void closeLottie(long handle);
    static native long openVoiceEncoder();
    static native int voiceLookahead(long handle);
    static native int encodeVoice(long handle, short[] samples, byte[] packet);
    static native void closeVoiceEncoder(long handle);
    static native long openVoiceDecoder();
    static native int decodeVoice(long handle, byte[] packet, int length, short[] samples);
    static native void closeVoiceDecoder(long handle);
}
