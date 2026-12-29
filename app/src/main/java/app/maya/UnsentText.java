package app.maya;

/**
 * What stands in a box a microphone writes into, and what was typed there and not sent. Speaking never joins typed
 * text: it is set aside (shown as "Unsent: ..." with Continue and Clear). Plain Java.
 */
final class UnsentText {
    /** Who wrote what is in the box. SAMPLE: a suggestion tapped and not changed. */
    enum Kind { TYPED, SPOKEN, SAMPLE }

    Kind kind = Kind.TYPED;
    String unsent = "";
    /** The unsent words were spoken (they failed to send): newer spoken ones may take their place, typed ones not. */
    boolean unsentSpoken;
    /** Spoken words still unsent when the next try began: back in the box if it hears nothing. */
    private String earlier = "";

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    /** A spoken try begins on this box; the box is then empty. */
    void speaking(String box) {
        earlier = "";
        if (!blank(box)) {
            if (kind == Kind.TYPED) {
                unsent = box;
                unsentSpoken = false;
            } else if (kind == Kind.SPOKEN) earlier = box;
        }
        kind = Kind.SPOKEN;
    }

    /** The try is over and nothing was sent by itself: what the box shows now. */
    String spoken(String heard) {
        kind = Kind.SPOKEN;
        return blank(heard) ? earlier : heard;
    }

    /**
     * Whether a stopped screen means the person left. Not when it is only being made again (turned, dark mode) or the
     * screen went off; the keyboard, a permission box and the notification panel never stop it.
     */
    static boolean leaves(boolean madeAgain, boolean screenOn) {
        return !madeAgain && screenOn;
    }

    private boolean typedKept() {
        return !blank(unsent) && !unsentSpoken;
    }

    /**
     * The person left (another app, another screen, closed): the box empties. Spoken words never take the place of
     * typed ones kept as unsent: the typed stay, the spoken go.
     */
    String left(String box) {
        if (!keep(box).isEmpty()) {
            unsent = box;
            unsentSpoken = kind == Kind.SPOKEN;
        }
        kind = Kind.TYPED;
        return "";
    }

    /** Continue: the unsent text back into the box; newer text standing there takes its place as unsent. */
    String resume(String box) {
        if (blank(unsent)) return box;
        String back = unsent;
        boolean backSpoken = unsentSpoken;
        boolean swap = !blank(box) && kind != Kind.SAMPLE;
        unsent = swap ? box : "";
        unsentSpoken = swap && kind == Kind.SPOKEN;
        kind = backSpoken ? Kind.SPOKEN : Kind.TYPED;
        return back;
    }

    void clear() {
        unsent = "";
        unsentSpoken = false;
    }

    /** A suggestion was put after what the box had. */
    void suggested(String had) {
        kind = blank(had) || kind == Kind.SAMPLE ? Kind.SAMPLE : Kind.TYPED;
    }

    /** What is worth keeping on disk if Maya is closed now. */
    String keep(String box) {
        return blank(box) || kind == Kind.SAMPLE || (kind == Kind.SPOKEN && typedKept()) ? "" : box;
    }

    /** The first words, for the line. */
    static String firstWords(String text) {
        String s = text == null ? "" : text.trim().replaceAll("\\s+", " ");
        if (s.length() <= 32) return s;
        int cut = s.lastIndexOf(' ', 32);
        return s.substring(0, cut > 12 ? cut : 32) + "\u2026";
    }
}
