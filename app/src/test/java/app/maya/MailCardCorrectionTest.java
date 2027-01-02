package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** MUST 3: a correction while the mail/approval card waits closes that card with CHANGES instead of leaving it open. */
public class MailCardCorrectionTest {
    @Test
    public void correctionsAreRecognisedBeforeScrapAndAnswerTheWaitingCard() {
        assertFalse("lone correction is a correction, never a scrap", JobWait.isScrap("correction"));
        for (String fix : new String[]{"correction", "Correction, put the subject as Class timing",
                "change it to the afternoon batch", "change the subject to Class timing",
                "the subject should be Class timing", "not the old class but the new one"}) {
            assertEquals(fix, JobWait.Route.CHANGE, JobWait.route(fix, false, true, true));
            assertEquals(fix, JobWait.Route.CHANGE, JobWait.route(fix, false, true, false));
            assertEquals(fix, JobWait.Route.CHANGE, JobWait.route(fix, false, false, true));
            assertTrue(fix, JobWait.cardCorrection(fix, true));
        }
        assertFalse("a vague 'instead' is not a card correction",
                JobWait.cardCorrection("send it to my other address instead", true));
        assertEquals(JobWait.Route.LIST,
                JobWait.route("send it to my other address instead", false, true, true));
        assertFalse(JobWait.cardCorrection("change the subject to X", false));

        JobWait.NotePlace place = JobWait.notePlace(JobWait.Route.CHANGE, "change the subject to X", true, false);
        assertFalse(JobWait.keepsComposerAndCard(JobWait.NotePlace.CARD_CHANGED));
        assertNull(JobWait.toastFor(JobWait.NotePlace.CARD_CHANGED, "change", "wait", "unclear", "kept"));
        assertEquals(JobWait.Route.CHANGE, JobWait.route("change the subject to X", false, true, true));
        assertFalse(place == JobWait.NotePlace.KEPT);
    }

    @Test
    public void chatHubClosesTheWaitingCardThroughBubbleChangeForTypedAndSpokenWords() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("if (JobWait.cardCorrection(text, approval))"));
        assertTrue(hub.contains("answerApprovalChange(ses, text, spoken)"));
        assertTrue(hub.contains("lastNotePlace = changedCard ? JobWait.NotePlace.CARD_CHANGED : JobWait.NotePlace.KEPT"));
        assertTrue(hub.contains("return spoken ? b.changeFromLive(card, text) : b.changeFromApp(card, text);"));
        assertTrue(hub.contains("if (JobWait.cardCorrection(text, true) && answerApprovalChange(ses, text, true)) return;"));
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(bubble.contains("boolean changeFromApp(String cardId, String change)"));
        assertTrue(bubble.contains("boolean changeFromLive(String cardId, String change)"));
        assertTrue(bubble.contains("pendingConfirm = null;"));
    }
}
