package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** Pure JVM tests for N6 Activity and Search: order, labels, empty states, privacy and actions. */
public class MayaActivityLogicTest {

    private static MayaChats.ActivityItem item(MayaChats.ActivityKind kind, String chatId, String title,
                                               String subtitle, MayaChats.TaskState state, long timestamp,
                                               boolean paused, boolean waiting,
                                               MayaChats.WaitingCard card) {
        return new MayaChats.ActivityItem(kind, chatId, title, subtitle, state, timestamp, paused, waiting, card);
    }

    private static MayaChats.WaitingCard card(String chatId, String title, String text, boolean canOpen) {
        return new MayaChats.WaitingCard(MayaChats.CardKind.APPROVAL, chatId, title, text, "", canOpen);
    }

    private static MayaChats.WaitingCard privateCard(String chatId, boolean canOpen) {
        return MayaChats.makeWaitingCard(MayaChats.CardKind.APPROVAL, chatId, "Reply to Priya",
                "Send hello?", "", canOpen, true);
    }

    private static MayaChats.ActivityFeed feed(List<MayaChats.ActivityItem> running,
                                               List<MayaChats.ActivityItem> waiting,
                                               List<MayaChats.ActivityItem> done,
                                               List<MayaChats.ActivityItem> planned) {
        return new MayaChats.ActivityFeed(running, waiting, done, planned);
    }

    private static List<MayaActivityLogic.Row> onlyItems(List<MayaActivityLogic.Row> rows) {
        List<MayaActivityLogic.Row> out = new ArrayList<>();
        for (MayaActivityLogic.Row row : rows) {
            if (row.kind == MayaActivityLogic.RowKind.ITEM) out.add(row);
        }
        return out;
    }

    private static List<MayaActivityLogic.Row> onlySections(List<MayaActivityLogic.Row> rows) {
        List<MayaActivityLogic.Row> out = new ArrayList<>();
        for (MayaActivityLogic.Row row : rows) {
            if (row.kind == MayaActivityLogic.RowKind.SECTION) out.add(row);
        }
        return out;
    }

    // ------------------------------------------------------------------ Activity ordering

    @Test
    public void rowsAreOrderedWaitingRunningPlannedDone() {
        MayaChats.ActivityItem w = item(MayaChats.ActivityKind.WAITING, "w1", "Reply to Ravi?",
                "Waiting for your OK", MayaChats.TaskState.WAITING, 0L, false, true,
                card("w1", "Reply to Ravi?", "Waiting for your OK", true));
        MayaChats.ActivityItem r = item(MayaChats.ActivityKind.RUNNING, "r1", "Send photos",
                "Opening WhatsApp", MayaChats.TaskState.RUNNING, 300L, false, false, null);
        MayaChats.ActivityItem p = item(MayaChats.ActivityKind.PLANNED, "p1", "Good morning",
                "Every day", MayaChats.TaskState.PLANNED, 500L, false, false, null);
        MayaChats.ActivityItem d = item(MayaChats.ActivityKind.DONE, "d1", "Played old songs",
                "YouTube", MayaChats.TaskState.DONE, 400L, false, false, null);

        MayaChats.ActivityFeed feed = feed(Collections.singletonList(r),
                Collections.singletonList(w), Collections.singletonList(d), Collections.singletonList(p));
        List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(feed, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet());

        List<MayaActivityLogic.Row> sections = onlySections(rows);
        assertEquals(4, sections.size());
        assertEquals(R.string.maya_activity_section_waiting, sections.get(0).titleRes);
        assertEquals(R.string.maya_activity_section_running, sections.get(1).titleRes);
        assertEquals(R.string.maya_activity_section_planned, sections.get(2).titleRes);
        assertEquals(R.string.maya_activity_section_done, sections.get(3).titleRes);

        assertEquals(1, MayaActivityLogic.waitingCount(feed));
        assertEquals(MayaActivityLogic.RowKind.WAITING_CARD, rows.get(1).kind);
        assertEquals("w1", rows.get(1).item.chatId);

        List<MayaActivityLogic.Row> items = onlyItems(rows);
        assertEquals(3, items.size());
        assertEquals("r1", items.get(0).item.chatId);
        assertEquals("p1", items.get(1).item.chatId);
        assertEquals("d1", items.get(2).item.chatId);
        // Waiting comes before running.
        assertTrue(rows.get(1).kind == MayaActivityLogic.RowKind.WAITING_CARD);
        assertEquals("r1", onlyItems(rows).get(0).item.chatId);
    }

