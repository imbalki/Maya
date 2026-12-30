package app.maya;

import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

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
        assertFalse("owner's open chat stays on Deny", owner.shouldFoldOnAnswer(false, false, false));
        assertTrue("Approve folds so Maya can press the app behind", owner.shouldFoldOnAnswer(true, false, false));

        // Card opened the window, then owner started typing -> timeout does NOT fold.
        Bubble.CardFold typing = new Bubble.CardFold();
        typing.cardRequestedOpen(false, true, false);
        assertFalse("typed text is not closed on timeout", typing.shouldFoldOnCancel(false, true));
        typing.ownerInteracted();
        assertFalse("owner interaction keeps chat open on timeout", typing.shouldFoldOnCancel(false, false));

        // Card 1 opened the window, Card 2 is waiting next -> neither timeout nor answer closes Card 2.
        Bubble.CardFold queued = new Bubble.CardFold();
        queued.cardRequestedOpen(false, true, false);
        assertFalse("next waiting card stays on timeout", queued.shouldFoldOnCancel(true, false));
        assertFalse("next waiting card stays on Approve", queued.shouldFoldOnAnswer(true, true, false));
        // Once Card 2 also times out with nothing left, the window opened by Card 1 folds.
        assertTrue("folds after last card times out", queued.shouldFoldOnCancel(false, false));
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

        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        int ffi = tools.indexOf("private AccessibilityNodeInfo findFocusedInput() {");
        assertTrue("findFocusedInput stays for typing", ffi > 0);
        int typeAt = tools.indexOf("private String typeText(");
        int typeEnd = tools.indexOf("private static String box(", typeAt);
        assertTrue("typeText still uses findFocusedInput", tools.substring(typeAt, typeEnd).contains("findFocusedInput()"));
    }
}
