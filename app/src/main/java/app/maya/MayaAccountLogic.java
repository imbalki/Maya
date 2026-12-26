package app.maya;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * E6: the decisions behind Maya's AI accounts (OpenRouter, OpenCode, Kilo Code), with no Android in them so the unit
 * tests can run every one: what a browser coming back means, what a renewal's answer means, which model may be offered
 * and at what price, and what an account's screen says about it.
 */
final class MayaAccountLogic {
    static final String OPENROUTER = "openrouter", OPENCODE = "opencode", KILO = "kilo";

    private MayaAccountLogic() {
    }

    static boolean known(String provider) {
        return OPENROUTER.equals(provider) || OPENCODE.equals(provider) || KILO.equals(provider);
    }

    // ------------------------------------------------------------------ the browser coming back

    enum Callback {
        /** Not this sign-in's: an old page, or something else on the phone. It changes nothing. */
        IGNORE,
        /** The person said no on the page, or the service refused. */
        DENIED,
        /** A code to trade. */
        CODE
    }

    static Map<String, String> query(String query) {
        Map<String, String> out = new HashMap<>();
        for (String kv : query == null ? new String[0] : query.split("&")) {
            int e = kv.indexOf('=');
            if (e <= 0) continue;
            try {
                out.put(java.net.URLDecoder.decode(kv.substring(0, e), "UTF-8"),
                        java.net.URLDecoder.decode(kv.substring(e + 1), "UTF-8"));
            } catch (Exception ignored) { // a broken pair says nothing
            }
        }
        return out;
    }

    /**
     * Only the sign-in that is waiting is answered: its own state must come back. issuer: who must have sent it (Kilo
     * says so in "iss", and asks that an answer from anyone else be refused), or null when the service doesn't say.
     */
    static Callback callback(Map<String, String> q, String state, String issuer) {
        if (state == null || state.isEmpty() || !state.equals(q.get("state"))) return Callback.IGNORE;
        if (issuer != null && !issuer.equals(q.get("iss"))) return Callback.IGNORE;
        String code = q.get("code");
        if (q.containsKey("error") || code == null || code.isEmpty()) return Callback.DENIED;
        return Callback.CODE;
    }

    // ------------------------------------------------------------------ Kilo Code's passes

    /** Renewed when less than this is left, so a request doesn't start on a pass about to end. */
    static final long RENEW_BEFORE_MS = 90_000L;

    /** What Kilo Code's sign-in left: the short pass requests use, and what renews it. Kept in Secrets only. */
    static final class Grant {
        final String client, access, refresh;
        final long expiresAt;

        Grant(String client, String access, String refresh, long expiresAt) {
            this.client = client;
            this.access = access;
            this.refresh = refresh;
            this.expiresAt = expiresAt;
        }

        boolean valid(long now) {
            return !access.isEmpty() && now < expiresAt;
        }

        boolean needsRenewal(long now) {
            return !valid(now + RENEW_BEFORE_MS);
        }

        Grant expired() {
            return new Grant(client, access, refresh, 0);
        }

        String json() {
            try {
                return new JSONObject().put("client", client).put("access", access).put("refresh", refresh)
                        .put("expires", expiresAt).toString();
            } catch (Exception e) {
                throw new IllegalStateException("grant");
            }
        }

        static Grant parse(String json) {
            try {
                JSONObject o = new JSONObject(json);
                Grant g = new Grant(o.optString("client"), o.optString("access"), o.optString("refresh"), o.optLong("expires"));
                return g.client.isEmpty() || g.refresh.isEmpty() ? null : g;
            } catch (Exception e) {
                return null;
            }
        }

        /** Never the passes themselves, wherever this might be printed. */
        @Override
        public String toString() {
            return "Grant";
        }
    }

    /** A token answer as a grant, or null when it lacks either pass (nothing half is kept). */
    static Grant grant(String client, String body, long now) {
        try {
            JSONObject o = new JSONObject(body);
            String access = o.optString("access_token"), refresh = o.optString("refresh_token");
            String type = o.optString("token_type", "Bearer");
            long seconds = o.optLong("expires_in", 0);
            if (access.isEmpty() || refresh.isEmpty() || seconds <= 0 || !"bearer".equalsIgnoreCase(type)) return null;
            return new Grant(client, access, refresh, now + seconds * 1000L);
        } catch (Exception e) {
            return null;
        }
    }

    enum Renewal {
        RENEWED,
        /** Asked too soon or never sent: the same pass may be used to ask again later. */
        LATER,
        /** The sign-in is over: the person signs in again. */
        ENDED
    }

    /**
     * What a renewal came to. sent: the request went out (else there was no connection, and nothing was used up).
     * status 0: it went out and no answer came. Kilo's renewal passes work once, and its docs allow a second try with
     * the same one only after 429; anything else unclear ends the sign-in here instead of guessing.
     */
    static Renewal renewal(boolean sent, int status, boolean usable) {
        if (!sent) return Renewal.LATER;
        if (status == 429) return Renewal.LATER;
        if (status >= 200 && status < 300 && usable) return Renewal.RENEWED;
        return Renewal.ENDED;
    }

