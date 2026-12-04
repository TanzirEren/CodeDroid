package com.code.droid.build;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cleans raw process output: strips ANSI, drops progress bars, collapses repeats, assigns levels. */
public final class LogProcessor {
    public interface Sink {
        void line(String text, int level);
    }

    private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d?]*[ -/]*[@-~]");
    private static final Pattern PROGRESS = Pattern.compile("^\\[[=# ]*\\]\\s*\\d+%.*");
    private static final Pattern TASK = Pattern.compile("^> Task (\\S+)");

    private final Sink sink;
    private String last;
    private int repeat;
    private volatile String task = "";

    public LogProcessor(Sink sink) {
        this.sink = sink;
    }

    public String currentTask() { return task; }

    /** Cleans one raw line. Returns null when the line must be dropped. */
    public static String clean(String raw) {
        String s = ANSI.matcher(raw).replaceAll("");
        int end = s.length();
        while (end > 0 && Character.isWhitespace(s.charAt(end - 1))) end--;
        s = s.substring(0, end);
        if (PROGRESS.matcher(s).matches()) return null;
        return s;
    }

    public void feed(String raw) {
        for (String part : raw.split("\r")) {
            String s = clean(part);
            if (s == null) continue;
            if (s.equals(last)) {
                repeat++;
                continue;
            }
            flushRepeat();
            last = s;
            Matcher m = TASK.matcher(s);
            if (m.find()) task = m.group(1);
            sink.line(s, levelOf(s));
        }
    }

    private void flushRepeat() {
        if (repeat > 0 && last != null && !last.isEmpty()) {
            sink.line("(previous line repeated " + repeat + " more times)", ZipChecker.INFO);
        }
        repeat = 0;
    }

    public void flush() {
        flushRepeat();
        last = null;
    }

    public static int levelOf(String s) {
        String lower = s.toLowerCase(Locale.ROOT);
        if (s.contains("BUILD SUCCESSFUL")) return ZipChecker.OK;
        if (lower.contains("error:") || s.contains("FAILURE:") || s.contains("FAILED")
                || s.contains("* What went wrong") || s.contains("Exception") || s.contains("Caused by:")) {
            return ZipChecker.ERROR;
        }
        if (lower.contains("warning:") || s.contains("Deprecated")) return ZipChecker.WARN;
        return ZipChecker.INFO;
    }
}
