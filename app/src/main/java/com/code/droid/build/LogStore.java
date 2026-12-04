package com.code.droid.build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** Log file format: one line per entry, "<L>|HH:mm:ss  text" where L is I, W, E or K (ok). */
public final class LogStore {
    private LogStore() {}

    public static final class Line {
        public final String time, text;
        public final int level;

        public Line(String time, String text, int level) {
            this.time = time;
            this.text = text;
            this.level = level;
        }
    }

    public static char code(int level) {
        switch (level) {
            case ZipChecker.WARN: return 'W';
            case ZipChecker.ERROR: return 'E';
            case ZipChecker.OK: return 'K';
            default: return 'I';
        }
    }

    public static int levelOf(char c) {
        switch (c) {
            case 'W': return ZipChecker.WARN;
            case 'E': return ZipChecker.ERROR;
            case 'K': return ZipChecker.OK;
            default: return ZipChecker.INFO;
        }
    }

    public static String format(Line l) {
        return code(l.level) + "|" + l.time + "  " + l.text;
    }

    static Line parse(String raw) {
        if (raw.length() >= 2 && raw.charAt(1) == '|') {
            int level = levelOf(raw.charAt(0));
            String rest = raw.substring(2);
            if (rest.length() >= 10) return new Line(rest.substring(0, 8), rest.substring(10), level);
            return new Line("", rest, level);
        }
        return new Line("", raw, ZipChecker.INFO);
    }

    /** Last maxLines lines of a log file (empty list when missing). */
    public static List<Line> readTail(File f, int maxLines) {
        ArrayDeque<Line> dq = new ArrayDeque<>();
        if (f == null || !f.isFile()) return new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String s;
            while ((s = r.readLine()) != null) {
                dq.addLast(parse(s));
                if (dq.size() > maxLines) dq.removeFirst();
            }
        } catch (Exception ignored) {
        }
        return new ArrayList<>(dq);
    }

    /** Plain text of the last maxBytes bytes of the log (prefixes removed). */
    public static String readClean(File f, long maxBytes) {
        if (f == null || !f.isFile()) return "";
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            long len = raf.length();
            long start = Math.max(0, len - maxBytes);
            raf.seek(start);
            byte[] b = new byte[(int) (len - start)];
            raf.readFully(b);
            String all = new String(b, StandardCharsets.UTF_8);
            String[] lines = all.split("\n");
            StringBuilder sb = new StringBuilder();
            for (int i = start > 0 ? 1 : 0; i < lines.length; i++) {
                Line l = parse(lines[i]);
                sb.append(l.time).append("  ").append(l.text).append('\n');
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** Writes a clean (prefix-free) copy of the log for sharing. */
    public static boolean exportClean(File src, File dst) {
        try {
            File parent = dst.getParentFile();
            if (parent != null) parent.mkdirs();
            try (FileOutputStream os = new FileOutputStream(dst)) {
                os.write(readClean(src, Long.MAX_VALUE / 4).getBytes(StandardCharsets.UTF_8));
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
