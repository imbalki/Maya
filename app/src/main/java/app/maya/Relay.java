package app.maya;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * An agent's requests to a service saved in Maya (Settings → Agents and models), with its API key: the agent is
 * pointed at http://127.0.0.1:8765/llm/&lt;service&gt;/a/… (its Anthropic-style address) or …/o/… (its OpenAI-style one),
 * with Maya's per-install token, and this sends each request on with the real key, streaming the reply back. The key
 * stays in Maya's encrypted storage (Secrets) and never enters Maya's Linux, so no agent, command or page it reads
 * can see it or send it anywhere.
 */
final class Relay {
    static final String PATH = "/llm/";
    private static final int IN_MEMORY = 32 * 1024 * 1024;
    private static final String STEP_ENDED = "maya_step_ended";
    private static final Map<String, Run> runs = new ConcurrentHashMap<>();

    private static final class Run {
        final String token;
        final Set<RelayStep> active = ConcurrentHashMap.newKeySet();
        volatile String failure;
        volatile boolean stopped;

        Run(String token) {
            this.token = token;
        }

        void stop() {
            stopped = true;
            for (RelayStep step : active) step.cancel();
        }
    }

    static boolean waiting(String chat) {
        Run run = runs.get(chat);
        return run != null && !run.stopped && !run.active.isEmpty();
    }

    static String failure(String chat) {
        Run run = runs.get(chat);
        return run == null ? null : run.failure;
    }

    /** The model is still answering after a stream failure: let it finish instead of marking the run failed. */
    static void clearFailure(String chat, String token, String why) {
        Run run = runs.get(chat);
        if (run != null && (token == null || token.equals(run.token)) && why != null && why.equals(run.failure)) {
            run.failure = null;
        }
    }

    static boolean stop(String chat) {
        Run run = runs.get(chat);
        if (run == null) return false;
        boolean slow = run.failure != null;
        for (RelayStep step : run.active) slow |= step.quietFor(10_000);
        run.stop();
        return slow;
    }

    static void end(String chat) {
        Run run = runs.remove(chat);
        if (run != null) run.stop();
    }

    private Relay() {
    }

    /** Where an agent in Maya's Linux sends its requests for this service: its Anthropic-style or OpenAI-style API. */
    static String url(String service, boolean anthropic) {
        return "http://127.0.0.1:" + McpServer.PORT + PATH + service + (anthropic ? "/a" : "/o");
    }

    private static String trim(String b) {
        return b.endsWith("/") ? b.substring(0, b.length() - 1) : b;
    }

    /** Anthropic's own API takes the key as x-api-key; other services (and OpenAI) as a bearer token. */
    static boolean xApiKey(boolean anthropic, String base) {
        return anthropic && "api.anthropic.com".equals(Uri.parse(base).getHost());
    }

