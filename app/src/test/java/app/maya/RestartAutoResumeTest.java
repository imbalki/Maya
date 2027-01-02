package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Fault 6: after a one-time-permission restart the job carries on by itself once instead of waiting for Continue. */
public class RestartAutoResumeTest {
    @Test
    public void oneTimePermissionRevokedIsRecognisedFromReasonOrDescription() {
        assertTrue(RestartAutoResume.oneTimePermissionRevoked(8, null));
        assertTrue(RestartAutoResume.oneTimePermissionRevoked(8, "runtime permission changed"));
        assertTrue(RestartAutoResume.oneTimePermissionRevoked(13, "one-time permission revoked"));
        assertTrue(RestartAutoResume.oneTimePermissionRevoked(12, "One time permission revoked by system"));
        assertTrue(RestartAutoResume.oneTimePermissionRevoked(13, "permission revoked"));
        assertFalse(RestartAutoResume.oneTimePermissionRevoked(4, "crash"));
        assertFalse(RestartAutoResume.oneTimePermissionRevoked(10, "user requested"));
        assertFalse(RestartAutoResume.oneTimePermissionRevoked(3, "low memory"));
        assertFalse(RestartAutoResume.oneTimePermissionRevoked(12, null));
        assertFalse(RestartAutoResume.oneTimePermissionRevoked(12, ""));
    }

    @Test
    public void carriesOnOnlyOnceForThatRestartAndNeverWithoutTheRevokedReason() {
        long now = 1_000_000L;
        assertTrue(RestartAutoResume.canAutoResume(true, 0, now));
        assertFalse("not after another ordinary restart", RestartAutoResume.canAutoResume(false, 0, now));
        assertFalse("not in a loop right after carrying on once",
                RestartAutoResume.canAutoResume(true, now - 1000, now));
        assertFalse("not inside the once window",
                RestartAutoResume.canAutoResume(true, now - RestartAutoResume.ONCE_MS + 1, now));
        assertTrue("a later separate restart may carry on again",
                RestartAutoResume.canAutoResume(true, now - RestartAutoResume.ONCE_MS, now));
    }

    @Test
    public void startupWiringCarriesTheInterruptedChatOnByItself() throws Exception {
        String hub = TestFiles.read("src/main/java/app/maya/ChatHub.java");
        assertTrue(hub.contains("RestartAutoResume.previousExitWasOneTime(app)"));
        assertTrue(hub.contains("RestartAutoResume.canAutoResume(true,"));
        assertTrue(hub.contains("carryOn.add(s)"));
        assertTrue(hub.contains("if (sessions.find(s.id) == s && s.interrupted && !s.running) resume(s);"));
        String prefs = TestFiles.read("src/main/java/app/maya/Prefs.java");
        assertTrue(prefs.contains("restartAutoResumeAt"));
        assertTrue(prefs.contains("setRestartAutoResumeAt"));
    }
}
