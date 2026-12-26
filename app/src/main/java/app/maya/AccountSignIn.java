package app.maya;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * E6: the one account sign-in under way (OpenRouter, OpenCode or Kilo Code), from the browser's page to the saved
 * account. MayaSigningActivity shows it. It lives in memory only: when Maya is closed the sign-in is over and nothing
 * is kept. What the browser brings back is never logged, shown or written down here.
 */
final class AccountSignIn {
    interface Listener {
        void onSignInChanged();
    }

    /** The code to trade and what it is good for last minutes: a page left open longer is over. */
    static final long LIMIT_MS = 15 * 60_000L;

    static final class Attempt {
        final String provider;
        final boolean free;
        volatile MayaAccountLogic.Step step = MayaAccountLogic.Step.PREPARING;
        /** The service's page, once there is one, and the code it shows (OpenCode), to compare. */
        volatile String url, userCode;
        /** The saved service (Providers), once done; null for OpenCode, which keeps its own account. */
        volatile String serviceId;
        /** It failed on the way, rather than being cancelled or left. */
        volatile boolean problem;
        /** The page was opened by Maya once already: after that only the button opens it. */
        volatile boolean opened;

        private SignInCallback callback;
        private String state, verifier, client, redirect;
        /** Being saved: past cancelling. */
        private boolean committed;
        /** OpenCode's: it was seen waiting for the page, and it said the page was approved. */
        private boolean began, approved;

        private Attempt(String provider, boolean free) {
            this.provider = provider;
            this.free = free;
        }

        boolean active() {
            return step == MayaAccountLogic.Step.PREPARING || step == MayaAccountLogic.Step.WAITING
                    || step == MayaAccountLogic.Step.FINISHING;
        }

        /** Never what it holds, wherever this might be printed. */
        @Override
        public String toString() {
            return "Attempt";
        }
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final List<Listener> listeners = new ArrayList<>();
    private static final Account.Listener OPENCODE = AccountSignIn::openCodeChanged;
    private static volatile Attempt now;
    private static Context app;

    private AccountSignIn() {
    }

    static void addListener(Listener l) {
        listeners.add(l);
    }

    static void removeListener(Listener l) {
        listeners.remove(l);
    }

    /** The sign-in under way, or the last one's end until its screen is done with it. */
    static Attempt current() {
        return now;
    }

    static boolean finishing(String provider) {
        Attempt a = now;
        return a != null && a.provider.equals(provider) && a.step == MayaAccountLogic.Step.FINISHING;
    }

    /** Starts a sign-in (a new one replaces the one waiting). False when it can't start here. Main thread. */
    static boolean start(Context context, String provider, boolean free) {
        if (context == null || !MayaAccountLogic.known(provider)) return false;
        app = context.getApplicationContext();
        if (!cancel() && now != null && now.active()) return false; // the one before is being saved right now
        boolean openCode = MayaAccountLogic.OPENCODE.equals(provider);
        if (openCode && !Account.OPENCODE.signsInOpencode()) return false;
        Attempt a = new Attempt(provider, free);
        synchronized (AccountSignIn.class) {
            now = a;
        }
        if (openCode) {
            Account.removeListener(OPENCODE);
            Account.addListener(OPENCODE);
            startOpenCode(a, 20);
        } else {
            boolean kilo = MayaAccountLogic.KILO.equals(provider);
            try {
                a.callback = new SignInCallback(kilo ? KiloAuth.PATH : OpenRouterAuth.PATH, q -> cameBack(a, q));
            } catch (java.io.IOException e) {
                end(a, MayaAccountLogic.Step.FAILED, true);
                return true; // (its screen says so, with Try again)
            }
            a.state = OpenRouterAuth.random(16);
            a.verifier = OpenRouterAuth.random(32);
            if (kilo) new Thread(() -> prepareKilo(a), "kilo-sign-in").start();
            else waiting(a, OpenRouterAuth.authorizeUrl(a.callback.port(), a.state, a.verifier));
        }
        main.postDelayed(() -> {
            if (a.step == MayaAccountLogic.Step.PREPARING || a.step == MayaAccountLogic.Step.WAITING) {
                if (openCode && now == a) Account.OPENCODE.cancelLogin();
                end(a, MayaAccountLogic.Step.FAILED, false);
            }
        }, LIMIT_MS);
        SignInKeeper.start(app);
        return true;
    }

