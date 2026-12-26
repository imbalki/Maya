package app.maya;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Ordinary screens are read steadily; what must ask still asks. All words and screens here are made up. */
public class SteadyReadingTest {
    private static final int W = 1080, H = 2400;
    private static final String APP = "com.example.garden", CHROME = "com.android.chrome";
    private static final String BAR = CHROME + ":id/url_bar";

    // ---------------------------------------------------------------- a row under an empty layer or a floating button

    @Test
    public void aRowUnderAnEmptyLayerIsReached() {
        for (String cls : new String[]{"android.widget.FrameLayout", "android.view.View", "android.view.ViewGroup", ""}) {
            List<ScreenWalk.Win> s = one(screen(layer(cls, false), row("Watering plan", 2000)), APP);
            ScreenWalk.N hit = ScreenWalk.nodeAt(s, 340, 2060);
            assertEquals(cls, "Watering plan", hit.words());
            assertNull(cls, gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, APP));
        }
    }

    @Test
    public void anEmptyLayerOverNothingStaysUnread() {
        List<ScreenWalk.Win> s = one(screen(layer("android.widget.FrameLayout", false), row("Watering plan", 2000)), APP);
        assertEquals(ScreenDecision.Outcome.UNSEEN, gate(ScreenWalk.Kind.TAP, s, 340, 900, false, APP).outcome);
    }

    @Test
    public void drawnClickableAndWebLayersAreNeverLookedThrough() {
        for (String cls : new String[]{"android.view.SurfaceView", "android.view.TextureView", "MapView",
                "android.webkit.WebView", "com.example.garden.DrawnSheet"}) {
            List<ScreenWalk.Win> s = one(screen(layer(cls, false), row("Watering plan", 2000)), APP);
            assertEquals(cls, ScreenDecision.Outcome.UNSEEN, gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, APP).outcome);
        }
        List<ScreenWalk.Win> s = one(screen(layer("android.view.View", true), row("Watering plan", 2000)), APP);
        assertEquals("it takes the touch itself", ScreenDecision.Outcome.UNSEEN,
                gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, APP).outcome);
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 0, W, H, row("Read more", 2000), layer("android.view.View", false));
        assertEquals("in a web page the layer on top is what is pressed", ScreenDecision.Outcome.UNSEEN,
                gate(ScreenWalk.Kind.TAP, one(ScreenWalk.Tree.group(0, 0, W, H, page), CHROME), 340, 2060, false, CHROME).outcome);
    }

    @Test
    public void shopsAndPayingAppsKeepWhatLiesOnTop() {
        List<ScreenWalk.Win> s = one(screen(layer("android.view.View", false), row("Watering plan", 2000)), APP);
        assertEquals("a money app", ScreenDecision.Outcome.UNSEEN, gate(ScreenWalk.Kind.TAP, s, 340, 2060, true, APP).outcome);
        assertEquals(ScreenDecision.Outcome.PERSON, gate(ScreenWalk.Kind.SWIPE, s, 340, 2060, true, APP).outcome);
        String shop = "in.swiggy.android";
        s = one(screen(layer("android.view.View", false), row("Order details", 2000)), shop);
        assertEquals("", ScreenWalk.nodeAt(s, 340, 2060).words());
        assertEquals(ScreenDecision.Outcome.UNSEEN, gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, shop).outcome);
    }

    @Test
    public void theRowUnderAFloatingButtonIsPressedWhereItShows() {
        ScreenWalk.Tree row = row("Watering plan", 2000);
        ScreenWalk.Tree find = ScreenWalk.Tree.button("Find", 240, 2030, 840, 2180);
        List<ScreenWalk.Win> s = one(ScreenWalk.Tree.group(0, 0, W, H, row, find), APP);
        assertTrue(ScreenWalk.otherButton(row, ScreenWalk.nodeAt(s, 540, 2070)));
        int[] at = ScreenWalk.clearPoint(s, row);
        assertNotNull(at);
        ScreenWalk.N hit = ScreenWalk.nodeAt(s, at[0], at[1]);
        assertFalse(ScreenWalk.otherButton(row, hit));
        assertTrue(ScreenWalk.press(hit).sameAs(row));

        ScreenWalk.Tree wide = ScreenWalk.Tree.button("Find", 0, 1990, W, 2180);
        assertNull("nothing of it shows: scroll", ScreenWalk.clearPoint(one(ScreenWalk.Tree.group(0, 0, W, H,
                row("Watering plan", 2000), wide), APP), row));

        ScreenWalk.Tree free = row("Pruning", 1000);
        assertArrayEquals(new int[]{540, 1070}, ScreenWalk.clearPoint(one(ScreenWalk.Tree.group(0, 0, W, H, free), APP), free));
    }

    @Test
    public void aButtonInsideTheRowIsNotAimedAtByMistake() {
        ScreenWalk.Tree delete = ScreenWalk.Tree.button("Delete", 100, 2010, 400, 2130);
        ScreenWalk.Tree row = row("Watering plan", 2000).add(delete);
        ScreenWalk.Tree find = ScreenWalk.Tree.button("Find", 440, 1990, 900, 2180);
        List<ScreenWalk.Win> s = one(ScreenWalk.Tree.group(0, 0, W, H, row, find), APP);
        int[] at = ScreenWalk.clearPoint(s, row);
        assertNotNull(at);
        assertTrue("not on Delete", ScreenWalk.press(ScreenWalk.nodeAt(s, at[0], at[1])).sameAs(row));
    }

    @Test
    public void aRowIsNamedByTheWordsDeeperInIt() {
        ScreenWalk.Tree row = clickable(0, 2000, W, 2140);
        row.add(ScreenWalk.Tree.group(0, 2000, W, 2140, ScreenWalk.Tree.group(40, 2000, W, 2140,
                ScreenWalk.Tree.text("Watering plan", 40, 2020, 700, 2080))));
        assertFalse(ScreenWalk.nameless(row));
        assertEquals(Collections.singletonList("Watering plan"), ScreenWalk.innerWords(row));
        ScreenWalk.Tree other = clickable(0, 2000, W, 2140);
        other.add(ScreenWalk.Tree.group(0, 2000, W, 2140, ScreenWalk.Tree.button("Reply", 40, 2020, 200, 2080),
                ScreenWalk.Tree.edit("typed", "", "", "text", 300, 2020, 700, 2080)));
        assertTrue("another button's words or typed ones don't name it", ScreenWalk.nameless(other));
    }

    // ---------------------------------------------------------------- a screen that is still changing

    @Test
    public void aWindowThatIsStillOpeningIsWaitedFor() {
        ScreenWalk.Win page = page(row("Colours", 600));
        ScreenWalk.Win opening = rootless(3, 0, 300, W, H, true);
        int[] reads = {0};
        ScreenWalk.WindowSource src = () -> ++reads[0] < 4 ? Arrays.asList(page, opening) : Collections.singletonList(page);
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(src, null, W, H, now + 300_000_000L, now + 4_000_000_000L, () -> false);
        assertFalse("read once it had settled", w.partMissing);
        assertEquals(4, reads[0]);
        assertTrue(w.retried);
    }

    @Test
    public void theWaitEndsAndStopEndsItAtOnce() {
        ScreenWalk.Win page = page(row("Colours", 600)), opening = rootless(3, 0, 300, W, H, true);
        long now = System.nanoTime();
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(() -> Arrays.asList(page, opening), null, W, H,
                now + 300_000_000L, now + 4_000_000_000L, () -> false);
        assertTrue("it never came: unread", w.partMissing);
        assertTrue(System.nanoTime() - now < 4_000_000_000L);
        int[] reads = {0};
        now = System.nanoTime();
        w = ScreenWalk.collectRetrying(() -> {
            reads[0]++;
            return Arrays.asList(page, opening);
        }, null, W, H, now + 300_000_000L, now + 4_000_000_000L, () -> reads[0] >= 2);
        assertTrue(w.partMissing);
        assertEquals(2, reads[0]);
    }

    @Test
    public void onlyAWindowThatCanMatterMakesThePageUnread() {
        ScreenWalk.Tree more = row("Continue", 600);
        ScreenWalk.Win page = page(more);
        assertFalse("under the page", walk(more, page, rootless(1, 0, 0, W, H, false)).partMissing);
        assertFalse("a small one elsewhere", walk(more, page, rootless(3, 600, 1800, 1040, 2050, false)).partMissing);
        assertTrue("over the control", walk(more, page, rootless(3, 0, 500, W, 900, false)).partMissing);
        assertTrue("a sheet under it on the screen may tell a total", walk(more, page, rootless(3, 0, 1300, W, H, false)).partMissing);
        assertTrue("in use", walk(more, page, rootless(3, 600, 1800, 1040, 2050, true)).partMissing);
        assertTrue("its own window", walk(more, rootless(2, 0, 0, W, H, true)).partMissing);
    }

    // ---------------------------------------------------------------- a browser's own controls

    @Test
    public void enterInTheAddressBarOnlyOpensAPage() {
        for (String typed : new String[]{"garden.example", "https://garden.example/roses?page=2", "how to prune roses",
                "garden.example:8080/a", "localhost:3000", "roses: when to prune", "send flowers"}) {
            assertTrue(typed, SafetyNet.addressEnter(CHROME, BAR, typed, true));
        }
        for (String typed : new String[]{"javascript:document.forms[0].submit()", "tel:000", "sms:000", "upi://pay?am=1",
                "intent://x#Intent;end", "mailto:a", "javascript: go()", "tel: 000", "data:text/html,x", "", null}) {
            assertFalse(String.valueOf(typed), SafetyNet.addressEnter(CHROME, BAR, typed, true));
        }
        assertFalse("a box in a web page", SafetyNet.addressEnter(CHROME, BAR, "garden.example", false));
        assertFalse("another box", SafetyNet.addressEnter(CHROME, CHROME + ":id/message", "garden.example", true));
        assertFalse("another app", SafetyNet.addressEnter(APP, BAR, "garden.example", true));
        assertFalse("a page's own id", SafetyNet.addressEnter(CHROME, "url_bar", "garden.example", true));
    }

    @Test
    public void theBrowsersOwnButtonsAreNavigation() {
        for (String l : new String[]{"Home", "Back", "Refresh", "Reload", "Switch or close tabs",
                "3 open tabs, tap to switch tabs"}) {
            assertTrue(l, SafetyNet.browserButton(CHROME, "", Collections.singletonList(l), true));
            assertFalse(l + " in a web page", SafetyNet.browserButton(CHROME, "", Collections.singletonList(l), false));
            assertFalse(l + " in another app", SafetyNet.browserButton(APP, "", Collections.singletonList(l), true));
        }
        assertTrue(SafetyNet.browserButton(CHROME, CHROME + ":id/home_button", Collections.singletonList("Start page"), true));
        for (String l : new String[]{"Send", "Post", "Pay", "Buy now", "Call", "Delete", "Share", "OK", "Home delivery, pay now"}) {
            assertFalse(l, SafetyNet.browserButton(CHROME, "", Collections.singletonList(l), true));
            assertFalse(l, SafetyNet.browserButton(CHROME, "", Arrays.asList("Home", l), true));
        }
        assertFalse("no words", SafetyNet.browserButton(CHROME, "", Collections.<String>emptyList(), true));
    }

    @Test
    public void aLookAlikeInAWebPageIsPartOfThePage() {
        ScreenWalk.Tree home = ScreenWalk.Tree.button("Home", "", CHROME + ":id/home_button", 20, 100, 140, 220);
        ScreenWalk.Tree fake = ScreenWalk.Tree.button("Home", "", CHROME + ":id/home_button", 20, 700, 140, 820);
        ScreenWalk.Tree deep = ScreenWalk.Tree.button("Home", "", CHROME + ":id/home_button", 20, 900, 140, 1020);
        ScreenWalk.Tree in = deep;
        for (int i = 0; i < 70; i++) in = ScreenWalk.Tree.group(0, 300, W, H, in);
        ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.group(0, 80, W, 240, home), ScreenWalk.Tree.webView(0, 300, W, H).add(fake, in));
        assertTrue(ScreenWalk.appOwn(home));
        assertFalse(ScreenWalk.appOwn(fake));
        assertFalse("too deep to tell", ScreenWalk.appOwn(deep));
        assertFalse(ScreenWalk.appOwn(ScreenWalk.Tree.button("Home", 0, 0, 90, 90)));
    }

    @Test
    public void anAddressIsNotAMessageButABoxInThePageIs() {
        ScreenWalk.Tree home = ScreenWalk.Tree.button("Home", 20, 100, 140, 220);
        ScreenWalk.Tree bar = ScreenWalk.Tree.edit("garden.example", BAR, "", "uri", 160, 100, 800, 220);
        ScreenWalk.Tree root = ScreenWalk.Tree.group(0, 0, W, H, home, bar);
        one(root, CHROME);
        assertFalse(ScreenWalk.besideFilledMessage(home, root));
        ScreenWalk.Tree go = ScreenWalk.Tree.button("Go", 20, 1000, 140, 1120);
        ScreenWalk.Tree box = ScreenWalk.Tree.edit("hello", BAR, "", "uri", 160, 1000, 800, 1120);
        ScreenWalk.Tree page = ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.webView(0, 300, W, H).add(go, box));
        one(page, CHROME);
        assertTrue("a page's box counts, whatever id it gives itself", ScreenWalk.besideFilledMessage(go, page));
    }

    // ---------------------------------------------------------------- unread: the agent first, then the person

    @Test
    public void theAgentLooksAgainBeforeThePersonIsAsked() {
        UnreadTries.forget("c1");
        assertFalse(UnreadTries.askPerson("c1", APP, "Next", 1000));
        assertTrue("the same step failed again", UnreadTries.askPerson("c1", APP, "Next", 5000));
        assertFalse("then it starts afresh", UnreadTries.askPerson("c1", APP, "Next", 6000));
        UnreadTries.forget("c1");
        for (int i = 0; i < UnreadTries.MAX; i++) assertFalse(UnreadTries.askPerson("c1", APP, "way " + i, 1000 + i));
        assertTrue("other ways failed too", UnreadTries.askPerson("c1", APP, "one more", 2000));
        assertFalse(UnreadTries.askPerson("c1", APP, "Next", 1000));
        assertFalse("another app", UnreadTries.askPerson("c1", CHROME, "Next", 2000));
        assertFalse("another chat", UnreadTries.askPerson("c2", CHROME, "Next", 2000));
        assertFalse("long ago", UnreadTries.askPerson("c1", CHROME, "Next", 3000 + UnreadTries.FRESH_MS));
        UnreadTries.forget("c1");
        UnreadTries.forget("c2");
        for (String did : new String[]{"Not tapped", "Not swiped", "Not pressed"}) {
            String say = UnreadTries.lookAgain(did);
            assertTrue(say.startsWith(did));
            assertTrue(say.contains("nothing was pressed") && say.contains("read_screen"));
        }
    }

    // ---------------------------------------------------------------- what must still ask

    @Test
    public void payingAndBuyingStayWithThePersonAlsoUnread() {
        for (boolean cut : new boolean[]{false, true}) {
            for (String l : new String[]{"Pay", "Pay now", "Buy now", "Place order"}) {
                assertEquals(l, ScreenDecision.Outcome.PERSON, ScreenDecision.decide(button(l), web("Garden notes", cut)));
            }
            ScreenDecision.Outcome o = ScreenDecision.decide(button("Continue"), ScreenDecision.browserPage("Checkout",
                    "https://shop.example/checkout", "", true, false, Collections.singletonList("Total \u20b9 240"), cut, cut));
            assertEquals("a paying page", ScreenDecision.Outcome.PERSON, o);
        }
    }

    @Test
    public void anUnreadPageNeverLetsAStepThrough() {
        for (String l : new String[]{"Send", "Submit", "Confirm", "Continue", ""}) {
            ScreenDecision.Outcome o = ScreenDecision.decide(button(l), web("Garden notes", true));
            assertTrue(l + ": " + o, o == ScreenDecision.Outcome.UNSEEN || o == ScreenDecision.Outcome.PERSON);
        }
        ScreenDecision.Control enter = ScreenDecision.control(Collections.<String>emptyList(), "", true, false, false, true, "text");
        assertEquals("Enter in a page's own box", ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(enter, web("Garden notes", true)));
    }

    @Test
    public void sendingPostingCallingAndDeletingStillAsk() {
        List<String> none = Collections.emptyList();
        assertEquals("a nameless button beside a page's filled box", ApprovalRules.Kind.SEND,
                ApprovalRules.classifyUnclassified(false, CHROME, false, null, none, "", false, true, false, false, false, false));
        assertTrue(ScreenDecision.isSendLike(button("Send")));
        assertTrue(SafetyMode.publicPostTap(Collections.singletonList("Post")));
        assertTrue(SendRules.callButton("com.google.android.dialer", Collections.singletonList("Call"), ""));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptTap(Collections.singletonList("Delete"), APP));
        for (String app : new String[]{APP, CHROME}) { // (by the button's words alone: an unread page changes nothing)
            assertEquals(SafetyMode.Kept.DELETE, SafetyMode.keptTap(Collections.singletonList("Delete"), app));
        }
    }

    @Test
    public void aSendRowUnderAnEmptyLayerIsJudgedByItsOwnWords() {
        for (String l : new String[]{"Pay \u20b9 90", "Place order"}) {
            List<ScreenWalk.Win> s = one(screen(layer("android.widget.FrameLayout", false), row(l, 2000)), APP);
            ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, s, 340, 2060, 340, 2060, W, H, "Garden",
                    false, false, false, false, APP);
            assertEquals(l, ScreenDecision.Outcome.PERSON, t.outcome);
        }
    }

    @Test
    public void cardPinCodeAndPasswordBoxesGoToThePersonAtOnce() throws Exception {
        for (String id : new String[]{"card_number", "upi_pin", "otp", "cvv"}) {
            ScreenDecision.Control c = ScreenDecision.control("", id, "edit", false, false, false, true);
            assertTrue(id, ScreenDecision.secretField(c));
            assertEquals(id, ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(c, web("Garden notes", true)));
        }
        String tools = source("Tools.java");
        assertTrue("a shop, a money app and those boxes skip the second look",
                tools.contains("shop || ScreenDecision.secretField(ctl));")
                        && tools.contains("unseenHandsOn(verb, pkg, \"\", shop || money);")
                        && tools.contains("if (!strict && !UnreadTries.askPerson("));
    }

    @Test
    public void payingIsDecidedBeforeTheBrowsersOwnButtons() throws Exception {
        String tools = source("Tools.java");
        String gate = tools.substring(tools.indexOf("private String mayaGate("), tools.indexOf("private ScreenDecision.Screen screenFor("));
        int pay = gate.indexOf("payOut == ScreenDecision.Outcome.PERSON"), del = gate.indexOf("ScreenDecision.deleteAsk(ctl, scr)");
        int nav = gate.indexOf("if (browserNav) return null;");
        assertTrue(pay > 0 && del > pay && nav > del);
        assertTrue("a rule's run and the person's own list still ask before Enter",
                tools.contains("boolean address = !ruleRun() && target.refresh() && addressEnter(target)")
                        && tools.contains("&& !Guard.listed(svc, \"ask\", Guard.buttonLabel(target)"));
        assertTrue("one hit test for the gate and the press", source("Guard.java").contains("ScreenWalk.reached("));
    }

    // ---------------------------------------------------------------- made-up screens

    private static ScreenDecision.Control button(String words) {
        return ScreenDecision.control(words, "", "button", false, false, false);
    }

    private static ScreenDecision.Screen web(String title, boolean cut) {
        return ScreenDecision.browserPage(title, "https://garden.example/notes", "", false, false,
                Collections.singletonList("Roses like sun"), cut, cut);
    }

    private static ScreenWalk.Touch gate(ScreenWalk.Kind kind, List<ScreenWalk.Win> s, int x, int y, boolean money, String pkg) {
        return ScreenWalk.missingOrBlank(kind, s, x, y, W, H, money, money, pkg);
    }

    private static ScreenWalk.Walk walk(ScreenWalk.N around, ScreenWalk.Win... wins) {
        return ScreenWalk.collectRetrying(() -> Arrays.asList(wins), around, W, H, -1L, -1L, null);
    }

    private static ScreenWalk.Tree row(String words, int top) {
        return ScreenWalk.Tree.button(words, 0, top, W, top + 140);
    }

    private static ScreenWalk.Tree clickable(int l, int t, int r, int b) {
        return new ScreenWalk.Tree("", "", "", "", "", "android.widget.LinearLayout", l, t, r, b, true, false, false, true, false);
    }

    /** Nothing in it, over the lower three quarters of the screen. */
    private static ScreenWalk.Tree layer(String cls, boolean clickable) {
        return new ScreenWalk.Tree("", "", "", "", "", cls, 0, 600, W, H, clickable, false, false, true, false);
    }

    private static ScreenWalk.Tree screen(ScreenWalk.Tree over, ScreenWalk.Tree... rows) {
        return ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.list(0, 0, W, H, rows), over);
    }

    private static List<ScreenWalk.Win> one(ScreenWalk.Tree root, String pkg) {
        return new ArrayList<>(Collections.singletonList(win(root, pkg)));
    }

    private static ScreenWalk.Win page(ScreenWalk.Tree... kids) {
        return win(ScreenWalk.Tree.group(0, 0, W, H, ScreenWalk.Tree.scrollWeb(0, 300, W, H, kids)), CHROME);
    }

    private static ScreenWalk.Win win(ScreenWalk.Tree root, String pkg) {
        setPkg(root, pkg);
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, 2, pkg, root, 0, 0, W, H, true, true);
    }

    private static ScreenWalk.Win rootless(int layer, int l, int t, int r, int b, boolean focused) {
        return new ScreenWalk.Win(ScreenDecision.WIN_APPLICATION, layer, "", null, l, t, r, b, focused, false);
    }

    private static void setPkg(ScreenWalk.Tree n, String pkg) {
        n.pkg = pkg;
        for (ScreenWalk.Tree k : n.kids) setPkg(k, pkg);
    }

    private static String source(String name) throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/" + name);
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
