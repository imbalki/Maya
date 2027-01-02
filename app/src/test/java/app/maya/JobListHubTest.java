package app.maya;

import static org.junit.Assert.*;

import org.junit.Test;

/**
 * The saved list inside ChatHub. Own words go through ChatHub's real code; ChatHub needs a phone (Handler, Context,
 * the accessibility service) for its other paths, so their wiring is checked on its source, one place each.
 */
public class JobListHubTest {

    private static Sessions.Msg user(String text) {
        return new Sessions.Msg(Bubble.Kind.USER, text);
    }

    // ---- 4. the owner's words of one job never count for another

    @Test
    public void ordinaryChatsKeepTodaysOwnWords() {
        Sessions.Session s = new Sessions.Session("c1", "opencode");
        s.messages.add(user("buy a lamp"));
        s.messages.add(new Sessions.Msg(Bubble.Kind.MAYA, "Done."));
        s.messages.add(user("message the plumber"));
        String[] w = ChatHub.ownWords(s);
        assertEquals("message the plumber", w[0]);
        assertTrue(w[1].startsWith("2:"));

        Sessions.Session f = new Sessions.Session("c2", "opencode");
        f.messages.add(user("buy a lamp"));
        f.messages.add(new Sessions.Msg(Bubble.Kind.ERROR, "That didn't work."));
        f.messages.add(user("message the plumber"));
        assertEquals("no list: a job that failed without an answer still counts, as today",
                "buy a lamp\nmessage the plumber", ChatHub.ownWords(f)[0]);
        assertNull(ChatHub.ownWords((Sessions.Session) null)[0]);
    }

    @Test
    public void aListItemsJobOwnsOnlyItsWordsAndItsCardAnswers() {
        Sessions.Session s = new Sessions.Session("c3", "opencode");
        s.messages.add(user("buy a lamp"));
        s.messages.add(new Sessions.Msg(Bubble.Kind.ERROR, "That didn't work.")); // failed without an answer
        JobWait.Item it = JobWait.add(s.jobQueue, "next message the plumber", 1L, false, JobWait.Kind.NEW);
        assertSame(it, JobWait.ownerStart(s.jobQueue, null, false));
        s.messages.add(user(it.text)); // as ChatHub.launchItem sends it
        assertEquals("next message the plumber", ChatHub.ownWords(s)[0]);

        JobWait.cardAnswered(s.jobQueue, "ANSWER: \u201cthe one at home\u201d");
        assertEquals("next message the plumber\nthe one at home", ChatHub.ownWords(s)[0]);
        JobWait.ownerChanged(s.jobQueue, "the plumber Ravi instead");
        assertEquals("a change the owner made is their own words for this job",
                "next message the plumber\nthe one at home\nthe plumber Ravi instead", ChatHub.ownWords(s)[0]);

        JobWait.jobEnded(s.jobQueue, false, true);
        assertEquals("once it ended the chat's own rule applies again",
                "buy a lamp\nnext message the plumber", ChatHub.ownWords(s)[0]);
    }

    // ---- wiring checked on ChatHub's source

    private static String hub() throws Exception {
        return TestFiles.read("src/main/java/app/maya/ChatHub.java");
    }

    private static String method(String s, String signature) {
        int from = s.indexOf(signature);
        assertTrue("missing: " + signature, from >= 0);
        int to = s.indexOf("\n    }", from);
        assertTrue("unclosed method: " + signature, to > from);
        return s.substring(from, to + 1);
    }

    private static int count(String s, String part) {
        int n = 0;
        for (int i = s.indexOf(part); i >= 0; i = s.indexOf(part, i + 1)) n++;
        return n;
    }

    @Test
    public void everyEndOfAJobGoesThroughOnePlace() throws Exception {
        String hub = hub();
        String one = method(hub, "private void jobEnded(Sessions.Session ses, boolean handed) {");
        assertTrue(one.contains("settleNotes(ses, handed)"));
        assertTrue("a handoff to another AI is no end", one.contains("if (!handed) listJobEnded("));
        assertEquals("notes are settled only there", 1, count(hub, "settleNotes(ses"));
        assertEquals("the list is settled only through listJobEnded", 1, count(hub, "JobWait.jobEnded("));

        assertTrue("error, give-up, helper gone", method(hub, "private void failRun(Sessions.Session ses, String why) {")
                .contains("jobEnded(ses, handed)"));
        assertTrue("Stop and a limit use one way to stop", method(hub, "    void stop(Sessions.Session ses) {").contains("stopRun(ses);")
                && method(hub, "void stopAtLimit(Sessions.Session ses) {").contains("stopRun(ses);"));
        assertTrue("Stop's give-up", method(hub, "private void stopRun(Sessions.Session ses) {").contains("jobEnded(ses, handed)"));
        int done = hub.indexOf("case \"maya_done\":");
        assertTrue("done", hub.substring(done, hub.indexOf("default:", done)).contains("jobEnded(ses, handed)"));
        assertTrue("wrap-up", method(hub, "private void wrapUpFinds(Sessions.Session ses) {").contains("jobEnded(ses, false)"));
        assertTrue("halt's give-up", method(hub, "private void haltForAnswer(Sessions.Session ses) {").contains("jobEnded(ses, false)"));
        assertFalse("the answer turn is no end", method(hub, "private boolean answerTurn(Sessions.Session ses) {")
                .contains("jobEnded("));
        assertTrue("limit with no other AI left", method(hub, "private void autoGaveUp(Sessions.Session ses, boolean tell) {")
                .contains("listJobEnded(ses, false)"));
        assertTrue("Stop waiting", method(hub, "void stopWaiting(Sessions.Session ses) {").contains("giveUpWait(ses)"));
        assertTrue(method(hub, "private void leaveAuto(Sessions.Session ses) {").contains("giveUpWait(ses)"));
        assertTrue(method(hub, "void autoWake(String chat) {").contains("giveUpWait(ses)"));
        assertTrue(method(hub, "private void giveUpWait(Sessions.Session ses) {").contains("listJobEnded(ses, false)"));
    }

