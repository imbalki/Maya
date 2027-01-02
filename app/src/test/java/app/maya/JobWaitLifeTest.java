package app.maya;

import static org.junit.Assert.*;

import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * The whole life of a saved list item (see the table at the top of JobWait), one test per fault found in review.
 * These drive the same JobWait calls ChatHub makes at each step (add, a job's end, Continue, Do it, restart).
 */
public class JobWaitLifeTest {

    private static final String SPOKEN_ROOM = "\n\n(These words came through a microphone and may be someone else in the room or misheard. "
            + "If they make no sense or don't fit the job, use no tool: ask only \"Did you mean me?\" and wait for the answer.)";

    /** What ChatHub.listJobEnded does at every end: settle, then maybe start the first waiting item by itself. */
    private static final class Chat {
        final List<JobWait.Item> list = new ArrayList<>();
        boolean paused;
        boolean running;

        JobWait.Item end(boolean normal) {
            running = false;
            paused = JobWait.jobEnded(list, paused, normal);
            if (!JobWait.startsByItself(list, paused, normal)) return null;
            JobWait.Item next = JobWait.startNextWaiting(list, paused, false, running);
            if (next != null) running = true;
            return next;
        }

        /** ChatHub.ownerStartItem: the owner's tap (Continue: null) starts an item whatever the last outcome. */
        JobWait.Item tap(String id) {
            JobWait.Item next = JobWait.ownerStart(list, id, running);
            if (next != null && id == null) paused = false;
            if (next != null) running = true;
            return next;
        }
    }

    // ---- 1. an unclear item never runs without the owner's tap

    @Test
    public void unclearItemNeverRunsByItselfWhenItsJobEnds() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item u = JobWait.add(c.list, "check the other shop", 1L, false, JobWait.Kind.UNCLEAR);
        assertEquals(JobWait.State.UNCLEAR, u.state);
        assertFalse(u.jobOver);

        assertNull("nothing starts by itself", c.end(true));
        assertEquals("it stays in the list", JobWait.State.UNCLEAR, u.state);
        assertTrue("its choices become Do it and Remove", u.jobOver);
        assertTrue(u.visible());
        assertNull("not even a later automatic start takes it", JobWait.startNextWaiting(c.list, false, false, false));
    }

    @Test
    public void aWaitingItemStartsAtTheEndButTheUnclearOneBesideItDoesNot() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item u = JobWait.add(c.list, "also the blue one", 1L, false, JobWait.Kind.UNCLEAR);
        JobWait.Item w = JobWait.add(c.list, "after that call the shop", 2L, false, JobWait.Kind.NEW);

        JobWait.Item started = c.end(true);
        assertSame(w, started);
        assertEquals(JobWait.State.UNCLEAR, u.state);
        // the job of w ends too: u is still waiting for a tap
        assertNull(c.end(true));
        assertEquals(JobWait.State.DONE, w.state);
        assertEquals(JobWait.State.UNCLEAR, u.state);
    }

    @Test
    public void doItAndRemoveAreTheOwnersTapsOnAnUnclearItemAfterItsJob() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item u = JobWait.add(c.list, "look on the other site", 1L, false, JobWait.Kind.UNCLEAR);
        JobWait.Item gone = JobWait.add(c.list, "maybe red", 2L, false, JobWait.Kind.UNCLEAR);
        c.end(true);

        assertSame(u, JobWait.chooseDoIt(c.list, u.id));
        assertSame("Do it starts that item now", u, c.tap(u.id));
        assertEquals(JobWait.State.RUNNING, u.state);
        assertTrue(JobWait.remove(c.list, gone.id));
        assertEquals(JobWait.State.REMOVED, gone.state);
    }

    @Test
    public void doItWhileAnotherJobRunsWaitsForThatJob() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item u = JobWait.add(c.list, "the cheaper one", 1L, false, JobWait.Kind.UNCLEAR);
        c.end(true);
        c.running = true; // the owner sent something else meanwhile
        JobWait.chooseDoIt(c.list, u.id);
        assertNull(c.tap(u.id));
        assertEquals(JobWait.State.WAITING, u.state);
        assertSame("it starts at that job's normal end", u, c.end(true));
    }

    @Test
    public void restartKeepsAnUnclearItemUnclear() throws Exception {
        List<JobWait.Item> q = new ArrayList<>();
        JobWait.Item u = JobWait.add(q, "and the charger", 1L, true, JobWait.Kind.UNCLEAR);
        JSONObject saved = JobWait.toJson(q, false);
        JobWait.Loaded back = JobWait.fromJson(saved);
        assertEquals(1, back.items.size());
        assertEquals(u.id, back.items.get(0).id);
        assertEquals("not turned into waiting", JobWait.State.UNCLEAR, back.items.get(0).state);
        assertTrue(back.items.get(0).jobOver);
        assertFalse("Continue has nothing to start", JobWait.canContinue(back.items, back.paused, false));
        assertNull(JobWait.ownerStart(back.items, null, false));
    }

    @Test
    public void changeThisJobAfterTheJobEndedIsNoChangeToIt() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item u = JobWait.add(c.list, "the other colour", 1L, false, JobWait.Kind.UNCLEAR);
        c.end(true);
        // a tap that crossed the end, while the next job runs: never a note to that other job
        JobWait.Item it = JobWait.chooseChange(c.list, u.id, true);
        assertSame(u, it);
        assertEquals(JobWait.State.WAITING, u.state);
    }

    // ---- 2. Continue after Stop starts the next waiting item

    @Test
    public void continueAfterStopStartsTheNextWaitingItem() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item w1 = JobWait.add(c.list, "next book a cab", 1L, false, JobWait.Kind.NEW);
        JobWait.Item w2 = JobWait.add(c.list, "after that call home", 2L, false, JobWait.Kind.NEW);
        c.paused = true; // Stop pauses the list
        assertNull("a stopped job starts nothing by itself", c.end(false));
        assertTrue(c.paused);
        assertTrue("Continue shows", JobWait.canContinue(c.list, c.paused, c.running));
        // the old Continue went through the automatic start, which refuses after Stop: nothing started
        assertNull(JobWait.startNextWaiting(c.list, false, true, false));

        assertSame("the owner's tap starts it whatever the last outcome", w1, c.tap(null));
        assertFalse("hidden once an item has started", JobWait.canContinue(c.list, c.paused, c.running));
        assertEquals(JobWait.State.WAITING, w2.state);
    }

    @Test
    public void continueStaysWhileNothingStartedAndHidesWhenNoneIsLeft() {
        Chat c = new Chat();
        c.running = true;
        JobWait.Item w = JobWait.add(c.list, "next send the photo", 1L, false, JobWait.Kind.NEW);
        c.end(false);
        assertTrue(JobWait.canContinue(c.list, c.paused, false));
        assertNull("not while a job runs", JobWait.ownerStart(c.list, null, true));
        assertTrue("still shown: nothing started", JobWait.canContinue(c.list, c.paused, false));
        assertTrue(JobWait.remove(c.list, w.id));
        assertFalse("hidden: none is left", JobWait.canContinue(c.list, c.paused, false));
    }

    @Test
    public void runningItemIsNotFinishedAfterStopAndDoneAfterANormalEnd() {
        Chat c = new Chat();
        JobWait.Item a = JobWait.add(c.list, "next one", 1L, false, JobWait.Kind.NEW);
        JobWait.Item b = JobWait.add(c.list, "next two", 2L, false, JobWait.Kind.NEW);
        assertSame(a, c.tap(null));
        c.end(false);
        assertEquals(JobWait.State.NOT_FINISHED, a.state);
        assertTrue(c.paused);
        assertSame(b, c.tap(null));
        assertNull(c.end(true));
        assertEquals(JobWait.State.DONE, b.state);
        assertFalse("nothing waits: not paused", c.paused);
    }

    // ---- 3. an answer while a question card is open goes to that question

    @Test
    public void wordsWhileAQuestionIsOpenAnswerItAndNeverEnterTheList() {
        assertEquals(JobWait.Route.QUESTION, JobWait.route("the blue one", true, false, true));
        assertEquals(JobWait.Route.QUESTION, JobWait.route("after that buy milk", true, false, true));
        assertEquals(JobWait.Route.QUESTION, JobWait.route("the second" + SPOKEN_ROOM, true, false, true));
        // no question: as before
        assertEquals(JobWait.Route.IGNORE, JobWait.route("buy milk", false, false, true));
        assertEquals(JobWait.Route.LIST, JobWait.route("buy some milk", false, false, true));
        assertEquals(JobWait.Route.LIST, JobWait.route("after that buy milk", false, false, true));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("get the blue one instead", false, false, true));
        assertEquals(JobWait.Route.IGNORE, JobWait.route("buy milk", false, false, false));
        assertEquals("a chat without a list keeps notes as before", JobWait.Route.CHANGE,
                JobWait.route("buy some milk", false, false, false));
    }

    @Test
    public void plainAnswersWhileAnApprovalCardIsOpenNeverEnterTheList() {
        for (String w : new String[]{"yes", "no", "ok", "okay", "stop", "don't", "Yes please", "no thanks", "go ahead",
                "don't send", "this time", "never", "always", "send it", "wait", "Cancel.", "no" + SPOKEN_ROOM}) {
            assertEquals(w, JobWait.Route.KEEP, JobWait.route(w, false, true, true));
            assertTrue(w, JobWait.plainAnswer(w));
        }
        // longer words may go to the list, as unclear (never as a clear change or a clear new job)
        assertEquals(JobWait.Route.LIST, JobWait.route("after that order the printer ink", false, true, true));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.kindFor("after that order the printer ink", true));
        assertEquals(JobWait.Route.LIST, JobWait.route("send it to my other address instead", false, true, true));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.kindFor("send it to my other address instead", true));
        assertFalse(JobWait.plainAnswer("book a table for four tonight"));
        // no approval card: as before
        assertEquals(JobWait.Route.CHANGE, JobWait.route("stop", false, false, true));
        assertEquals(JobWait.Route.LIST, JobWait.route("yes", false, false, true));
        assertEquals("a chat without a list keeps notes as before", JobWait.Route.CHANGE,
                JobWait.route("yes", false, true, false));
        // a question card takes words first
        assertEquals(JobWait.Route.QUESTION, JobWait.route("yes", true, false, true));
    }

    // ---- 4. own words of a list item's job

    @Test
    public void ownWordsOfAListItemsJobAreItsWordsAndItsCardAnswersOnly() {
        Chat c = new Chat();
        JobWait.Item a = JobWait.add(c.list, "next message the plumber", 1L, false, JobWait.Kind.NEW);
        assertNull("no list item runs: the chat's own rule applies", JobWait.ownWords(c.list));
        assertFalse("no list item runs: an answer is nobody's", JobWait.cardAnswered(c.list, "ANSWER: \u201cyes\u201d"));

        c.tap(null);
        assertEquals("next message the plumber", JobWait.ownWords(c.list));
        assertTrue(JobWait.cardAnswered(c.list, "ANSWER (typed by the user): \u201cthe one at home\u201d"));
        assertFalse("no answer is no words", JobWait.cardAnswered(c.list,
                "NO ANSWER: the user did not answer. Don't guess; stop and ask in your reply."));
        assertTrue(JobWait.cardAnswered(c.list,
                "ANSWER: \u201cSecond\u201d The user may have changed the screen meanwhile: call read_screen before going on."));
        assertEquals("next message the plumber\nthe one at home\nSecond", JobWait.ownWords(c.list));
        assertTrue("a change the owner makes to it is their own request for this job",
                JobWait.ownerChanged(c.list, "send it to Ravi instead" + SPOKEN_ROOM));
        assertEquals("next message the plumber\nthe one at home\nSecond\nsend it to Ravi instead", JobWait.ownWords(c.list));

        c.end(false); // failed without an answer: the next item's job gets none of these
        assertFalse("no list item runs: a change is the chat's, as today", JobWait.ownerChanged(c.list, "instead the red one"));
        JobWait.Item b = JobWait.add(c.list, "next order paper", 2L, false, JobWait.Kind.NEW);
        assertSame(b, c.tap(null));
        assertEquals("next order paper", JobWait.ownWords(c.list));
        assertEquals(JobWait.State.NOT_FINISHED, a.state);
    }

    // ---- smaller: spoken note kept, empty text kept

    @Test
    public void aSpokenItemStaysSpokenUntilItStarts() throws Exception {
        Chat c = new Chat();
        JobWait.Item s = JobWait.add(c.list, "next call the shop" + SPOKEN_ROOM, 1L, true, JobWait.Kind.NEW);
        assertEquals("only the owner's words are shown", "next call the shop", s.text);
        JobWait.Loaded back = JobWait.fromJson(JobWait.toJson(c.list, false));
        JobWait.Item started = JobWait.ownerStart(back.items, null, false);
        assertTrue("ChatHub.launchItem sends it with the microphone note", started.spoken);
    }

    @Test
    public void wordsThatAreEmptyOnceCleanedAreNotListed() {
        List<JobWait.Item> q = new ArrayList<>();
        assertNull("ChatHub.enqueueJobWait keeps the original in the box", JobWait.add(q, "[Live voice call] " + SPOKEN_ROOM,
                1L, true, JobWait.Kind.UNCLEAR));
        assertTrue(q.isEmpty());
    }
}
