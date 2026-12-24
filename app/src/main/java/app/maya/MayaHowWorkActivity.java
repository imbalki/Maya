package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

/**
 * Maya's How Maya works screen (N4, {@code HowWork} from the approved designs).
 * Autonomous is the only mode that works today; Voice guided is shown with one plain sentence and cannot be
 * chosen. There is no "Fewer checks" row. The fixed "Maya always stops for" list is the approved one.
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
        out.putInt("scroll_y", scrollY);
    }

    @Override
    protected void onStart() {
        super.onStart();
        render();
    }

    private void render() {
        scrollY = MayaYouUi.scrollY(this);
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        content.setPadding(padH, MayaLook.dp(this, 28), padH, MayaLook.dp(this, 16));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_how_title),
                getString(R.string.maya_back), v -> finish()));

        boolean voiceWorks = MayaYouLogic.voiceGuidedWorks();
        boolean autonomousOn = MayaYouLogic.modeSelectable(MayaYouLogic.Mode.AUTONOMOUS, voiceWorks);
        content.addView(modeCard(s, getString(R.string.maya_how_autonomous),
                getString(R.string.maya_how_autonomous_sub), autonomousOn));
        content.addView(modeCard(s, getString(R.string.maya_how_voice_guided),
                getString(R.string.maya_how_voice_guided_sub), false));
        if (!MayaYouLogic.modeSelectable(MayaYouLogic.Mode.VOICE_GUIDED, voiceWorks)) {
            content.addView(MayaLook.secondary(this, s,
                    getString(R.string.maya_how_voice_guided_unavailable), 16f));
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

    private View modeCard(MayaLook.Style s, String title, String sub, boolean selected) {
        LinearLayout row = MayaLook.row(this, 12);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout texts = MayaLook.column(this, 2);
        texts.addView(MayaLook.text(this, s, title, 19f, 700, s.p.ink));
        texts.addView(MayaLook.secondary(this, s, sub, 16f));
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (selected) row.addView(MayaLook.iconView(this, "check", 22, s.p.ink));
        return MayaLook.card(this, s, 0, row);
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
