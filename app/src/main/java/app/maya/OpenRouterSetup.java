package app.maya;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * E2: Maya no longer requires OpenRouter on first run. OpenCode starts on an approved free model
 * chosen by {@link FreeModels} with no account or key.
 *
 * <p>The rule that replaced "no OpenRouter model, no chat" is: OpenCode must ALWAYS be given an
 * explicit model name (never empty), so it can never pick an unexpected or paid model by itself.
 */
final class OpenRouterSetup {
    private static final String FILE = "maya_extras", KEY = "openrouter_setup";

    private OpenRouterSetup() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Optional OpenRouter-first onboarding flag. Off by default in v1 (free AI is the default). */
    static boolean on(Context c) {
        return sp(c).getBoolean(KEY, false);
    }

    static void set(Context c, boolean on) {
        sp(c).edit().putBoolean(KEY, on).apply();
    }

    /** The user's OpenRouter service that OpenCode can use (switched on), or null. */
    static Providers.P service() {
        for (Providers.P p : Providers.forAgent("opencode")) if (!p.off && Connections.isOpenRouter(p)) return p;
        return null;
    }

    /** First run no longer blocks on an OpenRouter key. */
    static boolean ready(Context c) {
        return true;
    }

    /**
     * A service was saved (Connections.saved): only makes OpenRouter OpenCode's default if the
     * user explicitly opted into the OpenRouter-first flow ({@link #on(Context)}).
     */
    static void saved(Context c, Providers.P q) {
        if (!on(c) || q == null || !Connections.isOpenRouter(q) || !q.fits("opencode")) return;
        String cur = Prefs.agentDefault(c, "opencode");
        Providers.P now = Providers.of(cur);
        String pick = q.defaultModel();
        if (!pick.isEmpty() && (cur.isEmpty() || now == null || now.off)) Prefs.setAgentDefault(c, "opencode", Providers.ref(q, pick));
    }

    /**
     * Why an OpenCode run may not start now, or null. Any OpenCode run with an empty model name
     * is refused so OpenCode can never choose a billed model on its own.
     */
    static String refusal(Context c, String backend, String effective) {
        return refusalFor(on(c), backend, effective) ? c.getString(R.string.maya_model_needed) : null;
    }

    /**
     * Pure part of {@link #refusal}: true whenever OpenCode would start without a named model,
     * regardless of whether OpenRouter setup is on. Other agents are unchanged.
     */
    static boolean refusalFor(boolean setupOn, String backend, String effective) {
        String m = effective == null ? "" : effective.trim();
        return "opencode".equals(backend) && (m.isEmpty() || m.endsWith("/"));
    }
}
