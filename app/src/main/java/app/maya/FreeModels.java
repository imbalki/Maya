package app.maya;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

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

        CatalogEntry(String id, String name, boolean free, boolean seesImages, boolean usesTools,
                     boolean retentionKnown, boolean keepsData) {
            this.id = safe(id);
            this.name = safe(name).isEmpty() ? safe(id) : safe(name);
            this.free = free;
            this.seesImages = seesImages;
            this.usesTools = usesTools;
            this.retentionKnown = retentionKnown;
            this.keepsData = keepsData;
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

        FailureDecision(FailureKind kind, FailureAction action, String nextModel,
                        boolean nextMayKeepData, String message, boolean markLimited,
                        boolean markUnavailable) {
            this.kind = kind == null ? FailureKind.OTHER : kind;
            this.action = action == null ? FailureAction.SHOW_ERROR : action;
            this.nextModel = nextModel == null || nextModel.trim().isEmpty() ? null : nextModel.trim();
            this.nextMayKeepData = nextMayKeepData;
            this.message = safe(message);
            this.markLimited = markLimited;
            this.markUnavailable = markUnavailable;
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
            Object parsed = new MiniJson(json).parseValue();
            if (!(parsed instanceof Map)) return Collections.emptyList();
            Map<String, Object> root = (Map<String, Object>) parsed;
            Map<String, Object> oc = asMap(root.get("opencode"));
            Map<String, Object> models = oc == null ? null : asMap(oc.get("models"));
            if (models == null) return Collections.emptyList();
            for (Map.Entry<String, Object> row : models.entrySet()) {
                String rawId = row.getKey();
                if (rawId == null || rawId.trim().isEmpty()) continue;
                Map<String, Object> m = asMap(row.getValue());
                if (m == null) continue;
                String fullId = rawId.startsWith("opencode/") ? rawId : "opencode/" + rawId;
                String name = m.get("name") instanceof String ? (String) m.get("name") : rawId;

                boolean free = false;
                Map<String, Object> cost = asMap(m.get("cost"));
                if (cost != null) {
                    Double in = asDouble(cost.get("input"));
                    Double outCost = asDouble(cost.get("output"));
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

                out.add(new CatalogEntry(fullId, name, free, seesImages, usesTools, retentionKnown, keepsData));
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

    /** Minimal strict JSON reader so catalogue parsing works on Android and plain JVM tests. */
    private static final class MiniJson {
        private final String s;
        private int i;

        MiniJson(String s) {
            this.s = s;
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
            "read_screen", "screen_text", "screenshot", "list_apps", "current_app", "find",
            "clipboard_get", "sms_list", "contacts_search", "calendar_events", "location",
            "battery", "notifications", "browser_read", "browser_snapshot", "browser_text",
            "read", "glob", "grep", "search", "ls", "web_search", "webfetch",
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

    /** Builds a continuation prompt telling the next model what is already done and not to repeat it. */
    static String formatContinuationPrompt(String failedModel, String doneSummary, String originalPrompt) {
        StringBuilder b = new StringBuilder();
        b.append("Previous attempt with ").append(displayName(failedModel))
                .append(" stopped partway after already doing:\n");
        b.append(doneSummary == null || doneSummary.trim().isEmpty() ? "- (an action on the phone)\n" : doneSummary.trim() + "\n");
        b.append("\nDo NOT repeat any step that is already done. Carry on from where it stopped for this request:\n");
        b.append(safe(originalPrompt));
        return b.toString();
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
        FailureKind kind = classifyFailure(offline, errorText, now);
        if (kind == FailureKind.NO_INTERNET) {
            return new FailureDecision(kind, FailureAction.SHOW_NO_INTERNET, null, false,
                    "No internet connection. Check your connection and try again.", false, false);
        }
        if (isUserChosenModel) {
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
                if (switchesDone < MAX_FREE_SWITCHES) {
                    String next = nextApproved(catalogue, liveIds, triedWithFailed, unavailable, limitedUntil, now);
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
            case USED_UP:
                return new FailureDecision(kind, FailureAction.OFFER_LATER_OR_ACCOUNT, null, false,
                        failedName + " is used up right now. Try later or use your own account.",
                        true, false);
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
                    Selection next = selectDefaultFreeModel(catalogue, liveIds, triedWithFailed,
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

    // ------------------------------------------------------------------ Android state & catalogue

    private static volatile List<CatalogEntry> cachedCatalogue = Collections.emptyList();
    private static volatile CatalogState cachedState = CatalogState.MISSING_OR_UNREADABLE;
    private static volatile long cachedCheckedAt = 0;
    private static volatile long cachedStamp = -1;
    private static final Map<String, Long> LIMITED_UNTIL = new ConcurrentHashMap<>();
    private static final Set<String> UNAVAILABLE = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Map<String, RunState> RUN_STATES = new ConcurrentHashMap<>();
    private static final Map<String, FailureDecision> LAST_DECISIONS = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> RUN_TOOLS = new ConcurrentHashMap<>();
    private static final Map<String, List<String>> RUN_ACTION_LABELS = new ConcurrentHashMap<>();
    private static final Map<String, String> PENDING_CONTINUATION = new ConcurrentHashMap<>();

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
     * Clears the cache immediately if the file disappears, is empty, or cannot be parsed. Any thread.
     */
    static void refreshCatalogue(Context c) {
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
                        f.lastModified(), now, CATALOGUE_MAX_AGE_MS);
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

    static CatalogSnapshot catalogSnapshot(Context c) {
        refreshCatalogue(c);
        return new CatalogSnapshot(cachedState, cachedCatalogue, cachedCheckedAt);
    }

    static List<CatalogEntry> liveEntries(Context c) {
        return catalogSnapshot(c).entries;
    }

    static List<String> liveIds(Context c) {
        List<String[]> listed = Models.listed("opencode");
        List<String> ids = new ArrayList<>(listed.size());
        for (String[] row : listed) {
            if (row != null && row.length > 0 && row[0] != null && !row[0].trim().isEmpty()) {
                ids.add(row[0].trim());
            }
        }
        return ids;
    }

    /** Approved free OpenCode model ids from the live list, in priority order. */
    static List<String> approvedIds(Context c) {
        return matchApproved(liveEntries(c), liveIds(c));
    }

    /** True only when OpenCode's live catalogue marks this model cost=0. */
    static boolean isVerifiedFree(Context c, String id) {
        return isVerifiedFree(liveEntries(c), id);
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
        CatalogSnapshot snap = catalogSnapshot(c);
        List<String> ids = liveIds(c);
        if (!snap.trusted() || ids.isEmpty()) {
            // Trigger a throttled background refresh without blocking this message on the network.
            Models.refresh(c);
        }
        return resolveForOpenCode(ses.model, Models.agentDefault("opencode"),
                snap, ids, Collections.<String>emptySet(),
                new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                System.currentTimeMillis(), allowDataRetention(c));
    }

    static void recordRun(String chatId, RunState state) {
        if (chatId == null) return;
        RUN_STATES.put(chatId, state);
        RUN_TOOLS.put(chatId, new ArrayList<String>());
        RUN_ACTION_LABELS.put(chatId, new ArrayList<String>());
        LAST_DECISIONS.remove(chatId);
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
                    labels.add(clean);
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
                liveEntries(c), liveIds(c), now, allowDataRetention(c), acted, done);
        if (d.action == FailureAction.STOP_AFTER_ACTION) {
            PENDING_CONTINUATION.put(chatId, formatContinuationPrompt(state.model, done, state.prompt));
        }
        if (d.markLimited && state.model != null) {
            LIMITED_UNTIL.put(state.model, now + LIMITED_MS);
        }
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
