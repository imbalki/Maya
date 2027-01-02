package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** MUST 5: the answer turn retries a BUSY helper once, then ends and shows the best facts found. */
public class AnswerTurnBusyRetryTest {
    @Test
    public void busyAnswerTurnGetsOneRetryOnly() {
        assertTrue(SearchWatch.canRetryAnswerTurn(0));
        assertFalse("second BUSY must not loop", SearchWatch.canRetryAnswerTurn(1));
        assertFalse(SearchWatch.canRetryAnswerTurn(2));
    }

    @Test
    public void chatHubCountsTheRetryAndFallsBackToBestFacts() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java").replace("\r", "");
        assertTrue(hub.contains("if (SearchWatch.canRetryAnswerTurn(ses.answerRetries))"));
        assertTrue(hub.contains("ses.answerRetries++;"));
        assertTrue(hub.contains("if (keepSearch == null) ses.answerRetries = 0;"));
        int busy = hub.indexOf("if (code == Helper.BUSY)");
        int retry = hub.indexOf("SearchWatch.canRetryAnswerTurn(ses.answerRetries)", busy);
        int wrap = hub.indexOf("if (w.needsWrap()) wrapUpFinds(ses);", retry);
        assertTrue("one retry branch comes first", retry > busy);
        assertTrue("after the retry, wrap up with best facts", wrap > retry);
        int postDelay = hub.indexOf("main.postDelayed(() -> {", busy);
        assertTrue("the retry is scheduled once", postDelay > busy);
        String watch = TestFiles.read("src/main/java/app/maya/SearchWatch.java");
        assertTrue(watch.contains("static boolean canRetryAnswerTurn(int retriesUsed)"));
    }
}
