package app.maya;

/**
 * Was a request spoken? Every Maya microphone notes the words it put together; a message sent with exactly those words
 * was spoken. Typed, or dictated words changed with the keyboard, are not the same words. Any thread.
 */
final class SpokenAsk {
    private static String words = "";

    private SpokenAsk() {
    }

    /** What the microphone's words make the message now ("" when the person changed them by hand). */
    static synchronized void heard(String box) {
        words = box == null ? "" : box.trim();
    }

    /** This message is what was heard (a quote may stand above it). */
    static synchronized boolean matches(String sent) {
        if (words.isEmpty() || sent == null) return false;
        String s = sent.trim();
        return s.equals(words) || s.endsWith("\n" + words);
    }

    /** It was sent: the same words typed later are typed. */
    static synchronized void used() {
        words = "";
    }

    /** Whether Maya reads this chat's reply, cards and hand-back question aloud (live voice is apart). */
    static boolean aloud(android.content.Context c, Sessions.Session s) {
        return Prefs.speakReplies(c) || s != null && s.spokenAsk;
    }
}
