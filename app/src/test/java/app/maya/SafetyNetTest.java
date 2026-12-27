package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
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
    public void genericSubmitWordsAskAgainOnOrdinaryForm() throws Exception {
        assertNotNull("Submit", Guard.riskyText("Submit"));
        assertNotNull("Confirm", Guard.riskyText("Confirm"));
        assertNotNull("Hindi confirm", Guard.riskyText("पुष्टि करें"));
        assertNull("Tamil உறுதி is not a Buddy risky whole-label", Guard.riskyText("உறுதி"));
        assertTrue("Submit asks", SafetyNet.stillAsk(false, false, false, false, true, true, false));
        assertTrue("Confirm asks on the web", SafetyNet.browserOrdinaryAsk(false, false, true, true));
        assertNull("Done is not on Buddy's risky list", Guard.riskyText("Done"));
        assertFalse("Done stays ordinary", SafetyNet.browserOrdinaryAsk(false, false, true, false));
        assertNotNull("place order still asks", Guard.riskyText("Place order"));
        assertNotNull("remove still asks", Guard.riskyText("Remove"));
        assertNotNull(Guard.riskyText("Delete"));
        assertNotNull(Guard.riskyText("Block"));
        assertNotNull(Guard.riskyText("Report"));
        assertNotNull(Guard.riskyText("Sign out"));
        assertNotNull(Guard.riskyText("Subscribe"));
        String src = safetyNetSource();
        assertFalse("genericSubmit is gone", src.contains("genericSubmitSilent") || src.contains("GENERIC_SUBMIT"));
        String tools = toolsSource();
        String browser = browserSource();
        assertFalse(tools.contains("genericSubmitSilent"));
        assertFalse(browser.contains("genericSubmitSilent"));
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
        assertTrue("adservice.google.com", SafetyNet.adOrVideoHost("adservice.google.com"));
        assertTrue("adservice.google.co.uk", SafetyNet.adOrVideoHost("adservice.google.co.uk"));
        assertTrue("adservice.google.de", SafetyNet.adOrVideoHost("adservice.google.de"));
        assertTrue("pagead.adservice.google.com", SafetyNet.adOrVideoHost("pagead.adservice.google.com"));
        assertFalse("lookalike adservice.google.evil.example",
                SafetyNet.adOrVideoHost("adservice.google.evil.example"));
        assertFalse("lookalike is not an advert frame",
                SafetyNet.isAdOrVideo("https://adservice.google.evil.example/frame", "", "", ""));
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
    public void publicPostAndMessageCardsUseComposerDraftOrSaySo() {
        assertEquals("no box chosen and nothing proves the focused one: say so, never guess",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(null, "hello test"));
        assertEquals("the only box to write in, proven by the caller",
                "hello test", SafetyNet.cardDraft(null, "hello test", true));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(null, "trains", true, "search"));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(null, null));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(null, "  "));
        ScreenDecision.Screen two = new ScreenDecision.Screen("Feed", "", "", "", false, true, false, false, false, false,
                false, false, ScreenDecision.Place.ORDINARY, false, false, true, false,
                false, true, true, false, false, false, false, false,
                "one", true, false, true);
        assertEquals("two boxes must not show a guess", SafetyNet.WebDraft.CANNOT_TELL,
                SafetyNet.cardDraft(two, "hello test"));
        ScreenDecision.Screen unread = new ScreenDecision.Screen("Feed", "", "", "", false, true, false, false, false, false,
                false, false, ScreenDecision.Place.ORDINARY, false, false, true, false,
                false, true, true, false, false, false, false, false,
                "", true, true, false);
        assertEquals("unread composer without proving focus is that box cannot use focused words",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, "hello test"));
        assertEquals("focused words only when the focused field is that composer",
                "hello test", SafetyNet.cardDraft(unread, "hello test", true));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, null));
        assertEquals("a focused search box is never the post",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, "trains", true, "search"));
        assertEquals("a focused To box is never the message",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, "a@example.com", true, "recipient"));
        assertEquals("a focused Subject box is never the message",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, "Hello", true, "subject"));
        assertEquals("a focused address box is never the post",
                SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unread, "12 Main St", false, "address"));
        ScreenDecision.Screen unreadBox = new ScreenDecision.Screen("Feed", "", "", "", false, true, false, false, false, false,
                false, false, ScreenDecision.Place.ORDINARY, false, false, true, false,
                false, true, true, false, false, false, false, false,
                "", true, true, false, 40, 400, 1040, 700);
        assertTrue(SafetyNet.focusedIsComposer(unreadBox, 40, 400, 1040, 700, false));
        assertTrue("the same node is that composer", SafetyNet.focusedIsComposer(unreadBox, 0, 0, 0, 0, true));
        assertFalse("a search box with other bounds is not the composer",
                SafetyNet.focusedIsComposer(unreadBox, 40, 80, 1040, 160, false));
        assertEquals("hello test", SafetyNet.cardDraft(unreadBox, "hello test",
                SafetyNet.focusedIsComposer(unreadBox, 40, 400, 1040, 700, false)));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraft(unreadBox, "search here",
                SafetyNet.focusedIsComposer(unreadBox, 40, 80, 1040, 160, false), "search"));
        ScreenDecision.Screen one = new ScreenDecision.Screen("Feed", "", "", "", false, true, false, false, false, false,
                false, false, ScreenDecision.Place.ORDINARY, false, false, true, false,
                false, true, true, false, false, false, false, false,
                "hello test", true, false, false);
        assertEquals("hello test", SafetyNet.cardDraft(one, null));
        assertEquals(SafetyNet.WebDraft.CANNOT_READ, SafetyNet.cardDraftLine(null));
        assertEquals(SafetyNet.WebDraft.CANNOT_TELL, SafetyNet.cardDraftLine(SafetyNet.WebDraft.CANNOT_TELL));
        assertEquals("\u201chello test\u201d", SafetyNet.cardDraftLine("hello test"));
    }

    @Test
    public void toolsReallyCallsStillAskOnTapEnterAndSwipe() throws Exception {
        String src = toolsSource();
        assertTrue("guard uses SafetyNet.stillAsk", src.contains("SafetyNet.stillAsk"));
        assertTrue("oldNet helper", src.contains("private String oldNet("));
        assertTrue("Enter uses oldNet", src.contains("oldNet(target, null, str(target.getPackageName())"));
        assertTrue("swipe uses oldNet", src.contains("oldNet(n, n, pkg,"));
        assertTrue("ordinary NAV continues to old net",
                src.contains("if (payOut == ScreenDecision.Outcome.NAV && !nameless && !vague) return null;"));
        assertTrue("a button with no name asks before NAV or ordinary lets it go",
                src.contains("if (nameless && kind == ApprovalRules.Kind.OTHER) return namelessCard("));
        assertTrue("OK, Next or Submit asks while words wait", src.contains("&& ApprovalRules.vagueGo(labels) && wordsWait();") && src.contains("!writing && !SafetyNet.mayaApp(pkg)")
                && src.contains("if (vague && kind == ApprovalRules.Kind.OTHER) {"));
        assertTrue("filled boxes are compared again before the press", src.contains("(pkg == null ? \"\" : pkg) + mark,"));
        String gate = src.substring(src.indexOf("private String mayaGate("), src.indexOf("private ScreenDecision.Screen screenFor("));
        assertFalse("every tap card in the gate checks for other filled boxes", gate.contains("composerCardDraft("));
        assertFalse("a card never names a button by the words beside it", gate.contains("Guard.buttonLabel("));
        assertTrue(src.contains("final String own = Guard.ownLabel(target);") && src.contains("in -> tapCard(own, in);"));
        assertTrue(guardSource().contains("return n == null ? null : rawButtonLabel(n);"));
        assertTrue("ordinary GO continues to old net",
                src.contains("return null; // ordinary: ask list, floor, risky words still run"));
        assertTrue("approved card is not asked twice", src.contains("return r == null ? \"\" : r;"));
        assertTrue("reviewer stays out after ordinary",
                src.contains("Smart-mode reviewer and Buddy's longer questions stay out"));
        assertTrue("mayaGate uses chatAsk", src.contains("SafetyNet.chatAsk"));
        assertTrue("one-shot chat card", src.contains("chatOnceCard("));
        String once = src.substring(src.indexOf("private String chatOnceCard("), src.indexOf("private String namelessCard("));
        assertTrue("an unclear press is never approved by a notification rule",
                once.contains("guardAction(what, line, quoted, !unclear, false, false)"));
        String noName = src.substring(src.indexOf("private String namelessCard("), src.indexOf("private String chatOnceLine("));
        assertTrue("an unclear press is not said to send", once.contains("String what = unclear ? \"Tap \"")
                && once.contains("may + \" \" + SafetyNet.unclearStatus(shown)") && noName.contains("SafetyNet.unclearStatus(shown)"));
        assertTrue("nor is a button with no name", noName.contains("status ? \"\" : shown, false, false, false)"));
        assertEquals("both chat cards know whether the press was unclear", 2,
                gate.split("pressDraft\\(scr, target, hit, labels, enter\\), unclear\\)", -1).length - 1);
        assertFalse(gate.contains("chatOnceCard(label, titleOnScreen(), pressDraft(scr, target, hit, labels, enter));"));
        assertTrue("only a sending card may approve itself", src.contains("String answer = ask(summary, send, what);"));
        assertFalse("guardAction does not spend a stored confirm", src.contains("SafetyNet.spendStoredApproval"));
        assertTrue("oldNet uses ruleMaySkip", src.contains("SafetyNet.ruleMaySkip"));
        assertTrue("oldNet passes allowListed into stillAsk", src.contains("allowListed"));
        assertFalse("guard does not return early on the never-ask list",
                src.contains("if (!already && !ruleRun() && Guard.listed(svc, \"allow\""));
        String browser = browserSource();
        assertTrue("browser click uses chatAsk", browser.contains("SafetyNet.chatAsk"));
        assertTrue("the click goes where the button is after the card",
                browser.contains("lookAgainBrowser(key, ref, bound, t, approved ? t.optString(\"eid\") : null);"));
        assertTrue("a new element that reads the same is not the approved one",
                browser.contains("if (approved != null && !approved.equals(t.optString(\"eid\"))) return PAGE_CHANGED;"));
        assertTrue("a box to write in is bound as before",
                src.contains("(!enter && !writing && (ApprovalRules.vagueGo(pressed)"));
        assertTrue("an unclear send asks despite a saved Always",
                src.contains("contactCard(ch, titleOnScreen(), false, unclear)")
                        && src.contains("if (saveWho != null && !oneShot && SendRules.alwaysCounts(ch)) {")
                        && src.contains("SendRules.options(ch, vague || oneShot)"));
        assertTrue("the phone presses what was judged",
                src.contains("!samePress(hit, Guard.nodeAt(windows(), x, y))) return SCREEN_CHANGED_TAP;"));
        assertTrue("a web button with no name counts as Send while words wait",
                browser.contains("boolean unclear = t.optInt(\"unsent\") > 0 && (t.optBoolean(\"nameless\") || vague(t));")
                        && browser.contains("boolean sendLike = unclear || Guard.sendsText(label)"));
        assertTrue("its card says may, not that the words are what goes",
                browser.contains("R.string.maya_nameless_card : R.string.maya_vague_card"));
        assertTrue(browser.contains("SafetyNet.unclearStatus(web.cardSentence())")
                && browser.contains("approve(!unclear ? \"Send a message\""));
        assertTrue("browser chat card has no Always", browser.contains("chatLine("));
        assertFalse("browser approve does not spend a stored confirm",
                browser.contains("SafetyNet.spendStoredApproval"));
        assertTrue("browser Enter uses enterIsMessage", browser.contains("SafetyNet.enterIsMessage"));
        assertFalse("tap no longer silences generic submit", src.contains("genericSubmitSilent"));
        assertFalse("browser click no longer silences generic submit", browser.contains("genericSubmitSilent"));
        assertFalse("browser Enter no longer silences generic submit", browser.contains("genericSubmitSilent"));
    }

    private static String browserSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/BrowserTools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/BrowserTools.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static String guardSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Guard.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Guard.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static String toolsSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/Tools.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    private static String safetyNetSource() throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/SafetyNet.java");
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/SafetyNet.java");
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}
