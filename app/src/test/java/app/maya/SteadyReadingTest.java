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
    public void aPlaceIsAskedAboutOnce() {
        String c = "c4";
        UnreadTries.forget(c);
        int[] page = {0, 400, 1080, 1500};
        assertNull(UnreadTries.notAgain(c, APP, "a", 540, 793, page, false, "Not tapped"));
        UnreadTries.asked(c, APP, "a", page, false);
        String first = UnreadTries.notAgain(c, APP, "b", 500, 1100, UnreadTries.area(500, 1100, null), false, "Not tapped");
        assertTrue("elsewhere on the same page", first.startsWith("Not tapped") && first.contains("aren't asked again") && first.contains("another way"));
        assertNull("another chat", UnreadTries.notAgain("c5", APP, "a", 540, 793, page, false, "Not tapped"));
        assertNull("another app", UnreadTries.notAgain(c, CHROME, "a", 540, 793, page, false, "Not tapped"));
        assertNull("another place", UnreadTries.notAgain(c, APP, "c", 540, 200, UnreadTries.area(540, 200, null), false, "Not tapped"));
        assertTrue(UnreadTries.notAgain(c, APP, "a", 540, 793, page, false, "Not tapped").contains("another way"));
        assertTrue("and then it is over", UnreadTries.notAgain(c, APP, "a", 540, 793, page, false, "Not tapped").contains("Stop this task now"));
        UnreadTries.forget(c);
        assertNull("a new run", UnreadTries.notAgain(c, APP, "a", 540, 793, page, false, "Not tapped"));
        for (int i = 0; i < UnreadTries.MAX_ASKED; i++) UnreadTries.asked(c, APP, "x", UnreadTries.area(100, 300 * i, null), false);
        assertNotNull("not one place after the other either", UnreadTries.notAgain(c, APP, "y", 900, 2000, UnreadTries.area(900, 2000, null), false, "Not tapped"));
        assertNull("a paying app's other places stay the person's", UnreadTries.notAgain(c, APP, "y", 900, 2000, UnreadTries.area(900, 2000, null), true, "Not tapped"));
        assertNotNull("the same one isn't asked twice", UnreadTries.notAgain(c, APP, "x", 110, 310, UnreadTries.area(110, 310, null), true, "Not tapped"));
        UnreadTries.asked(c, "browser", "tap Next #4", null, false);
        assertNotNull(UnreadTries.notAgain(c, "browser", "tap Next #4", 0, 0, null, false, "Not tapped"));
        assertNull(UnreadTries.notAgain(c, "browser", "tap Other #5", 0, 0, null, false, "Not tapped"));
        UnreadTries.forget(c);
    }

    @Test
    public void theAgentIsToldWhatThePersonAnswered() throws Exception {
        String done = SafetyMode.unseenStopped("ANSWER: \u201cDone\u201d The user may have", "Done"),
                skip = SafetyMode.unseenStopped("NO ANSWER: the user closed the question.", "Done"),
                own = SafetyMode.unseenStopped("ANSWER (typed by the user): \u201cuse the other app\u201d", "Done");
        for (String s : new String[]{done, skip, own, SafetyMode.unseenStopped(null, "Done")}) assertTrue(s, s.startsWith("STOPPED"));
        assertTrue(done.contains("they tapped it") && skip.contains("another way") && own.contains("use the other app"));
        assertTrue(skip.contains("skipped the question") && !skip.contains("did the user"));
        assertTrue(SafetyMode.unseenStopped("NO ANSWER: the user did not answer within 5 minutes.", "Done").contains("didn't answer"));
        assertTrue("what the question says when it is skipped", source("MayaService.java").contains("NO ANSWER: the user closed the question."));
        assertFalse(skip.contains("they tapped it") || own.contains("they tapped it"));
    }

    @Test
    public void aStepIsItsGestureItsLabelAndItsPlace() {
        String tap = UnreadTries.step("tap", "Next", 600, 1200);
        assertEquals("about the same spot", tap, UnreadTries.step("tap", " Next ", 610, 1190));
        assertFalse("another one that reads the same", tap.equals(UnreadTries.step("tap", "Next", 600, 2000)));
        assertFalse(tap.equals(UnreadTries.step("long press", "Next", 600, 1200)));
        String spot = UnreadTries.step("tap", null, 600, 1200);
        assertEquals(spot, UnreadTries.step("tap", "", 610, 1190));
        assertFalse(spot.equals(UnreadTries.step("tap", "", 600, 2000)));
        assertFalse(spot.equals(tap));
    }

    @Test
    public void swipesTheOtherWayAreAnotherStep() throws Exception {
        String up = UnreadTries.stroke("swipe", 540, 600), down = UnreadTries.stroke("swipe", 540, 1800), left = UnreadTries.stroke("swipe", 60, 1200);
        UnreadTries.forget("c3");
        assertFalse(UnreadTries.askPerson("c3", APP, UnreadTries.step(up, null, 540, 1200), 1000));
        assertFalse("the other way", UnreadTries.askPerson("c3", APP, UnreadTries.step(down, null, 540, 1200), 1100));
        assertFalse("sideways", UnreadTries.askPerson("c3", APP, UnreadTries.step(left, null, 540, 1200), 1200));
        assertTrue("the same again", UnreadTries.askPerson("c3", APP, UnreadTries.step(up, null, 545, 1195), 1300));
        UnreadTries.forget("c3");
        assertFalse(up.equals(UnreadTries.stroke("scroll", 540, 600)));
        String tools = source("Tools.java");
        assertTrue(tools.contains("UnreadTries.stroke(\"scroll\", xy[2], xy[3])") && tools.contains("UnreadTries.stroke(\"swipe\", x2, y2)"));
        assertTrue(source("BrowserTools.java").contains("\"tap \" + label + \" #\" + ref"));
    }

    @Test
    public void theLastLookGetsAsMuchTimeAsTheReadsBeforeIt() throws Exception {
        assertEquals(3_000_000_000L, ScreenWalk.Step.LONGER_NS);
        assertEquals("the first read, and all the main thread ever takes", 80_000_000L, ScreenDecision.WALK_BUDGET_NS);
        ScreenWalk.Step step = new ScreenWalk.Step("tap");
        long before = step.settle(), first = 0;
        assertTrue(before > 0);
        step.spent(before);
        assertTrue("a longer read still fits after the wait", step.next() >= ScreenWalk.SECOND_READ_NS);
        for (long next; (next = step.next()) > 0; ) {
            first = Math.max(first, next);
            before += next;
            step.spent(next);
        }
        step.lastLook();
        long last = step.next();
        assertTrue(last >= first && last >= before);
        assertTrue(before + last <= ScreenWalk.Step.LONGER_NS);
        step.spent(last);
        assertEquals(0, step.next());

        step = new ScreenWalk.Step("tap"); // (a page that takes 1.35 s, twice)
        assertTrue(step.next() >= 1_350_000_000L);
        step.spent(1_350_000_000L);
        step.lastLook();
        assertTrue(step.next() >= 1_350_000_000L);
        String look = part(source("Tools.java"), "private String lookAgainBeforePress(", "private String tap(");
        assertTrue(look.indexOf("STEP.get().lastLook();") > 0 && look.indexOf("STEP.get().lastLook();") < look.indexOf("boundOf("));
    }

    @Test
    public void aSlowPageIsNotAChangedPageForTheBrowsersOwnButton() {
        ScreenDecision.Bound first = home("Roses", false, "Roses like sun");
        assertNull(changed(first, home("Roses", false, "Roses like sun")));
        assertNull("only the time was over", changed(first, home("Roses", true, "Roses like")));
        ScreenDecision.Bound now = home("Roses", true, "Roses like");
        now.outOfTime = false;
        assertNotNull("unread for another reason", changed(first, now));
        assertNotNull("another page", changed(first, home("Tulips", true, "Tulips like")));
        now = home("Roses", true, "Roses like");
        now.ownButtonOn = null;
        assertNotNull("not the browser's own button", changed(first, now));
        first.ownButtonOn = null;
        assertNotNull(changed(first, now));
        first = home("Roses", false, "Roses like sun");
        for (String sign : new String[]{"Total \u20b9 240", "Pay with card number", "Delete your account permanently"}) {
            assertNotNull(sign, changed(first, home("Roses", true, sign)));
            assertNotNull("seen before: " + sign, changed(home("Roses", false, sign), home("Roses", true, "Roses like")));
        }
        ScreenDecision.Bound other = bound("Back", "Roses", true, "Roses like");
        assertNotNull("another button", changed(first, other));
    }

    @Test
    public void aRunningReadSaysWhyItEnded() {
        long now = System.nanoTime();
        ScreenWalk.Win page = page(row("Colours", 600));
        ScreenWalk.Walk w = ScreenWalk.collectRetrying(() -> Collections.singletonList(page), null, W, H, now - 2, now - 2, null);
        assertTrue(w.partMissing && ScreenWalk.outOfTime(w));
        assertFalse("read to the end", ScreenWalk.outOfTime(walk(null, page)));
        assertFalse("a window gave nothing", ScreenWalk.outOfTime(walk(null, page, rootless(3, 0, 300, W, H, true))));
    }

    @Test
    public void aNumberThatGoesOnChangingDoesNotRefuseTheRow() {
        for (String[] s : new String[][]{{"45%", "46%"}, {"12.5 %", "100 %"}, {"Downloading, 9%", "Downloading, 10%"},
                {"0:59", "1:00"}, {"59:59", "1:00:00"}, {"-0:47", "-0:46"}, {"0:47 / 3:20", "0:48 / 3:20"}, {"12 s", "11 s"}, {"4 min left", "3 min left"},
                {"1 min left", "59 s left"}, {"2 h", "1 h 59 min"}, {"1h 5m 45% remaining 3 minutes", "1h 5m 46% remaining 2 minutes"}}) {
            assertTrue(s[0], pressedAfter(s[0], s[1]));
        }
        for (String[] s : new String[][]{{"45%", "Paused"}, {"45%", "45% failed"}, {"4 min left", "4 min late"},
                {"\u20b9 240", "\u20b9 260"}, {"Rs. 240", "Rs. 260"}, {"240 INR", "260 INR"}, {"$5", "$6"}, {"Total 240", "Total 260"},
                {"1,299", "1,399"}, {"12.50", "13.50"}, {"5", "\u20b9 5"}, {"00000 00001", "00000 00002"},
                {"Scan 12.pdf", "Scan 13.pdf"}, {"Chapter 3", "Chapter 4"}, {"Order 1207", "Order 1208"}, {"Table for 2", "Table for 3"},
                {"240", "260"}, {"Total 240, 45%", "Total 240, 46%"}, {"\u20b9 240 in 5 min", "\u20b9 240 in 4 min"}, {"Scan 12s.pdf", "Scan 13s.pdf"},
                {"9 of 120 MB", "10 of 120 MB"}, {"12 songs", "13 songs"}, {"5 m", "6 m"}, {"Chapter 3, 45%", "Chapter 4, 46%"}, {"45%", "45 s"}}) {
            assertFalse(s[0], pressedAfter(s[0], s[1]));
        }
    }

    /** A row with a title and this under it, which then reads otherwise: is it still pressed? */
    private static boolean pressedAfter(String was, String now) {
        ScreenWalk.Tree row = clickable(0, 2000, W, 2140);
        row.add(ScreenWalk.Tree.text("Garden film", 40, 2010, 700, 2060), ScreenWalk.Tree.text(was, 40, 2070, 700, 2130));
        ScreenWalk.NodePress press = ScreenWalk.NodePress.of(row, false);
        row.kids.set(1, ScreenWalk.Tree.text(now, 40, 2070, 700, 2130));
        boolean pressed = press.press();
        assertEquals(pressed ? 1 : 0, row.state[ScreenWalk.Tree.CLICKS]);
        return pressed;
    }

    private static String changed(ScreenDecision.Bound judged, ScreenDecision.Bound now) {
        return ScreenDecision.refuseIfChanged(judged, now, "changed");
    }

    private static ScreenDecision.Bound home(String title, boolean slow, String words) {
        return bound("Home", title, slow, words);
    }

    private static ScreenDecision.Bound bound(String button, String title, boolean slow, String words) {
        ScreenDecision.Control c = button(button);
        ScreenDecision.Screen s = ScreenDecision.gather(title, Collections.singletonList(
                new ScreenDecision.Snippet(words, 1, ScreenDecision.BAND_AROUND)), null, null, false, false, false, c, slow, -1L, true, false, CHROME);
        ScreenDecision.Bound b = ScreenDecision.boundWithText(c, s, ScreenDecision.buttonKey(CHROME, button), CHROME, "", "", title, false, true);
        b.ownButtonOn = title + "\ngarden.example";
        b.outOfTime = slow;
        return b;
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
