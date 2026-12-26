package app.maya;

import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;

import static app.maya.Ui.*;

/**
 * The message in a chat when a free OpenRouter model fails or times out: a plain sentence and two buttons, Try again
 * (same model) and Choose another model (the person's tap), instead of the engine's raw provider error. Nothing is
 * switched to a paid or data-keeping model by itself.
 */
final class ModelTroubleCard {
    private ModelTroubleCard() {
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable tryAgain, final Runnable chooseModel) {
        LinearLayout card = column(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        card.addView(text(c, bodyText, 14, TEXT),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        Button again = button(c, c.getString(R.string.maya_failed_try_again), true);
        again.setOnClickListener(v -> {
            if (tryAgain != null) tryAgain.run();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44));
        ap.topMargin = dp(c, 10);
        card.addView(again, ap);
        Button pick = button(c, c.getString(R.string.maya_model_choose_other), false);
        pick.setOnClickListener(v -> {
            if (chooseModel != null) chooseModel.run();
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44));
        pp.topMargin = dp(c, 8);
        card.addView(pick, pp);
        return card;
    }
}
