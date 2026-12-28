package app.maya;

/** How a tap on an element is made, once Maya knows what lies at its middle. Pure decisions; Tools looks and taps. */
final class TapPlan {
    enum Way {
        /** A finger on its middle. */ FINGER,
        /** Its own click action (or its button's): nothing lying over it can take that. */ CLICK,
        /** Scroll it away from what covers it, then look again. */ CLEAR,
        /** Not at all: say what covers it, or to try another route. */ REFUSE
    }

    /** What lies over an element's middle, in its own window. */
    enum Over {
        NOTHING,
        /** Something that takes no taps itself, as far as Maya can tell (a banner's blank part, a label). */ PLAIN,
        /** Another control. */ CONTROL,
        /** Another control of a web page, which doesn't say which of the two lies on top. */ MAYBE
    }

    private TapPlan() {
    }

    /**
     * over: what is at the point; click: the element or its button has a click action of its own; cleared: it was
     * scrolled away already; memory: what TapMemory says of this tap; finger: the last tap of it was with a finger.
     */
    static Way choose(Over over, boolean click, boolean cleared, TapMemory.Verdict memory, boolean finger) {
        if (memory == TapMemory.Verdict.REFUSE) return Way.REFUSE;
        if (memory == TapMemory.Verdict.OTHER_WAY) {
            if (finger && click) return Way.CLICK;
            if (!finger && (over == Over.NOTHING || over == Over.MAYBE)) return Way.FINGER; // (its own click did nothing: it may be on top)
            if (!finger) return Way.REFUSE; // its own click did nothing, and a finger would press something else
        }
        if (over == Over.NOTHING) return Way.FINGER;
        if (click) return Way.CLICK;
        if (over == Over.PLAIN) return Way.FINGER;
        return cleared ? Way.REFUSE : Way.CLEAR;
    }

    /** How far to scroll (finger from the middle of the screen, up is negative) to bring y clear of a bar at an edge. */
    static int clearBy(int y, int height) {
        int mid = height / 2, by = mid - y, least = height / 5, most = height * 35 / 100;
        if (Math.abs(by) < least) by = by < 0 ? -least : least;
        return Math.max(-most, Math.min(most, by));
    }

    /**
     * A page's round button or tick box and its own label lie over each other, and a click without a finger does nothing
     * there: a finger then, once it is out from under the page's bar. (Only these: at the top of a page, pulling it down
     * loads it again.)
     */
    static Way round(int y, int height, boolean cleared) {
        return !cleared && underBar(y, height, true) ? Way.CLEAR : Way.FINGER;
    }

    /**
     * Scrolling to it left it where a page's fixed bar can hide it: near the top after going down (the page's bar comes
     * under the browser's), near the bottom after going up.
     */
    static boolean underBar(int y, int height, boolean down) {
        return down ? y < height * 3 / 10 : y > height * 85 / 100;
    }

    /**
     * Is this still the same button, by its app and label? While nothing was approved its digits may move on ("Skip in
     * 5"); what the user or a reviewer was asked about (asked) has to read the same: "Pay 500" is not "Pay 5,000".
     */
    static boolean same(String was, String now, boolean asked) {
        if (asked || was == null || now == null) return java.util.Objects.equals(was, now);
        return was.replaceAll("\\p{Nd}+", "#").equals(now.replaceAll("\\p{Nd}+", "#"));
    }

    /** An element's place, read until two readings in a row agree. */
    static final class Steady {
        private int[] last;

        /** One reading (left, top, right, bottom): true when it is the same as the one before. */
        boolean same(int... place) {
            boolean s = java.util.Arrays.equals(last, place);
            last = place.clone();
            return s;
        }
    }

    /** find's pick of what to tap, by how many things say exactly the text and how many only have it in them. */
    static boolean sure(int exact, int containing) {
        return exact == 1 || exact == 0 && containing == 1;
    }
}
