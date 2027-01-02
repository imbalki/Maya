package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.File;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * E1: the single link between Maya's new screens and Buddy's chat engine ({@link ChatHub}).
 *
 * <p>No Android views live here, and callers never touch {@link ChatHub}, {@link Sessions} or
 * {@link Bubble} directly. This class keeps no second copy of chat state: every read builds small
 * immutable value objects straight from Buddy.
 *
 * <p>Safety: this class never approves, denies or answers any card or pending reply. Waiting cards
 * can only be counted, listed and brought forward in the bubble.
 *
 * <p>Threading: unless a method explicitly says "Any thread", call it on the Android main thread
 * (matching {@link ChatHub} and {@link Bubble}).
 */
final class MayaChats {
    private MayaChats() {
    }

    // ------------------------------------------------------------------ types

    enum EntryKind {
        USER, MAYA, STEP, ERROR, NOTE
    }

    enum TaskState {
        IDLE, RUNNING, WAITING, PAUSED, PLANNED, DONE, STOPPED, FAILED, INTERRUPTED, UNKNOWN
    }

    enum PauseKind {
        NONE, OWN, OTHER
    }

    enum ActivityKind {
        RUNNING, WAITING, DONE, PLANNED
    }

    enum CardKind {
        APPROVAL, QUESTION, PENDING_REPLY
    }

    /** Notified on the main thread when chats, tasks or messages change. */
    interface Listener {
        void onChanged();
    }

    /** Overall readiness and counts for Home and empty states. */
    static final class Status {
        final boolean serviceOn;
        final boolean agentReady;
        final boolean paused;
        final PauseKind pauseKind;
        final int runningCount;
        final int waitingCardCount;
        final String emptyReason;

        Status(boolean serviceOn, boolean agentReady, boolean paused, PauseKind pauseKind,
               int runningCount, int waitingCardCount, String emptyReason) {
            this.serviceOn = serviceOn;
            this.agentReady = agentReady;
            this.paused = paused;
            this.pauseKind = pauseKind == null ? (paused ? PauseKind.OTHER : PauseKind.NONE) : pauseKind;
            this.runningCount = runningCount;
            this.waitingCardCount = waitingCardCount;
            this.emptyReason = safe(emptyReason);
        }
    }

    /** Result of trying to send a request, chat message, instruction or resume. */
    static final class SendResult {
        final boolean accepted;
        final String chatId;
        final String error;

        SendResult(boolean accepted, String chatId, String error) {
            this.accepted = accepted;
            this.chatId = chatId;
            this.error = safe(error);
        }

        static SendResult ok(String chatId) {
            return new SendResult(true, chatId, "");
        }

        static SendResult rejected(String chatId, String error) {
            return new SendResult(false, chatId, error);
        }
    }

    /** Lightweight row summary for Home and chat lists. */
    static final class ChatSummary {
        final String id;
        final String title;
        final String backend;
        final String agentName;
        final String modelName;
        final TaskState state;
        final String lastPreview;
        final boolean running;
        final boolean waiting;
        final boolean unread;
        final boolean pinned;
        final boolean archived;
        final boolean incognito;
        final long updatedAt;
        final int messageCount;
        /** True for an incognito chat or any helper/member descending from one (private chain). */
        final boolean isPrivate;

        ChatSummary(String id, String title, String backend, String agentName, String modelName,
                    TaskState state, String lastPreview, boolean running, boolean waiting,
                    boolean unread, boolean pinned, boolean archived, boolean incognito,
                    long updatedAt, int messageCount) {
            this(id, title, backend, agentName, modelName, state, lastPreview, running, waiting,
                    unread, pinned, archived, incognito, updatedAt, messageCount, incognito);
        }

        ChatSummary(String id, String title, String backend, String agentName, String modelName,
                    TaskState state, String lastPreview, boolean running, boolean waiting,
                    boolean unread, boolean pinned, boolean archived, boolean incognito,
                    long updatedAt, int messageCount, boolean isPrivate) {
            this.id = safe(id);
            this.title = safe(title);
            this.backend = safe(backend);
            this.agentName = safe(agentName);
            this.modelName = safe(modelName);
            this.state = state == null ? TaskState.IDLE : state;
            this.lastPreview = safe(lastPreview);
            this.running = running;
            this.waiting = waiting;
            this.unread = unread;
            this.pinned = pinned;
            this.archived = archived;
            this.incognito = incognito;
            this.updatedAt = updatedAt;
            this.messageCount = messageCount;
            this.isPrivate = isPrivate;
        }
    }

    /** Snapshot for Home's running-task card and the Task screen. */
    static final class TaskInfo {
        final String chatId;
        final String title;
        final TaskState state;
        final boolean running;
        final boolean paused;
        final PauseKind pauseKind;
        final boolean interrupted;
        final String currentStep;
        final List<String> stepsDone;
        /** Failed or not-done recorded steps of the latest turn (never in stepsDone). */
        final List<String> stepsFailed;
        final int waitingCardCount;
        final String agentName;
        final String modelName;
        final long startedAt;
        final long elapsedMs;
        final long updatedAt;
        final String failedReason;
        /** True for an incognito chat or any helper/member descending from one (private chain). */
        final boolean isPrivate;

        TaskInfo(String chatId, String title, TaskState state, boolean running, boolean paused,
                 PauseKind pauseKind, boolean interrupted, String currentStep, List<String> stepsDone,
                 int waitingCardCount, String agentName, String modelName, long startedAt,
                 long elapsedMs, long updatedAt, String failedReason) {
            this(chatId, title, state, running, paused, pauseKind, interrupted, currentStep, stepsDone,
                    waitingCardCount, agentName, modelName, startedAt, elapsedMs, updatedAt, failedReason,
                    false, Collections.<String>emptyList());
        }

        TaskInfo(String chatId, String title, TaskState state, boolean running, boolean paused,
                 PauseKind pauseKind, boolean interrupted, String currentStep, List<String> stepsDone,
                 int waitingCardCount, String agentName, String modelName, long startedAt,
                 long elapsedMs, long updatedAt, String failedReason, boolean isPrivate) {
            this(chatId, title, state, running, paused, pauseKind, interrupted, currentStep, stepsDone,
                    waitingCardCount, agentName, modelName, startedAt, elapsedMs, updatedAt, failedReason,
                    isPrivate, Collections.<String>emptyList());
        }

        TaskInfo(String chatId, String title, TaskState state, boolean running, boolean paused,
                 PauseKind pauseKind, boolean interrupted, String currentStep, List<String> stepsDone,
                 int waitingCardCount, String agentName, String modelName, long startedAt,
                 long elapsedMs, long updatedAt, String failedReason, boolean isPrivate,
                 List<String> stepsFailed) {
            this.chatId = safe(chatId);
            this.title = safe(title);
            this.state = state == null ? TaskState.IDLE : state;
            this.running = running;
            this.paused = paused;
            this.pauseKind = pauseKind == null ? (paused ? PauseKind.OTHER : PauseKind.NONE) : pauseKind;
            this.interrupted = interrupted;
            this.currentStep = safe(currentStep);
            this.stepsDone = unmodifiableCopy(stepsDone);
            this.stepsFailed = unmodifiableCopy(stepsFailed);
            this.waitingCardCount = waitingCardCount;
            this.agentName = safe(agentName);
            this.modelName = safe(modelName);
            this.startedAt = startedAt;
            this.elapsedMs = elapsedMs;
            this.updatedAt = updatedAt;
            this.failedReason = safe(failedReason);
            this.isPrivate = isPrivate;
        }
    }

    /** One step's metadata for the Details screen. */
    static final class StepDetail {
        final int index;
        final String tool;
        final String title;
        final String plainText;
        final String result;
        final boolean failed;
        final boolean running;
        final long durationMs;
        final String file;
        final String picturePath;
        final String ref;
        final boolean hasDetails;

        StepDetail(int index, String tool, String title, String plainText, String result,
                   boolean failed, boolean running, long durationMs, String file,
                   String picturePath, String ref, boolean hasDetails) {
            this.index = index;
            this.tool = safe(tool);
            this.title = safe(title);
            this.plainText = safe(plainText);
            this.result = safe(result);
            this.failed = failed;
            this.running = running;
            this.durationMs = durationMs;
            this.file = safe(file);
            this.picturePath = safe(picturePath);
            this.ref = safe(ref);
            this.hasDetails = hasDetails;
        }
    }

    /** Full Details-screen snapshot for one task/chat. */
    static final class TaskDetail {
        final TaskInfo task;
        final List<StepDetail> steps;
        final FailureInfo failure;

        TaskDetail(TaskInfo task, List<StepDetail> steps, FailureInfo failure) {
            this.task = task;
            this.steps = unmodifiableCopy(steps);
            this.failure = failure;
        }
    }

    /** One entry in a chat's transcript. */
    static final class Message {
        final int index;
        final EntryKind kind;
        final String text;
        final String plainText;
        final String fromName;
        final String toName;
        final boolean failed;
        final boolean edited;
        final boolean scheduled;
        final boolean cut;
        final boolean isThought;
        final String thoughtText;
        final long thoughtMs;
        final int attachmentCount;
        final boolean hasStepDetails;
        final long durationMs;
        final String ranEnd;

        Message(int index, EntryKind kind, String text, String plainText, String fromName,
                String toName, boolean failed, boolean edited, boolean scheduled, boolean cut,
                boolean isThought, String thoughtText, long thoughtMs, int attachmentCount,
                boolean hasStepDetails, long durationMs, String ranEnd) {
            this.index = index;
            this.kind = kind == null ? EntryKind.NOTE : kind;
            this.text = safe(text);
            this.plainText = safe(plainText);
            this.fromName = safe(fromName);
            this.toName = safe(toName);
            this.failed = failed;
            this.edited = edited;
            this.scheduled = scheduled;
            this.cut = cut;
            this.isThought = isThought;
            this.thoughtText = safe(thoughtText);
            this.thoughtMs = thoughtMs;
            this.attachmentCount = attachmentCount;
            this.hasStepDetails = hasStepDetails;
            this.durationMs = durationMs;
            this.ranEnd = safe(ranEnd);
        }
    }

    /** Why a task failed, stopped or was interrupted (TaskFailed screen). */
    static final class FailureInfo {
        final String chatId;
        final String title;
        final String reason;
        final String detail;
        final String outcome;
        final boolean interrupted;
        final boolean canContinue;
        final long occurredAt;

        FailureInfo(String chatId, String title, String reason, String detail, String outcome,
                    boolean interrupted, boolean canContinue, long occurredAt) {
            this.chatId = safe(chatId);
            this.title = safe(title);
            this.reason = safe(reason);
            this.detail = safe(detail);
            this.outcome = safe(outcome);
            this.interrupted = interrupted;
            this.canContinue = canContinue;
            this.occurredAt = occurredAt;
        }
    }

    static final String PRIVATE_CARD_TITLE = "Private chat";

    /** Read-only view of a waiting approval card, question card or pending notification reply. */
    static final class WaitingCard {
        final CardKind kind;
        final String chatId;
        final String title;
        final String text;
        final String from;
        final boolean canOpenInBubble;
        final boolean isPrivate;
        /** Internal bubble lookup text so private cards can still be opened without exposing card text. */
        private final String matchText;
        /** Key of the Waiting.Item this pending reply came from ("" for bubble cards). */
        final String waitKey;
        /** Written-at time of that Waiting.Item, so a replacement with the same key is told apart. */
        final long waitAt;