    @Test
    public void aTaskWaitingOnACardIsNotShownTwice() {
        MayaChats.ActivityItem w = item(MayaChats.ActivityKind.WAITING, "c1", "Reply to Ravi?",
                "Send it?", MayaChats.TaskState.WAITING, 0L, false, true,
                card("c1", "Reply to Ravi?", "Send it?", true));
        MayaChats.ActivityItem runningWaiting = item(MayaChats.ActivityKind.RUNNING, "c1", "Reply to Ravi?",
                "Waiting for your answer", MayaChats.TaskState.WAITING, 100L, false, true, null);
        MayaChats.ActivityItem runningOther = item(MayaChats.ActivityKind.RUNNING, "c2", "Send photos",
                "Opening WhatsApp", MayaChats.TaskState.RUNNING, 200L, false, false, null);
        MayaChats.ActivityFeed feed = feed(Arrays.asList(runningWaiting, runningOther),
                Collections.singletonList(w), Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList());

        List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(feed, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet());
        boolean keptWaitingCard = false;
        for (MayaActivityLogic.Row row : rows) {
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD) {
                keptWaitingCard = true;
                assertEquals("c1", row.item.chatId);
            }
        }
        assertTrue("Waiting chats must keep their waiting row", keptWaitingCard);
        List<MayaActivityLogic.Row> items = onlyItems(rows);
        assertEquals(1, items.size());
        assertEquals("c2", items.get(0).item.chatId);
        for (MayaActivityLogic.Row row : items) {
            assertNotEquals("Waiting chat must not also show as running", "c1", row.item.chatId);
        }
    }

    @Test
    public void filtersShowOnlyTheirOwnSection() {
        MayaChats.ActivityItem w = item(MayaChats.ActivityKind.WAITING, "w1", "Reply", "text",
                MayaChats.TaskState.WAITING, 0L, false, true, card("w1", "Reply", "text", true));
        MayaChats.ActivityItem r = item(MayaChats.ActivityKind.RUNNING, "r1", "Running",
                "step", MayaChats.TaskState.RUNNING, 10L, false, false, null);
        MayaChats.ActivityItem p = item(MayaChats.ActivityKind.PLANNED, "p1", "Planned",
                "Every day", MayaChats.TaskState.PLANNED, 20L, false, false, null);
        MayaChats.ActivityItem d = item(MayaChats.ActivityKind.DONE, "d1", "Done thing",
                "", MayaChats.TaskState.DONE, 30L, false, false, null);
        MayaChats.ActivityFeed feed = feed(Collections.singletonList(r), Collections.singletonList(w),
                Collections.singletonList(d), Collections.singletonList(p));

        List<MayaActivityLogic.Row> wRows = MayaActivityLogic.rows(feed, MayaActivityLogic.Filter.WAITING,
                Collections.<String>emptySet());
        assertEquals(2, wRows.size());
        assertEquals(MayaActivityLogic.RowKind.WAITING_CARD, wRows.get(1).kind);

        List<MayaActivityLogic.Row> pRows = MayaActivityLogic.rows(feed, MayaActivityLogic.Filter.PLANNED,
                Collections.<String>emptySet());
        assertEquals(2, pRows.size());
        assertEquals("p1", onlyItems(pRows).get(0).item.chatId);

        List<MayaActivityLogic.Row> dRows = MayaActivityLogic.rows(feed, MayaActivityLogic.Filter.DONE,
                Collections.<String>emptySet());
        assertEquals(2, dRows.size());
        assertEquals("d1", onlyItems(dRows).get(0).item.chatId);

        assertEquals(0, MayaActivityLogic.indexOf(MayaActivityLogic.Filter.ALL));
        assertEquals(1, MayaActivityLogic.indexOf(MayaActivityLogic.Filter.WAITING));
        assertEquals(2, MayaActivityLogic.indexOf(MayaActivityLogic.Filter.PLANNED));
        assertEquals(3, MayaActivityLogic.indexOf(MayaActivityLogic.Filter.DONE));
        assertEquals(MayaActivityLogic.Filter.PLANNED,
                MayaActivityLogic.filterAt(MayaActivityLogic.indexOf(MayaActivityLogic.Filter.PLANNED)));
        assertEquals(MayaActivityLogic.Filter.ALL, MayaActivityLogic.filterAt(99));
        assertEquals(MayaActivityLogic.Filter.WAITING,
                MayaActivityLogic.parseFilter("WAITING", MayaActivityLogic.Filter.ALL));
        assertEquals(MayaActivityLogic.Filter.ALL,
                MayaActivityLogic.parseFilter("nope", MayaActivityLogic.Filter.ALL));
        assertEquals(R.string.maya_activity_filter_all, MayaActivityLogic.filterLabelRes(MayaActivityLogic.Filter.ALL));
        assertEquals(R.string.maya_activity_filter_waiting_count,
                MayaActivityLogic.filterLabelRes(MayaActivityLogic.Filter.WAITING));
        assertEquals(R.string.maya_activity_filter_planned,
                MayaActivityLogic.filterLabelRes(MayaActivityLogic.Filter.PLANNED));
        assertEquals(R.string.maya_activity_filter_done,
                MayaActivityLogic.filterLabelRes(MayaActivityLogic.Filter.DONE));
    }

    @Test
    public void emptyFeedShowsActivityEmptyAndEmptyFiltersSayWhy() {
        MayaChats.ActivityFeed empty = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList());
        assertTrue(empty.isEmpty());
        assertTrue(MayaActivityLogic.rows(empty, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet()).isEmpty());
        assertTrue(MayaActivityLogic.rows(null, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet()).isEmpty());

        MayaChats.ActivityItem done = item(MayaChats.ActivityKind.DONE, "d1", "Done",
                "", MayaChats.TaskState.DONE, 1L, false, false, null);
        MayaChats.ActivityFeed onlyDone = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(done),
                Collections.<MayaChats.ActivityItem>emptyList());

        List<MayaActivityLogic.Row> waitingEmpty = MayaActivityLogic.rows(onlyDone,
                MayaActivityLogic.Filter.WAITING, Collections.<String>emptySet());
        assertEquals(1, waitingEmpty.size());
        assertEquals(MayaActivityLogic.RowKind.EMPTY, waitingEmpty.get(0).kind);
        assertEquals(R.string.maya_activity_empty_waiting_title, waitingEmpty.get(0).titleRes);
        assertEquals(R.string.maya_activity_empty_waiting_body, waitingEmpty.get(0).bodyRes);

        List<MayaActivityLogic.Row> plannedEmpty = MayaActivityLogic.rows(onlyDone,
                MayaActivityLogic.Filter.PLANNED, Collections.<String>emptySet());
        assertEquals(1, plannedEmpty.size());
        assertEquals(MayaActivityLogic.RowKind.EMPTY, plannedEmpty.get(0).kind);
        assertEquals(R.string.maya_activity_empty_planned_title, plannedEmpty.get(0).titleRes);
        assertEquals(R.string.maya_activity_empty_planned_body, plannedEmpty.get(0).bodyRes);

        MayaChats.ActivityItem waiting = item(MayaChats.ActivityKind.WAITING, "w1", "Reply",
                "text", MayaChats.TaskState.WAITING, 0L, false, true, card("w1", "Reply", "text", true));
        MayaChats.ActivityFeed onlyWaiting = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.singletonList(waiting), Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> doneEmpty = MayaActivityLogic.rows(onlyWaiting,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(1, doneEmpty.size());
        assertEquals(MayaActivityLogic.RowKind.EMPTY, doneEmpty.get(0).kind);
        assertEquals(R.string.maya_activity_empty_done_title, doneEmpty.get(0).titleRes);
        assertEquals(R.string.maya_activity_empty_done_body, doneEmpty.get(0).bodyRes);
    }

    // ------------------------------------------------------------------ Truthful labels

    @Test
    public void neverShowsDoneForTasksThatAreNotDone() {
        MayaTaskLogic.Badge[] notDone = {MayaTaskLogic.Badge.WORKING, MayaTaskLogic.Badge.WAITING,
                MayaTaskLogic.Badge.PAUSED_OWN, MayaTaskLogic.Badge.PAUSED_OTHER,
                MayaTaskLogic.Badge.STOPPED, MayaTaskLogic.Badge.FAILED,
                MayaTaskLogic.Badge.INTERRUPTED, MayaTaskLogic.Badge.PLANNED,
                MayaTaskLogic.Badge.IDLE, MayaTaskLogic.Badge.UNKNOWN};
        for (MayaTaskLogic.Badge badge : notDone) {
            int label = MayaActivityLogic.statusLabelRes(badge);
            assertTrue("Must never show Done for " + badge, R.string.maya_activity_status_done != label);
            assertTrue(label != 0);
        }
        assertEquals(R.string.maya_activity_status_done,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.DONE));
        assertEquals(R.string.maya_activity_status_working,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.WORKING));
        assertEquals(R.string.maya_activity_status_waiting,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.WAITING));
        assertEquals(R.string.maya_activity_status_paused,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.PAUSED_OTHER));
        assertEquals(R.string.maya_activity_status_paused_own,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.PAUSED_OWN));
        assertEquals(R.string.maya_activity_status_stopped,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.STOPPED));
        assertEquals(R.string.maya_activity_status_failed,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.FAILED));
        assertEquals(R.string.maya_activity_status_interrupted,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.INTERRUPTED));
        assertEquals(R.string.maya_activity_status_planned,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.PLANNED));
        assertEquals(R.string.maya_activity_status_idle,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.IDLE));
        assertEquals(R.string.maya_activity_status_unknown,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.UNKNOWN));

        // Same rule through the row builder for every non-done state in the done bucket.
        MayaChats.TaskState[] states = {MayaChats.TaskState.WAITING, MayaChats.TaskState.PAUSED,
                MayaChats.TaskState.STOPPED, MayaChats.TaskState.FAILED, MayaChats.TaskState.INTERRUPTED,
                MayaChats.TaskState.UNKNOWN, MayaChats.TaskState.IDLE, MayaChats.TaskState.PLANNED};
        for (MayaChats.TaskState state : states) {
            MayaChats.ActivityItem it = item(MayaChats.ActivityKind.DONE, "d1", "Task", "",
                    state, 5L, state == MayaChats.TaskState.PAUSED, state == MayaChats.TaskState.WAITING, null);
            MayaActivityLogic.Row row = new MayaActivityLogic.Row(MayaActivityLogic.RowKind.ITEM, it, false,
                    0, 0, MayaActivityLogic.badgeForItem(it, MayaActivityLogic.Section.DONE),
                    MayaActivityLogic.statusLabelRes(MayaActivityLogic.badgeForItem(it, MayaActivityLogic.Section.DONE)),
                    0, MayaActivityLogic.Tile.NONE, true, true, false, MayaActivityLogic.Action.OPEN_TASK);
            assertTrue("Never Done for " + state, R.string.maya_activity_status_done != row.statusRes);
        }

        MayaChats.ActivityItem done = item(MayaChats.ActivityKind.DONE, "d2", "Task", "",
                MayaChats.TaskState.DONE, 5L, false, false, null);
        assertEquals(MayaTaskLogic.Badge.DONE,
                MayaActivityLogic.badgeForItem(done, MayaActivityLogic.Section.DONE));
        assertEquals(R.string.maya_activity_status_done,
                MayaActivityLogic.statusLabelRes(MayaActivityLogic.badgeForItem(done, MayaActivityLogic.Section.DONE)));

        MayaChats.ActivityItem plannedPaused = item(MayaChats.ActivityKind.PLANNED, "p1", "Task", "",
                MayaChats.TaskState.PLANNED, 0L, true, false, null);
        assertNotEquals(MayaTaskLogic.Badge.DONE,
                MayaActivityLogic.badgeForItem(plannedPaused, MayaActivityLogic.Section.PLANNED));

        MayaChats.ActivityItem waiting = item(MayaChats.ActivityKind.WAITING, "w1", "Reply",
                "", MayaChats.TaskState.WAITING, 0L, false, true, card("w1", "Reply", "", true));
        List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(
                feed(Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(waiting),
                        Collections.<MayaChats.ActivityItem>emptyList(),
                        Collections.<MayaChats.ActivityItem>emptyList()),
                MayaActivityLogic.Filter.WAITING, Collections.<String>emptySet());
        MayaActivityLogic.Row waitingRow = rows.get(1);
        assertNotEquals(R.string.maya_activity_status_done, waitingRow.statusRes);
        assertEquals(R.string.maya_activity_waiting_ok, waitingRow.statusRes);
    }

    @Test
    public void tileColoursStayReadableInEveryColourAndDark() {
        MayaLook.Palette[] palettes = {MayaLook.light("Butter"), MayaLook.light("Marigold"),
                MayaLook.light("Peach"), MayaLook.light("Mint"), MayaLook.light("Sky"),
                MayaLook.light("Lavender"), MayaLook.dark()};
        for (MayaLook.Palette p : palettes) {
            for (MayaTaskLogic.Badge badge : MayaTaskLogic.Badge.values()) {
                MayaActivityLogic.Tile tile = MayaActivityLogic.tileFor(badge);
                int fg = MayaActivityLogic.tileFg(tile, p);
                int bg = MayaActivityLogic.tileBg(tile, p);
                assertTrue("Low contrast for " + badge + ": " + MayaLook.contrast(fg, bg),
                        MayaLook.contrast(fg, bg) >= 4.5);
                assertTrue(MayaActivityLogic.iconFor(badge) != 0);
            }
        }
    }

    @Test
    public void rowLabelsJoinStatusOnce() {
        assertEquals("Done · Today · 11:20 am",
                MayaActivityLogic.joinLabel("Done", "Today · 11:20 am", " · "));
        assertEquals("Waiting for your answer",
                MayaActivityLogic.joinLabel("Waiting for your answer", "Waiting for your answer", " · "));
        assertEquals("Opening WhatsApp",
                MayaActivityLogic.joinLabel("", "Opening WhatsApp", " · "));
        assertEquals("Paused", MayaActivityLogic.joinLabel("Paused", "", " · "));
        assertEquals("", MayaActivityLogic.joinLabel(null, null, " · "));
    }

    // ------------------------------------------------------------------ Privacy and actions

    @Test
    public void privateRowsShowNoTitleOrTextButCanStillOpen() {
        assertTrue(MayaActivityLogic.isPrivateChat(new MayaChats.ChatSummary("c1", "Secret", "opencode",
                "OpenCode", "model", MayaChats.TaskState.DONE, "preview", false, false, false, false,
                false, true, 1L, 2)));
        assertFalse(MayaActivityLogic.isPrivateChat(new MayaChats.ChatSummary("c1", "Normal", "opencode",
                "OpenCode", "model", MayaChats.TaskState.DONE, "preview", false, false, false, false,
                false, false, 1L, 2)));
        assertFalse(MayaActivityLogic.isPrivateChat(null));

        assertEquals("Private chat", MayaActivityLogic.maskTitle("Messaged Priya", true, "Private chat"));
        assertEquals("Messaged Priya", MayaActivityLogic.maskTitle("Messaged Priya", false, "Private chat"));
        assertEquals("", MayaActivityLogic.maskText("Sent photos to Priya", true));
        assertEquals("Sent photos to Priya", MayaActivityLogic.maskText("Sent photos to Priya", false));

        // Waiting rows use WaitingCard.isPrivate (title and text are already redacted by MayaChats).
        MayaChats.WaitingCard privateWaitingCard = privateCard("w1", true);
        assertTrue(privateWaitingCard.isPrivate);
        MayaChats.ActivityItem w = item(MayaChats.ActivityKind.WAITING, "w1", privateWaitingCard.title,
                privateWaitingCard.text, MayaChats.TaskState.WAITING, 0L, false, true, privateWaitingCard);
        // Running, planned and done rows keep the chat() lookup because ActivityItem has no isPrivate flag.
        MayaChats.ActivityItem r = item(MayaChats.ActivityKind.RUNNING, "r1", "Running secret",
                "Secret step", MayaChats.TaskState.RUNNING, 1L, false, false, null);
        MayaChats.ActivityItem p = item(MayaChats.ActivityKind.PLANNED, "p1", "Planned secret",
                "Secret plan", MayaChats.TaskState.PLANNED, 2L, false, false, null);
        MayaChats.ActivityItem d = item(MayaChats.ActivityKind.DONE, "d1", "Messaged Priya",
                "Sent photos", MayaChats.TaskState.DONE, 3L, false, false, null);
        MayaChats.ActivityFeed f = feed(Collections.singletonList(r),
                Collections.singletonList(w), Collections.singletonList(d),
                Collections.singletonList(p));
        Set<String> privateIds = new HashSet<>(Arrays.asList("r1", "p1", "d1"));
        List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(f,
                MayaActivityLogic.Filter.ALL, privateIds);
        boolean sawWaiting = false;
        int sawItems = 0;
        for (MayaActivityLogic.Row row : rows) {
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD) {
                sawWaiting = true;
                assertTrue(row.privateChat);
                assertEquals(MayaChats.PRIVATE_CARD_TITLE, row.item.title);
                assertEquals("", row.item.subtitle);
                assertEquals("Private chat",
                        MayaActivityLogic.maskTitle(row.item.title, row.privateChat, "Private chat"));
                assertEquals("", MayaActivityLogic.maskText(row.item.subtitle, row.privateChat));
                assertEquals("A private waiting row can still be opened",
                        MayaActivityLogic.Action.OPEN_CARD, row.action);
                assertTrue(row.canOpenCard);
            }
            if (row.kind == MayaActivityLogic.RowKind.ITEM) {
                sawItems++;
                assertTrue(row.privateChat);
                assertEquals("Private chat",
                        MayaActivityLogic.maskTitle(row.item.title, row.privateChat, "Private chat"));
                assertEquals("", MayaActivityLogic.maskText(row.item.subtitle, row.privateChat));
                assertEquals(MayaActivityLogic.Action.OPEN_TASK, row.action);
            }
        }
        assertTrue(sawWaiting);
        assertEquals(3, sawItems);
    }

    @Test
    public void doneFilterHoldsOnlyDoneAndAllShowsOtherHistoryUnderRecent() {
        MayaChats.TaskState[] nonDone = {MayaChats.TaskState.UNKNOWN, MayaChats.TaskState.PAUSED,
                MayaChats.TaskState.STOPPED, MayaChats.TaskState.FAILED, MayaChats.TaskState.INTERRUPTED};
        int doneIcon = MayaActivityLogic.iconFor(MayaTaskLogic.Badge.DONE);
        MayaActivityLogic.Tile doneTile = MayaActivityLogic.tileFor(MayaTaskLogic.Badge.DONE);
        for (MayaChats.TaskState state : nonDone) {
            MayaChats.ActivityItem it = item(MayaChats.ActivityKind.DONE, "d1", "Task", "",
                    state, 10L, state == MayaChats.TaskState.PAUSED, false, null);
            MayaChats.ActivityFeed onlyThis = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                    Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(it),
                    Collections.<MayaChats.ActivityItem>emptyList());

            // In All, every non-DONE history state sits under Recent with its own true words and icon.
            List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(onlyThis,
                    MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
            assertEquals(2, rows.size());
            MayaActivityLogic.Row section = rows.get(0);
            assertEquals(MayaActivityLogic.RowKind.SECTION, section.kind);
            assertEquals(R.string.maya_activity_section_recent, section.titleRes);
            MayaActivityLogic.Row row = rows.get(1);
            assertEquals(MayaActivityLogic.RowKind.ITEM, row.kind);
            assertNotEquals("Badge must not be Done for " + state, MayaTaskLogic.Badge.DONE, row.badge);
            assertEquals(MayaActivityLogic.statusLabelRes(row.badge), row.statusRes);
            assertEquals(MayaActivityLogic.iconFor(row.badge), row.iconRes);
            assertEquals(MayaActivityLogic.tileFor(row.badge), row.tile);
            assertNotEquals("Status must not be Done for " + state,
                    R.string.maya_activity_status_done, row.statusRes);
            assertNotEquals("Icon must not be the done icon for " + state, doneIcon, row.iconRes);
            assertNotEquals("Tile must not be the done tile for " + state, doneTile, row.tile);

            // The Done filter no longer includes any non-DONE task; it shows its own true empty text.
            List<MayaActivityLogic.Row> doneRows = MayaActivityLogic.rows(onlyThis,
                    MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
            assertEquals(1, doneRows.size());
            assertEquals(MayaActivityLogic.RowKind.EMPTY, doneRows.get(0).kind);
            assertEquals(R.string.maya_activity_empty_done_title, doneRows.get(0).titleRes);
            assertEquals(R.string.maya_activity_empty_done_body, doneRows.get(0).bodyRes);
        }

        // Only truly done rows sit under Done and in the Done filter, with the done icon.
        MayaChats.ActivityItem doneItem = item(MayaChats.ActivityKind.DONE, "d2", "Task", "",
                MayaChats.TaskState.DONE, 10L, false, false, null);
        MayaChats.ActivityFeed allDone = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(doneItem),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> doneAllRows = MayaActivityLogic.rows(allDone,
                MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
        assertEquals(2, doneAllRows.size());
        assertEquals(R.string.maya_activity_section_done, doneAllRows.get(0).titleRes);
        assertEquals(MayaTaskLogic.Badge.DONE, doneAllRows.get(1).badge);
        assertEquals(R.string.maya_activity_status_done, doneAllRows.get(1).statusRes);
        assertEquals(doneIcon, doneAllRows.get(1).iconRes);
        assertEquals(doneTile, doneAllRows.get(1).tile);
        List<MayaActivityLogic.Row> doneRows = MayaActivityLogic.rows(allDone,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(2, doneRows.size());
        assertEquals(R.string.maya_activity_section_done, doneRows.get(0).titleRes);
        assertEquals("d2", doneRows.get(1).item.chatId);

        // Mixed history: All has Done then Recent; the Done filter contains only the done row.
        MayaChats.ActivityItem failedItem = item(MayaChats.ActivityKind.DONE, "d3", "Failed", "",
                MayaChats.TaskState.FAILED, 9L, false, false, null);
        MayaChats.ActivityFeed mixed = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(), Arrays.asList(doneItem, failedItem),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> mixedRows = MayaActivityLogic.rows(mixed,
                MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
        List<MayaActivityLogic.Row> mixedSections = onlySections(mixedRows);
        assertEquals(2, mixedSections.size());
        assertEquals(R.string.maya_activity_section_done, mixedSections.get(0).titleRes);
        assertEquals(R.string.maya_activity_section_recent, mixedSections.get(1).titleRes);
        List<MayaActivityLogic.Row> mixedItems = onlyItems(mixedRows);
        assertEquals("d2", mixedItems.get(0).item.chatId);
        assertEquals("d3", mixedItems.get(1).item.chatId);
        List<MayaActivityLogic.Row> mixedDoneRows = MayaActivityLogic.rows(mixed,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(2, mixedDoneRows.size());
        assertEquals(R.string.maya_activity_section_done, mixedDoneRows.get(0).titleRes);
        assertEquals("d2", onlyItems(mixedDoneRows).get(0).item.chatId);

        // A waiting task in history stays under Waiting for you, never under Done or Recent.
        MayaChats.ActivityItem waitingHistory = item(MayaChats.ActivityKind.DONE, "w9", "Waiting task",
                "", MayaChats.TaskState.WAITING, 7L, false, true, null);
        MayaChats.ActivityFeed waitingFeed = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(waitingHistory),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> waitingRows = MayaActivityLogic.rows(waitingFeed,
                MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
        assertEquals(2, waitingRows.size());
        assertEquals(R.string.maya_activity_section_waiting, waitingRows.get(0).titleRes);
        assertEquals(MayaActivityLogic.RowKind.WAITING_CARD, waitingRows.get(1).kind);
        assertEquals("w9", waitingRows.get(1).item.chatId);
        assertEquals(MayaActivityLogic.Action.OPEN_TASK, waitingRows.get(1).action);
        List<MayaActivityLogic.Row> noDoneRows = MayaActivityLogic.rows(waitingFeed,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(1, noDoneRows.size());
        assertEquals(MayaActivityLogic.RowKind.EMPTY, noDoneRows.get(0).kind);
        assertEquals(R.string.maya_activity_empty_done_title, noDoneRows.get(0).titleRes);
    }

    @Test
    public void waitingRowOpensMayaCardAndOtherRowsOpenTask() {
        MayaChats.WaitingCard openable = card("w1", "Reply to Ravi?", "Send?", true);
        MayaChats.ActivityItem waitingCard = item(MayaChats.ActivityKind.WAITING, "w1", "Reply",
                "Send?", MayaChats.TaskState.WAITING, 0L, false, true, openable);
        assertEquals(MayaActivityLogic.Action.OPEN_CARD, MayaActivityLogic.actionFor(waitingCard));

        MayaChats.WaitingCard pendingReply = new MayaChats.WaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "w2", "Ravi", "Draft", "SMS", false);
        MayaChats.ActivityItem pending = item(MayaChats.ActivityKind.WAITING, "w2", "Ravi",
                "Draft", MayaChats.TaskState.WAITING, 0L, false, true, pendingReply);
        assertEquals(MayaActivityLogic.Action.OPEN_WAITING_REPLY, MayaActivityLogic.actionFor(pending));

        MayaChats.WaitingCard question = new MayaChats.WaitingCard(MayaChats.CardKind.QUESTION,
                "w4", "Ravi", "Which one?", "SMS", true);
        MayaChats.ActivityItem questionItem = item(MayaChats.ActivityKind.WAITING, "w4", "Ravi",
                "Which one?", MayaChats.TaskState.WAITING, 0L, false, true, question);
        assertEquals("Question cards stay on the bubble-card path",
                MayaActivityLogic.Action.OPEN_CARD, MayaActivityLogic.actionFor(questionItem));

        MayaChats.WaitingCard staleCard = new MayaChats.WaitingCard(MayaChats.CardKind.APPROVAL,
                "w5", "Ravi", "Send?", "SMS", false);
        MayaChats.ActivityItem staleItem = item(MayaChats.ActivityKind.WAITING, "w5", "Ravi",
                "Send?", MayaChats.TaskState.WAITING, 0L, false, true, staleCard);
        assertEquals("A stale approval card falls back to the task screen",
                MayaActivityLogic.Action.OPEN_TASK, MayaActivityLogic.actionFor(staleItem));

        MayaChats.ActivityItem autoWaiting = item(MayaChats.ActivityKind.WAITING, "w3", "Task",
                "waiting for you", MayaChats.TaskState.WAITING, 0L, false, true, null);
        assertEquals(MayaActivityLogic.Action.OPEN_TASK, MayaActivityLogic.actionFor(autoWaiting));

        MayaChats.ActivityItem noChatWaiting = item(MayaChats.ActivityKind.WAITING, "", "Reply",
                "text", MayaChats.TaskState.WAITING, 0L, false, true, null);
        assertEquals(MayaActivityLogic.Action.NONE, MayaActivityLogic.actionFor(noChatWaiting));

        MayaChats.ActivityItem running = item(MayaChats.ActivityKind.RUNNING, "r1", "Send",
                "step", MayaChats.TaskState.RUNNING, 1L, false, false, null);
        MayaChats.ActivityItem planned = item(MayaChats.ActivityKind.PLANNED, "p1", "Plan",
                "Every day", MayaChats.TaskState.PLANNED, 1L, false, false, null);
        MayaChats.ActivityItem done = item(MayaChats.ActivityKind.DONE, "d1", "Done",
                "", MayaChats.TaskState.DONE, 1L, false, false, null);
        assertEquals(MayaActivityLogic.Action.OPEN_TASK, MayaActivityLogic.actionFor(running));
        assertEquals(MayaActivityLogic.Action.OPEN_TASK, MayaActivityLogic.actionFor(planned));
        assertEquals(MayaActivityLogic.Action.OPEN_TASK, MayaActivityLogic.actionFor(done));
        assertEquals(MayaActivityLogic.Action.NONE, MayaActivityLogic.actionFor(null));

        List<MayaActivityLogic.Row> rows = MayaActivityLogic.rows(
                feed(Collections.singletonList(running), Collections.singletonList(waitingCard),
                        Collections.singletonList(done), Collections.singletonList(planned)),
                MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
        boolean checkedWaiting = false;
        for (MayaActivityLogic.Row row : rows) {
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD) {
                checkedWaiting = true;
                assertEquals(MayaActivityLogic.Action.OPEN_CARD, row.action);
            } else if (row.kind == MayaActivityLogic.RowKind.ITEM) {
                assertEquals(MayaActivityLogic.Action.OPEN_TASK, row.action);
            }
        }
        assertTrue(checkedWaiting);
    }

    // ------------------------------------------------------------------ Search

    @Test
    public void searchEmptyStatesAndLabels() {
        assertEquals(MayaActivityLogic.SearchEmpty.START,
                MayaActivityLogic.searchEmpty("", "", 0));
        assertEquals(MayaActivityLogic.SearchEmpty.START,
                MayaActivityLogic.searchEmpty("   ", "milk", 3));
        assertEquals(MayaActivityLogic.SearchEmpty.TYPING,
                MayaActivityLogic.searchEmpty("Pri", "Priya", 2));
        assertEquals(MayaActivityLogic.SearchEmpty.RESULTS,
                MayaActivityLogic.searchEmpty("Priya", "Priya", 2));
        assertEquals(MayaActivityLogic.SearchEmpty.NOTHING,
                MayaActivityLogic.searchEmpty("Priya", "Priya", 0));
        assertEquals(MayaActivityLogic.SearchEmpty.TYPING,
                MayaActivityLogic.searchEmpty(" priya ", "other", 1));

        assertEquals(R.string.maya_search_empty_start_title,
                MayaActivityLogic.searchEmptyTitleRes(MayaActivityLogic.SearchEmpty.START));
        assertEquals(R.string.maya_search_empty_start_body,
                MayaActivityLogic.searchEmptyBodyRes(MayaActivityLogic.SearchEmpty.START));
        assertEquals(0, MayaActivityLogic.searchEmptyTitleRes(MayaActivityLogic.SearchEmpty.TYPING));
        assertEquals(R.string.maya_search_searching,
                MayaActivityLogic.searchEmptyBodyRes(MayaActivityLogic.SearchEmpty.TYPING));
        assertEquals(R.string.maya_search_empty_nothing_title,
                MayaActivityLogic.searchEmptyTitleRes(MayaActivityLogic.SearchEmpty.NOTHING));
        assertEquals(R.string.maya_search_empty_nothing_body,
                MayaActivityLogic.searchEmptyBodyRes(MayaActivityLogic.SearchEmpty.NOTHING));
        assertEquals(0, MayaActivityLogic.searchEmptyTitleRes(MayaActivityLogic.SearchEmpty.RESULTS));

        assertFalse(MayaActivityLogic.showSearchCount("", ""));
        assertFalse(MayaActivityLogic.showSearchCount("Pri", "Priya"));
        assertTrue(MayaActivityLogic.showSearchCount("Priya", "Priya"));
        assertTrue(MayaActivityLogic.showSearchCount(" Priya ", "Priya"));

        assertEquals("milk", MayaActivityLogic.normalizeQuery("  milk "));
        assertEquals("", MayaActivityLogic.normalizeQuery(null));
        assertEquals(250L, MayaActivityLogic.SEARCH_WAIT_MS);
    }

    @Test
    public void searchResultsAreNewestFirstAndSkipHiddenChats() {
        MayaChats.MsgInput userMilk = new MayaChats.MsgInput(MayaChats.EntryKind.USER, "Buy milk",
                false, false, false, false, false, "");
        MayaChats.MsgInput mayaMilk = new MayaChats.MsgInput(MayaChats.EntryKind.MAYA, "Added milk",
                false, false, false, false, false, "");
        MayaChats.SearchDoc older = new MayaChats.SearchDoc("c1", "Groceries", false, false, 100L,
                MayaChats.TaskState.DONE, Arrays.asList(userMilk, mayaMilk));
        MayaChats.SearchDoc newer = new MayaChats.SearchDoc("c2", "Milk reminder", true, false, 200L,
                MayaChats.TaskState.DONE, Collections.singletonList(userMilk));
        MayaChats.SearchDoc incognito = new MayaChats.SearchDoc("c3", "Milk secret", false, true, 999L,
                MayaChats.TaskState.DONE, Collections.singletonList(userMilk));
        MayaChats.SearchDoc child = new MayaChats.SearchDoc("c4", "Milk child", true, false, false, 1000L,
                MayaChats.TaskState.DONE, Collections.singletonList(userMilk));
        MayaChats.SearchDoc empty = new MayaChats.SearchDoc("c5", "Milk empty", false, false, 1001L,
                MayaChats.TaskState.IDLE, Collections.<MayaChats.MsgInput>emptyList());

        List<MayaChats.SearchHit> hits = MayaChats.searchDocs(
                Arrays.asList(older, newer, incognito, child, empty), "  milk ", Locale.ENGLISH);
        assertEquals(2, hits.size());
        assertEquals("c2", hits.get(0).chatId);
        assertEquals("c1", hits.get(1).chatId);

        List<MayaChats.SearchHit> sorted = MayaActivityLogic.newestFirst(hits);
        assertEquals("c2", sorted.get(0).chatId);
        assertEquals("c1", sorted.get(1).chatId);

        // An intentionally unordered list still comes back newest first, with a stable tie-break.
        MayaChats.SearchHit a = new MayaChats.SearchHit("a", "A", "s", false, false, 1, 1, false, 5L,
                MayaChats.TaskState.DONE);
        MayaChats.SearchHit b = new MayaChats.SearchHit("b", "B", "s", false, false, 1, 1, false, 50L,
                MayaChats.TaskState.FAILED);
        MayaChats.SearchHit c = new MayaChats.SearchHit("c", "C", "s", false, false, 1, 1, false, 50L,
                MayaChats.TaskState.STOPPED);
        List<MayaChats.SearchHit> ordered = MayaActivityLogic.newestFirst(Arrays.asList(a, b, c));
        assertEquals("b", ordered.get(0).chatId);
        assertEquals("c", ordered.get(1).chatId);
        assertEquals("a", ordered.get(2).chatId);
        assertTrue(MayaActivityLogic.newestFirst(Collections.<MayaChats.SearchHit>emptyList()).isEmpty());

        List<MayaActivityLogic.SearchRow> rows = MayaActivityLogic.searchRows(
                ordered, Collections.<String>emptySet());
        assertEquals(3, rows.size());
        assertEquals(MayaTaskLogic.Badge.FAILED, rows.get(0).badge);
        assertNotEquals(R.string.maya_activity_status_done, rows.get(0).statusRes);
        assertEquals(R.string.maya_activity_status_failed, rows.get(0).statusRes);
        assertEquals(MayaTaskLogic.Badge.STOPPED, rows.get(1).badge);
        assertNotEquals(R.string.maya_activity_status_done, rows.get(1).statusRes);
        assertEquals(MayaTaskLogic.Badge.DONE, rows.get(2).badge);
        assertEquals(R.string.maya_activity_status_done, rows.get(2).statusRes);

        // A private hit (should never come from MayaChats.search) is masked too.
        List<MayaActivityLogic.SearchRow> masked = MayaActivityLogic.searchRows(
                Collections.singletonList(a), Collections.singleton("a"));
        assertTrue(masked.get(0).privateChat);
        assertEquals("Private chat", MayaActivityLogic.maskTitle(masked.get(0).hit.title,
                masked.get(0).privateChat, "Private chat"));
        assertEquals("", MayaActivityLogic.maskText(masked.get(0).hit.snippet,
                masked.get(0).privateChat));

        MayaChats.SearchHit withSnippet = new MayaChats.SearchHit("a", "A", "Buy milk", true, false, 1, 1,
                false, 5L, MayaChats.TaskState.DONE);
        assertEquals("Buy milk", MayaActivityLogic.searchSubtitle(withSnippet, false, "Today · 10:05 am"));
        MayaChats.SearchHit titleOnly = new MayaChats.SearchHit("a", "Milk", "", true, false, 0, -1, false,
                5L, MayaChats.TaskState.DONE);
        assertEquals("Today · 10:05 am", MayaActivityLogic.searchSubtitle(titleOnly, false, "Today · 10:05 am"));
        assertEquals("", MayaActivityLogic.searchSubtitle(withSnippet, true, "Today · 10:05 am"));
    }

    @Test
    public void unchangedRowsAndThrottleKeepRedrawsLow() {
        MayaChats.ActivityItem a1 = item(MayaChats.ActivityKind.RUNNING, "r1", "Task", "Opening app",
                MayaChats.TaskState.RUNNING, 100L, false, false, null);
        MayaChats.ActivityItem a2 = item(MayaChats.ActivityKind.RUNNING, "r1", "Task", "Opening app",
                MayaChats.TaskState.RUNNING, 100L, false, false, null);
        MayaChats.ActivityItem changed = item(MayaChats.ActivityKind.RUNNING, "r1", "Task", "Typing",
                MayaChats.TaskState.RUNNING, 100L, false, false, null);
        MayaActivityLogic.Row rowA1 = new MayaActivityLogic.Row(MayaActivityLogic.RowKind.ITEM, a1, false, 0, 0,
                MayaTaskLogic.Badge.WORKING, MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.iconFor(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.tileFor(MayaTaskLogic.Badge.WORKING), true, true, false,
                MayaActivityLogic.Action.OPEN_TASK);
        MayaActivityLogic.Row rowA2 = new MayaActivityLogic.Row(MayaActivityLogic.RowKind.ITEM, a2, false, 0, 0,
                MayaTaskLogic.Badge.WORKING, MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.iconFor(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.tileFor(MayaTaskLogic.Badge.WORKING), true, true, false,
                MayaActivityLogic.Action.OPEN_TASK);
        MayaActivityLogic.Row rowChanged = new MayaActivityLogic.Row(MayaActivityLogic.RowKind.ITEM, changed,
                false, 0, 0, MayaTaskLogic.Badge.WORKING,
                MayaActivityLogic.statusLabelRes(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.iconFor(MayaTaskLogic.Badge.WORKING),
                MayaActivityLogic.tileFor(MayaTaskLogic.Badge.WORKING), true, true, false,
                MayaActivityLogic.Action.OPEN_TASK);
        assertTrue(MayaActivityLogic.sameRows(Collections.singletonList(rowA1),
                Collections.singletonList(rowA2)));
        assertFalse(MayaActivityLogic.sameRows(Collections.singletonList(rowA1),
                Collections.singletonList(rowChanged)));
        assertFalse(MayaActivityLogic.sameRows(Collections.singletonList(rowA1),
                Arrays.asList(rowA1, rowA1)));
        assertTrue(MayaActivityLogic.sameRows(Collections.<MayaActivityLogic.Row>emptyList(),
                Collections.<MayaActivityLogic.Row>emptyList()));
        assertFalse(MayaActivityLogic.sameRows(null, Collections.singletonList(rowA1)));

        // At most one redraw per 250ms: four a second, with a trailing redraw once events settle.
        assertEquals(250L, MayaActivityLogic.REFRESH_MIN_INTERVAL_MS);
        assertEquals(0L, MayaActivityLogic.refreshDelayMs(1000L, 0L));
        assertEquals(250L, MayaActivityLogic.refreshDelayMs(1000L, 1000L));
        assertEquals(150L, MayaActivityLogic.refreshDelayMs(1100L, 1000L));
        assertEquals(0L, MayaActivityLogic.refreshDelayMs(1250L, 1000L));
        assertEquals(0L, MayaActivityLogic.refreshDelayMs(1300L, 1000L));
    }

    @Test
    public void searchQueryIsMemoryOnlyAndNeverSaved() {
        // Typed words are never written to saved instance state.
        assertNull(MayaActivityLogic.queryForSavedState("secret phrase"));
        assertNull(MayaActivityLogic.queryForSavedState(""));
        assertNull(MayaActivityLogic.queryForSavedState(null));

        MayaActivityLogic.SearchMemory memory = new MayaActivityLogic.SearchMemory();
        assertEquals("", memory.get());
        memory.set("secret phrase");
        // After rotation a new Activity instance reads the same in-memory store.
        assertEquals("secret phrase", memory.get());
        memory.set(null);
        assertEquals("", memory.get());
        memory.set("again");
        memory.clear();
        assertEquals("", memory.get());

        // Search always asks MayaLook to keep FLAG_SECURE (unknown/private path).
        assertTrue(MayaLook.needsSecure(false, true));
        assertTrue(MayaLook.needsSecure(true, true));
    }

    @Test
    public void dayKindLabelsTodayYesterdayThisWeekAndEarlier() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long now = utcMillis(utc, 2026, Calendar.DECEMBER, 24, 12, 0);
        assertEquals(MayaActivityLogic.DayKind.TODAY,
                MayaActivityLogic.dayKind(utcMillis(utc, 2026, Calendar.DECEMBER, 24, 0, 5), now, utc));
        assertEquals(MayaActivityLogic.DayKind.YESTERDAY,
                MayaActivityLogic.dayKind(utcMillis(utc, 2026, Calendar.DECEMBER, 23, 23, 55), now, utc));
        assertEquals(MayaActivityLogic.DayKind.THIS_WEEK,
                MayaActivityLogic.dayKind(utcMillis(utc, 2026, Calendar.DECEMBER, 21, 10, 0), now, utc));
        assertEquals(MayaActivityLogic.DayKind.EARLIER,
                MayaActivityLogic.dayKind(utcMillis(utc, 2026, Calendar.DECEMBER, 1, 10, 0), now, utc));
        assertEquals(MayaActivityLogic.DayKind.EARLIER, MayaActivityLogic.dayKind(0L, now, utc));
        assertEquals("Thursday", MayaActivityLogic.weekdayName(now, utc, Locale.ENGLISH));
    }

    @Test
    public void futureReminderShowsItsRealDayNotToday() {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        long now = utcMillis(utc, 2027, Calendar.JANUARY, 2, 10, 0);
        long jan5 = utcMillis(utc, 2027, Calendar.JANUARY, 5, 16, 0);
        MayaActivityLogic.DayKind kind = MayaActivityLogic.dayKind(jan5, now, utc);
        assertFalse("a future reminder is not Today", kind == MayaActivityLogic.DayKind.TODAY);
        assertEquals("shows the real weekday", "Tuesday", MayaChatListLogic.timeLabel(jan5, now, utc, Locale.ENGLISH, false));
        assertEquals("same-day later time is still Today",
                MayaActivityLogic.DayKind.TODAY,
                MayaActivityLogic.dayKind(utcMillis(utc, 2027, Calendar.JANUARY, 2, 16, 0), now, utc));
        long farFuture = utcMillis(utc, 2027, Calendar.JANUARY, 20, 16, 0);
        assertEquals("far future shows a real date, not Today",
                MayaActivityLogic.DayKind.EARLIER, MayaActivityLogic.dayKind(farFuture, now, utc));
        assertFalse(MayaChatListLogic.timeLabel(farFuture, now, utc, Locale.ENGLISH, false).equalsIgnoreCase("Today"));
    }

    @Test
    public void aNewPrivateOrPendingCardIsANewRowEvenWhenRedactedFieldsMatch() {
        // Finding 1: two private approval cards from different prompts show the same neutral title and
        // no text/sender, but are different rows because their hidden open identity differs.
        MayaChats.WaitingCard first = MayaChats.makeWaitingCard(MayaChats.CardKind.APPROVAL, "priv1",
                "Reply to Priya", "Send hello?", "Phone", true, true);
        MayaChats.WaitingCard second = MayaChats.makeWaitingCard(MayaChats.CardKind.APPROVAL, "priv1",
                "Reply to Priya", "Send goodbye?", "Phone", true, true);
        assertEquals(MayaChats.PRIVATE_CARD_TITLE, first.title);
        assertEquals(first.title, second.title);
        assertEquals("", first.text);
        assertEquals("", second.text);
        assertEquals("", first.from);
        assertEquals("", second.from);
        assertFalse("Hidden open identity must make them unequal", first.sameIdentity(second));
        assertTrue(first.sameIdentity(MayaChats.makeWaitingCard(MayaChats.CardKind.APPROVAL, "priv1",
                "Reply to Priya", "Send hello?", "Phone", true, true)));

        MayaChats.ActivityItem firstItem = item(MayaChats.ActivityKind.WAITING, "priv1", first.title,
                first.text, MayaChats.TaskState.WAITING, 0L, false, true, first);
        MayaChats.ActivityItem secondItem = item(MayaChats.ActivityKind.WAITING, "priv1", second.title,
                second.text, MayaChats.TaskState.WAITING, 0L, false, true, second);
        MayaChats.ActivityFeed feedA = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.singletonList(firstItem), Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList());
        MayaChats.ActivityFeed feedB = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.singletonList(secondItem), Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> rowsA = MayaActivityLogic.rows(feedA, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet());
        List<MayaActivityLogic.Row> rowsB = MayaActivityLogic.rows(feedB, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet());
        List<MayaActivityLogic.Row> rowsA2 = MayaActivityLogic.rows(feedA, MayaActivityLogic.Filter.ALL,
                Collections.<String>emptySet());
        assertFalse("A replacement private card must redraw the row", MayaActivityLogic.sameRows(rowsA, rowsB));
        assertTrue(MayaActivityLogic.sameRows(rowsA, rowsA2));

        // Finding 3: a pending reply card also carries its Waiting.Item key/time in row identity.
        MayaChats.WaitingCard pendingA = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "priv2", "Sender", "Same draft", "SMS", false, true, "rule1|SMS|Sender", 100L);
        MayaChats.WaitingCard pendingB = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "priv2", "Sender", "Same draft", "SMS", false, true, "rule2|SMS|Sender", 100L);
        assertFalse(pendingA.sameIdentity(pendingB));
        MayaChats.WaitingCard replaced = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "priv2", "Sender", "Same draft", "SMS", false, true, "rule1|SMS|Sender", 200L);
        assertFalse("A replacement reply is a new row", pendingA.sameIdentity(replaced));
        assertTrue(pendingA.waitKey.equals("rule1|SMS|Sender"));
        assertTrue(pendingA.waitAt == 100L);
    }

    @Test
    public void oneWaitingReplyStaysInOnePlaceWithDoneFailedAndRunningHistory() {
        // Finding 2: the same chat has a pending reply plus DONE, FAILED and RUNNING history rows.
        MayaChats.WaitingCard reply = MayaChats.makeWaitingCard(MayaChats.CardKind.PENDING_REPLY,
                "c1", "Sender", "Draft", "SMS", false, false, "rule1|SMS|Sender", 50L);
        MayaChats.ActivityItem waiting = item(MayaChats.ActivityKind.WAITING, "c1", reply.title,
                reply.text, MayaChats.TaskState.WAITING, 0L, false, true, reply);
        MayaChats.ActivityItem doneHistory = item(MayaChats.ActivityKind.DONE, "c1", "Task",
                "preview", MayaChats.TaskState.DONE, 30L, false, false, null);
        MayaChats.ActivityItem failedHistory = item(MayaChats.ActivityKind.DONE, "c1", "Task",
                "failed", MayaChats.TaskState.FAILED, 40L, false, false, null);
        MayaChats.ActivityItem runningHistory = item(MayaChats.ActivityKind.RUNNING, "c1", "Task",
                "Opening app", MayaChats.TaskState.RUNNING, 60L, false, false, null);
        MayaChats.ActivityItem otherDone = item(MayaChats.ActivityKind.DONE, "d2", "Other task",
                "preview", MayaChats.TaskState.DONE, 20L, false, false, null);
        MayaChats.ActivityFeed mixed = feed(Collections.singletonList(runningHistory),
                Collections.singletonList(waiting), Arrays.asList(doneHistory, failedHistory, otherDone),
                Collections.<MayaChats.ActivityItem>emptyList());

        List<MayaActivityLogic.Row> allRows = MayaActivityLogic.rows(mixed,
                MayaActivityLogic.Filter.ALL, Collections.<String>emptySet());
        int waitingRowsC1 = 0;
        List<String> itemIds = new ArrayList<>();
        for (MayaActivityLogic.Row row : allRows) {
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD && "c1".equals(row.item.chatId)) waitingRowsC1++;
            if (row.kind == MayaActivityLogic.RowKind.ITEM) itemIds.add(row.item.chatId);
        }
        assertEquals("One waiting row for the pending reply", 1, waitingRowsC1);
        assertEquals("No Done, Recent or Running duplicate for the waiting chat", Collections.singletonList("d2"), itemIds);
        assertEquals(1, MayaActivityLogic.waitingCount(mixed));

        List<MayaActivityLogic.Row> doneRows = MayaActivityLogic.rows(mixed,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        List<String> doneIds = new ArrayList<>();
        for (MayaActivityLogic.Row row : doneRows) {
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD) fail("Done filter must not show the waiting reply");
            if (row.kind == MayaActivityLogic.RowKind.ITEM) doneIds.add(row.item.chatId);
        }
        assertEquals(Collections.singletonList("d2"), doneIds);

        // Only the pending reply and its histories: Done filter has nothing, so it shows its plain empty row.
        MayaChats.ActivityFeed onlyWaitingChat = feed(Collections.singletonList(runningHistory),
                Collections.singletonList(waiting), Arrays.asList(doneHistory, failedHistory),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> emptyDone = MayaActivityLogic.rows(onlyWaitingChat,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(1, emptyDone.size());
        assertEquals(MayaActivityLogic.RowKind.EMPTY, emptyDone.get(0).kind);
        assertEquals(R.string.maya_activity_empty_done_title, emptyDone.get(0).titleRes);

        // An ordinary chat's DONE history still sits under Done and in the Done filter.
        MayaChats.ActivityFeed plainDone = feed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(), Collections.singletonList(otherDone),
                Collections.<MayaChats.ActivityItem>emptyList());
        List<MayaActivityLogic.Row> plainDoneRows = MayaActivityLogic.rows(plainDone,
                MayaActivityLogic.Filter.DONE, Collections.<String>emptySet());
        assertEquals(2, plainDoneRows.size());
        assertEquals("d2", plainDoneRows.get(1).item.chatId);
    }

    private static long utcMillis(TimeZone tz, int year, int month, int day, int hour, int minute) {
        Calendar c = Calendar.getInstance(tz);
        c.clear();
        c.set(year, month, day, hour, minute, 0);
        return c.getTimeInMillis();
    }
}
