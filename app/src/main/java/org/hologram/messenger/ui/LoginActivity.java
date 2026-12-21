package org.hologram.messenger.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.BuildConfig;
import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.QrCodeGenerator;

import java.util.List;

/**
 * In-app Telegram authorization flow supporting Phone Number + Code,
 * QR Code login, and 2FA Cloud Password, styled with native Android 4.1 Holo UI.
 */
public class LoginActivity extends Activity implements UpdateListener {

    private static final long AUTH_TIMEOUT_MS = 15000;

    private LinearLayout layoutModeTabs;
    private Button btnModePhone;
    private Button btnModeQr;

    private LinearLayout stepPhone;
    private LinearLayout stepQr;
    private LinearLayout stepCode;
    private LinearLayout stepPassword;
    private LinearLayout stepRegister;

    private EditText etPhone;
    private ImageView ivQrCode;
    private TextView tvQrLinkInfo;
    private Button btnCopyQrLink;
    private Button btnBackToPhone;

    private EditText etCode;
    private EditText etPassword;
    private CheckBox cbShowPassword;
    private EditText etFirstName;
    private EditText etLastName;
    private TextView tvPasswordHint;
    private TextView tvStatus;
    private Button btnSendPhone;
    private Button btnResetAuth;
    private Button btnSendCode;
    private Button btnResendCode;
    private Button btnSendPassword;
    private Button btnQuickWarp;

    private String lastSubmittedPhone = null;
    private boolean autoRetryAfterReset = false;
    private String renderedQrLink = "";
    private Bitmap qrBitmap = null;

    private final Handler timeoutHandler = new Handler(Looper.getMainLooper());
    private final Runnable resendTimer = new Runnable() {
        @Override
        public void run() {
            long delay = TdLibManager.getInstance().getResendCodeDelay();
            btnResendCode.setVisibility(delay < 0 ? View.GONE : View.VISIBLE);
            btnResendCode.setEnabled(delay == 0 && !TdLibManager.getInstance().isAuthQueryInFlight());
            btnResendCode.setText(delay > 0 ? "Resend code in " + ((delay + 999) / 1000) + "s" : "Resend code");
            if (delay > 0) timeoutHandler.postDelayed(this, Math.min(delay, 1000));
        }
    };

    private final Runnable authTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            TdLibManager manager = TdLibManager.getInstance();
            if (manager.isAuthQueryInFlight()) {
                if ("authorizationStateWaitPassword".equals(manager.getCurrentAuthState())) {
                    tvStatus.setText("Still waiting for Telegram. If it doesn't respond, tap Reset connection.");
                } else {
                    setButtonsEnabled(true);
                    tvStatus.setText("Timeout: server unreachable via [" + ProxyManager.getInstance().getActiveProxySummary()
                            + "]. Configure SOCKS5/MTProto proxy, then tap Reset connection and retry.");
                }
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);

        if ("authorizationStateReady".equals(TdLibManager.getInstance().getCurrentAuthState())) {
            openMainScreen();
            return;
        }

        setContentView(R.layout.activity_login);
        findViewById(R.id.root_login).setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        layoutModeTabs = (LinearLayout) findViewById(R.id.layout_auth_mode_tabs);
        btnModePhone = (Button) findViewById(R.id.btn_mode_phone);
        btnModeQr = (Button) findViewById(R.id.btn_mode_qr);

        stepPhone = (LinearLayout) findViewById(R.id.layout_step_phone);
        stepQr = (LinearLayout) findViewById(R.id.layout_step_qr);
        stepCode = (LinearLayout) findViewById(R.id.layout_step_code);
        stepPassword = (LinearLayout) findViewById(R.id.layout_step_password);
        stepRegister = (LinearLayout) findViewById(R.id.layout_step_register);

