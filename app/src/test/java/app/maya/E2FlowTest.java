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
 * E2 flow tests exercising real multi-step paths with fakes for network, clock, storage, and process:
 * first-message check/retry/two-messages/stop/delete/restart, Auto freshness gatekeeper,
 * continuation on resume vs new message, team/execute side-effect detection, atomic Wi-Fi cancel race,
 * bounded HTTP 416 and overall download deadline, and cancellable install lock.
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

    // ------------------------------------------------------------------ Finding 1 fakes & tests

    private static final class FakeCheckEnv {
        long now = 1_000_000_000L;
        FreeModels.CatalogSnapshot snapshot = new FreeModels.CatalogSnapshot(
                FreeModels.CatalogState.MISSING_OR_UNREADABLE,
                Collections.<FreeModels.CatalogEntry>emptyList(), 0L);
        List<String> liveIds = new ArrayList<>();
        final Set<String> chats = new HashSet<>(Collections.singletonList("c1"));
        final Map<String, String> savedText = new HashMap<>();
        final Map<String, Boolean> savedChecking = new HashMap<>();
        final Map<String, Boolean> savedFailed = new HashMap<>();
        final List<String> launched = new ArrayList<>();
        final List<String> notes = new ArrayList<>();
        final List<String> errors = new ArrayList<>();
        final List<Integer> refreshTokens = new ArrayList<>();
        boolean lastRetryable;
        boolean launchSucceeds = true;

        final FreeModels.PendingCheckFlow flow = new FreeModels.PendingCheckFlow(
                new FreeModels.PendingCheckFlow.Store() {
                    @Override
                    public boolean chatExists(String chatId) {
                        return chats.contains(chatId);
                    }

                    @Override
                    public void savePending(String chatId, String text, List<String> files,
                                            boolean checking, boolean failed, String error) {
                        savedText.put(chatId, text);
                        savedChecking.put(chatId, checking);
                        savedFailed.put(chatId, failed);
                    }

                    @Override
                    public void clearPending(String chatId) {
                        savedText.remove(chatId);
                        savedChecking.remove(chatId);
                        savedFailed.remove(chatId);
                    }
                },
                (chatId, token, onDone) -> refreshTokens.add(token),
                () -> now,
                new FreeModels.PendingCheckFlow.Launcher() {
                    @Override
                    public FreeModels.Selection resolveNow(String chatId, String userModel,
                                                           String agentDefault, long nowMs) {
                        return FreeModels.resolveForOpenCode(userModel, agentDefault, snapshot,
                                liveIds, Collections.<String>emptySet(),
                                Collections.<String>emptySet(),
                                Collections.<String, Long>emptyMap(), nowMs, false);
                    }

                    @Override
                    public boolean launchOnce(String chatId, FreeModels.Selection sel,
                                              String text, List<String> files) {
                        if (!launchSucceeds) return false;
                        launched.add(sel.model + "::" + text);
                        return true;
                    }

                    @Override
                    public void onNote(String chatId, String text) {
                        notes.add(text);
                    }

                    @Override
                    public void onError(String chatId, String error, boolean offerRetry) {
                        errors.add(error);
                        lastRetryable = offerRetry;
                    }
                }
        );

        void becomeFresh() {
            snapshot = new FreeModels.CatalogSnapshot(
                    FreeModels.CatalogState.VERIFIED_FRESH, catalogue(), now);
            liveIds = Arrays.asList(DEEPSEEK, HY4, BIG_PICKLE);
        }
    }

    @Test
    public void firstMessageWaitsForCheckThenSendsExactlyOnce() {
        FakeCheckEnv env = new FakeCheckEnv();
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.CHECKING,
                env.flow.submit("c1", "", "", "Open WhatsApp", null));
        assertTrue(env.flow.isChecking("c1"));
        assertEquals("Open WhatsApp", env.savedText.get("c1"));
        assertTrue(env.launched.isEmpty());
        assertEquals(Collections.singletonList(FreeModels.MSG_CHECKING), env.notes);
        assertEquals(1, env.refreshTokens.size());

        int token = env.refreshTokens.get(0);
        env.becomeFresh();
        assertTrue(env.flow.onRefreshComplete("c1", token, "", ""));
        assertEquals(Collections.singletonList(DEEPSEEK + "::Open WhatsApp"), env.launched);
        assertFalse(env.flow.isChecking("c1"));
        assertFalse(env.savedText.containsKey("c1"));

        // Duplicate callback for same token must NEVER send a second time.
        assertFalse(env.flow.onRefreshComplete("c1", token, "", ""));
        assertEquals(1, env.launched.size());
    }

    @Test
    public void firstMessageFailureOffersRetryAndRepeatsWithSameMessage() {
        FakeCheckEnv env = new FakeCheckEnv();
        env.flow.submit("c1", "", "", "Check weather", null);
        int firstToken = env.refreshTokens.get(0);

        // Refresh completes while still missing/offline -> retryable failure, message kept.
        assertFalse(env.flow.onRefreshComplete("c1", firstToken, "", ""));
        assertTrue(env.flow.hasFailed("c1"));
        assertTrue(env.lastRetryable);
        assertEquals("Check weather", env.savedText.get("c1"));
        assertTrue(env.launched.isEmpty());

        // Try again repeats check with the exact same message.
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.CHECKING,
                env.flow.retry("c1", "", ""));
        assertEquals(2, env.refreshTokens.size());
        int secondToken = env.refreshTokens.get(1);
        env.becomeFresh();
        assertTrue(env.flow.onRefreshComplete("c1", secondToken, "", ""));
        assertEquals(Collections.singletonList(DEEPSEEK + "::Check weather"), env.launched);
    }

    @Test
    public void twoMessagesDuringCheckSendOnceCombined() {
        FakeCheckEnv env = new FakeCheckEnv();
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.CHECKING,
                env.flow.submit("c1", "", "", "First line", null));
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.QUEUED_INTO_CHECK,
                env.flow.submit("c1", "", "", "Second line", null));
        // Only ONE network refresh started.
        assertEquals(1, env.refreshTokens.size());
        assertEquals("First line\nSecond line", env.savedText.get("c1"));

        env.becomeFresh();
        assertTrue(env.flow.onRefreshComplete("c1", env.refreshTokens.get(0), "", ""));
        assertEquals(Collections.singletonList(DEEPSEEK + "::First line\nSecond line"), env.launched);
    }

    @Test
    public void stopDuringCheckCancelsInFlightCallback() {
        FakeCheckEnv env = new FakeCheckEnv();
        env.flow.submit("c1", "", "", "Send note", null);
        int token = env.refreshTokens.get(0);
        assertTrue(env.flow.stop("c1"));
        assertTrue(env.flow.hasFailed("c1"));

        // Even if the network returns fresh right after Stop, nothing is sent.
        env.becomeFresh();
        assertFalse(env.flow.onRefreshComplete("c1", token, "", ""));
        assertTrue(env.launched.isEmpty());
    }

    @Test
    public void deletedChatAndRestartDuringCheckBehaveSensibly() {
        FakeCheckEnv env = new FakeCheckEnv();
        env.flow.submit("c1", "", "", "Hello", null);
        int token = env.refreshTokens.get(0);
        env.chats.remove("c1");
        env.flow.deleted("c1");
        env.becomeFresh();
        assertFalse(env.flow.onRefreshComplete("c1", token, "", ""));
        assertTrue(env.launched.isEmpty());

        // Restart recovery keeps message and marks failed with Try again.
        FakeCheckEnv afterRestart = new FakeCheckEnv();
        afterRestart.flow.restoreAfterRestart("c1", "Saved message", Collections.<String>emptyList());
        assertTrue(afterRestart.flow.hasFailed("c1"));
        assertEquals("Saved message", afterRestart.savedText.get("c1"));
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.CHECKING,
                afterRestart.flow.retry("c1", "", ""));
        afterRestart.becomeFresh();
        assertTrue(afterRestart.flow.onRefreshComplete("c1", afterRestart.refreshTokens.get(0), "", ""));
        assertEquals(Collections.singletonList(DEEPSEEK + "::Saved message"), afterRestart.launched);
    }

    @Test
    public void ownModelNeverWaitsForStaleOrMissingList() {
        FakeCheckEnv env = new FakeCheckEnv();
        assertEquals(FreeModels.PendingCheckFlow.SubmitOutcome.SENT_NOW,
                env.flow.submit("c1", "anthropic/claude-sonnet-4-5", "", "Hi", null));
        assertTrue(env.refreshTokens.isEmpty());
        assertTrue(env.notes.isEmpty());
        assertEquals(Collections.singletonList("anthropic/claude-sonnet-4-5::Hi"), env.launched);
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

    // ------------------------------------------------------------------ Finding 2: single gatekeeper

    @Test
    public void singleGatekeeperAndAutoAssignmentRule() {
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

        // Stale or missing catalogue blocks BOTH Auto routes and direct checks.
        assertFalse(FreeModels.isFreeModelAllowed(stale, ids, DEEPSEEK, true));
        assertTrue(FreeModels.allowedFreeModels(stale, ids, true).isEmpty());
        assertFalse(FreeModels.isVerifiedFreeFresh(stale, ids, DEEPSEEK));
        assertTrue(FreeModels.allowedFreeModels(missing, ids, true).isEmpty());

        // decideAfterFailure refuses SWITCH_FREE when snapshot is stale.
        FreeModels.FailureDecision staleBusy = FreeModels.decideAfterFailure(
                false, false, "HTTP 503", DEEPSEEK, Collections.singleton(DEEPSEEK), 0,
                Collections.<String>emptySet(), Collections.<String, Long>emptyMap(),
                stale, ids, now, false, false, "");
        assertEquals(FreeModels.FailureAction.OFFER_LATER_OR_ACCOUNT, staleBusy.action);
        assertNull(staleBusy.nextModel);

        // Auto-assigned session is never mistaken for the user's explicit model choice.
        Sessions.Session ses = new Sessions.Session("s1", "opencode");
        ses.model = DEEPSEEK;
        assertFalse(FreeModels.isAutoAssigned(ses));
        ses.autoAssignedModel = true;
        assertTrue(FreeModels.isAutoAssigned(ses));
        ses.autoAssignedModel = false;
        ses.auto = true;
        ses.autoRoute = "opencode:" + DEEPSEEK;
        assertTrue(FreeModels.isAutoAssigned(ses));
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
        // Simulates ownStep followed by tool_use deduplication: still recorded, no duplicate bullet.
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
        holder.cancelAndKill(); // Wi-Fi dropped BEFORE start() finished publishing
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
            // Whichever thread won the lock, proc MUST have been killed.
            assertTrue("Process escaped cancel race on iteration " + i, proc.killed.get());
        }
    }

    // ------------------------------------------------------------------ Finding 6: READY checks

    @Test
    public void expectedFilesMustAllExistForReady() {
        assertTrue(EarlyDownload.hasExpectedFiles(true, true, true));
        assertFalse(EarlyDownload.hasExpectedFiles(false, true, true));
        assertFalse(EarlyDownload.hasExpectedFiles(true, false, true));
        assertFalse(EarlyDownload.hasExpectedFiles(true, true, false));
    }

    // ------------------------------------------------------------------ Finding 7: bounded 416, deadline, cancellable lock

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
                @Override
                public int code() {
                    return 416;
                }

                @Override
                public long contentLength() {
                    return 0;
                }

                @Override
                public InputStream stream() {
                    return new ByteArrayInputStream(new byte[0]);
                }

                @Override
                public void close() {
                }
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
            @Override
            public int code() {
                return 200;
            }

            @Override
            public long contentLength() {
                return 100;
            }

            @Override
            public InputStream stream() {
                return new InputStream() {
                    @Override
                    public int read() {
                        clock.addAndGet(500L);
                        return 'a';
                    }

                    @Override
                    public int read(byte[] b, int off, int len) {
                        clock.addAndGet(500L);
                        b[off] = 'a';
                        return 1;
                    }
                };
            }

            @Override
            public void close() {
            }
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

        // Now verify HTTP 206 appends to existing bytes.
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
    public void waitingInstallLockReportsReasonCancelsAndTimesOut() throws Exception {
        final ReentrantLock lock = new ReentrantLock();
        lock.lock(); // held by another thread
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

        // Run waiter on another thread because lock is held by current thread.
        final AtomicBoolean acquired = new AtomicBoolean(true);
        Thread waiter = new Thread(() -> acquired.set(Account.acquireInstallLock(
                lock, 10_000L, 20L, cancelled::get, System::currentTimeMillis, () -> waited.set(true))));
        waiter.start();
        waiter.join(2000L);
        canceler.join(1000L);
        assertTrue(waited.get());
        assertFalse(acquired.get());

        // Timeout case.
        final AtomicLong fakeClock = new AtomicLong(0L);
        final AtomicBoolean timedOutAcquired = new AtomicBoolean(true);
        Thread timeoutWaiter = new Thread(() -> timedOutAcquired.set(Account.acquireInstallLock(
                lock, 50L, 15L, () -> false, () -> fakeClock.addAndGet(30L), null)));
        timeoutWaiter.start();
        timeoutWaiter.join(2000L);
        assertFalse(timedOutAcquired.get());
        lock.unlock();
    }
}
