package app.maya;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * E2: Maya's free-AI-by-default rules for OpenCode.
 *
 * <p>Core rules (pure Java, JVM-tested in FreeModelsTest):
 * <ul>
 *   <li>A new user with no account runs on OpenCode's approved free models in priority order:
 *       DeepSeek V4.1 Flash Free, then Hy4 Flash Free.</li>
 *   <li>Exact model ids are matched against the live OpenCode catalogue (never guessed).</li>
 *   <li>A free model is approved only if it is under {@code opencode/}, costs 0, sees pictures,
 *       uses tools, and does not keep what is sent. Every other free model counts as
 *       "may keep what you send" and requires explicit user consent before running.</li>
 *   <li>Every OpenCode run MUST pass an explicit model name. If no model can be named, the run
 *       refuses cleanly rather than letting OpenCode choose a potentially paid model.</li>
 *   <li>A user's own chosen model or paid account is never silently switched to another model.</li>
 *   <li>Failure handling distinguishes no internet, busy (try another approved free model),
 *       used up (stop and offer Try later / Use my own account), gone (move to another approved
 *       free model), retention-only models left (ask first), and nothing left (stop and offer
 *       Try later / Use my own account). Retries are strictly capped.</li>
 * </ul>
 *
 * <p>No keys, tokens, emails or personal data are stored or logged here.
 */
final class FreeModels {
    private FreeModels() {
    }

    /** Hard cap on automatic free-model switches for a single user request (prevents retry loops). */
    static final int MAX_FREE_SWITCHES = 3;
    /**
     * Maximum age before a cached OpenCode catalogue is considered stale and must be refreshed before
     * starting a free default run. 24 hours avoids blocking every message on the network while catching
     * newly priced or removed free models daily.
     */
    static final long CATALOGUE_MAX_AGE_MS = 24 * 60 * 60 * 1000L;
    /** Proactive refresh threshold (12 hours) so the list is refreshed early before it turns stale. */
    static final long CATALOGUE_PROACTIVE_AGE_MS = 12 * 60 * 60 * 1000L;
    /** Public OpenCode / models.dev catalogue URL used to refresh prices when OpenCode's cache is missing or old. */
    static final String CATALOGUE_URL = "https://models.dev/api.json";
    /** Hard cap on catalogue download body size (25 MB) and total download duration (30 s). */
    private static final int MAX_CATALOGUE_BYTES = 25 * 1024 * 1024;
    private static final long CATALOGUE_FETCH_TIMEOUT_MS = 30_000L;
    private static final long LIMITED_MS = Limits.HOUR;
    private static final String PREFS = "maya_free_models";
    private static final String KEY_ALLOW_RETENTION = "allow_data_retention_free";

    // ------------------------------------------------------------------ approved list (single place)

    /** One explicitly approved free model, matched by EXACT model id only (never by word similarity). */
    static final class ApprovedEntry {
        final String exactId;
        final String label;
        final String verifiedDate;
        final String retentionSource;

        ApprovedEntry(String exactId, String label, String verifiedDate, String retentionSource) {
            this.exactId = safe(exactId);
            this.label = safe(label);
            this.verifiedDate = safe(verifiedDate);
            this.retentionSource = safe(retentionSource);
        }
    }

    /**
     * Approved free models in priority order (plan.md section 7), verified against OpenCode's public
     * catalogue (https://models.dev/api.json) and docs (https://opencode.ai/docs/zen/) on 2026-12-25:
     * 1. {@code opencode/deepseek-v4.1-flash-free} ("DeepSeek V4.1 Flash 1214 Free", cost 0/0,
     *    attachment=true, modalities.input=["text","image"], tool_call=true)
     * 2. {@code opencode/hy4-flash-free} ("Hy4.1 flash Free", cost 0/0,
     *    attachment=true, modalities.input=["text","image"], tool_call=true)
     *
     * <p>Retention rule: models.dev/api.json does not include a retention field. For these EXACT two
     * model ids alone, a missing retention field may rely on OpenCode's published statement on
     * https://opencode.ai/docs/zen/ (read 2026-12-25): "Our providers follow a zero-retention policy
     * and do not use your data for model training", with neither model in the listed exceptions
     * (Big Pickle, Muse Ember 1.1 / Free, Tidepool Alpha Free, Iceman Free, Flint 1.1 Free,
     * Nemotron 3.5 Lightning Free). If the live catalogue ever explicitly marks either model as
     * keeping data, it is demoted immediately. Every other model id counts as "may keep what you send"
     * unless explicitly marked zero-retention in the live catalogue.
     */
    static final List<ApprovedEntry> APPROVED_ORDER = Collections.unmodifiableList(Arrays.asList(
            new ApprovedEntry("opencode/deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free",
                    "2026-12-25", "https://opencode.ai/docs/zen/"),
            new ApprovedEntry("opencode/hy4-flash-free", "Hy4 Flash Free",
                    "2026-12-25", "https://opencode.ai/docs/zen/")
    ));

    // ------------------------------------------------------------------ value objects

    /** Metadata for one model read from OpenCode's live catalogue (models.json). */
    static final class CatalogEntry {
        final String id;
        final String name;
        final boolean free;
        final boolean seesImages;
        final boolean usesTools;
        final boolean retentionKnown;
        final boolean keepsData;
        /** Listed cost per million tokens, context size and release field when the catalogue has them. */
        final boolean hasPrice;
        final double priceIn;
        final double priceOut;
        final long context;
        final String released;

        CatalogEntry(String id, String name, boolean free, boolean seesImages, boolean usesTools,
                     boolean retentionKnown, boolean keepsData) {
            this(id, name, free, seesImages, usesTools, retentionKnown, keepsData, false, 0, 0, 0, "");
        }

        CatalogEntry(String id, String name, boolean free, boolean seesImages, boolean usesTools,
                     boolean retentionKnown, boolean keepsData, boolean hasPrice,
                     double priceIn, double priceOut, long context, String released) {
            this.id = safe(id);
            this.name = safe(name).isEmpty() ? safe(id) : safe(name);
            this.free = free;
            this.seesImages = seesImages;
            this.usesTools = usesTools;
            this.retentionKnown = retentionKnown;
            this.keepsData = keepsData;
            this.hasPrice = hasPrice;
            this.priceIn = priceIn;
            this.priceOut = priceOut;
            this.context = Math.max(0L, context);
            this.released = released == null ? "" : released;
        }
    }

    /** Trust state of OpenCode's cached model catalogue. */
    enum CatalogState {
        VERIFIED_FRESH,
        STALE,
        MISSING_OR_UNREADABLE
    }

    /** Immutable snapshot pairing catalogue entries with their freshness/trust state. */
    static final class CatalogSnapshot {
        final CatalogState state;
        final List<CatalogEntry> entries;
        final long checkedAtMs;

        CatalogSnapshot(CatalogState state, List<CatalogEntry> entries, long checkedAtMs) {
            this.state = state == null ? CatalogState.MISSING_OR_UNREADABLE : state;
            this.entries = entries == null ? Collections.<CatalogEntry>emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(entries));
            this.checkedAtMs = checkedAtMs;
        }

