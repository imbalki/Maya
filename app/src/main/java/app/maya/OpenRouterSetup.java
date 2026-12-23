package app.maya;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Maya's default way to run (AG-2, FR-key): OpenCode as the harness, on the user's own OpenRouter key and the
 * OpenRouter model they chose (DeepSeek V4.1 Flash on the test phone today). The first-run guide offers it first
 * ("OpenCode + OpenRouter") and asks for the key there (paste, or sign in with OpenRouter); the model is picked on the
 * OpenRouter service's own screen and becomes what OpenCode's chats on Default use.
 *
 * Never a silent fall back: with this set-up on, an OpenCode chat on Default that has no OpenRouter model to run
 * (no key yet, the service removed or switched off) does not quietly run on OpenCode's own free model or another
 * service. The message is refused with a line that says what to do ({@link #refusal}). A model the user picked for the
 * chat by hand runs as picked: that is their choice, not a fall back.
 */
final class OpenRouterSetup {
    private static final String FILE = "maya_extras", KEY = "openrouter_setup";

    private OpenRouterSetup() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Is OpenCode + the user's OpenRouter model the set-up? On for a new install, until another first-run choice. */
    static boolean on(Context c) {
        return sp(c).getBoolean(KEY, true);
    }

    static void set(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY, on).apply();
    }

    /** The user's OpenRouter service that OpenCode can use (switched on), or null. */
    static Providers.P service() {
        for (Providers.P p : Providers.forAgent("opencode")) if (!p.off && Connections.isOpenRouter(p)) return p;
        return null;
    }

    /** Has the first-run step what it needs: the OpenRouter key saved (its model is the service's default)? */
    static boolean ready(Context c) {
        return !on(c) || service() != null;
    }

    /**
     * A service was saved (Connections.saved): an OpenRouter key becomes OpenCode's default while this set-up is on
     * and OpenCode has no default of the user's own yet.
     */
    static void saved(Context c, Providers.P q) {
        if (!on(c) || q == null || !Connections.isOpenRouter(q) || !q.fits("opencode")) return;
        String cur = Prefs.agentDefault(c, "opencode");
        Providers.P now = Providers.of(cur);
        if (cur.isEmpty() || now == null || now.off) Prefs.setAgentDefault(c, "opencode", Providers.ref(q, q.defaultModel()));
    }

    /**
     * Why an OpenCode chat may not run now, or null. effective: the chat's model as it would run (Models.effective);
     * empty means OpenCode's own default, which is a fall back under this set-up.
     */
    static String refusal(Context c, String backend, String effective) {
        return refusalFor(on(c), backend, effective) ? c.getString(R.string.maya_openrouter_needed) : null;
    }

    /**
     * Pure part of {@link #refusal}: true when the run must be refused (AG-2: no silent fall back). An empty model is
     * OpenCode's own default (its free model), which is what a missing, removed or switched-off OpenRouter service
     * leaves (Models.agentDefault). A service model ("@service/model") or one of OpenCode's own models picked for the
     * chat runs as chosen.
     */
    static boolean refusalFor(boolean setupOn, String backend, String effective) {
        return setupOn && "opencode".equals(backend) && (effective == null || effective.trim().isEmpty());
    }
}
