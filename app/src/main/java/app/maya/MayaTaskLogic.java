package app.maya;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Pure-Java rules for the five task screens (N5): truthful status badges, which buttons show in each state,
 * pause-ownership messaging, plain-word failure reasons without error codes, picture privacy checks,
 * and a one-flight guard so buttons cannot fire twice.
 */
final class MayaTaskLogic {
    private MayaTaskLogic() {
    }

    /** Primary Intent extra for opening any N5 screen. Buddy's old "id" extra is accepted as fallback. */
    static final String EXTRA_CHAT_ID = "chat_id";
    static final String LEGACY_EXTRA_ID = "id";
    /** One reminder/message scheduled with schedule_message, opened from Activity. */
    static final String EXTRA_LATER_ID = "later_id";

    static String resolveChatId(String primary, String fallback) {
        if (primary != null && !primary.trim().isEmpty()) return primary.trim();
        if (fallback != null && !fallback.trim().isEmpty()) return fallback.trim();
        return "";
    }

    /** Visual and verbal status badge for a task. DONE is strictly reserved for truly finished tasks. */
    enum Badge {
        WORKING, WAITING, PAUSED_OWN, PAUSED_OTHER, DONE, STOPPED, FAILED, INTERRUPTED, PLANNED, UNKNOWN, IDLE
    }

    /** Which primary pause/resume control is safe to show. */
    enum PauseAction {
        NONE, PAUSE, RESUME
    }

    /** Controls shown on the Task screen for a given snapshot. */
    static final class TaskButtons {
        final Badge badge;
        final PauseAction pauseAction;
        final boolean showStop;
        final boolean showWatch;
        final boolean showAddInstruction;
        final boolean showDetails;
        final boolean showOpenWaitingCard;
        final boolean showContinue;
        final boolean showSeeWhy;
        final boolean showSeeConversation;
        /** A planned reminder or scheduled message can be cancelled right here. */
        final boolean showCancelPlanned;

        TaskButtons(Badge badge, PauseAction pauseAction, boolean showStop, boolean showWatch,
                    boolean showAddInstruction, boolean showDetails, boolean showOpenWaitingCard,
                    boolean showContinue, boolean showSeeWhy, boolean showSeeConversation,
                    boolean showCancelPlanned) {
            this.badge = badge;
            this.pauseAction = pauseAction;
            this.showStop = showStop;
            this.showWatch = showWatch;
            this.showAddInstruction = showAddInstruction;
            this.showDetails = showDetails;
            this.showOpenWaitingCard = showOpenWaitingCard;
            this.showContinue = showContinue;
            this.showSeeWhy = showSeeWhy;
            this.showSeeConversation = showSeeConversation;
            this.showCancelPlanned = showCancelPlanned;
        }
    }

    /** Plain-word summary for TaskFailed (never contains numeric error codes or stack traces). */
    static final class PlainFailure {
        final String headline;
        final String explanation;
        final boolean interrupted;
        final boolean stoppedByUser;

        PlainFailure(String headline, String explanation, boolean interrupted, boolean stoppedByUser) {
            this.headline = headline;
            this.explanation = explanation;
            this.interrupted = interrupted;
            this.stoppedByUser = stoppedByUser;
        }
    }

    /** Prevents rapid double-taps from sending Pause, Resume, Stop, Continue or instructions twice. */
    static final class ActionGuard {
        private boolean busy;

        boolean tryAcquire() {
            if (busy) return false;
            busy = true;
            return true;
        }

        void release() {
            busy = false;
        }

        boolean isBusy() {
            return busy;
        }
    }

    /** Resolves the truthful badge. Never returns DONE for waiting, paused, stopped, failed, interrupted or unknown. */
    static Badge badgeFor(MayaChats.TaskState state, MayaChats.PauseKind pauseKind,
                          boolean hasWaitingCard, boolean servicePaused, boolean running) {
        if (hasWaitingCard || state == MayaChats.TaskState.WAITING) return Badge.WAITING;
        if (state == MayaChats.TaskState.PAUSED || (running && servicePaused)) {
            return pauseKind == MayaChats.PauseKind.OWN ? Badge.PAUSED_OWN : Badge.PAUSED_OTHER;
        }
        if (running || state == MayaChats.TaskState.RUNNING) return Badge.WORKING;
        if (state == MayaChats.TaskState.INTERRUPTED) return Badge.INTERRUPTED;
        if (state == MayaChats.TaskState.STOPPED) return Badge.STOPPED;
        if (state == MayaChats.TaskState.FAILED) return Badge.FAILED;
        if (state == MayaChats.TaskState.PLANNED) return Badge.PLANNED;
        if (state == MayaChats.TaskState.DONE) return Badge.DONE;
        if (state == MayaChats.TaskState.IDLE) return Badge.IDLE;
        return Badge.UNKNOWN;
    }

