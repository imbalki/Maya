package app.maya;

/** Small, Android-free decisions for the first-run guide. */
final class MayaFirstRunLogic {
    static final int HELLO = 0, BRAIN = 1, DOWNLOAD = 2, ACCESS = 3,
            KEEP = 4, STYLE = 5, FIRST = 6;

    private MayaFirstRunLogic() { }

    static int clamp(int step) {
        return Math.max(HELLO, Math.min(FIRST, step));
    }

    /** Old Buddy steps included agent and safety choices; resume at the nearest useful new step. */
    static int migrate(int oldStep) {
        if (oldStep <= 0) return HELLO;
        if (oldStep == 1) return BRAIN;
        if (oldStep == 2) return ACCESS;
        if (oldStep <= 4) return KEEP;
        if (oldStep == 5) return STYLE;
        return FIRST;
    }

    /** Background downloads are allowed on Wi-Fi or Ethernet, or after an explicit mobile-data choice. */
    static boolean mayDownload(boolean wifiOrEthernet, boolean mobileDataAllowed) {
        return wifiOrEthernet || mobileDataAllowed;
    }

    /**
     * The background install starts only after the person tapped Start free, and only while opencode is
     * missing and not busy or already failed. It does not depend on whether onboarding has finished.
     */
    static boolean mayAutoInstall(boolean startedFree, boolean installed, boolean busy, boolean error,
                                  boolean wifiOrEthernet, boolean mobileDataAllowed) {
        return startedFree && !installed && !busy && !error
                && mayDownload(wifiOrEthernet, mobileDataAllowed);
    }

    /** Keep the words the person typed in the first-task box, even an empty box; only a fresh box gets the suggestion. */
    static String firstTaskText(String saved, String suggestion) {
        return saved == null ? suggestion : saved;
    }

    enum FirstTaskAction { IGNORE, WAIT, OPEN }

    /** First task: ignore an empty box, open only when the brain is ready, else keep the person here. */
    static FirstTaskAction firstTaskAction(boolean blank, boolean chatReady) {
        if (blank) return FirstTaskAction.IGNORE;
        return chatReady ? FirstTaskAction.OPEN : FirstTaskAction.WAIT;
    }

    enum FirstRunGate { SKIP, MARK_ONBOARDED, OPEN }

    /**
     * Home's first-run gate: an onboarded install skips the guide; an older install that already
     * finished three or more setup steps is marked onboarded and also skips it; a new install opens it.
     */
    static FirstRunGate firstRunGate(boolean onboarded, int setupStepsDone) {
        if (onboarded) return FirstRunGate.SKIP;
        return setupStepsDone >= 3 ? FirstRunGate.MARK_ONBOARDED : FirstRunGate.OPEN;
    }

    /**
     * First-run defaults stay OpenCode on free models with no key unless the person already signed in,
     * already has a default model, or chose another agent earlier.
     */
    static boolean useOpencodeDefaults(boolean signedIn, boolean hasDefaultModel,
                                       String agents, String backend) {
        if (signedIn || hasDefaultModel) return false;
        return opencodeOrDefault(agents) && opencodeOrDefault(backend);
    }

    private static boolean opencodeOrDefault(String value) {
        return value == null || value.isEmpty() || "opencode".equals(value);
    }

    static int progress(int step) {
        return step <= BRAIN ? step + 1 : step;
    }

    static String languages(boolean english, boolean hindi, boolean tamil) {
        StringBuilder result = new StringBuilder();
        if (english) result.append("en-IN");
        if (hindi) append(result, "hi-IN");
        if (tamil) append(result, "ta-IN");
        return result.length() == 0 ? "en-IN" : result.toString();
    }

    private static void append(StringBuilder b, String value) {
        if (b.length() > 0) b.append(',');
        b.append(value);
    }

    static String homeStyle(String value) {
        return "chat".equals(value) || "cards".equals(value) ? value : "talk";
    }
}
