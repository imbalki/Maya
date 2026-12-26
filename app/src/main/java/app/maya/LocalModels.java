package app.maya;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local models Maya can offer when the free limit is reached: models already downloaded on this phone (OnPhone)
 * and model servers answering on the phone itself. Only 127.0.0.1 is probed, at Ollama's, LM Studio's and
 * llama.cpp's usual ports; the Wi-Fi network is never scanned. A local model is only selected after the person taps it.
 */
final class LocalModels {
    private LocalModels() {
    }

    static final int OLLAMA_PORT = 11434, LM_STUDIO_PORT = 1234, LLAMA_CPP_PORT = 8080;
    static final int[] PORTS = {OLLAMA_PORT, LM_STUDIO_PORT, LLAMA_CPP_PORT};
    static final String[] PRESETS = {"Ollama", "LM Studio", "llama.cpp"};
    /** How long a probe result is reused before looking again (ms). */
    static final long FRESH_MS = 10_000L;
    private static final int MAX_BODY = 256 * 1024;

    /** A model server found answering on this phone (pure value). */
    static final class Server {
        final int port;
        final String preset, url;
        final List<String> models;

        Server(int port, String preset, String url, List<String> models) {
            this.port = port;
            this.preset = preset == null ? "" : preset;
            this.url = url == null ? "" : url;
            this.models = Collections.unmodifiableList(new ArrayList<>(models == null ? Collections.<String>emptyList() : models));
        }
    }

    /** Reads a URL as text; a fake in JVM tests, HttpURLConnection on the phone. */
    interface Fetcher {
        String get(String url) throws Exception;
    }

    /** The OpenAI-style address of a server on the usual local port. */
    static String serverUrl(int port) {
        return "http://localhost:" + port + "/v1";
    }

    /** The preset name for one of Maya's usual local ports ("" for any other). */
    static String presetForPort(int port) {
        for (int i = 0; i < PORTS.length; i++) if (PORTS[i] == port) return PRESETS[i];
        return "";
    }

