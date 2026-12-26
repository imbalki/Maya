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
    public void aRowUnderAnEmptyLayerIsFoundButGetsNoFinger() {
        for (String cls : new String[]{"android.widget.FrameLayout", "android.view.View", "android.view.ViewGroup", ""}) {
            ScreenWalk.Tree row = row("Watering plan", 2000);
            List<ScreenWalk.Win> s = one(screen(layer(cls, false), row), APP);
            assertTrue(cls, ScreenWalk.sameRow(row, ScreenWalk.rowUnder(s, 340, 2060, W, H)));
            assertEquals("a finger there stays unread", ScreenDecision.Outcome.UNSEEN,
                    gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, APP).outcome);
            assertNull("nothing under it", ScreenWalk.rowUnder(s, 340, 900, W, H));
        }
        List<ScreenWalk.Win> free = one(screen(row("Pruning", 100), row("Watering plan", 2000)), APP);
        assertNull("nothing over it: an ordinary tap", ScreenWalk.rowUnder(free, 340, 2060, W, H));
    }

    @Test
    public void drawnClickableWebAndShopLayersAreNeverLookedThrough() {
        for (String cls : new String[]{"android.view.SurfaceView", "android.view.TextureView", "MapView",
                "android.webkit.WebView", "com.example.garden.DrawnSheet"}) {
            assertNull(cls, ScreenWalk.rowUnder(one(screen(layer(cls, false), row("Watering plan", 2000)), APP), 340, 2060, W, H));
        }
        assertNull("it takes the touch itself", ScreenWalk.rowUnder(one(screen(layer("android.view.View", true),
                row("Watering plan", 2000)), APP), 340, 2060, W, H));
        assertNull("a row with no words", ScreenWalk.rowUnder(one(screen(layer("android.view.View", false),
                row("", 2000)), APP), 340, 2060, W, H));
        ScreenWalk.Tree page = ScreenWalk.Tree.scrollWeb(0, 0, W, H, row("Read more", 2000), layer("android.view.View", false));
        assertNull("a web page", ScreenWalk.rowUnder(one(ScreenWalk.Tree.group(0, 0, W, H, page), CHROME), 340, 2060, W, H));
        String shop = "in.swiggy.android";
        List<ScreenWalk.Win> s = one(screen(layer("android.view.View", false), row("Order details", 2000)), shop);
        assertNull(ScreenWalk.rowUnder(s, 340, 2060, W, H));
        assertEquals(ScreenDecision.Outcome.UNSEEN, gate(ScreenWalk.Kind.TAP, s, 340, 2060, false, shop).outcome);
        assertEquals("a money app", ScreenDecision.Outcome.PERSON, gate(ScreenWalk.Kind.SWIPE, s, 340, 2060, true, shop).outcome);
    }

    @Test
    public void theNodeThatWasJudgedIsTheOnePressed() {
        ScreenWalk.Tree row = row("Watering plan", 2000), find = ScreenWalk.Tree.button("Find", 240, 2030, 840, 2180);
        List<ScreenWalk.Win> s = one(ScreenWalk.Tree.group(0, 0, W, H, row, find), APP);
        ScreenWalk.N on = ScreenWalk.nodeAt(s, 540, 2070);
        assertTrue("a finger would land on the other one", on.sameAs(find) && ScreenWalk.otherButton(row, on));
        assertFalse(ScreenWalk.coversAll(on, row));
        ScreenWalk.NodePress press = ScreenWalk.NodePress.of(row, false);
        assertTrue(press.press());
        assertEquals(1, row.state[ScreenWalk.Tree.CLICKS]);
        assertEquals("the one on top gets nothing", 0, find.state[ScreenWalk.Tree.CLICKS]);
        assertTrue(ScreenWalk.NodePress.of(row, true).press());
        assertEquals(1, row.state[ScreenWalk.Tree.HOLDS]);
        assertEquals("a long press is no click", 1, row.state[ScreenWalk.Tree.CLICKS]);
        assertTrue("nothing of it shows: scroll", ScreenWalk.coversAll(ScreenWalk.Tree.button("Find", 0, 1990, W, 2180), row));
    }

    @Test
    public void aChangedOrVanishedNodeIsNotPressed() {
        ScreenWalk.Tree gone = row("Watering plan", 2000);
        ScreenWalk.NodePress press = ScreenWalk.NodePress.of(gone, false);
        gone.state[ScreenWalk.Tree.GONE] = 1;
        assertFalse(press.press());
        assertEquals(0, gone.state[ScreenWalk.Tree.CLICKS]);

        ScreenWalk.Tree deaf = row("Watering plan", 2000);
        press = ScreenWalk.NodePress.of(deaf, false);
        deaf.state[ScreenWalk.Tree.DEAF] = 1;
        assertFalse(press.press());
        assertEquals(0, deaf.state[ScreenWalk.Tree.CLICKS]);
        assertNull("it takes no press: another way", ScreenWalk.NodePress.of(deaf, false));
        assertNull(ScreenWalk.NodePress.of(null, false));

        ScreenWalk.Tree reused = clickable(0, 2000, W, 2140); // (a list gives its rows new words)
        reused.add(ScreenWalk.Tree.text("Watering plan", 40, 2020, 700, 2080));
        press = ScreenWalk.NodePress.of(reused, false);
        reused.kids.set(0, ScreenWalk.Tree.text("Remove garden", 40, 2020, 700, 2080));
        assertFalse(press.press());
        assertEquals(0, reused.state[ScreenWalk.Tree.CLICKS]);
    }

    @Test
    public void aPressOrGestureStaysWithWhatWasJudged() throws Exception {
        String tools = source("Tools.java");
        String node = part(tools, "private String pressNode(", "private static String otherButtonNote(");
        int made = node.indexOf("NodePress.of("), bound = node.indexOf("boundOf(n, button, false)"), judged = node.indexOf("guard(n, button)"),
                again = node.indexOf("lookAgainBeforePress(n, button"), go = node.indexOf("press.press()");
        assertTrue(made > 0 && bound > made && judged > bound && again > judged && go > again);
        assertFalse("no finger", node.contains("gesture("));
        String look = part(tools, "private String lookAgainBeforePress(", "private String tap(");
        assertFalse("the point that passed the gate stays", look.contains("xy[0] ="));
        String tap = part(tools, "private String tap(", "private String beforeAction()");
        assertTrue(tap.contains("if (n != null && !samePress(hit, Guard.nodeAt(windows(), x, y))) return SCREEN_CHANGED_TAP;"));
        for (String stroke : new String[]{part(tools, "private String scroll(JSONObject", "private static String scrolled("),
                part(tools, "private String swipe(JSONObject", "private String guardStroke(")}) {
            int read = stroke.indexOf("boundOf(at, false)"), fresh = stroke.indexOf("ws = windows();", read), gate = stroke.indexOf("swipeGate(ws");
            assertTrue("judged on the windows after the longer read", read > 0 && fresh > read && gate > fresh
                    && stroke.indexOf("pathChanged(path") > gate);
        }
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
                "garden.example/roses", "http://garden.example:8080/a", "HTTPS://garden.example", "send flowers", "10 kg soil"}) {
            assertTrue(typed, SafetyNet.addressEnter(CHROME, BAR, typed, true));
        }
        for (String typed : new String[]{"javascript:document.forms[0].submit()", "tel:000", "sms:000", "upi://pay?am=1",
                "intent://x#Intent;end", "mailto:a", "javascript: go()", "tel: 000", "data:text/html,x", "", null,
                "garden.example:8080/a", "localhost:3000", "roses: when to prune", "chrome://settings", "file:///a", "whatsapp://send?text=a",
                "tel\uff1a000", "tel%3a000", "java\u200bscript go", "java\nscript", "https://a@garden.example/", "https://garden.example/a b",
                "https:garden.example", "https:\\\\garden.example", "//garden.example", "http://", "(roses)", "view-source:a"}) {
            assertFalse(String.valueOf(typed), SafetyNet.addressEnter(CHROME, BAR, typed, true));
        }
        assertFalse("a box in a web page", SafetyNet.addressEnter(CHROME, BAR, "garden.example", false));
        assertFalse("another box", SafetyNet.addressEnter(CHROME, CHROME + ":id/message", "garden.example", true));
        assertFalse("another app", SafetyNet.addressEnter(APP, BAR, "garden.example", true));
        assertFalse("a page's own id", SafetyNet.addressEnter(CHROME, "url_bar", "garden.example", true));
    }

    @Test
    public void theBrowsersOwnButtonsAreNavigation() {
        for (String id : new String[]{"home_button", "tab_switcher_button", "refresh_button", "back_button", "forward_button"}) {
            assertTrue(id, SafetyNet.browserButton(CHROME, CHROME + ":id/" + id, true));
            assertFalse(id + " in a web page", SafetyNet.browserButton(CHROME, CHROME + ":id/" + id, false));
            assertFalse(id + " in another app", SafetyNet.browserButton(APP, APP + ":id/" + id, true));
            assertFalse(id + " of another app", SafetyNet.browserButton(CHROME, APP + ":id/" + id, true));
            assertFalse("a page's own id", SafetyNet.browserButton(CHROME, id, true));
        }
        for (String id : new String[]{"", null, CHROME + ":id/", CHROME + ":id/send_button", CHROME + ":id/home_button_pay"}) {
            assertFalse(String.valueOf(id), SafetyNet.browserButton(CHROME, id, true));
        }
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
        assertTrue("and back: its count is still there", UnreadTries.askPerson("c1", APP, "Next", 2500));
        assertTrue("as is the other's", UnreadTries.askPerson("c1", CHROME, "Next", 2600));
        assertFalse(UnreadTries.askPerson("c1", CHROME, "Next", 2700));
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

    @Test
    public void aStepIsItsGestureAndItsLabelOrPlace() {
        String tap = UnreadTries.step("tap", "Next", 10, 10);
        assertEquals("a label, wherever it is", tap, UnreadTries.step("tap", " Next ", 900, 900));
        assertFalse(tap.equals(UnreadTries.step("swipe", "Next", 10, 10)));
        String spot = UnreadTries.step("tap", null, 600, 1200);
        assertEquals("about the same spot", spot, UnreadTries.step("tap", "", 610, 1190));
        assertFalse(spot.equals(UnreadTries.step("tap", "", 600, 2000)));
        assertFalse(spot.equals(UnreadTries.step("scroll", "", 600, 1200)));
    }

    @Test
    public void allLongerReadsOfAStepTakeTwoSecondsTogether() {
        ScreenWalk.Step step = new ScreenWalk.Step("tap");
        long all = 0;
        int reads = 0;
        for (long next; (next = step.next()) > 0; reads++) {
            all += next;
            step.spent(next);
        }
        assertTrue(all + " in " + reads, all <= ScreenWalk.Step.LONGER_NS && reads >= 2);
        assertEquals(2_000_000_000L, ScreenWalk.Step.LONGER_NS);
        assertEquals("the first read, and all the main thread ever takes", 80_000_000L, ScreenDecision.WALK_BUDGET_NS);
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
            ScreenWalk.N under = ScreenWalk.rowUnder(s, 340, 2060, W, H);
            assertEquals(l, under.words());
            ScreenWalk.Touch t = ScreenWalk.touch(ScreenWalk.Kind.TAP, one(ScreenWalk.Tree.group(0, 0, W, H, row(under.words(), 2000)), APP),
                    340, 2060, 340, 2060, W, H, "Garden", false, false, false, false, APP);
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
        assertTrue("by its input type alone", SafetyNet.secretBox("", "", "", "password"));
        assertTrue("by its description alone", SafetyNet.secretBox("One-time code", "", "", "text"));
        assertFalse(SafetyNet.secretBox("Garden notes", "notes", "Write a note", "text"));
        String tools = source("Tools.java");
        assertTrue("nothing goes back to the agent for those boxes", tools.contains("if (!strict && !UnreadTries.askPerson("));
        assertTrue("a place that could not be read", part(tools, "private String gateTouch(", "private String unseenHandsOn(")
                .contains("shop || money || secretNode(aimed));"));
        assertTrue("nothing there at all", tools.contains("|| ScreenDecision.shopOrPayPkg(pkg) || secretNode(aimed));"));
        assertTrue(part(tools, "private String swipeGate(", "// 1. calls via swipe/slide").contains("shop || secretNode(n));"));
        assertTrue(part(tools, "private String mayaGate(", "// 1. calls: never").contains("shop || secretNode(target) || secretNode(hit));"));
        assertTrue("its secret mark counts", part(tools, "private static boolean secretNode(", "private int[] screenSize()").contains("n.isPassword()"));
        String web = source("BrowserTools.java");
        assertTrue("the background browser", web.contains("action == MayaCards.Action.UNSEEN && !secret && !UnreadTries.askPerson(")
                && web.contains("t.optBoolean(\"secret\") ||") && web.contains("read0.secret ||"));
    }

    @Test
    public void payingIsDecidedBeforeTheBrowsersOwnButtons() throws Exception {
        String tools = source("Tools.java");
        String gate = tools.substring(tools.indexOf("private String mayaGate("), tools.indexOf("private ScreenDecision.Screen screenFor("));
        int pay = gate.indexOf("payOut == ScreenDecision.Outcome.PERSON"), del = gate.indexOf("ScreenDecision.deleteAsk(ctl, scr)");
        int nav = gate.indexOf("if (browserNav) return null;");
        assertTrue(pay > 0 && del > pay && nav > del);
        assertTrue("a rule's run and the person's own list still ask before Enter",
                tools.contains("boolean address = !ruleRun() && plainAddressStays(target)")
                        && tools.contains("&& !Guard.listed(svc, \"ask\", Guard.buttonLabel(target)"));
        assertTrue("nor in a rule's run", gate.contains("browserNav = !enter && !ruleRun() && browserNav("));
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

    private static String part(String src, String from, String to) {
        int a = src.indexOf(from);
        assertTrue(from, a >= 0);
        int b = src.indexOf(to, a);
        assertTrue(to, b > a);
        return src.substring(a, b);
    }

    private static String source(String name) throws Exception {
        Path p = Paths.get("app/src/main/java/app/maya/" + name);
        if (!Files.isRegularFile(p)) p = Paths.get("src/main/java/app/maya/" + name);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }
}
