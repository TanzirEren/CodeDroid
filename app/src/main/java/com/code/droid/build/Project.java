package com.code.droid.build;

import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "projects")
public class Project {
    public static final String NEW = "New", EXTRACTING = "Extracting", BUILDING = "Building",
            SUCCESS = "Success", FAILED = "Failed", CANCELLED = "Cancelled", UNSUPPORTED = "Unsupported";

    @PrimaryKey(autoGenerate = true)
    public long id;
    public String name;
    public String zipPath;
    public long createdAt;
    public String status; // see constants above
    public String workspacePath;
    public String apkPath;
    @ColumnInfo(defaultValue = "0")
    public long lastBuildAt;
    @ColumnInfo(defaultValue = "0")
    public long lastDurationMs;
    public String lastLogPath;
}
