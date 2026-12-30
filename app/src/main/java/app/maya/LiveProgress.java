package app.maya;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Live voice's short progress lines while an agent works on a long job: plain Java rules, no Android. A line comes
 * only from the chat's own steps, in everyday words: never a web address, query, error text or personal detail, and
 * never the same line twice running. Nothing is spoken while paused, a card waits, the speaker is off or someone is
 * speaking.
 */
final class LiveProgress {
    /** Short jobs under 15 s stay quiet before the answer; after the first line, wait at least 30 s. */
    static final long FIRST_MS = 15_000;
    static final long GAP_MS = 30_000;

    /** One chat step reduced to safe words: its key, canonical stage, and past/now phrases. */
    static final class Step {
        final String key, past, now, stage;
        final boolean running;

        Step(String key, String past, String now, boolean running) {
            this(key, past, now, running, "");
        }

        Step(String key, String past, String now, boolean running, String stage) {
            this.key = key == null ? "" : key;
            this.past = clean(past);
            this.now = clean(now);
            this.running = running;
            this.stage = stage == null || stage.isEmpty() ? inferStage(this.past, this.now) : stage;
        }
    }

    private long lastAt;
    private long lastDue;
    private boolean said;
    private String lastLine = "";
    private String lastStep = "";
    private String lastStage = "";
    private boolean started;

    void start(long now) {
        started = true;
        lastAt = now;
        lastDue = now;
        said = false;
        lastLine = "";
        lastStep = "";
        lastStage = "";
    }

    /** Between jobs: the next job starts with a fresh 15 s quiet window and empty stage history. */
    void idle(long now) {
        if (!started) return;
        lastAt = now;
        lastDue = now;
        said = false;
        lastLine = "";
        lastStep = "";
        lastStage = "";
    }

    /** Something was said or the person just spoke: the quiet spell starts again. */
    void active(long now) {
        if (started) lastAt = now;
    }

    /** Live voice just spoke a line: the quiet spell starts again. */
    void spoke(long now) {
        active(now);
    }

    /**
     * A progress line is due only after 15 s for the first line and 30 s between later lines,
     * and only when the stage really changed while working and quiet.
     */
    boolean due(long now, boolean working, boolean paused, boolean cardWaiting, boolean personSpeaking,
                boolean soundOn, String stageOrKey) {
        if (!started || !working || paused || cardWaiting || personSpeaking || !soundOn) return false;
        if (stageOrKey == null || stageOrKey.isEmpty()) return false;
        if (stageOrKey.equals(lastStep) || stageOrKey.equals(lastStage)) return false;
        long wait = said ? GAP_MS : FIRST_MS;
        if (now - lastAt < wait) return false;
        lastDue = now;
        return true;
    }

    static String latestKey(List<Step> steps) {
        if (steps == null) return "";
        for (int i = steps.size() - 1; i >= 0; i--) {
            Step s = steps.get(i);
            if (s != null && s.key != null && !s.key.isEmpty()) return s.key;
        }
        return "";
    }

    static String latestStage(List<Step> steps) {
        if (steps == null) return "";
        for (int i = steps.size() - 1; i >= 0; i--) {
            Step s = steps.get(i);
            if (s != null && s.stage != null && !s.stage.isEmpty()) return s.stage;
        }
        return "";
    }

    /** The next line for these steps (oldest first). Empty when the stage has not changed for the owner. */
    String next(List<Step> steps) {
        return next(steps, lastDue > lastAt ? lastDue : lastAt);
    }

