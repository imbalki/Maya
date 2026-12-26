package app.maya;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * UX-W1, UX-W3: Maya's plain words for what the agent does, made from a step's tool name, its line and its result,
 * without a model call. App names instead of package names (WhatsApp, not com.whatsapp), the site instead of a whole
 * link (apple.com), and one sentence a person reads under each step ("Tapped Send – nothing happened, trying another
 * way") instead of the agent's notes ("Tapped (66, 542). NOTHING CHANGED … read_screen").
 *
 * Pure (JVM-tested in PlainWordsTest): a sentence comes back as a {@link Say} and its argument; the screens put it
 * in words with the matching string (maya_say_*), so it can be translated.
 */
final class PlainWords {
    private PlainWords() {
    }

    // ------------------------------------------------------------------ app names

    /** Well-known apps whose package name says little (com.google.android.gm is Gmail). */
    private static final Map<String, String> APPS = new HashMap<>();

    static {
        String[][] a = {
                {"com.whatsapp", "WhatsApp"}, {"com.whatsapp.w4b", "WhatsApp Business"},
                {"com.google.android.gm", "Gmail"}, {"com.google.android.youtube", "YouTube"},
                {"com.google.android.apps.maps", "Maps"}, {"com.google.android.apps.photos", "Photos"},
                {"com.google.android.keep", "Keep"}, {"com.google.android.calendar", "Calendar"},
                {"com.google.android.apps.messaging", "Messages"}, {"com.google.android.dialer", "Phone"},
                {"com.google.android.contacts", "Contacts"}, {"com.android.contacts", "Contacts"},
                {"com.android.chrome", "Chrome"}, {"com.google.android.googlequicksearchbox", "Google"},
                {"com.android.vending", "Play Store"}, {"com.android.settings", "Settings"},
                {"com.google.android.apps.nbu.paisa.user", "Google Pay"}, {"net.one97.paytm", "Paytm"},
                {"com.phonepe.app", "PhonePe"}, {"in.amazon.mShop.android.shopping", "Amazon"},
                {"com.amazon.mShop.android.shopping", "Amazon"}, {"com.flipkart.android", "Flipkart"},
                {"com.instagram.android", "Instagram"}, {"com.facebook.katana", "Facebook"},
                {"com.facebook.orca", "Messenger"}, {"org.telegram.messenger", "Telegram"},
                {"com.twitter.android", "X"}, {"com.linkedin.android", "LinkedIn"},
                {"com.spotify.music", "Spotify"}, {"com.google.android.apps.docs", "Drive"},
                {"com.google.android.calculator", "Calculator"}, {"com.android.calculator2", "Calculator"},
                {"com.google.android.deskclock", "Clock"}, {"com.android.camera", "Camera"},
                {"com.google.android.GoogleCamera", "Camera"}, {"com.coloros.gallery3d", "Gallery"},
                {"com.android.mms", "Messages"}, {"com.samsung.android.messaging", "Messages"},
                {"com.android.dialer", "Phone"}, {"com.samsung.android.dialer", "Phone"},
                {"com.zomato", "Zomato"}, {"in.swiggy.android", "Swiggy"}, {"com.ubercab", "Uber"},
                {"com.olacabs.customer", "Ola"}, {"com.microsoft.teams", "Teams"},
                {"us.zoom.videomeetings", "Zoom"}, {"com.netflix.mediaclient", "Netflix"},
        };
        for (String[] p : a) APPS.put(p[0], p[1]);
    }

    /** Parts of a package name that never name the app. */
    private static final java.util.Set<String> GENERIC = new java.util.HashSet<>(java.util.Arrays.asList(
            "com", "org", "net", "in", "io", "app", "apps", "co", "me", "de", "android", "google", "mobile", "client",
            "main", "free", "user", "lite", "pro", "release", "prod"));

    /** A package name as an agent writes it: com.whatsapp, in.amazon.mShop.android.shopping. */
    private static final Pattern PACKAGE = Pattern.compile("^[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)+$");

    /** One inside a line ("Opening com.whatsapp"): it starts the way packages do, unlike a site (apple.com). */
    private static final Pattern PACKAGE_IN_TEXT = Pattern.compile(
            "(?<![\\w./@-])(?:com|org|net|in|io|app|co|me|de|android|us|ai|tv)\\.[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z0-9_]+)*(?![\\w/@-])");

    /** Looks up an installed app's own name (null: not known); set by the app, left null in tests. */
    static volatile java.util.function.Function<String, String> installed;

    static boolean isPackage(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (!PACKAGE.matcher(t).matches()) return false;
        String first = t.substring(0, t.indexOf('.')).toLowerCase(Locale.ROOT);
        // a site has its TLD last (apple.com); a package its own reversed domain first
        return GENERIC.contains(first) || first.equals("us") || first.equals("ai") || first.equals("tv") || APPS.containsKey(t);
    }

    /** The app's name for a package name; anything else (a name already) as it is. */
    static String appName(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (!isPackage(t)) return t;
        String known = APPS.get(t);
        if (known != null) return known;
        java.util.function.Function<String, String> f = installed;
        if (f != null) {
            try {
                String l = f.apply(t);
                if (l != null && !l.trim().isEmpty() && !l.equals(t)) return l.trim();
            } catch (RuntimeException ignored) { // (not installed, or the lookup failed: made from the name)
            }
        }
        String[] parts = t.split("\\.");
        for (int i = parts.length - 1; i >= 0; i--) {
            String p = parts[i];
            if (GENERIC.contains(p.toLowerCase(Locale.ROOT)) || p.length() < 2) continue;
            return Character.toUpperCase(p.charAt(0)) + p.substring(1);
        }
        return t;
    }

    /** A line with every package name in it as its app's name: "Opening com.whatsapp" → "Opening WhatsApp". */
    static String appNames(String text) {
        if (text == null || text.indexOf('.') < 0) return text == null ? "" : text;
        // "WhatsApp (com.whatsapp)": the name is there already
        String t = text.replaceAll("\\s*\\((?:com|org|net|in|io|app|co|me|de|android|us|ai|tv)\\.[\\w.]+\\)", "");
        Matcher m = PACKAGE_IN_TEXT.matcher(t);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(appName(m.group())));
        m.appendTail(b);
        return b.toString();
    }

    // ------------------------------------------------------------------ sites

    /** The site of a link, without https:// or www.: https://www.apple.com/in/iphone → apple.com. */
    static String site(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return u;
        if (!u.contains("://") && !u.matches("(?i)^[a-z0-9-]+(\\.[a-z0-9-]+)+(?:[:/?#].*)?$")) return u; // (not a link)
        try {
            String h = java.net.URI.create(u.contains("://") ? u.replace(" ", "%20") : "https://" + u.replace(" ", "%20")).getHost();
            if (h == null || h.isEmpty()) return u;
            h = h.toLowerCase(Locale.ROOT);
            for (String pre : new String[]{"www.", "m.", "mobile."}) if (h.startsWith(pre) && h.indexOf('.', pre.length()) > 0) h = h.substring(pre.length());
            return h;
        } catch (IllegalArgumentException e) {
            return u;
        }
    }

    /** A line with each link in it as its site: "Opening https://www.apple.com/in/" → "Opening apple.com". */
    static String sites(String text) {
        if (text == null) return "";
        Matcher m = Pattern.compile("https?://[^\\s\"”)]+").matcher(text);
        StringBuffer b = new StringBuffer();
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(site(m.group())));
        m.appendTail(b);
        return b.toString();
    }

    /** A step's line for the chat as people read it: app names and sites (Advanced off). */
    static String line(String s) {
        return appNames(sites(s));
    }

    // ------------------------------------------------------------------ one sentence a step

    /** What a sentence says; each has a string maya_say_<name, lower case> with %1$s for its argument. */
    enum Say {
        LOOKED, TAPPED, TAPPED_ON, TAPPED_NOTHING, TYPED, TYPED_NOTHING, SCROLLED, SWIPED, WENT_BACK, WENT_HOME, PRESSED,
        OPENED_APP, OPENED_SITE, APP_MISSING, SEVERAL_APPS, OWN_SCREEN, SCREEN_CHANGED, WAITED, LOOKED_FOR, ASKED_YOU,
        ASKED_OK, APPROVED, NO_QUESTION, DENIED, READ_PAGE, TAPPED_PAGE, WEB_SEARCH, RAN_COMMAND, WAITING_FOR_YOU, DIDNT_WORK,
        HAPPENED
    }

    /** A sentence: what it says and the one thing it names ("" for none). */
    static final class Sentence {
        final Say say;
        final String arg;

        Sentence(Say say, String arg) {
            this.say = say;
            this.arg = arg == null ? "" : arg;
        }

        /** English, as in strings_maya.xml (tests, and a fall back). */
        String english() {
            String a = arg;
            switch (say) {
                case LOOKED: return "Looked at the screen";
                case TAPPED: return "Tapped “" + a + "”";
                case TAPPED_ON: return "Tapped the screen";
                case TAPPED_NOTHING: return a.isEmpty() ? "Tapped – nothing happened, trying another way"
                        : "Tapped “" + a + "” – nothing happened, trying another way";
                case TYPED: return "Typed “" + a + "”";
                case TYPED_NOTHING: return "Typed – the text didn't appear, trying another way";
                case SCROLLED: return "Scrolled " + a;
                case SWIPED: return "Swiped across the screen";
                case WENT_BACK: return "Went back";
                case WENT_HOME: return "Went to the home screen";
                case PRESSED: return "Pressed " + a;
                case OPENED_APP: return "Opened " + a;
                case OPENED_SITE: return "Opened " + a;
                case APP_MISSING: return "Couldn't find that app on the phone";
                case SEVERAL_APPS: return "More than one app fits – checking which one";
                case OWN_SCREEN: return "Maya doesn't touch its own screens";
                case SCREEN_CHANGED: return "The screen changed – looking again";
                case WAITED: return "Waited for the screen";
                case LOOKED_FOR: return "Looked for “" + a + "”";
                case ASKED_YOU: return "Asked you a question";
                case ASKED_OK: return "Asked for your OK";
                case APPROVED: return "You said OK";
                case NO_QUESTION: return "No question needed";
                case DENIED: return "You said no";
                case READ_PAGE: return "Read the page";
                case TAPPED_PAGE: return "Tapped on the page";
                case WEB_SEARCH: return "Searched the web for “" + a + "”";
                case RAN_COMMAND: return "Worked in Maya's workspace";
                case WAITING_FOR_YOU: return "Waiting for your answer";
                case DIDNT_WORK: return a.isEmpty() ? "That didn't work – trying another way" : a + " – that didn't work, trying another way";
                default: return a;
            }
        }
    }

    private static final Pattern QUOTED = Pattern.compile("[“\"]([^”\"]{1,60})[”\"]");

    /**
     * One plain sentence for a step. tool: its name (with or without mcp__phone__); label: the line the chat showed for
     * it ("Tapping 66,542", "Typing “hi”"); result: the first line of what the tool answered the agent.
     */
    static Sentence step(String tool, String label, String result) {
        String t = tool == null ? "" : tool.replaceFirst("^mcp__\\w+?__", "");
        String l = label == null ? "" : label.trim();
        String r = result == null ? "" : result.trim();
        String up = r.toUpperCase(Locale.ROOT);
        // what went wrong first: the agent's notes say it in capitals
        if (up.startsWith("BLOCKED")) {
            if (r.contains("Maya") || r.contains("own screens")) return new Sentence(Say.OWN_SCREEN, "");
            if (r.contains("card is waiting")) return new Sentence(Say.WAITING_FOR_YOU, "");
            return new Sentence(Say.DIDNT_WORK, action(t, l));
        }
        if (r.startsWith("No installed app matches") || r.startsWith("No app")) return new Sentence(Say.APP_MISSING, "");
        if (r.startsWith("Several apps match")) return new Sentence(Say.SEVERAL_APPS, "");
        if (r.startsWith("Unknown element") || r.contains("no longer on screen") || r.contains("no longer on the screen"))
            return new Sentence(Say.SCREEN_CHANGED, "");
        if (up.contains("NOTHING CHANGED")) {
            if (t.equals("type_text")) return new Sentence(Say.TYPED_NOTHING, "");
            return new Sentence(Say.TAPPED_NOTHING, tapped(l, r));
        }
        if (up.startsWith("ERROR") || up.startsWith("FAILED") || r.startsWith("Couldn't") || r.startsWith("Could not"))
            return new Sentence(Say.DIDNT_WORK, action(t, l));
        switch (t) {
            case "read_screen":
            case "screenshot":
            case "collect":
                return new Sentence(Say.LOOKED, "");
            case "tap": {
                String what = tapped(l, r);
                return what.isEmpty() ? new Sentence(Say.TAPPED_ON, "") : new Sentence(Say.TAPPED, what);
            }
            case "long_press":
                return new Sentence(Say.TAPPED_ON, "");
            case "type_text": {
                Matcher m = QUOTED.matcher(l);
                return new Sentence(Say.TYPED, m.find() ? m.group(1) : "");
            }
            case "scroll":
                return new Sentence(Say.SCROLLED, l.toLowerCase(Locale.ROOT).contains("up") ? "up" : "down");
            case "swipe":
                return new Sentence(Say.SWIPED, "");
            case "press": {
                String lo = l.toLowerCase(Locale.ROOT);
                if (lo.contains("back")) return new Sentence(Say.WENT_BACK, "");
                if (lo.contains("home")) return new Sentence(Say.WENT_HOME, "");
                return new Sentence(Say.PRESSED, l.replaceFirst("(?i)^press(ing|ed)?\\s*", ""));
            }
            case "open_app": {
                Matcher m = Pattern.compile("^Opened (.+?)(?: \\([\\w.]+\\))?[.]?$").matcher(r);
                String app = m.find() ? m.group(1) : l.replaceFirst("(?i)^open(ing|ed)?\\s+", "");
                return new Sentence(Say.OPENED_APP, appName(app));
            }
            case "open_url":
            case "browser_open":
            case "WebFetch": {
                Matcher m = Pattern.compile("(https?://\\S+|[\\w-]+(?:\\.[\\w-]+)+\\S*)").matcher(l);
                return new Sentence(Say.OPENED_SITE, m.find() ? site(m.group(1)) : site(l));
            }
            case "browser_read":
            case "browser_screenshot":
                return new Sentence(Say.READ_PAGE, "");
            case "browser_click":
                return new Sentence(Say.TAPPED_PAGE, "");
            case "wait_for":
            case "wait":
                return new Sentence(Say.WAITED, "");
            case "find": {
                Matcher m = QUOTED.matcher(l);
                return m.find() ? new Sentence(Say.LOOKED_FOR, m.group(1)) : new Sentence(Say.LOOKED, "");
            }
            case "ask":
                return new Sentence(Say.ASKED_YOU, "");
            case "confirm":
                if (r.startsWith(ApprovalRules.CONFIRM_AUTO) || l.startsWith("No question needed"))
                    return new Sentence(Say.NO_QUESTION, "");
                if (l.startsWith("✓")) return new Sentence(Say.APPROVED, "");
                if (l.startsWith("✗")) return new Sentence(Say.DENIED, "");
                return new Sentence(Say.ASKED_OK, "");
            case "WebSearch": {
                Matcher m = Pattern.compile(":\\s*(.+)$").matcher(l);
                return new Sentence(Say.WEB_SEARCH, m.find() ? m.group(1).trim() : "");
            }
            case "Bash":
            case "phone_shell":
            case "run_on_computer":
                return new Sentence(Say.RAN_COMMAND, "");
            default:
                return new Sentence(Say.HAPPENED, line(l.isEmpty() ? t : l));
        }
    }

    /** What was tapped, by its words: from the result ("Tapped “Send”") or the line; "" for a bare point. */
    private static String tapped(String label, String result) {
        Matcher m = QUOTED.matcher(result);
        if (m.find()) return m.group(1);
        m = QUOTED.matcher(label);
        if (m.find()) return m.group(1);
        return "";
    }

    /** The step as a short action, for "… – that didn't work". */
    private static String action(String tool, String label) {
        switch (tool) {
            case "tap": return "Tapping";
            case "type_text": return "Typing";
            case "open_app": return "Opening the app";
            case "scroll":
            case "swipe": return "Scrolling";
            default: return line(label).replaceAll("\\s*\\d+\\s*,\\s*\\d+$", "");
        }
    }
}
