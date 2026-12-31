package app.maya;

import java.util.ArrayList;
import java.util.List;

/**
 * The rules of an approval or question card, for the floating chat (Bubble) and the full chat (ChatActivity) alike.
 * One card is one column in one scroller: label, the full text, then the choices and the buttons, in that order.
 * There are no modes: a card taller than its room scrolls, and a "More below" sign shows exactly while more can be
 * scrolled (see CardViews.Shell). So no button is reachable in a long card without scrolling past all the words, and
 * a short card shows everything at once.
 * The choices are packed into rows once, when the card is built, from the labels' widths and the card's width (two
 * short neighbours side by side, order kept); they are packed again, as a whole, only when that width or the font
 * changes, never while measuring.
 * Plain Java, so the rules are tested directly on the JVM.
 */
final class CardLayout {
    /** The least share of the panel the card keeps while the keyboard is open or in landscape: 40%. */
    static final int MIN_SHARE_PERCENT = 40;

    private CardLayout() {
    }

    /**
     * Room the card may take so it and the whole message box sit above the navigation bar.
     * window is the chat column's height (or the screen); padding is the root's own padding (status and navigation
     * bars); taken is every visible fixed sibling (header, message box); other is the card's own margins.
     */
    static int cardRoom(int window, int padding, int taken, int other) {
        return Math.max(1, Math.max(0, window) - Math.max(0, padding) - Math.max(0, taken) - Math.max(0, other));
    }

    /**
     * The most height the card may take. room is what is left once the fixed parts (header, message box) are in and
     * the chat list has given up all of its height; state is the height of the chat's state lines, which give up their
     * room next. The card keeps at least 40% of the panel (never more than room, so the message box stays whole).
     */
    static int cardCap(int room, int state, int panel) {
        int r = Math.max(1, room);
        int floor = Math.min(r, Math.max(1, Math.max(0, panel) * MIN_SHARE_PERCENT / 100));
        return Math.max(floor, r - Math.max(0, state));
    }

    /** The room the state lines keep under a card of natural height cardNatural capped at cap. */
    static int stateRoom(int room, int cardNatural, int cap) {
        return Math.max(0, Math.max(1, room) - Math.min(Math.max(0, cardNatural), Math.max(0, cap)));
    }

    /**
     * Minimum card height needed so a docked answer box and its Send button stay fully visible above the keyboard
     * (giving up state lines above the card first, never exceeding room).
     */
    static int dockedCardFloor(int room, int cardCap, int chrome, int dockedHeight) {
        int need = Math.min(Math.max(1, room), Math.max(0, chrome) + Math.max(0, dockedHeight));
        return Math.max(Math.max(1, cardCap), need);
    }

    /**
     * Room left for the card's question scroller when an answer/change box and Send button are docked below it
     * inside the same card: the box and Send button keep their full room and the question shrinks or collapses to 0.
     */
    static int questionCap(int cardCap, int chrome, int dockedHeight) {
        return Math.max(0, Math.max(0, cardCap) - Math.max(0, chrome) - Math.max(0, dockedHeight));
    }

    /**
     * Maximum pixel height for a multi-line docked answer EditText so that the box (scrolling internally around the
     * cursor line once full) and the Send button row below it both fit completely above the keyboard.
     */
    static int inputMaxHeight(int cardRoom, int chrome, int sendRowHeight, int inputChrome, int minInputHeight) {
        int avail = Math.max(0, cardRoom) - Math.max(0, chrome) - Math.max(0, sendRowHeight) - Math.max(0, inputChrome);
        if (avail <= 0) return Math.max(1, minInputHeight);
        return Math.max(Math.min(Math.max(1, minInputHeight), avail), avail);
    }

    /** True when the fixed siblings (header + composer) alone overflow availH (e.g. landscape with keyboard open). */
    static boolean shouldCollapseHeader(int availH, int fixedHeight) {
        return availH > 0 && fixedHeight > availH;
    }

    /** True when a docked card answer box and its Send row do not fit in room without collapsing the header first. */
    static boolean shouldCollapseHeaderForDockedInput(int room, int cardChrome, int minInputH, int rowH, int inputChrome) {
        return Math.max(0, cardChrome) + Math.max(0, minInputH) + Math.max(0, rowH) + Math.max(0, inputChrome)
                > Math.max(0, room);
    }

    /** True when a waiting question card's minimum height (label + shrunk question + first answer row + sign) overflows room. */
    static boolean shouldCollapseHeaderForCard(int room, int cardChrome, int minCardContentH) {
        return minCardContentH > 0 && Math.max(0, cardChrome) + minCardContentH > Math.max(0, room);
    }

