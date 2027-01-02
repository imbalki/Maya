package app.maya;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.BufferedReader;
import java.io.Writer;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Calls only when the user asked for one (CS-1), and the user's saved Always and Never answers for texts and calls to a
 * contact ({@link Store}). Pure Java (no Android), so the JVM tests cover it.
 */
final class SendRules {
    private SendRules() {
    }

    /** What Maya sends or places itself (see DirectPhone). */
    enum Channel { CALL, SMS }

    /** A saved answer for one contact and one channel. */
    enum Choice { ALWAYS, NEVER }

    // ------------------------------------------------------------------ apps

    private static final java.util.List<String> MAIL_APPS = java.util.Collections.unmodifiableList(java.util.Arrays.asList(
            "com.google.android.gm", "com.microsoft.office.outlook", "com.samsung.android.email.provider",
            "com.yahoo.mobile.client.android.mail", "ch.protonmail.android", "me.proton.android.mail",
            "com.android.email", "com.google.android.gm.lite", "com.fsck.k9", "com.zoho.mail"));

    /** Installed mail apps in the order Maya prefers to open a new mail. */
    static java.util.List<String> mailApps() {
        return MAIL_APPS;
    }

    /** A mail app: Maya presses Send only after a Send card at the press (no Always). */
    static boolean mailApp(String pkg) {
        return pkg != null && MAIL_APPS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ the task's words

    private static final Pattern QUOTED = Pattern.compile("(\"[^\"]*\"|\u201c[^\u201d]*\u201d|\u2018[^\u2019]*\u2019|\u00ab[^\u00bb]*\u00bb)");
    private static final Pattern BODY = Pattern.compile(
            "(?iu)(?::|\\s(?:saying|that says|which says|with the (?:text|message|words|note)|text:|message:|"
                    + "the message|telling (?:him|her|them)|to say|and say)\\s).*$");
    private static final Pattern CALL_ASK = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:call|calls|calling|dial|dialing|dialling|redial|ring|ring up|video ?call|voice ?call|audio ?call|"
                    + "phone call|make a call|place a call|कॉल|फोन करो|फ़ोन करो|அழை|கால்)(?![\\p{L}])");
    private static final Pattern PHONE_VERB = Pattern.compile("(?iu)(?:^|(?:\\band|\\bthen|,|\\.)\\s+)phone\\s+(?!app\\b|number\\b|settings\\b)\\S");

    /** The task without the message's own words (quoted text, what follows "saying" or a colon). */
    static String instruction(String task) {
        if (task == null) return "";
        String t = QUOTED.matcher(task.trim()).replaceAll(" ");
        return BODY.matcher(t).replaceAll(" ").trim();
    }

    /** "Don't call him", "without calling", "call mat karo"; not "don't forget to call" or "why don't you call". */
    private static final Pattern NO_CALL = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:(?:do|does|did|ca|could|should|would|wo|must|need)n['\u2019]?t|do not|not|cannot|never|no|without|instead of|rather than|avoid|stop)\\s+"
                    + "(?:(?!(?:forget|hesitate|fail|cancel|leave|skip|drop|just|only|but|and|then|you)\\b)[\\p{L}]+\\s+){0,3}?"
                    + "(?:(?:video|voice|audio|phone)\\s+)?(?:call|calls|calling|dial|dialing|dialling|redial|ring|phone)"
                    + "(?:\\s+(?:or|nor)\\s+(?:call|dial|ring|phone))*"
                    + "|(?<!n['\u2019]t\\s)(?<!\\bnot\\s)(?<!\\bdont\\s)(?<!\\bnever\\s)(?:leave|cancel|forget(?: about)?|skip|drop)\\s+(?:the|that|this)\\s+(?:phone\\s+)?call"
                    + "|call\\s+(?:mat|na|nahi)|(?:कॉल|फोन|फ़ोन)\\s+(?:मत|न|ना|नहीं))(?![\\p{L}\\p{M}])");

    /** Between the user's messages in the task's words (see ChatHub.userWords). */
    static final String NEXT_MESSAGE = "\n\u001e";

    /** Does the task ask for a call (not just mention one inside the message's words)? */
    static boolean asksCall(String task) {
        String[] messages = task == null ? new String[0] : task.split(NEXT_MESSAGE);
        for (int k = messages.length - 1; k >= 0; k--) { // the newest that speaks about calling decides
            String said = instruction(messages[k]), i = NO_CALL.matcher(said).replaceAll(" ; ");
            if (CALL_ASK.matcher(i).find() || PHONE_VERB.matcher(i).find()) return true;
            if (!i.equals(said)) return false;
        }
        return false;
    }

    /** What the model is told when a call is refused in a task that doesn't ask for one (nothing was called). */
    static final String NOT_A_CALL = "BLOCKED by Maya: this task doesn't ask for a call, so Maya places no call "
            + "(nothing was called). Never tap Call, a contact's tile, a favourite or a recent call in the Phone app. "
            + "To send a message, use the Send button. If the task is missing a detail (who it goes to, an address, a "
            + "number), use ask to ask the user.";

    /**
     * How a call goes in a task. task: the user's words for this run, or null when Maya can't read them: that is no
     * request in a chat of Maya's (inChat), while for a session outside Maya the card asks. Returns NOT_A_CALL's line
     * when refused, or null when the call may go to the card.
     */
    static String callRefusal(String task, boolean inChat) {
        if (task == null || task.trim().isEmpty()) return inChat ? NOT_A_CALL : null;
        return asksCall(task) ? null : NOT_A_CALL;
    }

    // ------------------------------------------------------------------ names and numbers

    /** A name shortened with "…" or "...". */
    static boolean cutShort(String contact) {
        if (contact == null) return false;
        String c = contact.trim();
        return c.endsWith("...") || c.endsWith("\u2026");
    }