        boolean trusted() {
            return state == CatalogState.VERIFIED_FRESH && !entries.isEmpty();
        }
    }

    static CatalogState classifyCatalog(boolean fileExists, boolean readable, boolean parseOk,
                                        int entryCount, long checkedAtMs, long nowMs, long maxAgeMs) {
        if (!fileExists || !readable || !parseOk || entryCount <= 0) {
            return CatalogState.MISSING_OR_UNREADABLE;
        }
        if (checkedAtMs <= 0 || nowMs - checkedAtMs > maxAgeMs) {
            return CatalogState.STALE;
        }
        return CatalogState.VERIFIED_FRESH;
    }

    enum StopKind {
        NONE,
        LIST_UNAVAILABLE,
        NO_APPROVED_MODEL,
        ASK_DATA_RETENTION,
        ALL_USED_UP,
        NOTHING_LEFT
    }

    /** Result of choosing which model an OpenCode run must use. */
    static final class Selection {
        final String model;
        final boolean isUserChoice;
        final boolean approved;
        final boolean mayKeepData;
        final StopKind stopKind;
        final String reason;

        Selection(String model, boolean isUserChoice, boolean approved, boolean mayKeepData,
                  StopKind stopKind, String reason) {
            this.model = model == null || model.trim().isEmpty() ? null : model.trim();
            this.isUserChoice = isUserChoice;
            this.approved = approved;
            this.mayKeepData = mayKeepData;
            this.stopKind = stopKind == null ? StopKind.NONE : stopKind;
            this.reason = safe(reason);
        }

        boolean allowed() {
            return model != null && !model.isEmpty();
        }
    }

    enum FailureKind {
        NO_INTERNET,
        BUSY,
        USED_UP,
        GONE,
        OTHER
    }

    enum FailureAction {
        SHOW_NO_INTERNET,
        SWITCH_FREE,
        STOP_AFTER_ACTION,
        ASK_DATA_RETENTION,
        OFFER_LATER_OR_ACCOUNT,
        SHOW_ERROR
    }

    static final class FailureDecision {
        final FailureKind kind;
        final FailureAction action;
        final String nextModel;
        final boolean nextMayKeepData;
        final String message;
        final boolean markLimited;
        final boolean markUnavailable;
        /** When a used-up free model is back (wall clock ms), or 0 when not known. */
        final long resetAt;

        FailureDecision(FailureKind kind, FailureAction action, String nextModel,
                        boolean nextMayKeepData, String message, boolean markLimited,
                        boolean markUnavailable) {
            this(kind, action, nextModel, nextMayKeepData, message, markLimited, markUnavailable, 0L);
        }

        FailureDecision(FailureKind kind, FailureAction action, String nextModel,
                        boolean nextMayKeepData, String message, boolean markLimited,
                        boolean markUnavailable, long resetAt) {
            this.kind = kind == null ? FailureKind.OTHER : kind;
            this.action = action == null ? FailureAction.SHOW_ERROR : action;
            this.nextModel = nextModel == null || nextModel.trim().isEmpty() ? null : nextModel.trim();
            this.nextMayKeepData = nextMayKeepData;
            this.message = safe(message);
            this.markLimited = markLimited;
            this.markUnavailable = markUnavailable;
            this.resetAt = Math.max(0L, resetAt);
        }
    }

    // ------------------------------------------------------------------ pure catalogue parsing

    /**
     * Parses OpenCode's {@code ~/.cache/opencode/models.json} into {@link CatalogEntry} items using
     * a pure-Java JSON reader (works identically on Android and JVM unit tests).
     * Fails closed: missing cost, image, or tool metadata stays {@code false}.
     */
    @SuppressWarnings("unchecked")
    static List<CatalogEntry> parseCatalogueJson(String json) {
        if (json == null || json.trim().isEmpty()) return Collections.emptyList();
        List<CatalogEntry> out = new ArrayList<>();
        try {
            Map<String, Object> models = parseOpenCodeModelsObject(json);
            if (models == null) return Collections.emptyList();
            for (Map.Entry<String, Object> row : models.entrySet()) {
                String rawId = row.getKey();
                if (rawId == null || rawId.trim().isEmpty()) continue;
                Map<String, Object> m = asMap(row.getValue());
                if (m == null) continue;
                String fullId = rawId.startsWith("opencode/") ? rawId : "opencode/" + rawId;
                String name = m.get("name") instanceof String ? (String) m.get("name") : rawId;

                boolean free = false;
                Double listedIn = null, listedOut = null;
                Map<String, Object> cost = asMap(m.get("cost"));
                if (cost != null) {
                    Double in = asDouble(cost.get("input"));
                    Double outCost = asDouble(cost.get("output"));
                    listedIn = in;
                    listedOut = outCost;
                    free = in != null && outCost != null && in == 0.0 && outCost == 0.0;
                }

                boolean seesImages = Boolean.TRUE.equals(m.get("attachment"));
                Map<String, Object> modalities = asMap(m.get("modalities"));
                List<Object> inputs = modalities == null ? null : asList(modalities.get("input"));
                if (!seesImages && inputs != null) {
                    for (Object item : inputs) {
                        if (item instanceof String && "image".equalsIgnoreCase((String) item)) {
                            seesImages = true;
                            break;
                        }
                    }
                }

                boolean usesTools = Boolean.TRUE.equals(m.get("tool_call"));
                if (!usesTools) {
                    Map<String, Object> caps = asMap(m.get("capabilities"));
                    if (caps != null) usesTools = Boolean.TRUE.equals(caps.get("tools"));
                }

                boolean retentionKnown = false;
                boolean keepsData = false;
                if (m.get("zero_data_retention") instanceof Boolean) {
                    retentionKnown = true;
                    keepsData = !((Boolean) m.get("zero_data_retention"));
                } else if (m.get("no_retention") instanceof Boolean) {
                    retentionKnown = true;
                    keepsData = !((Boolean) m.get("no_retention"));
                } else if (m.get("keeps_data") instanceof Boolean) {
                    retentionKnown = true;
                    keepsData = (Boolean) m.get("keeps_data");
                } else if (m.containsKey("data_retention") && m.get("data_retention") != null) {
                    retentionKnown = true;
                    Object v = m.get("data_retention");
                    keepsData = v instanceof Boolean ? (Boolean) v : !"none".equalsIgnoreCase(String.valueOf(v));
                } else if (m.get("training") instanceof Boolean) {
                    retentionKnown = true;
                    keepsData = (Boolean) m.get("training");
                }

                long context = 0;
                Map<String, Object> limit = asMap(m.get("limit"));
                Double contextNumber = limit == null ? null : asDouble(limit.get("context"));
                if (contextNumber == null) contextNumber = asDouble(m.get("context"));
                if (contextNumber != null) context = contextNumber.longValue();
                String released = "";
                for (String key : new String[]{"release_date", "released", "created"}) {
                    Object value = m.get(key);
                    if (value instanceof String && !((String) value).trim().isEmpty()) {
                        released = ((String) value).trim();
                        break;
                    }
                    if (value instanceof Number) {
                        released = String.valueOf(value);
                        break;
                    }
                }
                boolean hasPrice = listedIn != null && listedOut != null;
                out.add(new CatalogEntry(fullId, name, free, seesImages, usesTools, retentionKnown, keepsData,
                        hasPrice, hasPrice ? listedIn : 0.0, hasPrice ? listedOut : 0.0, context, released));
            }
        } catch (RuntimeException ignored) {
            return Collections.emptyList();
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object v) {
        return v instanceof Map ? (Map<String, Object>) v : null;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object v) {
        return v instanceof List ? (List<Object>) v : null;
    }

    private static Double asDouble(Object v) {
        if (v instanceof Number) return ((Number) v).doubleValue();
        return null;
    }

    /**
     * Parses only the {@code opencode.models} subtree and skips every other provider in the JSON,
     * keeping memory usage small even on the full multi-MB models.dev catalogue.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseOpenCodeModelsObject(String json) {
        MiniJson r = new MiniJson(json);
        r.skipWs();
        if (r.i >= r.s.length() || r.s.charAt(r.i) != '{') return null;
        r.i++; // '{'
        r.skipWs();
        if (r.i < r.s.length() && r.s.charAt(r.i) == '}') return null;
        while (true) {
            r.skipWs();
            if (r.i >= r.s.length() || r.s.charAt(r.i) != '"') throw new IllegalArgumentException("key");
            String key = r.parseString();
            r.skipWs();
            r.expect(':');
            if ("opencode".equals(key)) {
                r.skipWs();
                if (r.i >= r.s.length() || r.s.charAt(r.i) != '{') return null;
                r.i++; // '{'
                r.skipWs();
                if (r.i < r.s.length() && r.s.charAt(r.i) == '}') return null;
                while (true) {
                    r.skipWs();
                    if (r.i >= r.s.length() || r.s.charAt(r.i) != '"') throw new IllegalArgumentException("key");
                    String sub = r.parseString();
                    r.skipWs();
                    r.expect(':');
                    if ("models".equals(sub)) {
                        return asMap(r.parseValue());
                    }
                    r.skipValue();
                    r.skipWs();
                    if (r.i < r.s.length() && r.s.charAt(r.i) == ',') {
                        r.i++;
                        continue;
                    }
                    r.expect('}');
                    return null;
                }
            }
            r.skipValue();
            r.skipWs();
            if (r.i < r.s.length() && r.s.charAt(r.i) == ',') {
                r.i++;
                continue;
            }
            r.expect('}');
            return null;
        }
    }

    /** Minimal strict JSON reader so catalogue parsing works on Android and plain JVM tests. */
    private static final class MiniJson {
        final String s;
        int i;

        MiniJson(String s) {
            this.s = s;
        }

        void skipValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            char c = s.charAt(i);
            if (c == '{') {
                i++;
                skipWs();
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return;
                }
                while (true) {
                    skipWs();
                    skipString();
                    skipWs();
                    expect(':');
                    skipValue();
                    skipWs();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    expect('}');
                    return;
                }
            }
            if (c == '[') {
                i++;
                skipWs();
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return;
                }
                while (true) {
                    skipValue();
                    skipWs();
                    if (i < s.length() && s.charAt(i) == ',') {
                        i++;
                        continue;
                    }
                    expect(']');
                    return;
                }
            }
            if (c == '"') {
                skipString();
                return;
            }
            if (c == 't' && s.startsWith("true", i)) {
                i += 4;
                return;
            }
            if (c == 'f' && s.startsWith("false", i)) {
                i += 5;
                return;
            }
            if (c == 'n' && s.startsWith("null", i)) {
                i += 4;
                return;
            }
            if (c == '-' || (c >= '0' && c <= '9')) {
                skipNumber();
                return;
            }
            throw new IllegalArgumentException("unexpected char");
        }

        private void skipString() {
            expect('"');
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return;
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalArgumentException("escape");
                    char e = s.charAt(i++);
                    if (e == 'u') {
                        if (i + 4 > s.length()) throw new IllegalArgumentException("unicode");
                        i += 4;
                    }
                }
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private void skipNumber() {
            if (s.charAt(i) == '-') i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (i < s.length() && s.charAt(i) == '.') {
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
        }

        Object parseValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            char c = s.charAt(i);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (c == 't' && s.startsWith("true", i)) {
                i += 4;
                return Boolean.TRUE;
            }
            if (c == 'f' && s.startsWith("false", i)) {
                i += 5;
                return Boolean.FALSE;
            }
            if (c == 'n' && s.startsWith("null", i)) {
                i += 4;
                return null;
            }
            if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
            throw new IllegalArgumentException("unexpected char");
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++; // '{'
            skipWs();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return map;
            }
            while (true) {
                skipWs();
                if (i >= s.length() || s.charAt(i) != '"') throw new IllegalArgumentException("key");
                String key = parseString();
                skipWs();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                expect('}');
                return map;
            }
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            i++; // '['
            skipWs();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                expect(']');
                return list;
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder b = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw new IllegalArgumentException("escape");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"':
                        case '\\':
                        case '/':
                            b.append(e);
                            break;
                        case 'b':
                            b.append('\b');
                            break;
                        case 'f':
                            b.append('\f');
                            break;
                        case 'n':
                            b.append('\n');
                            break;
                        case 'r':
                            b.append('\r');
                            break;
                        case 't':
                            b.append('\t');
                            break;
                        case 'u':
                            if (i + 4 > s.length()) throw new IllegalArgumentException("unicode");
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default:
                            throw new IllegalArgumentException("escape");
                    }
                } else {
                    b.append(c);
                }
            }
            throw new IllegalArgumentException("unterminated string");
        }

        private Double parseNumber() {
            int start = i;
            if (s.charAt(i) == '-') i++;
            while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            if (i < s.length() && s.charAt(i) == '.') {
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            return Double.valueOf(s.substring(start, i));
        }

        private void skipWs() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
                else break;
            }
        }

        private void expect(char expected) {
            if (i >= s.length() || s.charAt(i) != expected) {
                throw new IllegalArgumentException("expected " + expected);
            }
            i++;
        }
    }

    // ------------------------------------------------------------------ pure matching & selection

    /**
     * Returns approved free {@code opencode/*} model ids present in BOTH the catalogue AND the
     * live list, in {@link #APPROVED_ORDER}. Empty or missing live list returns empty (never skips
     * the live-list check).
     */
    static List<String> matchApproved(List<CatalogEntry> catalogue, List<String> liveIds) {
        if (catalogue == null || catalogue.isEmpty()) return Collections.emptyList();
        Set<String> present = liveIdSet(liveIds);
        if (present.isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (ApprovedEntry approved : APPROVED_ORDER) {
            for (CatalogEntry entry : catalogue) {
                if (entry == null || !present.contains(entry.id)) continue;
                if (!isApprovedEntry(entry, approved)) continue;
                if (!out.contains(entry.id)) out.add(entry.id);
                break;
            }
        }
        return out;
    }

    /**
     * True only when the entry's EXACT id matches an approved id, the live catalogue confirms free,
     * images, and tools, and it does not keep data. Missing retention is accepted only for these
     * exact two ids based on OpenCode's published statement on 2026-12-25.
     */
    static boolean isApprovedEntry(CatalogEntry entry, ApprovedEntry approved) {
        if (entry == null || approved == null) return false;
        if (!approved.exactId.equals(entry.id)) return false;
        if (!entry.free || !entry.seesImages || !entry.usesTools) return false;
        if (entry.retentionKnown && entry.keepsData) return false;
        return true;
    }

    /**
     * Free {@code opencode/*} models present in the live list that are NOT approved (either
     * missing image/tool/no-retention approval or unlisted). Always treated as "may keep what you send".
     * Empty or missing live list returns empty (never skips the live-list check).
     */
    static List<String> retentionFallbackModels(List<CatalogEntry> catalogue, List<String> liveIds) {
        if (catalogue == null || catalogue.isEmpty()) return Collections.emptyList();
        Set<String> present = liveIdSet(liveIds);
        if (present.isEmpty()) return Collections.emptyList();
        Set<String> approved = new LinkedHashSet<>(matchApproved(catalogue, liveIds));
        List<String> out = new ArrayList<>();
        for (CatalogEntry entry : catalogue) {
            if (entry == null || !entry.id.startsWith("opencode/") || !entry.free) continue;
            if (!present.contains(entry.id)) continue;
            if (approved.contains(entry.id)) continue;
            // Must still support tools to run phone tasks at all.
            if (!entry.usesTools) continue;
            if (!out.contains(entry.id)) out.add(entry.id);
        }
        Collections.sort(out);
        return out;
    }

    /**
     * True when the model is explicitly verified free in the live catalogue (never guessed by name
     * when a paid account may be connected).
     */
    static boolean isVerifiedFree(List<CatalogEntry> catalogue, String id) {
        if (catalogue == null || id == null || !id.startsWith("opencode/")) return false;
        for (CatalogEntry entry : catalogue) {
            if (entry != null && id.equals(entry.id)) return entry.free;
        }
        return false;
    }

    /**
     * SINGLE gatekeeper for whether a free OpenCode model may be used right now (default, Auto,
     * helpers, team, schedules, rules, retries). Requires a {@link CatalogState#VERIFIED_FRESH}
     * catalogue, a non-empty live id list containing {@code modelId}, and either approval in
     * {@link #APPROVED_ORDER} or explicit user consent for retention-fallback free models.
     */
    static boolean isFreeModelAllowed(CatalogSnapshot snapshot, List<String> liveIds,
                                        String modelId, boolean allowDataRetention) {
        if (modelId == null || modelId.trim().isEmpty()) return false;
        if (snapshot == null || !snapshot.trusted()) return false;
        String id = modelId.trim();
        if (!liveIdSet(liveIds).contains(id)) return false;
        if (matchApproved(snapshot.entries, liveIds).contains(id)) return true;
        return allowDataRetention && retentionFallbackModels(snapshot.entries, liveIds).contains(id);
    }

    /**
     * Returns all free OpenCode models allowed right now under {@link #isFreeModelAllowed},
     * approved models first, then retention-fallback models only if consented. Empty when the
     * catalogue is missing, unreadable, or stale.
     */
    static List<String> allowedFreeModels(CatalogSnapshot snapshot, List<String> liveIds,
                                          boolean allowDataRetention) {
        if (snapshot == null || !snapshot.trusted() || liveIdSet(liveIds).isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>(matchApproved(snapshot.entries, liveIds));
        if (allowDataRetention) {
            for (String id : retentionFallbackModels(snapshot.entries, liveIds)) {
                if (!out.contains(id)) out.add(id);
            }
        }
        return out;
    }

    /** True only when the catalogue is verified fresh, liveIds contains {@code id}, and cost is 0. */
    static boolean isVerifiedFreeFresh(CatalogSnapshot snapshot, List<String> liveIds, String id) {
        if (snapshot == null || !snapshot.trusted() || id == null || !id.startsWith("opencode/")) {
            return false;
        }
        return liveIdSet(liveIds).contains(id) && isVerifiedFree(snapshot.entries, id);
    }

    /**
     * True for an old saved chat/member (no mark saved, not on Auto) whose saved model is NOT from
     * OpenCode's own free service ({@code opencode/}): it runs on an account the person set up, so
     * keep it as their pick rather than swapping it.
     */
    static boolean isLegacyUserAccountModel(boolean auto, boolean userPickedModel,
                                            boolean userPickedModelKnown, String model) {
        if (auto || userPickedModelKnown || userPickedModel) return false;
        String m = trimToNull(model);
        return m != null && !m.startsWith("opencode/");
    }

    /** Exact model string treated as the person's own pick for {@code ses}, or "" to run the free gate. */
    static String effectiveUserModelForRun(Sessions.Session ses) {
        if (ses == null) return "";
        if (ses.userPickedModel) return safe(ses.model);
        if (isLegacyUserAccountModel(ses.auto, ses.userPickedModel, ses.userPickedModelKnown, ses.model)) {
            return safe(ses.model);
        }
        return "";
    }

    /** True when the session's model is NOT treated as the person's own pick (must pass the free gate). */
    static boolean isAutoAssigned(Sessions.Session ses) {
        if (ses == null) return false;
        return trimToNull(effectiveUserModelForRun(ses)) == null;
    }

    /**
     * Returns one plain line when a non-Auto run swaps the model shown in the chat for another,
     * deduplicated per {@code shown->chosen} change via {@link Sessions.Session#lastModelSwapKey}.
     */
    static String takeModelSwapNotice(Sessions.Session ses, Selection sel) {
        if (ses == null || sel == null || !sel.allowed() || sel.isUserChoice || ses.auto) return null;
        String shown = trimToNull(ses.model);
        String chosen = trimToNull(sel.model);
        if (shown == null || chosen == null || shown.equals(chosen)) return null;
        String key = shown + "->" + chosen;
        if (key.equals(ses.lastModelSwapKey)) return null;
        ses.lastModelSwapKey = key;
        String why = ses.userPickedModelKnown
                ? "it wasn't picked by you and isn't available as an approved free model right now"
                : "it isn't available as an approved free model right now";
        return "Using " + displayName(chosen) + " instead of " + displayName(shown) + " because " + why + ".";
    }

    /** True when the catalogue is approaching expiry or missing/stale and should be refreshed early. */
    static boolean shouldRefreshEarly(CatalogSnapshot snapshot, List<String> liveIds, long nowMs) {
        if (snapshot == null || !snapshot.trusted()) return true;
        if (liveIdSet(liveIds).isEmpty()) return true;
        return snapshot.checkedAtMs <= 0 || nowMs - snapshot.checkedAtMs >= CATALOGUE_PROACTIVE_AGE_MS;
    }

    /**
     * Resolves the exact model name that MUST be passed to OpenCode.
     *
     * <p>A user's own picked model or agent default is returned untouched (not affected by free-list
     * freshness). Otherwise a free run starts ONLY when the catalogue is {@link CatalogState#VERIFIED_FRESH}
     * and the exact model id is in the live list and still free.
     */
    static Selection resolveForOpenCode(String userModel, String agentDefault,
                                        CatalogSnapshot snapshot, List<String> liveIds,
                                        Set<String> tried, Set<String> unavailable,
                                        Map<String, Long> limitedUntil, long now,
                                        boolean allowDataRetention) {
        String picked = trimToNull(userModel);
        if (picked != null) {
            return new Selection(picked, true, false, false, StopKind.NONE, "");
        }
        String def = trimToNull(agentDefault);
        if (def != null) {
            return new Selection(def, true, false, false, StopKind.NONE, "");
        }
        return selectDefaultFreeModel(snapshot, liveIds, tried, unavailable, limitedUntil, now,
                allowDataRetention);
    }

    static Selection resolveForOpenCode(String userModel, String agentDefault,
                                        List<CatalogEntry> catalogue, List<String> liveIds,
                                        Set<String> tried, Set<String> unavailable,
                                        Map<String, Long> limitedUntil, long now,
                                        boolean allowDataRetention) {
        CatalogState st = (catalogue == null || catalogue.isEmpty())
                ? CatalogState.MISSING_OR_UNREADABLE : CatalogState.VERIFIED_FRESH;
        return resolveForOpenCode(userModel, agentDefault, new CatalogSnapshot(st, catalogue, now),
                liveIds, tried, unavailable, limitedUntil, now, allowDataRetention);
    }

    /** Selects the next free OpenCode model only from a verified fresh catalogue and non-empty live list. */
    static Selection selectDefaultFreeModel(CatalogSnapshot snapshot, List<String> liveIds,
                                            Set<String> tried, Set<String> unavailable,
                                            Map<String, Long> limitedUntil, long now,
                                            boolean allowDataRetention) {
        if (snapshot == null || !snapshot.trusted() || liveIdSet(liveIds).isEmpty()) {
            return new Selection(null, false, false, false, StopKind.LIST_UNAVAILABLE,
                    "Maya couldn't check today's free AI models right now. Try again.");
        }
        List<CatalogEntry> catalogue = snapshot.entries;
        Set<String> triedSet = tried == null ? Collections.<String>emptySet() : tried;
        Set<String> goneSet = unavailable == null ? Collections.<String>emptySet() : unavailable;
        Map<String, Long> limits = limitedUntil == null ? Collections.<String, Long>emptyMap() : limitedUntil;

        List<String> approved = matchApproved(catalogue, liveIds);
        boolean anyApprovedLimited = false;
        for (String id : approved) {
            if (goneSet.contains(id) || triedSet.contains(id)) continue;
            if (isLimited(limits, id, now)) {
                anyApprovedLimited = true;
                continue;
            }
            return new Selection(id, false, true, false, StopKind.NONE, "");
        }

        List<String> retention = retentionFallbackModels(catalogue, liveIds);
        for (String id : retention) {
            if (goneSet.contains(id) || triedSet.contains(id)) continue;
            if (isLimited(limits, id, now)) continue;
            if (allowDataRetention) {
                return new Selection(id, false, false, true, StopKind.NONE, "");
            }
            return new Selection(null, false, false, true, StopKind.ASK_DATA_RETENTION,
                    "Only free models that may keep what you send are available right now. "
                            + "Choose whether to use one, or add your own account.");
        }

        if (anyApprovedLimited) {
            return new Selection(null, false, false, false, StopKind.ALL_USED_UP,
                    "The free AI models are used up right now. Try later or use your own account.");
        }
        if (approved.isEmpty()) {
            return new Selection(null, false, false, false, StopKind.NO_APPROVED_MODEL,
                    "No approved free AI model is available right now. Try later or use your own account.");
        }
        return new Selection(null, false, false, false, StopKind.NOTHING_LEFT,
                "No free AI model is available right now. Try later or use your own account.");
    }

    static Selection selectDefaultFreeModel(List<CatalogEntry> catalogue, List<String> liveIds,
                                            Set<String> tried, Set<String> unavailable,
                                            Map<String, Long> limitedUntil, long now,
                                            boolean allowDataRetention) {
        CatalogState st = (catalogue == null || catalogue.isEmpty())
                ? CatalogState.MISSING_OR_UNREADABLE : CatalogState.VERIFIED_FRESH;
        return selectDefaultFreeModel(new CatalogSnapshot(st, catalogue, now), liveIds,
                tried, unavailable, limitedUntil, now, allowDataRetention);
    }

    // ------------------------------------------------------------------ side-effect detection (no repeat actions)

    /**
     * Read-only tools that do NOT mutate the phone, files, or external state.
     * Any other tool (including any unknown tool name) counts as acting (fail-closed).
     */
    private static final Set<String> READ_ONLY_TOOLS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "read_screen", "screen_text", "screenshot", "list_apps", "current_app", // (not find: it scrolls, and can tap)
            "clipboard_get", "sms_list", "contacts_search", "calendar_events", "location",
            "battery", "notifications", "browser_read", "browser_snapshot", "browser_text",
            "read", "glob", "grep", "search", "ls", "web_search", "webfetch", ShopPage.TOOL, ShopPage.SHOW_PRICES_TOOL,
            "skill", "ask", "plan", "todo", "todoread", "todowrite"
    )));

    /** True if the tool acts on the phone/files/commands/schedules (fail-closed for unknown tools). */
    static boolean isSideEffectTool(String toolName) {
        if (toolName == null || toolName.trim().isEmpty()) return true;
        String t = toolName.trim().toLowerCase(Locale.ROOT);
        int sep = t.lastIndexOf("__");
        if (sep >= 0 && sep + 2 < t.length()) t = t.substring(sep + 2);
        return !READ_ONLY_TOOLS.contains(t);
    }

    /** True if any tool called during the run acted on the phone, files, commands, or schedules. */
    static boolean anyActionDone(List<String> toolNames) {
        if (toolNames == null || toolNames.isEmpty()) return false;
        for (String name : toolNames) {
            if (isSideEffectTool(name)) return true;
        }
        return false;
    }

    /** Saved record of a STOP_AFTER_ACTION pause so Continue (or a new message) remembers what was already done. */
    static final class ContinuationRecord {
        final String failedModel;
        final String doneSummary;
        final String originalPrompt;

        ContinuationRecord(String failedModel, String doneSummary, String originalPrompt) {
            this.failedModel = safe(failedModel);
            this.doneSummary = safe(doneSummary);
            this.originalPrompt = safe(originalPrompt);
        }

        boolean present() {
            return !doneSummary.trim().isEmpty() || !originalPrompt.trim().isEmpty();
        }
    }

    /** Builds a continuation prompt telling the next model what is already done and not to repeat it. */
    static String formatContinuationPrompt(String failedModel, String doneSummary, String originalPrompt) {
        StringBuilder b = new StringBuilder();
        boolean did = doneSummary != null && !doneSummary.trim().isEmpty();
        b.append("Previous attempt with ").append(displayName(failedModel));
        if (did) {
            b.append(" stopped partway after already doing:\n").append(doneSummary.trim()).append("\n");
        } else {
            b.append(" stopped, and no finished steps were recorded. Check on the phone whether the step was already done before you send, call, post or delete anything.\n");
        }
        b.append("\nDo NOT repeat any step that is already done. Carry on from where it stopped for this request:\n");
        b.append(safe(originalPrompt));
        return b.toString();
    }

    /**
     * Combines a saved continuation record with either a Continue tap (uses {@code rec.originalPrompt})
     * or a brand-new message typed by the user (uses {@code requestText} while still telling the next
     * model what was already done so it never repeats those actions).
     */
    static String buildPromptWithContinuation(ContinuationRecord rec, boolean isResume, String requestText) {
        if (rec == null || !rec.present()) return safe(requestText);
        String target = isResume && !rec.originalPrompt.trim().isEmpty()
                ? rec.originalPrompt : safe(requestText);
        return formatContinuationPrompt(rec.failedModel, rec.doneSummary, target);
    }

    /**
     * Assembles a Continue send and applies its continuation warning exactly once, at launch
     * (E2 review-final2 point 2). Plain Java: {@link ChatHub#resume}, {@link ChatHub#send} and
     * {@link ChatHub#sendNoteAsMessage} call this, and JVM tests drive it directly.
     */
    static final class ContinuePlan {
        final ContinuationRecord continuation;
        final String prompt;

        ContinuePlan(ContinuationRecord continuation, String prompt) {
            this.continuation = (continuation != null && continuation.present()) ? continuation : null;
            this.prompt = safe(prompt);
        }

        static final class LaunchPrompt {
            final String prompt;
            final boolean consumeSessionContinuation;

            LaunchPrompt(String prompt, boolean consumeSessionContinuation) {
                this.prompt = safe(prompt);
                this.consumeSessionContinuation = consumeSessionContinuation;
            }
        }

        /** Builds the Continue send from session state. Never pre-wraps the done-work warning into {@code prompt}. */
        static ContinuePlan build(ContinuationRecord sessionCont, boolean lite, String liteAsk) {
            if (sessionCont != null && sessionCont.present()) {
                return new ContinuePlan(sessionCont, sessionCont.originalPrompt);
            }
            boolean useLite = lite && liteAsk != null && !liteAsk.isEmpty();
            String ordinary = "(From Maya, not the user) Android closed Maya "
                    + "in the middle of your last task, and stopped you with it. Check what is already done (the screen, the "
                    + (useLite ? "files" : "files, the conversation so far") + "), then carry on from where you stopped. Don't "
                    + "redo steps that already happened, such as sending a message again."
                    + (useLite ? "\n\nThe task you were doing:\n\n" + liteAsk : "");
            return new ContinuePlan(null, ordinary);
        }

        /**
         * Builds the agent prompt with the done-work warning exactly once, at launch.
         * Prefers the send's own {@code sendCont} (survives Dismiss, newer messages and restarts);
         * otherwise uses {@code sessionCont}. Never wraps a prompt that already contains the header.
         */
        static LaunchPrompt applyAtLaunch(ContinuationRecord sendCont, ContinuationRecord sessionCont,
                                          boolean isResume, String forAgent) {
            boolean hasSend = sendCont != null && sendCont.present();
            boolean hasSession = sessionCont != null && sessionCont.present();
            ContinuationRecord use = hasSend ? sendCont : hasSession ? sessionCont : null;
            if (use == null) return new LaunchPrompt(safe(forAgent), false);
            String target = (isResume && !use.originalPrompt.trim().isEmpty())
                    ? use.originalPrompt : safe(forAgent);
            String prompt = alreadyWrapped(target) ? target
                    : formatContinuationPrompt(use.failedModel, use.doneSummary, target);
            boolean consumeSession = hasSession && (!hasSend || sameRecord(sendCont, sessionCont));
            return new LaunchPrompt(prompt, consumeSession);
        }

        private static boolean alreadyWrapped(String text) {
            return text != null && text.startsWith("Previous attempt with ")
                    && text.contains("\nDo NOT repeat any step that is already done. Carry on from where it stopped for this request:\n");
        }

        private static boolean sameRecord(ContinuationRecord a, ContinuationRecord b) {
            if (a == null || b == null) return false;
            return safe(a.failedModel).equals(safe(b.failedModel))
                    && safe(a.doneSummary).equals(safe(b.doneSummary))
                    && safe(a.originalPrompt).equals(safe(b.originalPrompt));
        }
    }

    // ------------------------------------------------------------------ pure failure classification

    /** True when the error text clearly indicates offline / DNS / unreachable network (not busy/limit). */
    static boolean isNoInternet(String errorText) {
        if (errorText == null || errorText.trim().isEmpty()) return false;
        String low = errorText.toLowerCase(Locale.ROOT);
        if (low.contains("127.0.0.1") || low.contains("localhost")) return false;
        return low.contains("no internet")
                || low.contains("no network")
                || low.contains("network is unreachable")
                || low.contains("host is unreachable")
                || low.contains("enotfound")
                || low.contains("eai_again")
                || low.contains("enetunreach")
                || low.contains("ehostunreach")
                || low.contains("could not resolve host")
                || low.contains("failed to resolve")
                || low.contains("unable to resolve host")
                || low.contains("unknownhostexception")
                || low.contains("you are offline")
                || low.contains("device is offline");
    }

    /** True when the error text is OpenCode's own "free usage limit" refusal (not a paid plan's limit). */
    static boolean isFreeLimitErrorText(String errorText) {
        if (errorText == null || errorText.trim().isEmpty()) return false;
        String low = errorText.toLowerCase(Locale.ROOT);
        return low.contains("free usage limit") || low.contains("free tier");
    }

    /**
     * True when a model is one of OpenCode's free models. The live catalogue decides when it knows the id;
     * otherwise only OpenCode's free naming (Big Pickle or a "-free" model) counts.
     */
    static boolean isFreeOpenCodeModel(String modelId, List<CatalogEntry> catalogue) {
        String id = modelId == null ? "" : modelId.trim();
        if (id.isEmpty()) return false;
        if (catalogue != null) {
            for (CatalogEntry e : catalogue) {
                if (e != null && id.equals(e.id)) return e.free;
            }
        }
        String name = id.startsWith("opencode/") ? id.substring("opencode/".length()) : id;
        return name.equals("big-pickle") || name.endsWith("-free");
    }

    /**
     * True when an OpenCode free model failed because its free usage limit was reached. Paid models and
     * other errors (offline, busy, timeout, gone) are never mistaken for it.
     */
    static boolean isOpenCodeFreeLimitFailure(String modelId, String errorText,
                                              List<CatalogEntry> catalogue, long now) {
        return isFreeLimitErrorText(errorText)
                && isFreeOpenCodeModel(modelId, catalogue)
                && classifyFailure(false, errorText, now) == FailureKind.USED_UP;
    }

    /** Classifies a failed OpenCode run. Offline is checked before busy/gone/used-up. */
    static FailureKind classifyFailure(boolean offline, String errorText, long now) {
        if (offline || isNoInternet(errorText)) return FailureKind.NO_INTERNET;
        if (errorText == null || errorText.trim().isEmpty()) return FailureKind.OTHER;
        String low = errorText.toLowerCase(Locale.ROOT);
        if (Limits.overloaded(low)) return FailureKind.BUSY;
        if (Limits.unavailable(errorText)) return FailureKind.GONE;
        if (Limits.of("opencode", errorText, now) != null) return FailureKind.USED_UP;
        return FailureKind.OTHER;
    }

    /**
     * Decides what Maya should do after an OpenCode run fails, following plan.md section 7:
     * <ul>
     *   <li>User-chosen model: never switches (neither paid-to-paid nor free-to-paid nor to free).</li>
     *   <li>No internet: never marks limited or switches.</li>
     *   <li>Busy: tries another approved free model (capped at {@link #MAX_FREE_SWITCHES}).</li>
     *   <li>Used up: marks limited and offers Try later / Use my own account.</li>
     *   <li>Gone: marks unavailable and moves to another approved free model; if none left,
     *       asks before using a retention model or offers Try later / Use my own account.</li>
     *   <li>Other: shows error without switching.</li>
     * </ul>
     */
    static FailureDecision decideAfterFailure(boolean isUserChosenModel, boolean offline,
                                              String errorText, String failedModel,
                                              Set<String> tried, int switchesDone,
                                              Set<String> unavailable,
                                              Map<String, Long> limitedUntil,
                                              List<CatalogEntry> catalogue, List<String> liveIds,
                                              long now, boolean allowDataRetention) {
        return decideAfterFailure(isUserChosenModel, offline, errorText, failedModel, tried,
                switchesDone, unavailable, limitedUntil, catalogue, liveIds, now, allowDataRetention,
                false, "");
    }

    static FailureDecision decideAfterFailure(boolean isUserChosenModel, boolean offline,
                                              String errorText, String failedModel,
                                              Set<String> tried, int switchesDone,
                                              Set<String> unavailable,
                                              Map<String, Long> limitedUntil,
                                              List<CatalogEntry> catalogue, List<String> liveIds,
                                              long now, boolean allowDataRetention,
                                              boolean hadSideEffect, String actionSummary) {
        CatalogState st = (catalogue == null || catalogue.isEmpty())
                ? CatalogState.MISSING_OR_UNREADABLE : CatalogState.VERIFIED_FRESH;
        return decideAfterFailure(isUserChosenModel, offline, errorText, failedModel, tried,
                switchesDone, unavailable, limitedUntil, new CatalogSnapshot(st, catalogue, now),
                liveIds, now, allowDataRetention, hadSideEffect, actionSummary);
    }

    static FailureDecision decideAfterFailure(boolean isUserChosenModel, boolean offline,
                                              String errorText, String failedModel,
                                              Set<String> tried, int switchesDone,
                                              Set<String> unavailable,
                                              Map<String, Long> limitedUntil,
                                              CatalogSnapshot snapshot, List<String> liveIds,
                                              long now, boolean allowDataRetention,
                                              boolean hadSideEffect, String actionSummary) {
        FailureKind kind = classifyFailure(offline, errorText, now);
        if (kind == FailureKind.NO_INTERNET) {
            return new FailureDecision(kind, FailureAction.SHOW_NO_INTERNET, null, false,
                    "No internet connection. Check your connection and try again.", false, false);
        }
        if (isUserChosenModel) {
            if (kind == FailureKind.USED_UP && isFreeLimitErrorText(errorText)
                    && isFreeOpenCodeModel(failedModel, snapshot == null ? null : snapshot.entries)) {
                Limits.Limit lim = Limits.of("opencode", errorText, now);
                long resetAt = lim != null && lim.timed ? lim.until : 0L;
                return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                        "This free model has reached its limit for now.", true, false, resetAt);
            }
            return new FailureDecision(kind, FailureAction.SHOW_ERROR, null, false,
                    safe(errorText), false, false);
        }

        String failedName = displayName(failedModel);
        Set<String> triedWithFailed = new HashSet<>();
        if (tried != null) triedWithFailed.addAll(tried);
        if (failedModel != null && !failedModel.isEmpty()) triedWithFailed.add(failedModel);

        switch (kind) {
            case BUSY: {
                if (hadSideEffect) {
                    return new FailureDecision(kind, FailureAction.STOP_AFTER_ACTION, null, false,
                            stopAfterActionMessage(failedName, "is busy right now", actionSummary),
                            false, false);
                }
                if (switchesDone < MAX_FREE_SWITCHES && snapshot != null && snapshot.trusted()) {
                    String next = nextApproved(snapshot.entries, liveIds, triedWithFailed, unavailable, limitedUntil, now);
                    if (next != null) {
                        return new FailureDecision(kind, FailureAction.SWITCH_FREE, next, false,
                                failedName + " is busy right now. Trying " + displayName(next) + ".",
                                false, false);
                    }
                }
                return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                        "The free AI models are busy right now. Try later or use your own account.",
                        false, false);
            }
            case USED_UP: {
                Limits.Limit lim = Limits.of("opencode", errorText, now);
                long resetAt = lim != null && lim.timed ? lim.until : 0L;
                // Try another approved free model when one can take over; never a paid or data-keeping model.
                if (!hadSideEffect && switchesDone < MAX_FREE_SWITCHES && snapshot != null && snapshot.trusted()) {
                    String next = nextApproved(snapshot.entries, liveIds, triedWithFailed, unavailable, limitedUntil, now);
                    if (next != null) {
                        return new FailureDecision(kind, FailureAction.SWITCH_FREE, next, false,
                                failedName + " is used up right now. Trying " + displayName(next) + ".",
                                true, false, resetAt);
                    }
                }
                return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                        failedName + " is used up right now. Try later or use your own account.",
                        true, false, resetAt);
            }
            case GONE: {
                if (hadSideEffect) {
                    return new FailureDecision(kind, FailureAction.STOP_AFTER_ACTION, null, false,
                            stopAfterActionMessage(failedName, "is no longer available", actionSummary),
                            false, true);
                }
                Set<String> goneWithFailed = new HashSet<>();
                if (unavailable != null) goneWithFailed.addAll(unavailable);
                if (failedModel != null && !failedModel.isEmpty()) goneWithFailed.add(failedModel);
                if (switchesDone < MAX_FREE_SWITCHES) {
                    Selection next = selectDefaultFreeModel(snapshot, liveIds, triedWithFailed,
                            goneWithFailed, limitedUntil, now, allowDataRetention);
                    if (next.allowed()) {
                        return new FailureDecision(kind, FailureAction.SWITCH_FREE, next.model,
                                next.mayKeepData,
                                failedName + " is no longer available. Moving to " + displayName(next.model) + ".",
                                false, true);
                    }
                    if (next.stopKind == StopKind.ASK_DATA_RETENTION) {
                        return new FailureDecision(kind, FailureAction.ASK_DATA_RETENTION, null, true,
                                next.reason, false, true);
                    }
                    if (next.stopKind == StopKind.LIST_UNAVAILABLE) {
                        return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                                next.reason, false, true);
                    }
                }
                return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                        "No approved free AI model is available right now. Try later or use your own account.",
                        false, true);
            }
            default:
                return new FailureDecision(kind, FailureAction.SHOW_ERROR, null, false,
                        safe(errorText), false, false);
        }
    }

    private static String stopAfterActionMessage(String failedName, String why, String actionSummary) {
        String what = actionSummary == null || actionSummary.trim().isEmpty()
                ? "an action on your phone"
                : actionSummary.trim();
        return failedName + " " + why + " after it already did:\n" + what
                + "\nMaya stopped so nothing is done twice. Tap Continue to carry on without repeating those steps.";
    }

    private static String nextApproved(List<CatalogEntry> catalogue, List<String> liveIds,
                                       Set<String> tried, Set<String> unavailable,
                                       Map<String, Long> limitedUntil, long now) {
        Set<String> gone = unavailable == null ? Collections.<String>emptySet() : unavailable;
        Map<String, Long> limits = limitedUntil == null ? Collections.<String, Long>emptyMap() : limitedUntil;
        for (String id : matchApproved(catalogue, liveIds)) {
            if (gone.contains(id) || (tried != null && tried.contains(id))) continue;
            if (isLimited(limits, id, now)) continue;
            return id;
        }
        return null;
    }

    private static Set<String> liveIdSet(List<String> liveIds) {
        if (liveIds == null || liveIds.isEmpty()) return Collections.emptySet();
        Set<String> set = new HashSet<>();
        for (String id : liveIds) {
            if (id != null && !id.trim().isEmpty()) set.add(id.trim());
        }
        return set;
    }

    private static boolean isLimited(Map<String, Long> limits, String id, long now) {
        Long until = limits.get(id);
        return until != null && now < until;
    }

    static String displayName(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) return "the free model";
        String id = modelId.startsWith("opencode/") ? modelId.substring("opencode/".length()) : modelId;
        return Models.readable(id);
    }

    static final String MSG_CHECKING = "Checking today's free AI…";
    static final String MSG_CHECK_FAILED = "Maya couldn't check today's free AI models right now. Try again.";
    static final String MSG_OPENCODE_UPDATING = "OpenCode is being updated right now. Try again when it finishes.";
    static final String MSG_CHECK_TIMEOUT = "Checking today's free AI took too long. Try again.";
    static final String MSG_CHECK_STOPPED = "Stopped checking today's free AI.";
    static final String MSG_CHECK_RESTARTED = "Maya restarted while checking today's free AI. Tap Try again.";
    static final String MSG_CHECK_UNCERTAIN =
            "Maya was closed while sending this. It may have gone through. Check first.";
    static final String MSG_SAVE_FAILED =
            "Your phone could not save this message. Free up some space, then tap Try again.";
    static final String MSG_UNSENT_KEPT =
            "Your message is still here until Try again works or this chat is deleted.";
    static final String MSG_UNSENT_KEPT_MANY =
            "Your messages are still here until Try again works or this chat is deleted.";
    static final int MAX_PREVIEW_CHARS = 120;

    static String formatWaitingCount(int count) {
        return count + " messages are waiting.";
    }

    /**
     * Longest time a single pending free-AI check may wait (45 s).
     * {@code maya-run ping-opencode} gives {@code opencode models} 28 s (inside the 35 s {@link #PING_DEADLINE_MS})
     * and {@code models.dev} fetch has a 30 s total deadline; they run in parallel so 45 s gives slack for
     * cold start and pong delivery without ever hanging.
     */
    static final long CHECK_TIMEOUT_MS = 45_000L;

    // ------------------------------------------------------------------ one send a person made, as the chat saves it

    private static final java.util.concurrent.atomic.AtomicLong SEND_IDS =
            new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());

    /** A mark for one send, so that the one that was accepted is the one that leaves the saved list. */
    static String newSendId() {
        return Long.toHexString(SEND_IDS.incrementAndGet());
    }

    /**
     * Lifecycle state of one saved send in a chat's record (E2 review-final2 point 1).
     * <ul>
     *   <li>{@link #WAITING}: saved with its bubble while waiting on a free-AI check.</li>
     *   <li>{@link #STARTING}: persisted on disk right before launching; if Maya closes now, restart marks it {@link #UNCERTAIN}.</li>
     *   <li>{@link #NOT_SENT}: check failed or launch was refused; waits for the person's Try again.</li>
     *   <li>{@link #UNCERTAIN}: loaded after a restart while still {@link #STARTING}; never called "not sent" and never resent automatically.</li>
     * </ul>
     */
    enum SendState {
        WAITING,
        STARTING,
        NOT_SENT,
        UNCERTAIN;

        String wire() {
            switch (this) {
                case STARTING:
                    return "starting";
                case NOT_SENT:
                    return "not_sent";
                case UNCERTAIN:
                    return "uncertain";
                default:
                    return "waiting";
            }
        }

        static SendState fromWire(String s, boolean legacyNotSent) {
            if ("starting".equals(s)) return STARTING;
            if ("not_sent".equals(s)) return NOT_SENT;
            if ("uncertain".equals(s)) return UNCERTAIN;
            if ("waiting".equals(s)) return WAITING;
            return legacyNotSent ? NOT_SENT : WAITING;
        }
    }

    /**
     * One send a person made that the chat has not accepted yet, as the chat's own saved record keeps it: the whole
     * send, never a part of one (review-final findings 2, 3, 4; review-final2 point 1). Plain Java, JVM-tested;
     * {@link Sessions} saves and reads the list through {@link #encodeSavedSends} / {@link #decodeSavedSends}.
     */
    static final class SavedSend {
        final String id;
        final SendGate.SenderKind kind;
        /** The text shown in the chat. */
        final String text;
        /** The exact prompt the agent gets (a /skill's or Continue's instructions included), or null for the text. */
        final String prompt;
        final List<String> files;
        final List<String> linux;
        final boolean resuming;
        final String sendingTo;
        final String sendingAlso;
        final boolean sendingToLeader;
        final SendState state;
        /** True only when definitely NOT sent (check failed or launch refused); false for WAITING, STARTING and UNCERTAIN. */
        final boolean notSent;
        /** Why it was not sent or is uncertain ("" while waiting or starting). */
        final String reason;
        /** Full STOP_AFTER_ACTION continuation record carried by a saved Continue (null otherwise). */
        final ContinuationRecord continuation;
        /** True when sent from a shop-choice button (marks the job as a shopping look-up by kind). */
        final boolean shopLookUp;
        /** One-shop browser allow site carried across SendGate for "Check <shop> in the browser". */
        final String shopBrowserSite;

        SavedSend(String id, SendGate.SenderKind kind, String text, String prompt, List<String> files,
                  List<String> linux, boolean resuming, String sendingTo, String sendingAlso,
                  boolean sendingToLeader, boolean notSent, String reason) {
            this(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso, sendingToLeader,
                    notSent ? SendState.NOT_SENT : SendState.WAITING, reason, null, false, "");
        }

        SavedSend(String id, SendGate.SenderKind kind, String text, String prompt, List<String> files,
                  List<String> linux, boolean resuming, String sendingTo, String sendingAlso,
                  boolean sendingToLeader, SendState state, String reason) {
            this(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso, sendingToLeader,
                    state, reason, null, false, "");
        }

        SavedSend(String id, SendGate.SenderKind kind, String text, String prompt, List<String> files,
                  List<String> linux, boolean resuming, String sendingTo, String sendingAlso,
                  boolean sendingToLeader, SendState state, String reason, ContinuationRecord continuation) {
            this(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso, sendingToLeader,
                    state, reason, continuation, false, "");
        }

        SavedSend(String id, SendGate.SenderKind kind, String text, String prompt, List<String> files,
                  List<String> linux, boolean resuming, String sendingTo, String sendingAlso,
                  boolean sendingToLeader, SendState state, String reason, ContinuationRecord continuation,
                  boolean shopLookUp, String shopBrowserSite) {
            this.id = id == null || id.isEmpty() ? newSendId() : id;
            this.kind = kind == null ? SendGate.SenderKind.USER : kind;
            this.text = safe(text);
            this.prompt = prompt;
            this.files = files == null ? new ArrayList<String>() : new ArrayList<>(files);
            this.linux = linux == null ? new ArrayList<String>() : new ArrayList<>(linux);
            this.resuming = resuming;
            this.sendingTo = sendingTo;
            this.sendingAlso = sendingAlso;
            this.sendingToLeader = sendingToLeader;
            this.state = state == null ? SendState.WAITING : state;
            this.notSent = this.state == SendState.NOT_SENT;
            this.reason = safe(reason);
            this.continuation = (continuation != null && continuation.present()) ? continuation : null;
            this.shopLookUp = shopLookUp;
            this.shopBrowserSite = safe(shopBrowserSite);
        }

        static SavedSend of(SendGate.QueuedSend q, boolean notSent, String reason) {
            return of(q, notSent ? SendState.NOT_SENT : SendState.WAITING, reason);
        }

        static SavedSend of(SendGate.QueuedSend q, SendState state, String reason) {
            return new SavedSend(q.id, q.kind, q.text, q.prompt, q.files, q.linux, q.resuming,
                    q.sendingTo, q.sendingAlso, q.sendingToLeader, state, reason, q.continuation,
                    q.shopLookUp, q.shopBrowserSite);
        }

        /** The same send, now not sent, with why. */
        SavedSend notSentWith(String why) {
            return new SavedSend(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso,
                    sendingToLeader, SendState.NOT_SENT, why, continuation, shopLookUp, shopBrowserSite);
        }

        /** The same send, saved on disk right before launching. */
        SavedSend starting() {
            return new SavedSend(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso,
                    sendingToLeader, SendState.STARTING, "", continuation, shopLookUp, shopBrowserSite);
        }

        /** The same send after a restart while it was still STARTING: never called "not sent", never auto-resent. */
        SavedSend uncertain() {
            return new SavedSend(id, kind, text, prompt, files, linux, resuming, sendingTo, sendingAlso,
                    sendingToLeader, SendState.UNCERTAIN, MSG_CHECK_UNCERTAIN, continuation, shopLookUp, shopBrowserSite);
        }

        boolean needsRetry() {
            return state == SendState.NOT_SENT || state == SendState.UNCERTAIN;
        }

        boolean isUncertain() {
            return state == SendState.UNCERTAIN;
        }

        boolean isStarting() {
            return state == SendState.STARTING;
        }

        /**
         * Normalizes saved sends loaded after an app restart:
         * <ul>
         *   <li>{@link SendState#STARTING} or {@link SendState#UNCERTAIN} becomes {@link SendState#UNCERTAIN} (may have gone through; never called "not sent").</li>
         *   <li>{@link SendState#WAITING} becomes {@link SendState#NOT_SENT} with {@link #MSG_CHECK_RESTARTED}.</li>
         *   <li>{@link SendState#NOT_SENT} keeps its own reason.</li>
         * </ul>
         */
        static List<SavedSend> afterRestart(List<SavedSend> saved) {
            List<SavedSend> out = new ArrayList<>();
            if (saved == null) return out;
            for (SavedSend p : saved) {
                if (p == null) continue;
                if (p.state == SendState.STARTING || p.state == SendState.UNCERTAIN) {
                    out.add(p.uncertain());
                } else if (p.state == SendState.WAITING) {
                    out.add(p.notSentWith(MSG_CHECK_RESTARTED));
                } else {
                    out.add(p);
                }
            }
            return out;
        }

        static boolean hasRetryable(List<SavedSend> saved) {
            if (saved == null) return false;
            for (SavedSend p : saved) if (p != null && p.needsRetry()) return true;
            return false;
        }

        static String firstRetryReason(List<SavedSend> saved) {
            if (saved == null) return "";
            for (SavedSend p : saved) if (p != null && p.state == SendState.UNCERTAIN) return MSG_CHECK_UNCERTAIN;
            for (SavedSend p : saved) if (p != null && p.state == SendState.NOT_SENT && !p.reason.isEmpty()) return p.reason;
            return "";
        }

        boolean isContinue() {
            return kind == SendGate.SenderKind.CONTINUE || resuming
                    || (continuation != null && continuation.present());
        }

        /** Result of declining one UNCERTAIN entry ("Don't send"). */
        static final class DeclineResult {
            final List<SavedSend> kept;
            final boolean removed;
            final boolean clearPendingContinuation;

            DeclineResult(List<SavedSend> kept, boolean removed, boolean clearPendingContinuation) {
                this.kept = kept;
                this.removed = removed;
                this.clearPendingContinuation = clearPendingContinuation;
            }
        }

        /**
         * Removes only the matching {@link SendState#UNCERTAIN} entry. When the declined entry is a
         * saved Continue, {@link DeclineResult#clearPendingContinuation} is {@code true} so the chat
         * does not fall back to the "stopped so nothing is done twice" card with its Continue button.
         */
        static DeclineResult declineUncertain(List<SavedSend> saved, String sendId) {
            List<SavedSend> kept = new ArrayList<>();
            boolean removed = false;
            boolean clearCont = false;
            if (saved != null) {
                for (SavedSend s : saved) {
                    if (!removed && s != null && s.state == SendState.UNCERTAIN
                            && sendId != null && sendId.equals(s.id)) {
                        removed = true;
                        clearCont = s.isContinue();
                        continue;
                    }
                    kept.add(s);
                }
            }
            return new DeclineResult(kept, removed, clearCont);
        }

        static List<SavedSend> removeUncertain(List<SavedSend> saved, String sendId) {
            return declineUncertain(saved, sendId).kept;
        }

        /** The send to replay: its bubble is already in the chat, so no second one is made. */
        SendGate.QueuedSend toQueued() {
            return new SendGate.QueuedSend(id, kind, text, prompt, files, linux, false, false, false,
                    resuming, false, sendingTo, sendingAlso, sendingToLeader, true, continuation,
                    shopLookUp, shopBrowserSite);
        }

        boolean hasAnything() {
            return !text.trim().isEmpty() || !files.isEmpty() || !linux.isEmpty();
        }

        /** One-line start of this message for the UNCERTAIN card preview. */
        String preview() {
            String raw = text.trim();
            if (raw.isEmpty() && !files.isEmpty()) raw = fileName(files.get(0));
            else if (raw.isEmpty() && !linux.isEmpty()) raw = fileName(linux.get(0));
            String oneLine = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
            while (oneLine.contains("  ")) oneLine = oneLine.replace("  ", " ");
            return oneLine.length() <= MAX_PREVIEW_CHARS
                    ? oneLine
                    : oneLine.substring(0, MAX_PREVIEW_CHARS - 1) + "…";
        }

        private static String fileName(String path) {
            if (path == null) return "";
            int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
            return slash >= 0 && slash + 1 < path.length() ? path.substring(slash + 1) : path;
        }
    }

    /** A chat saved before the list: its one pending send, read once from the old single fields. */
    static SavedSend legacySavedSend(String text, List<String> files, List<String> linux, boolean resuming) {
        SavedSend s = new SavedSend(newSendId(),
                resuming ? SendGate.SenderKind.CONTINUE : SendGate.SenderKind.USER,
                text, null, files, linux, resuming, null, null, true, SendState.WAITING, "");
        return s.hasAnything() ? s : null;
    }

    /** The chat's saved sends as one small JSON list ("" when there are none). */
    static String encodeSavedSends(List<SavedSend> sends) {
        if (sends == null || sends.isEmpty()) return "";
        StringBuilder b = new StringBuilder("[");
        for (SavedSend s : sends) {
            if (b.length() > 1) b.append(',');
            b.append("{\"id\":").append(json(s.id))
                    .append(",\"k\":").append(json(s.kind == SendGate.SenderKind.CONTINUE ? "continue" : "user"))
                    .append(",\"t\":").append(json(s.text))
                    .append(",\"p\":").append(s.prompt == null ? "null" : json(s.prompt))
                    .append(",\"f\":").append(jsonList(s.files))
                    .append(",\"l\":").append(jsonList(s.linux))
                    .append(",\"r\":").append(s.resuming)
                    .append(",\"to\":").append(json(s.sendingTo))
                    .append(",\"also\":").append(json(s.sendingAlso))
                    .append(",\"tl\":").append(s.sendingToLeader)
                    .append(",\"st\":").append(json(s.state.wire()))
                    .append(",\"ns\":").append(s.notSent)
                    .append(",\"why\":").append(json(s.reason));
            if (s.continuation != null && s.continuation.present()) {
                b.append(",\"cont\":{\"m\":").append(json(s.continuation.failedModel))
                        .append(",\"d\":").append(json(s.continuation.doneSummary))
                        .append(",\"p\":").append(json(s.continuation.originalPrompt))
                        .append('}');
            }
            if (s.shopLookUp) b.append(",\"sl\":true");
            if (!s.shopBrowserSite.isEmpty()) b.append(",\"sb\":").append(json(s.shopBrowserSite));
            b.append('}');
        }
        return b.append(']').toString();
    }

    /** The chat's saved sends back from {@link #encodeSavedSends}; an unreadable list is none (never a wrong one). */
    static List<SavedSend> decodeSavedSends(String saved) {
        List<SavedSend> out = new ArrayList<>();
        if (saved == null || saved.trim().isEmpty()) return out;
        try {
            Object v = new MiniJson(saved).parseValue();
            if (!(v instanceof List)) return out;
            for (Object o : (List<?>) v) {
                Map<String, Object> m = asMap(o);
                if (m == null) continue;
                SendState st = SendState.fromWire(text(m.get("st")), Boolean.TRUE.equals(m.get("ns")));
                ContinuationRecord cont = null;
                Map<String, Object> cm = asMap(m.get("cont"));
                if (cm != null) {
                    ContinuationRecord parsed = new ContinuationRecord(
                            text(cm.get("m")), text(cm.get("d")), text(cm.get("p")));
                    if (parsed.present()) cont = parsed;
                }
                SavedSend s = new SavedSend(text(m.get("id")),
                        "continue".equals(text(m.get("k"))) ? SendGate.SenderKind.CONTINUE : SendGate.SenderKind.USER,
                        text(m.get("t")), m.get("p") instanceof String ? (String) m.get("p") : null,
                        texts(m.get("f")), texts(m.get("l")), Boolean.TRUE.equals(m.get("r")),
                        text(m.get("to")), text(m.get("also")), Boolean.TRUE.equals(m.get("tl")),
                        st, text(m.get("why")), cont,
                        Boolean.TRUE.equals(m.get("sl")), text(m.get("sb")));
                if (s.hasAnything()) out.add(s);
            }
        } catch (RuntimeException ignored) {
            out.clear();
        }
        return out;
    }

    private static String text(Object o) {
        return o instanceof String ? (String) o : "";
    }

    private static List<String> texts(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List) for (Object item : (List<?>) o) if (item instanceof String) out.add((String) item);
        return out;
    }

    private static String jsonList(List<String> l) {
        StringBuilder b = new StringBuilder("[");
        if (l != null) for (String s : l) {
            if (b.length() > 1) b.append(',');
            b.append(json(s));
        }
        return b.append(']').toString();
    }

    private static String json(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    b.append("\\\"");
                    break;
                case '\\':
                    b.append("\\\\");
                    break;
                case '\n':
                    b.append("\\n");
                    break;
                case '\r':
                    b.append("\\r");
                    break;
                case '\t':
                    b.append("\\t");
                    break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    // ------------------------------------------------------------------ one meaning of busy (review-final finding 1)

    /**
     * One meaning of busy, and what an owner of a job hears when its chat stops being busy. Plain Java:
     * {@link ChatHub#busy}, {@link Triggers} and {@link Schedules} call this, and the JVM tests drive it.
     */
    static final class Busy {
        private Busy() {
        }

        /** A chat is busy while its agent runs, or while a free-AI check is going on for a send that waits. */
        static boolean isBusy(boolean running, boolean checking) {
            return running || checking;
        }

        /** What an owner of a job (a rule, a scheduled task) hears when its chat stops being busy. */
        enum End {
            /** Still going: the job's wake lock stays. */
            NOT_OVER,
            /** It really ended. */
            OVER,
            /** Its check failed, or its send was refused: it never began, and this is why. */
            FAILED
        }

        static End end(boolean busy, boolean failedBeforeStart) {
            if (busy) return End.NOT_OVER;
            return failedBeforeStart ? End.FAILED : End.OVER;
        }

        /**
         * The one step from checking to running, or to failed: while it is under way nothing is told to anyone
         * ({@link ChatHub#changed} asks {@link #quiet()}), and when it ends everyone is told once. Plain Java:
         * {@link ChatHub} holds one, and the JVM tests drive it.
         */
        static final class Step {
            private boolean quiet;

            void begin() {
                quiet = true;
            }

            boolean quiet() {
                return quiet;
            }

            void end() {
                quiet = false;
            }
        }
    }

    /**
     * Guards restoring a chat's previous AI after an Auto move when the save before launch fails, or when
     * Stop or deletion cancels before launch. Restores only if Auto moved the chat AND the chat still holds
     * the exact AI/route Auto put it on (never undoes a later change by the person).
     */
    static final class AutoRollback {
        private static final int[] AI_INDICES = {0, 1, 2, 14, 15, 16, 17, 18, 19};
        private final Object[] before;
        private final Object[] after;
        private final boolean moved;
        private boolean done;

        AutoRollback(Object[] before, Object[] after) {
            this.before = before == null ? null : before.clone();
            this.after = after == null ? null : after.clone();
            this.moved = this.before != null && this.after != null && !sameAi(this.before, this.after);
        }

        synchronized boolean shouldRestore(Object[] current) {
            if (!moved || done || current == null) return false;
            return sameAi(after, current);
        }

        synchronized void finish() {
            done = true;
        }

        Object[] before() {
            return before;
        }

        static boolean sameAi(Object[] a, Object[] b) {
            if (a == null || b == null) return false;
            for (int idx : AI_INDICES) {
                if (idx >= a.length || idx >= b.length) return false;
                if (!java.util.Objects.equals(a[idx], b[idx])) return false;
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ single card choice (review-final2 points 1 & 4)

    /**
     * Decides the single card shown over a chat's message box (never two cards for one interrupted send).
     * Plain Java: {@link ChatCards#interrupted}, {@link ChatHub#dismissInterrupted} and
     * {@link MayaChats#dismissInterrupted} call this, and JVM tests drive it directly.
     */
    static final class CardState {
        enum Kind {
            NONE,
            /** Check failed or launch refused: Try again only, NO Dismiss. */
            RETRY_NOT_SENT,
            /** Was still STARTING when Maya closed: may have gone through, Try again only, NO Dismiss. */
            RETRY_UNCERTAIN,
            /** Buddy's STOP_AFTER_ACTION pause: Dismiss + Continue. */
            STOPPED_AFTER_ACTION,
            /** Buddy's ordinary Android-closed-Maya interruption: Dismiss + Continue. */
            INTERRUPTED
        }

        final Kind kind;
        final String body;
        final String preview;
        final String entryId;
        final int waitingCount;
        final boolean showDismiss;
        final boolean retryAction;

        CardState(Kind kind, String body, boolean showDismiss, boolean retryAction) {
            this(kind, body, "", "", 0, showDismiss, retryAction);
        }

        CardState(Kind kind, String body, String preview, String entryId, int waitingCount,
                  boolean showDismiss, boolean retryAction) {
            this.kind = kind;
            this.body = safe(body);
            this.preview = safe(preview);
            this.entryId = safe(entryId);
            this.waitingCount = waitingCount;
            this.showDismiss = showDismiss;
            this.retryAction = retryAction;
        }

        boolean shown() {
            return kind != Kind.NONE;
        }

        static CardState choose(boolean running, boolean checking, boolean interrupted,
                                boolean hasPendingContinuation, List<SavedSend> pendingSends,
                                String stoppedText, String interruptedText) {
            return choose(running, checking, interrupted, hasPendingContinuation, pendingSends,
                    stoppedText, interruptedText, MSG_CHECK_UNCERTAIN, MSG_UNSENT_KEPT,
                    MSG_UNSENT_KEPT_MANY, MSG_SAVE_FAILED, null);
        }

        static CardState choose(boolean running, boolean checking, boolean interrupted,
                                boolean hasPendingContinuation, List<SavedSend> pendingSends,
                                String stoppedText, String interruptedText,
                                String uncertainText, String keptOneText, String keptManyText,
                                java.util.function.IntFunction<String> waitingManyText) {
            return choose(running, checking, interrupted, hasPendingContinuation, pendingSends,
                    stoppedText, interruptedText, uncertainText, keptOneText, keptManyText,
                    MSG_SAVE_FAILED, waitingManyText);
        }

        static CardState choose(boolean running, boolean checking, boolean interrupted,
                                boolean hasPendingContinuation, List<SavedSend> pendingSends,
                                String stoppedText, String interruptedText,
                                String uncertainText, String keptOneText, String keptManyText,
                                String saveFailedText,
                                java.util.function.IntFunction<String> waitingManyText) {
            if (running || checking) return new CardState(Kind.NONE, "", false, false);
            if (pendingSends != null) {
                for (SavedSend s : pendingSends) {
                    if (s != null && s.state == SendState.UNCERTAIN) {
                        return new CardState(Kind.RETRY_UNCERTAIN, safe(uncertainText),
                                s.preview(), s.id, 1, false, true);
                    }
                }
                SavedSend firstNotSent = null;
                boolean anySaveFailed = false;
                String saveWhy = safe(saveFailedText).isEmpty() ? MSG_SAVE_FAILED : saveFailedText;
                int notSentCount = 0;
                for (SavedSend s : pendingSends) {
                    if (s != null && s.state == SendState.NOT_SENT) {
                        if (firstNotSent == null) firstNotSent = s;
                        if (MSG_SAVE_FAILED.equals(s.reason) || saveWhy.equals(s.reason)) {
                            anySaveFailed = true;
                        }
                        notSentCount++;
                    }
                }
                if (firstNotSent != null) {
                    if (anySaveFailed) {
                        if (notSentCount > 1) {
                            String countLine = waitingManyText != null
                                    ? waitingManyText.apply(notSentCount)
                                    : formatWaitingCount(notSentCount);
                            return new CardState(Kind.RETRY_NOT_SENT,
                                    saveWhy + " " + countLine,
                                    "", firstNotSent.id, notSentCount, false, true);
                        }
                        return new CardState(Kind.RETRY_NOT_SENT, saveWhy,
                                "", firstNotSent.id, 1, false, true);
                    }
                    String why = firstNotSent.reason.isEmpty() ? MSG_CHECK_FAILED : firstNotSent.reason;
                    if (notSentCount > 1) {
                        String countLine = waitingManyText != null
                                ? waitingManyText.apply(notSentCount)
                                : formatWaitingCount(notSentCount);
                        return new CardState(Kind.RETRY_NOT_SENT,
                                why + " " + countLine + " " + safe(keptManyText),
                                "", firstNotSent.id, notSentCount, false, true);
                    }
                    return new CardState(Kind.RETRY_NOT_SENT,
                            why + " " + safe(keptOneText),
                            "", firstNotSent.id, 1, false, true);
                }
            }
            if (hasPendingContinuation) {
                return new CardState(Kind.STOPPED_AFTER_ACTION, safe(stoppedText), true, false);
            }
            if (interrupted) {
                return new CardState(Kind.INTERRUPTED, safe(interruptedText), true, false);
            }
            return new CardState(Kind.NONE, "", false, false);
        }

        /** Dismiss is only allowed when no saved send is waiting to be retried or in flight. */
        static boolean canDismiss(List<SavedSend> pendingSends) {
            if (pendingSends == null) return true;
            for (SavedSend s : pendingSends) {
                if (s != null && (s.state == SendState.NOT_SENT
                        || s.state == SendState.UNCERTAIN
                        || s.state == SendState.STARTING)) {
                    return false;
                }
            }
            return true;
        }
    }

    // ------------------------------------------------------------------ which request a pong answers (finding 6)

    /**
     * Deadline for a single ping (35 s): shorter than {@link #CHECK_TIMEOUT_MS} (45 s) so a hung helper
     * always fails and advances the queue before the SendGate check times out.
     */
    static final long PING_DEADLINE_MS = 35_000L;

    /**
     * The pings asked for and the one in flight, so that a pong counts only for the request it answers.
     * Plain Java: {@link Models} calls this, and the JVM tests drive it.
     *
     * <p>Every state change happens under {@code lock}; every callback ({@code onDone}, {@code start},
     * {@code onTimeoutKill}, and scheduler calls) runs strictly outside {@code lock} to prevent deadlocks.
     * Every ping has a bounded deadline ({@link #PING_DEADLINE_MS} in production): at the deadline it ends
     * as failed, asks the caller to end the helper process, and starts the next queued ping.
     * Because {@link Helper#sync} writes the current helper before every run, pongs without an id can only
     * come from an older helper or an untracked startup ping and are ignored.
     */
    static final class PingBook {
        static final class Request {
            final String id;
            private final java.util.function.Consumer<Boolean> onDone;
            boolean answered, over;
            Object deadlineHandle;

            Request(String id, java.util.function.Consumer<Boolean> onDone) {
                this.id = id;
                this.onDone = onDone;
            }
        }

        private final Object lock = new Object();
        private final java.util.ArrayDeque<Request> waiting = new java.util.ArrayDeque<>();
        private Request inFlight;
        private long seq;
        private final long deadlineMs;
        private final SendGate.Scheduler scheduler;
        private final java.util.function.Consumer<Request> start;
        private final java.util.function.Consumer<Request> onTimeoutKill;

        PingBook(Runnable start) {
            this(0L, null, start == null ? null : r -> start.run(), null);
        }

        PingBook(long deadlineMs, SendGate.Scheduler scheduler,
                 java.util.function.Consumer<Request> start,
                 java.util.function.Consumer<Request> onTimeoutKill) {
            this.deadlineMs = deadlineMs;
            this.scheduler = scheduler;
            this.start = start;
            this.onTimeoutKill = onTimeoutKill;
        }

        /** A new request: it starts now when nothing is in flight, else when the one before it has ended. */
        Request add(java.util.function.Consumer<Boolean> onDone) {
            final Request r;
            final boolean shouldStart;
            synchronized (lock) {
                r = new Request("m" + (++seq), onDone);
                waiting.add(r);
                shouldStart = (inFlight == null);
                if (shouldStart) inFlight = waiting.poll();
            }
            if (shouldStart) begin(r);
            return r;
        }

        /** The request in flight, or null. */
        Request inFlight() {
            synchronized (lock) {
                return inFlight;
            }
        }

        /** True while a request is in flight or waits its turn. */
        boolean busy() {
            synchronized (lock) {
                return inFlight != null || !waiting.isEmpty();
            }
        }

        /**
         * A pong came (id: the request it answers). Pongs without an id are ignored because
         * {@link Helper#sync} installs the current helper before every run.
         * Returns true when it answered the in-flight request.
         */
        boolean pong(String id, boolean ok) {
            return pong(id, ok, null);
        }

        /**
         * Same as {@link #pong(String, boolean)}, running {@code beforeDone} strictly after claiming
         * this request under the lock and strictly before invoking {@code onDone} (and outside the lock).
         */
        boolean pong(String id, boolean ok, Runnable beforeDone) {
            if (id == null || id.isEmpty()) return false;
            final Request r;
            synchronized (lock) {
                r = inFlight;
                if (r == null || r.answered || r.over || !id.equals(r.id)) return false;
            }
            return finish(r, ok, true, false, beforeDone);
        }

        /** This request's helper exited and its grace ran out without an answer. True when it ended one. */
        boolean ended(Request r) {
            return finish(r, false, false, false, null);
        }

        /** This request reached its deadline without an answer. True when it ended one. */
        boolean timeout(Request r) {
            return finish(r, false, false, true, null);
        }

        private void begin(final Request r) {
            Object handle = null;
            if (scheduler != null && deadlineMs > 0) {
                handle = scheduler.schedule(deadlineMs, () -> timeout(r));
            }
            boolean alreadyOver;
            synchronized (lock) {
                alreadyOver = r.over;
                if (!alreadyOver) r.deadlineHandle = handle;
            }
            if (alreadyOver) {
                if (handle != null && scheduler != null) scheduler.cancel(handle);
                return;
            }
            if (start != null) start.accept(r);
        }

        private boolean finish(Request r, boolean ok, boolean isPong, boolean timedOut, Runnable beforeDone) {
            if (r == null) return false;
            Object handleToCancel;
            Request nextToStart = null;
            synchronized (lock) {
                if (r.over) return false;
                if (isPong && (inFlight != r || r.answered)) return false;
                if (isPong) r.answered = true;
                r.over = true;
                handleToCancel = r.deadlineHandle;
                r.deadlineHandle = null;
                if (inFlight == r) {
                    inFlight = waiting.poll();
                    nextToStart = inFlight;
                } else {
                    waiting.remove(r);
                }
            }
            // All callbacks and scheduler calls run outside lock.
            if (handleToCancel != null && scheduler != null) scheduler.cancel(handleToCancel);
            try {
                if (beforeDone != null) beforeDone.run();
                if (timedOut && onTimeoutKill != null) onTimeoutKill.accept(r);
                if (r.onDone != null) r.onDone.accept(ok);
            } finally {
                if (nextToStart != null) begin(nextToStart);
            }
            return true;
        }
    }

    /**
     * Guards OpenCode's model list against concurrent {@code ping} and {@code ping-opencode} races:
     * an older full ping can never overwrite a newer list, and a full ping never marks an untrusted list trusted.
     */
    static final class OpencodeListGuard {
        private final Object lock = new Object();
        private long lastSeq;
        private long epoch;

        /** Current install generation: captured before starting a query so pre-reset answers are ignored. */
        long epoch() {
            synchronized (lock) {
                return epoch;
            }
        }

        /** Resets the sequence counter after Linux is installed again with a fresh home directory. */
        void reset() {
            synchronized (lock) {
                lastSeq = 0L;
                epoch++;
            }
        }

        /** Returns true if a quick check's list update should be persisted/applied. */
        boolean acceptQuick(long seq, boolean ocOk) {
            return acceptQuick(epoch(), seq, ocOk);
        }

        /** Epoch-checked quick check: rejects any answer from before the most recent {@link #reset()}. */
        boolean acceptQuick(long queryEpoch, long seq, boolean ocOk) {
            synchronized (lock) {
                if (queryEpoch != epoch) return false;
                if (seq > 0) {
                    if (seq < lastSeq) return false;
                    lastSeq = seq;
                    return ocOk;
                }
                return lastSeq == 0 && ocOk;
            }
        }

        /** Returns true if a full ping's OpenCode list update should be persisted/applied (picker only). */
        boolean acceptFullPing(long seq, boolean ocOk) {
            return acceptFullPing(epoch(), seq, ocOk);
        }

        /** Epoch-checked full ping: rejects any answer from before the most recent {@link #reset()}. */
        boolean acceptFullPing(long queryEpoch, long seq, boolean ocOk) {
            synchronized (lock) {
                if (queryEpoch != epoch) return false;
                if (seq > 0) {
                    if (seq <= lastSeq) return false;
                    lastSeq = seq;
                    return ocOk;
                }
                return lastSeq == 0 && ocOk;
            }
        }

        /** True if {@code seq} is strictly older than an already-observed OpenCode query. */
        boolean isStale(long seq) {
            synchronized (lock) {
                return seq > 0 && seq < lastSeq;
            }
        }

        long lastSeq() {
            synchronized (lock) {
                return lastSeq;
            }
        }
    }

    /**
     * Plain-Java router for {@code maya_opencode_pong} and {@code maya_pong} so {@link MayaService#onEvent}
     * commits only the OpenCode fields for the quick check, and JVM tests can verify the production path.
     */
    static final class PongRouter {
        interface Sink {
            void onOpencodePong(String omJson, boolean ocOk, boolean hasNonEmptyList,
                                boolean ocUpdating, long ocSeq, String req);
            void onFullPingStart();
            void onFullPingOpencode(String omJson, boolean ocOk, long ocSeq);
            void onFullPingOtherModels();
        }

        private PongRouter() {
        }

        static boolean isOpencodePong(String type) {
            return "maya_opencode_pong".equals(type);
        }

        static boolean isFullPong(String type) {
            return "maya_pong".equals(type);
        }

        static boolean route(String type, String omJson, boolean ocOk, boolean hasNonEmptyList,
                             boolean ocUpdating, long ocSeq, String req, Sink sink) {
            if (isOpencodePong(type)) {
                sink.onOpencodePong(omJson, ocOk, hasNonEmptyList, ocUpdating, ocSeq, req);
                return true;
            }
            if (isFullPong(type)) {
                sink.onFullPingStart();
                sink.onFullPingOpencode(omJson, ocOk, ocSeq);
                sink.onFullPingOtherModels();
                return true;
            }
            return false;
        }
    }

    /**
     * Plain-Java gate in front of {@link ChatHub#send} (E2 review-3 Findings 1, 3, 4, 5, 6, 8; review-final 1-4).
     *
     * <p>Used directly in production by {@link ChatHub} and driven directly in JVM tests.
     * Checking is its own state (never {@code ses.running}). The gate holds an ordered list of complete
     * sends: no two sends are ever merged, so each keeps its exact sender kind, shown text, prompt
     * (a /skill's or Continue's instructions included), files, Linux paths, resuming flag and who it
     * goes to. What a person sent (USER and CONTINUE) is saved whole, as the list, in the chat's own
     * record; an entry leaves that list only when its send has been accepted. A failed check leaves
     * every entry as "not sent"; "Try again" sends exactly those, in order, with no second bubble,
     * and a new message never overwrites, clears or silently sends them. When the check passes, the
     * sends drain in order through the ordinary {@code send} path, so every guard, {@code dev="rule"},
     * Auto route, team brief, lite history, handover and continuation apply identically.
     */
    static final class SendGate {
        enum SenderKind {
            USER,
            RULE,
            RECHECK,
            SCHEDULED,
            HELPER,
            MEMBER,
            CARRY_ON,
            CONTINUE,
            LATE_NOTE
        }

        static final class QueuedSend {
            /** This send's own mark in the chat's saved list (it leaves only when this very send is accepted). */
            final String id;
            final SenderKind kind;
            final String text;
            final String prompt;
            final List<String> files;
            final List<String> linux;
            final boolean scheduled;
            final boolean rule;
            final boolean sendingOwn;
            final boolean resuming;
            final boolean quiet;
            final String sendingTo;
            final String sendingAlso;
            final boolean sendingToLeader;
            final boolean bubbleAlreadyShown;
            /** Full STOP_AFTER_ACTION continuation record carried by this send (null otherwise). */
            final ContinuationRecord continuation;
            /** True when sent from a shop-choice button (marks the job as a shopping look-up by kind). */
            final boolean shopLookUp;
            /** One-shop browser allow site carried across SendGate for "Check <shop> in the browser". */
            final String shopBrowserSite;
            ReturnToChat.Surface returnSurface;

            QueuedSend(SenderKind kind, String text, String prompt,
                       List<String> files, List<String> linux,
                       boolean scheduled, boolean rule, boolean sendingOwn,
                       boolean resuming, boolean quiet,
                       String sendingTo, String sendingAlso, boolean sendingToLeader,
                       boolean bubbleAlreadyShown) {
                this(newSendId(), kind, text, prompt, files, linux, scheduled, rule, sendingOwn, resuming,
                        quiet, sendingTo, sendingAlso, sendingToLeader, bubbleAlreadyShown, null, false, "");
            }

            QueuedSend(String id, SenderKind kind, String text, String prompt,
                       List<String> files, List<String> linux,
                       boolean scheduled, boolean rule, boolean sendingOwn,
                       boolean resuming, boolean quiet,
                       String sendingTo, String sendingAlso, boolean sendingToLeader,
                       boolean bubbleAlreadyShown) {
                this(id, kind, text, prompt, files, linux, scheduled, rule, sendingOwn, resuming,
                        quiet, sendingTo, sendingAlso, sendingToLeader, bubbleAlreadyShown, null, false, "");
            }

            QueuedSend(String id, SenderKind kind, String text, String prompt,
                       List<String> files, List<String> linux,
                       boolean scheduled, boolean rule, boolean sendingOwn,
                       boolean resuming, boolean quiet,
                       String sendingTo, String sendingAlso, boolean sendingToLeader,
                       boolean bubbleAlreadyShown, ContinuationRecord continuation) {
                this(id, kind, text, prompt, files, linux, scheduled, rule, sendingOwn, resuming,
                        quiet, sendingTo, sendingAlso, sendingToLeader, bubbleAlreadyShown, continuation, false, "");
            }

            QueuedSend(String id, SenderKind kind, String text, String prompt,
                       List<String> files, List<String> linux,
                       boolean scheduled, boolean rule, boolean sendingOwn,
                       boolean resuming, boolean quiet,
                       String sendingTo, String sendingAlso, boolean sendingToLeader,
                       boolean bubbleAlreadyShown, ContinuationRecord continuation,
                       boolean shopLookUp, String shopBrowserSite) {
                this.id = id == null || id.isEmpty() ? newSendId() : id;
                this.kind = kind == null ? SenderKind.USER : kind;
                this.text = safe(text);
                this.prompt = prompt;
                this.files = files == null ? new ArrayList<String>() : new ArrayList<>(files);
                this.linux = linux == null ? new ArrayList<String>() : new ArrayList<>(linux);
                this.scheduled = scheduled;
                this.rule = rule || this.kind == SenderKind.RULE || this.kind == SenderKind.RECHECK;
                this.sendingOwn = sendingOwn || this.kind == SenderKind.CARRY_ON;
                this.resuming = resuming || this.kind == SenderKind.CONTINUE;
                this.quiet = quiet;
                this.sendingTo = sendingTo;
                this.sendingAlso = sendingAlso;
                this.sendingToLeader = sendingToLeader;
                this.bubbleAlreadyShown = bubbleAlreadyShown;
                this.continuation = (continuation != null && continuation.present()) ? continuation : null;
                this.shopLookUp = shopLookUp;
                this.shopBrowserSite = safe(shopBrowserSite);
            }

            /** What a person sent: their own message, or Continue. The chat saves these whole. */
            boolean isPersonSend() {
                return kind == SenderKind.USER || kind == SenderKind.CONTINUE;
            }

            /** The send goes as the person's own message (Auto picks its route, a limit hands it on). */
            boolean isUserSend() {
                return isPersonSend();
            }

            /** The same send, its bubble already in the chat: the replay never shows it a second time. */
            QueuedSend shown() {
                QueuedSend shown = new QueuedSend(id, kind, text, prompt, files, linux, scheduled, rule, sendingOwn,
                        resuming, quiet, sendingTo, sendingAlso, sendingToLeader, true, continuation,
                        shopLookUp, shopBrowserSite);
                shown.returnSurface = returnSurface;
                return shown;
            }
        }

        interface Store {
            boolean chatExists(String chatId);
            String backendOf(String chatId);
            /** The person's sends this chat holds as not accepted, oldest first. */
            List<SavedSend> savedSends(String chatId);
            /** Replaces the chat's saved list with these sends, in this order. */
            void saveSends(String chatId, List<SavedSend> sends);
        }

        /** Result of preparing a person's saved send synchronously before persisting {@link SendState#STARTING}. */
        static final class PreparedSend {
            /** Accepted immediately without launching a helper (e.g. appended as a note in a running chat). */
            final boolean acceptedNow;
            /** Refusal reason if rejected synchronously before launching; null otherwise. */
            final String error;
            /** Helper launch action to run strictly AFTER {@link SendState#STARTING} is on disk. */
            final java.util.function.Supplier<String> launcher;
            /** Optional cleanup (e.g. Auto route rollback) when save fails, or Stop/delete cancels before launch. */
            final Runnable onAbort;

            private PreparedSend(boolean acceptedNow, String error,
                                 java.util.function.Supplier<String> launcher, Runnable onAbort) {
                this.acceptedNow = acceptedNow;
                this.error = error;
                this.launcher = launcher;
                this.onAbort = onAbort;
            }

            static PreparedSend accepted() {
                return new PreparedSend(true, null, null, null);
            }

            static PreparedSend refused(String error) {
                return new PreparedSend(false, error == null ? MSG_CHECK_FAILED : error, null, null);
            }

            static PreparedSend launch(java.util.function.Supplier<String> launcher) {
                return new PreparedSend(false, null, launcher, null);
            }

            static PreparedSend launch(java.util.function.Supplier<String> launcher, Runnable onAbort) {
                return new PreparedSend(false, null, launcher, onAbort);
            }
        }

        /**
         * The exact "save STARTING -> flush on disk -> launch -> accept / refuse" order for one saved send
         * (E2 review-final2 point 1). Plain Java: {@link SendGate} and {@link ChatHub} run this, and JVM tests
         * drive it directly.
         */
        static final class LaunchOrder {
            interface Host {
                boolean isStillActive();
                /** Updates the send's saved entry to STARTING and invokes {@code onSaved} once on disk (or false on failure). */
                void persistStarting(String chatId, String sendId, java.util.function.Consumer<Boolean> onSaved);
                /** Removes the send from the saved list and saves. */
                void accept(String chatId, String sendId);
                /** Moves the send back to NOT_SENT with {@code reason} and saves. */
                void refuse(String chatId, String sendId, String reason);
            }

            private LaunchOrder() {
            }

            static void execute(final String chatId, final QueuedSend item, final PreparedSend prepared,
                                final Host host, final java.util.function.Consumer<String> onDone) {
                if (prepared == null) {
                    host.refuse(chatId, item.id, MSG_CHECK_FAILED);
                    onDone.accept(MSG_CHECK_FAILED);
                    return;
                }
                if (prepared.acceptedNow) {
                    host.accept(chatId, item.id);
                    onDone.accept(null);
                    return;
                }
                if (prepared.error != null) {
                    host.refuse(chatId, item.id, prepared.error);
                    onDone.accept(prepared.error);
                    return;
                }
                if (prepared.launcher == null) {
                    host.refuse(chatId, item.id, MSG_CHECK_FAILED);
                    onDone.accept(MSG_CHECK_FAILED);
                    return;
                }
                host.persistStarting(chatId, item.id, saved -> {
                    if (!host.isStillActive()) {
                        if (prepared.onAbort != null) prepared.onAbort.run();
                        return;
                    }
                    if (!Boolean.TRUE.equals(saved)) {
                        if (prepared.onAbort != null) prepared.onAbort.run();
                        host.refuse(chatId, item.id, MSG_SAVE_FAILED);
                        onDone.accept(MSG_SAVE_FAILED);
                        return;
                    }
                    String err;
                    try {
                        err = prepared.launcher.get();
                    } catch (RuntimeException e) {
                        err = e.getMessage() == null || e.getMessage().isEmpty()
                                ? MSG_CHECK_FAILED : e.getMessage();
                    }
                    if (err == null) {
                        host.accept(chatId, item.id);
                    } else {
                        host.refuse(chatId, item.id, err);
                    }
                    onDone.accept(err);
                });
            }
        }

        interface RefreshDone {
            void done(boolean liveOk, boolean catOk);
        }

        interface Network {
            void startRefresh(String chatId, int token, RefreshDone onDone);
        }

        interface Scheduler {
            Object schedule(long delayMs, Runnable task);
            void cancel(Object handle);
        }

        interface Replay {
            Selection resolveNow(String chatId);
            /** The check began: the chat shows it. */
            void onChecking(String chatId, String status);
            /**
             * The check is over. Nothing is told to anyone here: a send starting or failing below is the one step
             * from checking to running, or to failed (no listener hears a chat that is neither).
             */
            void onCheckSettled(String chatId);
            /** The step is over: its sends went, or they failed. Everyone is told once, here. */
            void onDrainEnd(String chatId);
            /**
             * Saves the person's bubble AND the updated saved-send list in one atomic chat save,
             * so no moment exists where only one of them is on disk (E2 review-final2 point 1).
             */
            void onQueuedUserBubbleAndSave(String chatId, QueuedSend item, List<SavedSend> sends);
            /**
             * Replaces the chat's saved list with {@code sends} (containing the entry marked
             * {@link SendState#STARTING}) and invokes {@code onDone} once that snapshot is synced on disk
             * (or with {@code false} if writing failed), without blocking the caller thread.
             */
            default void saveSendsAndWait(String chatId, List<SavedSend> sends,
                                          java.util.function.Consumer<Boolean> onDone) {
                if (onDone != null) onDone.accept(true);
            }
            /**
             * Validates and prepares a saved send before persisting {@link SendState#STARTING}.
             * Defaults to running {@link #replayOne} directly inside the launcher.
             */
            default PreparedSend prepareLaunch(String chatId, QueuedSend item) {
                return PreparedSend.launch(() -> replayOne(chatId, item));
            }
            /** Replays through the ordinary send path. Null: the send was accepted; else the plain reason it was not. */
            String replayOne(String chatId, QueuedSend item);
            void onUserFailed(String chatId, QueuedSend item, String error, boolean offerRetry);
            void onNonUserFailed(String chatId, QueuedSend item, String error);
            /** Reason shown when the live OpenCode list refresh fails (e.g. OpenCode is updating). */
            default String unavailableReason(String chatId) {
                return MSG_CHECK_FAILED;
            }
            /** Called when an existing saved send's reason changed (late save failure or later save success). */
            default void onSavedReasonChanged(String chatId) {
            }
        }

        private static final class Entry {
            final int token;
            final List<QueuedSend> queue = new ArrayList<>();
            Object timeoutHandle;
            Runnable pendingAbort;
            boolean checking;
            boolean draining;
            boolean cancelled;

            Entry(int token) {
                this.token = token;
                this.checking = true;
            }
        }

        private final Store store;
        private final Network network;
        private final Scheduler scheduler;
        private final Replay replay;
        private final Map<String, Entry> entries = new HashMap<>();
        private final Map<String, Map<String, String>> savedReasonBeforeSaveFail = new HashMap<>();
        private int nextToken = 1;

        SendGate(Store store, Network network, Scheduler scheduler, Replay replay) {
            this.store = store;
            this.network = network;
            this.scheduler = scheduler;
            this.replay = replay;
        }

        synchronized boolean isChecking(String chatId) {
            Entry e = entries.get(chatId);
            return e != null && (e.checking || e.draining);
        }

        synchronized int queuedCount(String chatId) {
            Entry e = entries.get(chatId);
            return e == null ? 0 : e.queue.size();
        }

        /** A send that arrives while a check or launch-save is going on: it joins the list whole, and never merges with another. */
        synchronized void enqueue(String chatId, QueuedSend incoming) {
            if (chatId == null || incoming == null || !store.chatExists(chatId)) return;
            Entry e = entries.get(chatId);
            if (e == null || (!e.checking && !e.draining)) {
                beginCheck(chatId, incoming);
                return;
            }
            e.queue.add(held(chatId, incoming));
        }

        /**
         * What a person sent joins the chat's saved list whole, and its bubble shows now unless it is already there,
         * in ONE chat save so no moment exists where only one of them is on disk.
         * Returns the send as the gate's list holds it: once its bubble is in the chat, the replay never adds a second.
         */
        private QueuedSend held(String chatId, QueuedSend item) {
            if (!item.isPersonSend()) return item;
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            all.add(SavedSend.of(item, SendState.WAITING, ""));
            if (!item.bubbleAlreadyShown) replay.onQueuedUserBubbleAndSave(chatId, item, all);
            else store.saveSends(chatId, all);
            return item.shown();
        }

        /** Starts a fresh unthrottled check for {@code chatId} holding {@code first} at the head. */
        synchronized int beginCheck(final String chatId, QueuedSend first) {
            if (chatId == null || first == null || !store.chatExists(chatId)) return -1;
            dropEntryLocked(chatId);
            final int token = nextToken++;
            Entry e = new Entry(token);
            e.queue.add(held(chatId, first));
            entries.put(chatId, e);
            return start(chatId, e, token);
        }

        /**
         * "Try again": the check is repeated for ONLY the sends marked {@link SendState#NOT_SENT}, in order,
         * with no second bubble. {@link SendState#UNCERTAIN} entries are NEVER part of Try again and remain
         * saved until the person chooses "Send again" or "Don't send" for each one.
         */
        synchronized int retry(String chatId) {
            if (chatId == null || !store.chatExists(chatId)) return -1;
            if (isChecking(chatId)) return -1;
            List<SavedSend> saved = store.savedSends(chatId);
            List<SavedSend> notSent = new ArrayList<>();
            for (SavedSend s : saved) {
                if (s != null && s.state == SendState.NOT_SENT) notSent.add(s);
            }
            if (notSent.isEmpty()) return -1;
            dropEntryLocked(chatId);
            final int token = nextToken++;
            Entry e = new Entry(token);
            for (SavedSend s : notSent) e.queue.add(s.toQueued());
            entries.put(chatId, e);
            return start(chatId, e, token);
        }

        /**
         * "Send again" on one specific {@link SendState#UNCERTAIN} entry: checks and sends ONLY that entry.
         * Other UNCERTAIN and NOT_SENT entries stay untouched in the chat's saved list.
         */
        synchronized int retryUncertain(String chatId, String sendId) {
            if (chatId == null || sendId == null || sendId.isEmpty() || !store.chatExists(chatId)) return -1;
            if (isChecking(chatId)) return -1;
            SavedSend target = null;
            for (SavedSend s : store.savedSends(chatId)) {
                if (s != null && s.state == SendState.UNCERTAIN && sendId.equals(s.id)) {
                    target = s;
                    break;
                }
            }
            if (target == null) return -1;
            dropEntryLocked(chatId);
            final int token = nextToken++;
            Entry e = new Entry(token);
            e.queue.add(target.toQueued());
            entries.put(chatId, e);
            return start(chatId, e, token);
        }

        private int start(final String chatId, Entry e, final int token) {
            replay.onChecking(chatId, MSG_CHECKING);
            if (scheduler != null) {
                e.timeoutHandle = scheduler.schedule(CHECK_TIMEOUT_MS,
                        () -> onTimeout(chatId, token));
            }
            network.startRefresh(chatId, token,
                    (liveOk, catOk) -> onRefreshComplete(chatId, token, liveOk, catOk));
            return token;
        }

        /** Called when both live list and catalogue refresh have completed (or failed). */
        boolean onRefreshComplete(String chatId, int token) {
            return onRefreshComplete(chatId, token, true, true);
        }

        /**
         * Called when both live list and catalogue refresh have completed with explicit freshness flags.
         * Never trusts a stale cached live list or catalogue when {@code liveOk} or {@code catOk} is false
         * (unless the chat switched away from OpenCode or now uses the user's own picked model).
         */
        boolean onRefreshComplete(String chatId, int token, boolean liveOk, boolean catOk) {
            final Entry e;
            final List<QueuedSend> drained;
            final String backend;
            synchronized (this) {
                if (chatId == null || !store.chatExists(chatId)) {
                    dropEntryLocked(chatId);
                    return false;
                }
                e = entries.get(chatId);
                if (e == null || !e.checking || e.token != token) return false;
                if (e.timeoutHandle != null && scheduler != null) scheduler.cancel(e.timeoutHandle);
                e.timeoutHandle = null;
                e.checking = false;
                e.draining = true;
                drained = new ArrayList<>(e.queue);
                e.queue.clear();
                backend = store.backendOf(chatId);
            }
            final boolean[] anyStarted = {false};
            boolean async = false;
            try {
                replay.onCheckSettled(chatId);
                // Finding 4: if backend changed away from opencode, send on the new backend instead of dropping.
                if ("opencode".equals(backend)) {
                    Selection sel = replay.resolveNow(chatId);
                    boolean userChoiceAllowed = sel != null && sel.isUserChoice && sel.allowed();
                    if (!userChoiceAllowed && (!liveOk || !catOk)) {
                        String why = !liveOk ? replay.unavailableReason(chatId) : MSG_CHECK_FAILED;
                        failQueue(chatId, drained, why, true);
                        return false;
                    }
                    if (sel == null || !sel.allowed()) {
                        String reason = sel == null || sel.reason.isEmpty() ? MSG_CHECK_FAILED : sel.reason;
                        boolean retryable = sel == null || sel.stopKind == StopKind.LIST_UNAVAILABLE;
                        failQueue(chatId, drained, reason, retryable);
                        return false;
                    }
                }
                async = drainNext(chatId, e, drained, 0, anyStarted);
                return anyStarted[0];
            } finally {
                if (!async) {
                    finishDrain(chatId, e);
                }
            }
        }

        /**
         * Drains {@code drained} starting at {@code index}. Returns {@code true} if continuing asynchronously
         * (waiting for {@link SendState#STARTING} to be synced on disk before calling {@code launcher}).
         */
        private boolean drainNext(final String chatId, final Entry e, final List<QueuedSend> drained,
                                  final int index, final boolean[] anyStarted) {
            int i = index;
            while (i < drained.size()) {
                synchronized (this) {
                    if (e.cancelled || entries.get(chatId) != e) return false;
                    // Drain any items enqueued while we were waiting on disk flush.
                    if (!e.queue.isEmpty()) {
                        drained.addAll(e.queue);
                        e.queue.clear();
                    }
                }
                if (!store.chatExists(chatId)) return false;
                final QueuedSend item = drained.get(i);
                final int nextIndex = i + 1;
                if (!item.isPersonSend()) {
                    String err = replay.replayOne(chatId, item);
                    if (err == null) {
                        anyStarted[0] = true;
                    } else {
                        replay.onNonUserFailed(chatId, item, err);
                    }
                    i = nextIndex;
                    continue;
                }
                PreparedSend rawPrepared = replay.prepareLaunch(chatId, item);
                final java.util.concurrent.atomic.AtomicBoolean abortRan =
                        new java.util.concurrent.atomic.AtomicBoolean();
                final Runnable abortOnce = rawPrepared != null && rawPrepared.onAbort != null
                        ? () -> { if (abortRan.compareAndSet(false, true)) rawPrepared.onAbort.run(); }
                        : null;
                final PreparedSend prepared;
                if (rawPrepared != null && rawPrepared.launcher != null) {
                    prepared = PreparedSend.launch(() -> {
                        synchronized (SendGate.this) {
                            if (e.pendingAbort == abortOnce) e.pendingAbort = null;
                        }
                        return rawPrepared.launcher.get();
                    }, abortOnce);
                } else {
                    prepared = rawPrepared;
                }
                if (abortOnce != null) {
                    synchronized (this) {
                        if (entries.get(chatId) == e && !e.cancelled) {
                            e.pendingAbort = abortOnce;
                        }
                    }
                }
                final boolean[] completedSync = {false};
                LaunchOrder.Host host = new LaunchOrder.Host() {
                    @Override
                    public boolean isStillActive() {
                        synchronized (SendGate.this) {
                            return !e.cancelled && entries.get(chatId) == e && store.chatExists(chatId);
                        }
                    }

                    @Override
                    public void persistStarting(String cid, String sendId,
                                                java.util.function.Consumer<Boolean> onSaved) {
                        List<SavedSend> updated = markStarting(cid, item);
                        replay.saveSendsAndWait(cid, updated, onSaved);
                    }

                    @Override
                    public void accept(String cid, String sendId) {
                        accepted(cid, item);
                    }

                    @Override
                    public void refuse(String cid, String sendId, String reason) {
                        refused(cid, item, reason);
                    }
                };
                LaunchOrder.execute(chatId, item, prepared, host, err -> {
                    synchronized (SendGate.this) {
                        if (e.pendingAbort == abortOnce) e.pendingAbort = null;
                    }
                    if (err == null) {
                        anyStarted[0] = true;
                    } else {
                        replay.onUserFailed(chatId, item, err, true);
                    }
                    if (!completedSync[0]) {
                        // Still on this call stack: loop continues cleanly without deep recursion.
                        completedSync[0] = true;
                    } else {
                        // Completed asynchronously after saveSendsAndWait returned.
                        boolean moreAsync = false;
                        try {
                            moreAsync = drainNext(chatId, e, drained, nextIndex, anyStarted);
                        } finally {
                            if (!moreAsync) finishDrain(chatId, e);
                        }
                    }
                });
                if (!completedSync[0]) {
                    // LaunchOrder is waiting asynchronously on disk flush; mark so callback resumes drain.
                    completedSync[0] = true;
                    return true;
                }
                i = nextIndex;
            }
            return false;
        }

        private void finishDrain(String chatId, Entry e) {
            boolean shouldEnd;
            synchronized (this) {
                shouldEnd = !e.cancelled && entries.get(chatId) == e;
                if (shouldEnd) {
                    e.draining = false;
                    entries.remove(chatId);
                }
            }
            if (shouldEnd) replay.onDrainEnd(chatId);
        }

        private List<SavedSend> markStarting(String chatId, QueuedSend item) {
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            boolean found = false;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(item.id)) {
                    all.set(i, all.get(i).starting());
                    found = true;
                    break;
                }
            }
            if (!found) all.add(SavedSend.of(item, SendState.STARTING, ""));
            return all;
        }

        /** This very send was accepted: it leaves the chat's saved list. */
        private void accepted(String chatId, QueuedSend item) {
            synchronized (this) {
                clearSavedReasonLocked(chatId, item.id);
            }
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(item.id)) {
                    all.remove(i);
                    break;
                }
            }
            store.saveSends(chatId, all);
        }

        /** This very send was not accepted: it stays, whole, as not sent with the reason. */
        private void refused(String chatId, QueuedSend item, String reason) {
            if (!MSG_SAVE_FAILED.equals(reason)) {
                synchronized (this) {
                    clearSavedReasonLocked(chatId, item.id);
                }
            }
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            boolean found = false;
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id.equals(item.id)) {
                    all.set(i, all.get(i).notSentWith(reason));
                    found = true;
                    break;
                }
            }
            if (!found) all.add(SavedSend.of(item, SendState.NOT_SENT, reason));
            store.saveSends(chatId, all);
        }

        /** Watchdog fired: always ends checking cleanly so nothing ever sticks. */
        boolean onTimeout(String chatId, int token) {
            return abortWithReason(chatId, token, MSG_CHECK_TIMEOUT, true);
        }

        /**
         * Called when the asynchronous initial save of a chat containing a waiting send fails.
         * While checking, aborts the check immediately with {@link #MSG_SAVE_FAILED} (no new waiting step).
         * After the check ended, if that entry is still {@link SendState#NOT_SENT}, changes only that
         * entry's reason to {@link #MSG_SAVE_FAILED} so the card never claims it is kept on disk.
         * If the message was already launched, sent, or removed, changes nothing.
         */
        boolean onSaveFailed(String chatId, String sendId) {
            if (chatId == null || sendId == null || sendId.isEmpty()) return false;
            final int token;
            final boolean abortChecking;
            synchronized (this) {
                Entry e = entries.get(chatId);
                if (e != null && e.checking && containsSend(e.queue, sendId)) {
                    token = e.token;
                    abortChecking = true;
                } else {
                    token = -1;
                    abortChecking = false;
                }
            }
            if (abortChecking) {
                return abortWithReason(chatId, token, MSG_SAVE_FAILED, true);
            }
            if (!store.chatExists(chatId)) return false;
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            boolean updated = false;
            for (int i = 0; i < all.size(); i++) {
                SavedSend s = all.get(i);
                if (s != null && sendId.equals(s.id)) {
                    if (s.state == SendState.NOT_SENT && !MSG_SAVE_FAILED.equals(s.reason)) {
                        synchronized (this) {
                            Map<String, String> byId = savedReasonBeforeSaveFail.get(chatId);
                            if (byId == null) {
                                byId = new HashMap<>();
                                savedReasonBeforeSaveFail.put(chatId, byId);
                            }
                            byId.put(sendId, s.reason);
                        }
                        all.set(i, s.notSentWith(MSG_SAVE_FAILED));
                        updated = true;
                    }
                    break;
                }
            }
            if (!updated) return false;
            store.saveSends(chatId, all);
            replay.onSavedReasonChanged(chatId);
            return true;
        }

        /**
         * Called when a later save succeeds with {@code sendIds} in it. Takes {@link #MSG_SAVE_FAILED}
         * off any matching {@link SendState#NOT_SENT} entry (restoring its prior reason, or
         * {@link #MSG_CHECK_FAILED}) so the card stops claiming the message could not be saved.
         */
        boolean onSaveSucceeded(String chatId, java.util.Collection<String> sendIds) {
            if (chatId == null || sendIds == null || sendIds.isEmpty() || !store.chatExists(chatId)) return false;
            List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
            boolean updated = false;
            for (int i = 0; i < all.size(); i++) {
                SavedSend s = all.get(i);
                if (s == null || !sendIds.contains(s.id)) continue;
                String prev;
                synchronized (this) {
                    prev = clearSavedReasonLocked(chatId, s.id);
                }
                if (s.state == SendState.NOT_SENT && MSG_SAVE_FAILED.equals(s.reason)) {
                    String restored = (prev == null || prev.isEmpty() || MSG_SAVE_FAILED.equals(prev))
                            ? MSG_CHECK_FAILED : prev;
                    all.set(i, s.notSentWith(restored));
                    updated = true;
                }
            }
            if (!updated) return false;
            store.saveSends(chatId, all);
            replay.onSavedReasonChanged(chatId);
            return true;
        }

        private String clearSavedReasonLocked(String chatId, String sendId) {
            Map<String, String> byId = savedReasonBeforeSaveFail.get(chatId);
            if (byId == null) return null;
            String prev = byId.remove(sendId);
            if (byId.isEmpty()) savedReasonBeforeSaveFail.remove(chatId);
            return prev;
        }

        private static boolean containsSend(List<QueuedSend> queue, String sendId) {
            if (queue == null || sendId == null) return false;
            for (QueuedSend q : queue) {
                if (q != null && sendId.equals(q.id)) return true;
            }
            return false;
        }

        /** User tapped Stop while checking (or waiting for STARTING to reach disk before launch). */
        boolean stop(String chatId) {
            final int token;
            final boolean wasDraining;
            final List<QueuedSend> queued;
            final Runnable pendingAbort;
            synchronized (this) {
                Entry e = entries.get(chatId);
                if (e == null || (!e.checking && !e.draining)) return false;
                if (e.checking) {
                    token = e.token;
                    wasDraining = false;
                    queued = null;
                    pendingAbort = null;
                } else {
                    e.cancelled = true;
                    entries.remove(chatId);
                    token = e.token;
                    wasDraining = true;
                    queued = new ArrayList<>(e.queue);
                    e.queue.clear();
                    pendingAbort = e.pendingAbort;
                    e.pendingAbort = null;
                }
            }
            if (!wasDraining) return abortWithReason(chatId, token, MSG_CHECK_STOPPED, true);
            // Any entry left STARTING was not launched yet (cancelled before callback ran): restore Auto (if unchanged) and mark NOT_SENT.
            try {
                if (pendingAbort != null) pendingAbort.run();
                List<SavedSend> all = new ArrayList<>(store.savedSends(chatId));
                boolean changed = false;
                for (int i = 0; i < all.size(); i++) {
                    if (all.get(i).state == SendState.STARTING) {
                        all.set(i, all.get(i).notSentWith(MSG_CHECK_STOPPED));
                        changed = true;
                    }
                }
                if (changed) store.saveSends(chatId, all);
                failQueue(chatId, queued, MSG_CHECK_STOPPED, true);
            } finally {
                replay.onDrainEnd(chatId);
            }
            return true;
        }

        /** Chat deleted while checking or draining: run abort cleanup, drop queued sends and ignore late callbacks. */
        void deleted(String chatId) {
            final Runnable pendingAbort;
            synchronized (this) {
                savedReasonBeforeSaveFail.remove(chatId);
                pendingAbort = dropEntryLocked(chatId);
            }
            if (pendingAbort != null) pendingAbort.run();
        }

        private Runnable dropEntryLocked(String chatId) {
            Entry e = entries.remove(chatId);
            if (e != null) {
                e.cancelled = true;
                if (e.timeoutHandle != null && scheduler != null) {
                    scheduler.cancel(e.timeoutHandle);
                }
                Runnable abort = e.pendingAbort;
                e.pendingAbort = null;
                return abort;
            }
            return null;
        }

        private boolean abortWithReason(String chatId, int token, String reason, boolean offerRetry) {
            List<QueuedSend> drained;
            synchronized (this) {
                Entry e = entries.get(chatId);
                if (e == null || !e.checking || e.token != token) return false;
                e.cancelled = true;
                if (e.timeoutHandle != null && scheduler != null) scheduler.cancel(e.timeoutHandle);
                entries.remove(chatId);
                drained = new ArrayList<>(e.queue);
            }
            try {
                replay.onCheckSettled(chatId);
                failQueue(chatId, drained, reason, offerRetry);
            } finally {
                replay.onDrainEnd(chatId);
            }
            return true;
        }

        /** Every waiting send ends as it was, one by one: a person's stays saved as not sent, never merged. */
        private void failQueue(String chatId, List<QueuedSend> drained, String reason, boolean offerRetry) {
            for (QueuedSend item : drained) {
                if (item.isPersonSend()) {
                    refused(chatId, item, reason);
                    replay.onUserFailed(chatId, item, reason, offerRetry);
                } else {
                    replay.onNonUserFailed(chatId, item, reason);
                }
            }
        }
    }

    // ------------------------------------------------------------------ Android state & catalogue

    private static volatile List<CatalogEntry> cachedCatalogue = Collections.emptyList();
    private static volatile CatalogState cachedState = CatalogState.MISSING_OR_UNREADABLE;
    private static volatile long cachedCheckedAt = 0;
    private static volatile long cachedStamp = -1;
    private static final ExecutorService CAT_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "maya-free-catalogue");
        t.setDaemon(true);
        return t;
    });
    private static final AtomicBoolean WARMING = new AtomicBoolean();
    private static final AtomicBoolean FETCHING_CAT = new AtomicBoolean();
    private static final Object CAT_FETCH_LOCK = new Object();
    private static volatile boolean lastCatFetchOk;
    /** Models skipped until a time: the service's reset time when it gave one, else an hour's cooldown. */
    private static final Map<String, Long> LIMITED_UNTIL = new ConcurrentHashMap<>();
    /** Only the reset times the service itself gave (never the hour's cooldown), for the free-limit card. */
    private static final Map<String, Long> LIMITED_RESET_UNTIL = new ConcurrentHashMap<>();
    private static final Set<String> UNAVAILABLE = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Map<String, RunState> RUN_STATES = new ConcurrentHashMap<>();
    private static final Map<String, FailureDecision> LAST_DECISIONS = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> RUN_TOOLS = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> RUN_ACTION_LABELS = new ConcurrentHashMap<>();
    private static final Map<String, String> PENDING_CONTINUATION = new ConcurrentHashMap<>();
    private static final Map<String, Integer> CHECK_TOKENS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger NEXT_CHECK_TOKEN =
            new java.util.concurrent.atomic.AtomicInteger(1);
    /**
     * A list check failed (the ping said so, or never answered): OpenCode's model ids are not trusted for any free
     * model decision until a good list arrives (review-final finding 5). A person's own picked model is not affected:
     * it is named before the list is ever looked at.
     */
    private static volatile boolean liveListUntrusted;

    /** The answer of a list check: a good non-empty list makes the ids trusted again, any other answer untrusts them. */
    static void onLiveListResult(boolean ok) {
        liveListUntrusted = !ok;
    }

    /** True while the last list check came back good (or none has failed since). */
    static boolean liveListTrusted() {
        return !liveListUntrusted;
    }

    private static boolean isMainThread() {
        try {
            Looper main = Looper.getMainLooper();
            return main != null && Looper.myLooper() == main;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static final class RunState {
        final String model;
        final boolean isUserChoice;
        final String prompt;
        final String filesArg;
        final String devArg;
        final String effort;
        final boolean lite;
        final String folder;
        final boolean incognito;
        final Set<String> tried;
        final int switchesDone;

        RunState(String model, boolean isUserChoice, String prompt, String filesArg,
                 String devArg, String effort, boolean lite, String folder, boolean incognito,
                 Set<String> tried, int switchesDone) {
            this.model = model;
            this.isUserChoice = isUserChoice;
            this.prompt = safe(prompt);
            this.filesArg = safe(filesArg);
            this.devArg = safe(devArg);
            this.effort = safe(effort);
            this.lite = lite;
            this.folder = safe(folder);
            this.incognito = incognito;
            this.tried = new HashSet<>(tried);
            this.switchesDone = switchesDone;
        }
    }

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** True only after the user explicitly agreed to try free models that may keep sent data. */
    static boolean allowDataRetention(Context c) {
        return c != null && sp(c).getBoolean(KEY_ALLOW_RETENTION, false);
    }

    static void setAllowDataRetention(Context c, boolean allow) {
        if (c == null) return;
        sp(c).edit().putBoolean(KEY_ALLOW_RETENTION, allow).apply();
    }

    /** Clears the in-memory catalogue cache (used when models.json disappears or cannot be read). */
    static void clearCatalogueCache() {
        cachedCatalogue = Collections.emptyList();
        cachedState = CatalogState.MISSING_OR_UNREADABLE;
        cachedCheckedAt = 0;
        cachedStamp = -1;
    }

    /**
     * Reads OpenCode's live catalogue (root/.cache/opencode/models.json) when changed.
     * Clears the cache immediately if the file disappears, is empty, or cannot be parsed.
     * Call on a background thread; if called from the Android main thread it schedules an async
     * load and returns immediately without touching disk or parsing JSON.
     */
    static void refreshCatalogue(Context c) {
        if (c == null) return;
        if (isMainThread()) {
            refreshCatalogueAsync(c, null);
            return;
        }
        refreshCatalogueBlocking(c);
    }

    /** Schedules reading/parsing models.json off the main thread. */
    static void refreshCatalogueAsync(Context c, final Runnable onDone) {
        if (c == null) return;
        final Context app = c.getApplicationContext();
        if (app == null) return;
        CAT_EXEC.execute(() -> {
            refreshCatalogueBlocking(app);
            if (onDone != null) onDone.run();
        });
    }

    private static void refreshCatalogueBlocking(Context c) {
        if (c == null) return;
        long now = System.currentTimeMillis();
        try {
            File f = new File(Linux.root(c), "root/.cache/opencode/models.json");
            if (!f.isFile() || !f.canRead()) {
                clearCatalogueCache();
                return;
            }
            long stamp = f.lastModified() ^ f.length();
            if (stamp == cachedStamp && !cachedCatalogue.isEmpty()) {
                cachedState = classifyCatalog(true, true, true, cachedCatalogue.size(),
                        cachedCheckedAt > 0 ? cachedCheckedAt : f.lastModified(), now, CATALOGUE_MAX_AGE_MS);
                return;
            }
            long len = f.length();
            if (len <= 0 || len > MAX_CATALOGUE_BYTES) {
                clearCatalogueCache();
                return;
            }
            byte[] bytes = Files.readAllBytes(f.toPath());
            List<CatalogEntry> parsed = parseCatalogueJson(new String(bytes, StandardCharsets.UTF_8));
            if (parsed.isEmpty()) {
                clearCatalogueCache();
                return;
            }
            cachedCatalogue = Collections.unmodifiableList(parsed);
            cachedCheckedAt = f.lastModified() > 0 ? f.lastModified() : now;
            cachedStamp = stamp;
            cachedState = classifyCatalog(true, true, true, parsed.size(),
                    cachedCheckedAt, now, CATALOGUE_MAX_AGE_MS);
        } catch (Exception | OutOfMemoryError ignored) {
            clearCatalogueCache();
        }
    }

    /**
     * Fetches the public models.dev catalogue directly off the main thread (bounded connect/read/total
     * timeout and size cap), verifies it parses to non-empty OpenCode models, and writes it atomically
     * to {@code root/.cache/opencode/models.json}. If another chat's fetch is already in flight, waits
     * for it (up to {@link #CATALOGUE_FETCH_TIMEOUT_MS}) instead of returning early.
     */
    static boolean fetchAndSaveCatalogue(Context c) {
        if (c == null) return false;
        synchronized (CAT_FETCH_LOCK) {
            if (FETCHING_CAT.get()) {
                long waitUntil = System.currentTimeMillis() + CATALOGUE_FETCH_TIMEOUT_MS;
                while (FETCHING_CAT.get()) {
                    long rem = waitUntil - System.currentTimeMillis();
                    if (rem <= 0) return false;
                    try {
                        CAT_FETCH_LOCK.wait(Math.min(rem, 500L));
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
                return lastCatFetchOk;
            }
            FETCHING_CAT.set(true);
            lastCatFetchOk = false;
        }
        boolean ok = false;
        HttpURLConnection con = null;
        try {
            long deadline = System.currentTimeMillis() + CATALOGUE_FETCH_TIMEOUT_MS;
            con = (HttpURLConnection) new URL(CATALOGUE_URL).openConnection();
            con.setConnectTimeout(10_000);
            con.setReadTimeout(15_000);
            con.setRequestProperty("Accept", "application/json");
            int code = con.getResponseCode();
            if (code != 200) return false;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = con.getInputStream()) {
                byte[] buf = new byte[32 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (System.currentTimeMillis() > deadline) return false;
                    if (out.size() + n > MAX_CATALOGUE_BYTES) return false;
                    out.write(buf, 0, n);
                }
            }
            byte[] bytes = out.toByteArray();
            List<CatalogEntry> parsed = parseCatalogueJson(new String(bytes, StandardCharsets.UTF_8));
            if (parsed.isEmpty()) return false;
            File target = new File(Linux.root(c), "root/.cache/opencode/models.json");
            File parent = target.getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(parent, "models.json.maya-tmp");
            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                fo.write(bytes);
                fo.getFD().sync();
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                return false;
            }
            long now = target.lastModified() > 0 ? target.lastModified() : System.currentTimeMillis();
            cachedCatalogue = Collections.unmodifiableList(parsed);
            cachedCheckedAt = now;
            cachedStamp = now ^ target.length();
            cachedState = classifyCatalog(true, true, true, parsed.size(), now,
                    System.currentTimeMillis(), CATALOGUE_MAX_AGE_MS);
            ok = true;
            return true;
        } catch (Exception | OutOfMemoryError ignored) {
            return false;
        } finally {
            if (con != null) con.disconnect();
            synchronized (CAT_FETCH_LOCK) {
                lastCatFetchOk = ok;
                FETCHING_CAT.set(false);
                CAT_FETCH_LOCK.notifyAll();
            }
        }
    }

    /** Returns the cached snapshot immediately (never touches disk or parses JSON on the main thread). */
    static CatalogSnapshot catalogSnapshot(Context c) {
        if (c != null) {
            if (isMainThread()) {
                if (cachedCatalogue.isEmpty() || cachedState != CatalogState.VERIFIED_FRESH
                        || shouldRefreshEarly(new CatalogSnapshot(cachedState, cachedCatalogue, cachedCheckedAt),
                                liveIds(c), System.currentTimeMillis())) {
                    refreshCatalogueAsync(c, null);
                }
            } else {
                refreshCatalogueBlocking(c);
            }
        }
        return new CatalogSnapshot(cachedState, cachedCatalogue, cachedCheckedAt);
    }

    /**
     * Refreshes both the live OpenCode model list (unthrottled ping) and the models.json prices
     * off the main thread. Calls {@code onDone} once both checks have finished, reporting whether
     * each really arrived fresh (never treats an empty or failed list as fresh).
     */
    static void refreshAllForCheck(Context c, final SendGate.RefreshDone onDone) {
        if (c == null) {
            if (onDone != null) onDone.done(false, false);
            return;
        }
        final Context app = c.getApplicationContext();
        final AtomicBoolean finished = new AtomicBoolean();
        final AtomicBoolean liveOk = new AtomicBoolean();
        final AtomicBoolean catOk = new AtomicBoolean();
        final java.util.concurrent.atomic.AtomicInteger remaining = new java.util.concurrent.atomic.AtomicInteger(2);
        final Runnable stepDone = () -> {
            if (remaining.decrementAndGet() == 0 && finished.compareAndSet(false, true) && onDone != null) {
                onDone.done(liveOk.get(), catOk.get());
            }
        };
        // 1. Live model IDs via unthrottled ping (waits for maya_pong, not just helper exit).
        Models.refreshNow(app, ok -> {
            liveOk.set(Boolean.TRUE.equals(ok));
            stepDone.run();
        });
        // 2. Catalogue prices off the main thread (waits for any in-flight fetch from another chat).
        CAT_EXEC.execute(() -> {
            try {
                refreshCatalogueBlocking(app);
                long now = System.currentTimeMillis();
                if (cachedState != CatalogState.VERIFIED_FRESH || cachedCatalogue.isEmpty()) {
                    fetchAndSaveCatalogue(app);
                } else if (now - cachedCheckedAt >= CATALOGUE_PROACTIVE_AGE_MS) {
                    fetchAndSaveCatalogue(app);
                }
                catOk.set(cachedState == CatalogState.VERIFIED_FRESH && !cachedCatalogue.isEmpty());
            } finally {
                stepDone.run();
            }
        });
    }

    static void refreshAllForCheck(Context c, final Runnable onDone) {
        refreshAllForCheck(c, onDone == null ? null : (liveOk, catOk) -> onDone.run());
    }

    /**
     * Early background warm-up called from MayaApp.onCreate(). Loads models.json off the main thread
     * and refreshes early before the 24h limit expires so waiting on the first message is rare.
     */
    static void warmUp(Context c) {
        if (c == null || !WARMING.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        CAT_EXEC.execute(() -> {
            try {
                if (!Linux.installed(app)) return;
                refreshCatalogueBlocking(app);
                CatalogSnapshot snap = new CatalogSnapshot(cachedState, cachedCatalogue, cachedCheckedAt);
                List<String> ids = liveIds(app);
                long now = System.currentTimeMillis();
                if (shouldRefreshEarly(snap, ids, now)) {
                    Models.refreshNow(app, (Runnable) null);
                    if (cachedState != CatalogState.VERIFIED_FRESH || cachedCatalogue.isEmpty()
                            || now - cachedCheckedAt >= CATALOGUE_PROACTIVE_AGE_MS) {
                        fetchAndSaveCatalogue(app);
                    }
                }
            } finally {
                WARMING.set(false);
            }
        });
    }

    static int nextCheckToken(String chatId) {
        int t = NEXT_CHECK_TOKEN.getAndIncrement();
        if (chatId != null) CHECK_TOKENS.put(chatId, t);
        return t;
    }

    static boolean isCheckTokenCurrent(String chatId, int token) {
        if (chatId == null) return false;
        Integer cur = CHECK_TOKENS.get(chatId);
        return cur != null && cur == token;
    }

    static boolean cancelPendingCheck(String chatId) {
        if (chatId == null) return false;
        return CHECK_TOKENS.remove(chatId) != null;
    }

    static List<CatalogEntry> liveEntries(Context c) {
        return catalogSnapshot(c).entries;
    }

    static List<String> liveIds(Context c) {
        // a failed list check untrusts the ids for every free-model decision until a good one arrives
        if (!liveListTrusted()) return Collections.emptyList();
        List<String[]> listed = Models.listed("opencode");
        List<String> ids = new ArrayList<>(listed.size());
        for (String[] row : listed) {
            if (row != null && row.length > 0 && row[0] != null && !row[0].trim().isEmpty()) {
                ids.add(row[0].trim());
            }
        }
        return ids;
    }

    /** Approved free OpenCode model ids from a verified fresh live list, in priority order. */
    static List<String> approvedIds(Context c) {
        CatalogSnapshot snap = catalogSnapshot(c);
        if (!snap.trusted()) return Collections.emptyList();
        return matchApproved(snap.entries, liveIds(c));
    }

    /** Single gatekeeper check using current cached snapshot and live IDs (never reads disk on main thread). */
    static boolean isFreeModelAllowed(Context c, String id) {
        return isFreeModelAllowed(catalogSnapshot(c), liveIds(c), id, allowDataRetention(c));
    }

    /** Allowed free models using current cached snapshot and live IDs (empty if missing/stale). */
    static List<String> allowedFreeModels(Context c) {
        return allowedFreeModels(catalogSnapshot(c), liveIds(c), allowDataRetention(c));
    }

    /** True only when OpenCode's verified-fresh live catalogue marks this model cost=0. */
    static boolean isVerifiedFree(Context c, String id) {
        return isVerifiedFreeFresh(catalogSnapshot(c), liveIds(c), id);
    }

    /** Marks a model limited: resetAt when the service gave one, else a cooldown of an hour without a reset time. */
    static void markLimited(String model, long resetAt, long now) {
        if (model == null || model.isEmpty()) return;
        LIMITED_UNTIL.put(model, resetAt > now ? resetAt : now + LIMITED_MS);
        if (resetAt > now) LIMITED_RESET_UNTIL.put(model, resetAt);
        else LIMITED_RESET_UNTIL.remove(model);
    }

    /** The soonest service-given reset time among the approved free models, or 0 when none gave one. */
    static long freeLimitResetAt(Context c) {
        return freeLimitResetNow(approvedIds(c), System.currentTimeMillis());
    }

    /** The soonest service-given reset time now recorded among these models, or 0 when none gave one. */
    static long freeLimitResetNow(List<String> approved, long now) {
        return freeLimitReset(LIMITED_RESET_UNTIL, approved, now);
    }

    /** The soonest service-given reset time in given for an approved model, or 0 when none gave one. */
    static long freeLimitReset(Map<String, Long> given, List<String> approved, long now) {
        long best = Long.MAX_VALUE;
        if (given != null && approved != null) {
            for (String id : approved) {
                Long until = given.get(id);
                if (until != null && until > now) best = Math.min(best, until);
            }
        }
        return best == Long.MAX_VALUE ? 0L : best;
    }

    /** True when the chat already has a free-limit card with no Maya reply after it (only one card per limit). */
    static boolean hasActiveFreeLimitCard(List<Sessions.Msg> messages) {
        if (messages == null) return false;
        for (int i = messages.size() - 1; i >= 0; i--) {
            Sessions.Msg m = messages.get(i);
            if (m == null) continue;
            if (m.kind == Bubble.Kind.MAYA) return false;
            if (m.freeLimit) return true;
        }
        return false;
    }

    /** True when the phone appears to have an active internet connection. */
    static boolean hasInternet(Context c) {
        if (c == null) return true;
        try {
            ConnectivityManager cm = c.getApplicationContext().getSystemService(ConnectivityManager.class);
            if (cm == null) return true;
            Network net = cm.getActiveNetwork();
            if (net == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps == null) return false;
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception ignored) {
            return true;
        }
    }

    /** Resolves the exact model for an OpenCode run. Never returns an empty model as allowed. */
    static Selection resolveForRun(Context c, Sessions.Session ses) {
        if (ses == null) {
            return new Selection(null, false, false, false, StopKind.NO_APPROVED_MODEL,
                    "No chat selected.");
        }
        if (!"opencode".equals(ses.backend)) {
            return new Selection(Models.effective(ses), true, false, false, StopKind.NONE, "");
        }
        // Treat explicit hand picks AND legacy unmarked non-opencode/ account models as the user's pick;
        // Auto chats never fall back to a non-Auto OpenCode agent default.
        String effectiveUserModel = effectiveUserModelForRun(ses);
        String effectiveDefault = ses.auto ? "" : Models.agentDefault("opencode");
        CatalogSnapshot snap = catalogSnapshot(c);
        List<String> ids = liveIds(c);
        return resolveForOpenCode(effectiveUserModel, effectiveDefault,
                snap, ids, Collections.<String>emptySet(),
                new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                System.currentTimeMillis(), allowDataRetention(c));
    }

    /**
     * Checks an explicit Auto OpenCode free route right before launch using the single gatekeeper.
     * Never treats Auto's assigned model as the user's own choice.
     */
    static Selection resolveAutoFreeRoute(Context c, String routeModel) {
        CatalogSnapshot snap = catalogSnapshot(c);
        List<String> ids = liveIds(c);
        boolean allowRet = allowDataRetention(c);
        if (!isFreeModelAllowed(snap, ids, routeModel, allowRet)) {
            return selectDefaultFreeModel(snap, ids, Collections.<String>emptySet(),
                    new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                    System.currentTimeMillis(), allowRet);
        }
        boolean approved = matchApproved(snap.entries, ids).contains(routeModel);
        return new Selection(routeModel, false, approved, !approved, StopKind.NONE, "");
    }

    static void recordRun(String chatId, RunState state) {
        if (chatId == null) return;
        RUN_STATES.put(chatId, state);
        RUN_TOOLS.put(chatId, new ArrayList<String>());
        RUN_ACTION_LABELS.put(chatId, new ArrayList<String>());
        LAST_DECISIONS.remove(chatId);
        CHECK_TOKENS.remove(chatId);
    }

    static void recordToolCall(String chatId, String toolName, String label) {
        if (chatId == null) return;
        List<String> tools = RUN_TOOLS.get(chatId);
        if (tools != null) {
            synchronized (tools) {
                tools.add(safe(toolName));
            }
        }
        if (isSideEffectTool(toolName)) {
            List<String> labels = RUN_ACTION_LABELS.get(chatId);
            if (labels != null) {
                synchronized (labels) {
                    String clean = safe(label).isEmpty() ? safe(toolName) : safe(label);
                    if (labels.isEmpty() || !clean.equals(labels.get(labels.size() - 1))) {
                        labels.add(clean);
                    }
                }
            }
        }
    }

    static boolean hadAction(String chatId) {
        if (chatId == null) return false;
        List<String> tools = RUN_TOOLS.get(chatId);
        if (tools == null) return false;
        synchronized (tools) {
            return anyActionDone(tools);
        }
    }

    static String actionSummary(String chatId) {
        if (chatId == null) return "";
        List<String> labels = RUN_ACTION_LABELS.get(chatId);
        if (labels == null) return "";
        StringBuilder b = new StringBuilder();
        synchronized (labels) {
            for (String l : labels) {
                if (b.length() > 0) b.append('\n');
                b.append("- ").append(l);
            }
        }
        return b.toString();
    }

    /** Consumes any pending partial-action continuation note for a chat so Continue tells the next model not to repeat steps. */
    static String takeContinuationPrompt(String chatId, String fallbackPrompt) {
        if (chatId == null) return safe(fallbackPrompt);
        String pending = PENDING_CONTINUATION.remove(chatId);
        return pending != null ? pending : safe(fallbackPrompt);
    }

    static RunState runState(String chatId) {
        return chatId == null ? null : RUN_STATES.get(chatId);
    }

    static FailureDecision lastDecision(String chatId) {
        return chatId == null ? null : LAST_DECISIONS.get(chatId);
    }

    static void clearChat(String chatId) {
        if (chatId == null) return;
        RUN_STATES.remove(chatId);
        RUN_TOOLS.remove(chatId);
        RUN_ACTION_LABELS.remove(chatId);
        PENDING_CONTINUATION.remove(chatId);
        LAST_DECISIONS.remove(chatId);
        CHECK_TOKENS.remove(chatId);
    }

    /** Handles a failed OpenCode run and applies limited/unavailable marks. */
    static FailureDecision handleRunFailure(Context c, String chatId, String errorText) {
        RunState state = runState(chatId);
        if (state == null) return null;
        long now = System.currentTimeMillis();
        boolean offline = !hasInternet(c);
        boolean acted = hadAction(chatId);
        String done = actionSummary(chatId);
        FailureDecision d = decideAfterFailure(state.isUserChoice, offline, errorText,
                state.model, state.tried, state.switchesDone,
                new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                catalogSnapshot(c), liveIds(c), now, allowDataRetention(c), acted, done);
        if (d.action == FailureAction.STOP_AFTER_ACTION) {
            PENDING_CONTINUATION.put(chatId, formatContinuationPrompt(state.model, done, state.prompt));
        }
        if (d.markLimited && state.model != null) markLimited(state.model, d.resetAt, now);
        if (d.markUnavailable && state.model != null) {
            UNAVAILABLE.add(state.model);
        }
        LAST_DECISIONS.put(chatId, d);
        return d;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }
}
