package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.Calendar;

/**
 * Pure-Java rules for the Activity and Search screens (N6): filter order, section order
 * (waiting, running, planned, done), truthful status labels that never say Done for a task that is
 * not done, waiting-card actions that only open Maya's card, private-row masking, search empty
 * states and newest-first order. No Android views or live chat state live here.
 */
final class MayaActivityLogic {
    private MayaActivityLogic() {
    }

    // ------------------------------------------------------------------ Activity filters and counts

    enum Filter {
        ALL, WAITING, PLANNED, DONE
    }

    static final Filter[] FILTERS = {Filter.ALL, Filter.WAITING, Filter.PLANNED, Filter.DONE};

    static Filter filterAt(int index) {
        if (index < 0 || index >= FILTERS.length) return Filter.ALL;
        return FILTERS[index];
    }

    static int indexOf(Filter filter) {
        for (int i = 0; i < FILTERS.length; i++) {
            if (FILTERS[i] == filter) return i;
        }
        return 0;
    }

    static Filter parseFilter(String name, Filter fallback) {
        if (name == null) return fallback;
        for (Filter f : FILTERS) {
            if (f.name().equals(name)) return f;
        }
        return fallback;
    }

    /** True when this Activity tab lists the waiting rows (All and Waiting do; Planned and Done do not). */
    static boolean listsWaiting(Filter filter) {
        Filter f = filter == null ? Filter.ALL : filter;
        return f == Filter.ALL || f == Filter.WAITING;
    }

    /** Label for a filter pill. The Waiting label takes the waiting count as its one format argument. */
    static int filterLabelRes(Filter filter) {
        if (filter == null) return R.string.maya_activity_filter_all;
        switch (filter) {
            case WAITING: return R.string.maya_activity_filter_waiting_count;
            case PLANNED: return R.string.maya_activity_filter_planned;
            case DONE: return R.string.maya_activity_filter_done;
            default: return R.string.maya_activity_filter_all;
        }
    }

    /** Number shown on the Waiting chip: one per waiting card or auto-waiting chat. */
    static int waitingCount(MayaChats.ActivityFeed feed) {
        return feed == null ? 0 : feed.waiting.size();
    }

    // ------------------------------------------------------------------ Activity row model

    enum RowKind {
        WAITING_CARD, SECTION, ITEM, EMPTY
    }

    /** Palette role for a row's 44dp icon tile. */
    enum Tile {
        NONE, GOLD, BLUE, GREEN, RED, ORANGE, PURPLE, TEAL
    }

    enum Action {
        NONE, OPEN_CARD, OPEN_TASK, OPEN_WAITING_REPLY
    }

    /** One flat list row for the recycled Activity list. */
    static final class Row {
        final RowKind kind;
        final MayaChats.ActivityItem item;
        final boolean privateChat;
        final int titleRes;
        final int bodyRes;
        final MayaTaskLogic.Badge badge;
        final int statusRes;
        final int iconRes;
        final Tile tile;
        final boolean firstInSection;
        final boolean lastInSection;
        final boolean canOpenCard;
        final Action action;

        Row(RowKind kind, MayaChats.ActivityItem item, boolean privateChat, int titleRes, int bodyRes,
            MayaTaskLogic.Badge badge, int statusRes, int iconRes, Tile tile,
            boolean firstInSection, boolean lastInSection, boolean canOpenCard, Action action) {
            this.kind = kind == null ? RowKind.ITEM : kind;
            this.item = item;
            this.privateChat = privateChat;
            this.titleRes = titleRes;
            this.bodyRes = bodyRes;
            this.badge = badge;
            this.statusRes = statusRes;
            this.iconRes = iconRes;
            this.tile = tile == null ? Tile.NONE : tile;
            this.firstInSection = firstInSection;
            this.lastInSection = lastInSection;
            this.canOpenCard = canOpenCard;
            this.action = action == null ? Action.NONE : action;
        }
    }

    enum Section {
        WAITING, RUNNING, PLANNED, DONE, RECENT
    }

