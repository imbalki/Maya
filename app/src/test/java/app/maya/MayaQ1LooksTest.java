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
        // Measured approximate widths (dp) of "Home", "Activity", "You" at 14sp sans 600.
        float[] en100 = {39f, 46.5f, 24.5f};
        float[] en130 = {39f * 1.3f, 46.5f * 1.3f, 24.5f * 1.3f};
        float[] en200 = {39f * 2.0f, 46.5f * 2.0f, 24.5f * 2.0f};
        float badge1 = 24f; // 18dp pill + 6dp start margin
        float badge2 = 30f; // 2-digit badge

        // 360dp at 100% WITHOUT badge: stays side-by-side in equal thirds (exact old layout).
        assertFalse(MayaJoin.stackBottomNav(360f, en100, 0f));
        assertTrue(MayaJoin.bottomNavEqualThirds(360f, en100, 0f));
        // 360dp at 100% WITH badge (1-digit or 2-digit): stays side-by-side (wrap_content + weight=1).
        assertFalse(MayaJoin.stackBottomNav(360f, en100, badge1));
        assertFalse(MayaJoin.bottomNavEqualThirds(360f, en100, badge1));
        assertFalse(MayaJoin.stackBottomNav(360f, en100, badge2));
        // 411dp at 100% without badge keeps equal thirds side-by-side.
        assertFalse(MayaJoin.stackBottomNav(411f, en100, 0f));
        assertTrue(MayaJoin.bottomNavEqualThirds(411f, en100, 0f));

        // 360dp at 130%: no badge still fits side-by-side (293dp <= 308dp); with badge overflows and stacks.
        assertFalse(MayaJoin.stackBottomNav(360f, en130, 0f));
        assertFalse(MayaJoin.bottomNavEqualThirds(360f, en130, 0f));
        assertTrue(MayaJoin.stackBottomNav(360f, en130, badge1));

        // 360dp and 411dp at 200%: measured labels overflow and stack with or without badge.
        assertTrue(MayaJoin.stackBottomNav(360f, en200, 0f));
        assertTrue(MayaJoin.stackBottomNav(360f, en200, badge1));
        assertTrue(MayaJoin.stackBottomNav(411f, en200, 0f));

        // Wide translated labels at 360dp 100% or narrow 320dp screen stack instead of clipping.
        assertTrue(MayaJoin.stackBottomNav(360f, new float[]{60f, 60f, 60f}, 0f));
        assertTrue(MayaJoin.stackBottomNav(320f, new float[]{46f, 46f, 46f}, 0f));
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

        // First task and background work ask once on Maya's own screen once setup is done.
        assertFalse(NotifyPrompt.shouldAsk(33, false, false, false, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertTrue(NotifyPrompt.shouldAsk(35, false, true, false, false, NotifyPrompt.Trigger.FIRST_TASK));
        assertFalse(NotifyPrompt.shouldAsk(33, false, false, false, false, NotifyPrompt.Trigger.BACKGROUND_WORK));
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
        String onboarding = readSource("OnboardingActivity.java");
        String signIn = readSource("SignInActivity.java");
        assertTrue(onboarding.contains("if (acc.install(this))"));
        assertTrue(onboarding.contains("Trigger.SETUP_DOWNLOAD"));
        assertTrue(signIn.contains("if (acc.install(this))"));
        assertTrue(signIn.contains("Trigger.SETUP_DOWNLOAD"));
        assertTrue(readSource("Account.java").contains("boolean install(Context c)"));

        String schedules = readSource("SchedulesActivity.java");
        String routines = readSource("RoutinesActivity.java");
        assertTrue(schedules.contains("Trigger.BACKGROUND_WORK"));
        assertTrue(routines.contains("Trigger.BACKGROUND_WORK"));
        assertTrue(routines.contains("NotifyPrompt.markPending("));
        assertTrue(readSource("ChatHub.java").contains("NotifyPrompt.markPending("));
        assertTrue(readSource("CodexLive.java").contains("NotifyPrompt.markPending("));

        assertFalse("SchedulesActivity must not save pending run state", schedules.contains("\"prs_"));
        assertFalse("SchedulesActivity must not dispatch from onSaveInstanceState", schedules.contains("onSaveInstanceState"));
        assertTrue("SchedulesActivity must verify schedule still exists before running",
                schedules.contains("hub.sessions.find(s.id) == s && s.schedule != null"));
        assertFalse("RoutinesActivity must not save pending routine state", routines.contains("\"pr_"));
        assertFalse("RoutinesActivity must not dispatch from onSaveInstanceState", routines.contains("onSaveInstanceState"));
        assertTrue("RoutinesActivity must verify routine still exists before running",
                routines.contains("Routines.find(this, p.name) != null"));

        String main = readSource("MainActivity.java");
        assertTrue(main.contains("Trigger.DEFERRED_HOME"));
        int archIdx = main.indexOf("private void setArchivedView");
        assertTrue(archIdx >= 0);
        int archEnd = main.indexOf('}', archIdx);
        assertFalse("DEFERRED_HOME must not fire in setArchivedView",
                main.substring(archIdx, archEnd).contains("DEFERRED_HOME"));

        String chat = readSource("ChatActivity.java");
        assertTrue(chat.contains("Trigger.BACKGROUND_WORK"));
        assertFalse("PendingNotifySend must be removed", chat.contains("PendingNotifySend"));
        assertFalse("pns_ saved state must be removed", chat.contains("\"pns_"));
        assertFalse("flushPendingNotifySend must be removed", chat.contains("flushPendingNotifySend"));
        int sendIdx = chat.indexOf("private void send() {");
        assertTrue(sendIdx >= 0);
        int askIdx = chat.indexOf("NotifyPrompt.wouldAsk(this, NotifyPrompt.Trigger.FIRST_TASK)", sendIdx);
        int dispatchIdx = chat.indexOf("hub.sendFromUser(", sendIdx);
        int clearComposerIdx = chat.indexOf("input.setText(\"\")", sendIdx);
        assertTrue("FIRST_TASK must be asked before dispatching to ChatHub", askIdx > sendIdx && askIdx < dispatchIdx);
        assertTrue("Composer must stay intact while asking notification permission", clearComposerIdx > dispatchIdx);
        assertTrue("ChatActivity must consume in-memory notifyWait on permission result",
                chat.contains("notifyWait.consumeResult(code, !isFinishing() && !isDestroyed())"));
        assertTrue("ChatActivity must check chat still exists before sending",
                chat.contains("hub.sessions.find(target.id) == target"));
        assertTrue("NotifyPrompt clears pending and marks asked before requestPermissions",
                readSource("NotifyPrompt.java").indexOf("Prefs.setNotifyAsked(activity, true)")
                        < readSource("NotifyPrompt.java").indexOf("activity.requestPermissions("));
    }

    @Test
    public void pendingNotifyGateHandlesLifecycleAndEdgeCases() {
        final String chatA = "chat-a";
        final String[] currentChat = {chatA};
        final boolean[] needsAsk = {true};
        final String[] draft = {"hello"};
        final int[] asks = {0};
        final int[] sends = {0};
        final String[] sendError = {null};
        final NotifyPrompt.Pending<String> gate = new NotifyPrompt.Pending<>();

        Runnable tapSend = () -> {
            if (gate.isWaiting()) return;
            if (draft[0].isEmpty()) return;
            if (needsAsk[0]) {
                if (!gate.begin(chatA)) return;
                needsAsk[0] = false;
                asks[0]++;
                return;
            }
            sends[0]++;
            if (sendError[0] == null) draft[0] = "";
        };

        // First tap leaves draft intact, sets flag, asks once, does not send.
        tapSend.run();
        assertTrue(gate.isWaiting());
        assertEquals("hello", draft[0]);
        assertEquals(1, asks[0]);
        assertEquals(0, sends[0]);

        // Second tap while waiting does nothing more.
        tapSend.run();
        assertTrue(gate.isWaiting());
        assertEquals(1, asks[0]);
        assertEquals(0, sends[0]);

        // Wrong request code leaves waiting intact.
        assertEquals(null, gate.consumeResult(99, true));
        assertTrue(gate.isWaiting());

        // Allowed result clears flag and sends once.
        String t1 = gate.consumeResult(NotifyPrompt.REQUEST_CODE, true);
        assertEquals(chatA, t1);
        assertFalse(gate.isWaiting());
        if (t1 != null && t1.equals(currentChat[0])) tapSend.run();
        assertEquals(1, sends[0]);
        assertEquals("", draft[0]);
        // Duplicate result does nothing (never sends twice).
        assertEquals(null, gate.consumeResult(NotifyPrompt.REQUEST_CODE, true));
        assertEquals(1, sends[0]);

        // Refused result still sends once (NotifyPrompt.Pending does not inspect grantResults).
        draft[0] = "refused-msg";
        needsAsk[0] = true;
        tapSend.run();
        String tRefused = gate.consumeResult(NotifyPrompt.REQUEST_CODE, true);
        assertEquals(chatA, tRefused);
        if (tRefused != null && tRefused.equals(currentChat[0])) tapSend.run();
        assertEquals(2, sends[0]);
        assertEquals("", draft[0]);

        // Empty result still clears flag and sends once.
        draft[0] = "empty-res-msg";
        needsAsk[0] = true;
        tapSend.run();
        String tEmpty = gate.consumeResult(NotifyPrompt.REQUEST_CODE, true);
        assertEquals(chatA, tEmpty);
        if (tEmpty != null && tEmpty.equals(currentChat[0])) tapSend.run();
        assertEquals(3, sends[0]);
        assertEquals("", draft[0]);

        // Deleted chat: result clears flag, nothing sent, draft remains.
        draft[0] = "deleted-chat-msg";
        needsAsk[0] = true;
        tapSend.run();
        currentChat[0] = null;
        String tDeleted = gate.consumeResult(NotifyPrompt.REQUEST_CODE, true);
        assertFalse(gate.isWaiting());
        if (tDeleted != null && tDeleted.equals(currentChat[0])) tapSend.run();
        assertEquals(3, sends[0]);
        assertEquals("deleted-chat-msg", draft[0]);
        currentChat[0] = chatA;

        // Closed/finishing screen: result clears flag, returns null, nothing sent, draft remains.
        draft[0] = "closed-screen-msg";
        needsAsk[0] = true;
        tapSend.run();
        String tClosed = gate.consumeResult(NotifyPrompt.REQUEST_CODE, false);
        assertEquals(null, tClosed);
        assertFalse(gate.isWaiting());
        assertEquals(3, sends[0]);
        assertEquals("closed-screen-msg", draft[0]);

        // No result then back to front (onResume clears flag): nothing sent, Send is unblocked.
        draft[0] = "no-result-msg";
        needsAsk[0] = true;
        tapSend.run();
        assertTrue(gate.isWaiting());
        gate.clear(); // onResume without result
        assertFalse(gate.isWaiting());
        assertEquals(3, sends[0]);
        assertEquals("no-result-msg", draft[0]);
        // User taps Send again -> sends normally.
        tapSend.run();
        assertEquals(4, sends[0]);
        assertEquals("", draft[0]);

        // Send fails: draft stays intact and flag is cleared so user can retry.
        draft[0] = "fail-msg";
        needsAsk[0] = true;
        sendError[0] = "offline";
        tapSend.run();
        String tFail = gate.consumeResult(NotifyPrompt.REQUEST_CODE, true);
        if (tFail != null && tFail.equals(currentChat[0])) tapSend.run();
        assertFalse(gate.isWaiting());
        assertEquals(5, sends[0]);
        assertEquals("fail-msg", draft[0]);
        sendError[0] = null;
        // Recreated screen has a fresh gate with nothing waiting.
        NotifyPrompt.Pending<String> recreated = new NotifyPrompt.Pending<>();
        assertFalse(recreated.isWaiting());
        assertEquals(null, recreated.consumeResult(NotifyPrompt.REQUEST_CODE, true));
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

        // Every translated locale folder with onboarding_agents_* must also have the three no_signin strings.
        File resDir = new File(appDir(), "res");
        File[] folders = resDir.listFiles((d, name) -> name.startsWith("values-"));
        assertTrue("Expected values-* folders", folders != null && folders.length > 0);
        int checked = 0;
        for (File folder : folders) {
            File sf = new File(folder, "strings.xml");
            if (!sf.isFile()) continue;
            String xml = read(sf);
            if (!xml.contains("name=\"onboarding_agents_title\"")) continue;
            String t = extractString(xml, "onboarding_agents_title_no_signin");
            String d = extractString(xml, "onboarding_agents_done_no_signin");
            String x = extractString(xml, "onboarding_agents_text_no_signin");
            assertFalse(folder.getName() + " title_no_signin empty", t.trim().isEmpty());
            assertFalse(folder.getName() + " title_no_signin has placeholder", t.contains("%1$s"));
            assertTrue(folder.getName() + " done_no_signin missing %1$s", d.contains("%1$s"));
            assertTrue(folder.getName() + " text_no_signin missing %1$s", x.contains("%1$s"));
            checked++;
        }
        assertEquals("Expected all 18 translated locale folders", 18, checked);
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

    @Test
    public void runningBadgeGrowsWithLargeTextAndKeepsItsDesignedSizeOtherwise() {
        // 100%: exactly the designed 18 dp badge in its 44 x 26 dp box
        assertEquals(18f, MayaJoin.badgeHeightDp(15f), 0f);
        assertEquals(44f, MayaJoin.badgeBoxWidthDp(18f), 0f);
        assertEquals(26f, MayaJoin.badgeBoxHeightDp(18f), 0f);
        // 200%: 11sp digits are about 30 dp tall; badge and box hold them
        assertTrue(MayaJoin.badgeHeightDp(30f) >= 30f);
        assertTrue(MayaJoin.badgeBoxHeightDp(MayaJoin.badgeHeightDp(30f)) >= 30f);
        // two digits at 200%: the badge (36 dp) covers at most the icon's 6 dp corner, inside a 360 dp screen's tab
        float box = MayaJoin.badgeBoxWidthDp(36f);
        assertTrue(box / 2f + 10f - (box - 36f) <= 6f);
        assertTrue(box <= (360f - 16f - 8f - 4f) / 3f);
    }
}
