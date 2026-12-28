package app.maya;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * E6: {@code W2Signing} and {@code W2Failed} from the approved designs: one screen for a browser sign-in, waiting and
 * not finished. The sign-in itself is AccountSignIn's. The browser's page may open this screen (its "Back to Maya"
 * link), so it never starts a sign-in from what it is opened with: it only shows the one the person started in Maya.
 */
public class MayaSigningActivity extends Activity implements AccountSignIn.Listener {
    private static final String KEY_PROVIDER = "provider", KEY_FREE = "free", KEY_TARGET = "target";

    /** Which sign-in this screen is for, kept over a rebuild so "Try again" knows it. */
    private String provider = "", target;
    private boolean free, resumed;

    /** Starts the sign-in and shows this screen. False when it can't start here, and nothing opened. */
    static boolean begin(Activity from, String provider, boolean free) {
        return begin(from, provider, free, null);
    }

    /** target: the connection to sign in again, which no other is changed for; null when there is none in mind. */
    static boolean begin(Activity from, String provider, boolean free, String target) {
        if (!AccountSignIn.start(from, provider, free, target)) return false;
        from.startActivity(new Intent(from, MayaSigningActivity.class));
        return true;
    }

    static String name(android.content.Context c, String provider) {
        return c.getString(MayaAccountLogic.OPENCODE.equals(provider) ? R.string.maya_accounts_opencode
                : R.string.maya_accounts_openrouter);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            String was = state.getString(KEY_PROVIDER, "");
            provider = MayaAccountLogic.known(was) ? was : "";
            free = state.getBoolean(KEY_FREE);
            target = state.getString(KEY_TARGET);
        }
        MayaLook.secureScreen(this, false, false);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString(KEY_PROVIDER, provider);
        out.putBoolean(KEY_FREE, free);
        out.putString(KEY_TARGET, target);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); // (nothing in it is used)
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        AccountSignIn.addListener(this);
        render();
    }

    @Override
    protected void onPause() {
        resumed = false;
        AccountSignIn.removeListener(this);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) { // left with Back: the same as Not now
            AccountSignIn.Attempt a = AccountSignIn.current();
            if (a != null && a.active() && a.provider.equals(provider)) AccountSignIn.cancel();
        }
        super.onDestroy();
    }

    @Override
    public void onSignInChanged() {
        if (resumed && !isFinishing()) render();
    }

    private void render() {
        AccountSignIn.Attempt a = AccountSignIn.current();
        if (a == null && provider.isEmpty()) { // an old page's link: there is nothing to show
            finish();
            return;
        }
        if (a != null) {
            provider = a.provider;
            free = a.free;
            target = a.target;
            if (a.step == MayaAccountLogic.Step.DONE) {
                done(a);
                return;
            }
        }
        if (a != null && a.active()) signing(a);
        else failed(a != null && a.problem);
    }

    /** Signed in: on to the account's screen, which asks whether new tasks may use it. */
    private void done(AccountSignIn.Attempt a) {
        AccountSignIn.clear();
        Intent i = new Intent(this, MayaAccountActivity.class).putExtra(MayaAccountActivity.EXTRA_ASK, true);
        if (a.serviceId != null) i.putExtra(MayaAccountActivity.EXTRA_ID, a.serviceId);
        else i.putExtra(MayaAccountActivity.EXTRA_OPENCODE, true);
        if (a.free && OpenRouterAuth.noFree) Toast.makeText(this, R.string.conn_or_no_free, Toast.LENGTH_LONG).show();
        startActivity(i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP));
        provider = "";
        finish();
    }

    private void signing(AccountSignIn.Attempt a) {
        MayaLook.Style s = MayaLook.style(this);
        LinearLayout body = body();
        boolean finishing = a.step == MayaAccountLogic.Step.FINISHING, waiting = a.step == MayaAccountLogic.Step.WAITING;
        String name = name(this, provider);
        body.addView(MayaLook.text(this, s, finishing ? getString(R.string.maya_signing_finishing)
                : waiting ? getString(R.string.maya_signing_text) : getString(R.string.maya_signing_preparing, name),
                19f, 500, s.p.ink));
        String code = a.userCode;
        if (waiting && code != null) { // OpenCode's page shows the same code: seen here, the person knows it is theirs
            body.addView(MayaLook.secondary(this, s, getString(R.string.maya_signing_code), 17f));
            body.addView(MayaLook.codeCard(this, s, code));
        } else if (waiting) {
            body.addView(MayaLook.secondary(this, s, getString(R.string.maya_signing_nothing_to_copy), 17f));
        }
        View actions = MayaLook.actions(this, s,
                waiting ? MayaLook.mainButton(this, s, getString(R.string.maya_signing_open_again), v -> open(a)) : null,
                finishing ? null : MayaLook.secondaryButton(this, s, getString(R.string.maya_signing_not_now),
                        v -> AccountSignIn.cancel()));
        show(s, R.string.maya_signing_heading, MayaLook.POSE_WORK, body, actions);
        if (waiting && !a.opened) open(a);
    }

    private void open(AccountSignIn.Attempt a) {
        String url = a.url;
        if (url == null) return;
        a.opened = true;
        Ui.openLink(this, url);
    }

    private void failed(boolean problem) {
        MayaLook.Style s = MayaLook.style(this);
        LinearLayout body = body();
        body.addView(MayaLook.text(this, s, problem ? getString(R.string.maya_signing_failed_problem, name(this, provider))
                : getString(R.string.maya_signing_failed_text), 19f, 500, s.p.ink));
        View actions = MayaLook.actions(this, s,
                MayaLook.mainButton(this, s, getString(R.string.maya_failed_try_again), "refresh", v -> {
                    if (AccountSignIn.start(this, provider, free, target)) render();
                    else Toast.makeText(this, R.string.maya_signing_wait, Toast.LENGTH_LONG).show();
                }),
                MayaLook.secondaryButton(this, s, getString(R.string.maya_signing_not_now), v -> {
                    AccountSignIn.clear();
                    finish();
                }));
        show(s, R.string.maya_signing_failed_heading, MayaLook.POSE_OOPS, body, actions);
    }

    private LinearLayout body() {
        LinearLayout body = MayaLook.column(this, 14);
        int side = MayaLook.dp(this, 20);
        body.setPadding(side, MayaLook.dp(this, 4), side, MayaLook.dp(this, 12));
        return body;
    }

    /** The colour field with the service's name, what is happening, and Birdie; then the words and the buttons. */
    private void show(MayaLook.Style s, int heading, String pose, LinearLayout body, View actions) {
        MayaLook.apply(this);
        int side = MayaLook.dp(this, 20);
        LinearLayout content = MayaLook.column(this, 16);
        LinearLayout field = MayaLook.field(this, s);
        field.setPadding(side, MayaLook.dp(this, 28), side, MayaLook.dp(this, 20));
        TextView kicker = MayaLook.text(this, s, name(this, provider), 17f, 600, s.p.onField);
        TextView title = MayaLook.heading(this, s, getString(heading), 30f);
        title.setTextColor(s.p.onField);
        if (MayaLook.effectiveScale(this, s) > 1.4f) {
            field.addView(kicker);
            field.addView(title);
        } else {
            LinearLayout hero = MayaLook.row(this, 10);
            hero.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout words = MayaLook.column(this, 4);
            words.addView(kicker);
            words.addView(title);
            hero.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            hero.addView(MayaLook.birdie(this, 104, pose));
            field.addView(hero);
        }
        content.addView(field);
        content.addView(body);
        View root = MayaLook.screen(this, s, content, actions);
        setContentView(MayaProtectedDialog.protect(root)); // a sign-in: the person's own to do
    }
}
