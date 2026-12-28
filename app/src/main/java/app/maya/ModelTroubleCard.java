package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.maya.Ui.*;

/**
 * The message in a chat when a free model fails (reached its limit, a provider error or timed out): a plain sentence
 * and three buttons, Try again (same model), Choose another model and Add a provider (the person's tap), instead of
 * the engine's raw error. Nothing is switched to a paid or data-keeping model by itself.
 */
final class ModelTroubleCard {
    private ModelTroubleCard() {
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable tryAgain, final Runnable chooseModel) {
        return build(c, bodyText, tryAgain, chooseModel, null, null);
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable tryAgain, final Runnable chooseModel,
                              final Runnable addProvider) {
        return build(c, bodyText, tryAgain, chooseModel, addProvider, null);
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable tryAgain, final Runnable chooseModel,
                              MayaChatStyle st) {
        return build(c, bodyText, tryAgain, chooseModel, null, st);
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable tryAgain, final Runnable chooseModel,
                              final Runnable addProvider, MayaChatStyle st) {
        LinearLayout card;
        if (st != null) {
            card = st.card(c);
        } else {
            card = column(c);
            card.setBackground(rounded(c, CARD, 14));
            card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        }
        TextView body = st != null ? st.text(c, bodyText, 17f, 400, st.text) : text(c, bodyText, 14, TEXT);
        card.addView(body, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        Button again = st != null ? st.mainButton(c, c.getString(R.string.maya_failed_try_again))
                : button(c, c.getString(R.string.maya_failed_try_again), true);
        again.setOnClickListener(v -> {
            if (tryAgain != null) tryAgain.run();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        ap.topMargin = dp(c, 10);
        card.addView(again, ap);
        Button pick = st != null ? st.outlinedButton(c, c.getString(R.string.maya_model_choose_other))
                : button(c, c.getString(R.string.maya_model_choose_other), false);
        pick.setOnClickListener(v -> {
            if (chooseModel != null) chooseModel.run();
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        pp.topMargin = dp(c, 8);
        card.addView(pick, pp);
        Button add = st != null ? st.quietButton(c, c.getString(R.string.maya_model_add_provider))
                : button(c, c.getString(R.string.maya_model_add_provider), false);
        add.setOnClickListener(v -> {
            if (addProvider != null) addProvider.run();
            else openAddProvider(c);
        });
        LinearLayout.LayoutParams addP = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        addP.topMargin = dp(c, 8);
        card.addView(add, addP);
        return card;
    }

    /** Opens the existing Add a connection screen, starting on its Free tab. */
    static void openAddProvider(Context c) {
        if (c == null) return;
        Intent i = new Intent(c, AddConnectionActivity.class)
                .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.FREE);
        if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }
}