    /** The model ids from an OpenAI-style /v1/models answer, in order, without duplicates. */
    static List<String> parseModelIds(String json) {
        List<String> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        Matcher m = Pattern.compile("\"id\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(json);
        while (m.find()) {
            String id = unescape(m.group(1)).trim();
            if (!id.isEmpty() && !out.contains(id)) out.add(id);
        }
        return out;
    }

    private static String unescape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != '\\' || i + 1 >= s.length()) {
                b.append(ch);
                continue;
            }
            char n = s.charAt(++i);
            switch (n) {
                case 'n': b.append('\n'); break;
                case 'r': b.append('\r'); break;
                case 't': b.append('\t'); break;
                case '"': b.append('"'); break;
                case '\\': b.append('\\'); break;
                case '/': b.append('/'); break;
                default: b.append(n); break;
            }
        }
        return b.toString();
    }

    /** One server's answer as a Server, or null when it lists no model. */
    static Server parseServer(int port, String json) {
        if (json == null) return null;
        // Accept only the usual OpenAI-style list shape (an object with a data array of objects with id).
        String trimmed = json.trim();
        if (!trimmed.startsWith("{") || !Pattern.compile("\"data\"\\s*:\\s*\\[").matcher(trimmed).find()) return null;
        List<String> ids = parseModelIds(trimmed);
        if (ids.isEmpty()) return null;
        return new Server(port, presetForPort(port), serverUrl(port), ids);
    }

    /** Probes only the usual loopback ports, one after another (pure enough for JVM tests with a fake Fetcher). */
    static List<Server> probeAll(Fetcher fetcher) {
        List<Server> out = new ArrayList<>();
        if (fetcher == null) return out;
        for (int port : PORTS) {
            try {
                String body = fetcher.get(serverUrl(port));
                Server s = parseServer(port, body);
                if (s != null) out.add(s);
            } catch (Exception ignored) {
                // nothing answers on this port
            }
        }
        return out;
    }

    /** A short list of models for a row: first max, then "+N more". */
    static String modelSummary(List<String> models, int max) {
        if (models == null || models.isEmpty()) return "";
        int n = Math.min(Math.max(1, max), models.size());
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (i > 0) b.append(", ");
            b.append(models.get(i));
        }
        if (models.size() > n) b.append(" (+").append(models.size() - n).append(")");
        return b.toString();
    }

    // ------------------------------------------------------------------ Android discovery (loopback only)

    private static volatile List<Server> cached = Collections.emptyList();
    private static volatile long checkedAt;
    private static volatile boolean running;
    private static final List<Runnable> waiting = new ArrayList<>();

    static List<Server> cachedServers() {
        return cached;
    }

    static boolean isDiscovering() {
        return running;
    }

    private static String fetchLocal(String base) throws Exception {
        HttpURLConnection con = null;
        try {
            String url = base.replaceFirst("^http://localhost:", "http://127.0.0.1:") + "/models";
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(350);
            con.setReadTimeout(500);
            con.setRequestProperty("Accept", "application/json");
            if (con.getResponseCode() != 200) return null;
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < MAX_BODY) out.write(buf, 0, Math.min(n, MAX_BODY - out.size()));
                return out.toString("UTF-8");
            }
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /**
     * Looks for local servers on 127.0.0.1 in the background when the last look is stale. Calls onDone on the main
     * thread only when a look finishes; a fresh cache does nothing (callers read cachedServers), and an
     * already-running look adds the callback to that look.
     */
    static void discoverAsync(Context c, Runnable onDone) {
        if (c == null) return;
        long now = System.currentTimeMillis();
        synchronized (LocalModels.class) {
            if (running) {
                if (onDone != null) waiting.add(onDone);
                return;
            }
            if (now - checkedAt < FRESH_MS) return;
            running = true;
            if (onDone != null) waiting.add(onDone);
        }
        new Thread(() -> {
            List<Server> found = probeAll(LocalModels::fetchLocal);
            List<Runnable> tell;
            synchronized (LocalModels.class) {
                cached = found;
                checkedAt = System.currentTimeMillis();
                running = false;
                tell = new ArrayList<>(waiting);
                waiting.clear();
            }
            Handler main = new Handler(Looper.getMainLooper());
            for (Runnable r : tell) main.post(r);
        }, "maya-local-models").start();
    }

    /** The saved service with this exact local address, or null. */
    static Providers.P savedServer(Context c, Server s) {
        if (s == null) return null;
        for (Providers.P p : Providers.all()) {
            if (s.url.equals(p.openai) || s.url.equals(p.anthropic)) return p;
        }
        return null;
    }

    private static JSONArray modelsJson(List<String> ids) throws Exception {
        JSONArray a = new JSONArray();
        for (String id : ids) a.put(new JSONObject().put("id", id).put("name", id));
        return a;
    }

    /** Picks a downloaded on-phone model for this chat by the person's tap; null when it did, else why not. */
    static String useOnPhone(Context c, ChatHub hub, Sessions.Session ses, OnPhone.Model m) {
        if (m == null || !OnPhone.downloaded(c, m)) return c.getString(R.string.maya_free_limit_local_gone);
        OnPhone.sync(c);
        Providers.P p = Providers.find(OnPhone.ID);
        if (p == null) return c.getString(R.string.maya_free_limit_local_gone);
        if (p.off) Providers.setOff(c, p, false);
        hub.setModel(ses, Providers.ref(p, m.id));
        return null;
    }

    /** Uses a local server the person tapped: its saved service, or a new one made from what it lists. */
    static void useServer(Context c, ChatHub hub, Sessions.Session ses, Server s,
                          java.util.function.Consumer<String> failed) {
        if (s == null) {
            if (failed != null) failed.accept(c.getString(R.string.maya_free_limit_local_gone));
            return;
        }
        Providers.P have = savedServer(c, s);
        if (have != null) {
            if (have.off) Providers.setOff(c, have, false);
            String model = have.defaultModel();
            if (model == null || model.isEmpty()) model = s.models.isEmpty() ? "" : s.models.get(0);
            if (model.isEmpty()) {
                if (failed != null) failed.accept(c.getString(R.string.maya_free_limit_local_gone));
                return;
            }
            hub.setModel(ses, Providers.ref(have, model));
            return;
        }
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                Providers.P p = new Providers.P(Providers.newId(s.preset.toLowerCase(Locale.ROOT)));
                p.name = s.preset;
                p.openai = s.url;
                p.models = modelsJson(s.models);
                Providers.save(app, p, "");
                final String model = p.defaultModel();
                final String ref = Providers.ref(p, model);
                main.post(() -> hub.setModel(ses, ref));
            } catch (Exception e) {
                main.post(() -> {
                    if (failed != null) failed.accept(String.valueOf(e.getMessage()));
                });
            }
        }, "maya-local-use").start();
    }
}
