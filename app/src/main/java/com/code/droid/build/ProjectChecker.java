package com.code.droid.build;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Java-only / supported-project checks on a zip (quick) and on an extracted tree (full). */
public final class ProjectChecker {
    private ProjectChecker() {}

    public static final class Info {
        public boolean ok = true;
        public int javaFiles, ktFiles, gradleFiles, totalFiles;
        public boolean hasWrapper, hasWrapperJar, hasManifest, hasSettings;
        public int agpMajor = -1, agpMinor = -1;
        public String agpVersion = "";
    }

    private static final Pattern AGP1 = Pattern.compile("com\\.android\\.tools\\.build:gradle:(\\d+)\\.(\\d+)(\\.\\d+)?");
    private static final Pattern AGP2 = Pattern.compile(
            "com\\.android\\.(?:application|library)['\"]\\s*\\)?\\s*version\\s*\\(?\\s*['\"](\\d+)\\.(\\d+)(\\.\\d+)?");
    private static final Pattern AGP3 = Pattern.compile(
            "(?m)^\\s*(?:agp|androidGradlePlugin|android-gradle-plugin)\\s*=\\s*\"(\\d+)\\.(\\d+)(\\.\\d+)?");
    private static final Pattern KAPT = Pattern.compile("\\bkapt\\b|\\bksp\\b|com\\.google\\.devtools\\.ksp");
    private static final Pattern NDK = Pattern.compile("\\bndk\\s*\\{");

