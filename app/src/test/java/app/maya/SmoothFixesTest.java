package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM regression tests for smooth operation on busy phones:
 * 1. Bubble chat list coalescing, diffing, row reuse, no double build per tap, and no main-thread file reads.
 */
public class SmoothFixesTest {

    // ---------------------------------------------------------------- Point 1: Bubble chat list

    @Test
    public void point1BubbleChatListCoalescesBurstsSkipsUnchangedAndAvoidsDoubleBuildOrFileReads() throws Exception {
        Bubble.ListRefresh refresh = new Bubble.ListRefresh();

        // Hidden panel: bursts never schedule a draw, just mark dirty for the next open.
        assertEquals(-1L, refresh.scheduleDelay(1000L, false));
        assertTrue(refresh.isDirty());
        assertFalse(refresh.isScheduled());

        // Visible first burst: first change schedules immediately (0 ms), rest of burst coalesces (-1).
        assertEquals(0L, refresh.scheduleDelay(1000L, true));
        assertTrue(refresh.isScheduled());
        assertEquals(-1L, refresh.scheduleDelay(1010L, true));
        assertEquals(-1L, refresh.scheduleDelay(1020L, true));

        String row1 = Bubble.chatRowSignature(1, "Chat A", false, false, false, false, false,
                1000L, "1m", "opencode", "Default", "", false, 2, "M:Hello");
        String row2 = Bubble.chatRowSignature(2, "Chat B", true, false, false, true, true,
                2000L, "now", "claude", "Sonnet", "Working", false, 5, "");
        String keyA = Bubble.chatListKey(Arrays.asList("a", "b"), Arrays.asList(row1, row2));

        // First draw builds the list.
        assertTrue(refresh.shouldDraw(keyA, false, 1000L));
        assertFalse(refresh.isScheduled());
        assertFalse(refresh.isDirty());

        // Burst arriving 30 ms after a draw is throttled to the remaining window, and further bursts coalesce.
        long delay = refresh.scheduleDelay(1030L, true);
        assertEquals(Bubble.ListRefresh.THROTTLE_MS - 30L, delay);
        assertEquals(-1L, refresh.scheduleDelay(1040L, true));

        // Unchanged list content skips rebuilding completely.
        assertFalse(refresh.shouldDraw(keyA, false, 1250L));

        // Changing one row changes the list key and triggers a rebuild, while the unchanged row keeps its signature.
        String row2Updated = Bubble.chatRowSignature(2, "Chat B", true, false, false, true, true,
                2100L, "now", "claude", "Sonnet", "Done", false, 6, "");
        String keyB = Bubble.chatListKey(Arrays.asList("a", "b"), Arrays.asList(row1, row2Updated));
        assertNotEquals(keyA, keyB);
        assertTrue(refresh.shouldDraw(keyB, false, 1300L));

        // Explicit invalidation (e.g. restyle or inline delete prompt) forces the next draw even with same key.
        refresh.invalidate();
        assertTrue(refresh.shouldDraw(keyB, false, 1400L));

        // Single-row list key differs from two-row key.
        assertNotEquals(keyB, Bubble.chatListKey(Collections.singletonList("a"), Collections.singletonList(row1)));

        // Wiring in Bubble.java: no synchronous renderSessionList in onChatsChanged, updateViewing before render,
        // row cache reuse, and no main-thread keptDrafts or Linux.installed in header/list drawing.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String onChanged = bubble.substring(bubble.indexOf("public void onChatsChanged()"),
                bubble.indexOf("private void restoreUnsent("));
        assertTrue("onChatsChanged schedules coalesced refresh", onChanged.contains("scheduleSessionListRefresh()"));
        assertFalse("onChatsChanged never rebuilds sessionList synchronously", onChanged.contains("renderSessionListNow("));

        String toggle = bubble.substring(bubble.indexOf("private void toggleSessionList()"),
                bubble.indexOf("private void cancelSessionListRefresh()"));
        assertTrue("toggleSessionList updates viewing before rendering so one tap never builds twice",
                toggle.indexOf("updateViewing()") < toggle.indexOf("renderSessionListNow("));

