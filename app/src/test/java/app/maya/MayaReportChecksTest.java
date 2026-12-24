package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Plain-JVM check that MayaReport's list of checks stays in step with {@code CheckActivity.REPORT_CHECKS}.
 *
 * <p>CheckActivity's {@code checks()} and {@code report()} are private and use Android classes, so this reads the two
 * Java sources: the allowlist in {@code CheckActivity.REPORT_CHECKS}, and the checks MayaReport passes to
 * {@link CheckActivity#reportLine}, in order. It fails when either list changes without the other. It checks the
 * distinct names and their order only, not each lookup's logic (MayaReport's "linux" is written once in the missing
 * branch and once in the installed branch, so a name appears once here).
 */
public class MayaReportChecksTest {
    private static final Pattern REPORT_LINE = Pattern.compile("reportLine\\(\\s*\"([^\"]+)\"");
    private static final Pattern QUOTED = Pattern.compile("\"([^\"]+)\"");
    private static final Pattern ALLOWLIST = Pattern.compile("REPORT_CHECKS\\s*=\\s*\\{([^}]*)\\}");

    @Test
    public void mayaReportChecksMatchCheckActivityAllowlist() throws Exception {
        List<String> expected = allowedChecks(read(source("CheckActivity.java")));
        List<String> actual = reportChecks(read(source("MayaReport.java")));
        assertTrue("CheckActivity.REPORT_CHECKS must be found", expected.size() >= 2);
        assertTrue("MayaReport's reportLine calls must be found", actual.size() >= 2);
        assertEquals("MayaReport's checks must match CheckActivity.REPORT_CHECKS, in the same order", expected, actual);
    }

    private static List<String> allowedChecks(String source) {
        Matcher m = ALLOWLIST.matcher(source);
        return m.find() ? distinct(matches(QUOTED, m.group(1))) : new ArrayList<>();
    }

    private static List<String> reportChecks(String source) {
        return distinct(matches(REPORT_LINE, source));
    }

    private static List<String> matches(Pattern p, String text) {
        List<String> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    private static List<String> distinct(List<String> names) {
        List<String> out = new ArrayList<>(new java.util.LinkedHashSet<>(names));
        return out;
    }

    private static File source(String name) {
        File f = new File("src/main/java/app/maya/" + name);
        if (!f.isFile()) f = new File("app/src/main/java/app/maya/" + name);
        return f;
    }

    private static String read(File f) throws Exception {
        assertTrue(f.getName() + " must exist", f.isFile());
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
