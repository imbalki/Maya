package app.maya;

/**
 * Fits a card's question text and its answer buttons into the room the panel has (see Bubble.buildPanel and
 * ChatActivity.renderApproval). A long question scrolls in its own area and never pushes the answers out of sight;
 * many or long answers scroll in theirs, with the first two always in view when the room allows it. Plain Java, so
 * the rule is tested on the JVM.
 */
final class CardLayout {
    private CardLayout() {
    }

    /**
     * Room the card may take so it and the whole message box sit above the navigation bar.
     * window is the chat column's height (or the screen); nav is the navigation bar if that window still includes it;
     * composer is the message box and anything under the card; other is the card's own margins.
     */
    static int cardRoom(int window, int nav, int composer, int other) {
        return Math.max(1, Math.max(0, window) - Math.max(0, nav) - Math.max(0, composer) - Math.max(0, other));
    }

    /** The most heights the two scrolling areas may take, in pixels: {textMax, optionsMax}. */
    static int[] fit(int available, int textFull, int[] optionHeights) {
        int avail = Math.max(1, available);
        int text = Math.max(0, textFull);
        int n = optionHeights == null ? 0 : optionHeights.length;
        if (n == 0) return new int[]{Math.min(text, avail), 0};
        int optTotal = 0;
        for (int h : optionHeights) optTotal += Math.max(0, h);
        if (text + optTotal <= avail) return new int[]{text, optTotal};
        int two = Math.max(0, optionHeights[0]) + (n > 1 ? Math.max(0, optionHeights[1]) : 0);
        // Give the question a share for its lines, and the answers at least their first two whenever that fits.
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
}
