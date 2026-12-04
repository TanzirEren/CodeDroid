package com.code.droid.build;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Database(entities = {Project.class}, version = 2, exportSchema = false)
public abstract class AppDatabase extends RoomDatabase {
    public static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static volatile AppDatabase INSTANCE;

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE projects ADD COLUMN workspacePath TEXT");
            db.execSQL("ALTER TABLE projects ADD COLUMN apkPath TEXT");
            db.execSQL("ALTER TABLE projects ADD COLUMN lastBuildAt INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE projects ADD COLUMN lastDurationMs INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE projects ADD COLUMN lastLogPath TEXT");
        }
    };

    public abstract ProjectDao projectDao();

    public static AppDatabase get(Context c) {
        if (INSTANCE == null) {
            synchronized (AppDatabase.class) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(c.getApplicationContext(),
                            AppDatabase.class, "codedroid.db")
                            .addMigrations(MIGRATION_1_2).build();
                }
            }
        }
        return INSTANCE;
    }
}
