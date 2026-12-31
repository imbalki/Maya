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

        // Hidden panel: bursts never schedule a draw; the next open draws it.
        assertEquals(-1L, refresh.scheduleDelay(1000L, false));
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
        assertFalse("renderSessionListNow must not pass an empty drafts map",
                render.contains("Collections.emptyMap()"));
        assertTrue("renderSessionListNow passes the cached list drafts",
                render.contains("new MainActivity.ChatLists(sessions, this, listDrafts)"));

        String header = bubble.substring(bubble.indexOf("private void updateHeader()"),
                bubble.indexOf("private void paintHint()"));
        assertFalse("updateHeader uses cached linuxInstalled instead of Linux.installed disk stat",
                header.contains("Linux.installed("));
    }

    @Test
    public void bubbleListDraftsLoadOffMainThreadShowDraftOnlyChatsAndRedrawWhenChanged() throws Exception {
        java.util.Map<String, ChatActivity.Draft> none = Collections.emptyMap();
        java.util.Map<String, ChatActivity.Draft> with = new java.util.HashMap<>();
        with.put("draft-only", new ChatActivity.Draft("half typed", 0));
        assertTrue("no drafts both ways", Bubble.sameDrafts(none, none));
        assertTrue("same words and files are not a change", Bubble.sameDrafts(with,
                Collections.singletonMap("draft-only", new ChatActivity.Draft("half typed", 0))));
        assertFalse("typing a draft is a change", Bubble.sameDrafts(none, with));
        assertFalse("clearing a draft is a change", Bubble.sameDrafts(with, none));
        assertFalse("changing a draft is a change", Bubble.sameDrafts(with,
                Collections.singletonMap("draft-only", new ChatActivity.Draft("other words", 0))));
        assertFalse("attaching a file is a change", Bubble.sameDrafts(with,
                Collections.singletonMap("draft-only", new ChatActivity.Draft("half typed", 1))));
        assertNotEquals(Bubble.draftSignature(with.get("draft-only")),
                Bubble.draftSignature(new ChatActivity.Draft("half typed", 1)));
        assertNotEquals(Bubble.draftSignature(with.get("draft-only")), Bubble.draftSignature(null));

        // Membership rule shared with the Chats tab: a chat with no messages shows only while its draft exists.
        Sessions.Session draftOnly = new Sessions.Session("draft-only", "opencode");
        assertTrue("draft-only chat kept in list", MainActivity.hasKeptDraft(draftOnly, with));
        assertFalse("draft-only chat hidden once cleared", MainActivity.hasKeptDraft(draftOnly, none));
        assertFalse("blank draft does not keep a chat",
                MainActivity.hasKeptDraft(draftOnly, Collections.singletonMap("draft-only", new ChatActivity.Draft("   ", 0))));
        assertTrue("attachments alone keep a draft-only chat",
                MainActivity.hasKeptDraft(draftOnly, Collections.singletonMap("draft-only", new ChatActivity.Draft("", 2))));

        // Wiring: drafts loaded on the list's background thread, last map kept, list redraws on change and on open.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String bg = bubble.substring(bubble.indexOf("private void checkBackground(boolean now)"),
                bubble.indexOf("private void paintBackgroundChip()"));
        assertTrue("background thread loads kept draft texts", bg.contains("ChatActivity.keptDraftTexts()"));
        assertTrue("draft texts load before main-thread delivery", bg.indexOf("ChatActivity.keptDraftTexts()") < bg.indexOf("svc.runOnMain("));
        assertTrue("in-memory trays merge on main thread", bg.indexOf("svc.runOnMain(") < bg.indexOf("ChatActivity.keptDrafts(texts)"));
        assertTrue("last map kept and compared", bg.contains("sameDrafts(listDrafts, drafts)") && bg.contains("listDrafts = drafts"));
        assertTrue("changed drafts redraw the open list", bg.contains("draftsChanged")
                && bg.contains("expanded && showingList") && bg.contains("scheduleSessionListRefresh()"));
        String render = bubble.substring(bubble.indexOf("private void renderSessionListNow("),
                bubble.indexOf("private View chatRow("));
        assertTrue("row signatures include the chat's draft", render.contains("draftSignature(listDrafts.get(ses.id))"));
        assertTrue("bubble list row shows the draft-only title and line",
                bubble.contains("chatColumn(ses, listDrafts.get(ses.id))")
                        && bubble.contains("MainActivity.chatRowTitle(ses, draft)")
                        && bubble.contains("MainActivity.draftLine(svc, draft)"));
        String header = bubble.substring(bubble.indexOf("private void updateHeader()"),
                bubble.indexOf("private void paintHint()"));
        assertTrue("header updates use the 4 s check limit", header.contains("checkBackground(false)"));
        assertFalse("header updates never force a check", header.contains("checkBackground(true)"));
        assertFalse("dead ListRefresh dirty field removed", bubble.contains("private boolean dirty;"));
        assertFalse("dead Bubble.onRotated removed", bubble.contains("void onRotated() {"));
    }

    @Test
    public void backgroundChecksAreLimitedToOnceInFourSecondsAndAlwaysStartOnListOpen() throws Exception {
        assertEquals(4000L, Bubble.BackgroundCheck.EVERY_MS);
        Bubble.BackgroundCheck check = new Bubble.BackgroundCheck();

        long open = check.start(1000L, true);
        assertTrue("opening the list always starts a check", open > 0L);
        int starts = 0;
        for (long t = 1000L; t < 5000L; t += 50L) {
            if (check.start(t, false) != 0L) starts++;
        }
        assertEquals("many updates in 4 s start no extra check", 0, starts);
        assertTrue("4 s elapsed starts the next timed check", check.start(5000L, false) > open);
        long forced1 = check.start(5100L, true);
        long forced2 = check.start(5200L, true);
        assertTrue("forced list open inside the window still starts a check", forced1 > open);
        assertTrue("each forced list open starts a check", forced2 > forced1);

        assertTrue("newer result applies", check.apply(open + 1L));
        assertFalse("older result arriving late is ignored", check.apply(open));
        assertTrue("newer forced result applies", check.apply(open + 2L));
        assertFalse("already applied result is ignored", check.apply(open + 1L));

        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        String bg = bubble.substring(bubble.indexOf("private void checkBackground(boolean now)"),
                bubble.indexOf("private void paintBackgroundChip()"));
        assertTrue("background check uses counter for start and apply",
                bg.contains("bgCheck.start(") && bg.contains("bgCheck.apply(seq)"));
        assertTrue("older result ignored before drafts apply",
                bg.indexOf("if (!bgCheck.apply(seq)) return;") < bg.indexOf("listDrafts = drafts"));
        String header = bubble.substring(bubble.indexOf("private void updateHeader()"),
                bubble.indexOf("private void paintHint()"));
        assertTrue("panel updates use checkBackground(false)", header.contains("checkBackground(false)"));
        assertFalse("panel updates never force checks", header.contains("checkBackground(true)"));
        for (String openMethod : new String[]{"private void showModelPicker()", "private void showNewChat(boolean list)",
                "private void toggleSessionList()"}) {
            int from = bubble.indexOf(openMethod);
            int to = bubble.indexOf("\n    }", from);
            String body = bubble.substring(from, to);
            int once = body.indexOf("checkBackground(true)");
            assertTrue(openMethod + " forces one check on opening",
                    body.contains("wasShowing") && once >= 0 && once == body.lastIndexOf("checkBackground(true)"));
        }
        String expand = bubble.substring(bubble.indexOf("void expand()"), bubble.indexOf("/** The owner folded"));
        assertTrue("panel opening on the list forces one check",
                expand.contains("if (showingList) {") && expand.contains("checkBackground(true);"));
        assertFalse("renderNewChat does not start a second check",
                bubble.contains("if (!linuxChecked) checkBackground(true);"));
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
        int onEventStart = svc.indexOf("public void onAccessibilityEvent(");
        int onEventEnd = svc.indexOf("/** Reads IME bounds", onEventStart);
        String onEvent = svc.substring(onEventStart, onEventEnd);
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

    // ---------------------------------------------------------------- Point 3: Approved text start wait

    @Test
    public void point3ApprovedTextWaitsForRealResultOnceBegunCancelsImmediatelyAndNeverSendsLate() throws Exception {
        // 1. Once a step has begun just before startMs expires, wait for its real result instead of returning UNSURE.
        CountDownLatch begun = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        Thread worker = new Thread(() -> {
            try {
                begun.await(2, TimeUnit.SECONDS);
                Thread.sleep(120); // longer than the 40 ms startMs window
                finish.countDown();
            } catch (InterruptedException ignored) {
            }
        });
        worker.start();
        NewNote.Start result = NewNote.start(r -> {
            new Thread(r).start();
            try {
                begun.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, () -> {
            begun.countDown();
            try {
                finish.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            runs.incrementAndGet();
        }, 40L, () -> false);
        assertEquals("once begun, must wait for real REQUESTED result rather than UNSURE",
                NewNote.Start.REQUESTED, result);
        assertEquals("runs exactly once", 1, runs.get());

        // 2. If Stop/pause/gone triggers AFTER the step already began, still waits for the real result (no lie).
        CountDownLatch begun2 = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean goneAfterBegin = new java.util.concurrent.atomic.AtomicBoolean(false);
        NewNote.Start resultAfterGone = NewNote.start(r -> {
            new Thread(r).start();
            try {
                begun2.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }, () -> {
            goneAfterBegin.set(true);
            begun2.countDown();
            try {
                Thread.sleep(80);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            runs.incrementAndGet();
        }, 40L, goneAfterBegin::get);
        assertEquals(NewNote.Start.REQUESTED, resultAfterGone);
        assertEquals(2, runs.get());

        // 3. Before the step begins, Stop/pause cancels immediately and a late dequeue NEVER sends.
        Runnable[] queued = {null};
        java.util.concurrent.atomic.AtomicBoolean stopped = new java.util.concurrent.atomic.AtomicBoolean(false);
        long t0 = System.nanoTime();
        new Thread(() -> {
            try {
                Thread.sleep(60);
            } catch (InterruptedException ignored) {
            }
            stopped.set(true);
        }).start();
        NewNote.Start cancelled = NewNote.start(r -> queued[0] = r, runs::incrementAndGet, 30_000L, stopped::get);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        assertEquals(NewNote.Start.TOO_LATE, cancelled);
        assertTrue("cancelled promptly on Stop/pause: " + elapsedMs + " ms", elapsedMs < 1500L);
        queued[0].run(); // main thread finally wakes up later -> must NOT run!
        assertEquals("never sends after TOO_LATE / Not sent", 2, runs.get());

        // 4. DirectPhone uses >= 30 s start wait and stops immediately on over/paused/locked.
        assertTrue("DirectPhone.START_MS is at least 30 s", DirectPhone.START_MS >= 30_000L);
        String direct = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        String nowMethod = direct.substring(direct.indexOf("private DirectRules.Went now("),
                direct.indexOf("public void notedAlways("));
        assertTrue("DirectPhone.now cancels on over, paused, or locked",
                nowMethod.contains("over()") && nowMethod.contains("paused()") && nowMethod.contains("locked()"));
    }

    @Test
    public void directPhoneWaitsFifteenSecondsAfterStepBeginsAndTimeoutIsUnsureNeverNotSentOrRetried() throws Exception {
        assertEquals("DirectPhone waits 15 s after a call or send has begun", 15_000L, DirectPhone.FINISH_MS);

        // Both ways: a quick result still gives its real result; no result after 15 s gives UNSURE.
        assertEquals(NewNote.Start.REQUESTED,
                NewNote.start(Runnable::run, () -> { }, 40L, DirectPhone.FINISH_MS, () -> false));
        CountDownLatch finish = new CountDownLatch(1);
        AtomicInteger runs = new AtomicInteger();
        long t0 = System.nanoTime();
        NewNote.Start timedOut = NewNote.start(r -> {
            Thread worker = new Thread(r);
            worker.setDaemon(true);
            worker.start();
        }, () -> {
            runs.incrementAndGet();
            try {
                finish.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, 200L, 120L, () -> false);
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        finish.countDown();
        assertEquals("no result once begun is UNSURE", NewNote.Start.UNSURE, timedOut);
        assertEquals("times out instead of waiting for ever", 1, runs.get());
        assertTrue("timeout returns promptly: " + elapsedMs + " ms", elapsedMs < 3000L);

        String sms = DirectRules.went(SendRules.Channel.SMS, DirectRules.Went.UNSURE);
        assertFalse("never says Not sent", sms.startsWith("Not sent"));
        assertTrue("says the text may have been sent", sms.contains("may have been sent"));
        assertTrue("tells Maya not to send again by herself", sms.contains("Don't send it again by yourself"));
        String call = DirectRules.went(SendRules.Channel.CALL, DirectRules.Went.UNSURE);
        assertFalse("never says Not called", call.startsWith("Not called"));
        assertTrue("says the call may have been placed", call.contains("may have been placed"));
        assertTrue("tells Maya not to call again by herself", call.contains("Don't call again by yourself"));

        String direct = TestFiles.read("src/main/java/app/maya/DirectPhone.java");
        String nowMethod = direct.substring(direct.indexOf("private DirectRules.Went now("),
                direct.indexOf("public void notedAlways("));
        assertTrue("DirectPhone.now passes the 15 s finish wait to NewNote.start",
                nowMethod.contains("START_MS, FINISH_MS, cancelled"));
        assertFalse("DirectPhone.now no longer uses the unbounded overload",
                nowMethod.contains("START_MS, cancelled"));
    }

    // ---------------------------------------------------------------- Point 5: Rotation and live font scale

    @Test
    public void point5RotationFitsImmediatelyWithoutSettleTimersAndFontScaleUpdatesLive() throws Exception {
        // 1. Even when WindowMetrics and Display.getRealSize still report portrait (1080x2400) right when
        //    onConfigurationChanged(LANDSCAPE) arrives, resolveScreenSize/resolveUsableRect immediately return landscape!
        int[] landScreen = Bubble.resolveScreenSize(1080, 2400, 1080, 2400,
                android.content.res.Configuration.ORIENTATION_LANDSCAPE);
        assertEquals(2400, landScreen[0]);
        assertEquals(1080, landScreen[1]);

        int[] landUsableEarly = Bubble.resolveUsableRect(1080, 2400, 0, 84, 0, 126, 1080, 2400,
                android.content.res.Configuration.ORIENTATION_LANDSCAPE, 72);
        assertEquals("landscape width immediately available", 2400, landUsableEarly[2] - landUsableEarly[0]);
        assertEquals("landscape height uses safe inset estimate until WindowMetrics flips",
                1080 - 144, landUsableEarly[3] - landUsableEarly[1]);

        // Once WindowMetrics flips to landscape and delivers exact rotated insets, usable uses exact insets.
        int[] landUsableSettled = Bubble.resolveUsableRect(2400, 1080, 84, 60, 126, 48, 2400, 1080,
                android.content.res.Configuration.ORIENTATION_UNDEFINED, 72);
        assertEquals(84, landUsableSettled[0]);
        assertEquals(60, landUsableSettled[1]);
        assertEquals(2400 - 126, landUsableSettled[2]);
        assertEquals(1080 - 48, landUsableSettled[3]);

        // Rotating back to portrait while metrics still report landscape flips back immediately.
        int[] portScreen = Bubble.resolveScreenSize(2400, 1080, 2400, 1080,
                android.content.res.Configuration.ORIENTATION_PORTRAIT);
        assertEquals(1080, portScreen[0]);
        assertEquals(2400, portScreen[1]);

        // If Display already flipped to landscape before onConfigurationChanged (pendingOrientation=UNDEFINED), keep it.
        int[] displayFirst = Bubble.resolveScreenSize(1080, 2400, 2400, 1080,
                android.content.res.Configuration.ORIENTATION_UNDEFINED);
        assertEquals(2400, displayFirst[0]);
        assertEquals(1080, displayFirst[1]);

        // 2. Font scale and density pick up incoming Configuration or service changes even when winCtx lags behind.
        assertEquals("incoming fontScale wins immediately even if winCtx still reports 1.0",
                1.5f, Bubble.resolveFontScale(1.0f, 1.5f, 1.5f, 1.0f), 0.0001f);
        assertEquals("service fontScale change detected even when incoming is 0 and winCtx lags",
                1.3f, Bubble.resolveFontScale(1.0f, 0f, 1.3f, 1.0f), 0.0001f);
        assertEquals("winCtx fontScale change detected when service lags",
                1.4f, Bubble.resolveFontScale(1.0f, 0f, 1.0f, 1.4f), 0.0001f);
        assertEquals("incoming densityDpi wins immediately",
                480, Bubble.resolveDensityDpi(420, 480, 480, 420));
        assertEquals("service densityDpi change detected when winCtx lags",
                480, Bubble.resolveDensityDpi(420, 0, 480, 420));

        // 3. Wiring: no settleConfigCheck timers, OnApplyWindowInsets triggers syncConfiguration,
        //    MayaService delivers newConfig synchronously without main.post delay, and uiCtx tracks fontScale.
        String bubble = TestFiles.read("src/main/java/app/maya/Bubble.java");
        assertFalse("arbitrary settleConfigCheck timers removed", bubble.contains("settleConfigCheck"));
        assertTrue("newConfig passed into onConfigurationChanged(Configuration)",
                bubble.contains("void onConfigurationChanged(android.content.res.Configuration newConfig)"));
        assertTrue("window insets trigger syncConfiguration for exact rotated insets",
                bubble.contains("applyIme(insets);\n            syncConfiguration(null);"));
        assertTrue("uiCtx created via createConfigurationContext so font-size updates apply live",
                bubble.contains("createConfigurationContext("));

        String svc = TestFiles.read("src/main/java/app/maya/MayaService.java");
        String svcConfig = svc.substring(svc.indexOf("public void onConfigurationChanged("),
                svc.indexOf("private final Runnable codeWatch"));
        assertTrue("MayaService passes newConfig directly to Bubble without main.post delay",
                svcConfig.contains("bubble.onConfigurationChanged(newConfig)")
                        && svcConfig.contains("bubble.applyTheme(newConfig)")
                        && !svcConfig.contains("main.post("));
    }
}