    @Test
    public void wordsWhileAQuestionIsOpenGoToItInAddNote() throws Exception {
        String add = method(hub(), "String addNote(Sessions.Session ses, String text) {");
        int route = add.indexOf("JobWait.route(");
        assertTrue(route >= 0);
        assertTrue(add.indexOf("questionOpen(ses)") < route + 80);
        assertTrue(add.indexOf("answerQuestion(ses, text, spoken)") > route);
        assertTrue("never queued when it is an answer", add.indexOf("enqueueJobWait(") > add.indexOf("case LIST:"));
        assertTrue("an approval card's plain answer stays in the box", add.indexOf("approvalOpen(ses)") >= 0
                && add.indexOf("case KEEP:") > 0 && add.indexOf("ChatActivity.keepUnsent", add.indexOf("case KEEP:")) > 0);
        assertTrue("spoken words too", method(hub(), "void enqueueSpokenDuringJob(Sessions.Session ses, String text) {")
                .contains("case KEEP:"));
        assertTrue("a change to a running list item is the owner's own words for it",
                method(hub(), "private String addChangeNote(Sessions.Session ses, String text) {").contains("JobWait.ownerChanged("));
    }

    @Test
    public void spokenItemKeepsItsNoteAndEmptyWordsStayInTheBox() throws Exception {
        String hub = hub();
        assertTrue(method(hub, "private String launchItem(Sessions.Session ses, JobWait.Item next) {")
                .contains("next.spoken ? sendSpokenItem("));
        assertTrue(method(hub, "private String sendSpokenItem(Sessions.Session ses, String text) {")
                .contains("text + SPOKEN_ROOM"));
        String eq = method(hub, "private void enqueueJobWait(");
        int none = eq.indexOf("if (item == null)");
        assertTrue(none >= 0 && eq.indexOf("ChatActivity.keepUnsent(ses, text)", none) > none);
    }

    @Test
    public void continueIsTheOwnersTapWhateverTheLastOutcome() throws Exception {
        String hub = hub();
        String cont = method(hub, "String jobQueueContinue(Sessions.Session ses) {");
        assertTrue(cont.contains("ownerStartItem(ses, null)"));
        String start = method(hub, "private String ownerStartItem(Sessions.Session ses, String itemId) {");
        assertFalse("no outcome check on the owner's tap", start.contains("\"stopped\""));
        assertTrue(start.contains("JobWait.ownerStart("));
    }

    @Test
    public void automaticQueuedStartDoesNotStopOrCutOffEarlierSpokenAnswer() throws Exception {
        Hush.stop();
        int first = Hush.reply("chat-auto");
        assertFalse(Hush.stale(first));
        Hush.keepReading("chat-auto");
        int second = Hush.reply("chat-auto");
        assertFalse("earlier job answer continues until finished", Hush.stale(first));
        assertFalse("new job answer queues after it", Hush.stale(second));
        Hush.stop();
        assertTrue("user stop cancels both answers", Hush.stale(first) && Hush.stale(second));

        String hub = hub();
        String auto = method(hub, "private String launchNextQueuedJob(Sessions.Session ses) {");
        assertTrue("auto-start preserves earlier speech ticket", auto.contains("Hush.keepReading(ses.id)"));
        assertTrue("auto-start sets autoLaunch around launchItem", auto.contains("autoLaunch = true;"));
        String spoken = method(hub, "private String sendSpokenItem(Sessions.Session ses, String text) {");
        assertTrue("sendSpokenItem stops speech only on manual tap", spoken.contains("if (!autoLaunch) CodexLive.stopSpeech();"));
        String send = method(hub, "String sendFromUser(");
        assertTrue("sendFromUser skips stopping on automatic queued item", send.contains("if (!autoLaunch) CodexLive.stopSpeech();"));
    }
}