        WaitingCard(CardKind kind, String chatId, String title, String text, String from,
                    boolean canOpenInBubble) {
            this(kind, chatId, title, text, from, canOpenInBubble, false, text, "", 0L);
        }

        WaitingCard(CardKind kind, String chatId, String title, String text, String from,
                    boolean canOpenInBubble, boolean isPrivate) {
            this(kind, chatId, title, text, from, canOpenInBubble, isPrivate, text, "", 0L);
        }

        private WaitingCard(CardKind kind, String chatId, String title, String text, String from,
                            boolean canOpenInBubble, boolean isPrivate, String matchText,
                            String waitKey, long waitAt) {
            this.kind = kind == null ? CardKind.APPROVAL : kind;
            this.chatId = chatId;
            this.title = safe(title);
            this.text = safe(text);
            this.from = safe(from);
            this.canOpenInBubble = canOpenInBubble;
            this.isPrivate = isPrivate;
            this.matchText = safe(matchText);
            this.waitKey = safe(waitKey);
            this.waitAt = waitAt;
        }

        /**
         * Full identity for row diffing: visible fields, the non-displayed bubble lookup text
         * (so two redacted private cards from different prompts are not equal) and the Waiting.Item
         * key/time (so a replaced pending reply is not equal to the old one). Nothing here is shown.
         */
        boolean sameIdentity(WaitingCard b) {
            if (this == b) return true;
            if (b == null) return false;
            return kind == b.kind && safe(chatId).equals(safe(b.chatId))
                    && safe(title).equals(safe(b.title))
                    && safe(text).equals(safe(b.text))
                    && safe(from).equals(safe(b.from))
                    && canOpenInBubble == b.canOpenInBubble && isPrivate == b.isPrivate
                    && matchText.equals(b.matchText)
                    && waitKey.equals(b.waitKey) && waitAt == b.waitAt;
        }
    }

    /** One row in the Activity screen. */
    static final class ActivityItem {
        final ActivityKind kind;
        final String chatId;
        final String title;
        final String subtitle;
        final TaskState state;
        final long timestamp;
        final boolean paused;
        final boolean waiting;
        final WaitingCard card;
        /** For a planned reminder or scheduled message: its id in the chat's later list, else "". */
        final String laterId;

        ActivityItem(ActivityKind kind, String chatId, String title, String subtitle,
                     TaskState state, long timestamp, boolean paused, boolean waiting,
                     WaitingCard card) {
            this(kind, chatId, title, subtitle, state, timestamp, paused, waiting, card, "");
        }

        ActivityItem(ActivityKind kind, String chatId, String title, String subtitle,
                     TaskState state, long timestamp, boolean paused, boolean waiting,
                     WaitingCard card, String laterId) {
            this.kind = kind == null ? ActivityKind.DONE : kind;
            this.chatId = chatId;
            this.title = safe(title);
            this.subtitle = safe(subtitle);
            this.state = state == null ? TaskState.IDLE : state;
            this.timestamp = timestamp;
            this.paused = paused;
            this.waiting = waiting;
            this.card = card;
            this.laterId = safe(laterId);
        }
    }

    /** Grouped and sorted snapshot for the Activity screen. */
    static final class ActivityFeed {
        final List<ActivityItem> running;
        final List<ActivityItem> waiting;
        final List<ActivityItem> done;
        final List<ActivityItem> planned;

        ActivityFeed(List<ActivityItem> running, List<ActivityItem> waiting,
                     List<ActivityItem> done, List<ActivityItem> planned) {
            this.running = unmodifiableCopy(running);
            this.waiting = unmodifiableCopy(waiting);
            this.done = unmodifiableCopy(done);
            this.planned = unmodifiableCopy(planned);
        }

        boolean isEmpty() {
            return running.isEmpty() && waiting.isEmpty() && done.isEmpty() && planned.isEmpty();
        }
    }

    /** One match for the Search screen. */
    static final class SearchHit {
        final String chatId;
        final String title;
        final String snippet;
        final boolean matchedInTitle;
        final boolean fromUser;
        final int matchCount;
        final int messageIndex;
        final boolean archived;
        final long updatedAt;
        final TaskState state;

        SearchHit(String chatId, String title, String snippet, boolean matchedInTitle,
                  boolean fromUser, int matchCount, int messageIndex, boolean archived,
                  long updatedAt, TaskState state) {
            this.chatId = safe(chatId);
            this.title = safe(title);
            this.snippet = safe(snippet);
            this.matchedInTitle = matchedInTitle;
            this.fromUser = fromUser;
            this.matchCount = matchCount;
            this.messageIndex = messageIndex;
            this.archived = archived;
            this.updatedAt = updatedAt;
            this.state = state == null ? TaskState.IDLE : state;
        }
    }

    /** One recorded phone action from StepLog (for Transcript/Details history). */
    static final class StepRecord {
        final int number;
        final long timestamp;
        final long offsetMs;
        final String label;
        final String result;
        final String picturePath;

        StepRecord(int number, long timestamp, long offsetMs, String label, String result,
                   String picturePath) {
            this.number = number;
            this.timestamp = timestamp;
            this.offsetMs = offsetMs;
            this.label = safe(label);
            this.result = safe(result);
            this.picturePath = safe(picturePath);
        }
    }

    /** One past run recorded by StepLog. */
    static final class RunRecord {
        final long startedAt;
        final long endedAt;
        final long durationMs;
        final String outcome;
        final String agentName;
        final List<StepRecord> steps;

        RunRecord(long startedAt, long endedAt, long durationMs, String outcome, String agentName,
                  List<StepRecord> steps) {
            this.startedAt = startedAt;
            this.endedAt = endedAt;
            this.durationMs = durationMs;
            this.outcome = safe(outcome);
            this.agentName = safe(agentName);
            this.steps = unmodifiableCopy(steps);
        }
    }

    // ------------------------------------------------------------------ pure-Java helpers (JVM tested)

    /** Manages listener registration and attaches to the source only while listeners exist. */
    static final class ListenerRegistry<L> {
        private final List<L> items = new ArrayList<>();
        private final Runnable onActive;
        private final Runnable onEmpty;

        ListenerRegistry(Runnable onActive, Runnable onEmpty) {
            this.onActive = onActive;
            this.onEmpty = onEmpty;
        }

        boolean add(L listener) {
            if (listener == null || items.contains(listener)) return false;
            boolean wasEmpty = items.isEmpty();
            items.add(listener);
            if (wasEmpty && onActive != null) onActive.run();
            return true;
        }

        boolean remove(L listener) {
            if (listener == null || !items.remove(listener)) return false;
            if (items.isEmpty() && onEmpty != null) onEmpty.run();
            return true;
        }

        int size() {
            return items.size();
        }

        List<L> snapshot() {
            return new ArrayList<>(items);
        }

        void clear() {
            if (items.isEmpty()) return;
            items.clear();
            if (onEmpty != null) onEmpty.run();
        }
    }

    /** Minimal message projection so state, step and failure logic can be unit-tested on the JVM. */
    static final class MsgInput {
        final EntryKind kind;
        final String text;
        final boolean cut;
        final boolean notDone;
        /** True for a failed or not-done step (m.notDone or work.failed). */
        final boolean failed;
        final boolean isThought;
        final boolean isNoteLine;
        final boolean stepRunning;
        final String ranEnd;

        MsgInput(EntryKind kind, String text, boolean cut, boolean notDone, boolean isThought,
                 boolean isNoteLine, boolean stepRunning, String ranEnd) {
            this(kind, text, cut, notDone, isThought, isNoteLine, stepRunning, ranEnd, notDone);
        }

        MsgInput(EntryKind kind, String text, boolean cut, boolean notDone, boolean isThought,
                 boolean isNoteLine, boolean stepRunning, String ranEnd, boolean failed) {
            this.kind = kind == null ? EntryKind.NOTE : kind;
            this.text = safe(text);
            this.cut = cut;
            this.notDone = notDone;
            this.failed = failed || notDone;
            this.isThought = isThought;
            this.isNoteLine = isNoteLine;
            this.stepRunning = stepRunning;
            this.ranEnd = safe(ranEnd);
        }
    }

    /** Minimal chat projection so search logic can be unit-tested on the JVM. */
    static final class SearchDoc {
        final String id;
        final String title;
        final boolean hasParent;
        final boolean archived;
        final boolean incognito;
        final long updatedAt;
        final TaskState state;
        final List<MsgInput> messages;

        SearchDoc(String id, String title, boolean archived, boolean incognito, long updatedAt,
                  TaskState state, List<MsgInput> messages) {
            this(id, title, false, archived, incognito, updatedAt, state, messages);
        }

        SearchDoc(String id, String title, boolean hasParent, boolean archived, boolean incognito,
                  long updatedAt, TaskState state, List<MsgInput> messages) {
            this.id = safe(id);
            this.title = safe(title);
            this.hasParent = hasParent;
            this.archived = archived;
            this.incognito = incognito;
            this.updatedAt = updatedAt;
            this.state = state == null ? TaskState.IDLE : state;
            this.messages = messages == null ? Collections.<MsgInput>emptyList() : messages;
        }
    }

    /** Shared visibility rule for lists and Activity: never incognito or hidden child chats. Any thread. */
    static boolean isVisibleInLists(boolean hasParent, boolean incognito, boolean archived,
                                    boolean running, boolean autoWaiting, boolean hasMessages,
                                    boolean hasPlan) {
        if (hasParent || incognito) return false;
        return running || autoWaiting || hasPlan || (!archived && hasMessages);
    }

    /**
     * Gate every session row passes before {@link #activity} may add it to running, waiting,
     * finished or planned groups: never incognito (or a private chain) and never a hidden child.
     * Any thread.
     */
    static boolean isVisibleInActivity(boolean hasParent, boolean incognito, boolean archived,
                                       boolean running, boolean autoWaiting, boolean hasMessages,
                                       boolean hasPlan) {
        return isVisibleInLists(hasParent, incognito, archived, running, autoWaiting, hasMessages, hasPlan);
    }

    /** Shared visibility rule for Search: never incognito, hidden child chats or empty chats. Any thread. */
    static boolean isSearchable(boolean hasParent, boolean incognito, boolean hasMessages) {
        return !hasParent && !incognito && hasMessages;
    }

    /** Pure-Java pause ownership check using MayaService's monotonic pause token. Any thread. */
    static PauseKind resolvePauseKind(boolean paused, long ownedToken, long currentToken) {
        if (!paused || currentToken <= 0) return PauseKind.NONE;
        return ownedToken > 0 && ownedToken == currentToken ? PauseKind.OWN : PauseKind.OTHER;
    }

    /** Pause ownership check tied to both the service instance and pause token. Any thread. */
    static PauseKind resolvePauseKind(Object ownedOwner, Object currentOwner, boolean paused,
                                      long ownedToken, long currentToken) {
        if (!paused || currentOwner == null || currentToken <= 0) return PauseKind.NONE;
        return ownedOwner != null && ownedOwner == currentOwner && ownedToken > 0 && ownedToken == currentToken
                ? PauseKind.OWN : PauseKind.OTHER;
    }

    /** True only when the active pause was started by MayaChats itself. Any thread. */
    static boolean canResumePause(boolean paused, long ownedToken, long currentToken) {
        return resolvePauseKind(paused, ownedToken, currentToken) == PauseKind.OWN;
    }

