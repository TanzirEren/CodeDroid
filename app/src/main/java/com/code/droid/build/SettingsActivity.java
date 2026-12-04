package com.code.droid.build;

import android.content.Intent;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

public class SettingsActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        findViewById(R.id.btn_back).setOnClickListener(v -> finish());
        findViewById(R.id.btn_env).setOnClickListener(v ->
                startActivity(new Intent(this, SetupActivity.class)));
        RecyclerView list = findViewById(R.id.list_themes);
        list.setLayoutManager(new GridLayoutManager(this, 2));
        list.setAdapter(new ThemeAdapter(ThemeManager.getIndex(this), index -> {
            ThemeManager.setIndex(this, index);
            recreate();
        }));
    }
}
