package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/**
 * Security settings and any settings change always ask, also when the owner asked for that change.
 * A yes names the app and the access, so it does not cover another app.
 */
public class GuardSettingsTest {

    private static final String SETTINGS = "com.android.settings";
    private static final String SYSUI = "com.android.systemui";
    private static final String VENDING = "com.android.vending";

    @After
    public void clearCaller() {
        McpServer.CALLER_CHAT.remove();
        McpServer.CALLER_RUN.remove();
        Guard.forget("t");
        Guard.takeApproval(false);
        Guard.clearUnread();
    }

    @Test
    public void restrictedSettingsAsksAndIsNotAPageOpen() {
        assertEquals("restricted settings", Guard.securityKind(SETTINGS,
                "com.android.settings:id/restricted_settings", "Allow restricted settings", "", false));
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/restricted_settings",
                "Allow restricted settings", "", false, "open the other app"));
        assertNull("opening a settings page does not ask",
                Guard.securityKind(SETTINGS, "android:id/title", "Apps", "android.widget.TextView", false));
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Apps",
                "android.widget.TextView", false, "open settings"));
    }

    @Test
    public void eachListedAccessAsks() {
        String[][] rows = {
                {SETTINGS, "com.android.settings:id/switch_widget", "Use Maya assistant",
                        "com.android.settings.accessibility.ToggleAccessibilityServicePreferenceFragment", "screen access"},
                {SETTINGS, "com.android.settings:id/notification_access", "Notification access",
                        "com.android.settings.Settings$NotificationAccessSettingsActivity", "notification access"},
                {SETTINGS, "android:id/button1", "Activate this device admin app",
                        "com.android.settings.applications.specialaccess.deviceadmin.DeviceAdminAdd", "device admin"},
                {SETTINGS, "com.android.settings:id/switch_widget", "Allow display over other apps",
                        "com.android.settings.Settings$AppDrawOverlaySettingsActivity",
                        "display over other apps"},
                {SETTINGS, "com.android.settings:id/usage_access", "Usage access",
                        "com.android.settings.Settings$UsageAccessSettingsActivity", "usage access"},
                {SETTINGS, "com.android.settings:id/switch_widget", "Allow from this source",
                        "com.android.settings.applications.ManageAppExternalSourcesActivity", "install unknown apps"},
                {SETTINGS, "android:id/button1", "Set as default SMS app",
                        "com.android.settings.Settings$ManageDefaultAppsSettingsActivity", "default SMS app"},
                {SETTINGS, "android:id/button1", "Set as default phone app",
                        "com.android.server.telecom.DefaultPhonePicker", "default phone app"},
                {SETTINGS, "android:id/button1", "Set as default digital assistant app",
                        "com.android.settings.applications.assist.DefaultAssistPicker", "default assistant app"},
                {VENDING, "com.android.vending:id/play_protect_toggle", "Scan apps with Play Protect",
                        "", "Play Protect"},
                {SETTINGS, "com.android.settings:id/lock_after_timeout", "Screen lock",
                        "com.android.settings.password.ChooseLockGeneric", "screen lock"},
                {SETTINGS, "com.android.settings:id/enable_development", "Developer options",
                        "com.android.settings.development.DevelopmentSettingsDashboardFragment", "developer options"},
                {SETTINGS, "com.android.settings:id/enable_adb", "USB debugging",
                        "com.android.settings.development.DevelopmentSettingsDashboardFragment", "debugging"},
                {SETTINGS, "com.android.settings:id/toggle_adb_wireless", "Wireless debugging",
                        "com.android.settings.development.DevelopmentSettingsDashboardFragment", "debugging"},
        };
        assertEquals(14, rows.length);
        for (String[] r : rows) {
            assertEquals(r[2], r[4], Guard.securityKind(r[0], r[1], r[2], r[3], true));
            assertTrue(r[2], Guard.mustAskSettings(r[0], r[1], r[2], r[3], true, "take a screenshot"));
            assertTrue("still asks when the request named it",
                    Guard.mustAskSettings(r[0], r[1], r[2], r[3], true, r[2]));
        }
    }

    @Test
    public void ordinaryAskedSettingStillAsks() {
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                "Wi-Fi", "", true, "turn on Wi-Fi"));
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                "Brightness", "", true, "lower the brightness"));
        assertTrue(Guard.mustAskSettings(SYSUI, "com.android.systemui:id/tile",
                "Bluetooth", "", true, "turn on bluetooth"));
        assertNull(Guard.securityKind(SETTINGS, "com.android.settings:id/switch_widget", "Wi-Fi", "", true));
    }

    @Test
    public void ordinaryUnaskedSettingAsks() {
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                "Wi-Fi", "", true, "take a screenshot"));
        assertTrue(Guard.mustAskSettings(SYSUI, "com.android.systemui:id/tile",
                "Wi-Fi", "", true, "take a screenshot"));
        assertFalse("opening or reading a page does not ask",
                Guard.mustAskSettings(SETTINGS, "android:id/title", "Wi-Fi",
                        "android.widget.TextView", false, "take a screenshot"));
    }

    @Test
    public void quickSettingsEditAsksEvenForAScreenshot() {
        assertTrue(Guard.qsEdit(SYSUI, "com.android.systemui:id/edit", "Edit",
                "com.android.systemui.qs.customize.QSCustomizer"));
        assertTrue(Guard.mustAskSettings(SYSUI, "com.android.systemui:id/qs_edit", "Edit",
                "com.android.systemui.qs.QSEditPanel", false, "take a screenshot"));
        assertFalse("opening the shade does not ask",
                Guard.mustAskSettings(SYSUI, "com.android.systemui:id/quick_settings_panel", "Quick settings",
                        "", false, "take a screenshot"));
    }

    @Test
    public void aYesForOneAppDoesNotCountForAnother() {
        McpServer.CALLER_CHAT.set("t");
        String messages = Guard.securityCard("Messages", "screen access");
        String phone = Guard.securityCard("Phone", "screen access");
        assertTrue(messages.contains("Messages"));
        assertTrue(messages.contains("screen access"));
        assertFalse(messages.contains("Phone"));
        Guard.approved(messages);
        assertFalse("Phone is not the app that was approved", Guard.takeApproval(false, phone, true));
        Guard.approved(messages);
        assertFalse("a settings card is only the press itself", Guard.takeApproval(false, messages, true));
    }

    @Test
    public void englishLabelsUsedWhenIdsAreMissingAreListed() {
        String[] labels = {
                "Allow restricted settings", "Notification access", "Activate this device admin app",
                "Display over other apps", "Usage access", "Allow from this source",
                "Set as default SMS app", "Set as default phone app", "Set as default digital assistant app",
                "Scan apps with Play Protect", "Screen lock", "Developer options", "USB debugging",
                "Wireless debugging"
        };
        for (String label : labels) {
            assertNotNull(label, Guard.securityKind(SETTINGS, "", label, "", true));
        }
    }

    @Test
    public void tapIsBlockedBeforeItLandsWhenThereIsNoYes() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int guard = tools.indexOf("private String guard(AccessibilityNodeInfo element, AccessibilityNodeInfo hit)");
        int tapEl = tools.indexOf("String blocked = guard(n,");
        int tapPt = tools.indexOf("String blocked = guard(null, hit");
        assertTrue(guard > 0 && tapEl > 0 && tapPt > 0);
        String g = tools.substring(guard, tools.indexOf("\n    private String tapCard", guard));
        assertTrue("security is judged before Trust skips the card",
                g.indexOf("Guard.settingsKind") < g.indexOf("\"trust\".equals(mode)"));
        assertTrue("a listed Allow does not skip a security tap",
                g.indexOf("!settingsAsk") < g.indexOf("Guard.listed(svc, \"allow\""));
        assertTrue(g.contains("Guard.securityCard"));
        assertTrue(g.contains("currentRequest()"));
        assertTrue(g.contains("return no") || g.contains("BLOCKED"));
        int actionAt = tools.indexOf("Guard.Must must, String match) throws InterruptedException");
        assertTrue(actionAt > 0);
        String action = tools.substring(actionAt, tools.indexOf("\n    private String ownScreen", actionAt));
        assertTrue("an unmatched yes is not spent on another app", action.contains("Guard.takeApproval"));
        assertTrue(action.contains("match"));
    }

    @Test
    public void promptSaysToAskBeforeOpeningAnAccessPage() throws Exception {
        String line = "say which app and which access, and ask before opening that page";
        assertTrue(TestFiles.read("linux/system-prompt.md").contains(line));
        assertTrue(TestFiles.read("linux/lite-prompt.md").contains(line));
    }

    @Test
    public void ownerAskedForItNeedsAnActionOnThatSetting() {
        assertTrue(Guard.askedOrdinary("turn on Wi-Fi", "Wi-Fi"));
        assertTrue(Guard.askedOrdinary("lower the brightness", "Brightness"));
        assertFalse("negated", Guard.askedOrdinary("Do not turn on Wi-Fi", "Wi-Fi"));
        assertFalse("a look-up", Guard.askedOrdinary("price of a Wi-Fi router", "Wi-Fi"));
        assertFalse("a question", Guard.askedOrdinary("is Wi-Fi on?", "Wi-Fi"));
        assertFalse("asked on does not cover off", Guard.askedOrdinary("turn on Wi-Fi", "Wi-Fi", true));
        assertTrue("asked on covers turning it on", Guard.askedOrdinary("turn on Wi-Fi", "Wi-Fi", false));
        assertFalse("no action word", Guard.askedOrdinary("Wi-Fi", "Wi-Fi"));
        assertFalse("wording we cannot judge", Guard.askedOrdinary("वाईफाई", "Wi-Fi"));
        assertFalse("two settings", Guard.askedOrdinary("turn on Wi-Fi and turn off Bluetooth", "Wi-Fi"));
        assertFalse("change with something else", Guard.askedOrdinary("change the Wi-Fi password", "Wi-Fi"));
        assertFalse("set up hotspot", Guard.askedOrdinary("set up the Wi-Fi hotspot", "Wi-Fi"));
        assertTrue("still asks when the request named Wi-Fi as a look-up",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                        "Wi-Fi", "", true, "price of a Wi-Fi router"));
        assertTrue("two settings still ask",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                        "Wi-Fi", "", true, "turn on Wi-Fi and turn off Bluetooth"));
    }

    @Test
    public void mediaVolumeAsksBeforeItChanges() throws Exception {
        String phone = TestFiles.read("src/main/java/app/maya/PhoneTools.java");
        String media = phone.substring(phone.indexOf("private String media("),
                phone.indexOf("private String volumeCard("));
        int ask = media.indexOf("volumeCard");
        int set = media.indexOf("setStreamVolume");
        assertTrue("volume shows a card", ask >= 0 && set > ask);
        assertTrue("success names Changed", media.contains("Changed. Media volume set to"));
        assertTrue("a missing AudioManager does not throw", media.contains("am == null")
                && media.contains("Not changed. The phone has no media volume control."));
        assertTrue("setStreamVolume is caught", media.contains("catch (Exception e)")
                && media.contains("Not changed. Couldn't set media volume."));
        assertTrue("play skip has no card", media.contains("KEYCODE_MEDIA_PLAY"));
        String play = media.substring(media.indexOf("if (!\"status\".equals(action))"));
        assertFalse("play does not ask", play.contains("askConfirm") || play.contains("volumeCard")
                || play.contains("askQuestion"));
        String card = phone.substring(phone.indexOf("private static final String VOLUME"),
                phone.indexOf("private String nowPlaying("));
        assertTrue(card.contains("tools_card_volume"));
        assertTrue("four choices like Wi-Fi", card.contains("card_just_this_time")
                && card.contains("card_while_using") && card.contains("card_always")
                && card.contains("card_never"));
        assertTrue("stored as Volume on Settings", card.contains("VOLUME = \"Volume\"")
                && card.contains("com.android.settings"));
        assertTrue("Always is stored only from a tap", card.contains("ord.named && tap")
                && card.contains("keepAlways"));
        assertTrue(card.contains("keepWhileUsing") && card.contains("keepNever"));
        assertTrue("refusals name Not changed", card.contains("Not changed. BLOCKED")
                && card.contains("Not changed. Not tapped"));
        assertTrue("an earlier Always skips the card", card.contains("listed") && card.contains("sessionAllows"));
        assertTrue(card.indexOf("sessionAllows") < card.indexOf("askQuestionWithOrigin"));
        String xml = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(xml.contains("name=\"tools_card_volume\""));
        assertTrue(xml.contains("Set media volume to %1$d%%?"));
    }

    @Test
    public void samsungPlayAndPermissionPackagesAskByPackageAndPage() {
        assertTrue(Guard.mustAskSettings("com.samsung.android.rampart",
                "com.samsung.android.rampart:id/switch_widget", "Auto Blocker", "", true, "take a screenshot"));
        assertTrue(Guard.mustAskSettings("com.samsung.android.lool",
                "com.samsung.android.lool:id/switch_widget", "Device care", "", true, "take a screenshot"));
        assertTrue(Guard.mustAskSettings("com.android.permissioncontroller",
                "android:id/button1", "Allow", "", false, "take a screenshot"));
        assertTrue(Guard.mustAskSettings("com.google.android.gms",
                "com.google.android.gms:id/play_protect_toggle", "Scan apps with Play Protect", "", true,
                "take a screenshot"));
        assertFalse("Play Store shopping is not a security page",
                Guard.mustAskSettings(VENDING, "com.android.vending:id/auto_update", "Auto-update",
                        "com.android.vending.AssetBrowserActivity", true, "take a screenshot"));
        assertTrue(Guard.mustAskSettings(VENDING, "com.android.vending:id/play_protect_toggle",
                "Scan apps with Play Protect", "", true, "take a screenshot"));
        assertFalse("Clock is an ordinary app",
                Guard.mustAskSettings("com.android.deskclock", "android:id/switch_widget",
                        "Alarm", "", true, "take a screenshot"));
        assertFalse("Contacts is an ordinary app",
                Guard.mustAskSettings("com.android.contacts", "android:id/switch_widget",
                        "Starred", "", true, "take a screenshot"));
        assertFalse("Chrome consent is not a settings surface",
                Guard.mustAskSettings("com.android.chrome", "android:id/button1", "Accept",
                        "android.widget.Button", false, "take a screenshot"));
    }

    @Test
    public void unknownAppAndKindAskOnceAndNeverKeepAYes() {
        String unknown = Guard.securityCard(null, null);
        assertTrue(unknown.contains("an app, I could not read its name"));
        String named = Guard.securityCard("Messages", "screen access");
        assertFalse(named.contains("I could not read its name"));
        McpServer.CALLER_CHAT.set("t");
        Guard.approved("OK");
        assertFalse("a general yes does not cover an unknown setting", Guard.takeApproval(false, unknown, true));
        Guard.approved(unknown);
        assertFalse("a settings card is only the press itself", Guard.takeApproval(false, unknown, true));
    }

    @Test
    public void swipeLongPressAndShellGoThroughTheSettingsCheck() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String swipe = tools.substring(tools.indexOf("private String swipe("),
                tools.indexOf("private String guardStroke("));
        assertTrue("phone_swipe uses the same settings check as a tap",
                swipe.contains("mustAskNode") || swipe.contains("settingsKind") || swipe.contains("strokeAsks"));
        assertTrue(swipe.contains("guard("));
        String scroll = tools.substring(tools.indexOf("private String scroll("),
                tools.indexOf("private String swipe("));
        assertFalse("scrolling the page does not ask", scroll.contains("mustAskNode"));
        assertTrue("long_press goes through tap's guard",
                tools.contains("case \"long_press\": return text(withApprovedCard(tap(a, true), APPROVED_CARD.get()))"));
        assertTrue(tools.contains("case \"long_press\": r = tap(a, true);"));
        String g = tools.substring(tools.indexOf("private String guard(AccessibilityNodeInfo element, AccessibilityNodeInfo hit)"),
                tools.indexOf("\n    private String tapCard"));
        assertTrue("kind == null still treats the press as otherRisk",
                g.contains("settingsAsk") && (g.contains("other = ") || g.contains("boolean other")));
        assertFalse("a missing kind must not drop the card match",
                g.contains("String match = kind == null ? null"));
        String shell = tools.substring(tools.indexOf("private String phoneShell("),
                tools.indexOf("private String installs("));
        assertTrue(shell.contains("shellChangesSettings") || shell.contains("Guard.shellChangesSettings"));
        String open = tools.substring(tools.indexOf("private String openUrlChecked("),
                tools.indexOf("private String runOnComputer("));
        assertTrue(open.contains("urlWritesSettings") || open.contains("Guard.urlWritesSettings"));
        String guardSrc = TestFiles.read("src/main/java/app/maya/Guard.java");
        String floor = guardSrc.substring(guardSrc.indexOf("static boolean floor("),
                guardSrc.indexOf("static String securityKind("));
        assertTrue("a row whose click flips its switch counts as the switch",
                floor.contains("switchNode"));
        String askNode = guardSrc.substring(guardSrc.indexOf("static boolean mustAskNode("),
                guardSrc.indexOf("static String grantName("));
        assertTrue(askNode.contains("switchNode"));
        String askSet = guardSrc.substring(guardSrc.indexOf("static boolean mustAskSettings(String pkg, String viewId, String label, String cls, boolean checkable,\n"
                        + "            String request, Boolean checked)"),
                guardSrc.indexOf("static String settingsKind("));
        assertFalse("an ordinary asked change still shows the card",
                askSet.contains("askedOrdinary"));
        assertFalse("unmarked QS and other floor controls still ask",
                askNode.contains("askedOrdinary"));
        String grant = guardSrc.substring(guardSrc.indexOf("static String grantName("),
                guardSrc.indexOf("static String securityCard("));
        assertTrue(grant.contains("getPaneTitle"));
        assertTrue("only an installed app's label", grant.contains("installed") || grant.contains("appLabels"));
        assertTrue(swipe.contains("guard(named, other") || swipe.contains("guard(start, end)"));
    }

    @Test
    public void shellAndIntentThatWriteASettingAreCaught() {
        assertTrue(Guard.shellChangesSettings("settings put secure location_mode 0"));
        assertTrue(Guard.shellChangesSettings("pm grant com.foo android.permission.CAMERA"));
        assertTrue(Guard.shellChangesSettings("cmd appops set com.foo CAMERA deny"));
        assertTrue("quotes hide the verb", Guard.shellChangesSettings("sh -c\"settings put secure x 1\""));
        assertTrue(Guard.shellChangesSettings("settings --user 0 put secure x 1"));
        assertTrue(Guard.shellChangesSettings("pm disable-user com.foo"));
        assertTrue(Guard.shellChangesSettings("content update --uri content://settings/secure"));
        assertTrue(Guard.shellChangesSettings("eval 'settings put secure x 1'"));
        assertFalse(Guard.shellChangesSettings("settings get secure location_mode"));
        assertFalse(Guard.shellChangesSettings("pm list packages"));
        assertFalse(Guard.shellChangesSettings("getprop ro.build.version.release"));
        assertFalse(Guard.shellChangesSettings("am start -n com.android.deskclock/.DeskClock"));
        assertTrue(Guard.shellChangesSettings("am start -a android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"));
        assertTrue(Guard.urlWritesSettings(
                "intent:#Intent;action=android.settings.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS;end"));
        assertTrue(Guard.urlWritesSettings("content://settings/secure/location"));
        assertTrue(Guard.urlWritesSettings("intent:#Intent;action=android.app.role.action.REQUEST_ROLE;end"));
        assertFalse(Guard.urlWritesSettings("https://play.google.com/store/apps/details?id=foo"));
        assertFalse(Guard.urlWritesSettings("mailto:a@b.com"));
        assertFalse(Guard.urlWritesSettings("tel:123"));
        assertFalse(Guard.urlWritesSettings("geo:0,0"));
        assertFalse(Guard.urlWritesSettings("market://details?id=foo"));
    }

    @Test
    public void aPageRowWithoutItsOwnSwitchDoesNotAsk() {
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Connections",
                "android.widget.TextView", false, "take a screenshot"));
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Network & internet",
                "android.widget.TextView", false, "open settings"));
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Apps",
                "android.widget.TextView", false, "take a screenshot"));
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Display",
                "android.widget.TextView", false, "take a screenshot"));
        assertFalse(Guard.mustAskSettings(SETTINGS, "android:id/title", "Sound",
                "android.widget.TextView", false, "take a screenshot"));
        assertFalse("search does not ask",
                Guard.mustAskSettings(SETTINGS, "android:id/search_src_text", "Search",
                        "android.widget.EditText", false, "take a screenshot"));
        assertFalse("Back does not ask",
                Guard.mustAskSettings(SETTINGS, "android:id/up", "Back", "", false, "take a screenshot"));
        assertTrue("the switch itself still asks",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                        "Wi-Fi", "", true, "take a screenshot"));
        assertTrue("the owner asked for this one ordinary switch and it still asks",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                        "Wi-Fi", "", true, "turn on Wi-Fi"));
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/seekbar",
                "Brightness", "android.widget.SeekBar", true, "lower the brightness"));
    }

    @Test
    public void unreadableSettingsDoesNotPressAndDoesNotShowACard() {
        Guard.clearUnread();
        assertEquals(Guard.UNREAD, Guard.unreadRefuse(SETTINGS));
        Guard.clearUnread();
        assertEquals(Guard.UNREAD, Guard.unreadRefuse(SYSUI));
        assertNull("a game stays as today", Guard.unreadRefuse("com.example.game"));
        assertNull("maps stay as today", Guard.unreadRefuse("com.google.android.apps.maps"));
        Guard.clearUnread();
        assertEquals("unknown owner is never a guess", Guard.UNREAD, Guard.unreadRefuse(null));
        assertEquals(Guard.UNREAD, Guard.unreadRefuse(""));
        assertEquals("three UNREAD in a row: stop looping", Guard.UNREAD_STOP, Guard.unreadRefuse(null));
        assertEquals(Guard.UNREAD_STOP, Guard.unreadRefuse(SETTINGS));
        assertNull(Guard.unreadRefuse("com.example.game"));
        assertEquals("a readable known app resets the streak", Guard.UNREAD, Guard.unreadRefuse(null));
        assertNull("Chrome unreadable is not settings", Guard.unreadRefuse("com.android.chrome"));
        assertNull("a payment window with a known owner stays as today",
                Guard.unreadRefuse("com.google.android.apps.walletnfcrel"));
        assertNull("opening QS from the top is not an unreadable tap",
                Guard.unreadSwipe(SYSUI));
        assertEquals("an unreadable swipe with no owner still refuses", Guard.UNREAD, Guard.unreadSwipe(null));
        Guard.clearUnread();
        assertEquals(Guard.UNREAD, Guard.unreadSwipe(SETTINGS));
    }

    @Test
    public void unreadableTapGoesThroughGuardNotASilentPass() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String g = tools.substring(tools.indexOf("private String guard(AccessibilityNodeInfo element, AccessibilityNodeInfo hit)"),
                tools.indexOf("\n    private String tapCard"));
        assertFalse("unreadable must not fail open", g.contains("if (target == null) return null;"));
        assertTrue(g.contains("unreadRefuse"));
        assertFalse("do not guess the window from the app in front",
                g.contains("windowPkg != null && !windowPkg.isEmpty() ? windowPkg : front"));
        assertFalse(g.contains("noteSettingsFront"));
        assertTrue("the window at the point, not only the app under QS",
                g.contains("windowPkg") && tools.contains("windowOwner") && tools.contains("windowAt"));
        String tapPoint = tools.substring(tools.indexOf("private String tapPoint("),
                tools.indexOf("private static final class Aim"));
        assertTrue(tapPoint.contains("windowOwner") && tapPoint.contains("guard(null, hit, owner)"));
        String swipe = tools.substring(tools.indexOf("private String swipe("),
                tools.indexOf("private String guardStroke("));
        assertTrue("the card names the end when that is the settings thing",
                swipe.contains("endAsk") || swipe.contains("mustAskNode(end"));
        assertTrue("unreadable swipe start and end refuse",
                swipe.contains("if (start == null)") && swipe.contains("if (end == null)")
                        && (swipe.contains("unreadSwipe") || swipe.contains("unreadRefuse")));
        assertTrue("a QS tile swipe asks", swipe.contains("systemuiStrokeAsks"));
        assertFalse("swipe does not guess the owner from the app in front",
                swipe.contains("startOwner != null ? startOwner : frontPkg()"));
        String guardSrc = TestFiles.read("src/main/java/app/maya/Guard.java");
        assertTrue("unreadable system chrome is settings",
                guardSrc.contains("TYPE_SYSTEM") && guardSrc.contains("com.android.systemui"));
        assertTrue(guardSrc.contains("windowAt") && guardSrc.contains("windowOwner"));
    }

    @Test
    public void settingsButtonsAskExceptBackSearchCloseAndThePanel() {
        assertTrue(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/force_stop_button",
                "Force stop", "android.widget.Button", false, "take a screenshot"));
        assertTrue(Guard.mustAskSettings(SETTINGS, "", "Reset", "android.widget.Button", false, "take a screenshot"));
        assertTrue(Guard.mustAskSettings(SETTINGS, "", "Turn off", "android.widget.Button", false, "take a screenshot"));
        assertTrue(Guard.mustAskSettings(SETTINGS, "", "Revoke", "android.widget.Button", false, "take a screenshot"));
        assertTrue("any language: class is a button",
                Guard.mustAskSettings(SETTINGS, "", "Arrêter", "android.widget.Button", false, "take a screenshot"));
        assertFalse("Back", Guard.mustAskSettings(SETTINGS, "android:id/up", "Back",
                "android.widget.ImageButton", false, "take a screenshot"));
        assertFalse("search", Guard.mustAskSettings(SETTINGS, "android:id/search_src_text", "Search",
                "android.widget.EditText", false, "take a screenshot"));
        assertFalse("close", Guard.mustAskSettings(SYSUI, "com.android.systemui:id/dismiss", "Close",
                "android.widget.ImageButton", false, "take a screenshot"));
        assertFalse("Cancel", Guard.mustAskSettings(SETTINGS, "", "Cancel",
                "android.widget.Button", false, "take a screenshot"));
        assertFalse("opening the panel", Guard.mustAskSettings(SYSUI,
                "com.android.systemui:id/quick_settings_panel", "Quick settings", "", false, "take a screenshot"));
        assertFalse("a page-opening row is not a button",
                Guard.mustAskSettings(SETTINGS, "android:id/title", "Apps",
                        "android.widget.TextView", false, "take a screenshot"));
        assertTrue("a Switch the owner asked for still asks",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                        "Wi-Fi", "android.widget.Switch", true, "turn on Wi-Fi"));
        assertFalse(Guard.settingsButton("android.widget.Switch", "Wi-Fi", ""));
        assertFalse(Guard.settingsButton("android.widget.CompoundButton", "Wi-Fi", ""));
        assertTrue("Close account is not navigation",
                Guard.mustAskSettings(SETTINGS, "com.android.settings:id/close_account",
                        "Close account", "android.widget.Button", false, "take a screenshot"));
        assertTrue("Backup is not navigation",
                Guard.mustAskSettings(SETTINGS, "", "Backup", "android.widget.Button", false, "take a screenshot"));
        assertTrue(Guard.systemuiStrokeAsks(SYSUI, true, ""));
        assertTrue("a tile in the QS grid asks", Guard.systemuiStrokeAsks(SYSUI, true, "android.widget.GridView"));
        assertFalse("scrolling an empty place in QS does not ask",
                Guard.systemuiStrokeAsks(SYSUI, false, ""));
        assertFalse(Guard.systemuiStrokeAsks("com.example.game", true, "android.widget.GridView"));
    }

    @Test
    public void shellFirstWordMustBeAReadingCommandAndInputIsBlocked() throws Exception {
        assertTrue("env wraps a write", Guard.shellChangesSettings("env settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("timeout 1 settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("exec settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("nice settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("nohup settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("toybox settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("busybox settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("xargs settings put secure x 1"));
        assertTrue(Guard.shellChangesSettings("sh -c settings put secure x 1"));
        assertTrue("input would go round tap rules", Guard.shellChangesSettings("input tap 10 20"));
        assertTrue(Guard.shellChangesSettings("input keyevent 66"));
        assertFalse(Guard.shellChangesSettings("settings get secure location_mode"));
        assertFalse(Guard.shellChangesSettings("dumpsys activity"));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue("phone_shell already refuses input before it runs",
                tools.contains("input|sendevent|monkey|uiautomator") || tools.contains("(?:input|sendevent"));
    }

    @Test
    public void grantNameLooksAtTheHeaderAboveTheSwitch() throws Exception {
        String grant = TestFiles.read("src/main/java/app/maya/Guard.java");
        String body = grant.substring(grant.indexOf("static String grantName(AccessibilityNodeInfo n, Set<String> installed)"),
                grant.indexOf("static String securityCard("));
        assertTrue("page header row above the switch", body.contains("getChildCount") || body.contains("getChild("));
    }
}
