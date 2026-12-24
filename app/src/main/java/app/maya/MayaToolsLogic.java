package app.maya;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure Java logic for Maya's three Tools screens (N12): PhoneTools, Connected and Skills.
 * Keeps counts, plain state sentences, row visibility, URL/key redaction, and safe plain-text
 * formatting free of Android dependencies so unit tests run directly on the JVM.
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

    /** Returns valid group keys in display order. */
    static List<String> visibleGroupKeys(String[][] groups) {
        List<String> keys = new ArrayList<>();
        if (groups == null) return keys;
        for (String[] g : groups) {
            if (g != null && g.length > 0 && g[0] != null && !g[0].trim().isEmpty()) {
                keys.add(g[0]);
            }
        }
        return keys;
    }

    static BarKind barKind(ToolCounts counts) {
        if (counts == null || counts.total <= 0 || counts.on <= 0) return BarKind.NONE;
        return counts.on >= counts.total ? BarKind.ALL : BarKind.SOME;
    }

    static String toolsSummaryText(ToolCounts counts) {
        if (counts == null || counts.total <= 0) return "No tools listed";
        return counts.on + " of " + counts.total + " tools on";
    }

    static String toolsShortText(ToolCounts counts) {
        if (counts == null || counts.total <= 0) return "No tools listed";
        return counts.on + " of " + counts.total + " on";
    }

    static String toolsSummaryText(Boolean known, ToolCounts counts) {
        if (known == null || !known) return "Not checked yet";
        return toolsSummaryText(counts);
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

    /**
     * Never offer Buddy's "Show codes in SMS" switch on Maya's screen because allowing
     * one-time codes and PINs in SMS would weaken safety rules.
     */
    static boolean shouldOfferSmsCodes() {
        return false;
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

    enum ServerState {
        CHECKING,
        OFF,
        ON_UNKNOWN_TOOLS,
        ON_NO_TOOLS,
        ON_WITH_TOOLS
    }

    private static final Pattern SECRET_PARAM = Pattern.compile(
            "(?i)([?&;])(api[_-]?key|apikey|key|token|access[_-]?token|auth|secret|password|passwd|pwd|sig|signature|x-api-key)=([^&#;\\s]*)");
    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(bearer|basic|token)\\s+[A-Za-z0-9._~+/=-]{6,}");
    private static final Pattern KNOWN_KEY_PREFIX = Pattern.compile(
            "(?<![A-Za-z0-9])(sk-[A-Za-z0-9_-]{8,}|pk-[A-Za-z0-9_-]{8,}|ghp_[A-Za-z0-9]{8,}|gho_[A-Za-z0-9]{8,}"
                    + "|ghs_[A-Za-z0-9]{8,}|ghu_[A-Za-z0-9]{8,}|github_pat_[A-Za-z0-9_]{8,}"
                    + "|AIza[A-Za-z0-9_-]{12,}|xox[bpars]-[A-Za-z0-9-]{8,}|or-[A-Za-z0-9_-]{8,})");
    private static final Pattern URL_USERINFO = Pattern.compile(
            "(?i)(https?://)([^/@\\s]+)@");
    private static final Pattern URL_IN_TEXT = Pattern.compile(
            "(?i)https?://[^\\s\"'<>)]+");
    private static final Pattern LONG_OPAQUE_TOKEN = Pattern.compile(
            "(?=[A-Za-z0-9_-]*\\d)(?=[A-Za-z0-9_-]*[A-Za-z])[A-Za-z0-9_-]{24,}");
    private static final Pattern SENSITIVE_PATH_WORD = Pattern.compile(
            "(?i)/(token|tokens|key|keys|apikey|api_key|secret|secrets|auth|password|sig)/[^/]+");

    /**
     * Returns true if this address might contain a key, token, password, query parameter,
     * fragment, or userinfo. Such addresses must never be shown verbatim or prefilled.
     */
    static boolean hasSensitiveUrlPart(String url) {
        if (url == null) return false;
        String u = url.trim();
        if (u.isEmpty()) return false;
        if (u.indexOf('?') >= 0 || u.indexOf('#') >= 0) return true;
        if (URL_USERINFO.matcher(u).find()) return true;
        if (KNOWN_KEY_PREFIX.matcher(u).find()) return true;
        try {
            URI uri = URI.create(u.replace(" ", "%20"));
            if (uri.getRawUserInfo() != null && !uri.getRawUserInfo().isEmpty()) return true;
            if (uri.getRawQuery() != null && !uri.getRawQuery().isEmpty()) return true;
            if (uri.getRawFragment() != null && !uri.getRawFragment().isEmpty()) return true;
            String path = uri.getRawPath();
            if (path != null) {
                if (SENSITIVE_PATH_WORD.matcher(path).find()) return true;
                for (String seg : path.split("/")) {
                    if (LONG_OPAQUE_TOKEN.matcher(seg).matches()) return true;
                }
            }
        } catch (IllegalArgumentException e) {
            // Unparseable URL might hold credentials or tokens; treat conservatively as sensitive.
            return true;
        }
        return false;
    }

    /**
     * Returns ONLY the lowercase hostname (never scheme, userinfo, path, query or fragment).
     * Returns "" when the input is blank, malformed, or does not look like a host URL.
     */
    static String safeHost(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return "";
        if (!u.contains("://")) return "";
        try {
            URI uri = URI.create(u.replace(" ", "%20"));
            String host = uri.getHost();
            if (host == null || host.trim().isEmpty()) {
                // Fallback for authority containing characters URI rejects (e.g. raw '@' in userinfo).
                String after = u.substring(u.indexOf("://") + 3);
                int slash = findFirstDelim(after, "/?#");
                String authority = slash >= 0 ? after.substring(0, slash) : after;
                int at = authority.lastIndexOf('@');
                if (at >= 0) authority = authority.substring(at + 1);
                if (authority.startsWith("[")) {
                    int end = authority.indexOf(']');
                    host = end > 0 ? authority.substring(0, end + 1) : "";
                } else {
                    int colon = authority.indexOf(':');
                    host = colon >= 0 ? authority.substring(0, colon) : authority;
                }
            }
            if (host == null) return "";
            host = host.trim().toLowerCase(Locale.ROOT);
            if (host.isEmpty() || host.indexOf(' ') >= 0 || host.indexOf('@') >= 0
                    || host.indexOf('?') >= 0 || host.indexOf('#') >= 0) {
                return "";
            }
            if (KNOWN_KEY_PREFIX.matcher(host).find()) return "";
            return host;
        } catch (IllegalArgumentException e) {
            // Still try to extract bare host safely after any userinfo and before path/query.
            int scheme = u.indexOf("://");
            if (scheme < 0) return "";
            String after = u.substring(scheme + 3);
            int delim = findFirstDelim(after, "/?#");
            String authority = delim >= 0 ? after.substring(0, delim) : after;
            int at = authority.lastIndexOf('@');
            if (at >= 0) authority = authority.substring(at + 1);
            int colon = authority.indexOf(':');
            if (colon >= 0 && !authority.startsWith("[")) authority = authority.substring(0, colon);
            authority = authority.trim().toLowerCase(Locale.ROOT);
            if (authority.isEmpty() || authority.contains(" ") || authority.contains("@")
                    || KNOWN_KEY_PREFIX.matcher(authority).find()
                    || LONG_OPAQUE_TOKEN.matcher(authority).matches()) {
                return "";
            }
            return authority;
        }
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

    /** Only clean addresses without query/userinfo/fragment/tokens may be prefilled in an editor. */
    static boolean canPrefillAddress(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        return !hasSensitiveUrlPart(url) && !safeHost(url).isEmpty();
    }

    /** Safe to export a list of server URLs only when none of them might hold a key or token. */
    static boolean canExportUrlsSafely(List<String> urls) {
        if (urls == null || urls.isEmpty()) return false;
        for (String u : urls) {
            if (u == null || u.trim().isEmpty() || hasSensitiveUrlPart(u)) return false;
        }
        return true;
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
        // Replace any embedded URL that has sensitive parts with only its host.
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

    static String accessibilityText(AccessibilityState state) {
        if (state == null || state == AccessibilityState.UNKNOWN) return "Not checked yet";
        return state == AccessibilityState.ON ? "On" : "Off";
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

    static String githubSummary(GitHubState state, String login) {
        if (state == null) return "Not checked yet";
        switch (state) {
            case NEEDS_WORKSPACE: return "Needs Maya's workspace";
            case SIGNING_IN: return "Signing in…";
            case ERROR: return "Sign-in didn't finish";
            case NOT_CONNECTED: return "Not connected";
            case CONNECTED: {
                String clean = sanitizeHandle(login);
                return clean.isEmpty() ? "Connected" : "Connected as @" + clean;
            }
            default: return "Checking…";
        }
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

    static String serverSubtitle(String url, boolean on, int toolCount, boolean checking) {
        String host = safeHostLabel(url, "Saved address");
        ServerState st = serverState(on, toolCount, checking);
        switch (st) {
            case CHECKING: return host + " · Checking tools…";
            case OFF:
                if (toolCount == 1) return host + " · Off · 1 tool";
                if (toolCount > 1) return host + " · Off · " + toolCount + " tools";
                return host + " · Off · No tools listed";
            case ON_UNKNOWN_TOOLS: return host + " · On · Tools not checked yet";
            case ON_NO_TOOLS: return host + " · On · No tools found yet";
            default:
                return host + " · On · " + (toolCount == 1 ? "1 tool" : toolCount + " tools");
        }
    }

    static String serverTalkBack(String id, String url, boolean on, int toolCount, boolean checking) {
        String name = (id == null || id.trim().isEmpty()) ? "Server" : id.trim();
        return name + ", " + serverSubtitle(url, on, toolCount, checking);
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

    // ================================================================== Skills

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

    static String skillCountText(int count) {
        if (count <= 0) return "No skills yet";
        if (count == 1) return "1 skill";
        return count + " skills";
    }

    static String skillOriginText(SkillOrigin origin) {
        return origin == SkillOrigin.BUILT_IN ? "Built into Maya" : "In Maya's workspace";
    }

    static String skillAvailabilityText(SkillAvailability availability) {
        return availability == SkillAvailability.ALWAYS_READY ? "Always ready" : "Ready";
    }

    static String skillSubtitle(String description, String name, String ownName) {
        String what = (description == null || description.trim().isEmpty())
                ? "No description saved" : description.trim();
        SkillOrigin origin = skillOrigin(name, ownName);
        SkillAvailability avail = skillAvailability(name, ownName);
        return what + " · " + skillAvailabilityText(avail) + " · " + skillOriginText(origin);
    }

    /**
     * Prepares untrusted external skill text for display as plain text only:
     * normalizes line endings, strips control characters and Unicode bidi overrides/isolates
     * so text cannot visually spoof directions, and truncates safely.
     */
    static String plainSkillText(String raw, int maxChars) {
        if (raw == null || raw.isEmpty()) return "";
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n');
        StringBuilder sb = new StringBuilder(normalized.length());
        for (int i = 0; i < normalized.length(); ) {
            int cp = normalized.codePointAt(i);
            int charCount = Character.charCount(cp);
            boolean keep = true;
            if (cp < 0x20 && cp != '\n' && cp != '\t') keep = false;
            else if (cp == 0x7F) keep = false;
            else if ((cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069)
                    || cp == 0x200E || cp == 0x200F || cp == 0x061C) keep = false;
            if (keep) sb.appendCodePoint(cp);
            i += charCount;
        }
        String clean = sb.toString().trim();
        if (maxChars > 0 && clean.length() > maxChars) {
            int end = maxChars;
            if (end > 0 && Character.isHighSurrogate(clean.charAt(end - 1))) end--;
            return clean.substring(0, end) + "…";
        }
        return clean;
    }
}
