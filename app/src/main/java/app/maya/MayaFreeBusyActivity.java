package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Maya's free-busy screen (N7 FreeBusy): what happens when nothing free is left, with the same choices as the chat card. */
public class MayaFreeBusyActivity extends Activity {
    private int scrollY = 0;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    private void render() {
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);

        LinearLayout content = MayaLook.column(this, 0);
        LinearLayout top = MayaLook.row(this, 10);
        top.setGravity(Gravity.TOP);
        LinearLayout words = MayaLook.column(this, 4);
        TextView small = MayaLook.text(this, s, getString(R.string.maya_free_busy_top), 17f, 600, s.p.onField);
        words.addView(small);
        TextView title = MayaLook.heading(this, s, getString(R.string.maya_free_busy_title), 30);
        title.setTextColor(s.p.onField);
        words.addView(title);
        top.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        top.addView(MayaLook.birdie(this, 104, MayaLook.POSE_SLEEP));
        content.addView(MayaLook.field(this, s, top));

        LinearLayout body = MayaLook.column(this, 16);
        int padH = MayaLook.dp(this, 20);
        body.setPadding(padH, MayaLook.dp(this, 4), padH, MayaLook.dp(this, 8));
        body.addView(MayaLook.text(this, s, getString(R.string.maya_free_busy_body), 19f, 500, s.p.ink));
        body.addView(MayaLook.secondary(this, s, getString(R.string.maya_free_busy_no_paid), 17f));
        content.addView(body);

        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_free_busy_try_later), "clock",
                        v -> finish()),
                MayaLook.secondaryButton(this, s, getString(R.string.maya_free_busy_own_account),
                        v -> startActivity(FreeLimitCard.accountIntent(this))),
                MayaLook.quietButton(this, s, getString(R.string.maya_free_busy_pick_free), v ->
                        startActivity(new Intent(this, MayaModelsActivity.class)
                                .putExtra(MayaModelsActivity.EXTRA_FILTER, MayaModelLogic.Filter.FREE.key))));
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(root);
        MayaYouUi.restoreScroll(root, scrollY);
    }
}
