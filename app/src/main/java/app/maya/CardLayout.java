package app.maya;

import java.util.ArrayList;
import java.util.List;

/**
 * Fits a card's text and its choices into the room the panel has (see Bubble.buildPanel and
 * ChatActivity.renderApproval). The text always gets its full height first:
 * 1. If text plus single-column choices fit, show everything without scrolling.
 * 2. Else if pairing adjacent short choices two in a row makes everything fit, pair them.
 * 3. Else if full text plus at least the first two choices (and a "More below" sign) fit, scroll only the choices.
 * 4. Else let the whole card scroll as one (text first, choices and buttons under it) with a "More below" sign,
 *    so nobody reaches the buttons without passing the words.
 * Plain Java, so the rules are tested directly on the JVM.
 */
final class CardLayout {
    /** Inner text/answers take their full height when the whole card is the scroller (fits in a MeasureSpec). */
    static final int UNBOUNDED = 1_000_000;

    enum Mode {
        /** Full text and all single-column choices fit without scrolling. */
        FIT,
        /** Full text and all choices fit when adjacent short choices are placed two in a row. */
        PAIRED_FIT,
        /** Full text is visible; choices scroll with at least the first two visible and a "More below" sign. */
        SCROLL_OPTIONS,
        /** Text alone is too tall for fixed buttons/choices: whole card scrolls as one with a "More below" sign. */
        WHOLE_CARD
    }

    static final class Plan {
        final Mode mode;
        /** Cap for the inner text scroller (full text height, or UNBOUNDED when whole card scrolls). */
        final int textMax;
        /** Cap for the inner options scroller (0 when no choices, or UNBOUNDED when whole card scrolls). */
        final int optionsMax;
        /** True when adjacent short choices are placed two in a row. */
        final boolean paired;
        /** True when the whole card scrolls as a single scroller, text first and buttons under it. */
        final boolean wholeCardScrolls;
        /** True whenever content is cut below the visible area and a visible "More below" sign must show. */
        final boolean moreBelow;
        /** Option indices per row (length 1 for full-width, length 2 for two in a row). */
        final int[][] rows;

        Plan(Mode mode, int textMax, int optionsMax, boolean paired, boolean wholeCardScrolls,
             boolean moreBelow, int[][] rows) {
            this.mode = mode;
            this.textMax = textMax;
            this.optionsMax = optionsMax;
            this.paired = paired;
            this.wholeCardScrolls = wholeCardScrolls;
            this.moreBelow = moreBelow;
            this.rows = rows;
        }
    }

    private CardLayout() {
    }

    /**
     * Room the card may take so it and the whole message box sit above the navigation bar.
     * window is the chat column's height (or the screen); padding is the root's own padding (status and navigation
     * bars); taken is every visible sibling except the card and the shrinking message list; other is the card's
     * own margins.
     */
    static int cardRoom(int window, int padding, int taken, int other) {
        return Math.max(1, Math.max(0, window) - Math.max(0, padding) - Math.max(0, taken) - Math.max(0, other));
    }

    /**
     * When even the shortest text area cannot fit with the rest of the card, the whole card scrolls so every
     * button stays reachable and the message box stays whole.
     */
    static boolean wholeCardScrolls(int room, int shortest) {
        return Math.max(0, shortest) > Math.max(1, room);
    }

    /** A text area cut down to whole lines under its top padding (less than one line of room is left as it is). */
    static int wholeLines(int room, int top, int line) {
        return line > 0 && room - top >= line ? top + (room - top) / line * line : room;
    }

    /**
     * Packs adjacent short choices two in a row whenever both fit in half the available row width
     * (preserving order). Each row holds 1 or 2 option indices.
     */
    static int[][] pairRows(int[] optionWidths, int rowWidth, int gap) {
        int n = optionWidths == null ? 0 : optionWidths.length;
        if (n == 0) return new int[0][];
        int half = (Math.max(0, rowWidth) - Math.max(0, gap)) / 2;
        List<int[]> rows = new ArrayList<>();
        int i = 0;
        while (i < n) {
            if (i + 1 < n && half > 0
                    && Math.max(0, optionWidths[i]) <= half
                    && Math.max(0, optionWidths[i + 1]) <= half) {
                rows.add(new int[]{i, i + 1});
                i += 2;
            } else {
                rows.add(new int[]{i});
                i++;
            }
        }
        return rows.toArray(new int[0][]);
    }

    /** Height of each packed row: the taller of the row's choices. */
    static int[] rowHeights(int[][] rows, int[] optionHeights) {
        if (rows == null || rows.length == 0) return new int[0];
        int[] out = new int[rows.length];
        for (int r = 0; r < rows.length; r++) {
            int h = 0;
            for (int idx : rows[r]) {
                if (optionHeights != null && idx >= 0 && idx < optionHeights.length) {
                    h = Math.max(h, Math.max(0, optionHeights[idx]));
                }
            }
            out[r] = h;
        }
        return out;
    }

