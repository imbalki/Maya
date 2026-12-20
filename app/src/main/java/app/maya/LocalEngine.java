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

    /** A new service id from a name (unique). */
    public static String newServiceId(String name) {
        return Providers.newId(name);
    }
}