    // ------------------------------------------------------------------ models and prices

    /** What the service says a model costs, kept beside it in Maya's list (dollars per million tokens). */
    static void keepPrice(JSONObject from, JSONObject to) {
        try {
            JSONObject price = from.optJSONObject("pricing");
            double in = perMillion(price, "prompt"), out = perMillion(price, "completion");
            if (in >= 0 && out >= 0) to.put("price_in", in).put("price_out", out);
            // (free only when it says so in one place and doesn't contradict it in the other)
            boolean zero = in == 0 && out == 0;
            boolean says = from.optBoolean("isFree") || from.optString("id").endsWith(":free");
            if (zero && says) to.put("free", true);
        } catch (Exception ignored) { // no price rather than a wrong one
        }
    }

    private static double perMillion(JSONObject price, String field) {
        String s = price == null ? "" : price.optString(field, "");
        try {
            double d = Double.parseDouble(s);
            // (-1 is how these lists say "it depends")
            return d < 0 || Double.isNaN(d) || Double.isInfinite(d) ? -1 : Math.round(d * 1e6 * 10_000d) / 10_000d;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    static boolean hasPrice(JSONObject model) {
        return model != null && model.has("price_in") && model.has("price_out");
    }

    static boolean free(JSONObject model) {
        return model != null && model.optBoolean("free");
    }

    /** "$0.25", "$0.075", "$3": no more digits than it needs, never rounded down to nothing. */
    static String dollars(double d) {
        if (d <= 0) return "$0";
        if (d < 0.0001) return "under $0.0001";
        String s = String.format(Locale.ROOT, d < 0.1 ? "%.4f" : "%.2f", d);
        if (d < 0.1) while (s.endsWith("0") && s.length() - s.indexOf('.') > 3) s = s.substring(0, s.length() - 1);
        return "$" + (s.endsWith(".00") ? s.substring(0, s.length() - 3) : s);
    }

    /** The model Maya was tested with: the only one it offers by name to someone who hasn't picked one. */
    static final String TESTED = "deepseek/deepseek-v4.1-flash";

    /**
     * The model to offer right after a sign-in: the one the person picked before, else the tested one, and either only
     * when the service lists it with a price. Null: Maya has no name and price to ask about, so the person picks one.
     */
    static JSONObject offer(JSONArray models, String picked) {
        JSONObject mine = find(models, picked);
        if (mine != null) return hasPrice(mine) ? mine : null;
        JSONObject tested = find(models, TESTED);
        return hasPrice(tested) ? tested : null;
    }

    static JSONObject find(JSONArray models, String id) {
        if (id == null || id.isEmpty() || models == null) return null;
        for (int i = 0; i < models.length(); i++) {
            JSONObject m = models.optJSONObject(i);
            if (m != null && id.equals(m.optString("id"))) return m;
        }
        return null;
    }

    /** OpenCode's models an account pays for ("opencode-go/…", and "opencode/…" that isn't free), in its order. */
    static boolean accountModel(String id, boolean freeModel) {
        if (id == null) return false;
        return id.startsWith("opencode-go/") || id.startsWith("opencode/") && !freeModel;
    }

    // ------------------------------------------------------------------ what the screens say

    /**
     * Do new tasks run on free AI? Only OpenCode's own free models count, or its choice when nothing is picked
     * (FreeModels then allows only free ones). A service's model is never called free here.
     */
    static boolean usingFree(String agent, String model, boolean service, boolean freeModel) {
        return "opencode".equals(agent) && !service && (model == null || model.isEmpty() || freeModel);
    }

    enum Status { OFF, SIGN_IN_AGAIN, CHECKING, PROBLEM, WORKING, SAVED }

    /**
     * An account's one-word state. Working is only said when the service itself just accepted the account (verified);
     * otherwise the screen says no more than what is saved.
     */
    static Status status(boolean off, boolean signInEnded, boolean checking, boolean refused, boolean verified) {
        if (off) return Status.OFF;
        if (signInEnded) return Status.SIGN_IN_AGAIN;
        if (checking) return Status.CHECKING;
        if (refused) return Status.PROBLEM;
        return verified ? Status.WORKING : Status.SAVED;
    }

    // ------------------------------------------------------------------ OpenCode's own sign-in, followed

    enum Step { NONE, PREPARING, WAITING, FINISHING, DONE, FAILED }

    /**
     * Where OpenCode's sign-in stands, from what its account object says. began: it was seen waiting for the browser
     * since this sign-in started (before that, an old "signed in" is not this one's result).
     */
    static Step openCodeStep(String accountStep, boolean hasUrl, boolean began, boolean signedIn) {
        if ("WAITING_BROWSER".equals(accountStep)) return hasUrl ? Step.WAITING : Step.PREPARING;
        if (!began) return Step.PREPARING;
        if ("ERROR".equals(accountStep) || "SIGNED_OUT".equals(accountStep) || "NEED_INSTALL".equals(accountStep)) return Step.FAILED;
        if ("SIGNED_IN".equals(accountStep)) return signedIn ? Step.DONE : Step.FAILED;
        return Step.FINISHING;
    }
}
