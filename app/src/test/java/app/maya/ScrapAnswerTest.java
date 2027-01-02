package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** MUST 6: "once"/"this time" and short answers to open question cards are never dropped as background scraps. */
public class ScrapAnswerTest {
    @Test
    public void onceAndThisTimeAreCardAnswersNotScraps() {
        for (String answer : new String[]{"once", "this time", "just this time", "yes", "no", "stop", "pause", "continue"}) {
            assertFalse(answer + " must not be a scrap", JobWait.isScrap(answer));
        }
        assertTrue(JobWait.isScrap("chai garam"));
        assertEquals(JobWait.Route.KEEP, JobWait.route("once", false, true, true));
        assertEquals(JobWait.Route.KEEP, JobWait.route("this time", false, true, true));
        assertEquals(JobWait.Route.QUESTION, JobWait.route("once", true, false, false));
        assertEquals(JobWait.Route.QUESTION, JobWait.route("blue", true, false, true));
        assertEquals(JobWait.Route.QUESTION, JobWait.route("video banana", true, false, false));
        assertEquals(JobWait.NotePlace.QUESTION,
                JobWait.notePlace(JobWait.Route.QUESTION, "once", false, true));
        assertEquals("an approval card's words are checked before the scrap filter",
                JobWait.Route.LIST, JobWait.route("video banana", false, true, true));
        assertEquals("even without a list, approval card words skip the scrap filter",
                JobWait.Route.CHANGE, JobWait.route("video banana", false, true, false));
    }

    @Test
    public void chatHubPassesQuestionOpenAloneAndChecksApprovalBeforeScrap() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("JobWait.route(text, questionOpen(ses), approval, list)"));
        assertFalse(hub.contains("JobWait.route(text, list && questionOpen(ses), approval, list)"));
        int live = hub.indexOf("void liveJobNote(");
        int liveEnd = hub.indexOf("private final java.util.Map<Sessions.Session, Runnable> questionReplacements", live);
        String body = hub.substring(live, liveEnd);
        int approval = body.indexOf("if (approvalOpen(ses))");
        int scrap = body.indexOf("JobWait.isScrap(text)");
        assertTrue("approval card comes before scrap filter", approval >= 0 && scrap > approval);
    }
}