    /** True only when the task is genuinely finished. */
    static boolean isDoneBadge(Badge badge) {
        return badge == Badge.DONE;
    }

    /** True only for the states the TaskFailed screen may explain; any other live state goes to Task. */
    static boolean showsFailureScreen(Badge badge) {
        return badge == Badge.FAILED || badge == Badge.STOPPED || badge == Badge.INTERRUPTED;
    }

    /** What the Try again button does: Continue only for INTERRUPTED; failed and stopped open a message box. */
    enum TryAgainAction {
        CONTINUE, EDIT_MESSAGE
    }

    static TryAgainAction tryAgainAction(Badge badge) {
        return badge == Badge.INTERRUPTED ? TryAgainAction.CONTINUE : TryAgainAction.EDIT_MESSAGE;
    }

    /** Computes which controls may safely show on the Task screen. */
    static TaskButtons buttonsFor(MayaChats.TaskInfo info) {
        if (info == null) {
            return new TaskButtons(Badge.UNKNOWN, PauseAction.NONE, false, false, false, false,
                    false, false, false, false, false);
        }
        boolean hasCard = info.waitingCardCount > 0;
        Badge badge = badgeFor(info.state, info.pauseKind, hasCard, info.paused, info.running);
        PauseAction pauseAction;
        if (badge == Badge.WORKING) {
            pauseAction = PauseAction.PAUSE;
        } else if (badge == Badge.PAUSED_OWN) {
            pauseAction = PauseAction.RESUME;
        } else {
            // For PAUSED_OTHER (touch/call/browser/bubble) or inactive states, never offer Resume.
            pauseAction = PauseAction.NONE;
        }
        boolean active = badge == Badge.WORKING || badge == Badge.PAUSED_OWN
                || badge == Badge.PAUSED_OTHER || badge == Badge.WAITING;
        boolean showStop = info.running || badge == Badge.WORKING
                || badge == Badge.PAUSED_OWN || badge == Badge.PAUSED_OTHER || badge == Badge.WAITING;
        boolean showSeeWhy = badge == Badge.FAILED || badge == Badge.STOPPED;
        boolean showContinue = badge == Badge.INTERRUPTED;
        boolean showSeeConversation = badge == Badge.DONE;
        boolean showCancelPlanned = badge == Badge.PLANNED;
        return new TaskButtons(
                badge,
                pauseAction,
                showStop,
                active,
                active,
                true,
                hasCard,
                showContinue,
                showSeeWhy,
                showSeeConversation,
                showCancelPlanned
        );
    }

    /** Computes the safe left-hand control on the Watch screen: NONE when paused outside MayaChats. */
    static PauseAction watchActionFor(MayaChats.TaskInfo info) {
        if (info == null) return PauseAction.NONE;
        Badge badge = badgeFor(info.state, info.pauseKind, info.waitingCardCount > 0, info.paused, info.running);
        if (badge == Badge.WORKING) return PauseAction.PAUSE;
        if (badge == Badge.PAUSED_OWN) return PauseAction.RESUME;
        return PauseAction.NONE;
    }

    /** Birdie pose matching the truthful task state. */
    static String birdiePoseFor(Badge badge) {
        if (badge == null) return MayaLook.POSE_STAND;
        switch (badge) {
            case WORKING: return MayaLook.POSE_WORK;
            case WAITING: return MayaLook.POSE_ASK;
            case PAUSED_OWN:
            case PAUSED_OTHER: return MayaLook.POSE_SLEEP;
            case FAILED:
            case STOPPED:
            case INTERRUPTED: return MayaLook.POSE_OOPS;
            case DONE: return MayaLook.POSE_HAPPY;
            default: return MayaLook.POSE_STAND;
        }
    }

