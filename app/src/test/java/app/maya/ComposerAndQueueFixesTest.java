package app.maya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Pure-JVM tests running production code for:
 * - typing a short answer (1 to 3 words, e.g. "yes") while an approval card is open keeps the box & card and never approves;
 * - Bubble's stateBoxKey changes whenever the waiting list or its paused state changes;
 * - dictated/typed note messages match where the words really went (waiting list, unclear, kept, change);
 * - "Not pressed." is recognized by Tools.notDone().
 */
public class ComposerAndQueueFixesTest {

    @Test
    public void shortAnswerWhileApprovalOpenKeepsComposerAndCardAndNeverApproves() {
        for (String typed : new String[]{"yes", "no", "ok", "Yes please", "ok send it", "this time", "go ahead"}) {
            JobWait.Route r = JobWait.route(typed, false, true, true);
            assertEquals("short answer routed to KEEP: " + typed, JobWait.Route.KEEP, r);
            JobWait.NotePlace place = JobWait.notePlace(r, typed, true, false);
            assertEquals("place is KEPT: " + typed, JobWait.NotePlace.KEPT, place);
            assertTrue("composer keeps words and leaves approval card up: " + typed,
                    JobWait.keepsComposerAndCard(place));
            assertEquals("keeping unsent words does not double text already in box",
                    typed, JobWait.mergeUnsent(typed, typed));
        }

        // Empty box or different prior draft still merges cleanly.
        assertEquals("yes", JobWait.mergeUnsent("", "yes"));
        assertEquals("draft\nyes", JobWait.mergeUnsent("draft", "yes"));

        // Non-kept routes clear the composer normally.
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.SENT));
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.CHANGE));
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.WAITING));
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.UNCLEAR));
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.QUESTION));

        // Typed "yes" NEVER counts as approval for any approval action (only QUESTION accepts typed answers).
        for (MayaCards.Action action : MayaCards.Action.values()) {
            if (action == MayaCards.Action.QUESTION) {
                assertTrue("TYPED answers QUESTION",
                        VoiceAnswers.originMayApprove(action, CardAnswer.Origin.TYPED, true));
            } else {
                assertFalse("TYPED must never approve " + action,
                        VoiceAnswers.originMayApprove(action, CardAnswer.Origin.TYPED, true));
            }
        }
    }

    @Test
    public void bubbleStateBoxKeyChangesWhenWaitingListOrPausedStateChanges() {
        Sessions.Session ses = new Sessions.Session("c-queue-key", "opencode");
        ses.running = true;

        String k0 = Bubble.stateBoxKey(ses, false, false);

        // Unpersisted item is not yet visible, so key stays the same until persisted.
        JobWait.Item item = JobWait.add(ses.jobQueue, "next check the parcel", 1_000L, false, JobWait.Kind.NEW);
        item.persisted = false;
        assertEquals("unpersisted item stays hidden", k0, Bubble.stateBoxKey(ses, false, false));

        // Persisted item becomes visible -> key changes so Bubble redraws.
        item.persisted = true;
        String k1 = Bubble.stateBoxKey(ses, false, false);
        assertNotEquals("persisted waiting item must change stateBoxKey", k0, k1);

        // Flipping paused state changes key (Continue button shows/hides).
        ses.jobQueuePaused = true;
        String k2 = Bubble.stateBoxKey(ses, false, false);
        assertNotEquals("paused state change must change stateBoxKey", k1, k2);

        ses.jobQueuePaused = false;
        assertEquals("unpausing restores previous key", k1, Bubble.stateBoxKey(ses, false, false));

        // Adding an unclear item and marking its job over both change the key.
        JobWait.Item unclear = JobWait.add(ses.jobQueue, "send the draft", 2_000L, true, JobWait.Kind.UNCLEAR);
        String k3 = Bubble.stateBoxKey(ses, false, false);
        assertNotEquals("adding unclear item must change stateBoxKey", k1, k3);

        unclear.jobOver = true;
        String k4 = Bubble.stateBoxKey(ses, false, false);
        assertNotEquals("jobOver change must change stateBoxKey", k3, k4);

        // State change (UNCLEAR -> WAITING) and removal both change the key.
        JobWait.chooseAfter(ses.jobQueue, unclear.id);
        String k5 = Bubble.stateBoxKey(ses, false, false);
        assertNotEquals("item state change must change stateBoxKey", k4, k5);

        JobWait.remove(ses.jobQueue, unclear.id);
        assertEquals("removing item returns key to remaining list", k1, Bubble.stateBoxKey(ses, false, false));
    }

    @Test
    public void dictatedNoteMessageMatchesWhereWordsReallyWent() {
        String changeMsg = "Added while working";
        String waitingMsg = "Added to the waiting list";
        String unclearMsg = "Added to the waiting list: change this job, or do it after?";
        String keptMsg = "Kept in the message box";

        // 1. Clear new request -> WAITING -> waiting list message.
        JobWait.Route rWait = JobWait.route("next check the train times", false, false, true);
        JobWait.NotePlace pWait = JobWait.notePlace(rWait, "next check the train times", false, false);
        assertEquals(JobWait.NotePlace.WAITING, pWait);
        assertEquals(waitingMsg, JobWait.toastFor(pWait, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 2. Unclear request -> UNCLEAR -> unclear message.
        JobWait.Route rUnclear = JobWait.route("check the train times", false, false, true);
        JobWait.NotePlace pUnclear = JobWait.notePlace(rUnclear, "check the train times", false, false);
        assertEquals(JobWait.NotePlace.UNCLEAR, pUnclear);
        assertEquals(unclearMsg, JobWait.toastFor(pUnclear, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 3. Longer request while approval card is open -> UNCLEAR -> unclear message.
        JobWait.Route rAppLong = JobWait.route("after that check the train times", false, true, true);
        JobWait.NotePlace pAppLong = JobWait.notePlace(rAppLong, "after that check the train times", true, false);
        assertEquals(JobWait.NotePlace.UNCLEAR, pAppLong);
        assertEquals(unclearMsg, JobWait.toastFor(pAppLong, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 4. Short plain answer while approval card is open -> KEPT -> kept message.
        JobWait.Route rKeep = JobWait.route("yes", false, true, true);
        JobWait.NotePlace pKeep = JobWait.notePlace(rKeep, "yes", true, false);
        assertEquals(JobWait.NotePlace.KEPT, pKeep);
        assertEquals(keptMsg, JobWait.toastFor(pKeep, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 5. Question card disappeared before answering -> KEPT -> kept message.
        JobWait.NotePlace pMissedQ = JobWait.notePlace(JobWait.Route.QUESTION, "the blue one", false, false);
        assertEquals(JobWait.NotePlace.KEPT, pMissedQ);
        assertEquals(keptMsg, JobWait.toastFor(pMissedQ, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 6. Empty once app mic caveat is stripped -> KEPT -> kept message.
        String onlyWrapper = "\n\n(These words came through a microphone and may have errors.)";
        JobWait.NotePlace pEmpty = JobWait.notePlace(JobWait.Route.LIST, onlyWrapper, false, false);
        assertEquals(JobWait.NotePlace.KEPT, pEmpty);
        assertEquals(keptMsg, JobWait.toastFor(pEmpty, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 7. Clear change -> CHANGE -> change message.
        JobWait.Route rChange = JobWait.route("use the blue one instead", false, false, true);
        JobWait.NotePlace pChange = JobWait.notePlace(rChange, "use the blue one instead", false, false);
        assertEquals(JobWait.NotePlace.CHANGE, pChange);
        assertEquals(changeMsg, JobWait.toastFor(pChange, changeMsg, waitingMsg, unclearMsg, keptMsg));

        // 8. Answered question or ordinary sent message -> no note toast.
        assertNull(JobWait.toastFor(JobWait.NotePlace.QUESTION, changeMsg, waitingMsg, unclearMsg, keptMsg));
        assertNull(JobWait.toastFor(JobWait.NotePlace.SENT, changeMsg, waitingMsg, unclearMsg, keptMsg));
    }

    @Test
    public void notPressedIsRecognizedAsNotDoneByTools() throws Exception {
        JSONObject notPressed = new JSONObject().put("content", new JSONArray()
                .put(new JSONObject().put("text",
                        "Not pressed. The user approved, but Send is no longer on the screen.")));
        assertTrue("\"Not pressed.\" must count as notDone", Tools.notDone(notPressed));

        JSONObject done = new JSONObject().put("content", new JSONArray()
                .put(new JSONObject().put("text", "Tapped.")));
        assertFalse("normal tap result is done", Tools.notDone(done));
    }
}
