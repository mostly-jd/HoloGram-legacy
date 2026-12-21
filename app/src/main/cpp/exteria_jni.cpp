#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "exteria_auth.h"
#include "exteria_tl_ids.h"

static JavaVM *g_jvm = nullptr;
static jclass g_bridge_cls = nullptr;
static jmethodID g_on_submit = nullptr;
static jmethodID g_on_cancel = nullptr;
static jmethodID g_on_changed = nullptr;

struct BridgeCtx {
    exteria_auth auth;
    exteria_arena resp_arena;
    bool initialized;
};

static BridgeCtx g_ctx;

static JNIEnv *get_env(bool *attached) {
    *attached = false;
    if (!g_jvm) return nullptr;
    JNIEnv *env = nullptr;
    if (g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) {
        return env;
    }
    if (g_jvm->AttachCurrentThread(&env, nullptr) == JNI_OK) {
        *attached = true;
        return env;
    }
    return nullptr;
}

static exteria_status on_submit_cb(void *ctx, uint64_t id, const exteria_tl_value *request) {
    (void)ctx;
    bool attached = false;
    JNIEnv *env = get_env(&attached);
    if (!env || !g_bridge_cls || !g_on_submit || !request) return EXTERIA_E_STATE;

    const char *method = request->type_name ? request->type_name : "";
    const char *s1 = "";
    const char *s2 = "";
    int32_t i1 = 0;

    if (exteria_tl_is(request, EXTERIA_TL_ID_auth_sendCode)) {
        exteria_tl_get_str(request, "phone_number", &s1);
    } else if (exteria_tl_is(request, EXTERIA_TL_ID_auth_signIn)) {
        exteria_tl_get_str(request, "phone_code", &s1);
    } else if (exteria_tl_is(request, EXTERIA_TL_ID_auth_signUp)) {
        exteria_tl_get_str(request, "first_name", &s1);
        exteria_tl_get_str(request, "last_name", &s2);
    } else if (exteria_tl_is(request, EXTERIA_TL_ID_auth_recoverPassword)) {
        exteria_tl_get_str(request, "code", &s1);
    } else if (exteria_tl_is(request, EXTERIA_TL_ID_account_sendVerifyEmailCode)) {
        exteria_tl_get_str(request, "email", &s1);
    } else if (exteria_tl_is(request, EXTERIA_TL_ID_auth_importLoginToken)) {
        i1 = g_ctx.auth.migrate_dc;
    }

    jstring jMethod = env->NewStringUTF(method);
    jstring jS1 = env->NewStringUTF(s1 ? s1 : "");
    jstring jS2 = env->NewStringUTF(s2 ? s2 : "");
    jint res = env->CallStaticIntMethod(g_bridge_cls, g_on_submit,
                                        static_cast<jlong>(id), jMethod, jS1, jS2, static_cast<jint>(i1));
    env->DeleteLocalRef(jMethod);
    env->DeleteLocalRef(jS1);
    env->DeleteLocalRef(jS2);
    if (attached) g_jvm->DetachCurrentThread();
    return static_cast<exteria_status>(res);
}

static void on_cancel_cb(void *ctx, uint64_t id) {
    (void)ctx;
    bool attached = false;
    JNIEnv *env = get_env(&attached);
    if (!env || !g_bridge_cls || !g_on_cancel) return;
    env->CallStaticVoidMethod(g_bridge_cls, g_on_cancel, static_cast<jlong>(id));
    if (attached) g_jvm->DetachCurrentThread();
}

static void on_changed_cb(void *ctx, exteria_auth_state state, exteria_status status,
                          const exteria_tl_value *value, const char *error) {
    (void)ctx;
    bool attached = false;
    JNIEnv *env = get_env(&attached);
    if (!env || !g_bridge_cls || !g_on_changed) return;

    char extra_buf[512];
    extra_buf[0] = 0;
    if (state == EXTERIA_AUTH_QR && value) {
        exteria_auth_qr_url(value, extra_buf, sizeof(extra_buf));
    } else if (state == EXTERIA_AUTH_CODE && value) {
        const char *delivery = nullptr;
        if (exteria_tl_get_str(value, "delivery_type", &delivery) == EXTERIA_OK && delivery) {
            strncpy(extra_buf, delivery, sizeof(extra_buf) - 1);
            extra_buf[sizeof(extra_buf) - 1] = 0;
        }
    }

    jstring jExtra = env->NewStringUTF(extra_buf);
    jstring jErr = env->NewStringUTF(error ? error : "");
    env->CallStaticVoidMethod(g_bridge_cls, g_on_changed,
                              static_cast<jint>(state), static_cast<jint>(status),
                              static_cast<jint>(g_ctx.auth.migrate_dc), jExtra, jErr);
    env->DeleteLocalRef(jExtra);
    env->DeleteLocalRef(jErr);
    if (attached) g_jvm->DetachCurrentThread();
}

