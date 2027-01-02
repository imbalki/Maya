package app.maya;

import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Post-Approve settle, single-window ScreenSnap, compose-box selection, browser send/pay/delete card text,
 * privacy-safe diff logging, and Bubble card-fold rules.
 */
public class ApproveOneCardTest {

    // ------------------------------------------------------------ test node / window stubs

    private static final class StubNode extends AccessibilityNodeInfo {
        String pkg;
        String cls = "android.view.View";
        String viewId;
        String text;
        String desc;
        String hint;
        boolean visible = true;
        boolean enabled = true;
        boolean editable;
        boolean focused;
        boolean clickable;
        boolean scrollable;
        boolean showingHint;
        StubNode parent;
        StubNode inputFocus;
        final List<StubNode> children = new ArrayList<>();

        StubNode add(StubNode child) {
            child.parent = this;
            if (child.pkg == null) child.pkg = this.pkg;
            children.add(child);
            return this;
        }

        @Override public CharSequence getPackageName() { return pkg; }
        @Override public CharSequence getClassName() { return cls; }
        @Override public String getViewIdResourceName() { return viewId; }
        @Override public CharSequence getText() { return text; }
        @Override public CharSequence getContentDescription() { return desc; }
        @Override public CharSequence getHintText() { return hint; }
        @Override public boolean isVisibleToUser() { return visible; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public boolean isEditable() { return editable; }
        @Override public boolean isFocused() { return focused; }
        @Override public boolean isClickable() { return clickable; }
        @Override public boolean isScrollable() { return scrollable; }
        @Override public boolean isShowingHintText() { return showingHint; }
        @Override public AccessibilityNodeInfo getParent() { return parent; }
        @Override public int getChildCount() { return children.size(); }
        @Override public AccessibilityNodeInfo getChild(int index) { return children.get(index); }
        @Override public boolean refresh() { return true; }
        @Override public AccessibilityNodeInfo findFocus(int focus) {
            return focus == AccessibilityNodeInfo.FOCUS_INPUT ? inputFocus : null;
        }
    }

    private static Tools.SnapWin win(int type, int layer, boolean active, String title, AccessibilityNodeInfo root) {
        return new Tools.SnapWin(type, layer, active, title, root);
    }

    private static StubNode editBox(String pkg, String viewId, String text, boolean focused) {
        StubNode n = new StubNode();
        n.pkg = pkg;
        n.cls = "android.widget.EditText";
        n.viewId = viewId;
        n.text = text;
        n.editable = true;
        n.focused = focused;
        return n;
    }

    private static StubNode chromeRoot(String pageTitle, String urlText, boolean urlFocused, StubNode... pageNodes) {
        String pkg = "com.android.chrome";
        StubNode root = new StubNode();
        root.pkg = pkg;
        root.cls = "android.widget.FrameLayout";

        StubNode urlBar = editBox(pkg, "com.android.chrome:id/url_bar", urlText, urlFocused);
        root.add(urlBar);

        StubNode web = new StubNode();
        web.pkg = pkg;
        web.cls = Settle.WEB;
        web.text = pageTitle;
        for (StubNode p : pageNodes) web.add(p);
        root.add(web);

        // Chrome's root.findFocus(FOCUS_INPUT) returns the non-editable WebView (or the url_bar when focused).
        root.inputFocus = urlFocused ? urlBar : web;
        return root;
    }

    // ------------------------------------------------------------ 1. settleAfterApprove

    @Test
    public void mayaWindowStillInFrontFirstThenSettledMeansOneCardOnePress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);
        StubNode pageInput = editBox("com.android.chrome", null, "hello alice", false);
        StubNode root = chromeRoot("Alice", "127.0.0.1:18991", false, pageInput);

