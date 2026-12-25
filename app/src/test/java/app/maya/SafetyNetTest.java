package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
        // Changed: always-ask wins over never-ask. Allow skips only built-in risky words.
        assertTrue("always-ask wins over never-ask", SafetyNet.browserOrdinaryAsk(true, true, true, true));
        assertFalse("allow skips only builtin risky", SafetyNet.browserOrdinaryAsk(true, false, true, true));
        assertFalse(SafetyNet.browserOrdinaryAsk(false, false, true, false));
        assertTrue(SafetyMode.browserMustAsk(null, false, true, true, false));
        assertTrue(SafetyMode.browserMustAsk(null, false, true, false, true));
        assertTrue("always-ask wins over never-ask in browserMustAsk",
                SafetyMode.browserMustAsk(null, true, true, true, true));
        assertFalse("allow still skips a risky word with no ask list",
                SafetyMode.browserMustAsk(null, true, true, false, true));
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
    public void genericSubmitSilentOnOrdinaryFullyReadFormAndOtherRiskyWordsStillAsk() {
        ScreenDecision.Screen form = ScreenDecision.screen("Newsletter",
                java.util.Arrays.asList("Name", "Email", "Join our list"),
                "https://news.example/form", "signup", false);
        assertTrue("Submit", SafetyNet.genericSubmitSilent("Submit", form));
        assertTrue("Confirm", SafetyNet.genericSubmitSilent("Confirm", form));
        assertTrue("Done", SafetyNet.genericSubmitSilent("Done", form));
        assertTrue("Hindi", SafetyNet.genericSubmitSilent("पुष्टि करें", form));
        assertTrue("Tamil", SafetyNet.genericSubmitSilent("உறுதி", form));
        assertFalse("place order is never generic", SafetyNet.genericSubmit("Place order"));
        assertFalse(SafetyNet.genericSubmitSilent("Place order", form));
        assertFalse("remove still asks", SafetyNet.genericSubmitSilent("Remove", form));
        assertFalse(SafetyNet.genericSubmitSilent("Delete", form));
        assertFalse(SafetyNet.genericSubmitSilent("Block", form));
        assertFalse(SafetyNet.genericSubmitSilent("Report", form));
        assertFalse(SafetyNet.genericSubmitSilent("Sign out", form));
        assertFalse(SafetyNet.genericSubmitSilent("Subscribe", form));
        assertFalse("no screen stays guarded", SafetyNet.genericSubmitSilent("Submit", null));
        assertFalse("after silence, ordinary ask is silent",
                SafetyNet.browserOrdinaryAsk(false, false, true, false));
        ScreenDecision.Screen shop = ScreenDecision.screen("Checkout",
                java.util.Arrays.asList("Total ₹ 499", "Pay with UPI"),
                "https://shop.example/checkout", "pay-form", true, true);
        assertFalse("selling place stays guarded", SafetyNet.genericSubmitSilent("Confirm", shop));
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Article", "https://news.example/article",
                "", false, false, null, true, true);
        assertFalse("unread stays guarded", SafetyNet.genericSubmitSilent("Confirm", unread));
        assertTrue("remove still hits the risky list", Guard.riskyText("Remove") != null
                || Guard.riskyText("Delete") != null);
    }

    @Test
    public void storedConfirmNeverCoversALaterAction() throws Exception {
        String tools = toolsSource();
        assertFalse("guardAction does not spend a stored confirm",
                tools.contains("Guard.takeApproval"));
        assertTrue("S8 bind comment in guardAction",
                tools.contains("S8 must bind an approval to the exact action, app, receiver and text"));
        String browser = browserSource();
        assertFalse("approve does not spend a stored confirm",
                browser.contains("Guard.takeApproval"));
        assertTrue(browser.contains("S8 must bind an approval to the exact action, app, receiver and text"));
        assertFalse("reply_notification does not spend a stored confirm",
                tools.contains("takeApproval(true, text)"));
        assertFalse("open_url in a rule run does not spend a stored confirm",
                tools.contains("takeApproval(false, url)"));
        assertFalse("spendStoredApproval is gone", tools.contains("SafetyNet.spendStoredApproval"));
        assertFalse(browser.contains("SafetyNet.spendStoredApproval"));
    }

    @Test
    public void runRuleDoesNotSkipDeletePostFloorOrAskList() {
        assertTrue("ordinary send", SafetyNet.ruleMaySkip(MayaCards.Action.MESSAGE, false, false));
        assertTrue("mail send", SafetyNet.ruleMaySkip(MayaCards.Action.MAIL, false, false));
        assertFalse("delete", SafetyNet.ruleMaySkip(MayaCards.Action.DELETE, false, false));
        assertFalse("public post", SafetyNet.ruleMaySkip(MayaCards.Action.PUBLIC_POST, false, false));
        assertFalse("permission/install/Settings floor",
                SafetyNet.ruleMaySkip(MayaCards.Action.MESSAGE, false, true));
        assertFalse("person's always-ask list",
                SafetyNet.ruleMaySkip(MayaCards.Action.MESSAGE, true, false));
        assertFalse("payment", SafetyNet.ruleMaySkip(MayaCards.Action.PAYMENT, false, false));
        assertTrue("same-step card already approved stays silent",
                !SafetyNet.stillAsk(true, true, true, true, true, true, true));
    }

    @Test
    public void adOrVideoIsHostOrWholeWordAndPaymentIsNeverAnAd() {
        assertFalse("payment-loader", SafetyNet.isAdOrVideo("https://pay.example.com/load",
                "payment-loader", "", "Payment"));
        assertFalse("/load alone", SafetyNet.isAdOrVideo("https://cdn.example.com/load", "", "", ""));
        assertFalse("header", SafetyNet.isAdOrVideo("", "header", "shadow", "upload"));
        assertFalse("download thread", SafetyNet.isAdOrVideo("/download/thread", "", "", ""));
        assertTrue("doubleclick host", SafetyNet.isAdOrVideo("https://ad.doubleclick.net/x", "", "", ""));
        assertTrue("subdomain", SafetyNet.isAdOrVideo("https://pagead2.googlesyndication.com/x", "", "", ""));
        assertTrue("youtube host", SafetyNet.isAdOrVideo("https://www.youtube.com/embed/1", "", "", ""));
        assertTrue("class ad", SafetyNet.isAdOrVideo("", "", "ad", ""));
        assertTrue("camelCase adBanner", SafetyNet.isAdOrVideo("", "adBanner", "", ""));
        assertTrue("banner-ad splits to ad", SafetyNet.isAdOrVideo("", "banner-ad", "", ""));
        assertTrue("title advertisement", SafetyNet.isAdOrVideo("", "", "", "advertisement"));
        assertTrue("path /video/player", SafetyNet.isAdOrVideo("https://cdn.example.com/video/player", "", "", ""));
        assertFalse("payment wins over class ad", SafetyNet.isAdOrVideo("https://ad.doubleclick.net/x",
                "payment-loader", "ad", ""));
        assertFalse("upload is not ad", SafetyNet.adOrVideoToken("upload"));
        assertFalse("loader is not ad", SafetyNet.adOrVideoToken("payment-loader"));
    }

    @Test
    public void webMessageCardUsesComposerNotFocusedSearch() throws Exception {
        SafetyNet.WebDraft meet = SafetyNet.WebDraft.pick(1, "Meet at 5", false, true, "train",
                "Asha", "", "", false);
        assertEquals("Meet at 5", meet.quotedOnCard());
        assertEquals("Meet at 5", meet.boundText());
        assertEquals("Asha", meet.to);
        assertEquals(null, meet.cardSentence());
        assertTrue(meet.countsAsTyped());
        assertFalse(meet.search);
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, meet.search, false, false, true, false,
                meet.countsAsTyped(), meet.countsAsTyped()));

        SafetyNet.WebDraft searchOnly = SafetyNet.WebDraft.pick(0, "", false, true, "train",
                "", "", "", false);
        assertEquals("", searchOnly.quotedOnCard());
        assertFalse("search is never the draft", searchOnly.countsAsTyped());
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, false,
                searchOnly.countsAsTyped(), searchOnly.countsAsTyped()));

        SafetyNet.WebDraft two = SafetyNet.WebDraft.pick(2, "Meet at 5", false, false, "",
                "", "", "", false);
        assertEquals(SafetyNet.WebDraft.CANNOT_TELL, two.cardSentence());
        assertEquals("", two.quotedOnCard());
        assertEquals("Maya cannot tell what will be sent.", two.boundText());
        assertTrue(two.countsAsTyped());

        SafetyNet.WebDraft unread = SafetyNet.WebDraft.pick(1, "", false, false, "", "", "", "", false);
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, unread.cardSentence());
        assertEquals("", unread.quotedOnCard());
        assertTrue(unread.countsAsTyped());

        SafetyNet.WebDraft mail = SafetyNet.WebDraft.pick(1, "See you then", false, false, "Hello",
                "a@example.com", "Hello", "See you then", true);
        assertEquals("Hello\nSee you then", mail.quotedOnCard());
        assertEquals("a@example.com", mail.to);
        assertTrue(mail.mail);

        String toolsPhone = toolsSource();
        assertTrue("phone boundOf uses phoneComposer", toolsPhone.contains("SafetyNet.phoneComposer(scr)"));
        assertTrue("one-shot card uses cannot-read sentence",
                toolsPhone.contains("SafetyNet.WebDraft.CANNOT_READ"));
        String browser = browserSource();
        assertTrue("click uses WebDraft", browser.contains("webDraftOf(t)"));
        assertTrue("Enter uses WebDraft", browser.contains("webEnter.quotedOnCard()"));
        assertTrue("reread uses WebDraft", browser.contains("webDraftOf(t).boundText()"));
        assertFalse("click does not prefer focused draft over message",
                browser.contains("if (draft.isEmpty()) draft = t.optString(\"message\""));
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
        assertFalse("guardAction does not spend a stored confirm", src.contains("SafetyNet.spendStoredApproval"));
        assertTrue("oldNet uses ruleMaySkip", src.contains("SafetyNet.ruleMaySkip"));
        assertTrue("oldNet passes allowListed into stillAsk", src.contains("allowListed"));
        assertFalse("guard does not return early on the never-ask list",
                src.contains("if (!already && !ruleRun() && Guard.listed(svc, \"allow\""));
        String browser = browserSource();
        assertTrue("browser click uses chatAsk", browser.contains("SafetyNet.chatAsk"));
        assertTrue("browser chat card has no Always", browser.contains("chatLine("));
        assertFalse("browser approve does not spend a stored confirm",
                browser.contains("SafetyNet.spendStoredApproval"));
        assertTrue("browser Enter uses enterIsMessage", browser.contains("SafetyNet.enterIsMessage"));
        assertTrue("tap uses genericSubmitSilent", src.contains("SafetyNet.genericSubmitSilent(label, scr)"));
        assertTrue("browser click uses genericSubmitSilent", browser.contains("SafetyNet.genericSubmitSilent(label, page)"));
        assertTrue("browser Enter uses genericSubmitSilent",
                browser.contains("SafetyNet.genericSubmitSilent(sendLabel, page)"));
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
