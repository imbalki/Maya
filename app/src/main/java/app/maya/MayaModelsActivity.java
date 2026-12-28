package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Maya's model list (N7 Models): search, filters and one card per model from the real lists, with an explicit tap. */
public class MayaModelsActivity extends Activity {
    static final String EXTRA_FILTER = "filter";
    private static final String STATE_QUERY = "query", STATE_FILTER = "filter",
            STATE_LOADING = "loading", STATE_SCROLL = "scroll_y", STATE_VISIBLE = "visible";

    private MayaLook.Style look;
    private LinearLayout results;
    private FrameLayout filterBar;
    private EditText search;
    private final List<MayaModelLogic.Model> models = new ArrayList<>();
    private final List<MayaModelLogic.Model> shownModels = new ArrayList<>();
    private String query = "";
    private MayaModelLogic.Filter filter = MayaModelLogic.Filter.RECOMMENDED;
    private boolean loading = true;
    private boolean built = false;
    private boolean changingSearch = false;
    private int visible = 0;
    private int scrollY = 0;
    private int generation = 0;
    private View showMore;
    private final Runnable searchLater = () -> {
        if (results != null) renderResults();
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            query = state.getString(STATE_QUERY, "");
            filter = MayaModelLogic.Filter.fromKey(state.getString(STATE_FILTER, null));
            loading = state.getBoolean(STATE_LOADING, true);
            scrollY = state.getInt(STATE_SCROLL, 0);
            visible = state.getInt(STATE_VISIBLE, 0);
        } else {
            filter = MayaModelLogic.Filter.fromKey(getIntent() == null ? null
                    : getIntent().getStringExtra(EXTRA_FILTER));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        out.putString(STATE_QUERY, query);
        out.putString(STATE_FILTER, filter.key);
        out.putBoolean(STATE_LOADING, loading);
        out.putInt(STATE_SCROLL, scrollY);
        out.putInt(STATE_VISIBLE, visible);
    }

    @Override
    protected void onPause() {
        if (results != null) results.removeCallbacks(searchLater);
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MayaLook.Style now = MayaLook.style(this);
        boolean sameLook = look != null && look.dark == now.dark && look.colour.equals(now.colour)
                && look.textSize.equals(now.textSize);
        if (!built || !sameLook) {
            boolean first = !built;
            build();
            if (first) refreshData();
        } else {
            models.clear();
            models.addAll(readModels());
            renderResults();
        }
    }

