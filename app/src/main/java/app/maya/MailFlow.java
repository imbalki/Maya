package app.maya;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The mail rules of the simple design (pure Java): mailto: parsing, a mail app's Send is the person's,
 * honest "sent" wording from a screen read, and a no in this run stops further mail Send cards until
 * the user writes something new in the chat.
 */
final class MailFlow {
    private MailFlow() {
    }

    static final String OPENING = "Opening a new mail";
    static final String COMPOSE_GONE = "The new mail is off the screen.";

    /** Is this address a mailto: link? */
    static boolean isMailto(String url) {
        return url != null && url.trim().toLowerCase(Locale.ROOT).startsWith("mailto:");
    }

    /** The step label for a mailto link: never the address, subject or body. Null for other links. */
    static String stepLabel(String url) {
        return isMailto(url) ? OPENING : null;
    }

    /** Address, subject and body of a mailto: link. */
    static final class Mailto {
        final String[] addresses;
        final String subject, body;

        Mailto(String[] addresses, String subject, String body) {
            this.addresses = addresses == null ? new String[0] : addresses;
            this.subject = subject == null ? "" : subject;
            this.body = body == null ? "" : body;
        }
    }

    /**
     * Parse mailto:address?subject=...&body=... (percent-encoded). A plus sign stays a plus sign.
     * Null when the link is not mailto:.
     */
    static Mailto parseMailto(String url) {
        if (!isMailto(url)) return null;
        String s = url.trim();
        String rest = s.substring(s.indexOf(':') + 1);
        int q = rest.indexOf('?');
        String addr = q >= 0 ? rest.substring(0, q) : rest;
        String query = q >= 0 ? rest.substring(q + 1) : "";
        List<String> addresses = new ArrayList<>();
        addAddresses(addresses, decode(addr));
        String subject = "", body = "";
        if (!query.isEmpty()) {
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                String key = decode(eq >= 0 ? pair.substring(0, eq) : pair).trim().toLowerCase(Locale.ROOT);
                String value = decode(eq >= 0 ? pair.substring(eq + 1) : "");
                if ("subject".equals(key)) subject = value;
                else if ("body".equals(key)) body = value;
                else if ("to".equals(key)) addAddresses(addresses, value);
            }
        }
        return new Mailto(addresses.toArray(new String[0]), subject, body);
    }

    private static void addAddresses(List<String> out, String value) {
        if (value == null) return;
        for (String a : value.split("[,;]")) {
            String t = a.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
    }

    private static String decode(String s) {
        if (s == null || s.isEmpty()) return "";
        try {
            // Android's Uri.decode keeps "+" as a plus; URLDecoder would turn it into a space.
            return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    // ------------------------------------------------------------------ Send in a mail app

    private static final Pattern SEND_ID = Pattern.compile(
            "(?i)(?:^|[_:/-])(?:send|send_button|sendbutton|btn_send|input_send|conversation_send|fab_send|"
                    + "ime_send|send_btn|action_send|send_mail|send_email)(?:$|[.:/-])");

    /** Is this native control a Send in a listed mail app? Label send-like, or its id, on target or hit. */
    static boolean mailSend(String pkg, List<String> labels, String viewId) {
        if (SendRules.channelOf(pkg) != SendRules.Channel.MAIL) return false;
        if (labels != null) {
            for (String l : labels) {
                if (l == null) continue;
                String s = l.trim();
                if (s.isEmpty()) continue;
                if (ScreenDecision.isSendLikeLabel(s) || Guard.sendsText(s)) return true;
            }
        }
        return viewId != null && SEND_ID.matcher(viewId).find();
    }

    // ------------------------------------------------------------------ after Done / the compose screen is gone

    private static final Pattern SENT_WORDS = Pattern.compile(
            "(?iu)(?:\\b(?:message|e-?mail|mail|draft)\\s+(?:was\\s+|has\\s+been\\s+|is\\s+)?sent\\b"
                    + "|\\bsent successfully\\b|\\bsending complete\\b|\\bsent!)");
    private static final Pattern SENT_TOAST = Pattern.compile(
            "(?iu)toast just showed:\\s*\"[^\"]*\\bsent\\b");

    /** True only when the app itself says the mail was sent (not just a "Sent" folder label). */
    static boolean saysSent(String screen) {
        return screen != null && (SENT_WORDS.matcher(screen).find() || SENT_TOAST.matcher(screen).find());
    }

    /** The agent's honest answer after the person's Done (or the compose screen went away). */
    static String afterDone(String screen) {
        if (saysSent(screen)) return "SENT: the mail app says the mail was sent. Call read_screen before going on.";
        return "Not confirmed: you pressed Send; the mail app does not show that the mail went out. Call read_screen before going on.";
    }

    static boolean isDoneAnswer(String answer, String done) {
        return done != null && done.equals(SendRules.picked(answer));
    }

    // ------------------------------------------------------------------ no in this run

    private static final int MAX = 64;
    private static final LinkedHashMap<String, String> STOPPED =
            new LinkedHashMap<String, String>(8, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> e) {
                    return size() > MAX;
                }
            };

    static synchronized void refuse(String task, String userRevision) {
        if (blank(task)) return;
        STOPPED.put(task, userRevision == null ? "" : userRevision);
    }

    /** True while the user said no in this run and has not written anything new in the chat. */
    static synchronized boolean refused(String task, String userRevision) {
        if (blank(task)) return false;
        String was = STOPPED.get(task);
        if (was == null) return false;
        String now = userRevision == null ? "" : userRevision;
        if (!Objects.equals(was, now)) {
            STOPPED.remove(task);
            return false;
        }
        return true;
    }

    static String refusedMessage() {
        return "BLOCKED by Maya: the user said no to sending this mail. Maya did not press Send. Stop; don't send "
                + "another mail in this run unless the user writes something new in this chat.";
    }

    static synchronized void clearForTests() {
        STOPPED.clear();
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }
}
