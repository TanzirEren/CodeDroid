package com.code.droid.build;

import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.io.File;

public class SettingsActivity extends AppCompatActivity {
    private TextView envInfo;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        envInfo = findViewById(R.id.tv_env_info);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_env).setOnClickListener(v ->
                startActivity(new Intent(this, SetupActivity.class)));
        findViewById(R.id.btn_repair).setOnClickListener(v -> {
            if (!EnvManager.isExtracted(this)) {
                Toast.makeText(this, "Install the build environment first", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent i = new Intent(this, SetupActivity.class);
            i.putExtra(SetupActivity.EXTRA_REPAIR, true);
            startActivity(i);
        });
        findViewById(R.id.btn_clear_cache).setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
                .setTitle("Clear Gradle cache?")
                .setMessage("All downloaded dependencies and Gradle distributions are deleted. "
                        + "The next build downloads them again.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Clear", (d, w) -> clearCache())
                .show());

        MaterialButtonToggleGroup mem = findViewById(R.id.group_memory);
        int[] memIds = {R.id.mem_low, R.id.mem_normal, R.id.mem_high};
        mem.check(memIds[BuildOptions.memoryPreset(this)]);
        mem.addOnButtonCheckedListener((g, checkedId, isChecked) -> {
            if (!isChecked) return;
            for (int i = 0; i < memIds.length; i++) if (memIds[i] == checkedId) BuildOptions.setMemoryPreset(this, i);
        });

        MaterialButtonToggleGroup wk = findViewById(R.id.group_workers);
        int w = BuildOptions.workers(this);
        wk.check(w == 1 ? R.id.w_1 : w == 4 ? R.id.w_4 : R.id.w_2);
        wk.addOnButtonCheckedListener((g, checkedId, isChecked) -> {
            if (!isChecked) return;
            BuildOptions.setWorkers(this, checkedId == R.id.w_1 ? 1 : checkedId == R.id.w_4 ? 4 : 2);
        });

        MaterialSwitch off = findViewById(R.id.sw_offline);
        off.setChecked(BuildOptions.offline(this));
        off.setOnCheckedChangeListener((b, c) -> BuildOptions.setOffline(this, c));
        MaterialSwitch wifi = findViewById(R.id.sw_wifi);
        wifi.setChecked(BuildOptions.wifiWarning(this));
        wifi.setOnCheckedChangeListener((b, c) -> BuildOptions.setWifiWarning(this, c));

        RecyclerView list = findViewById(R.id.list_themes);
        list.setLayoutManager(new GridLayoutManager(this, 2));
        list.setAdapter(new ThemeAdapter(ThemeManager.getIndex(this), index -> {
            ThemeManager.setIndex(this, index);
            recreate();
        }));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshInfo();
    }

    private void refreshInfo() {
        envInfo.setText("Status: " + EnvManager.statusText(this) + "\nCalculating disk usage...");
        new Thread(() -> {
            long env = EnvManager.dirSize(EnvManager.base(this));
            long cache = EnvManager.dirSize(EnvManager.gradleCache(this));
            String t = "Status: " + EnvManager.statusText(this) + "\nEnvironment: " + EnvManager.formatSize(env)
                    + "  |  Gradle cache: " + EnvManager.formatSize(cache);
            runOnUiThread(() -> envInfo.setText(t));
        }).start();
    }

    private void clearCache() {
        if (BuildManager.get().isRunning()) {
            Toast.makeText(this, "A build is running", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(() -> {
            File cache = EnvManager.gradleCache(this);
            EnvManager.deleteRecursive(cache);
            runOnUiThread(() -> {
                Toast.makeText(this, "Gradle cache cleared", Toast.LENGTH_SHORT).show();
                refreshInfo();
            });
        }).start();
    }
}
