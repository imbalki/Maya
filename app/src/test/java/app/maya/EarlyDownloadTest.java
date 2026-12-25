package app.maya;

import org.junit.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.Assert.*;

/** JVM unit tests for E2's EarlyDownload planner, Wi-Fi/space checks, and resume logic. */
public class EarlyDownloadTest {
    private static final long GB = 1024L * 1024 * 1024;

    @Test
    public void decideStartChecksReadyThenSpaceThenWifi() {
        assertEquals(EarlyDownload.State.READY,
                EarlyDownload.decideStart(true, false, false, false, 0, GB));
        // Space check comes before network/Wi-Fi check.
        assertEquals(EarlyDownload.State.FAILED,
                EarlyDownload.decideStart(false, true, true, false, GB - 1, GB));
        assertEquals(EarlyDownload.State.FAILED,
                EarlyDownload.decideStart(false, false, false, false, 0, GB));

        // Wi-Fi-only waits on cellular or offline.
        assertEquals(EarlyDownload.State.WAITING_FOR_WIFI,
                EarlyDownload.decideStart(false, true, false, false, 2 * GB, GB));
        assertEquals(EarlyDownload.State.WAITING_FOR_WIFI,
                EarlyDownload.decideStart(false, false, false, false, 2 * GB, GB));
        assertEquals(EarlyDownload.State.DOWNLOADING,
                EarlyDownload.decideStart(false, true, true, false, 2 * GB, GB));

        // Cellular allowed downloads on cellular, fails when completely offline.
        assertEquals(EarlyDownload.State.DOWNLOADING,
                EarlyDownload.decideStart(false, true, false, true, 2 * GB, GB));
        assertEquals(EarlyDownload.State.FAILED,
                EarlyDownload.decideStart(false, false, false, true, 2 * GB, GB));
    }

    @Test
    public void interruptedDownloadResumesFromNextUnfinishedStep() {
        Set<EarlyDownload.Step> done = EnumSet.noneOf(EarlyDownload.Step.class);
        assertEquals(EarlyDownload.Step.LINUX, EarlyDownload.nextStep(done));
        assertEquals(0, EarlyDownload.progressFor(EarlyDownload.Step.LINUX, 0f));

        done.add(EarlyDownload.Step.LINUX);
        assertEquals(EarlyDownload.Step.TOOLS_AND_NODE, EarlyDownload.nextStep(done));
        assertEquals(20, EarlyDownload.progressFor(EarlyDownload.Step.TOOLS_AND_NODE, 0f));

        done.add(EarlyDownload.Step.TOOLS_AND_NODE);
        assertEquals(EarlyDownload.Step.OPENCODE, EarlyDownload.nextStep(done));
        assertEquals(55, EarlyDownload.progressFor(EarlyDownload.Step.OPENCODE, 0f));

        done.add(EarlyDownload.Step.OPENCODE);
        assertNull(EarlyDownload.nextStep(done));
        assertEquals(100, EarlyDownload.progressFor(null, 1f));
    }

    @Test
    public void rangeResumeHeadersAndResetRules() {
        assertNull(EarlyDownload.resumeHeader(0));
        assertNull(EarlyDownload.resumeHeader(-5));
        assertEquals("bytes=4096-", EarlyDownload.resumeHeader(4096));

        assertTrue(EarlyDownload.shouldResetPartial(200));
        assertTrue(EarlyDownload.shouldResetPartial(416));
        assertFalse(EarlyDownload.shouldResetPartial(206));
    }

    @Test
    public void nullContextReturnsSafeEmptyStatus() {
        EarlyDownload.Status st = EarlyDownload.status(null);
        assertEquals(EarlyDownload.State.NOT_STARTED, st.state);
        assertEquals(0, st.progress);
        assertEquals(EarlyDownload.REQUIRED_BYTES, st.requiredBytes);
        assertFalse(EarlyDownload.allowCellular(null));
    }

    @Test
    public void wifiGuardStopsWhenWifiLostWithoutCellularConsent() {
        assertFalse(EarlyDownload.shouldStopForNetwork(false, true, true));
        assertTrue(EarlyDownload.shouldStopForNetwork(false, true, false)); // fell back to cellular
        assertTrue(EarlyDownload.shouldStopForNetwork(false, false, false)); // offline
        assertFalse(EarlyDownload.shouldStopForNetwork(true, true, false)); // cellular allowed
        assertTrue(EarlyDownload.shouldStopForNetwork(true, false, false)); // offline
    }

    @Test
    public void readyRequiresBothNodeAndOpenCodeVersions() {
        assertTrue(EarlyDownload.parseReadyVersions("NODE_VER=v22.14.0\nOC_VER=2.3.1\nREADY_OK\n"));
        assertFalse(EarlyDownload.parseReadyVersions("NODE_VER=v22.14.0\nOC_VER=\nREADY_OK\n"));
        assertFalse(EarlyDownload.parseReadyVersions("NODE_VER=\nOC_VER=2.3.1\nREADY_OK\n"));
        assertFalse(EarlyDownload.parseReadyVersions("NODE_VER=v22.14.0\nOC_VER=2.3.1\n"));
        assertFalse(EarlyDownload.parseReadyVersions(""));
        assertFalse(EarlyDownload.parseReadyVersions(null));
    }
}