    /** True only when the active pause was started by MayaChats on this same service instance. Any thread. */
    static boolean canResumePause(Object ownedOwner, Object currentOwner, boolean paused,
                                  long ownedToken, long currentToken) {
        return resolvePauseKind(ownedOwner, currentOwner, paused, ownedToken, currentToken) == PauseKind.OWN;
    }

    /**
     * Stateful tracker tying pause ownership weakly to the service instance and monotonically to its pause token,
     * so a restarted MayaService handing out the same token number never inherits an earlier ownership.
     */
    static final class PauseOwnership {
        private WeakReference<Object> ownedOwner;
        private long ownedToken;

        void markOwned(long token) {
            markOwned(this, token);
        }

        void markOwned(Object owner, long token) {
            if (owner == null || token <= 0) {
                clear();
                return;
            }
            ownedOwner = new WeakReference<>(owner);
            ownedToken = token;
        }

        PauseKind kind(boolean paused, long currentToken) {
            return kind(this, paused, currentToken);
        }

        PauseKind kind(Object currentOwner, boolean paused, long currentToken) {
            PauseKind k = resolvePauseKind(ownedOwner == null ? null : ownedOwner.get(),
                    currentOwner, paused, ownedToken, currentToken);
            if (k != PauseKind.OWN) clear();
            return k;
        }

        boolean canResume(boolean paused, long currentToken) {
            return kind(paused, currentToken) == PauseKind.OWN;
        }

        boolean canResume(Object currentOwner, boolean paused, long currentToken) {
            return kind(currentOwner, paused, currentToken) == PauseKind.OWN;
        }

        void clear() {
            ownedOwner = null;
            ownedToken = 0;
        }
    }

    /**
     * Pure-Java check: is this chat incognito, or a helper/member descending from an incognito chat?
     * Bounded with a depth limit so a malformed parent cycle can never loop forever. Any thread.
     */
    static boolean isPrivateChain(String chatId, Map<String, Boolean> incognitoById,
                                  Map<String, String> parentById) {
        if (chatId == null || chatId.trim().isEmpty() || incognitoById == null) return false;
        String cur = chatId;
        for (int depth = 0; cur != null && !cur.isEmpty() && depth < 16; depth++) {
            if (Boolean.TRUE.equals(incognitoById.get(cur))) return true;
            cur = parentById == null ? null : parentById.get(cur);
        }
        return false;
    }

    /** Builds a WaitingCard, stripping title, text and sender/from for incognito chats while keeping bubble lookup. */
    static WaitingCard makeWaitingCard(CardKind kind, String chatId, String title, String text, String from,
                                       boolean canOpenInBubble, boolean isPrivate) {
        return makeWaitingCard(kind, chatId, title, text, from, canOpenInBubble, isPrivate, "", 0L);
    }

    /**
     * Same, carrying the Waiting.Item key and written-at time for a pending notification reply so the row
     * can tell whether that exact reply is still waiting before it opens the waiting screen.
     */
    static WaitingCard makeWaitingCard(CardKind kind, String chatId, String title, String text, String from,
                                       boolean canOpenInBubble, boolean isPrivate, String waitKey, long waitAt) {
        if (isPrivate) {
            return new WaitingCard(kind, chatId, PRIVATE_CARD_TITLE, "", "", canOpenInBubble, true, text,
                    waitKey, waitAt);
        }
        return new WaitingCard(kind, chatId, title, text, from, canOpenInBubble, false, text, waitKey, waitAt);
    }

    /** Extracts the chat id prefix from a step ref ("chat/run/w1.json"), or null if invalid. Any thread. */
    static String stepRefChatId(String stepRef) {
        if (stepRef == null || stepRef.trim().isEmpty()) return null;
        if (stepRef.contains("..") || stepRef.startsWith("/") || stepRef.contains("\\")) return null;
        int slash = stepRef.indexOf('/');
        if (slash <= 0 || slash == stepRef.length() - 1) return null;
        return stepRef.substring(0, slash);
    }

    /**
     * Chooses a step detail value: uses the live in-memory value when the step is in memory (even if disk has not
     * been written yet or holds an older copy), and falls back to the file only when details were moved to disk.
     */
    enum LiveOutputState {
        IN_MEMORY, NOT_IN_MEMORY, TIMED_OUT
    }

    private static final class LiveOutput {
        final LiveOutputState state;
        final String value;

        LiveOutput(LiveOutputState state, String value) {
            this.state = state;
            this.value = safe(value);
        }

        static LiveOutput inMemory(String value) {
            return new LiveOutput(LiveOutputState.IN_MEMORY, value);
        }

        static LiveOutput notInMemory() {
            return new LiveOutput(LiveOutputState.NOT_IN_MEMORY, "");
        }

        static LiveOutput timedOut() {
            return new LiveOutput(LiveOutputState.TIMED_OUT, "");
        }
    }

    /**
     * Resolves step output across the live-lookup states and calling thread:
     * IN_MEMORY returns the live value on any thread; TIMED_OUT returns null ("not ready, ask again");
     * NOT_IN_MEMORY returns null on the main thread ("read this from a background thread") without touching disk,
     * and reads the disk copy ("" if missing) only on a background thread.
     * Any thread.
     */
    static String resolveStepOutput(boolean onMainThread, LiveOutputState liveState, String memoryValue,
                                      boolean fileReadable, String fileValue) {
        if (liveState == LiveOutputState.TIMED_OUT) return null;
        if (liveState == LiveOutputState.IN_MEMORY) return safe(memoryValue);
        if (onMainThread) return null;
        return fileReadable ? safe(fileValue) : "";
    }

    static String resolveStepOutput(LiveOutputState liveState, String memoryValue,
                                      boolean fileReadable, String fileValue) {
        return resolveStepOutput(false, liveState, memoryValue, fileReadable, fileValue);
    }

    static String resolveStepOutput(boolean inMemory, String memoryValue, boolean fileReadable, String fileValue) {
        return resolveStepOutput(false, inMemory ? LiveOutputState.IN_MEMORY : LiveOutputState.NOT_IN_MEMORY,
                memoryValue, fileReadable, fileValue);
    }

    /** Pure-Java task state precedence (backwards-compatible overload). Any thread. */
    static TaskState resolveTaskState(boolean running, boolean hasWaitingCard, boolean servicePaused,
                                      boolean interrupted, String effectiveOutcome,
                                      boolean hasMessages, boolean hasSchedule) {
        return resolveTaskState(running, hasWaitingCard, false, servicePaused, interrupted,
                effectiveOutcome, hasMessages, hasSchedule);
    }

    /**
     * Pure-Java task state precedence. Auto-waiting chats show as WAITING, and unrecognised
     * non-empty outcomes become UNKNOWN rather than DONE. Any thread.
     */
    static TaskState resolveTaskState(boolean running, boolean hasWaitingCard, boolean autoWaiting,
                                      boolean servicePaused, boolean interrupted,
                                      String effectiveOutcome, boolean hasMessages,
                                      boolean hasSchedule) {
        if (running) {
            if (hasWaitingCard) return TaskState.WAITING;
            if (servicePaused) return TaskState.PAUSED;
            return TaskState.RUNNING;
        }
        if (hasWaitingCard || autoWaiting) return TaskState.WAITING;
        if (interrupted) return TaskState.INTERRUPTED;
        String outcome = safe(effectiveOutcome).trim();
        if ("stopped".equals(outcome)) return TaskState.STOPPED;
        if ("failed".equals(outcome)) return TaskState.FAILED;
        if (!outcome.isEmpty() && !"done".equals(outcome) && !"success".equals(outcome)) {
            return TaskState.UNKNOWN;
        }
        if (hasMessages) return TaskState.DONE;
        if (hasSchedule) return TaskState.PLANNED;
        return TaskState.IDLE;
    }

    /**
     * Resolves a chat's latest outcome from runtime state first, then from persisted markers
     * after the last user message (ranEnd on a step, or cut=true on an error). Any thread.
     */
    static String effectiveOutcome(String runtimeOutcome, List<MsgInput> messages) {
        if (runtimeOutcome != null && !runtimeOutcome.trim().isEmpty()) {
            return runtimeOutcome.trim();
        }
        if (messages == null || messages.isEmpty()) return "";
        boolean sawCutError = false;
        for (int i = messages.size() - 1; i >= 0; i--) {
            MsgInput m = messages.get(i);
            if (m == null) continue;
            if (m.kind == EntryKind.USER) break;
            if (m.kind == EntryKind.STEP && !m.ranEnd.isEmpty()) {
                return m.ranEnd;
            }
            if (m.kind == EntryKind.ERROR && m.cut) {
                sawCutError = true;
            }
        }
        return sawCutError ? "failed" : "";
    }

    /**
     * Extracts why a task failed, stopped or was interrupted, or null if it has not.
     * Any thread.
     */
    static FailureInfo classifyFailure(String chatId, String title, boolean running,
                                       String runtimeOutcome, boolean interrupted, String gaveUp,
                                       List<MsgInput> messages, long updatedAt,
                                       String fallbackInterrupted, String fallbackFailed,
                                       String fallbackStopped) {
        String cleanGaveUp = safe(gaveUp).trim();
        if (running) {
            if (cleanGaveUp.isEmpty()) return null;
            return new FailureInfo(chatId, title, firstLine(cleanGaveUp), cleanGaveUp,
                    "failed", false, false, updatedAt);
        }
        if (interrupted) {
            String detail = latestStepText(messages, fallbackInterrupted);
            String reason = detail.isEmpty() ? safe(fallbackInterrupted) : firstLine(detail);
            return new FailureInfo(chatId, title, reason, detail,
                    "interrupted", true, true, updatedAt);
        }
        String outcome = effectiveOutcome(runtimeOutcome, messages);
        if ("failed".equals(outcome)) {
            String detail = latestErrorSinceUser(messages);
            if (detail.isEmpty()) detail = cleanGaveUp;
            if (detail.isEmpty()) detail = safe(fallbackFailed);
            String reason = firstLine(detail);
            return new FailureInfo(chatId, title, reason, detail,
                    "failed", false, false, updatedAt);
        }
        if ("stopped".equals(outcome)) {
            String detail = latestErrorSinceUser(messages);
            String reason = safe(fallbackStopped);
            return new FailureInfo(chatId, title, reason, detail.isEmpty() ? reason : detail,
                    "stopped", false, false, updatedAt);
        }
        return null;
    }

    /** Best current-step line for a task. Any thread. */
    static String currentStepText(boolean running, boolean waitingCard, String status,
                                  List<MsgInput> messages) {
        if (waitingCard) return "Waiting for your answer";
        String cleanStatus = safe(status).trim();
        if (running) {
            if (!cleanStatus.isEmpty()) return PlainWords.line(cleanStatus);
            if (messages != null) {
                for (int i = messages.size() - 1; i >= 0; i--) {
                    MsgInput m = messages.get(i);
                    if (m == null) continue;
                    if (m.kind == EntryKind.USER) break;
                    if (m.kind == EntryKind.STEP && !m.isThought && !m.isNoteLine && m.stepRunning) {
                        return PlainWords.line(m.text);
                    }
                }
            }
            return "Working";
        }
        return "";
    }

