package com.code.droid.build;

import androidx.room.Entity;
import androidx.room.PrimaryKey;

@Entity(tableName = "projects")
public class Project {
    @PrimaryKey(autoGenerate = true)
    public long id;
    public String name;
    public String zipPath;
    public long createdAt;
    public String status; // New, Ready, Unsupported
}
