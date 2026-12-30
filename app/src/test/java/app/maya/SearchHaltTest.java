package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** After a watched look-up is halted, the owner always gets an answer or the finds so far — never a helper-gone fail. */
public class SearchHaltTest {
    private static String src(String file) throws Exception {
        return TestFiles.read("src/main/java/app/maya/" + file);
    }

    private static int at(String s, String part) {
        int i = s.indexOf(part);
        assertTrue("missing: " + part, i >= 0);
        return i;
    }

    private static String method(String s, String signature) {
        int from = at(s, signature);
        int to = s.indexOf("\n    }", from);
        assertTrue("unclosed method: " + signature, to > from);
        return s.substring(from, to + 1);
    }

    @Test
    public void stopThrowingStillHaltsAndAnswers() throws Exception {
        String hub = src("ChatHub.java");
        String halt = method(hub, "private void haltForAnswer(Sessions.Session ses) {");
        assertFalse("Helper.run stop throwing must not skip the halt",
                halt.contains("return; // (it goes on as it was)"));
        assertTrue("the run is halted even when stop throws", halt.contains("ses.search.halt()"));
        int haltAt = at(halt, "ses.search.halt()");
        int stopAt = at(halt, "Helper.run(");
        assertTrue("halt is set before stop so a quick maya_done cannot slip in", haltAt < stopAt);
        assertTrue("a stopped helper still gets its answer turn", halt.contains("answerTurn(ses)"));
        assertTrue("when the answer turn cannot start, the finds so far are shown",
                halt.contains("wrapUpFinds(ses)"));
    }

    @Test
    public void helperGoneOfAHaltedRunAnswersInsteadOfFailing() throws Exception {
        String hub = src("ChatHub.java");
        String fail = method(hub, "private void failRun(Sessions.Session ses, String why) {");
        assertTrue("a halted search is wrapped, not failed as helper-gone", fail.contains("needsWrap()"));
        assertTrue(fail.contains("answerTurn(ses)"));
        assertTrue(fail.contains("wrapUpFinds(ses)"));
        int wrap = at(fail, "needsWrap()");
        int err = fail.indexOf("addOwnError(ses, why");
        assertTrue("the helper-gone line is not used while a wrap-up is due", wrap < err || err < 0);
        String gone = method(hub, "private void helperGone(Sessions.Session ses, int runId, int code) {");
        assertTrue("reap still runs, then failRun which wraps a halted search", gone.contains("failRun(ses, why)"));
        int busy = at(gone, "code == Helper.BUSY");
        assertTrue("BUSY of the answer helper still wraps when a wrap-up is due",
                gone.indexOf("needsWrap()", busy) >= 0);
        assertTrue("BUSY wrap uses failRun, which shows the finds, and does not reap the older helper",
                gone.indexOf("failRun(", busy) >= 0 && gone.indexOf("failRun(", busy) < gone.indexOf("reap", busy));
    }

    @Test
    public void mayaDoneAndTheHaltTimeoutWrapWhenTheAnswerTurnCannotStart() throws Exception {
        String hub = src("ChatHub.java");
        int done = at(hub, "case \"maya_done\":");
        String body = hub.substring(done, hub.indexOf("default:", done));
        assertTrue("a late maya_done of the halted run still answers", body.contains("answerTurn(ses)"));
        assertTrue("if that turn cannot start, the finds so far are shown", body.contains("needsWrap()"));
        assertTrue(body.contains("wrapUpFinds(ses)"));
        int wrap = at(body, "wrapUpFinds(ses)");
        int failed = body.indexOf("hub_agent_stopped");
        assertTrue("no false failed between halt and wrap-up", wrap < failed || failed < 0);
        String wrapUp = method(hub, "private void wrapUpFinds(Sessions.Session ses) {");
        assertTrue("the owner sees a Maya line, not helper-gone", wrapUp.contains("Bubble.Kind.MAYA"));
        assertTrue(wrapUp.contains("SearchWatch.WRAP_UP"));
        assertFalse(wrapUp.contains("hub_helper_gone"));
        assertFalse(wrapUp.contains("\"failed\""));
    }

    @Test
    public void answerTurnKeepsTheHaltUntilItCanReallyStart() throws Exception {
        String hub = src("ChatHub.java");
        String turn = method(hub, "private boolean answerTurn(Sessions.Session ses) {");
        int take = at(turn, "takeAnswerTurn()");
        assertTrue("an update in progress is checked before the halt is consumed",
                at(turn, "AgentUpdates.updating") < take);
        assertTrue("a refused model is checked before the halt is consumed",
                at(turn, "OpenRouterSetup.refusal") < take);
        assertTrue("an OpenCode refusal is checked before the halt is consumed",
                at(turn, "resolveOpenCodeBeforeStart") < take);
    }

    @Test
    public void wrapUpIsDueUntilTheAnswerTurnOrTheFindsMessage() {
        SearchWatch w = new SearchWatch("Find the cheapest price for a printer", 10_000);
        w.sawSearch();
        assertFalse(w.needsWrap());
        w.halt();
        assertTrue(w.halting());
        assertTrue(w.needsWrap());
        assertTrue(w.takeAnswerTurn());
        assertFalse("the turn consumed the halt", w.halting());
        assertTrue("the wrap is still due until an answer or the finds message", w.needsWrap());
        w.answered();
        assertFalse(w.needsWrap());

        SearchWatch stopped = new SearchWatch("Find the cheapest price for a printer", 10_000);
        stopped.sawSearch();
        stopped.halt();
        stopped.userStopped();
        assertFalse("the person's Stop does not wrap", stopped.needsWrap());
        assertEqualsWrapUp();
    }

    @Test
    public void answerTurnKeepsTheWrapDueUntilTextOrTheFinds() throws Exception {
        String hub = src("ChatHub.java");
        String turn = method(hub, "private boolean answerTurn(Sessions.Session ses) {");
        assertTrue(turn.contains("SearchWatch watch = ses.search"));
        int start = at(turn, "startRun(ses)");
        assertFalse("clearing search after startRun drops wrap when the answer helper is BUSY or dies",
                turn.contains("ses.search = null"));
        int keep = turn.indexOf("ses.search = watch", start);
        assertTrue("the halted watch is kept after startRun so BUSY or a dead helper can still wrap", keep > start);
        String wrapUp = method(hub, "private void wrapUpFinds(Sessions.Session ses) {");
        assertTrue("wrap-up closes the due flag so it fires once", wrapUp.contains("ses.search.answered()"));
        String startRun = method(hub, "private void startRun(Sessions.Session ses) {");
        assertTrue("a new request replaces the watch, so a pending wrap is cancelled",
                startRun.contains("new SearchWatch("));
        String stop = method(hub, "void stop(Sessions.Session ses) {");
        assertTrue("the person's Stop marks the search watch stopped so it does not wrap",
                stop.contains("SearchWatch sw = ses.search;") && stop.contains("sw.userStopped()"));
    }

    private static void assertEqualsWrapUp() {
        org.junit.Assert.assertEquals("Time was up for this search. What was found is in the steps above. "
                + "Say if you want Maya to look further.", SearchWatch.WRAP_UP);
    }
}
