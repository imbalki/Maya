package app.maya;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/** Pure JVM unit tests for Q1-looks fixes: dialog contrast, bottom bar stacking, notification timing, setup wording. */
public class MayaQ1LooksTest {

    private static File appDir() {
        File dir = new File("src/main");
        if (dir.isDirectory()) return dir;
        dir = new File("app/src/main");
        assertTrue("app/src/main not found", dir.isDirectory());
        return dir;
    }

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    private static String readSource(String name) throws Exception {
        return read(new File(appDir(), "java/app/maya/" + name));
    }

    private static String readRes(String path) throws Exception {
        return read(new File(appDir(), "res/" + path));
    }

    @Test
    public void dialogColorsHaveHighContrastInEveryLightPaletteAndDark() {
        for (String colour : MayaSettings.COLOURS) {
            assertDialogContrast(colour, MayaLook.light(colour));
        }
        assertDialogContrast("Dark", MayaLook.dark());
        assertNotEquals(MayaDialog.themeRes(false), MayaDialog.themeRes(true));
        assertEquals(android.R.style.Theme_DeviceDefault_Light_Dialog_Alert, MayaDialog.themeRes(false));
        assertEquals(android.R.style.Theme_DeviceDefault_Dialog_Alert, MayaDialog.themeRes(true));
    }

    private static void assertDialogContrast(String name, MayaLook.Palette p) {
        MayaDialog.Colors c = MayaDialog.colors(p);
        assertEquals(name + " surface matches card", p.card, c.surface);
        assertRatio(name + " title/surface", c.title, c.surface);
        assertRatio(name + " message/surface", c.message, c.surface);
        assertRatio(name + " positive/surface", c.positive, c.surface);
        assertRatio(name + " negative/surface", c.negative, c.surface);
        assertRatio(name + " neutral/surface", c.neutral, c.surface);
    }

    private static void assertRatio(String label, int fg, int bg) {
        double r = MayaLook.contrast(fg, bg);
        assertTrue(label + " contrast too low: " + r, r >= 4.5);
    }

    @Test
    public void everyMayaScreenUsesSharedDialogHelperAndKeepsUiProtect() throws Exception {
        File javaDir = new File(appDir(), "java/app/maya");
        File[] files = javaDir.listFiles((d, name) -> name.startsWith("Maya") && name.endsWith(".java"));
        assertTrue("Expected Maya*.java files", files != null && files.length > 0);
        for (File f : files) {
            if ("MayaDialog.java".equals(f.getName())) continue;
            String src = read(f);
            assertFalse(f.getName() + " must use MayaDialog.builder instead of raw new AlertDialog.Builder",
                    src.contains("new AlertDialog.Builder("));
        }
        assertTrue(readSource("MayaAboutActivity.java").contains("Ui.protect(d.getWindow().getDecorView())"));
        assertTrue(readSource("MayaReportActivity.java").contains("Ui.protect(d.getWindow().getDecorView())"));
    }

    @Test
    public void bottomNavStacksAtLargeTextOrOverflowAndKeepsNormalUnchanged() {
        // Normal English 100% text on 360dp and 411dp keeps the horizontal pill.
        assertFalse(MayaJoin.stackBottomNav(1.0f, 360f, 46f, false));
        assertFalse(MayaJoin.stackBottomNav(1.0f, 411f, 46f, false));
        // 200% text and 130% text always stack so Home, Activity, You are shown in full.
        assertTrue(MayaJoin.stackBottomNav(2.0f, 360f, 46f, false));
        assertTrue(MayaJoin.stackBottomNav(2.0f, 411f, 46f, false));
        assertTrue(MayaJoin.stackBottomNav(1.3f, 360f, 46f, false));
        // Wide translated labels (e.g. Hindi/Tamil) or a running badge at 360dp also stack instead of clipping.
        assertTrue(MayaJoin.stackBottomNav(1.0f, 360f, 60f, false));
        assertTrue(MayaJoin.stackBottomNav(1.0f, 360f, 46f, true));
        assertTrue(MayaJoin.stackBottomNav(1.0f, 320f, 46f, false));
    }

