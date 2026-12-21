package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ProxyConfig;
import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;

import java.util.ArrayList;
import java.util.List;

/**
 * Imported WARP profiles and TDLib's SOCKS5/MTProxy routes.
 */
public class ProxySettingsActivity extends Activity implements UpdateListener {

    private Switch switchWarp;
    private TextView tvWarpStatus;
    private RadioButton rbSocks5;
    private RadioButton rbMtproto;
    private EditText etServer;
    private EditText etPort;
    private EditText etUserOrSecret;
    private EditText etPassword;
    private EditText etProxyLink;
    private ListView lvProxies;

    private List<ProxyConfig> savedList = new ArrayList<>();
    private ArrayAdapter<String> listAdapter;
    private boolean updatingSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_proxy);

        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }

        findViewById(R.id.root_proxy).setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        switchWarp = (Switch) findViewById(R.id.switch_warp);
        tvWarpStatus = (TextView) findViewById(R.id.tv_warp_status);
        rbSocks5 = (RadioButton) findViewById(R.id.rb_socks5);
        rbMtproto = (RadioButton) findViewById(R.id.rb_mtproto);
        etServer = (EditText) findViewById(R.id.et_proxy_server);
        etPort = (EditText) findViewById(R.id.et_proxy_port);
        etUserOrSecret = (EditText) findViewById(R.id.et_proxy_user_secret);
        etPassword = (EditText) findViewById(R.id.et_proxy_pass);
        etProxyLink = (EditText) findViewById(R.id.et_proxy_link);
        lvProxies = (ListView) findViewById(R.id.lv_saved_proxies);

        refreshRoute();
        findViewById(R.id.btn_import_warp).setOnClickListener(v -> showWarpImport());
        switchWarp.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (updatingSwitch) return;
            ProxyManager manager = ProxyManager.getInstance();
            if (isChecked && !manager.hasWarpProfile()) {
                refreshRoute();
                showWarpImport();
                return;
            }
            manager.setWarpEnabled(isChecked, (active, message) -> {
                if (isFinishing()) return;
                refreshRoute();
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
            refreshRoute();
        });

        rbMtproto.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (isChecked) {
                    etUserOrSecret.setHint("MTProto Secret (hex / dd... / ee...)");
                    etPassword.setVisibility(View.GONE);
                } else {
                    etUserOrSecret.setHint("SOCKS5 Username (optional)");
                    etPassword.setVisibility(View.VISIBLE);
                }
            }
        });

        Button btnAddProxy = (Button) findViewById(R.id.btn_add_proxy);
        btnAddProxy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String srv = etServer.getText().toString().trim();
                String portStr = etPort.getText().toString().trim();
                if (srv.length() == 0 || portStr.length() == 0) {
                    Toast.makeText(ProxySettingsActivity.this, "Server and port required", Toast.LENGTH_SHORT).show();
                    return;
                }
                ProxyConfig cfg = new ProxyConfig();
                cfg.server = srv;
                try { cfg.port = Integer.parseInt(portStr); }
                catch (NumberFormatException ignored) { cfg.port = -1; }
                if (rbMtproto.isChecked()) {
                    cfg.type = ProxyConfig.TYPE_MTPROTO;
                    cfg.secret = etUserOrSecret.getText().toString().trim();
                } else {
                    cfg.type = ProxyConfig.TYPE_SOCKS5;
                    cfg.username = etUserOrSecret.getText().toString().trim();
                    cfg.password = etPassword.getText().toString();
                }
                if (!cfg.isValid()) {
                    Toast.makeText(ProxySettingsActivity.this, R.string.proxy_bad_configuration, Toast.LENGTH_SHORT).show();
                    return;
                }
                ProxyManager.getInstance().addAndEnableProxy(cfg);
                refreshRoute();
            }
        });

        findViewById(R.id.btn_import_link).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ProxyConfig parsed = ProxyManager.getInstance().parseTelegramProxyLink(etProxyLink.getText().toString());
                if (parsed != null) {
                    ProxyManager.getInstance().addAndEnableProxy(parsed);
                    etProxyLink.setText("");
                    refreshRoute();
                } else {
                    Toast.makeText(ProxySettingsActivity.this, "Invalid tg://proxy or tg://socks link", Toast.LENGTH_SHORT).show();
                }
            }
        });

        findViewById(R.id.btn_mtproxy_help).setOnClickListener(v -> openMtproxyHelp());

        findViewById(R.id.btn_disable_proxy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ProxyManager.getInstance().disableAllProxies();
                refreshRoute();
            }
        });

        lvProxies.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                ProxyConfig selected = savedList.get(position);
                ProxyManager.getInstance().enableExistingProxy(selected);
                refreshRoute();
            }
        });

        refreshSavedList();
    }

    private void refreshRoute() {
        ProxyManager manager = ProxyManager.getInstance();
        updatingSwitch = true;
        switchWarp.setChecked(manager.isWarpEnabled() || manager.isWarpStarting());
        updatingSwitch = false;
        updateStatusHeader();
        refreshSavedList();
    }

    private void showWarpImport() {
        EditText profile = new EditText(this);
        profile.setHint(R.string.warp_profile_hint);
        profile.setMinLines(5);
        profile.setMaxLines(10);
        profile.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        profile.setSaveEnabled(false);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.warp_profile_title)
                .setMessage(R.string.warp_profile_help).setView(profile)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null).create();
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            ProxyManager manager = ProxyManager.getInstance();
            try { manager.saveWarpProfile(profile.getText().toString()); }
            catch (IllegalArgumentException e) { profile.setError(e.getMessage()); return; }
            dialog.dismiss();
            manager.setWarpEnabled(true, (active, message) -> {
                if (isFinishing()) return;
                refreshRoute();
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
            });
            refreshRoute();
        });
    }

    private void openMtproxyHelp() {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://core.telegram.org/proxy#adding-a-proxy"))); }
        catch (ActivityNotFoundException e) { Toast.makeText(this, R.string.mtproxy_help_url, Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onResume() {
        super.onResume();
        TdLibManager.getInstance().addListener(this);
        refreshRoute();
    }

    @Override protected void onPause() {
        TdLibManager.getInstance().removeListener(this);
        super.onPause();
    }

    @Override public void onConnectionStateChanged(String state) { updateStatusHeader(); }

    private void updateStatusHeader() {
        String ping = TdLibManager.getInstance().getLastProxyPingStatus();
        ProxyManager manager = ProxyManager.getInstance();
        String base = "Route: " + manager.getActiveProxySummary();
        tvWarpStatus.setText(!manager.isWarpStarting() && !ping.isEmpty() ? base + " (" + ping + ")" : base);
    }

    private void refreshSavedList() {
        savedList = ProxyManager.getInstance().getProxies();
        List<String> labels = new ArrayList<>();
        for (ProxyConfig p : savedList) {
            labels.add((p.isEnabled && !ProxyManager.getInstance().isWarpEnabled() ? "[SELECTED] " : "") + p.getDisplayLabel());
        }
        listAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, labels);
        lvProxies.setAdapter(listAdapter);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