extern "C" {

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeInit(JNIEnv *env, jclass clazz, jint apiId, jstring apiHash) {
    if (!g_jvm) env->GetJavaVM(&g_jvm);
    if (!g_bridge_cls) {
        g_bridge_cls = reinterpret_cast<jclass>(env->NewGlobalRef(clazz));
        g_on_submit = env->GetStaticMethodID(g_bridge_cls, "onNativeSubmit", "(JLjava/lang/String;Ljava/lang/String;Ljava/lang/String;I)I");
        g_on_cancel = env->GetStaticMethodID(g_bridge_cls, "onNativeCancel", "(J)V");
        g_on_changed = env->GetStaticMethodID(g_bridge_cls, "onNativeStateChanged", "(IIILjava/lang/String;Ljava/lang/String;)V");
    }
    if (g_ctx.initialized) {
        exteria_auth_free(&g_ctx.auth);
        exteria_arena_free(&g_ctx.resp_arena);
        g_ctx.initialized = false;
    }
    const char *hashStr = apiHash ? env->GetStringUTFChars(apiHash, nullptr) : nullptr;
    exteria_auth_events events;
    memset(&events, 0, sizeof(events));
    events.ctx = &g_ctx;
    events.submit = on_submit_cb;
    events.cancel = on_cancel_cb;
    events.changed = on_changed_cb;

    exteria_status st = exteria_auth_init(&g_ctx.auth, static_cast<int32_t>(apiId), hashStr, nullptr, &events);
    if (hashStr) env->ReleaseStringUTFChars(apiHash, hashStr);
    if (st == EXTERIA_OK) {
        exteria_arena_init(&g_ctx.resp_arena, 64u * 1024u);
        g_ctx.initialized = true;
    }
    return static_cast<jint>(st);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeCancel(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (g_ctx.initialized) exteria_auth_cancel(&g_ctx.auth);
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativePhone(JNIEnv *env, jclass clazz, jstring phone) {
    (void)clazz;
    if (!g_ctx.initialized || !phone) return EXTERIA_E_ARG;
    const char *s = env->GetStringUTFChars(phone, nullptr);
    exteria_status st = exteria_auth_phone(&g_ctx.auth, s, nullptr);
    env->ReleaseStringUTFChars(phone, s);
    return static_cast<jint>(st);
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeCode(JNIEnv *env, jclass clazz, jstring code) {
    (void)clazz;
    if (!g_ctx.initialized || !code) return EXTERIA_E_ARG;
    const char *s = env->GetStringUTFChars(code, nullptr);
    exteria_status st = exteria_auth_code(&g_ctx.auth, s, nullptr);
    env->ReleaseStringUTFChars(code, s);
    return static_cast<jint>(st);
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeResend(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_E_STATE;
    return static_cast<jint>(exteria_auth_resend(&g_ctx.auth, nullptr));
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeSignup(JNIEnv *env, jclass clazz, jstring firstName, jstring lastName) {
    (void)clazz;
    if (!g_ctx.initialized || !firstName) return EXTERIA_E_ARG;
    const char *fn = env->GetStringUTFChars(firstName, nullptr);
    const char *ln = lastName ? env->GetStringUTFChars(lastName, nullptr) : "";
    exteria_status st = exteria_auth_signup(&g_ctx.auth, fn, ln);
    env->ReleaseStringUTFChars(firstName, fn);
    if (lastName) env->ReleaseStringUTFChars(lastName, ln);
    return static_cast<jint>(st);
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeQrStart(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_E_STATE;
    return static_cast<jint>(exteria_auth_qr(&g_ctx.auth, nullptr, 0));
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeQrRefresh(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_E_STATE;
    return static_cast<jint>(exteria_auth_qr_refresh(&g_ctx.auth));
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeResume(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_E_STATE;
    return static_cast<jint>(exteria_auth_resume(&g_ctx.auth));
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeTick(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_E_STATE;
    return static_cast<jint>(exteria_auth_tick(&g_ctx.auth));
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeNextMs(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return 1000;
    uint32_t ms = exteria_auth_next_ms(&g_ctx.auth);
    return ms > 60000u ? 60000 : static_cast<jint>(ms);
}

JNIEXPORT jint JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeGetState(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return EXTERIA_AUTH_IDLE;
    return static_cast<jint>(g_ctx.auth.state);
}

JNIEXPORT jlong JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeGetPendingId(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return 0;
    return static_cast<jlong>(g_ctx.auth.pending);
}

JNIEXPORT jlong JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeGetResendRemainingMs(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized || g_ctx.auth.state != EXTERIA_AUTH_CODE) return -1;
    if (g_ctx.auth.resend_at == UINT64_MAX) return -1;
    uint64_t now_ms = g_ctx.auth.clock->monotonic_ms(g_ctx.auth.clock->ctx);
    return g_ctx.auth.resend_at > now_ms ? static_cast<jlong>(g_ctx.auth.resend_at - now_ms) : 0;
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeDeliverSentCode(
        JNIEnv *env, jclass clazz, jlong id, jstring codeHash, jint timeoutSec, jboolean hasNextType, jstring deliveryType) {
    (void)clazz;
    if (!g_ctx.initialized) return;
    exteria_arena_free(&g_ctx.resp_arena);
    exteria_arena_init(&g_ctx.resp_arena, 16u * 1024u);

    exteria_tl_value *v = exteria_tl_new_obj(&g_ctx.resp_arena, "auth.sentCode");
    const char *hash = codeHash ? env->GetStringUTFChars(codeHash, nullptr) : "tdlib_hash";
    const char *deliv = deliveryType ? env->GetStringUTFChars(deliveryType, nullptr) : "";
    exteria_tl_set_bytes(&g_ctx.resp_arena, v, "phone_code_hash", reinterpret_cast<const uint8_t *>(hash), strlen(hash));
    exteria_tl_set_i32(&g_ctx.resp_arena, v, "timeout", static_cast<int32_t>(timeoutSec));
    if (hasNextType) {
        exteria_tl_value *nt = exteria_tl_new_obj(&g_ctx.resp_arena, "codeSettings");
        exteria_tl_set(v, "next_type", nt);
    }
    exteria_tl_value *tp = exteria_tl_new_obj(&g_ctx.resp_arena, "codeSettings");
    exteria_tl_set(v, "type", tp);
    exteria_tl_set_str(&g_ctx.resp_arena, v, "delivery_type", deliv);

    if (codeHash) env->ReleaseStringUTFChars(codeHash, hash);
    if (deliveryType) env->ReleaseStringUTFChars(deliveryType, deliv);

    exteria_mt_rpc_result r;
    memset(&r, 0, sizeof(r));
    r.status = EXTERIA_OK;
    r.value = v;
    exteria_auth_result(&g_ctx.auth, static_cast<uint64_t>(id), &r);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeDeliverQrToken(JNIEnv *env, jclass clazz, jlong id, jbyteArray tokenBytes, jint expiresUnix) {
    (void)clazz;
    if (!g_ctx.initialized || !tokenBytes) return;
    exteria_arena_free(&g_ctx.resp_arena);
    exteria_arena_init(&g_ctx.resp_arena, 16u * 1024u);

    jsize len = env->GetArrayLength(tokenBytes);
    jbyte *bytes = env->GetByteArrayElements(tokenBytes, nullptr);
    exteria_tl_value *v = exteria_tl_new_obj(&g_ctx.resp_arena, "auth.loginToken");
    exteria_tl_set_bytes(&g_ctx.resp_arena, v, "token", reinterpret_cast<const uint8_t *>(bytes), static_cast<size_t>(len));
    exteria_tl_set_i32(&g_ctx.resp_arena, v, "expires", static_cast<int32_t>(expiresUnix));
    env->ReleaseByteArrayElements(tokenBytes, bytes, JNI_ABORT);

    exteria_mt_rpc_result r;
    memset(&r, 0, sizeof(r));
    r.status = EXTERIA_OK;
    r.value = v;
    exteria_auth_result(&g_ctx.auth, static_cast<uint64_t>(id), &r);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeDeliverSignUpRequired(JNIEnv *env, jclass clazz, jlong id) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return;
    exteria_arena_free(&g_ctx.resp_arena);
    exteria_arena_init(&g_ctx.resp_arena, 8u * 1024u);

    exteria_tl_value *v = exteria_tl_new_obj(&g_ctx.resp_arena, "auth.authorizationSignUpRequired");
    exteria_mt_rpc_result r;
    memset(&r, 0, sizeof(r));
    r.status = EXTERIA_OK;
    r.value = v;
    exteria_auth_result(&g_ctx.auth, static_cast<uint64_t>(id), &r);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeDeliverAuthorized(JNIEnv *env, jclass clazz, jlong id) {
    (void)env; (void)clazz;
    if (!g_ctx.initialized) return;
    exteria_arena_free(&g_ctx.resp_arena);
    exteria_arena_init(&g_ctx.resp_arena, 8u * 1024u);

    exteria_tl_value *v = exteria_tl_new_obj(&g_ctx.resp_arena, "auth.authorization");
    exteria_mt_rpc_result r;
    memset(&r, 0, sizeof(r));
    r.status = EXTERIA_OK;
    r.value = v;
    exteria_auth_result(&g_ctx.auth, static_cast<uint64_t>(id), &r);
}

JNIEXPORT void JNICALL
Java_org_hologram_messenger_tdlib_ExteriaAuthBridge_nativeDeliverError(JNIEnv *env, jclass clazz, jlong id, jint code, jstring message) {
    (void)clazz;
    if (!g_ctx.initialized) return;
    const char *msg = message ? env->GetStringUTFChars(message, nullptr) : "ERROR";
    char formatted[256];
    snprintf(formatted, sizeof(formatted), "%d:%s", static_cast<int>(code), msg ? msg : "ERROR");
    if (message) env->ReleaseStringUTFChars(message, msg);

    exteria_mt_rpc_result r;
    memset(&r, 0, sizeof(r));
    r.status = EXTERIA_E_RPC;
    r.error_text = formatted;
    exteria_auth_result(&g_ctx.auth, static_cast<uint64_t>(id), &r);
}

} // extern "C"
