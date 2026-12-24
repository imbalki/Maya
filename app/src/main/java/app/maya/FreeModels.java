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
    private static final long LIMITED_MS = Limits.HOUR;
    private static final String PREFS = "maya_free_models";
    private static final String KEY_ALLOW_RETENTION = "allow_data_retention_free";

    // ------------------------------------------------------------------ approved list (single place)

    /** One approved free model family, matched against the live OpenCode list (no guessed ids). */
    static final class ApprovedEntry {
        final String label;
        final String[] requiredTokens;

        ApprovedEntry(String label, String[] requiredTokens) {
            this.label = label;
            this.requiredTokens = requiredTokens;
        }
    }

    /**
     * Approved free models in priority order (plan.md section 7):
     * 1. DeepSeek V4.1 Flash Free
     * 2. Hy4 Flash Free
     *
     * <p>Note: exact runtime ids are resolved strictly against the live OpenCode catalogue.
     * Retention metadata assumption: if OpenCode's models.json omits a retention field for one
     * of these two entries, we follow OpenCode's published no-retention listing recorded in
     * plan.md section 7; if models.json explicitly marks a model as keeping data, it is demoted
     * immediately. All other models count as "may keep what you send" unless explicitly marked
     * zero-retention in the live catalogue.
     */
    static final List<ApprovedEntry> APPROVED_ORDER = Collections.unmodifiableList(Arrays.asList(
            new ApprovedEntry("DeepSeek V4.1 Flash Free", new String[]{"deepseek", "v4", "1", "flash", "free"}),
            new ApprovedEntry("Hy4 Flash Free", new String[]{"hy4", "flash", "free"})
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

    enum StopKind {
        NONE,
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
     * Returns approved free {@code opencode/*} model ids present in the live list, in
     * {@link #APPROVED_ORDER}. Never guesses or invents an id.
     */
    static List<String> matchApproved(List<CatalogEntry> catalogue, List<String> liveIds) {
        if (catalogue == null || catalogue.isEmpty()) return Collections.emptyList();
        Set<String> present = liveIdSet(liveIds);
        List<String> out = new ArrayList<>();
        for (ApprovedEntry approved : APPROVED_ORDER) {
            List<CatalogEntry> matches = new ArrayList<>();
            for (CatalogEntry entry : catalogue) {
                if (entry == null || !entry.id.startsWith("opencode/")) continue;
                if (!present.isEmpty() && !present.contains(entry.id)) continue;
                if (!isApprovedEntry(entry, approved)) continue;
                matches.add(entry);
            }
            if (matches.isEmpty()) continue;
            Collections.sort(matches, new Comparator<CatalogEntry>() {
                @Override
                public int compare(CatalogEntry a, CatalogEntry b) {
                    int c = Integer.compare(a.id.length(), b.id.length());
                    return c != 0 ? c : a.id.compareTo(b.id);
                }
            });
            String picked = matches.get(0).id;
            if (!out.contains(picked)) out.add(picked);
        }
        return out;
    }

    /** True only when the live catalogue confirms free, images, tools, and no data retention. */
    static boolean isApprovedEntry(CatalogEntry entry, ApprovedEntry approved) {
        if (entry == null || approved == null) return false;
        if (!entry.id.startsWith("opencode/")) return false;
        if (!entry.free || !entry.seesImages || !entry.usesTools) return false;
        if (entry.retentionKnown && entry.keepsData) return false;
        return matchesTokens(entry.id, entry.name, approved.requiredTokens);
    }

    /**
     * Free {@code opencode/*} models present in the live list that are NOT approved (either
     * missing image/tool/no-retention approval or unlisted). Always treated as "may keep what you send".
     */
    static List<String> retentionFallbackModels(List<CatalogEntry> catalogue, List<String> liveIds) {
        if (catalogue == null || catalogue.isEmpty()) return Collections.emptyList();
        Set<String> approved = new LinkedHashSet<>(matchApproved(catalogue, liveIds));
        Set<String> present = liveIdSet(liveIds);
        List<String> out = new ArrayList<>();
        for (CatalogEntry entry : catalogue) {
            if (entry == null || !entry.id.startsWith("opencode/") || !entry.free) continue;
            if (!present.isEmpty() && !present.contains(entry.id)) continue;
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
     * <p>Never returns an empty model as allowed: if the user picked a model or default, it is
     * kept untouched; otherwise only an approved free model (or consented retention fallback) is
     * returned, and if none is available this refuses with a clear {@link StopKind} and reason.
     */
    static Selection resolveForOpenCode(String userModel, String agentDefault,
                                        List<CatalogEntry> catalogue, List<String> liveIds,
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
        return selectDefaultFreeModel(catalogue, liveIds, tried, unavailable, limitedUntil, now,
                allowDataRetention);
    }

    /** Selects the next free OpenCode model for a user without a chosen model. */
    static Selection selectDefaultFreeModel(List<CatalogEntry> catalogue, List<String> liveIds,
                                            Set<String> tried, Set<String> unavailable,
                                            Map<String, Long> limitedUntil, long now,
                                            boolean allowDataRetention) {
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

    private static boolean matchesTokens(String id, String name, String[] requiredTokens) {
        if (requiredTokens == null || requiredTokens.length == 0) return false;
        String normId = normalize(id.startsWith("opencode/") ? id.substring("opencode/".length()) : id);
        String normName = normalize(name);
        return hasTokensInOrder(normId, requiredTokens) || hasTokensInOrder(normName, requiredTokens);
    }

    private static boolean hasTokensInOrder(String normalized, String[] required) {
        if (normalized.isEmpty()) return false;
        List<String> tokens = Arrays.asList(normalized.split(" "));
        int pos = 0;
        for (String req : required) {
            int found = -1;
            for (int i = pos; i < tokens.size(); i++) {
                if (req.equals(tokens.get(i))) {
                    found = i;
                    break;
                }
            }
            if (found < 0) return false;
            pos = found + 1;
        }
        return true;
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", " ").trim();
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
    private static volatile long cachedStamp = -1;
    private static final Map<String, Long> LIMITED_UNTIL = new ConcurrentHashMap<>();
    private static final Set<String> UNAVAILABLE = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private static final Map<String, RunState> RUN_STATES = new ConcurrentHashMap<>();
    private static final Map<String, FailureDecision> LAST_DECISIONS = new ConcurrentHashMap<>();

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

    /** Reads OpenCode's live catalogue (root/.cache/opencode/models.json) when changed. Any thread. */
    static void refreshCatalogue(Context c) {
        if (c == null) return;
        try {
            File f = new File(Linux.root(c), "root/.cache/opencode/models.json");
            if (!f.isFile()) return;
            long stamp = f.lastModified() ^ f.length();
            if (stamp == cachedStamp) return;
            byte[] bytes = Files.readAllBytes(f.toPath());
            List<CatalogEntry> parsed = parseCatalogueJson(new String(bytes, StandardCharsets.UTF_8));
            cachedCatalogue = Collections.unmodifiableList(parsed);
            cachedStamp = stamp;
        } catch (Exception | OutOfMemoryError ignored) {
            // Keep previous cache; missing/corrupt catalogue fails closed when empty.
        }
    }

    static List<CatalogEntry> liveEntries(Context c) {
        refreshCatalogue(c);
        return cachedCatalogue;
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
        return resolveForOpenCode(ses.model, Models.agentDefault("opencode"),
                liveEntries(c), liveIds(c), Collections.<String>emptySet(),
                new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                System.currentTimeMillis(), allowDataRetention(c));
    }

    static void recordRun(String chatId, RunState state) {
        if (chatId == null) return;
        RUN_STATES.put(chatId, state);
        LAST_DECISIONS.remove(chatId);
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
        LAST_DECISIONS.remove(chatId);
    }

    /** Handles a failed OpenCode run and applies limited/unavailable marks. */
    static FailureDecision handleRunFailure(Context c, String chatId, String errorText) {
        RunState state = runState(chatId);
        if (state == null) return null;
        long now = System.currentTimeMillis();
        boolean offline = !hasInternet(c);
        FailureDecision d = decideAfterFailure(state.isUserChoice, offline, errorText,
                state.model, state.tried, state.switchesDone,
                new HashSet<>(UNAVAILABLE), new HashMap<>(LIMITED_UNTIL),
                liveEntries(c), liveIds(c), now, allowDataRetention(c));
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
