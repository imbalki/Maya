package app.maya;

import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

/**
 * Concurrency and hang-up tests for {@link McpServer#goneWatcher(Socket, InputStream)} and
 * {@link DirectPhone#runFinalStep}. All names and numbers are made up.
 */
public class McpGoneTest {

    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    @Test
    public void concurrentGoneChecksNeverHangAndNoticeRealHangUpAtOnce() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            BooleanSupplier gone = McpServer.goneWatcher(server, in);

            AtomicBoolean stop = new AtomicBoolean(false);
            AtomicBoolean sawTrueWhileOpen = new AtomicBoolean(false);
            AtomicLong maxCallMs = new AtomicLong(0L);
            AtomicInteger totalCalls = new AtomicInteger(0);

            ExecutorService pool = Executors.newFixedThreadPool(6);
            long runEnd = System.currentTimeMillis() + 2_000L;
            for (int t = 0; t < 6; t++) {
                pool.submit(() -> {
                    while (!stop.get() && System.currentTimeMillis() < runEnd) {
                        long t0 = System.currentTimeMillis();
                        boolean res = gone.getAsBoolean();
                        long dt = System.currentTimeMillis() - t0;
                        maxCallMs.accumulateAndGet(dt, Math::max);
                        totalCalls.incrementAndGet();
                        if (res) sawTrueWhileOpen.set(true);
                        try { Thread.sleep(5); } catch (InterruptedException e) { break; }
                    }
                });
            }
            pool.shutdown();
            assertTrue("polling threads finished cleanly", pool.awaitTermination(5, TimeUnit.SECONDS));

            assertFalse("open connection must not report hung up", sawTrueWhileOpen.get());
            assertTrue("many concurrent checks completed: " + totalCalls.get(), totalCalls.get() > 100);
            assertTrue("longest gone() check stayed well under 1 s (no 30 s hang): " + maxCallMs.get() + " ms",
                    maxCallMs.get() < 350L);

            // Real client hang-up must be noticed immediately and remain true forever.
            client.close();
            long closeT0 = System.currentTimeMillis();
            boolean noticed = false;
            while (System.currentTimeMillis() - closeT0 < 500L) {
                if (gone.getAsBoolean()) {
                    noticed = true;
                    break;
                }
                Thread.sleep(10);
            }
            long noticeMs = System.currentTimeMillis() - closeT0;
            assertTrue("real hang-up noticed at once (" + noticeMs + " ms)", noticed);
            assertTrue("hang-up noticed promptly: " + noticeMs + " ms", noticeMs < 350L);

