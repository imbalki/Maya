package app.maya;

/**
 * The ending of a quiet scheduled check: plain rules, no Android. The agent puts one short line saying what it found
 * before [QUIET]; that line is shown (or "Nothing new yet." when it left none). A repeating quiet check stays without a
 * notification; a one-time check notifies with the line and offers "Shall I check again?". Nothing schedules another.
 */
final class QuietCheck {
    static final String FALLBACK = "Nothing new yet.";
    static final String AGAIN = "Shall I check again?";

    private QuietCheck() {
    }

    /** The one short line before [QUIET], or the fallback when the reply has none. */
    static String line(String reply) {
        if (reply == null) return FALLBACK;
        int i = reply.indexOf(ChatHub.QUIET);
        String before = i >= 0 ? reply.substring(0, i) : reply;
        for (String raw : before.split("\\r?\\n")) {
            String s = raw.trim();
            if (!s.isEmpty()) return s;
        }
        return FALLBACK;
    }

    /** What the chat shows: the line, and for a one-time check the offer to check again. */
    static String shown(String reply, boolean oneTime) {
        String l = line(reply);
        return oneTime ? l + "\n" + AGAIN : l;
    }

    /** Whether this quiet run stays without a notification: only a repeating quiet check with nothing to report. */
    static boolean staysQuiet(boolean quietRun, boolean quietSaid, boolean ok, boolean oneTime) {
        return quietRun && quietSaid && ok && !oneTime;
    }
}
