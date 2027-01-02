package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class ReturnToChatTest {
    private final ReturnToChat.Run app = run("first-chat", ReturnToChat.Surface.APP);
    private final ReturnToChat.Run panel = run("second-chat", ReturnToChat.Surface.PANEL);

    private static ReturnToChat.Run run(String id, ReturnToChat.Surface surface) {
        return new ReturnToChat.Run(id, surface, "Compare the two models", 100, 0, 0);
    }

    @Test
    public void usesTheFinishedJobsChatAndSurfaceEvenWithAnotherChatOpen() {
        assertSame(app, ReturnToChat.automatic(app, true, false, false, false, false, false, false, false, false));
        assertSame(panel, ReturnToChat.automatic(panel, true, false, false, false, false, false, false, false, false));
        assertEquals("first-chat", app.chat);
        assertEquals("second-chat", panel.chat);
        assertEquals(ReturnToChat.Surface.APP, app.surface);
        assertEquals(ReturnToChat.Surface.PANEL, panel.surface);
    }

    @Test
    public void anySingleExceptionKeepsTheCurrentScreen() {
        String[] exceptions = {"no other app", "hidden screen", "owner stopped", "owner has control",
                "owner used the phone", "phone call", "locked", "another job uses the phone", "owner step in app"};
        for (int i = 0; i < exceptions.length; i++) {
            ReturnToChat.Run subject = i == 0 ? app : panel;
            assertNull(exceptions[i], ReturnToChat.automatic(subject, i != 0, i == 1, i == 2, i == 3, i == 4,
                    i == 5, i == 6, i == 7, i == 8));
        }
    }

    @Test
    public void panelComesBackWithoutAnotherAppAndHomeKeepsItsChat() {
        assertEquals(ReturnToChat.Surface.APP, ReturnToChat.surface(false, false, true));
        assertEquals(ReturnToChat.Surface.APP, ReturnToChat.surface(false, true, false));
        assertEquals(ReturnToChat.Surface.PANEL, ReturnToChat.surface(true, false, true));
        assertNull(ReturnToChat.surface(false, false, false));
        assertSame(panel, ReturnToChat.automatic(panel, false, false, false, false, false, false, false, false, false));
        assertNull(ReturnToChat.automatic(app, false, false, false, false, false, false, false, false, false));
    }

    @Test
    public void movingABackgroundJobToTheUsersScreenStopsPanelReturn() throws Exception {
        ReturnToChat.Run behind = run("second-chat", ReturnToChat.Surface.PANEL);
        assertFalse(behind.hidden);
        ReturnToChat.movedToScreen(behind);
        assertTrue("a job moved to the real screen is marked hidden for return purposes", behind.hidden);
        assertNull("panel must not pop over the app the user must tap",
                ReturnToChat.automatic(behind, false, behind.hidden, false, false, false, false, false, false, false));
        String toScreen = method(source("Tools"), "private String toScreen(");
        assertTrue("toScreen uses the return marker", toScreen.contains("ReturnToChat.movedToScreen("));
    }

    @Test
    public void navigationOnlyLeavesTheTargetOpen() {
        for (String request : new String[]{"Open the shop app.", "Please just open https://example.com/cart?item=demo",
                "Only launch Settings", "Show me the cart", "Show me the product page"}) {
            assertTrue(request, ReturnToChat.openOnly(request));
        }
        for (String request : new String[]{"Open the shop and compare prices", "Open the shop to check the price",
                "Open the shop. Look up the warranty.", "Show me the prices in the shop app", "Find the lowest price", ""}) {
            assertFalse(request, ReturnToChat.openOnly(request));
        }
    }

    @Test
    public void earlyPricesAndNarratedFailureReachTheSameFinalReturn() throws Exception {
        String hub = source("ChatHub");
        String watch = method(hub, "private void watchSearch(");
        assertTrue(at(watch, "showUnattachedPrices(ses, w, list)") < at(watch, "haltForAnswer(ses)"));
        String turn = method(hub, "private boolean answerTurn(");
        assertTrue(turn.contains("runEnded(ses, true)") && turn.contains("startRun(ses, watch)"));
        String wrap = method(hub, "private void wrapUpFinds(");
        assertTrue(wrap.contains("if (!pricesPosted) add(") && wrap.contains("runEnded(ses)"));
        String end = method(hub, "private void runEnded(Sessions.Session ses, boolean handed)");
        assertTrue(end.contains("if (!handed) {\n            returnAfterRun(ses);"));
        assertTrue(at(end, "narrateEndedRun(ses,") < at(end, "returnAfterRun(ses)"));
        assertTrue(method(hub, "private boolean narrateEndedRun(").contains("showErrorText(ses, line, true)"));
    }

    @Test
    public void ownerStopAndLoopLimitRemainDifferent() throws Exception {
        String hub = source("ChatHub");
        assertTrue(method(hub, "void stop(Sessions.Session ses)").contains("ownerStopped = true"));
        assertFalse(method(hub, "void stopAtLimit(").contains("ownerStopped = true"));
        assertTrue(method(source("Tools"), "private void endRun(").contains("hub.stopAtLimit(s)"));
    }

    @Test
    public void onlyAnActualGatedActionUpdatesTheLastActionFact() {
        int[] actions = {0};
        HandBack.begin();
        try {
            HandBack.onAction(() -> actions[0]++);
            HandBack.look();
            assertEquals(0, actions[0]);
            HandBack.act();
            assertEquals(1, actions[0]);
            HandBack.set(true);
            try {
                HandBack.act();
                org.junit.Assert.fail("A blocked action updated the clock");
            } catch (HandBack.Taken expected) {
                assertEquals(1, actions[0]);
            }
        } finally {
            HandBack.end();
            HandBack.set(false);
        }
        HandBack.act();
        assertEquals(1, actions[0]);
    }

    @Test
    public void openingTheResultUsesItsIdAndLeavesThePriorTaskBelowIt() throws Exception {
        String hub = source("ChatHub");
        String open = method(hub, "private void openRunChat(");
        assertTrue(open.contains("sessions.find(run.chat)") && open.contains("putExtra(\"id\", run.chat)"));
        assertTrue(open.contains("bubble.showRunChat(ses)") && !open.contains("sessions.current"));
        assertTrue(open.contains("FLAG_ACTIVITY_MULTIPLE_TASK") && !open.contains("FLAG_ACTIVITY_CLEAR_TOP"));
        assertTrue(open.contains("HandBack.act();\n            if (ownerTap || !HandBack.taken()) svc.startActivity(intent);"));
        assertTrue(method(hub, "boolean openPendingRunChat(").contains("openRunChat(svc, run, true)"));
        String bubble = source("Bubble");
        assertTrue(method(bubble, "boolean showRunChat(").contains("hub.select(ses)"));
        assertTrue(method(bubble, "boolean showRunChat(").contains("scrollToEnd()"));
        assertTrue(method(bubble, "private void expand(boolean runResult)").contains("if (!runResult && call != null"));
    }

    private static String source(String name) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + name + ".java");
    }

    private static String method(String source, String signature) {
        int start = at(source, signature);
        int end = source.indexOf("\n    }", start);
        assertTrue(signature, end > start);
        return source.substring(start, end);
    }

    private static int at(String source, String text) {
        int at = source.indexOf(text);
        assertTrue(text, at >= 0);
        return at;
    }
}