    /** "Not now": nothing is saved. False when there was nothing to stop, or it is being saved already. */
    static boolean cancel() {
        Attempt a = now;
        synchronized (AccountSignIn.class) {
            if (a == null || !a.active() || a.committed || a.approved) return false;
            end(a, MayaAccountLogic.Step.FAILED, false); // (from here a code that comes back is turned away)
        }
        if (MayaAccountLogic.OPENCODE.equals(a.provider)) Account.OPENCODE.cancelLogin();
        return true;
    }

    /** Its screen has shown how it ended. */
    static void clear() {
        synchronized (AccountSignIn.class) {
            if (now != null && !now.active()) now = null;
        }
    }

    // ------------------------------------------------------------------ OpenRouter and Kilo Code

    private static void prepareKilo(Attempt a) {
        try {
            a.redirect = "http://127.0.0.1:" + a.callback.port() + KiloAuth.PATH;
            a.client = KiloAuth.register(a.redirect);
            waiting(a, KiloAuth.authorizeUrl(a.client, a.redirect, a.state, OpenRouterAuth.challenge(a.verifier)));
        } catch (Exception e) {
            end(a, MayaAccountLogic.Step.FAILED, true);
        }
    }

    private static void waiting(Attempt a, String url) {
        synchronized (AccountSignIn.class) {
            if (now != a || !a.active()) return;
            a.url = url;
            a.step = MayaAccountLogic.Step.WAITING;
        }
        tell();
    }

    /** The browser is back (on the listener's thread): the page it gets says nothing of what it brought. */
    private static String cameBack(Attempt a, String query) {
        Map<String, String> q = MayaAccountLogic.query(query);
        boolean kilo = MayaAccountLogic.KILO.equals(a.provider);
        MayaAccountLogic.Callback c;
        synchronized (AccountSignIn.class) {
            c = now == a && a.step == MayaAccountLogic.Step.WAITING
                    ? MayaAccountLogic.callback(q, a.state, kilo ? KiloAuth.ISSUER : null) : MayaAccountLogic.Callback.IGNORE;
            if (c == MayaAccountLogic.Callback.IGNORE) return page(R.string.maya_signing_page_old);
            // one answer only: a second one, whatever it says, finds the sign-in no longer waiting
            if (c == MayaAccountLogic.Callback.CODE) a.step = MayaAccountLogic.Step.FINISHING;
        }
        if (c == MayaAccountLogic.Callback.DENIED) {
            end(a, MayaAccountLogic.Step.FAILED, false);
        } else {
            tell();
            String code = q.get("code");
            new Thread(() -> finish(a, code), "sign-in-finish").start();
        }
        return page(R.string.maya_signing_page_back);
    }

    private static String page(int text) {
        return "<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,"
                + "initial-scale=1\"><title>Maya</title></head><body style=\"font-family:sans-serif;margin:32px;font-size:20px\"><p>"
                + android.text.TextUtils.htmlEncode(app.getString(text)) + "</p><p><a style=\"font-size:22px\" "
                + "href=\"intent://signed-in#Intent;scheme=app.maya;package=" + app.getPackageName() + ";end\">"
                + android.text.TextUtils.htmlEncode(app.getString(R.string.maya_signing_page_link)) + "</a></p></body></html>";
    }

