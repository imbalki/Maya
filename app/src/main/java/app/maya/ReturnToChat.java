package app.maya;

import java.util.regex.Pattern;

/** Where a finished job may show its answer. No Android state is read here. */
final class ReturnToChat {
    enum Surface { APP, PANEL }

    private ReturnToChat() {}

    static Run automatic(Run run, boolean otherApp, boolean hidden, boolean ownerStopped,
                         boolean ownerHasControl, boolean ownerUsedPhone, boolean inCall,
                         boolean locked, boolean anotherJobUsesPhone, boolean ownerStepInApp) {
        boolean wantsReturn = run != null && (run.surface == Surface.PANEL || otherApp);
        return wantsReturn && !hidden && !ownerStopped && !ownerHasControl && !ownerUsedPhone
                && !inCall && !locked && !anotherJobUsesPhone && !ownerStepInApp ? run : null;
    }

    /** A job moved to the user's real screen (or left an app there) must not be popped over that app. */
    static void movedToScreen(Run run) {
        if (run != null) run.hidden = true;
    }

    /** The surface a user send starts from. A panel send folds that panel; Home starts a chat screen job. */
    static Surface surface(boolean panelShowing, boolean chatViewing, boolean homeShowing) {
        if (panelShowing) return Surface.PANEL;
        return chatViewing || homeShowing ? Surface.APP : null;
    }

    private static final Pattern OPEN = Pattern.compile("(?iu)^(?:please\\s+)?(?:just\\s+|only\\s+)?"
            + "(open|launch|show me)\\s+(.+?)[.!]?$", Pattern.DOTALL);
    private static final Pattern MORE = Pattern.compile("(?iu)[,;?!\\n]|\\.\\s|\\b(?:and|then|after|before|so|while|to)\\b");
    private static final Pattern SCREEN = Pattern.compile("(?iu)\\b(?:app|page|site|screen|tab|link|cart|menu|settings)\\b|https?://");
    private static final Pattern ANSWER = Pattern.compile("(?iu)\\b(?:prices?|cost|options|results|details|how|whether)\\b");

    static boolean openOnly(String request) {
        java.util.regex.Matcher m = OPEN.matcher(request.trim());
        if (!m.matches() || MORE.matcher(m.group(2).replaceAll("https?://\\S+", "link")).find()) return false;
        return !"show me".equalsIgnoreCase(m.group(1))
                || SCREEN.matcher(m.group(2)).find() && !ANSWER.matcher(m.group(2)).find();
    }

    /** The destination and the phone facts that carry through a hand-off or a search's answer turn. */
    static final class Run {
        final String chat;
        final Surface surface;
        final boolean openOnly;
        volatile String appUsed, ownerStepApp;
        volatile boolean hidden;
        boolean ownerStopped;
        volatile long actionAt, ownerSwitch, takeovers;

        Run(String chat, Surface surface, String request, long now, long ownerSwitch, long takeovers) {
            this.chat = chat;
            this.surface = surface;
            this.openOnly = openOnly(request);
            this.actionAt = now;
            this.ownerSwitch = ownerSwitch;
            this.takeovers = takeovers;
        }
    }
}
