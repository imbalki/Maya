package app.maya;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure Java rules for Maya's browser settings and live view screens
 * (N13: {@code BrowserSettings.dc.html}, {@code BrowserLive.dc.html}, {@code BrowserPaused.dc.html}).
 * Keeps zero references to Android classes or {@code Browser.State} (whose static initializer
 * constructs a {@code Handler}), so every rule runs cleanly in JVM unit tests.
 */
final class MayaBrowserLogic {
    private MayaBrowserLogic() {
    }

    /** Plain Java mirror of {@code Browser.State}. */
    enum EngineState {
        OFF,
        INSTALLING,
        STARTING,
        READY,
        ERROR
    }

    static EngineState engineStateFromName(String name) {
        if (name == null) return EngineState.OFF;
        switch (name.trim().toUpperCase(Locale.ROOT)) {
            case "INSTALLING": return EngineState.INSTALLING;
            case "STARTING": return EngineState.STARTING;
            case "READY": return EngineState.READY;
            case "ERROR": return EngineState.ERROR;
            case "OFF":
            default: return EngineState.OFF;
        }
    }

    /** Switches supported by Buddy on this build (omits missing design toggles). */
    enum SettingRow {
        BACKGROUND_BROWSER
    }

    /**
     * Only "Background browser" exists in Buddy's {@code Prefs.java}.
     * "Start collapsed" and "Show when a site opens" from {@code BrowserSettings.dc.html}
     * are omitted because Buddy has no backing preference for either.
     */
    static List<SettingRow> settingsRows() {
        return Collections.singletonList(SettingRow.BACKGROUND_BROWSER);
    }

    /** Status shown on the Browser settings screen. */
    enum StatusKind {
        OFF,
        LINUX_MISSING,
        NOT_INSTALLED,
        INSTALLING,
        STARTING,
        RUNNING,
        IDLE,
        ERROR
    }

    static StatusKind statusFor(boolean enabled, boolean linuxInstalled, boolean chromiumInstalled,
                                EngineState state, String detail) {
        if (!linuxInstalled) return StatusKind.LINUX_MISSING;
        if (state == EngineState.INSTALLING) return StatusKind.INSTALLING;
        if (!enabled) return StatusKind.OFF;
        if (state == EngineState.ERROR) return StatusKind.ERROR;
        if (state == EngineState.STARTING) return StatusKind.STARTING;
        if (state == EngineState.READY) return StatusKind.RUNNING;
        return chromiumInstalled ? StatusKind.IDLE : StatusKind.NOT_INSTALLED;
    }

    /** Truthful network state shown before the ~300 MB browser download starts. */
    enum NetworkKind {
        WIFI,
        MOBILE,
        OFFLINE,
        UNKNOWN
    }

    static NetworkKind downloadNetworkKind(boolean checkFailed, boolean connected, boolean unmetered) {
        if (checkFailed) return NetworkKind.UNKNOWN;
        if (!connected) return NetworkKind.OFFLINE;
        return unmetered ? NetworkKind.WIFI : NetworkKind.MOBILE;
    }

    /** Whether turning the browser switch ON should first warn about the ~300 MB download. */
    static boolean needsDownloadConfirm(boolean turningOn, boolean linuxInstalled,
                                        boolean chromiumInstalled, EngineState state) {
        return turningOn && linuxInstalled && !chromiumInstalled && state != EngineState.INSTALLING;
    }

    static boolean canOpenBrowser(boolean enabled, boolean linuxInstalled) {
        return enabled && linuxInstalled;
    }

    static boolean canWipe(boolean linuxInstalled, boolean chromiumInstalled, boolean hasProfileData,
                           boolean busy, EngineState state) {
        if (!linuxInstalled || busy || state == EngineState.INSTALLING) return false;
        return chromiumInstalled || hasProfileData;
    }

    static boolean showProgressBar(StatusKind status) {
        return status == StatusKind.INSTALLING || status == StatusKind.STARTING;
    }

    /** Control state shown on the live view screen. */
    enum ControlState {
        LINUX_MISSING,
        OFF,
        INSTALLING,
        STARTING,
        ERROR,
        WAITING_CARD,
        WAITING_MARKS,
        PAUSED_BROWSER,
        PAUSED_OTHER,
        MAYA_WORKING,
        USER_IDLE
    }

    static ControlState controlStateFor(boolean linuxInstalled, boolean enabled, EngineState state,
                                        boolean agentBusy, boolean paused, boolean pausedForBrowser,
                                        boolean confirming, boolean hasMarks) {
        if (!linuxInstalled) return ControlState.LINUX_MISSING;
        if (!enabled) return ControlState.OFF;
        if (state == EngineState.INSTALLING) return ControlState.INSTALLING;
        if (state == EngineState.ERROR) return ControlState.ERROR;
        if (confirming) return ControlState.WAITING_CARD;
        if (hasMarks) return ControlState.WAITING_MARKS;
        if (paused && pausedForBrowser) return ControlState.PAUSED_BROWSER;
        if (paused) return ControlState.PAUSED_OTHER;
        if (agentBusy) return ControlState.MAYA_WORKING;
        if (state == EngineState.STARTING) return ControlState.STARTING;
        return ControlState.USER_IDLE;
    }

    static boolean showCarryOnButton(ControlState cs) {
        return cs == ControlState.PAUSED_BROWSER || cs == ControlState.PAUSED_OTHER;
    }

    static boolean showTakeOverButton(ControlState cs) {
        return cs == ControlState.MAYA_WORKING;
    }

    /** Human-friendly URL for display in the address bar; empty for blank pages. */
    static String displayUrl(String rawUrl) {
        if (rawUrl == null) return "";
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty() || "about:blank".equalsIgnoreCase(trimmed)) return "";
        return trimmed;
    }

    /**
     * Normalizes user-entered web address or search words.
     * Matches Buddy's {@code BrowserPanel}: only allows {@code http://} and {@code https://};
     * blocks unsafe schemes such as {@code javascript:}, {@code file:} or {@code content:}.
     * Returns empty string when input is blank or disallowed.
     */
    static String normalizeUrl(String input) {
        if (input == null) return "";
        String u = input.trim();
        if (u.isEmpty()) return "";
        String lower = u.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return u;
        }
        // Reject explicit non-http(s) schemes (e.g. javascript:, file:, content:, data:).
        int colon = u.indexOf(':');
        if (colon > 0) {
            String before = u.substring(0, colon);
            boolean looksLikeScheme = before.matches("[A-Za-z][A-Za-z0-9+.-]*");
            boolean looksLikeHostPort = u.indexOf('/') < 0 && before.contains(".") && !u.contains(" ");
            if (looksLikeScheme && !looksLikeHostPort) return "";
        }
        if (u.contains(".") && !u.contains(" ")) {
            return "https://" + u;
        }
        try {
            return "https://duckduckgo.com/?q=" + URLEncoder.encode(u, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }

    /** Safe error text helper that falls back cleanly when detail is null/blank. */
    static String safeDetail(String detail, String fallback) {
        if (detail != null && !detail.trim().isEmpty()) return detail.trim();
        return fallback == null ? "" : fallback;
    }

    /** Whether a page's chat key resolves to a valid live-view key. */
    static String resolveKey(String rawKey) {
        if (rawKey == null || rawKey.trim().isEmpty()) return "user";
        return rawKey.trim();
    }
}
