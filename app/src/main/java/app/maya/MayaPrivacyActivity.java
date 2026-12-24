package app.maya;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/**
 * Maya's one-screen privacy note (N4, {@code Privacy} from the approved designs and plan.md section 8,
 * "What the privacy note will say"). English only for now.
 */
public class MayaPrivacyActivity extends Activity {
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
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_privacy_title),
                getString(R.string.maya_back), v -> finish()));

        LinearLayout card = MayaLook.card(this, s, 12);
        List<MayaYouLogic.PrivacyRow> rows = MayaYouLogic.privacyRows();
        boolean first = true;
        for (MayaYouLogic.PrivacyRow row : rows) {
            if (!first) card.addView(MayaLook.divider(this, s));
            first = false;
            card.addView(privacyRow(s, row));
        }
        content.addView(card);

        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_done), v -> finish()));
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private View privacyRow(MayaLook.Style s, MayaYouLogic.PrivacyRow row) {
        String icon, title, body;
        int tileBg, tileFg;
        switch (row) {
            case AI:
                icon = "spark";
                title = getString(R.string.maya_privacy_ai_title);
                body = getString(R.string.maya_privacy_ai_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case SPEECH:
                icon = "mic";
                title = getString(R.string.maya_privacy_speech_title);
                body = getString(R.string.maya_privacy_speech_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case DOWNLOADS:
                icon = "globe";
                title = getString(R.string.maya_privacy_downloads_title);
                body = getString(R.string.maya_privacy_downloads_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case MAKERS:
                icon = "user";
                title = getString(R.string.maya_privacy_makers_title);
                body = getString(R.string.maya_privacy_makers_body);
                tileBg = s.p.blueBg;
                tileFg = s.p.blue;
                break;
            case PHONE:
            default:
                icon = "lock";
                title = getString(R.string.maya_privacy_phone_title);
                body = getString(R.string.maya_privacy_phone_body);
                tileBg = s.p.greenBg;
                tileFg = s.p.green;
                break;
        }
        return MayaLook.listRow(this, s, icon, tileBg, tileFg, title, body, false, null);
    }
}
