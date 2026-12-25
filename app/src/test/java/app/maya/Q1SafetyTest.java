package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * QA C4: an ordinary scroll or vertical swipe on a list must not raise UNSEEN or PERSON.
 * Production {@link ScreenWalk#onlyScrolling} and {@link ScreenWalk#touch}.
 */
public class Q1SafetyTest {

    private static final int W = 1080, H = 1920;

    @Test
    public void scrollAndVerticalSwipeOnAListAreSilent() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        assertSilentScroll(page, ScreenWalk.Kind.SCROLL);
        assertSilentScroll(page, ScreenWalk.Kind.SWIPE);
        assertSilentScroll(page, ScreenWalk.Kind.ROUTINE);
        assertSilentScroll(page, ScreenWalk.Kind.GESTURE);
        assertTrue(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SCROLL, page, 540, 1400, 540, 800, W, H));
        assertTrue(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, page, 255, 1600, 255, 1000, W, H));
    }

    @Test
    public void listScrollStaysSilentWhenAFullWalkWouldBeCutShort() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        ScreenDecision.Control unlabeled = ScreenDecision.control("", "", "button", false, false, false);
        ScreenDecision.Screen cut = ScreenDecision.browserPage("checkout", "https://shop.example/pay",
                "", false, false, null, true, true);
        ScreenDecision.Outcome walked = ScreenDecision.decide(unlabeled, cut);
        assertTrue("today's unread unlabeled browser control is UNSEEN or PERSON, not silent",
                walked == ScreenDecision.Outcome.UNSEEN || walked == ScreenDecision.Outcome.PERSON);
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.SCROLL, page, 540, 1400, 540, 800, W, H,
                "checkout", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, t.outcome);
        assertFalse(t.rereadThenUnseen);
    }

    @Test
    public void listScrollOnACheckoutPageIsSilent() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        ScreenWalk.Touch scroll = ScreenWalk.touch(ScreenWalk.Kind.SCROLL, page, 540, 1400, 540, 800, W, H,
                "Test Shop checkout", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, scroll.outcome);
        ScreenWalk.Touch swipe = ScreenWalk.touch(ScreenWalk.Kind.SWIPE, page, 540, 1600, 540, 1000, W, H,
                "Test Shop checkout", true, true, false, true, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, swipe.outcome);
        ScreenWalk.Tree pay = ScreenWalk.Tree.button("Pay \u20b9 850", 40, 200, 500, 300);
        ScreenWalk.Tree root = ScreenWalk.Tree.scrollWeb(0, 80, W, H, pay, colours(400));
        ScreenWalk.Touch tapPay = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(root, "com.android.chrome")),
                200, 250, 200, 250, W, H, "Test Shop checkout", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.PERSON, tapPay.outcome);
    }

    @Test
    public void slideToPayBuySendDeleteCallPostStayStrict() {
        assertNotOnlyScrolling(labeledStroke("Slide to pay", 40, 1600, 1040, 1720));
        assertNotOnlyScrolling(labeledStroke("Swipe to buy", 40, 1600, 1040, 1720));
        assertNotOnlyScrolling(labeledStroke("Slide to send", 40, 1600, 1040, 1720));
        assertNotOnlyScrolling(labeledStroke("Swipe to delete", 40, 1600, 1040, 1720));
        assertNotOnlyScrolling(labeledStroke("Swipe to call", 40, 1600, 1040, 1720));
        assertNotOnlyScrolling(labeledStroke("Slide to post", 40, 1600, 1040, 1720));
    }

    @Test
    public void seekBarAndMoneySliderStayStrict() {
        ScreenWalk.Tree seek = ScreenWalk.Tree.seekBar("Amount", 40, 900, 1040, 980);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, seek);
        List<ScreenWalk.Win> chrome = Collections.singletonList(win(page, "com.android.chrome"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, chrome, 80, 940, 900, 940, W, H));
        List<ScreenWalk.Win> bank = Collections.singletonList(win(page, "com.phonepe.app"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, bank, 80, 940, 900, 940, W, H));
        ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.SWIPE, bank, 80, 940, 900, 940, W, H,
                "Pay", true, false, false, true, "com.phonepe.app");
        assertTrue("money slider is not silent scrolling",
                t.outcome == ScreenDecision.Outcome.PERSON || t.outcome == ScreenDecision.Outcome.UNSEEN);
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SCROLL, bank, 80, 940, 900, 940, W, H));
    }

    @Test
    public void unlabeledWebSliderIsNotOnlyScrollingInEitherDirection() {
        ScreenWalk.Tree track = ScreenWalk.Tree.unlabeledTrack(40, 900, 1040, 960);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, track);
        List<ScreenWalk.Win> wins = Collections.singletonList(win(page, "com.android.chrome"));
        assertFalse("horizontal over unlabeled track",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 80, 930, 900, 930, W, H));
        assertFalse("vertical over unlabeled track",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 540, 1400, 540, 400, W, H));
        ScreenWalk.Tree vtrack = ScreenWalk.Tree.unlabeledTrack(1000, 200, 1060, 1600);
        List<ScreenWalk.Win> vpage = Collections.singletonList(win(ScreenWalk.Tree.scrollWeb(0, 80, W, H, vtrack),
                "com.android.chrome"));
        assertFalse("horizontal over unlabeled vertical track",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, vpage, 80, 900, 1040, 900, W, H));
        assertFalse("vertical over unlabeled vertical track",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, vpage, 1030, 1400, 1030, 400, W, H));
    }

    @Test
    public void horizontalStrokeOverSmallUnlabeledThumbOrButtonStaysStrict() {
        ScreenWalk.Tree thumb = ScreenWalk.Tree.unlabeledTrack(200, 900, 280, 980);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, thumb);
        List<ScreenWalk.Win> wins = Collections.singletonList(win(page, "com.android.chrome"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 220, 940, 800, 940, W, H));
        ScreenWalk.Tree btn = new ScreenWalk.Tree("", "", "", "", "", "android.widget.Button",
                40, 900, 200, 980, true, false, false, true, false);
        List<ScreenWalk.Win> withBtn = Collections.singletonList(win(ScreenWalk.Tree.scrollWeb(0, 80, W, H, btn),
                "com.android.chrome"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, withBtn, 80, 940, 700, 940, W, H));
    }

    @Test
    public void swipeOnAListRowThatCanDeleteOrCallStaysStrict() {
        ScreenWalk.Tree row = ScreenWalk.Tree.button("Asha", 20, 800, 1060, 920);
        ScreenWalk.Tree list = ScreenWalk.Tree.list(0, 80, W, H, row,
                ScreenWalk.Tree.button("Ben", 20, 940, 1060, 1060));
        List<ScreenWalk.Win> wins = Collections.singletonList(win(list, "com.whatsapp"));
        assertFalse("horizontal row swipe",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 200, 860, 900, 860, W, H));
        assertTrue("vertical scroll on the same list is only scrolling",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SCROLL, wins, 200, 1400, 200, 800, W, H));
    }

    @Test
    public void permissionDialogAndMayaScreensAreNotOnlyScrolling() {
        ScreenWalk.Tree allow = ScreenWalk.Tree.button("Allow", 200, 900, 500, 1000);
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(40, 700, 1040, 1200,
                ScreenWalk.Tree.text("Allow contacts?", 80, 740, 1000, 820), allow);
        ScreenWalk.Win sys = new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 2,
                "com.google.android.permissioncontroller", panel, 0, 400, W, 1400, true, true);
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, Collections.singletonList(sys),
                300, 950, 300, 700, W, H));
        ScreenWalk.Tree maya = ScreenWalk.Tree.list(0, 80, W, H, ScreenWalk.Tree.text("Chats", 40, 200, 400, 260));
        List<ScreenWalk.Win> own = Collections.singletonList(win(maya, "app.maya"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SCROLL, own, 200, 1400, 200, 800, W, H));
    }

    @Test
    public void switchOnThePathIsNotOnlyScrolling() {
        ScreenWalk.Tree sw = ScreenWalk.Tree.toggle("Wi-Fi", 800, 900, 1000, 980);
        ScreenWalk.Tree page = ScreenWalk.Tree.list(0, 80, W, H, sw);
        List<ScreenWalk.Win> wins = Collections.singletonList(win(page, "com.android.settings"));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 900, 940, 900, 400, W, H));
    }

    @Test
    public void blankShopSurfaceStaysThePersonsAndAShortStrokeKeepsTapChecks() {
        ScreenWalk.Tree canvas = ScreenWalk.Tree.canvas(0, 0, W, H);
        ScreenWalk.Touch shop = ScreenWalk.touch(ScreenWalk.Kind.SWIPE,
                Collections.singletonList(win(canvas, "com.unknown.shop")),
                200, 800, 200, 400, W, H, "Checkout", true, false, false, true, "com.unknown.shop");
        assertEquals(ScreenDecision.Outcome.PERSON, shop.outcome);
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        assertFalse("short stroke is a tap",
                ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, page, 540, 900, 540, 908, W, H));
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.TAP, page, 540, 900, 540, 900, W, H));
        ScreenWalk.Tree post = ScreenWalk.Tree.button("Post", 40, 200, 300, 280);
        ScreenWalk.Touch tapPost = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.scrollWeb(0, 80, W, H, post), "com.android.chrome")),
                120, 240, 120, 240, W, H, "Post", false, true, false, false, "com.android.chrome");
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(ScreenWalk.Tree.scrollWeb(0, 80, W, H, post), "com.android.chrome")),
                120, 240, 120, 240, W, H));
        assertNotNull(tapPost);
    }

    @Test
    public void phoneAndBrowserPathsCallTheSameRule() throws Exception {
        String tools = read("app/src/main/java/app/maya/Tools.java");
        assertTrue(tools.contains("ScreenWalk.onlyScrolling(ScreenWalk.Kind.SCROLL"));
        assertTrue(tools.contains("ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE"));
        assertTrue("routine and do_steps reuse scroll/swipe", tools.contains("case \"scroll\": r = scroll(a);"));
        assertTrue(tools.contains("case \"swipe\": r = swipe(a);"));
        assertTrue("public post uses composer draft", tools.contains("SafetyNet.cardDraft(scr, focusedDraft())"));
        assertTrue("one collectWalk retries overtime", tools.contains("ScreenWalk.collectRetrying("));
        assertTrue("Stop still works on the long read", tools.contains("stoppedNow() != null"));
        assertTrue("only a real text field counts as the focused box", tools.contains("if (f != null && f.isEditable()) return f;"));
        assertFalse("a focused button or link is never the box", tools.contains("if (focused != null) return focused;"));
        String walk = read("app/src/main/java/app/maya/ScreenWalk.java");
        int logAt = walk.indexOf("walk cut cause=");
        assertTrue("cut-short log names cause, ms, visits, window type", logAt > 0);
        String logLine = walk.substring(logAt, Math.min(walk.length(), logAt + 120));
        assertTrue(logLine.contains(" ms="));
        assertTrue(logLine.contains(" visits="));
        assertTrue(logLine.contains(" winType="));
        assertFalse(logLine.contains("getText"));
        assertFalse(logLine.contains("pkg"));
        assertTrue("swipe cards say Swipe", tools.contains("strokeCard(true,"));
        assertTrue("post card names the app once", tools.contains("strokeCard(swipe, label, null)"));
        String bubble = read("app/src/main/java/app/maya/Bubble.java");
        assertTrue("pay-yourself opens like an approve card",
                bubble.contains("action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN"));
        String browser = read("app/src/main/java/app/maya/BrowserTools.java");
        int i = browser.indexOf("private String scroll(String key, boolean up)");
        int j = browser.indexOf("private JSONObject screenshot", i);
        String method = browser.substring(i, j);
        assertTrue(method.contains("Browser.wheel"));
        assertFalse(method.contains("ScreenDecision.decide"));
        assertFalse(method.contains("askPayYourself"));
        assertFalse(method.contains("swipeGate"));
    }

    @Test
    public void overtimeFirstWalkThenFullReadGoesOn() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        final int[] calls = {0};
        ScreenWalk.WindowSource src = () -> {
            calls[0]++;
            return page;
        };
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(src, null, W, H, now - 1, now + 2_000_000_000L, () -> false);
        assertEquals(2, calls[0]);
        assertFalse("second walk with a real budget is complete", w.partMissing);
        assertFalse(w.overtime);
    }

    @Test
    public void overtimeThenStillOvertimeStaysUnread() {
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(() -> page, null, W, H, now - 1, now - 1, () -> false);
        assertTrue(w.partMissing);
        assertTrue(w.overtime);
        assertEquals("overtime", w.cutCause);
        assertTrue(ScreenWalk.shouldRetry(w));
    }

    @Test
    public void coldRootThenFullReadGoesOn() {
        ScreenWalk.Win missing = new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, "com.android.chrome",
                null, 0, 0, W, H, true, true);
        List<ScreenWalk.Win> page = Collections.singletonList(win(colourPage(), "com.android.chrome"));
        final int[] calls = {0};
        ScreenWalk.WindowSource src = () -> {
            calls[0]++;
            return calls[0] == 1 ? Collections.singletonList(missing) : page;
        };
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(src, null, W, H, Long.MAX_VALUE, Long.MAX_VALUE, () -> false);
        assertEquals(2, calls[0]);
        assertFalse(w.partMissing);
        assertEquals("no_root", ScreenWalk.collect(Collections.singletonList(missing), null, W, H, -1L).cutCause);
    }

    @Test
    public void emptyTextBoxOnUnreadAndReadOrdinaryPageIsSilent() {
        ScreenDecision.Control box = ScreenDecision.control("", "", "edit", false, false, false, true);
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        ScreenDecision.Screen read = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), false, false);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(box, unread));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(box, read));
        ScreenWalk.Tree edit = ScreenWalk.Tree.edit("", "", "", "", 40, 400, 1040, 700);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H,
                ScreenWalk.Tree.text("A short note", 40, 200, 1000, 260), edit);
        List<ScreenWalk.Win> wins = new ArrayList<>();
        wins.add(win(page, "com.android.chrome"));
        wins.add(emptyDialog("com.android.chrome"));
        ScreenWalk.Touch unreadTap = ScreenWalk.touch(ScreenWalk.Kind.TAP, wins, 500, 550, 500, 550, W, H,
                "Notes", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, unreadTap.outcome);
        ScreenWalk.Touch readTap = ScreenWalk.touch(ScreenWalk.Kind.TAP,
                Collections.singletonList(win(page, "com.android.chrome")),
                500, 550, 500, 550, W, H, "Notes", false, true, false, false, "com.android.chrome");
        assertEquals(ScreenDecision.Outcome.SILENT, readTap.outcome);
    }

    @Test
    public void cardNumberBoxAndMoneyAppKeepTodaysUnreadAnswer() {
        ScreenDecision.Control card = ScreenDecision.control("", "card_number", "edit", false, false, false, true);
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        assertTrue(ScreenDecision.secretField(card));
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(card, unread));
        ScreenDecision.Control pin = ScreenDecision.control("", "upi_pin", "edit", false, false, false, true);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(pin, unread));
        ScreenDecision.Control password = ScreenDecision.control("", "pwd", "password", false, false, false, true);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(password, unread));
        ScreenDecision.Control amount = ScreenDecision.control("", "", "edit", false, false, false, true);
        ScreenDecision.Screen pay = ScreenDecision.browserPage("Pay", "https://pay.example", "",
                true, false, Collections.singletonList("Pay"), true, true);
        assertTrue(pay.place == ScreenDecision.Place.PAYING || pay.shopOrPayApp || pay.paymentSigns);
        ScreenDecision.Outcome payOut = ScreenDecision.decide(amount, pay);
        assertTrue(payOut == ScreenDecision.Outcome.PERSON || payOut == ScreenDecision.Outcome.UNSEEN);
        ScreenDecision.Control icon = ScreenDecision.control("", "icon", "button", false, false, false, false);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(icon, unread));
    }

    @Test
    public void emptyDialogMakesUnreadAndStatusBarDoesNot() {
        ScreenWalk.Tree note = ScreenWalk.Tree.scrollWeb(0, 80, W, H,
                ScreenWalk.Tree.text("A short note", 40, 200, 1000, 260));
        List<ScreenWalk.Win> withDialog = new ArrayList<>();
        withDialog.add(win(note, "com.android.chrome"));
        withDialog.add(emptyDialog("com.android.chrome"));
        ScreenWalk.Walk dialogWalk = ScreenWalk.collect(withDialog, null, W, H, -1L);
        assertTrue(dialogWalk.partMissing);
        assertEquals("empty_dialog", dialogWalk.cutCause);
        assertEquals(ScreenDecision.WIN_APPLICATION, dialogWalk.cutWinType);

        List<ScreenWalk.Win> withChrome = new ArrayList<>();
        withChrome.add(win(note, "com.android.chrome"));
        withChrome.add(statusBar());
        withChrome.add(keyboard());
        withChrome.add(mayaBubble());
        ScreenWalk.Walk chromeWalk = ScreenWalk.collect(withChrome, null, W, H, -1L);
        assertFalse("status, keyboard and Maya must not make the page unread", chromeWalk.partMissing);
        assertTrue(chromeWalk.cutCause == null || chromeWalk.cutCause.isEmpty());
    }

    @Test
    public void fakeEditableGetsTheEmptyFieldExemption() {
        ScreenDecision.Control fake = ScreenDecision.control("", "", "edit", false, false, false, true);
        ScreenDecision.Screen unread = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Collections.singletonList("paragraph"), true, true);
        assertTrue("isEditable is the rule; a fake editable is treated as a field",
                ScreenDecision.emptyOrdinaryField(fake, unread));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(fake, unread));
    }

    private static void assertSilentScroll(List<ScreenWalk.Win> page, ScreenWalk.Kind kind) {
        ScreenWalk.Touch t = ScreenWalk.touch(kind, page, 540, 1400, 540, 800, W, H,
                "Test Shop checkout", false, true, false, false, "com.android.chrome");
        assertEquals(kind.name(), ScreenDecision.Outcome.SILENT, t.outcome);
        assertFalse(t.rereadThenUnseen);
    }

    private static void assertNotOnlyScrolling(List<ScreenWalk.Win> wins) {
        assertFalse(ScreenWalk.onlyScrolling(ScreenWalk.Kind.SWIPE, wins, 80, 1660, 900, 1660, W, H));
    }

    private static List<ScreenWalk.Win> labeledStroke(String words, int l, int t, int r, int b) {
        ScreenWalk.Tree ctl = ScreenWalk.Tree.button(words, l, t, r, b);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 80, W, H, ctl);
        return Collections.singletonList(win(page, "com.android.chrome"));
    }

    private static ScreenWalk.Tree colourPage() {
        return ScreenWalk.Tree.scrollWeb(0, 80, W, H, colours(200));
    }

    private static ScreenWalk.Tree colours(int top) {
        List<ScreenWalk.Tree> rows = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            int y = top + i * 28;
            rows.add(ScreenWalk.Tree.text("Colour " + (i + 1), 40, y, 1000, y + 24));
        }
        return ScreenWalk.Tree.group(0, top, W, top + 60 * 28, rows.toArray(new ScreenWalk.Tree[0]));
    }

    private static ScreenWalk.Win win(ScreenWalk.Tree root, String pkg) {
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 1, pkg, root, 0, 0, W, H, true, true);
    }

    private static ScreenWalk.Win emptyDialog(String pkg) {
        ScreenWalk.Tree panel = ScreenWalk.Tree.group(200, 100, 880, 200);
        setPkg(panel, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, pkg, panel, 200, 100, 880, 200, false, false);
    }

    private static ScreenWalk.Win statusBar() {
        ScreenWalk.Tree clock = ScreenWalk.Tree.text("", 0, 0, W, 72);
        setPkg(clock, "com.android.systemui");
        return new ScreenWalk.Win(ScreenDecision.WIN_SYSTEM, 3, "com.android.systemui", clock, 0, 0, W, 72, false, false);
    }

    private static ScreenWalk.Win keyboard() {
        ScreenWalk.Tree keys = ScreenWalk.Tree.group(0, 1100, W, H);
        setPkg(keys, "com.google.android.inputmethod.latin");
        return new ScreenWalk.Win(ScreenDecision.WIN_INPUT_METHOD, 4, "com.google.android.inputmethod.latin",
                keys, 0, 1100, W, H, true, true);
    }

    private static ScreenWalk.Win mayaBubble() {
        ScreenWalk.Tree bubble = ScreenWalk.Tree.group(800, 1600, 1040, 1840);
        setPkg(bubble, "app.maya");
        return new ScreenWalk.Win(ScreenDecision.WIN_A11Y_OVERLAY, 5, "app.maya", bubble, 800, 1600, 1040, 1840, true, true);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }

    private static String read(String rel) throws Exception {
        Path p = Paths.get(rel);
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/" + Paths.get(rel).getFileName());
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }
}
