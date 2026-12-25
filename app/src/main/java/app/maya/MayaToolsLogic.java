package app.maya;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java logic for Maya's three Tools screens (N12): PhoneTools, Connected and Skills.
 * Keeps counts, state selection, row visibility, URL/key redaction, safe plain-text formatting,
 * the single-queue server mutation coordinator, and rebuild-safe completion delivery free of
 * Android dependencies so unit tests run directly on the JVM against the exact logic the
 * screens use.
 */
final class MayaToolsLogic {
    private MayaToolsLogic() {
    }

    // ================================================================== Phone tools

    /** Looks up whether a tool is currently on. */
    interface ToolReader {
        boolean isOn(String tool);
    }

    static final class ToolCounts {
        final int on;
        final int total;

        ToolCounts(int on, int total) {
            this.on = Math.max(0, on);
            this.total = Math.max(0, total);
        }

        int percent() {
            if (total <= 0) return 0;
            return Math.min(100, Math.round(on * 100f / total));
        }

        boolean allOn() {
            return total > 0 && on >= total;
        }

        boolean isEmpty() {
            return total == 0;
        }
    }

    enum BarKind {
        NONE, SOME, ALL
    }

    enum SummaryKey {
        UNKNOWN, EMPTY, COUNT
    }

    enum ToolNote {
        NONE,
        LOCKED_ALWAYS_ON,
        NEEDS_BACKGROUND_MODE,
        NEEDS_BACKGROUND_MODE_OFF,
        NEEDS_BROWSER_ON,
        FDROID_NO_SELF_UPDATE,
        NEEDS_PHONE_COMMANDS_SWITCH,
        NEEDS_LINUX_TOOLS,
        NEEDS_OTHER_DEVICES
    }

    enum GroupNote {
        NONE,
        BROWSER_OFF
    }

    enum TileKind {
        SCREEN, APPS, INFO, QUICK, TALK, BROWSER, SCHEDULE, ADVANCED
    }