    /** Never keep or display step pictures for an incognito chat. */
    static boolean canShowWatchPicture(boolean incognito, String picturePath) {
        if (incognito) return false;
        return picturePath != null && !picturePath.trim().isEmpty();
    }

    /** Latest non-empty picture path from step details, or "" when hidden or unavailable. */
    static String latestStepPicture(boolean incognito, List<MayaChats.StepDetail> steps) {
        if (incognito || steps == null) return "";
        for (int i = steps.size() - 1; i >= 0; i--) {
            MayaChats.StepDetail s = steps.get(i);
            if (s != null && canShowWatchPicture(false, s.picturePath)) {
                return s.picturePath.trim();
            }
        }
        return "";
    }

    /** Latest non-empty picture path from recorded StepLog runs, or "" when hidden or unavailable. */
    static String latestRunPicture(boolean incognito, List<MayaChats.RunRecord> runs) {
        if (incognito || runs == null) return "";
        for (MayaChats.RunRecord run : runs) {
            if (run == null || run.steps == null) continue;
            for (int i = run.steps.size() - 1; i >= 0; i--) {
                MayaChats.StepRecord st = run.steps.get(i);
                if (st != null && canShowWatchPicture(false, st.picturePath)) {
                    return st.picturePath.trim();
                }
            }
        }
        return "";
    }

    /** Last user prompt in a transcript, used by Try again on TaskFailed. */
    static String lastUserMessage(List<MayaChats.Message> transcript) {
        if (transcript == null) return "";
        for (int i = transcript.size() - 1; i >= 0; i--) {
            MayaChats.Message m = transcript.get(i);
            if (m != null && m.kind == MayaChats.EntryKind.USER && !m.text.trim().isEmpty()) {
                return m.text.trim();
            }
        }
        return "";
    }

    /** True if the error message looks like a safe plain-language sentence (no raw codes or stack traces). */
    private static final Pattern CODE_PATTERN = Pattern.compile(
            "(?i)\\b(http|status|error|err|code|exit)\\s*[:=#-]?\\s*\\d{1,5}\\b|\\b[45]\\d\\d\\b|0x[0-9a-f]+|\\b\\w+Exception\\b|\\berrno\\b");

    /** Removes numeric error codes, exception names and URLs/packages so users only read plain words. */
    static String stripCodes(String raw) {
        if (raw == null) return "";
        String cleaned = PlainWords.line(raw);
        cleaned = CODE_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replaceAll("\\s*\\([^)]*\\)", "");
        cleaned = cleaned.replaceAll("\\s{2,}", " ").replaceAll("^[\\s:;,.-]+|[\\s:;,.-]+$", "").trim();
        return cleaned;
    }

    /** Plain refusal message when Pause, Resume, Stop or Add instruction is rejected. */
    static String refusalMessage(String rawError, String fallback) {
        if (rawError == null || rawError.trim().isEmpty()) return fallback;
        String rawLower = rawError.toLowerCase(Locale.ROOT);
        if (rawLower.contains("exception") || rawLower.contains("nullpointer") || rawLower.contains("traceback")
                || rawLower.contains("stacktrace")) {
            return fallback;
        }
        String cleaned = stripCodes(rawError);
        if (cleaned.isEmpty() || cleaned.length() > 140) return fallback;
        return cleaned;
    }