    /** The visible part of a cut name, without the trailing ellipsis. */
    static String visiblePrefix(String contact) {
        if (contact == null) return "";
        String c = contact.trim();
        if (c.endsWith("...")) c = c.substring(0, c.length() - 3);
        else if (c.endsWith("\u2026")) c = c.substring(0, c.length() - 1);
        return c.trim();
    }

    /** A name as compared: case, width, spacing, emoji and a trailing count ("Asha (2)") don't matter. */
    static String normName(String s) {
        if (s == null) return "";
        String base = Normalizer.normalize(s, Normalizer.Form.NFKC).replaceAll("\\s*\\(\\d+[^)]*\\)\\s*$", "")
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        String words = base.replaceAll("[^\\p{L}\\p{N}\\p{M}@. ]", " ").trim().replaceAll("\\s+", " ");
        return words.isEmpty() ? base : words;
    }

    /** The digits of a phone number (7 to 15 of them), else null. */
    static String digits(String s) {
        if (s == null) return null;
        String t = s.trim();
        if (t.isEmpty() || !t.matches("[0-9+\\-() .\u00a0]+")) return null;
        String d = t.replaceAll("[^0-9]", "");
        return d.length() >= 7 && d.length() <= 15 ? d : null;
    }

    /** The key a rule is kept under: the number's last 10 digits, else the compared name. */
    static String key(String contact) {
        String d = digits(contact);
        if (d != null) return "#" + (d.length() > 10 ? d.substring(d.length() - 10) : d);
        return normName(contact);
    }

    // ------------------------------------------------------------------ the saved answers

    /**
     * The user's Always and Never answers, one small text file in Maya's own storage: one rule a line,
     * "v1 TAB channel TAB choice TAB key TAB name [TAB app]", fields URL-encoded. An Always is one
     * exact name, one exact number (key "=" and the whole international number) and one channel or
     * app; it works only for those three. A fifth-field Always from before has no app: it is kept
     * and shown, and the next card asks again until a tap writes the app. (Older kinds of Always
     * whose key is not "=" are not read.)
     */
    static final class Store {
        private final File file;

        Store(File file) {
            this.file = file;
        }

        static final class Rule {
            final Channel channel;
            final Choice choice;
            final String key, name, app;

            Rule(Channel channel, Choice choice, String key, String name) {
                this(channel, choice, key, name, null);
            }

            Rule(Channel channel, Choice choice, String key, String name, String app) {
                this.channel = channel;
                this.choice = choice;
                this.key = key;
                this.name = name;
                this.app = app == null || app.isEmpty() ? null : app;
            }
        }

        synchronized List<Rule> all() {
            List<Rule> out = new ArrayList<>();
            if (!file.exists()) return out;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split("\t", -1);
                    if (!"v1".equals(f[0]) || (f.length != 5 && f.length != 6)) continue;
                    try {
                        Rule rule = new Rule(Channel.valueOf(f[1]), Choice.valueOf(f[2]), dec(f[3]), dec(f[4]),
                                f.length == 6 ? dec(f[5]) : null);
                        if (rule.choice == Choice.NEVER || rule.key.startsWith("=")) out.add(rule);
                    } catch (Exception ignored) { // a broken line is dropped, not guessed
                    }
                }
            } catch (Exception ignored) {
            }
            return out;
        }

        /** Did the user say Always for this exact name, number and channel or app? */
        synchronized boolean always(Channel ch, String name, String number) {
            if (ch == null || name == null || number == null) return false;
            String app = ch.name();
            for (Rule r : all()) {
                if (r.choice == Choice.ALWAYS && r.key.equals("=" + number) && r.name.equals(name)
                        && app.equals(r.app)) return true;
            }
            return false;
        }

        synchronized void putAlways(Channel ch, String name, String number) {
            if (ch == null || name == null || number == null) return;
            put(new Rule(ch, Choice.ALWAYS, "=" + number, name, ch.name()));
        }

        /** Never this contact (a name or a number) on this channel? */
        synchronized boolean never(Channel ch, String contact) {
            String k = key(contact);
            for (Rule r : all()) if (r.channel == ch && r.choice == Choice.NEVER && r.key.equals(k)) return true;
            return false;
        }

        synchronized void putNever(Channel ch, String contact) {
            put(new Rule(ch, Choice.NEVER, key(contact), contact.trim()));
        }

        private void put(Rule rule) {
            List<Rule> keep = new ArrayList<>();
            keep.add(rule);
            for (Rule r : all()) if (!(r.channel == rule.channel && r.key.equals(rule.key))) keep.add(r);
            save(keep);
        }

        synchronized void remove(Channel ch, String key) {
            List<Rule> keep = new ArrayList<>();
            for (Rule r : all()) if (!(r.channel == ch && r.key.equals(key))) keep.add(r);
            save(keep);
        }

        private void save(List<Rule> rules) {
            File dir = file.getParentFile();
            if (dir != null) dir.mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
                for (Rule r : rules) {
                    w.write("v1\t" + r.channel.name() + "\t" + r.choice.name() + "\t" + enc(r.key) + "\t" + enc(r.name)
                            + (r.app != null ? "\t" + enc(r.app) : "") + "\n");
                }
            } catch (Exception e) {
                return;
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                tmp.renameTo(file);
            }
        }

        private static String enc(String s) {
            try {
                return URLEncoder.encode(s, "UTF-8");
            } catch (Exception e) {
                return "";
            }
        }

        private static String dec(String s) {
            try {
                return URLDecoder.decode(s, "UTF-8");
            } catch (Exception e) {
                return "";
            }
        }
    }
}
