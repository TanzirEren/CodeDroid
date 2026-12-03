package com.code.droid.build;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Scans a project zip and rejects anything that is not a Java-only Android Studio project. */
public final class ZipChecker {
    public static final int INFO = 0, WARN = 1, ERROR = 2, OK = 3;

    public interface Log {
        void line(String text, int level);
    }

    private ZipChecker() {}

    public static boolean check(File zip, Log log) {
        int javaFiles = 0, ktFiles = 0, gradleFiles = 0, total = 0;
        boolean hasSettings = false, hasWrapper = false, kotlinPlugin = false, hasManifest = false;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
            ZipEntry e;
            byte[] buf = new byte[8192];
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String n = e.getName().replace('\\', '/');
                String lower = n.toLowerCase();
                total++;
                if (lower.startsWith("__macosx/") || lower.contains("/build/") || lower.startsWith("build/")
                        || lower.contains("/.gradle/") || lower.startsWith(".gradle/")) continue;
                String base = lower.substring(lower.lastIndexOf('/') + 1);
                if (lower.endsWith(".java")) javaFiles++;
                else if (lower.endsWith(".kt")) ktFiles++;
                else if (base.equals("androidmanifest.xml")) hasManifest = true;
                else if (base.equals("settings.gradle") || base.equals("settings.gradle.kts")) hasSettings = true;
                else if (base.equals("gradle-wrapper.properties")) hasWrapper = true;
                else if (base.equals("build.gradle") || base.equals("build.gradle.kts")) {
                    gradleFiles++;
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    int r, read = 0;
                    while ((r = zis.read(buf)) > 0 && read < 512 * 1024) {
                        bo.write(buf, 0, r);
                        read += r;
                    }
                    String s = bo.toString("UTF-8").toLowerCase();
                    if (s.contains("org.jetbrains.kotlin") || s.contains("kotlin-android")
                            || s.contains("kotlin(\"android\")") || s.contains("id 'kotlin'")
                            || s.contains("id \"kotlin\"")) {
                        kotlinPlugin = true;
                    }
                }
            }
        } catch (Exception ex) {
            log.line("Cannot read zip: " + ex.getMessage(), ERROR);
            return false;
        }

        log.line("Entries: " + total + " | Java files: " + javaFiles + " | Gradle scripts: " + gradleFiles, INFO);
        boolean ok = true;
        if (!hasSettings) { log.line("settings.gradle not found. Is this an Android Studio project zip?", ERROR); ok = false; }
        if (!hasManifest) { log.line("AndroidManifest.xml not found.", ERROR); ok = false; }
        if (javaFiles == 0) { log.line("No .java source files found.", ERROR); ok = false; }
        if (ktFiles > 0) { log.line("Kotlin files found (" + ktFiles + "). Only Java projects are supported.", ERROR); ok = false; }
        if (kotlinPlugin) { log.line("Kotlin Gradle plugin detected. Only Java projects are supported.", ERROR); ok = false; }
        if (!hasWrapper) log.line("No Gradle wrapper found. The default Gradle version will be used.", WARN);
        if (ok) log.line("Project check passed: Java-only Android project.", OK);
        return ok;
    }
}
