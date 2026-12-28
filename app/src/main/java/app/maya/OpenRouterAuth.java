package app.maya;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Sign in with OpenRouter, no key to copy: OpenRouter's OAuth with PKCE (openrouter.ai/docs, "OAuth PKCE"). The
 * browser opens OpenRouter's page; once the user allows it, OpenRouter sends the browser back to an address on this
 * phone (SignInCallback; its docs allow localhost on any port), and Maya trades the code for a key of its own. The key
 * is saved where a pasted OpenRouter key goes (Providers, Secrets). AccountSignIn runs the steps.
 */
final class OpenRouterAuth {
    static final String PATH = "/openrouter-callback";
    /** The last free sign-in found no free model in OpenRouter's list. */
    static volatile boolean noFree;

    private OpenRouterAuth() {
    }

    /** The page to open. The state rides in the callback address itself: OpenRouter adds only the code to it. */
    static String authorizeUrl(int port, String state, String verifier) {
        return "https://openrouter.ai/auth?callback_url=" + enc("http://localhost:" + port + PATH + "?state=" + state)
                + "&code_challenge=" + challenge(verifier) + "&code_challenge_method=S256&key_label=Maya";
    }

    /** 32 random bytes → 43 characters, as RFC 7636 asks of a verifier. */
    static String random(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    /** S256: the verifier's SHA-256, base64url without padding (RFC 7636, 4.2). */
    static String challenge(String verifier) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(h);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    /** The request OpenRouter's docs give for the trade. */
    static JSONObject tradeBody(String code, String verifier) throws Exception {
        return new JSONObject().put("code", code).put("code_verifier", verifier).put("code_challenge_method", "S256");
    }

    /** The code for a key (POST /api/v1/auth/keys); any error in OpenRouter's words. Off the main thread. */
    static String trade(String code, String verifier) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL("https://openrouter.ai/api/v1/auth/keys").openConnection();
        try {
            con.setRequestMethod("POST");
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = con.getOutputStream()) {
                o.write(tradeBody(code, verifier).toString().getBytes(StandardCharsets.UTF_8));
            }
            int status = con.getResponseCode();
            InputStream in = status >= 400 ? con.getErrorStream() : con.getInputStream();
            String body = in == null ? "" : Connections.read(in);
            String key = status < 300 ? new JSONObject(body).optString("key") : "";
            if (key.isEmpty()) {
                String said = Relay.errorText(body);
                String text = said.isEmpty() ? body.trim() : said;
                // (OpenRouter's error repeats the status as its code: "400 Invalid code" rather than "400 400 …")
                throw new Exception(text.startsWith(status + " ") ? text : (status + " " + text).trim());
            }
            return key;
        } finally {
            con.disconnect();
        }
    }

    /**
     * Saves the key as the OpenRouter service: the one there is gets the new key (no second OpenRouter), or a new one
     * with the preset's addresses. From "OpenRouter's free models", the pickers show only the free ones (":free"),
     * and a free model is picked for OpenCode when it had no default yet. go: asked once, just before anything is kept.
     * target: the connection being signed in again, or null for the one there is.
     * The key is kept before the model list is asked for: a list that doesn't load comes later (loadModels).
     */
    static Providers.P save(Context c, String key, boolean free, String target, java.util.function.BooleanSupplier go) throws Exception {
        noFree = false;
        Providers.P p = null;
        for (Providers.P q : Providers.all()) if (onlyOpenRouter(q)) p = q;
        if (target != null) { // that one and no other: if it was removed meanwhile, a new one is made
            Providers.P t = Providers.find(target);
            p = t != null && onlyOpenRouter(t) ? t : null;
        }
        String[] preset = null;
        for (String[] pr : Providers.PRESETS) if ("OpenRouter".equals(pr[0])) preset = pr;
        String an = p != null ? p.anthropic : preset[1], oa = p != null ? p.openai : preset[2];
        if (!go.getAsBoolean()) throw new Exception("cancelled");
        boolean adding = p == null;
        if (adding) {
            p = new Providers.P(Providers.newId("OpenRouter"));
            p.name = "OpenRouter";
            p.anthropic = an;
            p.openai = oa;
        }
        Providers.save(c, p, key);
        Connections.setSignedIn(c, p.id, true);
        JSONArray models;
        try {
            models = Providers.list(key, an, oa);
        } catch (Exception e) {
            models = p.models;
        }
        p.models = models;
        if (free && adding) { // (an OpenRouter already there keeps the models the user picked)
            p.shown.clear();
            for (String m : Providers.chatModels(models)) if (m.endsWith(":free")) p.shown.add(m);
            // none listed (none today, or past the 300 Maya keeps): a normal connection, and the user is told so
            if (p.shown.isEmpty() && models.length() > 0) noFree = true;
        }
        if (p.model.isEmpty()) {
            // pick a free model that sees pictures and uses tools; leave it empty when there is none
            String pick = p.defaultModel();
            if (!pick.isEmpty()) p.model = pick;
        }
        if (Providers.find(p.id) == p) Providers.save(c, p, null); // (unless it was removed meanwhile)
        // the free models were picked for OpenCode (the tag on that row): its chats use them, unless it had a default
        // (only a free model: an OpenRouter saved before keeps its own choice, which may be a paid one)
        if (free && !p.model.isEmpty() && p.model.endsWith(":free") && Prefs.agentDefault(c, "opencode").isEmpty()) {
            Prefs.setAgentDefault(c, "opencode", Providers.ref(p, p.model));
        }
        return p;
    }

    /** Every address it has is OpenRouter's: a browser sign-in's key goes nowhere else. */
    static boolean onlyOpenRouter(Providers.P p) {
        return ours(p.openai) && ours(p.anthropic) && !(p.openai + p.anthropic).isEmpty();
    }

    private static boolean ours(String address) {
        return address.isEmpty() || address.matches("(?i)https://openrouter\\.ai(/.*)?");
    }

    private static final java.util.Set<String> loading = java.util.concurrent.ConcurrentHashMap.newKeySet();

    static boolean loading(String id) {
        return loading.contains(id);
    }

    /** The model list of an OpenRouter saved without one (the internet dropped just then). True while it is loading. */
    static boolean loadModels(Context c, Providers.P p) {
        if (!onlyOpenRouter(p) || p.off || p.models.length() > 0) return false;
        if (!loading.add(p.id)) return true;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                JSONArray models = Providers.list(Secrets.get(app, Providers.secretName(p.id)), p.anthropic, p.openai);
                if (models.length() > 0 && Providers.find(p.id) == p) {
                    p.models = models;
                    if (p.model.isEmpty()) p.model = p.defaultModel(); // (only ever a free one)
                    Providers.save(app, p, null);
                }
            } catch (Exception ignored) { // asked again the next time its screen opens
            } finally {
                loading.remove(p.id);
                Connections.changed();
            }
        }, "openrouter-models").start();
        return true;
    }
}