    /** Translates any FailureInfo into plain English headline + next step with no technical codes. */
    static PlainFailure plainFailure(MayaChats.FailureInfo info) {
        if (info == null) {
            return new PlainFailure(
                    "Something got in the way",
                    "Maya couldn't finish this task. You can try again.",
                    false, false);
        }
        String outcome = info.outcome == null ? "" : info.outcome.trim().toLowerCase(Locale.ROOT);
        if (info.interrupted || "interrupted".equals(outcome)) {
            return new PlainFailure(
                    "Maya was closed before it finished",
                    "Android stopped Maya while it was working. Tap Try again to pick up this task.",
                    true, false);
        }
        if ("stopped".equals(outcome)) {
            return new PlainFailure(
                    "You stopped this task",
                    "Tap Try again to check the request and send it again.",
                    false, true);
        }
        String joined = ((info.reason == null ? "" : info.reason) + " "
                + (info.detail == null ? "" : info.detail)).toLowerCase(Locale.ROOT);

        if (containsAny(joined, "otp", "password", "passcode", "pin code", "verification code", "one-time", "asked for a code")) {
            return new PlainFailure(
                    "An app asked for a code or password",
                    "Maya never types codes or passwords, so it stopped. Open the app yourself to enter it.",
                    false, false);
        }
        if (containsAny(joined, "payment", "pay ", "upi", "checkout", "credit card", "debit card", "bank transfer")) {
            return new PlainFailure(
                    "Payment needs you",
                    "Maya always stops before you pay. Open the app to finish paying yourself.",
                    false, false);
        }
        if (containsAny(joined, "offline", "no internet", "network", "dns", "unknownhost", "unable to resolve",
                "connection refused", "connection reset", "unreachable", "socketexception")) {
            return new PlainFailure(
                    "No internet connection",
                    "Maya could not reach the internet. Check Wi-Fi or mobile data, then try again.",
                    false, false);
        }
        if (containsAny(joined, "timeout", "timed out", "time limit", "took too long", "deadline")) {
            return new PlainFailure(
                    "It took too long",
                    "The task ran out of time before it finished. Try again or ask for a smaller step.",
                    false, false);
        }
        if (containsAny(joined, "rate limit", "too many requests", "429", "quota", "overloaded", "busy", "capacity")) {
            return new PlainFailure(
                    "Maya's AI is busy right now",
                    "Wait a minute and try again, or choose another model in Maya's brain.",
                    false, false);
        }
        if (containsAny(joined, "401", "403", "unauthorized", "forbidden", "api key", "invalid key", "not signed in", "sign in", "auth")) {
            return new PlainFailure(
                    "Maya's AI needs a sign-in",
                    "Check your AI account or key in Settings, then try again.",
                    false, false);
        }
        if (containsAny(joined, "accessibility", "see and tap", "service off", "not enabled")) {
            return new PlainFailure(
                    "Maya can't see the screen right now",
                    "Turn on Let Maya see and tap in Settings, then try again.",
                    false, false);
        }
        if (containsAny(joined, "no installed app", "app not found", "not installed", "couldn't find that app")) {
            return new PlainFailure(
                    "Couldn't find that app",
                    "Check that the app is installed on this phone, then try again.",
                    false, false);
        }
        String sanitized = stripCodes(info.reason);
        if (sanitized.isEmpty() || sanitized.length() > 140) {
            return new PlainFailure(
                    "Something got in the way",
                    "Maya couldn't finish this task. You can try again.",
                    false, false);
        }
        return new PlainFailure(
                "Something got in the way",
                sanitized + " You can try again.",
                false, false);
    }

    private static boolean containsAny(String haystack, String... needles) {
        for (String n : needles) {
            if (haystack.contains(n)) return true;
        }
        return false;
    }

    /** Draft memory keys for the three message boxes. */
    static final String DRAFT_SCREEN_TASK = "task_add";
    static final String DRAFT_SCREEN_TRANSCRIPT = "transcript_reply";
    static final String DRAFT_SCREEN_FAILED = "failed_retry";

    /**
     * Draft rules: only a chat known to be non-private may put its unsent dialog text into saved
     * instance state. Private or unknown/deleted chats stay in memory only, like Buddy's incognito chat box.
     */
    static boolean draftSavedInSavedState(boolean chatKnown, boolean isPrivate) {
        return chatKnown && !isPrivate;
    }

    /** Text to write into saved state, or null when the chat is private or unknown (never written). */
    static String draftForSavedState(boolean chatKnown, boolean isPrivate, String text) {
        if (!draftSavedInSavedState(chatKnown, isPrivate)) return null;
        return text == null ? "" : text;
    }

    /** A dialog stays open across rotation/dark mode only while its chat still exists. */
    static boolean dialogShouldReopen(boolean wasOpen, boolean chatKnown) {
        return wasOpen && chatKnown;
    }

    static String draftMemoryKey(String screen, String chatId) {
        return (screen == null ? "" : screen) + "|" + (chatId == null ? "" : chatId);
    }

    /** In-memory only store for private-chat drafts; never written to saved state or disk. */
    static final class DraftMemory {
        private final java.util.HashMap<String, String> drafts = new java.util.HashMap<>();

        String get(String key) {
            return key == null ? null : drafts.get(key);
        }

