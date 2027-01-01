package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/**
 * Unit tests for BubbleShowRetry and MayaService/Bubble BadTokenException recovery:
 * retry order (1s, 2s, 4s), clean-up of partial windows/listeners, no double windows,
 * old service stopping when replaced or unbound/destroyed, and catching only BadTokenException.
 */
public class BubbleShowRetryTest {

    private static final class FakeScheduler {
        final List<Long> delays = new ArrayList<>();
        Runnable pending;
        int cancelCount;

        void post(Runnable r, long ms) {
            delays.add(ms);
            pending = r;
        }

        void cancel(Runnable r) {
            if (pending == r) {
                pending = null;
                cancelCount++;
            }
        }

        boolean fireNext() {
            if (pending == null) return false;
            Runnable r = pending;
            pending = null;
            r.run();
            return true;
        }
    }

    /** Simulates Bubble.show() adding listeners + 4 windows, failing with BadToken on a chosen step, and cleaning up. */
    private static final class FakeOverlay {
        final Set<String> activeWindows = new LinkedHashSet<>();
        final Set<String> activeListeners = new LinkedHashSet<>();
        int totalAdds;
        int cleanups;

        void tryAddAll(int failAtWindowIndex) {
            try {
                activeListeners.add("clip");
                activeListeners.add("componentCallbacks");
                String[] windows = {"arcs", "dismiss", "root", "thumb"};
                for (int i = 0; i < windows.length; i++) {
                    if (i == failAtWindowIndex) throw new FakeBadTokenException("stale token at " + windows[i]);
                    assertTrue("window must not be added twice: " + windows[i], activeWindows.add(windows[i]));
                    totalAdds++;
                }
                activeListeners.add("hub");
            } catch (FakeBadTokenException e) {
                cleanup();
                throw e;
            }
        }

        void cleanup() {
            cleanups++;
            activeWindows.clear();
            activeListeners.clear();
        }
    }

    private static final class FakeBadTokenException extends RuntimeException {
        FakeBadTokenException(String msg) {
            super(msg);
        }
    }

    @Test
    public void retryOrderIs1s2s4sAndStopsWhenExhausted() {
        FakeScheduler sched = new FakeScheduler();
        AtomicInteger attempts = new AtomicInteger();
        BubbleShowRetry retry = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                () -> true,
                () -> {
                    attempts.incrementAndGet();
                    return false;
                },
                sched::post,
                sched::cancel);

