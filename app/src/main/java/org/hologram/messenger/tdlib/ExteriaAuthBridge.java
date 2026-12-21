package org.hologram.messenger.tdlib;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import org.hologram.messenger.BuildConfig;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * JNI bridge connecting Exteria's C authentication state machine (exteria_auth.c)
 * with TDLib JSON requests/updates in HoloGram.
 */
public final class ExteriaAuthBridge {

    private static final String TAG = "ExteriaAuthBridge";

    public static final int STATE_IDLE = 0;
    public static final int STATE_WAITING = 1;
    public static final int STATE_CODE = 2;
    public static final int STATE_RECOVERY = 4;
    public static final int STATE_SIGNUP = 5;
    public static final int STATE_QR = 6;
    public static final int STATE_EMAIL_SETUP = 7;
    public static final int STATE_EMAIL_CODE = 8;
    public static final int STATE_MIGRATE = 9;
    public static final int STATE_FLOOD_WAIT = 10;
    public static final int STATE_AUTHORIZED = 11;

    public interface Transport {
        void sendTdRequest(JSONObject request);
        void onAuthStateUpdated(String tdlibStateName, String extraHint);
        void onAuthError(int code, String message);
    }

    private static volatile Transport transport;
    private static final Handler tickHandler = new Handler(Looper.getMainLooper());
    private static volatile boolean initialized = false;

