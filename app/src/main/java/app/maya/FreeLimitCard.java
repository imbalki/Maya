package app.maya;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

import static app.maya.Ui.*;

/**
 * The message in chat when the free limit is used up and no other approved free model can take over: what happened,
 * when it resets if known, a button to Add a connection (OpenRouter or another account), and any local model found on
 * this phone (already downloaded, or a server answering on localhost). A local model is chosen only by a tap.
 */
final class FreeLimitCard {
    private FreeLimitCard() {
    }

    /** The same Add a connection destination the free-limit card uses, for the free-busy screen. */
    static Intent accountIntent(Context c) {
        return new Intent(c, AddConnectionActivity.class)
                .putExtra(AddConnectionActivity.EXTRA_TAB, AddConnectionActivity.FREE);
    }

    static LinearLayout build(final Context c, final ChatHub hub, final Sessions.Session ses, String bodyText) {
        return build(c, hub, ses, bodyText, null);
    }

    static LinearLayout build(final Context c, final ChatHub hub, final Sessions.Session ses, String bodyText,
                              MayaChatStyle st) {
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
        Button add = st != null ? st.mainButton(c, c.getString(R.string.maya_free_limit_add_account))
                : button(c, c.getString(R.string.maya_free_limit_add_account), true);
        add.setOnClickListener(v -> {
            Intent i = accountIntent(c);
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        ap.topMargin = dp(c, 10);
        card.addView(add, ap);

        final LinearLayout local = column(c);
        card.addView(local, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable paint = () -> fillLocal(c, hub, ses, local, st);
        paint.run();
        LocalModels.discoverAsync(c, () -> local.post(paint));
        return card;
    }

    private static void fillLocal(final Context c, final ChatHub hub, final Sessions.Session ses, LinearLayout local,
                                  MayaChatStyle st) {
        local.removeAllViews();
        List<OnPhone.Model> phones = OnPhone.downloaded(c);
        List<LocalModels.Server> servers = LocalModels.cachedServers();
        if (phones.isEmpty() && servers.isEmpty()) {
            if (LocalModels.isDiscovering()) {
                TextView looking = st != null ? st.text(c, c.getString(R.string.maya_free_limit_checking_local), 14f, 400, st.muted)
                        : text(c, c.getString(R.string.maya_free_limit_checking_local), 12, MUTED);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(c, 10);
                local.addView(looking, lp);
            }
            return;
        }
        TextView heading = st != null ? st.text(c, c.getString(R.string.maya_free_limit_local_heading), 14f, 400, st.muted)
                : text(c, c.getString(R.string.maya_free_limit_local_heading), 12, MUTED);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(c, 12);
        hp.bottomMargin = dp(c, 2);
        local.addView(heading, hp);
        for (final OnPhone.Model m : phones) {
            String label = c.getString(R.string.maya_free_limit_use_local, m.name);
            Button b = st != null ? st.outlinedButton(c, label) : outlinedButton(c, label, TEXT);
            b.setOnClickListener(v -> {
                if (hub == null || ses == null) return;
                String err = LocalModels.useOnPhone(c, hub, ses, m);
                if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            });
            addLocalButton(local, b, c, st);
        }
        for (final LocalModels.Server s : servers) {
            String label = c.getString(R.string.maya_free_limit_use_local, s.preset);
            Button b = st != null ? st.outlinedButton(c, label) : outlinedButton(c, label, TEXT);
            b.setOnClickListener(v -> {
                if (hub == null || ses == null) return;
                LocalModels.useServer(c, hub, ses, s, err -> Toast.makeText(c, err, Toast.LENGTH_LONG).show());
            });
            addLocalButton(local, b, c, st);
        }
    }

    private static void addLocalButton(LinearLayout local, Button b, Context c, MayaChatStyle st) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                st != null ? LinearLayout.LayoutParams.WRAP_CONTENT : dp(c, 44));
        lp.topMargin = dp(c, 6);
        local.addView(b, lp);
    }
}
