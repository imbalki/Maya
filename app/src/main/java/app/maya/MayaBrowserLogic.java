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

    /** Transport-based network type shown before the ~300 MB browser download starts. */
    enum NetworkKind {
        WIFI,
        MOBILE,
        OTHER,
        OFFLINE,
        UNKNOWN
    }

    /** Transport plus metered state so metered Wi-Fi and unmetered mobile are reported truthfully. */
    static final class NetworkInfo {
        final NetworkKind kind;
        final boolean metered;

        NetworkInfo(NetworkKind kind, boolean metered) {
            this.kind = kind;
            this.metered = metered;
        }

        boolean mayCostData() {
            return kind != NetworkKind.OFFLINE && kind != NetworkKind.UNKNOWN && metered;
        }
    }

    /** The download action is disabled while the active network is offline. */
    static boolean downloadAllowed(NetworkInfo info) {
        return info != null && info.kind != NetworkKind.OFFLINE;
    }

    /**
     * Classifies the active network from Android transport flags and metered capability.
     * Never infers Wi-Fi vs mobile from the metered flag alone.
     */
    static NetworkInfo downloadNetworkInfo(boolean checkFailed, boolean connected,
                                           boolean onWifi, boolean onCellular, boolean metered) {
        if (checkFailed) return new NetworkInfo(NetworkKind.UNKNOWN, false);
        if (!connected) return new NetworkInfo(NetworkKind.OFFLINE, false);
        if (onWifi) return new NetworkInfo(NetworkKind.WIFI, metered);
        if (onCellular) return new NetworkInfo(NetworkKind.MOBILE, metered);
        return new NetworkInfo(NetworkKind.OTHER, metered);
    }

    /** Whether turning the browser switch ON should first warn about the ~300 MB download. */
    static boolean needsDownloadConfirm(boolean turningOn, boolean linuxInstalled,
                                        boolean chromiumInstalled, EngineState state) {
        return turningOn && linuxInstalled && !chromiumInstalled && state != EngineState.INSTALLING;
    }

    /** Whether opening the browser (even when the switch is already ON) must confirm download first. */
    static boolean needsDownloadBeforeOpen(boolean linuxInstalled, boolean chromiumInstalled,
                                           EngineState state) {
        return linuxInstalled && !chromiumInstalled && state != EngineState.INSTALLING;
    }

    /** Whether the live view may call {@code Browser.start()} automatically without prompting. */
    static boolean shouldAutoStartEngine(boolean linuxInstalled, boolean enabled,
                                         boolean chromiumInstalled, EngineState state) {
        return linuxInstalled && enabled && chromiumInstalled && state != EngineState.INSTALLING;
    }

    static boolean canOpenBrowser(boolean enabled, boolean linuxInstalled) {
        return enabled && linuxInstalled;
    }

    static boolean hasBrowserData(boolean chromiumInstalled, boolean hasProfileData,
                                   boolean hasSigninsData) {
        return chromiumInstalled || hasProfileData || hasSigninsData;
    }

    static boolean canWipe(boolean linuxInstalled, boolean chromiumInstalled, boolean hasProfileData,
                           boolean hasSigninsData, boolean busy, EngineState state) {
        if (busy || state == EngineState.INSTALLING) return false;
        if (hasSigninsData) return true; // the saved sign-ins note can be removed without the workspace
        if (!linuxInstalled) return false;
        return chromiumInstalled || hasProfileData;
    }

    static boolean canWipe(boolean linuxInstalled, boolean chromiumInstalled, boolean hasProfileData,
                           boolean busy, EngineState state) {
        return canWipe(linuxInstalled, chromiumInstalled, hasProfileData, false, busy, state);
    }

    /** Outcome of clearing browser data. DONE is only valid when nothing remains on disk or in prefs. */
    enum WipeOutcome {
        DONE,
        LEFTOVERS,
        FAILED,
        BUSY
    }

    static WipeOutcome wipeOutcome(boolean wasBusy, boolean hadException,
                                   boolean profileRemains, boolean signinsRemain) {
        if (wasBusy) return WipeOutcome.BUSY;
        if (hadException) return WipeOutcome.FAILED;
        if (profileRemains || signinsRemain) return WipeOutcome.LEFTOVERS;
        return WipeOutcome.DONE;
    }

    static boolean showProgressBar(StatusKind status) {
        return status == StatusKind.INSTALLING || status == StatusKind.STARTING;
    }

    /** Control state shown on the live view screen. */
    enum ControlState {
        LINUX_MISSING,
        OFF,
        INSTALLING,
        NOT_INSTALLED,
        STARTING,
        ERROR,
        WAITING_CARD,
        WAITING_MARKS,
        PAUSED_BROWSER,
        PAUSED_OTHER,
        MAYA_WORKING,
        USER_IDLE
    }

    /** Combined live-view state keeping pause control primary while surfacing extra notices. */
    static final class LiveViewState {
        final ControlState controlState;
        final boolean showCarryOn;
        final boolean showTakeOver;
        final ControlState engineNotice; // non-null when paused AND engine/setup needs attention
        final boolean showCardNotice; // true when paused AND an approval card is waiting
        final boolean showMarksNotice; // true when paused AND highlighted marks are active
        final boolean needsDownload; // true when enabled, Linux installed, Chromium missing

        LiveViewState(ControlState controlState, boolean showCarryOn, boolean showTakeOver,
                      ControlState engineNotice, boolean showCardNotice, boolean showMarksNotice,
                      boolean needsDownload) {
            this.controlState = controlState;
            this.showCarryOn = showCarryOn;
            this.showTakeOver = showTakeOver;
            this.engineNotice = engineNotice;
            this.showCardNotice = showCardNotice;
            this.showMarksNotice = showMarksNotice;
            this.needsDownload = needsDownload;
        }

        boolean hasExtraNotice() {
            return engineNotice != null || showCardNotice || showMarksNotice;
        }
    }

    /**
     * Resolves the full live-view state. While {@code paused} is true, the person is ALWAYS shown
     * as in control with Carry on visible; any engine problem, off/missing state, open card or
     * highlighted marks are surfaced in addition rather than hiding the pause.
     */
    static LiveViewState resolveLiveView(boolean linuxInstalled, boolean enabled,
                                         boolean chromiumInstalled, EngineState state,
                                         boolean agentBusy, boolean paused,
                                         boolean pausedForBrowser, boolean confirming,
                                         boolean hasMarks) {
        boolean needsDownload = needsDownloadBeforeOpen(linuxInstalled, chromiumInstalled, state) && enabled;
        ControlState engineIssue = null;
        if (!linuxInstalled) engineIssue = ControlState.LINUX_MISSING;
        else if (!enabled) engineIssue = ControlState.OFF;
        else if (state == EngineState.INSTALLING) engineIssue = ControlState.INSTALLING;
        else if (state == EngineState.ERROR) engineIssue = ControlState.ERROR;
        else if (!chromiumInstalled) engineIssue = ControlState.NOT_INSTALLED;

        if (paused) {
            ControlState cs = pausedForBrowser ? ControlState.PAUSED_BROWSER : ControlState.PAUSED_OTHER;
            return new LiveViewState(cs, true, false, engineIssue, confirming, hasMarks, needsDownload);
        }

        ControlState cs;
        if (engineIssue != null) cs = engineIssue;
        else if (confirming) cs = ControlState.WAITING_CARD;
        else if (hasMarks) cs = ControlState.WAITING_MARKS;
        else if (agentBusy) cs = ControlState.MAYA_WORKING;
        else if (state == EngineState.STARTING) cs = ControlState.STARTING;
        else cs = ControlState.USER_IDLE;

        return new LiveViewState(cs, false, cs == ControlState.MAYA_WORKING, null, false, false, needsDownload);
    }

    static ControlState controlStateFor(boolean linuxInstalled, boolean enabled,
                                        boolean chromiumInstalled, EngineState state,
                                        boolean agentBusy, boolean paused, boolean pausedForBrowser,
                                        boolean confirming, boolean hasMarks) {
        return resolveLiveView(linuxInstalled, enabled, chromiumInstalled, state,
                agentBusy, paused, pausedForBrowser, confirming, hasMarks).controlState;
    }

    static boolean showCarryOnButton(ControlState cs) {
        return cs == ControlState.PAUSED_BROWSER || cs == ControlState.PAUSED_OTHER;
    }

    /** True for both paused states so a paused preview never shows "Starting browser…". */
    static boolean isPausedControl(ControlState cs) {
        return cs == ControlState.PAUSED_BROWSER || cs == ControlState.PAUSED_OTHER;
    }

    static boolean showTakeOverButton(ControlState cs) {
        return cs == ControlState.MAYA_WORKING;
    }

    /**
     * Bounded preview height (in dp) inside the scrollable live view so the page preview never
     * collapses to zero and never pushes controls out of reach at 200% text or in landscape.
     */
    static int previewHeightDp(int screenHeightDp, boolean landscape, boolean fullPreview) {
        int h = screenHeightDp > 0 ? screenHeightDp : (landscape ? 420 : 780);
        if (fullPreview) {
            int raw = Math.round(h * 0.62f);
            int min = landscape ? 180 : 280;
            return Math.max(min, Math.min(640, raw));
        }
        if (landscape) {
            return Math.max(140, Math.min(280, Math.round(h * 0.42f)));
        }
        return Math.max(180, Math.min(420, Math.round(h * 0.36f)));
    }

    /**
     * Tracks ownership of {@code BrowserActivity.front} across {@code onResume}/{@code onPause}
     * transitions so an older activity can never clear a newer activity's token.
     *
     * <p>{@link #acquire} returns a fresh String instance with the same key text. Buddy's
     * {@code BrowserActivity} compares {@code front} by {@code equals}, so the bubble still hides
     * its thumbnail for that tab, while {@link #release} compares by identity so a same-key String
     * set by Buddy's own screen is not mistaken for Maya's token.
     */
    static final class FrontToken<T> {
        private T owner;
        private String currentKey;
        private String token;

        String acquire(T self, String key) {
            owner = self;
            currentKey = key;
            token = key == null ? null : new String(key);
            return token;
        }

        /**
         * Returns true only when this instance still owns {@code token} and that exact instance
         * is still the external front. A stale owner, stale token, or a same-key String set by
         * another screen returns false and is left untouched.
         */
        boolean release(T self, String token, String externalFront) {
            if (owner != self) return false;
            if (token == null || token != this.token) return false;
            owner = null;
            this.token = null;
            currentKey = null;
            return token == externalFront;
        }

        T owner() {
            return owner;
        }

        String currentKey() {
            return currentKey;
        }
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
