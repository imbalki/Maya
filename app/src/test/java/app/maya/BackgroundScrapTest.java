package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Fault 7: one- or two-word background scraps are ignored while a job runs, except control words and answers. */
public class BackgroundScrapTest {
    private static final String SPOKEN_ROOM = "\n\n(These words came through a microphone and may be someone else in the room or misheard. "
            + "If they make no sense or don't fit the job, use no tool: ask only \"Did you mean me?\" and wait for the answer.)";

    @Test
    public void shortBackgroundScrapsAreIgnoredAndNeverBecomeJobs() {
        for (String scrap : new String[]{"kya", "check", "video banana", "mode detail", "chai garam", "table fan"}) {
            assertTrue(scrap, JobWait.isScrap(scrap + SPOKEN_ROOM));
            assertEquals(scrap, JobWait.Route.IGNORE, JobWait.route(scrap + SPOKEN_ROOM, false, false, true));
            assertEquals(scrap, JobWait.Route.IGNORE, JobWait.route(scrap, false, false, false));
            JobWait.NotePlace place = JobWait.notePlace(JobWait.Route.IGNORE, scrap, false, false);
            assertEquals(JobWait.NotePlace.IGNORED, place);
            assertFalse("ignored scraps leave no toast", JobWait.keepsComposerAndCard(place));
            assertNull(JobWait.toastFor(place, "change", "waiting", "unclear", "kept"));
        }
    }

    @Test
    public void controlWordsAndShortAnswersAreNeverIgnored() {
        assertFalse(JobWait.isScrap("stop"));
        assertFalse(JobWait.isScrap("pause"));
        assertFalse(JobWait.isScrap("continue"));
        assertFalse(JobWait.isScrap("yes"));
        assertFalse(JobWait.isScrap("no"));
        assertFalse(JobWait.isScrap("yes please"));
        assertFalse(JobWait.isScrap("no thanks"));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("stop", false, false, true));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("pause", false, false, true));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("continue", false, false, true));
        assertEquals(JobWait.Route.KEEP, JobWait.route("yes", false, true, true));
        assertEquals(JobWait.Route.KEEP, JobWait.route("no", false, true, true));

        // One word that answers an open question is an answer, not a scrap.
        for (String answer : new String[]{"blue", "second", "check", "video banana"}) {
            assertEquals(answer, JobWait.Route.QUESTION, JobWait.route(answer, true, false, true));
        }
        // A real new request (three words or more) still goes to the waiting list as before.
        assertEquals(JobWait.Route.LIST, JobWait.route("buy some milk", false, false, true));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("use the blue one instead", false, false, true));
    }

    @Test
    public void chatHubIgnoresTheScrapInBothTypedAndSpokenPaths() throws Exception {

        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int typed = hub.indexOf("String addNote(Sessions.Session ses, String text)");
        int typedEnd = hub.indexOf("static boolean approvalOpen(", typed);
        assertTrue(typed > 0 && typedEnd > typed);
        String addNoteBody = hub.substring(typed, typedEnd);
        assertTrue(addNoteBody.contains("case IGNORE:"));
        int spoken = hub.indexOf("void enqueueSpokenDuringJob(");
        int spokenEnd = hub.indexOf("private void enqueueJobWait(", spoken);
        assertTrue(spoken > 0 && spokenEnd > spoken);
        assertTrue(hub.substring(spoken, spokenEnd).contains("case IGNORE:"));
        assertTrue(hub.contains("JobWait.isScrap(text)"));
    }
}
