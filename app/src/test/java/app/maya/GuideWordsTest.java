package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The guiding trial: two apps only, a few whole commands, no guessing between two buttons, and a log of times only. */
public class GuideWordsTest {
    @Test
    public void onlySettingsAndYouTube() {
        assertEquals("Settings", GuideWords.app("com.android.settings"));
        assertEquals("YouTube", GuideWords.app("com.google.android.youtube"));
        for (String p : new String[]{null, "", "com.whatsapp", "com.android.systemui", "com.android.settings.fake", "com.google.android.youtube.music", "app.maya"}) {
            assertNull(p, GuideWords.app(p));
        }
    }

    @Test
    public void onlyWholeCommandsAreDoneHere() {
        assertEquals(GuideWords.Do.SCROLL_DOWN, GuideWords.command("Scroll down.").what);
        assertEquals(GuideWords.Do.SCROLL_UP, GuideWords.command("please scroll up").what);
        assertEquals(GuideWords.Do.BACK, GuideWords.command("Go back").what);
        assertEquals(GuideWords.Do.HOME, GuideWords.command("Maya, go home please").what);
        assertEquals("display", GuideWords.command("Tap on Display").on);
        assertEquals("wi fi", GuideWords.command("tap the Wi-Fi").on);
        for (String s : new String[]{"", "scroll", "how do I go back", "go back to the first page", "don't tap Display", "where is dark mode", "tap"}) {
            assertNull(s, GuideWords.command(s));
        }
    }

    private static final String SCREEN = "Screen 1080x2340 px\n\n## App window [com.android.settings] \"Settings\" (active)\n"
            + "[0] FrameLayout @540,1200 {scroll}\n"
            + "  [1] LinearLayout desc=\"Display\" @540,300 {click}\n    [2] TextView \"Display\" @200,300\n"
            + "  [3] LinearLayout @540,500 {click}\n    [4] TextView \"Wi-Fi\" @200,500\n"
            + "  [7] Button \"More\" @900,700 {click}\n  [12] Button \"More\" @900,1100 {click}\n"
            + "  [14] TextView \"Battery and device care\" @300,1300\n  [15] TextView \"Sounds and vibration\" @300,1400\n"
            + "\n## System window [com.android.systemui]\n[20] ImageView desc=\"Home\" @540,2300 {click}\n";

    @Test
    public void itTapsOneItemOrNone() {
        assertEquals("a row and its text are one", 1, GuideWords.match(SCREEN, "display"));
        assertEquals(4, GuideWords.match(SCREEN, "wifi"));
        assertEquals(14, GuideWords.match(SCREEN, "battery"));
        assertEquals(GuideWords.SEVERAL, GuideWords.match(SCREEN, "more"));
        assertEquals(GuideWords.NONE, GuideWords.match(SCREEN, "vibration"));
        assertEquals("only in the app itself", GuideWords.NONE, GuideWords.match(SCREEN, "home"));
        assertEquals(GuideWords.NONE, GuideWords.match(SCREEN.replace("com.android.settings", "com.example.shop"), "display"));
    }

    @Test
    public void theAnswerIsSaidAsItComes() {
        assertNull("a number may still come", GuideWords.said("12", false));
        assertEquals(12, GuideWords.item("12| Tap Display."));
        assertEquals(" Tap Display.", GuideWords.said("12| Tap Display.", true));
        assertEquals(GuideWords.NONE, GuideWords.item("-| Scroll down."));
        assertEquals("Scroll down first.", GuideWords.said("Scroll down first.", false));
        assertEquals(GuideWords.NONE, GuideWords.item("Scroll down first."));
        assertEquals(0, GuideWords.cut(" Tap Dis", true));
        assertEquals("not known yet to be the end", 0, GuideWords.cut(" Tap version 3.", true));
        assertEquals(13, GuideWords.cut(" Tap Display. Then", true));
        assertEquals(0, GuideWords.cut(" and then, wait", false));
    }

    @Test
    public void mailAndNumbersStayOut() {
        assertEquals("(e-mail)", GuideWords.mask("someone@example.com"));
        assertEquals("Call (number) now", GuideWords.mask("Call +10 0000 0000 now"));
        assertEquals("Android 16, 5000 mAh", GuideWords.mask("Android 16, 5000 mAh"));
    }

    @Test
    public void theLogHasTimesOnly() {
        GuideWords.Turn t = new GuideWords.Turn();
        t.app = "Settings";
        t.level(0.8f, 1000);
        t.level(0.1f, 1300);
        t.partial = 1200;
        t.micEnd = 1900;
        t.words = 2100;
        t.sent = 2110;
        t.acted = 2400;
        t.done = 2900;
        assertEquals("10:20:30,Settings,instant,200,900,1100,1110,,,1400,1900\n", t.row("10:20:30"));
        assertEquals(GuideWords.HEADER.split("\n")[1].split(",").length, t.row("10:20:30").trim().split(",", -1).length);
        t.loud = 0;
        assertEquals("no loudness told: the last words", 1200, t.spoke());
    }

    @Test
    public void aWholeCommandNeedsNoLongPause() {
        assertTrue(GuideWords.pauseMs("scroll down") < GuideWords.pauseMs("tap display"));
        assertTrue(GuideWords.pauseMs("where is") < LiveTurns.PAUSE_MS);
    }

    /** It starts off, waits elsewhere, goes through the tools' own gates and never answers a card. */
    @Test
    public void wiring() throws Exception {
        String live = source("CodexLive.java"), guide = source("GuideTrial.java");
        String start = live.substring(live.indexOf("static String start(Context c"), live.indexOf("static void end(String why)"));
        assertTrue(start.contains("GuideTrial.stop()"));
        assertTrue(live.contains("LiveTurns.inFront(visible, focused) || GuideTrial.over()"));
        assertTrue(guide.contains("n.isPassword()"));
        assertTrue(guide.contains("svc.callTool(\"tap\""));
        for (String own : new String[]{"performAction", "dispatchGesture", "performGlobalAction", "answerFromLive", "changeFromLive", "Log."}) {
            assertFalse(own, guide.contains(own));
        }
        assertNotNull(GuideWords.SYSTEM);
    }

    private static String source(String name) throws Exception {
        File f = new File("app/src/main/java/app/maya/" + name);
        if (!f.isFile()) f = new File("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
