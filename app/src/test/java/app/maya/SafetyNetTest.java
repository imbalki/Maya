package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Production {@link SafetyNet} for the old ask-list / floor / risky-word checks Tools still runs
 * after Maya calls a step ordinary.
 */
public class SafetyNetTest {

    @Test
    public void permissionAndInstallerAlwaysAsk() {
        assertTrue(SafetyNet.decisionApp("com.google.android.permissioncontroller"));
        assertTrue(SafetyNet.decisionApp("com.android.packageinstaller"));
        assertTrue(SafetyNet.floor("com.google.android.permissioncontroller", false, false, false));
        assertTrue(SafetyNet.floor("com.google.android.packageinstaller", false, false, true));
        assertFalse(SafetyNet.decisionApp("com.google.android.keep"));
        assertFalse(SafetyNet.floor("com.google.android.keep", true, true, false));
    }

    @Test
    public void settingsSwitchAsksAndPlainRowsStaySilent() {
        assertTrue(SafetyNet.settingsApp("com.android.settings"));
        assertTrue(SafetyNet.settingsApp("com.samsung.android.lool.security"));
        assertTrue(SafetyNet.floor("com.android.settings", true, false, false));
        assertTrue(SafetyNet.floor("com.android.settings", false, true, false));
        assertFalse(SafetyNet.floor("com.android.settings", false, false, true));
        assertFalse(SafetyNet.floor("com.android.settings", false, false, false));
        assertFalse(SafetyNet.floor("com.google.android.keep", true, true, false));
    }

    @Test
    public void askListFloorAndRiskyWordsAskAfterOrdinary() {
        assertTrue("person's ask list", SafetyNet.stillAsk(false, true, false, false, false, false, false));
        assertTrue("floor on target", SafetyNet.stillAsk(false, false, true, false, true, false, false));
        assertTrue("floor on hit", SafetyNet.stillAsk(false, false, false, true, false, false, false));
        assertTrue("risky on target", SafetyNet.stillAsk(false, false, false, false, true, true, false));
        assertTrue("risky on hit", SafetyNet.stillAsk(false, false, false, false, true, false, true));
        assertFalse("ordinary", SafetyNet.stillAsk(false, false, false, false, true, false, false));
        assertFalse("builtin off ignores risky", SafetyNet.stillAsk(false, false, false, false, false, true, true));
        assertFalse("already approved", SafetyNet.stillAsk(true, true, true, true, true, true, true));
    }

    @Test
    public void browserOrdinaryKeepsAskListAndRiskyAndHonoursAllow() {
        assertTrue(SafetyNet.browserOrdinaryAsk(false, true, false, false));
        assertTrue(SafetyNet.browserOrdinaryAsk(false, false, true, true));
        assertFalse(SafetyNet.browserOrdinaryAsk(true, true, true, true));
        assertFalse(SafetyNet.browserOrdinaryAsk(false, false, true, false));
        assertTrue(SafetyMode.browserMustAsk(null, false, true, true, false));
        assertTrue(SafetyMode.browserMustAsk(null, false, true, false, true));
        assertFalse(SafetyMode.browserMustAsk(null, true, true, true, true));
        assertTrue(SafetyMode.shellAlwaysAsks());
    }

    @Test
    public void messageToAPersonAsksInEveryAppWithoutAlways() {
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(true, false, false, false, true, false, true, true));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, true, true, true));
        assertEquals(SafetyNet.ChatAsk.CONTACT, SafetyNet.chatAsk(false, false, true, false, true, false, true, true));
        assertEquals(SafetyNet.ChatAsk.CONTACT, SafetyNet.chatAsk(false, false, true, false, true, true, false, true));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, true, true, true, true, true, true));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, true));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, false));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, false, true, false, true));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, true, false, false, false));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false, false, false, true, true));
        assertEquals("Send", true, ScreenDecision.isSendLike(ScreenDecision.control("Send", "send", "button", false, false, false)));
        assertEquals("भेजें", true, ScreenDecision.isSendLike(ScreenDecision.control("भेजें", "send", "button", false, false, false)));
        assertEquals("அனுப்பு", true, ScreenDecision.isSendLike(ScreenDecision.control("அனுப்பு", "send", "button", false, false, false)));
        assertTrue(SafetyNet.contactChannel(SendRules.Channel.SMS));
        assertTrue(SafetyNet.contactChannel(SendRules.Channel.WHATSAPP));
        assertTrue(SafetyNet.contactChannel(SendRules.Channel.MAIL));
        assertFalse(SafetyNet.contactChannel(null));
        assertTrue(SafetyNet.allowsAlways(SafetyNet.ChatAsk.CONTACT));
        assertFalse(SafetyNet.allowsAlways(SafetyNet.ChatAsk.ONCE));
        assertFalse(SafetyNet.allowsAlways(SafetyNet.ChatAsk.NONE));
        assertTrue(SafetyNet.mayaApp("app.maya"));
        assertTrue(SafetyNet.mayaApp("app.maya.github"));
        assertFalse(SafetyNet.mayaApp("org.telegram.messenger"));
    }

    @Test
    public void toolsReallyCallsStillAskOnTapEnterAndSwipe() throws Exception {
        String src = toolsSource();
        assertTrue("guard uses SafetyNet.stillAsk", src.contains("SafetyNet.stillAsk"));
        assertTrue("oldNet helper", src.contains("private String oldNet("));
        assertTrue("Enter uses oldNet", src.contains("oldNet(target, null, str(target.getPackageName())"));
        assertTrue("swipe uses oldNet", src.contains("oldNet(n, n, pkg,"));
        assertTrue("ordinary NAV continues to old net",
                src.contains("if (payOut == ScreenDecision.Outcome.NAV) return null;"));
        assertTrue("ordinary GO continues to old net",
                src.contains("return null; // ordinary: ask list, floor, risky words still run"));
        assertTrue("approved card is not asked twice", src.contains("return r == null ? \"\" : r;"));
        assertTrue("reviewer stays out after ordinary",
                src.contains("Smart-mode reviewer and Buddy's longer questions stay out"));
        assertTrue("mayaGate uses chatAsk", src.contains("SafetyNet.chatAsk"));
        assertTrue("one-shot chat card", src.contains("chatOnceCard("));
        String browser = browserSource();
        assertTrue("browser click uses chatAsk", browser.contains("SafetyNet.chatAsk"));
        assertTrue("browser chat card has no Always", browser.contains("chatLine("));
    }

    private static String browserSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/BrowserTools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/BrowserTools.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static String toolsSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}
