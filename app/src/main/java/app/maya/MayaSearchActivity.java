package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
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
 * Maya's Search screen ({@code Search} from the approved designs). Searches only through
 * {@link MayaChats#search}, so incognito, hidden child and empty chats never appear. Typing waits a
 * short beat before searching and results are shown newest first by a recycled list.
 */
public class MayaSearchActivity extends Activity {
    private static final String KEY_QUERY = "maya_search_query";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable searchRunnable = new Runnable() {
        @Override
        public void run() {
            runSearch();
        }
    };
    private final MayaChats.Listener listener = this::onChatsChanged;

    private String query = "";
    private String lastRanQuery = "";
    private List<MayaActivityLogic.SearchRow> rows = new ArrayList<>();
    private MayaLook.Style style;
    private EditText field;
    private TextView countView;
    private ListView listView;
    private SearchAdapter adapter;
    private boolean built = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        MayaLook.secureScreen(this, false, true);
        if (savedInstanceState != null) {
            // Typed words survive rotation in process memory only; saved state never carries them.
            query = MayaActivityLogic.SEARCH_MEMORY.get();
        } else {
            MayaActivityLogic.SEARCH_MEMORY.clear();
            query = "";
        }
        MayaActivityLogic.SEARCH_MEMORY.set(query);
        buildUi();
        refresh();
    }

    @Override
    protected void onStart() {
        super.onStart();
        MayaLook.secureScreen(this, false, true);
        MayaChats.addListener(this, listener);
        if (!MayaActivityLogic.normalizeQuery(query).isEmpty()) {
            runSearch();
        } else {
            refresh();
        }
    }

    @Override
    protected void onStop() {
        MayaChats.removeListener(this, listener);
        mainHandler.removeCallbacks(searchRunnable);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        mainHandler.removeCallbacks(searchRunnable);
        if (isFinishing()) MayaActivityLogic.SEARCH_MEMORY.clear();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        String savedQuery = MayaActivityLogic.queryForSavedState(query);
        if (savedQuery != null) outState.putString(KEY_QUERY, savedQuery);
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        MayaLook.secureScreen(this, false, true);
        style = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout root = MayaLook.column(this, 0);
        root.setBackgroundColor(style.p.bg);
        root.setFitsSystemWindows(true);
        int padH = MayaLook.dp(this, 20);

        LinearLayout header = MayaLook.column(this, 10);
        header.setPadding(padH, MayaLook.dp(this, 16), padH, MayaLook.dp(this, 4));
        header.addView(MayaLook.topBar(this, style, getString(R.string.maya_search_title),
                        getString(R.string.maya_back), v -> finish()),
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        field = buildField();
        header.addView(field, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        countView = MayaLook.sectionTitle(this, style, "");
        countView.setPadding(0, MayaLook.dp(this, 2), 0, 0);
        countView.setVisibility(View.GONE);
        header.addView(countView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(0);
        listView.setSaveEnabled(false);
        listView.setSelector(new ColorDrawable(0x00000000));
        listView.setItemsCanFocus(true);
        listView.setClipToPadding(false);
        listView.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 16));
        adapter = new SearchAdapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        built = true;
    }

    private EditText buildField() {
        EditText input = new EditText(this);
        input.setSaveEnabled(false);
        input.setFreezesText(false);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setHint(R.string.maya_search_field);
        input.setContentDescription(getString(R.string.maya_search_field));
        input.setTextSize(TypedValue.COMPLEX_UNIT_DIP,
                MayaLook.scaledSize(17f, MayaLook.effectiveScale(this, style)));
        input.setTextColor(style.p.ink);
        input.setHintTextColor(style.p.sub);
        input.setBackground(fieldBackground());
        int padH = MayaLook.dp(this, 16);
        input.setPadding(padH, 0, padH, 0);
        int minH = MayaLook.dp(this, 54);
        input.setMinHeight(minH);
        input.setMinimumHeight(minH);
        Drawable icon = getDrawable(R.drawable.maya_ic_search);
        if (icon != null) {
            icon = icon.mutate();
            icon.setTint(style.p.sub);
            input.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
            input.setCompoundDrawablePadding(MayaLook.dp(this, 10));
        }
        input.setText(query);
        if (input.getText() != null) input.setSelection(input.getText().length());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                mainHandler.removeCallbacks(searchRunnable);
                runSearch();
                return true;
            }
            return false;
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString();
                MayaActivityLogic.SEARCH_MEMORY.set(query);
                String normalized = MayaActivityLogic.normalizeQuery(query);
                if (normalized.isEmpty()) {
                    mainHandler.removeCallbacks(searchRunnable);
                    runSearch();
                } else {
                    updateUi();
                    scheduleSearch(MayaActivityLogic.SEARCH_WAIT_MS);
                }
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        return input;
    }

    private Drawable fieldBackground() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(style.p.card);
        bg.setCornerRadius(MayaLook.dp(this, 27));
        bg.setStroke(Math.max(1, Math.round(MayaLook.dp(this, 1.5f))), style.p.line2);
        return bg;
    }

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

    // ------------------------------------------------------------------ searching

    private void onChatsChanged() {
        if (!built) return;
        String q = MayaActivityLogic.normalizeQuery(query);
        if (q.isEmpty()) {
            runSearch();
        } else {
            scheduleSearch(0);
        }
    }

    private void scheduleSearch(long delayMs) {
        mainHandler.removeCallbacks(searchRunnable);
        mainHandler.postDelayed(searchRunnable, Math.max(0, delayMs));
    }

    private void runSearch() {
        if (!built) return;
        mainHandler.removeCallbacks(searchRunnable);
        String q = MayaActivityLogic.normalizeQuery(query);
        if (q.isEmpty()) {
            rows = new ArrayList<>();
            lastRanQuery = "";
            updateUi();
            return;
        }
        // MayaChats.search is main-thread only, so after the short wait this still runs here.
        // It walks every visible chat's messages and copies them before matching; on a long chat
        // list a search after the pause can stall one UI frame, though typing stays smooth because
        // the wait restarts on every keystroke. Moving this off the main thread would need a
        // snapshot search API in MayaChats (not added here).
        List<MayaChats.SearchHit> found = MayaChats.search(this, q);
        rows = MayaActivityLogic.searchRows(MayaActivityLogic.newestFirst(found),
                Collections.<String>emptySet());
        lastRanQuery = q;
        updateUi();
    }

    private void refresh() {
        if (!built) return;
        MayaLook.Style current = MayaLook.style(this);
        if (style == null || current.dark != style.dark || !current.colour.equals(style.colour)
                || current.scale != style.scale) {
            buildUi();
            refresh();
            return;
        }
        updateUi();
    }

    private void updateUi() {
        if (!built) return;
        String q = MayaActivityLogic.normalizeQuery(query);
        MayaActivityLogic.SearchEmpty state = MayaActivityLogic.searchEmpty(query, lastRanQuery, rows.size());
        adapter.setState(state, rows, q);
        if (MayaActivityLogic.showSearchCount(query, lastRanQuery)) {
            countView.setText(getString(R.string.maya_search_count_found, rows.size()));
            countView.setVisibility(View.VISIBLE);
        } else {
            countView.setVisibility(View.GONE);
        }
    }

    private void openHit(MayaChats.SearchHit hit) {
        if (hit == null || MayaActivityLogic.safe(hit.chatId).isEmpty()) return;
        Intent i = new Intent(this, MayaTaskActivity.class);
        i.putExtra(MayaTaskLogic.EXTRA_CHAT_ID, hit.chatId);
        startActivity(i);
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

    // ------------------------------------------------------------------ recycled results adapter

    private final class SearchAdapter extends BaseAdapter {
        private static final int TYPE_EMPTY = 0, TYPE_HIT = 1;

        private MayaActivityLogic.SearchEmpty emptyState = MayaActivityLogic.SearchEmpty.START;
        private String emptyQuery = "";
        private final List<MayaActivityLogic.SearchRow> items = new ArrayList<>();

        void setState(MayaActivityLogic.SearchEmpty state, List<MayaActivityLogic.SearchRow> next,
                      String normalizedQuery) {
            emptyState = state == null ? MayaActivityLogic.SearchEmpty.START : state;
            emptyQuery = normalizedQuery == null ? "" : normalizedQuery;
            items.clear();
            if (emptyState == MayaActivityLogic.SearchEmpty.RESULTS && next != null) {
                items.addAll(next);
            }
            notifyDataSetChanged();
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return emptyState == MayaActivityLogic.SearchEmpty.RESULTS ? TYPE_HIT : TYPE_EMPTY;
        }

        @Override
        public int getCount() {
            if (emptyState == MayaActivityLogic.SearchEmpty.RESULTS) return items.size();
            return 1;
        }

        @Override
        public Object getItem(int position) {
            return emptyState == MayaActivityLogic.SearchEmpty.RESULTS ? items.get(position) : emptyState;
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            if (emptyState != MayaActivityLogic.SearchEmpty.RESULTS) {
                return bindEmpty(convertView);
            }
            return bindHit(items.get(position), convertView);
        }

        private View bindEmpty(View convertView) {
            EmptyHolder h;
            if (convertView != null && convertView.getTag() instanceof EmptyHolder) {
                h = (EmptyHolder) convertView.getTag();
            } else {
                LinearLayout wrap = MayaLook.column(MayaSearchActivity.this, 0);
                wrap.setPadding(0, MayaLook.dp(MayaSearchActivity.this, 8), 0, 0);
                LinearLayout card = MayaLook.card(MayaSearchActivity.this, style, 6);
                h = new EmptyHolder();
                h.title = MayaLook.text(MayaSearchActivity.this, style, "", 18f, 700, style.p.ink);
                h.body = MayaLook.secondary(MayaSearchActivity.this, style, "", 17f);
                card.addView(h.title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(h.body, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                wrap.addView(card, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                wrap.setTag(h);
                convertView = wrap;
            }
            int titleRes = MayaActivityLogic.searchEmptyTitleRes(emptyState);
            int bodyRes = MayaActivityLogic.searchEmptyBodyRes(emptyState);
            if (titleRes == 0) {
                h.title.setVisibility(View.GONE);
            } else {
                h.title.setText(titleRes);
                h.title.setVisibility(View.VISIBLE);
            }
            if (emptyState == MayaActivityLogic.SearchEmpty.NOTHING) {
                h.body.setText(getString(bodyRes, emptyQuery));
            } else {
                h.body.setText(bodyRes);
            }
            return convertView;
        }

        private View bindHit(MayaActivityLogic.SearchRow row, View convertView) {
            HitHolder h;
            if (convertView != null && convertView.getTag() instanceof HitHolder) {
                h = (HitHolder) convertView.getTag();
            } else {
                LinearLayout card = MayaLook.row(MayaSearchActivity.this, 14);
                card.setGravity(Gravity.CENTER_VERTICAL);
                card.setMinimumHeight(MayaLook.dp(MayaSearchActivity.this, 60));
                card.setPadding(MayaLook.dp(MayaSearchActivity.this, 16), MayaLook.dp(MayaSearchActivity.this, 10),
                        MayaLook.dp(MayaSearchActivity.this, 16), MayaLook.dp(MayaSearchActivity.this, 10));
                card.setClipToOutline(true);
                card.setClickable(true);
                card.setFocusable(true);
                card.setBackground(cardRipple());

                h = new HitHolder();
                h.card = card;
                h.tile = MayaLook.iconTile(MayaSearchActivity.this, "chat", 44, style.p.blueBg, style.p.blue);
                h.tileIcon = (ImageView) h.tile.getChildAt(0);
                card.addView(h.tile);

                LinearLayout texts = MayaLook.column(MayaSearchActivity.this, 2);
                h.title = MayaLook.text(MayaSearchActivity.this, style, "", 17f, 600, style.p.ink);
                h.sub = MayaLook.secondary(MayaSearchActivity.this, style, "");
                texts.addView(h.title, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                texts.addView(h.sub, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                card.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                card.addView(MayaLook.iconView(MayaSearchActivity.this, "next", 22, style.p.sub));
                card.setTag(h);
                convertView = card;
            }
            final MayaChats.SearchHit hit = row.hit;
            h.card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openHit(hit);
                }
            });
            String privateLabel = getString(R.string.maya_activity_private_title);
            String rawTitle = hit == null ? "" : MayaActivityLogic.safe(hit.title).trim();
            if (rawTitle.isEmpty()) rawTitle = getString(R.string.maya_search_untitled);
            String titleText = MayaActivityLogic.maskTitle(rawTitle, row.privateChat, privateLabel);
            String subText = MayaActivityLogic.searchSubtitle(hit, row.privateChat,
                    hit == null ? "" : timeLine(hit.updatedAt));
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
            return convertView;
        }

        private final class EmptyHolder {
            TextView title;
            TextView body;
        }

        private final class HitHolder {
            LinearLayout card;
            FrameLayout tile;
            ImageView tileIcon;
            TextView title;
            TextView sub;
        }
    }
}
