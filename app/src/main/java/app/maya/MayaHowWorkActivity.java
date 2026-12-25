package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Maya's How Maya works screen (N4, {@code HowWork} from the approved designs).
 * Autonomous is the way of working, and it reflects the real first-setup setting
 * (Prefs.autonomousDefault, review finding 5): when the person chose asking first, the screen says
 * "Autonomous, asks first in new apps". Showing this screen never writes the setting. Voice guided is
 * not built: its card says "Voice guided, not available yet" and is plain text, disabled, with no radio
 * or checkable role. There is no "Fewer checks" row.
 */
public class MayaHowWorkActivity extends Activity {
    private int scrollY = 0;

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
        render();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_how_title),
                getString(R.string.maya_back), v -> finish()));

        boolean asksFirst = MayaYouLogic.wayOfWorking(Prefs.autonomousDefault(this))
                == MayaYouLogic.WayOfWorking.AUTONOMOUS_ASKS_FIRST;
        LinearLayout cards = MayaLook.column(this, 8);
        for (MayaYouLogic.ModeCard card : MayaYouLogic.modeCards(MayaYouLogic.voiceGuidedWorks())) {
            boolean autonomous = card.mode == MayaYouLogic.Mode.AUTONOMOUS;
            cards.addView(modeCard(s,
                    getString(autonomous ? R.string.maya_how_autonomous : R.string.maya_how_voice_guided),
                    getString(autonomous ? R.string.maya_how_autonomous_sub : R.string.maya_how_voice_guided_sub),
                    card.inUse, card.available));
        }
        content.addView(cards);
        if (asksFirst) {
            // The setting's page: it lives in OnboardingActivity's safety step, which no intent opens on its
            // own, so the row only says the state and where it was chosen.
            content.addView(MayaLook.card(this, s, 0, MayaLook.listRow(this, s, "user", s.p.blueBg, s.p.blue,
                    getString(R.string.maya_how_asks_first), getString(R.string.maya_how_asks_first_sub), false, null)));
        }

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_how_stops)));
        LinearLayout stops = MayaLook.card(this, s, 10);
        for (MayaYouLogic.Stop stop : MayaYouLogic.alwaysStops()) {
            LinearLayout row = MayaLook.row(this, 12);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(MayaLook.dp(this, 44));
            row.addView(MayaLook.iconView(this, stopIcon(stop), 22, s.p.sub));
            row.addView(MayaLook.text(this, s, stopLabel(stop), 17f, 500, s.p.ink),
                    new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            stops.addView(row);
        }
        content.addView(stops);
        content.addView(MayaLook.secondary(this, s, getString(R.string.maya_how_always_note), 16f));

        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_done), v -> finish()));
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    /**
     * A mode card is plain text for TalkBack, not a radio choice or button (N4 second review, finding 8). The
     * status is in its title; an unavailable card and its text are disabled.
     */
    private LinearLayout modeCard(MayaLook.Style s, String title, String sub, boolean inUse, boolean available) {
        LinearLayout row = MayaLook.row(this, 12);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setEnabled(available);
        LinearLayout texts = MayaLook.column(this, 2);
        android.widget.TextView titleView = MayaLook.text(this, s, title, 19f, 700, s.p.ink);
        titleView.setEnabled(available);
        android.widget.TextView subView = MayaLook.secondary(this, s, sub, 16f);
        subView.setEnabled(available);
        texts.addView(titleView);
        texts.addView(subView);
        texts.setEnabled(available);
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (inUse) row.addView(MayaLook.iconView(this, "check", 22, s.p.ink));
        LinearLayout card = MayaLook.card(this, s, 0, row);
        card.setEnabled(available);
        return card;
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
