package app.maya;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * E6: {@code ConnectionDetail} from the approved designs: one account's state, what it was charged where the service
 * says, using it for new tasks, and signing out. Buddy's full screen (models, addresses, checks) is behind "Model and
 * more settings". Opened under the old screen's name too (an alias in the manifest).
 *
 * <p>Right after a sign-in it asks once whether new tasks may use the account, naming the model and its price: nothing
 * uses it before that yes.
 */
public class MayaAccountActivity extends Activity implements Account.Listener, Connections.Listener {
    /** The service (Providers), under the name the old screen takes. */
    static final String EXTRA_ID = "id";
    /** OpenCode's own account instead of a service. */
    static final String EXTRA_OPENCODE = "opencode_account";
    static final String EXTRA_ASK = "ask_default";

    private String id;
    private boolean openCode, ask, loading;
    private int scrollY;
    private AlertDialog dialog;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        id = getIntent().getStringExtra(EXTRA_ID);
        openCode = getIntent().getBooleanExtra(EXTRA_OPENCODE, false);
        ask = state == null ? getIntent().getBooleanExtra(EXTRA_ASK, false) : state.getBoolean(EXTRA_ASK);
        if (state != null) scrollY = state.getInt("scroll_y", 0);
        MayaLook.secureScreen(this, false, false);
        Providers.P p = Providers.find(id);
        if (!openCode && p != null && (p.local() || OnPhone.ID.equals(p.id))) { // no account: Buddy's screen says it all
            settings();
            finish();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean(EXTRA_ASK, ask);
        out.putInt("scroll_y", MayaYouUi.scrollY(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (isFinishing()) return;
        Providers.P p = Providers.find(id);
        if (!openCode && p == null) { // signed out meanwhile
            finish();
            return;
        }
        Account.addListener(this);
        Connections.addListener(this);
        if (openCode) Account.OPENCODE.refreshIfStale(this);
        else Connections.refreshBalance(this, p, false);
        render();
        if (!openCode) loading = OpenRouterAuth.loadModels(this, p);
        askNow(p);
    }

    /** The question after a sign-in; it waits for the model list, which may have missed the sign-in itself. */
    private void askNow(Providers.P p) {
        if (!ask || dialog != null || loading) return;
        if (openCode) askOpenCode();
        else askService(p);
    }

    @Override
    protected void onPause() {
        Account.removeListener(this);
        Connections.removeListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) {
            dialog.setOnDismissListener(null); // (rebuilt, not answered: it asks again)
            dialog.dismiss();
        }
        super.onDestroy();
    }

    @Override
    public void onAccountChanged() {
        if (!isFinishing() && !isDestroyed()) render();
    }

    @Override
    public void onConnectionsChanged() {
        if (isFinishing() || isDestroyed()) return;
        render();
        Providers.P p = Providers.find(id);
        if (!loading || p == null || OpenRouterAuth.loading(p.id)) return;
        loading = false;
        askNow(p);
    }

    // ------------------------------------------------------------------ what it says

    static MayaAccountLogic.Status state(Context c, Providers.P p) {
        Boolean accepted = Connections.accepted(p.id);
        JSONObject check = Connections.lastCheck(c, p.id), answers = check == null ? null : check.optJSONObject("answers");
        // (what the service said about the key just now goes before an older check)
        return MayaAccountLogic.status(p.off, false, Connections.checking(p.id),
                accepted != null ? !accepted : Connections.failed(c, p.id),
                accepted != null ? accepted : answers != null && answers.optBoolean("ok"));
    }

    /** The state in a few words, for this screen and the accounts list. */
    static String stateText(Context c, Providers.P p) {
        switch (state(c, p)) {
            case OFF: return c.getString(R.string.maya_account_off);
            case SIGN_IN_AGAIN: return c.getString(R.string.maya_account_ended);
            case CHECKING: return c.getString(R.string.maya_account_checking);
            case PROBLEM: return c.getString(R.string.maya_account_problem);
            case WORKING: return c.getString(R.string.maya_account_working);
            default: return c.getString(browser(c, p) ? R.string.maya_account_signed_in : R.string.maya_account_key_saved);
        }
    }

    /** Signed in through the browser, rather than with a pasted key. */
    private static boolean browser(Context c, Providers.P p) {
        return Connections.isOpenRouter(p) && Connections.signedIn(c, p.id);
    }

    private void render() {
        Providers.P p = Providers.find(id);
        if (!openCode && p == null) {
            finish();
            return;
        }
        Integer live = MayaYouUi.liveScroll(this);
        if (live != null) scrollY = live;
        MayaLook.Style s = MayaLook.style(this);
        MayaLook.apply(this);
        LinearLayout content = MayaLook.column(this, 14);
        int side = MayaLook.dp(this, 20);
        content.setPadding(side, MayaLook.dp(this, 28), side, MayaLook.dp(this, 16));
        View actions = openCode ? openCode(s, content) : service(s, content, p);
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(MayaProtectedDialog.protect(root)); // accounts and money: the person's own
        MayaYouUi.restoreScroll(root, scrollY);
    }

    private void top(MayaLook.Style s, LinearLayout content, String kicker, String name) {
        LinearLayout top = MayaLook.column(this, 0);
        TextView k = MayaLook.text(this, s, kicker, 16f, 600, s.p.sub);
        top.addView(MayaLook.topBar(this, s, name, getString(R.string.maya_back), v -> finish()));
        top.addView(k);
        content.addView(top);
    }

    private View service(MayaLook.Style s, LinearLayout content, Providers.P p) {
        boolean browser = browser(this, p), or = Connections.isOpenRouter(p);
        MayaAccountLogic.Status state = state(this, p);
        boolean bad = state == MayaAccountLogic.Status.PROBLEM || state == MayaAccountLogic.Status.SIGN_IN_AGAIN;
        top(s, content, getString(browser ? state == MayaAccountLogic.Status.SIGN_IN_AGAIN ? R.string.maya_account_ended
                : R.string.maya_account_signed_in : R.string.maya_account_key_saved), p.name);
        LinearLayout card = MayaLook.listCard(this, s, MayaLook.listRow(this, s, bad ? "warn" : "check",
                bad ? s.p.redBg : s.p.greenBg, bad ? s.p.red : s.p.green,
                getString(R.string.maya_account_status), stateText(this, p), false, null));
        Double month = Connections.monthly(p.id);
        card.addView(MayaLook.divider(this, s));
        card.addView(MayaLook.listRow(this, s, "clock", getString(R.string.maya_account_usage),
                or && month != null ? getString(R.string.maya_account_usage_sum, MayaAccountLogic.dollars(month))
                        : browser ? getString(R.string.maya_accounts_openrouter_sub_long)
                        : getString(R.string.maya_account_usage_there, p.name), false, null));
        if (!p.off && state != MayaAccountLogic.Status.SIGN_IN_AGAIN && p.fits("opencode")) {
            card.addView(MayaLook.divider(this, s));
            boolean uses = "opencode".equals(Prefs.backend(this)) && Connections.uses(this, "opencode", p);
            card.addView(uses ? MayaLook.listRow(this, s, "spark", getString(R.string.maya_account_used),
                    Models.readable(Providers.model(Models.agentDefault("opencode"))), false, null)
                    : MayaLook.listRow(this, s, "spark", getString(R.string.maya_account_use),
                    getString(R.string.maya_account_use_sub), true, v -> askService(p)));
        }
        content.addView(card);
        content.addView(MayaLook.listCard(this, s, MayaLook.listRow(this, s, "gear", getString(R.string.maya_account_more),
                getString(R.string.maya_account_more_sub), true, v -> settings())));
        return MayaLook.actions(this, s,
                browser ? MayaLook.secondaryButton(this, s, getString(R.string.maya_account_again), "refresh",
                        v -> signInAgain(MayaAccountLogic.OPENROUTER)) : null,
                MayaLook.dangerButton(this, s, getString(browser ? R.string.maya_account_sign_out
                        : R.string.maya_account_remove, p.name), v -> confirmRemove(p, browser)));
    }

    private View openCode(MayaLook.Style s, LinearLayout content) {
        Account oc = Account.OPENCODE;
        boolean account = Prefs.opencodeAccount(this), go = Prefs.opencodeGo(this);
        String name = getString(R.string.maya_accounts_opencode);
        boolean there = account || go, looking = oc.step == Account.Step.CHECKING;
        String said = getString(looking ? R.string.maya_account_checking : account ? R.string.maya_account_signed_in
                : go ? R.string.maya_account_key_saved : R.string.maya_account_not_signed_in);
        top(s, content, said, name);
        LinearLayout card = MayaLook.listCard(this, s, MayaLook.listRow(this, s, there ? "check" : "info",
                there ? s.p.greenBg : s.p.blueBg, there ? s.p.green : s.p.blue,
                getString(R.string.maya_account_status), said, false, null));
        card.addView(MayaLook.divider(this, s));
        card.addView(MayaLook.listRow(this, s, "clock", getString(R.string.maya_account_usage),
                getString(R.string.maya_account_usage_there, name), false, null));
        if (there) {
            String model = Models.agentDefault("opencode");
            boolean uses = "opencode".equals(Prefs.backend(this)) && MayaAccountLogic.accountModel(model, Models.freeZen(model));
            card.addView(MayaLook.divider(this, s));
            card.addView(MayaLook.listRow(this, s, "spark", getString(uses ? R.string.maya_account_used
                    : R.string.maya_account_use), uses ? Models.label("opencode", model)
                    : getString(R.string.maya_account_use_sub), true, v -> askOpenCode()));
        }
        content.addView(card);
        LinearLayout more = MayaLook.listCard(this, s);
        if (oc.signsInOpencode()) {
            more.addView(MayaLook.listRow(this, s, "key", getString(R.string.maya_account_go_key),
                    getString(R.string.maya_account_go_key_sub), true, v -> OpenCodeGo.sheet(this, () -> oc.refresh(this))));
            more.addView(MayaLook.divider(this, s));
        }
        more.addView(MayaLook.listRow(this, s, "gear", getString(R.string.maya_account_more),
                getString(R.string.maya_account_more_opencode_sub), true,
                v -> startActivity(new Intent(this, SignInActivity.class).putExtra("agent", "opencode"))));
        content.addView(more);
        // plain words about the one sign-in Maya can't keep in its own safe storage
        content.addView(MayaLook.card(this, s, MayaLook.secondary(this, s, getString(R.string.maya_account_opencode_where), 17f)));
        return MayaLook.actions(this, s,
                MayaLook.secondaryButton(this, s, getString(account ? R.string.maya_account_again
                        : R.string.maya_accounts_sign_in), "refresh", v -> signInAgain(MayaAccountLogic.OPENCODE)),
                account ? MayaLook.dangerButton(this, s, getString(R.string.maya_account_sign_out, name), v -> confirmOpenCodeOut()) : null);
    }

    // ------------------------------------------------------------------ what it does

    private void settings() {
        startActivity(new Intent(this, MayaConnectionSettingsActivity.class).putExtra("id", id));
    }

    private void signInAgain(String provider) {
        if (MayaSigningActivity.begin(this, provider, false, MayaAccountLogic.OPENROUTER.equals(provider) ? id : null)) return;
        if (MayaAccountLogic.OPENCODE.equals(provider)) {
            startActivity(new Intent(this, SignInActivity.class).putExtra("agent", "opencode"));
        } else {
            Toast.makeText(this, R.string.maya_signing_wait, Toast.LENGTH_LONG).show();
        }
    }

    private void show(AlertDialog.Builder b) {
        if (dialog != null) dialog.dismiss();
        AlertDialog d = b.create();
        dialog = d;
        d.setOnDismissListener(x -> {
            if (dialog == d) dialog = null;
        });
        MayaProtectedDialog.show(d, null, true, null);
    }

    private AlertDialog.Builder box(String title, String message) {
        return MayaDialog.builder(this, MayaLook.style(this)).setTitle(title).setMessage(message);
    }

    /** May new tasks use it? Named with its model and price; without both, the person picks a model first. */
    private void askService(Providers.P p) {
        JSONObject m = p.fits("opencode") ? MayaAccountLogic.offer(p.models, p.model) : null;
        if (m == null) {
            show(box(getString(R.string.maya_account_pick_title), getString(R.string.maya_account_pick_text, p.name))
                    .setNegativeButton(R.string.maya_account_ask_no, (d, w) -> ask = false)
                    .setPositiveButton(R.string.maya_account_pick, (d, w) -> {
                        ask = false;
                        settings();
                    }).setOnCancelListener(d -> ask = false));
            return;
        }
        String model = m.optString("id"), name = m.optString("name").isEmpty() ? Models.readable(model) : m.optString("name");
        String price = MayaAccountLogic.free(m) ? getString(R.string.maya_account_ask_free, name)
                : getString(R.string.maya_account_ask_price, name, MayaAccountLogic.dollars(m.optDouble("price_in")),
                MayaAccountLogic.dollars(m.optDouble("price_out")), p.name);
        show(box(getString(R.string.maya_account_ask_title, p.name), price)
                .setNegativeButton(R.string.maya_account_ask_no, (d, w) -> ask = false)
                .setPositiveButton(getString(R.string.maya_account_ask_yes, p.name), (d, w) -> {
                    ask = false;
                    use(p, model);
                }).setOnCancelListener(d -> ask = false));
    }

    private void use(Providers.P p, String model) {
        try {
            p.model = model;
            p.picked = true; // a hand pick: today's model repair never replaces it
            Providers.save(this, p, null);
        } catch (Exception e) {
            Toast.makeText(this, R.string.maya_account_not_saved, Toast.LENGTH_LONG).show();
            return;
        }
        use(Providers.ref(p, model));
    }

    private void use(String ref) {
        Prefs.setAgentDefault(this, "opencode", ref);
        Prefs.setBackend(this, "opencode");
        ChatHub.get(this).changed();
        Toast.makeText(this, R.string.maya_account_used_toast, Toast.LENGTH_LONG).show();
        render();
    }

    /** OpenCode's paid models, by name: the person picks one, then says yes to paying with the account. */
    private void askOpenCode() {
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        for (String[] m : Models.listed("opencode")) {
            if (!MayaAccountLogic.accountModel(m[0], Models.freeZen(m[0]))) continue;
            ids.add(m[0]);
            names.add(m.length > 1 && m[1] != null && !m[1].isEmpty() ? m[1] : m[0]);
        }
        if (ids.isEmpty()) {
            Models.refreshNow(this, (Runnable) null);
            show(box(getString(R.string.maya_account_opencode_list_title), getString(R.string.maya_account_opencode_list_text))
                    .setPositiveButton(android.R.string.ok, (d, w) -> ask = false).setOnCancelListener(d -> ask = false));
            return;
        }
        show(MayaDialog.builder(this, MayaLook.style(this)).setTitle(R.string.maya_account_opencode_pick)
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    String model = ids.get(w), name = names.get(w);
                    ask = false;
                    getWindow().getDecorView().post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        show(box(getString(R.string.maya_account_ask_title, getString(R.string.maya_accounts_opencode)),
                                getString(R.string.maya_account_opencode_pays, name))
                                .setNegativeButton(R.string.maya_account_ask_no, null)
                                .setPositiveButton(getString(R.string.maya_account_ask_yes, getString(R.string.maya_accounts_opencode)),
                                        (d2, w2) -> use(model)));
                    });
                })
                .setNegativeButton(R.string.maya_account_ask_no, (d, w) -> ask = false).setOnCancelListener(d -> ask = false));
    }

    private void confirmRemove(Providers.P p, boolean browser) {
        String label = getString(browser ? R.string.maya_account_sign_out : R.string.maya_account_remove, p.name);
        show(box(label + "?", getString(browser ? R.string.maya_account_out_openrouter : R.string.maya_account_out_key))
                .setNegativeButton(R.string.maya_task_add_cancel, null)
                .setPositiveButton(label, (d, w) -> {
                    Connections.remove(this, p.id);
                    finish();
                }));
    }

    private void confirmOpenCodeOut() {
        show(box(getString(R.string.signin_opencode_sign_out_title), getString(R.string.maya_account_out_opencode))
                .setNegativeButton(R.string.maya_task_add_cancel, null)
                .setPositiveButton(R.string.signin_opencode_sign_out, (d, w) -> {
                    if (Account.OPENCODE.busy()) { // (it would not sign out now: nothing changes)
                        Toast.makeText(this, R.string.maya_signing_wait, Toast.LENGTH_LONG).show();
                        return;
                    }
                    String model = Prefs.agentDefault(this, "opencode");
                    // new tasks go back to free AI, rather than fail on a model the account no longer pays for
                    if (!Prefs.opencodeGo(this) && MayaAccountLogic.accountModel(model, Models.freeZen(model))) {
                        Prefs.setAgentDefault(this, "opencode", "");
                        ChatHub.get(this).changed();
                    }
                    Account.OPENCODE.logoutOpencode(this);
                    finish();
                }));
    }
}
