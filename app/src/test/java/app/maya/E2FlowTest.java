package app.maya;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

import static org.junit.Assert.*;

/**
 * E2 flow tests driving the exact production classes ({@link FreeModels.SendGate},
 * {@link EarlyDownload#decideStartAction}, {@link Account#acquireInstallLock},
 * {@link Linux#downloadResumableLoop}, {@link Linux#awaitCancellable}) with fakes for network,
 * clock, scheduler, storage, and process.
 */
public class E2FlowTest {
    private static final String DEEPSEEK = "opencode/deepseek-v4.1-flash-free";
    private static final String HY4 = "opencode/hy4-flash-free";
    private static final String BIG_PICKLE = "opencode/big-pickle";

    private static List<FreeModels.CatalogEntry> catalogue() {
        return Arrays.asList(
                new FreeModels.CatalogEntry(DEEPSEEK, "DeepSeek V4.1 Flash Free", true, true, true, true, false),
                new FreeModels.CatalogEntry(HY4, "Hy4 Flash Free", true, true, true, true, false),
                new FreeModels.CatalogEntry(BIG_PICKLE, "Big Pickle", true, false, true, true, true)
        );
    }

    // ------------------------------------------------------------------ Production SendGate fakes & harness

    private static final class LaunchRecord {
        final String chatId;
        final String backend;
        final String dev;
        final String model;
        final String text;
        final String prompt;
        final List<String> files;
        final List<String> linux;
        final FreeModels.SendGate.SenderKind kind;
        final boolean scheduled;
        final boolean rule;
        final boolean sendingOwn;
        final boolean resuming;
        final boolean quiet;
        final String sendingTo;
        final String sendingAlso;
        final boolean sendingToLeader;
        final boolean bubbleAlreadyShown;
        final FreeModels.ContinuationRecord continuation;

        LaunchRecord(String chatId, String backend, String dev, String model,
                     FreeModels.SendGate.QueuedSend q) {
            this.chatId = chatId;
            this.backend = backend;
            this.dev = dev;
            this.model = model;
            this.text = q.text;
            this.prompt = q.prompt;
            this.files = new ArrayList<>(q.files);
            this.linux = new ArrayList<>(q.linux);
            this.kind = q.kind;
            this.scheduled = q.scheduled;
            this.rule = q.rule;
            this.sendingOwn = q.sendingOwn;
            this.resuming = q.resuming;
            this.quiet = q.quiet;
            this.sendingTo = q.sendingTo;
            this.sendingAlso = q.sendingAlso;
            this.sendingToLeader = q.sendingToLeader;
            this.bubbleAlreadyShown = q.bubbleAlreadyShown;
            this.continuation = q.continuation;
        }

        String signature() {
            return backend + "|dev=" + dev + "|model=" + model
                    + "|kind=" + kind
                    + "|sched=" + scheduled + "|rule=" + rule
                    + "|own=" + sendingOwn + "|res=" + resuming + "|quiet=" + quiet
                    + "|to=" + sendingTo + "|also=" + sendingAlso + "|toL=" + sendingToLeader
                    + "|text=" + text + "|prompt=" + prompt
                    + "|files=" + files + "|linux=" + linux;
        }
    }

    private static final class ScheduledTask {
        final long delayMs;
        final Runnable task;
        boolean cancelled;

        ScheduledTask(long delayMs, Runnable task) {
            this.delayMs = delayMs;
            this.task = task;
        }
    }

    /**
     * The chat's own saved record of what a person sent that it has not accepted yet, oldest first: exactly what
     * {@code Sessions.pendingSends} holds, saved and read through {@link FreeModels#encodeSavedSends} and
     * {@link FreeModels#decodeSavedSends}.
     */
    private static final class SavedList {
        final List<FreeModels.SavedSend> sends = new ArrayList<>();

        List<FreeModels.SavedSend> copy() {
            return new ArrayList<>(sends);
        }

        /** What Sessions.toJson and fromJson do: the list as one small JSON list, read back. */
        void savedAndRead() {
            List<FreeModels.SavedSend> back = FreeModels.decodeSavedSends(FreeModels.encodeSavedSends(sends));
            sends.clear();
            sends.addAll(back);
        }

        /** What Sessions.fromJson does after a restart: WAITING -> NOT_SENT, STARTING -> UNCERTAIN (never auto-sent). */
        void restarted() {
            savedAndRead();
            List<FreeModels.SavedSend> norm = FreeModels.SavedSend.afterRestart(sends);
            sends.clear();
            sends.addAll(norm);
        }

        FreeModels.SavedSend at(int i) {
            return sends.get(i);
        }

        int size() {
            return sends.size();
        }
    }

    private static final class FakeSendEnv {
        long now = 1_000_000_000L;
        FreeModels.CatalogSnapshot snapshot = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.MISSING_OR_UNREADABLE,
                Collections.<FreeModels.CatalogEntry>emptyList(), 0L);
        List<String> liveIds = new ArrayList<>();
        final Set<String> chats = new HashSet<>(Collections.singletonList("c1"));
        final Map<String, String> backend = new HashMap<>();
        final Map<String, Boolean> sessionDev = new HashMap<>();
        final Map<String, Boolean> sessionRunning = new HashMap<>();
        final Map<String, Boolean> sessionRuleRunning = new HashMap<>();
        final Map<String, Boolean> sessionAuto = new HashMap<>();
        final Map<String, Boolean> sessionUserPicked = new HashMap<>();
        final Map<String, String> sessionModel = new HashMap<>();
        String agentDefault = "";
        final Map<String, SavedList> saved = new HashMap<>();
        final Map<String, Boolean> checking = new HashMap<>();
        final List<LaunchRecord> launches = new ArrayList<>();
        final List<String> userBubbles = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final List<String> userErrors = new ArrayList<>();
        final List<String> nonUserErrors = new ArrayList<>();
        final Map<String, String> gateFailures = new HashMap<>();
        final List<Integer> refreshTokens = new ArrayList<>();
        final List<FreeModels.SendGate.RefreshDone> refreshCallbacks = new ArrayList<>();
        final List<ScheduledTask> scheduledTasks = new ArrayList<>();
        /** The order the gate's callbacks came in, to prove the check settles before its sends go. */
        final List<String> order = new ArrayList<>();
        /** The one step from a check to running or failed, as ChatHub holds it: nothing is told while it is under way. */
        final FreeModels.Busy.Step step = new FreeModels.Busy.Step();
        int told, toldAtSettle, toldDuringStep = -1;
        boolean lastOfferRetry;
        int saidCount;

        FakeSendEnv() {
            backend.put("c1", "opencode");
            sessionDev.put("c1", true); // Linux tools ON by default so dev="rule" safety test catches any leak
            sessionRunning.put("c1", false);
            sessionRuleRunning.put("c1", false);
            sessionAuto.put("c1", false);
            sessionUserPicked.put("c1", false);
            sessionModel.put("c1", "");
            saved.put("c1", new SavedList());
        }

        SavedList saved(String chatId) {
            SavedList l = saved.get(chatId);
            if (l == null) saved.put(chatId, l = new SavedList());
            return l;
        }

        /** What ChatHub.changed() does: nobody is told while the one step from a check is under way. */
        void changed() {
            if (step.quiet()) return;
            told++;
        }

        /** What an owner of a job of this kind in this chat hears now (ChatHub.jobEnd). */
        FreeModels.Busy.End ownerEnd(String chatId, FreeModels.SendGate.SenderKind kind) {
            boolean busy = Boolean.TRUE.equals(sessionRunning.get(chatId)) || Boolean.TRUE.equals(checking.get(chatId));
            return FreeModels.Busy.end(busy, gateFailures.containsKey(kind.name()));
        }

        FreeModels.Selection resolve(String chatId) {
            String b = backend.getOrDefault(chatId, "opencode");
            if (!"opencode".equals(b)) {
                return new FreeModels.Selection(sessionModel.getOrDefault(chatId, ""),
                        true, false, false, FreeModels.StopKind.NONE, "");
            }
            boolean isAuto = Boolean.TRUE.equals(sessionAuto.get(chatId));
            boolean userPicked = Boolean.TRUE.equals(sessionUserPicked.get(chatId));
            String effectiveUserModel = (!isAuto && userPicked) ? sessionModel.getOrDefault(chatId, "") : "";
            String effectiveDefault = isAuto ? "" : agentDefault;
            // exactly as FreeModels.liveIds(Context): a failed list check untrusts the ids for every free decision
            List<String> ids = FreeModels.liveListTrusted() ? liveIds : Collections.<String>emptyList();
            return FreeModels.resolveForOpenCode(effectiveUserModel, effectiveDefault, snapshot,
                    ids, Collections.<String>emptySet(),
                    Collections.<String>emptySet(),
                    Collections.<String, Long>emptyMap(), now, false);
        }

        String devFor(String chatId, FreeModels.SendGate.QueuedSend q) {
            if (q.rule) return "rule";
            return Boolean.TRUE.equals(sessionDev.get(chatId)) ? "1" : "0";
        }

        /** The ordinary send path, as ChatHub.send takes it: null when the send was accepted, else why it was not. */
        String sendDirect(String chatId, FreeModels.SendGate.QueuedSend q) {
            boolean hasFiles = !q.files.isEmpty() || !q.linux.isEmpty();
            if (Boolean.TRUE.equals(sessionRunning.get(chatId))) {
                // the way a message takes today in a busy chat (ChatHub.send's replaying branch)
                if (q.kind == FreeModels.SendGate.SenderKind.USER && !hasFiles) return null; // (a note)
                if (q.kind == FreeModels.SendGate.SenderKind.MEMBER && !hasFiles) return null;
                if (q.kind == FreeModels.SendGate.SenderKind.CARRY_ON) return null;
                if (q.kind == FreeModels.SendGate.SenderKind.SCHEDULED) return "Maya is still working on this chat.";
                if (hasFiles) return "Maya is still working: attachments can't go with it.";
                return "Maya was busy with another message.";
            }
            FreeModels.Selection sel = resolve(chatId);
            if (!sel.allowed()) {
                return sel.reason;
            }
            if (q.isUserSend() && !q.bubbleAlreadyShown) {
                userBubbles.add(q.text);
                saidCount++;
            }
            launches.add(new LaunchRecord(chatId, backend.getOrDefault(chatId, "opencode"),
                    devFor(chatId, q), sel.model, q));
            sessionRunning.put(chatId, true);
            sessionRuleRunning.put(chatId, q.rule);
            changed(); // (startRun)
            return null;
        }

        final FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override
                    public boolean chatExists(String chatId) {
                        return chats.contains(chatId);
                    }

                    @Override
                    public String backendOf(String chatId) {
                        return backend.getOrDefault(chatId, "");
                    }

                    @Override
                    public List<FreeModels.SavedSend> savedSends(String chatId) {
                        return saved(chatId).copy();
                    }

                    @Override
                    public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        SavedList l = saved(chatId);
                        l.sends.clear();
                        if (sends != null) l.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> {
                    refreshTokens.add(token);
                    refreshCallbacks.add(onDone);
                },
                new FreeModels.SendGate.Scheduler() {
                    @Override
                    public Object schedule(long delayMs, Runnable task) {
                        ScheduledTask st = new ScheduledTask(delayMs, task);
                        scheduledTasks.add(st);
                        return st;
                    }

                    @Override
                    public void cancel(Object handle) {
                        if (handle instanceof ScheduledTask) ((ScheduledTask) handle).cancelled = true;
                    }
                },
                new FreeModels.SendGate.Replay() {
                    @Override
                    public FreeModels.Selection resolveNow(String chatId) {
                        return resolve(chatId);
                    }

                    @Override
                    public void onChecking(String chatId, String status) {
                        checking.put(chatId, true);
                        notes.add(status);
                        order.add("checking");
                        changed();
                    }

                    @Override
                    public void onCheckSettled(String chatId) {
                        checking.put(chatId, false);
                        step.begin(); // (the one step from checking to running, or to failed)
                        toldAtSettle = told;
                        order.add("settled");
                    }

                    @Override
                    public void onDrainEnd(String chatId) {
                        toldDuringStep = told - toldAtSettle;
                        step.end();
                        changed(); // (the step is over: told once)
                        order.add("drainEnd");
                    }

                    @Override
                    public void onQueuedUserBubbleAndSave(String chatId, FreeModels.SendGate.QueuedSend item,
                                                          List<FreeModels.SavedSend> sends) {
                        userBubbles.add(item.text);
                        saidCount++;
                        SavedList l = saved(chatId);
                        l.sends.clear();
                        if (sends != null) l.sends.addAll(sends);
                        order.add("bubble+save");
                        changed();
                    }

                    @Override
                    public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) {
                        order.add("replay:" + item.kind);
                        return sendDirect(chatId, item);
                    }

