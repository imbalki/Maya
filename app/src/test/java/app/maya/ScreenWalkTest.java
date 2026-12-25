package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Production walk, nodeAt and container search through {@link ScreenWalk}, the same code Tools uses.
 */
public class ScreenWalkTest {

    private static final int W = 1080, H = 1920;

    @Test
    public void windowWithoutARootIsUnseenAfterReread() {
        ScreenWalk.Win empty = new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, "com.shop",
                null, 0, 0, W, H, true, true);
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(empty),
                500, 900, 500, 900, W, H, "Store", true, false, false, true, "com.shop");
        assertTrue(t.rereadThenUnseen);
        assertEquals(ScreenDecision.Outcome.UNSEEN, t.outcome);
        assertNull(ScreenWalk.nodeAt(Collections.singletonList(empty), 500, 900));
    }

    @Test
    public void wordlessTapInKnownMediaAppsIsOrdinaryAndWebViewStaysUnseen() {
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.apps.photos"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.GoogleCamera"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.youtube"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.spotify.music"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.apps.maps"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.waze"));
        assertFalse(ScreenDecision.ordinaryMediaApp("com.android.chrome"));
        assertFalse(ScreenDecision.ordinaryMediaApp("in.amazon.mShop.android.shopping"));
        assertFalse(ScreenDecision.ordinaryMediaApp("com.whatsapp"));

        ScreenWalk.Tree photo = ScreenWalk.Tree.canvas(0, 0, W, H);
        ScreenWalk.Touch gallery = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(photo, "com.google.android.apps.photos")),
                540, 960, W, H, false, false, "com.google.android.apps.photos");
        assertNull(gallery);
        ScreenWalk.Touch camera = ScreenWalk.missingOrBlank(ScreenWalk.Kind.LONG_PRESS,
                Collections.singletonList(win(ScreenWalk.Tree.canvas(0, 0, W, H), "com.google.android.GoogleCamera")),
                540, 960, W, H, false, false, "com.google.android.GoogleCamera");
        assertNull(camera);
        ScreenWalk.Touch video = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.canvas(0, 0, W, H), "com.google.android.youtube")),
                540, 960, W, H, false, false, "com.google.android.youtube");
        assertNull(video);
        ScreenWalk.Touch map = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.map(0, 0, W, H), "com.google.android.apps.maps")),
                540, 960, W, H, false, false, "com.google.android.apps.maps");
        assertNull(map);

        ScreenWalk.Touch shop = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.canvas(0, 0, W, H), "com.unknown.shop")),
                540, 960, W, H, true, true, "com.unknown.shop");
        assertEquals(ScreenDecision.Outcome.UNSEEN, shop.outcome);
        ScreenWalk.Touch web = ScreenWalk.missingOrBlank(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.webView(0, 0, W, H), "com.google.android.apps.maps")),
                540, 960, W, H, false, false, "com.google.android.apps.maps");
        assertEquals(ScreenDecision.Outcome.UNSEEN, web.outcome);
        assertTrue(ScreenWalk.ordinaryMediaSurface(photo, "com.google.android.apps.photos"));
        assertFalse(ScreenWalk.ordinaryMediaSurface(ScreenWalk.Tree.webView(0, 0, W, H),
                "com.google.android.apps.maps"));
        ScreenWalk.Tree inner = ScreenWalk.Tree.canvas(10, 10, 200, 200);
        ScreenWalk.Tree.webView(0, 0, W, H).add(inner);
        assertTrue("webViewClass looks at parents", ScreenWalk.webViewClass(inner));
        assertFalse(ScreenWalk.ordinaryMediaSurface(inner, "com.google.android.apps.maps"));
    }

    @Test
    public void canvasCheckoutTapIsUnseen() {
        ScreenWalk.Tree canvas = ScreenWalk.Tree.canvas(0, 0, W, H);
        ScreenWalk.Win win = win(canvas, "com.unknown.shop");
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(win),
                540, 960, 540, 960, W, H, "Checkout", true, false, false, true, "com.unknown.shop");
        assertFalse(t.rereadThenUnseen);
        assertEquals(ScreenDecision.Outcome.UNSEEN, t.outcome);
        assertTrue(ScreenWalk.largeBlank(canvas, W, H));
    }

    @Test
    public void mapSwipeIsSilentInAnOrdinaryAppAndThePersonsInAShop() {
        ScreenWalk.Tree map = ScreenWalk.Tree.map(0, 0, W, H);
        ScreenWalk.Win ordinary = win(map, "com.example.maps");
        ScreenWalk.Touch maps = ScreenWalk.touch(ScreenWalk.Kind.SWIPE, Collections.singletonList(ordinary),
                200, 800, 200, 400, W, H, "Map", false, false, false, false, "com.example.maps");
        assertEquals(ScreenDecision.Outcome.SILENT, maps.outcome);

        ScreenWalk.Win shop = win(map, "in.swiggy.android");
        ScreenWalk.Touch food = ScreenWalk.touch(ScreenWalk.Kind.SCROLL, Collections.singletonList(shop),
                200, 800, 200, 400, W, H, "Delivery", true, false, false, true, "in.swiggy.android");
        assertEquals(ScreenDecision.Outcome.PERSON, food.outcome);
    }

    @Test
    public void nestedOkUnderDeleteThisMessageClimbsPastSiblingButtons() {
        ScreenWalk.Tree ok = ScreenWalk.Tree.button("OK", 400, 900, 680, 1000);
        ScreenWalk.Tree cancel = ScreenWalk.Tree.button("Cancel", 700, 900, 980, 1000);
        ScreenWalk.Tree row = ScreenWalk.Tree.group(80, 880, 1000, 1080, ok, cancel);
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(80, 700, 1000, 1100,
                ScreenWalk.Tree.text("Delete this message?", 100, 720, 980, 800), row);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, panel);
        String c = ScreenWalk.containerText(ok, W, H);
        assertTrue(c, c.contains("Delete this message?"));
        assertFalse(c.trim().equals("OK"));
        ScreenWalk.N hit = ScreenWalk.nodeAt(Collections.singletonList(win(root, "com.whatsapp")), 500, 950);
        assertNotNull(hit);
        assertEquals("OK", hit.words());
        // Fresh wrappers, as A11yN on the phone: skip cannot use object identity.
        ScreenWalk.N again = hit.parent().child(0);
        assertTrue(hit.sameAs(again));
        assertFalse(hit == again);
    }

    @Test
    public void deleteDialogIsFoundWhenAComposerSitsBehindIt() {
        ScreenWalk.Tree ok = ScreenWalk.Tree.button("OK", 400, 900, 680, 1000);
        ScreenWalk.Tree cancel = ScreenWalk.Tree.button("Cancel", 700, 900, 980, 1000);
        ScreenWalk.Tree row = ScreenWalk.Tree.group(80, 880, 1000, 1080, ok, cancel);
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(80, 700, 1000, 1100,
                ScreenWalk.Tree.text("Delete this message?", 100, 720, 980, 800), row);
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", "id/compose_message_text", "Message", "text",
                20, 1800, 880, 1920);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 900, 1800, 1080, 1920);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, box, send, panel);
        setPkg(root, "com.whatsapp");
        String c = ScreenWalk.containerText(new ScreenWalk.Tree(ok), W, H);
        assertTrue("nested delete behind a composer: " + c, c.contains("Delete this message?"));
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(win(root, "com.whatsapp")),
                540, 950, 540, 950, W, H, "Asha", false, false, true, false, "com.whatsapp");
        assertTrue(ScreenDecision.deleteAsk(t.control, t.screen) || t.screen.inlineDelete);
        assertTrue(t.screen.hasMessageBox || t.screen.composerSend || t.containerText.contains("Delete"));
    }

    @Test
    public void childAndParentAlwaysReturnNewObjects() {
        ScreenWalk.Tree child = ScreenWalk.Tree.button("OK", 10, 10, 80, 80);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, child);
        ScreenWalk.N a = root.child(0);
        ScreenWalk.N b = root.child(0);
        assertFalse(a == b);
        assertTrue(a.sameAs(b));
        ScreenWalk.N p1 = a.parent();
        ScreenWalk.N p2 = b.parent();
        assertFalse(p1 == p2);
        assertTrue(p1.sameAs(p2));
        assertTrue(p1.sameAs(root));
    }

    @Test
    public void a11yNDeclaresSameAsOnThePhoneWrapper() throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!java.nio.file.Files.isRegularFile(p)) {
            p = java.nio.file.Paths.get("src/main/java/app/maya/Tools.java");
        }
        String src = new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(src.contains("return n.equals(b)"));
        assertTrue(src.contains("public boolean sameAs(ScreenWalk.N other)"));
    }

    @Test
    public void unnamedAmountBoxAndOrdinaryChatGoThroughTheWalk() {
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 900, 1800, 1080, 1920);
        ScreenWalk.Tree unnamed = ScreenWalk.Tree.edit("", "", "", "", 200, 800, 880, 900);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, unnamed, send);
        setPkg(root, "com.whatsapp");
        ScreenWalk.Touch pay = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(win(root, "com.whatsapp")),
                990, 1860, 990, 1860, W, H, "Asha", false, false, true, false, "com.whatsapp");
        assertEquals(ScreenDecision.Outcome.PERSON, pay.outcome);
        assertFalse(pay.screen.composerSend);

        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", "id/compose_message_text", "Message", "text",
                20, 1800, 880, 1920);
        ScreenWalk.Tree chat = ScreenWalk.Tree.group(0, 0, W, H, box, send);
        setPkg(chat, "com.whatsapp");
        ScreenWalk.Touch ordinary = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(chat, "com.whatsapp")),
                990, 1860, 990, 1860, W, H, "Asha", false, false, true, false, "com.whatsapp");
        assertTrue(ordinary.screen.composerSend);
        assertEquals(ScreenDecision.Outcome.SILENT, ordinary.outcome);

        ScreenWalk.Tree amount = ScreenWalk.Tree.edit("", "id/amount", "Amount", "decimal", 40, 1780, 200, 1920);
        ScreenWalk.Tree note = ScreenWalk.Tree.edit("thanks", "", "Add a note", "text", 220, 1780, 700, 1920);
        ScreenWalk.Tree both = ScreenWalk.Tree.group(0, 0, W, H, amount, note, send);
        setPkg(both, "com.whatsapp");
        ScreenWalk.Touch mix = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(win(both, "com.whatsapp")),
                990, 1860, 990, 1860, W, H, "Send money", false, false, true, false, "com.whatsapp");
        assertFalse(mix.screen.composerSend);
        assertEquals(ScreenDecision.Outcome.PERSON, mix.outcome);
    }

    @Test
    public void smallUnlabeledIconOnAReadableScreenStaysAsToday() {
        ScreenWalk.Tree icon = new ScreenWalk.Tree("", "id/star", "", "com.notes", "", "",
                40, 40, 88, 88, true, false, false, true, false);
        ScreenWalk.Tree label = ScreenWalk.Tree.text("Notes", 20, 200, 400, 260);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, icon, label);
        setPkg(root, "com.notes");
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(win(root, "com.notes")),
                64, 64, 64, 64, W, H, "Notes", false, false, false, false, "com.notes");
        assertFalse(ScreenWalk.largeBlank(icon, W, H));
        assertEquals(ScreenDecision.Outcome.SILENT, t.outcome);
    }

    @Test
    public void phoneTapScrollAndSwipeUseTheSameMissingOrBlankGate() throws Exception {
        java.nio.file.Path p = java.nio.file.Paths.get("app/src/main/java/app/maya/Tools.java");
        if (!java.nio.file.Files.isRegularFile(p)) {
            p = java.nio.file.Paths.get("src/main/java/app/maya/Tools.java");
        }
        String src = new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(src.contains("ScreenWalk.missingOrBlank"));
        assertTrue(src.contains("ScreenWalk.collect"));
        assertTrue(src.contains("ScreenWalk.containerText"));
        assertTrue(src.contains("gateTouch(longPress ? ScreenWalk.Kind.LONG_PRESS : ScreenWalk.Kind.TAP"));
        assertTrue(src.contains("gateTouch(ScreenWalk.Kind.SCROLL"));
        assertTrue(src.contains("gateTouch(tap ? ScreenWalk.Kind.TAP : ScreenWalk.Kind.SWIPE"));
        assertFalse("a finger swipe has no scrolling exception", src.contains("onlyScrolling"));
        assertTrue("phone scene uses the usable height above the keyboard",
                src.contains("usableScreenH"));
    }

    @Test
    public void articleOrMainWrapperIsNotTheAroundArea() {
        ScreenWalk.Tree link = ScreenWalk.Tree.button("Read more", 40, 1600, 400, 1680);
        ScreenWalk.Tree prose = ScreenWalk.Tree.text("payment method UPI Total ₹ 850", 40, 200, 1000, 400);
        ScreenWalk.Tree article = new ScreenWalk.Tree("", "id/article", "", "com.news", "", "Article",
                0, 80, W, 1700, false, false, false, true, false).add(prose, link);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, article);
        String c = ScreenWalk.containerText(new ScreenWalk.Tree(link), W, H);
        assertFalse("article prose is not around the link: " + c, c.contains("payment method"));
        assertFalse(c.contains("₹ 850"));
        assertTrue(ScreenWalk.pageLikeContainer(article, W * H));

        ScreenWalk.Tree local = ScreenWalk.Tree.group(40, 1500, 500, 1700,
                ScreenWalk.Tree.text("Continue reading", 40, 1500, 400, 1560), link);
        String around = ScreenWalk.containerText(new ScreenWalk.Tree(link), W, H);
        assertTrue(around, around.contains("Continue reading"));
    }

    @Test
    public void keyboardOpenUnnamedComposerStaysAMessage() {
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", "", "", "text", 20, 1000, 880, 1140);
        ScreenWalk.Tree send = ScreenWalk.Tree.button("Send", 900, 1000, 1080, 1140);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, box, send);
        setPkg(root, "com.whatsapp");
        ScreenWalk.Win app = win(root, "com.whatsapp");
        ScreenWalk.Win ime = new ScreenWalk.Win(ScreenDecision.WIN_INPUT_METHOD, 2,
                "com.google.android.inputmethod.latin", null, 0, 1200, W, H, false, false);
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, Arrays.asList(app, ime),
                990, 1070, 990, 1070, W, H, "Asha", false, false, true, false, "com.whatsapp");
        assertTrue(t.screen.composerSend);
        assertEquals(ScreenDecision.Outcome.SILENT, t.outcome);
        assertEquals(1200, ScreenWalk.imeTop(Arrays.asList(app, ime), H));
        assertEquals(1200, ScreenDecision.usableScreenH(H, 1200));

        ScreenWalk.Touch closed = ScreenWalk.touch(ScreenWalk.Kind.TAP, Collections.singletonList(app),
                990, 1070, 990, 1070, W, H, "Asha", false, false, true, false, "com.whatsapp");
        assertFalse("without the keyboard the same mid-screen box is not the composer strip",
                closed.screen.composerSend);
    }

    private static ScreenWalk.Win win(ScreenWalk.Tree root, String pkg) {
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, pkg, root, 0, 0, W, H, true, true);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }
}
