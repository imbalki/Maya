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
 * The automatic count is read off the main thread once per onStart with a generation guard, and the
 * row says it is checking until then (review finding 9).
 */
public class MayaExtrasActivity extends Activity {
    private int scrollY = 0;
    private boolean started = false;
    private int generation = 0;
    /** The automatic count: null and checking until read, null when it could not be read. */
    private Integer automaticOn = null;
    private boolean automaticChecking = true;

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
        automaticChecking = true;
        render();
        startSnapshot(generation);
    }

    @Override
    protected void onStop() {
        started = false;
        generation++;
        super.onStop();
    }

    private void startSnapshot(final int token) {
        final List<Sessions.Session> snapshot = MayaYouUi.sessionSnapshot(this);
        new Thread(() -> {
            final Integer count = MayaYouUi.automaticOnCount(getApplicationContext(), snapshot);
            runOnUiThread(() -> {
                if (!started || token != generation || isFinishing() || isDestroyed()) return;
                automaticOn = count;
                automaticChecking = false;
                render();
            });
        }, "maya-extras-snapshot").start();
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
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
                String sub;
                switch (MayaYouLogic.countState(automaticChecking, automaticOn)) {
                    case CHECKING: sub = getString(R.string.maya_extras_automatic_checking); break;
                    case UNKNOWN: sub = getString(R.string.maya_extras_automatic_unknown); break;
                    case OFF: sub = getString(R.string.maya_extras_automatic_off); break;
                    default: sub = getString(R.string.maya_extras_automatic_on, automaticOn); break;
                }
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
