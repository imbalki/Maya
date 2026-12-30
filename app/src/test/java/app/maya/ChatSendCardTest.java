package app.maya;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.junit.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * JVM tests for chat send cards: reading receiver from open chat headers and picture previews,
 * ignoring empty-box hints ("Message", "Add a caption..."), showing picture attachments,
 * never guessing non-names, and re-asking when the receiver changes before the press.
 */
public class ChatSendCardTest {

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
        int left, top, right, bottom;
        StubNode parent;
        StubNode inputFocus;
        final java.util.List<StubNode> children = new java.util.ArrayList<>();

        StubNode add(StubNode child) {
            child.parent = this;
            if (child.pkg == null) child.pkg = this.pkg;
            children.add(child);
            return this;
        }

        StubNode bounds(int l, int t, int r, int b) {
            this.left = l;
            this.top = t;
            this.right = r;
            this.bottom = b;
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
        @Override public void getBoundsInScreen(Rect outBounds) {
            outBounds.left = left;
            outBounds.top = top;
            outBounds.right = right;
            outBounds.bottom = bottom;
        }
        @Override public AccessibilityNodeInfo findFocus(int focus) {
            return focus == AccessibilityNodeInfo.FOCUS_INPUT ? inputFocus : null;
        }
    }

    private static StubNode node(String pkg, String cls, String id, String text, String desc) {
        StubNode n = new StubNode();
        n.pkg = pkg;
        n.cls = cls;
        n.viewId = id;
        n.text = text;
        n.desc = desc;
        return n;
    }

    private static StubNode edit(String pkg, String id, String text, String hint, boolean showingHint) {
        StubNode n = node(pkg, "android.widget.EditText", id, text, null);
        n.hint = hint;
        n.editable = true;
        n.showingHint = showingHint;
        return n;
    }

    private static Tools.SnapRead read(String winTitle, StubNode root) {
        Tools.SnapWin w = new Tools.SnapWin(AccessibilityWindowInfo.TYPE_APPLICATION, 1, true, winTitle, root);
        return Tools.readSnap(Collections.singletonList(w), "app.maya", false, false, "Tap \u201cSend\u201d", p -> false);
    }

