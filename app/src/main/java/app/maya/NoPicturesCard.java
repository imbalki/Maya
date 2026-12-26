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
        LinearLayout card = column(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        card.addView(text(c, bodyText, 14, TEXT),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        Button pick = button(c, c.getString(R.string.maya_model_choose_other), true);
        pick.setOnClickListener(v -> {
            if (chooseModel != null) chooseModel.run();
        });
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44));
        pp.topMargin = dp(c, 10);
        card.addView(pick, pp);
        return card;
    }
}