    static int sectionRes(Section section) {
        if (section == null) return R.string.maya_activity_section_done;
        switch (section) {
            case WAITING: return R.string.maya_activity_section_waiting;
            case RUNNING: return R.string.maya_activity_section_running;
            case PLANNED: return R.string.maya_activity_section_planned;
            case RECENT: return R.string.maya_activity_section_recent;
            default: return R.string.maya_activity_section_done;
        }
    }

    /**
     * Builds the flat row list: waiting for you, running, planned, done, then recent in All. Done holds
     * only tasks whose state is genuinely DONE; other history goes to Recent. Null or empty feeds return
     * an empty list so the caller shows ActivityEmpty.
     */
    static List<Row> rows(MayaChats.ActivityFeed feed, Filter filter, Set<String> privateChatIds) {
        if (feed == null || feed.isEmpty()) return Collections.emptyList();
        Filter f = filter == null ? Filter.ALL : filter;
        boolean all = f == Filter.ALL;
        List<Row> out = new ArrayList<>();

        List<MayaChats.ActivityItem> waitingItems = new ArrayList<>();
        Set<String> waitingChatIds = new HashSet<>();
        for (MayaChats.ActivityItem item : feed.waiting) {
            if (item == null) continue;
            waitingItems.add(item);
            if (item.chatId != null && !item.chatId.isEmpty()) waitingChatIds.add(item.chatId);
        }

        List<MayaChats.ActivityItem> doneItems = new ArrayList<>();
        List<MayaChats.ActivityItem> recentItems = new ArrayList<>();
        for (MayaChats.ActivityItem item : feed.done) {
            if (item == null) continue;
            // One place per chat while its reply/card waits: history for the same chat never also
            // appears under Done or Recent in All or in the filters.
            if (item.chatId != null && !item.chatId.isEmpty() && waitingChatIds.contains(item.chatId)) continue;
            MayaTaskLogic.Badge badge = badgeForItem(item, Section.RECENT);
            if (badge == MayaTaskLogic.Badge.DONE) {
                doneItems.add(item);
            } else if (badge == MayaTaskLogic.Badge.WAITING) {
                // Waiting tasks always stay under Waiting for you, never under Done or Recent.
                waitingItems.add(item);
                if (item.chatId != null && !item.chatId.isEmpty()) waitingChatIds.add(item.chatId);
            } else {
                recentItems.add(item);
            }
        }

        if (all || f == Filter.WAITING) {
            addWaiting(out, waitingItems);
        }
        if (all) {
            addItems(out, feed.running, Section.RUNNING, privateChatIds, waitingChatIds);
        }
        if (all || f == Filter.PLANNED) {
            addItems(out, feed.planned, Section.PLANNED, privateChatIds, null);
        }
        if (all || f == Filter.DONE) {
            addItems(out, doneItems, Section.DONE, privateChatIds, null);
        }
        if (all) {
            addItems(out, recentItems, Section.RECENT, privateChatIds, null);
        }
        if (out.isEmpty()) {
            out.add(emptyRow(f));
        }
        return out;
    }

    private static void addWaiting(List<Row> out, List<MayaChats.ActivityItem> items) {
        List<MayaChats.ActivityItem> kept = new ArrayList<>();
        if (items != null) {
            for (MayaChats.ActivityItem item : items) {
                if (item != null) kept.add(item);
            }
        }
        if (kept.isEmpty()) return;
        out.add(sectionRow(sectionRes(Section.WAITING)));
        for (int i = 0; i < kept.size(); i++) {
            MayaChats.ActivityItem item = kept.get(i);
            boolean priv = item.card != null && item.card.isPrivate;
            boolean canOpenCard = item.card != null && item.card.canOpenInBubble;
            out.add(new Row(RowKind.WAITING_CARD, item, priv, 0, 0, MayaTaskLogic.Badge.WAITING,
                    R.string.maya_activity_waiting_ok, R.drawable.maya_ic_bell, Tile.GOLD,
                    i == 0, i == kept.size() - 1, canOpenCard, actionFor(item)));
        }
    }

