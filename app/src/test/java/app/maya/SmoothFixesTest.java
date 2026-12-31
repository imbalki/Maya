package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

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
}
