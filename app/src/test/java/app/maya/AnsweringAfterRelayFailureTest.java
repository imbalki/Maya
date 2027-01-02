package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Fault 6: an answering model (events after a relay failure) must not be marked failed as "went quiet". */
public class AnsweringAfterRelayFailureTest {
    @Test
    public void eventsAfterTheFailureMeanTheModelIsStillAnswering() {
        assertTrue(RelayStep.producedAfterFailure(1000L, 1400L));
        assertFalse("no event after the failure is quiet", RelayStep.producedAfterFailure(1400L, 1000L));
        assertFalse("same moment is not proof of an answer", RelayStep.producedAfterFailure(1000L, 1000L));
        assertFalse("unknown failure time", RelayStep.producedAfterFailure(0L, 1400L));
    }

    @Test
    public void chatHubLetsAnAnsweringRunFinishAndClearsTheFailure() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        int at = hub.indexOf("void relayFailed(");
        int end = hub.indexOf("\n    /**", at);
        String body = hub.substring(at, end);
        assertTrue(body.contains("RelayStep.producedAfterFailure(failedAt, ses.lastEventAt)"));
        assertTrue(body.contains("Relay.clearFailure(chat, token, why)"));
        assertTrue("gives up only when no event came after the failure", body.indexOf("giveUp(ses, why)") > body.indexOf("producedAfterFailure"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Relay.java").contains("static void clearFailure("));
    }
}
