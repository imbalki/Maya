package app.maya;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One hosted generation, including the boundary after which it may no longer be replayed. */
final class RelayStep {
    static final String NO_START = "The AI service sent no answer after three attempts.";
    static final String INTERRUPTED = "The AI service stopped sending the rest of its answer.";
    private static final int ATTEMPTS = 3;
    private static final int PREFIX_LIMIT = 512 * 1024;

    interface Request {
        HttpURLConnection open() throws Exception;
        void upload(HttpURLConnection connection) throws Exception;
    }

    interface Reply {
        void start(int code, Map<String, List<String>> headers) throws Exception;
        void data(byte[] bytes) throws Exception;
        void end() throws Exception;
        void fail(String message, boolean started) throws Exception;
        void attempt(int number);
        void slow(boolean answering);
    }

    private volatile boolean cancelled;
    private volatile long lastAnswerAt = System.nanoTime();

    boolean quietFor(long ms) {
        return elapsed(lastAnswerAt) >= ms;
    }

    void cancel() {
        cancelled = true;
    }

    static int firstMs(long requestBytes) {
        return requestBytes < 256 * 1024 ? 12_000 : requestBytes < 1024 * 1024 ? 14_000 : 16_000;
    }

    /** The model produced events after a relay failure: it is still answering, not quiet. */
    static boolean producedAfterFailure(long failedAt, long lastEventAt) {
        return failedAt > 0 && lastEventAt > failedAt;
    }

