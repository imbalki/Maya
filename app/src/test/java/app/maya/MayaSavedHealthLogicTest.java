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
        ApprovalRules.Saved priya = new ApprovalRules.Saved(SendRules.Channel.WHATSAPP,
                SendRules.Choice.ALWAYS, "#1", "Priya");
        ApprovalRules.Saved office = new ApprovalRules.Saved(SendRules.Channel.SMS,
                SendRules.Choice.NEVER, "#2", "Office");
        ApprovalRules.Saved amma = new ApprovalRules.Saved(SendRules.Channel.CALL,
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
    public void savedChannelNamesMatchTheFourChannels() {
        assertEquals(R.string.maya_saved_calls,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.CALL));
        assertEquals(R.string.maya_saved_texts,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.SMS));
        assertEquals(R.string.maya_saved_whatsapp,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.WHATSAPP));
        assertEquals(R.string.maya_saved_email,
                MayaSavedHealthLogic.channelLabelRes(SendRules.Channel.MAIL));
    }

    @Test
    public void containsRuleMatchesOneChannelAndChoiceOnly() {
        ApprovalRules.Saved saved = new ApprovalRules.Saved(SendRules.Channel.SMS,
                SendRules.Choice.ALWAYS, "#1", "Alpha");
        List<ApprovalRules.Saved> list = Collections.singletonList(saved);
        assertTrue(MayaSavedHealthLogic.containsRule(list, new ApprovalRules.Saved(
                SendRules.Channel.SMS, SendRules.Choice.ALWAYS, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(list, new ApprovalRules.Saved(
                SendRules.Channel.CALL, SendRules.Choice.ALWAYS, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(list, new ApprovalRules.Saved(
                SendRules.Channel.SMS, SendRules.Choice.NEVER, "#1", "Alpha")));
        assertFalse(MayaSavedHealthLogic.containsRule(null, saved));
        assertTrue(MayaSavedHealthLogic.containsRule(list, saved));
    }

    @Test
    public void removingSavedChoicesOnlyRemovesTheChosenRule() {
        SendRules.Store store = new SendRules.Store(new File(tmp.getRoot(), "rules.tsv"));
        store.put(SendRules.Channel.SMS, "Alpha", SendRules.Choice.ALWAYS);
        store.put(SendRules.Channel.CALL, "Alpha", SendRules.Choice.NEVER);
        store.put(SendRules.Channel.WHATSAPP, "Beta", SendRules.Choice.ALWAYS);

        List<ApprovalRules.Saved> saved = ApprovalRules.savedChoices(store);
        ApprovalRules.Saved never = null;
        for (ApprovalRules.Saved item : saved) {
            if (item.choice == SendRules.Choice.NEVER) never = item;
        }
        assertTrue("expected a saved Never rule", never != null);
        ApprovalRules.remove(store, never);
        assertNull(store.get(SendRules.Channel.CALL, "Alpha"));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.SMS, "Alpha"));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.WHATSAPP, "Beta"));
        assertEquals(2, ApprovalRules.savedChoices(store).size());

        ApprovalRules.Saved sms = null;
        for (ApprovalRules.Saved item : ApprovalRules.savedChoices(store)) {
            if (item.channel == SendRules.Channel.SMS) sms = item;
        }
        assertTrue("expected a saved Always rule", sms != null);
        ApprovalRules.remove(store, sms);
        assertNull(store.get(SendRules.Channel.SMS, "Alpha"));
        assertEquals(SendRules.Choice.ALWAYS, store.get(SendRules.Channel.WHATSAPP, "Beta"));
        List<ApprovalRules.Saved> left = ApprovalRules.savedChoices(store);
        assertEquals(1, left.size());
        assertEquals(SendRules.Choice.ALWAYS, left.get(0).choice);
        assertEquals(SendRules.Channel.WHATSAPP, left.get(0).channel);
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
        assertTrue("Saved screen must remove through ApprovalRules.remove",
                saved.contains("ApprovalRules.remove("));
        assertFalse("Saved screen must never save a rule or widen a permission",
                saved.contains(".put("));
        assertTrue("Saved screen must draw the fixed always-stops list",
                saved.contains("MayaSavedHealthLogic.alwaysStops()"));
        assertTrue("Saved screen must show public posts in the always-stops list",
                saved.contains("R.string.maya_how_stop_public_posts"));

        String check = readSource("MayaCheckActivity.java");
        assertTrue("MayaCheckActivity keeps Buddy's alias-compatible superclass",
                check.contains("extends CheckActivity"));
        assertTrue("Health screen must protect its root",
                check.contains("setContentView(MayaProtectedDialog.protect(root))"));
        assertTrue("Health screen opens Maya's Report a problem screen",
                check.contains("MayaReportActivity.class"));
        assertTrue("Health screen must not call super.onResume and start Buddy's old screen",
                check.contains("Deliberately not super.onResume()"));
        assertTrue("Health screen must protect its walk dialog",
                check.contains("Ui.protect(d.getWindow().getDecorView())"));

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
}