    /**
     * The service's models, straight from the app (the key is here): [{id, name, window, efforts, image}], window the
     * context size in tokens (0 if not said), efforts the reasoning levels it lists, image when it says the model takes
     * pictures. Services keep the list in different places
     * (DeepSeek's Anthropic-style address has none, its main one has), so the usual ones are tried in turn. Throws with
     * the service's own error when none answers.
     */
    static org.json.JSONArray models(boolean anthropic, String key, String given) throws Exception {
        String b = trim(given);
        Uri u = Uri.parse(b);
        String origin = u.getScheme() + "://" + u.getEncodedAuthority();
        boolean aiml = isAimlApi(b);
        // AI/ML API says each model's type and capabilities only in its full list (see parseModels)
        String all = aiml ? "?include=all" : "";
        java.util.Set<String> tries = new java.util.LinkedHashSet<>(java.util.Arrays.asList(
                b + "/v1/models" + all, b + "/models" + all, origin + "/v1/models" + all, origin + "/models" + all));
        String error = null;
        for (String t : tries) {
            HttpURLConnection con = (HttpURLConnection) new URL(t).openConnection();
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(false);
            if (anthropic) con.setRequestProperty("anthropic-version", "2023-06-01");
            if (xApiKey(anthropic, b)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
            try {
                int code = con.getResponseCode();
                InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
                // (AI/ML API's full list, prices and all, is already 3.6 MB: cut short, it wouldn't read as a list)
                String body = in == null ? "" : read(in, 32 << 20);
                if (code >= 400) {
                    if (error == null || code != 404) error = code + " " + hideKey(body.trim(), key);
                    continue;
                }
                org.json.JSONArray list = parseModels(body, aiml);
                if (list.length() > 0) {
                    runningContext(list, origin, anthropic, key, b);
                    return list;
                }
            } catch (org.json.JSONException ignored) { // not a model list
            } finally {
                con.disconnect();
            }
        }
        throw new Exception(error != null ? error : MayaApp.str(R.string.signin_api_models_none));
    }

    /**
     * A llama.cpp server's model list has no context size Maya reads (it names the one the model was trained with,
     * not the one the server runs it with, which is what counts and is often much smaller). The server says the
     * running one at /props. Without a size the agent can't tell when a chat is about to overrun the server and has
     * to be shortened. Asked only of the user's own server (this phone or their network), and only for models whose
     * size the list left out; if the server has no /props or it says nothing, the list stays as it is.
     */
    private static void runningContext(org.json.JSONArray list, String origin, boolean anthropic, String key, String b) {
        if (!Providers.isLocal(origin)) return;
        boolean unknown = false;
        for (int i = 0; i < list.length(); i++) unknown |= list.optJSONObject(i).optLong("window") <= 0;
        if (!unknown) return;
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(origin + "/props").openConnection();
            con.setConnectTimeout(3_000);
            con.setReadTimeout(5_000);
            con.setInstanceFollowRedirects(false);
            // (the key, as for the list: a server started with one may ask for it here too)
            if (xApiKey(anthropic, b)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key);
            if (con.getResponseCode() != 200) return;
            org.json.JSONObject settings = new org.json.JSONObject(read(con.getInputStream()))
                    .optJSONObject("default_generation_settings");
            long window = settings == null ? 0 : settings.optLong("n_ctx", 0);
            if (window <= 0) return;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject m = list.optJSONObject(i);
                if (m.optLong("window") <= 0) m.put("window", window);
            }
        } catch (Exception ignored) { // not a llama.cpp server
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** What a test request to a service's API found: it answered, it has no such API, or no clear answer. */
    static final String YES = "yes", NO = "no", UNSURE = "unsure";

    /** What a test request found; detail is the service's own answer when it wasn't a clear yes. */
    static final class Probe {
        String result = UNSURE, detail = "";
        int code;
        /** The service turned down the model, which says nothing about the API. */
        boolean model;
    }

    /** Does this OpenAI-style address have the Responses API, which Codex needs? */
    static Probe responses(String key, String base, String model) throws Exception {
        return probe(false, key, trim(base) + "/responses", new org.json.JSONObject().put("model", model)
                .put("input", "Hi").put("max_output_tokens", 16).toString());
    }

    /** Does this OpenAI-style address have Chat Completions? */
    static Probe chat(String key, String base, String model) throws Exception {
        return probe(false, key, trim(base) + "/chat/completions", new org.json.JSONObject().put("model", model)
                .put("max_tokens", 1).put("messages", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("role", "user").put("content", "Hi"))).toString());
    }

    /** Is this an Anthropic-style address? */
    static Probe messages(String key, String base, String model) throws Exception {
        return probe(true, key, trim(base) + "/v1/messages", new org.json.JSONObject().put("model", model)
                .put("max_tokens", 1).put("messages", new org.json.JSONArray()
                        .put(new org.json.JSONObject().put("role", "user").put("content", "Hi"))).toString());
    }

