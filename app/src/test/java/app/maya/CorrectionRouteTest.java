package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/** Fault 2: a spoken or typed correction to the running job goes to that job at once, never the wait card. */
public class CorrectionRouteTest {
    private static final String SPOKEN_ROOM = "\n\n(These words came through a microphone and may be someone else in the room or misheard. "
            + "If they make no sense or don't fit the job, use no tool: ask only \"Did you mean me?\" and wait for the answer.)";

    @Test
    public void clearCorrectionsRouteToTheRunningJobStraightAway() {
        for (String spoken : new String[]{
                "Correction, it is an AI video making class, and put the subject as Class timing",
                "correction, the class is on Sunday",
                "change it to the afternoon batch",
                "change the subject to Class timing",
                "change to the online class",
                "not the old class but the new one",
                "the subject should be Class timing",
                "put the subject as Class timing",
                "body should be short and clear",
                "I meant the Friday session"}) {
            assertEquals(spoken, JobWait.Kind.CHANGE, JobWait.classify(spoken + SPOKEN_ROOM));
            assertEquals(spoken, JobWait.Route.CHANGE, JobWait.route(spoken + SPOKEN_ROOM, false, false, true));
            assertEquals("even while a send card waits: " + spoken, JobWait.Route.CHANGE,
                    JobWait.route(spoken + SPOKEN_ROOM, false, true, true));
        }
        assertEquals("a vague mention of 'instead' while a send card waits still waits on the card",
                JobWait.Route.LIST, JobWait.route("send it to my other address instead", false, true, true));
    }

    @Test
    public void trulyUnclearWordsStillWaitOnTheCard() {
        for (String vague : new String[]{"check the weather", "book a non-stop flight", "buy some milk", "also buy milk"}) {
            assertEquals(vague, JobWait.Kind.UNCLEAR, JobWait.classify(vague + SPOKEN_ROOM));
            assertEquals(vague, JobWait.Route.LIST, JobWait.route(vague + SPOKEN_ROOM, false, false, true));
        }
        for (String scrap : new String[]{"buy milk", "tap next", "maar", "video kukar"}) {
            assertEquals(scrap, JobWait.Kind.UNCLEAR, JobWait.classify(scrap + SPOKEN_ROOM));
            assertEquals(scrap, JobWait.Route.IGNORE, JobWait.route(scrap + SPOKEN_ROOM, false, false, true));
        }
    }
}
