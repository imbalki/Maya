package app.maya;

/** Plain-Java rules for the in-control strip (C7): its words, and when its border animates. */
final class ControlStripRules {
    private ControlStripRules() {
    }

    /** The strip's one line: "Maya is using your phone · step" (the step left out when there is none). */
    static String text(String title, String step) {
        String t = title == null ? "" : title;
        if (step == null || step.trim().isEmpty()) return t;
        return t.isEmpty() ? step.trim() : t + " \u00b7 " + step.trim();
    }

    /**
     * The slow border glow runs only while the strip shows, the screen is on, animations are enabled and battery
     * saver is off. Otherwise the plain green border is shown.
     */
    static boolean animates(boolean showing, boolean screenOn, boolean animatorsEnabled, boolean powerSave) {
        return showing && screenOn && animatorsEnabled && !powerSave;
    }

    /** Where the strip puts its words and Stop, and whether a middle hole calls for the short title. */
    static final class Place {
        final int safeLeft, safeRight, stopX, labelLeft, labelRight;
        final boolean shortTitle;

        Place(int safeLeft, int safeRight, int stopX, int labelLeft, int labelRight, boolean shortTitle) {
            this.safeLeft = safeLeft;
            this.safeRight = safeRight;
            this.stopX = stopX;
            this.labelLeft = labelLeft;
            this.labelRight = labelRight;
            this.shortTitle = shortTitle;
        }
    }

    /**
     * Treats a cutout as an edge cutout only when it is near that edge (within 15% of the width). A middle hole
     * (a camera in the top middle) does not move Stop; it shortens the label's end so the words stay clear of the
     * hole and fit whole.
     */
    static Place place(int width, int height, int[][] cutouts, int safeInsetLeft, int safeInsetRight,
                       int stopWidth, int sidePad) {
        int left = Math.max(0, safeInsetLeft), right = Math.max(0, safeInsetRight);
        boolean middle = false;
        int holeLeft = -1;
        int edge = Math.max(1, Math.round(width * 0.15f));
        if (cutouts != null) {
            for (int[] r : cutouts) {
                if (r == null || r.length < 4 || r[2] <= r[0] || r[3] <= r[1]) continue;
                if (r[1] > height) continue; // not in the status bar's band
                if (r[2] <= edge) {
                    left = Math.max(left, r[2]);
                } else if (r[0] >= width - edge) {
                    right = Math.max(right, width - r[0]);
                } else {
                    middle = true;
                    if (holeLeft < 0 || r[0] < holeLeft) holeLeft = r[0];
                }
            }
        }
        int stopX = Math.max(0, width - stopWidth - right);
        int labelLeft = Math.min(Math.max(0, width - 1), sidePad + left);
        int labelRight;
        if (middle && holeLeft > labelLeft) labelRight = holeLeft - sidePad;
        else labelRight = stopX - sidePad;
        if (labelRight <= labelLeft) labelRight = Math.min(width, labelLeft + 1);
        return new Place(left, right, stopX, labelLeft, Math.min(width, labelRight), middle);
    }
}
