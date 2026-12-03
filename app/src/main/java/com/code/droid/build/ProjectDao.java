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

    @Delete
    void delete(Project p);
}
