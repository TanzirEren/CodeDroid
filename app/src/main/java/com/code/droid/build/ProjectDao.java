package com.code.droid.build;

import androidx.room.Dao;
import androidx.room.Delete;
import androidx.room.Insert;
import androidx.room.Query;

import java.util.List;

@Dao
public interface ProjectDao {
    @Insert
    long insert(Project p);

    @Query("SELECT * FROM projects ORDER BY createdAt DESC")
    List<Project> getAll();

    @Query("SELECT * FROM projects WHERE id = :id")
    Project get(long id);

    @Query("UPDATE projects SET status = :status WHERE id = :id")
    void setStatus(long id, String status);

    @Query("UPDATE projects SET workspacePath = :path WHERE id = :id")
    void setWorkspace(long id, String path);

    @Query("UPDATE projects SET apkPath = :apk WHERE id = :id")
    void setApk(long id, String apk);

    @Query("UPDATE projects SET lastLogPath = :log WHERE id = :id")
    void setLog(long id, String log);

    @Query("UPDATE projects SET status = :status, lastBuildAt = :at, lastDurationMs = :dur, "
            + "apkPath = :apk, lastLogPath = :log WHERE id = :id")
    void setResult(long id, String status, long at, long dur, String apk, String log);

    @Query("UPDATE projects SET status = 'Cancelled' WHERE status IN ('Building', 'Extracting')")
    void fixStale();

    @Delete
    void delete(Project p);
}
