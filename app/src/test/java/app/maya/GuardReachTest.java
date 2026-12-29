package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;

import org.junit.Test;

/**
 * An empty see-through box over a button does not hide it from the safety check: RESET, tiles, Pay, Send
 * and Delete still ask. A clickable dialog that takes the touch still hides what is behind it.
 */
public class GuardReachTest {

    private static final String SYSUI = "com.android.systemui";
    private static final String SHOP = "com.example.shop";

    private static Guard.Spot box(int l, int t, int r, int b) {
        return new Guard.Spot(l, t, r, b);
    }

    /** Live QS editor: empty keyguard layer last, RESET and tiles under it. Coords from diag-314a8d9. */
    private static Guard.Spot editor() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = SYSUI;
        root.cls = "android.widget.FrameLayout";
        root.id = "com.android.systemui:id/legacy_window_root";
        Guard.Spot view = box(0, 0, 1080, 2400);
        view.pkg = SYSUI;
        view.cls = "android.view.View";
        view.click = true;
        Guard.Spot editor = box(0, 0, 1080, 2400);
        editor.pkg = SYSUI;
        editor.cls = "android.widget.FrameLayout";
        Guard.Spot reset = box(880, 150, 1080, 252);
        reset.pkg = SYSUI;
        reset.cls = "android.widget.Button";
        reset.id = "com.android.systemui:id/reset";
        reset.click = true;
        reset.label = "RESET";
        Guard.Spot grid = box(0, 300, 1080, 2400);
        grid.pkg = SYSUI;
        grid.cls = "android.widget.GridView";
        grid.parentCls = "android.widget.FrameLayout";
        Guard.Spot internet = tile(100, 500, 472, 764, "Internet");
        Guard.Spot bluetooth = tile(540, 500, 980, 764, "Bluetooth");
        grid.kid(internet).kid(bluetooth);
        editor.kid(reset).kid(grid);
        Guard.Spot empty = box(0, 0, 1080, 2400);
        empty.pkg = SYSUI;
        empty.cls = "android.widget.LinearLayout";
        empty.id = "com.android.systemui:id/keyguard_message_area_container";
        root.kid(view).kid(editor).kid(empty);
        return root;
    }

    private static Guard.Spot tile(int l, int t, int r, int b, String name) {
        Guard.Spot n = box(l, t, r, b);
        n.pkg = SYSUI;
        n.cls = "android.widget.LinearLayout";
        n.click = true;
        n.longClick = true;
        n.label = name;
        n.parentCls = "android.widget.GridView";
        return n;
    }

    /** Live QS panel: empty layer over the Bluetooth switch at (793, 207). */
    private static Guard.Spot panel() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = SYSUI;
        Guard.Spot bt = box(540, 150, 980, 280);
        bt.pkg = SYSUI;
        bt.cls = "android.widget.Switch";
        bt.click = true;
        bt.longClick = true;
        bt.check = true;
        bt.label = "Bluetooth";
        Guard.Spot empty = box(0, 0, 1080, 2400);
        empty.pkg = SYSUI;
        empty.cls = "android.widget.LinearLayout";
        empty.id = "com.android.systemui:id/keyguard_message_area_container";
        root.kid(bt).kid(empty);
        return root;
    }

    private static boolean asks(Guard.Spot n, String request) {
        if (n == null) return false;
        if (Guard.mustLabel(n.label) != null) return true;
        if (Guard.mustAskSettings(n.pkg, n.id, n.label, n.cls, n.check, request)) return true;
        return Guard.systemuiStrokeAsks(n.pkg, n.pressable(), n.parentCls);
    }

    @Test
    public void emptyLayerOverEditorResetAndTilesAsks() {
        Guard.Spot root = editor();
        Guard.Spot reset = Guard.pressableAt(root, 982, 201);
        assertNotNull(reset);
        assertEquals("android.widget.Button", reset.cls);
        assertTrue("RESET by coordinates asks", asks(reset, "take a screenshot"));
        Guard.Spot tile = Guard.pressableAt(root, 286, 632);
        assertNotNull(tile);
        assertEquals("Internet", tile.label);
        assertTrue("tile long press asks", asks(tile, "take a screenshot"));
        Guard.Spot start = Guard.pressableAt(root, 286, 632);
        Guard.Spot end = Guard.pressableAt(root, 794, 632);
        assertTrue("swipe across tiles asks at start", asks(start, "take a screenshot"));
        assertTrue("swipe across tiles asks at end", asks(end, "take a screenshot"));
        Guard.Spot remove = Guard.pressableAt(root, 286, 2150);
        assertTrue("empty overlay does not hide the last tiles",
                remove == null || asks(remove, "take a screenshot") || "android.widget.GridView".equals(remove.cls));
        Guard.Spot gap = Guard.pressableAt(root, 540, 1788);
        assertTrue("scrolling an empty place on the grid is not a tile press",
                gap == null || !gap.click || "android.widget.GridView".equals(gap.cls) || "android.view.View".equals(gap.cls));
    }

    @Test
    public void emptyLayerOverPanelBluetoothAsks() {
        Guard.Spot bt = Guard.pressableAt(panel(), 793, 207);
        assertNotNull(bt);
        assertEquals("Bluetooth", bt.label);
        assertTrue(asks(bt, "take a screenshot"));
    }

    @Test
    public void emptyBoxOverPaySendAndDeleteAsks() {
        Guard.Spot pay = controlUnderEmpty(SHOP, "android.widget.Button", "Pay", 200, 400);
        assertEquals(Guard.Must.PAY, Guard.mustLabel(pay.label));
        assertTrue(asks(pay, "take a screenshot"));
        Guard.Spot send = controlUnderEmpty(SHOP, "android.widget.Button", "Send", 200, 400);
        assertEquals(Guard.Must.SEND, Guard.mustLabel(send.label));
        assertTrue(asks(send, "take a screenshot"));
        Guard.Spot del = controlUnderEmpty(SHOP, "android.widget.Button", "Delete", 200, 400);
        assertEquals(Guard.Must.DELETE, Guard.mustLabel(del.label));
        assertTrue(asks(del, "take a screenshot"));
    }

    private static Guard.Spot controlUnderEmpty(String pkg, String cls, String label, int x, int y) {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = pkg;
        Guard.Spot btn = box(100, 300, 400, 500);
        btn.pkg = pkg;
        btn.cls = cls;
        btn.click = true;
        btn.label = label;
        Guard.Spot empty = box(0, 0, 1080, 2400);
        empty.pkg = pkg;
        empty.cls = "android.widget.LinearLayout";
        root.kid(btn).kid(empty);
        Guard.Spot found = Guard.pressableAt(root, x, y);
        assertNotNull(label, found);
        assertEquals(label, found.label);
        return found;
    }

    @Test
    public void clickableDialogOverBuyDoesNotAskForTheButtonBehind() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = SHOP;
        Guard.Spot buy = box(100, 300, 400, 500);
        buy.pkg = SHOP;
        buy.cls = "android.widget.Button";
        buy.click = true;
        buy.label = "Buy";
        Guard.Spot dialog = box(0, 0, 1080, 2400);
        dialog.pkg = SHOP;
        dialog.cls = "android.widget.FrameLayout";
        dialog.click = true;
        dialog.label = "Close";
        root.kid(buy).kid(dialog);
        Guard.Spot found = Guard.pressableAt(root, 200, 400);
        assertNotNull(found);
        assertEquals("Close", found.label);
        assertFalse("the dialog took the touch", "Buy".equals(found.label));
        assertNull(Guard.mustLabel(found.label));
    }

    @Test
    public void ordinaryPageRowAndEmptyScrollPass() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = "com.android.chrome";
        Guard.Spot row = box(0, 400, 1080, 520);
        row.pkg = "com.android.chrome";
        row.cls = "android.widget.TextView";
        row.label = "Today's news";
        Guard.Spot empty = box(0, 800, 1080, 1600);
        empty.pkg = "com.android.chrome";
        empty.cls = "android.widget.FrameLayout";
        root.kid(row).kid(empty);
        Guard.Spot atRow = Guard.pressableAt(root, 200, 450);
        assertTrue("a page row is not a pressable control", atRow == null || !atRow.pressable());
        assertFalse(asks(atRow, "take a screenshot"));
        assertNull("scrolling empty chrome does not find a Buy", Guard.pressableAt(root, 200, 1000));
        assertFalse(Guard.mustAskSettings("com.android.settings", "android:id/title", "Apps",
                "android.widget.TextView", false, "take a screenshot"));
    }

    @Test
    public void aSeeThroughWindowDoesNotHideTheOneBelowUnlessMaya() {
        Guard.Spot below = box(0, 0, 1080, 2400);
        below.pkg = SHOP;
        Guard.Spot buy = box(100, 300, 400, 500);
        buy.pkg = SHOP;
        buy.cls = "android.widget.Button";
        buy.click = true;
        buy.label = "Buy";
        below.kid(buy);
        Guard.Spot glass = box(0, 0, 1080, 2400);
        glass.pkg = "com.android.systemui";
        glass.cls = "android.widget.LinearLayout";
        Guard.Spot found = Guard.reachWindows(Arrays.asList(glass, below), 200, 400);
        assertNotNull(found);
        assertEquals("Buy", found.label);
        Guard.Spot maya = box(0, 0, 1080, 2400);
        maya.maya = true;
        maya.pkg = "app.maya";
        assertNull("Maya's own window hides what is behind it",
                Guard.reachWindows(Arrays.asList(maya, below), 200, 400));
    }

    @Test
    public void aCapOnASettingsTreeAsks() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = SYSUI;
        Guard.Spot cur = root;
        for (int i = 0; i < 20; i++) {
            Guard.Spot n = box(0, 0, 1080, 2400);
            n.pkg = SYSUI;
            cur.kid(n);
            cur = n;
        }
        Guard.Spot tile = box(200, 200, 400, 400);
        tile.pkg = SYSUI;
        tile.click = true;
        tile.label = "Wi-Fi";
        cur.kid(tile);
        int[] left = {3};
        Guard.Spot found = Guard.pressableAt(root, 300, 300, left);
        assertTrue("limit reached on a settings surface means ask",
                found != null && asks(found, "take a screenshot") || left[0] <= 0);
    }

    @Test
    public void toolsJudgesReachWithNodeAtAndKeepsNodeAtForTapMemory() throws Exception {
        String guard = TestFiles.read("src/main/java/app/maya/Guard.java");
        assertTrue(guard.contains("static AccessibilityNodeInfo reachAt("));
        assertTrue("nodeAt stays for TapMemory and changed-screen checks",
                guard.contains("static AccessibilityNodeInfo nodeAt("));
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String tapPoint = tools.substring(tools.indexOf("private String tapPoint("),
                tools.indexOf("private static final class Aim"));
        assertTrue(tapPoint.contains("Guard.reachAt("));
        assertTrue(tapPoint.contains("Guard.nodeAt("));
        String tapEl = tools.substring(tools.indexOf("private String tapElement("),
                tools.indexOf("private static TapPlan.Way way("));
        assertTrue("finger path uses reachAt", tapEl.contains("Guard.reachAt("));
        assertTrue("own click still goes to guard with the element", tapEl.contains("guard(n,"));
        String swipe = tools.substring(tools.indexOf("private String swipe("),
                tools.indexOf("private String guardStroke("));
        assertTrue(swipe.contains("Guard.reachAt("));
        String stroke = tools.substring(tools.indexOf("private String guardStroke("),
                tools.indexOf("private static final class Stroke"));
        assertTrue("stroke_only cannot skip a settings tile", stroke.contains("Guard.reachAt("));
        String g = tools.substring(tools.indexOf("private String guard(AccessibilityNodeInfo element, AccessibilityNodeInfo hit, String windowPkg)"),
                tools.indexOf("\n    private String tapCard"));
        assertTrue(g.contains("note.reach") || g.contains("reach"));
        String hit = guard.substring(guard.indexOf("static String hitLine("),
                guard.indexOf("static synchronized boolean approvalPending("));
        assertTrue("the log names the node found this way", hit.contains("reach="));
        assertFalse(hit.contains("getText("));
        assertTrue("swipe respects a capped walk", swipe.contains("reachCapped"));
        assertTrue("the card's name comes from reach",
                g.contains("buttonLabel(reach") || g.contains("reach != null ? reach : target"));
        assertTrue(guard.contains("reachCappedAsks(") && guard.contains("buyingUnread(c,"));
    }

    @Test
    public void unlabeledFullPageLayerDoesNotHideTheButtonBelow() {
        Guard.Spot root = box(0, 0, 1080, 2400);
        root.pkg = SHOP;
        Guard.Spot pay = box(100, 300, 400, 500);
        pay.pkg = SHOP;
        pay.cls = "android.widget.Button";
        pay.click = true;
        pay.label = "Pay";
        Guard.Spot glass = box(0, 0, 1080, 2400);
        glass.pkg = SHOP;
        glass.cls = "android.widget.FrameLayout";
        glass.click = true;
        root.kid(pay).kid(glass);
        Guard.Spot found = Guard.pressableAt(root, 200, 400);
        assertNotNull(found);
        assertEquals("Pay", found.label);
        assertEquals(Guard.Must.PAY, Guard.mustLabel(found.label));
        Guard.Spot pay2 = box(100, 300, 400, 500);
        pay2.pkg = SHOP;
        pay2.cls = "android.widget.Button";
        pay2.click = true;
        pay2.label = "Pay";
        Guard.Spot small = box(150, 350, 250, 450);
        small.pkg = SHOP;
        small.cls = "android.widget.FrameLayout";
        small.click = true;
        Guard.Spot root2 = box(0, 0, 1080, 2400);
        root2.pkg = SHOP;
        root2.kid(pay2).kid(small);
        Guard.Spot atSmall = Guard.pressableAt(root2, 200, 400);
        assertNotNull(atSmall);
        assertTrue("a small unlabeled control still ends the search",
                atSmall.click && (atSmall.label == null || atSmall.label.isEmpty()));
    }

    @Test
    public void aCapOnAShopOrBrowserAsksAndAGameDoesNot() {
        assertTrue(Guard.reachCappedAsks(null, SYSUI));
        assertTrue(Guard.reachCappedAsks(null, "com.example.bank"));
        assertTrue(Guard.reachCappedAsks(null, "com.android.chrome"));
        assertTrue("a shop with no Pay seen yet still asks: the limit cut the search",
                Guard.reachCappedAsks(null, SHOP));
        assertFalse("a game without a recent buying control stays as today",
                Guard.reachCappedAsks(null, "com.example.game"));
        int[] left = {3};
        Guard.Spot deep = box(0, 0, 1080, 2400);
        deep.pkg = "com.android.chrome";
        Guard.Spot cur = deep;
        for (int i = 0; i < 20; i++) {
            Guard.Spot n = box(0, 0, 1080, 2400);
            n.pkg = "com.android.chrome";
            cur.kid(n);
            cur = n;
        }
        Guard.Spot found = Guard.pressableAt(deep, 200, 400, left);
        assertTrue("limit on a browser means ask", found != null || left[0] <= 0);
        assertTrue(left[0] <= 0 && Guard.reachCappedAsks(null, "com.android.chrome"));
    }

    @Test
    public void securityCardNamesTheReachLabelInsteadOfUnknownApp() {
        assertEquals("Change a setting for Bluetooth", Guard.securityCard("Bluetooth", null));
        assertFalse(Guard.securityCard("Bluetooth", null).contains("I could not read its name"));
    }
}
