package app.maya;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * E6: Kilo Code as a model service inside OpenCode, signed in through the browser (kilo.ai/docs/gateway/oauth: OAuth
 * with PKCE for apps on the person's own device, no secret and no review). The page is Kilo's own; Maya never sees a
 * password. What comes back is a pass that lasts about 10 minutes and one that renews it. Both stay in Secrets, and
 * Relay adds the short one to each request, so Maya's Linux never holds either.
 *
 * <p>Kilo hands out the app id the sign-in needs on the spot, to the phone itself (POST /register, for addresses on the
 * device only): nothing is registered by hand, and no id is built into Maya.
 */
final class KiloAuth {
    /** The service's id in Providers. */
    static final String ID = "kilo-account";
    static final String NAME = "Kilo Code";
    static final String BASE = "https://ai-gateway.kilo.ai/api/v1";
    static final String ISSUER = "https://uts.kiloapps.io";
    static final String PATH = "/kilo-callback";
    private static final String RESOURCE = "https://ai-gateway.kilo.ai";
    /** Only what Maya uses: running models. Not the person's profile. */
    static final String SCOPE = "kilo-gateway:inference";
    private static final String SECRET = "kilo_grant";

    private static MayaAccountLogic.Grant grant;
    private static boolean loaded;
    /** The last renewal couldn't reach Kilo Code: the sign-in itself is still good. */
    private static volatile boolean offline;

    private KiloAuth() {
    }

    static boolean signedIn(Context context) {
        return context != null && load(context) != null;
    }

    /** Starts the browser sign-in (see AccountSignIn). False when it can't start. */
    static boolean startSignIn(Context context) {
        return context != null && AccountSignIn.start(context, MayaAccountLogic.KILO, false);
    }

    private static synchronized MayaAccountLogic.Grant load(Context c) {
        if (!loaded) {
            String s = Secrets.get(c, SECRET);
            grant = s == null ? null : MayaAccountLogic.Grant.parse(s);
            loaded = true;
        }
        return grant;
    }

    private static synchronized void keep(Context c, MayaAccountLogic.Grant g) throws Exception {
        // on disk before the new pass is used: the one it replaces doesn't work any more
        Secrets.putNow(c, SECRET, g.json());
        grant = g;
        loaded = true;
    }

    private static synchronized void forget(Context c) {
        Secrets.remove(c, SECRET);
        grant = null;
        loaded = true;
    }

    // ------------------------------------------------------------------ signing in

    static JSONObject registration(String redirect) throws Exception {
        return new JSONObject().put("client_name", "Maya").put("redirect_uris", new JSONArray().put(redirect))
                .put("grant_types", new JSONArray().put("authorization_code").put("refresh_token"))
                .put("response_types", new JSONArray().put("code")).put("token_endpoint_auth_method", "none");
    }

    /** Asks Kilo for this phone's app id. Off the main thread. */
    static String register(String redirect) throws Exception {
        Reply r = post(ISSUER + "/register", "application/json", registration(redirect).toString());
        String id = r.status == 200 || r.status == 201 ? new JSONObject(r.body).optString("client_id") : "";
        if (id.isEmpty()) throw new Exception("Kilo Code " + r.status);
        return id;
    }

    static String authorizeUrl(String client, String redirect, String state, String challenge) {
        return ISSUER + "/authorize?" + form("response_type", "code", "client_id", client, "redirect_uri", redirect,
                "scope", SCOPE, "resource", RESOURCE, "code_challenge", challenge, "code_challenge_method", "S256",
                "state", state);
    }

    static String exchangeForm(String client, String redirect, String code, String verifier) {
        return form("grant_type", "authorization_code", "client_id", client, "code", code, "redirect_uri", redirect,
                "code_verifier", verifier);
    }

    static String renewForm(String client, String refresh) {
        return form("grant_type", "refresh_token", "client_id", client, "refresh_token", refresh);
    }

    /** The page's code for a grant, once (Kilo ends the sign-in if a code is used twice). Off the main thread. */
    static MayaAccountLogic.Grant exchange(String client, String redirect, String code, String verifier) throws Exception {
        Reply r = post(ISSUER + "/token", FORM, exchangeForm(client, redirect, code, verifier));
        MayaAccountLogic.Grant g = r.status >= 200 && r.status < 300
                ? MayaAccountLogic.grant(client, r.body, System.currentTimeMillis()) : null;
        if (g == null) throw new Exception("Kilo Code " + r.status);
        return g;
    }

    /**
     * Keeps the sign-in and adds Kilo Code to the services, or brings the one there back to life. Nothing uses it yet.
     * go: asked once, just before anything is kept.
     */
    static Providers.P save(Context c, MayaAccountLogic.Grant g, java.util.function.BooleanSupplier go) throws Exception {
        JSONArray models = Providers.list(g.access, "", BASE);
        if (!go.getAsBoolean()) throw new Exception("cancelled");
        MayaAccountLogic.Grant before = load(c);
        Providers.P p = Providers.find(ID);
        if (p == null) p = new Providers.P(ID);
        p.name = NAME;
        p.anthropic = "";
        p.openai = BASE;
        p.models = models;
        keep(c, g);
        offline = false;
        if (before != null) revokeLater(before);
        try {
            Providers.save(c, p, null);
        } catch (Exception e) { // (all or nothing)
            forget(c);
            throw e;
        }
        return p;
    }

    // ------------------------------------------------------------------ the pass each request uses

    /**
     * The pass for a request, renewed first when it's about to end. One renewal at a time: each uses up the pass that
     * asked for it. Null when there's none to use (see why). Off the main thread.
     */
    static String key(Context c) {
        synchronized (RENEWING) { // (not the class's own lock: the screens ask signedIn while this waits for Kilo)
            return renewed(c);
        }
    }

    private static final Object RENEWING = new Object();

    private static String renewed(Context c) {
        MayaAccountLogic.Grant g = load(c);
        if (g == null) return null;
        long now = System.currentTimeMillis();
        if (!g.needsRenewal(now)) return g.access;
        Reply r = post(ISSUER + "/token", FORM, renewForm(g.client, g.refresh));
        MayaAccountLogic.Grant next = r.status >= 200 && r.status < 300 ? MayaAccountLogic.grant(g.client, r.body, now) : null;
        synchronized (KiloAuth.class) {
            if (grant == null || !grant.refresh.equals(g.refresh)) { // signed out, or in again, while Kilo answered
                if (next != null) revokeLater(next);
                return grant == null ? null : grant.access;
            }
            switch (MayaAccountLogic.renewal(r.sent, r.status, next != null)) {
                case RENEWED:
                    offline = false;
                    try {
                        keep(c, next);
                    } catch (Exception e) { // (this phone couldn't store it: it still works until Maya closes)
                        grant = next;
                    }
                    return next.access;
                case LATER:
                    offline = true;
                    return g.valid(System.currentTimeMillis()) ? g.access : null;
                default:
                    offline = false;
                    forget(c);
            }
        }
        Connections.changed();
        return null;
    }

    /** Kilo refused this pass: the next request asks for a new one. */
    static synchronized void rejected(String access) {
        if (grant != null && access != null && access.equals(grant.access)) grant = grant.expired();
    }

    /** Why there's no pass, for the agent's error and so for the chat. */
    static String why() {
        return offline ? "Maya couldn't reach Kilo Code to renew your sign-in. Check the internet and try again."
                : "Your Kilo Code sign-in has ended. In Maya, open AI accounts and sign in to Kilo Code again.";
    }

    // ------------------------------------------------------------------ signing out

    /** The service was removed (Connections.remove): Kilo is told, and the passes go from this phone either way. */
    static void removed(Context c, String id) {
        if (!ID.equals(id)) return;
        MayaAccountLogic.Grant g = load(c);
        forget(c);
        if (g != null) revokeLater(g);
    }

    static void revokeLater(MayaAccountLogic.Grant g) {
        new Thread(() -> post(ISSUER + "/revoke", FORM, form("client_id", g.client, "token", g.refresh)), "kilo-sign-out").start();
    }

    // ------------------------------------------------------------------ requests

    private static final String FORM = "application/x-www-form-urlencoded";

    /** sent: the request went out. status 0: no answer. body: never shown or logged, it may hold passes. */
    private static final class Reply {
        boolean sent;
        int status;
        String body = "";
    }

    private static Reply post(String url, String type, String text) {
        Reply r = new Reply();
        HttpURLConnection con = null;
        try {
            byte[] b = text.getBytes(StandardCharsets.UTF_8);
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(false);
            con.setUseCaches(false);
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(b.length); // (and so never sent a second time by itself)
            con.setRequestProperty("Content-Type", type);
            con.setRequestProperty("Accept", "application/json");
            con.connect();
            r.sent = true;
            try (OutputStream o = con.getOutputStream()) {
                o.write(b);
            }
            int status = con.getResponseCode();
            InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
            r.body = in == null ? "" : Connections.read(in);
            r.status = status;
        } catch (Exception ignored) { // sent and status say how far it got
        } finally {
            if (con != null) con.disconnect();
        }
        return r;
    }

    static String form(String... pairs) {
        StringBuilder b = new StringBuilder();
        try {
            for (int i = 0; i + 1 < pairs.length; i += 2) {
                if (b.length() > 0) b.append('&');
                b.append(URLEncoder.encode(pairs[i], "UTF-8")).append('=').append(URLEncoder.encode(pairs[i + 1], "UTF-8"));
            }
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
        return b.toString();
    }
}