        void put(String key, String text) {
            if (key == null) return;
            if (text == null || text.isEmpty()) drafts.remove(key);
            else drafts.put(key, text);
        }

        void remove(String key) {
            if (key != null) drafts.remove(key);
        }

        boolean has(String key) {
            return key != null && drafts.containsKey(key);
        }

        int size() {
            return drafts.size();
        }

        void clear() {
            drafts.clear();
        }
    }

    static final DraftMemory PRIVATE_DRAFTS = new DraftMemory();

    /**
     * Gates Watch picture loads off the main thread. A privacy change or a newer load invalidates
     * older tokens, so a worker can recheck immediately before each history read and picture decode.
     */
    static final class WatchLoadGate {
        private final java.util.concurrent.atomic.AtomicInteger seq =
                new java.util.concurrent.atomic.AtomicInteger();
        private volatile boolean privateChat = true;

        /** Updates the latest known/private answer; turning private invalidates work already started. */
        void setPrivate(boolean isPrivate) {
            if (isPrivate && !privateChat) seq.incrementAndGet();
            privateChat = isPrivate;
        }

        boolean isPrivateNow() {
            return privateChat;
        }

        /** Starts a new load and invalidates every older token. */
        int startLoad() {
            return seq.incrementAndGet();
        }

        /** Invalidates in-flight work, such as clearing a hidden picture. */
        void invalidate() {
            seq.incrementAndGet();
        }

        /** Worker check: current token, confirmed non-private chat and not interrupted/cancelled. */
        boolean canLoad(int token) {
            return !privateChat && token == seq.get() && !Thread.currentThread().isInterrupted();
        }

        /** Result check on the main thread: current token and still confirmed non-private. */
        boolean isCurrent(int token) {
            return !privateChat && token == seq.get();
        }
    }

    /**
     * Draft lifecycle for one message box. Keeps private/unknown text in {@link #PRIVATE_DRAFTS} only
     * while a real dialog is open, restores it before a recreated dialog reopens, and never writes
     * private words to saved instance state.
     */
    static final class DialogDraft {
        private boolean open;
        private String text = "";
        private String restored = null;

        /** Restores the dialog-open flag and, for known non-private chats only, saved draft text. */
        void restore(boolean wasOpen, String savedText) {
            open = wasOpen;
            text = "";
            restored = savedText;
        }

        boolean isOpen() {
            return open;
        }

        String text() {
            return text == null ? "" : text;
        }

        /** Saved-state draft for this chat, or null when the chat must not write one there. */
        String savedText(boolean chatKnown, boolean isPrivate) {
            return MayaTaskLogic.draftForSavedState(chatKnown, isPrivate, text);
        }

        boolean shouldReopen(boolean chatKnown) {
            return MayaTaskLogic.dialogShouldReopen(open, chatKnown);
        }

        /**
         * Refreshes private memory from the latest chat privacy answer. Private or unknown drafts are
         * written only while a real dialog is open; otherwise the memory draft is read back first so
         * an empty recreated field cannot erase it. Public chats keep no private memory draft.
         */
        void sync(String key, boolean chatKnown, boolean isPrivate, boolean liveDialog) {
            if (!open) return;
            if (draftSavedInSavedState(chatKnown, isPrivate)) {
                PRIVATE_DRAFTS.remove(key);
                return;
            }
            if (liveDialog) {
                PRIVATE_DRAFTS.put(key, text);
            } else {
                String stored = PRIVATE_DRAFTS.get(key);
                if (stored != null) text = stored;
            }
        }

        /** Records a real dialog opening and returns its starting text. */
        String openDialog(String initialText, String key, boolean chatKnown, boolean isPrivate) {
            open = true;
            text = initialText == null ? "" : initialText;
            if (!draftSavedInSavedState(chatKnown, isPrivate)) PRIVATE_DRAFTS.put(key, text);
            return text;
        }

        /** Records typed text; private memory changes only while a real dialog is open. */
        void type(String newText, String key, boolean chatKnown, boolean isPrivate, boolean liveDialog) {
            text = newText == null ? "" : newText;
            if (liveDialog && !draftSavedInSavedState(chatKnown, isPrivate)) PRIVATE_DRAFTS.put(key, text);
        }