    /**
     * One very small request (it may use a tiny bit of API credit). Only a real answer means yes, and only "there's
     * nothing at this address" means no: a limit, an outage or a rejected model says nothing about the API itself.
     */
    private static Probe probe(boolean anthropic, String key, String url, String json) {
        Probe p = new Probe();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setRequestMethod("POST");
            con.setConnectTimeout(15_000);
            con.setReadTimeout(30_000);
            con.setInstanceFollowRedirects(false);
            con.setDoOutput(true);
            con.setRequestProperty("Content-Type", "application/json");
            if (anthropic) con.setRequestProperty("anthropic-version", "2023-06-01");
            if (xApiKey(anthropic, url)) con.setRequestProperty("x-api-key", key);
            else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
            try (OutputStream o = con.getOutputStream()) {
                o.write(json.getBytes(StandardCharsets.UTF_8));
            }
            p.code = con.getResponseCode();
            if (p.code >= 200 && p.code < 300) {
                p.result = YES;
                return p;
            }
            InputStream in = con.getErrorStream();
            String body = in == null ? "" : read(in);
            String said = errorText(body);
            p.detail = hideKey(p.code + " " + (said.isEmpty() ? body.trim() : said), key);
            if (p.detail.length() > 300) p.detail = p.detail.substring(0, 300);
            p.model = said.toLowerCase(Locale.ROOT).matches("(?s).*(model|deployment).*");
            // a 404 about the model (OpenAI's for an unknown one) doesn't mean the API isn't there
            if ((p.code == 404 || p.code == 405 || p.code == 501) && !p.model) p.result = NO;
            return p;
        } catch (Exception e) {
            p.detail = hideKey(String.valueOf(e.getMessage()), key);
            return p;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** The error a service's JSON answer states, "" if it isn't one: a web page's words about models mean nothing. */
    static String errorText(String body) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(body.trim());
            org.json.JSONObject e = o.optJSONObject("error");
            if (e != null) return (e.optString("code") + " " + e.optString("message")).trim();
            String s = o.optString("error");
            return s.isEmpty() ? o.optString("message") : s;
        } catch (Exception e) {
            return "";
        }
    }

    /** A service's words with the key taken out: some repeat it in their errors ("Your api key: ... is invalid"). */
    static String hideKey(String text, String key) {
        return key == null || key.trim().length() < 4 ? text : text.replace(key.trim(), "•••");
    }

    /** What a limit on a whole request names: not one of its fields ("messages[0].name", "tools.0.description"). */
    private static final java.util.regex.Pattern WHOLE = java.util.regex.Pattern.compile(
            "(?i)(?<![\\w.\\[\\]])(?:messages|prompt|input|context|conversation|request|payload)(?![\\w\\[]|\\.\\w)");
    private static final java.util.regex.Pattern CHARACTERS = java.util.regex.Pattern.compile("(?i)([0-9][0-9,_]*)[ -]*characters?\\b");
    /** A limit below this many characters is a name's or a description's: no service takes requests that short. */
    private static final long WHOLE_MIN = 8000;

    /** Does this error say that the request as a whole is longer than the service takes, in characters? */
    private static boolean tooLong(String message) {
        if (!java.util.regex.Pattern.compile(
                "(?i)\\b(?:characters?[ -]+limit|limit of [0-9,]+ characters?|(?:maximum|max) (?:of )?[0-9,]+ characters?)\\b")
                .matcher(message).find() || !WHOLE.matcher(message).find()) return false;
        java.util.regex.Matcher n = CHARACTERS.matcher(message);
        boolean number = false;
        while (n.find()) {
            number = true;
            String digits = n.group(1).replaceAll("[,_]", "");
            if (digits.length() > 9 || Long.parseLong(digits) >= WHOLE_MIN) return true;
        }
        return !number;
    }

    /** This service takes requests up to a number of characters only: Pi keeps less of a chat there (maya-run). */
    private static void shortRequests(Context c, String service) {
        java.io.File f = new java.io.File(Linux.root(c), "root/.maya/short-requests/" + service);
        if (f.exists()) return;
        try {
            Linux.write(f, "");
        } catch (Exception ignored) { // (the next refusal notes it)
        }
    }

    // Pi recognises a context overflow and compacts the session before retrying once (#134).
    static String overflowHint(int code, String body) {
        if (code != 400 && code != 413) return body;
        String suffix = " (context window exceeded)";
        String trimmed = body.trim();
        try {
            org.json.JSONObject root = trimmed.startsWith("{") ? new org.json.JSONObject(trimmed) : null;
            org.json.JSONObject error = root == null ? null : root.optJSONObject("error");
            if (error == null) error = root;
            String field = error != null && !error.has("message") ? "error" : "message";
            if (error != null && !(error.opt(field) instanceof String)) return body;
            String message = error == null ? body : error.getString(field);
            if (message.endsWith(suffix) || !tooLong(message)) return body;
            if (error != null && error.optString("param").matches(".*[.\\[].*")) return body; // (one field's limit)
            if (error == null) return trimmed.startsWith("[") || trimmed.startsWith("\"") ? body : body + suffix;
            error.put(field, message + suffix);
            return root.toString();
        } catch (org.json.JSONException ignored) {
            return body;
        }
    }

    private static String read(InputStream in) throws Exception {
        return read(in, 4 << 20);
    }

    private static String read(InputStream in, int most) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16 * 1024];
        int n;
        while ((n = in.read(buf)) > 0 && o.size() < most) o.write(buf, 0, n);
        return o.toString("UTF-8");
    }

    /**
     * {data: [...]} (OpenAI, Anthropic, most others), {models: [...]} or a bare array, as [{id, name, window, efforts}].
     * aiml: AI/ML API's full list, which has its picture, video and speech models too, and each model once per API it
     * serves it by: only the Chat Completions entries of models that take tools, which is what the agents need.
     */
    static org.json.JSONArray parseModels(String body, boolean aiml) throws org.json.JSONException {
        String t = body.trim();
        org.json.JSONArray a;
        if (t.startsWith("[")) a = new org.json.JSONArray(t);
        else {
            org.json.JSONObject o = new org.json.JSONObject(t);
            a = o.optJSONArray("data");
            if (a == null) a = o.optJSONArray("models");
        }
        org.json.JSONArray out = new org.json.JSONArray();
        if (a == null) return out;
        // (a cap only against a runaway list: at 300 a service with many models, such as an Azure AI Foundry with its
        // whole catalogue or OpenRouter, lost the rest, and the agents' files were rewritten without them)
        for (int i = 0; i < a.length() && out.length() < 5000; i++) {
            org.json.JSONObject m = a.optJSONObject(i);
            String id = m == null ? "" : m.optString("id", "");
            if (id.isEmpty()) continue;
            if (aiml && !("openai/chat-completions".equals(m.optString("type"))
                    && has(m.optJSONArray("capabilities"), "tools"))) continue;
            // (AI/ML API keeps the name and context size under "info")
            org.json.JSONObject info = m.optJSONObject("info");
            String name = m.optString("display_name", m.optString("name", info != null ? info.optString("name", id) : id));
            long window = info == null ? 0 : info.optLong("contextLength", 0);
            for (String k : new String[]{"context_window", "context_length", "max_input_tokens", "max_context_length", "max_ctx"}) {
                if (window > 0) break;
                window = m.optLong(k, 0);
            }
            org.json.JSONObject effort = m.optJSONObject("effort");
            org.json.JSONArray levels = effort == null ? null : effort.optJSONArray("supported_levels");
            org.json.JSONObject o = new org.json.JSONObject().put("id", id).put("name", name.isEmpty() ? id : name)
                    .put("window", window).put("efforts", levels == null ? new org.json.JSONArray() : levels);
            // what it takes in and can call, and its price, where the service says (OpenRouter:
            // architecture.input_modalities and supported_parameters, AI/ML API: modalities.input)
            OpenRouterModels.readCapabilities(m, o);
            MayaAccountLogic.keepPrice(m, o); // what it costs, where the service says (account screen's own fields)
            out.put(o);
        }
        return out;
    }

    private static boolean has(org.json.JSONArray a, String s) {
        for (int i = 0; a != null && i < a.length(); i++) if (s.equals(a.optString(i))) return true;
        return false;
    }

    /** AI/ML API (aimlapi.com): its model list needs sorting out (see parseModels). */
    static boolean isAimlApi(String base) {
        String h = Uri.parse(base).getHost();
        return h != null && (h.equals("aimlapi.com") || h.endsWith(".aimlapi.com"));
    }

    /**
     * Does the relay change this request's body (see handle)? Then it needs all of it in memory; any other request's
     * body goes on to the service as it comes in, whatever its size.
     */
    static boolean rewrites(String rawPath) {
        String[] parts = rawPath.substring(PATH.length()).split("/", 3);
        Providers.P p = parts.length >= 2 ? Providers.find(parts[0]) : null;
        if (p == null || !"o".equals(parts[1])) return false;
        // a model on this phone: which one the engine runs comes from the chat (or, for no chat, the request itself)
        // (and a warm-up's, whose answer is cut short)
        if (OnPhone.ID.equals(p.id)) return McpServer.CALLER_CHAT.get() == null || Lite.WARM_ID.equals(McpServer.CALLER_CHAT.get());
        return parts.length == 3 && ("/" + parts[2]).startsWith("/responses") && !isOpenAi(p.openai);
    }

    /** rawPath: /llm/deepseek/a/v1/messages?beta=true. Already checked to carry Maya's token. */
    static void handle(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                       OutputStream out) throws Exception {
        handle(c, method, rawPath, headers, body, null, body.length, out);
    }

    /** As above; with body null, the request's body (length bytes) is still to be read, and goes on as it comes. */
    static void handle(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                       InputStream from, long length, OutputStream out) throws Exception {
        String[] ps = rawPath.substring(PATH.length()).split("/", 3);
        if (!OnPhone.ID.equals(ps[0])) {
            handle0(c, method, rawPath, headers, body, from, length, out);
            return;
        }
        try { // a model on this phone counts as answering from OnPhone.ensure until here: not stopped as idle meanwhile
            handle0(c, method, rawPath, headers, body, from, length, out);
        } finally {
            OnPhone.endIfBegun();
        }
    }

    /** The request with an answer of one token at most; null when it can't be read. */
    private static byte[] oneToken(byte[] body) {
        try {
            org.json.JSONObject o = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8));
            o.remove("max_completion_tokens");
            return o.put("max_tokens", 1).toString().getBytes(StandardCharsets.UTF_8);
        } catch (org.json.JSONException | RuntimeException e) {
            return null;
        }
    }

    private static void handle0(Context c, String method, String rawPath, Map<String, String> headers, byte[] body,
                                InputStream from, long length, OutputStream out) throws Exception {
        String[] parts = rawPath.substring(PATH.length()).split("/", 3);
        Providers.P p = parts.length >= 2 ? Providers.find(parts[0]) : null;
        boolean anthropic = parts.length >= 2 && "a".equals(parts[1]);
        String base = p == null ? "" : anthropic ? p.anthropic : "o".equals(parts[1]) ? p.openai : "";
        String key = p == null ? null : Secrets.get(c, Providers.secretName(p.id));
        if (p != null && p.off) { // the user switched this service off (on its screen): nothing goes to it
            if (body == null) drain(from, length);
            error(out, 403, "permission_error", p.name + " is switched off in Maya. Switch it on in Maya's Settings, "
                    + "under Agents and models, or pick another model for this chat.");
            return;
        }
        if (key == null || base.isEmpty()) {
            if (body == null) drain(from, length); // the caller reads the answer only once its request is through
            error(out, 401, "No key saved in Maya for this service. Add it in Maya's Settings, under Agents and models.");
            return;
        }
        String rest = parts.length == 3 ? "/" + parts[2] : "";
        if (OnPhone.ID.equals(p.id)) { // a model on this phone: Maya runs it, started now if need be
            String model = "";
            String chat = McpServer.CALLER_CHAT.get();
            Sessions.Session warm = Lite.warm; // (the warm-up's chat isn't in the list: see WarmUp)
            Sessions.Session ses = chat == null ? null
                    : warm != null && Lite.WARM_ID.equals(chat) ? warm : ChatHub.get(c).sessions.find(chat);
            String ref = ses == null ? "" : Models.effective(ses);
            if (OnPhone.ID.equals(Providers.idOf(ref))) model = Providers.model(ref);
            try {
                if (model.isEmpty() && body != null && body.length > 0) {
                    model = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8)).optString("model");
                }
            } catch (Exception ignored) {
            }
            String err = model.isEmpty() // (the chat moved to another model meanwhile: the engine may be stopped)
                    ? "This chat's model isn't one on this phone anymore. Send your message again."
                    : OnPhone.ensure(c, model);
            if (chat != null && Lite.WARM_ID.equals(chat)) {
                if (err == null && (warm == null || WarmUp.givingWay())) err = "The preload was stopped."; // (while the model loaded)
                // one word of an answer is all it may write: the run only makes the engine read the prompt, and has the
                // tools of a real chat in it, which the model must never get to call
                if (err == null) body = oneToken(body);
                if (err == null && body == null) err = "The preload's request couldn't be read.";
            }
            if (err != null) {
                if (body == null && from != null) drain(from, length); // the caller reads the answer only once its request is through
                error(out, 503, "api_error", err);
                return;
            }
        }
        if ("POST".equals(method) && generation(rest) && !OnPhone.ID.equals(p.id) && !local(base)) {
            hosted(c, p, anthropic, base, rest, key, headers, body, from, length, out);
            return;
        }
        // Codex sends MCP tools grouped as "namespace" tools, which only OpenAI's own API knows; other services
        // drop them and the model never sees the phone tools. Those get them as plain tools, and calls back as Codex
        // wants them (flat name → namespace + name).
        Map<String, String[]> flat = null;
        if (body != null && !anthropic && rest.startsWith("/responses") && !isOpenAi(base) && body.length > 0) {
            flat = new java.util.HashMap<>();
            byte[] b = flattenTools(body, flat);
            if (flat.isEmpty()) flat = null;
            else body = b;
        }
        HttpURLConnection con = connection(method, anthropic, base, rest, key, headers);
        con.setConnectTimeout(30_000);
        con.setReadTimeout((local(base) ? 15 : 10) * 60_000); // a local model can read for long (ChatHub waits as long)
        try {
            upload(con, body, from, length);
            int code = con.getResponseCode();
            head(c, p, code, con.getHeaderFields(), out);
            try (InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream()) {
                if (in != null && code >= 400) {
                    replyError(c, p, code, key, read(in), out);
                } else if (in != null && flat != null) {
                    String type = con.getContentType();
                    if (type != null && type.contains("json")) {
                        chunk(out, unflatten(read(in), flat).getBytes(StandardCharsets.UTF_8));
                    } else unflattenStream(in, out, flat);
                } else if (in != null) {
                    byte[] buf = new byte[16 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) chunk(out, buf, n);
                }
            }
            endChunks(out);
        } finally {
            con.disconnect();
        }
    }

    private static boolean generation(String rest) {
        String path = rest.split("\\?", 2)[0];
        return path.endsWith("/chat/completions") || path.endsWith("/responses") || path.endsWith("/messages");
    }

    private static boolean local(String base) {
        if (Providers.isLocal(base)) return true;
        String host = Uri.parse(base).getHost();
        if (host == null) return false;
        host = host.replace("[", "").replace("]", "").toLowerCase(Locale.ROOT);
        return "::1".equals(host) || "0:0:0:0:0:0:0:1".equals(host) || "::".equals(host)
                || host.endsWith(".localhost") || host.endsWith(".lan") || host.endsWith(".internal")
                || host.contains(":") && (host.startsWith("fc") || host.startsWith("fd") || host.startsWith("fe80:"));
    }

    private static void hosted(Context c, Providers.P p, boolean anthropic, String base, String rest, String key,
                               Map<String, String> headers, byte[] body, InputStream from, long length,
                               OutputStream out) throws Exception {
        String chat = McpServer.CALLER_CHAT.get(), token = McpServer.CALLER_RUN.get();
        if (token != null && !McpServer.takesEvent(chat, token)) {
            if (body == null) drain(from, length);
            error(out, 422, STEP_ENDED, "This Maya run has ended.");
            return;
        }
        Run run = token == null ? new Run(null) : runs.compute(chat, (id, old) -> {
            if (old != null && token.equals(old.token)) return old;
            if (old != null) old.stop();
            return new Run(token);
        });
        if (run.stopped || run.failure != null) {
            if (body == null) drain(from, length);
            error(out, 422, STEP_ENDED, run.failure != null ? run.failure : "This Maya run has ended.");
            return;
        }
        File spool = null;
        try {
            if (body == null && length <= IN_MEMORY) {
                body = new byte[(int) length];
                new java.io.DataInputStream(from).readFully(body);
            } else if (body == null) {
                // A large request already supported by the relay can still be replayed without holding it in RAM.
                spool = File.createTempFile("maya-relay-", ".body", c.getCacheDir());
                try (OutputStream file = new java.io.FileOutputStream(spool)) {
                    copy(from, file, length);
                }
            }
            Sessions.Session ses = chat == null ? null : ChatHub.get(c).sessions.find(chat);
            if (body != null && ses != null && "opencode".equals(ses.backend)) body = RelayStep.trimHistory(body);
            Map<String, String[]> flat = new java.util.HashMap<>();
            if (body != null && !anthropic && rest.startsWith("/responses") && !isOpenAi(base)) {
                body = flattenTools(body, flat);
            }
            hostedReply(c, p, anthropic, base, rest, key, headers, body, spool, length, out, chat, run, flat);
        } finally {
            if (spool != null) spool.delete();
        }
    }

    private static void hostedReply(Context c, Providers.P p, boolean anthropic, String base, String rest, String key,
                                    Map<String, String> headers, byte[] body, File spool, long length, OutputStream out,
                                    String chat, Run run, Map<String, String[]> flat) throws Exception {
        long size = body == null ? length : body.length;
        boolean responses = rest.split("\\?", 2)[0].endsWith("/responses");
        RelayStep step = new RelayStep();
        run.active.add(step);
        if (run.stopped || McpServer.over(run.token)) step.cancel();
        try {
            step.forward(new RelayStep.Request() {
                @Override public HttpURLConnection open() throws Exception {
                    if (McpServer.over(run.token) || run.stopped) throw new IOException("Maya run ended");
                    return connection("POST", anthropic, base, rest, key, headers);
                }

                @Override public void upload(HttpURLConnection con) throws Exception {
                    try (InputStream in = spool == null ? null : new java.io.FileInputStream(spool)) {
                        Relay.upload(con, body, in, size);
                    }
                }
            }, new RelayStep.Reply() {
                private int code;
                private boolean sse;
                private long sequence = -1;

                @Override public void start(int status, Map<String, List<String>> fields) throws Exception {
                    code = status;
                    for (Map.Entry<String, List<String>> field : fields.entrySet()) {
                        if ("content-type".equalsIgnoreCase(field.getKey())) {
                            for (String value : field.getValue()) sse |= value.toLowerCase(Locale.ROOT).startsWith("text/event-stream");
                        }
                    }
                    head(c, p, code, fields, out);
                }

                @Override public void data(byte[] bytes) throws Exception {
                    if (responses && sse) sequence = sequence(bytes, sequence);
                    if (code >= 400) replyError(c, p, code, key, new String(bytes, StandardCharsets.UTF_8), out);
                    else if (flat.isEmpty()) chunk(out, bytes);
                    else if (sse) unflattenStream(new java.io.ByteArrayInputStream(bytes), out, flat);
                    else chunk(out, unflatten(new String(bytes, StandardCharsets.UTF_8), flat).getBytes(StandardCharsets.UTF_8));
                }

                @Override public void end() throws Exception {
                    endChunks(out);
                }

                @Override public void fail(String message, boolean started) throws Exception {
                    if (run.stopped || McpServer.over(run.token)) return;
                    run.failure = message; // the agent's own retry cannot open another billable attempt in this run
                    Auto.relayAnswered(chat, p.id);
                    if (chat != null) ChatHub.get(c).relayFailed(chat, run.token, message);
                    if (!started) {
                        // A retryable gateway status would make the agent start its own retry loop.
                        error(out, 422, STEP_ENDED, message);
                    } else {
                        chunk(out, streamError(anthropic, responses, sequence + 1, message));
                        endChunks(out);
                    }
                }

                @Override public void attempt(int number) {
                    android.util.Log.i("MayaRelay", "time_ms=" + System.currentTimeMillis()
                            + " attempt=" + number + " bytes=" + size);
                }

                @Override public void slow(boolean answering) {
                    if (chat != null) ChatHub.get(c).relaySlow(chat, run.token, answering);
                }
            }, RelayStep.firstMs(size), 45_000, LiveProgress.FIRST_MS);
        } finally {
            run.active.remove(step);
        }
    }

    private static long sequence(byte[] event, long previous) {
        String frame = new String(event, StandardCharsets.UTF_8);
        int start = frame.indexOf("data:");
        if (start < 0) return previous;
        try {
            return new org.json.JSONObject(frame.substring(start + 5)).optLong("sequence_number", previous);
        } catch (org.json.JSONException ignored) {
            return previous;
        }
    }

    private static byte[] streamError(boolean anthropic, boolean responses, long sequence, String message) throws Exception {
        org.json.JSONObject event = new org.json.JSONObject();
        if (responses) {
            event.put("type", "error").put("code", STEP_ENDED).put("message", message)
                    .put("param", org.json.JSONObject.NULL).put("sequence_number", sequence);
        } else {
            org.json.JSONObject error = new org.json.JSONObject().put("type", "api_error").put("message", message);
            if (anthropic) event.put("type", "error");
            else error.put("code", STEP_ENDED);
            event.put("error", error);
        }
        return ((anthropic || responses ? "event: error\n" : "") + "data: " + event + "\n\n").getBytes(StandardCharsets.UTF_8);
    }

    private static HttpURLConnection connection(String method, boolean anthropic, String base, String rest,
                                                String key, Map<String, String> headers) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(trim(base) + rest).openConnection();
        con.setRequestMethod(method);
        con.setInstanceFollowRedirects(false);
        for (Map.Entry<String, String> h : headers.entrySet()) {
            String n = h.getKey();
            // the agent's stand-in token and the connection's own headers don't go on
            if (n.equals("authorization") || n.equals("x-api-key") || n.equals("host") || n.equals("content-length")
                    || n.equals("connection") || n.equals("transfer-encoding") || n.equals("accept-encoding")) continue;
            con.setRequestProperty(n, h.getValue());
        }
        if (xApiKey(anthropic, base)) con.setRequestProperty("x-api-key", key);
        else if (!key.isEmpty()) con.setRequestProperty("Authorization", "Bearer " + key); // a local server needs none
        return con;
    }

    private static void upload(HttpURLConnection con, byte[] body, InputStream from, long length) throws Exception {
        if (body != null && body.length > 0) {
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(body.length);
            try (OutputStream o = con.getOutputStream()) {
                o.write(body);
            } catch (IOException e) {
                if (con.getResponseCode() < 400) throw e;
            }
        } else if (body == null && length > 0) { // as it comes in: a chat's pictures make a request tens of MB
            con.setDoOutput(true);
            con.setFixedLengthStreamingMode(length);
            long left = length;
            try (OutputStream o = con.getOutputStream()) {
                byte[] buf = new byte[64 * 1024];
                while (left > 0) {
                    int n = from.read(buf, 0, (int) Math.min(buf.length, left));
                    if (n == -1) throw new java.io.IOException("unexpected end of body");
                    left -= n;
                    o.write(buf, 0, n);
                }
            } catch (java.io.IOException e) { // the service hung up early (it answers "too large" that way): its answer follows
                if (left > 0) drain(from, left);
            }
        }
    }

    private static void copy(InputStream in, OutputStream out, long length) throws IOException {
        byte[] buf = new byte[64 * 1024];
        while (length > 0) {
            int n = in.read(buf, 0, (int) Math.min(length, buf.length));
            if (n == -1) throw new IOException("unexpected end of body");
            out.write(buf, 0, n);
            length -= n;
        }
    }

    private static void head(Context c, Providers.P p, int code, Map<String, List<String>> fields,
                             OutputStream out) throws Exception {
        if (code >= 200 && code < 300 && Connections.isOpenRouter(p)) Connections.answered(c, p.id);
        // a service at its limit: Auto (issue #32) moves the chat on if the run then fails, until the time it gave
        // (any other answer after it means the agent's retry got through: only a run whose last answer was 429 counts)
        // (402: out of credits, as OpenRouter says it; no time given)
        if (code == 429 || code == 402) Auto.relayLimited(McpServer.CALLER_CHAT.get(), p.id, fields);
        // (502, 503, 529: the service or the model behind it overloaded right now: the message moves on, nothing marked)
        else if (code == 502 || code == 503 || code == 529) Auto.relayBusy(McpServer.CALLER_CHAT.get(), p.id);
        else Auto.relayAnswered(McpServer.CALLER_CHAT.get(), p.id);
        StringBuilder h = new StringBuilder("HTTP/1.1 ").append(code).append(" Relayed\r\n");
        for (Map.Entry<String, List<String>> e : fields.entrySet()) {
            String n = e.getKey();
            if (n == null) continue;
            String l = n.toLowerCase(Locale.ROOT);
            if (l.equals("content-length") || l.equals("content-encoding") || l.equals("transfer-encoding")
                    || l.equals("connection") || l.startsWith("x-android")) continue;
            for (String v : e.getValue()) h.append(n).append(": ").append(v).append("\r\n");
        }
        h.append("Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n");
        out.write(h.toString().getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void replyError(Context c, Providers.P p, int code, String key, String raw, OutputStream out) throws Exception {
        String plain = hideKey(raw, key), hinted = overflowHint(code, plain);
        if (!hinted.equals(plain)) shortRequests(c, p.id);
        chunk(out, hinted.getBytes(StandardCharsets.UTF_8));
    }

    private static void chunk(OutputStream out, byte[] data) throws IOException {
        chunk(out, data, data.length);
    }

    private static void chunk(OutputStream out, byte[] data, int n) throws IOException {
        if (n == 0) return;
        out.write((Integer.toHexString(n) + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(data, 0, n);
        out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    private static void endChunks(OutputStream out) throws IOException {
        out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    /** OpenAI's own API, which knows Codex's namespace tools. */
    static boolean isOpenAi(String base) {
        String h = Uri.parse(base).getHost();
        return h != null && (h.equals("api.openai.com") || h.endsWith(".openai.azure.com"));
    }

    /** A Codex request with its namespace tools (and earlier calls to them) made plain; flat: plain name → {namespace, name}. */
    static byte[] flattenTools(byte[] body, Map<String, String[]> flat) {
        try {
            org.json.JSONObject req = new org.json.JSONObject(new String(body, StandardCharsets.UTF_8));
            org.json.JSONArray tools = req.optJSONArray("tools");
            if (tools == null) return body;
            org.json.JSONArray out = new org.json.JSONArray();
            for (int i = 0; i < tools.length(); i++) {
                org.json.JSONObject t = tools.optJSONObject(i);
                if (t == null || !"namespace".equals(t.optString("type"))) {
                    out.put(t);
                    continue;
                }
                String ns = t.optString("name");
                org.json.JSONArray sub = t.optJSONArray("tools");
                for (int j = 0; sub != null && j < sub.length(); j++) {
                    org.json.JSONObject f = sub.optJSONObject(j);
                    if (f == null) continue;
                    String name = f.optString("name"), plain = plainName(ns, name);
                    flat.put(plain, new String[]{ns, name});
                    org.json.JSONObject g = new org.json.JSONObject(f.toString()).put("type", "function").put("name", plain);
                    g.remove("defer_loading");
                    out.put(g);
                }
            }
            if (flat.isEmpty()) return body;
            req.put("tools", out);
            org.json.JSONArray input = req.optJSONArray("input");
            for (int i = 0; input != null && i < input.length(); i++) {
                org.json.JSONObject it = input.optJSONObject(i);
                if (it != null && it.has("namespace") && it.optString("type").endsWith("_call")) {
                    it.put("name", plainName(it.optString("namespace"), it.optString("name")));
                    it.remove("namespace");
                }
            }
            return req.toString().getBytes(StandardCharsets.UTF_8);
        } catch (org.json.JSONException e) {
            return body; // not what Codex sends: passed on as it is
        }
    }

    /** mcp__phone + open_app → mcp__phone__open_app (Codex's apps already start their names with "_"). */
    private static String plainName(String ns, String name) {
        String n = name.startsWith("_") ? ns + name : ns + "__" + name;
        // OpenAI-style services take names of up to 64 characters
        return n.length() <= 64 ? n : n.substring(0, 55) + "_" + Integer.toHexString(n.hashCode() & 0xfffffff);
    }

    /** The reply's events, line by line, with each call to a flattened tool given back its namespace. */
    private static void unflattenStream(InputStream in, OutputStream out, Map<String, String[]> flat) throws Exception {
        java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        StringBuilder chunk = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) {
            if (line.startsWith("data:")) line = "data: " + unflatten(line.substring(5).trim(), flat);
            chunk.append(line).append('\n');
            if (line.isEmpty() || !r.ready()) { // an event ends: send it on now
                byte[] b = chunk.toString().getBytes(StandardCharsets.UTF_8);
                out.write((Integer.toHexString(b.length) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                out.write(b);
                out.write("\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
                chunk.setLength(0);
            }
        }
    }

    static String unflatten(String json, Map<String, String[]> flat) {
        if (!json.contains("_call\"") || !json.contains("\"name\"")) return json; // argument deltas carry no name
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            boolean[] changed = {false};
            fix(o.optJSONObject("item"), flat, changed);
            org.json.JSONObject resp = o.optJSONObject("response");
            org.json.JSONArray items = resp != null ? resp.optJSONArray("output") : o.optJSONArray("output");
            for (int i = 0; items != null && i < items.length(); i++) fix(items.optJSONObject(i), flat, changed);
            return changed[0] ? o.toString() : json;
        } catch (org.json.JSONException e) {
            return json;
        }
    }

    private static void fix(org.json.JSONObject item, Map<String, String[]> flat, boolean[] changed)
            throws org.json.JSONException {
        if (item == null || item.has("namespace")) return;
        String[] real = flat.get(item.optString("name"));
        if (real == null) return;
        item.put("namespace", real[0]).put("name", real[1]);
        changed[0] = true;
    }

    /**
     * An agent's request was larger than the relay passes on (and than the services take). The agent shows this to
     * the user as its own API error, so it says what helps.
     */
    static void tooLarge(OutputStream out, long size, int max) throws Exception {
        error(out, 413, "request_too_large", "This request is " + (size >> 20) + " MB; Maya has to rewrite requests to this "
                + "service and can do that up to " + (max >> 20) + " MB. A chat's pictures travel with every request: "
                + "use Compact now in the chat, or start a new chat.");
    }

    /** Reads n bytes and throws them away. */
    private static void drain(InputStream in, long n) {
        try {
            byte[] buf = new byte[64 * 1024];
            while (n > 0) {
                int r = in.read(buf, 0, (int) Math.min(buf.length, n));
                if (r == -1) return;
                n -= r;
            }
        } catch (java.io.IOException ignored) {
        }
    }

    private static void error(OutputStream out, int code, String message) throws Exception {
        error(out, code, "authentication_error", message);
    }

    private static void error(OutputStream out, int code, String type, String message) throws Exception {
        byte[] b = new org.json.JSONObject().put("type", "error").put("error", new org.json.JSONObject()
                .put("type", type).put("message", message)).toString().getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + " Error\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }
}
