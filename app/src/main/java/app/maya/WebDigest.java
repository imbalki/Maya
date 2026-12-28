package app.maya;

/**
 * Ordinary chat and bubble wording for web checks: plain counts, never a red technical error. Consecutive web checks
 * (opening, fetching or searching pages) show as one line, with the individual steps behind a tap. Pure Java.
 */
final class WebDigest {
    private WebDigest() {
    }

    /** A web step that checks a page or a search (not tapping, typing, scrolling or going back inside one). */
    static boolean check(Work w) {
        return w != null && check(w.kind, w.tool);
    }

    /** The same rule from a step's kind and tool name, without Android objects (pure, for tests). */
    static boolean check(int kind, String tool) {
        if (kind != Work.WEB) return false;
        String t = tool == null ? "" : tool;
        if (t.isEmpty()) return false;
        return !("browser_click".equals(t) || "browser_type".equals(t) || "browser_scroll".equals(t)
                || "browser_back".equals(t) || "browser_tabs".equals(t) || "browser_screenshot".equals(t)
                || "browser_read".equals(t));
    }

    /** One plain grouped line for checked pages (or shops for a shopping/look-up request); "" when none. */
    static String line(int checked, int failed, boolean shopping) {
        if (checked <= 0) return "";
        String noun = shopping ? (checked == 1 ? " shop" : " shops") : (checked == 1 ? " page" : " pages");
        String head = "Checked " + checked + noun;
        if (failed <= 0) return head;
        return head + ", " + failed + (failed == 1 ? " did not open" : " did not open");
    }
}
