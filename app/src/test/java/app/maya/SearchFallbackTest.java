package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Fault 4: a search wrap-up gives one answer turn, and never ends on the bare "Time was up" line. */
public class SearchFallbackTest {
    private static final long NOW = 100_000L;

    @Test
    public void webLookUpCapGivesTheModelTimeToAnswerThenOneRetryableTurn() {
        SearchWatch w = new SearchWatch("Find the opening hours of the city museum", NOW);
        for (int i = 0; i < 7; i++) w.noteWebLookUp("lookup " + i);
        w.sawSearch();
        assertFalse("not halted the instant the seventh look-up is refused", w.wrapUpDue(NOW, from -> 0));
        assertFalse("still inside the answer grace", w.wrapUpDue(NOW + 10_000, from -> NOW + 10_000 - from));
        assertTrue("halt after the grace period", w.wrapUpDue(NOW + 16_000, from -> NOW + 16_000 - from));

        w.halt();
        assertTrue(w.takeAnswerTurn());
        assertFalse("consumed once", w.takeAnswerTurn());
        w.retryAnswerTurn();
        assertTrue("BUSY retry can re-arm the answer turn", w.takeAnswerTurn());
    }

    @Test
    public void fallbackShowsFoundFactsInPlainWordsAndNeverTheBareTimeUpLine() {
        SearchWatch w = new SearchWatch("Find the opening hours of the city museum", NOW);
        w.noteFactText("websearch",
                "## [Museum visit](https://museum.example/tickets)\n\n"
                        + "The museum is open on Sunday from 10 am to 5 pm.\n"
                        + "Adult ticket price is ₹20 on the official page.\n");
        String reply = w.plainFallback();
        assertTrue(reply, reply.contains("open on Sunday from 10 am to 5 pm"));
        assertTrue(reply, reply.contains("Adult ticket price is ₹20"));
        assertTrue("says some details may be unsure", reply.contains("unsure"));
        assertFalse(reply.contains("Time was up for this search"));
        assertFalse("markdown link is cleaned to words", reply.contains("https://museum.example"));

        SearchWatch empty = new SearchWatch("Find the opening hours of the city museum", NOW);
        String none = empty.plainFallback();
        assertFalse(none.contains("Time was up for this search"));
        assertTrue(none, none.contains("Say go on"));
    }

    @Test
    public void chatHubWiringUsesPlainFallbackAndRetriesBusyAnswerTurn() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("w.plainFallback()"));
        assertTrue(hub.contains("w.retryAnswerTurn()"));
        assertTrue(hub.contains("sw.noteFactText(low, text)"));
        assertTrue(hub.contains("if (ses.answerTurn && w != null)"));
    }
}
