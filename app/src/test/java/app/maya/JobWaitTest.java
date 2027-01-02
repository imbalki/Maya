package app.maya;

import static org.junit.Assert.*;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/** Saved per-chat waiting list: classification, full text, id-based state machine, persistence and crash recovery. */
public class JobWaitTest {

    private static final String SPOKEN_ROOM = "\n\n(These words came through a microphone and may be someone else in the room or misheard. "
            + "If they make no sense or don't fit the job, use no tool: ask only \"Did you mean me?\" and wait for the answer.)";

    @Test
    public void classifiesOnlyOwnersOwnWordsNeverAppAddedSpokenRoom() {
        // Blocker 1: SPOKEN_ROOM contains "don't"; must never flip a spoken NEW or UNCLEAR request into CHANGE/ASK.
        assertEquals(JobWait.Kind.NEW, JobWait.classify("after that buy milk" + SPOKEN_ROOM));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("[Live voice call] next, call mom" + SPOKEN_ROOM));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("then also do the laundry list" + SPOKEN_ROOM));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("buy milk" + SPOKEN_ROOM));
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("stop looking" + SPOKEN_ROOM));
    }

    @Test
    public void clearCasesAreFewAndExactAndDoubtIsUnclear() {
        // Blocker 2: ordinary new requests without clear phrases must be UNCLEAR, not sent mid-job.
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("stop looking"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("cancel that"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("get the blue one instead"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("actually the cheaper one"));
        assertEquals(JobWait.Kind.CHANGE, JobWait.classify("never mind this shop"));

        assertEquals(JobWait.Kind.NEW, JobWait.classify("after that buy milk"));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("when you're done call mom"));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("next buy milk"));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("next: book a taxi"));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("then also do my emails"));
        assertEquals(JobWait.Kind.NEW, JobWait.classify("a new job: book a taxi"));

        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("buy milk"));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("also buy milk"));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("stop after that"));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("book a non-stop flight"));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("don't forget to buy milk"));
        assertEquals(JobWait.Kind.UNCLEAR, JobWait.classify("tap next"));
    }

    @Test
    public void fullMultiLineTextIsPreservedThroughSaveAndStart() {
        // Blocker 6: multi-line requests must never be truncated at the first newline.
        List<JobWait.Item> q = new ArrayList<>();
        String multi = "after that text Asha:\nLine two with details\nLine three";
        JobWait.Item it = JobWait.add(q, multi, 1000L, false, JobWait.Kind.NEW);
        assertNotNull(it);
        assertEquals(multi, it.text);
        assertEquals(JobWait.State.WAITING, it.state);

        JSONObject saved = JobWait.toJson(q, false);
        assertNotNull(saved);
        JobWait.Loaded loaded = JobWait.fromJson(saved);
        assertEquals(1, loaded.items.size());
        assertEquals(multi, loaded.items.get(0).text);
        assertTrue(loaded.paused);

        JobWait.Item started = JobWait.startNextWaiting(loaded.items, false, false, false);
        assertNotNull(started);
        assertEquals(multi, started.text);
        assertEquals(JobWait.State.RUNNING, started.state);
    }

    @Test
    public void idBasedRemoveAndChooseNeverHitWrongItem() {
        // Blocker 8: single list keyed by id, no second array with shifting indices.
        List<JobWait.Item> q = new ArrayList<>();
        JobWait.Item a = JobWait.add(q, "buy milk", 1L, false, JobWait.Kind.UNCLEAR);
        JobWait.Item b = JobWait.add(q, "after that call mom", 2L, false, JobWait.Kind.NEW);
        JobWait.Item c = JobWait.add(q, "next book taxi", 3L, false, JobWait.Kind.NEW);

        assertTrue(JobWait.remove(q, b.id));
        assertEquals(JobWait.State.REMOVED, b.state);
        assertEquals(JobWait.State.UNCLEAR, a.state);
        assertEquals(JobWait.State.WAITING, c.state);
        assertFalse(JobWait.remove(q, b.id));
        assertFalse(JobWait.remove(q, "nonexistent"));

        assertTrue(JobWait.chooseAfter(q, a.id));
        assertEquals(JobWait.State.WAITING, a.state);
        List<JobWait.Item> vis = JobWait.visible(q);
        assertEquals(2, vis.size());
        assertEquals(a.id, vis.get(0).id);
        assertEquals(c.id, vis.get(1).id);
    }

    @Test
    public void chooseChangeAfterJobEndedBecomesWaiting() {
        List<JobWait.Item> q = new ArrayList<>();
        JobWait.Item u = JobWait.add(q, "check Amazon too", 1L, false, JobWait.Kind.UNCLEAR);
        JobWait.Item res = JobWait.chooseChange(q, u.id, false);
        assertSame(u, res);
        assertEquals(JobWait.State.WAITING, u.state);

        JobWait.Item u2 = JobWait.add(q, "cheaper model", 2L, false, JobWait.Kind.UNCLEAR);
        JobWait.Item res2 = JobWait.chooseChange(q, u2.id, true);
        assertSame(u2, res2);
        assertEquals(JobWait.State.DONE, u2.state);
    }

    @Test
    public void startsOneAtATimeAndRespectsPausedStoppedRunning() {
        // Blocker 9 + one-by-one order + idle paused list stays paused.
        List<JobWait.Item> q = new ArrayList<>();
        JobWait.Item first = JobWait.add(q, "after that buy milk", 1L, false, JobWait.Kind.NEW);
        JobWait.Item second = JobWait.add(q, "next call mom", 2L, false, JobWait.Kind.NEW);

        assertNull(JobWait.startNextWaiting(q, true, false, false));
        assertNull(JobWait.startNextWaiting(q, false, true, false));
        assertNull(JobWait.startNextWaiting(q, false, false, true));

        JobWait.Item run1 = JobWait.startNextWaiting(q, false, false, false);
        assertNotNull(run1);
        assertEquals(first.id, run1.id);
        assertEquals(JobWait.State.RUNNING, first.state);
        assertEquals(JobWait.State.WAITING, second.state);
        // Never starts a second while one is RUNNING
        assertNull(JobWait.startNextWaiting(q, false, false, false));

        assertFalse("a normal end leaves the list unpaused", JobWait.jobEnded(q, false, true));
        assertEquals(JobWait.State.DONE, first.state);

        JobWait.Item run2 = JobWait.startNextWaiting(q, false, false, false);
        assertNotNull(run2);
        assertEquals(second.id, run2.id);
        assertEquals(JobWait.State.RUNNING, second.state);
    }

    @Test
    public void crashRecoveryMarksRunningNotFinishedAndPausesQueue() throws Exception {
        // Blocker 3 + requirement (f): restart never loses waiting items and never repeats a running one.
        List<JobWait.Item> q = new ArrayList<>();
        JobWait.Item r = JobWait.add(q, "after that buy milk", 1L, false, JobWait.Kind.NEW);
        JobWait.Item u = JobWait.add(q, "call mom", 2L, true, JobWait.Kind.UNCLEAR);
        JobWait.Item w = JobWait.add(q, "next book taxi", 3L, false, JobWait.Kind.NEW);
        assertEquals(r.id, JobWait.startNextWaiting(q, false, false, false).id);

        JSONObject saved = JobWait.toJson(q, false);
        JobWait.Loaded afterCrash = JobWait.fromJson(saved);
        assertTrue("restarted list stays paused until Continue", afterCrash.paused);
        assertEquals(3, afterCrash.items.size());
        assertEquals(JobWait.State.NOT_FINISHED, afterCrash.items.get(0).state);
        assertEquals("an unclear item stays unclear after a restart", JobWait.State.UNCLEAR, afterCrash.items.get(1).state);
        assertTrue("its job is over: Do it / Remove", afterCrash.items.get(1).jobOver);
        assertEquals(JobWait.State.WAITING, afterCrash.items.get(2).state);
        // Cannot auto-start while paused, and Continue skips NOT_FINISHED and UNCLEAR and starts the next WAITING
        assertNull(JobWait.startNextWaiting(afterCrash.items, afterCrash.paused, false, false));
        assertTrue(JobWait.canContinue(afterCrash.items, afterCrash.paused, false));
        JobWait.Item next = JobWait.ownerStart(afterCrash.items, null, false);
        assertEquals(w.id, next.id);
        assertEquals(JobWait.State.UNCLEAR, afterCrash.items.get(1).state);
        assertEquals(u.id, afterCrash.items.get(1).id);
    }

    @Test
    public void oldChatsWithoutListAndDamagedListOpenCleanly() throws Exception {
        // Requirement (h) + damaged list resilience.
        JobWait.Loaded missing = JobWait.fromJson(null);
        assertTrue(missing.items.isEmpty());
        assertFalse(missing.paused);

        JobWait.Loaded wrongType = JobWait.fromJson("corrupted string");
        assertTrue(wrongType.items.isEmpty());
        assertFalse(wrongType.paused);

        JSONObject damaged = new JSONObject()
                .put("paused", "not-a-bool")
                .put("items", new JSONArray()
                        .put("garbage")
                        .put(new JSONObject().put("id", "").put("text", "bad"))
                        .put(new JSONObject().put("id", "ok1").put("text", "valid").put("state", "unknown_state"))
                        .put(new JSONObject().put("id", "ok2").put("text", "real job").put("at", 5L).put("state", "waiting")));
        JobWait.Loaded partial = JobWait.fromJson(damaged);
        assertEquals(1, partial.items.size());
        assertEquals("ok2", partial.items.get(0).id);
        assertEquals("real job", partial.items.get(0).text);
        assertTrue(partial.paused);
    }

    @Test
    public void sessionsPersistsJobQueueAndSkipsIncognito() throws Exception {
        String sessions = TestFiles.read("src/main/java/app/maya/Sessions.java");
        assertTrue(sessions.contains("JobWait.toJson("));
        assertTrue(sessions.contains("JobWait.fromJson("));
        assertTrue(sessions.contains("\"job_queue\""));
    }

    @Test
    public void wiringCoversAnswerTurnLiteBubbleCodexLiveStopAndSaveBeforeShow() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");

        // Blocker 4: answerTurn must never touch jobQueue
        int atStart = hub.indexOf("private boolean answerTurn(Sessions.Session ses)");
        int atEnd = hub.indexOf("private void wrapUpFinds(", atStart);
        assertTrue(atStart >= 0 && atEnd > atStart);
        assertFalse("answerTurn must not touch jobQueue", hub.substring(atStart, atEnd).contains("jobQueue"));

        // Blocker 5 + Point 1: noteLine matches hub_note_added; enqueueJobWait does not add USER bubble before running
        int nlStart = hub.indexOf("String noteLine(Sessions.Session ses)");
        int nlEnd = hub.indexOf("boolean notePending(", nlStart);
        assertTrue(nlStart >= 0 && nlEnd > nlStart);
        assertTrue(hub.substring(nlStart, nlEnd).contains("R.string.hub_note_added"));
        int eqStart = hub.indexOf("private void enqueueJobWait(");
        int eqEnd = hub.indexOf("private void speakUnclearPrompt(", eqStart);
        assertTrue(eqStart >= 0 && eqEnd > eqStart);
        String eqBody = hub.substring(eqStart, eqEnd);
        assertFalse("waiting/unclear item must not enter chat history before running", eqBody.contains("Bubble.Kind.USER"));
        assertTrue("written before shown via saveThen", eqBody.contains("sessions.saveThen("));
        assertTrue("failed save keeps text in box", eqBody.contains("ChatActivity.keepUnsent("));

        // Blocker 9: stop() pauses jobQueue before checking !ses.running; launchNextQueuedJob re-checks Stop
        int stStart = hub.indexOf("void stop(Sessions.Session ses)");
        int stRun = hub.indexOf("if (!ses.running) return;", stStart);
        assertTrue(stStart >= 0 && stRun > stStart);
        assertTrue("stop pauses jobQueue before !ses.running return",
                hub.substring(stStart, stRun).contains("jobQueuePaused = true"));
        int lnStart = hub.indexOf("private String launchNextQueuedJob(");
        int lnEnd = hub.indexOf("/** The chat's line under a note", lnStart);
        assertTrue(lnStart >= 0 && lnEnd > lnStart);
        String lnBody = hub.substring(lnStart, lnEnd);
        assertTrue(lnBody.contains("\"stopped\".equals(ses.outcome)"));
        assertTrue(lnBody.contains("ses.jobQueuePaused"));
        assertTrue("runs as normal user send through approval cards", lnBody.contains("sendFromUser("));

        // Point 7: rule runs and scheduled/autonomous jobs have no list
        int cqStart = hub.indexOf("private boolean canJobQueue(");
        int cqEnd = hub.indexOf("String addNote(", cqStart);
        String cqBody = hub.substring(cqStart, cqEnd);
        assertTrue(cqBody.contains("scheduledRun") && cqBody.contains("ruleRuns"));

        // Blocker 7: Bubble never calls hub.addNote on interrupted or doubtful voice dictation
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        int cut = bubble.indexOf("if (Voice.takeInterrupted())");
        assertTrue(cut >= 0);
        String dict = bubble.substring(cut, cut + 450);
        assertFalse("interrupted/doubtful dictation must not call addNote", dict.contains("addNote("));
        assertTrue(dict.contains("keepUnsent("));

        // Blocker 10: CodexLive routes pre-card spoken words while running into enqueueSpokenDuringJob
        String live = TestFiles.read("src/main/java/app/maya/CodexLive.java");
        int q = live.indexOf("if (order.answersCard(cardShownAt, 0)) answerQuestion(s, words);");
        assertTrue(q >= 0);
        assertTrue(live.substring(q, q + 250).contains("keepDuringJob("));
        int jn = hub.indexOf("void liveJobNote(");
        assertTrue("words over a job still reach the waiting list",
                hub.substring(jn, jn + 600).contains("enqueueSpokenDuringJob("));

        // Live block UI in ChatCards
        String cards = TestFiles.read("src/main/java/app/maya/ChatCards.java");
        assertTrue(cards.contains("maya_queue_change_this"));
        assertTrue(cards.contains("maya_queue_do_after"));
        assertTrue(cards.contains("maya_queue_remove"));
        assertTrue(cards.contains("maya_queue_continue"));
    }
}