    /** Finished step lines for the latest turn (oldest first), skipping thoughts, notes, running and failed steps. Any thread. */
    static List<String> stepsDoneText(List<MsgInput> messages) {
        if (messages == null || messages.isEmpty()) return Collections.emptyList();
        int start = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            MsgInput m = messages.get(i);
            if (m != null && m.kind == EntryKind.USER) {
                start = i + 1;
                break;
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = start; i < messages.size(); i++) {
            MsgInput m = messages.get(i);
            if (m == null || m.kind != EntryKind.STEP || m.isThought || m.isNoteLine || m.stepRunning
                    || m.failed) continue;
            String line = PlainWords.line(m.text).trim();
            if (!line.isEmpty()) out.add(line);
        }
        return out;
    }

    /** Failed or not-done step lines for the latest turn (oldest first), skipping thoughts, notes and running steps. Any thread. */
    static List<String> stepsFailedText(List<MsgInput> messages) {
        if (messages == null || messages.isEmpty()) return Collections.emptyList();
        int start = 0;
        for (int i = messages.size() - 1; i >= 0; i--) {
            MsgInput m = messages.get(i);
            if (m != null && m.kind == EntryKind.USER) {
                start = i + 1;
                break;
            }
        }
        List<String> out = new ArrayList<>();
        for (int i = start; i < messages.size(); i++) {
            MsgInput m = messages.get(i);
            if (m == null || m.kind != EntryKind.STEP || m.isThought || m.isNoteLine || m.stepRunning
                    || !m.failed) continue;
            String line = PlainWords.line(m.text).trim();
            if (!line.isEmpty()) out.add(line);
        }
        return out;
    }

    /** Sorts Activity buckets consistently. Any thread. */
    static ActivityFeed buildActivityFeed(List<ActivityItem> running, List<ActivityItem> waiting,
                                          List<ActivityItem> done, List<ActivityItem> planned) {
        List<ActivityItem> r = running == null ? new ArrayList<ActivityItem>() : new ArrayList<>(running);
        List<ActivityItem> w = waiting == null ? new ArrayList<ActivityItem>() : new ArrayList<>(waiting);
        List<ActivityItem> d = done == null ? new ArrayList<ActivityItem>() : new ArrayList<>(done);
        List<ActivityItem> p = planned == null ? new ArrayList<ActivityItem>() : new ArrayList<>(planned);

        Collections.sort(r, new Comparator<ActivityItem>() {
            @Override
            public int compare(ActivityItem a, ActivityItem b) {
                int c = Boolean.compare(b.waiting, a.waiting);
                if (c != 0) return c;
                c = Long.compare(b.timestamp, a.timestamp);
                if (c != 0) return c;
                return safe(a.chatId).compareTo(safe(b.chatId));
            }
        });
        Collections.sort(d, new Comparator<ActivityItem>() {
            @Override
            public int compare(ActivityItem a, ActivityItem b) {
                int c = Long.compare(b.timestamp, a.timestamp);
                if (c != 0) return c;
                return safe(a.chatId).compareTo(safe(b.chatId));
            }
        });
        Collections.sort(p, new Comparator<ActivityItem>() {
            @Override
            public int compare(ActivityItem a, ActivityItem b) {
                int c = Boolean.compare(a.paused, b.paused);
                if (c != 0) return c;
                boolean az = a.timestamp <= 0;
                boolean bz = b.timestamp <= 0;
                if (az != bz) return az ? 1 : -1;
                c = Long.compare(a.timestamp, b.timestamp);
                if (c != 0) return c;
                return a.title.compareToIgnoreCase(b.title);
            }
        });
        return new ActivityFeed(r, w, d, p);
    }

    /** Pure-Java search matching Buddy's SearchActivity rules (no incognito, no empty, newest first). Any thread. */
    static List<SearchHit> searchDocs(List<SearchDoc> docs, String query, Locale locale) {
        if (docs == null || query == null) return Collections.emptyList();
        String trimmed = query.trim();
        if (trimmed.isEmpty()) return Collections.emptyList();
        Locale loc = locale == null ? Locale.getDefault() : locale;
        String needle = trimmed.toLowerCase(loc);
        List<SearchHit> hits = new ArrayList<>();
        for (SearchDoc doc : docs) {
            if (doc == null || !isSearchable(doc.hasParent, doc.incognito, !doc.messages.isEmpty())) continue;
            boolean inTitle = doc.title.toLowerCase(loc).contains(needle);
            int count = 0;
            int at = -1;
            String snippet = "";
            boolean fromUser = false;
            for (int i = doc.messages.size() - 1; i >= 0; i--) {
                MsgInput m = doc.messages.get(i);
                if (m == null || (m.kind != EntryKind.USER && m.kind != EntryKind.MAYA)) continue;
                if (!m.text.toLowerCase(loc).contains(needle)) continue;
                if (count++ == 0) {
                    at = i;
                    snippet = around(m.text.replace('\n', ' '), needle, loc);
                    fromUser = m.kind == EntryKind.USER;
                }
            }
            if (inTitle || count > 0) {
                hits.add(new SearchHit(doc.id, doc.title, snippet, inTitle, fromUser, count, at,
                        doc.archived, doc.updatedAt, doc.state));
            }
        }
        Collections.sort(hits, new Comparator<SearchHit>() {
            @Override
            public int compare(SearchHit a, SearchHit b) {
                int c = Long.compare(b.updatedAt, a.updatedAt);
                if (c != 0) return c;
                return a.chatId.compareTo(b.chatId);
            }
        });
        return hits;
    }

    /** Extracts a readable window around the first match of needle. Any thread. */
    static String around(String text, String needle, Locale locale) {
        String s = safe(text);
        if (s.isEmpty()) return "";
        Locale loc = locale == null ? Locale.getDefault() : locale;
        String n = safe(needle);
        int at = n.isEmpty() ? -1 : s.toLowerCase(loc).indexOf(n);
        if (at < 0) return s.length() > 240 ? s.substring(0, 240) + "…" : s;
        int from = Math.max(0, at - 60);
        int to = Math.min(s.length(), at + n.length() + 180);
        if (from > 0) {
            int sp = s.indexOf(' ', from);
            if (sp > 0 && sp < at) from = sp + 1;
        }
        return (from > 0 ? "…" : "") + s.substring(from, to) + (to < s.length() ? "…" : "");
    }

    // ------------------------------------------------------------------ listener bridge (main thread)

