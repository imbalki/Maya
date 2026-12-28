package app.maya;

import android.content.Context;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import static app.maya.Ui.*;

/**
 * The message in a chat when the model used can't see pictures: says so in plain words and gives one button to pick
 * another model, instead of showing the engine's "No endpoints found that support image input" error.
 */
final class NoPicturesCard {
    private NoPicturesCard() {
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable chooseModel) {
        return build(c, bodyText, chooseModel, null);
    }

    static LinearLayout build(final Context c, String bodyText, final Runnable chooseModel, MayaChatStyle st) {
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
        Button pick = st != null ? st.mainButton(c, c.getString(R.string.maya_model_choose_other))
                : button(c, c.getString(R.string.maya_model_choose_other), true);
        pick.setOnClickListener(v -> {
            if (chooseModel != null) chooseModel.run();
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        pp.topMargin = dp(c, 10);
        card.addView(pick, pp);
        return card;
    }
}