    @Test
    public void notificationPermissionWaitsForFirstTaskOrBackgroundWork() throws Exception {
        // Never on cold launch (even on API 33+, ungranted, onboarded, never asked).
        assertFalse(NotifyPrompt.shouldAsk(35, false, true, false, NotifyPrompt.Trigger.COLD_LAUNCH));
        // Never before API 33, when already granted, before onboarding, when already asked, or with null trigger.
        assertFalse(NotifyPrompt.shouldAsk(32, false, true, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertFalse(NotifyPrompt.shouldAsk(35, true, true, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertFalse(NotifyPrompt.shouldAsk(35, false, false, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertFalse(NotifyPrompt.shouldAsk(35, false, true, true, NotifyPrompt.Trigger.FIRST_TASK));
        assertFalse(NotifyPrompt.shouldAsk(35, false, true, false, null));
        // Asked once when first task or background work starts after onboarding.
        assertTrue(NotifyPrompt.shouldAsk(33, false, true, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertTrue(NotifyPrompt.shouldAsk(35, false, true, false, NotifyPrompt.Trigger.BACKGROUND_WORK));

        String main = readSource("MainActivity.java");
        assertFalse("MainActivity must not ask POST_NOTIFICATIONS at cold launch",
                main.contains("POST_NOTIFICATIONS"));
    }

    @Test
    public void notificationTriggersAndOnlyOnceRuleHold() throws Exception {
        // Every trigger is blocked when SDK < 33, already granted, or already asked once.
        for (NotifyPrompt.Trigger t : NotifyPrompt.Trigger.values()) {
            assertFalse("SDK 32 blocked for " + t,
                    NotifyPrompt.shouldAsk(32, false, true, false, true, t));
            assertFalse("Granted blocked for " + t,
                    NotifyPrompt.shouldAsk(35, true, true, false, true, t));
            assertFalse("Only once overall for " + t,
                    NotifyPrompt.shouldAsk(35, false, true, true, true, t));
        }

        // Cold launch never asks regardless of onboarding or pending flag.
        assertFalse(NotifyPrompt.shouldAsk(35, false, false, false, false, NotifyPrompt.Trigger.COLD_LAUNCH));
        assertFalse(NotifyPrompt.shouldAsk(35, false, true, false, true, NotifyPrompt.Trigger.COLD_LAUNCH));

        // Setup download asks after tap even before onboarding finishes.
        assertTrue(NotifyPrompt.shouldAsk(35, false, false, false, false, NotifyPrompt.Trigger.SETUP_DOWNLOAD));
        assertTrue(NotifyPrompt.shouldAsk(33, false, true, false, false, NotifyPrompt.Trigger.SETUP_DOWNLOAD));

        // First task and background work ask once when directly triggered on Maya's own screen.
        assertTrue(NotifyPrompt.shouldAsk(33, false, false, false, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertTrue(NotifyPrompt.shouldAsk(35, false, true, false, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertTrue(NotifyPrompt.shouldAsk(33, false, false, false, false, NotifyPrompt.Trigger.BACKGROUND_WORK));
        assertTrue(NotifyPrompt.shouldAsk(35, false, true, false, false, NotifyPrompt.Trigger.BACKGROUND_WORK));

        // Deferred Home prompt fires ONLY after onboarding is done AND a headless task ran.
        assertFalse(NotifyPrompt.shouldAsk(35, false, false, false, false, NotifyPrompt.Trigger.DEFERRED_HOME));
        assertFalse(NotifyPrompt.shouldAsk(35, false, false, false, true, NotifyPrompt.Trigger.DEFERRED_HOME));
        assertFalse(NotifyPrompt.shouldAsk(35, false, true, false, false, NotifyPrompt.Trigger.DEFERRED_HOME));
        assertTrue(NotifyPrompt.shouldAsk(35, false, true, false, true, NotifyPrompt.Trigger.DEFERRED_HOME));

        // Headless tasks mark pending only when prompt can still be asked.
        assertFalse(NotifyPrompt.shouldMarkPending(32, false, false));
        assertFalse(NotifyPrompt.shouldMarkPending(35, true, false));
        assertFalse(NotifyPrompt.shouldMarkPending(35, false, true));
        assertTrue(NotifyPrompt.shouldMarkPending(33, false, false));
        assertTrue(NotifyPrompt.shouldMarkPending(35, false, false));

        // Source guards: setup downloads, schedule/routine screens, headless starters, and safe send ordering.
        assertTrue(readSource("OnboardingActivity.java").contains("Trigger.SETUP_DOWNLOAD"));
        assertTrue(readSource("SignInActivity.java").contains("Trigger.SETUP_DOWNLOAD"));
        assertTrue(readSource("SchedulesActivity.java").contains("Trigger.BACKGROUND_WORK"));
        assertTrue(readSource("RoutinesActivity.java").contains("Trigger.BACKGROUND_WORK"));
        assertTrue(readSource("RoutinesActivity.java").contains("NotifyPrompt.markPending("));
        assertTrue(readSource("ChatHub.java").contains("NotifyPrompt.markPending("));
        assertTrue(readSource("CodexLive.java").contains("NotifyPrompt.markPending("));

        String main = readSource("MainActivity.java");
        assertTrue(main.contains("Trigger.DEFERRED_HOME"));
        int archIdx = main.indexOf("private void setArchivedView");
        assertTrue(archIdx >= 0);
        int archEnd = main.indexOf('}', archIdx);
        assertFalse("DEFERRED_HOME must not fire in setArchivedView",
                main.substring(archIdx, archEnd).contains("DEFERRED_HOME"));

        String chat = readSource("ChatActivity.java");
        assertTrue(chat.contains("Trigger.BACKGROUND_WORK"));
        int sendIdx = chat.indexOf("private void send() {");
        assertTrue(sendIdx >= 0);
        int askIdx = chat.indexOf("NotifyPrompt.wouldAsk(this, NotifyPrompt.Trigger.FIRST_TASK)", sendIdx);
        int dispatchIdx = chat.indexOf("hub.sendFromUser(", sendIdx);
        assertTrue("FIRST_TASK must be asked before dispatching to ChatHub", askIdx > sendIdx && askIdx < dispatchIdx);
        assertTrue("ChatActivity must flush pending send on permission result",
                chat.contains("if (code == NotifyPrompt.REQUEST_CODE) flushPendingNotifySend();"));
        assertTrue("NotifyPrompt clears pending and marks asked before requestPermissions",
                readSource("NotifyPrompt.java").indexOf("Prefs.setNotifyAsked(activity, true)")
                        < readSource("NotifyPrompt.java").indexOf("activity.requestPermissions("));
    }

    @Test
    public void setupStep3ShowsSignInSentenceOnlyWhenAgentNeedsSignIn() throws Exception {
        assertFalse("OpenCode free AI needs no sign-in", MayaJoin.agentNeedsSignIn("opencode", false, false));
        assertFalse("Local model needs no sign-in", MayaJoin.agentNeedsSignIn("opencode", true, false));
        assertFalse("Local setup overrides OpenRouter", MayaJoin.agentNeedsSignIn("opencode", true, true));
        assertTrue("OpenRouter needs key/sign-in", MayaJoin.agentNeedsSignIn("opencode", false, true));
        for (String agent : new String[]{"claude", "codex", "agy", "grok", "copilot", "pi", "vibe", "muse", "hermes", "both"}) {
            assertTrue(agent + " should show sign-in text", MayaJoin.agentNeedsSignIn(agent, false, false));
        }

        String strings = readRes("values/strings.xml");
        String noSignTitle = extractString(strings, "onboarding_agents_title_no_signin");
        String noSignText = extractString(strings, "onboarding_agents_text_no_signin");
        String noSignDone = extractString(strings, "onboarding_agents_done_no_signin");
        assertFalse(noSignTitle.toLowerCase(Locale.ROOT).contains("sign in"));
        assertFalse(noSignText.toLowerCase(Locale.ROOT).contains("sign in"));
        assertFalse(noSignDone.toLowerCase(Locale.ROOT).contains("sign in"));
        assertTrue(noSignText.contains("%1$s"));
        assertTrue(noSignDone.contains("%1$s"));
    }

    @Test
    public void wordingAndFreeTagFixesHold() throws Exception {
        String screens = readRes("values/strings_maya_screens.xml");
        String coloursSub = extractString(screens, "maya_look_colours_sub");
        for (String colour : MayaSettings.COLOURS) {
            String rendered = String.format(Locale.ROOT, coloursSub, colour);
            int first = rendered.toLowerCase(Locale.ROOT).indexOf(colour.toLowerCase(Locale.ROOT));
            int last = rendered.toLowerCase(Locale.ROOT).lastIndexOf(colour.toLowerCase(Locale.ROOT));
            assertTrue("Missing chosen colour in: " + rendered, first >= 0);
            assertEquals("Chosen colour repeated in: " + rendered, first, last);
        }

        String storage = readRes("values/strings_maya_storage.xml");
        assertFalse("Placeholder browser note removed", storage.contains("maya_browser_note_missing_switches"));
        assertFalse("Placeholder browser note not rendered",
                readSource("MayaBrowserSettingsActivity.java").contains("maya_browser_note_missing_switches"));

        String ui = readSource("Ui.java");
        int freeIdx = ui.indexOf("static TextView freeTag(");
        assertTrue(freeIdx >= 0);
        String freeBody = ui.substring(freeIdx, ui.indexOf('}', freeIdx));
        assertTrue("freeTag must stay single line", freeBody.contains("setSingleLine(true)"));
        assertTrue("freeTag must cap at 1 line", freeBody.contains("setMaxLines(1)"));
    }

    private static String extractString(String xml, String name) {
        String needle = "<string name=\"" + name + "\">";
        int start = xml.indexOf(needle);
        assertTrue("Missing string: " + name, start >= 0);
        start += needle.length();
        int end = xml.indexOf("</string>", start);
        assertTrue("Unterminated string: " + name, end > start);
        return xml.substring(start, end);
    }
}
