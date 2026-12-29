package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Each action brings the fresh screen, taps land, and a wrong tap isn't done again. */
public class SmoothStepsTest {
    // ------------------------------------------------------------ the screen at rest

    /** Looks every POLL_MS at what the screen reads then; how long it took. */
    private interface Screen {
        String at(long t);
    }

    private static long rest(Settle s, Screen screen, Settle.Verdict want) {
        for (long t = 0; t < 20_000; t += Settle.POLL_MS) {
            String now = screen.at(t);
            Settle.Verdict v = s.look(t, now, now != null && now.contains("spinner"), now != null && now.contains("web"));
            if (v == Settle.Verdict.WAIT) continue;
            assertEquals(want, v);
            return t;
        }
        throw new AssertionError("never came to rest");
    }

    @Test
    public void aStillScreenIsReadyAtOnceAndAMovingOneIsGivenUpOn() {
        assertTrue(rest(new Settle(null, false, 0), t -> "a", Settle.Verdict.READY) <= 400);
        long moved = rest(new Settle(null, false, 0), t -> t < 500 ? "a" + t : "b", Settle.Verdict.READY);
        assertTrue("" + moved, moved >= 700 && moved <= 1000);
        assertTrue(rest(new Settle(null, false, 0), t -> "a" + t, Settle.Verdict.GIVE_UP) <= Settle.STEP_MS + Settle.POLL_MS);
    }

    @Test
    public void whatLoadsGetsLongerButNotForEver() {
        long page = rest(new Settle("shop", true, Settle.APPEAR_MS), t -> t < 400 ? "shop" : t < 2600 ? "web spinner" : "web page", Settle.Verdict.READY);
        assertTrue("" + page, page >= 3000 && page < 3600);
        assertTrue(rest(new Settle(null, false, 0), t -> "spinner", Settle.Verdict.GIVE_UP) <= Settle.BUSY_MS + Settle.POLL_MS);
        assertTrue(rest(new Settle("a", true, Settle.APPEAR_MS), t -> "spinner", Settle.Verdict.GIVE_UP) <= Settle.OPEN_MS + Settle.POLL_MS);
    }

    @Test
    public void anAppBeingOpenedIsNotTakenForTheScreenBefore() {
        assertTrue(rest(new Settle("home", true, Settle.APPEAR_MS), t -> t < 900 ? "home" : "app", Settle.Verdict.READY) >= 1200);
        long there = rest(new Settle("app", true, Settle.APPEAR_MS), t -> "app", Settle.Verdict.READY);
        assertTrue("it was open already", there >= Settle.APPEAR_MS && there <= Settle.APPEAR_MS + 200);
        assertTrue("one Maya can't read", rest(new Settle(null, false, 0), t -> null, Settle.Verdict.READY) >= Settle.QUIET_BLIND_MS);
    }

    @Test
    public void spinnersAndEmptyPagesAreBusy() {
        assertTrue(Settle.busy("android.widget.ProgressBar", false, null));
        assertTrue(Settle.busy("android.widget.ProgressBar", true, "com.example.browser:id/toolbar_progress_bar"));
        assertFalse("how much of a film was seen", Settle.busy("android.widget.ProgressBar", true, "com.example.films:id/watched"));
        assertTrue(Settle.emptyPage(Settle.WEB, 0.8, false));
        assertFalse(Settle.emptyPage(Settle.WEB, 0.8, true));
        assertFalse("an ad", Settle.emptyPage(Settle.WEB, 0.1, false));
        assertFalse(Settle.emptyPage("android.widget.TextView", 0.8, false));
        assertTrue(FreshScreen.EMPTY_PAGE.contains("still loading"));
        assertTrue("the wait already ran: don't spend a turn settling",
                FreshScreen.EMPTY_PAGE.contains("don't call wait_for just to let it settle"));
        assertFalse(Settle.busy("android.widget.TextView", false, null));
    }

