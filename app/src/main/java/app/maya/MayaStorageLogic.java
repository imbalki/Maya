package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure Java rules for Maya's Files and storage screen (N13: {@code Storage.dc.html}).
 * No Android classes, so every rule is unit tested on the JVM.
 *
 * <p>Cleanup strictly mirrors Buddy's safe-to-remove methods in {@code Storage.java}:
 * {@code clearCaches} (npm/pip caches), {@code clearTmp} (/tmp entries older than 1 day),
 * and {@code deleteSteps} (pictures and step history of non-running chats). Chats, chat
 * attachments, keys, saved choices, browser sign-ins, offline models, backups and user files
 * are never part of "Free up space".
 */
final class MayaStorageLogic {
    static final long UNKNOWN = -1L;

    /** Keys for measured storage categories. */
    enum PartKey {
        MODELS,
        PROJECTS,
        CHATS,
        STEPS,
        CACHES,
        TMP,
        BROWSER,
        AGENTS,
        BACKUPS,
        REST
    }

    /** Keys that Buddy's own code counts as safe to remove via "Free up space". */
    enum CleanKey {
        CACHES,
        TMP,
        STEPS
    }

    /** File rows shown under "Files" that have working targets on this build. */
    enum FileRow {
        ALL_FILES,
        OFFLINE_MODELS,
        BACKUPS
    }

    /**
     * Exact keys allowed in "Free up space". Matches {@link Storage#clearCaches},
     * {@link Storage#clearTmp}, and {@link Storage#deleteSteps}.
     */
    static boolean isSafeToClean(String key) {
        return "caches".equals(key) || "tmp".equals(key) || "steps".equals(key);
    }

    /**
     * Default checkbox state when the "Free up space" dialog opens.
     * Caches and old temporary files are ticked. Task history (pictures and step history)
     * is NOT ticked by default so the person must choose it explicitly.
     */
    static boolean defaultSelected(CleanKey key) {
        return key == CleanKey.CACHES || key == CleanKey.TMP;
    }

    /** Converts a known byte count to a short plain-English label, or empty when unknown. */
    static String formatBytes(long bytes) {
        if (bytes < 0L) return "";
        if (bytes < 1000L) return bytes + " B";
        if (bytes < 1_000_000L) {
            long kb = Math.round(bytes / 1000.0);
            if (kb >= 1000L) return "1.0 MB";
            return kb + " KB";
        }
        if (bytes < 1_000_000_000L) {
            double mb = bytes / 1_000_000.0;
            if (mb < 10.0) {
                double rounded = Math.round(mb * 10.0) / 10.0;
                return String.format(Locale.ROOT, "%.1f MB", rounded);
            }
            long rounded = Math.round(mb);
            if (rounded >= 1000L) return "1.0 GB";
            return rounded + " MB";
        }
        double gb = bytes / 1_000_000_000.0;
        if (gb < 100.0) {
            double rounded = Math.round(gb * 10.0) / 10.0;
            return String.format(Locale.ROOT, "%.1f GB", rounded);
        }
        return Math.round(gb) + " GB";
    }

    /** Size label respecting measuring/unknown state. Never returns a sample value. */
    static String sizeLabel(long bytes, boolean checking, String checkingText, String unknownText) {
        if (bytes >= 0L) return formatBytes(bytes);
        if (checking) return checkingText == null ? "Checking…" : checkingText;
        return unknownText == null ? "Unknown" : unknownText;
    }

    /** One bar row shown in the storage summary card. */
    static final class BarRow {
        final PartKey key;
        final long bytes; // >= 0 when known, UNKNOWN (-1) while checking or failed
        final int percent; // 0..100 relative to max bar value

        BarRow(PartKey key, long bytes, int percent) {
            this.key = key;
            this.bytes = bytes;
            this.percent = percent;
        }
    }

    /** Snapshot of measured sizes used to build bars and cleanup plans. */
    static final class Snapshot {
        long totalBytes = UNKNOWN;
        long freeBytes = UNKNOWN;
        long models = UNKNOWN;
        long projects = UNKNOWN;
        long chats = UNKNOWN;
        long steps = UNKNOWN;
        long caches = UNKNOWN;
        long tmp = UNKNOWN;
        long browser = UNKNOWN;
        long agents = UNKNOWN;
        long backups = UNKNOWN;
        boolean linuxInstalled;
        boolean measuring = true;
        boolean totalFailed;

        long measuredKnownSum() {
            long sum = 0L;
            if (models > 0) sum += models;
            if (projects > 0) sum += projects;
            if (chats > 0) sum += chats;
            if (steps > 0) sum += steps;
            if (caches > 0) sum += caches;
            if (tmp > 0) sum += tmp;
            if (browser > 0) sum += browser;
            if (agents > 0) sum += agents;
            return sum;
        }