        etPhone = (EditText) findViewById(R.id.et_phone);
        ivQrCode = (ImageView) findViewById(R.id.iv_qr_code);
        tvQrLinkInfo = (TextView) findViewById(R.id.tv_qr_link_info);
        btnCopyQrLink = (Button) findViewById(R.id.btn_copy_qr_link);
        btnBackToPhone = (Button) findViewById(R.id.btn_back_to_phone);

        etCode = (EditText) findViewById(R.id.et_code);
        etPassword = (EditText) findViewById(R.id.et_password);
        cbShowPassword = (CheckBox) findViewById(R.id.cb_show_password);
        etFirstName = (EditText) findViewById(R.id.et_first_name);
        etLastName = (EditText) findViewById(R.id.et_last_name);
        tvPasswordHint = (TextView) findViewById(R.id.tv_password_hint);
        tvStatus = (TextView) findViewById(R.id.tv_login_status);
        btnSendPhone = (Button) findViewById(R.id.btn_send_phone);
        btnResetAuth = (Button) findViewById(R.id.btn_reset_auth);
        btnSendCode = (Button) findViewById(R.id.btn_send_code);
        btnResendCode = (Button) findViewById(R.id.btn_resend_code);
        btnSendPassword = (Button) findViewById(R.id.btn_send_password);
        btnQuickWarp = (Button) findViewById(R.id.btn_login_warp);

        if (BuildConfig.TG_API_ID == 0 || BuildConfig.TG_API_HASH.length() == 0) {
            tvStatus.setText("Warning: TG_API_ID / TG_API_HASH not set in build.");
        }

