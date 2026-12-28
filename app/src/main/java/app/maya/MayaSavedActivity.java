package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Maya's Saved choices screen (N8, {@code Saved} from the approved designs).
 *
 * <p>Shows the saved Always and Never answers Maya holds for calls, texts, WhatsApp and email in the same
 * SendRules.Store the app uses (Tools.contactRules), with one Remove button per answer. A remove asks first, then
 * removes only that one rule through {@link MayaSavedHealthLogic#remove}; it never adds or widens a permission.
 * Removing an Always makes Maya ask again; removing a Never makes Maya ask again instead of refusing.
 * The fixed "Maya always stops for" list, including public posts, sits at the bottom. The whole screen is protected
 * from agent taps via {@link MayaProtectedDialog#protect}.
 */
public class MayaSavedActivity extends Activity {
    private int scrollY = 0;
    private boolean started = false;
    private int generation = 0;
    private final MayaSavedHealthLogic.SavedSnapshot snapshot = new MayaSavedHealthLogic.SavedSnapshot();
    private boolean removing = false;
    private String feedback = "";
    private boolean feedbackError = false;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        generation++;
        removing = false;
        feedback = "";
        feedbackError = false;
        snapshot.onStart();
        render();
        startLoad(generation);
    }

    @Override
    protected void onStop() {
        started = false;
        generation++;
        super.onStop();
    }

    private void startLoad(final int token) {
        new Thread(() -> {
            List<SendRules.Store.Rule> loaded = null;
            try {
                loaded = MayaSavedHealthLogic.savedChoices(Tools.contactRules(getApplicationContext()));
            } catch (Throwable ignored) {
                loaded = null;
            }
            final List<SendRules.Store.Rule> result = loaded;
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                snapshot.finished(result);
                render();
            });
        }, "maya-saved-load").start();
    }

    /** Asks before removing; only the positive tap removes that one rule. */
    private void confirmRemove(final SendRules.Store.Rule item) {
        if (item == null || removing) return;
        MayaLook.Style s = MayaLook.style(this);
        AlertDialog d = MayaDialog.builder(this, s)
                .setTitle(getString(R.string.maya_saved_remove_title))
                .setMessage(getString(R.string.maya_saved_remove_body, item.name))
                .setPositiveButton(R.string.maya_saved_remove, (dlg, w) -> removeRule(item))
                .setNegativeButton(R.string.maya_task_add_cancel, null)
                .create();
        MayaDialog.show(d, s);
        Ui.protect(d.getWindow().getDecorView());
    }

    private void removeRule(final SendRules.Store.Rule item) {
        if (item == null || removing) return;
        removing = true;
        feedback = "";
        feedbackError = false;
        final int token = ++generation;
        render();
        new Thread(() -> {
            boolean callOk = true;
            try {
                MayaSavedHealthLogic.remove(Tools.contactRules(getApplicationContext()), item);
            } catch (Throwable t) {
                callOk = false;
            }
            List<SendRules.Store.Rule> next = null;
            try {
                next = MayaSavedHealthLogic.savedChoices(Tools.contactRules(getApplicationContext()));
            } catch (Throwable ignored) {
                next = null;
            }
            final boolean removed = callOk && next != null
                    && !MayaSavedHealthLogic.containsRule(next, item);
            final List<SendRules.Store.Rule> result = next;
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                removing = false;
                snapshot.finished(result);
                feedbackError = !removed;
                feedback = getString(removed ? R.string.maya_saved_removed
                        : R.string.maya_saved_remove_failed);
                render();
            });
        }, "maya-saved-remove").start();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_saved_title),
                getString(R.string.maya_back), v -> finish()));

        if (snapshot.checking) {
            content.addView(MayaLook.card(this, s, 8,
                    MayaLook.secondary(this, s, getString(R.string.maya_you_saved_checking), 17f)));
        } else if (snapshot.failed) {
            content.addView(MayaLook.card(this, s, 8,
                    MayaLook.text(this, s, getString(R.string.maya_saved_load_failed), 16f, 600, s.p.red)));
        } else if (snapshot.isEmpty()) {
            content.addView(MayaLook.card(this, s, 8,
                    MayaLook.secondary(this, s, getString(R.string.maya_saved_empty), 17f)));
        } else {
            List<SendRules.Store.Rule> always = snapshot.with(SendRules.Choice.ALWAYS);
            if (!always.isEmpty()) {
                content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_saved_always_ok)));
                addRuleList(content, s, always);
            }
            List<SendRules.Store.Rule> never = snapshot.with(SendRules.Choice.NEVER);
            if (!never.isEmpty()) {
                content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_saved_never)));
                addRuleList(content, s, never);
            }
        }

        if (!feedback.isEmpty()) {
            content.addView(MayaLook.text(this, s, feedback, 16f, 600,
                    feedbackError ? s.p.red : s.p.green));
        }

        addAlwaysStops(content, s);

        View root = MayaLook.screen(this, s, content, null);
        setContentView(MayaProtectedDialog.protect(root));
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private void addRuleList(LinearLayout content, MayaLook.Style s, List<SendRules.Store.Rule> rules) {
        LinearLayout card = MayaLook.listCard(this, s);
        for (int i = 0; i < rules.size(); i++) {
            if (i > 0) card.addView(MayaLook.divider(this, s));
            card.addView(savedRow(s, rules.get(i)));
        }
        content.addView(card);
    }

    private View savedRow(MayaLook.Style s, SendRules.Store.Rule item) {
        boolean always = item.choice == SendRules.Choice.ALWAYS;
        LinearLayout top = MayaLook.row(this, 14);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setMinimumHeight(MayaLook.dp(this, 60));
        top.addView(MayaLook.iconTile(this, "user", 44,
                always ? s.p.greenBg : s.p.redBg, always ? s.p.green : s.p.red));

        LinearLayout texts = MayaLook.column(this, 0);
        texts.addView(MayaLook.text(this, s, item.name, 17f, 600, s.p.ink));
        texts.addView(MayaLook.secondary(this, s,
                getString(MayaSavedHealthLogic.channelLabelRes(item.channel))));
        top.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button remove = MayaLook.quietButton(this, s, getString(R.string.maya_saved_remove),
                v -> confirmRemove(item));
        remove.setTextColor(s.p.red);
        remove.setContentDescription(getString(R.string.maya_saved_remove_named, item.name));
        remove.setMinimumWidth(MayaLook.dp(this, 88));
        remove.setEnabled(!removing);
        if (MayaLook.effectiveScale(this, s) > 1.4f) { // large text: the button goes under the words
            LinearLayout tall = MayaLook.column(this, 6);
            tall.addView(top);
            tall.addView(remove, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            return tall;
        }
        top.addView(remove, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return top;
    }

    private void addAlwaysStops(LinearLayout content, MayaLook.Style s) {
        LinearLayout card = MayaLook.card(this, s, 10);
        card.addView(MayaLook.text(this, s, getString(R.string.maya_how_stops), 17f, 700, s.p.ink));
        for (MayaYouLogic.Stop stop : MayaSavedHealthLogic.alwaysStops()) {
            LinearLayout row = MayaLook.row(this, 12);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(MayaLook.dp(this, 44));
            row.addView(MayaLook.iconView(this, stopIcon(stop), 22, s.p.sub));
            row.addView(MayaLook.text(this, s, stopLabel(stop), 17f, 500, s.p.ink),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(row);
        }
        content.addView(card);
    }

    private String stopLabel(MayaYouLogic.Stop stop) {
        switch (stop) {
            case NEW_CONTACTS: return getString(R.string.maya_how_stop_new_contacts);
            case DELETING: return getString(R.string.maya_how_stop_deleting);
            case PUBLIC_POSTS: return getString(R.string.maya_how_stop_public_posts);
            case PAYMENT: return getString(R.string.maya_how_stop_payment);
            default: return "";
        }
    }

    private String stopIcon(MayaYouLogic.Stop stop) {
        switch (stop) {
            case NEW_CONTACTS: return "user";
            case DELETING: return "trash";
            case PUBLIC_POSTS: return "globe";
            case PAYMENT: return "lock";
            default: return "info";
        }
    }
}
