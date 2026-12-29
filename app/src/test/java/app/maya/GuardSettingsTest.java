package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

/**
 * Security settings and an unasked settings change always ask; an ordinary change the owner asked for does not.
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
    public void ordinaryAskedSettingDoesNotAsk() {
        assertFalse(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                "Wi-Fi", "", true, "turn on Wi-Fi"));
        assertFalse(Guard.mustAskSettings(SETTINGS, "com.android.settings:id/switch_widget",
                "Brightness", "", true, "lower the brightness"));
        assertFalse(Guard.mustAskSettings(SYSUI, "com.android.systemui:id/tile",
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
        assertTrue(Guard.takeApproval(false, messages, true));
        assertFalse("the yes was already used", Guard.takeApproval(false, messages, true));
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
        int tapPt = tools.indexOf("String blocked = guard(null, hit)");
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
}
