package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;

/**
 * E6: {@code AddConnection} from the approved designs, "AI accounts": what new tasks use now, signing in to an account
 * of one's own, and Buddy's longer lists behind it. Opened under the old screen's name too (an alias in the manifest);
 * a caller that asked for one of the old screen's tabs still gets that tab.
 */
public class MayaAccountsActivity extends Activity implements Account.Listener, Connections.Listener {
    private int scrollY;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String tab = getIntent() == null ? null : getIntent().getStringExtra(AddConnectionActivity.EXTRA_TAB);
        if (tab != null) {
            more(tab);
            finish();
            return;
        }
        if (state != null) scrollY = state.getInt("scroll_y", 0);
        MayaLook.secureScreen(this, false, false);
        Account.OPENCODE.refreshIfStale(this);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        Account.addListener(this);
        Connections.addListener(this);
        render();
    }

    @Override
    protected void onPause() {
        Account.removeListener(this);
        Connections.removeListener(this);
        super.onPause();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    @Override
    public void onConnectionsChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    private void more(String tab) {
        startActivity(new Intent(this, MayaMoreConnectionsActivity.class).putExtra(AddConnectionActivity.EXTRA_TAB, tab));
    }

    private void render() {
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);
        LinearLayout content = MayaLook.column(this, 14);
        int side = MayaLook.dp(this, 20);
        content.setPadding(side, MayaLook.dp(this, 28), side, MayaLook.dp(this, 24));
        content.addView(MayaLook.topBar(this, s, getString(R.string.maya_accounts_title),
                getString(R.string.maya_back), v -> finish()));

        String agent = Prefs.backend(this), model = Models.agentDefault(agent);
        Providers.P using = Providers.of(model);
        boolean free = MayaAccountLogic.usingFree(agent, model, using != null, Models.freeZen(model));
        content.addView(MayaLook.secondary(this, s, getString(free ? R.string.maya_accounts_sub_free
                : R.string.maya_accounts_sub), 17f));

        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_accounts_using)));
        LinearLayout now = free ? MayaLook.listRow(this, s, "spark", getString(R.string.maya_accounts_free),
                getString(R.string.maya_accounts_free_sub), false, null)
                : MayaLook.listRow(this, s, "spark", using != null ? using.name : Account.nameOf(agent),
                model.isEmpty() ? null : using != null ? Models.readable(Providers.model(model)) : Models.label(agent, model),
                false, null);
        now.addView(MayaLook.text(this, s, getString(R.string.maya_settings_on), 16f, 700, s.p.green));
        content.addView(MayaLook.listCard(this, s, now));

        // the accounts with a sign-in, signed-in ones first
        content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_accounts_sign_in_title)));
        List<View> in = new ArrayList<>(), out = new ArrayList<>();
        Providers.P or = null, kilo = Providers.find(KiloAuth.ID);
        for (Providers.P p : Providers.all()) if (Connections.isOpenRouter(p)) or = p;
        boolean openCode = Prefs.opencodeAccount(this) || Prefs.opencodeGo(this);
        account(s, or != null ? in : out, "globe", R.string.maya_accounts_openrouter, R.string.maya_accounts_openrouter_sub,
                or, or != null, v -> signIn(MayaAccountLogic.OPENROUTER));
        account(s, openCode ? in : out, "bolt", R.string.maya_accounts_opencode_go, R.string.maya_accounts_opencode_sub,
                null, openCode, v -> signIn(MayaAccountLogic.OPENCODE));
        account(s, kilo != null ? in : out, "link", R.string.maya_accounts_kilo, R.string.maya_accounts_kilo_sub,
                kilo, kilo != null, v -> signIn(MayaAccountLogic.KILO));
        in.addAll(out);
        content.addView(card(s, in));

        // services added with a key or an address
        List<View> others = new ArrayList<>();
        for (Providers.P p : Providers.all()) {
            if (p == or || p == kilo) continue;
            others.add(MayaLook.listRow(this, s, p.local() ? "pc" : "key", p.name, ConnectionActivity.status(this, p)[0], true,
                    v -> startActivity(new Intent(this, MayaAccountActivity.class).putExtra(MayaAccountActivity.EXTRA_ID, p.id))));
        }
        if (!others.isEmpty()) {
            content.addView(MayaLook.sectionTitle(this, s, getString(R.string.maya_accounts_others)));
            content.addView(card(s, others));
        }

        content.addView(MayaLook.listCard(this, s, MayaLook.listRow(this, s, "grid", getString(R.string.maya_accounts_more),
                getString(R.string.maya_accounts_more_sub), true, v -> more(AddConnectionActivity.PLANS))));
        content.addView(MayaLook.listCard(this, s,
                MayaLook.listRow(this, s, "key", getString(R.string.maya_accounts_paste),
                        getString(R.string.maya_accounts_paste_sub), true, v -> more(AddConnectionActivity.KEYS)),
                MayaLook.divider(this, s),
                MayaLook.listRow(this, s, "shield", getString(R.string.maya_accounts_who),
                        getString(R.string.maya_accounts_who_sub), true, v -> MayaYouUi.open(this, MayaPrivacyActivity.class))));

        View root = MayaLook.screen(this, s, content, null);
        setContentView(MayaProtectedDialog.protect(root)); // accounts: the person's own
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private LinearLayout card(MayaLook.Style s, List<View> rows) {
        LinearLayout card = MayaLook.listCard(this, s);
        for (View r : rows) {
            if (card.getChildCount() > 0) card.addView(MayaLook.divider(this, s));
            card.addView(r);
        }
        return card;
    }

    /** One account: a Sign in button, or once there is one, its state and the way to its screen. */
    private void account(MayaLook.Style s, List<View> to, String icon, int name, int why, Providers.P p, boolean there,
                         View.OnClickListener signIn) {
        String label = getString(name);
        if (there) {
            Intent i = new Intent(this, MayaAccountActivity.class);
            if (p != null) i.putExtra(MayaAccountActivity.EXTRA_ID, p.id);
            else i.putExtra(MayaAccountActivity.EXTRA_OPENCODE, true);
            to.add(MayaLook.listRow(this, s, icon, label, p == null ? getString(R.string.maya_account_signed_in)
                    : MayaAccountActivity.stateText(this, p), true, v -> startActivity(i)));
            return;
        }
        LinearLayout row = MayaLook.listRow(this, s, icon, label, getString(why), false, null);
        Button b = MayaLook.secondaryButton(this, s, getString(R.string.maya_accounts_sign_in), signIn);
        b.setContentDescription(getString(R.string.maya_accounts_sign_in_to, label));
        if (MayaLook.effectiveScale(this, s) > 1.4f) { // large text: the button goes under the words
            LinearLayout tall = MayaLook.column(this, 6);
            tall.addView(row);
            tall.addView(b);
            to.add(tall);
        } else {
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            to.add(row);
        }
    }

    private void signIn(String provider) {
        if (!MayaAccountLogic.OPENCODE.equals(provider)) {
            begin(provider);
            return;
        }
        // the one sign-in Maya can't keep in its own safe storage: said before it starts, not after
        android.app.AlertDialog d = MayaDialog.builder(this, MayaLook.style(this))
                .setTitle(getString(R.string.maya_accounts_sign_in_to, getString(R.string.maya_accounts_opencode)))
                .setMessage(R.string.maya_accounts_opencode_before)
                .setNegativeButton(R.string.maya_signing_not_now, null)
                .setPositiveButton(R.string.maya_accounts_sign_in, (x, w) -> begin(provider)).create();
        MayaProtectedDialog.show(d, null, true, null);
    }

    private void begin(String provider) {
        if (MayaSigningActivity.begin(this, provider, false)) return;
        // OpenCode isn't installed, is too old, or is busy: its own screen says which, and does it
        if (MayaAccountLogic.OPENCODE.equals(provider)) {
            startActivity(new Intent(this, SignInActivity.class).putExtra("agent", "opencode"));
        } else {
            android.widget.Toast.makeText(this, R.string.maya_signing_wait, android.widget.Toast.LENGTH_LONG).show();
        }
    }
}