        String picker = bubble.substring(bubble.indexOf("private void showModelPicker()"),
                bubble.indexOf("private void closePicker()"));
        assertTrue("showModelPicker updates viewing before rendering",
                picker.indexOf("updateViewing()") < picker.indexOf("renderSessionListNow("));

        String render = bubble.substring(bubble.indexOf("private void renderSessionListNow("),
                bubble.indexOf("private View chatRow("));
        assertTrue("renderSessionListNow reuses cached row views", render.contains("sessionRowCache"));
        assertTrue("renderSessionListNow avoids ChatActivity.keptDrafts disk read",
                render.contains("Collections.emptyMap()"));

        String header = bubble.substring(bubble.indexOf("private void updateHeader()"),
                bubble.indexOf("private void paintHint()"));
        assertFalse("updateHeader uses cached linuxInstalled instead of Linux.installed disk stat",
                header.contains("Linux.installed("));
    }

    // ---------------------------------------------------------------- Point 2: Background window reads

    @Test
    public void point2AccessibilityWindowReadsRunOffMainNewestWinsAndApplyInOrder() throws Exception {
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch releaseFirst = new CountDownLatch(1);
            CountDownLatch secondDone = new CountDownLatch(2);
            AtomicInteger readCount = new AtomicInteger();
            AtomicReference<String> latestState = new AtomicReference<>("app.one");
            List<String> applied = Collections.synchronizedList(new ArrayList<>());
            List<Runnable> mainQueue = Collections.synchronizedList(new ArrayList<>());

            MayaService.WindowPoller<String> poller = new MayaService.WindowPoller<>(
                    bg,
                    () -> {
                        int n = readCount.incrementAndGet();
                        if (n == 1) {
                            firstStarted.countDown();
                            try {
                                releaseFirst.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                            return "snap-1:" + latestState.get();
                        }
                        return "snap-" + n + ":" + latestState.get();
                    },
                    r -> {
                        mainQueue.add(r);
                        secondDone.countDown();
                    },
                    applied::add);

            // Event 1 begins blocking read on background thread; caller returns immediately.
            poller.request();
            assertTrue(firstStarted.await(2, TimeUnit.SECONDS));

            // Burst of 20 newer events arrives while read 1 is blocked: newest event wins (only 1 follow-up read).
            for (int i = 2; i <= 21; i++) {
                latestState.set("app." + i);
                poller.request();
            }
            releaseFirst.countDown();
            assertTrue(secondDone.await(2, TimeUnit.SECONDS));
            // Give worker a moment to confirm no extra reads run.
            Thread.sleep(60);
            assertEquals("burst collapsed into initial read + one latest read", 2, readCount.get());
            assertEquals(2, mainQueue.size());

            // Out-of-order main-thread delivery: if newer snapshot applies first, older snapshot is dropped.
            mainQueue.get(1).run();
            mainQueue.get(0).run();
            assertEquals("stale snapshot dropped after newer one applied",
                    Collections.singletonList("snap-2:app.21"), applied);

            // Post-stop requests do nothing.
            poller.stop();
            poller.request();
            Thread.sleep(40);
            assertEquals(2, readCount.get());
        } finally {
            bg.shutdownNow();
        }

        // Wiring in MayaService.java: onAccessibilityEvent never calls getWindows/getRoot directly.
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        String onEvent = svc.substring(svc.indexOf("public void onAccessibilityEvent("),
                svc.indexOf("private WindowSnapshot readWindowSnapshot()"));
        assertFalse("onAccessibilityEvent must not call getWindows on main thread", onEvent.contains("getWindows("));
        assertFalse("onAccessibilityEvent must not call getRoot on main thread", onEvent.contains("getRoot("));
        assertTrue("onAccessibilityEvent delegates to windowPoller", onEvent.contains("windowPoller.request()"));
        assertTrue("onAccessibilityEvent keeps recheckLock on main thread", onEvent.contains("recheckLock()"));

        String apply = svc.substring(svc.indexOf("private void applyWindowSnapshot("),
                svc.indexOf("private String toast;"));
        assertTrue(apply.contains("bubble.onKeyboardTop(")
                && apply.contains("handBackBar.onKeyboardTop(")
                && apply.contains("bubble.onLauncherShown()")
                && apply.contains("LeaveSpeech.hush(")
                && apply.contains("lastOtherAppElapsed"));
    }
}
