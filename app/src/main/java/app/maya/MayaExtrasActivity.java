package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Maya's Extra features screen (N4, {@code Extras} from the approved designs).
 * Shows only rows whose screen exists: Automatic tasks opens Buddy's Background and automation page,
 * Bubble over apps opens Buddy's bubble page, and Look opens Maya's Look screen. Phone shortcuts and
 * Home style have no working screen yet, so their rows stay out.
 */
public class MayaExtrasActivity extends Activity {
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
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_extras_title),
                getString(R.string.maya_back), v -> finish()));

        LinearLayout card = MayaLook.listCard(this, s);
        List<MayaYouLogic.ExtraRow> rows = MayaYouLogic.extraRows(MayaYouLogic.EXTRA_SCREENS);
        boolean first = true;
        for (MayaYouLogic.ExtraRow row : rows) {
            if (!first) card.addView(MayaLook.divider(this, s));
            first = false;
            card.addView(extraRow(s, row));
        }
        content.addView(card);

        View root = MayaLook.screen(this, s, content, null);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View extraRow(MayaLook.Style s, MayaYouLogic.ExtraRow row) {
        switch (row) {
            case AUTOMATIC_TASKS: {
                Integer count = MayaYouUi.automaticOnCount(this);
                String sub = count == null ? getString(R.string.maya_extras_automatic_unknown)
                        : count == 0 ? getString(R.string.maya_extras_automatic_off)
                        : getString(R.string.maya_extras_automatic_on, count);
                return MayaLook.listRow(this, s, "repeat", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_extras_automatic), sub, true,
                        v -> MayaYouUi.openSetupPage(this, "background"));
            }
            case BUBBLE: {
                MayaYouLogic.Toggle toggle = MayaYouLogic.toggle(Prefs.bubbleEnabled(this));
                String sub = toggle == MayaYouLogic.Toggle.ON ? getString(R.string.maya_extras_bubble_on)
                        : toggle == MayaYouLogic.Toggle.OFF ? getString(R.string.maya_extras_bubble_off)
                        : getString(R.string.maya_extras_bubble_unknown);
                return MayaLook.listRow(this, s, "chat", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_extras_bubble), sub, true,
                        v -> MayaYouUi.openSetupPage(this, "bubble"));
            }
            case LOOK: {
                MayaYouLogic.LookMode mode = MayaYouLogic.lookMode(MayaSettings.mode(this));
                String sub = mode == MayaYouLogic.LookMode.FOLLOW_PHONE ? getString(R.string.maya_extras_look_phone)
                        : mode == MayaYouLogic.LookMode.LIGHT ? getString(R.string.maya_extras_look_light)
                        : mode == MayaYouLogic.LookMode.DARK ? getString(R.string.maya_extras_look_dark)
                        : getString(R.string.maya_extras_look_unknown);
                return MayaLook.listRow(this, s, "sun", s.p.blueBg, s.p.blue,
                        getString(R.string.maya_extras_look), sub, true,
                        v -> MayaYouUi.open(this, MayaLookActivity.class));
            }
            default:
                return new View(this);
        }
    }
}