    /** Height required to keep at least the first two choices in view (or the only choice if there is one). */
    static int firstTwoHeight(int[][] rows, int[] rowHeights) {
        if (rows == null || rows.length == 0 || rowHeights == null || rowHeights.length == 0) return 0;
        if (rows[0].length >= 2 || rows.length == 1) return Math.max(0, rowHeights[0]);
        return Math.max(0, rowHeights[0]) + Math.max(0, rowHeights[1]);
    }

    /**
     * Plans the card layout for a room of {@code room} px and fixed chrome of {@code fixed} px (header, padding,
     * margins, countdown/heard row, and bottom buttons such as Skip/Type my own or Deny/Change/Approve).
     */
    static Plan plan(int room, int fixed, int textFull, int[] singleHeights,
                     int[] optionWidths, int rowWidth, int gap, int moreSignHeight) {
        int availRoom = Math.max(1, room);
        int chrome = Math.max(0, fixed);
        int text = Math.max(0, textFull);
        int sign = Math.max(0, moreSignHeight);
        int budget = availRoom - chrome;
        int n = singleHeights == null ? 0 : singleHeights.length;

        if (n == 0) {
            if (text <= budget) {
                return new Plan(Mode.FIT, text, 0, false, false, false, new int[0][]);
            }
            return new Plan(Mode.WHOLE_CARD, UNBOUNDED, 0, false, true, true, new int[0][]);
        }

        int singleTotal = sum(singleHeights);
        int[][] single = singleRows(n);
        if (text + singleTotal <= budget) {
            return new Plan(Mode.FIT, text, singleTotal, false, false, false, single);
        }

        int[][] pairedRows = optionWidths != null && optionWidths.length == n
                ? pairRows(optionWidths, rowWidth, gap) : single;
        boolean hasPair = pairedRows.length < n;
        int[] pairedHeights = hasPair ? rowHeights(pairedRows, singleHeights) : singleHeights;
        int pairedTotal = hasPair ? sum(pairedHeights) : singleTotal;
        if (hasPair && text + pairedTotal <= budget) {
            return new Plan(Mode.PAIRED_FIT, text, pairedTotal, true, false, false, pairedRows);
        }

        int[][] scrollRows = hasPair ? pairedRows : single;
        int[] scrollHeights = hasPair ? pairedHeights : singleHeights;
        int two = firstTwoHeight(scrollRows, scrollHeights);
        int optSpace = budget - text - sign;
        if (optSpace >= two && two > 0) {
            int optCap = Math.min(hasPair ? pairedTotal : singleTotal, optSpace);
            return new Plan(Mode.SCROLL_OPTIONS, text, optCap, hasPair, false, true, scrollRows);
        }

        return new Plan(Mode.WHOLE_CARD, UNBOUNDED, UNBOUNDED, hasPair, true, true, scrollRows);
    }

    /** The most heights the two scrolling areas may take, in pixels: {textMax, optionsMax}. */
    static int[] fit(int available, int textFull, int[] optionHeights) {
        int avail = Math.max(1, available);
        int text = Math.max(0, textFull);
        int n = optionHeights == null ? 0 : optionHeights.length;
        if (n == 0) return new int[]{Math.min(text, avail), 0};
        int optTotal = sum(optionHeights);
        if (text + optTotal <= avail) return new int[]{text, optTotal};
        int two = Math.max(0, optionHeights[0]) + (n > 1 ? Math.max(0, optionHeights[1]) : 0);
        // Text gets its full height first whenever at least the first two choices still fit beneath it.
        if (text + two <= avail) return new int[]{text, Math.min(optTotal, avail - text)};
        // Fallback when text alone is too tall to leave room for two choices (callers using plan()
        // switch to whole-card scrolling; fit() still keeps a valid non-overflowing split).
        int textMin = Math.min(text, Math.max(1, avail / 5));
        int optMin = Math.min(two, Math.max(0, avail - textMin));
        if (optMin == 0 && two > 0) optMin = Math.min(two, Math.max(0, avail / 2));
        int opt = Math.max(optMin, Math.min(optTotal, Math.max(optMin, avail - textMin)));
        int textRoom = Math.min(text, Math.max(1, avail - opt));
        if (textRoom < textMin && opt > optMin) {
            opt = Math.max(optMin, avail - textMin);
            textRoom = Math.min(text, Math.max(1, avail - opt));
        }
        return new int[]{textRoom, opt};
    }

    private static int sum(int[] xs) {
        int t = 0;
        for (int x : xs) t += Math.max(0, x);
        return t;
    }

    private static int[][] singleRows(int n) {
        int[][] out = new int[n][1];
        for (int i = 0; i < n; i++) out[i][0] = i;
        return out;
    }
}
