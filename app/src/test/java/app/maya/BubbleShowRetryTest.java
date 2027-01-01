package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/**
 * Unit tests for BubbleShowRetry and MayaService/Bubble BadTokenException recovery:
 * 1) Null-safe bubble access and pending confirm/question cards queued while bubble is null.
 * 2) Bubble.remove() kept non-nulling as in 49b2c0af, with failed-show cleanup in its own helper.
 * 3) Retry order 1s, 2s, 4s then steady every 10s while connected.
 * 4) Second onServiceConnected on the same service object removes the old dead-token bubble and shows a new one.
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
    public void retryOrderIs1s2s4sThenEvery10sWhileConnected() {
        FakeScheduler sched = new FakeScheduler();
        AtomicInteger attempts = new AtomicInteger();
        AtomicBoolean connected = new AtomicBoolean(true);
        BubbleShowRetry retry = new BubbleShowRetry(
                BubbleShowRetry.DELAYS_MS,
                connected::get,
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

        // After the 3rd retry (4s), must keep retrying every 10s while the same service is connected.
        assertTrue(sched.fireNext());
        assertEquals(4, attempts.get());
        assertNotNull("must keep retrying every 10s after 4s", sched.pending);
        assertEquals(Arrays.asList(1000L, 2000L, 4000L, 10_000L), sched.delays);

        assertTrue(sched.fireNext());
        assertEquals(5, attempts.get());
        assertEquals(Arrays.asList(1000L, 2000L, 4000L, 10_000L, 10_000L), sched.delays);

        // Once disconnected / replaced, steady 10s retries stop immediately.
        connected.set(false);
        assertTrue(sched.fireNext());
        assertEquals("must stop retrying once service is no longer connected", 5, attempts.get());
        assertNull(sched.pending);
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

        oldIsCurrent.set(false);
        assertTrue(schedOld.fireNext());
        assertEquals("old service must not attempt again after replacement", 1, oldAttempts.get());
        assertNull("old service must not schedule further retries", schedOld.pending);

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
    public void point1PendingCardsWaitForBubbleAndNeverShowOrApproveIfCancelled() {
        BubbleShowRetry.PendingCards<String> queue = new BubbleShowRetry.PendingCards<>();
        List<String> shown = new ArrayList<>();
        AtomicBoolean confirmOpen = new AtomicBoolean(true);
        AtomicBoolean questionOpen = new AtomicBoolean(true);
        Object confirmKey = new Object();
        Object questionKey = new Object();

        queue.enqueue(confirmKey, confirmOpen::get, b -> shown.add("confirm@" + b));
        queue.enqueue(questionKey, questionOpen::get, b -> shown.add("question@" + b));

        // While bubble is null, nothing is shown or approved.
        assertTrue("cards must not count as shown before bubble arrives", shown.isEmpty());
        assertEquals(2, queue.size());

        // Question times out / closes before bubble arrives: must never show when bubble comes.
        questionOpen.set(false);
        queue.cancel(questionKey);
        assertEquals(1, queue.size());

        // Bubble arrives on retry: only the still-open confirm card is delivered.
        queue.deliverTo("bubble-1");
        assertEquals(Arrays.asList("confirm@bubble-1"), shown);
        assertEquals(0, queue.size());

        // Deliver again on reconnect does not duplicate already-delivered card.
        queue.deliverTo("bubble-2");
        assertEquals(Arrays.asList("confirm@bubble-1"), shown);
    }

    @Test
    public void retryWhileLockedDeliversManualConfirmationAndWaitingNotice() throws Exception {
        String card = confirmCardMethod();
        String dispatch = card.substring(card.indexOf("main.post("), card.indexOf("String ended = null;"));
        int queued = dispatch.indexOf("pendingCards.enqueue(");
        assertTrue(queued >= 0);
        String delivery = dispatch.substring(queued);
        java.util.regex.Matcher countdownArg = java.util.regex.Pattern.compile(
                "b\\.askConfirm\\(cardId, text, chat, (cd|0), cb").matcher(delivery);
        assertTrue(countdownArg.find());
        int seconds = "cd".equals(countdownArg.group(1)) ? 5 : 0;
        Bubble.Countdown countdown = new Bubble.Countdown();
        CardAnswer.Gate gate = new CardAnswer.Gate();
        BubbleShowRetry.PendingCards<Boolean> queue = new BubbleShowRetry.PendingCards<>();
        queue.enqueue(gate, gate::isOpen, locked -> {
            if (seconds > 0) countdown.start(seconds, 1000L, locked);
            countdown.sync(false, locked, 1000L);
        });
        queue.deliverTo(true);
        countdown.sync(false, true, 61_000L);
        if (countdown.expired(61_000L)) gate.tryAnswer();
        assertTrue("the delivered card still awaits its own answer", gate.isOpen());
        assertFalse(countdown.active());

        assertTrue("only the direct branch advertises a countdown", dispatch.indexOf("Triggers.approvalShown(") < queued);
        assertEquals(1, dispatch.split("Triggers\\.approvalShown\\(", -1).length - 1);

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertTrue(delivery.contains("pressAfterApprove, reaskOf, true)"));
        assertTrue(bubble.contains("if (noticeOnDelivery && cb.isOpen()) noticeWaitingCard(c);"));
        assertTrue(bubble.contains("Triggers.approvalShown(svc, card.id, card.chat, card.text, 0,"));
    }

    @Test
    public void queuedConfirmationClosesOnTimeoutOrStopBeforeRetry() throws Exception {
        for (boolean stopped : new boolean[]{false, true}) {
            BubbleShowRetry.PendingCards<String> queue = new BubbleShowRetry.PendingCards<>();
            CardAnswer.Gate gate = new CardAnswer.Gate();
            queue.enqueue(gate, gate::isOpen, b -> fail("a closed card was delivered"));
            assertTrue(gate.tryClose());
            if (!stopped) queue.cancel(gate);
            queue.deliverTo("bubble"); // Stop can close the gate before the main-thread cancellation runs.
            assertEquals(0, queue.size());
            assertFalse(gate.tryAnswer());
        }
        String card = confirmCardMethod();
        assertTrue(card.contains("System.currentTimeMillis() >= end || McpServer.over(run)"));
        assertTrue(card.contains("else if (key != null) ended = Background.outsideStopped(key);"));
        String cleanup = card.substring(card.indexOf("} finally {"));
        assertTrue(cleanup.contains("gate.tryClose()"));
        assertTrue(cleanup.contains("pendingCards.cancel(cb)"));
    }

    @Test
    public void confirmationWithBubbleAlreadyShownKeepsCountdown() throws Exception {
        assertTrue(confirmCardMethod().contains("bubble.askConfirm(cardId, text, chat, cd, cb"));
        Bubble.Countdown countdown = new Bubble.Countdown();
        countdown.start(5, 1000L, true);
        countdown.sync(false, true, 1000L);
        assertTrue(countdown.running());
        assertFalse(countdown.expired(5999L));
        assertTrue(countdown.expired(6000L));
    }

    @Test
    public void failedShowUnregistersLiveVoiceUiBeforeRetry() throws Exception {
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String cleanup = bubble.substring(bubble.indexOf("private void cleanupFailedShow()"),
                bubble.indexOf("private ControlStrip controlStrip;"));
        assertTrue(cleanup.contains("CodexLive.removeUi(liveUi);"));
        assertTrue(cleanup.contains("liveUi = null;"));
    }

    private static String confirmCardMethod() throws Exception {
        String service = TestFiles.read("src/main/java/app/maya/MayaService.java");
        return service.substring(service.indexOf("private String card(String text"),
                service.indexOf("static final class QuestionAnswer"));
    }

    @Test
    public void point4SecondConnectOnSameServiceRemovesOldBubbleAndShowsNewOne() {
        FakeScheduler sched = new FakeScheduler();
        AtomicReference<String> activeBubble = new AtomicReference<>();
        List<String> removedBubbles = new ArrayList<>();
        AtomicInteger createdSeq = new AtomicInteger();

        Runnable onConnect = () -> {
            String old = activeBubble.getAndSet(null);
            if (old != null) removedBubbles.add(old);
            BubbleShowRetry retry = new BubbleShowRetry(
                    BubbleShowRetry.DELAYS_MS,
                    () -> true,
                    () -> {
                        activeBubble.set("bubble-" + createdSeq.incrementAndGet());
                        return true;
                    },
                    sched::post,
                    sched::cancel);
            retry.start();
        };

        onConnect.run();
        assertEquals("bubble-1", activeBubble.get());
        assertTrue(removedBubbles.isEmpty());

        // Second onServiceConnected on the same service object must remove dead bubble-1 and create bubble-2.
        onConnect.run();
        assertEquals(Arrays.asList("bubble-1"), removedBubbles);
        assertEquals("bubble-2", activeBubble.get());
    }

    @Test
    public void serviceBubbleAndCallersMatchAllFourCorrections() throws Exception {
        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java").replace("\r", "");
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java").replace("\r", "");
        String codexLive = TestFiles.read("src/main/java/app/maya/CodexLive.java").replace("\r", "");

        // Point 1: null-safe bubble access in MayaService + CodexLive.questionOptions + pendingCards delivery.
        assertTrue("MayaService declares bubble volatile", svc.contains("private volatile Bubble bubble;"));
        assertTrue("MayaService queues cards while bubble is null and delivers them when bubble arrives",
                svc.contains("pendingCards.enqueue(")
                        && svc.contains("pendingCards.cancel(")
                        && svc.contains("pendingCards.deliverTo("));
        assertTrue("MayaService guards bubble in applyWindowSnapshot and onScreenTouched",
                svc.contains("if (bubble != null) bubble.onKeyboardTop(")
                        && svc.contains("if (bubble != null) bubble.flushCurrentDraft();")
                        && svc.contains("(bubble != null && bubble.confirming())"));
        assertTrue("CodexLive.questionOptions guards null Bubble",
                codexLive.contains("static List<String> questionOptions(Bubble b) {\n        if (b == null) return null;"));

        // Point 2: Bubble.remove() must NOT null out root/hub/controlStrip/arcs/dismissWindow/thumbWindow;
        // failed show() cleans up via cleanupFailedShow().
        String removeMethod = bubble.substring(bubble.indexOf("    void remove() {"),
                bubble.indexOf("    private void cleanupFailedShow() {"));
        assertFalse("Bubble.remove must keep root non-null as in 49b2c0af", removeMethod.contains("root = null;"));
        assertFalse("Bubble.remove must keep hub non-null as in 49b2c0af", removeMethod.contains("hub = null;"));
        assertFalse("Bubble.remove must keep controlStrip non-null as in 49b2c0af", removeMethod.contains("controlStrip = null;"));
        assertFalse("Bubble.remove must keep arcs non-null as in 49b2c0af", removeMethod.contains("arcs = null;"));
        assertTrue("Bubble.show catches only BadTokenException and calls cleanupFailedShow",
                bubble.contains("catch (WindowManager.BadTokenException e) {\n            cleanupFailedShow();\n            throw e;"));

        // Point 3: steady 10s retry constant.
        assertEquals(10_000L, BubbleShowRetry.STEADY_DELAY_MS);

        // Point 4: onServiceConnected removes old bubble and cancels old retry before starting a new one.
        String onConnect = svc.substring(svc.indexOf("protected void onServiceConnected()"),
                svc.indexOf("private boolean tryShowBubble()"));
        assertTrue("onServiceConnected cancels prior bubbleRetry and removes existing bubble",
                onConnect.contains("if (bubbleRetry != null) bubbleRetry.cancel();")
                        && onConnect.contains("if (bubble != null) {\n            bubble.remove();\n            bubble = null;\n        }"));
        assertTrue("MayaService cancels bubbleRetry in onUnbind and onDestroy and guards instance clear",
                svc.contains("if (bubbleRetry != null) bubbleRetry.cancel();")
                        && svc.contains("if (instance == this) instance = null;"));
    }
}