                    @Override
                    public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                                             String error, boolean offerRetry) {
                        userErrors.add(error);
                        lastOfferRetry = offerRetry;
                        order.add("userFailed");
                        changed();
                    }

                    @Override
                    public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                                                String error) {
                        nonUserErrors.add(item.kind + ":" + error);
                        gateFailures.put(item.kind.name(), error);
                        order.add("ownerFailed:" + item.kind);
                        changed();
                    }
                }
        );

        void becomeFresh() {
            snapshot = new FreeModels.CatalogSnapshot(
                    FreeModels.CatalogState.VERIFIED_FRESH, catalogue(), now);
            liveIds = Arrays.asList(DEEPSEEK, HY4, BIG_PICKLE);
        }

        void completeLastRefresh(boolean liveOk, boolean catOk) {
            int last = refreshCallbacks.size() - 1;
            refreshCallbacks.get(last).done(liveOk, catOk);
        }
    }

    private static void assertSameArgsWithAndWithoutCheck(FreeModels.SendGate.QueuedSend q,
                                                          String expectedDev) {
        // Without check (fresh list straight into sendDirect)
        FakeSendEnv direct = new FakeSendEnv();
        direct.becomeFresh();
        assertNull(direct.sendDirect("c1", q));
        assertEquals(1, direct.launches.size());
        LaunchRecord withoutCheck = direct.launches.get(0);
        assertEquals(expectedDev, withoutCheck.dev);

        // With check (stale list -> SendGate -> refresh -> replay)
        FakeSendEnv gated = new FakeSendEnv();
        gated.gate.beginCheck("c1", q);
        assertTrue(gated.gate.isChecking("c1"));
        assertFalse("Checking must never set ses.running", Boolean.TRUE.equals(gated.sessionRunning.get("c1")));
        assertTrue(gated.launches.isEmpty());
        gated.becomeFresh();
        gated.completeLastRefresh(true, true);
        assertEquals(1, gated.launches.size());
        LaunchRecord withCheck = gated.launches.get(0);

        assertEquals("Args must match identically for " + q.kind,
                withoutCheck.signature(), withCheck.signature());
        assertEquals(expectedDev, withCheck.dev);
        assertFalse(gated.gate.isChecking("c1"));
    }

    // ------------------------------------------------------------------ Every sender kind: parity + safety rule

    @Test
    public void everySenderKindMatchesWithAndWithoutCheckAndRuleNeverGainsTools() {
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.RULE, "Rule line", "[MAYA_RULE] Check msg",
                null, null, false, true, false, false, false, null, null, true, false), "rule");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.RECHECK, "Recheck", "[MAYA_RULE] Recheck",
                null, null, false, true, false, false, false, null, null, true, false), "rule");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.SCHEDULED, "Daily brief", "[MAYA_SCHEDULED] Run",
                null, null, true, false, false, false, false, null, null, true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.HELPER, "Helper task", "Helper prompt",
                null, null, false, false, false, false, false, null, null, true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.MEMBER, "Member msg", "Member prompt",
                Collections.singletonList("/f/a.jpg"), Collections.singletonList("/tmp/out.txt"),
                false, false, false, false, false, null, null, true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Team msg", null,
                null, null, false, false, false, false, false, "Leader, Builder", "Builder", true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.CARRY_ON, "Carrying on", "Team digest",
                null, null, true, false, true, false, true, null, null, true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.CONTINUE, "Continue", "Resume task",
                null, null, false, false, false, true, false, null, null, true, false), "1");
        assertSameArgsWithAndWithoutCheck(new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Hello", null,
                Collections.singletonList("/f/pic.png"), Collections.singletonList("/root/doc.md"),
                false, false, false, false, false, null, null, true, false), "1");
    }

    @Test
    public void ruleAndUserDuringCheckNeverMergeAndRuleNeverGetsUserTools() {
        FakeSendEnv env = new FakeSendEnv();
        FreeModels.SendGate.QueuedSend rule = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.RULE, "Rule line", "[MAYA_RULE] Check",
                null, null, false, true, false, false, false, null, null, true, false);
        FreeModels.SendGate.QueuedSend user = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Do shell work", null,
                null, Collections.singletonList("/root/secret.txt"),
                false, false, false, false, false, null, null, true, false);

        env.gate.beginCheck("c1", rule);
        assertEquals(0, env.saidCount);
        assertTrue(env.userBubbles.isEmpty());
        assertEquals("a rule's send is not the person's: nothing of it is saved", 0, env.saved("c1").size());

        env.gate.enqueue("c1", user);
        assertEquals(2, env.gate.queuedCount("c1"));
        assertEquals(1, env.saidCount);

        env.becomeFresh();
        env.completeLastRefresh(true, true);

        // Rule ran FIRST with dev="rule" and NO Linux files; user did NOT merge into rule and stays retryable!
        assertEquals(1, env.launches.size());
        LaunchRecord launchedRule = env.launches.get(0);
        assertEquals(FreeModels.SendGate.SenderKind.RULE, launchedRule.kind);
        assertEquals("rule", launchedRule.dev);
        assertTrue(launchedRule.linux.isEmpty());
        assertEquals(1, env.saved("c1").size());
        FreeModels.SavedSend left = env.saved("c1").at(0);
        assertTrue(left.notSent);
        assertTrue(env.lastOfferRetry);
        assertEquals("Do shell work", left.text);
        assertEquals(Collections.singletonList("/root/secret.txt"), left.linux);
    }

    // ------------------------------------------------------------------ Two messages, Linux files, late notes

    /** This test stated the old merging (two user sends became one). It now states the new rule: never merge. */
    @Test
    public void twoUserMessagesWithLinuxFilesNeverMergeAndEachStaysWhole() {
        FakeSendEnv env = new FakeSendEnv();
        FreeModels.SendGate.QueuedSend m1 = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "First line", "First line\n\nFiles in Linux tools:\n/a.txt",
                Collections.singletonList("/img1.png"), Collections.singletonList("/a.txt"),
                false, false, false, false, false, null, null, true, false);
        FreeModels.SendGate.QueuedSend m2 = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Second line", null,
                Collections.singletonList("/img2.png"), Collections.singletonList("/b.txt"),
                false, false, false, false, false, null, null, true, false);

        env.gate.beginCheck("c1", m1);
        env.gate.enqueue("c1", m2);
        assertEquals(1, env.refreshTokens.size());
        assertEquals("no two sends are ever merged", 2, env.gate.queuedCount("c1"));
        // the whole list, each send whole, is in the chat's own saved record
        assertEquals(2, env.saved("c1").size());
        assertEquals("First line", env.saved("c1").at(0).text);
        assertEquals("First line\n\nFiles in Linux tools:\n/a.txt", env.saved("c1").at(0).prompt);
        assertEquals(Collections.singletonList("/img1.png"), env.saved("c1").at(0).files);
        assertEquals(Collections.singletonList("/a.txt"), env.saved("c1").at(0).linux);
        assertEquals("Second line", env.saved("c1").at(1).text);
        assertNull(env.saved("c1").at(1).prompt);
        assertEquals(Collections.singletonList("/b.txt"), env.saved("c1").at(1).linux);

        env.becomeFresh();
        env.completeLastRefresh(true, true);
        // the first starts the chat; the second takes the way a message takes in a busy chat, which refuses its
        // attachments: it stays saved as not sent with the reason, never lost
        assertEquals(1, env.launches.size());
        LaunchRecord lr = env.launches.get(0);
        assertEquals("First line", lr.text);
        assertEquals("First line\n\nFiles in Linux tools:\n/a.txt", lr.prompt);
        assertEquals(Collections.singletonList("/a.txt"), lr.linux);
        assertEquals(DEEPSEEK, lr.model);
        assertEquals(1, env.saved("c1").size());
        FreeModels.SavedSend left = env.saved("c1").at(0);
        assertEquals("Second line", left.text);
        assertEquals(Collections.singletonList("/b.txt"), left.linux);
        assertTrue(left.notSent);
        assertFalse(left.reason.isEmpty());
        // one bubble per send: the replay never shows a second one
        assertEquals(Arrays.asList("First line", "Second line"), env.userBubbles);
        assertEquals(2, env.saidCount);
    }

    @Test
    public void lateNoteWaitsForCheckInsteadOfBeingDropped() {
        FakeSendEnv env = new FakeSendEnv();
        FreeModels.SendGate.QueuedSend late = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.LATE_NOTE, "Wait also check X", null,
                null, null, false, false, false, false, false, null, null, true, true);
        env.gate.beginCheck("c1", late);
        assertTrue(env.userBubbles.isEmpty());
        env.becomeFresh();
        env.completeLastRefresh(true, true);
        assertEquals(1, env.launches.size());
        assertEquals(FreeModels.SendGate.SenderKind.LATE_NOTE, env.launches.get(0).kind);
        assertEquals("Wait also check X", env.launches.get(0).text);
    }

    // ------------------------------------------------------------------ Backend change, Stop, Delete, Hang, Restart

    @Test
    public void backendChangeDuringCheckSendsOnNewBackendEvenIfOpenCodeFailed() {
        FakeSendEnv env = new FakeSendEnv();
        FreeModels.SendGate.QueuedSend msg = new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Switch agent msg", null,
                null, null, false, false, false, false, false, null, null, true, false);
        env.gate.beginCheck("c1", msg);
        env.backend.put("c1", "claude");
        env.sessionModel.put("c1", "claude-sonnet-4-5");
        // OpenCode check failed completely, but chat is now on Claude -> must send there!
        env.completeLastRefresh(false, false);
        assertEquals(1, env.launches.size());
        assertEquals("claude", env.launches.get(0).backend);
        assertEquals("claude-sonnet-4-5", env.launches.get(0).model);
        assertEquals("accepted: it leaves the chat's saved list", 0, env.saved("c1").size());
    }

    @Test
    public void stopDeleteAndHangTimeoutEndCheckingCleanly() {
        // Stop
        FakeSendEnv stopEnv = new FakeSendEnv();
        stopEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Send note", null,
                null, null, false, false, false, false, false, null, null, true, false));
        assertTrue(stopEnv.gate.stop("c1"));
        assertTrue(stopEnv.scheduledTasks.get(0).cancelled);
        assertTrue(stopEnv.saved("c1").at(0).notSent);
        assertTrue(stopEnv.lastOfferRetry);
        stopEnv.becomeFresh();
        stopEnv.completeLastRefresh(true, true);
        assertTrue(stopEnv.launches.isEmpty());

        // Delete
        FakeSendEnv delEnv = new FakeSendEnv();
        delEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Hello", null,
                null, null, false, false, false, false, false, null, null, true, false));
        delEnv.chats.remove("c1");
        delEnv.gate.deleted("c1");
        assertTrue(delEnv.scheduledTasks.get(0).cancelled);
        delEnv.becomeFresh();
        delEnv.completeLastRefresh(true, true);
        assertTrue(delEnv.launches.isEmpty());

        // Hang / Watchdog timeout
        FakeSendEnv hangEnv = new FakeSendEnv();
        hangEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Stuck msg", null,
                null, Collections.singletonList("/x.log"),
                false, false, false, false, false, null, null, true, false));
        assertEquals(FreeModels.CHECK_TIMEOUT_MS, hangEnv.scheduledTasks.get(0).delayMs);
        hangEnv.scheduledTasks.get(0).task.run();
        assertFalse(hangEnv.gate.isChecking("c1"));
        FreeModels.SavedSend stuck = hangEnv.saved("c1").at(0);
        assertTrue(stuck.notSent);
        assertEquals(FreeModels.MSG_CHECK_TIMEOUT, stuck.reason);
        assertEquals(Collections.singletonList("/x.log"), stuck.linux);
        // Late callback after timeout must do nothing.
        hangEnv.becomeFresh();
        hangEnv.completeLastRefresh(true, true);
        assertTrue(hangEnv.launches.isEmpty());
    }

    @Test
    public void restartRetryDoesNotDuplicateBubbleAndEmptyOrFailedListIsNeverFresh() {
        // Stale non-empty liveIds + fresh catalogue, BUT live list refresh reported failure (liveOk=false).
        FakeSendEnv staleEnv = new FakeSendEnv();
        staleEnv.becomeFresh(); // Pretend old cached list & catalogue are sitting in memory
        staleEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Try me", null,
                null, null, false, false, false, false, false, null, null, true, false));
        // opencode models failed or returned empty -> must NOT launch stale model!
        staleEnv.completeLastRefresh(false, true);
        assertTrue(staleEnv.launches.isEmpty());
        assertTrue(staleEnv.saved("c1").at(0).notSent);
        assertTrue(staleEnv.lastOfferRetry);

        // "Try again" sends exactly what the chat still holds, with NO duplicate bubble, and succeeds when fresh.
        int bubblesBefore = staleEnv.userBubbles.size();
        assertTrue(staleEnv.gate.retry("c1") > 0);
        assertEquals(bubblesBefore, staleEnv.userBubbles.size());
        staleEnv.completeLastRefresh(true, true);
        assertEquals(1, staleEnv.launches.size());
        assertEquals(DEEPSEEK, staleEnv.launches.get(0).model);
        assertEquals(0, staleEnv.saved("c1").size());

        // Failed catalogue refresh (catOk=false) also refuses to launch stale cached catalogue.
        FakeSendEnv catFailEnv = new FakeSendEnv();
        catFailEnv.becomeFresh();
        catFailEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Try cat", null,
                null, null, false, false, false, false, false, null, null, true, false));
        catFailEnv.completeLastRefresh(true, false);
        assertTrue(catFailEnv.launches.isEmpty());
        assertTrue(catFailEnv.saved("c1").at(0).notSent);

        // User's own explicitly picked model still sends even if free list refresh failed.
        FakeSendEnv ownEnv = new FakeSendEnv();
        ownEnv.sessionUserPicked.put("c1", true);
        ownEnv.sessionModel.put("c1", "anthropic/claude-sonnet-4-5");
        ownEnv.gate.beginCheck("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.USER, "Own model", null,
                null, null, false, false, false, false, false, null, null, true, false));
        ownEnv.completeLastRefresh(false, false);
        assertEquals(1, ownEnv.launches.size());
        assertEquals("anthropic/claude-sonnet-4-5", ownEnv.launches.get(0).model);
    }

    // ------------------------------------------------------------------ review-final findings 2, 3, 4

    private static FreeModels.SendGate.QueuedSend user(String text, String prompt, List<String> linux) {
        return new FreeModels.SendGate.QueuedSend(FreeModels.SendGate.SenderKind.USER, text, prompt,
                null, linux, false, false, false, false, false, null, null, true, false);
    }

    private static FreeModels.SendGate.QueuedSend continueSend(String text, String prompt) {
        return new FreeModels.SendGate.QueuedSend(FreeModels.SendGate.SenderKind.CONTINUE, text, prompt,
                null, null, false, false, false, true, false, null, null, true, false);
    }

    @Test
    public void timeoutThenANewMessageThenTryAgainSendsWhatWaitedAndNothingResendsByItself() {
        FakeSendEnv env = new FakeSendEnv();
        env.gate.beginCheck("c1", user("First message", null, null));
        // the watchdog fires: nothing sticks
        assertEquals(FreeModels.CHECK_TIMEOUT_MS, env.scheduledTasks.get(0).delayMs);
        env.scheduledTasks.get(0).task.run();
        assertFalse(env.gate.isChecking("c1"));
        assertEquals(1, env.saved("c1").size());
        assertTrue(env.saved("c1").at(0).notSent);
        assertEquals(FreeModels.MSG_CHECK_TIMEOUT, env.saved("c1").at(0).reason);

        // a new message goes on its own: it never overwrites, clears or silently sends what waits
        env.becomeFresh();
        assertNull(env.sendDirect("c1", user("Second message", null, null)));
        assertEquals(1, env.launches.size());
        assertEquals(1, env.saved("c1").size());
        assertEquals("First message", env.saved("c1").at(0).text);
        assertTrue("Try again stays until it is sent", env.saved("c1").at(0).notSent);

        // "Try again" sends exactly the one that waited, with no second bubble
        int bubbles = env.userBubbles.size();
        env.sessionRunning.put("c1", false); // (its run ended)
        assertTrue(env.gate.retry("c1") > 0);
        assertEquals(bubbles, env.userBubbles.size());
        env.completeLastRefresh(true, true);
        assertEquals(2, env.launches.size());
        assertEquals("First message", env.launches.get(1).text);
        assertEquals(0, env.saved("c1").size());
    }

    @Test
    public void aRuleBetweenTwoMessagesSurvivesARestartAndTryAgainSendsBothWhole() {
        FakeSendEnv env = new FakeSendEnv();
        env.gate.beginCheck("c1", user("A", null, Collections.singletonList("/a.txt")));
        env.gate.enqueue("c1", new FreeModels.SendGate.QueuedSend(
                FreeModels.SendGate.SenderKind.RULE, "Rule line", "[MAYA_RULE] Check",
                null, null, false, true, false, false, false, null, null, true, false));
        env.gate.enqueue("c1", user("B", null, Collections.singletonList("/b.txt")));
        assertEquals(3, env.gate.queuedCount("c1"));
        assertEquals("only what a person sent is saved", 2, env.saved("c1").size());

        // Android restarts while the check is going on: nothing is sent by itself
        env.gate.deleted("c1");
        env.saved("c1").restarted();
        assertFalse(env.gate.isChecking("c1"));
        assertTrue(env.launches.isEmpty());
        assertEquals(2, env.saved("c1").size());
        assertEquals("A", env.saved("c1").at(0).text);
        assertEquals("B", env.saved("c1").at(1).text);
        assertEquals(Collections.singletonList("/a.txt"), env.saved("c1").at(0).linux);
        assertEquals(Collections.singletonList("/b.txt"), env.saved("c1").at(1).linux);
        assertTrue(env.saved("c1").at(0).notSent);
        assertTrue(env.saved("c1").at(1).notSent);
        assertEquals(FreeModels.MSG_CHECK_RESTARTED, env.saved("c1").at(0).reason);

        // "Try again": exactly these, in order, each whole, and no second bubble
        int bubbles = env.userBubbles.size();
        assertTrue(env.gate.retry("c1") > 0);
        assertEquals(bubbles, env.userBubbles.size());
        env.becomeFresh();
        env.completeLastRefresh(true, true);
        assertEquals(1, env.launches.size()); // A starts the chat; B's files can't go with a note
        assertEquals("A", env.launches.get(0).text);
        assertEquals(Collections.singletonList("/a.txt"), env.launches.get(0).linux);
        assertEquals(1, env.saved("c1").size());
        assertEquals("B", env.saved("c1").at(0).text);
        assertEquals(Collections.singletonList("/b.txt"), env.saved("c1").at(0).linux);
        assertTrue(env.saved("c1").at(0).notSent);
    }

    @Test
    public void continueKeepsItsExactPromptAcrossAFailedCheckAndARestart() {
        // an ordinary interruption: Continue's own prompt is built before it reaches the gate
        String ordinary = "(From Maya, not the user) Android closed Maya in the middle of your last task, and stopped "
                + "you with it. Check what is already done, then carry on from where you stopped.";
        FakeSendEnv env = new FakeSendEnv();
        env.gate.beginCheck("c1", continueSend("Continue", ordinary));
        env.completeLastRefresh(false, false); // the check fails
        assertTrue(env.launches.isEmpty());
        assertEquals(1, env.saved("c1").size());
        FreeModels.SavedSend saved = env.saved("c1").at(0);
        assertEquals(FreeModels.SendGate.SenderKind.CONTINUE, saved.kind);
        assertTrue(saved.resuming);
        assertEquals(ordinary, saved.prompt);
        assertTrue(saved.notSent);

        // the app restarts: the exact prompt is still there, and nothing is sent by itself
        env.saved("c1").restarted();
        assertEquals(ordinary, env.saved("c1").at(0).prompt);
        assertEquals(FreeModels.SendGate.SenderKind.CONTINUE, env.saved("c1").at(0).kind);
        assertTrue(env.saved("c1").at(0).resuming);

        // "Try again" sends that very Continue, with its instructions
        int bubbles = env.userBubbles.size();
        assertTrue(env.gate.retry("c1") > 0);
        assertEquals(bubbles, env.userBubbles.size());
        env.becomeFresh();
        env.completeLastRefresh(true, true);
        assertEquals(1, env.launches.size());
        LaunchRecord lr = env.launches.get(0);
        assertEquals(FreeModels.SendGate.SenderKind.CONTINUE, lr.kind);
        assertTrue(lr.resuming);
        assertEquals(ordinary, lr.prompt);
        assertEquals(0, env.saved("c1").size());

        // STOP_AFTER_ACTION: the same, with the continuation's own prompt
        FakeSendEnv stop = new FakeSendEnv();
        String stopPrompt = FreeModels.buildPromptWithContinuation(
                new FreeModels.ContinuationRecord(DEEPSEEK, "- Sent a message", "Share the photo"), true, "ignored");
        stop.gate.beginCheck("c1", continueSend("Continue", stopPrompt));
        stop.completeLastRefresh(false, false);
        stop.saved("c1").restarted();
        assertEquals(stopPrompt, stop.saved("c1").at(0).prompt);
        assertTrue(stop.gate.retry("c1") > 0);
        stop.becomeFresh();
        stop.completeLastRefresh(true, true);
        assertEquals(1, stop.launches.size());
        assertEquals(FreeModels.SendGate.SenderKind.CONTINUE, stop.launches.get(0).kind);
        assertTrue(stop.launches.get(0).resuming);
        assertEquals(stopPrompt, stop.launches.get(0).prompt);
    }

    @Test
    public void aSkillMessageFollowedByASecondOneKeepsBothPromptsAndNeitherMerges() {
        FakeSendEnv env = new FakeSendEnv();
        String skillPrompt = "[Skill: summarise] Read the file and summarise it.\n\nSummarise the report";
        env.gate.beginCheck("c1", user("Summarise the report", skillPrompt, null));
        env.gate.enqueue("c1", user("And then email it", null, null));
        assertEquals(2, env.gate.queuedCount("c1"));
        env.becomeFresh();
        env.completeLastRefresh(true, true);
        // the first starts the run with its skill instructions; the second takes the busy chat's way (a note),
        // and neither is merged into the other
        assertEquals(1, env.launches.size());
        assertEquals("Summarise the report", env.launches.get(0).text);
        assertEquals(skillPrompt, env.launches.get(0).prompt);
        assertEquals(0, env.saved("c1").size());
        assertEquals(Arrays.asList("Summarise the report", "And then email it"), env.userBubbles);
        assertEquals(Arrays.asList("replay:USER", "replay:USER", "drainEnd"),
                env.order.subList(env.order.indexOf("settled") + 1, env.order.size()));
    }

    // ------------------------------------------------------------------ review-final finding 1: owners of jobs

    private static FreeModels.SendGate.QueuedSend job(FreeModels.SendGate.SenderKind kind) {
        boolean rule = kind == FreeModels.SendGate.SenderKind.RULE;
        return new FreeModels.SendGate.QueuedSend(kind, rule ? "Rule line" : "Daily brief",
                rule ? "[MAYA_RULE] Check" : "[MAYA_SCHEDULED] Run", null, null, !rule, rule,
                false, false, false, null, null, true, false);
    }

    @Test
    public void aRuleAndAScheduledJobThatWaitOnACheckAreHeldUntilItPassesAndThenRun() {
        for (FreeModels.SendGate.SenderKind kind : new FreeModels.SendGate.SenderKind[]{
                FreeModels.SendGate.SenderKind.RULE, FreeModels.SendGate.SenderKind.SCHEDULED}) {
            FakeSendEnv env = new FakeSendEnv();
            env.gate.beginCheck("c1", job(kind));
            // its owner hears "not over" while the check is going on: its wake lock is held, and nothing has begun
            assertEquals(FreeModels.Busy.End.NOT_OVER, env.ownerEnd("c1", kind));
            assertTrue(env.launches.isEmpty());
            env.becomeFresh();
            env.completeLastRefresh(true, true);
            assertEquals(1, env.launches.size());
            assertEquals(kind, env.launches.get(0).kind);
            assertEquals(kind == FreeModels.SendGate.SenderKind.RULE ? "rule" : "1", env.launches.get(0).dev);
            // it really runs now: still not over until its run ends
            assertEquals(FreeModels.Busy.End.NOT_OVER, env.ownerEnd("c1", kind));
            env.sessionRunning.put("c1", false);
            assertEquals(FreeModels.Busy.End.OVER, env.ownerEnd("c1", kind));
            // the step from checking to running was one: nobody was told a chat that was neither
            assertEquals(0, env.toldDuringStep);
            assertEquals(Arrays.asList("checking", "settled", "replay:" + kind, "drainEnd"), env.order);
        }
    }

    @Test
    public void aRuleAndAScheduledJobWhoseCheckFailsEndAsFailedWithTheReasonNeverAsDone() {
        for (FreeModels.SendGate.SenderKind kind : new FreeModels.SendGate.SenderKind[]{
                FreeModels.SendGate.SenderKind.RULE, FreeModels.SendGate.SenderKind.SCHEDULED}) {
            FakeSendEnv env = new FakeSendEnv();
            env.gate.beginCheck("c1", job(kind));
            assertEquals(FreeModels.Busy.End.NOT_OVER, env.ownerEnd("c1", kind));
            env.completeLastRefresh(false, false);
            assertTrue(env.launches.isEmpty());
            // it never began: its owner hears that it failed, with why, and never that it is done
            assertEquals(FreeModels.Busy.End.FAILED, env.ownerEnd("c1", kind));
            assertEquals(FreeModels.MSG_CHECK_FAILED, env.gateFailures.get(kind.name()));
            assertTrue(env.nonUserErrors.contains(kind + ":" + FreeModels.MSG_CHECK_FAILED));
            assertEquals(0, env.toldDuringStep);
            // (its owner takes the reason once; then nothing is left to report)
            env.gateFailures.remove(kind.name());
            assertEquals(FreeModels.Busy.End.OVER, env.ownerEnd("c1", kind));
        }
    }

    @Test
    public void oneStepHoldsBackEveryListenerUntilItIsOver() {
        FreeModels.Busy.Step step = new FreeModels.Busy.Step();
        assertFalse(step.quiet());
        step.begin();
        assertTrue(step.quiet());
        step.end();
        assertFalse(step.quiet());
    }

    // ------------------------------------------------------------------ review-final findings 5 and 6: freshness

    @Test
    public void aFailedListCheckUntrustsTheFreeListForEveryDecisionUntilAGoodOneArrives() {
        FakeSendEnv env = new FakeSendEnv();
        env.becomeFresh();
        assertTrue(FreeModels.liveListTrusted());
        // a good list: an ordinary message goes straight through, with no check
        assertNull(env.sendDirect("c1", user("Before", null, null)));
        env.sessionRunning.put("c1", false);
        assertEquals(1, env.launches.size());
        try {
            // the ping fails: the ids are not trusted for any free-model decision any more, not only in the gate
            FreeModels.onLiveListResult(false);
            assertFalse(FreeModels.liveListTrusted());
            assertNotNull("a new message must not be approved from the old list",
                    env.sendDirect("c1", user("After the failed ping", null, null)));
            assertEquals(1, env.launches.size());
            assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, FreeModels.selectDefaultFreeModel(
                    env.snapshot, Collections.<String>emptyList(), Collections.<String>emptySet(),
                    Collections.<String>emptySet(), Collections.<String, Long>emptyMap(), env.now, false).stopKind);

            // the person's own picked model is not affected
            env.sessionUserPicked.put("c1", true);
            env.sessionModel.put("c1", "anthropic/claude-sonnet-4-5");
            assertNull(env.sendDirect("c1", user("On my own model", null, null)));
            assertEquals(2, env.launches.size());
            assertEquals("anthropic/claude-sonnet-4-5", env.launches.get(1).model);
        } finally {
            FreeModels.onLiveListResult(true); // (the static state other tests read)
        }
        // a good list makes them trusted again
        assertTrue(FreeModels.liveListTrusted());
        env.sessionUserPicked.put("c1", false);
        env.sessionModel.put("c1", "");
        env.sessionRunning.put("c1", false);
        assertNull(env.sendDirect("c1", user("After a good list", null, null)));
        assertEquals(DEEPSEEK, env.launches.get(2).model);
    }

    @Test
    public void aPongCountsOnlyForTheRequestItAnswersEvenWhenTheyArriveOutOfOrder() {
        final List<String> done = new ArrayList<>();
        final List<String> started = new ArrayList<>();
        final FreeModels.PingBook[] book = new FreeModels.PingBook[1];
        book[0] = new FreeModels.PingBook(() -> started.add(book[0].inFlight().id));
        FreeModels.PingBook.Request r1 = book[0].add(ok -> done.add("r1:" + ok));
        FreeModels.PingBook.Request r2 = book[0].add(ok -> done.add("r2:" + ok));
        // only one ping runs at a time: the second starts when the first has ended
        assertEquals(Collections.singletonList(r1.id), started);
        assertTrue(book[0].busy());
        // a pong that answers the second request can't answer the first
        assertFalse(book[0].pong(r2.id, true));
        assertTrue(done.isEmpty());
        // the first's own pong answers it, and only then does the second start
        assertTrue(book[0].pong(r1.id, true));
        assertEquals(Collections.singletonList("r1:true"), done);
        assertEquals(Arrays.asList(r1.id, r2.id), started);
        // the first's late pong can't answer the second
        assertFalse(book[0].pong(r1.id, true));
        assertEquals("only the first's own answer is there", Collections.singletonList("r1:true"), done);
        // pongs without an id are ignored because Helper.sync writes the current helper before every run
        assertFalse(book[0].pong("", false));
        assertEquals(Collections.singletonList("r1:true"), done);
        assertTrue(book[0].busy());
        // the second's own pong answers it cleanly
        assertTrue(book[0].pong(r2.id, false));
        assertEquals(Arrays.asList("r1:true", "r2:false"), done);
        assertFalse(book[0].busy());
        // a helper that ends without answering ends its own request, and nothing else
        FreeModels.PingBook.Request r3 = book[0].add(ok -> done.add("r3:" + ok));
        assertTrue(book[0].ended(r3));
        assertEquals(Arrays.asList("r1:true", "r2:false", "r3:false"), done);
        assertFalse(book[0].ended(r3));
    }

    // ------------------------------------------------------------------ review-final finding 7: leaving setup

    @Test
    public void leavingSetupCancelsAnInstallThatIsStillWaitingAndNoOtherAgentsWait() throws Exception {
        final ReentrantLock lock = new ReentrantLock();
        lock.lock(); // (another setup holds it)
        Account acc = Account.of("opencode");
        final AtomicBoolean got = new AtomicBoolean(true);
        final AtomicBoolean waited = new AtomicBoolean();
        Thread waiter = new Thread(() -> got.set(Account.acquireInstallLock(lock, 10_000L, 20L,
                acc::installWaitCancelled, System::currentTimeMillis, () -> waited.set(true))));
        waiter.start();
        try {
            Thread.sleep(80L);
            assertTrue("it is waiting for the other setup", waited.get());
            acc.cancelInstallWait(); // (the person left this agent's setup)
            waiter.join(2000L);
            assertFalse("its wait is given up at once, not when the other setup ends", got.get());
            // another agent's wait is its own
            assertFalse(Account.of("claude").installWaitCancelled());
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------------ Finding 2: fail-safe userPickedModel

    @Test
    public void copiedChatAutoOffAndTeamMemberNeverLeakAutoModelAsUserChoice() {
        long now = 5_000_000L;
        List<String> ids = Arrays.asList(DEEPSEEK, HY4, BIG_PICKLE);
        FreeModels.CatalogSnapshot fresh = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.VERIFIED_FRESH, catalogue(), now - 1000L);
        FreeModels.CatalogSnapshot stale = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.STALE, catalogue(), now - FreeModels.CATALOGUE_MAX_AGE_MS - 1);
        FreeModels.CatalogSnapshot missing = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.MISSING_OR_UNREADABLE,
                Collections.<FreeModels.CatalogEntry>emptyList(), 0L);

        assertTrue(FreeModels.isFreeModelAllowed(fresh, ids, DEEPSEEK, false));
        assertFalse(FreeModels.isFreeModelAllowed(fresh, ids, BIG_PICKLE, false));
        assertTrue(FreeModels.isFreeModelAllowed(fresh, ids, BIG_PICKLE, true));
        assertEquals(Arrays.asList(DEEPSEEK, HY4), FreeModels.allowedFreeModels(fresh, ids, false));
        assertEquals(Arrays.asList(DEEPSEEK, HY4, BIG_PICKLE), FreeModels.allowedFreeModels(fresh, ids, true));
        assertFalse(FreeModels.isFreeModelAllowed(stale, ids, DEEPSEEK, true));
        assertTrue(FreeModels.allowedFreeModels(stale, ids, true).isEmpty());
        assertFalse(FreeModels.isVerifiedFreeFresh(stale, ids, DEEPSEEK));
        assertTrue(FreeModels.allowedFreeModels(missing, ids, true).isEmpty());

        FreeModels.FailureDecision staleBusy = FreeModels.decideAfterFailure(
                false, false, "HTTP 503", DEEPSEEK, Collections.singleton(DEEPSEEK), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                stale, ids, now, false, false, "");
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, staleBusy.action);
        assertNull(staleBusy.nextModel);

        // Old chat / missing mark fails safe: userPickedModel defaults to false (isAutoAssigned == true).
        Sessions.Session ses = new Sessions.Session("s1", "opencode");
        ses.model = DEEPSEEK;
        assertFalse(ses.userPickedModel);
        assertTrue(FreeModels.isAutoAssigned(ses));

        // Explicit hand pick sets userPickedModel = true.
        ses.userPickedModel = true;
        assertFalse(FreeModels.isAutoAssigned(ses));

        // Auto chat ignores even a non-empty agentDefault("opencode").
        FakeSendEnv autoEnv = new FakeSendEnv();
        autoEnv.sessionAuto.put("c1", true);
        autoEnv.sessionModel.put("c1", DEEPSEEK);
        autoEnv.sessionUserPicked.put("c1", false);
        autoEnv.agentDefault = "anthropic/paid-default";
        FreeModels.Selection autoSel = autoEnv.resolve("c1");
        assertFalse(autoSel.allowed());
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, autoSel.stopKind);

        // Copied chat / Auto switched off without userPickedModel stays checked against gatekeeper.
        autoEnv.sessionAuto.put("c1", false);
        autoEnv.agentDefault = "";
        FreeModels.Selection copiedSel = autoEnv.resolve("c1");
        assertFalse(copiedSel.allowed());
        assertEquals(FreeModels.StopKind.LIST_UNAVAILABLE, copiedSel.stopKind);

        // Team member without hand pick fails safe to false.
        Team.Member m = new Team.Member();
        m.id = "m1";
        m.name = "Builder";
        m.agent = "opencode";
        m.model = DEEPSEEK;
        assertFalse(m.userPickedModel);
    }

    @Test
    public void teamEditorPickChangeAgentLeaderEditAndAddedMemberPreserveMark() {
        // 1. Pick in team editor and save through mergeEditedMember.
        Team was = new Team();
        Team.Member wasM = was.add("Builder", "opencode", "", "Build", false, true);
        Team out = new Team();
        Team.Member outM = out.add("Builder", "opencode", "", "Build", false, true);
        outM.id = wasM.id;
        Team edited = new Team();
        Team.Member edM = edited.add("Builder", "opencode", "", "Build", false, true);
        edM.id = wasM.id;
        Team.setMemberModel(edM, "opencode/custom-paid");
        assertTrue(edM.userPickedModel);
        assertTrue(edM.userPickedModelKnown);
        Team.mergeEditedMember(out, was, edM);
        assertEquals("opencode/custom-paid", outM.model);
        assertTrue(outM.userPickedModel);
        assertTrue(outM.userPickedModelKnown);

        // 2. Pick then change agent clears model and mark (explicitly false, known=true).
        Team.Member wasPicked = new Team().add("Builder", "opencode", "opencode/custom-paid", "Build", true, true);
        Team was2 = new Team();
        was2.members.add(wasPicked);
        Team out2 = new Team();
        Team.Member outPicked = out2.add("Builder", "opencode", "opencode/custom-paid", "Build", true, true);
        outPicked.id = wasPicked.id;
        Team.Member edPicked = new Team().add("Builder", "opencode", "opencode/custom-paid", "Build", true, true);
        edPicked.id = wasPicked.id;
        Team.setMemberModel(edPicked, "opencode/other-paid");
        Team.setMemberAgent(edPicked, "claude");
        assertEquals("", edPicked.model);
        assertFalse(edPicked.userPickedModel);
        assertTrue(edPicked.userPickedModelKnown);
        Team.mergeEditedMember(out2, was2, edPicked);
        assertEquals("claude", outPicked.agent);
        assertEquals("", outPicked.model);
        assertFalse(outPicked.userPickedModel);
        assertTrue(outPicked.userPickedModelKnown);

        // 3. Leader's edit after a person's pick leaves member unmarked (false, known=true),
        //    and renaming without touching the model keeps the leader's model and mark.
        Team was3 = new Team();
        Team.Member was3M = was3.add("Checker", "opencode", DEEPSEEK, "Check", true, true);
        Team out3 = new Team();
        Team.Member out3M = out3.add("Checker", "opencode", HY4, "Check", false, true); // leader changed while sheet open
        out3M.id = was3M.id;
        Team.Member ed3M = new Team().add("Reviewer", "opencode", DEEPSEEK, "Check", true, true); // user renamed only
        ed3M.id = was3M.id;
        Team.mergeEditedMember(out3, was3, ed3M);
        assertEquals("Reviewer", out3M.name);
        assertEquals(HY4, out3M.model);
        assertFalse(out3M.userPickedModel);
        assertTrue(out3M.userPickedModelKnown);

        // 4. Re-picking the exact same model string that the leader set marks it as user-picked.
        Team was4 = new Team();
        Team.Member was4M = was4.add("Helper", "opencode", DEEPSEEK, "Help", false, true);
        Team out4 = new Team();
        Team.Member out4M = out4.add("Helper", "opencode", DEEPSEEK, "Help", false, true);
        out4M.id = was4M.id;
        Team.Member ed4M = new Team().add("Helper", "opencode", DEEPSEEK, "Help", false, true);
        ed4M.id = was4M.id;
        Team.setMemberModel(ed4M, DEEPSEEK);
        Team.mergeEditedMember(out4, was4, ed4M);
        assertTrue(out4M.userPickedModel);
        assertTrue(out4M.userPickedModelKnown);

        // 5. Member added by the person carries its hand-pick mark through mergeEditedMember.
        Team.Member added = new Team().add("Scout", "opencode", "anthropic/claude-sonnet-4-5", "Find", false, false);
        added.id = "new1";
        Team.setMemberModel(added, "anthropic/claude-sonnet-4-5");
        Team.mergeEditedMember(out, was, added);
        Team.Member mergedAdded = out.members.get(out.members.size() - 1);
        assertEquals("Scout", mergedAdded.name);
        assertEquals("anthropic/claude-sonnet-4-5", mergedAdded.model);
        assertTrue(mergedAdded.userPickedModel);
        assertTrue(mergedAdded.userPickedModelKnown);
    }

    @Test
    public void legacyUnmarkedModelsAndOneTimeSwapNotice() {
        long now = 5_000_000L;
        List<String> ids = Arrays.asList(DEEPSEEK, HY4);
        FreeModels.CatalogSnapshot fresh = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.VERIFIED_FRESH, catalogue(), now - 1000L);
        FreeModels.CatalogSnapshot missing = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.MISSING_OR_UNREADABLE,
                Collections.<FreeModels.CatalogEntry>emptyList(), 0L);

        // Old chat without mark, NOT on Auto, own-account model (not opencode/) -> treated as user's pick.
        Sessions.Session legacyOwn = new Sessions.Session("old1", "opencode");
        legacyOwn.model = "@openrouter/anthropic/claude-sonnet-4";
        legacyOwn.userPickedModelKnown = false;
        legacyOwn.userPickedModel = false;
        assertTrue(FreeModels.isLegacyUserAccountModel(false, false, false, legacyOwn.model));
        assertEquals(legacyOwn.model, FreeModels.effectiveUserModelForRun(legacyOwn));
        assertFalse(FreeModels.isAutoAssigned(legacyOwn));
        FreeModels.Selection ownSel = FreeModels.resolveForOpenCode(
                FreeModels.effectiveUserModelForRun(legacyOwn), "", missing, Collections.<String>emptyList(),
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertTrue(ownSel.allowed());
        assertTrue(ownSel.isUserChoice);
        assertEquals(legacyOwn.model, ownSel.model);
        assertNull(FreeModels.takeModelSwapNotice(legacyOwn, ownSel));

        // Same model, BUT mark explicitly saved as false -> NOT legacy, goes through free check!
        Sessions.Session markedFalse = new Sessions.Session("mf1", "opencode");
        markedFalse.model = "@openrouter/anthropic/claude-sonnet-4";
        markedFalse.userPickedModelKnown = true;
        markedFalse.userPickedModel = false;
        assertFalse(FreeModels.isLegacyUserAccountModel(false, false, true, markedFalse.model));
        assertEquals("", FreeModels.effectiveUserModelForRun(markedFalse));
        assertTrue(FreeModels.isAutoAssigned(markedFalse));
        FreeModels.Selection mfSel = FreeModels.resolveForOpenCode(
                FreeModels.effectiveUserModelForRun(markedFalse), "", fresh, ids,
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertTrue(mfSel.allowed());
        assertEquals(DEEPSEEK, mfSel.model);
        String mfNote = FreeModels.takeModelSwapNotice(markedFalse, mfSel);
        assertNotNull(mfNote);
        assertTrue(mfNote.contains("wasn't picked by you"));
        assertNull("Repeated swap must post only one note", FreeModels.takeModelSwapNotice(markedFalse, mfSel));

        // Old chat without mark with an opencode/ free model that IS still approved -> no swap, no note.
        Sessions.Session legacyApproved = new Sessions.Session("old2", "opencode");
        legacyApproved.model = DEEPSEEK;
        legacyApproved.userPickedModelKnown = false;
        legacyApproved.userPickedModel = false;
        assertEquals("", FreeModels.effectiveUserModelForRun(legacyApproved));
        FreeModels.Selection appSel = FreeModels.resolveForOpenCode(
                FreeModels.effectiveUserModelForRun(legacyApproved), "", fresh, ids,
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertEquals(DEEPSEEK, appSel.model);
        assertNull(FreeModels.takeModelSwapNotice(legacyApproved, appSel));

        // Old chat without mark with an opencode/ model that is NOT approved -> swapped with ONE plain note.
        Sessions.Session legacyRemoved = new Sessions.Session("old3", "opencode");
        legacyRemoved.model = "opencode/retired-free-model";
        legacyRemoved.userPickedModelKnown = false;
        legacyRemoved.userPickedModel = false;
        FreeModels.Selection swapSel = FreeModels.resolveForOpenCode(
                FreeModels.effectiveUserModelForRun(legacyRemoved), "", fresh, ids,
                Collections.<String>emptySet(), Collections.<String>emptySet(),
                Collections.<String, Long>emptyMap(), now, false);
        assertEquals(DEEPSEEK, swapSel.model);
        String firstNote = FreeModels.takeModelSwapNotice(legacyRemoved, swapSel);
        assertNotNull(firstNote);
        assertTrue(firstNote.contains("Using "));
        assertTrue(firstNote.contains("instead of "));
        assertTrue(firstNote.contains("approved free model"));
        assertNull("Second message with same swap must NOT repeat the note",
                FreeModels.takeModelSwapNotice(legacyRemoved, swapSel));

        // If the swap target changes later, a new single note is emitted.
        FreeModels.Selection nextSwapSel = new FreeModels.Selection(HY4, false, true, false,
                FreeModels.StopKind.NONE, "");
        assertNotNull(FreeModels.takeModelSwapNotice(legacyRemoved, nextSwapSel));
        assertNull(FreeModels.takeModelSwapNotice(legacyRemoved, nextSwapSel));
    }

    @Test
    public void proactiveRefreshTriggersBeforeDayOldAndParserSkipsOtherProviders() {
        long now = 100_000_000L;
        List<String> ids = Arrays.asList(DEEPSEEK, HY4);
        FreeModels.CatalogSnapshot recent = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.VERIFIED_FRESH, catalogue(), now - 60_000L);
        assertFalse(FreeModels.shouldRefreshEarly(recent, ids, now));

        FreeModels.CatalogSnapshot aging = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.VERIFIED_FRESH, catalogue(),
                now - FreeModels.CATALOGUE_PROACTIVE_AGE_MS);
        assertTrue(FreeModels.shouldRefreshEarly(aging, ids, now));
        assertTrue(FreeModels.shouldRefreshEarly(recent, Collections.<String>emptyList(), now));

        String multiProvider = "{"
                + "\"other_provider\":{\"models\":{\"m1\":{\"name\":\"X\",\"nested\":[1,2,{\"a\":\"b\"}]}}},"
                + "\"opencode\":{\"models\":{\"deepseek-v4.1-flash-free\":{"
                + "\"name\":\"DeepSeek V4.1 Flash Free\","
                + "\"cost\":{\"input\":0,\"output\":0},"
                + "\"modalities\":{\"input\":[\"text\",\"image\"]},"
                + "\"tool_call\":true}}},"
                + "\"third\":{\"flag\":true}}";
        List<FreeModels.CatalogEntry> parsed = FreeModels.parseCatalogueJson(multiProvider);
        assertEquals(1, parsed.size());
        assertEquals(DEEPSEEK, parsed.get(0).id);
        assertTrue(parsed.get(0).free);
        assertTrue(parsed.get(0).seesImages);
        assertTrue(parsed.get(0).usesTools);
    }

    // ------------------------------------------------------------------ Finding 3: continuation

    @Test
    public void continuationPreservesDoneWorkForResumeAndNewMessage() {
        FreeModels.ContinuationRecord rec = new FreeModels.ContinuationRecord(
                DEEPSEEK, "- Sent WhatsApp message", "Share photo and send message");
        assertTrue(rec.present());

        String resumed = FreeModels.buildPromptWithContinuation(rec, true, "ignored");
        assertTrue(resumed.contains("Sent WhatsApp message"));
        assertTrue(resumed.contains("Do NOT repeat"));
        assertTrue(resumed.contains("Share photo and send message"));

        String newMsg = FreeModels.buildPromptWithContinuation(rec, false, "Only save it to Keep now");
        assertTrue(newMsg.contains("Sent WhatsApp message"));
        assertTrue(newMsg.contains("Do NOT repeat"));
        assertTrue(newMsg.contains("Only save it to Keep now"));
        assertFalse(newMsg.contains("Share photo and send message"));

        assertEquals("plain", FreeModels.buildPromptWithContinuation(null, false, "plain"));
    }

    // ------------------------------------------------------------------ Finding 4: team / team_change / execute

    @Test
    public void teamAndExecuteAlwaysCountAsActions() {
        assertTrue(FreeModels.isSideEffectTool("mcp__phone__team"));
        assertTrue(FreeModels.isSideEffectTool("mcp__phone__team_change"));
        assertTrue(FreeModels.isSideEffectTool("execute"));
        assertTrue(FreeModels.isSideEffectTool("Task"));
        assertTrue(FreeModels.isSideEffectTool("Agent"));

        FreeModels.recordRun("chat_t4", new FreeModels.RunState(
                DEEPSEEK, false, "Coordinate team", "", "0", "", false, "", false,
                Collections.singleton(DEEPSEEK), 0));
        FreeModels.recordToolCall("chat_t4", "mcp__phone__team", "Messaged Builder");
        FreeModels.recordToolCall("chat_t4", "mcp__phone__team", "Messaged Builder");
        assertTrue(FreeModels.hadAction("chat_t4"));
        assertEquals("- Messaged Builder", FreeModels.actionSummary("chat_t4"));
        FreeModels.clearChat("chat_t4");

        FreeModels.recordRun("chat_exec", new FreeModels.RunState(
                DEEPSEEK, false, "Run code", "", "0", "", false, "", false,
                Collections.singleton(DEEPSEEK), 0));
        FreeModels.recordToolCall("chat_exec", "execute", "Ran execute tool");
        assertTrue(FreeModels.hadAction("chat_exec"));
        assertTrue(FreeModels.actionSummary("chat_exec").contains("execute"));
        FreeModels.clearChat("chat_exec");
    }

    // ------------------------------------------------------------------ Finding 5: atomic Wi-Fi cancel race

    private static final class FakeProcess implements Linux.ProcessLike {
        final AtomicBoolean killed = new AtomicBoolean();
        final CountDownLatch exited = new CountDownLatch(1);
        final AtomicInteger waitCalls = new AtomicInteger();

        @Override
        public boolean waitFor(long timeoutMs) throws InterruptedException {
            waitCalls.incrementAndGet();
            return exited.await(timeoutMs, TimeUnit.MILLISECONDS);
        }

        @Override
        public void kill() {
            killed.set(true);
            exited.countDown();
        }
    }

    @Test
    public void cancelBeforePublishKillsProcessImmediately() {
        Linux.ProcessHolder holder = new Linux.ProcessHolder();
        FakeProcess proc = new FakeProcess();
        holder.cancelAndKill();
        assertFalse(holder.publishOrKill(proc));
        assertTrue(proc.killed.get());
    }

    @Test
    public void awaitCancellableKillsPromptlyDuringWait() throws Exception {
        final AtomicBoolean cancelled = new AtomicBoolean();
        Linux.ProcessHolder holder = new Linux.ProcessHolder();
        FakeProcess proc = new FakeProcess();
        AtomicLong clock = new AtomicLong(1000L);

        Thread pauser = new Thread(() -> {
            try {
                Thread.sleep(40L);
            } catch (InterruptedException ignored) {
            }
            cancelled.set(true);
            holder.cancelAndKill();
        });
        pauser.start();

        long start = System.currentTimeMillis();
        try {
            Linux.awaitCancellable(proc, 60_000L, 25L, cancelled::get, holder, clock::get);
            fail("Expected IOException(Cancelled)");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("Cancelled"));
        }
        long elapsed = System.currentTimeMillis() - start;
        pauser.join(1000L);
        assertTrue(proc.killed.get());
        assertTrue("Expected prompt cancel, took " + elapsed + "ms", elapsed < 2000L);
    }

    @Test
    public void concurrentPublishAndCancelNeverEscapes() throws Exception {
        for (int i = 0; i < 500; i++) {
            final Linux.ProcessHolder holder = new Linux.ProcessHolder();
            final FakeProcess proc = new FakeProcess();
            final CountDownLatch go = new CountDownLatch(1);
            final AtomicBoolean published = new AtomicBoolean();
            Thread t1 = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException ignored) {
                }
                published.set(holder.publishOrKill(proc));
            });
            Thread t2 = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException ignored) {
                }
                holder.cancelAndKill();
            });
            t1.start();
            t2.start();
            go.countDown();
            t1.join();
            t2.join();
            assertTrue("Process escaped cancel race on iteration " + i, proc.killed.get());
        }
    }

    // ------------------------------------------------------------------ Finding 6 & 9: READY & reverify

    @Test
    public void expectedFilesMustAllExistForReadyAndStartWaitsForReverify() {
        assertTrue(EarlyDownload.hasExpectedFiles(true, true, true));
        assertFalse(EarlyDownload.hasExpectedFiles(false, true, true));
        assertFalse(EarlyDownload.hasExpectedFiles(true, false, true));
        assertFalse(EarlyDownload.hasExpectedFiles(true, true, false));

        assertEquals(EarlyDownload.StartAction.READY,
                EarlyDownload.decideStartAction(true, false, false, false));
        assertEquals(EarlyDownload.StartAction.WAIT_FOR_REVERIFY,
                EarlyDownload.decideStartAction(false, true, false, false));
        assertEquals(EarlyDownload.StartAction.WAIT_FOR_REVERIFY,
                EarlyDownload.decideStartAction(false, false, false, true));
        assertEquals(EarlyDownload.StartAction.ALREADY_RUNNING,
                EarlyDownload.decideStartAction(false, false, true, false));
        assertEquals(EarlyDownload.StartAction.RUN_DOWNLOAD,
                EarlyDownload.decideStartAction(false, false, false, false));
    }

    // ------------------------------------------------------------------ Finding 7 & 10: bounded 416, deadline, progress-aware lock

    private static final class MemoryPartialStore implements Linux.PartialStore {
        byte[] data = new byte[0];
        int resets;

        @Override
        public long existingBytes() {
            return data.length;
        }

        @Override
        public void reset() {
            data = new byte[0];
            resets++;
        }

        @Override
        public OutputStream open(boolean append) {
            final ByteArrayOutputStream start = new ByteArrayOutputStream();
            if (append && data.length > 0) start.write(data, 0, data.length);
            return new OutputStream() {
                @Override
                public void write(int b) {
                    start.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) {
                    start.write(b, off, len);
                }

                @Override
                public void close() {
                    data = start.toByteArray();
                }
            };
        }
    }

    @Test
    public void repeatedHttp416StopsAtBoundWithoutRecursion() throws Exception {
        MemoryPartialStore store = new MemoryPartialStore();
        store.data = new byte[]{1, 2, 3};
        final AtomicInteger attempts = new AtomicInteger();
        Linux.HttpFetcher always416 = (url, range, cMs, rMs) -> {
            attempts.incrementAndGet();
            return new Linux.HttpResponse() {
                @Override public int code() { return 416; }
                @Override public long contentLength() { return 0; }
                @Override public InputStream stream() { return new ByteArrayInputStream(new byte[0]); }
                @Override public void close() {}
            };
        };
        try {
            Linux.downloadResumableLoop("https://example/test", always416, store, null,
                    () -> false, () -> 1000L, 60_000L, Linux.MAX_416_RETRIES);
            fail("Expected IOException for repeated 416");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("416"));
        }
        assertEquals(Linux.MAX_416_RETRIES + 1, attempts.get());
        assertEquals(Linux.MAX_416_RETRIES + 1, store.resets);
    }

    @Test
    public void downloadDeadlineStopsTricklingPeer() {
        final AtomicLong clock = new AtomicLong(0L);
        MemoryPartialStore store = new MemoryPartialStore();
        Linux.HttpFetcher trickler = (url, range, cMs, rMs) -> new Linux.HttpResponse() {
            @Override public int code() { return 200; }
            @Override public long contentLength() { return 100; }
            @Override
            public InputStream stream() {
                return new InputStream() {
                    @Override public int read() { clock.addAndGet(500L); return 'a'; }
                    @Override public int read(byte[] b, int off, int len) {
                        clock.addAndGet(500L);
                        b[off] = 'a';
                        return 1;
                    }
                };
            }
            @Override public void close() {}
        };
        try {
            Linux.downloadResumableLoop("https://example/slow", trickler, store, null,
                    () -> false, clock::get, 1000L, 2);
            fail("Expected timeout IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().toLowerCase().contains("timed out"));
        }
    }

    @Test
    public void http416ResetsThenRecoversAndHttp206Appends() throws Exception {
        MemoryPartialStore store = new MemoryPartialStore();
        store.data = "ABC".getBytes(StandardCharsets.UTF_8);
        final AtomicInteger call = new AtomicInteger();
        Linux.HttpFetcher fetcher = (url, range, cMs, rMs) -> {
            int idx = call.incrementAndGet();
            if (idx == 1) {
                assertEquals("bytes=3-", range);
                return new Linux.HttpResponse() {
                    @Override public int code() { return 416; }
                    @Override public long contentLength() { return 0; }
                    @Override public InputStream stream() { return new ByteArrayInputStream(new byte[0]); }
                    @Override public void close() {}
                };
            }
            assertNull(range);
            final byte[] body = "HELLO".getBytes(StandardCharsets.UTF_8);
            return new Linux.HttpResponse() {
                @Override public int code() { return 200; }
                @Override public long contentLength() { return body.length; }
                @Override public InputStream stream() { return new ByteArrayInputStream(body); }
                @Override public void close() {}
            };
        };
        Linux.downloadResumableLoop("https://example/ok", fetcher, store, null,
                () -> false, () -> 1000L, 60_000L, 2);
        assertEquals("HELLO", new String(store.data, StandardCharsets.UTF_8));
        assertEquals(2, call.get());

        final byte[] more = "!".getBytes(StandardCharsets.UTF_8);
        Linux.HttpFetcher appendFetcher = (url, range, cMs, rMs) -> {
            assertEquals("bytes=5-", range);
            return new Linux.HttpResponse() {
                @Override public int code() { return 206; }
                @Override public long contentLength() { return more.length; }
                @Override public InputStream stream() { return new ByteArrayInputStream(more); }
                @Override public void close() {}
            };
        };
        Linux.downloadResumableLoop("https://example/ok", appendFetcher, store, null,
                () -> false, () -> 1000L, 60_000L, 2);
        assertEquals("HELLO!", new String(store.data, StandardCharsets.UTF_8));
    }

    @Test
    public void waitingInstallLockReportsReasonCancelsAndFollowsStepProgress() throws Exception {
        final ReentrantLock lock = new ReentrantLock();
        lock.lock();
        final AtomicBoolean waited = new AtomicBoolean();
        final AtomicBoolean cancelled = new AtomicBoolean();

        Thread canceler = new Thread(() -> {
            try {
                Thread.sleep(40L);
            } catch (InterruptedException ignored) {
            }
            cancelled.set(true);
        });
        canceler.start();

        final AtomicBoolean acquired = new AtomicBoolean(true);
        Thread waiter = new Thread(() -> acquired.set(Account.acquireInstallLock(
                lock, 10_000L, 20L, cancelled::get, System::currentTimeMillis, () -> waited.set(true))));
        waiter.start();
        waiter.join(2000L);
        canceler.join(1000L);
        assertTrue(waited.get());
        assertFalse(acquired.get());

        // Bounded step keeps waiter alive past idle window; stalls after step deadline + idle window.
        assertEquals(1_000L, Account.effectiveInstallLockProgress(1_000L, 500L, 2_000L));
        assertEquals(2_000L, Account.effectiveInstallLockProgress(2_500L, 500L, 2_000L));
        assertEquals(2_600L, Account.effectiveInstallLockProgress(2_700L, 2_600L, 2_000L));

        final AtomicLong fakeClock = new AtomicLong(0L);
        final AtomicLong progress = new AtomicLong(0L);
        final AtomicBoolean timedOutAcquired = new AtomicBoolean(true);
        Thread progressWaiter = new Thread(() -> timedOutAcquired.set(Account.acquireInstallLock(
                lock, 50L, 10L, () -> false,
                () -> {
                    long t = fakeClock.addAndGet(30L);
                    return t;
                },
                () -> Account.effectiveInstallLockProgress(fakeClock.get(), progress.get(), 150L),
                null)));
        progressWaiter.start();
        progressWaiter.join(2000L);
        assertFalse(timedOutAcquired.get());
        // Must have stayed alive past the 50 ms idle timeout until after the 150 ms step deadline.
        assertTrue("Expected wait past step deadline + idle timeout, got " + fakeClock.get(),
                fakeClock.get() >= 200L);
        lock.unlock();
    }

    // ------------------------------------------------------------------ review-final2: points 1-5 production-path tests

    @Test
    public void crashAtEveryStepBetweenWritingMessageAndAcceptedStart() {
        // 1. Atomic bubble + WAITING saved send in one save (never one without the other).
        final List<String> diskSnapshots = new ArrayList<>();
        final List<String> pendingLaunchCallbacks = new ArrayList<>();
        final List<Runnable> pendingFlush = new ArrayList<>();
        final List<String> launched = new ArrayList<>();
        final SavedList disk = new SavedList();
        final FreeModels.SendGate.Replay replay = new FreeModels.SendGate.Replay() {
            @Override
            public FreeModels.Selection resolveNow(String chatId) {
                return new FreeModels.Selection(DEEPSEEK, false, true, false, FreeModels.StopKind.NONE, "");
            }

            @Override
            public void onChecking(String chatId, String status) {
            }

            @Override
            public void onCheckSettled(String chatId) {
            }

            @Override
            public void onDrainEnd(String chatId) {
                diskSnapshots.add("drainEnd");
            }

            @Override
            public void onQueuedUserBubbleAndSave(String chatId, FreeModels.SendGate.QueuedSend item,
                                                  List<FreeModels.SavedSend> sends) {
                // Single save writes BOTH bubble and WAITING send together.
                disk.sends.clear();
                disk.sends.addAll(sends);
                diskSnapshots.add("bubble+waiting:" + FreeModels.encodeSavedSends(sends));
            }

            @Override
            public void saveSendsAndWait(String chatId, List<FreeModels.SavedSend> sends,
                                         java.util.function.Consumer<Boolean> onDone) {
                disk.sends.clear();
                disk.sends.addAll(sends);
                diskSnapshots.add("starting:" + FreeModels.encodeSavedSends(sends));
                pendingFlush.add(() -> onDone.accept(true));
            }

            @Override
            public FreeModels.SendGate.PreparedSend prepareLaunch(String chatId, FreeModels.SendGate.QueuedSend item) {
                return FreeModels.SendGate.PreparedSend.launch(() -> {
                    launched.add(item.text);
                    diskSnapshots.add("launched:" + item.text);
                    return null;
                });
            }

            @Override
            public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) {
                return null;
            }

            @Override
            public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                                     String error, boolean offerRetry) {
                pendingLaunchCallbacks.add("failed:" + error);
            }

            @Override
            public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item, String error) {
            }
        };
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return disk.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        disk.sends.clear();
                        if (sends != null) disk.sends.addAll(sends);
                        diskSnapshots.add("save:" + FreeModels.encodeSavedSends(sends));
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                replay
        );

        gate.beginCheck("c1", user("Important message", null, Collections.singletonList("/f.txt")));
        // Step A: killed right after atomic bubble+WAITING save -> restart gives NOT_SENT (restarted).
        assertEquals(1, diskSnapshots.size());
        assertTrue(diskSnapshots.get(0).startsWith("bubble+waiting:"));
        assertEquals(FreeModels.SendState.WAITING, disk.at(0).state);
        List<FreeModels.SavedSend> afterStepA = FreeModels.SavedSend.afterRestart(
                FreeModels.decodeSavedSends(FreeModels.encodeSavedSends(disk.sends)));
        assertEquals(FreeModels.SendState.NOT_SENT, afterStepA.get(0).state);
        assertTrue(afterStepA.get(0).notSent);
        assertEquals(FreeModels.MSG_CHECK_RESTARTED, afterStepA.get(0).reason);

        // Step B: check passes, STARTING is persisted on disk BEFORE launch (launcher has NOT run yet!).
        cbs.get(0).done(true, true);
        assertTrue("Launcher must wait until STARTING is synced on disk", launched.isEmpty());
        assertTrue("Gate stays busy while flushing STARTING to disk", gate.isChecking("c1"));
        assertEquals(FreeModels.SendState.STARTING, disk.at(0).state);

        // Killed while STARTING is on disk (before launch, or after launch before accept):
        // restart marks UNCERTAIN, never NOT_SENT, never auto-resent!
        List<FreeModels.SavedSend> afterStepB = FreeModels.SavedSend.afterRestart(
                FreeModels.decodeSavedSends(FreeModels.encodeSavedSends(disk.sends)));
        assertEquals(FreeModels.SendState.UNCERTAIN, afterStepB.get(0).state);
        assertFalse("UNCERTAIN must never be called notSent", afterStepB.get(0).notSent);
        assertEquals(FreeModels.MSG_CHECK_UNCERTAIN, afterStepB.get(0).reason);
        FreeModels.CardState uncertainCard = FreeModels.CardState.choose(
                false, false, true, false, afterStepB, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_UNCERTAIN, uncertainCard.kind);
        assertEquals(FreeModels.MSG_CHECK_UNCERTAIN, uncertainCard.body);
        assertFalse(uncertainCard.showDismiss);

        // Step C: disk flush finishes -> launcher runs -> accepted removes entry from disk.
        assertEquals(1, pendingFlush.size());
        pendingFlush.get(0).run();
        assertEquals(Collections.singletonList("Important message"), launched);
        assertEquals(0, disk.size());
        assertFalse(gate.isChecking("c1"));
        assertTrue(pendingLaunchCallbacks.isEmpty());
        assertEquals("drainEnd", diskSnapshots.get(diskSnapshots.size() - 1));
    }

    @Test
    public void launchOrderNeverLaunchesWhenStartingSaveFailsAndRefusesToNotSent() {
        final List<String> log = new ArrayList<>();
        FreeModels.SendGate.QueuedSend q = user("Hello", null, null);
        FreeModels.SendGate.PreparedSend prepared = FreeModels.SendGate.PreparedSend.launch(() -> {
            log.add("launch");
            return null;
        });
        FreeModels.SendGate.LaunchOrder.execute("c1", q, prepared,
                new FreeModels.SendGate.LaunchOrder.Host() {
                    @Override public boolean isStillActive() { return true; }
                    @Override public void persistStarting(String chatId, String sendId,
                                                          java.util.function.Consumer<Boolean> onSaved) {
                        log.add("persistStarting:fail");
                        onSaved.accept(false);
                    }
                    @Override public void accept(String chatId, String sendId) { log.add("accept"); }
                    @Override public void refuse(String chatId, String sendId, String reason) {
                        log.add("refuse:" + reason);
                    }
                },
                err -> log.add("done:" + err));
        assertEquals(Arrays.asList("persistStarting:fail", "refuse:" + FreeModels.MSG_SAVE_FAILED,
                "done:" + FreeModels.MSG_SAVE_FAILED), log);
    }

    @Test
    public void stopAfterActionContinueSurvivesFailedCheckDismissNewMessageAndRestart() {
        FreeModels.ContinuationRecord cont = new FreeModels.ContinuationRecord(
                DEEPSEEK, "- Sent WhatsApp message", "Share photo and send confirmation");
        // Scenario 1: failed check -> new message consumes session continuation -> Try again keeps warning ONCE.
        FakeSendEnv env = new FakeSendEnv();
        FreeModels.ContinuePlan plan = FreeModels.ContinuePlan.build(cont, false, "");
        assertEquals("Share photo and send confirmation", plan.prompt);
        assertNotNull(plan.continuation);
        assertFalse("ContinuePlan.build must not pre-wrap the warning",
                plan.prompt.contains("Do NOT repeat"));

        FreeModels.SendGate.QueuedSend contSend = new FreeModels.SendGate.QueuedSend(
                FreeModels.newSendId(), FreeModels.SendGate.SenderKind.CONTINUE,
                "Continue where you stopped", plan.prompt, null, null,
                false, false, false, true, false, null, null, true, false, plan.continuation);
        env.gate.beginCheck("c1", contSend);
        env.completeLastRefresh(false, false);
        assertEquals(1, env.saved("c1").size());
        assertNotNull(env.saved("c1").at(0).continuation);

        // Simulate a newer message arriving and consuming the session's continuation.
        FreeModels.ContinuePlan.LaunchPrompt newMsgLp = FreeModels.ContinuePlan.applyAtLaunch(
                null, cont, false, "Now check my calendar");
        assertTrue(newMsgLp.prompt.contains("Sent WhatsApp message"));
        assertTrue(newMsgLp.consumeSessionContinuation);
        FreeModels.ContinuationRecord sessionContNow = null; // cleared after new message launched

        // Try again on the saved Continue (with session continuation gone): warning built ONCE from send's own record.
        assertTrue(env.gate.retry("c1") > 0);
        env.becomeFresh();
        env.completeLastRefresh(true, true);
        assertEquals(1, env.launches.size());
        LaunchRecord lr = env.launches.get(0);
        assertEquals(FreeModels.SendGate.SenderKind.CONTINUE, lr.kind);
        assertNotNull("SendGate must pass the saved ContinuationRecord through to launch", lr.continuation);
        assertEquals(DEEPSEEK, lr.continuation.failedModel);
        assertEquals("- Sent WhatsApp message", lr.continuation.doneSummary);
        assertEquals("Share photo and send confirmation", lr.continuation.originalPrompt);
        assertEquals(0, env.saved("c1").size());
        FreeModels.ContinuePlan.LaunchPrompt retryLp = FreeModels.ContinuePlan.applyAtLaunch(
                lr.continuation, sessionContNow, true, lr.prompt);
        assertTrue(retryLp.prompt.contains("Sent WhatsApp message"));
        assertTrue(retryLp.prompt.contains("Share photo and send confirmation"));
        assertEquals("Warning header must appear exactly once", 1,
                countOccurrences(retryLp.prompt, "Do NOT repeat any step that is already done."));
        assertFalse(retryLp.consumeSessionContinuation);

        // Scenario 2: same across a restart + Dismiss attempt (refused while unsent send exists).
        FakeSendEnv restartEnv = new FakeSendEnv();
        restartEnv.gate.beginCheck("c1", contSend);
        restartEnv.completeLastRefresh(false, false);
        assertFalse("Dismiss must be refused while unsent Continue exists",
                FreeModels.CardState.canDismiss(restartEnv.saved("c1").copy()));
        restartEnv.saved("c1").restarted();
        FreeModels.SavedSend reloaded = restartEnv.saved("c1").at(0);
        assertNotNull("Saved continuation must survive JSON round-trip and restart", reloaded.continuation);
        assertEquals(DEEPSEEK, reloaded.continuation.failedModel);
        assertEquals("- Sent WhatsApp message", reloaded.continuation.doneSummary);
        assertEquals("Share photo and send confirmation", reloaded.continuation.originalPrompt);

        // Verify ContinuePlan.applyAtLaunch builds warning once even when sessionCont is null,
        // and never double-wraps if already wrapped.
        FreeModels.ContinuePlan.LaunchPrompt afterRestart = FreeModels.ContinuePlan.applyAtLaunch(
                reloaded.toQueued().continuation, null, true, reloaded.toQueued().prompt);
        assertTrue(afterRestart.prompt.contains("Sent WhatsApp message"));
        assertEquals(1, countOccurrences(afterRestart.prompt, "Do NOT repeat any step that is already done."));
        FreeModels.ContinuePlan.LaunchPrompt twice = FreeModels.ContinuePlan.applyAtLaunch(
                reloaded.toQueued().continuation, cont, true, afterRestart.prompt);
        assertEquals(1, countOccurrences(twice.prompt, "Do NOT repeat any step that is already done."));

        // Older saved chat JSON without "cont" and without "st" still opens cleanly.
        String oldJson = "[{\"id\":\"old1\",\"k\":\"continue\",\"t\":\"Continue\",\"p\":\"raw task\",\"f\":[],\"l\":[],\"r\":true,\"to\":\"\",\"also\":\"\",\"tl\":true,\"ns\":true,\"why\":\"failed\"}]";
        List<FreeModels.SavedSend> oldList = FreeModels.decodeSavedSends(oldJson);
        assertEquals(1, oldList.size());
        assertNull(oldList.get(0).continuation);
        assertEquals(FreeModels.SendState.NOT_SENT, oldList.get(0).state);
        assertTrue(oldList.get(0).notSent);
    }

    private static int countOccurrences(String text, String sub) {
        int count = 0, idx = 0;
        while ((idx = text.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }

    @Test
    public void pingDeadlineEndsHungPingKillsHelperAndStartsNextGoodOne() {
        assertTrue("Ping deadline must be shorter than SendGate check timeout",
                FreeModels.PING_DEADLINE_MS < FreeModels.CHECK_TIMEOUT_MS);
        final List<ScheduledTask> timers = new ArrayList<>();
        final List<String> started = new ArrayList<>();
        final List<String> killed = new ArrayList<>();
        final List<String> done = new ArrayList<>();
        FreeModels.PingBook book = new FreeModels.PingBook(
                FreeModels.PING_DEADLINE_MS,
                new FreeModels.SendGate.Scheduler() {
                    @Override
                    public Object schedule(long delayMs, Runnable task) {
                        ScheduledTask st = new ScheduledTask(delayMs, task);
                        timers.add(st);
                        return st;
                    }

                    @Override
                    public void cancel(Object handle) {
                        if (handle instanceof ScheduledTask) ((ScheduledTask) handle).cancelled = true;
                    }
                },
                r -> started.add(r.id),
                r -> killed.add(r.id)
        );

        FreeModels.PingBook.Request hung = book.add(ok -> done.add("hung:" + ok));
        FreeModels.PingBook.Request good = book.add(ok -> done.add("good:" + ok));
        assertEquals(Collections.singletonList(hung.id), started);
        assertEquals(1, timers.size());
        assertEquals(FreeModels.PING_DEADLINE_MS, timers.get(0).delayMs);

        // First ping never answers -> deadline fires, helper is killed, next ping starts.
        timers.get(0).task.run();
        assertEquals(Collections.singletonList(hung.id), killed);
        assertEquals(Collections.singletonList("hung:false"), done);
        assertEquals(Arrays.asList(hung.id, good.id), started);
        assertEquals(2, timers.size());

        // Late pong for hung ping is ignored.
        assertFalse(book.pong(hung.id, true));
        // Second (good) ping succeeds and cancels its deadline timer.
        assertTrue(book.pong(good.id, true));
        assertTrue(timers.get(1).cancelled);
        assertEquals(Arrays.asList("hung:false", "good:true"), done);
        assertFalse(book.busy());
    }

    @Test
    public void pingBookHandlesConcurrentPongsAndEndingsSafelyWithCallbacksOutsideLock() throws Exception {
        final AtomicInteger reentrantChecks = new AtomicInteger();
        final AtomicInteger callbacks = new AtomicInteger();
        final java.util.Map<String, Integer> starts = new java.util.HashMap<>();
        final FreeModels.PingBook[] holder = new FreeModels.PingBook[1];
        holder[0] = new FreeModels.PingBook(
                0L, null,
                r -> {
                    // Must be able to query PingBook re-entrantly without deadlocking.
                    holder[0].busy();
                    reentrantChecks.incrementAndGet();
                    synchronized (starts) {
                        starts.merge(r.id, 1, Integer::sum);
                    }
                },
                null
        );

        int count = 50;
        final List<FreeModels.PingBook.Request> reqs = new ArrayList<>();
        final int[] perReqDone = new int[count];
        for (int i = 0; i < count; i++) {
            final int idx = i;
            reqs.add(holder[0].add(ok -> {
                synchronized (perReqDone) {
                    perReqDone[idx]++;
                }
                callbacks.incrementAndGet();
                holder[0].inFlight();
            }));
        }

        // Hammer pong / ended / timeout from several threads simultaneously.
        final CountDownLatch go = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            final int tid = t;
            Thread th = new Thread(() -> {
                try {
                    go.await();
                } catch (InterruptedException ignored) {
                }
                for (FreeModels.PingBook.Request r : reqs) {
                    if (tid == 0) holder[0].pong(r.id, true);
                    else if (tid == 1) holder[0].ended(r);
                    else if (tid == 2) holder[0].timeout(r);
                    else holder[0].pong("", true); // no-id pong must always be ignored
                }
            });
            th.start();
            threads.add(th);
        }
        go.countDown();
        for (Thread th : threads) th.join(5000L);
        assertEquals("Every request must complete exactly once", count, callbacks.get());
        for (int i = 0; i < count; i++) {
            assertEquals("Request " + i + " completed != 1 time", 1, perReqDone[i]);
        }
        assertFalse(holder[0].busy());
        // A request that was ended before its turn is never started, so how many start depends on timing.
        assertTrue("The first request always starts", starts.containsKey(reqs.get(0).id));
        assertTrue(reentrantChecks.get() <= count);
        for (java.util.Map.Entry<String, Integer> e : starts.entrySet()) {
            assertEquals("Request " + e.getKey() + " started more than once", 1, (int) e.getValue());
        }
    }

    @Test
    public void cardStateWithAndWithoutUnsentMessageAndSingleCardRule() {
        FreeModels.SavedSend unsent = new FreeModels.SavedSend("s1", FreeModels.SendGate.SenderKind.USER,
                "Hi", null, null, null, false, null, null, true, FreeModels.SendState.NOT_SENT,
                FreeModels.MSG_CHECK_TIMEOUT);
        FreeModels.SavedSend uncertain = unsent.uncertain();

        // With an unsent message (even if Buddy's interrupted flag is also true): ONE card, NO Dismiss, says message stays.
        FreeModels.CardState nsCard = FreeModels.CardState.choose(
                false, false, true, true, Collections.singletonList(unsent), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_NOT_SENT, nsCard.kind);
        assertFalse(nsCard.showDismiss);
        assertTrue(nsCard.retryAction);
        assertTrue(nsCard.body.contains(FreeModels.MSG_CHECK_TIMEOUT));
        assertTrue(nsCard.body.contains(FreeModels.MSG_UNSENT_KEPT));
        assertFalse(FreeModels.CardState.canDismiss(Collections.singletonList(unsent)));

        // With an uncertain send (was STARTING at restart): ONE card, NO Dismiss, exact wording, never "not sent".
        FreeModels.CardState ucCard = FreeModels.CardState.choose(
                false, false, true, false, Collections.singletonList(uncertain), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_UNCERTAIN, ucCard.kind);
        assertFalse(ucCard.showDismiss);
        assertTrue(ucCard.retryAction);
        assertEquals(FreeModels.MSG_CHECK_UNCERTAIN, ucCard.body);
        assertFalse(FreeModels.CardState.canDismiss(Collections.singletonList(uncertain)));

        // Hidden while running or checking.
        assertFalse(FreeModels.CardState.choose(true, false, true, true,
                Collections.singletonList(unsent), "stopped", "interrupted").shown());
        assertFalse(FreeModels.CardState.choose(false, true, true, true,
                Collections.singletonList(unsent), "stopped", "interrupted").shown());

        // Without an unsent message: Buddy's ordinary Continue and STOP_AFTER_ACTION keep Dismiss.
        FreeModels.CardState stoppedCard = FreeModels.CardState.choose(
                false, false, true, true, Collections.<FreeModels.SavedSend>emptyList(), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.STOPPED_AFTER_ACTION, stoppedCard.kind);
        assertTrue(stoppedCard.showDismiss);
        assertFalse(stoppedCard.retryAction);
        assertEquals("stopped", stoppedCard.body);

        FreeModels.CardState ordCard = FreeModels.CardState.choose(
                false, false, true, false, Collections.<FreeModels.SavedSend>emptyList(), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.INTERRUPTED, ordCard.kind);
        assertTrue(ordCard.showDismiss);
        assertFalse(ordCard.retryAction);
        assertEquals("interrupted", ordCard.body);
        assertTrue(FreeModels.CardState.canDismiss(Collections.<FreeModels.SavedSend>emptyList()));

        // Nothing applies: no card.
        assertFalse(FreeModels.CardState.choose(false, false, false, false,
                Collections.<FreeModels.SavedSend>emptyList(), "stopped", "interrupted").shown());
    }

    @Test
    public void onCheckSettledThrowingStillCallsOnDrainEnd() {
        final AtomicBoolean drainEnded = new AtomicBoolean();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) {
                        return Collections.<FreeModels.SavedSend>emptyList();
                    }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) { }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) { return null; }
                    @Override public void onChecking(String chatId, String status) { }
                    @Override public void onCheckSettled(String chatId) { throw new IllegalStateException("boom"); }
                    @Override public void onDrainEnd(String chatId) { drainEnded.set(true); }
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) { }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) { return null; }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) { }
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) { }
                }
        );
        gate.beginCheck("c1", job(FreeModels.SendGate.SenderKind.RULE));
        try {
            cbs.get(0).done(true, true);
            fail("Expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertEquals("boom", expected.getMessage());
        }
        assertTrue("onDrainEnd must run even if onCheckSettled throws", drainEnded.get());
        assertFalse(gate.isChecking("c1"));
    }

    // ------------------------------------------------------------------ review-final3: points 1-4 production-path tests

    @Test
    public void opencodePongChangesOnlyOpencodeFieldsAndFullPingNeverTrustsOrOverwritesNewer() {
        final List<String> calls = new ArrayList<>();
        FreeModels.PongRouter.Sink sink = new FreeModels.PongRouter.Sink() {
            @Override
            public void onOpencodePong(String omJson, boolean ocOk, boolean hasNonEmptyList,
                                       boolean ocUpdating, long ocSeq, String req) {
                calls.add("oc:" + req + ":" + ocOk + ":" + hasNonEmptyList + ":" + ocUpdating + ":" + ocSeq);
            }

            @Override
            public void onFullPingStart() {
                calls.add("fullStart");
            }

            @Override
            public void onFullPingOpencode(String omJson, boolean ocOk, long ocSeq) {
                calls.add("fullOc:" + ocOk + ":" + ocSeq);
            }

            @Override
            public void onFullPingOtherModels() {
                calls.add("fullOther");
            }
        };

        // Quick pong changes ONLY OpenCode fields (never helper status/version/sign-ins/other agents).
        assertTrue(FreeModels.PongRouter.route("maya_opencode_pong",
                "[[\"opencode/a-free\",\"a-free\"]]", true, true, false, 2L, "m1", sink));
        assertEquals(Collections.singletonList("oc:m1:true:true:false:2"), calls);

        calls.clear();
        // Full ping routes through picker handler only (never quick handler).
        assertTrue(FreeModels.PongRouter.route("maya_pong",
                "[[\"opencode/old\",\"old\"]]", true, true, false, 1L, "", sink));
        assertEquals(Arrays.asList("fullStart", "fullOc:true:1", "fullOther"), calls);

        // OpencodeListGuard: older full ping cannot overwrite newer quick check (good or failed).
        FreeModels.OpencodeListGuard guard = new FreeModels.OpencodeListGuard();
        assertTrue(guard.acceptQuick(2L, true));
        assertFalse("Older full ping must not overwrite newer quick check", guard.acceptFullPing(1L, true));
        assertFalse("Same-seq full ping must not overwrite quick check", guard.acceptFullPing(2L, true));
        assertFalse("Failed quick check still advances seq", guard.acceptQuick(3L, false));
        assertEquals(3L, guard.lastSeq());
        assertFalse("Older full ping must not overwrite failed newer check", guard.acceptFullPing(2L, true));
        assertTrue("Strictly newer full ping may update picker list", guard.acceptFullPing(4L, true));
        assertTrue("Older quick check is marked stale", guard.isStale(3L));
        assertFalse("Older quick check must not overwrite newer list", guard.acceptQuick(3L, true));

        // PingBook.pong runs beforeDone strictly after claiming request, before onDone, and outside lock.
        final List<String> order = new ArrayList<>();
        final FreeModels.PingBook[] bookHolder = new FreeModels.PingBook[1];
        bookHolder[0] = new FreeModels.PingBook(0L, null, r -> {}, null);
        FreeModels.PingBook.Request req = bookHolder[0].add(ok -> order.add("onDone:" + ok));
        assertFalse(bookHolder[0].pong("", true, () -> order.add("empty-before")));
        assertFalse(bookHolder[0].pong("wrong", true, () -> order.add("wrong-before")));
        assertTrue(bookHolder[0].pong(req.id, true, () -> {
            assertNull("Must run after claiming inFlight and outside lock", bookHolder[0].inFlight());
            order.add("beforeDone");
        }));
        assertEquals(Arrays.asList("beforeDone", "onDone:true"), order);

        // Updating OpenCode reports the truthful updating message through SendGate.
        final SavedList saved = new SavedList();
        final List<String> failedReasons = new ArrayList<>();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return saved.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        if (sends != null) saved.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) {
                        return new FreeModels.Selection(null, false, false, false,
                                FreeModels.StopKind.LIST_UNAVAILABLE, FreeModels.MSG_CHECK_FAILED);
                    }
                    @Override public void onChecking(String chatId, String status) {}
                    @Override public void onCheckSettled(String chatId) {}
                    @Override public void onDrainEnd(String chatId) {}
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                    }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) { return null; }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) { failedReasons.add(error); }
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) {}
                    @Override public String unavailableReason(String chatId) {
                        return FreeModels.MSG_OPENCODE_UPDATING;
                    }
                }
        );
        gate.beginCheck("c1", user("Hi", null, null));
        cbs.get(0).done(false, true);
        assertEquals(Collections.singletonList(FreeModels.MSG_OPENCODE_UPDATING), failedReasons);
        assertEquals(FreeModels.MSG_OPENCODE_UPDATING, saved.at(0).reason);
    }

    @Test
    public void uncertainPlusNotSentEachButtonAndWhatIsSent() {
        final SavedList saved = new SavedList();
        final List<String> bubbles = new ArrayList<>();
        final List<String> launched = new ArrayList<>();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        FreeModels.SavedSend a = new FreeModels.SavedSend("a", FreeModels.SendGate.SenderKind.USER,
                "First line of A\nSecond line", null, null, null, false, null, null, true,
                FreeModels.SendState.UNCERTAIN, FreeModels.MSG_CHECK_UNCERTAIN);
        FreeModels.SavedSend b = new FreeModels.SavedSend("b", FreeModels.SendGate.SenderKind.USER,
                "Message B", null, null, null, false, null, null, true,
                FreeModels.SendState.NOT_SENT, FreeModels.MSG_CHECK_TIMEOUT);
        saved.sends.add(a);
        saved.sends.add(b);
        bubbles.add(a.text);
        bubbles.add(b.text);

        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return saved.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        if (sends != null) saved.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) {
                        return new FreeModels.Selection(DEEPSEEK, false, true, false, FreeModels.StopKind.NONE, "");
                    }
                    @Override public void onChecking(String chatId, String status) {}
                    @Override public void onCheckSettled(String chatId) {}
                    @Override public void onDrainEnd(String chatId) {}
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) {
                        bubbles.add(item.text);
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                    }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) {
                        launched.add(item.id);
                        return null;
                    }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) {}
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) {}
                }
        );

        // Card shows UNCERTAIN entry A first, with one-line preview and exact wording.
        FreeModels.CardState firstCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_UNCERTAIN, firstCard.kind);
        assertEquals("a", firstCard.entryId);
        assertEquals("First line of A Second line", firstCard.preview);
        assertEquals("Maya was closed while sending this. It may have gone through. Check first.", firstCard.body);
        assertFalse(firstCard.showDismiss);

        // New message while UNCERTAIN waits sends ONLY itself.
        gate.beginCheck("c1", user("New message", null, null));
        cbs.get(cbs.size() - 1).done(true, true);
        assertEquals(1, launched.size());
        assertNotEquals("a", launched.get(0));
        assertNotEquals("b", launched.get(0));
        assertEquals(2, saved.size());
        assertEquals(FreeModels.SendState.UNCERTAIN, saved.at(0).state);
        assertEquals(FreeModels.SendState.NOT_SENT, saved.at(1).state);

        // Try again sends ONLY NOT_SENT entry B, NEVER UNCERTAIN entry A.
        launched.clear();
        assertTrue(gate.retry("c1") > 0);
        cbs.get(cbs.size() - 1).done(true, true);
        assertEquals(Collections.singletonList("b"), launched);
        assertEquals(1, saved.size());
        assertEquals("a", saved.at(0).id);

        // "Send again" on A sends ONLY A (with B put back to test isolation).
        saved.sends.add(b);
        launched.clear();
        assertTrue(gate.retryUncertain("c1", "a") > 0);
        cbs.get(cbs.size() - 1).done(true, true);
        assertEquals(Collections.singletonList("a"), launched);
        assertEquals(1, saved.size());
        assertEquals("b", saved.at(0).id);
        assertEquals(FreeModels.SendState.NOT_SENT, saved.at(0).state);

        // Card after resolving A shows NOT_SENT entry B.
        FreeModels.CardState nextCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_NOT_SENT, nextCard.kind);
        assertEquals("b", nextCard.entryId);
        assertTrue(nextCard.body.contains(FreeModels.MSG_UNSENT_KEPT));

        // "Don't send" removes ONLY A from saved list; A's bubble stays in the chat.
        List<FreeModels.SavedSend> afterDontSend = FreeModels.SavedSend.removeUncertain(Arrays.asList(a, b), "a");
        assertEquals(1, afterDontSend.size());
        assertEquals("b", afterDontSend.get(0).id);
        assertTrue("Bubble must stay in the chat", bubbles.contains(a.text));
    }

    @Test
    public void twoUncertainEntriesAndMultipleNotSentCount() {
        FreeModels.SavedSend u1 = new FreeModels.SavedSend("u1", FreeModels.SendGate.SenderKind.USER,
                "First uncertain", null, null, null, false, null, null, true,
                FreeModels.SendState.UNCERTAIN, FreeModels.MSG_CHECK_UNCERTAIN);
        FreeModels.SavedSend u2 = new FreeModels.SavedSend("u2", FreeModels.SendGate.SenderKind.USER,
                "Second uncertain", null, null, null, false, null, null, true,
                FreeModels.SendState.UNCERTAIN, FreeModels.MSG_CHECK_UNCERTAIN);
        FreeModels.SavedSend n1 = new FreeModels.SavedSend("n1", FreeModels.SendGate.SenderKind.USER,
                "Waiting one", null, null, null, false, null, null, true,
                FreeModels.SendState.NOT_SENT, FreeModels.MSG_CHECK_TIMEOUT);
        FreeModels.SavedSend n2 = new FreeModels.SavedSend("n2", FreeModels.SendGate.SenderKind.USER,
                "Waiting two", null, null, null, false, null, null, true,
                FreeModels.SendState.NOT_SENT, FreeModels.MSG_CHECK_TIMEOUT);

        List<FreeModels.SavedSend> list = Arrays.asList(u1, u2, n1, n2);
        FreeModels.CardState c1 = FreeModels.CardState.choose(
                false, false, true, false, list, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_UNCERTAIN, c1.kind);
        assertEquals("u1", c1.entryId);
        assertEquals("First uncertain", c1.preview);

        // Don't send u1 -> u2's card appears next (never jumps to NOT_SENT yet).
        list = FreeModels.SavedSend.removeUncertain(list, "u1");
        FreeModels.CardState c2 = FreeModels.CardState.choose(
                false, false, true, false, list, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_UNCERTAIN, c2.kind);
        assertEquals("u2", c2.entryId);
        assertEquals("Second uncertain", c2.preview);

        // Don't send u2 -> NOT_SENT card appears showing how many messages wait.
        list = FreeModels.SavedSend.removeUncertain(list, "u2");
        FreeModels.CardState c3 = FreeModels.CardState.choose(
                false, false, true, false, list, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_NOT_SENT, c3.kind);
        assertEquals(2, c3.waitingCount);
        assertTrue(c3.body.contains("2 messages are waiting."));
        assertTrue(c3.body.contains(FreeModels.MSG_UNSENT_KEPT_MANY));
        assertFalse(c3.showDismiss);
    }

    @Test
    public void failedSaveSentenceNeverClaimsMessageIsKept() {
        assertEquals("Your phone could not save this message. Free up some space, then tap Try again.",
                FreeModels.MSG_SAVE_FAILED);

        final SavedList saved = new SavedList();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        final AtomicBoolean drainEnded = new AtomicBoolean();
        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return saved.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        if (sends != null) saved.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) { return null; }
                    @Override public void onChecking(String chatId, String status) {}
                    @Override public void onCheckSettled(String chatId) {}
                    @Override public void onDrainEnd(String chatId) { drainEnded.set(true); }
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                    }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) { return null; }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) {}
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) {}
                }
        );

        gate.beginCheck("c1", user("Save me", null, null));
        String sendId = saved.at(0).id;
        assertFalse("Unknown sendId must not abort check", gate.onSaveFailed("c1", "other"));
        assertTrue(gate.isChecking("c1"));
        assertTrue(gate.onSaveFailed("c1", sendId));
        assertFalse(gate.isChecking("c1"));
        assertTrue(drainEnded.get());
        assertEquals(FreeModels.SendState.NOT_SENT, saved.at(0).state);
        assertEquals(FreeModels.MSG_SAVE_FAILED, saved.at(0).reason);

        FreeModels.CardState oneCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertEquals(FreeModels.MSG_SAVE_FAILED, oneCard.body);
        assertFalse(oneCard.body.contains(FreeModels.MSG_UNSENT_KEPT));
        assertFalse(oneCard.body.contains(FreeModels.MSG_UNSENT_KEPT_MANY));

        // Multiple waiting entries where one failed to save: still never claims kept.
        saved.sends.add(new FreeModels.SavedSend("n2", FreeModels.SendGate.SenderKind.USER,
                "Second", null, null, null, false, null, null, true,
                FreeModels.SendState.NOT_SENT, FreeModels.MSG_CHECK_TIMEOUT));
        FreeModels.CardState manyCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertEquals(2, manyCard.waitingCount);
        assertTrue(manyCard.body.contains(FreeModels.MSG_SAVE_FAILED));
        assertTrue(manyCard.body.contains("2 messages are waiting."));
        assertFalse(manyCard.body.contains(FreeModels.MSG_UNSENT_KEPT));
        assertFalse(manyCard.body.contains(FreeModels.MSG_UNSENT_KEPT_MANY));
    }

    private static Object[] autoSnap(String backend, String model, String effort, String route, boolean picked) {
        return new Object[]{backend, model, effort, "", 0L, 0L, false, "", "", "", "", 0L, 0L, false,
                route, picked, false, true, false, ""};
    }

    @Test
    public void autoRollbackRestoresOnSaveFailureStopAndDeleteButNotAfterUserChange() {
        // Case A: Save before launch fails -> restores Auto's move.
        assertAutoAbort("save_fail", false, "claude", "sonnet");
        // Case B: Stop before launch -> restores Auto's move.
        assertAutoAbort("stop", false, "claude", "sonnet");
        // Case C: Delete before launch -> restores Auto's move.
        assertAutoAbort("delete", false, "claude", "sonnet");
        // Case D: User changed AI during disk wait -> does NOT overwrite user's choice.
        assertAutoAbort("save_fail", true, "codex", "gpt-5");
        assertAutoAbort("stop", true, "codex", "gpt-5");
        assertAutoAbort("delete", true, "codex", "gpt-5");

        // Case E: Auto did not move -> never restores.
        Object[] same = autoSnap("claude", "sonnet", "", "claude/sonnet", false);
        assertFalse(new FreeModels.AutoRollback(same, same).shouldRestore(same));

        // Case F: Launch succeeded -> finish() prevents any later rollback.
        Object[] before = autoSnap("claude", "sonnet", "", "claude/sonnet", false);
        Object[] after = autoSnap("opencode", DEEPSEEK, "", "opencode/" + DEEPSEEK, false);
        FreeModels.AutoRollback rb = new FreeModels.AutoRollback(before, after);
        assertTrue(rb.shouldRestore(after));
        rb.finish();
        assertFalse(rb.shouldRestore(after));
    }

    private static void assertAutoAbort(String abortKind, boolean userChanged,
                                        String expectBackend, String expectModel) {
        final Object[] before = autoSnap("claude", "sonnet", "", "claude/sonnet", false);
        final Object[] after = autoSnap("opencode", DEEPSEEK, "", "opencode/" + DEEPSEEK, false);
        final Object[][] current = {before};
        final SavedList saved = new SavedList();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        final List<java.util.function.Consumer<Boolean>> flushCbs = new ArrayList<>();
        final AtomicBoolean launched = new AtomicBoolean();
        final AtomicInteger restoreCount = new AtomicInteger();

        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return (String) current[0][0]; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return saved.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        if (sends != null) saved.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) {
                        return new FreeModels.Selection(DEEPSEEK, false, true, false, FreeModels.StopKind.NONE, "");
                    }
                    @Override public void onChecking(String chatId, String status) {}
                    @Override public void onCheckSettled(String chatId) {}
                    @Override public void onDrainEnd(String chatId) {}
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                    }
                    @Override public void saveSendsAndWait(String chatId, List<FreeModels.SavedSend> sends,
                            java.util.function.Consumer<Boolean> onDone) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                        flushCbs.add(onDone);
                    }
                    @Override public FreeModels.SendGate.PreparedSend prepareLaunch(String chatId,
                            FreeModels.SendGate.QueuedSend item) {
                        current[0] = after; // Auto moved the chat.
                        final FreeModels.AutoRollback rb = new FreeModels.AutoRollback(before, after);
                        return FreeModels.SendGate.PreparedSend.launch(
                                () -> {
                                    rb.finish();
                                    launched.set(true);
                                    return null;
                                },
                                () -> {
                                    if (!rb.shouldRestore(current[0])) return;
                                    rb.finish();
                                    current[0] = rb.before();
                                    restoreCount.incrementAndGet();
                                }
                        );
                    }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) { return null; }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) {}
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) {}
                }
        );

        gate.beginCheck("c1", user("Auto message", null, null));
        cbs.get(0).done(true, true);
        assertEquals(1, flushCbs.size());
        assertFalse(launched.get());

        if (userChanged) {
            current[0] = autoSnap("codex", "gpt-5", "high", "", true);
        }

        if ("save_fail".equals(abortKind)) {
            flushCbs.get(0).accept(false);
        } else if ("stop".equals(abortKind)) {
            assertTrue(gate.stop("c1"));
            flushCbs.get(0).accept(true); // late disk callback must not launch or double-restore
        } else if ("delete".equals(abortKind)) {
            gate.deleted("c1");
            flushCbs.get(0).accept(true); // late disk callback must not launch or double-restore
        }

        assertFalse("Must never launch after " + abortKind, launched.get());
        assertEquals("Restore count for " + abortKind + " userChanged=" + userChanged,
                userChanged ? 0 : 1, restoreCount.get());
        assertEquals(expectBackend, current[0][0]);
        assertEquals(expectModel, current[0][1]);
    }

    @Test
    public void lateFailedSaveAfterCheckEndedLaunchAndRemovalAndRecoveryOnGoodSave() {
        final SavedList saved = new SavedList();
        final List<FreeModels.SendGate.RefreshDone> cbs = new ArrayList<>();
        final AtomicInteger reasonChanged = new AtomicInteger();
        final List<java.util.function.Consumer<Boolean>> flushCbs = new ArrayList<>();
        final AtomicBoolean allowLaunch = new AtomicBoolean();
        FreeModels.SendGate gate = new FreeModels.SendGate(
                new FreeModels.SendGate.Store() {
                    @Override public boolean chatExists(String chatId) { return true; }
                    @Override public String backendOf(String chatId) { return "opencode"; }
                    @Override public List<FreeModels.SavedSend> savedSends(String chatId) { return saved.copy(); }
                    @Override public void saveSends(String chatId, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        if (sends != null) saved.sends.addAll(sends);
                    }
                },
                (chatId, token, onDone) -> cbs.add(onDone),
                null,
                new FreeModels.SendGate.Replay() {
                    @Override public FreeModels.Selection resolveNow(String chatId) {
                        return allowLaunch.get()
                                ? new FreeModels.Selection(DEEPSEEK, false, true, false, FreeModels.StopKind.NONE, "")
                                : new FreeModels.Selection(null, false, false, false,
                                        FreeModels.StopKind.LIST_UNAVAILABLE, FreeModels.MSG_CHECK_TIMEOUT);
                    }
                    @Override public void onChecking(String chatId, String status) {}
                    @Override public void onCheckSettled(String chatId) {}
                    @Override public void onDrainEnd(String chatId) {}
                    @Override public void onQueuedUserBubbleAndSave(String chatId,
                            FreeModels.SendGate.QueuedSend item, List<FreeModels.SavedSend> sends) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                    }
                    @Override public void saveSendsAndWait(String chatId, List<FreeModels.SavedSend> sends,
                            java.util.function.Consumer<Boolean> onDone) {
                        saved.sends.clear();
                        saved.sends.addAll(sends);
                        flushCbs.add(onDone);
                    }
                    @Override public String replayOne(String chatId, FreeModels.SendGate.QueuedSend item) {
                        return null;
                    }
                    @Override public void onUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error, boolean offerRetry) {}
                    @Override public void onNonUserFailed(String chatId, FreeModels.SendGate.QueuedSend item,
                            String error) {}
                    @Override public void onSavedReasonChanged(String chatId) {
                        reasonChanged.incrementAndGet();
                    }
                }
        );

        // Case 1: Late failed save after the check ended with two NOT_SENT entries.
        gate.beginCheck("c1", user("First", null, null));
        gate.enqueue("c1", user("Second", null, null));
        String firstId = saved.at(0).id;
        String secondId = saved.at(1).id;
        cbs.get(0).done(false, true);
        assertFalse(gate.isChecking("c1"));
        assertEquals(FreeModels.SendState.NOT_SENT, saved.at(0).state);
        assertEquals(FreeModels.MSG_CHECK_FAILED, saved.at(0).reason);
        assertEquals(FreeModels.MSG_CHECK_FAILED, saved.at(1).reason);

        assertTrue("Late save failure must reach NOT_SENT entry", gate.onSaveFailed("c1", firstId));
        assertFalse("Late save failure must not start a waiting step", gate.isChecking("c1"));
        assertEquals(1, reasonChanged.get());
        assertEquals(FreeModels.MSG_SAVE_FAILED, saved.at(0).reason);
        assertEquals("Only the failed entry's reason may change",
                FreeModels.MSG_CHECK_FAILED, saved.at(1).reason);

        FreeModels.CardState failedCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.RETRY_NOT_SENT, failedCard.kind);
        assertTrue(failedCard.body.contains(FreeModels.MSG_SAVE_FAILED));
        assertTrue(failedCard.body.contains("2 messages are waiting."));
        assertFalse(failedCard.body.contains(FreeModels.MSG_UNSENT_KEPT));
        assertFalse(failedCard.body.contains(FreeModels.MSG_UNSENT_KEPT_MANY));

        // Case 2: A later save that succeeds with this entry in it takes the wrong sentence away.
        assertTrue(gate.onSaveSucceeded("c1", Collections.singletonList(firstId)));
        assertEquals(2, reasonChanged.get());
        assertEquals(FreeModels.MSG_CHECK_FAILED, saved.at(0).reason);
        FreeModels.CardState recoveredCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertFalse(recoveredCard.body.contains(FreeModels.MSG_SAVE_FAILED));
        assertTrue(recoveredCard.body.contains(FreeModels.MSG_UNSENT_KEPT_MANY));

        // Case 2b: Prior specific reason (MSG_CHECK_TIMEOUT) is restored on later save success.
        saved.sends.set(0, saved.at(0).notSentWith(FreeModels.MSG_CHECK_TIMEOUT));
        assertTrue(gate.onSaveFailed("c1", firstId));
        assertEquals(FreeModels.MSG_SAVE_FAILED, saved.at(0).reason);
        assertTrue(gate.onSaveSucceeded("c1", Collections.singletonList(firstId)));
        assertEquals(FreeModels.MSG_CHECK_TIMEOUT, saved.at(0).reason);

        // Case 2c: When onSaveFailed aborted during checking (no prior reason), a later good save clears it.
        saved.sends.clear();
        gate.beginCheck("c1", user("Abort me", null, null));
        String abortId = saved.at(0).id;
        assertTrue(gate.onSaveFailed("c1", abortId));
        assertEquals(FreeModels.MSG_SAVE_FAILED, saved.at(0).reason);
        assertTrue(gate.onSaveSucceeded("c1", Collections.singletonList(abortId)));
        assertEquals(FreeModels.MSG_CHECK_FAILED, saved.at(0).reason);
        FreeModels.CardState clearedCard = FreeModels.CardState.choose(
                false, false, true, false, saved.copy(), "stopped", "interrupted");
        assertFalse(clearedCard.body.contains(FreeModels.MSG_SAVE_FAILED));
        assertTrue(clearedCard.body.contains(FreeModels.MSG_UNSENT_KEPT));

        // Case 3: Late failed save after launch started (STARTING or UNCERTAIN) changes nothing.
        saved.sends.clear();
        allowLaunch.set(true);
        int changesBefore = reasonChanged.get();
        gate.beginCheck("c1", user("Launch me", null, null));
        String launchId = saved.at(0).id;
        cbs.get(cbs.size() - 1).done(true, true);
        assertEquals(FreeModels.SendState.STARTING, saved.at(0).state);
        assertFalse("Must ignore late save failure while STARTING", gate.onSaveFailed("c1", launchId));
        assertEquals(FreeModels.SendState.STARTING, saved.at(0).state);
        assertEquals("", saved.at(0).reason);
        assertEquals(changesBefore, reasonChanged.get());

        // Case 4: Late failed save after entry was removed (sent/accepted) changes nothing.
        flushCbs.get(flushCbs.size() - 1).accept(true);
        assertEquals(0, saved.size());
        assertFalse("Must ignore late save failure after removal", gate.onSaveFailed("c1", launchId));
        assertEquals(0, saved.size());
        assertEquals(changesBefore, reasonChanged.get());

        // UNCERTAIN entry is also untouched by a late failed save.
        FreeModels.SavedSend uncertain = new FreeModels.SavedSend("u1", FreeModels.SendGate.SenderKind.USER,
                "Uncertain", null, null, null, false, null, null, true,
                FreeModels.SendState.UNCERTAIN, FreeModels.MSG_CHECK_UNCERTAIN);
        saved.sends.add(uncertain);
        assertFalse(gate.onSaveFailed("c1", "u1"));
        assertEquals(FreeModels.SendState.UNCERTAIN, saved.at(0).state);
        assertEquals(FreeModels.MSG_CHECK_UNCERTAIN, saved.at(0).reason);
        assertEquals(changesBefore, reasonChanged.get());
        assertNotNull(secondId);
    }

    @Test
    public void dontSendUncertainContinueVsOrdinaryWithAndWithoutPendingContinuation() {
        FreeModels.ContinuationRecord contRec =
                new FreeModels.ContinuationRecord("opencode/" + DEEPSEEK, "Edited notes", "Finish task");
        FreeModels.SavedSend uncertainCont = new FreeModels.SavedSend("cont1",
                FreeModels.SendGate.SenderKind.CONTINUE, "Continue", null, null, null,
                true, null, null, true, FreeModels.SendState.UNCERTAIN,
                FreeModels.MSG_CHECK_UNCERTAIN, contRec);
        FreeModels.SavedSend uncertainUser = new FreeModels.SavedSend("user1",
                FreeModels.SendGate.SenderKind.USER, "Hello", null, null, null,
                false, null, null, true, FreeModels.SendState.UNCERTAIN,
                FreeModels.MSG_CHECK_UNCERTAIN);
        FreeModels.SavedSend waitingNotSent = new FreeModels.SavedSend("n1",
                FreeModels.SendGate.SenderKind.USER, "Later", null, null, null,
                false, null, null, true, FreeModels.SendState.NOT_SENT,
                FreeModels.MSG_CHECK_TIMEOUT);

        // 1. Continue WITH pending continuation -> clears pending continuation; card is NONE.
        boolean hasCont = true;
        FreeModels.SavedSend.DeclineResult r1 =
                FreeModels.SavedSend.declineUncertain(Collections.singletonList(uncertainCont), "cont1");
        assertTrue(r1.removed);
        assertTrue(r1.clearPendingContinuation);
        assertTrue(r1.kept.isEmpty());
        hasCont = !r1.clearPendingContinuation && hasCont;
        assertFalse(hasCont);
        FreeModels.CardState c1 = FreeModels.CardState.choose(
                false, false, hasCont, hasCont, r1.kept, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.NONE, c1.kind);

        // 2. Continue WITHOUT pending continuation -> removed, clearPendingContinuation=true, card is NONE.
        FreeModels.SavedSend.DeclineResult r2 =
                FreeModels.SavedSend.declineUncertain(Collections.singletonList(uncertainCont), "cont1");
        assertTrue(r2.removed);
        assertTrue(r2.clearPendingContinuation);
        assertTrue(r2.kept.isEmpty());
        assertEquals(FreeModels.CardState.Kind.NONE,
                FreeModels.CardState.choose(false, false, false, false, r2.kept, "stopped", "interrupted").kind);

        // 3. Ordinary message WITH pending continuation -> keeps pending continuation; STOPPED_AFTER_ACTION stays.
        boolean hasCont3 = true;
        FreeModels.SavedSend.DeclineResult r3 =
                FreeModels.SavedSend.declineUncertain(Collections.singletonList(uncertainUser), "user1");
        assertTrue(r3.removed);
        assertFalse(r3.clearPendingContinuation);
        assertTrue(r3.kept.isEmpty());
        if (r3.clearPendingContinuation) hasCont3 = false;
        assertTrue(hasCont3);
        FreeModels.CardState c3 = FreeModels.CardState.choose(
                false, false, hasCont3, hasCont3, r3.kept, "stopped", "interrupted");
        assertEquals(FreeModels.CardState.Kind.STOPPED_AFTER_ACTION, c3.kind);

        // 4. Ordinary message WITHOUT pending continuation -> removed, card is NONE.
        FreeModels.SavedSend.DeclineResult r4 =
                FreeModels.SavedSend.declineUncertain(Collections.singletonList(uncertainUser), "user1");
        assertTrue(r4.removed);
        assertFalse(r4.clearPendingContinuation);
        assertTrue(r4.kept.isEmpty());
        assertEquals(FreeModels.CardState.Kind.NONE,
                FreeModels.CardState.choose(false, false, false, false, r4.kept, "stopped", "interrupted").kind);

        // 5. Continue with another NOT_SENT message waiting -> only Continue removed, NOT_SENT card appears next.
        FreeModels.SavedSend.DeclineResult r5 =
                FreeModels.SavedSend.declineUncertain(Arrays.asList(uncertainCont, waitingNotSent), "cont1");
        assertTrue(r5.removed);
        assertTrue(r5.clearPendingContinuation);
        assertEquals(1, r5.kept.size());
        assertEquals("n1", r5.kept.get(0).id);
        assertEquals(FreeModels.CardState.Kind.RETRY_NOT_SENT,
                FreeModels.CardState.choose(false, false, false, false, r5.kept, "stopped", "interrupted").kind);

        // 6. Declining a NOT_SENT entry or unknown id changes nothing.
        FreeModels.SavedSend.DeclineResult r6 =
                FreeModels.SavedSend.declineUncertain(Collections.singletonList(waitingNotSent), "n1");
        assertFalse(r6.removed);
        assertFalse(r6.clearPendingContinuation);
        assertEquals(1, r6.kept.size());
    }

    @Test
    public void opencodeListGuardBeforeAndAfterReset() {
        FreeModels.OpencodeListGuard guard = new FreeModels.OpencodeListGuard();
        long epoch0 = guard.epoch();
        assertTrue(guard.acceptQuick(epoch0, 5L, true));
        assertEquals(5L, guard.lastSeq());
        assertFalse("Before reset, lower sequence must be rejected", guard.acceptQuick(epoch0, 1L, true));
        assertFalse("Before reset, older full ping must be rejected", guard.acceptFullPing(epoch0, 3L, true));

        // Linux reinstalled with a fresh home directory: counter restarts at 1.
        guard.reset();
        assertEquals(0L, guard.lastSeq());
        long epoch1 = guard.epoch();
        assertTrue(epoch1 > epoch0);

        // A delayed pre-reset answer must NOT raise lastSeq again.
        assertFalse("Pre-reset quick answer must be ignored", guard.acceptQuick(epoch0, 42L, true));
        assertFalse("Pre-reset full ping must be ignored", guard.acceptFullPing(epoch0, 99L, true));
        assertEquals(0L, guard.lastSeq());

        // First answer from the fresh counter is accepted.
        assertTrue("First answer after reset must be accepted", guard.acceptQuick(epoch1, 1L, true));
        assertEquals(1L, guard.lastSeq());

        // Even after seq 1 arrives, a still-late pre-reset answer cannot raise lastSeq.
        assertFalse(guard.acceptQuick(epoch0, 50L, true));
        assertFalse(guard.acceptFullPing(epoch0, 50L, true));
        assertEquals(1L, guard.lastSeq());

        // Subsequent newer post-reset answers work normally.
        assertTrue(guard.acceptFullPing(epoch1, 2L, true));
        assertEquals(2L, guard.lastSeq());
        assertFalse(guard.acceptQuick(epoch1, 1L, true));
    }
}