    String next(List<Step> steps, long now) {
        Step latest = null, previous = null;
        if (steps != null) {
            for (int i = steps.size() - 1; i >= 0; i--) {
                Step s = steps.get(i);
                if (s == null || s.stage.isEmpty()) continue;
                if (latest == null) latest = s;
                else if (!s.stage.equals(latest.stage)) {
                    previous = s;
                    break;
                }
            }
        }
        String line = "";
        if (latest != null && !latest.key.isEmpty()
                && !latest.key.equals(lastStep) && !latest.stage.equals(lastStage)) {
            if (latest.running && !latest.now.isEmpty()) {
                line = previous != null && !previous.past.isEmpty() && !previous.stage.equals(lastStage)
                        ? sentence(previous.past + ", now " + lower(latest.now))
                        : sentence(cap(latest.now));
            } else if (!latest.past.isEmpty()) {
                line = sentence(latest.past);
            }
            lastStep = latest.key;
            if (!line.isEmpty() && !line.equals(lastLine)) {
                lastStage = latest.stage;
                lastLine = line;
                said = true;
                if (now > lastAt) lastAt = now;
                return line;
            }
        }
        return "";
    }

    /**
     * A step's safe phrases from its own fields. Failed steps and generic phone/screen steps return null
     * (never "Checked on the phone", "Checked the screen", error text, queries, typed words, page text or paths);
     * a site becomes its everyday name without dots or links.
     */
    static Step describe(String key, int kind, String tool, String past, String now, String sub,
                         String url, String out, boolean running, boolean failed) {
        if (failed) return null;
        String t = tool == null ? "" : tool;
        String low = t.toLowerCase(Locale.ROOT);
        if ("websearch".equals(low) || "web_search".equals(low)) {
            return new Step(key, "Checked search results", "searching the web", running, "search");
        }
        if (kind == Work.WEB || isWebTool(low)) {
            String site = siteName(!empty(url) ? url : past);
            if (low.startsWith("browser_") && site.isEmpty()) {
                return new Step(key, "Checked the page", "reading the page", running, "web");
            }
            if (site.isEmpty()) {
                return new Step(key, "Checked a web page", "looking at a web page", running, "web");
            }
            return new Step(key, "Checked " + site, "looking at " + site, running, "web:" + site.toLowerCase(Locale.ROOT));
        }
        if (kind == Work.PHONE || isPhoneTool(t)) {
            if ("open_app".equals(t)) {
                String app = appName(past, sub, out);
                if (app.isEmpty()) return null;
                return new Step(key, "Checked " + app, "looking at " + app, running, "app:" + app.toLowerCase(Locale.ROOT));
            }
            if ("install_apk".equals(t) || "wait_for_install".equals(t)) {
                return new Step(key, "Checked the install", "installing the app", running, "install");
            }
            if ("open_url".equals(t)) {
                String site = siteName(!empty(url) ? url : past);
                if (site.isEmpty()) return new Step(key, "Checked a web page", "looking at a web page", running, "web");
                return new Step(key, "Checked " + site, "looking at " + site, running, "web:" + site.toLowerCase(Locale.ROOT));
            }
            return null;
        }
        if (kind == Work.EDIT) return new Step(key, "Changed a file", "changing a file", running, "edit");
        if (kind == Work.READ) return new Step(key, "Read a file", "reading a file", running, "read");
        if (kind == Work.RUN) return new Step(key, "Ran a command", "running a command", running, "run");
        if (kind == Work.SEARCH) return new Step(key, "Checked search results", "searching", running, "search");
        return null;
    }

    private static String inferStage(String past, String now) {
        String base = !past.isEmpty() ? past : now;
        if (base.isEmpty()) return "";
        String low = base.toLowerCase(Locale.ROOT);
        if (low.startsWith("checked ")) return "target:" + low.substring(8).trim();
        if (low.startsWith("looking at ")) return "target:" + low.substring(11).trim();
        if (low.startsWith("using ")) return "target:" + low.substring(6).trim();
        return low;
    }

    private static boolean isWebTool(String low) {
        return "webfetch".equals(low) || "web_fetch".equals(low) || ShopPage.TOOL.equals(low)
                || "open_url".equals(low) || "browser_open".equals(low) || low.startsWith("browser_");
    }

    private static boolean isPhoneTool(String t) {
        return "open_app".equals(t) || "read_screen".equals(t) || "screenshot".equals(t)
                || "install_apk".equals(t) || "wait_for_install".equals(t) || "find".equals(t)
                || "tap".equals(t) || "long_press".equals(t) || "type_text".equals(t) || "scroll".equals(t)
                || "swipe".equals(t) || "press".equals(t);
    }