    /** A screen of twenty lines of which the last changes all the time. */
    private static String page(String head, long t) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 19; i++) b.append(head).append(i).append('\n');
        return b.append("deal ").append(t).toString();
    }

    @Test
    public void whatKeepsMovingDoesNotKeepTheWaitGoing() {
        assertTrue(rest(new Settle(null, false, 0), t -> page("a", t), Settle.Verdict.READY) <= 400);
        // a ticker is not yet what the tap did: the page it opens a moment later is still waited for
        long opened = rest(new Settle(page("a", 0), false, 1200), t -> page(t < 400 ? "a" : "b", t), Settle.Verdict.READY);
        assertTrue("" + opened, opened >= 700 && opened <= 900);
        long small = rest(new Settle(page("a", 0), false, 1200), t -> page("a", 1), Settle.Verdict.READY);
        assertTrue("" + small, small >= Settle.SMALL_MS && small <= Settle.SMALL_MS + Settle.POLL_MS);
        assertFalse(Settle.nearly("a\nb\nc", "a\nb\nd"));
        assertFalse(Settle.nearly("a", null));
        assertTrue(Settle.nearly(null, null));
    }

    @Test
    public void theNextStepsTargetIsReadFromALook() {
        String print = "window 3\n0,0,10,10 c Search|null|null\n0,0,10,10 null|Add to list|null\n";
        assertTrue(Settle.says(print, "search"));
        assertTrue(Settle.says(print, "Add to list"));
        assertFalse("only the whole of it", Settle.says(print, "Add"));
        assertFalse(Settle.says(print, null));
        assertFalse(Settle.says(null, "Search"));
    }

    @Test
    public void collectStopsWhenItHasEnoughOrGetsLittle() {
        assertNull(Settle.collectStop(0, 3, 30, 30, 30, 0));
        assertEquals("enough", Settle.collectStop(0, 3, 30, 30, 30, 20));
        assertNull(Settle.collectStop(1, 3, 20, 30, 50, 0));
        assertEquals("little", Settle.collectStop(1, 3, 3, 30, 33, 0));
        assertEquals("little", Settle.collectStop(2, 3, 0, 0, 33, 0));
        assertEquals("max", Settle.collectStop(3, 3, 20, 30, 90, 0));
        assertEquals("full", Settle.collectStop(9, 25, 20, 30, 1501, 0));
    }

    @Test
    public void aShopsSearchNeedsNoCardAndAMessageStillDoes() {
        assertTrue("its hint was there before typing", Guard.searchEnter(true, false, false));
        assertTrue(Guard.searchEnter(false, true, false));
        assertTrue("an app's own search, as before", Guard.searchEnter(false, true, true));
        assertFalse("a message or comment box", Guard.searchEnter(false, false, false));
        assertFalse("a messaging or money app goes by what it reads as now", Guard.searchEnter(true, false, true));
        for (String l : new String[]{"Clear search", "Cart", "Wishlist", "Sign In", "My Orders"}) assertNull(l, Guard.mustLabel(l));
    }

    @Test
    public void aSearchBoxThatShowsNoPlaceholderForAMomentIsStillOne() {
        String box = "chrome|1|0,10,50", page = "Shop|shop.example";
        Guard.sawBox(box, page, true, 1000);
        Guard.sawBox(box, page, null, 2000); // blank
        assertTrue(Guard.wasSearchBox(box, page, 3000));
        assertFalse("another place", Guard.wasSearchBox("chrome|1|0,600,650", page, 3000));
        assertFalse("too long ago", Guard.wasSearchBox(box, page, 1001 + Guard.BOX_MS));
        Guard.sawBox(box, page, false, 4000); // now it says it takes a comment
        assertFalse(Guard.wasSearchBox(box, page, 4001));
        assertTrue(Guard.sendWord("Reply"));
        assertFalse(Guard.sendWord("Clear search"));
    }

    @Test
    public void aMessageBoxAtTheSamePlaceOnAnotherPageStillAsks() {
        String box = "chrome|1|0,10,50";
        Guard.sawBox(box, "Shop|shop.example", true, 1000);
        assertFalse(Guard.wasSearchBox(box, "Chat with seller|shop.example/chat", 2000));
        assertFalse("and it is dropped", Guard.wasSearchBox(box, "Shop|shop.example", 2500));
        Guard.sawBox(box, "Shop|shop.example", true, 3000);
        assertFalse("a page that can't be told apart", Guard.wasSearchBox(box, null, 3500));
        assertFalse(Guard.searchEnter(false, false, false)); // so Enter there asks
    }

    @Test
    public void settledIsNotHeldUpByOneRotatingLine() {
        Settle.Quiet quiet = new Settle.Quiet();
        assertFalse(quiet.steady(0, page("a", 0)));
        assertFalse(quiet.steady(300, page("a", 1)));
        assertTrue(quiet.steady(Settle.SETTLED_MS, page("a", 2)));
        assertFalse("another page starts again", quiet.steady(800, page("b", 3)));
        assertTrue(quiet.steady(800 + Settle.SETTLED_MS, page("b", 4)));
    }

    @Test
    public void aScreenStillAsTheLastActionLeftItIsAtRest() {
        assertTrue(Settle.atRest(page("a", 0), page("a", 9), false));
        assertFalse("loading", Settle.atRest(page("a", 0), page("a", 0), true));
        assertFalse("another page", Settle.atRest(page("a", 0), page("b", 0), false));
        assertFalse("nothing was left at rest", Settle.atRest(null, page("a", 0), false));
        assertFalse("can't be read", Settle.atRest(page("a", 0), null, false));
    }

    @Test
    public void aWaitThatRunsOutDoesNotSleepPastItsTimeout() {
        assertEquals(250, Settle.pause(0, 8000));
        assertEquals(100, Settle.pause(7900, 8000));
        assertEquals(0, Settle.pause(8300, 8000));
    }

    @Test
    public void everyLookReadsPastWhatAndroidKept() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String windows = tools.substring(tools.indexOf("private List<AccessibilityWindowInfo> windows()"));
        assertTrue(windows.indexOf("FreshTree.look(svc)") > 0 && windows.indexOf("FreshTree.look(svc)") < windows.indexOf("svc.getWindows()"));
        assertFalse("before Android 13 a kept root has to be read again", tools.contains(".getRoot()"));
        assertTrue(TestFiles.read("src/main/java/app/maya/FreshTree.java").contains("svc.clearCache()"));
        assertFalse("not by waking the service at every change", TestFiles.read("src/main/res/xml/" + new java.io.File(
                new java.io.File("src/main/res/xml").exists() ? "src/main/res/xml" : "app/src/main/res/xml").list((d, n) -> n.contains("access"))[0])
                .contains("typeWindowContentChanged"));
    }

    // ------------------------------------------------------------ the screen in the answer

    @Test
    public void actionsBringTheScreen() {
        for (String t : new String[]{"tap", "long_press", "type_text", "scroll", "swipe", "press", "open_app", "open_url", "wait_for", "find", "do_steps"})
            assertTrue(t, FreshScreen.wanted(t, "Done.", false, true));
        for (String t : new String[]{"read_screen", "screenshot", "ask", "confirm", "collect", "browser_open", "notify"})
            assertFalse(t, FreshScreen.wanted(t, "Done.", false, true));
        assertFalse("a small model's chat", FreshScreen.wanted("tap", "Tapped (1, 2).", true, true));
        assertFalse("not to be read", FreshScreen.wanted("tap", "Tapped (1, 2).", false, false));
        for (String s : new String[]{"BLOCKED: a card is waiting", "PAUSED: the user", "SCREEN CHANGED: the user", "STOPPED by Maya", Tools.MAIL_OPENED})
            assertFalse(s, FreshScreen.wanted("tap", s, false, true));
        assertTrue("so it can go on", FreshScreen.wanted("tap", "Not tapped: this element is covered", false, true));
    }

    @Test
    public void theSameScreenIsNotRepeated() {
        String same = FreshScreen.part("## App\n[7] Row\n  [8] Button \"[1]\"", "## App\n[0] Row\n  [1] Button \"[1]\"", "", true);
        assertTrue(same.contains("NOTHING CHANGED"));
        assertFalse(same.contains("[8]"));
        assertFalse(FreshScreen.same("[7] Button \"[2]\"", "[0] Button \"[1]\""));
        String fresh = FreshScreen.part("## App\n[0] Button", "## App\n[0] Text", "\n(A toast)", true);
        assertTrue(fresh.contains("[0] Button") && fresh.endsWith("(A toast)"));
        assertFalse(fresh.contains("still loading"));
        String loading = FreshScreen.part("a", null, "", false);
        assertTrue(loading.contains("still loading"));
        assertTrue("don't spend a turn settling after the action already waited",
                loading.contains("Don't call wait_for just to settle"));
    }

    @Test
    public void theAnswerNoLongerAsksForARead() {
        for (String s : new String[]{"Tapped (1, 2). Call read_screen to see the result.", "Scrolled down. Call read_screen to see the new content.",
                "Opened Shop (com.example.shop). Call read_screen to see it.", "FOUND after 1 scroll: \"Red\" at 1,2. Call read_screen to act on it.",
                "Done 2 of 2 steps. Call read_screen before going on."}) {
            String t = FreshScreen.trim(s);
            assertFalse(t, t.contains("read_screen"));
            assertTrue(t, t.endsWith("."));
        }
    }

    @Test
    public void aSmallModelIsStillToldToRead() throws Exception {
        JSONArray all = new JSONArray().put(new JSONObject().put("name", "tap").put("description", "Tap." + FreshScreen.NOTE))
                .put(new JSONObject().put("name", "ask").put("description", "Ask."));
        JSONArray lite = FreshScreen.lite(all);
        assertEquals("Tap. Call read_screen to see the result.", lite.getJSONObject(0).getString("description"));
        assertEquals("Ask.", lite.getJSONObject(1).getString("description"));
        assertTrue("the others' stay", all.getJSONObject(0).getString("description").endsWith(FreshScreen.NOTE));
        assertTrue(McpServer.INSTRUCTIONS.contains(McpServer.LOOK_LINE));
        assertFalse(TestFiles.read("../linux/system-prompt.md").contains("After every action, call read_screen"));
        String prompt = TestFiles.read("../linux/system-prompt.md");
        assertTrue(prompt.contains("Typical: type then tap; scroll then tap"));
        assertTrue(prompt.contains("Never bundle a buy, pay, send, delete or settings press"));
    }

    @Test
    public void stepsStopAtSomethingUnexpected() {
        assertTrue(FreshScreen.unexpected("type", "Typed 3 characters. The field now reads “ab”: check it with read_screen."));
        assertTrue(FreshScreen.unexpected("type", "Not typed: this is a password field."));
        assertTrue(FreshScreen.unexpected("tap", "Element is not visible; scroll to it first."));
        assertFalse(FreshScreen.unexpected("type", "Typed 3 characters."));
        assertFalse(FreshScreen.unexpected("tap", "Tapped (1, 2)."));
    }

    @Test
    public void aCardAlwaysEndsTheBatchAndFindTapsThroughTap() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String steps = tools.substring(tools.indexOf("private String doSteps("), tools.indexOf("private boolean step("));
        assertTrue(steps.contains("if (CARD_SHOWN.get()"));
        assertFalse("Back that leaves the app stops the rest", steps.contains("&& !\"press\".equals(action)"));
        String found = tools.substring(tools.indexOf("private String tapFound("), tools.indexOf("private String find("));
        assertTrue(found.contains("svc.awaitResume(\"tap\")") && found.contains("countStep(\"tap\"") && found.contains("tap(new JSONObject()"));
        assertFalse("never its own way round the checks", found.contains("performAction") || found.contains("gesture("));
    }

    // ------------------------------------------------------------ taps that land

    @Test
    public void theRulesLookAtWhatIsReallyPressed() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java");
        String tap = tools.substring(tools.indexOf("private String tapElement("), tools.indexOf("private static TapPlan.Way way("));
        int guard = tap.indexOf("guard(n, way == TapPlan.Way.CLICK ? aim.own : aim.hit)");
        assertTrue(guard > 0 && tap.indexOf("performAction(") > guard && tap.indexOf("gesture(") > guard);
        assertTrue("and once more after a card, and before the finger", tap.split("TapPlan\\.same\\(", -1).length >= 4);
        String last = tap.substring(tap.indexOf("String print = ready();"), guard);
        assertTrue("the last look is after the snapshot, right before the rules", last.contains("aim(n, longPress, aim.place)"));
        assertTrue("what is approved is read before anyone is asked", last.contains("press = press(way, aim)"));
        String press = tap.substring(guard);
        assertTrue("after them only a wait looks again", press.indexOf("if (WAITED.get())") < press.indexOf("aim(n, longPress"));
        assertEquals(2, press.split("aim\\(n, longPress", -1).length);
        String point = tools.substring(tools.indexOf("private String tapPoint("), tools.indexOf("private static final class Aim"));
        assertTrue(point.indexOf("ready()") < point.indexOf("Guard.nodeAt(") && point.indexOf("Guard.nodeAt(") < point.indexOf("guard(null, hit)")
                && point.indexOf("press = button(hit)") < point.indexOf("guard(null, hit)"));
        String swipe = tools.substring(tools.indexOf("private String swipe("), tools.indexOf("private String guardStroke("));
        assertTrue(swipe.indexOf("ready()") < swipe.indexOf("Guard.nodeAt(") && swipe.contains("return TAP_CHANGED"));
        assertTrue("the user having the phone holds a direct click too", tap.indexOf("svc.paused()") < tap.indexOf("performAction("));
    }

    @Test
    public void thePlaceIsUsedOnceTwoReadingsAgree() {
        TapPlan.Steady s = new TapPlan.Steady();
        assertFalse(s.same(0, 900, 400, 1000));
        assertFalse("a banner pushed it down", s.same(0, 1100, 400, 1200));
        assertTrue(s.same(0, 1100, 400, 1200));
    }

    private static TapPlan.Way plan(TapPlan.Over over, boolean click, boolean cleared) {
        return TapPlan.choose(over, click, cleared, TapMemory.Verdict.GO, true);
    }

    @Test
    public void underAnotherControlItGetsItsOwnClick() {
        assertEquals(TapPlan.Way.FINGER, plan(TapPlan.Over.NOTHING, true, false));
        assertEquals("an invisible layer or a bar", TapPlan.Way.CLICK, plan(TapPlan.Over.CONTROL, true, false));
        assertEquals(TapPlan.Way.CLICK, plan(TapPlan.Over.PLAIN, true, false));
        assertEquals("no click of its own", TapPlan.Way.CLEAR, plan(TapPlan.Over.CONTROL, false, false));
        assertEquals("still under it: say so", TapPlan.Way.REFUSE, plan(TapPlan.Over.CONTROL, false, true));
        assertEquals("only a label there", TapPlan.Way.FINGER, plan(TapPlan.Over.PLAIN, false, false));
    }

    @Test
    public void theOtherWayIsNeverAFingerOnSomethingElse() {
        TapMemory.Verdict other = TapMemory.Verdict.OTHER_WAY;
        assertEquals(TapPlan.Way.CLICK, TapPlan.choose(TapPlan.Over.NOTHING, true, false, other, true));
        assertEquals(TapPlan.Way.FINGER, TapPlan.choose(TapPlan.Over.NOTHING, true, false, other, false));
        assertEquals(TapPlan.Way.REFUSE, TapPlan.choose(TapPlan.Over.CONTROL, true, false, other, false));
        assertEquals("nothing else to try: once more", TapPlan.Way.FINGER, TapPlan.choose(TapPlan.Over.NOTHING, false, false, other, true));
        assertEquals(TapPlan.Way.REFUSE, TapPlan.choose(TapPlan.Over.NOTHING, true, false, TapMemory.Verdict.REFUSE, true));
    }

    @Test
    public void scrollingClearGoesTowardsTheMiddle() {
        assertTrue("under a bar at the top: down", TapPlan.clearBy(150, 2000) > 0);
        assertTrue("under a bar at the bottom: up", TapPlan.clearBy(1900, 2000) < 0);
        for (int y = 0; y <= 2000; y += 100) assertTrue(Math.abs(TapPlan.clearBy(y, 2000)) >= 400 && Math.abs(TapPlan.clearBy(y, 2000)) <= 700);
    }

    @Test
    public void findTapsOnlyWhenItIsSure() {
        assertTrue(TapPlan.sure(1, 1));
        assertTrue(TapPlan.sure(0, 1));
        assertFalse(TapPlan.sure(2, 2));
        assertFalse(TapPlan.sure(0, 3));
        assertFalse(TapPlan.sure(0, 0));
    }

    // ------------------------------------------------------------ no wrong tap again

    private static final String BUY = TapMemory.key("com.example.browser", "Button", "Buy", null, false);

    private static String page(String... changed) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 40; i++) b.append("line ").append(i).append('\n');
        for (String c : changed) b.append(c).append('\n');
        return b.toString();
    }

    private static final String MENU = "Home\nLaptops\nPhones\nHelp\n";

    @Test
    public void aTapThatOpenedTheSitesMenuIsMadeAnotherWayThenRefused() {
        TapMemory m = new TapMemory();
        assertEquals(TapMemory.Verdict.GO, m.before(BUY, 500, 900, page(), 0));
        m.tapped(BUY, 500, 900, page(), null, true, 0);
        m.ledTo(MENU);
        // the menu is closed again, and a banner has pushed the page down meanwhile
        String back = page("A banner");
        assertEquals(TapMemory.Verdict.OTHER_WAY, m.before(BUY, 500, 1100, back, 1000));
        assertTrue(m.finger(BUY, 500, 1100, back));
        m.tapped(BUY, 500, 1100, back, null, false, 1000);
        m.ledTo(MENU);
        assertEquals(TapMemory.Verdict.REFUSE, m.before(BUY, 500, 1100, back, 2000));
        assertEquals("forgotten in time", TapMemory.Verdict.GO, m.before(BUY, 500, 1100, back, 3_600_000));
    }

    @Test
    public void closingTheWrongMenuDoesNotMakeItRight() {
        TapMemory m = new TapMemory();
        m.tapped(BUY, 500, 900, page(), MENU, true, 0);
        m.tapped(TapMemory.key("com.example.browser", "Button", "Close menu", null, false), 900, 100, MENU, page(), true, 10);
        assertEquals(TapMemory.Verdict.OTHER_WAY, m.before(BUY, 500, 900, page(), 20));
    }

    @Test
    public void usingTheScreenItLedToMakesItRight() {
        TapMemory m = new TapMemory();
        m.tapped(BUY, 500, 900, page(), MENU, true, 0);
        m.tapped(TapMemory.key("com.example.browser", "Link", "Laptops", null, false), 300, 300, MENU, "Laptops page", true, 10);
        assertEquals(TapMemory.Verdict.GO, m.before(BUY, 500, 900, page(), 20));
        m.tapped(BUY, 500, 900, page(), "Your name\n", true, 30);
        m.used("Your name\n");
        assertEquals("typed there", TapMemory.Verdict.GO, m.before(BUY, 500, 900, page(), 40));
    }

    @Test
    public void nothingChangedIsUnwantedToo() {
        TapMemory m = new TapMemory();
        m.tapped(BUY, 500, 900, page(), page(), true, 0);
        assertEquals(TapMemory.Verdict.OTHER_WAY, m.before(BUY, 500, 900, page(), 10));
        assertEquals("another one that says the same", TapMemory.Verdict.GO, m.before(BUY, 500, 1500, page(), 10));
        assertEquals("a slow app reacted after all", TapMemory.Verdict.GO, m.before(BUY, 500, 900, page("Added"), 10));
    }

    @Test
    public void buttonsPressedAgainAndAgainAreLeftAlone() {
        TapMemory m = new TapMemory();
        String plus = TapMemory.key("com.example.shop", "Button", "Increase quantity", null, false);
        for (int i = 1; i < 12; i++) {
            assertEquals("press " + i, TapMemory.Verdict.GO, m.before(plus, 700, 900, page("Quantity " + i), i));
            m.tapped(plus, 700, 900, page("Quantity " + i), null, true, i);
            m.ledTo(page("Quantity " + (i + 1)));
        }
        String next = TapMemory.key("com.example.setup", "Button", "Next", null, false);
        for (int i = 1; i < 6; i++) {
            assertEquals(TapMemory.Verdict.GO, m.before(next, 700, 1900, "Page " + i + "\nNext\n", 100 + i));
            m.tapped(next, 700, 1900, "Page " + i + "\nNext\n", "Page " + (i + 1) + "\nNext\n", true, 100 + i);
        }
        assertNull("a keypad's digit", TapMemory.key("com.example.dialer", "Button", "5", "id/five", false));
        assertNull(TapMemory.key("com.example.shop", "Button", "+", null, false));
        assertNull("a text field", TapMemory.key("com.example.shop", "EditText", "Search", "id/search", true));
        assertNull("a map or a game", TapMemory.key("com.example.game", "View", null, null, false));
        for (int i = 0; i < 9; i++) {
            assertEquals(TapMemory.Verdict.GO, m.before(null, 1, 1, page(), 200));
            m.tapped(null, 1, 1, page(), page(), true, 200);
        }
    }

    @Test
    public void plusAfterMinusIsNotAReturn() {
        TapMemory m = new TapMemory();
        String plus = TapMemory.key("com.example.shop", "Button", "Increase", null, false), minus = TapMemory.key("com.example.shop", "Button", "Decrease", null, false);
        m.tapped(plus, 700, 900, page("Quantity 1"), page("Quantity 2"), true, 0);
        m.tapped(minus, 500, 900, page("Quantity 2"), page("Quantity 1"), true, 1);
        assertEquals(TapMemory.Verdict.GO, m.before(plus, 700, 900, page("Quantity 1"), 2));
    }

    @Test
    public void placesFocusAndClocksDoNotMakeAnotherScreen() {
        String a = "window 3\n0,10,20,30 f Buy|null|null\n0,40,20,60 Ends in 04:59|null|null\nkeyboard\n";
        String b = "window 3\n0,110,20,130 Buy|null|null\n0,140,20,160 Ends in 04:12|null|null\n";
        assertEquals(TapMemory.lines(a), TapMemory.lines(b));
        assertFalse(TapMemory.lines(a).equals(TapMemory.lines(a.replace(" f Buy", " s Buy"))));
        assertNull(TapMemory.lines(null));
    }

    @Test
    public void whatWasApprovedReadsTheSame() {
        assertTrue("a countdown, nothing approved", TapPlan.same("app|Skip in 5", "app|Skip in 4", false));
        assertFalse(TapPlan.same("app|Pay 500", "app|Pay 5,000", true));
        assertFalse(TapPlan.same("app|Pay 500", "app|Pay 600", true));
        assertTrue(TapPlan.same("app|Pay 500", "app|Pay 500", true));
        assertFalse(TapPlan.same("app|Pay", null, true));
        assertFalse(TapPlan.same("app|Pay", "app|Cancel", false));
    }

    @Test
    public void oneWaitTellsBothWhetherAnythingChangedAndWhenItIsAtRest() {
        Settle end = new Settle("list", false, 700);
        long t = rest(end, x -> "list", Settle.Verdict.READY);
        assertTrue("the end of a list is not waited for twice", t >= 700 && t <= 700 + Settle.POLL_MS);
        assertFalse(end.moved());
        Settle late = new Settle("a", false, 1200);
        t = rest(late, x -> x < 1000 ? "a" : x < 2000 ? "b" + x : "c", Settle.Verdict.READY);
        assertTrue("a late change still gets its time to come to rest", t >= 2300);
        assertTrue(late.moved());
        Settle toast = new Settle("a", false, 1200);
        toast.reacted();
        assertTrue(rest(toast, x -> "a", Settle.Verdict.READY) < 700);
    }

    @Test
    public void aTimerTheTapSetIsAChangeAndATickingOneIsNot() {
        String five = "window 3\n0,0,9,9 05:00|null|null\n0,9,9,19 Buy|null|null\n";
        assertFalse(TapMemory.reacted(five, five.replace("05:00", "04:58"), false, 1000));
        assertTrue(TapMemory.reacted(five, five.replace("05:00", "06:00"), false, 1000));
        assertTrue("a time picker's next minute", TapMemory.reacted(five, five.replace("05:00", "05:01"), true, 1000));
        assertTrue(TapMemory.reacted(five, five.replace("Buy", "Added"), false, 1000));
        assertFalse(TapMemory.reacted(five, five, true, 1000));
        assertFalse(TapMemory.reacted(null, five, true, 1000));
        for (String l : new String[]{"Increase", "Next", "+", "Increase minutes", "+1 min", "Next page"}) assertTrue(l, TapMemory.counts(l));
        for (String l : new String[]{"Buy", "Menu", "Pay 5", null}) assertFalse(String.valueOf(l), TapMemory.counts(l));
    }

    @Test
    public void aLabelledIncreaseOnATimerIsNeverHeldBack() {
        TapMemory m = new TapMemory();
        String more = TapMemory.key("com.example.clock", "Button", "Increase minutes", null, false);
        for (int i = 0; i < 9; i++) {
            assertEquals("press " + i, TapMemory.Verdict.GO, m.before(more, 700, 900, "#\nIncrease minutes\n", i));
            m.tapped(more, 700, 900, "#\nIncrease minutes\n", "#\nIncrease minutes\n", true, i);
            m.worked();
        }
    }

    @Test
    public void theStepsShareOneSampleAndTheHiddenScreenDoesNotWait() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java").replace("\r", "");
        String step = tools.substring(tools.indexOf("private boolean step("), tools.indexOf("private String runFromPage(") < 0
                ? tools.indexOf("String runFromPage(") : tools.indexOf("private String runFromPage("));
        assertTrue(step.contains("background() ? svc.controlRevoked() : svc.awaitResume(tool)"));
        String after = tools.substring(tools.indexOf("private String afterAction("), tools.indexOf("private String screenPrint()"));
        assertEquals("one wait", 2, after.split("settle\\(", -1).length);
        assertTrue(after.contains("stepWorked()"));
        String scroll = tools.substring(tools.indexOf("private String scroll("), tools.indexOf("private String swipe("));
        assertFalse(scroll.contains("settle("));
        String fresh = tools.substring(tools.indexOf("private String freshScreen("), tools.indexOf("private boolean mayRead("));
        assertFalse("no second look for the same answer", fresh.contains("screenPrint("));
    }

    // ------------------------------------------------------------ a page's box out of view

    /** A box: its name starts with "-" when it is out of view. */
    private static final class Box {
        final String name;
        final java.util.List<Box> in;

        Box(String name, Box... in) {
            this.name = name;
            this.in = java.util.Arrays.asList(in);
        }
    }

    private static String shown(Box box, int deep, int left) {
        java.util.List<Box> out = new java.util.ArrayList<>();
        FreshTree.shown(box, new FreshTree.Tree<Box>() {
            @Override
            public java.util.List<Box> parts(Box of) {
                return of.in;
            }

            @Override
            public boolean visible(Box b) {
                return !b.name.startsWith("-");
            }
        }, deep, new int[]{left}, out);
        StringBuilder b = new StringBuilder();
        for (Box x : out) b.append(x.name).append(' ');
        return b.toString().trim();
    }

    @Test
    public void whatShowsInABoxOutOfViewIsRead() {
        Box page = new Box("-page", new Box("-bar", new Box("-logo")), new Box("-main", new Box("article", new Box("text")), new Box("foot")), new Box("tip"));
        assertEquals("article foot tip", shown(page, FreshTree.DEEP, FreshTree.BOXES));
        assertEquals("only so deep", "tip", shown(page, 1, FreshTree.BOXES));
        assertEquals("only so many", "", shown(page, FreshTree.DEEP, 2));
    }

    @Test
    public void aPagesRoundButtonIsPressedWithAFingerInTheClear() {
        assertEquals(TapPlan.Way.CLEAR, TapPlan.round(525, 2340, false));
        assertEquals(TapPlan.Way.FINGER, TapPlan.round(525, 2340, true));
        assertEquals(TapPlan.Way.FINGER, TapPlan.round(1170, 2340, false));
    }

    @Test
    public void onlyAWideBoxFromAboveIsLookedInto() {
        assertTrue("Wikipedia's article", FreshTree.around(255, 1080, 2206, 1080));
        assertFalse("a link above", FreshTree.around(255, 115, 2206, 1080));
        assertFalse("still to come", FreshTree.around(2206, 1080, 2206, 1080));
        assertTrue("in a box that has no height either", FreshTree.around(255, 1080, 0, 1080));
    }

    @Test
    public void whatWasScrolledToIsBroughtOutFromUnderAPagesBar() {
        assertTrue("Apple's stock bar", TapPlan.underBar(556, 2340, true));
        assertFalse(TapPlan.underBar(1100, 2340, true));
        assertFalse("nothing sticks there going down", TapPlan.underBar(2100, 2340, true));
        assertTrue(TapPlan.underBar(2100, 2340, false));
    }

    @Test
    public void onAPageAFingerFollowsOnlyWhenTheAgentTapsAgain() {
        assertEquals(TapPlan.Way.CLICK, TapPlan.choose(TapPlan.Over.MAYBE, true, false, TapMemory.Verdict.GO, true));
        assertEquals(TapPlan.Way.FINGER, TapPlan.choose(TapPlan.Over.MAYBE, true, false, TapMemory.Verdict.OTHER_WAY, false));
        assertEquals(TapPlan.Way.REFUSE, TapPlan.choose(TapPlan.Over.CONTROL, true, false, TapMemory.Verdict.OTHER_WAY, false));
        assertEquals(TapPlan.Way.REFUSE, TapPlan.choose(TapPlan.Over.MAYBE, true, false, TapMemory.Verdict.REFUSE, false));
        assertEquals("under a bar, with no click of its own", TapPlan.Way.CLEAR, TapPlan.choose(TapPlan.Over.MAYBE, false, false, TapMemory.Verdict.GO, true));
    }

    @Test
    public void aTapOnAFieldOrAMadeChoiceCountsAsDone() {
        assertTrue(FreshScreen.tapDone(true, true, false).contains("ready to type"));
        assertTrue(FreshScreen.tapDone(false, true, true).contains("already selected"));
        assertNull(FreshScreen.tapDone(false, true, false));
        assertNull(FreshScreen.tapDone(true, false, false));
        assertFalse(FreshScreen.tapDone(true, true, false).contains("NOTHING CHANGED"));
    }

    @Test
    public void theTypeStepGoesToTheTappedField() {
        assertTrue(FreshScreen.typeIntoTapped(true, true, true));
        assertTrue(FreshScreen.typeIntoTapped(true, false, false));
        assertFalse(FreshScreen.typeIntoTapped(true, false, true)); // the tap opened the box that has the focus now
        assertFalse(FreshScreen.typeIntoTapped(false, true, false));
    }

    @Test
    public void aFieldThatGoneOrEmptiedBySubmitIsNotReadBack() {
        assertFalse(FreshScreen.fieldDiffers(true, true, "", "red shoes"));
        assertFalse(FreshScreen.fieldDiffers(true, false, "", "red shoes"));
        assertFalse(FreshScreen.fieldDiffers(false, false, "old", "red shoes"));
        assertFalse(FreshScreen.fieldDiffers(false, true, "Red  shoes", "red shoes"));
        assertFalse(FreshScreen.fieldDiffers(false, true, "(123) 456-7890", "1234567890"));
        assertTrue(FreshScreen.fieldDiffers(false, true, "", "red shoes"));
        assertTrue(FreshScreen.fieldDiffers(true, true, "red", "red shoes"));
        assertTrue(FreshScreen.fieldDiffers(false, true, "15", "1-5"));
    }

    @Test
    public void onlyAScreenThatIsReallyLoadingIsToldSo() {
        assertTrue(Settle.stillLoading(Settle.Verdict.GIVE_UP, true));
        assertFalse(Settle.stillLoading(Settle.Verdict.GIVE_UP, false)); // it only keeps moving
        assertFalse(Settle.stillLoading(Settle.Verdict.READY, false));
        assertFalse(FreshScreen.part("a", null, "", true).contains("still loading"));
    }

    @Test
    public void theStatusBarIsLeftOutAndTheShadeIsNot() {
        assertTrue(Settle.statusBar("com.android.systemui", 0, 80, 2000));
        assertFalse(Settle.statusBar("com.android.systemui", 0, 2000, 2000)); // shade, quick settings
        assertFalse(Settle.statusBar("com.android.systemui", 1850, 150, 2000)); // the navigation bar
        assertFalse(Settle.statusBar("com.android.systemui", 700, 200, 2000)); // a system dialog
        assertFalse(Settle.statusBar("com.example.shop", 0, 80, 2000));
    }
}