    private void build() {
        look = MayaLook.style(this);
        MayaLook.apply(this);
        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, look, getString(R.string.maya_models_title),
                getString(R.string.maya_back), v -> finish()));
        content.addView(MayaLook.secondary(this, look, getString(R.string.maya_models_sub), 16f));

        search = MayaLook.input(this, look, getString(R.string.maya_models_search), query, 1);
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT);
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        changingSearch = true;
        search.setText(query);
        changingSearch = false;
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (changingSearch) return;
                query = s.toString();
                visible = 0;
                results.removeCallbacks(searchLater);
                results.postDelayed(searchLater, MayaModelLogic.SEARCH_DEBOUNCE_MS);
            }
        });
        content.addView(search);

        filterBar = new FrameLayout(this);
        content.addView(filterBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderFilters();

        results = MayaLook.column(this, 10);
        content.addView(results);

        content.addView(MayaLook.secondary(this, look, getString(R.string.maya_models_prices_note), 15f));
        View root = MayaLook.screen(this, look, content, null);
        setContentView(root);
        built = true;
        MayaYouUi.restoreScroll(root, scrollY);
        models.clear();
        models.addAll(readModels());
        renderResults();
    }

    private void renderFilters() {
        if (filterBar == null) return;
        String[] labels = {
                getString(R.string.maya_models_filter_recommended),
                getString(R.string.maya_models_filter_free),
                getString(R.string.maya_models_filter_cheap),
                getString(R.string.maya_models_filter_pictures),
                getString(R.string.maya_models_filter_all)
        };
        MayaLook.FlowLayout bar = MayaLook.segmented(this, look, labels, filter.ordinal(), index -> {
            MayaModelLogic.Filter[] values = MayaModelLogic.Filter.values();
            if (index < 0 || index >= values.length) return;
            filter = values[index];
            visible = 0;
            renderFilters();
            renderResults();
        });
        filterBar.removeAllViews();
        filterBar.addView(bar);
    }

    private void refreshData() {
        final int gen = ++generation;
        loading = true;
        renderResults();
        Models.refresh(this, this::dataChanged);
        FreeModels.refreshCatalogueAsync(this, this::dataChanged);
        if (results != null) results.postDelayed(() -> {
            if (gen != generation || isFinishing() || isDestroyed()) return;
            loading = false;
            renderResults();
        }, 1800);
    }

    private void dataChanged() {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            generation++;
            loading = false;
            if (!built) return;
            models.clear();
            models.addAll(readModels());
            renderResults();
        });
    }

    private List<MayaModelLogic.Model> readModels() {
        List<MayaModelLogic.Model> out = new ArrayList<>();
        String agent = Prefs.backend(this);
        String current = Models.agentDefault(agent);
        FreeModels.CatalogSnapshot snapshot = FreeModels.catalogSnapshot(this);
        Map<String, FreeModels.CatalogEntry> catalog = new HashMap<>();
        for (FreeModels.CatalogEntry entry : snapshot.entries) {
            if (entry != null && !entry.id.isEmpty()) catalog.put(entry.id, entry);
        }
        Map<String, java.util.Set<String>> listedIds = new HashMap<>();
        for (Providers.P p : Providers.forAgent(agent)) {
            java.util.Set<String> ids = new java.util.HashSet<>();
            org.json.JSONArray offered = p.offered();
            for (int i = 0; i < offered.length(); i++) {
                org.json.JSONObject m = offered.optJSONObject(i);
                if (m != null) ids.add(m.optString("id"));
            }
            listedIds.put(p.id, ids);
        }
        for (String[] option : Models.optionsForMaya(agent)) {
            if (option == null || option.length < 2 || option[0] == null || option[0].isEmpty()) continue;
            String id = option[0];
            String name = option[1] == null || option[1].trim().isEmpty() ? id : option[1];
            if (id.startsWith("@")) {
                Providers.P p = Providers.of(id);
                String mid = Providers.model(id);
                JSONObject info = p == null ? null : p.modelInfo(mid);
                boolean hasCaps = OpenRouterModels.hasCapabilityInfo(info);
                boolean pictures = OpenRouterModels.seesPictures(info);
                boolean tools = OpenRouterModels.usesTools(info);
                boolean keeps = info != null && info.optBoolean("keepsData", false);
                String[] amounts = OpenRouterModels.priceAmounts(info);
                boolean hasPrice = amounts != null;
                double in = 0, outPrice = 0;
                if (hasPrice) {
                    in = info.optDouble("priceIn", 0);
                    outPrice = info.optDouble("priceOut", 0);
                }
                boolean free = info != null && OpenRouterModels.isFreeModel(mid, info);
                boolean priceKnown = info != null && (info.has("free") || hasPrice
                        || (mid != null && mid.endsWith(":free")));
                long window = info == null ? 0 : info.optLong("window", 0);
                java.util.Set<String> listed = p == null ? null : listedIds.get(p.id);
                boolean inShortList = listed == null || listed.contains(mid);
                out.add(new MayaModelLogic.Model(id, name, p == null ? "" : p.name,
                        free && priceKnown, priceKnown, pictures, tools, keeps, hasCaps,
                        hasPrice, in, outPrice, window, releaseField(info), id.equals(current), inShortList));
            } else {
                FreeModels.CatalogEntry entry = catalog.get(id);
                boolean openCode = "opencode".equals(agent);
                boolean free = entry != null ? entry.free : (openCode && Models.freeZen(id));
                boolean priceKnown = (entry != null && (entry.hasPrice || entry.free))
                        || (openCode && Models.freeZen(id));
                boolean caps = entry != null;
                boolean pictures = entry != null && entry.seesImages;
                boolean tools = entry != null && entry.usesTools;
                boolean keeps = entry != null && entry.keepsData;
                boolean hasPrice = entry != null && entry.hasPrice;
                double in = entry == null ? 0 : entry.priceIn;
                double outPrice = entry == null ? 0 : entry.priceOut;
                long window = entry == null ? 0 : entry.context;
                String provider = openCode && id.startsWith("opencode/") ? "OpenCode" : "";
                out.add(new MayaModelLogic.Model(id, name, provider,
                        free, priceKnown, pictures, tools, keeps, caps,
                        hasPrice, in, outPrice, window, entry == null ? "" : entry.released,
                        id.equals(current), true));
            }
        }
        return out;
    }

    private static String releaseField(JSONObject info) {
        if (info == null) return "";
        for (String key : new String[]{"release_date", "released", "created"}) {
            if (!info.has(key)) continue;
            Object value = info.opt(key);
            if (value instanceof Number) return String.valueOf(((Number) value).longValue());
            if (value instanceof String && !((String) value).trim().isEmpty()) return ((String) value).trim();
        }
        return "";
    }

    private void renderResults() {
        if (results == null || look == null) return;
        results.removeAllViews();
        showMore = null;
        shownModels.clear();
        if (loading && models.isEmpty()) {
            results.addView(MayaLook.secondary(this, look, getString(R.string.maya_models_loading), 17f));
            return;
        }
        if (models.isEmpty()) {
            boolean offline = !FreeModels.hasInternet(this);
            LinearLayout card = MayaLook.card(this, look, 12);
            card.addView(MayaLook.heading(this, look, getString(offline
                    ? R.string.maya_models_empty_offline_title : R.string.maya_models_empty_title), 21));
            card.addView(MayaLook.secondary(this, look, getString(offline
                    ? R.string.maya_models_empty_offline_sub : R.string.maya_models_empty_sub), 17f));
            card.addView(button(R.string.maya_models_try_again, v -> {
                loading = true;
                renderResults();
                refreshData();
            }));
            if (!offline) card.addView(button(R.string.maya_models_add_connection,
                    v -> startActivity(new Intent(this, MayaAccountsActivity.class))));
            results.addView(card);
            return;
        }
        shownModels.addAll(MayaModelLogic.visible(models, filter, query));
        if (shownModels.isEmpty()) {
            results.addView(MayaLook.secondary(this, look, getString(R.string.maya_models_no_match), 17f));
            return;
        }
        visible = MayaModelLogic.clampShown(visible, shownModels.size());
        for (int i = 0; i < visible; i++) results.addView(modelCard(shownModels.get(i)));
        addShowMore();
    }

    private void addShowMore() {
        if (showMore != null && showMore.getParent() == results) results.removeView(showMore);
        showMore = null;
        if (!MayaModelLogic.hasMore(visible, shownModels.size())) return;
        showMore = button(R.string.maya_models_show_more, v -> {
            int from = visible;
            visible = MayaModelLogic.moreShown(visible, shownModels.size());
            if (showMore != null && showMore.getParent() == results) results.removeView(showMore);
            showMore = null;
            for (int i = from; i < visible && i < shownModels.size(); i++) {
                results.addView(modelCard(shownModels.get(i)));
            }
            addShowMore();
        });
        results.addView(showMore);
    }

    private View button(int text, View.OnClickListener click) {
        return MayaLook.secondaryButton(this, look, getString(text), click);
    }

    private View modelCard(MayaModelLogic.Model model) {
        LinearLayout card = MayaLook.card(this, look, 6);
        card.setClickable(true);
        card.setFocusable(true);
        LinearLayout head = MayaLook.row(this, 8);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(MayaLook.text(this, look, model.name, 18f, 700, look.p.ink),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (model.current) {
            head.addView(badge(getString(R.string.maya_models_current), look.p.goldBg, look.p.ink));
        }
        if (model.hasCaps && model.seesPictures) {
            head.addView(badge(getString(R.string.maya_model_sees_pictures), look.p.blueBg, look.p.blue));
        }
        card.addView(head);
        String caps = capLine(model);
        if (!caps.isEmpty()) card.addView(MayaLook.secondary(this, look, caps, 16f));
        String price = MayaModelLogic.priceText(model);
        if (!price.isEmpty()) {
            card.addView(MayaLook.text(this, look, price, 16f, 600,
                    model.free ? look.p.green : look.p.ink));
        }
        String meta = MayaModelLogic.metaLine(model);
        if (!meta.isEmpty()) card.addView(MayaLook.secondary(this, look, meta, 16f));
        StringBuilder spoken = new StringBuilder(model.name);
        if (!caps.isEmpty()) spoken.append(". ").append(caps);
        if (!price.isEmpty()) spoken.append(". ").append(price);
        if (!meta.isEmpty()) spoken.append(". ").append(meta);
        if (model.current) spoken.append(". ").append(getString(R.string.maya_models_current));
        card.setContentDescription(spoken.toString());
        card.setOnClickListener(v -> onPick(model));
        return MayaProtectedDialog.protect(card); // the user alone chooses a model; agents never tap the cards
    }

    private String capLine(MayaModelLogic.Model model) {
        if (!model.hasCaps) return "";
        List<String> parts = new ArrayList<>();
        parts.add(getString(model.usesTools ? R.string.maya_model_uses_tools : R.string.maya_model_no_tools));
        if (model.keepsData) parts.add(getString(R.string.maya_model_keeps_data));
        StringBuilder b = new StringBuilder();
        for (String part : parts) {
            if (b.length() > 0) b.append(" \u00b7 ");
            b.append(part);
        }
        return b.toString();
    }

    private TextView badge(String text, int bg, int fg) {
        TextView v = MayaLook.text(this, look, text, 14f, 600, fg);
        v.setPadding(MayaLook.dp(this, 12), MayaLook.dp(this, 4), MayaLook.dp(this, 12), MayaLook.dp(this, 4));
        v.setBackground(MayaLook.pill(this, bg, 0, 15));
        return v;
    }

    private void onPick(MayaModelLogic.Model model) {
        if (model == null) return;
        if (model.current) {
            finish();
            return;
        }
        if (MayaModelLogic.requiresPaidConfirm(model)) {
            confirmPaid(model);
            return;
        }
        choose(model);
    }

    private void confirmPaid(final MayaModelLogic.Model model) {
        String price = MayaModelLogic.priceText(model);
        String message = price.startsWith("$")
                ? getString(R.string.maya_models_paid_message, model.name, price)
                : getString(R.string.maya_models_paid_message_unknown, model.name);
        AlertDialog dialog = MayaDialog.builder(this, look)
                .setTitle(R.string.maya_models_paid_title)
                .setMessage(message)
                .setPositiveButton(R.string.maya_models_paid_use, (d, which) -> choose(model))
                .setNegativeButton(R.string.maya_models_paid_cancel, null)
                .create();
        MayaProtectedDialog.show(dialog, null, false, null); // the user alone answers the paid question
    }

    /** Exactly Buddy's picker write: the default for the agent in use, after the person's tap. */
    private void choose(MayaModelLogic.Model model) {
        if (model == null || model.id.isEmpty()) return;
        String agent = Prefs.backend(this);
        Prefs.setAgentDefault(this, agent, model.id);
        Providers.markPicked(this, model.id);
        Providers.showModel(this, model.id); // a model picked from a hidden one stays offered in Buddy's pickers
        ChatHub.get(this).changed();
        finish();
    }
}