    /** A safe everyday site name: "https://www.example.org/a?q=x" -> "Example"; never an address or query. */
    static String siteName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        Matcher m = Pattern.compile("(?i)(?:https?://)?(?:www\\.)?([a-z0-9][a-z0-9.-]*\\.[a-z]{2,})").matcher(s);
        String host = m.find() ? m.group(1) : "";
        if (host.isEmpty()) {
            String h = s.replaceFirst("(?i)^[a-z]+://", "").split("[/?#]", 2)[0];
            int at = h.indexOf('@');
            if (at >= 0) h = h.substring(at + 1);
            int colon = h.indexOf(':');
            if (colon >= 0) h = h.substring(0, colon);
            if (h.contains(".") && h.matches("[A-Za-z0-9.-]+")) host = h;
        }
        if (host.isEmpty()) return "";
        host = host.toLowerCase(Locale.ROOT);
        if (host.startsWith("www.")) host = host.substring(4);
        String[] parts = host.split("\\.");
        if (parts.length < 2) return "";
        int idx = parts.length - 2;
        if (parts.length >= 3) {
            String second = parts[parts.length - 2];
            if (second.equals("co") || second.equals("com") || second.equals("org") || second.equals("net")
                    || second.equals("gov") || second.equals("ac") || second.equals("edu")) {
                idx = parts.length - 3;
            }
        }
        String brand = parts[Math.max(0, idx)];
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < brand.length(); i++) {
            char ch = brand.charAt(i);
            if (Character.isDigit(ch)) return "";
            if (Character.isLetter(ch)) out.append(out.length() == 0 ? Character.toUpperCase(ch) : ch);
            if (out.length() >= 20) break;
        }
        return out.toString().trim();
    }

    /** An app name from a phone step, kept short and safe; empty when it looks like an address, query or error. */
    static String appName(String past, String sub, String out) {
        String fromOut = "";
        if (out != null && !out.trim().isEmpty()) {
            Matcher m = Pattern.compile("^Opened (.+?) \\([\\w.]+\\)").matcher(out.trim());
            if (m.find()) fromOut = m.group(1);
        }
        String fromPast = "";
        if (past != null) {
            String p = past.trim();
            int sp = p.indexOf(' ');
            if (sp > 0 && sp < p.length() - 1) fromPast = p.substring(sp + 1);
        }
        for (String raw : new String[]{fromOut, sub == null ? "" : sub, fromPast}) {
            String safe = safeName(raw);
            if (!safe.isEmpty()) return safe;
        }
        return "";
    }

    private static String safeName(String raw) {
        String safe = clean(raw);
        if (safe.isEmpty() || safe.length() > 32) return "";
        String lower = safe.toLowerCase(Locale.ROOT);
        if (lower.contains("http") || lower.contains("www") || lower.contains("://") || lower.contains("/")
                || lower.contains("@") || lower.contains("?") || lower.contains("=") || lower.contains(".")
                || lower.contains(":") || lower.contains("error") || lower.contains("failed")
                || lower.contains("denied") || lower.contains("status")) return "";
        for (int i = 0; i < safe.length(); i++) {
            char ch = safe.charAt(i);
            if (Character.isDigit(ch)) return "";
            if (!Character.isLetter(ch) && ch != ' ' && ch != '-' && ch != '\'') return "";
        }
        return safe;
    }

    private static boolean empty(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String clean(String s) {
        if (s == null) return "";
        String t = s.replaceAll("\\s+", " ").trim();
        return t.length() > 120 ? t.substring(0, 119) + "\u2026" : t;
    }

    private static String lower(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toLowerCase(s.charAt(0)) + s.substring(1);
    }

    private static String cap(String s) {
        if (s == null || s.isEmpty()) return "";
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String sentence(String s) {
        String t = clean(s);
        if (t.isEmpty()) return "";
        return t.endsWith(".") || t.endsWith("!") || t.endsWith("?") ? t : t + ".";
    }
}
