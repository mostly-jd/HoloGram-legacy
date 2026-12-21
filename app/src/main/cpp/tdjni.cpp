#include <jni.h>
#include <stdint.h>
#include <string.h>
#include "td_json_client.h"

extern "C" {

JNIEXPORT jlong JNICALL
Java_org_hologram_messenger_tdlib_TdLibManager_nativeCreateClient(JNIEnv *env, jobject thiz) {
    (void) env;
    (void) thiz;
    void *client = td_json_client_create();
    return reinterpret_cast<jlong>(client);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_TdLibManager_nativeSend(JNIEnv *env, jobject thiz, jlong clientPtr, jbyteArray request) {
    (void) thiz;
    if (clientPtr == 0 || request == nullptr) return;
    jbyte *bytes = env->GetByteArrayElements(request, nullptr);
    if (bytes != nullptr) {
        td_json_client_send(reinterpret_cast<void *>(clientPtr), reinterpret_cast<const char *>(bytes));
        env->ReleaseByteArrayElements(request, bytes, JNI_ABORT);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_org_hologram_messenger_tdlib_TdLibManager_nativeReceive(JNIEnv *env, jobject thiz, jlong clientPtr, jdouble timeout) {
    (void) thiz;
    if (clientPtr == 0) return nullptr;
    const char *res = td_json_client_receive(reinterpret_cast<void *>(clientPtr), static_cast<double>(timeout));
    if (res == nullptr) return nullptr;
    jsize size = static_cast<jsize>(strlen(res));
    jbyteArray bytes = env->NewByteArray(size);
    if (bytes != nullptr) env->SetByteArrayRegion(bytes, 0, size, reinterpret_cast<const jbyte *>(res));
    return bytes;
}

JNIEXPORT jstring JNICALL
Java_org_hologram_messenger_tdlib_TdLibManager_nativeExecute(JNIEnv *env, jobject thiz, jstring request) {
    (void) thiz;
    if (request == nullptr) return nullptr;
    const char *reqStr = env->GetStringUTFChars(request, nullptr);
    if (reqStr == nullptr) return nullptr;
    const char *res = td_json_client_execute(nullptr, reqStr);
    env->ReleaseStringUTFChars(request, reqStr);
    if (res == nullptr) return nullptr;
    return env->NewStringUTF(res);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_TdLibManager_nativeDestroy(JNIEnv *env, jobject thiz, jlong clientPtr) {
    (void) env;
    (void) thiz;
    if (clientPtr != 0) {
        td_json_client_destroy(reinterpret_cast<void *>(clientPtr));
    }
}

} // extern "C"