        long restBytes() {
            if (measuring || totalBytes < 0L) return UNKNOWN;
            return Math.max(0L, totalBytes - measuredKnownSum());
        }
    }

    /** Bar percentage (0..100) clamped safely; returns 0 when bytes or scale are unknown/zero. */
    static int barPercent(long bytes, long scaleMax) {
        if (bytes <= 0L || scaleMax <= 0L) return 0;
        long pct = Math.round((bytes * 100.0) / scaleMax);
        if (pct < 2L) return 2; // tiny non-zero items still show a visible sliver
        return (int) Math.min(100L, pct);
    }

    /**
     * Builds the ordered storage bar rows from real measured data.
     * While measuring, shows the primary categories with UNKNOWN size until measured.
     * When done, hides 0-byte secondary categories (except the core 3 if Linux is installed).
     */
    static List<BarRow> buildBars(Snapshot s) {
        List<PartKey> keys = new ArrayList<>();
        List<Long> values = new ArrayList<>();
        if (s == null) return Collections.emptyList();

        if (s.linuxInstalled) {
            addIfShown(keys, values, PartKey.MODELS, s.models, true, s.measuring);
            addIfShown(keys, values, PartKey.PROJECTS, s.projects, true, s.measuring);
        }
        addIfShown(keys, values, PartKey.CHATS, s.chats, true, s.measuring);
        addIfShown(keys, values, PartKey.STEPS, s.steps, false, s.measuring);
        if (s.linuxInstalled) {
            addIfShown(keys, values, PartKey.CACHES, s.caches, false, s.measuring);
            addIfShown(keys, values, PartKey.TMP, s.tmp, false, s.measuring);
            addIfShown(keys, values, PartKey.BROWSER, s.browser, false, s.measuring);
            addIfShown(keys, values, PartKey.AGENTS, s.agents, false, s.measuring);
        }
        long rest = s.restBytes();
        if (rest > 0L) {
            keys.add(PartKey.REST);
            values.add(rest);
        }
        if (s.backups > 0L) {
            keys.add(PartKey.BACKUPS);
            values.add(s.backups);
        }

        long max = 0L;
        for (long v : values) if (v > max) max = v;
        if (max == 0L && s.totalBytes > 0L) max = s.totalBytes;

        List<BarRow> out = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            long v = values.get(i);
            out.add(new BarRow(keys.get(i), v, barPercent(v, max)));
        }
        return out;
    }

    private static void addIfShown(List<PartKey> keys, List<Long> values, PartKey k, long bytes,
                                   boolean alwaysShow, boolean measuring) {
        if (alwaysShow || (measuring && bytes < 0L) || bytes > 0L) {
            keys.add(k);
            values.add(bytes);
        }
    }

    /** One item that "Free up space" can offer to delete. */
    static final class CleanItem {
        final CleanKey key;
        final long bytes;

        CleanItem(CleanKey key, long bytes) {
            this.key = key;
            this.bytes = bytes;
        }
    }

    /** What "Free up space" may offer right now, and what was skipped because Maya is busy. */
    static final class CleanPlan {
        final List<CleanItem> items;
        final Set<CleanKey> skippedBusy;
        final long totalBytes;

        CleanPlan(List<CleanItem> items, Set<CleanKey> skippedBusy, long totalBytes) {
            this.items = Collections.unmodifiableList(items);
            this.skippedBusy = Collections.unmodifiableSet(skippedBusy);
            this.totalBytes = totalBytes;
        }

        boolean canRun() {
            return !items.isEmpty();
        }
    }

    /**
     * Plans what "Free up space" is allowed to offer right now.
     * Only CACHES, TMP, and STEPS can ever appear here.
     * While busy, CACHES and TMP are skipped; while remoteBusy, TMP is skipped.
     */
    static CleanPlan planCleanup(Snapshot s, boolean busy, boolean remoteBusy) {
        List<CleanItem> items = new ArrayList<>();
        Set<CleanKey> skipped = new LinkedHashSet<>();
        long total = 0L;
        if (s == null || s.measuring) {
            return new CleanPlan(items, skipped, 0L);
        }
        if (s.linuxInstalled && s.caches > 0L) {
            if (busy) skipped.add(CleanKey.CACHES);
            else {
                items.add(new CleanItem(CleanKey.CACHES, s.caches));
                total += s.caches;
            }
        }
        if (s.linuxInstalled && s.tmp > 0L) {
            if (busy || remoteBusy) skipped.add(CleanKey.TMP);
            else {
                items.add(new CleanItem(CleanKey.TMP, s.tmp));
                total += s.tmp;
            }
        }
        if (s.steps > 0L) {
            items.add(new CleanItem(CleanKey.STEPS, s.steps));
            total += s.steps;
        }
        return new CleanPlan(items, skipped, total);
    }

    /** Initial ticked keys when the confirmation dialog opens (never includes STEPS). */
    static Set<CleanKey> defaultSelection(CleanPlan plan) {
        Set<CleanKey> selected = new LinkedHashSet<>();
        if (plan == null) return selected;
        for (CleanItem item : plan.items) {
            if (defaultSelected(item.key)) selected.add(item.key);
        }
        return selected;
    }

    /** Ordered list of items currently ticked by the person. */
    static List<CleanItem> selectedItems(CleanPlan plan, Set<CleanKey> selected) {
        List<CleanItem> out = new ArrayList<>();
        if (plan == null || selected == null || selected.isEmpty()) return out;
        for (CleanItem item : plan.items) {
            if (selected.contains(item.key)) out.add(item);
        }
        return out;
    }

    /** Total bytes for the currently ticked items (follows the ticks, not unticked items). */
    static long selectedTotal(CleanPlan plan, Set<CleanKey> selected) {
        long sum = 0L;
        for (CleanItem item : selectedItems(plan, selected)) {
            sum += Math.max(0L, item.bytes);
        }
        return sum;
    }

    /**
     * Computes really freed bytes using fresh measurements taken immediately before and after
     * deletion (never a stale plan size). Clamped at 0 if files grew during cleanup.
     */
    static long freedDelta(long freshBeforeBytes, long freshAfterBytes) {
        long safeBefore = Math.max(0L, freshBeforeBytes);
        long safeAfter = Math.max(0L, freshAfterBytes);
        return Math.max(0L, safeBefore - safeAfter);
    }

    /**
     * Counts step-history folders remaining after {@code Storage.deleteSteps} that do not belong
     * to any running/protected chat id. Non-zero means deletion did not remove everything.
     */
    static int countLeftoverStepDirs(String[] dirNames, Set<String> runningIds) {
        if (dirNames == null || dirNames.length == 0) return 0;
        int leftovers = 0;
        for (String id : dirNames) {
            if (id == null || id.isEmpty()) continue;
            if (runningIds != null && runningIds.contains(id)) continue;
            leftovers++;
        }
        return leftovers;
    }

    /** Outcome of running a cleanup plan. */
    enum OutcomeKind {
        FREED,
        FREED_ZERO,
        PARTIAL_SKIPPED,
        PARTIAL_FAILURE,
        FAILED,
        SKIPPED_BUSY
    }

    static final class CleanResult {
        final OutcomeKind kind;
        final long freedBytes;
        final List<String> failures;
        final List<String> busySkipped;

        CleanResult(OutcomeKind kind, long freedBytes, List<String> failures, List<String> busySkipped) {
            this.kind = kind;
            this.freedBytes = Math.max(0L, freedBytes);
            this.failures = Collections.unmodifiableList(failures);
            this.busySkipped = Collections.unmodifiableList(busySkipped);
        }
    }

    /**
     * Summarizes a cleanup run while NEVER hiding any skipped or failed item, even when another
     * item succeeded and freed space.
     */
    static CleanResult summarizeCleanup(int attemptedCount, long freedBytes,
                                        List<String> failures, List<String> busySkipped) {
        List<String> fail = failures == null ? new ArrayList<>() : new ArrayList<>(failures);
        List<String> busy = busySkipped == null ? new ArrayList<>() : new ArrayList<>(busySkipped);
        long freed = Math.max(0L, freedBytes);
        int totalAttempted = Math.max(1, attemptedCount);
        if (!fail.isEmpty()) {
            boolean allFailed = busy.isEmpty() && fail.size() >= totalAttempted && freed == 0L;
            return new CleanResult(allFailed ? OutcomeKind.FAILED : OutcomeKind.PARTIAL_FAILURE, freed, fail, busy);
        }
        if (!busy.isEmpty()) {
            boolean allSkipped = busy.size() >= totalAttempted && freed == 0L;
            return new CleanResult(allSkipped ? OutcomeKind.SKIPPED_BUSY : OutcomeKind.PARTIAL_SKIPPED, freed, fail, busy);
        }
        if (freed == 0L) {
            return new CleanResult(OutcomeKind.FREED_ZERO, 0L, fail, busy);
        }
        return new CleanResult(OutcomeKind.FREED, freed, fail, busy);
    }

    /**
     * File rows that have a working target on this build.
     * "Pictures Maya saved" and "Documents" from the design are intentionally omitted because
     * Buddy has no working pictures-only or documents-only folder/viewer screen.
     */
    static List<FileRow> fileRows(boolean linuxInstalled) {
        List<FileRow> rows = new ArrayList<>();
        if (linuxInstalled) {
            rows.add(FileRow.ALL_FILES);
            rows.add(FileRow.OFFLINE_MODELS);
        }
        rows.add(FileRow.BACKUPS);
        return rows;
    }

    static boolean isButtonEnabled(boolean measuring, boolean clearing, CleanPlan plan) {
        return !measuring && !clearing && plan != null && plan.canRun();
    }
}
