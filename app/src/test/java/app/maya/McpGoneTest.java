package app.maya;

import org.junit.Test;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.*;

/**
 * Concurrency and hang-up tests for {@link McpServer#goneWatcher(Socket, InputStream)}.
 */
public class McpGoneTest {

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
}
