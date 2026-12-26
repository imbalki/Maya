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