    /**
     * True when a focused chat composer (e.g. Bubble's own-answer typing above a landscape keyboard) leaves too
     * little room for even one readable line of the card above it, so the card folds cleanly while typing instead of
     * drawing an empty border strip that clips the Send button.
     */
    static boolean shouldCollapseCardForComposer(int room, int cardChrome, int minCardLine) {
        return Math.max(0, room) < Math.max(0, cardChrome) + Math.max(1, minCardLine);
    }

    /** Maximum pixel height for a chat composer's EditText so typed text and Send stay visible above a landscape keyboard. */
    static int composerInputMaxHeight(int availH, int composerChrome, int minInputH) {
        int floor = Math.max(1, minInputH);
        int avail = Math.max(0, availH) - Math.max(0, composerChrome);
        return Math.max(floor, avail);
    }

    /** Strip height reserved below the card scroller for "More below" while scrolling, so it never covers buttons. */
    static int moreBelowHeight(boolean willScroll, int moreH, int window) {
        return willScroll && moreH > 0 && window > moreH * 2 ? moreH : 0;
    }

    /** Unobstructed scroller height inside a card window of height window (reserving moreH below only while scrolling). */
    static int scrollWindow(int window, int content, int moreH) {
        int w = Math.max(0, window);
        if (w <= 0 || content <= w) return w;
        return Math.max(1, w - moreBelowHeight(true, moreH, w));
    }

    /**
     * Height cap for a question card's question block so at least the first row of answers fits in visibleWindow
     * without scrolling (never shrinking below minQuestionH).
     */
    static int questionMaxHeight(int visibleWindow, int aboveQuestionH, int firstRowH, int minQuestionH) {
        int w = Math.max(0, visibleWindow);
        int avail = w - Math.max(0, aboveQuestionH) - Math.max(0, firstRowH);
        int floor = Math.min(w, Math.max(1, minQuestionH));
        return Math.max(floor, avail);
    }

    /** Whole lines that fit inside questionCap after subtracting the question box's own padding and margins (at least 1). */
    static int questionMaxLines(int questionCap, int questionChrome, int lineHeight) {
        int lh = Math.max(1, lineHeight);
        return Math.max(1, (Math.max(0, questionCap) - Math.max(0, questionChrome)) / lh);
    }

    /**
     * How much height each state line keeps within stateBudget, given in give-up order (index 0 gives up its room
     * first; the last index is kept longest). A shrinkable state box (e.g. a state scroller) takes partial remaining
     * room; a fixed state bar folds cleanly to 0 when its full height and margins do not fit.
     */
    static int[] stateCaps(int[] heights, int[] margins, int stateBudget, boolean[] canShrink) {
        int n = heights == null ? 0 : heights.length;
        int[] out = new int[n];
        int left = Math.max(0, stateBudget);
        for (int i = n - 1; i >= 0; i--) {
            int h = Math.max(0, heights[i]);
            if (h == 0) continue;
            int m = margins != null && i < margins.length ? Math.max(0, margins[i]) : 0;
            if (h + m <= left) {
                out[i] = h;
                left -= h + m;
            } else if (canShrink != null && i < canShrink.length && canShrink[i] && left > m) {
                out[i] = left - m;
                left = 0;
            }
        }
        return out;
    }

    /**
     * What Back does in the expanded bubble when a card's "Type my own answer" / "Change" mode may be active.
     */
    enum BackAction { HIDE_KEYBOARD_AND_END_CHANGE, HIDE_KEYBOARD, CLOSE_MENU, END_CHANGE, COLLAPSE }

    /**
     * Decides what Back does in the expanded bubble:
     * - When keyboard is up and the user is in a question card's "Type my own answer" (choices hidden), Back closes
     *   the keyboard and brings the choices back at once (keeping any typed words, never closing the bubble).
     * - When keyboard is up on an approval card's Change with nothing typed, Back closes the keyboard and exits Change;
     *   with words typed on an approval card, Back closes the keyboard first so Send still sends the Change.
     * - When keyboard is already closed and Change / own-answer is still active, one Back brings the choices back
     *   (keeping any typed words) without closing the bubble.
     */
    static BackAction backAction(boolean keyboardVisible, boolean menuOpen,
                                 boolean changing, boolean asking, boolean hasTypedText) {
        if (keyboardVisible) {
            if (changing && (asking || !hasTypedText)) return BackAction.HIDE_KEYBOARD_AND_END_CHANGE;
            return BackAction.HIDE_KEYBOARD;
        }
        if (menuOpen) return BackAction.CLOSE_MENU;
        if (changing) return BackAction.END_CHANGE;
        return BackAction.COLLAPSE;
    }

