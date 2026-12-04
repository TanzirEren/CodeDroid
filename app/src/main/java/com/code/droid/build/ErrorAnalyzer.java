package com.code.droid.build;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns a failed build log into a short summary, a hint and an optional action. */
public final class ErrorAnalyzer {
    public static final String ACTION_NONE = "none", ACTION_REPAIR = "repair", ACTION_REBUILD = "rebuild",
            ACTION_LICENSES = "licenses";

    public static final class Result {
        public String summary = "";
        public String hint = "";
        public String action = ACTION_NONE;
    }

    private static final Pattern JAVAC = Pattern.compile("^(\\S+\\.java):(\\d+): error: (.*)$");

    private ErrorAnalyzer() {}

    public static Result analyze(List<LogStore.Line> lines) {
        Result r = new Result();
        StringBuilder all = new StringBuilder();
        List<String> wrong = new ArrayList<>();
        List<String> javac = new ArrayList<>();
        boolean inWrong = false;
        boolean killed = false;
        for (LogStore.Line l : lines) {
            String t = l.text;
            all.append(t.toLowerCase(Locale.ROOT)).append('\n');
            if (t.startsWith("* What went wrong")) {
                inWrong = true;
                wrong.clear();
                continue;
            }
            if (inWrong) {
                if (t.startsWith("* Try") || t.startsWith("* Exception is") || t.startsWith("BUILD FAILED")) {
                    inWrong = false;
                } else if (wrong.size() < 25) {
                    wrong.add(t);
                }
            }
            Matcher m = JAVAC.matcher(t);
            if (m.find() && javac.size() < 6) {
                String path = m.group(1);
                int idx = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
                javac.add(path.substring(idx + 1) + ":" + m.group(2) + "  " + m.group(3));
            }
            if (t.contains("Killed") && !t.contains("Task") || t.contains("Gradle exit code: 137")) killed = true;
        }
        String s = all.toString();

        StringBuilder sum = new StringBuilder();
        for (String w : wrong) {
            if (w.trim().isEmpty() && sum.length() == 0) continue;
            sum.append(w).append('\n');
        }
        if (!javac.isEmpty()) {
            if (sum.length() > 0) sum.append('\n');
            sum.append("Compile errors:\n");
            for (String j : javac) sum.append(j).append('\n');
        }
        r.summary = sum.toString().trim();

        if (killed || s.contains("outofmemoryerror") || s.contains("java heap space") || s.contains("gc overhead")) {
            r.hint = "Phone ran out of memory. Close other apps, choose the Low memory preset and set workers to 1 in Settings.";
        } else if (s.contains("licenses have not been accepted") || s.contains("not accepted the license")) {
            r.hint = "Android SDK licenses were not accepted. Code Droid accepted them now. Tap Rebuild.";
            r.action = ACTION_LICENSES;
        } else if (s.contains("aapt2") && (s.contains("syntax error") || s.contains("exec format error")
                || s.contains("cannot execute") || s.contains("daemon startup failed") || s.contains("failed to start"))
                || s.contains("exec format error")) {
            r.hint = "aapt2 override or x86 binary problem. Tap Repair tools, then Rebuild.";
            r.action = ACTION_REPAIR;
        } else if (s.contains("unsupported class file major version") || s.contains("requires java 17")
                || s.contains("android gradle plugin requires java") || s.contains("unsupported major.minor")) {
            r.hint = "JDK mismatch. Only JDK 17 is installed. This project (or its AGP version) needs a different JDK.";
        } else if (s.contains("sdk location not found") || s.contains("failed to find target with hash string")
                || s.contains("failed to find build tools") || (s.contains("platform") && s.contains("not found"))) {
            r.hint = "An Android SDK component is missing. Tap Rebuild: the SDK preparation will run again.";
            r.action = ACTION_REBUILD;
        } else if (s.contains("could not resolve") || s.contains("unknownhostexception") || s.contains(" 429")
                || s.contains("connection timed out") || s.contains("connect timed out")
                || s.contains("sockettimeoutexception") || s.contains("could not get resource")
                || s.contains("connection reset")) {
            r.hint = "Network problem while downloading dependencies. Check your connection and Rebuild. "
                    + "Maven Central HTTP 429 can be temporary: wait a few minutes.";
            r.action = ACTION_REBUILD;
        } else if (!javac.isEmpty()) {
            r.hint = "Java compile errors. Fix the listed files and Rebuild.";
        }
        return r;
    }
}