            // Subsequent checks from multiple calls stay true immediately without touching the socket.
            long stickyT0 = System.currentTimeMillis();
            for (int i = 0; i < 20; i++) {
                assertTrue("hung-up state stays true once seen", gone.getAsBoolean());
            }
            assertTrue("sticky true checks return immediately", System.currentTimeMillis() - stickyT0 < 100L);
        }
    }

    @Test
    public void mcpServerUsesGoneWatcherWithoutRestoring30sTimeout() throws Exception {
        String src = TestFiles.read("src/main/java/app/maya/McpServer.java");
        assertTrue("McpServer wires goneWatcher", src.contains("goneWatcher(s, in)"));
        assertFalse("old racy gone(Socket, InputStream) removed", src.contains("private static boolean gone(Socket s, InputStream in)"));
    }

    @Test
    public void directPhoneMainThreadOverChecksOutsideStopAndLastKnownGoneWithoutSocketRead() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            McpServer.GoneCheck gone = McpServer.goneWatcher(server, in);

            // (a) Main thread check MUST NOT read the socket (completes in < 5 ms even while socket is open)
            long t0 = System.currentTimeMillis();
            assertFalse("open connection is not over on main thread",
                    DirectPhone.isOver(false, false, false, false, true, gone, false));
            assertTrue("main-thread check did not block on socket read", System.currentTimeMillis() - t0 < 20L);

            // (b) Outside-session Stop stops DirectPhone even when chat/run are null and socket is still open
            assertTrue("outside-session Stop must report over on main thread",
                    DirectPhone.isOver(false, false, false, true, true, gone, false));

            // (c) After real caller hang-up is noticed on the calling thread, main thread sees lastKnownGone=true without socket read
            client.close();
            assertTrue("calling thread notices real hang-up",
                    DirectPhone.isOver(false, false, false, false, false, gone, false));
            assertTrue("lastKnownGone stays true", McpServer.lastKnownGone(gone));
            assertTrue("main thread sees caller hang-up via lastKnownGone",
                    DirectPhone.isOver(false, false, false, false, true, gone, false));
            assertTrue("main thread also sees latched sawGone",
                    DirectPhone.isOver(false, false, false, false, true, null, true));
        }
    }

    private static final String FAKE_NAME = "Anna Example", FAKE_NUM = "+15550101234";

    /** Simulates DirectPhone's calling-thread vs main-thread split using DirectPhone.runFinalStep + McpServer.freshGone. */
    private static final class MainThreadFakePhone implements DirectRules.Phone {
        final ExecutorService mainThread = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "fake-main-thread");
            t.setDaemon(true);
            return t;
        });
        final AtomicReference<Thread> mainRef = new AtomicReference<>();
        final BooleanSupplier gone;
        final BooleanSupplier finalFreshGone;
        final AtomicInteger cards = new AtomicInteger();
        final AtomicInteger sends = new AtomicInteger();
        final AtomicReference<String> sentText = new AtomicReference<>();
        final Runnable beforeFinalCheck;
        final String words;
        volatile boolean sawGone;

        MainThreadFakePhone(BooleanSupplier gone, BooleanSupplier finalFreshGone, Runnable beforeFinalCheck) throws Exception {
            this("text Anna Example: hello", gone, finalFreshGone, beforeFinalCheck);
        }

        MainThreadFakePhone(String words, BooleanSupplier gone, BooleanSupplier finalFreshGone, Runnable beforeFinalCheck) throws Exception {
            this.words = words;
            this.gone = gone;
            this.finalFreshGone = finalFreshGone;
            this.beforeFinalCheck = beforeFinalCheck;
            CountDownLatch ready = new CountDownLatch(1);
            mainThread.submit(() -> { mainRef.set(Thread.currentThread()); ready.countDown(); });
            assertTrue(ready.await(2, TimeUnit.SECONDS));
        }

        void shutdown() { mainThread.shutdownNow(); }

        @Override public String chat() { return "chat-always"; }
        @Override public String mark() { return "m1"; }
        @Override public String taskWords() { return words; }
        @Override public String ownWords() { return words; }
        @Override public ContactNames.Read contacts(boolean ask) {
            return ContactNames.Read.of(Collections.singletonList(
                    new ContactNames.Person(FAKE_NAME, Collections.singletonList(FAKE_NUM))));
        }
        @Override public ContactNames.NumberNorm numbers() { return ContactNames.PLUS_ONLY; }
        @Override public String region() { return null; }
        @Override public DirectRules.Answer choose(SendRules.Channel ch, List<DirectRules.Target> from) {
            cards.incrementAndGet();
            throw new AssertionError("unexpected choose card");
        }
        @Override public String ready(SendRules.Channel ch) { return null; }
        @Override public DirectRules.Answer card(SendRules.Channel ch, DirectRules.Target t, String text, DirectRules.Went earlier) {
            cards.incrementAndGet();
            throw new AssertionError("unexpected approval card for Always contact");
        }
        @Override public DirectRules.Answer newWords(DirectRules.Target t, String text) {
            cards.incrementAndGet();
            throw new AssertionError("unexpected newWords card");
        }
        @Override public boolean over() {
            boolean onMain = Thread.currentThread() == mainRef.get();
            if (sawGone) return true;
            if (DirectPhone.isOver(false, false, false, false, onMain, gone, false)) {
                sawGone = true;
                return true;
            }
            return false;
        }
        @Override public boolean locked() { return false; }
        @Override public boolean paused() { return false; }
        @Override public boolean has(DirectRules.Target t) { return true; }
        @Override public void notedAlways(SendRules.Channel ch, DirectRules.Target t, String text) {}
        @Override public void notedNever(SendRules.Channel ch, DirectRules.Target t) {}

        @Override
        public DirectRules.Went go(SendRules.Channel ch, String number, String text, BooleanSupplier still)
                throws InterruptedException {
            final DirectRules.Went[] how = {DirectRules.Went.FAILED};
            return DirectPhone.runFinalStep(
                    r -> mainThread.execute(() -> {
                        if (beforeFinalCheck != null) beforeFinalCheck.run();
                        r.run();
                    }),
                    still,
                    () -> false, // worker stopped polling before hang-up (reproduces busy main thread gap)
                    () -> {
                        assertEquals("fresh final check is initiated from main thread", mainRef.get(), Thread.currentThread());
                        if (sawGone) return true;
                        if (finalFreshGone.getAsBoolean()) {
                            sawGone = true;
                            return true;
                        }
                        return false;
                    },
                    () -> !over(),
                    how,
                    () -> {
                        sends.incrementAndGet();
                        sentText.set(text);
                        how[0] = DirectRules.Went.OUT;
                    });
        }
    }

    @Test
    public void hangUpAfterWorkerProbeBeforeFinalCheckStopsAlwaysText() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        rules.putAlways(SendRules.Channel.SMS, FAKE_NAME, FAKE_NUM);
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            McpServer.GoneCheck gone = McpServer.goneWatcher(server, in);

            MainThreadFakePhone phone = new MainThreadFakePhone(gone,
                    () -> McpServer.freshGone(gone, McpServer.FINAL_GONE_TIMEOUT_MS),
                    () -> {
                        // Caller hangs up after the last worker probe and right before the final main-thread check!
                        try { client.close(); Thread.sleep(20); } catch (Exception ignored) {}
                    });
            try {
                String res = DirectRules.run(phone, rules, new DirectRules.Memory(),
                        SendRules.Channel.SMS, FAKE_NAME, "hello world");
                assertEquals("no SMS may go out after hang-up", 0, phone.sends.get());
                assertEquals("no card shown for Always contact", 0, phone.cards.get());
                assertTrue("reply states honestly not sent: " + res, res.startsWith("Not sent"));
                assertTrue("hung-up stays true once seen", gone.lastKnown());
            } finally {
                phone.shutdown();
            }
        }
    }

    @Test
    public void hangUpAfterWorkerProbeBeforeFinalCheckStopsAlwaysCall() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        rules.putAlways(SendRules.Channel.CALL, FAKE_NAME, FAKE_NUM);
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            McpServer.GoneCheck gone = McpServer.goneWatcher(server, in);

            MainThreadFakePhone phone = new MainThreadFakePhone("call Anna Example", gone,
                    () -> McpServer.freshGone(gone, McpServer.FINAL_GONE_TIMEOUT_MS),
                    () -> {
                        try { client.close(); Thread.sleep(20); } catch (Exception ignored) {}
                    });
            try {
                String res = DirectRules.run(phone, rules, new DirectRules.Memory(),
                        SendRules.Channel.CALL, FAKE_NAME, null);
                assertEquals("no call may go out after hang-up", 0, phone.sends.get());
                assertEquals("no card shown for Always contact", 0, phone.cards.get());
                assertTrue("reply states honestly not called: " + res, res.startsWith("Not called"));
                assertTrue("hung-up stays true once seen", gone.lastKnown());
            } finally {
                phone.shutdown();
            }
        }
    }

    @Test
    public void hangUpWhileAnotherThreadIsProbingStillStopsAlwaysText() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        rules.putAlways(SendRules.Channel.SMS, FAKE_NAME, FAKE_NUM);
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            McpServer.GoneCheck gone = McpServer.goneWatcher(server, in);

            AtomicReference<Thread> otherProbe = new AtomicReference<>();
            MainThreadFakePhone phone = new MainThreadFakePhone(gone,
                    () -> McpServer.freshGone(gone, McpServer.FINAL_GONE_TIMEOUT_MS),
                    () -> {
                        // Start another thread in the middle of a 50 ms probe right as the client closes.
                        CountDownLatch started = new CountDownLatch(1);
                        Thread t = new Thread(() -> {
                            started.countDown();
                            gone.getAsBoolean();
                        }, "concurrent-probe");
                        otherProbe.set(t);
                        t.start();
                        try {
                            started.await(1, TimeUnit.SECONDS);
                            Thread.sleep(5);
                            client.close();
                        } catch (Exception ignored) {}
                    });
            try {
                String res = DirectRules.run(phone, rules, new DirectRules.Memory(),
                        SendRules.Channel.SMS, FAKE_NAME, "hello concurrent");
                if (otherProbe.get() != null) otherProbe.get().join(1_000);
                assertEquals("fresh final check waits for concurrent probe and stops SMS", 0, phone.sends.get());
                assertTrue("reply states honestly not sent: " + res, res.startsWith("Not sent"));
                assertTrue("hung-up stays true once seen", gone.lastKnown());
            } finally {
                phone.shutdown();
            }
        }
    }

    @Test
    public void callerStillAliveSendsAlwaysTextExactlyOnceWithoutCard() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        rules.putAlways(SendRules.Channel.SMS, FAKE_NAME, FAKE_NUM);
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket client = new Socket(InetAddress.getLoopbackAddress(), ss.getLocalPort());
             Socket server = ss.accept()) {
            server.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(server.getInputStream());
            McpServer.GoneCheck gone = McpServer.goneWatcher(server, in);

            MainThreadFakePhone phone = new MainThreadFakePhone(gone,
                    () -> McpServer.freshGone(gone, McpServer.FINAL_GONE_TIMEOUT_MS),
                    null);
            try {
                String res = DirectRules.run(phone, rules, new DirectRules.Memory(),
                        SendRules.Channel.SMS, FAKE_NAME, "whole message stays intact");
                assertEquals("text goes out exactly once", 1, phone.sends.get());
                assertEquals("whole text intact", "whole message stays intact", phone.sentText.get());
                assertEquals("no new card for Always contact", 0, phone.cards.get());
                assertTrue("reply confirms sent: " + res, res.startsWith("Sent."));
                assertFalse("connection still open", gone.lastKnown());
            } finally {
                phone.shutdown();
            }
        }
    }

    @Test
    public void unresponsiveProbeCountsAsGoneWithin500msAndNeverSendsLater() throws Exception {
        SendRules.Store rules = new SendRules.Store(new File(dir.newFolder(), "rules.tsv"));
        rules.putAlways(SendRules.Channel.SMS, FAKE_NAME, FAKE_NUM);

        CountDownLatch stuck = new CountDownLatch(1);
        AtomicReference<Thread> probeThread = new AtomicReference<>();
        BooleanSupplier neverAnswers = () -> {
            probeThread.set(Thread.currentThread());
            try { stuck.await(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            return false;
        };

        MainThreadFakePhone phone = new MainThreadFakePhone(null,
                () -> McpServer.freshGone(neverAnswers, McpServer.FINAL_GONE_TIMEOUT_MS),
                null);
        try {
            long t0 = System.currentTimeMillis();
            String res = DirectRules.run(phone, rules, new DirectRules.Memory(),
                    SendRules.Channel.SMS, FAKE_NAME, "must not send on stuck probe");
            long dt = System.currentTimeMillis() - t0;

            assertEquals("nothing sent when probe never answers", 0, phone.sends.get());
            assertTrue("reply states honestly not sent: " + res, res.startsWith("Not sent"));
            assertTrue("timed out around 500 ms (got " + dt + " ms)", dt >= 400L && dt < 1_500L);
            assertNotNull("probe ran on a background thread", probeThread.get());
            assertNotEquals("socket probe must NOT run on the main thread", phone.mainRef.get(), probeThread.get());

            // Release the stuck probe and verify nothing is sent later.
            stuck.countDown();
            Thread.sleep(100);
            assertEquals("still never sent at any later moment", 0, phone.sends.get());
        } finally {
            stuck.countDown();
            phone.shutdown();
        }
    }
}
