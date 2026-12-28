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
        LinearLayout card = column(c);
        card.setBackground(rounded(c, CARD, 14));
        card.setPaddingRelative(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12));
        card.addView(text(c, bodyText, 14, TEXT),
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        Button add = button(c, c.getString(R.string.maya_free_limit_add_account), true);
        add.setOnClickListener(v -> {
            Intent i = accountIntent(c);
            if (!(c instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44));
        ap.topMargin = dp(c, 10);
        card.addView(add, ap);

        final LinearLayout local = column(c);
        card.addView(local, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final Runnable paint = () -> fillLocal(c, hub, ses, local);
        paint.run();
        LocalModels.discoverAsync(c, () -> local.post(paint));
        return card;
    }

    private static void fillLocal(final Context c, final ChatHub hub, final Sessions.Session ses, LinearLayout local) {
        local.removeAllViews();
        List<OnPhone.Model> phones = OnPhone.downloaded(c);
        List<LocalModels.Server> servers = LocalModels.cachedServers();
        if (phones.isEmpty() && servers.isEmpty()) {
            if (LocalModels.isDiscovering()) {
                TextView looking = text(c, c.getString(R.string.maya_free_limit_checking_local), 12, MUTED);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(c, 10);
                local.addView(looking, lp);
            }
            return;
        }
        TextView heading = text(c, c.getString(R.string.maya_free_limit_local_heading), 12, MUTED);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.topMargin = dp(c, 12);
        hp.bottomMargin = dp(c, 2);
        local.addView(heading, hp);
        for (final OnPhone.Model m : phones) {
            Button b = outlinedButton(c, c.getString(R.string.maya_free_limit_use_local, m.name), TEXT);
            b.setOnClickListener(v -> {
                if (hub == null || ses == null) return;
                String err = LocalModels.useOnPhone(c, hub, ses, m);
                if (err != null) Toast.makeText(c, err, Toast.LENGTH_LONG).show();
            });
            addLocalButton(local, b, c);
        }
        for (final LocalModels.Server s : servers) {
            Button b = outlinedButton(c, c.getString(R.string.maya_free_limit_use_local, s.preset), TEXT);
            b.setOnClickListener(v -> {
                if (hub == null || ses == null) return;
                LocalModels.useServer(c, hub, ses, s, err -> Toast.makeText(c, err, Toast.LENGTH_LONG).show());
            });
            addLocalButton(local, b, c);
        }
    }

    private static void addLocalButton(LinearLayout local, Button b, Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 44));
        lp.topMargin = dp(c, 6);
        local.addView(b, lp);
    }
}