    private static void finish(Attempt a, String code) {
        try {
            Providers.P p;
            if (MayaAccountLogic.KILO.equals(a.provider)) {
                MayaAccountLogic.Grant g = KiloAuth.exchange(a.client, a.redirect, code, a.verifier);
                boolean saved = false;
                try {
                    p = KiloAuth.save(app, g, () -> commit(a));
                    saved = true;
                } finally {
                    if (!saved) KiloAuth.revokeLater(g); // cancelled or not saved: Kilo is told it isn't wanted
                }
            } else {
                p = OpenRouterAuth.save(app, OpenRouterAuth.trade(code, a.verifier), a.free, () -> commit(a));
            }
            final Providers.P service = p;
            a.serviceId = service.id;
            main.post(() -> Connections.signedInNow(app, service));
            end(a, MayaAccountLogic.Step.DONE, false);
        } catch (Exception e) { // (not logged: a service's own words may repeat what was sent)
            end(a, MayaAccountLogic.Step.FAILED, true);
        }
    }

    /** Asked just before anything is written: true once, unless the person said Not now meanwhile. */
    private static synchronized boolean commit(Attempt a) {
        if (now != a || a.step != MayaAccountLogic.Step.FINISHING) return false;
        a.committed = true;
        return true;
    }

    // ------------------------------------------------------------------ OpenCode, which signs in by itself

    /** OpenCode's own sign-in. A cancelled one before it may still be closing: tried again for a few seconds. */
    private static void startOpenCode(Attempt a, int tries) {
        if (now != a || !a.active()) return;
        Account oc = Account.OPENCODE;
        if (!oc.busy()) oc.startLogin(app, false);
        if (oc.step == Account.Step.WAITING_BROWSER) {
            a.began = true;
            openCodeChanged();
        } else if (tries > 0) {
            main.postDelayed(() -> startOpenCode(a, tries - 1), 500);
        } else {
            end(a, MayaAccountLogic.Step.FAILED, true);
        }
    }

    private static void openCodeChanged() {
        Attempt a = now;
        if (a == null || !MayaAccountLogic.OPENCODE.equals(a.provider) || !a.active()) return;
        Account oc = Account.OPENCODE;
        MayaAccountLogic.Step step = MayaAccountLogic.openCodeStep(oc.step.name(), oc.url != null && oc.userCode != null,
                a.began, a.approved || oc.consoleIn);
        if (step == MayaAccountLogic.Step.DONE || step == MayaAccountLogic.Step.FAILED) {
            end(a, step, step == MayaAccountLogic.Step.FAILED);
            return;
        }
        synchronized (AccountSignIn.class) {
            if (now != a || !a.active()) return;
            a.url = oc.url;
            a.userCode = oc.userCode;
            a.step = step;
        }
        tell();
    }

    /** OpenCode says its page was approved (Account.startLogin): is it the sign-in shown by Maya's own screen? */
    static boolean approved(String agent) {
        Attempt a = now;
        synchronized (AccountSignIn.class) {
            if (!MayaAccountLogic.OPENCODE.equals(agent) || a == null || !a.provider.equals(agent) || !a.active()) return false;
            a.approved = true;
            return true;
        }
    }

    // ------------------------------------------------------------------ the end

    private static void end(Attempt a, MayaAccountLogic.Step step, boolean problem) {
        synchronized (AccountSignIn.class) {
            if (!a.active()) return; // it ended already: how it ended stays
            a.step = step;
            a.problem = problem;
            a.url = a.userCode = null;
            a.state = a.verifier = a.client = null;
        }
        main.post(() -> {
            if (now == null || now == a) {
                Account.removeListener(OPENCODE);
                SignInKeeper.stop(app);
                // back from the browser. Android allows it from the background only while Maya's screen access is on;
                // without it the page's own link, or the person, comes back
                if (step == MayaAccountLogic.Step.DONE && now == a && MayaService.get() != null) {
                    try {
                        app.startActivity(new Intent(app, MayaSigningActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    } catch (Exception ignored) {
                    }
                }
            }
            told();
        });
        // (after a moment: the browser is still reading its page when an answer ends the sign-in)
        SignInCallback callback = a.callback;
        if (callback != null) main.postDelayed(callback::close, 5_000);
    }

    private static void tell() {
        main.post(AccountSignIn::told);
    }

    private static void told() {
        for (Listener l : new ArrayList<>(listeners)) l.onSignInChanged();
    }
}
