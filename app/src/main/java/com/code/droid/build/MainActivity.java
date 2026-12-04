package com.code.droid.build;

import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.textfield.TextInputEditText;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;

public class MainActivity extends AppCompatActivity implements ProjectAdapter.Listener {
    private ProjectAdapter adapter;
    private View emptyView;
    private int appliedTheme;
    private Uri pickedUri;
    private TextView pickedLabel;

    private final ActivityResultLauncher<String[]> picker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri == null) return;
                pickedUri = uri;
                if (pickedLabel != null) pickedLabel.setText(queryName(uri));
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        ThemeManager.apply(this);
        appliedTheme = ThemeManager.getIndex(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        emptyView = findViewById(R.id.empty_view);
        RecyclerView list = findViewById(R.id.list_projects);
        list.setLayoutManager(new LinearLayoutManager(this));
        adapter = new ProjectAdapter(this);
        list.setAdapter(adapter);
        findViewById(R.id.btn_settings).setOnClickListener(v ->
                startActivity(new Intent(this, SettingsActivity.class)));
        ExtendedFloatingActionButton fab = findViewById(R.id.fab_new);
        fab.setOnClickListener(v -> {
            if (EnvManager.isReady(this)) {
                showNewProjectDialog();
            } else {
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Build environment not installed")
                        .setMessage("Real builds need the Linux build environment (about 1.5 GB). Set it up now?")
                        .setNegativeButton("Skip", (d, w) -> showNewProjectDialog())
                        .setPositiveButton("Set up", (d, w) -> startActivity(new Intent(this, SetupActivity.class)))
                        .show();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (appliedTheme != ThemeManager.getIndex(this)) {
            recreate();
            return;
        }
        loadProjects();
    }

    private void loadProjects() {
        AppDatabase.IO.execute(() -> {
            List<Project> all = AppDatabase.get(this).projectDao().getAll();
            runOnUiThread(() -> {
                adapter.setItems(all);
                emptyView.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
            });
        });
    }

    private void showNewProjectDialog() {
        pickedUri = null;
        View v = getLayoutInflater().inflate(R.layout.dialog_new_project, null);
        TextInputEditText nameEt = v.findViewById(R.id.et_name);
        MaterialButton pickBtn = v.findViewById(R.id.btn_pick);
        pickedLabel = v.findViewById(R.id.tv_picked);
        pickedLabel.setText(R.string.no_zip_selected);
        pickBtn.setOnClickListener(x -> picker.launch(new String[]{
                "application/zip", "application/x-zip-compressed", "application/octet-stream"}));

        AlertDialog d = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.new_project)
                .setView(v)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.build, null)
                .create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(b -> {
            String name = nameEt.getText() == null ? "" : nameEt.getText().toString().trim();
            if (name.isEmpty()) {
                nameEt.setError("Enter a project name");
                return;
            }
            if (pickedUri == null) {
                Toast.makeText(this, "Select a project .zip first", Toast.LENGTH_SHORT).show();
                return;
            }
            d.dismiss();
            startBuild(name, pickedUri);
        });
    }

    private void startBuild(String name, Uri uri) {
        AppDatabase.IO.execute(() -> {
            try {
                File dir = new File(getFilesDir(), "projects/" + System.currentTimeMillis());
                if (!dir.mkdirs()) throw new Exception("Cannot create project folder");
                File out = new File(dir, "source.zip");
                try (InputStream in = getContentResolver().openInputStream(uri);
                     OutputStream os = new FileOutputStream(out)) {
                    if (in == null) throw new Exception("Cannot open selected file");
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
                }
                Project p = new Project();
                p.name = name;
                p.zipPath = out.getAbsolutePath();
                p.createdAt = System.currentTimeMillis();
                p.status = "New";
                long id = AppDatabase.get(this).projectDao().insert(p);
                runOnUiThread(() -> {
                    Intent i = new Intent(this, BuildActivity.class);
                    i.putExtra(BuildActivity.EXTRA_ID, id);
                    i.putExtra(BuildActivity.EXTRA_AUTO_START, EnvManager.isReady(this));
                    startActivity(i);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Failed: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private String queryName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {
        }
        return uri.getLastPathSegment();
    }

    @Override
    public void onClick(Project p) {
        Intent i = new Intent(this, BuildActivity.class);
        i.putExtra(BuildActivity.EXTRA_ID, p.id);
        startActivity(i);
    }

    @Override
    public void onLongClick(Project p) {
        new MaterialAlertDialogBuilder(this)
                .setTitle("Delete project?")
                .setMessage(p.name)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Delete", (dlg, w) -> AppDatabase.IO.execute(() -> {
                    if (BuildManager.get().runningProjectId() == p.id) {
                        runOnUiThread(() -> Toast.makeText(this, "Cancel the running build first", Toast.LENGTH_SHORT).show());
                        return;
                    }
                    try {
                        File zip = new File(p.zipPath);
                        File dir = zip.getParentFile();
                        if (dir != null) EnvManager.deleteRecursive(dir);
                        WorkspaceManager.deleteWorkspace(this, p.id);
                        EnvManager.deleteRecursive(new File(new File(getFilesDir(), "logs"), String.valueOf(p.id)));
                    } catch (Exception ignored) {
                    }
                    AppDatabase.get(this).projectDao().delete(p);
                    loadProjects();
                }))
                .show();
    }
}
