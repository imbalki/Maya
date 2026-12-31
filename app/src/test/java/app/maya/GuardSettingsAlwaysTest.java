package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

/**
 * Always for a phone setting stores the control and its screen (not only name, app and direction),
 * so a yes for one switch cannot be used for another with the same name. Old saved entries that lack
 * control or screen ask once more. Only harmless settings (Wi-Fi, volume, brightness, ...) can have Always.
 */
public class GuardSettingsAlwaysTest {

    private static final String SETTINGS = "com.android.settings";
    private static final String SYSUI = "com.android.systemui";
    private static final String SUB_SETTINGS = "com.android.settings.SubSettings";

    @After
    public void cleanup() {
        Guard.clearSession();
    }

    @Test
    public void alwaysStoresControlAndScreenAndRejectsSameNameOnAnotherControlOrScreen() throws Exception {
        String wifiSwitch = Guard.controlKey("com.android.settings:id/switch_widget", "android.widget.Switch");
        String otherButton = Guard.controlKey("com.android.settings:id/wifi_reset", "android.widget.Button");
        String netScreen = Guard.screenKey(SUB_SETTINGS, "Network & internet");
        String prefsScreen = Guard.screenKey(SUB_SETTINGS, "Wi-Fi preferences");

        Guard.Rule saved = new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on", wifiSwitch, netScreen);
        JSONObject json = saved.json();
        Guard.Rule restored = Guard.Rule.of(json);

        assertEquals(wifiSwitch, restored.control);
        assertEquals(netScreen, restored.screen);
        assertTrue("same control and screen matches",
                Guard.ruleMatches(restored, "Wi-Fi", SETTINGS, "on", wifiSwitch, netScreen));
        assertFalse("same name on another screen does not match",
                Guard.ruleMatches(restored, "Wi-Fi", SETTINGS, "on", wifiSwitch, prefsScreen));
        assertFalse("same name on another control does not match",
                Guard.ruleMatches(restored, "Wi-Fi", SETTINGS, "on", otherButton, netScreen));
        assertFalse("wrong direction does not match",
                Guard.ruleMatches(restored, "Wi-Fi", SETTINGS, "off", wifiSwitch, netScreen));
        assertFalse("same name in Quick Settings does not match",
                Guard.ruleMatches(restored, "Wi-Fi", SYSUI, "on", wifiSwitch, netScreen));
    }

    @Test
    public void oldSavedEntriesWithoutControlOrScreenAskOnceMore() throws Exception {
        String wifiSwitch = Guard.controlKey("com.android.settings:id/switch_widget", "android.widget.Switch");
        String netScreen = Guard.screenKey(SUB_SETTINGS, "Network & internet");

        // Legacy entry saved before control & screen were stored
        JSONObject legacyJson = new JSONObject()
                .put("label", "Wi-Fi")
                .put("pkg", SETTINGS)
                .put("app", "Settings")
                .put("dir", "on");
        Guard.Rule legacy = Guard.Rule.of(legacyJson);
        assertEquals("", legacy.control);
        assertEquals("", legacy.screen);
        assertFalse("old entry lacking control and screen must ask once more",
                Guard.ruleMatches(legacy, "Wi-Fi", SETTINGS, "on", wifiSwitch, netScreen));

        Guard.Rule controlOnly = new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on", wifiSwitch, "");
        assertFalse("entry lacking screen must ask once more",
                Guard.ruleMatches(controlOnly, "Wi-Fi", SETTINGS, "on", wifiSwitch, netScreen));

        Guard.Rule screenOnly = new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on", "", netScreen);
        assertFalse("entry lacking control must ask once more",
                Guard.ruleMatches(screenOnly, "Wi-Fi", SETTINGS, "on", wifiSwitch, netScreen));
    }