        /** Text to reopen with: private/unknown from memory, public from saved state, else defaultText. */
        String takeReopenText(String key, boolean chatKnown, boolean isPrivate, String defaultText) {
            String initial = draftSavedInSavedState(chatKnown, isPrivate)
                    ? restored : PRIVATE_DRAFTS.get(key);
            restored = null;
            if (initial == null) initial = defaultText;
            return initial == null ? "" : initial;
        }

        /** Clears dialog state on dismissal/finish; optionally removes its private draft memory. */
        void clear(String key, boolean removePrivateMemory) {
            open = false;
            text = "";
            restored = null;
            if (removePrivateMemory) PRIVATE_DRAFTS.remove(key);
        }
    }

    /** Max tries and wait between tries when MayaChats.readStepOutput returns null ("not ready, ask again"). */
    static final int STEP_OUTPUT_MAX_ATTEMPTS = 4;
    static final long STEP_OUTPUT_RETRY_DELAY_MS = 250L;

    enum StepNotesStatus {
        READY, STILL_LOADING, CANCELLED
    }

    interface StepOutputReader {
        /** Returns null when not ready yet, "" when really empty, or the field text. */
        String read(String key);
    }

    interface RetryControl {
        boolean shouldStop();

        /** Sleeps before the next attempt; returns false if interrupted/cancelled. */
        boolean pauseBeforeRetry(long delayMs);
    }

    static final class StepNotesResult {
        final StepNotesStatus status;
        final String cmd;
        final String out;

        StepNotesResult(StepNotesStatus status, String cmd, String out) {
            this.status = status;
            this.cmd = cmd == null ? "" : cmd;
            this.out = out == null ? "" : out;
        }
    }

    /**
     * Reads step command/output/diff off the main thread, retrying when {@link StepOutputReader} returns null
     * (meaning "not ready, ask again"). Each non-null field is kept so retries never re-fetch settled values.
     * Never treats null as empty output: exhausted retries return {@link StepNotesStatus#STILL_LOADING}.
     */
    static StepNotesResult readStepNotesWithRetry(boolean hasRef, String fallbackResult, StepOutputReader reader,
                                                  int maxAttempts, long delayMs, RetryControl control) {
        String fallback = fallbackResult == null ? "" : fallbackResult;
        if (!hasRef || reader == null) {
            return new StepNotesResult(StepNotesStatus.READY, "", fallback);
        }
        int tries = Math.max(1, maxAttempts);
        String cmd = null;
        String out = null;
        String diff = null;
        for (int attempt = 0; attempt < tries; attempt++) {
            if (control != null && control.shouldStop()) {
                return new StepNotesResult(StepNotesStatus.CANCELLED, "", "");
            }
            if (cmd == null) cmd = reader.read("cmd");
            if (control != null && control.shouldStop()) {
                return new StepNotesResult(StepNotesStatus.CANCELLED, "", "");
            }
            if (out == null) out = reader.read("out");
            if (control != null && control.shouldStop()) {
                return new StepNotesResult(StepNotesStatus.CANCELLED, "", "");
            }
            if (out != null && out.isEmpty() && diff == null) {
                diff = reader.read("diff");
            }
            if (cmd != null && out != null && (!out.isEmpty() || diff != null)) {
                String finalOut = out.isEmpty() ? diff : out;
                if (finalOut.isEmpty() && !fallback.isEmpty()) finalOut = fallback;
                return new StepNotesResult(StepNotesStatus.READY, cmd, finalOut);
            }
            if (attempt + 1 < tries && control != null && !control.pauseBeforeRetry(delayMs)) {
                return new StepNotesResult(StepNotesStatus.CANCELLED, "", "");
            }
        }
        return new StepNotesResult(StepNotesStatus.STILL_LOADING, "", "");
    }

    /** Formats a developer-notes block for Details when Advanced is enabled. */
    static String developerNotes(String tool, String command, String output) {
        StringBuilder sb = new StringBuilder();
        if (tool != null && !tool.trim().isEmpty()) sb.append(tool.trim());
        if (command != null && !command.trim().isEmpty()) {
            if (sb.length() > 0) sb.append("  ");
            sb.append(command.trim());
        }
        if (output != null && !output.trim().isEmpty()) {
            if (sb.length() > 0) sb.append("\n\n");
            String out = output.trim();
            if (out.length() > 2000) out = out.substring(0, 2000) + "\n…";
            sb.append(out);
        }
        return sb.toString();
    }
}
