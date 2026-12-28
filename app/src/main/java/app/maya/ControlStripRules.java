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
}
