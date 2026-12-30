package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Ordinary Guard cards (ask-by-default ordinary settings, and other cards that are not pay, order,
 * send, delete or security) offer Just this time / Only while using / Always / Never. Unnamed
 * things offer only Just this time / Never this time. Pay, send, delete and security stay as they are.
 */
public class GuardOrdinaryTest {

    private static final String SETTINGS = "com.android.settings";
    private static final String SYSUI = "com.android.systemui";

    @After
    public void clearSession() {
        Guard.clearSession();
    }

    private static String src(String file) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + file);
    }

    private static int at(String s, String part) {
        int i = s.indexOf(part);
        assertTrue("missing: " + part, i >= 0);
        return i;
    }

    private static String method(String s, String signature) {
        int from = at(s, signature);
        int to = s.indexOf("\n    }", from);
        assertTrue("unclosed method: " + signature, to > from);
        return s.substring(from, to + 1);
    }

    @Test
    public void ordinaryExcludesPaySendDeleteSecurityAndSending() {
        assertTrue("unasked ordinary settings and other non-security Guard cards",
                Guard.ordinary(null, false, null));
        assertFalse(Guard.ordinary(Guard.Must.PAY, false, null));
        assertFalse(Guard.ordinary(Guard.Must.SEND, false, null));
        assertFalse(Guard.ordinary(Guard.Must.DELETE, false, null));
        assertFalse("sending still asks every message", Guard.ordinary(null, true, null));
        assertFalse(Guard.ordinary(null, false, "notification access"));
        assertFalse(Guard.ordinary(null, false, "screen access"));
        assertFalse(Guard.ordinary(Guard.Must.PAY, false, "debugging"));
    }

    @Test
    public void namedNeedsALabelAndAPackage() {
        assertTrue(Guard.namedOrdinary("Wi-Fi", SETTINGS));
        assertTrue(Guard.namedOrdinary("Internet", SYSUI));
        assertFalse(Guard.namedOrdinary(null, SETTINGS));
        assertFalse(Guard.namedOrdinary("", SETTINGS));
        assertFalse(Guard.namedOrdinary("this", SETTINGS));
        assertFalse(Guard.namedOrdinary("Wi-Fi", null));
        assertFalse(Guard.namedOrdinary("Wi-Fi", ""));
        assertFalse("Wi-Fi calling is not Wi-Fi", Guard.namedOrdinary("Wi-Fi calling", SETTINGS));
        assertFalse("Wi-Fi scanning is not Wi-Fi", Guard.namedOrdinary("Wi-Fi scanning", SETTINGS));
        assertEquals("Volume", Guard.ordinaryName("Media volume"));
        assertEquals("Volume", Guard.ordinaryName("Volume"));
        assertTrue("Settings' media-volume slider is Volume", Guard.namedOrdinary("Media volume", SETTINGS));
        Guard.Choice media = new Guard.Choice("Media volume", SETTINGS, "Settings", "", "set volume", null);
        assertEquals("Volume", media.label);
        assertTrue(media.named);
    }

    @Test
    public void namedOrdinaryIsOnlyTheKnownList() throws Exception {
        for (String ok : new String[]{"Wi-Fi", "Bluetooth", "Brightness", "Volume", "Sound mode",
                "Do Not Disturb", "Torch", "Flashlight", "Auto-rotate", "Rotation", "Dark mode",
                "Battery saver", "Internet"}) {
            assertTrue(ok, Guard.namedOrdinary(ok, SETTINGS));
        }
        assertFalse("location is not ordinary", Guard.namedOrdinary("Location", SETTINGS));
        assertFalse(Guard.namedOrdinary("VPN", SETTINGS));
        assertFalse(Guard.namedOrdinary("Always-on VPN", SETTINGS));
        assertFalse(Guard.namedOrdinary("Airplane mode", SETTINGS));
        assertTrue("ordinary() still offers Just this time / No", Guard.ordinary(null, false, null));
        assertFalse("VPN is not a stored Always", Guard.namedOrdinary("VPN", SETTINGS));
        List<Guard.Rule> vpnNever = Collections.singletonList(
                new Guard.Rule("VPN", SETTINGS, "Settings", "on"));
        assertFalse("an earlier Never for VPN no longer counts",
                Guard.neverApplies("take a screenshot", "VPN", false, vpnNever, SETTINGS, "on"));
        List<Guard.Rule> wifiNever = Collections.singletonList(
                new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on"));
        assertTrue(Guard.neverApplies("take a screenshot", "Wi-Fi", false, wifiNever, SETTINGS, "on"));
        String named = method(src("Guard.java"), "static boolean namedOrdinary(String label, String pkg) {");
        assertTrue("Always/Never only for the known ordinary list", named.contains("ORDINARY.matcher"));
        assertTrue("exact name after trimming, not a prefix", named.contains(".matches()"));
        assertTrue("a Settings media-volume slider stores as Volume",
                src("Tools.java").contains("Guard.ordinaryName(label)"));
        String nameFn = method(src("Guard.java"), "static String ordinaryName(String label) {");
        assertTrue(nameFn.contains("media volume") && nameFn.contains("Volume"));
    }

    @Test
    public void pressDirIsTheWayTheSwitchWouldGo() {
        assertEquals("off", Guard.pressDir(true));
        assertEquals("on", Guard.pressDir(false));
        assertEquals("", Guard.pressDir(null));
    }

    @Test
    public void thingKeyIsThisSettingOnThisPageAndDirection() {
        String on = Guard.thingKey("Wi-Fi", SETTINGS, "on");
        assertFalse(on.equals(Guard.thingKey("Wi-Fi", SETTINGS, "off")));
        assertFalse(on.equals(Guard.thingKey("Wi-Fi", SYSUI, "on")));
        assertFalse(on.equals(Guard.thingKey("Bluetooth", SETTINGS, "on")));
        assertEquals(on, Guard.thingKey("wi-fi", SETTINGS, "on"));
    }

    @Test
    public void whileUsingIsKeptInMemoryUntilCleared() {
        String key = Guard.thingKey("Wi-Fi", SETTINGS, "on");
        assertFalse(Guard.sessionAllows(key));
        Guard.keepWhileUsing(key);
        assertTrue(Guard.sessionAllows(key));
        assertFalse("the other direction is another thing",
                Guard.sessionAllows(Guard.thingKey("Wi-Fi", SETTINGS, "off")));
        assertFalse(Guard.sessionAllows(Guard.thingKey("Wi-Fi", SYSUI, "on")));
        Guard.clearSession();
        assertFalse(Guard.sessionAllows(key));
    }

    @Test
    public void alwaysMatchesThisDirectionAndOldRulesStillMatchAny() {
        Guard.Rule on = new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on");
        assertTrue(Guard.ruleMatches(on, "Wi-Fi", SETTINGS, "on"));
        assertFalse("Always for on does not cover turning it off",
                Guard.ruleMatches(on, "Wi-Fi", SETTINGS, "off"));
        assertFalse(Guard.ruleMatches(on, "Wi-Fi", SYSUI, "on"));
        Guard.Rule old = new Guard.Rule("Wi-Fi", SETTINGS, "Settings");
        assertTrue("an older Always without a direction still matches",
                Guard.ruleMatches(old, "Wi-Fi", SETTINGS, "on"));
        assertTrue(Guard.ruleMatches(old, "Wi-Fi", SETTINGS, "off"));
        assertFalse("unknown direction does not use Always-on",
                Guard.ruleMatches(on, "Wi-Fi", SETTINGS, ""));
        assertFalse(Guard.ruleMatches(on, "Wi-Fi", SETTINGS, null));
        assertFalse("Always on Wi-Fi does not match Wi-Fi calling",
                Guard.ruleMatches(on, "Wi-Fi calling", SETTINGS, "on"));
        assertFalse("Always on Wi-Fi does not match Wi-Fi scanning",
                Guard.ruleMatches(on, "Wi-Fi scanning", SETTINGS, "on"));
        Guard.Rule bt = new Guard.Rule("Bluetooth", SETTINGS, "Settings", "on");
        assertFalse("Always on Bluetooth does not match Bluetooth scanning",
                Guard.ruleMatches(bt, "Bluetooth scanning", SETTINGS, "on"));
        Guard.Rule volume = new Guard.Rule("Volume", SETTINGS, "Settings", "");
        assertTrue("Always Volume covers the media tool",
                Guard.ruleMatches(volume, "Volume", SETTINGS, ""));
        assertTrue("Always Volume covers the Settings slider",
                Guard.ruleMatches(volume, "Volume", SETTINGS, "on"));
        assertTrue("Settings' Media volume slider is the same Always",
                Guard.ruleMatches(volume, "Media volume", SETTINGS, ""));
        assertFalse(Guard.ruleMatches(volume, "Volume", SYSUI, ""));
        assertFalse("ring volume stays its own name",
                Guard.ruleMatches(volume, "Ring volume", SETTINGS, ""));
    }

    @Test
    public void neverBlocksUnlessTheOwnerAskedInTheirOwnWords() {
        List<Guard.Rule> never = Collections.singletonList(
                new Guard.Rule("Wi-Fi", SETTINGS, "Settings", "on"));
        assertTrue(Guard.neverApplies("take a screenshot", "Wi-Fi", false, never, SETTINGS, "on"));
        assertFalse("a later 'turn on Wi-Fi' asks once",
                Guard.neverApplies("turn on Wi-Fi", "Wi-Fi", false, never, SETTINGS, "on"));
        assertFalse("Never for on does not cover turning it off",
                Guard.neverApplies("take a screenshot", "Wi-Fi", true, never, SETTINGS, "off"));
        assertFalse(Guard.neverApplies("take a screenshot", "Wi-Fi", false, never, SYSUI, "on"));
        assertFalse(Guard.neverApplies("take a screenshot", "Wi-Fi", false, Collections.emptyList(), SETTINGS, "on"));
        assertTrue(Guard.askedOrdinary("turn on Wi-Fi", "Wi-Fi", false));
    }

    @Test
    public void alwaysAndWhileUsingPersistOnlyFromATap() throws Exception {
        assertTrue(Guard.ownerTap(CardAnswer.Origin.TAP));
        for (CardAnswer.Origin o : CardAnswer.Origin.values()) {
            if (o != CardAnswer.Origin.TAP) assertFalse(o.name(), Guard.ownerTap(o));
        }
        assertFalse(Guard.ownerTap(null));
        String ga = method(src("Tools.java"),
                "boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord) throws InterruptedException {");
        int tap = at(ga, "boolean tap = Guard.ownerTap");
        assertTrue("while-using is stored only from a tap", tap < at(ga, "keepWhileUsing"));
        assertTrue("Always is stored only from a tap", tap < at(ga, "keepAlways"));
        assertTrue("Never is stored only from a tap", tap < at(ga, "keepNever"));
        assertTrue(ga.contains("if (ord.named && tap) Guard.keepWhileUsing"));
        assertTrue(ga.contains("if (ord.named && tap) Guard.keepAlways"));
        assertTrue(ga.contains("if (ord.named && tap) Guard.keepNever"));
    }

    @Test
    public void unnamedNeverIsNotStored() throws Exception {
        String tools = src("Tools.java");
        String ga = method(tools,
                "boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord) throws InterruptedException {");
        int namedNever = at(ga, "keepNever");
        int unnamed = ga.indexOf("!ord.named");
        assertTrue("unnamed Never is this time only", unnamed >= 0);
        assertTrue("a named Never is the only one stored", namedNever > 0);
        assertTrue(ga.contains("keepNever") && ga.contains("ord.named"));
    }

    @Test
    public void ordinaryCardUsesTheExistingQuestionButtons() throws Exception {
        String tools = src("Tools.java");
        String ga = method(tools,
                "boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord) throws InterruptedException {");
        int ord = at(ga, "Guard.ordinary");
        int askQ = at(ga, "askQuestion");
        assertTrue("ordinary cards use askQuestion on the existing card", askQ > ord);
        assertTrue(ga.contains("card_just_this_time"));
        assertTrue(ga.contains("card_while_using"));
        assertTrue(ga.contains("card_always"));
        assertTrue(ga.contains("card_never"));
        assertTrue("Change stays on the card", ga.contains("card_change"));
        int ask = at(ga, "ask(summary");
        assertTrue("pay/send/delete/security keep Approve/Deny/Change", ask > 0);
        assertTrue(ga.contains("keepWhileUsing") && ga.contains("keepAlways") && ga.contains("keepNever"));

        String named = ga.substring(ga.indexOf("ord.named"), ga.indexOf("card_change"));
        assertTrue(named.contains("card_while_using"));
        assertTrue(named.contains("card_always"));
        String unnamedBlock = ga.substring(0, ga.indexOf("card_while_using"));
        assertTrue("unnamed options are Just this time / Never",
                unnamedBlock.contains("card_just_this_time") && unnamedBlock.contains("card_never"));
    }

    @Test
    public void savedScreenListsNeverAndBackupCannotAddIt() throws Exception {
        String perms = src("AppPermissionsActivity.java");
        String render = method(perms, "private void renderRules() {");
        assertTrue(render.contains("\"never\""));
        assertTrue(render.contains("perms_never_do"));
        assertTrue("Always stays on the never-ask list", render.contains("perms_never_ask"));

        String backup = src("Backup.java");
        assertTrue("a backup must not add Never", backup.contains("\"guard_never\""));

        String strings = TestFiles.read("src/main/res/values/strings.xml");
        assertTrue(strings.contains("name=\"card_just_this_time\""));
        assertTrue(strings.contains("Just this time"));
        assertTrue(strings.contains("name=\"card_while_using\""));
        assertTrue(strings.contains("Only while using the app"));
        assertTrue(strings.contains("name=\"card_always\""));
        assertTrue(strings.contains("name=\"card_never\""));
        assertTrue(strings.contains("name=\"perms_never_do\""));

        String guard = src("Guard.java");
        assertTrue("Always/Never are this setting, page and direction", guard.contains("this.dir"));
        assertTrue(guard.contains("\"never\""));
    }

    @Test
    public void sendingStaysEveryMessageAsks() throws Exception {
        assertFalse("shipped: Always for one contact in one app", DirectRules.ASK_EVERY_MESSAGE);
        String phone = src("DirectPhone.java");
        String card = phone.substring(phone.indexOf("public DirectRules.Answer card("),
                phone.indexOf("static boolean asksNewWords"));
        assertFalse(card.contains("card_while_using"));
        assertFalse(card.contains("card_always"));
        assertTrue(card.contains("maya_contact_this_time"));
        assertTrue("Always on the sending card is behind the switch", card.contains("ASK_EVERY_MESSAGE"));
        String tools = src("Tools.java");
        String ga = method(tools,
                "boolean byRule, boolean otherRisk, Guard.Must must, String match, Guard.Choice ord) throws InterruptedException {");
        assertTrue("sending is not an ordinary four-choice card",
                ga.contains("Guard.ordinary(must, send"));
    }
}
