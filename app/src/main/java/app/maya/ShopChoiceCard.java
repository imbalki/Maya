package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Paint;
import android.net.Uri;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import static app.maya.Ui.*;

/**
 * Persistent chat row under shopping results when a shop page could not be read:
 * one-shot buttons ("Check <shop> in the browser", "Try another shop") and an "Open the page" link.
 */
final class ShopChoiceCard {
    private ShopChoiceCard() {
    }

    static LinearLayout build(final Context c, final ChatHub hub, final Sessions.Session ses,
                              final Sessions.Msg msg, final MayaChatStyle st, final Runnable onOpenLink) {
        final ShopPage.ChoiceRow row = msg.shopChoice;
        LinearLayout card = st != null ? st.card(c) : column(c);
        if (st == null) {
            card.setBackground(rounded(c, CARD, 14));
            card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        }
        String heading = msg.text != null && !msg.text.isEmpty() ? msg.text : row.label();
        card.addView(st != null ? st.text(c, heading, 15f, 400, st.text) : text(c, heading, 14, TEXT), full());
        if (row.offersBrowserCheck()) {
            addActionButton(card, c, hub, ses, msg, st, row.checkLabel(), row.usedCheck, true, 8, onOpenLink);
        }
        addActionButton(card, c, hub, ses, msg, st, ShopPage.ChoiceRow.TRY_ANOTHER, row.usedOther, false, row.offersBrowserCheck() ? 6 : 8, onOpenLink);
        if (!row.url.isEmpty()) {
            TextView link = st != null ? st.text(c, ShopPage.ChoiceRow.OPEN_PAGE, 15f, 500, st.accentText)
                    : text(c, ShopPage.ChoiceRow.OPEN_PAGE, 14, ACCENT_TEXT);
            link.setPaintFlags(link.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
            link.setPaddingRelative(dp(c, 4), dp(c, 10), dp(c, 4), dp(c, 4));
            link.setOnClickListener(v -> openLink(c, row.url, onOpenLink));
            card.addView(link, wrap());
        }
        return card;
    }

    /** Only choices that open the phone browser fold the bubble panel; "Try another shop" keeps the chat open. */
    static boolean foldsOnTap(boolean checkInBrowser) {
        return checkInBrowser;
    }

    private static void addActionButton(LinearLayout card, Context c, ChatHub hub, Sessions.Session ses,
                                        Sessions.Msg msg, MayaChatStyle st, String label, boolean used,
                                        boolean checkInBrowser, int topDp, Runnable onOpenLink) {
        Button b = st != null ? st.outlinedButton(c, label) : button(c, label, false);
        paintUsed(b, used);
        b.setOnClickListener(v -> {
            if (hub == null || ses == null || !b.isEnabled()) return;
            String err = hub.sendShopChoice(ses, msg, checkInBrowser);
            if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            else paintUsed(b, true);
            if (err == null && foldsOnTap(checkInBrowser) && onOpenLink != null) onOpenLink.run();
        });
        LinearLayout.LayoutParams lp = full();
        lp.topMargin = dp(c, topDp);
        card.addView(b, lp);
    }

    private static void paintUsed(Button b, boolean used) {
        b.setEnabled(!used);
        b.setAlpha(used ? 0.5f : 1f);
    }

    private static void openLink(final Context c, final String url, final Runnable onOpenLink) {
        if (url == null || url.trim().isEmpty()) return;
        String err = ShopPage.checkUrlHost(url);
        if (err != null) {
            Toast.makeText(c, err, Toast.LENGTH_SHORT).show();
            return;
        }
        if (onOpenLink != null) onOpenLink.run();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            Toast.makeText(c, R.string.chat_no_app_for_action, Toast.LENGTH_SHORT).show();
        }
    }
}
