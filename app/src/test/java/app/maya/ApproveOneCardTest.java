package app.maya;

import android.content.Intent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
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
        boolean visible = true;
        boolean enabled = true;
        boolean editable;
        boolean focused;
        boolean clickable;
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
        @Override public boolean isVisibleToUser() { return visible; }
        @Override public boolean isEnabled() { return enabled; }
        @Override public boolean isEditable() { return editable; }
        @Override public boolean isFocused() { return focused; }
        @Override public boolean isClickable() { return clickable; }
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
    public void unreadableAfterYesNeverCountsAsSameAndCausesSecondCardNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false);
        Guard.ScreenSnap unreadable = Guard.ScreenSnap.unreadable("Tap \u201cSend\u201d");
        assertFalse("unreadable is never same with readable", before.same(unreadable));
        assertFalse("unreadable is never same with unreadable", unreadable.same(Guard.ScreenSnap.unreadable("Tap \u201cSend\u201d")));

        // Target app window with null root -> unreadable.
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

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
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

        // A finishes pressing (or is stopped / fails) -> release clears hold so Card B shows.
        assertFalse("wrong id does not clear hold", fold.releasePressHold("card-other"));
        assertTrue("A's release clears hold for Card B", fold.releasePressHold("card-A"));
        assertFalse(fold.holdingForPress(1600L));
        assertTrue(fold.showNowOrQueue(null, 1600L));

        // A needs its own re-ask -> A's re-ask shows FIRST ahead of queued Card B.
        fold.startPressHold("card-A", null, 2000L);
        assertTrue("A's re-ask takes priority ahead of B", fold.showNowOrQueue("card-A", 2400L));
        assertFalse("hold cleared when A's re-ask takes over", fold.holdingForPress(2400L));

        // B is never lost if A takes longer than the 15 s safety net without releasing
        // (and stays held through worst-case return + one resumeApp wait + settle + press).
        assertEquals(15_000L, Bubble.PRESS_HOLD_MS);
        assertTrue("PRESS_HOLD_MS must exceed return + resumeApp wait + settle",
                Bubble.PRESS_HOLD_MS > 2 * Tools.APPROVE_RETURN_MAX_MS + Tools.APPROVE_SETTLE_MAX_MS);
        fold.startPressHold("card-A2", null, 5000L);
        assertTrue("still held through worst-case return + resumeApp wait + settle",
                fold.holdingForPress(5000L + 2 * Tools.APPROVE_RETURN_MAX_MS + Tools.APPROVE_SETTLE_MAX_MS));
        assertTrue(fold.holdingForPress(5000L + Bubble.PRESS_HOLD_MS - 1));
        assertFalse("hold expires at 15 s safety net so B is never lost", fold.holdingForPress(5000L + Bubble.PRESS_HOLD_MS));
        assertTrue(fold.showNowOrQueue(null, 5000L + Bubble.PRESS_HOLD_MS));

        // Stopping an outside session releases its press hold immediately.
        fold.startPressHold("card-out", "outside-1", 9000L);
        assertTrue(fold.releasePressHoldForKey("outside-1"));
        assertFalse(fold.holdingForPress(9100L));
    }

    @Test
    public void yesFromMayaChatScreenMovesMayaToBackThenSettlesAndPressesOnce() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        StubNode pageInput = editBox("com.android.chrome", null, "hello alice", false);
        StubNode chromeRoot = chromeRoot("Alice", "127.0.0.1:18991", false, pageInput);
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";

        Tools.SnapWin mayaActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Maya", mayaRoot);
        Tools.SnapWin chromeActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 0, true, "Chrome", chromeRoot);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicInteger reads = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.AppReturner returner = new Tools.AppReturner() {
            @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
            @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
        };

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t < 1000) {
                        // App needs ~1.0 s after moveTaskToBack to appear (no other app steadily in front).
                        return Tools.readSnap(Collections.singletonList(mayaActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                    }
                    // At t=1000 ms Chrome is back in front, same page and draft.
                    return Tools.readSnap(Collections.singletonList(chromeActive),
                            "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals);
                },
                returner,
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals("moved Maya task to back once", 1, moves.get());
        assertEquals("waited without calling resumeApp", 0, resumes.get());
        assertFalse(check.usedResumeApp);
        assertEquals("1000 ms return + 100 ms settle", 1100L, now.get());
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
        AtomicInteger resumes = new AtomicInteger();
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
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(1, moves.get());
        assertEquals(0, resumes.get());
        assertFalse(check.usedResumeApp);
        assertFalse(check.returnFailed);
        assertEquals("2400 ms return + 100 ms settle, ends at once when readable", 2500L, now.get());
        assertTrue(before.same(check.after));
    }

    @Test
    public void unreadableForWholeReturnWaitReasksOnceWithNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        StubNode mayaRoot = new StubNode();
        mayaRoot.pkg = "app.maya";
        Tools.SnapWin mayaActive = win(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, "Maya", mayaRoot);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() == 0
                        ? Tools.readSnap(Collections.singletonList(mayaActive),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals)
                        : Tools.readSnap(Collections.emptyList(),
                                "app.maya", false, false, "Tap \u201cSend\u201d", "com.android.chrome"::equals),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        assertEquals(1, moves.get());
        assertEquals(0, resumes.get());
        assertFalse(check.usedResumeApp);
        assertTrue(check.returnFailed);
        assertFalse(check.after.readable);
        assertEquals(Tools.APPROVE_RETURN_MAX_MS, now.get());
    }

    @Test
    public void launcherSeenFor300MsThenAppDoesNotCallResumeApp() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        Guard.ScreenSnap launcher = new Guard.ScreenSnap("com.android.launcher", "Home", null,
                "Tap \u201cSend\u201d", null, null, true, false, false);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t == 0) return new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button));
                    if (t <= 400) return new Tools.SnapRead(false, false, true, false, launcher); // seen for 300 ms (t=100..400)
                    return new Tools.SnapRead(false, false, true, false, before);
                },
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(1, moves.get());
        assertEquals("launcher seen for 300 ms must not call resumeApp", 0, resumes.get());
        assertFalse(check.usedResumeApp);
        assertEquals(600L, now.get());
    }

    @Test
    public void stopDuringLongReturnWaitPressesNothingAndDoesNotReask() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() == 0
                        ? new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button))
                        : new Tools.SnapRead(false, false, false, false, Guard.ScreenSnap.unreadable(before.button)),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
                },
                true,
                () -> now.get() >= 2000 ? "The user tapped Stop." : null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.STOPPED, check.outcome);
        assertEquals("The user tapped Stop.", check.stopReason);
        assertEquals(1, moves.get());
        assertEquals(0, resumes.get());
        assertEquals("ends at once on Stop during the 5 s return wait", 2000L, now.get());
    }

    @Test
    public void pageReallyChangedAfterTwoPointFourSecondsReasksWithNoPress() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        Guard.ScreenSnap changed = new Guard.ScreenSnap("com.android.chrome", "Alice", "send 500 instead",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicLong now = new AtomicLong(0);

        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t == 0) return new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button));
                    if (t < 2400) return new Tools.SnapRead(false, false, false, false, Guard.ScreenSnap.unreadable(before.button));
                    return new Tools.SnapRead(false, false, true, false, changed);
                },
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { resumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        assertEquals(1, moves.get());
        assertEquals(0, resumes.get());
        assertFalse(check.usedResumeApp);
        assertTrue(check.returnFailed);
        assertTrue(check.after.readable);
        assertFalse(before.same(check.after));
        assertEquals(2500L, now.get());
    }

    @Test
    public void yesFromHomeOrSavedUsesResumeAppOnlyAfterSteadyOtherAppAndUsesLauncherIntent() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hello alice",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        Guard.ScreenSnap launcher = new Guard.ScreenSnap("com.android.launcher", "Home", null,
                "Tap \u201cSend\u201d", null, null, true, false, false);

        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumeCalls = new AtomicInteger();
        AtomicReference<String> resumed = new AtomicReference<>();
        AtomicLong resumedAt = new AtomicLong(-1);
        AtomicLong now = new AtomicLong(0);

        Tools.AppReturner returner = new Tools.AppReturner() {
            @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
            @Override public boolean resumeApp(String targetPkg) {
                resumeCalls.incrementAndGet();
                resumed.set(targetPkg);
                resumedAt.set(now.get());
                return true;
            }
        };

        // t=0: Maya Home/Saved in front; t=100..700: Launcher steadily in front (600 ms) -> resumeApp at t=700;
        // t=900: Chrome returns; t=900..1300: Chrome still rendering; t=1400..1500: two matching readings -> PRESS!
        Tools.ApproveCheck check = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = now.get();
                    if (t < 100) return new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button));
                    if (t < 900) return new Tools.SnapRead(false, false, true, false, launcher);
                    if (t < 1400) {
                        Guard.ScreenSnap changing = new Guard.ScreenSnap("com.android.chrome", "Alice",
                                "loading-" + t, "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
                        return new Tools.SnapRead(false, false, true, false, changing);
                    }
                    return new Tools.SnapRead(false, false, true, false, before);
                },
                returner,
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);

        assertEquals(Tools.ApproveOutcome.PRESS, check.outcome);
        assertEquals(1, moves.get());
        assertEquals("resumeApp called exactly once", 1, resumeCalls.get());
        assertEquals("called only after launcher is steady for 600 ms", 700L, resumedAt.get());
        assertEquals("com.android.chrome", resumed.get());
        assertTrue(check.usedResumeApp);
        assertEquals(1500L, now.get());

        // A single transient reading of another app must NOT trigger resumeApp.
        AtomicInteger transientResumes = new AtomicInteger();
        AtomicLong tNow = new AtomicLong(0);
        Tools.ApproveCheck transientCheck = Tools.returnAndSettleAfterApprove(
                before,
                () -> {
                    long t = tNow.get();
                    if (t == 0) return new Tools.SnapRead(false, true, false, false, Guard.ScreenSnap.unreadable(before.button));
                    if (t == 100) return new Tools.SnapRead(false, false, true, false, launcher); // only 1 reading!
                    return new Tools.SnapRead(false, false, true, false, before);
                },
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { return true; }
                    @Override public boolean resumeApp(String targetPkg) { transientResumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                tNow::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                tNow::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, transientCheck.outcome);
        assertEquals("one transient launcher reading must not call resumeApp", 0, transientResumes.get());

        // Verify resumeAppIntent matches a Home screen icon tap: ACTION_MAIN, CATEGORY_LAUNCHER, launcher component,
        // and FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_RESET_TASK_IF_NEEDED (never CLEAR_TOP or CLEAR_TASK).
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED, Tools.RESUME_APP_FLAGS);
        assertEquals(0, Tools.RESUME_APP_FLAGS & (Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        assertNull(Tools.resumeAppIntent(null));
        String toolsSrc = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(toolsSrc.contains("launch.setAction(Intent.ACTION_MAIN)"));
        assertTrue(toolsSrc.contains("launch.addCategory(Intent.CATEGORY_LAUNCHER)"));
        assertTrue(toolsSrc.contains("launch.setFlags(RESUME_APP_FLAGS)"));
        assertTrue(toolsSrc.contains("launch.getComponent() == null"));
    }

    @Test
    public void yesFromTelegramResumesOnceNeverTwiceAndReaskCardSaysScreenChanged() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.whatsapp", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);
        Guard.ScreenSnap telegram = new Guard.ScreenSnap("org.telegram.messenger", "Bob", "yo",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);

        // Case 1: Telegram steadily in front (600 ms) -> skips moveMayaToBack, resumes WhatsApp once -> settles -> PRESS.
        AtomicInteger moves = new AtomicInteger();
        AtomicInteger resumes = new AtomicInteger();
        AtomicReference<String> resumed = new AtomicReference<>();
        AtomicLong now = new AtomicLong(0);
        Tools.ApproveCheck ok = Tools.returnAndSettleAfterApprove(
                before,
                () -> now.get() < 700
                        ? new Tools.SnapRead(false, false, true, false, telegram)
                        : new Tools.SnapRead(false, false, true, false, before),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { moves.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) {
                        resumes.incrementAndGet();
                        resumed.set(targetPkg);
                        return true;
                    }
                },
                true,
                () -> null,
                now::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, ok.outcome);
        assertEquals(0, moves.get());
        assertEquals(1, resumes.get());
        assertEquals("com.whatsapp", resumed.get());

        // Case 2: resumeApp fails (Telegram stays steadily in front) -> never a second resumeApp, REASK with returnFailed.
        AtomicInteger failResumes = new AtomicInteger();
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck stayedOnTelegram = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, false, telegram),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { return false; }
                    @Override public boolean resumeApp(String targetPkg) { failResumes.incrementAndGet(); return true; }
                },
                true,
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, stayedOnTelegram.outcome);
        assertEquals("never calls resumeApp a second time", 1, failResumes.get());
        assertTrue(stayedOnTelegram.usedResumeApp);
        assertTrue(stayedOnTelegram.returnFailed);

        // Second attempt for the same action has allowResumeApp=false -> 0 resumeApp calls.
        AtomicInteger secondAttemptResumes = new AtomicInteger();
        AtomicLong now2b = new AtomicLong(0);
        Tools.ApproveCheck noSecondResume = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, false, telegram),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { return false; }
                    @Override public boolean resumeApp(String targetPkg) { secondAttemptResumes.incrementAndGet(); return true; }
                },
                false,
                () -> null,
                now2b::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2b::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, noSecondResume.outcome);
        assertEquals(0, secondAttemptResumes.get());
        assertTrue(noSecondResume.returnFailed);

        // Re-ask card after a failed return says in one short line that the app's screen changed.
        String noted = Tools.withReaskNote("WhatsApp\nAlice\n\u201chi\u201d", Tools.RETURN_CHANGED_NOTE);
        assertEquals("The app's screen changed.\nWhatsApp\nAlice\n\u201chi\u201d", noted);

        // Case 3: App comes back, but on a different screen (e.g. draft changed) -> REASK;
        // then approving the re-ask card NOW over the right app leads directly to PRESS with ZERO return calls!
        Guard.ScreenSnap updated = new Guard.ScreenSnap("com.whatsapp", "Alice", "new draft",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);
        AtomicLong now3 = new AtomicLong(0);
        Tools.ApproveCheck differed = Tools.returnAndSettleAfterApprove(
                before,
                () -> now3.get() < 700
                        ? new Tools.SnapRead(false, false, true, false, telegram)
                        : new Tools.SnapRead(false, false, true, false, updated),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { return false; }
                    @Override public boolean resumeApp(String targetPkg) { return true; }
                },
                true,
                () -> null,
                now3::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now3::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, differed.outcome);
        assertTrue(differed.returnFailed);

        // Now the re-ask card is over WhatsApp (before2 = updated) with allowResumeApp = false:
        // tapping Approve settles and presses directly with ZERO moveMayaToBack or resumeApp calls!
        AtomicInteger reaskReturns = new AtomicInteger();
        AtomicLong now4 = new AtomicLong(0);
        Tools.ApproveCheck reaskApproved = Tools.returnAndSettleAfterApprove(
                updated,
                () -> new Tools.SnapRead(false, false, true, false, updated),
                new Tools.AppReturner() {
                    @Override public boolean moveMayaToBack() { reaskReturns.incrementAndGet(); return true; }
                    @Override public boolean resumeApp(String targetPkg) { reaskReturns.incrementAndGet(); return true; }
                },
                false,
                () -> null,
                now4::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now4::addAndGet);
        assertEquals(Tools.ApproveOutcome.PRESS, reaskApproved.outcome);
        assertEquals("yes on re-ask card over the right app needs no return", 0, reaskReturns.get());
    }

    @Test
    public void notificationShadeAndSplitScreenStayAsOneVisibleReaskWithoutMovingApps() throws Exception {
        Guard.ScreenSnap before = new Guard.ScreenSnap("com.android.chrome", "Alice", "hi",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, true, true);
        AtomicInteger returnCalls = new AtomicInteger();
        Tools.AppReturner returner = new Tools.AppReturner() {
            @Override public boolean moveMayaToBack() { returnCalls.incrementAndGet(); return true; }
            @Override public boolean resumeApp(String targetPkg) { returnCalls.incrementAndGet(); return true; }
        };

        // Notification shade over Chrome: targetActive=false, snap.app == before.app -> no app launch, REASK.
        AtomicLong now1 = new AtomicLong(0);
        Tools.ApproveCheck shade = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, false, false, before),
                returner,
                true,
                () -> null,
                now1::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now1::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, shade.outcome);
        assertEquals(0, returnCalls.get());

        // Split screen with other app active: splitScreen=true -> no app launch, REASK.
        Guard.ScreenSnap other = new Guard.ScreenSnap("org.telegram.messenger", "Bob", "yo",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, true, false, true);
        AtomicLong now2 = new AtomicLong(0);
        Tools.ApproveCheck split = Tools.returnAndSettleAfterApprove(
                before,
                () -> new Tools.SnapRead(false, false, true, true, other),
                returner,
                true,
                () -> null,
                now2::get,
                Tools.APPROVE_RETURN_MAX_MS,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now2::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, split.outcome);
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
        int acStart = bubble.indexOf("private boolean answerConfirm(");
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
}
