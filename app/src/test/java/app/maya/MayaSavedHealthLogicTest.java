package app.maya;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Plain-JVM tests for N8: Saved choices and health (Saved, Check, CheckOff). */
public class MayaSavedHealthLogicTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File appDir() {
        File dir = new File("src/main");
        if (dir.isDirectory()) return dir;
        dir = new File("app/src/main");
        assertTrue("app/src/main not found from " + new File(".").getAbsolutePath(), dir.isDirectory());
        return dir;
    }

    private static String readSource(String name) throws Exception {
        File file = new File(appDir(), "java/app/maya/" + name);
        assertTrue(name + " missing", file.isFile());
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ Saved

    @Test
    public void savedSnapshotGroupsAlwaysAndNeverAndResetsToChecking() {
        SendRules.Store.Rule priya = new SendRules.Store.Rule(SendRules.Channel.CALL,
                SendRules.Choice.ALWAYS, "#1", "Priya");
        SendRules.Store.Rule office = new SendRules.Store.Rule(SendRules.Channel.SMS,
                SendRules.Choice.NEVER, "#2", "Office");
        SendRules.Store.Rule amma = new SendRules.Store.Rule(SendRules.Channel.CALL,
                SendRules.Choice.ALWAYS, "#3", "Amma");

        MayaSavedHealthLogic.SavedSnapshot snap = new MayaSavedHealthLogic.SavedSnapshot();
        assertTrue(snap.checking);
        assertFalse(snap.failed);
        snap.finished(Arrays.asList(priya, office, amma));
        assertFalse(snap.checking);
        assertFalse(snap.failed);
        assertFalse(snap.isEmpty());
        assertEquals(Arrays.asList(priya, amma), snap.with(SendRules.Choice.ALWAYS));
        assertEquals(Collections.singletonList(office), snap.with(SendRules.Choice.NEVER));

        snap.onStart();
        assertTrue(snap.checking);
        assertFalse(snap.failed);
        assertFalse(snap.isEmpty());
        assertTrue(snap.with(SendRules.Choice.ALWAYS).isEmpty());
    }

    @Test
    public void savedSnapshotTreatsAnEmptyListAsEmptyAndNullAsFailed() {
        MayaSavedHealthLogic.SavedSnapshot snap = new MayaSavedHealthLogic.SavedSnapshot();
        snap.finished(new ArrayList<>());
        assertTrue(snap.isEmpty());
        assertFalse(snap.failed);

        snap.onStart();
        snap.finished(null);
        assertFalse(snap.checking);
        assertTrue(snap.failed);
        assertTrue(snap.items != null && snap.items.isEmpty());
        assertTrue(MayaSavedHealthLogic.withChoice(null, SendRules.Choice.ALWAYS).isEmpty());
        assertTrue(MayaSavedHealthLogic.withChoice(Collections.emptyList(), null).isEmpty());
    }

    @Test
    public void savedChannelNamesMatchTheTwoStoredChannels() {
        assertEquals(2, SendRules.Channel.values().length);
        assertEquals(R.string.maya_saved_calls,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.CALL));
        assertEquals(R.string.maya_saved_texts,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.SMS));
        assertEquals(R.string.maya_saved_texts, MayaSavedHealthLogic.channelLabelRes(null));
    }

    @Test
    public void savedAlwaysRowSaysCallsAndTexts() throws Exception {
        SendRules.Store.Rule always = new SendRules.Store.Rule(SendRules.Channel.SMS,
                SendRules.Choice.ALWAYS, "=+919876543210", "Gamma");
        SendRules.Store.Rule neverCall = new SendRules.Store.Rule(SendRules.Channel.CALL,
                SendRules.Choice.NEVER, "#1", "Alpha");
        SendRules.Store.Rule neverText = new SendRules.Store.Rule(SendRules.Channel.SMS,
                SendRules.Choice.NEVER, "#2", "Beta");
        assertEquals(R.string.maya_saved_texts, MayaSavedHealthLogic.savedRowLabelRes(always));
        assertEquals(R.string.maya_saved_calls, MayaSavedHealthLogic.savedRowLabelRes(neverCall));
        assertEquals(R.string.maya_saved_texts, MayaSavedHealthLogic.savedRowLabelRes(neverText));
        assertEquals(R.string.maya_saved_texts, MayaSavedHealthLogic.savedRowLabelRes(null));
        String xml = new String(Files.readAllBytes(
                new File(appDir(), "res/values/strings_maya_settings.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(xml.contains("<string name=\"maya_saved_texts\">Texts</string>"));
        String saved = readSource("MayaSavedActivity.java");
        assertTrue("the Saved row asks the shared label helper",
                saved.contains("getString(MayaSavedHealthLogic.savedRowLabelRes(item))"));
        assertTrue("shipped: every message asks", DirectRules.ASK_EVERY_MESSAGE);
        assertFalse("an older Always must not skip sending on the shipped value",
                DirectRules.skipByAlways(true, null, false, SendRules.Channel.SMS, null,
                        new DirectRules.Target("Gamma", "+919876543210")));
    }

    @Test
    public void containsRuleMatchesOneChannelAndChoiceOnly() {
        SendRules.Store.Rule saved = new SendRules.Store.Rule(SendRules.Channel.SMS,
                SendRules.Choice.ALWAYS, "#1", "Alpha");
        List<SendRules.Store.Rule> list = Collections.singletonList(saved);
        assertTrue(MayaSavedHealthLogic.containsRule(list, new SendRules.Store.Rule(
                SendRules.Channel.SMS, SendRules.Choice.ALWAYS, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(list, new SendRules.Store.Rule(
                SendRules.Channel.CALL, SendRules.Choice.ALWAYS, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(list, new SendRules.Store.Rule(
                SendRules.Channel.SMS, SendRules.Choice.NEVER, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(null, saved));
        assertTrue(MayaSavedHealthLogic.containsRule(list, saved));
    }

    @Test
    public void removingSavedChoicesOnlyRemovesTheChosenRule() {
        SendRules.Store store = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        store.putNever(SendRules.Channel.CALL, "Alpha");
        store.putNever(SendRules.Channel.SMS, "Beta");
        store.putAlways(SendRules.Channel.SMS, "Gamma", "+919876543210");

        List<SendRules.Store.Rule> saved = MayaSavedHealthLogic.savedChoices(store);
        assertNotNull(saved);
        assertEquals(3, saved.size());
        assertEquals("Alpha", saved.get(0).name); // sorted by contact name, then channel
        SendRules.Store.Rule never = null;
        for (SendRules.Store.Rule item : saved) {
            if (item.choice == SendRules.Choice.NEVER && "Alpha".equals(item.name)) never = item;
        }
        assertTrue("expected a saved Never rule", never != null);
        MayaSavedHealthLogic.remove(store, never);
        assertFalse(store.never(SendRules.Channel.CALL, "Alpha"));
        assertTrue(store.never(SendRules.Channel.SMS, "Beta"));
        assertEquals(2, MayaSavedHealthLogic.savedChoices(store).size());

        SendRules.Store.Rule always = null;
        for (SendRules.Store.Rule item : MayaSavedHealthLogic.savedChoices(store)) {
            if (item.choice == SendRules.Choice.ALWAYS) always = item;
        }
        assertTrue("expected a saved Always rule", always != null);
        MayaSavedHealthLogic.remove(store, always);
        assertFalse(store.always(SendRules.Channel.SMS, "Gamma", "+919876543210"));
        assertTrue(store.never(SendRules.Channel.SMS, "Beta"));
        List<SendRules.Store.Rule> left = MayaSavedHealthLogic.savedChoices(store);
        assertEquals(1, left.size());
        assertEquals(SendRules.Choice.NEVER, left.get(0).choice);
        assertEquals(SendRules.Channel.SMS, left.get(0).channel);
        assertNull(MayaSavedHealthLogic.savedChoices(null));
        MayaSavedHealthLogic.remove(null, always);
        MayaSavedHealthLogic.remove(store, null);
    }

    @Test
    public void alwaysStopsListIncludesPublicPosts() {
        List<MayaYouLogic.Stop> stops = MayaSavedHealthLogic.alwaysStops();
        assertEquals(MayaYouLogic.alwaysStops(), stops);
        assertTrue(stops.contains(MayaYouLogic.Stop.NEW_CONTACTS));
        assertTrue(stops.contains(MayaYouLogic.Stop.DELETING));
        assertTrue(stops.contains(MayaYouLogic.Stop.PUBLIC_POSTS));
        assertTrue(stops.contains(MayaYouLogic.Stop.PAYMENT));
        assertEquals(4, stops.size());
    }

    // ------------------------------------------------------------------ Check and CheckOff

    @Test
    public void checkOffIsShownOnlyWhenAccessibilityIsOff() {
        assertEquals(MayaSavedHealthLogic.Screen.CHECK, MayaSavedHealthLogic.screen(true));
        assertEquals(MayaSavedHealthLogic.Screen.CHECK_OFF, MayaSavedHealthLogic.screen(false));
    }

    @Test
    public void healthRowsMatchApprovedOrderAndOmissions() {
        assertEquals(Arrays.asList(MayaSavedHealthLogic.Row.SEE_AND_TAP,
                        MayaSavedHealthLogic.Row.MICROPHONE,
                        MayaSavedHealthLogic.Row.NOTIFICATIONS,
                        MayaSavedHealthLogic.Row.INTERNET,
                        MayaSavedHealthLogic.Row.BRAIN),
                MayaSavedHealthLogic.rows(MayaSavedHealthLogic.Screen.CHECK));
        assertEquals(Arrays.asList(MayaSavedHealthLogic.Row.MICROPHONE,
                        MayaSavedHealthLogic.Row.NOTIFICATIONS,
                        MayaSavedHealthLogic.Row.INTERNET,
                        MayaSavedHealthLogic.Row.BRAIN),
                MayaSavedHealthLogic.rows(MayaSavedHealthLogic.Screen.CHECK_OFF));
    }

    @Test
    public void healthStatusMapsEachReadingAndNeverClaimsAnUnknownPass() {
        MayaSavedHealthLogic.Health all = new MayaSavedHealthLogic.Health();
        all.accessibility = true;
        all.microphone = true;
        all.notifications = true;
        all.internet = true;
        all.brain = true;
        all.keepsRunning = true;
        for (MayaSavedHealthLogic.Row row : MayaSavedHealthLogic.Row.values()) {
            assertTrue(row.name(), MayaSavedHealthLogic.rowOk(all, row));
        }
        assertFalse(MayaSavedHealthLogic.rowOk(null, MayaSavedHealthLogic.Row.BRAIN));
        assertFalse(MayaSavedHealthLogic.rowOk(all, null));
        all.brain = false;
        assertFalse(MayaSavedHealthLogic.rowOk(all, MayaSavedHealthLogic.Row.BRAIN));
        assertTrue(MayaSavedHealthLogic.rowOk(all, MayaSavedHealthLogic.Row.INTERNET));
    }

    @Test
    public void batteryWarningAppearsOnlyOnCheckWhenKeepsRunningIsOff() {
        MayaSavedHealthLogic.Health good = new MayaSavedHealthLogic.Health();
        good.keepsRunning = true;
        MayaSavedHealthLogic.Health poorBattery = new MayaSavedHealthLogic.Health();
        poorBattery.keepsRunning = false;

        assertFalse(MayaSavedHealthLogic.showKeepsRunningWarning(
                MayaSavedHealthLogic.Screen.CHECK, good));
        assertTrue(MayaSavedHealthLogic.showKeepsRunningWarning(
                MayaSavedHealthLogic.Screen.CHECK, poorBattery));
        assertFalse(MayaSavedHealthLogic.showKeepsRunningWarning(
                MayaSavedHealthLogic.Screen.CHECK_OFF, poorBattery));
        assertFalse(MayaSavedHealthLogic.showKeepsRunningWarning(
                MayaSavedHealthLogic.Screen.CHECK, null));
    }

    @Test
    public void problemCountCountsEveryOffCheckAndBatterySaving() {
        MayaSavedHealthLogic.Health all = new MayaSavedHealthLogic.Health();
        all.accessibility = true;
        all.microphone = true;
        all.notifications = true;
        all.internet = true;
        all.brain = true;
        all.keepsRunning = true;
        assertEquals(0, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK, all));

        all.keepsRunning = false;
        assertEquals(1, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK, all));

        all.microphone = false;
        assertEquals(2, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK, all));

        all.keepsRunning = true;
        assertEquals(1, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK, all));
        assertEquals(0, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK_OFF, all));
        assertEquals(0, MayaSavedHealthLogic.problemCount(MayaSavedHealthLogic.Screen.CHECK, null));
    }

    @Test
    public void rowLabelsAndIconsCoverEveryRow() {
        assertEquals(R.string.maya_health_see_and_tap,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.SEE_AND_TAP));
        assertEquals(R.string.maya_health_microphone,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.MICROPHONE));
        assertEquals(R.string.maya_health_notifications,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.NOTIFICATIONS));
        assertEquals(R.string.maya_health_internet,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.INTERNET));
        assertEquals(R.string.maya_health_brain,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.BRAIN));
        assertEquals(R.string.maya_health_keeps_running,
                MayaSavedHealthLogic.labelRes(MayaSavedHealthLogic.Row.KEEPS_RUNNING));
        for (MayaSavedHealthLogic.Row row : MayaSavedHealthLogic.Row.values()) {
            assertFalse(MayaSavedHealthLogic.iconName(row).trim().isEmpty());
        }
    }

    @Test
    public void brainNeedsBothInstalledAndSignedInAndNotificationsRespectRules() {
        assertFalse(MayaSavedHealthLogic.brainReady(false, false));
        assertFalse(MayaSavedHealthLogic.brainReady(false, true));
        assertFalse(MayaSavedHealthLogic.brainReady(true, false));
        assertTrue(MayaSavedHealthLogic.brainReady(true, true));

        assertFalse(MayaSavedHealthLogic.notificationsOk(false, false, false));
        assertTrue(MayaSavedHealthLogic.notificationsOk(true, false, false));
        assertFalse(MayaSavedHealthLogic.notificationsOk(true, true, false));
        assertTrue(MayaSavedHealthLogic.notificationsOk(true, true, true));
    }

    // ------------------------------------------------------------------ wiring, protection and safety direction

    @Test
    public void savedAndHealthScreensAreProtectedAndOnlyRemovePermissions() throws Exception {
        String saved = readSource("MayaSavedActivity.java");
        assertTrue("Saved screen must protect its root",
                saved.contains("setContentView(MayaProtectedDialog.protect(root))"));
        assertTrue("Saved screen must remove through the one-rule helper",
                saved.contains("MayaSavedHealthLogic.remove("));
        assertFalse("Saved screen must never save a rule or widen a permission",
                saved.contains(".put("));
        assertTrue("Saved screen asks before removing",
                saved.contains("confirmRemove(item)") && saved.contains("setPositiveButton(R.string.maya_saved_remove"));
        assertTrue("Saved screen reads the same SendRules store the app uses",
                saved.contains("Tools.contactRules(") && saved.contains("MayaSavedHealthLogic.savedChoices("));
        assertTrue("Saved screen must draw the fixed always-stops list",
                saved.contains("MayaSavedHealthLogic.alwaysStops()"));
        assertTrue("Saved screen must show public posts in the always-stops list",
                saved.contains("R.string.maya_how_stop_public_posts"));

        String check = readSource("MayaCheckActivity.java");
        String oldCheck = readSource("CheckActivity.java");
        assertTrue("MayaCheckActivity keeps Buddy's alias-compatible superclass",
                check.contains("extends CheckActivity"));
        assertTrue("Health screen must protect its root",
                check.contains("setContentView(MayaProtectedDialog.protect(root))"));
        assertTrue("Health screen opens Maya's Report a problem screen",
                check.contains("MayaReportActivity.class"));
        assertTrue("Health screen resumes through CheckActivity's Screen-only hook",
                check.contains("resumeScreen()"));
        assertTrue("Health screen must protect its walk dialog",
                check.contains("Ui.protect(d.getWindow().getDecorView())"));
        assertTrue("Health screen keeps every old Check screen check and repair",
                check.contains("checks()") && check.contains("addDetailedChecks(")
                        && check.contains("R.string.maya_health_more_checks")
                        && check.contains("R.string.walk_button")
                        && check.contains("helperResynced()"));
        assertTrue("CheckActivity exposes its checks/repairs to Maya's subclass",
                oldCheck.contains("List<Result> checks()") && oldCheck.contains("protected void helperResynced()"));

        String you = readSource("MayaYouActivity.java");
        assertTrue("You screen's Saved choices row must open the new Saved screen",
                you.contains("MayaSavedActivity.class"));

        String manifest = new String(Files.readAllBytes(
                new File(appDir(), "AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        int at = manifest.indexOf(".MayaSavedActivity");
        assertTrue("MayaSavedActivity missing from AndroidManifest.xml", at >= 0);
        int end = manifest.indexOf("/>", at);
        assertTrue(end > at);
        assertTrue("MayaSavedActivity must not be exported",
                manifest.substring(at, end).contains("android:exported=\"false\""));
    }

    // ------------------------------------------------------------------ lifecycle super call chain

    /** Source with comments blanked out, so comments cannot stand in for a real call. */
    private static String withoutComments(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        for (int i = 0; i < n; ) {
            char c = src.charAt(i);
            if (c == '"' || c == '\'') {
                char quote = c;
                out.append(c);
                i++;
                while (i < n) {
                    char d = src.charAt(i++);
                    out.append(d);
                    if (d == '\\' && i < n) out.append(src.charAt(i++));
                    else if (d == quote) break;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '/') {
                while (i < n && src.charAt(i) != '\n') {
                    out.append(' ');
                    i++;
                }
            } else if (c == '/' && i + 1 < n && src.charAt(i + 1) == '*') {
                out.append("  ");
                i += 2;
                while (i + 1 < n && !(src.charAt(i) == '*' && src.charAt(i + 1) == '/')) {
                    out.append(src.charAt(i) == '\n' ? '\n' : ' ');
                    i++;
                }
                if (i + 1 < n) {
                    out.append("  ");
                    i += 2;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** Body of the first method with this signature, braces balanced and comments stripped. */
    private static String methodBody(String source, String signature) {
        String code = withoutComments(source);
        int at = code.indexOf(signature);
        assertTrue(signature + " missing", at >= 0);
        int open = code.indexOf('{', at + signature.length());
        assertTrue(signature + " has no body", open >= 0);
        int depth = 0;
        for (int i = open; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c == '"' || c == '\'') {
                char quote = c;
                i++;
                while (i < code.length()) {
                    char d = code.charAt(i++);
                    if (d == '\\' && i < code.length()) i++;
                    else if (d == quote) break;
                }
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) return code.substring(open + 1, i);
            }
        }
        throw new AssertionError(signature + " body not closed");
    }

    /**
     * The Check screen used to skip super.onResume(), so Android threw SuperNotCalledException every time it opened.
     * MayaCheckActivity must reach Activity.onResume through CheckActivity's Screen-only hook (not Buddy's full
     * onResume, which would draw Buddy's old screen and start a second walk), and every other lifecycle override must
     * call its super method.
     */
    @Test
    public void resumeSuperCallChainReachesActivityWithoutBuddyCheck() throws Exception {
        String check = readSource("CheckActivity.java");
        String mayaCheck = readSource("MayaCheckActivity.java");
        String screen = readSource("Screen.java");
        String saved = readSource("MayaSavedActivity.java");

        assertTrue("CheckActivity.resumeScreen must call super.onResume()",
                methodBody(check, "protected void resumeScreen()").contains("super.onResume()"));
        assertTrue("Screen.onResume must call super.onResume()",
                methodBody(screen, "protected void onResume()").contains("super.onResume()"));
        String buddyResume = methodBody(check, "protected void onResume()");
        assertTrue("CheckActivity.onResume must still run Buddy's checks",
                buddyResume.contains("run();"));
        assertTrue("CheckActivity.onResume must still run Buddy's walk",
                buddyResume.contains("walkNext"));

        String mayaResume = methodBody(mayaCheck, "protected void onResume()");
        assertTrue("MayaCheckActivity.onResume must call resumeScreen()",
                mayaResume.contains("resumeScreen()"));
        assertFalse("MayaCheckActivity.onResume must not call super.onResume() directly",
                mayaResume.contains("super.onResume()"));
        assertFalse("MayaCheckActivity.onResume must not call CheckActivity's run()",
                mayaResume.contains("run("));
        assertFalse("MayaCheckActivity.onResume must not start Buddy's walk",
                mayaResume.contains("walkNext"));

        String[][] overrides = {
                {"MayaCheckActivity.java", "protected void onCreate(Bundle state)", "onCreate"},
                {"MayaCheckActivity.java", "protected void onSaveInstanceState(Bundle out)", "onSaveInstanceState"},
                {"MayaCheckActivity.java", "protected void onPause()", "onPause"},
                {"MayaCheckActivity.java", "public void onRequestPermissionsResult(int code, String[] perms, int[] results)",
                        "onRequestPermissionsResult"},
                {"MayaSavedActivity.java", "protected void onCreate(Bundle state)", "onCreate"},
                {"MayaSavedActivity.java", "protected void onSaveInstanceState(Bundle out)", "onSaveInstanceState"},
                {"MayaSavedActivity.java", "protected void onStart()", "onStart"},
                {"MayaSavedActivity.java", "protected void onStop()", "onStop"},
        };
        for (String[] row : overrides) {
            String source = row[0].equals("MayaSavedActivity.java") ? saved : mayaCheck;
            String body = methodBody(source, row[1]);
            assertTrue(row[0] + "." + row[2] + " must call super." + row[2] + "()",
                    body.contains("super." + row[2] + "("));
        }
    }
}