    private static final PauseOwnership PAUSE_OWNER = new PauseOwnership();
    private static Context bridgeApp;
    private static final Runnable WAITING_BRIDGE = new Runnable() {
        @Override
        public void run() {
            notifyListeners();
        }
    };
    private static final ChatHub.Listener HUB_BRIDGE = new ChatHub.Listener() {
        @Override
        public void onChatsChanged() {
            notifyListeners();
        }

        @Override
        public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
            notifyListeners();
        }
    };
    private static final ListenerRegistry<Listener> LISTENERS = new ListenerRegistry<>(
            new Runnable() {
                @Override
                public void run() {
                    ChatHub h = hub(bridgeApp);
                    if (h != null) h.addListener(HUB_BRIDGE);
                    Waiting.addListener(WAITING_BRIDGE);
                }
            },
            new Runnable() {
                @Override
                public void run() {
                    ChatHub h = hub(bridgeApp);
                    if (h != null) h.removeListener(HUB_BRIDGE);
                    Waiting.removeListener(WAITING_BRIDGE);
                    bridgeApp = null;
                }
            }
    );

    /**
     * Subscribes to chat, task and message changes. Call on the main thread.
     * Always pair with {@link #removeListener(Context, Listener)} in onPause/onDestroy to avoid leaking a screen.
     */
    static void addListener(Context context, Listener listener) {
        if (context == null || listener == null) return;
        Context app = context.getApplicationContext();
        if (app == null) return;
        bridgeApp = app;
        LISTENERS.add(listener);
    }

    /**
     * Unsubscribes a listener and detaches from {@link ChatHub} when none remain.
     * Safe to call with a null context. Main thread.
     */
    static void removeListener(Context context, Listener listener) {
        if (listener == null) return;
        if (bridgeApp == null && context != null) bridgeApp = context.getApplicationContext();
        LISTENERS.remove(listener);
    }

    private static void notifyListeners() {
        for (Listener l : LISTENERS.snapshot()) {
            l.onChanged();
        }
    }

    // ------------------------------------------------------------------ Home & status (main thread)

    /** Returns service/agent readiness, pause flag/kind, running count and waiting card count. Main thread. */
    static Status status(Context context) {
        if (context == null) return new Status(false, false, false, PauseKind.NONE, 0, 0, "No context available.");
        Context app = context.getApplicationContext();
        if (app == null) return new Status(false, false, false, PauseKind.NONE, 0, 0, "No context available.");
        MayaService svc = MayaService.get();
        boolean serviceOn = svc != null;
        boolean paused = serviceOn && svc.paused();
        PauseKind pk = pauseKind(app);
        boolean agentReady = readyAgent(app) != null;
        ChatHub h = hub(app);
        int running = 0;
        if (h != null) {
            for (Sessions.Session s : h.sessions.all) {
                if (s.running && s.parent.isEmpty() && !s.incognito) running++;
            }
        }
        int waiting = waitingCardCount(app);
        String reason = "";
        if (!serviceOn) {
            reason = safeString(app, SetupState.accessibilityEnabled(app)
                    ? R.string.hub_accessibility_dead : R.string.hub_accessibility_off);
        } else if (!agentReady) {
            reason = safeString(app, R.string.main_new_chat_not_signed_in);
        }
        return new Status(serviceOn, agentReady, paused, pk, running, waiting, reason);
    }

    /** Returns the latest visible running user chat as a {@link TaskInfo}, or null if none is running. Main thread. */
    static TaskInfo runningTaskInfo(Context context) {
        ChatHub h = hub(context);
        if (h == null) return null;
        Sessions.Session latest = null;
        for (Sessions.Session s : h.sessions.all) {
            if (!s.running || !s.parent.isEmpty() || s.incognito) continue;
            if (latest == null || s.lastEventAt > latest.lastEventAt) latest = s;
        }
        return latest == null ? null : toTaskInfo(context.getApplicationContext(), h, latest);
    }

    /** S0-compatible shortcut: title of the running task, or null when nothing is running. Main thread. */
    static String runningTask(Context context) {
        TaskInfo info = runningTaskInfo(context);
        return info == null ? null : info.title;
    }

    /**
     * Total waiting items requiring the user's attention: open bubble cards plus pending notification replies.
     * Read-only. Main thread.
     */
    static int waitingCardCount(Context context) {
        if (context == null) return 0;
        Context app = context.getApplicationContext();
        if (app == null) return 0;
        int count = 0;
        MayaService svc = MayaService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble != null) count += bubble.cardCount();
        count += Waiting.all(app).size();
        return count;
    }

    /**
     * Lists waiting approval/question cards (shown first, then queued) and pending notification replies.
     * Incognito chats and their helpers/members keep a row so the user can open them, with a plain private
     * title and no card text, name or draft. Read-only. Main thread.
     */
    static List<WaitingCard> waitingCards(Context context) {
        if (context == null) return Collections.emptyList();
        Context app = context.getApplicationContext();
        if (app == null) return Collections.emptyList();
        ChatHub h = hub(app);
        List<WaitingCard> out = new ArrayList<>();
        MayaService svc = MayaService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble != null) {
            for (String[] raw : bubble.openCards()) {
                if (raw == null || raw.length < 3) continue;
                String chatId = raw[0];
                boolean priv = isPrivateChat(h, chatId);
                Sessions.Session s = h == null || chatId == null ? null : h.sessions.find(chatId);
                String from = raw.length > 3 ? raw[3] : null;
                String title = s != null ? safe(s.label())
                        : from != null ? from : safeString(app, R.string.main_card_other_session);
                CardKind kind = "ask".equals(raw[2]) ? CardKind.QUESTION : CardKind.APPROVAL;
                out.add(makeWaitingCard(kind, chatId, title, safe(raw[1]), safe(from), true, priv));
            }
        }
        for (Waiting.Item it : Waiting.all(app)) {
            if (it == null) continue;
            boolean priv = isPrivateChat(h, it.chat);
            String title = safe(it.who).isEmpty() ? safeString(app, R.string.waiting_title) : it.who;
            out.add(makeWaitingCard(CardKind.PENDING_REPLY, it.chat, title, safe(it.draft), safe(it.app), false, priv,
                    safe(it.key), it.at));
        }
        return Collections.unmodifiableList(out);
    }

    private static boolean isPrivateChat(ChatHub h, String chatId) {
        if (h == null || chatId == null || chatId.trim().isEmpty()) return false;
        Sessions.Session cur = h.sessions.find(chatId);
        for (int depth = 0; cur != null && depth < 16; depth++) {
            if (cur.incognito) return true;
            if (cur.parent == null || cur.parent.isEmpty()) return false;
            cur = h.sessions.find(cur.parent);
        }
        return false;
    }

    /**
     * Opens a waiting card in the bubble so the user can see and decide it there.
     * Never approves, denies or sends anything. Returns false if the card is gone, is a pending reply
     * (which has its own screen), or the service/bubble is off. Main thread.
     */
    static boolean openWaitingCard(Context context, WaitingCard card) {
        if (context == null || card == null || card.kind == CardKind.PENDING_REPLY) return false;
        MayaService svc = MayaService.get();
        Bubble bubble = svc == null ? null : svc.bubble();
        if (bubble == null) return false;
        String targetText = card.matchText;
        boolean found = false;
        for (String[] open : bubble.openCards()) {
            if (open != null && open.length >= 2
                    && Objects.equals(open[0], card.chatId)
                    && Objects.equals(open[1], targetText)) {
                found = true;
                break;
            }
        }
        if (!found) return false;
        bubble.bringForward(card.chatId, targetText);
        bubble.expand();
        return true;
    }

    /**
     * Opens Buddy's own WaitingActivity screen for pending notification replies (see {@link Waiting}).
     * That screen lets the person edit, skip or send each reply themselves; this call only opens it and
     * never sends, approves or changes anything. The card's reply is looked up in Waiting right before
     * launching; if it was sent, skipped or replaced since the row was built, nothing opens and this
     * returns false so the caller can show the plain unavailable message and refresh its rows.
     * Returns false for any other card kind or if the screen cannot be opened. Main thread.
     */
    static boolean openWaitingReply(Context context, WaitingCard card) {
        if (context == null || card == null || card.kind != CardKind.PENDING_REPLY) return false;
        Context app = context.getApplicationContext();
        if (app == null) return false;
        String key = safe(card.waitKey);
        Waiting.Item live = key.isEmpty() ? null : Waiting.find(app, key);
        return openWaitingReplyIfLive(context, card, live);
    }

    /**
     * Launches the waiting screen only when {@code live} is the exact reply the card was built from
     * (same key, written-at time and draft). Never sends or mutates anything.
     */
    static boolean openWaitingReplyIfLive(Context context, WaitingCard card, Waiting.Item live) {
        if (context == null || card == null || card.kind != CardKind.PENDING_REPLY) return false;
        if (!waitingReplyStillLive(card, live)) return false;
        try {
            Intent intent = new Intent(context, WaitingActivity.class);
            if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Pure decision for a pending-reply row: the looked-up Waiting.Item must be the same conversation
     * key, written at the same time and carrying the same draft as the card. A removed item (null) or
     * a replacement from a newer run fails.
     */
    static boolean waitingReplyStillLive(WaitingCard card, Waiting.Item live) {
        if (card == null || live == null || card.kind != CardKind.PENDING_REPLY) return false;
        String key = safe(card.waitKey);
        if (key.isEmpty() || !key.equals(safe(live.key))) return false;
        if (live.at != card.waitAt) return false;
        return safe(live.draft).equals(safe(card.matchText));
    }

    // ------------------------------------------------------------------ Chats & sending (main thread)

    /** Lists user-facing chats (running first, then pinned, then recent). Main thread. */
    static List<ChatSummary> chats(Context context) {
        ChatHub h = hub(context);
        if (h == null) return Collections.emptyList();
        Context app = context.getApplicationContext();
        Bubble bubble = bubble();
        boolean paused = isPaused(app);
        List<Sessions.Session> working = new ArrayList<>();
        List<Sessions.Session> pinned = new ArrayList<>();
        List<Sessions.Session> recent = new ArrayList<>();
        for (Sessions.Session s : h.sessions.all) {
            boolean autoWaiting = !s.running && s.autoWaitAt > 0;
            if (!isVisibleInLists(!s.parent.isEmpty(), s.incognito, s.archived, s.running,
                    autoWaiting, !s.messages.isEmpty(), false)) continue;
            if (s.running) working.add(s);
            else if (autoWaiting) working.add(s);
            else if (s.pinned) pinned.add(s);
            else recent.add(s);
        }
        Collections.sort(pinned, new Comparator<Sessions.Session>() {
            @Override
            public int compare(Sessions.Session a, Sessions.Session b) {
                return Long.compare(b.updated, a.updated);
            }
        });
        Collections.sort(recent, new Comparator<Sessions.Session>() {
            @Override
            public int compare(Sessions.Session a, Sessions.Session b) {
                return Long.compare(b.updated, a.updated);
            }
        });
        if (bubble != null) {
            Collections.sort(working, new Comparator<Sessions.Session>() {
                @Override
                public int compare(Sessions.Session a, Sessions.Session b) {
                    return Boolean.compare(bubble.waitingIn(b), bubble.waitingIn(a));
                }
            });
        }
        List<ChatSummary> out = new ArrayList<>(working.size() + pinned.size() + recent.size());
        for (Sessions.Session s : working) out.add(toSummary(h, s, bubble, paused));
        for (Sessions.Session s : pinned) out.add(toSummary(h, s, bubble, paused));
        for (Sessions.Session s : recent) out.add(toSummary(h, s, bubble, paused));
        return Collections.unmodifiableList(out);
    }

    /** Returns the id of Buddy's currently selected chat, or null. Main thread. */
    static String currentChatId(Context context) {
        ChatHub h = hub(context);
        if (h == null || h.sessions.current == null) return null;
        return h.sessions.current.id;
    }

    /** Returns a summary for one chat, or null if not found. Main thread. */
    static ChatSummary chat(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null) return null;
        return toSummary(h, s, bubble(), isPaused(context));
    }

    /**
     * S0-compatible shortcut: latest assistant reply (or latest user/error line) in the chat,
     * or null when no chat or readable message is available. Main thread.
     */
    static String read(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || s.messages.isEmpty()) return null;
        List<Sessions.Msg> msgs = new ArrayList<>(s.messages);
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            if (m.kind == Bubble.Kind.MAYA && !safe(m.text).trim().isEmpty()) {
                return m.text.trim();
            }
        }
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            if ((m.kind == Bubble.Kind.USER || m.kind == Bubble.Kind.ERROR)
                    && !safe(m.text).trim().isEmpty()) {
                return m.text.trim();
            }
        }
        return null;
    }

    /**
     * Sends a fresh request from Home. Checks that the service and an agent are ready before creating
     * a chat, reuses an untouched empty current chat when suitable, and returns whether ChatHub
     * really accepted the request. Main thread.
     */
    static SendResult sendRequest(Context context, String text) {
        if (context == null) return SendResult.rejected(null, "No context available.");
        Context app = context.getApplicationContext();
        if (app == null) return SendResult.rejected(null, "No context available.");
        String trimmed = safe(text).trim();
        if (trimmed.isEmpty()) return SendResult.rejected(null, "Message is empty.");
        ChatHub h = hub(app);
        if (h == null) return SendResult.rejected(null, "Chats are unavailable.");
        if (MayaService.get() == null) {
            return SendResult.rejected(null, safeString(app, SetupState.accessibilityEnabled(app)
                    ? R.string.hub_accessibility_dead : R.string.hub_accessibility_off));
        }
        Sessions.Session target = reusableEmptyChat(app, h);
        if (target == null) {
            String agent = readyAgent(app);
            if (agent == null) {
                return SendResult.rejected(null, safeString(app, R.string.main_new_chat_not_signed_in));
            }
            if (AgentUpdates.updating(agent)) {
                return SendResult.rejected(null, app.getString(R.string.agent_being_updated, Account.nameOf(agent)));
            }
            target = h.create(agent, true, Prefs.devMode(app));
        }
        h.select(target);
        String err = h.sendFromUser(target, trimmed, null, null, null);
        return err == null ? SendResult.ok(target.id) : SendResult.rejected(target.id, err);
    }

    /**
     * Sends a message into an existing chat via Buddy's user route ({@link ChatHub#sendFromUser}),
     * which handles normal, team, and team-member chats without sending twice. Main thread.
     */
    static SendResult sendMessage(Context context, String chatId, String text) {
        if (context == null) return SendResult.rejected(chatId, "No context available.");
        Context app = context.getApplicationContext();
        if (app == null) return SendResult.rejected(chatId, "No context available.");
        String trimmed = safe(text).trim();
        if (trimmed.isEmpty()) return SendResult.rejected(chatId, "Message is empty.");
        ChatHub h = hub(app);
        Sessions.Session s = find(h, chatId);
        if (s == null) return SendResult.rejected(chatId, "Chat not found.");
        String err = h.sendFromUser(s, trimmed, null, null, null);
        return err == null ? SendResult.ok(s.id) : SendResult.rejected(s.id, err);
    }

    /** S0-compatible shortcut returning true only when the message was really accepted. Main thread. */
    static boolean send(Context context, String chatId, String text) {
        return sendMessage(context, chatId, text).accepted;
    }

    /** Opens an empty Buddy chat for a user-picked attachment or team setup. No message is sent. */
    static Intent homeDraft(Context context) {
        return homeDraft(context, null);
    }

    /**
     * Opens a Buddy chat for a user-picked attachment or team setup without sending a message.
     * Reuses {@code targetChatId} when it is an active, non-private, non-archived chat; otherwise
     * reuses an untouched empty current chat or creates a new one using the same readiness checks
     * as {@link #sendRequest}.
     */
    static Intent homeDraft(Context context, String targetChatId) {
        if (context == null) return null;
        Context app = context.getApplicationContext();
        if (app == null) return null;
        ChatHub h = hub(app);
        if (h == null) return null;
        Sessions.Session existing = find(h, targetChatId);
        if (existing != null && !existing.archived && !isPrivateChat(h, existing.id)) {
            h.select(existing);
            return new Intent(context, ChatActivity.class).putExtra("id", existing.id);
        }
        Sessions.Session empty = reusableEmptyChat(app, h);
        if (empty != null) {
            h.select(empty);
            return new Intent(context, ChatActivity.class).putExtra("id", empty.id);
        }
        String agent = readyAgent(app);
        if (agent == null || AgentUpdates.updating(agent)) return null;
        Sessions.Session s = h.create(agent, true, Prefs.devMode(app));
        h.select(s);
        return new Intent(context, ChatActivity.class).putExtra("id", s.id);
    }

    /** Whether Home's target is on-phone, so an internet outage need not block composing and sending. */
    static boolean homeCanSendOffline(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s != null) return OnPhone.chat(s);
        if (h == null) return false;
        Sessions.Session empty = reusableEmptyChat(context, h);
        if (empty != null) return OnPhone.chat(empty);
        String agent = readyAgent(context);
        if (agent == null) return false;
        Providers.P provider = Providers.of(Models.agentDefault(agent));
        return provider != null && OnPhone.ID.equals(provider.id);
    }

    /** The engine already tried its eligible free choices. Never infer this from a generic network error. */
    static boolean homeFreeBusy(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || s.running || s.incognito || h.busy(s)) return false;
        FreeModels.FailureDecision d = FreeModels.lastDecision(chatId);
        return d != null && d.kind == FreeModels.FailureKind.BUSY
                && d.action == FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT;
    }

    /** Marks whether a chat screen is currently visible so unread markers stay accurate. Main thread. */
    static void setViewing(Context context, String chatId, boolean viewing) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s != null) h.setViewing(s, viewing);
    }

    /** Moves words typed on Home into the chat they belong to, without opening that chat. Main thread. */
    static boolean keepDraftForChat(Context context, String chatId, String text) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || text == null || text.isEmpty()) return false;
        ChatActivity.keepUnsent(s, text);
        return true;
    }

    // ------------------------------------------------------------------ Task controls (main thread)

    /** Returns a Task-screen snapshot for one chat, or null if not found. Main thread. */
    static TaskInfo task(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null) return null;
        return toTaskInfo(context.getApplicationContext(), h, s);
    }

    /**
     * The Task screen for one planned reminder/message opened from Activity: always shows Planned with its day and
     * time, even when the chat also has older messages that would otherwise make the chat look Done.
     */
    static TaskInfo plannedLater(TaskInfo base, Schedules.Later later) {
        if (base == null || later == null) return base;
        return new TaskInfo(base.chatId, later.text, TaskState.PLANNED, false, false, PauseKind.NONE, false,
                "", Collections.<String>emptyList(), 0, base.agentName, base.modelName, base.startedAt, 0L,
                base.updatedAt, "", base.isPrivate, Collections.<String>emptyList());
    }

    /** Returns full Details-screen information for one chat, or null if not found. Main thread. */
    static TaskDetail taskDetail(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null) return null;
        Context app = context.getApplicationContext();
        return new TaskDetail(toTaskInfo(app, h, s), stepDetails(app, chatId), failure(app, chatId));
    }

    /**
     * Adds an instruction while a task is running (passed on the agent's next step), or sends it as
     * the next message if idle. Uses {@link ChatHub#sendFromUser} so team and member chats follow
     * Buddy's own user route without sending twice. Main thread.
     */
    static SendResult addInstruction(Context context, String chatId, String text) {
        if (context == null) return SendResult.rejected(chatId, "No context available.");
        Context app = context.getApplicationContext();
        if (app == null) return SendResult.rejected(chatId, "No context available.");
        String trimmed = safe(text).trim();
        if (trimmed.isEmpty()) return SendResult.rejected(chatId, "Instruction is empty.");
        ChatHub h = hub(app);
        Sessions.Session s = find(h, chatId);
        if (s == null) return SendResult.rejected(chatId, "Chat not found.");
        String err = h.sendFromUser(s, trimmed, null, null, null);
        return err == null ? SendResult.ok(s.id) : SendResult.rejected(s.id, err);
    }

    /**
     * Reports whether Maya is not paused ({@link PauseKind#NONE}), paused by MayaChats
     * ({@link PauseKind#OWN}), or paused by Buddy/user takeover/safety ({@link PauseKind#OTHER}).
     * Main thread.
     */
    static PauseKind pauseKind(Context context) {
        if (context == null) return PauseKind.NONE;
        MayaService svc = MayaService.get();
        if (svc == null) {
            PAUSE_OWNER.clear();
            return PauseKind.NONE;
        }
        return PAUSE_OWNER.kind(svc, svc.paused(), svc.pauseToken());
    }

    /**
     * Pauses Maya's phone actions globally while a task is running and records ownership (weakly tied to the
     * MayaService instance and its pause token) so {@link #resume(Context)} can only undo a pause this class started.
     * Returns false if the service is off, no task is running, or Maya is already paused for another reason.
     * Main thread.
     */
    static boolean pause(Context context) {
        if (context == null) return false;
        MayaService svc = MayaService.get();
        if (svc == null) {
            PAUSE_OWNER.clear();
            return false;
        }
        if (svc.paused()) {
            return PAUSE_OWNER.kind(svc, true, svc.pauseToken()) == PauseKind.OWN;
        }
        ChatHub h = hub(context);
        if ((h == null || h.runningCount() == 0) && !svc.controlActive()) return false;
        svc.pause();
        if (!svc.paused()) {
            PAUSE_OWNER.clear();
            return false;
        }
        PAUSE_OWNER.markOwned(svc, svc.pauseToken());
        return true;
    }

    /**
     * Resumes Maya's phone actions ONLY from a person's own tap (like Buddy's Continue), and ONLY if the active
     * pause was started by {@link #pause(Context)} on this same service instance. Touches during our own pause do not
     * clear ownership so the person's Resume tap still works. Main thread.
     */
    static boolean resume(Context context) {
        if (context == null) return false;
        MayaService svc = MayaService.get();
        if (svc == null) {
            PAUSE_OWNER.clear();
            return false;
        }
        if (!PAUSE_OWNER.canResume(svc, svc.paused(), svc.pauseToken())) return false;
        svc.resume();
        boolean resumed = !svc.paused();
        if (resumed) PAUSE_OWNER.clear();
        return resumed;
    }

    /** Returns true when Maya's phone actions are currently paused for any reason. Main thread. */
    static boolean isPaused(Context context) {
        if (context == null) return false;
        MayaService svc = MayaService.get();
        return svc != null && svc.paused();
    }

    /**
     * Stops a running task (and its team members/helpers if it is a top-level chat).
     * Returns true when stop was accepted for the chat or any running child. Main thread.
     */
    static boolean stop(Context context, String chatId) {
        CodexLive.stopSpeech();
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null) return false;
        boolean selfRunning = s.running;
        List<Sessions.Session> kids = runningChildren(h, s);
        if (!selfRunning && kids.isEmpty()) return false;
        h.stop(s);
        if (selfRunning && (!s.running || "stopped".equals(s.outcome))) return true;
        for (Sessions.Session kid : kids) {
            if (!kid.running || "stopped".equals(kid.outcome)) return true;
        }
        return false;
    }

    /** Stops every running chat; returns how many chats were running. Main thread. */
    static int stopAll(Context context) {
        ChatHub h = hub(context);
        if (h == null) return 0;
        int running = h.runningCount();
        CodexLive.stopSpeech();
        if (running > 0) h.stopAll();
        return running;
    }

    /** Continues a chat that was interrupted (by Android or STOP_AFTER_ACTION) or retries a failed free-AI check. Main thread. */
    static SendResult continueTask(Context context, String chatId) {
        if (context == null) return SendResult.rejected(chatId, "No context available.");
        Context app = context.getApplicationContext();
        if (app == null) return SendResult.rejected(chatId, "No context available.");
        ChatHub h = hub(app);
        Sessions.Session s = find(h, chatId);
        if (s == null) return SendResult.rejected(chatId, "Chat not found.");
        if (!s.interrupted && !s.hasPendingContinuation() && !s.pendingFreeCheckFailed) {
            return SendResult.rejected(s.id, "Task was not interrupted.");
        }
        String err = s.pendingFreeCheckFailed && s.hasPendingFreeCheck()
                ? h.retryPendingFreeCheck(s)
                : h.resume(s);
        return err == null ? SendResult.ok(s.id) : SendResult.rejected(s.id, err);
    }

    /** Dismisses the interrupted-task or STOP_AFTER_ACTION prompt for a chat (refused while any saved send is unsent, uncertain or starting). Main thread. */
    static boolean dismissInterrupted(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || (!s.interrupted && !s.hasPendingContinuation() && !s.pendingFreeCheckFailed)) return false;
        if (!FreeModels.CardState.canDismiss(s.pendingSends)) return false;
        h.dismissInterrupted(s);
        return true;
    }

    // ------------------------------------------------------------------ Details, Transcript, Failed, Activity, Search

    /** Ordered transcript entries for one chat (oldest first). Main thread. */
    static List<Message> transcript(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || s.messages.isEmpty()) return Collections.emptyList();
        List<Sessions.Msg> msgs = new ArrayList<>(s.messages);
        List<Message> out = new ArrayList<>(msgs.size());
        for (int i = 0; i < msgs.size(); i++) {
            Sessions.Msg m = msgs.get(i);
            EntryKind kind = entryKind(m.kind);
            String text = safe(m.text);
            String plain = plainMessageText(m, kind, text);
            boolean failed = m.notDone || (m.work != null && m.work.failed);
            int attachments = m.files.size() + m.linux.size();
            boolean hasDetails = m.work != null && m.work.visual();
            long duration = m.work != null && m.work.ms >= 0 ? m.work.ms : m.ranMs;
            out.add(new Message(i, kind, text, plain, safe(m.fromName), safe(m.to),
                    failed, m.edited, m.scheduled, m.cut, m.thought != null, safe(m.thought),
                    m.thoughtMs, attachments, hasDetails, duration, safe(m.ranEnd)));
        }
        return Collections.unmodifiableList(out);
    }

    /** Ordered step details for one chat (excluding thinking blocks and note markers). Main thread. */
    static List<StepDetail> stepDetails(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || s.messages.isEmpty()) return Collections.emptyList();
        boolean privateChain = isPrivateChat(h, chatId);
        List<Sessions.Msg> msgs = new ArrayList<>(s.messages);
        Set<Sessions.Msg> noteLines = noteLinesOf(msgs);
        List<StepDetail> out = new ArrayList<>();
        for (int i = 0; i < msgs.size(); i++) {
            Sessions.Msg m = msgs.get(i);
            if (m.kind != Bubble.Kind.STEP || m.thought != null || noteLines.contains(m)) continue;
            Work w = m.work;
            String title = w != null ? safe(w.title()) : PlainWords.line(safe(m.text));
            String result = w != null ? safe(w.sub) : "";
            String plain = w != null ? PlainWords.step(w.tool, title, result).english() : title;
            // Never look up a step picture for an incognito chat or a private descendant chain.
            File pic = w == null || privateChain ? null : w.pictureFile();
            out.add(new StepDetail(i, w == null ? "" : safe(w.tool), title, plain, result,
                    m.notDone || (w != null && w.failed), w != null && w.running,
                    w == null ? -1 : w.ms, w == null ? "" : safe(w.file),
                    pic == null ? "" : pic.getAbsolutePath(), w == null ? "" : safe(w.ref),
                    w != null && w.visual()));
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Reads one extra detail field ("out", "cmd", "diff", "url", "query", etc.) for a step at
     * messageIndex. Must be called on the main thread (it reads live chat state); for background
     * reads use {@link StepDetail#ref} with {@link #readStepOutput(Context, String, String)}.
     */
    static String stepOutput(Context context, String chatId, int messageIndex, String key) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null || key == null || key.isEmpty()) return "";
        if (messageIndex < 0 || messageIndex >= s.messages.size()) return "";
        Sessions.Msg m = s.messages.get(messageIndex);
        return m.work == null ? "" : safe(m.work.detail(key));
    }

    /**
     * Reads one extra detail field for a step identified by {@link StepDetail#ref}. Prefers the live in-memory
     * value on the main thread (even when StepLog has not written the file yet or disk holds an older copy), and
     * falls back to the JSON file on disk ONLY when called from a background thread and the main thread answered
     * that the details are not in memory.
     *
     * <p>Call this from a background thread. On the main thread it never touches the disk (including
     * {@code getCanonicalPath}): it returns the live value if in memory, or {@code null} meaning "read this from
     * a background thread". On a background thread, {@code null} means "not ready, ask again" (the main thread
     * did not answer within 200 ms, so the disk file is skipped because it may be stale). {@code ""} means there
     * really is no output.
     */
    static String readStepOutput(Context context, String stepRef, String key) {
        if (context == null || stepRef == null || stepRef.trim().isEmpty() || key == null || key.isEmpty()) {
            return "";
        }
        Context app = context.getApplicationContext();
        if (app == null) return "";
        String chatId = stepRefChatId(stepRef);
        if (chatId == null) return "";
        boolean onMain = Looper.myLooper() == Looper.getMainLooper();
        LiveOutput live = queryLiveStepOutput(app, chatId, stepRef, key, onMain);
        if (live.state == LiveOutputState.TIMED_OUT || live.state == LiveOutputState.IN_MEMORY || onMain) {
            return resolveStepOutput(onMain, live.state, live.value, false, "");
        }
        File root = new File(app.getFilesDir(), "steps");
        File target = new File(root, stepRef);
        try {
            String rootPath = root.getCanonicalPath() + File.separator;
            if (!target.getCanonicalPath().startsWith(rootPath)) return "";
        } catch (Exception e) {
            return "";
        }
        JSONObject o = readJson(target);
        return resolveStepOutput(false, LiveOutputState.NOT_IN_MEMORY, "", o != null, o == null ? "" : o.optString(key, ""));
    }

    private static LiveOutput queryLiveStepOutput(Context app, String chatId, String stepRef, String key,
                                                  boolean onMain) {
        if (onMain) {
            return liveStepOutputOnMain(app, chatId, stepRef, key);
        }
        AtomicReference<LiveOutput> ref = new AtomicReference<>(LiveOutput.timedOut());
        CountDownLatch done = new CountDownLatch(1);
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                ref.set(liveStepOutputOnMain(app, chatId, stepRef, key));
            } finally {
                done.countDown();
            }
        });
        try {
            if (!done.await(200, TimeUnit.MILLISECONDS)) {
                return LiveOutput.timedOut();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return LiveOutput.timedOut();
        }
        LiveOutput result = ref.get();
        return result == null ? LiveOutput.timedOut() : result;
    }

    private static LiveOutput liveStepOutputOnMain(Context app, String chatId, String stepRef, String key) {
        ChatHub h = hub(app);
        Sessions.Session s = find(h, chatId);
        if (s == null || s.messages.isEmpty()) return LiveOutput.notInMemory();
        for (int i = s.messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = s.messages.get(i);
            if (m != null && m.work != null && stepRef.equals(m.work.ref)) {
                return LiveOutput.inMemory(m.work.detail(key));
            }
        }
        return LiveOutput.notInMemory();
    }

    /**
     * Reads past runs recorded by {@link StepLog} for a chat, newest first (up to 3 runs, 100 latest steps each).
     * Touches no live chat state. Any thread (reads disk; prefer a background thread for long runs).
     */
    static List<RunRecord> recentRuns(Context context, String chatId) {
        if (context == null || chatId == null || chatId.trim().isEmpty()) return Collections.emptyList();
        if (chatId.contains("..") || chatId.contains("/") || chatId.contains("\\")) return Collections.emptyList();
        Context app = context.getApplicationContext();
        if (app == null) return Collections.emptyList();
        File[] dirs = StepLog.dir(app, chatId).listFiles();
        if (dirs == null || dirs.length == 0) return Collections.emptyList();
        Arrays.sort(dirs, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return b.getName().compareTo(a.getName());
            }
        });
        List<RunRecord> out = new ArrayList<>();
        for (File dir : dirs) {
            long start;
            try {
                start = Long.parseLong(dir.getName());
            } catch (NumberFormatException e) {
                continue;
            }
            JSONObject meta = readJson(new File(dir, "run.json"));
            long end = meta == null ? 0 : meta.optLong("end", 0);
            String outcome = meta == null ? "running" : meta.optString("outcome", "");
            String agent = meta == null ? "" : meta.optString("agent", "");
            List<StepRecord> steps = readStepRecords(dir, start);
            out.add(new RunRecord(start, end, end > start ? end - start : 0, outcome, agent, steps));
        }
        return Collections.unmodifiableList(out);
    }

    /** Returns why a chat failed, stopped or was interrupted, or null. Main thread. */
    static FailureInfo failure(Context context, String chatId) {
        ChatHub h = hub(context);
        Sessions.Session s = find(h, chatId);
        if (s == null) return null;
        Context app = context.getApplicationContext();
        List<MsgInput> inputs = tailMsgInputs(s.messages);
        return classifyFailure(s.id, s.label(), s.running, s.outcome, s.interrupted, s.gaveUp,
                inputs, s.updated,
                safeString(app, R.string.hub_interrupted),
                "The task stopped because something went wrong.",
                "Stopped before finishing.");
    }

    /** Chat ids that have a pending notification reply (Waiting.Item) among the waiting cards. */
    static Set<String> pendingReplyChats(List<WaitingCard> cards) {
        Set<String> out = new HashSet<>();
        if (cards == null) return out;
        for (WaitingCard card : cards) {
            if (card == null || card.kind != CardKind.PENDING_REPLY) continue;
            String chatId = safe(card.chatId).trim();
            if (!chatId.isEmpty()) out.add(chatId);
        }
        return out;
    }

    /**
     * Activity state for one chat. A pending notification reply counts as waiting here, like a bubble
     * card, so DONE/FAILED history or a running flag for that chat still resolves to WAITING.
     */
    static TaskState activitySessionState(boolean running, boolean bubbleWaiting, boolean pendingReply,
                                          boolean autoWaiting, boolean servicePaused, boolean interrupted,
                                          String outcome, boolean hasMessages, boolean hasPlan) {
        return resolveTaskState(running, bubbleWaiting || pendingReply, autoWaiting, servicePaused,
                interrupted, outcome, hasMessages, hasPlan);
    }

    /** Returns grouped and sorted running, waiting, done and planned items. Main thread. */
    static ActivityFeed activity(Context context) {
        if (context == null) {
            return new ActivityFeed(Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList());
        }
        Context app = context.getApplicationContext();
        ChatHub h = hub(app);
        if (h == null) {
            return new ActivityFeed(Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList(),
                    Collections.<ActivityItem>emptyList());
        }
        Bubble bubble = bubble();
        boolean paused = isPaused(app);
        long now = System.currentTimeMillis();

        List<ActivityItem> running = new ArrayList<>();
        List<ActivityItem> waiting = new ArrayList<>();
        List<ActivityItem> done = new ArrayList<>();
        List<ActivityItem> planned = new ArrayList<>();

        List<WaitingCard> waitCards = waitingCards(app);
        for (WaitingCard card : waitCards) {
            waiting.add(new ActivityItem(ActivityKind.WAITING, card.chatId, card.title, card.text,
                    TaskState.WAITING, 0, false, true, card));
        }
        // A pending notification reply makes its chat count as waiting right here, before the session
        // state is resolved, so the same chat never also lands under Done, Recent or Running.
        Set<String> pendingReplies = pendingReplyChats(waitCards);

        for (Sessions.Session s : h.sessions.all) {
            boolean hasPlan = s.schedule != null || !s.later.isEmpty();
            boolean autoWaiting = !s.running && s.autoWaitAt > 0;
            if (!isVisibleInActivity(!s.parent.isEmpty(), s.incognito, s.archived, s.running,
                    autoWaiting, !s.messages.isEmpty(), hasPlan)) continue;
            boolean bubbleWaiting = bubble != null && bubble.waitingIn(s);
            boolean pendingReply = pendingReplies.contains(s.id);
            boolean isWaiting = bubbleWaiting || pendingReply;
            String outcome = effectiveOutcomeTail(s.outcome, s.messages);
            TaskState state = activitySessionState(s.running, bubbleWaiting, pendingReply, autoWaiting, paused,
                    s.interrupted, outcome, !s.messages.isEmpty(), hasPlan);
            if (s.running) {
                String sub = currentStepText(true, isWaiting, s.status, tailMsgInputs(s.messages));
                running.add(new ActivityItem(ActivityKind.RUNNING, s.id, s.label(), sub,
                        state, s.updated, paused, isWaiting, null));
            } else if (autoWaiting && !pendingReply) {
                waiting.add(new ActivityItem(ActivityKind.WAITING, s.id, s.label(),
                        safeString(app, R.string.main_chat_waiting),
                        TaskState.WAITING, s.autoWaitAt, false, true, null));
            } else if (!s.messages.isEmpty() && !s.archived) {
                done.add(new ActivityItem(ActivityKind.DONE, s.id, s.label(), lastPreview(s),
                        state, s.updated, false, false, null));
            }
            if (s.schedule != null) {
                Schedules.Plan plan = s.schedule;
                long nextAt = plan.paused ? 0 : plan.next(now);
                String summary = safe(plan.summary(app));
                planned.add(new ActivityItem(ActivityKind.PLANNED, s.id, s.label(), summary,
                        TaskState.PLANNED, nextAt, plan.paused, false, null));
            }
            for (Schedules.Later later : s.later) {
                if (later == null) continue;
                planned.add(new ActivityItem(ActivityKind.PLANNED, s.id, s.label(), safe(later.text),
                        TaskState.PLANNED, later.at, false, false, null, later.id));
            }
        }

        return buildActivityFeed(running, waiting, done, planned);
    }

    /** Searches non-incognito top-level chats by title and user/assistant messages, newest first. Main thread. */
    static List<SearchHit> search(Context context, String query) {
        ChatHub h = hub(context);
        if (h == null || query == null || query.trim().isEmpty()) return Collections.emptyList();
        Context app = context.getApplicationContext();
        Bubble bubble = bubble();
        boolean paused = isPaused(app);
        List<SearchDoc> docs = new ArrayList<>();
        for (Sessions.Session s : h.sessions.all) {
            if (!isSearchable(!s.parent.isEmpty(), s.incognito, !s.messages.isEmpty())) continue;
            List<MsgInput> inputs = toMsgInputs(s.messages);
            String outcome = effectiveOutcome(s.outcome, inputs);
            boolean isWaiting = bubble != null && bubble.waitingIn(s);
            boolean autoWaiting = !s.running && s.autoWaitAt > 0;
            TaskState state = resolveTaskState(s.running, isWaiting, autoWaiting, paused,
                    s.interrupted, outcome, true, s.schedule != null || !s.later.isEmpty());
            docs.add(new SearchDoc(s.id, s.label(), !s.parent.isEmpty(), s.archived, s.incognito,
                    s.updated, state, inputs));
        }
        return searchDocs(docs, query, Locale.getDefault());
    }

    // ------------------------------------------------------------------ private helpers

    private static ChatHub hub(Context context) {
        if (context == null) return null;
        Context app = context.getApplicationContext();
        if (app == null) return null;
        return ChatHub.get(app);
    }

    private static Bubble bubble() {
        MayaService svc = MayaService.get();
        return svc == null ? null : svc.bubble();
    }

    private static Sessions.Session find(ChatHub h, String chatId) {
        if (h == null || chatId == null || chatId.trim().isEmpty()) return null;
        return h.sessions.find(chatId);
    }

    private static String readyAgent(Context app) {
        String only = SetupState.onlyReady(app);
        if (only != null) return only;
        String def = Prefs.backend(app);
        if (def != null && !def.isEmpty() && SetupState.signedIn(app, def)) return def;
        for (Account a : Account.ALL) {
            if (SetupState.signedIn(app, a.agent)) return a.agent;
        }
        return null;
    }

    private static Sessions.Session reusableEmptyChat(Context app, ChatHub h) {
        Sessions.Session cur = h.sessions.current;
        if (cur == null || !cur.parent.isEmpty() || cur.incognito || cur.archived || cur.running) return null;
        if (!cur.messages.isEmpty() || cur.userPickedModel || !cur.model.isEmpty() || !cur.folder.isEmpty()
                || ChatActivity.hasUnsent(cur.id)) return null; // (set up by the person for something)
        if (!SetupState.signedIn(app, cur.backend)) return null;
        if (AgentUpdates.updating(cur.backend)) return null;
        return cur;
    }

    private static List<Sessions.Session> runningChildren(ChatHub h, Sessions.Session parent) {
        List<Sessions.Session> out = new ArrayList<>();
        if (h == null || parent == null || !parent.parent.isEmpty()) return out;
        for (Sessions.Session s : h.sessions.all) {
            if (parent.id.equals(s.parent) && s.running) out.add(s);
        }
        return out;
    }

    private static ChatSummary toSummary(ChatHub h, Sessions.Session s, Bubble bubble, boolean paused) {
        boolean autoWaiting = !s.running && s.autoWaitAt > 0;
        boolean isWaiting = (bubble != null && bubble.waitingIn(s)) || autoWaiting;
        String outcome = effectiveOutcomeTail(s.outcome, s.messages);
        TaskState state = resolveTaskState(s.running, bubble != null && bubble.waitingIn(s),
                autoWaiting, paused, s.interrupted, outcome, !s.messages.isEmpty(),
                s.schedule != null || !s.later.isEmpty());
        return new ChatSummary(s.id, s.label(), s.backend, s.brainName(), Models.shownModel(s),
                state, lastPreview(s), s.running, isWaiting, s.unread, s.pinned, s.archived,
                s.incognito, s.updated, s.messages.size(), isPrivateChat(h, s.id));
    }

    private static TaskInfo toTaskInfo(Context app, ChatHub h, Sessions.Session s) {
        Bubble bubble = bubble();
        boolean hasCard = bubble != null && bubble.waitingIn(s);
        boolean autoWaiting = !s.running && s.autoWaitAt > 0;
        boolean paused = isPaused(app);
        PauseKind pk = pauseKind(app);
        List<MsgInput> inputs = tailMsgInputs(s.messages);
        String outcome = effectiveOutcome(s.outcome, inputs);
        TaskState state = resolveTaskState(s.running, hasCard, autoWaiting, paused, s.interrupted,
                outcome, !s.messages.isEmpty(), s.schedule != null || !s.later.isEmpty());
        int cardCount = 0;
        if (bubble != null) {
            for (String[] raw : bubble.openCards()) {
                if (raw != null && raw.length > 0 && s.id.equals(raw[0])) cardCount++;
            }
        }
        long elapsed = 0;
        if (s.running && s.runFrom > 0) {
            elapsed = WaitTimes.CARDS.working(s.id, s.runFrom, SystemClock.elapsedRealtime());
        } else {
            for (int i = s.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = s.messages.get(i);
                if (m.kind == Bubble.Kind.USER) break;
                if (m.kind == Bubble.Kind.STEP && m.ranMs > 0) {
                    elapsed = m.ranMs;
                    break;
                }
            }
        }
        FailureInfo fail = classifyFailure(s.id, s.label(), s.running, s.outcome, s.interrupted,
                s.gaveUp, inputs, s.updated,
                safeString(app, R.string.hub_interrupted),
                "The task stopped because something went wrong.",
                "Stopped before finishing.");
        String stepText = autoWaiting && !hasCard ? safeString(app, R.string.main_chat_waiting)
                : currentStepText(s.running, hasCard, s.status, inputs);
        return new TaskInfo(s.id, s.label(), state, s.running, paused, pk, s.interrupted,
                stepText, stepsDoneText(inputs), cardCount, s.brainName(), Models.shownModel(s),
                s.runStartedAt, elapsed, s.updated, fail == null ? "" : fail.reason,
                isPrivateChat(h, s.id), stepsFailedText(inputs));
    }

    /** Scans only back to the last USER message (or ranEnd) with no list copy. Main thread. */
    private static String effectiveOutcomeTail(String runtimeOutcome, List<Sessions.Msg> msgs) {
        if (runtimeOutcome != null && !runtimeOutcome.trim().isEmpty()) {
            return runtimeOutcome.trim();
        }
        if (msgs == null || msgs.isEmpty()) return "";
        boolean sawCutError = false;
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            if (m == null) continue;
            if (m.kind == Bubble.Kind.USER) break;
            if (m.kind == Bubble.Kind.STEP && !safe(m.ranEnd).isEmpty()) {
                return m.ranEnd;
            }
            if (m.kind == Bubble.Kind.ERROR && m.cut) {
                sawCutError = true;
            }
        }
        return sawCutError ? "failed" : "";
    }

    /** Reads only the current turn's tail (messages after the last USER message), oldest first. Main thread. */
    private static List<MsgInput> tailMsgInputs(List<Sessions.Msg> msgs) {
        int n = msgs == null ? 0 : msgs.size();
        if (n == 0) return Collections.emptyList();
        int start = 0;
        Set<Sessions.Msg> noteLines = null;
        for (int i = n - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            if (m != null && m.kind == Bubble.Kind.USER) {
                if (m.noteLine != null) {
                    noteLines = Collections.newSetFromMap(new IdentityHashMap<Sessions.Msg, Boolean>());
                    noteLines.add(m.noteLine);
                }
                start = i + 1;
                break;
            }
        }
        int count = n - start;
        if (count <= 0) return Collections.emptyList();
        List<MsgInput> out = new ArrayList<>(count);
        for (int i = start; i < n; i++) {
            Sessions.Msg m = msgs.get(i);
            if (m == null) continue;
            out.add(new MsgInput(entryKind(m.kind), safe(m.text), m.cut, m.notDone,
                    m.thought != null, noteLines != null && noteLines.contains(m),
                    m.work != null && m.work.running, safe(m.ranEnd),
                    m.notDone || (m.work != null && m.work.failed)));
        }
        return out;
    }

    private static List<MsgInput> toMsgInputs(List<Sessions.Msg> msgs) {
        Set<Sessions.Msg> noteLines = noteLinesOf(msgs);
        List<MsgInput> out = new ArrayList<>(msgs.size());
        for (Sessions.Msg m : msgs) {
            if (m == null) continue;
            out.add(new MsgInput(entryKind(m.kind), safe(m.text), m.cut, m.notDone,
                    m.thought != null, noteLines.contains(m), m.work != null && m.work.running,
                    safe(m.ranEnd), m.notDone || (m.work != null && m.work.failed)));
        }
        return out;
    }

    private static Set<Sessions.Msg> noteLinesOf(List<Sessions.Msg> msgs) {
        Set<Sessions.Msg> set = Collections.newSetFromMap(new IdentityHashMap<Sessions.Msg, Boolean>());
        for (Sessions.Msg m : msgs) {
            if (m != null && m.noteLine != null) set.add(m.noteLine);
        }
        return set;
    }

    private static EntryKind entryKind(Bubble.Kind kind) {
        if (kind == null) return EntryKind.NOTE;
        switch (kind) {
            case USER: return EntryKind.USER;
            case MAYA: return EntryKind.MAYA;
            case STEP: return EntryKind.STEP;
            case ERROR: return EntryKind.ERROR;
            default: return EntryKind.NOTE;
        }
    }

    private static String plainMessageText(Sessions.Msg m, EntryKind kind, String text) {
        if (kind == EntryKind.STEP) {
            if (m.thought != null) return safe(m.thought);
            if (m.work != null) return PlainWords.step(m.work.tool, m.work.title(), m.work.sub).english();
            return PlainWords.line(text);
        }
        if (kind == EntryKind.ERROR) {
            return PlainWords.line(text);
        }
        return text;
    }

    private static String lastPreview(Sessions.Session s) {
        List<Sessions.Msg> msgs = s.messages;
        for (int i = msgs.size() - 1; i >= 0; i--) {
            Sessions.Msg m = msgs.get(i);
            if (m != null && (m.kind == Bubble.Kind.MAYA || m.kind == Bubble.Kind.USER)
                    && !safe(m.preview()).isEmpty()) {
                return m.preview().replace('\n', ' ').trim();
            }
        }
        return "";
    }

    private static String latestErrorSinceUser(List<MsgInput> messages) {
        if (messages == null) return "";
        String anyError = "";
        for (int i = messages.size() - 1; i >= 0; i--) {
            MsgInput m = messages.get(i);
            if (m == null) continue;
            if (m.kind == EntryKind.USER) break;
            if (m.kind == EntryKind.ERROR && !m.text.trim().isEmpty()) {
                if (m.cut) return m.text.trim();
                if (anyError.isEmpty()) anyError = m.text.trim();
            }
        }
        return anyError;
    }

    private static String latestStepText(List<MsgInput> messages, String fallback) {
        if (messages != null) {
            for (int i = messages.size() - 1; i >= 0; i--) {
                MsgInput m = messages.get(i);
                if (m != null && m.kind == EntryKind.STEP && !m.isThought && !m.text.trim().isEmpty()) {
                    return m.text.trim();
                }
            }
        }
        return safe(fallback);
    }

    private static String firstLine(String text) {
        String clean = PlainWords.line(safe(text)).trim();
        int nl = clean.indexOf('\n');
        if (nl > 0) clean = clean.substring(0, nl).trim();
        return clean.length() > 160 ? clean.substring(0, 159) + "…" : clean;
    }

    private static List<StepRecord> readStepRecords(File dir, long start) {
        File f = new File(dir, "steps.jsonl");
        if (!f.isFile()) return Collections.emptyList();
        List<StepRecord> all = new ArrayList<>();
        try {
            String raw = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
            for (String line : raw.split("\n")) {
                if (line.trim().isEmpty()) continue;
                try {
                    JSONObject o = new JSONObject(line);
                    int n = o.optInt("n");
                    long t = o.optLong("t");
                    File shot = new File(dir, n + ".jpg");
                    all.add(new StepRecord(n, t, Math.max(0, t - start),
                            PlainWords.line(o.optString("label")),
                            o.optString("result"),
                            shot.isFile() ? shot.getAbsolutePath() : ""));
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
            return Collections.emptyList();
        }
        if (all.size() <= 100) return Collections.unmodifiableList(all);
        return Collections.unmodifiableList(new ArrayList<>(all.subList(all.size() - 100, all.size())));
    }

    private static JSONObject readJson(File f) {
        if (!f.isFile()) return null;
        try {
            return new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String safeString(Context app, int id) {
        if (app == null) return "";
        try {
            return safe(app.getString(id));
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static <T> List<T> unmodifiableCopy(List<T> src) {
        if (src == null || src.isEmpty()) return Collections.emptyList();
        return Collections.unmodifiableList(new ArrayList<>(src));
    }
}