    /** Fast scan of the zip entry names: rejects Kotlin before anything is extracted. */
    public static boolean quickZipScan(File zip, ZipChecker.Log log) {
        int kt = 0;
        String first = null;
        try (ZipFile zf = new ZipFile(zip)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String n = e.getName().replace('\\', '/');
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.startsWith("__macosx/") || lower.contains("/__macosx/")) continue;
                if (lower.endsWith(".kt")) {
                    kt++;
                    if (first == null) first = n;
                }
            }
        } catch (Exception ex) {
            log.line("Cannot read zip: " + ex.getMessage(), ZipChecker.ERROR);
            return false;
        }
        if (kt > 0) {
            log.line("Kotlin files found (" + kt + ", e.g. " + first + "). Only Java projects are supported.", ZipChecker.ERROR);
            return false;
        }
        return true;
    }

    public static Info check(File root, ZipChecker.Log log) {
        Info in = new Info();
        List<String> kotlinReasons = new ArrayList<>();
        List<String> nativeReasons = new ArrayList<>();
        List<String> ktPaths = new ArrayList<>();
        boolean[] protobuf = {false};
        walk(root, root, false, in, kotlinReasons, nativeReasons, ktPaths, protobuf, log);

        log.line("Files: " + in.totalFiles + " | Java files: " + in.javaFiles + " | Gradle scripts: " + in.gradleFiles, ZipChecker.INFO);
        if (!in.hasSettings) { log.line("settings.gradle not found. Is this an Android Studio project zip?", ZipChecker.ERROR); in.ok = false; }
        if (!in.hasManifest) { log.line("AndroidManifest.xml not found.", ZipChecker.ERROR); in.ok = false; }
        if (in.javaFiles == 0) { log.line("No .java source files found.", ZipChecker.ERROR); in.ok = false; }
        if (in.ktFiles > 0) {
            log.line("Only Java projects are supported. Kotlin files found (" + in.ktFiles + "): " + join(ktPaths), ZipChecker.ERROR);
            in.ok = false;
        }
        for (String k : kotlinReasons) {
            log.line("Only Java projects are supported. " + k, ZipChecker.ERROR);
            in.ok = false;
        }
        for (String n : nativeReasons) {
            log.line("Native code is not supported (x86 toolchain needed): " + n, ZipChecker.ERROR);
            in.ok = false;
        }
        if (protobuf[0]) {
            log.line("The protobuf Gradle plugin is not supported (needs an x86 protoc binary).", ZipChecker.ERROR);
            in.ok = false;
        }
        if (in.agpMajor >= 0) {
            log.line("Android Gradle Plugin: " + in.agpVersion, ZipChecker.INFO);
            if (in.agpMajor < 7) {
                log.line("AGP " + in.agpVersion + " is too old. It needs JDK 8/11 but only JDK 17 is installed. Use AGP 7.3 or newer.", ZipChecker.ERROR);
                in.ok = false;
            } else if (in.agpMajor == 7 && in.agpMinor < 3) {
                log.line("AGP " + in.agpVersion + " may not work with JDK 17 (7.3+ is recommended).", ZipChecker.WARN);
            }
        }
        if (in.totalFiles > 8000 || in.javaFiles > 3000) {
            log.line("Large project: the build may be slow or run out of memory on this phone.", ZipChecker.WARN);
        }
        if (!in.hasWrapper) log.line("No Gradle wrapper found. Gradle 8.5 from the build environment will be used.", ZipChecker.WARN);
        if (in.ok) log.line("Project check passed: Java-only Android project.", ZipChecker.OK);
        return in;
    }

    private static String join(List<String> l) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < l.size() && i < 3; i++) {
            if (i > 0) sb.append(", ");
            sb.append(l.get(i));
        }
        return sb.toString();
    }

    private static void walk(File root, File dir, boolean inSrc, Info in, List<String> kotlin,
                             List<String> nat, List<String> ktPaths, boolean[] protobuf, ZipChecker.Log log) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            String name = f.getName();
            try {
                if (Files.isSymbolicLink(f.toPath())) continue;
            } catch (Exception ignored) {
            }
            if (f.isDirectory()) {
                if (name.equals(".git") || name.equals(".idea") || name.equals(".gradle")
                        || name.equals(".codedroid") || name.equals("__MACOSX")) continue;
                if (name.equals("build") && !inSrc) continue;
                walk(root, f, inSrc || name.equals("src"), in, kotlin, nat, ktPaths, protobuf, log);
                continue;
            }
            in.totalFiles++;
            String lower = name.toLowerCase(Locale.ROOT);
            String rel = f.getPath().substring(root.getPath().length() + 1);
            if (lower.endsWith(".java")) {
                in.javaFiles++;
            } else if (lower.endsWith(".kt")) {
                in.ktFiles++;
                if (ktPaths.size() < 3) ktPaths.add(rel);
            } else if (lower.equals("androidmanifest.xml")) {
                in.hasManifest = true;
            } else if (lower.equals("settings.gradle") || lower.equals("settings.gradle.kts")) {
                in.hasSettings = true;
                scanScript(f, rel, in, kotlin, nat, protobuf);
            } else if (lower.equals("gradle-wrapper.properties")) {
                in.hasWrapper = true;
            } else if (lower.equals("gradle-wrapper.jar")) {
                in.hasWrapperJar = true;
            } else if (lower.equals("cmakelists.txt") || lower.equals("android.mk") || lower.equals("application.mk")) {
                nat.add(rel);
            } else if (lower.endsWith(".gradle") || lower.endsWith(".gradle.kts")
                    || lower.equals("gradle.properties") || lower.equals("libs.versions.toml")) {
                if (!lower.equals("gradle.properties") && !lower.equals("libs.versions.toml")) in.gradleFiles++;
                scanScript(f, rel, in, kotlin, nat, protobuf);
            }
        }
    }

    private static void scanScript(File f, String rel, Info in, List<String> kotlin, List<String> nat, boolean[] protobuf) {
        String text;
        try (FileInputStream is = new FileInputStream(f)) {
            byte[] b = new byte[(int) Math.min(f.length(), 512 * 1024)];
            int n = 0, r;
            while (n < b.length && (r = is.read(b, n, b.length - n)) > 0) n += r;
            text = new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return;
        }
        String s = text.toLowerCase(Locale.ROOT);
        boolean props = f.getName().equals("gradle.properties");
        if (!props) {
            if (s.contains("org.jetbrains.kotlin") || s.contains("kotlin-android") || s.contains("kotlin(\"android\")")
                    || s.contains("kotlin('android')") || s.contains("id 'kotlin") || s.contains("id \"kotlin")
                    || s.contains("id(\"kotlin") || s.contains("kotlin-gradle-plugin") || s.contains("kotlin-kapt")) {
                kotlin.add("Kotlin Gradle plugin detected in " + rel + ".");
            } else if (KAPT.matcher(s).find()) {
                kotlin.add("kapt/ksp detected in " + rel + ".");
            }
            if (s.contains("externalnativebuild") || s.contains("cmake") || s.contains("ndkbuild")) {
                nat.add(rel + " (externalNativeBuild/cmake)");
            } else if (NDK.matcher(s).find()) {
                if (s.contains("modulename") || s.contains("ldlibs") || s.contains("cflags") || s.contains("cppflags")) {
                    nat.add(rel + " (ndk block with native settings)");
                }
            }
            if (s.contains("com.google.protobuf")) protobuf[0] = true;
            if (s.contains("jcenter()")) {
                // jcenter is read-only and may fail; only a hint.
            }
            Matcher m = AGP1.matcher(text);
            boolean found = m.find();
            if (!found) { m = AGP2.matcher(text); found = m.find(); }
            if (!found) { m = AGP3.matcher(text); found = m.find(); }
            if (found && in.agpMajor < 0) {
                in.agpMajor = Integer.parseInt(m.group(1));
                in.agpMinor = Integer.parseInt(m.group(2));
                in.agpVersion = m.group(1) + "." + m.group(2) + (m.group(3) == null ? "" : m.group(3));
            }
        } else {
            for (String line : s.split("\n")) {
                String t = line.trim();
                if (t.startsWith("kotlin.") || t.startsWith("android.kotlin") || t.contains("kapt")) {
                    kotlin.add("Kotlin setting in gradle.properties: " + t);
                    break;
                }
            }
        }
    }
}