    private static void addItems(List<Row> out, List<MayaChats.ActivityItem> items, Section section,
                                 Set<String> privateChatIds, Set<String> skipChatIds) {
        List<MayaChats.ActivityItem> kept = new ArrayList<>();
        if (items != null) {
            for (MayaChats.ActivityItem item : items) {
                if (item == null) continue;
                if (skipChatIds != null && item.chatId != null && skipChatIds.contains(item.chatId)) continue;
                kept.add(item);
            }
        }
        if (kept.isEmpty()) return;
        out.add(sectionRow(sectionRes(section)));
        for (int i = 0; i < kept.size(); i++) {
            MayaChats.ActivityItem item = kept.get(i);
            boolean priv = isPrivateId(privateChatIds, item.chatId);
            MayaTaskLogic.Badge badge = badgeForItem(item, section);
            out.add(new Row(RowKind.ITEM, item, priv, 0, 0, badge, statusLabelRes(badge),
                    iconFor(badge), tileFor(badge), i == 0, i == kept.size() - 1, false, actionFor(item)));
        }
    }

    private static Row sectionRow(int titleRes) {
        return new Row(RowKind.SECTION, null, false, titleRes, 0, null, 0, 0, Tile.NONE,
                false, false, false, Action.NONE);
    }

    private static Row emptyRow(Filter filter) {
        int title;
        int body;
        if (filter == Filter.WAITING) {
            title = R.string.maya_activity_empty_waiting_title;
            body = R.string.maya_activity_empty_waiting_body;
        } else if (filter == Filter.PLANNED) {
            title = R.string.maya_activity_empty_planned_title;
            body = R.string.maya_activity_empty_planned_body;
        } else {
            title = R.string.maya_activity_empty_done_title;
            body = R.string.maya_activity_empty_done_body;
        }
        return new Row(RowKind.EMPTY, null, false, title, body, null, 0, 0, Tile.NONE,
                false, false, false, Action.NONE);
    }

    // ------------------------------------------------------------------ State and labels

    /**
     * Truthful badge for an Activity row. Uses {@link MayaTaskLogic#badgeFor}, so Done can only
     * appear for a task whose state is genuinely DONE.
     */
    static MayaTaskLogic.Badge badgeForItem(MayaChats.ActivityItem item, Section section) {
        if (item == null) return MayaTaskLogic.Badge.UNKNOWN;
        if (section == Section.PLANNED && item.paused) return MayaTaskLogic.Badge.PAUSED_OTHER;
        boolean running = section == Section.RUNNING && item.kind == MayaChats.ActivityKind.RUNNING;
        boolean waiting = item.waiting || item.kind == MayaChats.ActivityKind.WAITING;
        return MayaTaskLogic.badgeFor(item.state, MayaChats.PauseKind.NONE, waiting, item.paused, running);
    }

    static int statusLabelRes(MayaTaskLogic.Badge badge) {
        if (badge == null) return R.string.maya_activity_status_unknown;
        switch (badge) {
            case WORKING: return R.string.maya_activity_status_working;
            case WAITING: return R.string.maya_activity_status_waiting;
            case PAUSED_OWN: return R.string.maya_activity_status_paused_own;
            case PAUSED_OTHER: return R.string.maya_activity_status_paused;
            case DONE: return R.string.maya_activity_status_done;
            case STOPPED: return R.string.maya_activity_status_stopped;
            case FAILED: return R.string.maya_activity_status_failed;
            case INTERRUPTED: return R.string.maya_activity_status_interrupted;
            case PLANNED: return R.string.maya_activity_status_planned;
            case IDLE: return R.string.maya_activity_status_idle;
            default: return R.string.maya_activity_status_unknown;
        }
    }

    static int iconFor(MayaTaskLogic.Badge badge) {
        if (badge == null) return R.drawable.maya_ic_info;
        switch (badge) {
            case WORKING: return R.drawable.maya_ic_route;
            case WAITING: return R.drawable.maya_ic_bell;
            case PAUSED_OWN:
            case PAUSED_OTHER: return R.drawable.maya_ic_pause;
            case DONE: return R.drawable.maya_ic_check;
            case STOPPED: return R.drawable.maya_ic_stop;
            case FAILED: return R.drawable.maya_ic_warn;
            case INTERRUPTED: return R.drawable.maya_ic_refresh;
            case PLANNED: return R.drawable.maya_ic_clock;
            case IDLE: return R.drawable.maya_ic_chat;
            default: return R.drawable.maya_ic_info;
        }
    }