    @Test
    public void whatsAppChatReadsReceiverAndIgnoresMessageHint() {
        String pkg = "com.whatsapp";
        StubNode root = node(pkg, "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
        StubNode toolbar = node(pkg, "androidx.appcompat.widget.Toolbar", pkg + ":id/toolbar", null, null).bounds(0, 80, 1080, 220);
        StubNode back = node(pkg, "android.widget.ImageButton", pkg + ":id/back", null, "Navigate up").bounds(0, 80, 140, 220);
        back.clickable = true;
        StubNode title = node(pkg, "android.widget.TextView", pkg + ":id/conversation_contact_name", "Sam Patel", null).bounds(180, 90, 620, 150);
        StubNode status = node(pkg, "android.widget.TextView", pkg + ":id/conversation_contact_status", "online", null).bounds(180, 155, 420, 200);
        toolbar.add(back).add(title).add(status);

        // Box reports "Message" in getText() with isShowingHintText() == false
        StubNode entry = edit(pkg, pkg + ":id/entry", "Message", "Message", false).bounds(100, 2100, 900, 2250);
        root.add(toolbar).add(entry);

        Tools.SnapRead emptyRead = read("WhatsApp", root);
        assertEquals("Sam Patel", emptyRead.snap.receiver);
        assertNull("hint text must not be treated as draft", emptyRead.snap.text);
        assertTrue(emptyRead.snap.textReadable);
        assertEquals("WhatsApp\nTo: Sam Patel", Tools.sendCardText("WhatsApp", emptyRead.snap, null));

        // Now with real typed message text
        entry.text = "On my way";
        Tools.SnapRead textRead = read("WhatsApp", root);
        assertEquals("On my way", textRead.snap.text);
        assertEquals("WhatsApp\nTo: Sam Patel\n\u201cOn my way\u201d",
                Tools.sendCardText("WhatsApp", textRead.snap, "\u201c" + textRead.snap.text + "\u201d"));
    }

    @Test
    public void whatsAppPictureSheetAndFullScreenPreviewShowReceiverAndPicture() {
        String pkg = "com.whatsapp";
        // Picture sheet over open chat: header stays visible behind the sheet; gallery shows "1 selected".
        StubNode sheetRoot = node(pkg, "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
        StubNode toolbar = node(pkg, "androidx.appcompat.widget.Toolbar", pkg + ":id/toolbar", null, null).bounds(0, 80, 1080, 220);
        toolbar.add(node(pkg, "android.widget.ImageButton", null, null, "Navigate up").bounds(0, 80, 140, 220));
        toolbar.add(node(pkg, "android.widget.TextView", pkg + ":id/conversation_contact_name", "Weekend Trip", null).bounds(180, 90, 700, 150));
        toolbar.add(node(pkg, "android.widget.TextView", null, "Priya, Raj, You", null).bounds(180, 155, 700, 200));
        StubNode sheet = node(pkg, "android.widget.LinearLayout", pkg + ":id/gallery_picker", null, null).bounds(0, 1100, 1080, 2400);
        sheet.add(node(pkg, "android.widget.TextView", null, "1 selected", null).bounds(40, 1140, 300, 1200));
        StubNode entry = edit(pkg, pkg + ":id/entry", "Message", null, false).bounds(100, 2100, 900, 2250);
        sheetRoot.add(toolbar).add(sheet).add(entry);

        Tools.SnapRead sheetRead = read("WhatsApp", sheetRoot);
        assertEquals("Weekend Trip", sheetRead.snap.receiver);
        assertNull(sheetRead.snap.text);
        assertEquals(Boolean.TRUE, sheetRead.snap.attach);
        assertEquals(1, sheetRead.snap.pictures);
        assertEquals("WhatsApp\nTo: Weekend Trip\n1 picture (no caption)",
                Tools.sendCardText("WhatsApp", sheetRead.snap, null));

        // Full-screen picture preview: no chat header; recipient chip at bottom + caption box with hint.
        StubNode preview = node(pkg, "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
        preview.add(node(pkg, "android.widget.ImageButton", null, null, "Close").bounds(20, 80, 120, 180));
        preview.add(node(pkg, "android.widget.ImageButton", null, null, "Crop and rotate").bounds(600, 80, 720, 180));
        StubNode caption = edit(pkg, pkg + ":id/caption", "Add a caption...", "Add a caption...", false).bounds(40, 1950, 920, 2080);
        StubNode chip = node(pkg, "android.widget.TextView", pkg + ":id/recipients", "Sam Patel", null).bounds(40, 2140, 400, 2220);
        preview.add(caption).add(chip);

        Tools.SnapRead previewRead = read("WhatsApp", preview);
        assertEquals("Sam Patel", previewRead.snap.receiver);
        assertNull(previewRead.snap.text);
        assertEquals(1, previewRead.snap.pictures);
        assertEquals("WhatsApp\nTo: Sam Patel\n1 picture (no caption)",
                Tools.sendCardText("WhatsApp", previewRead.snap, null));

        // With a real caption
        caption.text = "Front gate photo";
        Tools.SnapRead captioned = read("WhatsApp", preview);
        assertEquals("WhatsApp\nTo: Sam Patel\n\u201cFront gate photo\u201d\n1 picture",
                Tools.sendCardText("WhatsApp", captioned.snap, "\u201c" + captioned.snap.text + "\u201d"));
    }

    @Test
    public void messagingAppsAndGenericToolbarReadClearHeaderAndNeverGuess() {
        // WhatsApp Business, Google Messages, Samsung Messages, Telegram, and a generic chat app
        String[][] cases = {
                {"com.whatsapp.w4b", "WhatsApp Business", "Back", "Arun Rao", "last seen today at 10:15"},
                {"com.google.android.apps.messaging", "Messages", "Navigate up", "Priya Nair", "RCS chat"},
                {"com.samsung.android.messaging", "Messages", "Navigate up", "Dev Kumar", "14:20"},
                {"org.telegram.messenger", "Telegram", "Go back", "Book Club", "12 members"},
                {"com.example.chatapp", "ChatApp", "Navigate up", "Neha Roy", "online"}
        };
        for (String[] c : cases) {
            StubNode root = node(c[0], "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
            StubNode bar = node(c[0], "android.widget.LinearLayout", null, null, null).bounds(0, 80, 1080, 220);
            bar.add(node(c[0], "android.widget.ImageButton", null, null, c[2]).bounds(0, 80, 140, 220));
            bar.add(node(c[0], "android.widget.TextView", null, c[3], null).bounds(180, 90, 620, 150));
            bar.add(node(c[0], "android.widget.TextView", null, c[4], null).bounds(180, 155, 620, 200));
            StubNode list = node(c[0], "androidx.recyclerview.widget.RecyclerView", null, null, null).bounds(0, 220, 1080, 2080);
            list.scrollable = true;
            list.add(node(c[0], "android.widget.TextView", null, "Past message text", null));
            StubNode box = edit(c[0], null, "Hello there", "Text message", false).bounds(40, 2100, 900, 2250);
            root.add(bar).add(list).add(box);

            Tools.SnapRead r = read(c[1], root);
            assertEquals(c[0], c[3], r.snap.receiver);
            assertEquals(c[1] + "\nTo: " + c[3] + "\n\u201cHello there\u201d",
                    Tools.sendCardText(c[1], r.snap, "\u201c" + r.snap.text + "\u201d"));
        }

        // Never guess: status, time, online, search box, button label, or two conflicting titles -> fallback line
        for (String bad : new String[]{"online", "14:20", "last seen yesterday", "More options", "Today", "Search"}) {
            StubNode root = node("com.whatsapp", "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
            StubNode bar = node("com.whatsapp", "androidx.appcompat.widget.Toolbar", null, null, null).bounds(0, 80, 1080, 220);
            bar.add(node("com.whatsapp", "android.widget.ImageButton", null, null, "Navigate up").bounds(0, 80, 140, 220));
            bar.add(node("com.whatsapp", "android.widget.TextView", null, bad, null).bounds(180, 90, 620, 150));
            root.add(bar).add(edit("com.whatsapp", null, "Hello", null, false));
            Tools.SnapRead r = read("WhatsApp", root);
            assertNull("must not treat '" + bad + "' as receiver", r.snap.receiver);
            assertEquals("WhatsApp\nMaya can't see who this goes to\n\u201cHello\u201d",
                    Tools.sendCardText("WhatsApp", r.snap, "\u201cHello\u201d"));
        }

        // Search box in toolbar is editable -> never treated as receiver name
        StubNode searchRoot = node("com.whatsapp", "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
        StubNode searchBar = node("com.whatsapp", "androidx.appcompat.widget.Toolbar", null, null, null).bounds(0, 80, 1080, 220);
        searchBar.add(node("com.whatsapp", "android.widget.ImageButton", null, null, "Navigate up").bounds(0, 80, 140, 220));
        searchBar.add(edit("com.whatsapp", null, "Sam Patel", "Search", false).bounds(180, 90, 900, 180));
        searchRoot.add(searchBar);
        assertNull(read("WhatsApp", searchRoot).snap.receiver);

        // Two side-by-side conflicting titles -> never guess
        StubNode ambigRoot = node("com.example.chatapp", "android.widget.FrameLayout", null, null, null).bounds(0, 0, 1080, 2400);
        StubNode ambigBar = node("com.example.chatapp", "androidx.appcompat.widget.Toolbar", null, null, null).bounds(0, 80, 1080, 220);
        ambigBar.add(node("com.example.chatapp", "android.widget.ImageButton", null, null, "Navigate up").bounds(0, 80, 140, 220));
        ambigBar.add(node("com.example.chatapp", "android.widget.TextView", null, "Sam Patel", null).bounds(180, 90, 480, 150));
        ambigBar.add(node("com.example.chatapp", "android.widget.TextView", null, "Priya Nair", null).bounds(520, 90, 820, 150));
        ambigRoot.add(ambigBar);
        assertNull(read("ChatApp", ambigRoot).snap.receiver);
    }

    @Test
    public void receiverChangeBetweenCardAndPressFailsSameAndForcesReask() throws Exception {
        Guard.ScreenSnap sam = new Guard.ScreenSnap("com.whatsapp", "WhatsApp", "Sam Patel", "On my way",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, 0, true, false, true, null);
        Guard.ScreenSnap sameSam = new Guard.ScreenSnap("com.whatsapp", "WhatsApp", "Sam Patel", "On my way",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, 0, true, false, true, null);
        Guard.ScreenSnap priya = new Guard.ScreenSnap("com.whatsapp", "WhatsApp", "Priya Nair", "On my way",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, 0, true, false, true, null);
        Guard.ScreenSnap unknown = new Guard.ScreenSnap("com.whatsapp", "WhatsApp", null, "On my way",
                "Tap \u201cSend\u201d", Boolean.FALSE, null, 0, true, false, true, null);

        assertTrue(sam.same(sameSam));
        assertFalse("changed receiver must fail ScreenSnap.same", sam.same(priya));
        assertFalse("lost receiver must fail ScreenSnap.same", sam.same(unknown));
        assertTrue(sam.diffLog(priya).contains("receiver=yes"));
        assertFalse("diffLog must never leak names", sam.diffLog(priya).contains("Sam") || sam.diffLog(priya).contains("Priya"));

        AtomicLong now = new AtomicLong(0);
        AtomicInteger reads = new AtomicInteger();
        Tools.ApproveCheck check = Tools.settleAfterApprove(
                sam,
                () -> {
                    reads.incrementAndGet();
                    return new Tools.SnapRead(false, priya);
                },
                () -> null,
                now::get,
                Tools.APPROVE_SETTLE_MAX_MS,
                Tools.APPROVE_SETTLE_STEP_MS,
                now::addAndGet);
        assertEquals(Tools.ApproveOutcome.REASK, check.outcome);
        assertTrue(reads.get() >= 1);
    }

    @Test
    public void toolResultIncludesExactApprovedCardTextAndPromptForbidsClaimingMore() throws Exception {
        String card = "WhatsApp\nTo: Sam Patel\n\u201cOn my way\u201d";
        String out = Tools.withApprovedCard("Tapped (500, 1800).", card);
        assertEquals("Tapped (500, 1800).\nApproval card shown to the user:\n" + card, out);
        assertEquals("Tapped (500, 1800).", Tools.withApprovedCard("Tapped (500, 1800).", null));
        assertEquals("Tapped (500, 1800).", Tools.withApprovedCard("Tapped (500, 1800).", "   "));

        String toolsSrc = TestFiles.read("src/main/java/app/maya/Tools.java");
        assertTrue(toolsSrc.contains("APPROVED_CARD.set(summary);"));
        assertTrue(toolsSrc.contains("withApprovedCard(tap(a, false)"));
        String browserSrc = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertTrue(browserSrc.contains("APPROVED_CARD.set(summary);"));
        assertTrue(browserSrc.contains("Tools.withApprovedCard(click("));

        String sysPrompt = TestFiles.read("linux/system-prompt.md");
        String litePrompt = TestFiles.read("linux/lite-prompt.md");
        assertTrue(sysPrompt.contains("say only what that card said"));
        assertTrue(litePrompt.contains("say only what that card said"));
    }
}