    private static long elapsed(long since) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - since);
    }

    /** The writer of the downstream HTTP response is always the caller, never a timed-out reader. */
    void forward(Request request, Reply reply, int firstMs, int idleMs, long slowMs) throws Exception {
        boolean warned = false;
        for (int number = 1; number <= ATTEMPTS && !cancelled; number++) {
            long usefulAt = System.nanoTime();
            // Some models think without showing anything for a while: the last try gives them that time.
            int startMs = number == ATTEMPTS ? Math.max(firstMs, idleMs) : firstMs;
            boolean committed = false, finished = false;
            List<byte[]> prefix = new ArrayList<>();
            int prefixSize = 0;
            reply.attempt(number);
            try (Attempt attempt = new Attempt(request, startMs, idleMs)) {
                Part head = null;
                while (!cancelled) {
                    Part part = attempt.parts.poll();
                    long observed = part == null ? System.nanoTime() : part.at;
                    long quiet = TimeUnit.NANOSECONDS.toMillis(observed - usefulAt);
                    if (quiet >= (committed ? idleMs : startMs)) {
                        if (committed) {
                            if (finished || head.code < 200 || head.code >= 300) reply.end();
                            else reply.fail(INTERRUPTED, true);
                            return;
                        }
                        break;
                    }
                    if (!warned && !finished && quietFor(slowMs) && (committed || number > 1)
                            && (head == null || head.code >= 200 && head.code < 300)) {
                        warned = true;
                        reply.slow(committed);
                    }
                    if (part == null) part = attempt.parts.poll(Math.min(100, (committed ? idleMs : startMs) - quiet),
                            TimeUnit.MILLISECONDS);
                    if (part == null) continue;
                    if (cancelled) return;
                    if (part.kind == Kind.HEAD) {
                        head = part;
                        if (head.code < 200 || head.code >= 300) {
                            reply.start(head.code, head.headers);
                            committed = true;
                            usefulAt = part.at;
                        }
                    } else if (part.kind == Kind.PLAIN) {
                        if (!committed) reply.start(head.code, head.headers);
                        reply.data(part.bytes);
                        reply.end();
                        return;
                    } else if (part.kind == Kind.CLOSED || part.kind == Kind.BROKEN) {
                        if (committed) {
                            if (finished || head.code < 200 || head.code >= 300) reply.end();
                            else reply.fail(INTERRUPTED, true);
                            return;
                        }
                        break;
                    } else if (part.kind == Kind.ANSWER || part.kind == Kind.ANSWER_FINISH
                            || part.kind == Kind.ANSWER_END || part.kind == Kind.ERROR || committed) {
                        if (!committed) {
                            reply.start(head.code, head.headers);
                            committed = true;
                            for (byte[] bytes : prefix) reply.data(bytes);
                            prefix.clear();
                        }
                        reply.data(part.bytes);
                        if (part.kind == Kind.ANSWER || part.kind == Kind.ANSWER_FINISH || part.kind == Kind.ANSWER_END) {
                            lastAnswerAt = usefulAt = part.at;
                        }
                        if (part.kind == Kind.FINISH || part.kind == Kind.ANSWER_FINISH) finished = true;
                        if (part.kind == Kind.END || part.kind == Kind.ANSWER_END || part.kind == Kind.ERROR) {
                            reply.end();
                            return;
                        }
                    } else if (part.kind == Kind.METADATA || part.kind == Kind.FINISH) {
                        prefixSize += part.bytes.length;
                        if (prefixSize > PREFIX_LIMIT) break;
                        prefix.add(part.bytes);
                    } else if (part.kind == Kind.END) {
                        break; // a complete but empty answer
                    }
                }
            }
        }
        if (!cancelled) reply.fail(NO_START, false);
    }

    private enum Kind { HEAD, PLAIN, METADATA, ANSWER, ANSWER_FINISH, ANSWER_END, FINISH, END, ERROR, CLOSED, BROKEN }

    private static final class Part {
        final Kind kind;
        final long at = System.nanoTime();
        final byte[] bytes;
        final int code;
        final Map<String, List<String>> headers;

        Part(Kind kind, byte[] bytes, int code, Map<String, List<String>> headers) {
            this.kind = kind;
            this.bytes = bytes;
            this.code = code;
            this.headers = headers;
        }

        Part(Kind kind, byte[] bytes) {
            this(kind, bytes, 0, null);
        }
    }

    private static final class Attempt implements AutoCloseable {
        final ArrayBlockingQueue<Part> parts = new ArrayBlockingQueue<>(8);
        private final Thread reader;
        private volatile HttpURLConnection connection;
        private volatile boolean abandoned;

        Attempt(Request request, int firstMs, int idleMs) {
            reader = new Thread(() -> read(request, firstMs, idleMs), "maya-relay-reader");
            reader.setDaemon(true);
            reader.start();
        }

        private void read(Request request, int firstMs, int idleMs) {
            try {
                HttpURLConnection con = request.open();
                connection = con;
                if (abandoned) return;
                con.setConnectTimeout(firstMs);
                con.setReadTimeout(Math.max(firstMs, idleMs));
                request.upload(con);
                int code = con.getResponseCode();
                Map<String, List<String>> headers = con.getHeaderFields();
                parts.put(new Part(Kind.HEAD, null, code, headers));
                String type = con.getContentType();
                InputStream body = code >= 400 ? con.getErrorStream() : con.getInputStream();
                if (body != null && code >= 200 && code < 300 && type != null
                        && type.toLowerCase(Locale.ROOT).startsWith("text/event-stream")) {
                    readEvents(body);
                } else {
                    byte[] bytes = readBody(body, code >= 400 ? 4 << 20 : Integer.MAX_VALUE);
                    if (code < 200 || code >= 300 || plainAnswer(bytes)) {
                        parts.put(new Part(Kind.PLAIN, bytes));
                    }
                }
                parts.put(new Part(Kind.CLOSED, null));
            } catch (Exception e) {
                if (!abandoned) {
                    try {
                        parts.put(new Part(Kind.BROKEN, null));
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                }
            } finally {
                if (connection != null) connection.disconnect();
            }
        }

        private void readEvents(InputStream body) throws Exception {
            BufferedReader in = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8));
            StringBuilder frame = new StringBuilder(), data = new StringBuilder();
            for (String line; (line = in.readLine()) != null; ) {
                if (abandoned) return;
                if (line.startsWith(":")) continue; // SSE keepalives have no model output
                if (!line.isEmpty()) {
                    frame.append(line).append('\n');
                    if (line.startsWith("data:")) data.append(line.substring(5)).append('\n');
                } else if (frame.length() > 0) {
                    Kind kind = eventKind(data.toString().trim());
                    parts.put(new Part(kind, frame.append('\n').toString().getBytes(StandardCharsets.UTF_8)));
                    frame.setLength(0);
                    data.setLength(0);
                    if (kind == Kind.ERROR) return;
                }
            }
        }

        @Override public void close() {
            abandoned = true;
            if (!reader.isAlive()) return;
            reader.interrupt();
            HttpURLConnection con = connection;
            if (con != null) {
                // Some HTTP implementations block disconnect behind an in-flight read. Its socket timeout still
                // bounds that read, and this cancelled reader can no longer deliver anything downstream.
                Thread closer = new Thread(con::disconnect, "maya-relay-close");
                closer.setDaemon(true);
                closer.start();
            }
        }
    }

    private static byte[] readBody(InputStream in, int limit) throws IOException {
        if (in == null) return new byte[0];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        try (InputStream body = in) {
            int n;
            while (out.size() < limit && (n = body.read(buffer, 0, Math.min(buffer.length, limit - out.size()))) != -1) {
                out.write(buffer, 0, n);
            }
        }
        return out.toByteArray();
    }

    private static Kind eventKind(String data) {
        if ("[DONE]".equals(data)) return Kind.END;
        try {
            JSONObject o = new JSONObject(data);
            String type = o.optString("type");
            if (!o.isNull("error") || "error".equals(type) || "response.failed".equals(type)) return Kind.ERROR;
            if ("message_stop".equals(type)) return Kind.END;
            if ("response.completed".equals(type) || "response.incomplete".equals(type)) {
                JSONObject response = o.optJSONObject("response");
                return response != null && blocksAnswer(response.optJSONArray("output")) ? Kind.ANSWER_END : Kind.END;
            }
            JSONObject delta = o.optJSONObject("delta");
            if ("message_delta".equals(type) && delta != null && !delta.isNull("stop_reason")) return Kind.FINISH;
            if ("content_block_start".equals(type) && piece(o.optJSONObject("content_block"))
                    || "content_block_delta".equals(type) && piece(delta)
                    || "response.output_item.added".equals(type) && piece(o.optJSONObject("item"))
                    || type.startsWith("response.") && type.endsWith(".delta") && nonempty(o, "delta")
                    && (type.contains("text") || type.contains("reasoning") || type.contains("arguments")
                            || type.contains("custom_tool_call"))) {
                return Kind.ANSWER;
            }
            JSONArray choices = o.optJSONArray("choices");
            boolean answered = false, finished = false;
            for (int i = 0; choices != null && i < choices.length(); i++) {
                JSONObject choice = choices.optJSONObject(i);
                if (choice == null) continue;
                answered |= piece(choice.optJSONObject("delta")) || piece(choice.optJSONObject("message"));
                // OpenAI-compatible streams can send a separate usage frame before [DONE].
                finished |= !choice.isNull("finish_reason");
            }
            if (answered) return finished ? Kind.ANSWER_FINISH : Kind.ANSWER;
            return finished ? Kind.FINISH : Kind.METADATA;
        } catch (JSONException e) {
            return Kind.METADATA;
        }
    }

    private static boolean nonempty(JSONObject o, String key) {
        Object value = o.opt(key);
        return value instanceof String && !((String) value).trim().isEmpty();
    }

    private static boolean piece(JSONObject o) {
        if (o == null) return false;
        for (String k : new String[]{"text", "content", "thinking", "reasoning", "reasoning_content", "refusal", "partial_json"}) {
            if (nonempty(o, k)) return true;
        }
        JSONArray calls = o.optJSONArray("tool_calls");
        for (int i = 0; calls != null && i < calls.length(); i++) {
            JSONObject call = calls.optJSONObject(i);
            if (call != null && (nonempty(call, "id") || function(call.optJSONObject("function")))) return true;
        }
        JSONArray reasoning = o.optJSONArray("reasoning_details");
        for (int i = 0; reasoning != null && i < reasoning.length(); i++) {
            JSONObject detail = reasoning.optJSONObject(i);
            if (detail != null && (nonempty(detail, "text") || nonempty(detail, "summary") || nonempty(detail, "data"))) return true;
        }
        String type = o.optString("type");
        return function(o.optJSONObject("function_call")) || ("tool_use".equals(type) || "function_call".equals(type)
                || "custom_tool_call".equals(type) || "mcp_call".equals(type)) && (nonempty(o, "name") || nonempty(o, "id"));
    }

    private static boolean function(JSONObject f) {
        return f != null && (nonempty(f, "name") || nonempty(f, "arguments"));
    }

    private static boolean plainAnswer(byte[] bytes) {
        try {
            JSONObject o = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            Kind kind = eventKind(o.toString());
            return kind == Kind.ERROR || kind == Kind.ANSWER || kind == Kind.ANSWER_FINISH
                    || blocksAnswer(o.optJSONArray("content")) || blocksAnswer(o.optJSONArray("output"));
        } catch (JSONException e) {
            return false;
        }
    }

    private static boolean blocksAnswer(JSONArray blocks) {
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (piece(block) || block != null && blocksAnswer(block.optJSONArray("content"))) return true;
        }
        return false;
    }

    private static final int TRIM_TURNS = 4, KEEP_RESULTS = 3, LARGE_RESULT = 2_000;
    private static final String TOOL_MEDIA = "Attached media from tool result:";
    private static final Pattern LINK = Pattern.compile("https?://[^\\s<>\\\"')\\]]{1,250}");
    private static final Pattern PRICE = Pattern.compile(
            "(?iu)(?:[$€£₹]|\\brs\\b\\.?|\\b(?:inr|usd|eur|gbp)\\b)\\s*\\d[\\d,.]*");

    private static final class Call {
        final String name, kind, target;

        Call(String name, JSONObject args) {
            this.name = name;
            String tool = name.toLowerCase(Locale.ROOT).replaceFirst("^(?:mcp__phone__|phone_)", "");
            switch (tool) {
                case "read_screen": case "tap": case "swipe": case "scroll": case "press": case "type_text":
                    kind = "screen";
                    break;
                case "screenshot":
                    kind = "screenshot";
                    break;
                case "websearch": case "web_search": case "search_web":
                    kind = "search";
                    break;
                case "webfetch": case "web_fetch": case "read_page": case "read_shop_page":
                    kind = "page";
                    break;
                default:
                    kind = "";
            }
            target = args == null ? "" : args.optString("url", args.optString("query", args.optString("screen")));
        }
    }

    private static final class ToolResult {
        final Call call;
        final JSONObject result;
        final int index;
        boolean trim;

        ToolResult(Call call, JSONObject result, int index) {
            this.call = call;
            this.result = result;
            this.index = index;
        }
    }

    /** Rewrite only OpenCode's outbound tool results, using fixed four-user-turn boundaries for cache reuse. */
    static byte[] trimHistory(byte[] body) {
        try {
            JSONObject root = new JSONObject(new String(body, StandardCharsets.UTF_8));
            JSONArray messages = root.optJSONArray("messages");
            if (messages == null) return body;
            List<Integer> turns = new ArrayList<>();
            List<ToolResult> results = new ArrayList<>();
            Map<String, Call> calls = new HashMap<>();
            Map<JSONObject, List<ToolResult>> media = new HashMap<>();
            List<ToolResult> group = new ArrayList<>();
            for (int i = 0; i < messages.length(); i++) {
                JSONObject m = messages.getJSONObject(i);
                String role = m.optString("role");
                JSONArray blocks = m.optJSONArray("content");
                if ("tool".equals(role)) {
                    ToolResult result = new ToolResult(calls.remove(m.optString("tool_call_id")), m, i);
                    group.add(result);
                    results.add(result);
                    continue;
                }
                if ("user".equals(role) && toolMedia(blocks) && !group.isEmpty()) {
                    media.put(m, new ArrayList<>(group));
                    group.clear();
                    continue;
                }
                group.clear();
                if ("user".equals(role)) {
                    boolean user = blocks == null;
                    for (int b = 0; blocks != null && b < blocks.length(); b++) {
                        JSONObject block = blocks.getJSONObject(b);
                        if ("tool_result".equals(block.optString("type"))) {
                            results.add(new ToolResult(calls.remove(block.optString("tool_use_id")), block, i));
                        } else {
                            user = true;
                        }
                    }
                    if (user) turns.add(i);
                } else if ("assistant".equals(role)) {
                    rememberCalls(m.optJSONArray("tool_calls"), calls);
                    rememberCalls(blocks, calls);
                }
            }
            if (turns.size() <= TRIM_TURNS) return body;
            int cutoff = turns.get((turns.size() - 1) / TRIM_TURNS * TRIM_TURNS);
            Map<String, Integer> kept = new HashMap<>();
            boolean changed = false;
            for (int i = results.size() - 1; i >= 0; i--) {
                ToolResult r = results.get(i);
                if (r.index >= cutoff || r.call == null || r.call.kind.isEmpty()) continue;
                int count = kept.getOrDefault(r.call.kind, 0) + 1;
                kept.put(r.call.kind, count);
                if (count <= KEEP_RESULTS) continue;
                String content = r.result.optString("content");
                // User notes passed through a tool are part of the conversation too.
                if (content.contains("[MAYA_USER_UPDATE")) continue;
                r.trim = true;
                if (content.length() >= LARGE_RESULT || containsMedia(r.result.optJSONArray("content"))) {
                    r.result.put("content", trimmed(r.call, content));
                    changed = true;
                }
            }
            for (Map.Entry<JSONObject, List<ToolResult>> entry : media.entrySet()) {
                boolean old = true;
                for (ToolResult r : entry.getValue()) old &= r.trim;
                if (old) {
                    entry.getKey().put("content", trimmed(entry.getValue().get(0).call, ""));
                    changed = true;
                }
            }
            return changed ? root.toString().getBytes(StandardCharsets.UTF_8) : body;
        } catch (JSONException e) {
            return body;
        }
    }

    private static void rememberCalls(JSONArray blocks, Map<String, Call> calls) throws JSONException {
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.getJSONObject(i), fn = block.optJSONObject("function");
            String id = block.optString("id");
            if (id.isEmpty()) continue;
            if (fn != null) {
                JSONObject args = null;
                try {
                    args = new JSONObject(fn.optString("arguments"));
                } catch (JSONException ignored) {
                    // Some providers allow tool calls with arguments serialized as partial JSON.
                }
                calls.put(id, new Call(fn.optString("name"), args));
            } else if ("tool_use".equals(block.optString("type"))) {
                calls.put(id, new Call(block.optString("name"), block.optJSONObject("input")));
            }
        }
    }

    private static boolean containsMedia(JSONArray blocks) {
        for (int i = 0; blocks != null && i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block != null && image(block)) return true;
        }
        return false;
    }

    private static boolean image(JSONObject block) {
        String type = block.optString("type");
        return "image_url".equals(type) || "image".equals(type) || "input_image".equals(type);
    }

    private static boolean toolMedia(JSONArray blocks) {
        if (blocks == null || blocks.length() < 2 || blocks.optJSONObject(0) == null
                || !TOOL_MEDIA.equals(blocks.optJSONObject(0).optString("text").trim())) return false;
        for (int i = 1; i < blocks.length(); i++) {
            JSONObject block = blocks.optJSONObject(i);
            if (block == null || !image(block)) return false;
        }
        return true;
    }

    private static String trimmed(Call call, String content) {
        String target = oneLine(call.target, 180);
        StringBuilder text = new StringBuilder(call.name).append(" (").append(call.kind);
        if (!target.isEmpty()) text.append(": ").append(target);
        text.append("): trimmed, read again if needed.");
        if ("page".equals(call.kind) || "search".equals(call.kind)) {
            java.util.Set<String> excerpts = new java.util.LinkedHashSet<>(), urls = new java.util.LinkedHashSet<>();
            Matcher prices = PRICE.matcher(content);
            while (excerpts.size() < 3 && prices.find()) {
                int start = Math.max(0, prices.start() - 40), end = Math.min(content.length(), prices.end() + 32);
                excerpts.add(oneLine(content.substring(start, end), 110));
            }
            Matcher links = LINK.matcher(content);
            while (urls.size() < 3 && links.find()) urls.add(links.group());
            for (String excerpt : excerpts) text.append(" Price excerpt: ").append(excerpt);
            for (String url : urls) text.append(' ').append(url);
        }
        return text.toString();
    }

    private static String oneLine(String s, int limit) {
        return s.substring(0, Math.min(limit, s.length())).replaceAll("\\s+", " ").trim();
    }
}
