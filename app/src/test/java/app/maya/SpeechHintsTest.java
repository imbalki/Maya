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
        assertTrue("general shop names", hints.containsAll(Arrays.asList("Amazon", "Flipkart", "Walmart", "eBay")));
        assertTrue("Indian shop names", hints.containsAll(Arrays.asList("Myntra", "Nykaa", "Zepto", "Blinkit", "Swiggy", "Zomato", "Decathlon", "BigBasket")));
        assertTrue("product brand names", hints.containsAll(Arrays.asList("Samsung", "Galaxy", "iPhone", "OnePlus", "Puma", "Nike", "Sony")));
        assertTrue("general product words", hints.contains("grocery") || hints.contains("supermarket"));
        assertFalse("none of the owner's shops", hints.contains("Anna") || hints.contains("Carl"));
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
        for (int i = 0; i < 250; i++) apps.add("Sample" + (char) ('A' + (i / 26)) + (char) ('A' + (i % 26)));
        List<String> hints = SpeechHints.build(apps, Arrays.asList("Alpha Beta Gamma Delta Epsilon"), 100);
        assertEquals(100, hints.size());
        assertTrue(hints.size() <= 100);
        java.util.Set<String> lower = new java.util.HashSet<>();
        for (String h : hints) assertTrue("unique", lower.add(h.toLowerCase(java.util.Locale.ROOT)));
        List<String> small = SpeechHints.build(Arrays.asList("Maps", "Maya"), Arrays.asList("Spotify Spotify"), 20);
        assertTrue(small.size() <= 20);
        int maya = 0, spotify = 0;
        for (String h : small) {
            if (h.equalsIgnoreCase("Maya")) maya++;
            if ("Spotify".equals(h)) spotify++;
        }
        assertEquals(1, maya);
        assertEquals(1, spotify);
    }

    @Test
    public void extrasOnlyOnAndroid13AndOncePerStart() throws Exception {
        String hints = source("app/src/main/java/app/maya/SpeechHints.java");
        assertTrue(hints.contains("RecognizerIntent.EXTRA_BIASING_STRINGS"));
        assertTrue(hints.contains("Build.VERSION.SDK_INT < 33"));
        assertTrue(hints.contains("putStringArrayListExtra"));
        assertTrue("app names warmed on a background thread", hints.contains("new Thread("));
        assertTrue("at most every 10 minutes", hints.contains("APP_NAMES_MS"));
        assertFalse("never reads contacts", hints.contains("ContactsContract"));
        String voice = source("app/src/main/java/app/maya/Voice.java");
        int startRun = voice.indexOf("private static StartResult startRun(");
        int startPhone = voice.indexOf("private static void startPhone(", startRun);
        int watchPipe = voice.indexOf("private static void watchPipe(", startPhone);
        assertTrue(startRun >= 0 && startPhone > startRun && watchPipe > startPhone);
        assertEquals("one hint call in startRun", 1, count(voice.substring(startRun, startPhone), "SpeechHints."));
        assertEquals("one hint call in startPhone", 1, count(voice.substring(startPhone, watchPipe), "SpeechHints."));
        assertTrue("shop list is biasing strings, not contacts", hints.contains("static final String[] SHOP"));
        String prompt = source("linux/system-prompt.md");
        assertTrue("confirm an odd shop or product word before a long job",
                prompt.contains("odd") && prompt.toLowerCase().contains("long")
                        && prompt.contains("shop") && prompt.contains("ask"));
        String ask = source("app/src/main/java/app/maya/Tools.java");
        assertTrue(ask.contains("odd shop or product"));
        String lite = source("linux/lite-prompt.md");
        assertTrue("lite prompt confirms odd shop or product word",
                lite.contains("odd shop or product"));
    }

    private static int count(String s, String needle) {
        int n = 0;
        for (int i = s.indexOf(needle); i >= 0; i = s.indexOf(needle, i + needle.length())) n++;
        return n;
    }
}