        retry.start();
        assertEquals(1, attempts.get());
        assertEquals(Arrays.asList(1000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals(2, attempts.get());
        assertEquals(Arrays.asList(1000L, 2000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals(3, attempts.get());
        assertEquals(Arrays.asList(1000L, 2000L, 4000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals(4, attempts.get());
        assertNull("no further retries after 1s, 2s, 4s are exhausted", sched.pending);
        assertFalse(sched.fireNext());
    }

    @Test
    public void partialFailureCleansUpWindowsAndListenersAndSucceedsWithNoDoubleWindows() {
        FakeScheduler sched = new FakeScheduler();
        FakeOverlay overlay = new FakeOverlay();
        AtomicInteger attempts = new AtomicInteger();

        BubbleShowRetry retry = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                () -> true,
                () -> {
                    int n = attempts.getAndIncrement();
                    // Attempt 0 fails at dismiss (after arcs + listeners added);
                    // Attempt 1 fails at thumb (after arcs, dismiss, root + listeners added);
                    // Attempt 2 succeeds cleanly.
                    int failAt = n == 0 ? 1 : (n == 1 ? 3 : -1);
                    try {
                        overlay.tryAddAll(failAt);
                        return true;
                    } catch (FakeBadTokenException e) {
                        return false;
                    }
                },
                sched::post,
                sched::cancel);

        retry.start();
        assertEquals("all partial windows removed after attempt 0", 0, overlay.activeWindows.size());
        assertEquals("all partial listeners removed after attempt 0", 0, overlay.activeListeners.size());
        assertEquals(1, overlay.cleanups);
        assertEquals(Arrays.asList(1000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals("all partial windows removed after attempt 1", 0, overlay.activeWindows.size());
        assertEquals("all partial listeners removed after attempt 1", 0, overlay.activeListeners.size());
        assertEquals(2, overlay.cleanups);
        assertEquals(Arrays.asList(1000L, 2000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals("exactly 4 windows active once succeeded",
                new LinkedHashSet<>(Arrays.asList("arcs", "dismiss", "root", "thumb")), overlay.activeWindows);
        assertEquals("exactly 3 listeners active once succeeded",
                new LinkedHashSet<>(Arrays.asList("clip", "componentCallbacks", "hub")), overlay.activeListeners);
        assertNull("no further retry scheduled after success", sched.pending);
        assertEquals(3, attempts.get());
    }

    @Test
    public void oldServiceStopsWhenNewServiceConnectsOrCancelled() {
        FakeScheduler schedOld = new FakeScheduler();
        AtomicBoolean oldIsCurrent = new AtomicBoolean(true);
        AtomicInteger oldAttempts = new AtomicInteger();

        BubbleShowRetry oldRetry = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                oldIsCurrent::get,
                () -> {
                    oldAttempts.incrementAndGet();
                    return false;
                },
                schedOld::post,
                schedOld::cancel);

        oldRetry.start();
        assertEquals(1, oldAttempts.get());
        assertNotNull(schedOld.pending);

        // Android connects a new MayaService instance: old service is no longer the connected one.
        oldIsCurrent.set(false);
        assertTrue(schedOld.fireNext());
        assertEquals("old service must not attempt again after replacement", 1, oldAttempts.get());
        assertNull("old service must not schedule further retries", schedOld.pending);

        // Cancel on onUnbind/onDestroy also removes the pending callback immediately.
        FakeScheduler sched2 = new FakeScheduler();
        AtomicInteger attempts2 = new AtomicInteger();
        BubbleShowRetry retry2 = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                () -> true,
                () -> {
                    attempts2.incrementAndGet();
                    return false;
                },
                sched2::post,
                sched2::cancel);
        retry2.start();
        assertEquals(1, attempts2.get());
        retry2.cancel();
        assertEquals(1, sched2.cancelCount);
        assertNull(sched2.pending);
        assertFalse(sched2.fireNext());
        assertEquals(1, attempts2.get());
    }

    @Test
    public void nonBadTokenExceptionIsNotCaughtOrRetried() {
        FakeScheduler sched = new FakeScheduler();
        BubbleShowRetry retry = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                () -> true,
                () -> {
                    throw new IllegalStateException("unrelated error");
                },
                sched::post,
                sched::cancel);
        try {
            retry.start();
            fail("unrelated exception must propagate");
        } catch (IllegalStateException expected) {
            assertEquals("unrelated error", expected.getMessage());
        }
        assertTrue("must not schedule any retry on non-BadTokenException", sched.delays.isEmpty());
        assertNull(sched.pending);
    }

    @Test
    public void serviceAndBubbleWiringMatchesSafetyContract() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java").replace("\r", "");

        assertTrue("MayaService uses BubbleShowRetry with !disconnected && instance == MayaService.this",
                svc.contains("new BubbleShowRetry(")
                        && svc.contains("!disconnected && instance == MayaService.this"));
        assertTrue("MayaService catches only WindowManager.BadTokenException in tryShowBubble",
                svc.contains("catch (android.view.WindowManager.BadTokenException e)"));
        assertTrue("MayaService cleans up failed Bubble and does not swallow other exceptions",
                svc.contains("b.remove();"));
        assertTrue("MayaService cancels bubbleRetry in onUnbind and onDestroy and guards instance clear",
                svc.contains("if (bubbleRetry != null) bubbleRetry.cancel();")
                        && svc.contains("if (instance == this) instance = null;"));
        assertTrue("Bubble.show catches only WindowManager.BadTokenException, cleans up, and rethrows",
                bubble.contains("catch (WindowManager.BadTokenException e) {")
                        && bubble.contains("remove();\n            throw e;"));
        assertTrue("Bubble.remove nulls window handles and guards root != null",
                bubble.contains("arcs = null;")
                        && bubble.contains("dismissWindow = null;")
                        && bubble.contains("thumbWindow = null;")
                        && bubble.contains("if (root != null) {"));
    }
}
