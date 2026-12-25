package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MayaStorageLogicTest {

    @Test
    public void formatBytesHandlesUnknownZeroAndRounding() {
        assertEquals("", MayaStorageLogic.formatBytes(-1L));
        assertEquals("0 B", MayaStorageLogic.formatBytes(0L));
        assertEquals("512 B", MayaStorageLogic.formatBytes(512L));
        assertEquals("1 KB", MayaStorageLogic.formatBytes(1000L));
        assertEquals("1 KB", MayaStorageLogic.formatBytes(1499L));
        assertEquals("2 KB", MayaStorageLogic.formatBytes(1500L));
        assertEquals("1.0 MB", MayaStorageLogic.formatBytes(999_999L));
        assertEquals("1.4 MB", MayaStorageLogic.formatBytes(1_400_000L));
        assertEquals("12 MB", MayaStorageLogic.formatBytes(12_300_000L));
        assertEquals("1.0 GB", MayaStorageLogic.formatBytes(999_999_000L));
        assertEquals("1.4 GB", MayaStorageLogic.formatBytes(1_400_000_000L));
        assertEquals("120 GB", MayaStorageLogic.formatBytes(120_400_000_000L));
    }

    @Test
    public void sizeLabelNeverInventsSampleValues() {
        assertEquals("Checking…", MayaStorageLogic.sizeLabel(-1L, true, "Checking…", "Unknown"));
        assertEquals("Unknown", MayaStorageLogic.sizeLabel(-1L, false, "Checking…", "Unknown"));
        assertEquals("0 B", MayaStorageLogic.sizeLabel(0L, false, "Checking…", "Unknown"));
        assertEquals("42 MB", MayaStorageLogic.sizeLabel(42_000_000L, true, "Checking…", "Unknown"));
    }

    @Test
    public void barPercentHandlesZeroUnknownAndSmallValues() {
        assertEquals(0, MayaStorageLogic.barPercent(-1L, 100L));
        assertEquals(0, MayaStorageLogic.barPercent(0L, 100L));
        assertEquals(0, MayaStorageLogic.barPercent(50L, 0L));
        assertEquals(2, MayaStorageLogic.barPercent(1L, 10_000L));
        assertEquals(50, MayaStorageLogic.barPercent(500L, 1000L));
        assertEquals(100, MayaStorageLogic.barPercent(2000L, 1000L));
    }

    @Test
    public void buildBarsShowsCheckingBeforeDoneAndHidesZeroOptionalPartsAfter() {
        MayaStorageLogic.Snapshot checking = new MayaStorageLogic.Snapshot();
        checking.linuxInstalled = true;
        checking.measuring = true;
        List<MayaStorageLogic.BarRow> loading = MayaStorageLogic.buildBars(checking);
        assertTrue(loading.size() >= 3);
        for (MayaStorageLogic.BarRow row : loading) {
            assertEquals(MayaStorageLogic.UNKNOWN, row.bytes);
            assertEquals(0, row.percent);
        }

        MayaStorageLogic.Snapshot done = new MayaStorageLogic.Snapshot();
        done.linuxInstalled = true;
        done.measuring = false;
        done.totalBytes = 2_000_000_000L;
        done.models = 1_000_000_000L;
        done.projects = 200_000_000L;
        done.chats = 100_000_000L;
        done.steps = 0L;
        done.caches = 50_000_000L;
        done.tmp = 0L;
        done.browser = 0L;
        done.agents = 0L;
        List<MayaStorageLogic.BarRow> rows = MayaStorageLogic.buildBars(done);
        boolean sawCaches = false, sawRest = false, sawTmp = false, sawBrowser = false;
        for (MayaStorageLogic.BarRow r : rows) {
            if (r.key == MayaStorageLogic.PartKey.CACHES) sawCaches = true;
            if (r.key == MayaStorageLogic.PartKey.REST) {
                sawRest = true;
                assertEquals(650_000_000L, r.bytes);
            }
            if (r.key == MayaStorageLogic.PartKey.TMP) sawTmp = true;
            if (r.key == MayaStorageLogic.PartKey.BROWSER) sawBrowser = true;
        }
        assertTrue(sawCaches);
        assertTrue(sawRest);
        assertFalse(sawTmp);
        assertFalse(sawBrowser);
    }

    @Test
    public void onlySafeKeysMayBeCleaned() {
        assertTrue(MayaStorageLogic.isSafeToClean("caches"));
        assertTrue(MayaStorageLogic.isSafeToClean("tmp"));
        assertTrue(MayaStorageLogic.isSafeToClean("steps"));
        assertFalse(MayaStorageLogic.isSafeToClean("browser"));
        assertFalse(MayaStorageLogic.isSafeToClean("models"));
        assertFalse(MayaStorageLogic.isSafeToClean("projects"));
        assertFalse(MayaStorageLogic.isSafeToClean("chats"));
        assertFalse(MayaStorageLogic.isSafeToClean("attachments"));
        assertFalse(MayaStorageLogic.isSafeToClean("backups"));
        assertFalse(MayaStorageLogic.isSafeToClean("agent:opencode"));
        assertFalse(MayaStorageLogic.isSafeToClean("keys"));
        assertFalse(MayaStorageLogic.isSafeToClean(null));
    }

    @Test
    public void cleanupPlanNeverIncludesBrowserModelsProjectsChatsOrBackups() {
        MayaStorageLogic.Snapshot s = new MayaStorageLogic.Snapshot();
        s.linuxInstalled = true;
        s.measuring = false;
        s.models = 1_000_000_000L;
        s.projects = 500_000_000L;
        s.chats = 200_000_000L;
        s.browser = 300_000_000L;
        s.backups = 400_000_000L;
        s.agents = 150_000_000L;
        s.caches = 40_000_000L;
        s.tmp = 10_000_000L;
        s.steps = 25_000_000L;

        MayaStorageLogic.CleanPlan plan = MayaStorageLogic.planCleanup(s, false, false);
        assertTrue(plan.canRun());
        assertEquals(3, plan.items.size());
        assertEquals(75_000_000L, plan.totalBytes);
        assertTrue(plan.skippedBusy.isEmpty());
    }

    @Test
    public void taskHistoryIsUntickedByDefaultAndTotalFollowsTicks() {
        assertTrue(MayaStorageLogic.defaultSelected(MayaStorageLogic.CleanKey.CACHES));
        assertTrue(MayaStorageLogic.defaultSelected(MayaStorageLogic.CleanKey.TMP));
        assertFalse(MayaStorageLogic.defaultSelected(MayaStorageLogic.CleanKey.STEPS));

        MayaStorageLogic.Snapshot s = new MayaStorageLogic.Snapshot();
        s.linuxInstalled = true;
        s.measuring = false;
        s.caches = 40_000_000L;
        s.tmp = 10_000_000L;
        s.steps = 25_000_000L;

        MayaStorageLogic.CleanPlan plan = MayaStorageLogic.planCleanup(s, false, false);
        Set<MayaStorageLogic.CleanKey> selected = MayaStorageLogic.defaultSelection(plan);
        assertTrue(selected.contains(MayaStorageLogic.CleanKey.CACHES));
        assertTrue(selected.contains(MayaStorageLogic.CleanKey.TMP));
        assertFalse(selected.contains(MayaStorageLogic.CleanKey.STEPS));
        assertEquals(50_000_000L, MayaStorageLogic.selectedTotal(plan, selected));
        assertEquals(2, MayaStorageLogic.selectedItems(plan, selected).size());

        // Ticking task history updates total and selected items.
        selected.add(MayaStorageLogic.CleanKey.STEPS);
        assertEquals(75_000_000L, MayaStorageLogic.selectedTotal(plan, selected));
        assertEquals(3, MayaStorageLogic.selectedItems(plan, selected).size());

        // Unticking caches updates total immediately.
        selected.remove(MayaStorageLogic.CleanKey.CACHES);
        assertEquals(35_000_000L, MayaStorageLogic.selectedTotal(plan, selected));

        // Clearing all ticks gives zero total and empty selection.
        selected.clear();
        assertEquals(0L, MayaStorageLogic.selectedTotal(plan, selected));
        assertTrue(MayaStorageLogic.selectedItems(plan, selected).isEmpty());

        // When only task history exists, nothing is ticked at start.
        MayaStorageLogic.Snapshot stepsOnly = new MayaStorageLogic.Snapshot();
        stepsOnly.linuxInstalled = true;
        stepsOnly.measuring = false;
        stepsOnly.steps = 12_000_000L;
        MayaStorageLogic.CleanPlan stepsPlan = MayaStorageLogic.planCleanup(stepsOnly, false, false);
        assertTrue(stepsPlan.canRun());
        Set<MayaStorageLogic.CleanKey> defaultSteps = MayaStorageLogic.defaultSelection(stepsPlan);
        assertTrue(defaultSteps.isEmpty());
        assertEquals(0L, MayaStorageLogic.selectedTotal(stepsPlan, defaultSteps));
    }

    @Test
    public void cleanupPlanRespectsBusyAndRemoteBusyAndMeasuring() {
        MayaStorageLogic.Snapshot s = new MayaStorageLogic.Snapshot();
        s.linuxInstalled = true;
        s.caches = 40_000_000L;
        s.tmp = 10_000_000L;
        s.steps = 25_000_000L;

        s.measuring = true;
        assertFalse(MayaStorageLogic.planCleanup(s, false, false).canRun());

        s.measuring = false;
        MayaStorageLogic.CleanPlan busyPlan = MayaStorageLogic.planCleanup(s, true, false);
        assertEquals(1, busyPlan.items.size());
        assertEquals(MayaStorageLogic.CleanKey.STEPS, busyPlan.items.get(0).key);
        assertTrue(busyPlan.skippedBusy.contains(MayaStorageLogic.CleanKey.CACHES));
        assertTrue(busyPlan.skippedBusy.contains(MayaStorageLogic.CleanKey.TMP));

        MayaStorageLogic.CleanPlan remotePlan = MayaStorageLogic.planCleanup(s, false, true);
        assertEquals(2, remotePlan.items.size());
        assertEquals(65_000_000L, remotePlan.totalBytes);
        assertTrue(remotePlan.skippedBusy.contains(MayaStorageLogic.CleanKey.TMP));
    }

    @Test
    public void zeroFreedWithNothingSkippedOrFailedIsFreedZero() {
        MayaStorageLogic.CleanResult cleanZero = MayaStorageLogic.summarizeCleanup(
                2, 0L, Collections.emptyList(), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.FREED_ZERO, cleanZero.kind);
        assertTrue(cleanZero.failures.isEmpty());
        assertTrue(cleanZero.busySkipped.isEmpty());

        MayaStorageLogic.CleanResult zeroWithFailure = MayaStorageLogic.summarizeCleanup(
                1, 0L, Collections.singletonList("Download caches (failed)"), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.FAILED, zeroWithFailure.kind);

        MayaStorageLogic.CleanResult zeroWithSkip = MayaStorageLogic.summarizeCleanup(
                1, 0L, Collections.emptyList(), Collections.singletonList("Temporary files"));
        assertEquals(MayaStorageLogic.OutcomeKind.SKIPPED_BUSY, zeroWithSkip.kind);
    }

    @Test
    public void summarizeCleanupCoversSuccessZeroPartialSkippedFailedAndBusy() {
        MayaStorageLogic.CleanResult ok = MayaStorageLogic.summarizeCleanup(
                2, 50_000_000L, Collections.emptyList(), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.FREED, ok.kind);
        assertEquals(50_000_000L, ok.freedBytes);

        MayaStorageLogic.CleanResult zero = MayaStorageLogic.summarizeCleanup(
                1, 0L, Collections.emptyList(), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.FREED_ZERO, zero.kind);

        MayaStorageLogic.CleanResult partial = MayaStorageLogic.summarizeCleanup(
                2, 10_000_000L, Arrays.asList("Temporary files (failed)"), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.PARTIAL_FAILURE, partial.kind);

        // Success on one item + busy skip on another must report the skipped item.
        MayaStorageLogic.CleanResult partialSkipped = MayaStorageLogic.summarizeCleanup(
                2, 10_000_000L, Collections.emptyList(), Collections.singletonList("Temporary files"));
        assertEquals(MayaStorageLogic.OutcomeKind.PARTIAL_SKIPPED, partialSkipped.kind);
        assertEquals(10_000_000L, partialSkipped.freedBytes);
        assertEquals(Collections.singletonList("Temporary files"), partialSkipped.busySkipped);

        // Freed zero on one item + busy skip on another must still report the skipped item.
        MayaStorageLogic.CleanResult zeroAndSkipped = MayaStorageLogic.summarizeCleanup(
                2, 0L, Collections.emptyList(), Collections.singletonList("Temporary files"));
        assertEquals(MayaStorageLogic.OutcomeKind.PARTIAL_SKIPPED, zeroAndSkipped.kind);
        assertEquals(Collections.singletonList("Temporary files"), zeroAndSkipped.busySkipped);

        // Mixed success + failure + busy skip keeps every failed and skipped item.
        MayaStorageLogic.CleanResult mixed = MayaStorageLogic.summarizeCleanup(
                3, 15_000_000L,
                Collections.singletonList("Temporary files (failed)"),
                Collections.singletonList("Download caches"));
        assertEquals(MayaStorageLogic.OutcomeKind.PARTIAL_FAILURE, mixed.kind);
        assertEquals(15_000_000L, mixed.freedBytes);
        assertEquals(Collections.singletonList("Temporary files (failed)"), mixed.failures);
        assertEquals(Collections.singletonList("Download caches"), mixed.busySkipped);

        MayaStorageLogic.CleanResult failed = MayaStorageLogic.summarizeCleanup(
                1, 0L, Arrays.asList("Download caches (permission denied)"), Collections.emptyList());
        assertEquals(MayaStorageLogic.OutcomeKind.FAILED, failed.kind);

        MayaStorageLogic.CleanResult skipped = MayaStorageLogic.summarizeCleanup(
                1, 0L, Collections.emptyList(), Arrays.asList("Download caches"));
        assertEquals(MayaStorageLogic.OutcomeKind.SKIPPED_BUSY, skipped.kind);

        assertEquals(0L, MayaStorageLogic.freedDelta(10L, 20L));
        assertEquals(30L, MayaStorageLogic.freedDelta(50L, 20L));
    }

    @Test
    public void freshBeforeAfterDeltaIgnoresStalePlanSizeAndCountsStepLeftovers() {
        // Plan originally saw 100 MB, fresh before-delete saw 20 MB, after-delete saw 5 MB.
        assertEquals(15_000_000L, MayaStorageLogic.freedDelta(20_000_000L, 5_000_000L));
        // Concurrent growth during delete clamps freed bytes to 0.
        assertEquals(0L, MayaStorageLogic.freedDelta(20_000_000L, 35_000_000L));

        Set<String> running = new LinkedHashSet<>(Collections.singletonList("chat-running"));
        assertEquals(0, MayaStorageLogic.countLeftoverStepDirs(null, running));
        assertEquals(0, MayaStorageLogic.countLeftoverStepDirs(new String[]{"chat-running"}, running));
        assertEquals(2, MayaStorageLogic.countLeftoverStepDirs(
                new String[]{"chat-running", "chat-old-1", "chat-old-2"}, running));
        assertEquals(1, MayaStorageLogic.countLeftoverStepDirs(new String[]{"chat-old-1"}, Collections.emptySet()));
    }

    @Test
    public void fileRowsExcludeMissingTargetsAndLinuxOnlyRowsWhenUninstalled() {
        List<MayaStorageLogic.FileRow> noLinux = MayaStorageLogic.fileRows(false);
        assertEquals(Collections.singletonList(MayaStorageLogic.FileRow.BACKUPS), noLinux);

        List<MayaStorageLogic.FileRow> withLinux = MayaStorageLogic.fileRows(true);
        assertEquals(Arrays.asList(
                MayaStorageLogic.FileRow.ALL_FILES,
                MayaStorageLogic.FileRow.OFFLINE_MODELS,
                MayaStorageLogic.FileRow.BACKUPS
        ), withLinux);
    }
}