    static Tile tileFor(MayaTaskLogic.Badge badge) {
        if (badge == null) return Tile.PURPLE;
        switch (badge) {
            case WORKING:
            case IDLE: return Tile.BLUE;
            case WAITING: return Tile.GOLD;
            case PAUSED_OWN:
            case PAUSED_OTHER: return Tile.PURPLE;
            case DONE: return Tile.GREEN;
            case STOPPED:
            case FAILED: return Tile.RED;
            case INTERRUPTED: return Tile.ORANGE;
            case PLANNED: return Tile.TEAL;
            default: return Tile.PURPLE;
        }
    }

    static int tileBg(Tile tile, MayaLook.Palette p) {
        if (tile == null || p == null) return 0;
        switch (tile) {
            case GOLD: return p.goldBg;
            case BLUE: return p.blueBg;
            case GREEN: return p.greenBg;
            case RED: return p.redBg;
            case ORANGE: return p.orangeBg;
            case PURPLE: return p.purpleBg;
            case TEAL: return p.tealBg;
            default: return p.chip;
        }
    }

    static int tileFg(Tile tile, MayaLook.Palette p) {
        if (tile == null || p == null) return 0;
        switch (tile) {
            case GOLD: return p.ink;
            case BLUE: return p.blue;
            case GREEN: return p.green;
            case RED: return p.red;
            case ORANGE: return p.orange;
            case PURPLE: return p.purple;
            case TEAL: return p.teal;
            default: return p.sub;
        }
    }

    // ------------------------------------------------------------------ Rows, masking and actions

    static boolean isPrivateChat(MayaChats.ChatSummary summary) {
        return summary != null && summary.isPrivate;
    }

    static boolean isPrivateId(Set<String> privateChatIds, String chatId) {
        return privateChatIds != null && chatId != null && !chatId.isEmpty()
                && privateChatIds.contains(chatId);
    }

    /** Private rows show no title: only the neutral label, never the chat's own words. */
    static String maskTitle(String title, boolean privateChat, String privateLabel) {
        if (privateChat) return privateLabel == null ? "" : privateLabel;
        return title == null ? "" : title;
    }

    /** Private rows show no text at all. */
    static String maskText(String text, boolean privateChat) {
        if (privateChat) return "";
        return text == null ? "" : text;
    }

    /** Joins a status label and a second detail, keeping one copy when they are the same words. */
    static String joinLabel(String first, String second, String separator) {
        String a = first == null ? "" : first.trim();
        String b = second == null ? "" : second.trim();
        if (a.isEmpty()) return b;
        if (b.isEmpty() || b.equalsIgnoreCase(a)) return a;
        String sep = separator == null ? " · " : separator;
        return a + sep + b;
    }

    /**
     * Waiting rows open Maya's card (never answer it); pending notification replies open Buddy's
     * WaitingActivity screen where they can be answered; every other row opens its task screen.
     * Approval and question cards keep the existing bubble-card path, with a stale card falling
     * back to the task screen.
     */
    static Action actionFor(MayaChats.ActivityItem item) {
        if (item == null) return Action.NONE;
        if (item.kind == MayaChats.ActivityKind.WAITING) {
            if (item.card != null && item.card.kind == MayaChats.CardKind.PENDING_REPLY) {
                return Action.OPEN_WAITING_REPLY;
            }
            if (item.card != null && item.card.canOpenInBubble) return Action.OPEN_CARD;
            if (!safe(item.chatId).isEmpty()) return Action.OPEN_TASK;
            return Action.NONE;
        }
        return safe(item.chatId).isEmpty() ? Action.NONE : Action.OPEN_TASK;
    }