    @Test
    public void genericSettingsContainerWithoutPageTitleCannotSaveAlways() {
        assertEquals("", Guard.screenKey(SUB_SETTINGS, ""));
        assertEquals("", Guard.screenKey(SUB_SETTINGS, null));
        assertFalse(Guard.screenKey(SUB_SETTINGS, "Network & internet").isEmpty());
        assertFalse(Guard.screenKey("com.android.settings.Settings$WifiSettingsActivity", "").isEmpty());

        String wifiSwitch = Guard.controlKey("com.android.settings:id/switch_widget", "android.widget.Switch");
        Guard.Choice unnamedScreen = new Guard.Choice("Wi-Fi", SETTINGS, "Settings", "on",
                "turn on Wi-Fi", false, wifiSwitch, Guard.screenKey(SUB_SETTINGS, ""));
        assertFalse("unidentified SubSettings page cannot offer Always", unnamedScreen.named);

        Guard.Choice unnamedControl = new Guard.Choice("Wi-Fi", SETTINGS, "Settings", "on",
                "turn on Wi-Fi", false, "", Guard.screenKey(SUB_SETTINGS, "Network & internet"));
        assertFalse("unidentified control cannot offer Always", unnamedControl.named);

        Guard.Choice named = new Guard.Choice("Wi-Fi", SETTINGS, "Settings", "on",
                "turn on Wi-Fi", false, wifiSwitch, Guard.screenKey(SUB_SETTINGS, "Network & internet"));
        assertTrue("identified harmless control and screen can offer Always", named.named);
    }

    @Test
    public void onlyHarmlessPhoneSettingsCanHaveAlwaysAtAll() {
        for (String ok : new String[]{"Wi-Fi", "Volume", "Media volume", "Brightness", "Bluetooth",
                "Dark mode", "Auto-rotate", "Battery saver", "Torch", "Flashlight", "Do Not Disturb"}) {
            assertTrue(ok + " is harmless", Guard.skippable(ok, SETTINGS));
        }
        for (String no : new String[]{"Location", "VPN", "Always-on VPN", "Airplane mode",
                "USB debugging", "Notification access", "Allow from this source", "Developer options",
                "Auto Blocker", "Play Protect", "Wi-Fi calling", "Wi-Fi scanning", "Hotspot"}) {
            assertFalse(no + " must never have Always in Settings", Guard.skippable(no, SETTINGS));
            assertFalse(no + " must never have Always in SystemUI", Guard.skippable(no, SYSUI));
        }
        String sw = Guard.controlKey("com.android.settings:id/switch_widget", "android.widget.Switch");
        String scr = Guard.screenKey(SUB_SETTINGS, "Location");
        Guard.Rule nonHarmless = new Guard.Rule("Location", SETTINGS, "Settings", "on", sw, scr);
        assertFalse("non-harmless setting never matches Always",
                Guard.ruleMatches(nonHarmless, "Location", SETTINGS, "on", sw, scr));
    }

    @Test
    public void sessionKeyAlsoScopesByControlAndScreen() {
        String sw1 = Guard.controlKey("com.android.settings:id/switch_widget", "android.widget.Switch");
        String sw2 = Guard.controlKey("com.android.settings:id/wifi_btn", "android.widget.Button");
        String s1 = Guard.screenKey(SUB_SETTINGS, "Network & internet");
        String s2 = Guard.screenKey(SUB_SETTINGS, "Wi-Fi preferences");

        String k1 = Guard.thingKey("Wi-Fi", SETTINGS, "on", sw1, s1);
        Guard.keepWhileUsing(k1);
        assertTrue(Guard.sessionAllows(k1));
        assertFalse(Guard.sessionAllows(Guard.thingKey("Wi-Fi", SETTINGS, "on", sw1, s2)));
        assertFalse(Guard.sessionAllows(Guard.thingKey("Wi-Fi", SETTINGS, "on", sw2, s1)));
    }

    @Test
    public void toolsPassesControlAndScreenIntoAlwaysRules() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("Guard.controlId(pressed)"));
        assertTrue(tools.contains("Guard.screenId(pressed, activity)"));
        assertTrue(tools.contains("Guard.listed(svc, \"allow\", store, pkg, dir, ord.control, ord.screen)"));
        assertTrue(tools.contains("Guard.keepAlways(svc, ord.label, ord.pkg, ord.app, ord.dir, ord.control, ord.screen)"));
    }
}
