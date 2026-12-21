package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.service.MusicPlaybackService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.AnimationSettings;
import org.hologram.messenger.util.MemoryBudget;

/**
 * HoloGram account, AMOLED theme, and real-time Dalvik RAM diagnostics screen.
 */
public class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }

        findViewById(R.id.root_settings).setBackgroundColor(ThemeManager.getContentBackgroundColor(this));

        TextView tvAccount = (TextView) findViewById(R.id.tv_account_info);
        String name = TdLibManager.getInstance().getMyFullName();
        String phone = TdLibManager.getInstance().getMyPhone();
        tvAccount.setText((name.length() > 0 ? name : "Telegram User") + "\n+" + phone);
        findViewById(R.id.btn_my_profile).setOnClickListener(v ->
                startActivity(UserProfileActivity.newIntent(this, UserProfileActivity.MY_PROFILE)));

        TextView tvMem = (TextView) findViewById(R.id.tv_memory_stats);
        showMemoryStats(tvMem);
        EditText photoLimit = (EditText) findViewById(R.id.edit_photo_cache_limit);
        EditText ramLimit = (EditText) findViewById(R.id.edit_ram_limit);
        photoLimit.setText(MemoryBudget.photoMb());
        ramLimit.setText(MemoryBudget.ramMb());
        findViewById(R.id.btn_save_memory_limits).setOnClickListener(v -> {
            String photo = readLimit(photoLimit);
            String ram = readLimit(ramLimit);
            if (photo == null || ram == null) return;
            MemoryBudget.save(this, photo, ram);
            BitmapMemoryCache.getInstance().applyLimits();
            TdLibManager manager = TdLibManager.getInstance();
            manager.applyMemoryBudget();
            if (MemoryBudget.isOverRamTarget()) {
                BitmapMemoryCache.getInstance().clear();
                manager.trimMemoryCaches();
            }
            photoLimit.setText(photo);
            ramLimit.setText(ram);
            showMemoryStats(tvMem);
            Toast.makeText(this, R.string.memory_limits_saved, Toast.LENGTH_SHORT).show();
        });

        Switch switchDark = (Switch) findViewById(R.id.switch_holo_dark);
        Switch switchLate = (Switch) findViewById(R.id.switch_late_holo);
        Switch switchGradient = (Switch) findViewById(R.id.switch_holo_gradient);
        Switch switchBypass = (Switch) findViewById(R.id.switch_bypass_protected);
        bindAnimationSwitch(R.id.switch_animate_stickers, false);
        bindAnimationSwitch(R.id.switch_animate_emoji, true);
        switchDark.setChecked(ThemeManager.isHoloDark());
        switchDark.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                ThemeManager.setHoloDark(SettingsActivity.this, isChecked);
                recreate();
            }
        });
        switchLate.setChecked(ThemeManager.isLateHolo());
        switchLate.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                ThemeManager.setLateHolo(SettingsActivity.this, isChecked);
                recreate();
            }
        });
        switchGradient.setChecked(ThemeManager.isHoloGradient());
        switchGradient.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                ThemeManager.setHoloGradient(SettingsActivity.this, isChecked);
                recreate();
            }
        });
        switchBypass.setChecked(ThemeManager.isBypassProtected());
        switchBypass.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                ThemeManager.setBypassProtected(SettingsActivity.this, isChecked);
            }
        });

        findViewById(R.id.btn_clear_cache).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                BitmapMemoryCache.getInstance().clear();
                TdLibManager.getInstance().trimMemoryCaches();
                TdLibManager.getInstance().optimizeStorage();
                showMemoryStats(tvMem);
                Toast.makeText(SettingsActivity.this, "Memory & Storage Optimized", Toast.LENGTH_SHORT).show();
            }
        });

        findViewById(R.id.btn_logout).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopService(new Intent(SettingsActivity.this, MusicPlaybackService.class));
                TdLibManager.getInstance().logOut();
                Intent intent = new Intent(SettingsActivity.this, LoginActivity.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
                startActivity(intent);
                finish();
            }
        });
    }

    private void bindAnimationSwitch(int id, boolean emoji) {
        Switch toggle = (Switch) findViewById(id);
        toggle.setChecked(AnimationSettings.enabled(emoji));
        toggle.setOnCheckedChangeListener((button, enabled) -> AnimationSettings.set(this, emoji, enabled));
    }

    private void showMemoryStats(TextView view) {
        view.setText(getString(R.string.java_heap_usage, MemoryBudget.usedJavaBytes() / MemoryBudget.MB,
                Runtime.getRuntime().maxMemory() / MemoryBudget.MB));
    }

    private String readLimit(EditText field) {
        try {
            return MemoryBudget.normalize(field.getText().toString());
        } catch (NumberFormatException e) {
            field.setError(getString(R.string.memory_invalid_limit));
            return null;
        }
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