    /** True when every row is the same kind and shows the same text, state, icon and action. */
    static boolean sameRows(List<Row> a, List<Row> b) {
        if (a == b) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!sameRow(a.get(i), b.get(i))) return false;
        }
        return true;
    }

    private static boolean sameRow(Row a, Row b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        return a.kind == b.kind && a.privateChat == b.privateChat
                && a.titleRes == b.titleRes && a.bodyRes == b.bodyRes
                && a.badge == b.badge && a.statusRes == b.statusRes
                && a.iconRes == b.iconRes && a.tile == b.tile
                && a.firstInSection == b.firstInSection && a.lastInSection == b.lastInSection
                && a.canOpenCard == b.canOpenCard && a.action == b.action
                && sameItem(a.item, b.item);
    }

    private static boolean sameItem(MayaChats.ActivityItem a, MayaChats.ActivityItem b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.kind != b.kind || !safe(a.chatId).equals(safe(b.chatId))
                || !safe(a.title).equals(safe(b.title))
                || !safe(a.subtitle).equals(safe(b.subtitle))
                || a.state != b.state || a.timestamp != b.timestamp
                || a.paused != b.paused || a.waiting != b.waiting) return false;
        return sameCard(a.card, b.card);
    }

    private static boolean sameCard(MayaChats.WaitingCard a, MayaChats.WaitingCard b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        // Compare full hidden identity too (open match text, waiting key/time), not only visible fields.
        return a.sameIdentity(b);
    }

    /** Minimum spacing between redraws; at most four redraws a second under a flood of chat events. */
    static final long REFRESH_MIN_INTERVAL_MS = 250L;

    /** Wait before the next redraw: 0 if allowed now, else the remaining part of the interval. */
    static long refreshDelayMs(long nowMs, long lastRefreshMs) {
        if (lastRefreshMs <= 0L) return 0L;
        long wait = lastRefreshMs + REFRESH_MIN_INTERVAL_MS - nowMs;
        return wait > 0L ? wait : 0L;
    }

    // ------------------------------------------------------------------ Search logic

    /** Short wait after typing stops before searching, so typing never waits on a search. */
    static final long SEARCH_WAIT_MS = 250L;

    /**
     * Search typed words live in memory only across rotation; they are never written to saved
     * instance state (a sensitive phrase, including an incognito chat's title, must not persist there).
     */
    static final class SearchMemory {
        private String query = "";

        String get() {
            return query;
        }

        void set(String q) {
            query = q == null ? "" : q;
        }

        void clear() {
            query = "";
        }
    }

    static final SearchMemory SEARCH_MEMORY = new SearchMemory();

    /** Search queries are never saved; null always means "memory only, not in saved state". */
    static String queryForSavedState(String query) {
        return null;
    }

    enum SearchEmpty {
        START, TYPING, NOTHING, RESULTS
    }

    static String normalizeQuery(String query) {
        return query == null ? "" : query.trim();
    }

    /** Which state the Search list is in for the current text and last finished query. */
    static SearchEmpty searchEmpty(String rawQuery, String lastRanQuery, int hitCount) {
        String q = normalizeQuery(rawQuery);
        if (q.isEmpty()) return SearchEmpty.START;
        if (!q.equals(normalizeQuery(lastRanQuery))) return SearchEmpty.TYPING;
        return hitCount > 0 ? SearchEmpty.RESULTS : SearchEmpty.NOTHING;
    }

    static int searchEmptyTitleRes(SearchEmpty state) {
        if (state == SearchEmpty.START) return R.string.maya_search_empty_start_title;
        if (state == SearchEmpty.NOTHING) return R.string.maya_search_empty_nothing_title;
        return 0;
    }

    static int searchEmptyBodyRes(SearchEmpty state) {
        if (state == SearchEmpty.START) return R.string.maya_search_empty_start_body;
        if (state == SearchEmpty.TYPING) return R.string.maya_search_searching;
        if (state == SearchEmpty.NOTHING) return R.string.maya_search_empty_nothing_body;
        return 0;
    }

    static boolean showSearchCount(String rawQuery, String lastRanQuery) {
        String q = normalizeQuery(rawQuery);
        return !q.isEmpty() && q.equals(normalizeQuery(lastRanQuery));
    }

    static final class SearchRow {
        final MayaChats.SearchHit hit;
        final boolean privateChat;
        final MayaTaskLogic.Badge badge;
        final int statusRes;
        final int iconRes;
        final Tile tile;

        SearchRow(MayaChats.SearchHit hit, boolean privateChat, MayaTaskLogic.Badge badge,
                  int statusRes, int iconRes, Tile tile) {
            this.hit = hit;
            this.privateChat = privateChat;
            this.badge = badge;
            this.statusRes = statusRes;
            this.iconRes = iconRes;
            this.tile = tile == null ? Tile.NONE : tile;
        }
    }

    static MayaTaskLogic.Badge badgeForSearchHit(MayaChats.SearchHit hit) {
        if (hit == null) return MayaTaskLogic.Badge.UNKNOWN;
        boolean waiting = hit.state == MayaChats.TaskState.WAITING;
        boolean running = hit.state == MayaChats.TaskState.RUNNING;
        return MayaTaskLogic.badgeFor(hit.state, MayaChats.PauseKind.NONE, waiting, false, running);
    }

    static List<SearchRow> searchRows(List<MayaChats.SearchHit> hits, Set<String> privateChatIds) {
        if (hits == null || hits.isEmpty()) return Collections.emptyList();
        List<SearchRow> out = new ArrayList<>();
        for (MayaChats.SearchHit hit : hits) {
            if (hit == null) continue;
            boolean priv = isPrivateId(privateChatIds, hit.chatId);
            MayaTaskLogic.Badge badge = badgeForSearchHit(hit);
            out.add(new SearchRow(hit, priv, badge, statusLabelRes(badge), iconFor(badge), tileFor(badge)));
        }
        return out;
    }

    /** Guarantees newest-first results (same order as {@link MayaChats#searchDocs}). */
    static List<MayaChats.SearchHit> newestFirst(List<MayaChats.SearchHit> hits) {
        if (hits == null || hits.isEmpty()) return Collections.emptyList();
        List<MayaChats.SearchHit> out = new ArrayList<>(hits);
        Collections.sort(out, new Comparator<MayaChats.SearchHit>() {
            @Override
            public int compare(MayaChats.SearchHit a, MayaChats.SearchHit b) {
                if (a == null && b == null) return 0;
                if (a == null) return 1;
                if (b == null) return -1;
                int c = Long.compare(b.updatedAt, a.updatedAt);
                if (c != 0) return c;
                return safe(a.chatId).compareTo(safe(b.chatId));
            }
        });
        return out;
    }

    /** Search row second line: the matched snippet when present, else the day and time. */
    static String searchSubtitle(MayaChats.SearchHit hit, boolean privateChat, String timeLabel) {
        if (hit == null || privateChat) return "";
        String snippet = safe(hit.snippet).trim();
        if (!snippet.isEmpty()) return snippet;
        return safe(timeLabel);
    }

    // ------------------------------------------------------------------ Day and time helpers

    enum DayKind {
        TODAY, YESTERDAY, THIS_WEEK, EARLIER
    }

    /** Classifies a timestamp against now as today, yesterday, earlier this week, or older. */
    static DayKind dayKind(long timestamp, long now, TimeZone tz) {
        if (timestamp <= 0) return DayKind.EARLIER;
        TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
        Calendar then = Calendar.getInstance(zone);
        Calendar current = Calendar.getInstance(zone);
        then.setTimeInMillis(timestamp);
        current.setTimeInMillis(now);
        int diff = dayNumber(current) - dayNumber(then);
        if (diff == 0) return DayKind.TODAY;
        if (diff == 1) return DayKind.YESTERDAY;
        if (diff > 1 && diff < 7) return DayKind.THIS_WEEK;
        if (diff < 0 && diff > -7) return DayKind.THIS_WEEK;
        return DayKind.EARLIER;
    }

    private static int dayNumber(Calendar c) {
        return c.get(Calendar.YEAR) * 367 + c.get(Calendar.DAY_OF_YEAR);
    }

    static String weekdayName(long timestamp, TimeZone tz, Locale locale) {
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("EEEE",
                locale == null ? Locale.getDefault() : locale);
        if (tz != null) fmt.setTimeZone(tz);
        return fmt.format(new java.util.Date(timestamp));
    }

    static String safe(String s) {
        return s == null ? "" : s;
    }
}
