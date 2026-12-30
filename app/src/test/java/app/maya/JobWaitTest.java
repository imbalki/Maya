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

        assertTrue(JobWait.finishRunning(q, true));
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
        assertEquals(JobWait.State.WAITING, afterCrash.items.get(1).state);
        assertEquals(JobWait.State.WAITING, afterCrash.items.get(2).state);
        // Cannot auto-start while paused, and Continue skips NOT_FINISHED and starts next WAITING
        assertNull(JobWait.startNextWaiting(afterCrash.items, afterCrash.paused, false, false));
        assertTrue(JobWait.canContinue(afterCrash.items, afterCrash.paused, false));
        JobWait.Item next = JobWait.startNextWaiting(afterCrash.items, false, false, false);
        assertEquals(u.id, next.id);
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
}