    /**
     * When the keyboard transitions from visible to hidden (IME Back, keyboard hide button, or tapping outside),
     * restore hidden choices at once whenever nothing is typed. With words typed, the words stay and one Back brings
     * the choices back without closing the bubble.
     */
    static boolean restoreChoicesOnKeyboardClose(boolean wasKeyboardVisible, boolean nowKeyboardVisible,
                                                 boolean changing, boolean asking, boolean hasTypedText) {
        return wasKeyboardVisible && !nowKeyboardVisible && changing && asking && !hasTypedText;
    }

    /**
     * Whether a waiting card is shown in the floating panel right now: only when a card waits, no picker/chats list
     * is open, and the panel is showing the chat the card belongs to (or the card comes from outside Maya's chats).
     */
    static boolean cardVisibleInPanel(boolean hasPendingCard, String cardChatId,
                                      String currentChatId, boolean showingList) {
        if (!hasPendingCard || showingList) return false;
        return cardChatId == null || cardChatId.equals(currentChatId);
    }

    /**
     * The "More below" sign shows exactly while more can be scrolled: the content (whole card column) is taller than
     * the scroller's window and the window is not at its end yet.
     */
    static boolean moreBelow(int content, int window, int scrollY) {
        return window > 0 && Math.max(0, scrollY) < scrollRange(content, window);
    }

    /** How far the card's scroller can move: 0 when everything is visible at once. */
    static int scrollRange(int content, int window) {
        return Math.max(0, Math.max(0, content) - Math.max(0, window));
    }

    /**
     * Packs adjacent short choices two in a row whenever both fit in half the row's width (order kept). Each row holds
     * 1 or 2 option indices.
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

    /** Compact key of a row grouping, so the rows are rebuilt only when the grouping itself changes. */
    static String rowsKey(int[][] rows) {
        if (rows == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows.length; r++) {
            if (r > 0) sb.append('|');
            for (int c = 0; c < rows[r].length; c++) {
                if (c > 0) sb.append(',');
                sb.append(rows[r][c]);
            }
        }
        return sb.toString();
    }

    /**
     * Whether the rows packed for (width, font) must be packed again for (newWidth, newFont): only when the width or
     * the font changed. A new card, a keyboard or a changed room never repacks.
     */
    static boolean repack(int width, float font, int newWidth, float newFont) {
        return newWidth > 0 && (newWidth != width || Float.compare(font, newFont) != 0);
    }

    /**
     * Where each block of a card's single column sits (top, bottom), stacked top to bottom with gap pixels between
     * them: the label, the text, each choice row and the button row, in the order given. Used to reason about the
     * card as laid out by the views: nothing overlaps and the order is kept.
     */
    static int[][] stack(int[] heights, int gap) {
        int n = heights == null ? 0 : heights.length;
        int[][] out = new int[n][2];
        int y = 0;
        for (int i = 0; i < n; i++) {
            if (i > 0) y += Math.max(0, gap);
            out[i][0] = y;
            y += Math.max(0, heights[i]);
            out[i][1] = y;
        }
        return out;
    }

    /**
     * Bounding boxes {left, top, right, bottom} of each choice button as built by CardViews.Choices for packed rows
     * starting at topY inside a container of width rowWidth. Single-choice rows span the full width; paired rows split
     * width evenly with hGap between left and right buttons, and vGap separates rows.
     */
    static int[][] choiceBoxes(int[][] rows, int optionCount, int topY, int rowWidth,
                               int rowHeight, int hGap, int vGap, boolean marginOnBottom) {
        int n = Math.max(0, optionCount);
        int[][] boxes = new int[n][4];
        if (rows == null || n == 0) return boxes;
        int w = Math.max(1, rowWidth);
        int h = Math.max(1, rowHeight);
        int gx = Math.max(0, hGap);
        int gy = Math.max(0, vGap);
        int y = topY;
        for (int[] row : rows) {
            if (row == null || row.length == 0) continue;
            if (!marginOnBottom) y += gy;
            if (row.length == 1) {
                int idx = row[0];
                if (idx >= 0 && idx < n) boxes[idx] = new int[]{0, y, w, y + h};
            } else {
                int leftW = Math.max(1, (w - gx) / 2);
                int rightX = leftW + gx;
                if (row[0] >= 0 && row[0] < n) boxes[row[0]] = new int[]{0, y, leftW, y + h};
                if (row[1] >= 0 && row[1] < n) boxes[row[1]] = new int[]{rightX, y, w, y + h};
            }
            y += h;
            if (marginOnBottom) y += gy;
        }
        return boxes;
    }
}
