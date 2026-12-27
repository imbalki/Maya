package app.maya;

import static org.junit.Assert.*;
import org.junit.Test;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class SpeechHintsTest {
    private static String source(String path) throws Exception {
        File f = new File(path);
        if (!f.isFile() && path.startsWith("app/")) f = new File(path.substring(4));
        if (!f.isFile()) f = new File("../" + path);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static void assertClean(List<String> hints) {
        for (String h : hints) {
            assertFalse("no digits: " + h, h.matches(".*\\d.*"));
            assertFalse("no mail address: " + h, h.contains("@"));
            assertFalse("letters and spaces only: " + h, !h.matches("[\\p{L}]+( [\\p{L}]+)*"));
        }
    }

    @Test
    public void fixedNamesAppsAndChatNamesAreIncluded() {
        List<String> hints = SpeechHints.build(
                Arrays.asList("WhatsApp", "Google Maps", "Bad 123", "a@b.com", "lowercase", "X", "ZARA"),
                Arrays.asList("Open Spotify and message Alice about ChatGPT.", "Mail bob@example.com or visit https://Example.com/Path1"),
                100);
        assertTrue(hints.containsAll(Arrays.asList("Maya", "OpenCode", "OpenRouter", "Claude", "Gemini", "ChatGPT", "YouTube")));
        assertTrue(hints.contains("WhatsApp"));
        assertTrue(hints.contains("Google Maps"));
        assertTrue(hints.contains("Spotify"));
        assertFalse("no numbers", hints.contains("Bad 123"));
        assertFalse("no mail address", hints.contains("a@b.com"));
        assertFalse("no lowercase names", hints.contains("lowercase"));
        assertFalse("no single letter", hints.contains("X"));
        assertFalse("no all-cap acronyms", hints.contains("ZARA"));
        assertFalse("no contact name after message", hints.contains("Alice"));
        assertFalse("no mail local part", hints.contains("bob"));
        assertFalse("no site words", hints.contains("Example"));
        assertFalse(hints.contains("http") || hints.contains("https"));
        assertClean(hints);
    }

    @Test
    public void listIsCappedDeduplicatedAndNeverOverHundred() {
        List<String> apps = new ArrayList<>();
        for (int i = 0; i < 250; i++) apps.add("Sample" + (char) ('A' + (i % 26)));
        List<String> hints = SpeechHints.build(apps, Arrays.asList("Alpha Beta Gamma Delta Epsilon"), 100);
        assertTrue(hints.size() <= 100);
        assertEquals(hints.size(), new java.util.HashSet<>(hints.stream().map(String::toLowerCase).toList()).size());
        List<String> small = SpeechHints.build(Arrays.asList("Maps", "Maya"), Arrays.asList("Spotify Spotify"), 5);
        assertTrue(small.size() <= 5);
        assertEquals(1, small.stream().filter(s -> s.equalsIgnoreCase("Maya")).count());
        assertEquals(1, small.stream().filter(s -> s.equals("Spotify")).count());
    }

    @Test
    public void extrasOnlyOnAndroid13AndOncePerStart() throws Exception {
        String hints = source("app/src/main/java/app/maya/SpeechHints.java");
        assertTrue(hints.contains("RecognizerIntent.EXTRA_BIASING_STRINGS"));
        assertTrue(hints.contains("Build.VERSION.SDK_INT < 33"));
        assertTrue(hints.contains("putStringArrayListExtra"));
        assertFalse("never reads contacts", hints.contains("ContactsContract"));
        String voice = source("app/src/main/java/app/maya/Voice.java");
        int startRun = voice.indexOf("private static StartResult startRun(");
        int startPhone = voice.indexOf("private static void startPhone(", startRun);
        int phoneRun = voice.indexOf("private static Object phoneRun;", startPhone);
        assertTrue(startRun >= 0 && startPhone > startRun && phoneRun > startPhone);
        assertEquals("one hint call in startRun", 1, count(voice.substring(startRun, startPhone), "SpeechHints."));
        assertEquals("one hint call in startPhone", 1, count(voice.substring(startPhone, phoneRun), "SpeechHints."));
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + needle.length())) n++;
        return n;
    }
}
