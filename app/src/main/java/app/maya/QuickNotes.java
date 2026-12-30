package app.maya;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure-Java helper for {@code save_note}: formats and appends a dated note line without needing Linux tools or
 * opening any external app. On the phone {@link PhoneTools} appends to {@code Download/Maya/notes.txt} via
 * MediaStore (with an app-private fallback if MediaStore refuses).
 */
final class QuickNotes {
    static final String NAME = "save_note";
    static final String FILE_NAME = "notes.txt";
    static final String RELATIVE_DIR = "Download/Maya";
    static final int MAX_CHARS = 2000;

    private QuickNotes() {
    }

    /** Formats a single dated line: "[YYYY-MM-DD HH:mm] title: text" or "[YYYY-MM-DD HH:mm] text". Null if text is empty. */
    static String formatLine(String title, String text, long nowMs, TimeZone tz) {
        String body = clean(text);
        if (body.isEmpty()) return null;
        String heading = clean(title);
        if (heading.length() > 120) heading = heading.substring(0, 120).trim();
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US);
        if (tz != null) fmt.setTimeZone(tz);
        String stamp = fmt.format(new Date(nowMs));
        String full = heading.isEmpty() ? "[" + stamp + "] " + body : "[" + stamp + "] " + heading + ": " + body;
        return full.length() > MAX_CHARS ? full.substring(0, MAX_CHARS).trim() : full;
    }

    /** Appends one formatted note line to file (creating parent folders if needed). Returns the line written, or null. */
    static String appendToFile(File file, String title, String text, long nowMs, TimeZone tz) throws IOException {
        if (file == null) throw new IllegalArgumentException("file is null");
        String line = formatLine(title, text, nowMs, tz);
        if (line == null) return null;
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Could not create folder " + parent.getName());
        }
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(file, true), StandardCharsets.UTF_8)) {
            w.write(line);
            w.write('\n');
        }
        return line;
    }

    private static String clean(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
    }
}