    private static final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            Transport t = transport;
            if (t == null) return;
            // Serialize the native timer with auth updates and resets in TdLibManager.
            synchronized (t) {
                if (!initialized) return;
                nativeTick();
                int nextMs = nativeNextMs();
                if (nextMs > 0 && nextMs < 60000) {
                    tickHandler.removeCallbacks(this);
                    tickHandler.postDelayed(this, Math.max(250, nextMs));
                }
            }
        }
    };

    private ExteriaAuthBridge() {}

    public static synchronized void init(Transport t) {
        transport = t;
        int apiId = BuildConfig.TG_API_ID;
        String apiHash = BuildConfig.TG_API_HASH;
        if (apiId <= 0 || apiHash == null || apiHash.length() != 32) {
            Log.w(TAG, "Invalid TG_API_ID / TG_API_HASH for exteria_auth_init");
            return;
        }
        int st = nativeInit(apiId, apiHash);
        initialized = (st == 0);
        scheduleTick();
    }

    public static synchronized void reset() {
        tickHandler.removeCallbacks(tickRunnable);
        if (initialized) {
            nativeCancel();
        }
    }

    public static boolean isInitialized() {
        return initialized;
    }

    public static int submitPhone(String phone) {
        if (!initialized) return -2;
        int st = nativePhone(phone);
        scheduleTick();
        return st;
    }

    public static int submitCode(String code) {
        if (!initialized) return -2;
        int st = nativeCode(code);
        scheduleTick();
        return st;
    }

    public static int resendCode() {
        if (!initialized) return -2;
        int st = nativeResend();
        scheduleTick();
        return st;
    }

    public static int submitSignup(String firstName, String lastName) {
        if (!initialized) return -2;
        int st = nativeSignup(firstName, lastName);
        scheduleTick();
        return st;
    }

    public static int startQr() {
        if (!initialized) return -2;
        int st = nativeQrStart();
        scheduleTick();
        return st;
    }

    public static int refreshQr() {
        if (!initialized) return -2;
        int st = nativeQrRefresh();
        scheduleTick();
        return st;
    }

    public static int getState() {
        return initialized ? nativeGetState() : STATE_IDLE;
    }

    public static boolean isPending() {
        return initialized && nativeGetPendingId() != 0L;
    }

    public static long getResendRemainingMs() {
        return initialized ? nativeGetResendRemainingMs() : -1L;
    }

    public static void onTdlibAuthState(JSONObject authStateObj) {
        if (!initialized || authStateObj == null) return;
        String type = authStateObj.optString("@type", "");
        long pendingId = nativeGetPendingId();

        if ("authorizationStateWaitCode".equals(type)) {
            JSONObject info = authStateObj.optJSONObject("code_info");
            String hash = info != null ? info.optString("phone_code_hash", "tdlib_hash") : "tdlib_hash";
            int timeout = info != null ? info.optInt("timeout", 60) : 60;
            boolean hasNext = info != null && info.optJSONObject("next_type") != null;
            JSONObject delivObj = info != null ? info.optJSONObject("type") : null;
            String delivType = delivObj != null ? delivObj.optString("@type", "") : "";
            if (pendingId != 0L) {
                nativeDeliverSentCode(pendingId, hash, timeout, hasNext, delivType);
            }
        } else if ("authorizationStateWaitOtherDeviceConfirmation".equals(type)) {
            String link = authStateObj.optString("link", "");
            byte[] tokenBytes = extractTokenBytesFromLink(link);
            int expiresUnix = (int) (System.currentTimeMillis() / 1000L) + 30;
            if (pendingId != 0L) {
                nativeDeliverQrToken(pendingId, tokenBytes, expiresUnix);
            } else if (transport != null && link.length() > 0) {
                transport.onAuthStateUpdated("authorizationStateWaitOtherDeviceConfirmation", link);
            }
        } else if ("authorizationStateWaitRegistration".equals(type)) {
            if (pendingId != 0L) {
                nativeDeliverSignUpRequired(pendingId);
            } else if (transport != null) {
                transport.onAuthStateUpdated("authorizationStateWaitRegistration", "");
            }
        } else if ("authorizationStateReady".equals(type)) {
            if (pendingId != 0L) {
                nativeDeliverAuthorized(pendingId);
            } else if (transport != null) {
                transport.onAuthStateUpdated("authorizationStateReady", "");
            }
        }
        scheduleTick();
    }

    public static void onTdlibRpcError(String extra, int code, String message) {
        if (!initialized) return;
        long pendingId = parseExtraId(extra);
        if (pendingId == 0L) pendingId = nativeGetPendingId();
        if (pendingId != 0L) {
            nativeDeliverError(pendingId, code, message != null ? message : "RPC_ERROR");
            scheduleTick();
        }
    }

    private static long parseExtraId(String extra) {
        if (extra == null || !extra.startsWith("exteria_")) return 0L;
        try {
            return Long.parseLong(extra.substring("exteria_".length()));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    private static byte[] extractTokenBytesFromLink(String link) {
        if (link != null && link.startsWith("tg://login?token=")) {
            String b64 = link.substring("tg://login?token=".length());
            try {
                return Base64.decode(b64, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
            } catch (Exception ignored) {
            }
        }
        return new byte[]{0x01};
    }

    private static void scheduleTick() {
        if (!initialized) return;
        int nextMs = nativeNextMs();
        tickHandler.removeCallbacks(tickRunnable);
        if (nextMs >= 0 && nextMs < 60000) {
            tickHandler.postDelayed(tickRunnable, Math.max(250, nextMs));
        }
    }

    static int onNativeSubmit(long id, String tlMethod, String s1, String s2, int i1) {
        Transport t = transport;
        if (t == null) return -2;
        try {
            JSONObject req = new JSONObject();
            req.put("@extra", "exteria_" + id);

            if ("auth.sendCode".equals(tlMethod)) {
                JSONObject settings = new JSONObject();
                settings.put("@type", "phoneNumberAuthenticationSettings");
                settings.put("allow_flash_call", false);
                settings.put("allow_missed_call", false);
                settings.put("is_current_phone_number", false);
                settings.put("allow_sms_retriever_api", false);

                req.put("@type", "setAuthenticationPhoneNumber");
                req.put("phone_number", s1);
                req.put("settings", settings);
                t.sendTdRequest(req);
            } else if ("auth.signIn".equals(tlMethod)) {
                req.put("@type", "checkAuthenticationCode");
                req.put("code", s1);
                t.sendTdRequest(req);
            } else if ("auth.resendCode".equals(tlMethod)) {
                req.put("@type", "resendAuthenticationCode");
                t.sendTdRequest(req);
            } else if ("auth.signUp".equals(tlMethod)) {
                req.put("@type", "registerUser");
                req.put("first_name", s1);
                req.put("last_name", s2 != null ? s2 : "");
                t.sendTdRequest(req);
            } else if ("auth.exportLoginToken".equals(tlMethod)) {
                req.put("@type", "requestQrCodeAuthentication");
                req.put("other_user_ids", new JSONArray());
                t.sendTdRequest(req);
            } else if ("account.getPassword".equals(tlMethod) || "auth.checkPassword".equals(tlMethod)) {
                // Password authentication is handled directly by TDLib.
                return -1;
            } else if ("auth.requestPasswordRecovery".equals(tlMethod)) {
                req.put("@type", "requestAuthenticationPasswordRecovery");
                t.sendTdRequest(req);
            } else if ("auth.recoverPassword".equals(tlMethod)) {
                req.put("@type", "recoverAuthenticationPassword");
                req.put("recovery_code", s1);
                t.sendTdRequest(req);
            } else if ("account.sendVerifyEmailCode".equals(tlMethod)) {
                req.put("@type", "setAuthenticationEmailAddress");
                req.put("email_address", s1);
                t.sendTdRequest(req);
            } else if ("account.verifyEmail".equals(tlMethod)) {
                JSONObject ver = new JSONObject();
                ver.put("@type", "emailAddressAuthenticationCode");
                ver.put("code", s1);
                req.put("@type", "checkAuthenticationEmailCode");
                req.put("code", ver);
                t.sendTdRequest(req);
            }
            return 0;
        } catch (Exception e) {
            Log.e(TAG, "onNativeSubmit failed for " + tlMethod, e);
            return -1;
        }
    }

    static void onNativeCancel(long id) {
        Log.d(TAG, "Exteria auth canceled request id=" + id);
    }

    static void onNativeStateChanged(int state, int status, int migrateDc, String extra, String error) {
        Transport t = transport;
        if (t == null) return;

        if (state == STATE_FLOOD_WAIT) {
            t.onAuthError(429, error != null && error.length() > 0 ? error : "FLOOD_WAIT");
            return;
        }
        if (state == STATE_MIGRATE) {
            nativeResume();
            return;
        }
        if (status != 0 && error != null && error.length() > 0) {
            t.onAuthError(400, error);
        }

        String tdState = mapStateToTdlib(state);
        if (tdState != null) {
            t.onAuthStateUpdated(tdState, extra != null ? extra : "");
        }
    }

    private static String mapStateToTdlib(int state) {
        switch (state) {
            case STATE_CODE:
                return "authorizationStateWaitCode";
            case STATE_SIGNUP:
                return "authorizationStateWaitRegistration";
            case STATE_QR:
                return "authorizationStateWaitOtherDeviceConfirmation";
            case STATE_EMAIL_SETUP:
                return "authorizationStateWaitEmailAddress";
            case STATE_EMAIL_CODE:
                return "authorizationStateWaitEmailCode";
            case STATE_AUTHORIZED:
                return "authorizationStateReady";
            default:
                return null;
        }
    }

    private static native int nativeInit(int apiId, String apiHash);
    private static native void nativeCancel();
    private static native int nativePhone(String phone);
    private static native int nativeCode(String code);
    private static native int nativeResend();
    private static native int nativeSignup(String firstName, String lastName);
    private static native int nativeQrStart();
    private static native int nativeQrRefresh();
    private static native int nativeResume();
    private static native int nativeTick();
    private static native int nativeNextMs();
    private static native int nativeGetState();
    private static native long nativeGetPendingId();
    private static native long nativeGetResendRemainingMs();

    private static native void nativeDeliverSentCode(long id, String codeHash, int timeoutSec, boolean hasNextType, String deliveryType);
    private static native void nativeDeliverQrToken(long id, byte[] tokenBytes, int expiresUnix);
    private static native void nativeDeliverSignUpRequired(long id);
    private static native void nativeDeliverAuthorized(long id);
    private static native void nativeDeliverError(long id, int code, String message);
}