        btnModePhone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!TdLibManager.getInstance().isQrLoginRequested()
                        && !"authorizationStateWaitOtherDeviceConfirmation".equals(TdLibManager.getInstance().getCurrentAuthState())) {
                    updateModeTabs(false);
                    return;
                }
                autoRetryAfterReset = false;
                tvStatus.setText("Switching to Phone Number login...");
                TdLibManager.getInstance().switchToPhoneAuthentication();
                renderAuthState(TdLibManager.getInstance().getCurrentAuthState(), TdLibManager.getInstance().getPasswordHint());
            }
        });

        btnModeQr.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                autoRetryAfterReset = false;
                startSendingState("Requesting QR login token via " + ProxyManager.getInstance().getActiveProxySummary() + "...");
                TdLibManager.getInstance().requestQrCodeAuthentication();
                renderAuthState(TdLibManager.getInstance().getCurrentAuthState(), TdLibManager.getInstance().getQrAuthLink());
            }
        });

        btnBackToPhone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                btnModePhone.performClick();
            }
        });

        btnCopyQrLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String link = TdLibManager.getInstance().getQrAuthLink();
                if (link == null || link.length() == 0) {
                    Toast.makeText(LoginActivity.this, "QR link not ready yet", Toast.LENGTH_SHORT).show();
                    return;
                }
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Telegram QR Login", link));
                    Toast.makeText(LoginActivity.this, "Copied tg://login link", Toast.LENGTH_SHORT).show();
                }
            }
        });

        btnSendPhone.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (TdLibManager.getInstance().isAuthQueryInFlight()) return;
                String phone = normalizePhoneNumber(etPhone.getText().toString());
                if (phone.length() < 6) {
                    Toast.makeText(LoginActivity.this, "Enter valid phone number (+...)", Toast.LENGTH_SHORT).show();
                    return;
                }
                lastSubmittedPhone = phone;
                startSendingState("Sending phone via " + ProxyManager.getInstance().getActiveProxySummary() + "...");
                TdLibManager.getInstance().sendPhoneNumber(phone);
            }
        });

        btnResetAuth.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                timeoutHandler.removeCallbacks(authTimeoutRunnable);
                autoRetryAfterReset = false;
                setButtonsEnabled(false);
                tvStatus.setText("Resetting TDLib session...");
                TdLibManager.getInstance().resetClient();
            }
        });

        btnSendCode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (TdLibManager.getInstance().isAuthQueryInFlight()) return;
                String code = etCode.getText().toString().trim();
                if (code.length() == 0) return;
                startSendingState("Verifying code...");
                TdLibManager.getInstance().sendAuthCode(code);
            }
        });

        btnResendCode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startSendingState("Requesting another code...");
                TdLibManager.getInstance().resendAuthCode();
                resendTimer.run();
            }
        });

        cbShowPassword.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                int sel = etPassword.getSelectionEnd();
                if (isChecked) {
                    etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
                } else {
                    etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
                }
                if (sel >= 0) etPassword.setSelection(sel);
            }
        });

        btnSendPassword.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (TdLibManager.getInstance().isAuthQueryInFlight()) return;
                String pwd = etPassword.getText().toString();
                if (pwd.length() == 0) {
                    Toast.makeText(LoginActivity.this, "Enter 2FA password", Toast.LENGTH_SHORT).show();
                    return;
                }
                startSendingState("Checking 2FA password...");
                TdLibManager.getInstance().sendAuthPassword(pwd);
            }
        });

        findViewById(R.id.btn_register_user).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (TdLibManager.getInstance().isAuthQueryInFlight()) return;
                String fn = etFirstName.getText().toString().trim();
                String ln = etLastName.getText().toString().trim();
                if (fn.length() == 0) return;
                startSendingState("Creating account...");
                TdLibManager.getInstance().registerNewUser(fn, ln);
            }
        });

        btnQuickWarp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean next = !ProxyManager.getInstance().isWarpEnabled();
                tvStatus.setText(next ? "Starting DPI Bypass Relay..." : "Stopping DPI Bypass Relay...");
                ProxyManager.getInstance().setWarpEnabled(next, new ProxyManager.WarpStateCallback() {
                    @Override
                    public void onWarpStateChanged(boolean active, String statusText) {
                        updateWarpButtonLabel();
                        tvStatus.setText(statusText);
                    }
                });
            }
        });

        findViewById(R.id.btn_login_proxy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(LoginActivity.this, ProxySettingsActivity.class));
            }
        });

        updateWarpButtonLabel();
        renderAuthState(TdLibManager.getInstance().getCurrentAuthState(), TdLibManager.getInstance().getPasswordHint());
    }

    private static String normalizePhoneNumber(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c == '+' && sb.length() == 0) {
                sb.append(c);
            }
        }
        String cleaned = sb.toString();
        if (cleaned.length() > 0 && cleaned.charAt(0) != '+') {
            cleaned = "+" + cleaned;
        }
        return cleaned;
    }

    private void startSendingState(String status) {
        setButtonsEnabled(false);
        tvStatus.setText(status);
        timeoutHandler.removeCallbacks(authTimeoutRunnable);
        timeoutHandler.postDelayed(authTimeoutRunnable, AUTH_TIMEOUT_MS);
    }

    private void setButtonsEnabled(boolean enabled) {
        if (btnModePhone != null) btnModePhone.setEnabled(enabled);
        if (btnModeQr != null) btnModeQr.setEnabled(enabled);
        if (btnSendPhone != null) btnSendPhone.setEnabled(enabled);
        if (btnSendCode != null) btnSendCode.setEnabled(enabled);
        if (btnSendPassword != null) btnSendPassword.setEnabled(enabled);
    }

    private void updateModeTabs(boolean qrSelected) {
        if (btnModePhone == null || btnModeQr == null) return;
        btnModePhone.setText(qrSelected ? "Phone Number" : "[ Phone Number ]");
        btnModeQr.setText(qrSelected ? "[ QR Code ]" : "QR Code");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        TdLibManager.getInstance().addListener(this);
        updateWarpButtonLabel();
        String state = TdLibManager.getInstance().getCurrentAuthState();
        String extra = "authorizationStateWaitOtherDeviceConfirmation".equals(state)
                ? TdLibManager.getInstance().getQrAuthLink()
                : TdLibManager.getInstance().getPasswordHint();
        renderAuthState(state, extra);
    }

    @Override
    protected void onPause() {
        super.onPause();
        timeoutHandler.removeCallbacks(authTimeoutRunnable);
        timeoutHandler.removeCallbacks(resendTimer);
        TdLibManager.getInstance().removeListener(this);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (qrBitmap != null && !qrBitmap.isRecycled()) {
            qrBitmap.recycle();
            qrBitmap = null;
        }
    }

    private void updateWarpButtonLabel() {
        boolean active = ProxyManager.getInstance().isWarpEnabled();
        btnQuickWarp.setText(active ? "DPI Bypass: ON" : "DPI Bypass Relay");
    }

    private void renderQrCode(String link) {
        if (link == null || link.length() == 0) {
            tvQrLinkInfo.setText("Waiting for QR link from Telegram...");
            return;
        }
        tvQrLinkInfo.setText(link);
        if (link.equals(renderedQrLink) && qrBitmap != null && !qrBitmap.isRecycled()) {
            ivQrCode.setImageBitmap(qrBitmap);
            return;
        }
        Bitmap nextBmp = QrCodeGenerator.encodeToBitmap(link, 440);
        if (nextBmp != null) {
            ivQrCode.setImageBitmap(nextBmp);
            if (qrBitmap != null && !qrBitmap.isRecycled()) {
                qrBitmap.recycle();
            }
            qrBitmap = nextBmp;
            renderedQrLink = link;
        } else {
            tvQrLinkInfo.setText("QR render error. Use Copy tg:// Link below.");
        }
    }

    private void renderAuthState(String state, String extraData) {
        timeoutHandler.removeCallbacks(authTimeoutRunnable);
        timeoutHandler.removeCallbacks(resendTimer);
        boolean authInFlight = TdLibManager.getInstance().isAuthQueryInFlight();
        setButtonsEnabled(!authInFlight);

        stepPhone.setVisibility(View.GONE);
        stepQr.setVisibility(View.GONE);
        stepCode.setVisibility(View.GONE);
        stepPassword.setVisibility(View.GONE);
        stepRegister.setVisibility(View.GONE);

        boolean showTabs = "authorizationStateWaitPhoneNumber".equals(state)
                || "authorizationStateWaitTdlibParameters".equals(state)
                || "authorizationStateWaitOtherDeviceConfirmation".equals(state);
        layoutModeTabs.setVisibility(showTabs ? View.VISIBLE : View.GONE);

        if ("authorizationStateReady".equals(state)) {
            etPassword.setText("");
            openMainScreen();
        } else if ("authorizationStateWaitOtherDeviceConfirmation".equals(state)) {
            autoRetryAfterReset = false;
            updateModeTabs(true);
            stepQr.setVisibility(View.VISIBLE);
            String link = (extraData != null && extraData.length() > 0)
                    ? extraData
                    : TdLibManager.getInstance().getQrAuthLink();
            renderQrCode(link);
            tvStatus.setText("Scan QR code in Telegram (Settings → Devices → Link Desktop Device).");
        } else if ("authorizationStateWaitCode".equals(state)) {
            autoRetryAfterReset = false;
            stepCode.setVisibility(View.VISIBLE);
            tvStatus.setText(TdLibManager.getInstance().getCodeDeliveryText());
            resendTimer.run();
            etCode.requestFocus();
        } else if ("authorizationStateWaitPassword".equals(state)) {
            autoRetryAfterReset = false;
            stepPassword.setVisibility(View.VISIBLE);
            String hint = (extraData != null && extraData.length() > 0)
                    ? extraData
                    : TdLibManager.getInstance().getPasswordHint();
            tvPasswordHint.setText(hint != null && hint.length() > 0
                    ? "2FA Password Hint: " + hint
                    : "Two-Step Verification Password (no hint)");
            if (authInFlight) {
                tvStatus.setText("Checking 2FA password...");
                timeoutHandler.postDelayed(authTimeoutRunnable, AUTH_TIMEOUT_MS);
            } else {
                tvStatus.setText("Two-Step Verification enabled. Enter your cloud password.");
            }
            etPassword.requestFocus();
        } else if ("authorizationStateWaitRegistration".equals(state)) {
            autoRetryAfterReset = false;
            stepRegister.setVisibility(View.VISIBLE);
            tvStatus.setText("New phone number: enter your name.");
        } else if (TdLibManager.getInstance().isQrLoginRequested()) {
            updateModeTabs(true);
            stepQr.setVisibility(View.VISIBLE);
            tvQrLinkInfo.setText("Connecting to Telegram to generate QR token...");
            tvStatus.setText(TdLibManager.getInstance().getConnectionStateText()
                    + "\nRoute: " + ProxyManager.getInstance().getActiveProxySummary());
        } else {
            updateModeTabs(false);
            stepPhone.setVisibility(View.VISIBLE);
            if ("authorizationStateWaitPhoneNumber".equals(state) && autoRetryAfterReset && lastSubmittedPhone != null) {
                autoRetryAfterReset = false;
                startSendingState("Retrying phone via " + ProxyManager.getInstance().getActiveProxySummary() + "...");
                TdLibManager.getInstance().sendPhoneNumber(lastSubmittedPhone);
                return;
            }
            if (BuildConfig.TG_API_ID == 0 || BuildConfig.TG_API_HASH.length() == 0) {
                tvStatus.setText("Telegram API credentials are missing from this build.");
            } else {
                tvStatus.setText(TdLibManager.getInstance().getConnectionStateText()
                        + "\nRoute: " + ProxyManager.getInstance().getActiveProxySummary());
            }
        }
    }

    private void openMainScreen() {
        Intent intent = new Intent(this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    @Override
    public void onAuthorizationStateChanged(String stateType, String extraHint) {
        renderAuthState(stateType, extraHint);
    }

    @Override
    public void onConnectionStateChanged(String stateText) {
        String st = TdLibManager.getInstance().getCurrentAuthState();
        if (("authorizationStateWaitPhoneNumber".equals(st) || "authorizationStateWaitOtherDeviceConfirmation".equals(st))
                && BuildConfig.TG_API_ID != 0 && BuildConfig.TG_API_HASH.length() > 0
                && !TdLibManager.getInstance().isAuthQueryInFlight()) {
            tvStatus.setText(stateText + "\nRoute: " + ProxyManager.getInstance().getActiveProxySummary());
        }
    }

    @Override
    public void onChatsUpdated() {}

    @Override
    public void onNewMessage(MessageItem message) {}

    @Override
    public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}

    @Override public void onFileDownloaded(int fileId, String localPath) {}
    @Override public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {}
    @Override public void onMessageFetched(MessageItem message) {}
    @Override public void onMessagesDeleted(long chatId, long[] messageIds) {}

    @Override
    public void onError(int code, String message) {
        timeoutHandler.removeCallbacks(authTimeoutRunnable);
        TdLibManager manager = TdLibManager.getInstance();
        String state = manager.getCurrentAuthState();
        boolean waitingForPassword = "authorizationStateWaitPassword".equals(state);
        setButtonsEnabled(!waitingForPassword || !manager.isAuthQueryInFlight());
        if ("authorizationStateWaitCode".equals(state)) resendTimer.run();

        if (!waitingForPassword && message != null && message.contains("Another authorization query")) {
            if (!autoRetryAfterReset && lastSubmittedPhone != null && !TdLibManager.getInstance().isQrLoginRequested()) {
                autoRetryAfterReset = true;
                tvStatus.setText("Resetting stale auth query and retrying...");
                TdLibManager.getInstance().resetClient();
            } else {
                tvStatus.setText("Session reset. Select login method.");
                TdLibManager.getInstance().resetClient();
            }
            return;
        }
        autoRetryAfterReset = false;
        tvStatus.setText("Error " + code + ": " + message);
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
