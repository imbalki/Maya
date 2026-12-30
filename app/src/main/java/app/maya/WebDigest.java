package app.maya;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ordinary chat and bubble wording for web checks: plain counts, never a red technical error. Consecutive web checks
 * (opening, fetching or searching pages), with any thoughts or Maya note lines between them, show as one line, with
 * the individual steps and thoughts behind a tap. Pure Java.
 */
final class WebDigest {
    private static final Pattern HOST = Pattern.compile(
            "(?i)(?:https?://)?(?:www\\.|m\\.)?([a-z0-9][a-z0-9.-]*\\.[a-z]{2,})(?![a-z0-9-])");

    private WebDigest() {
    }

    /** One web check as the grouped line needs it, without Android objects. */
    static final class Step {
        final String tool, url, now, past;
        final boolean failed, running;

        Step(String tool, String url, String now, String past, boolean failed, boolean running) {
            this.tool = tool == null ? "" : tool;
            this.url = url == null ? "" : url;
            this.now = now == null ? "" : now;
            this.past = past == null ? "" : past;
            this.failed = failed;
            this.running = running;
        }
    }

    /** What a run of web checks comes to: unique opened sites, failed sites, searches, and what runs now. */
    static final class Tally {
        int pages, failed, searches;
        String running = "";
    }

    /** A web step that checks a page or a search (not tapping, typing, scrolling or going back inside one). */
    static boolean check(Work w) {
        if (w == null) return false;
        if (check(w.kind, w.tool)) return true;
        // an agent's own fetch tool under another name, or a failed fetch whose error names an HTTP status
        String lower = w.tool == null ? "" : w.tool.trim().toLowerCase(Locale.ROOT);
        if (lower.contains("fetch") || lower.contains("websearch") || lower.contains("web_search") || lower.contains("web-search"))
            return true;
        return w.failed && !lower.equals("bash") && !lower.equals("edit") && !lower.equals("write")
                && errorIsWeb(w.sub);
    }

    /** A failed web fetch's error ("StatusCode: non 2xx status code (404 ...)"), never shown as a red row. */
    static boolean errorIsWeb(String text) {
        if (text == null) return false;
        String low = text.toLowerCase(Locale.ROOT);
        return low.contains("statuscode:") || low.contains("non 2xx status code");
    }

    /** The same rule from a step's kind and tool name, without Android objects (pure, for tests). */
    static boolean check(int kind, String tool) {
        String t = tool == null ? "" : tool.trim();
        if (t.isEmpty()) return false;
        String lower = t.toLowerCase(Locale.ROOT);
        // Old OpenCode chats saved these before Work knew their names: they were kind OTHER with a past line.
        if ("websearch".equals(lower) || "web_search".equals(lower)
                || "webfetch".equals(lower) || "web_fetch".equals(lower)
                || ShopPage.TOOL.equals(lower)) return true;
        if (kind != Work.WEB) return false;
        return !("browser_click".equals(lower) || "browser_type".equals(lower) || "browser_scroll".equals(lower)
                || "browser_back".equals(lower) || "browser_tabs".equals(lower) || "browser_screenshot".equals(lower)
                || "browser_read".equals(lower));
    }

    static Step step(Work w, boolean failed) {
        return new Step(w.tool, w.detail("url"), w.now, w.past, failed, w.running);
    }

    /** True for a web search tool, in any case. */
    static boolean search(String tool) {
        String t = tool == null ? "" : tool.trim().toLowerCase(Locale.ROOT);
        return "websearch".equals(t) || "web_search".equals(t);
    }

    /**
     * Counts a run: only opened pages count as pages or shops (a web search is not a shop, and the same site twice is
     * one shop), failed counts sites whose every try failed, and running is the plain words of the last web step
     * while it still runs.
     */
    static Tally tally(List<Step> steps) {
        Tally t = new Tally();
        Map<String, Boolean> opened = new LinkedHashMap<>();
        int unknown = 0;
        Step last = null;
        for (Step s : steps) {
            if (s == null) continue;
            if (search(s.tool)) {
                t.searches++;
                last = s;
                continue;
            }
            String key = siteKey(s);
            if (key.isEmpty()) key = "\u0000" + (unknown++);
            boolean ok = !s.failed;
            Boolean was = opened.get(key);
            opened.put(key, was == null ? ok : (was || ok));
            last = s;
        }
        t.pages = opened.size();
        for (Boolean ok : opened.values()) if (!ok) t.failed++;
        if (last != null && last.running) t.running = runningLabel(last);
        return t;
    }

    /** One plain grouped line: checks count, searches only, or the current step while it runs; "" when none. */
    static String line(Tally t, boolean shopping) {
        if (t == null) return "";
        if (t.running != null && !t.running.isEmpty()) return t.running;
        if (t.pages > 0) return line(t.pages, t.failed, shopping);
        if (t.searches > 0) return "Searched the web";
        return "";
    }

    /** One plain grouped line for checked pages (or shops for a shopping/look-up request); "" when none. */
    static String line(int checked, int failed, boolean shopping) {
        if (checked <= 0) return "";
        String noun = shopping ? (checked == 1 ? " shop" : " shops") : (checked == 1 ? " page" : " pages");
        String head = "Checked " + checked + noun;
        if (failed <= 0) return head;
        return head + ", " + failed + (failed == 1 ? " did not open" : " did not open");
    }

    private static String siteKey(Step s) {
        String h = SearchWatch.site(s.url);
        if (!h.isEmpty()) return h;
        h = hostIn(s.url);
        if (!h.isEmpty()) return h;
        h = hostIn(s.now);
        if (!h.isEmpty()) return h;
        return hostIn(s.past);
    }

    private static String hostIn(String raw) {
        if (raw == null) return "";
        Matcher m = HOST.matcher(raw);
        if (!m.find()) return "";
        String h = m.group(1).toLowerCase(Locale.ROOT);
        if (h.startsWith("www.")) h = h.substring(4);
        else if (h.startsWith("m.")) h = h.substring(2);
        return h;
    }

    private static String runningLabel(Step s) {
        if (search(s.tool)) return "Searching the web";
        String site = LiveProgress.siteName(s.url);
        if (site.isEmpty()) site = LiveProgress.siteName(s.now);
        if (site.isEmpty()) site = LiveProgress.siteName(s.past);
        if (site.isEmpty()) {
            String key = siteKey(s);
            if (!key.isEmpty()) site = LiveProgress.siteName("https://" + key);
        }
        return site.isEmpty() ? "Looking at the page" : "Looking at " + site;
    }
}