    /** Tools that Buddy reads via Background mode's helper (ToolSwitch.NEEDS_HELPER is private). */
    static final Set<String> HELPER_TOOLS = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList("call_log", "sms_list")));

    /** Counts tools across all groups (index 0 in each group is the group key). */
    static ToolCounts countTools(String[][] groups, ToolReader reader) {
        if (groups == null || reader == null) return new ToolCounts(0, 0);
        int on = 0;
        int total = 0;
        for (String[] g : groups) {
            ToolCounts gc = countGroup(g, reader);
            on += gc.on;
            total += gc.total;
        }
        return new ToolCounts(on, total);
    }

    /** Counts tools in one group row ({groupKey, tool1, tool2, ...}). */
    static ToolCounts countGroup(String[] group, ToolReader reader) {
        if (group == null || group.length <= 1 || reader == null) return new ToolCounts(0, 0);
        int on = 0;
        int total = 0;
        for (int i = 1; i < group.length; i++) {
            String tool = group[i];
            if (tool == null || tool.trim().isEmpty()) continue;
            total++;
            if (reader.isOn(tool)) on++;
        }
        return new ToolCounts(on, total);
    }

    static BarKind barKind(ToolCounts counts) {
        if (counts == null || counts.total <= 0 || counts.on <= 0) return BarKind.NONE;
        return counts.on >= counts.total ? BarKind.ALL : BarKind.SOME;
    }

    static SummaryKey toolsSummaryKey(Boolean known, ToolCounts counts) {
        if (known == null || !known) return SummaryKey.UNKNOWN;
        if (counts == null || counts.total <= 0) return SummaryKey.EMPTY;
        return SummaryKey.COUNT;
    }

    static TileKind tileKindForGroup(String group) {
        if (group == null) return TileKind.ADVANCED;
        switch (group) {
            case "screen": return TileKind.SCREEN;
            case "apps": return TileKind.APPS;
            case "info": return TileKind.INFO;
            case "quick": return TileKind.QUICK;
            case "talk": return TileKind.TALK;
            case "browser": return TileKind.BROWSER;
            case "schedule": return TileKind.SCHEDULE;
            default: return TileKind.ADVANCED;
        }
    }

    static String iconForGroup(String group) {
        switch (tileKindForGroup(group)) {
            case SCREEN: return "screen";
            case APPS: return "link";
            case INFO: return "bell";
            case QUICK: return "bolt";
            case TALK: return "chat";
            case BROWSER: return "globe";
            case SCHEDULE: return "clock";
            default: return "term";
        }
    }

    static GroupNote groupNote(String group, boolean browserAvailable) {
        if ("browser".equals(group) && !browserAvailable) return GroupNote.BROWSER_OFF;
        return GroupNote.NONE;
    }

    /** Locked tools ("confirm", "ask") may never be turned off. */
    static boolean isSwitchInteractive(String tool, Set<String> locked) {
        return locked == null || tool == null || !locked.contains(tool);
    }

    /** Determines the honest status/limit note for a single phone tool. */
    static ToolNote toolNote(String tool, boolean isOn, Set<String> locked,
                             boolean helperReady, boolean browserAvailable, boolean fdroidEdition) {
        if (tool == null) return ToolNote.NONE;
        if (locked != null && locked.contains(tool)) return ToolNote.LOCKED_ALWAYS_ON;
        if (HELPER_TOOLS.contains(tool) && !helperReady) {
            return isOn ? ToolNote.NEEDS_BACKGROUND_MODE : ToolNote.NEEDS_BACKGROUND_MODE_OFF;
        }
        if (tool.startsWith("browser_") && !browserAvailable) return ToolNote.NEEDS_BROWSER_ON;
        if ("update_maya".equals(tool) && fdroidEdition) return ToolNote.FDROID_NO_SELF_UPDATE;
        if ("phone_shell".equals(tool)) return ToolNote.NEEDS_PHONE_COMMANDS_SWITCH;
        if ("install_apk".equals(tool)) return ToolNote.NEEDS_LINUX_TOOLS;
        if ("run_on_computer".equals(tool)) return ToolNote.NEEDS_OTHER_DEVICES;
        return ToolNote.NONE;
    }

    /** Plain English fallback if a tool's string resource is missing (avoids snake_case jargon). */
    static String plainToolFallback(String toolId) {
        if (toolId == null || toolId.trim().isEmpty()) return "Tool";
        String words = toolId.trim().replace('_', ' ').replaceAll("\\s+", " ");
        return Character.toUpperCase(words.charAt(0)) + words.substring(1);
    }

    // ================================================================== Connected apps & key hiding

    enum ConnectedRow {
        PHONE_TOOLS,
        SEE_AND_TAP,
        GITHUB
    }

    enum AccessibilityState {
        UNKNOWN, ON, OFF
    }

    enum GitHubState {
        UNKNOWN,
        NEEDS_WORKSPACE,
        SIGNING_IN,
        ERROR,
        NOT_CONNECTED,
        CONNECTED
    }

    enum GitHubActionKey {
        MANAGE, TRY_AGAIN, CONNECT, OPEN
    }

    enum ServerState {
        CHECKING,
        OFF,
        ON_UNKNOWN_TOOLS,
        ON_NO_TOOLS,
        ON_WITH_TOOLS
    }

    enum ServerSubtitleKey {
        CHECKING,
        OFF_NONE,
        OFF_ONE,
        OFF_MANY,
        ON_UNKNOWN,
        ON_NONE,
        ON_CHECK_FAILED,
        ON_ONE,
        ON_MANY
    }

    static final class ServerSubtitleSpec {
        final String host;
        final ServerSubtitleKey key;
        final int toolCount;

        ServerSubtitleSpec(String host, ServerSubtitleKey key, int toolCount) {
            this.host = host;
            this.key = key;
            this.toolCount = toolCount;
        }
    }

    static final String IMPORT_ERROR_FIXED =
            "Could not read that list. Check that it is JSON like {\"mcpServers\": {...}}.";

    static int importErrorRes(Throwable ignoredError) {
        // Never includes anything from the pasted text or the exception message.
        return R.string.maya_conn_import_failed;
    }

    /** Safe plain name list for import messages (names only, joined for display). */
    static String joinNames(List<String> names) {
        if (names == null || names.isEmpty()) return "";
        StringBuilder b = new StringBuilder();
        for (String n : names) {
            if (n == null || n.trim().isEmpty()) continue;
            if (b.length() > 0) b.append(", ");
            b.append(n.trim());
        }
        return b.toString();
    }

    /** Result of one import: names only, never addresses, keys or exception text. */
    static final class ImportReport {
        final List<String> added = new ArrayList<>();
        final List<String> notAdded = new ArrayList<>();
        int skipped = 0;
        boolean restoreFailed = false;

        boolean isPartial() {
            return !notAdded.isEmpty();
        }
    }

    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)([?&;])(api[_-]?key|apikey|key|token|access[_-]?token|auth|secret|password|passwd|pwd|sig|signature|x-api-key)=([^&#;\\s]*)");
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(bearer|basic|token)\\s+[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern KNOWN_KEY_PREFIX = Pattern.compile(
            "(?i)(?<![A-Za-z0-9])(sk-[A-Za-z0-9_-]{8,}|pk-[A-Za-z0-9_-]{8,}|ghp_[A-Za-z0-9]{8,}|gho_[A-Za-z0-9]{8,}"
                    + "|ghs_[A-Za-z0-9]{8,}|ghu_[A-Za-z0-9]{8,}|github_pat_[A-Za-z0-9_]{8,}"
                    + "|AIza[A-Za-z0-9_-]{12,}|xox[bpars]-[A-Za-z0-9-]{8,}|or-[A-Za-z0-9_-]{8,})");
    private static final Pattern KNOWN_KEY_SUBSTRING = Pattern.compile(
            "(?i)(sk-[A-Za-z0-9_-]{8,}|pk-[A-Za-z0-9_-]{8,}|ghp_[A-Za-z0-9]{8,}|gho_[A-Za-z0-9]{8,}"
                    + "|ghs_[A-Za-z0-9]{8,}|ghu_[A-Za-z0-9]{8,}|github_pat_[A-Za-z0-9_]{8,}"
                    + "|AIza[A-Za-z0-9_-]{12,}|xox[bpars]-[A-Za-z0-9-]{8,}|or-[A-Za-z0-9_-]{8,})");
    private static final Pattern URL_USERINFO = Pattern.compile(
            "(?i)(https?://)([^/@\\s]+)@");
    private static final Pattern URL_IN_TEXT = Pattern.compile(
            "(?i)https?://[^\\s\"'<>)]+");
    /** Any path segment of 24+ token chars, including letters-only segments. */
    private static final Pattern LONG_PATH_SEGMENT = Pattern.compile(
            "[A-Za-z0-9._~+=:-]{24,}");
    /** Any host label >= 24 chars, or 16+ chars mixing letters and digits (looks like a token). */
    private static final Pattern TOKEN_HOST_LABEL_LONG = Pattern.compile(
            "[A-Za-z0-9_-]{24,}");
    private static final Pattern TOKEN_HOST_LABEL_MIXED = Pattern.compile(
            "(?=[A-Za-z0-9_-]*\\d)(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{16,}");
    private static final Pattern IPV4_LITERAL = Pattern.compile(
            "^\\d{1,3}(\\.\\d{1,3}){3}$");
    private static final Pattern SENSITIVE_PATH_WORD = Pattern.compile(
            "(?i)/(token|tokens|key|keys|apikey|api_key|secret|secrets|auth|password|sig)/[^/]+");

    /**
     * Returns true if a hostname contains any label that looks like a key or opaque token.
     * Strict by design: only plainly harmless hostnames return false.
     */
    static boolean hasTokenHostLabel(String host) {
        if (host == null) return false;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return false;
        if (h.indexOf('%') >= 0) return true;
        if (KNOWN_KEY_SUBSTRING.matcher(h).find()) return true;
        if (h.startsWith("[") && h.endsWith("]")) return false; // IPv6 literal
        if (IPV4_LITERAL.matcher(h).matches()) return false;
        for (String label : h.split("\\.")) {
            if (label.isEmpty()) continue;
            if (TOKEN_HOST_LABEL_LONG.matcher(label).matches()) return true;
            if (TOKEN_HOST_LABEL_MIXED.matcher(label).matches()) return true;
        }
        return false;
    }

    /**
     * Returns true if this address might contain a key, token, password, percent-encoding,
     * query parameter, semicolon parameter, fragment, userinfo, long path segment (letters-only
     * included), or token-like host label. Strict by design: only plainly harmless addresses
     * return false.
     */
    static boolean hasSensitiveUrlPart(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        if (u.indexOf('%') >= 0 || u.indexOf('?') >= 0 || u.indexOf('#') >= 0 || u.indexOf(';') >= 0) {
            return true;
        }
        if (URL_USERINFO.matcher(u).find()) return true;
        if (KNOWN_KEY_SUBSTRING.matcher(u).find()) return true;
        try {
            URI uri = URI.create(u.replace(" ", "%20"));
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) return true;
            if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) return true;
            if (uri.getRawFragment() != null && !uri.getRawFragment().isEmpty()) return true;
            String host = uri.getHost();
            if (host != null && hasTokenHostLabel(host)) return true;
            String path = uri.getRawPath();
            if (path != null) {
                if (SENSITIVE_PATH_WORD.matcher(path).find()) return true;
                for (String seg : path.split("/")) {
                    if (LONG_PATH_SEGMENT.matcher(seg).matches()) return true;
                }
            }
        } catch (IllegalArgumentException e) {
            // Unparseable URL might hold credentials or tokens; treat strictly as sensitive.
            return true;
        }
        return false;
    }

    /**
     * Returns ONLY the lowercase hostname when it is plainly harmless (never scheme, userinfo,
     * path, query, fragment, percent-encoding, or token-like host labels). Returns "" otherwise.
     */
    static String safeHost(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty() || !u.contains("://")) return "";
        try {
            URI uri = URI.create(u.replace(" ", "%20"));
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                host = extractRawAuthorityHost(u);
            }
            return sanitizeExtractedHost(host);
        } catch (IllegalArgumentException e) {
            return sanitizeExtractedHost(extractRawAuthorityHost(u));
        }
    }

    private static String extractRawAuthorityHost(String u) {
        int scheme = u.indexOf("://");
        if (scheme < 0) return "";
        String after = u.substring(scheme + 3);
        int delim = findFirstDelim(after, "/?#;");
        String authority = delim >= 0 ? after.substring(0, delim) : after;
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.startsWith("[")) {
            int end = authority.indexOf(']');
            return end > 0 ? authority.substring(0, end + 1) : "";
        }
        int colon = authority.indexOf(':');
        return colon >= 0 ? authority.substring(0, colon) : authority;
    }

    private static String sanitizeExtractedHost(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty() || h.indexOf(' ') >= 0 || h.indexOf('@') >= 0
                || h.indexOf('?') >= 0 || h.indexOf('#') >= 0 || h.indexOf('%') >= 0) {
            return "";
        }
        if (hasTokenHostLabel(h)) return "";
        return h;
    }

    private static int findFirstDelim(String s, String delims) {
        int best = -1;
        for (int i = 0; i < delims.length(); i++) {
            int idx = s.indexOf(delims.charAt(i));
            if (idx >= 0 && (best < 0 || idx < best)) best = idx;
        }
        return best;
    }

    /** Host label safe for display and TalkBack; never echoes raw URL or key. */
    static String safeHostLabel(String url, String fallback) {
        String host = safeHost(url);
        return host.isEmpty() ? (fallback == null ? "Saved address" : fallback) : host;
    }

    /** Only plainly harmless addresses may be prefilled in an editor. */
    static boolean canPrefillAddress(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        return !hasSensitiveUrlPart(url) && !safeHost(url).isEmpty();
    }

    /**
     * Fixed safe message shown for any failed server list import.
     * Never includes anything from the pasted text or from the exception message.
     */
    static String importErrorMessage(Throwable ignoredError) {
        return IMPORT_ERROR_FIXED;
    }

    /**
     * Redacts keys, bearer tokens, URL credentials, query parameters and sensitive URLs from
     * any error message or text before displaying it on screen or reading it via TalkBack.
     */
    static String redactSecrets(String text, String secretKey, String rawUrl) {
        if (text == null || text.isEmpty()) return "";
        String out = text;
        if (secretKey != null) {
            String trimmed = secretKey.trim();
            if (!trimmed.isEmpty()) {
                out = out.replace(trimmed, "[hidden]");
                int colon = trimmed.indexOf(':');
                if (colon > 0 && colon + 1 < trimmed.length()) {
                    String val = trimmed.substring(colon + 1).trim();
                    if (!val.isEmpty()) out = out.replace(val, "[hidden]");
                }
                if (trimmed.regionMatches(true, 0, "Bearer ", 0, 7) && trimmed.length() > 7) {
                    out = out.replace(trimmed.substring(7).trim(), "[hidden]");
                }
            }
        }
        if (rawUrl != null && !rawUrl.trim().isEmpty() && hasSensitiveUrlPart(rawUrl)) {
            String host = safeHost(rawUrl);
            out = out.replace(rawUrl.trim(), host.isEmpty() ? "[address hidden]" : host);
        }
        // Replace any embedded URL that has sensitive parts with only its harmless host (or placeholder).
        Matcher um = URL_IN_TEXT.matcher(out);
        StringBuffer sb = new StringBuffer();
        while (um.find()) {
            String found = um.group();
            if (hasSensitiveUrlPart(found)) {
                String host = safeHost(found);
                um.appendReplacement(sb, Matcher.quoteReplacement(host.isEmpty() ? "[address hidden]" : host));
            } else {
                um.appendReplacement(sb, Matcher.quoteReplacement(found));
            }
        }
        um.appendTail(sb);
        out = sb.toString();

        out = URL_USERINFO.matcher(out).replaceAll("$1[hidden]@");
        out = SECRET_PARAM.matcher(out).replaceAll("$1$2=[hidden]");
        out = AUTH_HEADER.matcher(out).replaceAll("$1 [hidden]");
        out = KNOWN_KEY_PREFIX.matcher(out).replaceAll("[hidden]");
        return out;
    }

    static AccessibilityState accessibilityState(Boolean enabled) {
        if (enabled == null) return AccessibilityState.UNKNOWN;
        return enabled ? AccessibilityState.ON : AccessibilityState.OFF;
    }

    static GitHubState githubState(Boolean linuxInstalled, String stepName, String login) {
        if (linuxInstalled == null) return GitHubState.UNKNOWN;
        if (!linuxInstalled) return GitHubState.NEEDS_WORKSPACE;
        if ("INSTALLING".equals(stepName) || "WAITING".equals(stepName) || "FINISHING".equals(stepName)) {
            return GitHubState.SIGNING_IN;
        }
        if ("ERROR".equals(stepName)) return GitHubState.ERROR;
        if (login == null) return GitHubState.UNKNOWN;
        if (login.trim().isEmpty()) return GitHubState.NOT_CONNECTED;
        return GitHubState.CONNECTED;
    }

    static GitHubActionKey githubActionKey(GitHubState state) {
        if (state == GitHubState.CONNECTED) return GitHubActionKey.MANAGE;
        if (state == GitHubState.ERROR) return GitHubActionKey.TRY_AGAIN;
        if (state == GitHubState.NOT_CONNECTED) return GitHubActionKey.CONNECT;
        return GitHubActionKey.OPEN;
    }

    static String sanitizeHandle(String login) {
        if (login == null) return "";
        String t = login.trim();
        return t.matches("[A-Za-z0-9-]+") ? t : "";
    }

    static ServerState serverState(boolean on, int toolCount, boolean checking) {
        if (checking) return ServerState.CHECKING;
        if (!on) return ServerState.OFF;
        if (toolCount < 0) return ServerState.ON_UNKNOWN_TOOLS;
        if (toolCount == 0) return ServerState.ON_NO_TOOLS;
        return ServerState.ON_WITH_TOOLS;
    }

    static ServerSubtitleSpec serverSubtitleSpec(String url, boolean on, int toolCount,
                                                   boolean checking, boolean checkFailed,
                                                   String hiddenFallback) {
        String host = safeHostLabel(url, hiddenFallback);
        ServerState st = serverState(on, toolCount, checking);
        switch (st) {
            case CHECKING:
                return new ServerSubtitleSpec(host, ServerSubtitleKey.CHECKING, toolCount);
            case OFF:
                if (toolCount == 1) return new ServerSubtitleSpec(host, ServerSubtitleKey.OFF_ONE, 1);
                if (toolCount > 1) return new ServerSubtitleSpec(host, ServerSubtitleKey.OFF_MANY, toolCount);
                return new ServerSubtitleSpec(host, ServerSubtitleKey.OFF_NONE, 0);
            case ON_UNKNOWN_TOOLS:
                return new ServerSubtitleSpec(host, ServerSubtitleKey.ON_UNKNOWN, toolCount);
            case ON_NO_TOOLS:
                return checkFailed
                        ? new ServerSubtitleSpec(host, ServerSubtitleKey.ON_CHECK_FAILED, 0)
                        : new ServerSubtitleSpec(host, ServerSubtitleKey.ON_NONE, 0);
            default:
                return toolCount == 1
                        ? new ServerSubtitleSpec(host, ServerSubtitleKey.ON_ONE, 1)
                        : new ServerSubtitleSpec(host, ServerSubtitleKey.ON_MANY, toolCount);
        }
    }

    /** Every Connected row is backed by a real screen or Android settings intent (no dead rows). */
    static List<ConnectedRow> connectedRows(boolean hasPhoneToolsScreen, boolean hasAccessibilityIntent,
                                            boolean hasGitHubScreen) {
        List<ConnectedRow> rows = new ArrayList<>();
        if (hasPhoneToolsScreen) rows.add(ConnectedRow.PHONE_TOOLS);
        if (hasAccessibilityIntent) rows.add(ConnectedRow.SEE_AND_TAP);
        if (hasGitHubScreen) rows.add(ConnectedRow.GITHUB);
        return rows;
    }

    // ================================================================== Single-queue server coordinator

    enum ServerOpStatus {
        OK,
        DROPPED_STALE,
        DROPPED_NAME_TAKEN,
        ERROR
    }

    static final class ServerOpResult {
        final ServerOpStatus status;
        final String id;
        final int toolCount;
        final String error;

        ServerOpResult(ServerOpStatus status, String id, int toolCount, String error) {
            this.status = status;
            this.id = id;
            this.toolCount = toolCount;
            this.error = error;
        }

        boolean succeeded() {
            return status == ServerOpStatus.OK;
        }
    }

    /** Store adapter so JVM tests exercise the exact queue/version/rollback logic the screen uses. */
    interface ServerStore {
        Object find(String id);
        boolean isFree(String id);
        boolean editChangesUrlOrKey(String id, Object expectedInstance, String url, String newKey);
        void saveToggle(String id, Object expectedInstance, boolean on) throws Exception;
        void saveTools(String id, Object expectedInstance, Object tools) throws Exception;
        void saveEdit(String id, Object expectedInstance, String url, Object tools, String newKey) throws Exception;
        void saveAdd(String id, String url, Object tools, String newKey) throws Exception;
        void remove(String id, Object expectedInstance) throws Exception;
    }

    /**
     * Single-queue coordinator for EVERY mutation to MCP servers: switch, test, edit, add,
     * import and remove. Enforces FIFO tap ordering, per-server version checks before saving,
     * and never reports success unless the store save returns without throwing.
     */
    static final class ServerCoordinator {
        private final Executor queue;
        private final Map<String, Integer> versions = new HashMap<>();
        private final Set<String> testing = new HashSet<>();
        private final Set<String> checkFailed = new HashSet<>();

        ServerCoordinator() {
            this(Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "maya-mcp-queue");
                t.setDaemon(true);
                return t;
            }));
        }

        ServerCoordinator(Executor queue) {
            this.queue = queue;
        }

        synchronized int currentVersion(String id) {
            Integer v = versions.get(id);
            return v == null ? 0 : v;
        }

        private synchronized int bumpVersion(String id) {
            int next = currentVersion(id) + 1;
            versions.put(id, next);
            return next;
        }

        synchronized void markTesting(String id, boolean active) {
            if (id == null) return;
            if (active) testing.add(id);
            else testing.remove(id);
        }

        synchronized boolean isTesting(String id) {
            return id != null && testing.contains(id);
        }

        synchronized boolean hasAnyTesting() {
            return !testing.isEmpty();
        }

        /** Remembers a failed tool check so the row says so instead of "No tools found yet". */
        synchronized void markCheckFailed(String id, boolean failed) {
            if (id == null) return;
            if (failed) checkFailed.add(id);
            else checkFailed.remove(id);
        }

        synchronized boolean isCheckFailed(String id) {
            return id != null && checkFailed.contains(id);
        }

        void submit(Runnable task) {
            queue.execute(task);
        }

        /** Runs a switch toggle in FIFO order. A toggle is not a conflicting change: tests/imports keep going. */
        void toggle(ServerStore store, String id, Object expectedInstance, boolean on,
                    Callback<ServerOpResult> callback) {
            queue.execute(() -> {
                ServerOpResult res;
                Object cur = store.find(id);
                if (cur == null || cur != expectedInstance) {
                    res = new ServerOpResult(ServerOpStatus.DROPPED_STALE, id, -1, null);
                } else {
                    try {
                        store.saveToggle(id, expectedInstance, on);
                        res = new ServerOpResult(ServerOpStatus.OK, id, -1, null);
                    } catch (Exception e) {
                        String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        res = new ServerOpResult(ServerOpStatus.ERROR, id, -1, redactSecrets(raw, null, null));
                    }
                }
                if (callback != null) callback.onResult(res);
            });
        }

        /** Commits discovered tools only if the server still exists at startVersion. A tools-only result never conflicts. */
        void commitTools(ServerStore store, String id, Object expectedInstance, int startVersion,
                         Object tools, int toolCount, String secretKey, String rawUrl,
                         Callback<ServerOpResult> callback) {
            queue.execute(() -> {
                ServerOpResult res;
                Object cur = store.find(id);
                if (cur == null || cur != expectedInstance || currentVersion(id) != startVersion) {
                    res = new ServerOpResult(ServerOpStatus.DROPPED_STALE, id, -1, null);
                } else {
                    try {
                        store.saveTools(id, expectedInstance, tools);
                        res = new ServerOpResult(ServerOpStatus.OK, id, toolCount, null);
                    } catch (Exception e) {
                        String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        res = new ServerOpResult(ServerOpStatus.ERROR, id, -1,
                                redactSecrets(raw, secretKey, rawUrl));
                    }
                }
                if (callback != null) callback.onResult(res);
            });
        }

        /** Commits an edit only if the server still exists at startVersion. */
        void commitEdit(ServerStore store, String id, Object expectedInstance, int startVersion,
                        String url, Object tools, int toolCount, String newKey, String usedKey,
                        Callback<ServerOpResult> callback) {
            queue.execute(() -> {
                ServerOpResult res;
                Object cur = store.find(id);
                if (cur == null || cur != expectedInstance || currentVersion(id) != startVersion) {
                    res = new ServerOpResult(ServerOpStatus.DROPPED_STALE, id, -1, null);
                } else {
                    try {
                        boolean conflicts = store.editChangesUrlOrKey(id, expectedInstance, url, newKey);
                        store.saveEdit(id, expectedInstance, url, tools, newKey);
                        if (conflicts) bumpVersion(id);
                        markCheckFailed(id, false);
                        res = new ServerOpResult(ServerOpStatus.OK, id, toolCount, null);
                    } catch (Exception e) {
                        String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        res = new ServerOpResult(ServerOpStatus.ERROR, id, -1,
                                redactSecrets(raw, usedKey, url));
                    }
                }
                if (callback != null) callback.onResult(res);
            });
        }

        /** Commits a new server only if the id is still free and at startVersion. */
        void commitAdd(ServerStore store, String id, int startVersion,
                       String url, Object tools, int toolCount, String newKey,
                       Callback<ServerOpResult> callback) {
            queue.execute(() -> {
                ServerOpResult res;
                if (currentVersion(id) != startVersion || !store.isFree(id)) {
                    res = new ServerOpResult(ServerOpStatus.DROPPED_NAME_TAKEN, id, -1, null);
                } else {
                    try {
                        store.saveAdd(id, url, tools, newKey);
                        bumpVersion(id);
                        res = new ServerOpResult(ServerOpStatus.OK, id, toolCount, null);
                    } catch (Exception e) {
                        String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        res = new ServerOpResult(ServerOpStatus.ERROR, id, -1,
                                redactSecrets(raw, newKey, url));
                    }
                }
                if (callback != null) callback.onResult(res);
            });
        }

        /** Removes a server and bumps its version so any in-flight check/edit drops cleanly. */
        void remove(ServerStore store, String id, Object expectedInstance,
                    Callback<ServerOpResult> callback) {
            queue.execute(() -> {
                ServerOpResult res;
                Object cur = store.find(id);
                if (cur == null || cur != expectedInstance) {
                    res = new ServerOpResult(ServerOpStatus.DROPPED_STALE, id, -1, null);
                } else {
                    try {
                        store.remove(id, expectedInstance);
                        bumpVersion(id);
                        markTesting(id, false);
                        markCheckFailed(id, false);
                        res = new ServerOpResult(ServerOpStatus.OK, id, -1, null);
                    } catch (Exception e) {
                        String raw = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        res = new ServerOpResult(ServerOpStatus.ERROR, id, -1, redactSecrets(raw, null, null));
                    }
                }
                if (callback != null) callback.onResult(res);
            });
        }

        /** Records that an import added the given server ids on the queue and returns their versions. */
        synchronized Map<String, Integer> recordImported(List<String> addedIds) {
            Map<String, Integer> started = new HashMap<>();
            if (addedIds == null) return started;
            for (String id : addedIds) {
                markCheckFailed(id, false);
                started.put(id, bumpVersion(id));
            }
            return started;
        }
    }

    interface Callback<T> {
        void onResult(T value);
    }

    /**
     * Rebuild-safe delivery slot: keeps in-flight count and delivers every completion that
     * finished while no screen instance is attached, in the order they arrived, as soon as
     * the recreated screen attaches.
     */
    static final class ResultSlot<T> {
        private int inFlight = 0;
        private final ArrayDeque<T> pending = new ArrayDeque<>();
        private Callback<T> listener = null;

        synchronized void beginWork() {
            inFlight++;
        }

        synchronized boolean isBusy() {
            return inFlight > 0;
        }

        void complete(T result) {
            Callback<T> target;
            synchronized (this) {
                if (inFlight > 0) inFlight--;
                target = listener;
                if (target == null) {
                    pending.addLast(result);
                    return;
                }
            }
            target.onResult(result);
        }

        /** Attaches the current screen listener; immediately delivers any queued completions in order. */
        void attach(Callback<T> newListener) {
            List<T> toDeliver;
            synchronized (this) {
                listener = newListener;
                toDeliver = new ArrayList<>(pending);
                pending.clear();
            }
            if (newListener == null) return;
            for (T value : toDeliver) newListener.onResult(value);
        }

        /** Detaches only if this listener is still the active one. */
        synchronized void detach(Callback<T> owner) {
            if (listener == owner) listener = null;
        }
    }

    /** Banner text the Connected/Skills screens show; an empty message means the banner is gone. */
    static final class BannerState {
        final String message;
        final boolean error;

        BannerState(String message, boolean error) {
            this.message = message == null ? "" : message;
            this.error = error;
        }

        boolean isEmpty() {
            return message.isEmpty();
        }

        /**
         * A later action with showBanner=true replaces the banner, including an empty
         * message that clears an old error. Events with showBanner=false leave it as it is.
         */
        static BannerState apply(BannerState current, String message, boolean error, boolean showBanner) {
            BannerState prev = current == null ? new BannerState("", false) : current;
            if (!showBanner) return prev;
            return new BannerState(message, error);
        }
    }

    /**
     * One small plain class holding the state of an open dialog's operation. The dialog reads
     * this when the screen starts again after Home, another app, or a rotation, so it never
     * stays on "Checking..." / a disabled button after the work has finished.
     */
    static final class DialogOpState {
        enum Kind { NONE, TEST, EDIT, IMPORT, SKILL_READ, WRITE }

        enum Phase { IDLE, RUNNING, SUCCESS, FAILURE }

        private Kind kind = Kind.NONE;
        private Phase phase = Phase.IDLE;
        private String subjectId = "";
        private String statusText = "";
        private boolean error = false;
        private boolean primaryEnabled = true;
        private boolean dismissOnSuccess = false;
        private int lastOpId = 0;
        private int opId = 0;

        /** Starts an operation and returns its own number; a result for an older number is ignored. */
        synchronized int start(Kind kind, String subjectId, String runningText) {
            this.opId = ++lastOpId;
            this.kind = kind == null ? Kind.NONE : kind;
            this.phase = Phase.RUNNING;
            this.subjectId = subjectId == null ? "" : subjectId;
            this.statusText = runningText == null ? "" : runningText;
            this.error = false;
            this.primaryEnabled = false;
            this.dismissOnSuccess = false;
            return this.opId;
        }

        synchronized void succeed(String text, boolean dismiss) {
            succeed(opId, text, dismiss);
        }

        synchronized void succeed(int forOpId, String text, boolean dismiss) {
            if (forOpId == 0 || forOpId != opId) return;
            this.phase = Phase.SUCCESS;
            this.statusText = text == null ? "" : text;
            this.error = false;
            this.primaryEnabled = true;
            this.dismissOnSuccess = dismiss;
        }

        synchronized void fail(String text) {
            fail(opId, text);
        }

        synchronized void fail(int forOpId, String text) {
            if (forOpId == 0 || forOpId != opId) return;
            this.phase = Phase.FAILURE;
            this.statusText = text == null ? "" : text;
            this.error = true;
            this.primaryEnabled = true;
            this.dismissOnSuccess = false;
        }

        synchronized void clear() {
            opId = 0;
            kind = Kind.NONE;
            phase = Phase.IDLE;
            subjectId = "";
            statusText = "";
            error = false;
            primaryEnabled = true;
            dismissOnSuccess = false;
        }

        synchronized Snapshot snapshot() {
            return new Snapshot(opId, kind, phase, subjectId, statusText, error, primaryEnabled, dismissOnSuccess);
        }

        /** True only when this operation belongs to the dialog with the same kind and subject. */
        static boolean matches(Kind opKind, String opSubjectId, Kind dialogKind, String dialogSubjectId) {
            Kind ok = opKind == null ? Kind.NONE : opKind;
            Kind dk = dialogKind == null ? Kind.NONE : dialogKind;
            String os = opSubjectId == null ? "" : opSubjectId;
            String ds = dialogSubjectId == null ? "" : dialogSubjectId;
            return ok == dk && os.equals(ds);
        }

        static final class Snapshot {
            final int opId;
            final Kind kind;
            final Phase phase;
            final String subjectId;
            final String statusText;
            final boolean error;
            final boolean primaryEnabled;
            final boolean dismissOnSuccess;

            Snapshot(int opId, Kind kind, Phase phase, String subjectId, String statusText,
                     boolean error, boolean primaryEnabled, boolean dismissOnSuccess) {
                this.opId = opId;
                this.kind = kind;
                this.phase = phase;
                this.subjectId = subjectId == null ? "" : subjectId;
                this.statusText = statusText == null ? "" : statusText;
                this.error = error;
                this.primaryEnabled = primaryEnabled;
                this.dismissOnSuccess = dismissOnSuccess;
            }

            boolean belongsTo(Kind dialogKind, String dialogSubjectId) {
                return DialogOpState.matches(kind, subjectId, dialogKind, dialogSubjectId);
            }

            boolean isIdle() {
                return phase == Phase.IDLE || kind == Kind.NONE;
            }

            boolean isRunning() {
                return phase == Phase.RUNNING;
            }

            boolean isFinished() {
                return phase == Phase.SUCCESS || phase == Phase.FAILURE;
            }
        }
    }

    /** True when an edit should bump the server version: the address or the key actually changed. */
    static boolean editChangesUrlOrKey(String oldUrl, String newUrl, String newKey) {
        String prev = oldUrl == null ? "" : oldUrl;
        String next = newUrl == null ? "" : newUrl;
        return !prev.equals(next) || newKey != null;
    }

    // ================================================================== Skills

    static final int MAX_SKILL_NAME_CHARS = 80;
    static final int MAX_SKILL_DESC_CHARS = 240;
    static final int MAX_SKILL_BODY_CHARS = 8000;
    static final long MAX_SKILL_FILE_BYTES = 1024L * 1024L;

    static final int MAX_SERVER_TOOL_NAME_CHARS = 80;
    static final int MAX_SERVER_TOOL_DESC_CHARS = 240;

    enum SkillsScreenState {
        LOADING,
        NO_WORKSPACE,
        EMPTY,
        LIST,
        ERROR
    }

    enum SkillOrigin {
        BUILT_IN,
        WORKSPACE
    }

    enum SkillAvailability {
        READY,
        ALWAYS_READY
    }

    static final class SkillRowSpec {
        final String name;
        final String description;
        final boolean hasDescription;
        final SkillAvailability availability;
        final SkillOrigin origin;
        final boolean removable;

        SkillRowSpec(String name, String description, boolean hasDescription,
                     SkillAvailability availability, SkillOrigin origin, boolean removable) {
            this.name = name;
            this.description = description;
            this.hasDescription = hasDescription;
            this.availability = availability;
            this.origin = origin;
            this.removable = removable;
        }
    }

    static SkillsScreenState skillsScreenState(boolean loading, boolean error,
                                               Boolean linuxInstalled, int skillCount) {
        if (loading) return SkillsScreenState.LOADING;
        if (error) return SkillsScreenState.ERROR;
        if (linuxInstalled == null) return SkillsScreenState.LOADING;
        if (!linuxInstalled) return SkillsScreenState.NO_WORKSPACE;
        return skillCount <= 0 ? SkillsScreenState.EMPTY : SkillsScreenState.LIST;
    }

    static boolean isBuiltInSkill(String name, String ownName) {
        return name != null && ownName != null && !ownName.isEmpty() && name.equals(ownName);
    }

    static SkillOrigin skillOrigin(String name, String ownName) {
        return isBuiltInSkill(name, ownName) ? SkillOrigin.BUILT_IN : SkillOrigin.WORKSPACE;
    }

    static SkillAvailability skillAvailability(String name, String ownName) {
        return isBuiltInSkill(name, ownName) ? SkillAvailability.ALWAYS_READY : SkillAvailability.READY;
    }

    static boolean canRemoveSkill(String name, String ownName) {
        return name != null && !name.trim().isEmpty() && !isBuiltInSkill(name, ownName);
    }

    static boolean showSkillActions(SkillsScreenState state) {
        return state == SkillsScreenState.EMPTY || state == SkillsScreenState.LIST;
    }

    static SkillRowSpec skillRowSpec(String rawName, String rawDescription,
                                     String ownName, String fallbackName, String emptyDesc) {
        String safeName = safeSkillName(rawName, fallbackName);
        String cleanDesc = safeSkillDescription(rawDescription, "");
        boolean hasDesc = !cleanDesc.isEmpty();
        return new SkillRowSpec(
                safeName,
                hasDesc ? cleanDesc : (emptyDesc == null ? "No description saved" : emptyDesc),
                hasDesc,
                skillAvailability(rawName, ownName),
                skillOrigin(rawName, ownName),
                canRemoveSkill(rawName, ownName));
    }

    static boolean isSkillFileTooLarge(long sizeBytes) {
        return sizeBytes < 0 || sizeBytes > MAX_SKILL_FILE_BYTES;
    }

    /** Cleans and shortens an untrusted skill name for display and TalkBack (single line). */
    static String safeSkillName(String raw, String fallback) {
        String clean = singleLinePlainText(raw, MAX_SKILL_NAME_CHARS);
        return clean.isEmpty() ? (fallback == null ? "Skill" : fallback) : clean;
    }

    /** Cleans and shortens an untrusted skill description for display and TalkBack (single line). */
    static String safeSkillDescription(String raw, String fallback) {
        String clean = singleLinePlainText(raw, MAX_SKILL_DESC_CHARS);
        return clean.isEmpty() ? (fallback == null ? "" : fallback) : clean;
    }

    /** Cleans and shortens an untrusted MCP server tool name for display and TalkBack. */
    static String safeServerToolName(String raw) {
        String clean = singleLinePlainText(raw, MAX_SERVER_TOOL_NAME_CHARS);
        return plainToolFallback(clean);
    }

    /** Cleans and shortens an untrusted MCP server tool description for display and TalkBack. */
    static String safeServerToolDesc(String raw) {
        return singleLinePlainText(raw, MAX_SERVER_TOOL_DESC_CHARS);
    }

    private static String singleLinePlainText(String raw, int maxChars) {
        if (raw == null || raw.isEmpty()) return "";
        int limit = maxChars > 0 ? maxChars : MAX_SKILL_DESC_CHARS;
        // Bound scan work even on multi-megabyte hostile inputs while still skipping runs of bidi/control chars.
        int scanLimit = Math.min(raw.length(), limit * 64 + 4096);
        StringBuilder sb = new StringBuilder(Math.min(limit + 2, 512));
        boolean pendingSpace = false;
        boolean truncated = scanLimit < raw.length();
        for (int i = 0; i < scanLimit; ) {
            int cp = raw.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == '\r' || cp == '\n' || cp == '\t' || Character.isWhitespace(cp)) {
                if (sb.length() > 0) pendingSpace = true;
                continue;
            }
            if (!isSafePlainCodePoint(cp)) continue;
            if (pendingSpace) {
                if (sb.length() >= limit) {
                    truncated = true;
                    break;
                }
                sb.append(' ');
                pendingSpace = false;
            }
            int charCount = Character.charCount(cp);
            if (sb.length() + charCount > limit) {
                truncated = true;
                break;
            }
            sb.appendCodePoint(cp);
        }
        String out = sb.toString().trim();
        return truncated ? out + "…" : out;
    }

    private static boolean isSafePlainCodePoint(int cp) {
        if (cp < 0x20 && cp != '\n' && cp != '\t') return false;
        if (cp == 0x7F || (cp >= 0x80 && cp <= 0x9F)) return false;
        if ((cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069)
                || cp == 0x200E || cp == 0x200F || cp == 0x061C
                || cp == 0x200B || cp == 0x200C || cp == 0x200D || cp == 0xFEFF) {
            return false;
        }
        return true;
    }

    /**
     * Prepares untrusted external skill text for display as plain text only:
     * normalizes line endings, strips control characters and Unicode bidi overrides/isolates
     * so text cannot visually spoof directions, and truncates safely.
     */
    static String plainSkillText(String raw, int maxChars) {
        if (raw == null || raw.isEmpty()) return "";
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        // Bound work on huge hostile inputs before scanning every character.
        int scanLimit = maxChars > 0 ? Math.min(normalized.length(), maxChars * 4 + 256) : normalized.length();
        StringBuilder sb = new StringBuilder(Math.min(scanLimit, 4096));
        for (int i = 0; i < scanLimit; ) {
            int cp = normalized.codePointAt(i);
            int charCount = Character.charCount(cp);
            if (isSafePlainCodePoint(cp)) sb.appendCodePoint(cp);
            i += charCount;
        }
        String clean = sb.toString().trim();
        if (maxChars > 0 && (clean.length() > maxChars || scanLimit < normalized.length())) {
            return truncateAtCodeUnitSafe(clean, maxChars);
        }
        return clean;
    }

    private static String truncateAtCodeUnitSafe(String s, int maxChars) {
        if (maxChars <= 0 || s.length() <= maxChars) return s;
        int end = maxChars;
        if (end > 0 && Character.isHighSurrogate(s.charAt(end - 1))) end--;
        return s.substring(0, end) + "…";
    }
}
