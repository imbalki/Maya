package app.maya;

import android.content.Context;

import java.io.File;

/**
 * The few parts of OnPhone and Providers that the Kotlin model catalogue (app.maya.models) needs, made public here
 * so those classes can stay package-private.
 *
 * LM-3/LM-4: Maya keeps OnPhone's engine, llama.cpp's official Android build (pinned in OnPhone.ENGINE, newer than
 * the b11556 that Bonsai 2 needs), downloaded on first use and checked against its SHA-256. The catalogue's
 * LocalServer runs the same program with the model the user picked.
 */
public final class LocalEngine {
    private LocalEngine() {
    }

    /** llama.cpp's build that Maya uses (e.g. "b12800"). */
    public static String build() {
        return OnPhone.ENGINE;
    }

    /** The engine's folder (bin/llama-server, lib/). */
    public static File dir(Context c) {
        return new File(Linux.root(c), "root/.maya/onphone/engine");
    }

    /** The engine is downloaded and is the version this Maya expects. */
    public static boolean ready(Context c) {
        return OnPhone.engineReady(c);
    }

    /** Downloads the engine if it's missing: null when it's there, else what went wrong. Not on the main thread. */
    public static String fetch(Context c) {
        return OnPhone.getEngine(c);
    }

    /**
     * LM-3 phone test 4: about how much setting up Maya's Linux for the engine downloads: Alpine's base (about 4 MB),
     * then bash and curl (the engine's fetch script runs in Linux) and binutils (its strip makes the engine about
     * 30 MB on the phone instead of 230 MB).
     */
    public static final long LINUX_SETUP_BYTES = 15L * 1000 * 1000;

    /**
     * The engine's fetch script can run: Maya's Linux is installed and has bash and curl. On a fresh install it
     * isn't (Linux is set up with the first agent), and the fetch failed with proot's "'/usr/bin/env' not found".
     */
    public static boolean linuxReady(Context c) {
        File r = Linux.root(c);
        return Linux.installed(c) && has(new File(r, "bin/bash")) && has(new File(r, "usr/bin/curl"));
    }

    private static boolean has(File f) {
        return f.exists() || Linux.isLink(f); // (Alpine's links point inside its own root: exists() can't follow them)
    }

    /**
     * LM-3 phone test 4: sets up Maya's Linux far enough for the engine, with the same installer an agent's setup
     * uses (Linux.install, then Alpine's packages). Null when it's ready, else what went wrong (raw words; the
     * caller makes them plain). Waits for an agent's install that's running. Not on the main thread.
     */
    public static String setUpLinux(Context c) {
        try {
            synchronized (Account.class) { // (as Account.install: one apk run at a time)
                Linux.install(c);
                Helper.sync(c); // (puts onphone-get in place, and points apk at the chosen download server)
                if (linuxReady(c)) return null;
                String o = Linux.exec(c, Linux.apk(240) + "update -q && " + Linux.apk(240)
                        + "add -q bash curl ca-certificates binutils && echo TOOLS_OK", 900);
                if (!o.contains("TOOLS_OK")) return Linux.lockNote(c, o.length() > 600 ? o.substring(o.length() - 600) : o);
            }
            return linuxReady(c) ? null : "bash or curl is still missing after the install";
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    /** Bytes the engine download takes. */
    public static long downloadSize() {
        return OnPhone.engineSize();
    }

    /** Stops the built-in list's model (one model in memory at a time on small phones). */
    public static void stopBuiltIn() {
        OnPhone.stop();
    }

    /**
     * LM-3/LM-6: adds or updates an OpenAI-style service the agents can pick (OpenCode, Pi; Codex where the server
     * has a Responses API). Fixed ids update in place. Not on the main thread (it writes Linux's copy of the list).
     */
    public static void saveService(Context c, String id, String name, String openaiUrl, String key) throws Exception {
        Providers.P p = Providers.find(id);
        if (p == null) p = new Providers.P(id == null || id.isEmpty() ? Providers.newId(name) : id);
        p.name = name;
        p.openai = openaiUrl;
        p.anthropic = "";
        Providers.save(c, p, key == null ? "" : key);
        try {
            Providers.fetch(c, p);
        } catch (Exception ignored) { // the list comes on the next refresh
        }
    }

    /**
     * Phone test 7, fix 6: the service "Model on this phone" (PhoneModelProvider), saved again each time a model starts
     * in Maya's built-in server: its key is new at every start, so the agents' requests (through Maya's relay, which
     * adds the key) keep working with no sign-in. Its model list is the running model alone. Not on the main thread.
     */
    public static void publishPhoneModel(Context c, String entryId, String name, String baseUrl, String key, int window)
            throws Exception {
        Providers.P p;
        synchronized (Providers.class) { // (as Providers itself changes them: the relay reads them meanwhile)
            p = Providers.find(app.maya.models.PhoneModelProvider.ID);
            if (p == null) p = new Providers.P(app.maya.models.PhoneModelProvider.ID);
            p.name = app.maya.models.PhoneModelProvider.NAME;
            p.openai = baseUrl;
            p.anthropic = "";
            p.models = new org.json.JSONArray(app.maya.models.PhoneModelProvider.modelsJson(entryId, name, window));
            p.model = entryId;
        }
        Providers.save(c, p, key == null ? "" : key);
    }

    /** A new service id from a name (unique). */
    public static String newServiceId(String name) {
        return Providers.newId(name);
    }
}