        Tools.SnapWin mayaOverlayActive = win(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, 3, true, "Maya", null);
        Tools.SnapWin mayaOverlayFolded = win(AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, 3, false, "Maya", null);
        Tools.SnapWin systemBar = win(AccessibilityWindowInfo.TYPE_SYSTEM, 2, false, "Status bar", null);
        Tools.SnapWin ime = win(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 1, false, "Gboard", null);
        Tools.SnapWin chromeInactive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, false, "Chrome", root);
        Tools.SnapWin chromeActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", root);

        AtomicInteger step = new AtomicInteger();
        AtomicLong now = new AtomicLong(1000);
        Tools.ApproveCheck check = Tools.settleAfterApprove(
                before,
                () -> {
                    int n = step.getAndIncrement();
                    if (n == 0) {
                        // First reading: Maya's overlay is still in front and Chrome is inactive.
                        return Tools.readSnap(
                                Arrays.asList(mayaOverlayActive, systemBar, ime, chromeInactive),
                                "app.maya", true, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    // Readings 2 and 3 (100 ms apart): Maya folded, Chrome active and identical.
                    return Tools.readSnap(
                            Arrays.asList(mayaOverlayFolded, systemBar, ime, chromeActive),
                            "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                },
                () -> null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(3, step.get());
        assertEquals("settled in 200 ms", 1200, now.get());
        assertTrue(before.same(check.after));
    }

    @Test
    public void pageTextChangedWhileCardIsUpCausesSecondCardNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);
        Guard.ScreenSnap changed = new Guard.ScreenSnap("com.android.chrome", "Alice", "send 500 instead",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);

        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck check = Tools.settleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, changed),
                () -> null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        String log = before.diffLog(check.after);
        assertTrue(log.contains("text=yes"));
        assertTrue(log.contains("title=no"));
        assertTrue(log.contains("app=no"));
        assertFalse(log.contains("Alice"));
        assertFalse(log.contains("hello alice"));
        assertFalse(log.contains("send 500"));
        assertFalse(log.contains("chrome"));
    }

    @Test
    public void receiverOrPageTitleChangedWhileCardIsUpCausesSecondCardNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false);
        Guard.ScreenSnap bob = new Guard.ScreenSnap("com.whatsapp", "Bob", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false);

        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck check = Tools.settleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, bob),
                () -> null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        String log = before.diffLog(check.after);
        assertTrue(log.contains("title=yes"));
        assertTrue(log.contains("text=no"));
        assertFalse(log.contains("Alice"));
        assertFalse(log.contains("Bob"));
        assertFalse(log.contains("whatsapp"));
    }

    @Test
    public void unreadableAfterYesNeverCountsAsSameAndReturnsAppGoneWithNoCardOrPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false);
        Guard.ScreenSnap unreadable = Guard.ScreenSnap.unreadable("Tap \u201cSend\u201d");
        assertFalse("unreadable is never same with readable", before.same(unreadable));
        assertFalse("unreadable is never same with unreadable", unreadable.same(Guard.ScreenSnap.unreadable("Tap \u201cSend\u201d")));

        // Target app window with null root -> unreadable -> APP_GONE (no card for an unreadable screen, no press).
        Tools.SnapWin brokenApp = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "WhatsApp", null);
        Tools.SnapWin launcherBehind = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, false, "Home",
                editBox("com.launcher", null, "", false));

        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck check = Tools.settleAfterApprove(
                before,
                () -> Tools.readSnap(Arrays.asList(brokenApp, launcherBehind), "app.maya", false, false,
                        "Tap \u201cSend\u201d", p -> false),
                () -> null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.APP_GONE, check.outcome);
        assertFalse(check.after.readable);
        assertEquals(Tools.APPROVE_SETTLE_MAX_MS, now.get());
        assertTrue(before.diffLog(check.after).contains("afterReadable=no"));
    }

    @Test
    public void stopDuringWaitPressesNothingAndDoesNotReask() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);
        AtomicInteger reads = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.settleAfterApprove(
                before,
                () -> {
                    reads.incrementAndGet();
                    return new Tools.SnapRead(false, before);
                },
                () -> reads.get() >= 1 ? "The user tapped Stop." : null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.STOPPED, check.outcome);
        assertEquals("The user tapped Stop.", check.stopReason);
        assertEquals(1, reads.get());
    }

    @Test
    public void screenSnapIgnoresMayaWindowKeyboardAndSystemWindows() {
        StubNode waRoot = new StubNode();
        waRoot.pkg = "com.whatsapp";
        StubNode entry = editBox("com.whatsapp", "com.whatsapp:id/entry", "on my way", true);
        waRoot.add(entry);
        waRoot.inputFocus = entry;

        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";
        Tools.SnapWin mayaApp = win(AccessibilityWindowInfo.TYPE_APPLICATION, 4, false, "Maya", mayaRoot);
        Tools.SnapWin sysWin = win(AccessibilityWindowInfo.TYPE_SYSTEM, 3, false, "Status bar", null);
        Tools.SnapWin kbWin = win(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 2, false, "Gboard", null);
        Tools.SnapWin waWin = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Alice", waRoot);

        Tools.SnapRead read = Tools.readSnap(Arrays.asList(mayaApp, sysWin, kbWin, waWin),
                "app.maya", false, false, "Tap \u201cSend\u201d", p -> false);
        assertFalse(read.mayaInFront);
        assertTrue(read.snap.readable);
        assertEquals("com.whatsapp", read.snap.app);
        assertEquals("Alice", read.snap.title);
        assertFalse(read.snap.pageTitle);
        assertEquals("on my way", read.snap.text);
        assertEquals(Boolean.FALSE, read.snap.attach);
    }

    // ------------------------------------------------------------ 2. two editable boxes & address bar only

    @Test
    public void twoEditableBoxesPageBoxAndAddressBarReadsPageBoxOnly() {
        // Case A: 1 page input + Chrome's address bar (2 editable boxes total), unfocused after keyboard closed.
        StubNode pageMsg = editBox("com.android.chrome", null, "hello alice", false);
        StubNode attLabel = new StubNode();
        attLabel.pkg = "com.android.chrome";
        attLabel.text = "Attached: photo.jpg";
        StubNode root = chromeRoot("Alice", "127.0.0.1:18991/chat", false, pageMsg, attLabel);

        AccessibilityNodeInfo found = Tools.findComposeInput(root, true);
        assertSame(pageMsg, found);
        assertEquals("hello alice", Tools.draftFrom(found));
        Tools.AttachSeen att = Tools.composeAttachFrom(found);
        assertEquals(Boolean.TRUE, att.present);
        assertEquals("Attached: photo.jpg", att.name);

        // Even if the browser address bar holds focus, draft/composeAttach ignores it and reads the page box.
        StubNode rootUrlFocused = chromeRoot("Alice", "127.0.0.1:18991/chat", true, pageMsg);
        assertSame(pageMsg, Tools.findComposeInput(rootUrlFocused, true));
    }

    @Test
    public void twoPageEditableBoxesPicksFocusedOrReturnsNullWhenAmbiguous() {
        StubNode boxTo = editBox("com.android.chrome", null, "Alice", false);
        StubNode boxMsg = editBox("com.android.chrome", null, "hello alice", true);
        StubNode rootFocused = chromeRoot("Compose", "127.0.0.1:18991", false, boxTo, boxMsg);
        assertSame("focused page box wins over unfocused sibling", boxMsg, Tools.findComposeInput(rootFocused, true));

        // Neither page box focused -> ambiguous -> returns null (never guesses or falls back to address bar).
        boxMsg.focused = false;
        assertNull(Tools.findComposeInput(rootFocused, true));
    }

    @Test
    public void addressBarOnlyReturnsNullAndNeverQuotesUrlOnSendPayOrDelete() {
        StubNode payDelRoot = chromeRoot("Pay & Delete", "127.0.0.1:18987/pay_del.html", false);
        assertNull(Tools.findComposeInput(payDelRoot, true));
        assertNull(Tools.draftFrom(Tools.findComposeInput(payDelRoot, true)));

        // Even with focus in the address bar, compose input is null.
        StubNode payDelFocusedBar = chromeRoot("Pay & Delete", "127.0.0.1:18987/pay_del.html", true);
        assertNull(Tools.findComposeInput(payDelFocusedBar, true));

        Tools.SnapWin chromeWin = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", payDelRoot);
        Tools.SnapRead payRead = Tools.readSnap(Collections.singletonList(chromeWin),
                "app.maya", false, false, "Tap \u201cPay Rs 100\u201d", "com.android.chrome"::equals);
        assertTrue(payRead.snap.readable);
        assertNull("pay snap has no URL bar text", payRead.snap.text);

        String payCard = Tools.detailCardText("Tap \u201cPay Rs 100\u201d in Chrome", payRead.snap.text,
                d -> "\u201c" + d + "\u201d", (b, d) -> b + ":\n" + d);
        assertEquals("Tap \u201cPay Rs 100\u201d in Chrome", payCard);
        assertFalse(payCard.contains("127.0.0.1"));

        String deleteCard = Tools.detailCardText("Tap \u201cDelete\u201d in Chrome", payRead.snap.text,
                d -> "\u201c" + d + "\u201d", (b, d) -> b + ":\n" + d);
        assertEquals("Tap \u201cDelete\u201d in Chrome", deleteCard);
        assertFalse(deleteCard.contains("127.0.0.1"));

        // Send button pressed when text cannot be read -> says so in plain words.
        String sendCard = Tools.sendCardText("Chrome", payRead.snap, null);
        assertEquals("Chrome\nPage: Pay & Delete\nMaya can't see who this goes to\nMaya can't read the text\nMaya can't tell if something is attached",
                sendCard);
        assertFalse(sendCard.contains("127.0.0.1"));
    }

    // ------------------------------------------------------------ 3. browser page title card format

    @Test
    public void browserPageTitleIsShownAsPageAndStillSaysCannotSeeWhoItGoesTo() {
        Guard.ScreenSnap browserAlice = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);
        assertEquals("Chrome\nPage: Alice\nMaya can't see who this goes to\n\u201chello alice\u201d",
                Tools.sendCardText("Chrome", browserAlice, "\u201chello alice\u201d"));

        // When browser title equals app name ("Chrome"), omit "Page: Chrome" and still warn about receiver.
        Guard.ScreenSnap browserGeneric = new Guard.ScreenSnap("com.android.chrome", "Chrome", "hello",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true);
        assertEquals("Chrome\nMaya can't see who this goes to\n\u201chello\u201d",
                Tools.sendCardText("Chrome", browserGeneric, "\u201chello\u201d"));
    }

    @Test
    public void diffLogUsesYesNoOnlyWithNoPrivateTextOrNames() {
        Guard.ScreenSnap a = new Guard.ScreenSnap("com.example.secret", "Secret Receiver", "Secret draft text",
                "Tap \u201cSend\u201d", Boolean.TRUE, "secret_file.pdf", true, false);
        Guard.ScreenSnap b = new Guard.ScreenSnap("com.other.app", "Other Person", "Different draft",
                "Tap \u201cPay\u201d", Boolean.FALSE, null, true, false);
        String log = a.diffLog(b);
        assertEquals("snap_diff beforeReadable=yes afterReadable=yes app=yes title=yes text=yes button=yes attach=yes attachName=yes",
                log);
        for (String secret : new String[]{"secret", "Secret", "Receiver", "Other", "Person", "draft", "Send", "Pay", "pdf", "example"}) {
            assertFalse("log must not leak: " + secret, log.contains(secret));
        }
    }

    // ------------------------------------------------------------ 4. Bubble card fold & owner chat preservation

    @Test
    public void timeoutFoldsOnlyAWindowOpenedByTheCard() {
        Bubble.CardFold fold = new Bubble.CardFold();
        // Card opens folded bubble -> timeout folds it.
        fold.cardRequestedOpen(false, true, false);
        assertTrue(fold.openedByCard);
        assertTrue(fold.shouldFoldOnCancel(false, false));
        fold.collapsed();
        assertFalse(fold.expanded);
        assertFalse(fold.openedByCard);

        // Card arrives while locked -> unlocked -> timeout folds it.
        fold.cardRequestedOpen(false, false, true);
        fold.unlocked(false, true, true);
        assertTrue(fold.shouldFoldOnCancel(false, false));
    }

    @Test
    public void ownersOpenChatTypedTextAndNextWaitingCardAreNeverLostOrClosed() {
        // Owner already had chat open -> card shows -> timeout does NOT fold.
        Bubble.CardFold owner = new Bubble.CardFold();
        owner.ownerOpened();
        owner.cardRequestedOpen(true, true, false);
        assertFalse("owner's open chat stays on timeout", owner.shouldFoldOnCancel(false, false));
        assertFalse("owner's open chat stays on Deny", owner.shouldFoldOnAnswer(false, false, false, false));
        assertTrue("Approve folds so Maya can press the app behind", owner.shouldFoldOnAnswer(true, true, false, false));

        // Card opened the window, then owner started typing -> timeout does NOT fold.
        Bubble.CardFold typing = new Bubble.CardFold();
        typing.cardRequestedOpen(false, true, false);
        assertFalse("typed text is not closed on timeout", typing.shouldFoldOnCancel(false, true));
        typing.ownerInteracted();
        assertFalse("owner interaction keeps chat open on timeout", typing.shouldFoldOnCancel(false, false));

        // Card 1 opened the window, Card 2 is waiting next:
        // - timeout/cancel never closes Card 2
        // - non-press card (settings, copy, picture, question) shows Card 2 at once without folding
        // - approved press card folds EVEN WHEN Card 2 waits (Card 2 is held until press finishes/stops/re-asks/times out)
        Bubble.CardFold queued = new Bubble.CardFold();
        queued.cardRequestedOpen(false, true, false);
        assertFalse("next waiting card stays on timeout", queued.shouldFoldOnCancel(true, false));
        assertFalse("non-press card shows next card at once", queued.shouldFoldOnAnswer(true, false, true, false));
        assertTrue("approved press card folds even when another card waits",
                queued.shouldFoldOnAnswer(true, true, true, false));
        // Once Card 2 also times out with nothing left, the window opened by Card 1 folds.
        assertTrue("folds after last card times out", queued.shouldFoldOnCancel(false, false));
    }

    @Test
    public void twoCardsWaitingHoldsCardBUntilPressStopReaskOrThreeSecondTimeout() {
        Bubble.CardFold fold = new Bubble.CardFold();
        fold.cardRequestedOpen(false, true, false);

        // Card A (press card) approved while Card B is queued: fold now and hold Card B.
        fold.startPressHold("card-A", null, 1000L);
        assertTrue(fold.shouldFoldOnAnswer(true, true, true, false));
        assertTrue(fold.holdingForPress(1500L));
        // Another card C arriving during A's press stays queued behind the hold.
        assertFalse("unrelated card C queues during A's press", fold.showNowOrQueue(null, 1500L));
        assertFalse("other card's re-ask queues during A's press", fold.showNowOrQueue("card-other", 1500L));

        // A finishes pressing (or is stopped / app gone) -> release clears hold so Card B shows immediately.
        assertFalse("wrong id does not clear hold", fold.releasePressHold("card-other"));
        assertTrue("A's release clears hold for Card B", fold.releasePressHold("card-A"));
        assertFalse(fold.holdingForPress(1600L));
        assertTrue(fold.showNowOrQueue(null, 1600L));

        // A needs its own re-ask -> A's re-ask shows FIRST ahead of queued Card B.
        fold.startPressHold("card-A", null, 2000L);
        assertTrue("A's re-ask takes priority ahead of B", fold.showNowOrQueue("card-A", 2400L));
        assertFalse("hold cleared when A's re-ask takes over", fold.holdingForPress(2400L));

        // B is never lost if A takes longer than the 10 s safety net without releasing
        // (and stays held through worst-case return + settle + press).
        assertEquals(10_000L, Bubble.PRESS_HOLD_MS);
        assertTrue("PRESS_HOLD_MS must exceed return + settle",
                Bubble.PRESS_HOLD_MS > Tools.APPROVE_RETURN_MAX_MS + Tools.APPROVE_SETTLE_MAX_MS);
        fold.startPressHold("card-A2", null, 5000L);
        assertTrue("still held through worst-case return + settle",
                fold.holdingForPress(5000L + Tools.APPROVE_RETURN_MAX_MS + Tools.APPROVE_SETTLE_MAX_MS));
        assertTrue(fold.holdingForPress(5000L + Bubble.PRESS_HOLD_MS - 1));
        assertFalse("hold expires at 10 s safety net so B is never lost", fold.holdingForPress(5000L + Bubble.PRESS_HOLD_MS));
        assertTrue(fold.showNowOrQueue(null, 5000L + Bubble.PRESS_HOLD_MS));

        // Stopping an outside session releases its press hold immediately.
        fold.startPressHold("card-out", "outside-1", 9000L);
        assertTrue(fold.releasePressHoldForKey("outside-1"));
        assertFalse(fold.holdingForPress(9100L));
    }

    private static JSONObject toolResult(String text) throws Exception {
        return new JSONObject().put("content",
                new JSONArray().put(new JSONObject().put("type", "text").put("text", text)));
    }

    @Test
    public void launcherSteadyReturnsAppGoneNoCardNoPressAndNotCountedAsDenied() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        Guard.ScreenSnap launcher = new Guard.ScreenSnap("com.google.android.apps.nexuslauncher", "Home", null,
                "Tap \u201cSend\u201d", null, null, true, false, false);

        // Owner had pressed Home before answering the overlay card: launcher steadily in front -> APP_GONE, 0 moves.
        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, false, launcher),
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.APP_GONE, check.outcome);
        assertEquals("never moves Maya when launcher is in front", 0, moves.get());
        assertEquals("returns after steady-other threshold", Tools.APPROVE_OTHER_STEADY_MS, now.get());

        // Check the text returned to the AI: explains approval + app gone, tells AI to re-open, never BLOCKED/denial.
        String msg = Tools.appGoneAnswer("Chrome");
        assertTrue(msg.startsWith("Not pressed."));
        assertTrue(msg.contains("The user approved"));
        assertTrue(msg.contains("Chrome is no longer on the screen"));
        assertTrue(msg.contains("Open Chrome again"));
        assertTrue(msg.contains("Maya will ask the user again"));
        String low = msg.toLowerCase(Locale.ROOT);
        assertFalse("must not contain BLOCKED", low.contains("blocked"));
        assertFalse("must not sound denied", low.contains("denied") || low.contains("did not approve") || low.contains("don't retry"));
        assertTrue(Tools.appGoneAnswer(null).contains("the app is no longer on the screen"));

        // Chat step note matches the short line requested.
        assertEquals("Chrome was no longer open. Maya opens it again and asks once more.",
                Tools.appGoneStepNote("Chrome"));
        assertEquals("The app was no longer open. Maya opens it again and asks once more.",
                Tools.appGoneStepNote("   "));

        // Not counted as denied, failed, or a TapMemory failure; earlier yes is not kept for the new press.
        assertFalse("notDone must be false so the step is not marked failed/refused", Tools.notDone(toolResult(msg)));
        assertTrue("fresh screen is still sent with the answer", FreshScreen.wanted("tap", msg, false, true));
        assertEquals(PlainWords.Say.SCREEN_CHANGED, PlainWords.step("tap", "Tapping \u201cSend\u201d", msg).say);
        assertFalse("earlier yes is never kept for the new press",
                Guard.takeApproval(Guard.Must.SEND, true, "hello alice", false));
        assertFalse("not on Guard's denied list",
                Guard.neverApplies("send hello alice", "Send", null, Collections.emptyList(), "com.android.chrome", null));

        // Verify guardAction's APP_GONE path releases the held card, calls stepWorked (no retry penalty),
        // logs the chat step note, does not show another card, and that resumeApp/RESUME_USED are removed.
        String toolsSrc = TestFiles.read("src/main/java/app/maya/Tools.java");
        int appGoneAt = toolsSrc.indexOf("if (check.outcome == ApproveOutcome.APP_GONE)");
        int reaskAt = toolsSrc.indexOf("if (check.outcome == ApproveOutcome.REASK)", appGoneAt);
        assertTrue("APP_GONE handled in guardAction", appGoneAt > 0 && reaskAt > appGoneAt);
        String appGoneBlock = toolsSrc.substring(appGoneAt, reaskAt);
        assertTrue("resets retry counter", appGoneBlock.contains("stepWorked()"));
        assertTrue("adds short line to chat steps", appGoneBlock.contains("noteInChat(") && appGoneBlock.contains("appGoneStepNote("));
        assertTrue("releases held second card", appGoneBlock.contains("releasePressHold()"));
        assertTrue("returns appGoneAnswer to AI", appGoneBlock.contains("return appGoneAnswer("));
        assertFalse("no recursive card on APP_GONE", appGoneBlock.contains("guardAction("));
        assertFalse("never writes Guard denied list", appGoneBlock.contains("keepNever"));
        assertFalse("never stores earlier yes", appGoneBlock.contains("Guard.approved"));

        assertFalse("resumeApp removed", toolsSrc.contains("resumeApp"));
        assertFalse("resumeAppIntent removed", toolsSrc.contains("resumeAppIntent"));
        assertFalse("RESUME_APP_FLAGS removed", toolsSrc.contains("RESUME_APP_FLAGS"));
        assertFalse("RESUME_USED removed", toolsSrc.contains("RESUME_USED"));
    }

    @Test
    public void yesFromMayaChatHomeAndSavedScreensMovesMayaToBack() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        StubNode pageInput = editBox("com.android.chrome", null, "hello alice", false);
        StubNode chromeRoot = chromeRoot("Alice", "127.0.0.1:18991", false, pageInput);
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";
        Guard.ScreenSnap launcher = new Guard.ScreenSnap("com.android.launcher", "Home", null,
                "Tap \u201cSend\u201d", null, null, true, false, false);

        Tools.SnapWin chromeActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", chromeRoot);

        // 1. Maya's chat screen in front -> moveMayaToBack once -> Chrome back at 1.0 s -> PRESS.
        Tools.SnapWin mayaChat = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Maya", mayaRoot);
        AtomicInteger chatMoves = new AtomicInteger();
        AtomicLong chatNow = new AtomicLong(0);
        Tools.ApproveCheck fromChat = Tools.returnAndSettleAfterApprove(
                before,
                () -> chatNow.get() < 1000
                        ? Tools.readSnap(Collections.singletonList(mayaChat),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals)
                        : Tools.readSnap(Collections.singletonList(chromeActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals),
                () -> { chatMoves.incrementAndGet(); return true; },
                () -> null,
                chatNow::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                chatNow::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, fromChat.outcome);
        assertEquals("moved Maya chat to back once", 1, chatMoves.get());
        assertEquals("1000 ms return + 100 ms settle", 1100L, chatNow.get());

        // 2. Maya's Home screen in front -> moveMayaToBack once -> launcher stays steadily in front -> APP_GONE (no card, no press).
        Tools.SnapWin mayaHome = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Home", mayaRoot);
        AtomicInteger homeMoves = new AtomicInteger();
        AtomicLong homeNow = new AtomicLong(0);
        Tools.ApproveCheck fromHomeLauncher = Tools.returnAndSettleAfterApprove(
                before,
                () -> homeNow.get() == 0
                        ? Tools.readSnap(Collections.singletonList(mayaHome),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals)
                        : new Tools.SnapRead(false, false, true, false, launcher),
                () -> { homeMoves.incrementAndGet(); return true; },
                () -> null,
                homeNow::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                homeNow::addAndGet);
        assertEquals(Tools.ApproveOutcome.APP_GONE, fromHomeLauncher.outcome);
        assertEquals("moved Maya Home to back once", 1, homeMoves.get());
        assertEquals("100 ms switch + 600 ms steady launcher", 700L, homeNow.get());

        // 3. Maya's Saved screen in front -> moveMayaToBack once -> brief 300 ms launcher flash then Chrome -> PRESS.
        Tools.SnapWin mayaSaved = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Saved", mayaRoot);
        AtomicInteger savedMoves = new AtomicInteger();
        AtomicLong savedNow = new AtomicLong(0);
        Tools.ApproveCheck fromSaved = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = savedNow.get();
                    if (t == 0) {
                        return Tools.readSnap(Collections.singletonList(mayaSaved),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    if (t <= 400) return new Tools.SnapRead(false, false, true, false, launcher); // 300 ms transient flash
                    return Tools.readSnap(Collections.singletonList(chromeActive),
                            "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                },
                () -> { savedMoves.incrementAndGet(); return true; },
                () -> null,
                savedNow::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                savedNow::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, fromSaved.outcome);
        assertEquals("moved Maya Saved to back once", 1, savedMoves.get());
        assertEquals("transient launcher must not abort before 600 ms", 600L, savedNow.get());

        // 4. Maya's Saved screen in front -> moveMayaToBack once -> launcher steadily in front -> APP_GONE.
        AtomicInteger savedGoneMoves = new AtomicInteger();
        AtomicLong savedGoneNow = new AtomicLong(0);
        Tools.ApproveCheck fromSavedLauncher = Tools.returnAndSettleAfterApprove(
                before,
                () -> savedGoneNow.get() == 0
                        ? Tools.readSnap(Collections.singletonList(mayaSaved),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals)
                        : new Tools.SnapRead(false, false, true, false, launcher),
                () -> { savedGoneMoves.incrementAndGet(); return true; },
                () -> null,
                savedGoneNow::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                savedGoneNow::addAndGet);
        assertEquals(Tools.ApproveOutcome.APP_GONE, fromSavedLauncher.outcome);
        assertEquals(1, savedGoneMoves.get());
        assertEquals(700L, savedGoneNow.get());
    }

    @Test
    public void unreadableForTwoPointFourSecondsThenSameScreenPressesOnceWithNoSecondCard() throws Exception {
        assertEquals(5000L, Tools.APPROVE_RETURN_MAX_MS);
        assertEquals(600L, Tools.APPROVE_OTHER_STEADY_MS);
        assertEquals(1200L, Tools.APPROVE_SETTLE_MAX_MS);

        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        StubNode pageInput = editBox("com.android.chrome", null, "hello alice", false);
        StubNode chromeRoot = chromeRoot("Alice", "127.0.0.1:18991", false, pageInput);
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";

        Tools.SnapWin mayaActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Maya", mayaRoot);
        Tools.SnapWin chromeNotReadable = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", null);
        Tools.SnapWin chromeActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", chromeRoot);

        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t == 0) {
                        return Tools.readSnap(Collections.singletonList(mayaActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    if (t < 1200) {
                        // In between Maya and Chrome: window list shows no readable app at all.
                        return Tools.readSnap(Collections.emptyList(),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    if (t < 2400) {
                        // Chrome in front, window root not readable yet until 2.4 s.
                        return Tools.readSnap(Collections.singletonList(chromeNotReadable),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    return Tools.readSnap(Collections.singletonList(chromeActive),
                            "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                },
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(1, moves.get());
        assertFalse(check.afterReturn);
        assertEquals("2400 ms return + 100 ms settle, ends at once when readable", 2500L, now.get());
        assertTrue(before.same(check.after));
    }

    @Test
    public void unreadableForWholeReturnWaitReturnsAppGoneWithNoCardAndNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";
        Tools.SnapWin mayaActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Maya", mayaRoot);

        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() == 0
                        ? Tools.readSnap(Collections.singletonList(mayaActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals)
                        : Tools.readSnap(Collections.emptyList(),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals),
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.APP_GONE, check.outcome);
        assertEquals(1, moves.get());
        assertFalse(check.after.readable);
        assertEquals(Tools.APPROVE_RETURN_MAX_MS, now.get());
    }

    @Test
    public void stopDuringLongReturnWaitPressesNothingAndDoesNotReask() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);

        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() == 0
                        ? new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button))
                        : new Tools.SnapRead(false, false, false, false, Guard.ScreenSnap.unreadable(before.button)),
                () -> { moves.incrementAndGet(); return true; },
                () -> now.get() >= 2000 ? "The user tapped Stop." : null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.STOPPED, check.outcome);
        assertEquals("The user tapped Stop.", check.stopReason);
        assertEquals(1, moves.get());
        assertEquals("ends at once on Stop during the 5 s return wait", 2000L, now.get());
    }

    @Test
    public void appBackAfterReturnAndChangedReasksOnceWithNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        Guard.ScreenSnap changed = new Guard.ScreenSnap("com.android.chrome", "Alice", "send 500 instead",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);

        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t == 0) return new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button));
                    if (t < 2400) return new Tools.SnapRead(false, false, false, false, Guard.ScreenSnap.unreadable(before.button));
                    return new Tools.SnapRead(false, false, true, false, changed);
                },
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        assertEquals(1, moves.get());
        assertTrue(check.afterReturn);
        assertTrue(check.after.readable);
        assertEquals(before.app, check.after.app);
        assertFalse(before.same(check.after));
        assertEquals(2500L, now.get());

        // Re-ask card after returning to a changed screen says in one short line that the app's screen changed.
        String noted = Tools.withReaskNote("WhatsApp\nAlice\n\u201chi\u201d", Tools.RETURN_CHANGED_NOTE);
        assertEquals("The app's screen changed.\nWhatsApp\nAlice\n\u201chi\u201d", noted);

        // Approving that new card while the right app is in front settles and presses directly with 0 moves.
        AtomicInteger reaskMoves = new AtomicInteger();
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck reaskApproved = Tools.returnAndSettleAfterApprove(
                changed,
                () -> new Tools.SnapRead(false, false, true, false, changed),
                () -> { reaskMoves.incrementAndGet(); return true; },
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, reaskApproved.outcome);
        assertEquals("yes on re-ask card over the right app needs no return", 0, reaskMoves.get());
    }

    @Test
    public void telegramInFrontOfCardsAppReturnsAppGoneWithNoCardAndNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);
        Guard.ScreenSnap telegram = new Guard.ScreenSnap("org.telegram.messenger", "Bob", "yo",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);

        // Telegram steadily in front of WhatsApp -> no moveMayaToBack, no card for Telegram, no press -> APP_GONE.
        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck stayedOnTelegram = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, false, telegram),
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);
        assertEquals(Tools.ApproveOutcome.APP_GONE, stayedOnTelegram.outcome);
        assertEquals(0, moves.get());
        assertEquals(Tools.APPROVE_OTHER_STEADY_MS, now.get());
        assertEquals("org.telegram.messenger", stayedOnTelegram.after.app);

        // One transient reading of Telegram (100 ms) followed by WhatsApp -> still settles and presses once.
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck transientTelegram = Tools.returnAndSettleAfterApprove(
                before,
                () -> now2.get() == 0
                        ? new Tools.SnapRead(false, false, true, false, telegram)
                        : new Tools.SnapRead(false, false, true, false, before),
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, transientTelegram.outcome);
        assertEquals(0, moves.get());
    }

    @Test
    public void notificationShadeAndSplitScreenReturnAppGoneWithoutMovingApps() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        AtomicInteger returnCalls = new AtomicInteger();

        // Notification shade over Chrome: targetActive=false -> no move, APP_GONE (no card, no press).
        AtomicLong now1 = new AtomicLong(0);
        Tools.ApproveCheck shade = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, false, false, before),
                () -> { returnCalls.incrementAndGet(); return true; },
                () -> null,
                now1::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now1::addAndGet);
        assertEquals(Tools.ApproveOutcome.APP_GONE, shade.outcome);
        assertEquals(0, returnCalls.get());

        // Split screen with Telegram active: splitScreen=true -> no move, APP_GONE (never a card for Telegram).
        Guard.ScreenSnap other = new Guard.ScreenSnap("org.telegram.messenger", "Bob", "yo",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck split = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, true, other),
                () -> { returnCalls.incrementAndGet(); return true; },
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);
        assertEquals(Tools.ApproveOutcome.APP_GONE, split.outcome);
        assertEquals(0, returnCalls.get());
    }

    @Test
    public void pictureWithoutCaptionOmitsCannotReadTextWhenBoxWasFoundAndEmpty() {
        StubNode root = new StubNode();
        root.pkg = "com.whatsapp";
        StubNode captionBox = editBox("com.whatsapp", "com.whatsapp:id/caption", "Add a caption...", false);
        captionBox.showingHint = true;
        StubNode att = new StubNode();
        att.pkg = "com.whatsapp";
        att.text = "Attached: photo.jpg";
        root.add(captionBox).add(att);

        Tools.SnapWin waWin = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Alice", root);
        Tools.SnapRead read = Tools.readSnap(Collections.singletonList(waWin),
                "app.maya", false, false, "Tap \u201cSend\u201d", p -> false);
        assertTrue(read.snap.readable);
        assertTrue("empty caption box was found and read", read.snap.textReadable);
        assertNull(read.snap.text);
        assertEquals(Boolean.TRUE, read.snap.attach);

        String card = Tools.sendCardText("WhatsApp", read.snap, null);
        assertEquals("WhatsApp\nAlice\nwith Attached: photo.jpg", card);
        assertFalse("empty readable box must not say cannot read text", card.contains("Maya can't read the text"));
    }

    @Test
    public void onAnswerRunsEvenIfFoldingOrHubChangedThrowsAndTypedTextIsNotCleared() throws Exception {
        AtomicBoolean woke = new AtomicBoolean();
        try {
            Bubble.runThenWake(() -> {
                throw new RuntimeException("wm relayout failed");
            }, () -> woke.set(true));
            fail("expected exception from beforeWake");
        } catch (RuntimeException expected) {
            assertEquals("wm relayout failed", expected.getMessage());
        }
        assertTrue("onAnswer must run in finally even when folding or hub.changed throws", woke.get());

        // Collapse, expand, answerConfirm and cancelConfirm never clear the owner's chat input box.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        for (String sig : new String[]{"void collapse() {", "void expand() {", "void cancelConfirm(",
                "private boolean answerConfirm("}) {
            int start = bubble.indexOf(sig);
            int end = bubble.indexOf("\n    }", start);
            String body = bubble.substring(start, end);
            assertFalse(sig + " must not clear typed chat text", body.contains("putInput(\"\")") || body.contains("input.setText(\"\")"));
        }
    }

    @Test
    public void answerConfirmFoldsBeforeWakingWaitingThreadAndFindFocusedInputStaysForTyping() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        int acStart = bubble.indexOf("private boolean answerConfirm(String cardId, boolean approved, CardAnswer.Origin origin, Runnable onClose)");
        int acEnd = bubble.indexOf("\n    }", acStart);
        String ac = bubble.substring(acStart, acEnd);
        int collapseAt = ac.indexOf("collapse()");
        int wakeAt = ac.indexOf("cb.onAnswer(");
        assertTrue("answerConfirm must collapse before waking waiting thread", collapseAt > 0 && wakeAt > collapseAt);
        assertTrue("answerConfirm must use runThenWake try/finally", ac.contains("runThenWake("));

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int ffi = tools.indexOf("private AccessibilityNodeInfo findFocusedInput() {");
        assertTrue("findFocusedInput stays for typing", ffi > 0);
        int typeAt = tools.indexOf("private String typeText(");
        int typeEnd = tools.indexOf("private static String box(", typeAt);
        assertTrue("typeText still uses findFocusedInput", tools.substring(typeAt, typeEnd).contains("findFocusedInput()"));
    }

    // ------------------------------------------------------------ 5. mail + after-yes wait & waiting list with held card

    private static StubNode gmailComposeRoot(String toEmail, String ccEmail, String bccEmail,
                                             String subject, String body, boolean bodyFocused) {
        String pkg = "com.google.android.gm";
        StubNode root = new StubNode();
        root.pkg = pkg;
        root.cls = "android.widget.FrameLayout";

        StubNode toGroup = new StubNode();
        toGroup.pkg = pkg;
        toGroup.cls = "android.view.ViewGroup";
        toGroup.viewId = pkg + ":id/to_content";
        toGroup.desc = "To";
        StubNode toChip = new StubNode();
        toChip.pkg = pkg;
        toChip.cls = "android.widget.Button";
        toChip.viewId = pkg + ":id/peoplekit_chip";
        toChip.desc = toEmail;
        toChip.text = toEmail;
        toChip.clickable = true;
        toGroup.add(toChip);
        root.add(toGroup);

        StubNode ccGroup = new StubNode();
        ccGroup.pkg = pkg;
        ccGroup.cls = "android.view.ViewGroup";
        ccGroup.viewId = pkg + ":id/cc_content";
        ccGroup.desc = "Cc";
        if (ccEmail != null) {
            StubNode ccChip = new StubNode();
            ccChip.pkg = pkg;
            ccChip.cls = "android.widget.Button";
            ccChip.viewId = pkg + ":id/peoplekit_chip";
            ccChip.desc = ccEmail;
            ccChip.text = ccEmail;
            ccChip.clickable = true;
            ccGroup.add(ccChip);
        } else {
            StubNode ccEdit = editBox(pkg, pkg + ":id/cc_edit", null, false);
            ccEdit.hint = "Cc";
            ccGroup.add(ccEdit);
        }
        root.add(ccGroup);

        StubNode bccGroup = new StubNode();
        bccGroup.pkg = pkg;
        bccGroup.cls = "android.view.ViewGroup";
        bccGroup.viewId = pkg + ":id/bcc_content";
        bccGroup.desc = "Bcc";
        if (bccEmail != null) {
            StubNode bccChip = new StubNode();
            bccChip.pkg = pkg;
            bccChip.cls = "android.widget.Button";
            bccChip.viewId = pkg + ":id/peoplekit_chip";
            bccChip.desc = bccEmail;
            bccChip.text = bccEmail;
            bccChip.clickable = true;
            bccGroup.add(bccChip);
        } else {
            StubNode bccEdit = editBox(pkg, pkg + ":id/bcc_edit", null, false);
            bccEdit.hint = "Bcc";
            bccGroup.add(bccEdit);
        }
        root.add(bccGroup);

        StubNode subjEdit = editBox(pkg, pkg + ":id/subject", subject, false);
        subjEdit.hint = "Subject";
        subjEdit.desc = "Subject";
        root.add(subjEdit);

        StubNode bodyEdit = editBox(pkg, pkg + ":id/body", body, bodyFocused);
        bodyEdit.hint = "Compose email";
        root.add(bodyEdit);

        root.inputFocus = bodyFocused ? bodyEdit : null;
        return root;
    }

    @Test
    public void ordinaryMailThroughAfterYesWaitIsOneCardOnePress() throws Exception {
        // Before the card (after Cc/Bcc unfolded): keyboard open and body focused.
        StubNode beforeRoot = gmailComposeRoot("alice@example.com", null, null, "Lunch", "See you at 1pm", true);
        Tools.SnapWin ime = win(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 2, false, "Gboard", null);
        Tools.SnapWin gmailBefore = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Compose", beforeRoot);
        Guard.ScreenSnap before = Tools.readSnap(
                Arrays.asList(ime, gmailBefore), "app.maya", false, false, "Tap \u201cSend\u201d", p -> false).snap;

        assertTrue(before.readable);
        assertNotNull(before.mail);
        assertTrue(before.mail.ccBccSeen);
        assertEquals(Collections.singletonList("alice@example.com"), before.mail.to);
        assertEquals("Lunch", before.mail.subject);
        assertEquals("See you at 1pm", before.mail.body);
        assertEquals("Gmail\nTo: alice@example.com\nCc: none\nBcc: none\nSubject: Lunch\n\u201cSee you at 1pm\u201d",
                Tools.sendCardText("Gmail", before, "\u201c" + before.mail.body + "\u201d"));

        // After YES: Maya's overlay/app folds, keyboard closes and body loses focus (multiple unfocused EditTexts).
        StubNode afterRoot = gmailComposeRoot("alice@example.com", null, null, "Lunch", "See you at 1pm", false);
        assertNull("focus cleared across multiple mail fields must not depend on findComposeInput",
                Tools.findComposeInput(afterRoot, false));
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";
        Tools.SnapWin mayaActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 2, true, "Maya", mayaRoot);
        Tools.SnapWin gmailAfter = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Compose", afterRoot);

        AtomicInteger moves = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() == 0
                        ? Tools.readSnap(Collections.singletonList(mayaActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", p -> false)
                        : Tools.readSnap(Collections.singletonList(gmailAfter),
                                "app.maya", false, false, "Tap \u201cSend\u201d", p -> false),
                () -> { moves.incrementAndGet(); return true; },
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals("ordinary mail settles and presses once with no second card", Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(1, moves.get());
        assertEquals(200L, now.get());
        assertTrue(before.same(check.after));
        assertTrue(MailFlow.Draft.same(before.mail, check.after.mail));
    }

    @Test
    public void mailReceiverChangedWhileCardIsUpCausesNewCardAndNoPress() throws Exception {
        StubNode beforeRoot = gmailComposeRoot("alice@example.com", null, null, "Notes", "Private notes", true);
        Tools.SnapWin gmailBefore = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Compose", beforeRoot);
        Guard.ScreenSnap before = Tools.readSnap(
                Collections.singletonList(gmailBefore), "app.maya", false, false, "Tap \u201cSend\u201d", p -> false).snap;

        // While the card is up, To changes to bob@example.com (app, title, subject, body, button all stay identical).
        StubNode changedToRoot = gmailComposeRoot("bob@example.com", null, null, "Notes", "Private notes", false);
        Tools.SnapWin gmailChangedTo = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Compose", changedToRoot);
        AtomicLong now1 = new AtomicLong(0);
        Tools.ApproveCheck changedTo = Tools.returnAndSettleAfterApprove(
                before,
                () -> Tools.readSnap(Collections.singletonList(gmailChangedTo),
                        "app.maya", false, false, "Tap \u201cSend\u201d", p -> false),
                () -> true,
                () -> null,
                now1::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now1::addAndGet);

        assertEquals("changed mail receiver must re-ask with no press", Tools.ApproveOutcome.REASK, changedTo.outcome);
        assertFalse(before.same(changedTo.after));
        assertFalse(MailFlow.Draft.same(before.mail, changedTo.after.mail));
        assertEquals(Collections.singletonList("bob@example.com"), changedTo.after.mail.to);
        String newCard = Tools.sendCardText("Gmail", changedTo.after, "\u201c" + changedTo.after.mail.body + "\u201d");
        assertTrue(newCard.contains("To: bob@example.com"));
        assertFalse(newCard.contains("alice@example.com"));
        String log = before.diffLog(changedTo.after);
        assertTrue(log.contains("mail=yes"));
        assertTrue(log.contains("text=no"));
        assertFalse(log.contains("alice"));
        assertFalse(log.contains("bob"));
        assertFalse(log.contains("Private notes"));

        // A hidden Bcc added while the card is up also forces a new card with no press.
        StubNode addedBccRoot = gmailComposeRoot("alice@example.com", null, "spy@example.com", "Notes", "Private notes", false);
        Tools.SnapWin gmailAddedBcc = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Compose", addedBccRoot);
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck addedBcc = Tools.returnAndSettleAfterApprove(
                before,
                () -> Tools.readSnap(Collections.singletonList(gmailAddedBcc),
                        "app.maya", false, false, "Tap \u201cSend\u201d", p -> false),
                () -> true,
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);

        assertEquals("added Bcc must re-ask with no press", Tools.ApproveOutcome.REASK, addedBcc.outcome);
        assertEquals(Collections.singletonList("spy@example.com"), addedBcc.after.mail.bcc);
    }

    @Test
    public void waitingListItemWhileCardIsHeld() throws Exception {
        // Card A (approved press) folds and holds Card B while A's press runs (no card is open on screen).
        Bubble.CardFold fold = new Bubble.CardFold();
        fold.cardRequestedOpen(false, true, false);
        fold.startPressHold("card-A", null, 1000L);
        assertTrue(fold.shouldFoldOnAnswer(true, true, true, false));
        assertTrue(fold.holdingForPress(1200L));
        assertFalse("queued card stays held during A's press", fold.showNowOrQueue(null, 1200L));

        // While Card B is held (pendingCardId is null -> approvalOpen=false, questionOpen=false), new requests route to the list.
        Sessions.Session ses = new Sessions.Session("c-held", "opencode");
        ses.messages.add(new Sessions.Msg(Bubble.Kind.USER, "send the email to Alice"));
        assertEquals(JobWait.Route.LIST, JobWait.route("after that check the weather", false, false, true));
        JobWait.Kind newKind = JobWait.kindFor("after that check the weather", false);
        assertEquals(JobWait.Kind.NEW, newKind);
        JobWait.Item waiting = JobWait.add(ses.jobQueue, "after that check the weather", 1200L, false, newKind);
        assertNotNull(waiting);
        assertEquals(JobWait.State.WAITING, waiting.state);

        assertEquals(JobWait.Route.LIST, JobWait.route("buy some milk", false, false, true));
        JobWait.Item unclear = JobWait.add(ses.jobQueue, "buy some milk", 1250L, false, JobWait.kindFor("buy some milk", false));
        assertNotNull(unclear);
        assertEquals(JobWait.State.UNCLEAR, unclear.state);

        // Adding waiting list items does not disturb the press hold.
        assertTrue(fold.holdingForPress(1300L));
        assertFalse(fold.showNowOrQueue(null, 1300L));

        // Releasing Card A's press hold lets Card B show; once Card B is open as an approval card, plain "yes" stays in box.
        assertTrue(fold.releasePressHold("card-A"));
        assertFalse(fold.holdingForPress(1400L));
        assertTrue(fold.showNowOrQueue(null, 1400L));
        assertEquals(JobWait.Route.KEEP, JobWait.route("yes", false, true, true));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.kindFor("next call mom", true));

        // When the running job ends normally, the waiting item starts as its own job and the unclear item waits for a tap.
        boolean paused = JobWait.jobEnded(ses.jobQueue, false, true);
        assertFalse(paused);
        assertTrue(JobWait.startsByItself(ses.jobQueue, paused, true));
        JobWait.Item started = JobWait.startNextWaiting(ses.jobQueue, paused, false, false);
        assertSame(waiting, started);
        assertEquals(JobWait.State.RUNNING, started.state);
        assertEquals(JobWait.State.UNCLEAR, unclear.state);
        assertTrue(unclear.jobOver);
        assertEquals("after that check the weather", ChatHub.ownWords(ses)[0]);

        // Wiring check: approvalOpen/questionOpen require a shown card (pendingCardId != null), while held cards remain tracked in queued.
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("b.pendingCardId() != null && !questionOpen(ses)"));
        assertTrue(hub.contains("b.pendingCardId() != null\n                && LiveHold.question(b.pendingAction(), b.pendingOptions())"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("if (pendingConfirm == null && queued.isEmpty()) return out;"));
        assertTrue(bubble.contains("return (pendingConfirm == null ? 0 : 1) + queued.size();"));
    }
}
