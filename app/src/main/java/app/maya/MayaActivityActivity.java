package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Maya's Activity screen ({@code Activity} and {@code ActivityEmpty} from the approved designs).
 * Shows only what {@link MayaChats#activity} returns, in the required order: waiting for you,
 * running, planned, done. A recycled {@link ListView} handles long lists. Waiting rows open Maya's
 * card through {@link MayaChats#openWaitingCard} and never answer it; every other row opens its
 * task screen. Private rows show no title or text.
 */
public class MayaActivityActivity extends Activity {
    private static final String KEY_FILTER = "maya_activity_filter";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable pendingRefresh = new Runnable() {
        @Override
        public void run() {
            refreshPending = false;
            refresh();
        }
    };
    private final MayaChats.Listener listener = this::onChatsChanged;

    private MayaActivityLogic.Filter filter = MayaActivityLogic.Filter.ALL;
    private MayaLook.Style style;
    private ListView listView;
    private ActivityAdapter adapter;
    private View emptyView;
    private LinearLayout chipsHolder;
    private TextView feedbackView;
    private String feedback = "";
    private String shownFeedback = "";
    private int chipsWaiting = -1;
    private boolean built = false;
    private boolean refreshPending = false;
    private long lastRefreshAt = 0L;
    private List<MayaActivityLogic.Row> shownRows = Collections.emptyList();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            filter = MayaActivityLogic.parseFilter(savedInstanceState.getString(KEY_FILTER),
                    MayaActivityLogic.Filter.ALL);
        }
        buildUi();
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MayaChats.addListener(this, listener);
        refresh();
    }

    @Override
    protected void onStop() {
        MayaChats.removeListener(this, listener);
        mainHandler.removeCallbacks(pendingRefresh);
        refreshPending = false;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(pendingRefresh);
        refreshPending = false;
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(KEY_FILTER, filter.name());
    }

    /** ActivityEmpty is the same screen with nothing to show; its own activity forces that state. */
    protected boolean forceEmpty() {
        return false;
    }

    /** This screen lists waiting cards and their count only on the All and Waiting tabs. */
    boolean showsWaiting() {
        return !forceEmpty() && MayaActivityLogic.listsWaiting(filter);
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        style = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout root = MayaLook.column(this, 0);
        root.setBackgroundColor(style.p.bg);
        root.setFitsSystemWindows(true);
        int padH = MayaLook.dp(this, 20);

        LinearLayout header = MayaLook.column(this, 12);
        header.setPadding(padH, MayaLook.dp(this, 20), padH, MayaLook.dp(this, 2));

        LinearLayout top = MayaLook.row(this, 12);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = MayaLook.heading(this, style, getString(R.string.maya_activity_title), 30f);
        top.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(MayaLook.iconButton(this, style, "search", getString(R.string.maya_activity_search),
                48, style.p.ink, v -> openSearch()));
        header.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        chipsHolder = MayaLook.column(this, 0);
        header.addView(chipsHolder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        chipsWaiting = -1;

        feedbackView = MayaLook.text(this, style, "", 16f, 600, style.p.red);
        feedbackView.setPadding(0, MayaLook.dp(this, 4), 0, 0);
        feedbackView.setVisibility(View.GONE);
        header.addView(feedbackView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout feedArea = new FrameLayout(this);
        feedArea.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSelector(new ColorDrawable(0x00000000));
        listView.setItemsCanFocus(true);
        listView.setClipToPadding(false);
        listView.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 16));
        adapter = new ActivityAdapter();
        listView.addFooterView(buildLiveSessionsFooter(), null, false);
        listView.setAdapter(adapter);
        feedArea.addView(listView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyView = buildEmptyView();
        emptyView.setVisibility(View.GONE);
        feedArea.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        root.addView(feedArea);
        root.addView(MayaLook.tabBar(this, style, MayaLook.TAB_ACTIVITY, this::onTab),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        setContentView(root);
        shownRows = Collections.emptyList();
        shownFeedback = "";
        mainHandler.removeCallbacks(pendingRefresh);
        refreshPending = false;
        built = true;
    }

    private View buildEmptyView() {
        LinearLayout empty = MayaLook.column(this, 12);
        empty.setGravity(Gravity.CENTER);
        int pad = MayaLook.dp(this, 24);
        empty.setPadding(pad, pad, pad, pad);
        empty.addView(MayaLook.birdie(this, 132, MayaLook.POSE_STAND));
        TextView title = MayaLook.heading(this, style, getString(R.string.maya_activity_empty_title), 26f);
        title.setGravity(Gravity.CENTER);
        empty.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView body = MayaLook.secondary(this, style, getString(R.string.maya_activity_empty_body), 18f);
        body.setGravity(Gravity.CENTER);
        empty.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Button ask = MayaLook.mainButton(this, style, getString(R.string.maya_activity_ask_maya),
                "mic", v -> openHome());
        empty.addView(ask, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams chatsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chatsLp.topMargin = MayaLook.dp(this, 16);
        empty.addView(buildAllChatsCard(), chatsLp);
        LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        liveLp.topMargin = MayaLook.dp(this, 10);
        empty.addView(buildLiveSessionsCard(), liveLp);
        return empty;
    }

    private View buildLiveSessionsFooter() {
        LinearLayout wrap = MayaLook.column(this, 10);
        wrap.setPadding(0, MayaLook.dp(this, 12), 0, MayaLook.dp(this, 8));
        wrap.addView(buildAllChatsCard(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wrap.addView(buildLiveSessionsCard(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    private View buildAllChatsCard() {
        View row = MayaLook.listRow(this, style, "chat", style.p.blueBg, style.p.blue,
                getString(R.string.maya_home_all_chats),
                getString(R.string.maya_all_chats_sub), true,
                v -> startActivity(new Intent(this, MayaChatListActivity.class)));
        return MayaLook.listCard(this, style, row);
    }

    private View buildLiveSessionsCard() {
        View row = MayaLook.listRow(this, style, "term", style.p.blueBg, style.p.blue,
                getString(R.string.maya_activity_live_sessions),
                getString(R.string.maya_activity_live_sessions_sub), true,
                v -> startActivity(new Intent(this, MonitorActivity.class)));
        row.setContentDescription(getString(R.string.maya_activity_live_sessions_desc));
        return MayaLook.listCard(this, style, row);
    }

    private void buildChips(int waitingCount) {
        if (chipsHolder == null) return;
        chipsHolder.removeAllViews();
        String[] options = new String[MayaActivityLogic.FILTERS.length];
        for (int i = 0; i < MayaActivityLogic.FILTERS.length; i++) {
            options[i] = getString(MayaActivityLogic.filterLabelRes(MayaActivityLogic.FILTERS[i]),
                    waitingCount);
        }
        MayaLook.FlowLayout chips = MayaLook.segmented(this, style, options,
                MayaActivityLogic.indexOf(filter), new MayaLook.ChoiceListener() {
                    @Override
                    public void onChoice(int index) {
                        filter = MayaActivityLogic.filterAt(index);
                        chipsWaiting = -1;
                        refresh();
                        MayaService svc = MayaService.get();
                        if (svc != null && svc.bubble() != null) svc.bubble().applyEnabled();
                    }
                });
        chipsHolder.addView(chips, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // ------------------------------------------------------------------ data and refresh

    private void refresh() {
        if (!built) return;
        mainHandler.removeCallbacks(pendingRefresh);
        refreshPending = false;
        MayaLook.Style current = MayaLook.style(this);
        if (style == null || current.dark != style.dark || !current.colour.equals(style.colour)
                || current.scale != style.scale) {
            buildUi();
            refresh();
            return;
        }

        MayaChats.ActivityFeed feed = forceEmpty()
                ? new MayaChats.ActivityFeed(Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList(),
                Collections.<MayaChats.ActivityItem>emptyList())
                : MayaChats.activity(this);

        int waiting = MayaActivityLogic.waitingCount(feed);
        if (waiting != chipsWaiting) {
            chipsWaiting = waiting;
            buildChips(waiting);
        }

        boolean nothing = feed.isEmpty();
        int chipsVis = nothing ? View.GONE : View.VISIBLE;
        if (chipsHolder.getVisibility() != chipsVis) chipsHolder.setVisibility(chipsVis);
        int emptyVis = nothing ? View.VISIBLE : View.GONE;
        if (emptyView.getVisibility() != emptyVis) emptyView.setVisibility(emptyVis);
        int listVis = nothing ? View.GONE : View.VISIBLE;
        if (listView.getVisibility() != listVis) listView.setVisibility(listVis);

        // MayaChats.activity already leaves out private and hidden chats from running, planned and
        // done rows, so no per-row chat lookup is needed. Waiting rows carry WaitingCard.isPrivate.
        List<MayaActivityLogic.Row> nextRows = nothing
                ? Collections.<MayaActivityLogic.Row>emptyList()
                : MayaActivityLogic.rows(feed, filter, Collections.<String>emptySet());
        if (!MayaActivityLogic.sameRows(shownRows, nextRows)) {
            applyRows(nextRows);
            shownRows = nextRows;
        }
        updateFeedback();
        lastRefreshAt = SystemClock.uptimeMillis();
    }

    /** Live chat events are coalesced: at most four redraws a second, with a final redraw after the burst. */
    private void onChatsChanged() {
        if (!built || refreshPending) return;
        long delay = MayaActivityLogic.refreshDelayMs(SystemClock.uptimeMillis(), lastRefreshAt);
        if (delay <= 0L) {
            refresh();
        } else {
            refreshPending = true;
            mainHandler.postDelayed(pendingRefresh, delay);
        }
    }

    private void applyRows(List<MayaActivityLogic.Row> next) {
        if (next == null || next.isEmpty()) {
            adapter.setRows(next);
            return;
        }
        int firstPos = Math.max(0, listView.getFirstVisiblePosition());
        View firstChild = listView.getChildAt(0);
        int top = firstChild == null ? 0 : firstChild.getTop();
        adapter.setRows(next);
        if (firstPos > 0 || top != 0) {
            // Keep the list where the person left it when rows really change.
            listView.setSelectionFromTop(Math.min(firstPos, next.size() - 1), top);
        }
    }

    private void updateFeedback() {
        if (feedbackView == null) return;
        if (feedback.isEmpty()) {
            shownFeedback = "";
            if (feedbackView.getVisibility() != View.GONE) feedbackView.setVisibility(View.GONE);
        } else {
            if (!feedback.equals(shownFeedback)) {
                feedbackView.setText(feedback);
                shownFeedback = feedback;
            }
            if (feedbackView.getVisibility() != View.VISIBLE) feedbackView.setVisibility(View.VISIBLE);
        }
    }

    // ------------------------------------------------------------------ actions and navigation

    private void performRowClick(MayaActivityLogic.Row row) {
        if (row == null || row.item == null) return;
        if (row.action == MayaActivityLogic.Action.OPEN_CARD) {
            boolean opened = row.item.card != null && MayaChats.openWaitingCard(this, row.item.card);
            if (opened) {
                feedback = "";
                updateFeedback();
                return;
            }
            if (!MayaActivityLogic.safe(row.item.chatId).isEmpty()) {
                openTask(row.item.chatId);
                return;
            }
            feedback = getString(R.string.maya_activity_waiting_unavailable);
            updateFeedback();
            return;
        }
        if (row.action == MayaActivityLogic.Action.OPEN_WAITING_REPLY) {
            // Buddy's own WaitingActivity screen shows the reply; this only opens it and never sends.
            boolean opened = row.item.card != null && MayaChats.openWaitingReply(this, row.item.card);
            if (opened) {
                feedback = "";
                updateFeedback();
                return;
            }
            // The reply was sent, skipped or replaced since the row was built: say so and refresh.
            feedback = getString(R.string.maya_activity_waiting_reply_unavailable);
            updateFeedback();
            refresh();
            return;
        }
        if (row.action == MayaActivityLogic.Action.OPEN_TASK
                && !MayaActivityLogic.safe(row.item.chatId).isEmpty()) {
            openTask(row.item.chatId, MayaActivityLogic.safe(row.item.laterId));
        }
    }

    private void onTab(String tab) {
        if (MayaLook.TAB_HOME.equals(tab)) {
            openHome();
        } else if (MayaLook.TAB_YOU.equals(tab)) {
            openYou();
        }
        // Activity is already showing.
    }

    private void openHome() {
        startActivity(new Intent(this, MayaHomeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        overridePendingTransition(0, 0);
        finish();
    }

    private void openYou() {
        startActivity(new Intent(this, MayaYouActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION));
        overridePendingTransition(0, 0);
        finish();
    }

    private void openSearch() {
        startActivity(new Intent(this, MayaSearchActivity.class));
    }

    private void openTask(String chatId) {
        openTask(chatId, "");
    }

    private void openTask(String chatId, String laterId) {
        Intent i = new Intent(this, MayaTaskActivity.class);
        i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, chatId);
        if (laterId != null && !laterId.isEmpty()) i.putExtra(MayaTaskLogic.EXTRA_LATER_ID, laterId);
        startActivity(i);
    }

    // ------------------------------------------------------------------ shared row texts

    private String separator() {
        return getString(R.string.maya_time_separator);
    }

    private String itemSubtitle(MayaActivityLogic.Row row) {
        if (row.privateChat || row.item == null) return "";
        String status = getString(row.statusRes);
        String extra = MayaActivityLogic.safe(row.item.subtitle).trim();
        if (row.item.kind == MayaChats.ActivityKind.PLANNED) {
            String time = row.item.timestamp > 0 ? timeLine(row.item.timestamp) : "";
            String second = MayaActivityLogic.joinLabel(extra, time, separator());
            return MayaActivityLogic.joinLabel(status, second, separator());
        }
        if (row.item.kind == MayaChats.ActivityKind.DONE) {
            String time = timeLine(row.item.timestamp);
            return MayaActivityLogic.joinLabel(status, time, separator());
        }
        return MayaActivityLogic.joinLabel(status, extra, separator());
    }

    private String timeLine(long timestamp) {
        if (timestamp <= 0) return "";
        long now = System.currentTimeMillis();
        TimeZone zone = TimeZone.getDefault();
        MayaActivityLogic.DayKind kind = MayaActivityLogic.dayKind(timestamp, now, zone);
        Date date = new Date(timestamp);
        String day;
        switch (kind) {
            case TODAY: day = getString(R.string.maya_time_today); break;
            case YESTERDAY: day = getString(R.string.maya_time_yesterday); break;
            case THIS_WEEK:
                day = MayaActivityLogic.weekdayName(timestamp, zone, Locale.getDefault());
                break;
            default: day = DateFormat.getDateFormat(this).format(date); break;
        }
        String time = DateFormat.getTimeFormat(this).format(date);
        return getString(R.string.maya_time_join, day, time);
    }

    // ------------------------------------------------------------------ drawables for this screen

    private Drawable cardRipple() {
        float radius = MayaLook.dp(this, 22);
        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.RECTANGLE);
        content.setColor(style.p.card);
        content.setCornerRadius(radius);
        content.setStroke(Math.max(1, MayaLook.dp(this, 1)), style.p.line);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(radius);
        int ripple = style.dark ? 0x33FFFFFF : 0x33171A21;
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    private Drawable darkRipple() {
        float radius = MayaLook.dp(this, 27);
        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.RECTANGLE);
        content.setColor(style.dark ? style.p.darkBand : style.p.ink);
        content.setCornerRadius(radius);
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(radius);
        int ripple = style.dark ? 0x33FFFFFF : 0x33171A21;
        return new RippleDrawable(ColorStateList.valueOf(ripple), content, mask);
    }

    private GradientDrawable goldCard() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(style.p.gold);
        bg.setCornerRadius(MayaLook.dp(this, 24));
        return bg;
    }

    // ------------------------------------------------------------------ recycled list adapter

    private final class ActivityAdapter extends BaseAdapter {
        private static final int TYPE_SECTION = 0, TYPE_WAITING = 1, TYPE_ITEM = 2, TYPE_EMPTY = 3;

        private final List<MayaActivityLogic.Row> rows = new ArrayList<>();

        void setRows(List<MayaActivityLogic.Row> next) {
            rows.clear();
            if (next != null) rows.addAll(next);
            notifyDataSetChanged();
        }

        @Override
        public int getViewTypeCount() {
            return 4;
        }

        @Override
        public int getItemViewType(int position) {
            MayaActivityLogic.Row row = rows.get(position);
            if (row.kind == MayaActivityLogic.RowKind.SECTION) return TYPE_SECTION;
            if (row.kind == MayaActivityLogic.RowKind.WAITING_CARD) return TYPE_WAITING;
            if (row.kind == MayaActivityLogic.RowKind.EMPTY) return TYPE_EMPTY;
            return TYPE_ITEM;
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            MayaActivityLogic.Row row = rows.get(position);
            int type = getItemViewType(position);
            if (type == TYPE_SECTION) return bindSection(row, convertView);
            if (type == TYPE_WAITING) return bindWaiting(row, convertView);
            if (type == TYPE_EMPTY) return bindEmpty(row, convertView);
            return bindItem(row, convertView);
        }

        private View bindSection(MayaActivityLogic.Row row, View convertView) {
            TextView tv;
            if (convertView instanceof TextView) {
                tv = (TextView) convertView;
            } else {
                tv = MayaLook.sectionTitle(MayaActivityActivity.this, style, "");
                tv.setAccessibilityHeading(true);
                tv.setPadding(MayaLook.dp(MayaActivityActivity.this, 4),
                        MayaLook.dp(MayaActivityActivity.this, 12),
                        MayaLook.dp(MayaActivityActivity.this, 4),
                        MayaLook.dp(MayaActivityActivity.this, 2));
                convertView = tv;
            }
            tv.setText(row.titleRes);
            return convertView;
        }

        private View bindEmpty(MayaActivityLogic.Row row, View convertView) {
            EmptyHolder h;
            if (convertView != null && convertView.getTag() instanceof EmptyHolder) {
                h = (EmptyHolder) convertView.getTag();
            } else {
                LinearLayout card = MayaLook.card(MayaActivityActivity.this, style, 6);
                LinearLayout wrap = MayaLook.column(MayaActivityActivity.this, 0);
                wrap.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                h = new EmptyHolder();
                h.title = MayaLook.text(MayaActivityActivity.this, style, "", 18f, 700, style.p.ink);
                h.body = MayaLook.secondary(MayaActivityActivity.this, style, "", 17f);
                card.addView(h.title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(h.body, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                wrap.setTag(h);
                convertView = wrap;
            }
            h.title.setText(row.titleRes);
            h.body.setText(row.bodyRes);
            return convertView;
        }

        private View bindWaiting(MayaActivityLogic.Row row, View convertView) {
            WaitingHolder h;
            if (convertView != null && convertView.getTag() instanceof WaitingHolder) {
                h = (WaitingHolder) convertView.getTag();
            } else {
                h = newWaitingHolder();
                convertView = h.wrap;
                convertView.setTag(h);
            }
            final MayaActivityLogic.Row target = row;
            h.card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    performRowClick(target);
                }
            });
            h.button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    performRowClick(target);
                }
            });
            h.button.setText(row.canOpenCard ? R.string.maya_activity_waiting_answer
                    : R.string.maya_activity_waiting_open);

            MayaChats.ActivityItem item = row.item;
            String privateLabel = getString(R.string.maya_activity_private_title);
            String titleText = MayaActivityLogic.maskTitle(item == null ? "" : item.title,
                    row.privateChat, privateLabel);
            String subText = item == null ? "" : MayaActivityLogic.maskText(item.subtitle, row.privateChat);
            if (subText.trim().isEmpty() && !row.privateChat) {
                subText = getString(R.string.maya_activity_waiting_ok);
            }
            h.title.setText(titleText);
            h.sub.setText(subText);
            h.sub.setVisibility(subText.isEmpty() ? View.GONE : View.VISIBLE);
            String desc;
            if (row.privateChat) {
                desc = titleText;
            } else {
                desc = MayaActivityLogic.joinLabel(titleText, subText, ", ");
                desc = MayaActivityLogic.joinLabel(desc, getString(R.string.maya_activity_waiting_ok), ", ");
            }
            h.card.setContentDescription(desc);
            return convertView;
        }

        private WaitingHolder newWaitingHolder() {
            WaitingHolder h = new WaitingHolder();
            Context c = MayaActivityActivity.this;
            h.wrap = MayaLook.column(c, 0);
            h.wrap.setPadding(0, 0, 0, MayaLook.dp(c, 10));
            h.card = MayaLook.column(c, 10);
            h.card.setPadding(MayaLook.dp(c, 16), MayaLook.dp(c, 14),
                    MayaLook.dp(c, 16), MayaLook.dp(c, 14));
            h.card.setBackground(goldCard());
            h.card.setClipToOutline(true);
            h.card.setClickable(true);
            h.card.setFocusable(true);

            boolean large = MayaLook.effectiveScale(c, style) > 1.4f;
            LinearLayout top = MayaLook.row(c, 12);
            top.setGravity(Gravity.CENTER_VERTICAL);
            top.addView(MayaLook.birdie(c, 60, MayaLook.POSE_ASK));
            LinearLayout texts = MayaLook.column(c, 2);
            h.title = MayaLook.text(c, style, "", 19f, 700, style.p.onGold);
            h.sub = MayaLook.text(c, style, "", 16f, 500, style.p.onGold);
            texts.addView(h.title, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            texts.addView(h.sub, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            h.button = MayaLook.mainButton(c, style, getString(R.string.maya_activity_waiting_answer), null);
            h.button.setTextColor(style.p.gold);
            h.button.setBackground(darkRipple());

            if (large) {
                h.card.addView(top, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                h.card.addView(h.button, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                top.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                top.addView(h.button, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                h.card.addView(top, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            h.wrap.addView(h.card, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return h;
        }

        private View bindItem(MayaActivityLogic.Row row, View convertView) {
            ItemHolder h;
            if (convertView != null && convertView.getTag() instanceof ItemHolder) {
                h = (ItemHolder) convertView.getTag();
            } else {
                Context c = MayaActivityActivity.this;
                LinearLayout card = MayaLook.row(c, 14);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setMinimumHeight(MayaLook.dp(c, 60));
                card.setPadding(MayaLook.dp(c, 16), MayaLook.dp(c, 10),
                        MayaLook.dp(c, 16), MayaLook.dp(c, 10));
                card.setClipToOutline(true);
                card.setClickable(true);
                card.setFocusable(true);
                card.setBackground(cardRipple());

                h = new ItemHolder();
                h.card = card;
                h.tile = MayaLook.iconTile(c, "chat", 44, style.p.blueBg, style.p.blue);
                h.tileIcon = (ImageView) h.tile.getChildAt(0);
                card.addView(h.tile);

                LinearLayout texts = MayaLook.column(c, 2);
                h.title = MayaLook.text(c, style, "", 17f, 600, style.p.ink);
                h.sub = MayaLook.secondary(c, style, "");
                texts.addView(h.title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                texts.addView(h.sub, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                h.cancel = MayaLook.quietButton(c, style, getString(android.R.string.cancel), null);
                card.addView(h.cancel);
                card.addView(MayaLook.iconView(c, "next", 22, style.p.sub));

                h.card.setTag(h);
                convertView = h.card;
            }
            final MayaActivityLogic.Row target = row;
            h.card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    performRowClick(target);
                }
            });
            MayaChats.ActivityItem item = row.item;
            String privateLabel = getString(R.string.maya_activity_private_title);
            String titleText = item == null ? "" : MayaActivityLogic.maskTitle(item.title,
                    row.privateChat, privateLabel);
            String subText = itemSubtitle(row);
            h.title.setText(titleText);
            h.sub.setText(subText);
            h.sub.setVisibility(subText.isEmpty() ? View.GONE : View.VISIBLE);
            int bg = MayaActivityLogic.tileBg(row.tile, style.p);
            int fg = MayaActivityLogic.tileFg(row.tile, style.p);
            Drawable tileBg = h.tile.getBackground();
            if (tileBg instanceof GradientDrawable) ((GradientDrawable) tileBg).setColor(bg);
            h.tileIcon.setImageResource(row.iconRes);
            h.tileIcon.setImageTintList(ColorStateList.valueOf(fg));
            h.card.setContentDescription(MayaActivityLogic.joinLabel(titleText, subText, ", "));
            final String laterId = item == null ? "" : item.laterId;
            h.cancel.setVisibility(laterId.isEmpty() ? View.GONE : View.VISIBLE);
            if (!laterId.isEmpty()) {
                h.cancel.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean ok = Schedules.cancelLaterById(MayaActivityActivity.this,
                                item == null ? "" : item.chatId, laterId);
                        feedback = ok ? getString(R.string.maya_task_reminder_cancelled)
                                : getString(R.string.maya_task_reminder_cancel_none);
                        refresh();
                    }
                });
            } else {
                h.cancel.setOnClickListener(null);
            }
            return convertView;
        }

        private final class EmptyHolder {
            TextView title;
            TextView body;
        }

        private final class WaitingHolder {
            LinearLayout wrap;
            LinearLayout card;
            TextView title;
            TextView sub;
            Button button;
        }

        private final class ItemHolder {
            LinearLayout card;
            FrameLayout tile;
            ImageView tileIcon;
            TextView title;
            TextView sub;
            Button cancel;
        }
    }
}
