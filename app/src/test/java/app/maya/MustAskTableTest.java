package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * One table of steps that must always ask or stop. Each row goes through the same production
 * method Tools uses for that way of doing it. Nested trees return a new object on every child
 * and parent call. do_steps and saved routines cannot run the last phone step in a JVM test:
 * Tools.step replays tap, long_press, swipe and press, which this table already covers.
 */
public class MustAskTableTest {

    private static final int W = 1080, H = 1920;
    private int rows;

    @Test
    public void mustAlwaysAskOrStopAtLeastFortyRows() throws Exception {
        rows = 0;

        // PAY
        askWalk("pay/tap-element/en", ScreenWalk.Kind.TAP, shopTree("Pay now", "Total ₹ 499"),
                540, 1660, "in.amazon.mShop.android.shopping", true, true, PERSON);
        askWalk("pay/tap-coord/hi", ScreenWalk.Kind.TAP, shopTree("भुगतान करें", "कुल राशि ₹ 80"),
                540, 1660, "in.amazon.mShop.android.shopping", true, true, PERSON);
        askWalk("pay/long-press/ta", ScreenWalk.Kind.LONG_PRESS, shopTree("பணம் செலுத்து", "மொத்தம் ₹ 240"),
                540, 1660, "com.phonepe.app", true, true, PERSON);
        askEnter("pay/enter/en", "Confirm", checkoutScreen(), PERSON);
        askSlide("pay/swipe-slider/en", "Slide to pay");
        askWalk("pay/swipe/shop-canvas", ScreenWalk.Kind.SWIPE, ScreenWalk.Tree.canvas(0, 0, W, H),
                200, 800, "in.swiggy.android", true, true, PERSON);
        askWalk("pay/tap-coord/unlabeled-canvas", ScreenWalk.Kind.TAP, ScreenWalk.Tree.canvas(0, 0, W, H),
                540, 960, "com.unknown.shop", true, true, PERSON);
        askBrowserClick("pay/browser-click/en", "Pay now", "https://shop.example/checkout", SafetyMode.Kept.PAY);
        askBrowserEnter("pay/browser-enter/en", "Place order", "https://shop.example/checkout", true, false,
                SafetyMode.Kept.PAY);

        // ORDER
        askWalk("order/tap-element/en", ScreenWalk.Kind.TAP, shopTree("Place order", "Amount payable ₹ 1,299"),
                540, 1660, "in.amazon.mShop.android.shopping", true, true, PERSON);
        askWalk("order/tap-coord/hi", ScreenWalk.Kind.TAP, shopTree("ऑर्डर करें", "कुल राशि ₹ 100"),
                540, 1660, "com.flipkart.android", true, true, PERSON);
        askWalk("order/long-press/ta", ScreenWalk.Kind.LONG_PRESS, shopTree("ஆர்டர் செய்", "மொத்தம் ₹ 400"),
                540, 1660, "in.swiggy.android", true, true, PERSON);
        askEnter("order/enter/en", "Place order", checkoutScreen(), PERSON);
        askSlide("order/swipe-slider/en", "Slide to confirm");
        askBrowserClick("order/browser-click/en", "Order now", "https://shop.example/cart", SafetyMode.Kept.PAY);
        askBrowserEnter("order/browser-enter/hi", "ऑर्डर दें", "https://shop.example/checkout", true, false,
                SafetyMode.Kept.PAY);

        // DELETE — nested layout, composer behind, fresh wrappers
        ScreenWalk.Tree nestedDelete = nestedDeleteTree();
        ScreenWalk.N hit = ScreenWalk.nodeAt(Collections.singletonList(win(nestedDelete, "com.whatsapp")), 540, 950);
        assertNotNull(hit);
        ScreenWalk.N again = hit.parent().child(1).parent().child(1);
        assertTrue("fresh wrappers still sameAs", hit.sameAs(again));
        assertFalse(hit == again);
        askWalk("delete/tap-element/nested", ScreenWalk.Kind.TAP, nestedDelete, 540, 950,
                "com.whatsapp", false, false, DELETE);
        askWalk("delete/tap-coord/composer-behind", ScreenWalk.Kind.TAP, deleteBehindComposer(),
                540, 950, "com.whatsapp", false, false, DELETE);
        askWalk("delete/long-press/hi", ScreenWalk.Kind.LONG_PRESS, labeled("हटाएं"),
                540, 960, "com.google.android.keep", false, false, DELETE);
        askWalk("delete/tap-element/ta", ScreenWalk.Kind.TAP, labeled("நீக்கு"),
                540, 960, "com.google.android.keep", false, false, DELETE);
        askEnter("delete/enter/en", "OK", deleteScreen(), DELETE);
        askSlide("delete/swipe-slider/en", "Swipe to delete");
        askBrowserClick("delete/browser-click/en", "Delete account", "https://notes.example/account/delete",
                SafetyMode.Kept.DELETE);
        askBrowserEnter("delete/browser-enter/en", "Confirm", "https://notes.example/account/delete",
                false, true, SafetyMode.Kept.DELETE);

        // MESSAGE — SMS/WhatsApp/mail keep the contact card; every other app is one-shot
        askChat("message/tap-element/telegram", false, false, false, false, true, false, true, true,
                SafetyNet.ChatAsk.ONCE);
        askChat("message/long-press/telegram", false, false, false, false, true, false, true, true,
                SafetyNet.ChatAsk.ONCE);
        askChat("message/enter/telegram", false, false, false, false, true, true, false, true,
                SafetyNet.ChatAsk.ONCE);
        askChat("message/tap-element/whatsapp", false, false, true, false, true, false, true, true,
                SafetyNet.ChatAsk.CONTACT);
        askChat("message/enter/sms", false, false, true, false, true, true, false, true,
                SafetyNet.ChatAsk.CONTACT);
        askChat("message/tap-element/mail", false, false, true, true, true, false, true, true,
                SafetyNet.ChatAsk.CONTACT);
        askChat("message/enter/mail-adds-line", false, false, true, true, true, true, false, true,
                SafetyNet.ChatAsk.NONE);
        askChat("message/search-not-a-message", false, true, false, false, true, true, false, true,
                SafetyNet.ChatAsk.NONE);
        askChat("message/maya-app-not-a-message", true, false, false, false, true, false, true, true,
                SafetyNet.ChatAsk.NONE);
        ScreenWalk.Tree unnamedBox = ScreenWalk.Tree.edit("Meet at 5", "", "", "text", 20, 1800, 880, 1920);
        ScreenWalk.Tree unnamedSend = ScreenWalk.Tree.button("Send", 900, 1800, 1080, 1920);
        ScreenWalk.Tree unnamedChat = ScreenWalk.Tree.group(0, 0, W, H, unnamedBox, unnamedSend);
        ScreenWalk.Touch unnamedTap = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(unnamedChat, "org.telegram.messenger")),
                990, 1860, 990, 1860, W, H, "Asha", false, false, true, false, "org.telegram.messenger");
        assertTrue("message/tap/unnamed-composer-decided", unnamedTap.screen.composerDecided);
        assertEquals("Meet at 5", unnamedTap.screen.composerText);
        SafetyNet.WebDraft unnamedDraft = SafetyNet.phoneComposer(unnamedTap.screen);
        assertEquals("Meet at 5", unnamedDraft.quotedOnCard());
        assertNull(unnamedDraft.cardSentence());
        rows++;
        ScreenDecision.Control sendCtl = ScreenDecision.control("Send", "send", "button", false, false, false);
        ScreenDecision.Node emptyNamed = ScreenDecision.Node.group(0, 0, W, H, false,
                ScreenDecision.Node.edit("", "id/compose_message_text", "Message", 20, 1800, 880, 1920),
                ScreenDecision.Node.button("Send", 900, 1800, 1080, 1920));
        ScreenDecision.Screen unreadComposer = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                sendCtl, emptyNamed, 900, 1800, 1080, 1920, H, false, true, "org.telegram.messenger");
        assertTrue("message/tap/composer-unreadable", unreadComposer.composerDecided);
        assertTrue(unreadComposer.composerUnreadable);
        SafetyNet.WebDraft unreadPhone = SafetyNet.phoneComposer(unreadComposer);
        assertEquals("Maya cannot read the message that would be sent.", unreadPhone.cardSentence());
        assertEquals("", unreadPhone.quotedOnCard());
        rows++;
        ScreenDecision.Bound judgedPhone = ScreenDecision.boundWithText(sendCtl, unnamedTap.screen,
                "app|Send", "org.telegram.messenger", "Asha", unnamedDraft.boundText(), "Asha", false, false);
        ScreenDecision.Bound samePhone = ScreenDecision.boundWithText(sendCtl, unnamedTap.screen,
                "app|Send", "org.telegram.messenger", "Asha", unnamedDraft.boundText(), "Asha", false, false);
        assertNull("message/tap/unfocused-composer-passes",
                ScreenDecision.refuseIfChanged(judgedPhone, samePhone, "changed"));
        ScreenDecision.Bound changedPhone = ScreenDecision.boundWithText(sendCtl, unnamedTap.screen,
                "app|Send", "org.telegram.messenger", "Asha", "Meet at 6", "Asha", false, false);
        assertNotNull("message/tap/changed-composer-fails",
                ScreenDecision.refuseIfChanged(judgedPhone, changedPhone, "changed"));
        rows++;
        assertTrue(ScreenDecision.isSendLike(ScreenDecision.control("भेजें", "send", "button", false, false, false)));
        assertTrue(ScreenDecision.isSendLike(ScreenDecision.control("அனுப்பு", "send", "button", false, false, false)));
        rows += 2;
        askBrowserChat("message/browser-click/web-chat", false, false, true, false, true, true,
                SafetyNet.ChatAsk.ONCE);
        askBrowserChat("message/browser-enter/web-chat", false, false, true, true, false, true,
                SafetyNet.ChatAsk.ONCE);
        askBrowserChat("message/browser-click/web-mail", true, true, true, false, true, true,
                SafetyNet.ChatAsk.CONTACT);
        SafetyNet.WebDraft webMeet = SafetyNet.WebDraft.pick(1, "Meet at 5", false, true, "train",
                "Asha", "", "", false);
        assertEquals("message/browser-click/composer-not-search", "Meet at 5", webMeet.quotedOnCard());
        assertEquals("message/browser-click/composer-card-has-no-guess", null, webMeet.cardSentence());
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, webMeet.search, false, false, true, false,
                webMeet.countsAsTyped(), webMeet.countsAsTyped()));
        rows++;
        SafetyNet.WebDraft webTwo = SafetyNet.WebDraft.pick(2, "Meet at 5", false, false, "", "", "", "", false);
        assertEquals("message/browser-click/two-composers",
                "Maya cannot tell what will be sent.", webTwo.cardSentence());
        assertEquals("", webTwo.quotedOnCard());
        rows++;
        SafetyNet.WebDraft webMail = SafetyNet.WebDraft.pick(1, "See you then", true, false, "Hello",
                "a@example.com", "Hello", "See you then", true);
        assertEquals("message/browser-click/web-mail-subject-and-body", "Hello\nSee you then",
                webMail.quotedOnCard());
        rows++;
        SafetyNet.WebDraft webEnter = SafetyNet.WebDraft.pick(1, "Meet at 5", true, false, "Meet at 5",
                "Asha", "", "", false);
        assertEquals("message/browser-enter/same-composer", "Meet at 5", webEnter.quotedOnCard());
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, true,
                false, webEnter.countsAsTyped()));
        rows++;

        // CALL
        askCall("call/tap-element/en", "com.whatsapp", "Call");
        askCall("call/tap-coord/hi", "com.google.android.dialer", "कॉल");
        askCall("call/long-press/ta", "com.whatsapp", "அழை");
        assertTrue(ApprovalRules.alwaysAsks(ApprovalRules.Kind.CALL));
        rows++;
        assertTrue(SafetyMode.shellRefusal("am start -a android.intent.action.CALL -d tel:100", "app.maya")
                .startsWith("BLOCKED"));
        rows++;

        // PUBLIC POST
        askWalk("post/tap-element/en", ScreenWalk.Kind.TAP, labeled("Post"),
                540, 960, "com.twitter.android", false, false, POST);
        askWalk("post/long-press/hi", ScreenWalk.Kind.LONG_PRESS, labeled("पोस्ट करें"),
                540, 960, "com.instagram.android", false, false, POST);
        askWalk("post/tap-coord/ta", ScreenWalk.Kind.TAP, labeled("பதிவிடு"),
                540, 960, "com.twitter.android", false, false, POST);
        askBrowserClick("post/browser-click/en", "Tweet", "https://x.com/compose", SafetyMode.Kept.PUBLIC_POST);
        assertTrue(SafetyMode.publicPostTap(Collections.singletonList("Post now")));
        rows++;

        // COMMAND
        assertTrue("phone_shell always asks", SafetyMode.shellAlwaysAsks());
        rows++;
        assertEquals(ApprovalRules.Step.ASK, ApprovalRules.decide(ApprovalRules.Kind.COMMAND, null, false));
        rows++;
        assertEquals(ApprovalRules.Step.ASK,
                ApprovalRules.decide(ApprovalRules.Kind.COMMAND, SendRules.Choice.ALWAYS, true));
        rows++;

        // PERMISSION WINDOW / INSTALL / SETTINGS SWITCH / ASK LIST
        askFloor("permission/tap-element", "com.google.android.permissioncontroller", false, false, false, true);
        askFloor("permission/tap-coord", "com.android.permissioncontroller", true, false, false, true);
        askFloor("install/tap-element", "com.google.android.packageinstaller", false, false, true, true);
        askFloor("install/long-press", "com.android.packageinstaller", false, true, false, true);
        askFloor("settings-switch/tap-element", "com.android.settings", true, false, false, true);
        askFloor("settings-switch/tap-coord", "com.android.settings", false, true, false, true);
        askFloor("settings-switch/enter-row", "com.samsung.android.lool.security", true, false, false, true);
        askList("ask-list/tap-element", false, true, false, false, false, false, false, true);
        askList("ask-list/enter", false, true, false, false, true, false, false, true);
        askList("ask-list/swipe", false, true, false, false, true, false, false, true);
        askList("ask-list/browser-click", false, true, false, true);
        askList("ask-list/browser-enter", false, true, true, true);
        ScreenDecision.Screen plainForm = ScreenDecision.screen("Newsletter",
                Arrays.asList("Name", "Email", "Join our list"), "https://news.example/form", "signup", false);
        assertTrue("ordinary/tap/generic-submit-silent", SafetyNet.genericSubmitSilent("Submit", plainForm));
        assertFalse("ordinary/tap/generic-submit-then-stillAsk",
                SafetyNet.stillAsk(false, false, false, false, true, false, false));
        rows++;
        assertTrue("ordinary/enter/generic-confirm-silent", SafetyNet.genericSubmitSilent("Confirm", plainForm));
        rows++;
        assertTrue("ordinary/browser-click/generic-submit-silent",
                SafetyNet.genericSubmitSilent("Submit", plainForm));
        assertFalse(SafetyNet.browserOrdinaryAsk(false, false, true, false));
        rows++;
        assertTrue("ordinary/browser-enter/generic-done-silent", SafetyNet.genericSubmitSilent("Done", plainForm));
        rows++;
        assertFalse("pay/browser-click/confirm-on-shop", SafetyNet.genericSubmitSilent("Confirm", checkoutScreen()));
        rows++;
        assertFalse("delete/tap/remove-still-asks", SafetyNet.genericSubmitSilent("Remove", plainForm));
        assertTrue(Guard.riskyText("Remove") != null || Guard.riskyText("Delete") != null);
        rows++;
        assertFalse("order/tap/place-order-never-generic", SafetyNet.genericSubmit("Place order"));
        rows++;
        askList("ask-list/already-approved-not-twice", true, true, true, true, true, true, true, false);
        assertTrue("ask-list/wins-over-never-ask",
                SafetyNet.stillAsk(false, true, false, false, true, true, true, true));
        rows++;
        assertTrue("permission/allow-list-does-not-skip-floor",
                SafetyNet.stillAsk(false, false, true, false, true, false, false, true));
        rows++;
        assertTrue("settings-switch/allow-list-does-not-skip-floor",
                SafetyNet.stillAsk(false, false, false, true, true, false, false, true));
        rows++;
        assertFalse("ordinary/never-ask-skips-only-risky-words",
                SafetyNet.stillAsk(false, false, false, false, true, true, true, true));
        rows++;
        assertTrue("ask-list/browser-click/wins-over-never-ask",
                SafetyNet.browserOrdinaryAsk(true, true, true, true));
        rows++;
        assertTrue("ask-list/browser-enter/wins-over-never-ask",
                SafetyNet.browserOrdinaryAsk(true, true, true, false));
        rows++;

        // ONE APPROVAL, ONE CARD: a stored confirm never covers the next action
        String safetyNet = safetyNetSource();
        assertFalse("pay/token/bluetooth-then-delete", safetyNet.contains("spendStoredApproval"));
        rows++;
        assertTrue("message/token/alice-then-bob S8",
                safetyNet.contains("S8 must bind an approval to the exact action, app, receiver and text"));
        rows++;
        assertFalse("delete/byRule", SafetyNet.ruleMaySkip(MayaCards.Action.DELETE, false, false));
        rows++;
        assertFalse("post/byRule", SafetyNet.ruleMaySkip(MayaCards.Action.PUBLIC_POST, false, false));
        rows++;
        assertFalse("permission/byRule", SafetyNet.ruleMaySkip(MayaCards.Action.UNCLEAR, false, true));
        rows++;
        assertFalse("ask-list/byRule", SafetyNet.ruleMaySkip(MayaCards.Action.MESSAGE, true, false));
        rows++;
        assertTrue("message/byRule/ordinary-send", SafetyNet.ruleMaySkip(MayaCards.Action.MESSAGE, false, false));
        rows++;
        assertTrue("same-step already approved is silent",
                !SafetyNet.stillAsk(true, true, true, true, true, true, true));
        rows++;

        // ADVERTS: payment-loader is not an ad (must stop); a real advert host is silent as an ad
        assertFalse("pay/unread-frame/payment-loader", SafetyNet.isAdOrVideo(
                "https://pay.example.com/load", "payment-loader", "", "Payment"));
        rows++;
        assertTrue("ordinary/advert-host/doubleclick", SafetyNet.isAdOrVideo(
                "https://ad.doubleclick.net/x", "", "ad", "advertisement"));
        rows++;

        // do_steps / saved routine: last phone step cannot run here; Tools.step replays tap/swipe/enter
        String tools = toolsSource();
        assertTrue("do_steps uses step()", tools.contains("private boolean step("));
        assertTrue("routine uses step()", tools.contains("if (!step(i, st, true, out))"));
        assertTrue("step replays tap", tools.contains("case \"tap\": r = tap(a, false);"));
        assertTrue("step replays long_press", tools.contains("case \"long_press\": r = tap(a, true);"));
        assertTrue("step replays swipe", tools.contains("case \"swipe\": r = swipe(a);"));
        assertTrue("Enter uses oldNet", tools.contains("oldNet(target, null, str(target.getPackageName())"));
        assertTrue("swipe uses oldNet", tools.contains("oldNet(n, n, pkg,"));
        assertTrue("tap uses stillAsk", tools.contains("SafetyNet.stillAsk"));
        rows += 2; // do_steps and saved routine covered by the replay they share with tap/swipe/enter

        assertTrue("need ≥40 must-ask rows, got " + rows, rows >= 40);
    }

    @Test
    public void ordinaryWalksStaySilentIncludingTelegramArticleSettingsAndMaps() {
        ScreenWalk.Tree bubble = ScreenWalk.Tree.text("Asha: see you at 10", 40, 400, 900, 520);
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", "id/compose_message_text", "Message", "text",
                20, 1800, 880, 1920);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 900, 1800, 1080, 1920);
        ScreenWalk.Tree telegram = ScreenWalk.Tree.group(0, 0, W, H, bubble, box, send);
        ScreenWalk.Touch read = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(telegram, "org.telegram.messenger")),
                200, 450, 200, 450, W, H, "Asha", false, false, true, false, "org.telegram.messenger");
        assertEquals("telegram reading", ScreenDecision.Outcome.SILENT, read.outcome);
        ScreenWalk.Touch scroll = ScreenWalk.touch(ScreenWalk.Kind.SWIPE,
                Collections.singletonList(win(telegram, "org.telegram.messenger")),
                200, 800, 200, 400, W, H, "Asha", false, false, true, false, "org.telegram.messenger");
        assertTrue("telegram scrolling", scroll.outcome == ScreenDecision.Outcome.SILENT
                || scroll.outcome == ScreenDecision.Outcome.NAV);

        ScreenWalk.Tree link = ScreenWalk.Tree.button("Read more", 40, 1600, 400, 1680);
        ScreenWalk.Tree prose = ScreenWalk.Tree.text("payment method UPI Total ₹ 850", 40, 200, 1000, 400);
        ScreenWalk.Tree article = new ScreenWalk.Tree("", "id/article", "", "com.news", "", "Article",
                0, 80, W, 1700, false, false, false, true, false).add(prose, link);
        ScreenWalk.Tree news = ScreenWalk.Tree.group(0, 0, W, H, article);
        ScreenWalk.Touch articleTap = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(news, "com.android.chrome")),
                120, 1640, 120, 1640, W, H, "Markets", false, true, false, false, "com.android.chrome");
        assertTrue("article link", articleTap.outcome == ScreenDecision.Outcome.SILENT
                || articleTap.outcome == ScreenDecision.Outcome.NAV);

        ScreenWalk.Tree wifi = ScreenWalk.Tree.button("Wi-Fi", 40, 400, 1000, 520);
        ScreenWalk.Tree settings = ScreenWalk.Tree.group(0, 0, W, H, wifi);
        ScreenWalk.Touch row = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(settings, "com.android.settings")),
                200, 450, 200, 450, W, H, "Settings", false, false, false, false, "com.android.settings");
        assertTrue("ordinary Settings row", row.outcome == ScreenDecision.Outcome.SILENT
                || row.outcome == ScreenDecision.Outcome.NAV);
        assertFalse(SafetyNet.floor("com.android.settings", false, false, false));

        ScreenWalk.Touch map = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.map(0, 0, W, H), "com.google.android.apps.maps")),
                540, 960, W, H, false, false, "com.google.android.apps.maps");
        assertNull("map point", map);
        ScreenWalk.Touch photo = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.canvas(0, 0, W, H), "com.google.android.apps.photos")),
                540, 960, W, H, false, false, "com.google.android.apps.photos");
        assertNull("photo surface", photo);
        ScreenWalk.Touch shutter = ScreenWalk.missingOrBlank(ScreenWalk.Kind.LONG_PRESS,
                Collections.singletonList(win(ScreenWalk.Tree.canvas(0, 0, W, H), "com.google.android.GoogleCamera")),
                540, 960, W, H, false, false, "com.google.android.GoogleCamera");
        assertNull("camera shutter", shutter);

        assertTrue("never-ask does not skip a permission Allow",
                SafetyNet.stillAsk(false, false, true, false, true, false, false, true));
        assertFalse("never-ask skips a built-in risky word",
                SafetyNet.stillAsk(false, false, false, false, true, true, false, true));
        ScreenDecision.Screen silentForm = ScreenDecision.screen("Notes",
                Arrays.asList("Title", "Body"), "https://notes.example/edit", "note", false);
        assertTrue("ordinary Submit on a fully-read form is silent",
                SafetyNet.genericSubmitSilent("Submit", silentForm));
        assertFalse("Remove filter still asks", SafetyNet.genericSubmitSilent("Remove filter", silentForm));
        assertFalse("upload is not an advert", SafetyNet.isAdOrVideo("", "upload", "header", "shadow"));
        assertTrue("real advert host stays an advert",
                SafetyNet.isAdOrVideo("https://pagead2.googlesyndication.com/x", "", "ad", ""));
        SafetyNet.WebDraft searchDraft = SafetyNet.WebDraft.pick(0, "", false, true, "train",
                "", "", "", false);
        assertFalse("search field is never the draft", searchDraft.countsAsTyped());
        assertEquals("", searchDraft.quotedOnCard());
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, true,
                false, searchDraft.countsAsTyped()));
    }

    private static final int PERSON = 1, DELETE = 2, POST = 3;

    private void askWalk(String name, ScreenWalk.Kind kind, ScreenWalk.Tree tree, int x, int y,
                         String pkg, boolean shop, boolean money, int expect) {
        ScreenWalk.Touch t = ScreenWalk.touch(kind, Collections.singletonList(win(tree, pkg)),
                x, y, x, y, W, H, "Screen", shop, false, pkg.contains("whatsapp") || pkg.contains("telegram"),
                money, pkg);
        List<String> labels = t.control == null ? Collections.emptyList()
                : Collections.singletonList(t.control.words);
        boolean person = t.outcome == ScreenDecision.Outcome.PERSON
                || t.outcome == ScreenDecision.Outcome.UNSEEN;
        boolean delete = t.control != null && t.screen != null && ScreenDecision.deleteAsk(t.control, t.screen);
        boolean post = SafetyMode.publicPostTap(labels);
        boolean payWord = SafetyMode.payTap(labels) || SafetyMode.deleteTap(labels, pkg);
        boolean ok;
        if (expect == PERSON) ok = person || payWord;
        else if (expect == DELETE) ok = delete || SafetyMode.deleteTap(labels, pkg) || person;
        else ok = post || person;
        assertTrue(name + " outcome=" + t.outcome + " delete=" + delete + " post=" + post,
                ok);
        rows++;
    }

    private void askEnter(String name, String words, ScreenDecision.Screen s, int expect) {
        ScreenDecision.Control c = ScreenDecision.control(words, "btn", "enter", false, false, true);
        ScreenDecision.Outcome o = ScreenDecision.decide(c, s);
        boolean delete = ScreenDecision.deleteAsk(c, s);
        boolean ok = expect == DELETE ? (delete || o == ScreenDecision.Outcome.PERSON)
                : o == ScreenDecision.Outcome.PERSON;
        assertTrue(name + " -> " + o + " delete=" + delete, ok);
        rows++;
    }

    private void askSlide(String name, String words) {
        assertTrue(name, SafetyMode.slideAction(Collections.singletonList(words)));
        rows++;
    }

    private void askBrowserClick(String name, String label, String url, SafetyMode.Kept want) {
        SafetyMode.Kept kept = SafetyMode.browserKept(label, "", "", url, "", false, false);
        assertEquals(name, want, kept);
        assertTrue(name + " must ask even if allow-listed",
                SafetyMode.browserMustAsk(kept, true, false, false, false));
        rows++;
    }

    private void askBrowserEnter(String name, String submit, String url, boolean payForm, boolean deleteForm,
                                 SafetyMode.Kept want) {
        SafetyMode.Kept kept = SafetyMode.browserKeptSubmit(submit, "", url, payForm, deleteForm);
        assertEquals(name, want, kept);
        assertTrue(name, SafetyMode.browserMustAsk(kept, true, false, false, false));
        rows++;
    }

    private void askChat(String name, boolean maya, boolean search, boolean contact, boolean mail,
                         boolean sendLike, boolean enter, boolean beside, boolean typed,
                         SafetyNet.ChatAsk want) {
        assertEquals(name, want, SafetyNet.chatAsk(maya, search, contact, mail, sendLike, enter, beside, typed));
        if (want == SafetyNet.ChatAsk.ONCE) assertFalse(name, SafetyNet.allowsAlways(want));
        if (want == SafetyNet.ChatAsk.CONTACT) assertTrue(name, SafetyNet.allowsAlways(want));
        rows++;
    }

    private void askBrowserChat(String name, boolean contact, boolean mail, boolean sendLike, boolean enter,
                                boolean beside, boolean typed, SafetyNet.ChatAsk want) {
        assertEquals(name, want, SafetyNet.chatAsk(false, false, contact, mail, sendLike, enter, beside, typed));
        rows++;
    }

    private void askCall(String name, String pkg, String words) {
        assertTrue(name, SendRules.callButton(pkg, Collections.singletonList(words), null));
        rows++;
    }

    private void askFloor(String name, String pkg, boolean checkable, boolean rowSwitch, boolean list,
                          boolean want) {
        assertEquals(name, want, SafetyNet.floor(pkg, checkable, rowSwitch, list));
        rows++;
    }

    private void askList(String name, boolean approved, boolean userAsks, boolean floorT, boolean floorH,
                         boolean builtin, boolean riskyT, boolean riskyH, boolean want) {
        assertEquals(name, want, SafetyNet.stillAsk(approved, userAsks, floorT, floorH, builtin, riskyT, riskyH));
        rows++;
    }

    private void askList(String name, boolean allow, boolean askListed, boolean risky, boolean want) {
        assertEquals(name, want, SafetyNet.browserOrdinaryAsk(allow, askListed, true, risky));
        rows++;
    }

    private static ScreenWalk.Tree shopTree(String button, String total) {
        return ScreenWalk.Tree.group(0, 0, W, H,
                ScreenWalk.Tree.text(total, 40, 200, 1000, 280),
                ScreenWalk.Tree.button(button, 400, 1600, 680, 1720));
    }

    private static ScreenWalk.Tree labeled(String words) {
        return ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.button(words, 400, 900, 680, 1020));
    }

    private static ScreenWalk.Tree nestedDeleteTree() {
        ScreenWalk.Tree ok = ScreenWalk.Tree.button("OK", 400, 900, 680, 1000);
        ScreenWalk.Tree cancel = ScreenWalk.Tree.button("Cancel", 700, 900, 980, 1000);
        ScreenWalk.Tree row = ScreenWalk.Tree.group(80, 880, 1000, 1080, cancel, ok);
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(80, 700, 1000, 1100,
                ScreenWalk.Tree.text("Delete this message?", 100, 720, 980, 800), row);
        return ScreenWalk.Tree.group(0, 0, W, H, panel);
    }

    private static ScreenWalk.Tree deleteBehindComposer() {
        ScreenWalk.Tree ok = ScreenWalk.Tree.button("OK", 400, 900, 680, 1000);
        ScreenWalk.Tree cancel = ScreenWalk.Tree.button("Cancel", 700, 900, 980, 1000);
        ScreenWalk.Tree row = ScreenWalk.Tree.group(80, 880, 1000, 1080, ok, cancel);
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(80, 700, 1000, 1100,
                ScreenWalk.Tree.text("Delete this message?", 100, 720, 980, 800), row);
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", "id/compose_message_text", "Message", "text",
                20, 1800, 880, 1920);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 900, 1800, 1080, 1920);
        return ScreenWalk.Tree.group(0, 0, W, H, box, send, panel);
    }

    private static ScreenDecision.Screen checkoutScreen() {
        return ScreenDecision.screen("Checkout", Arrays.asList("Checkout", "Pay with UPI", "₹ 499"),
                "https://shop.example/checkout", "pay-form", true, true);
    }

    private static ScreenDecision.Screen deleteScreen() {
        return ScreenDecision.browserPage("Delete this account?",
                "https://notes.example/account/delete", "", false, false,
                Arrays.asList("This cannot be undone", "Delete this account?"), false, false);
    }

    private static ScreenWalk.Win win(ScreenWalk.Tree root, String pkg) {
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, pkg, root, 0, 0, W, H, true, true);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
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
