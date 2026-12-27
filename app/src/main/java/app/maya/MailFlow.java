package app.maya;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Pure mail helpers: mailto: reading, its step label, and the exact Send test in a listed mail app. */
final class MailFlow {
    private MailFlow() {
    }

    static final String OPENING = "Opening a new mail";

    /** Is this address a mailto: link? */
    static boolean isMailto(String url) {
        return url != null && url.trim().toLowerCase(Locale.ROOT).startsWith("mailto:");
    }

    /** The step label for a mailto link: never the address, subject or body. Null for other links. */
    static String stepLabel(String url) {
        return isMailto(url) ? OPENING : null;
    }

    /** Address, cc, bcc, subject and body of a mailto: link. */
    static final class Mailto {
        final String[] addresses, cc, bcc;
        final String subject, body;

        Mailto(String[] addresses, String[] cc, String[] bcc, String subject, String body) {
            this.addresses = addresses == null ? new String[0] : addresses;
            this.cc = cc == null ? new String[0] : cc;
            this.bcc = bcc == null ? new String[0] : bcc;
            this.subject = subject == null ? "" : subject;
            this.body = body == null ? "" : body;
        }
    }

    /**
     * Parse mailto:address?subject=...&body=...&cc=...&bcc=... (percent-encoded). A plus sign stays a plus
     * sign. Null when the link is not mailto:.
     */
    static Mailto parseMailto(String url) {
        if (!isMailto(url)) return null;
        String s = url.trim();
        String rest = s.substring(s.indexOf(':') + 1);
        int q = rest.indexOf('?');
        String addr = q >= 0 ? rest.substring(0, q) : rest;
        String query = q >= 0 ? rest.substring(q + 1) : "";
        List<String> addresses = new ArrayList<>(), cc = new ArrayList<>(), bcc = new ArrayList<>();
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
                else if ("cc".equals(key)) addAddresses(cc, value);
                else if ("bcc".equals(key)) addAddresses(bcc, value);
            }
        }
        return new Mailto(addresses.toArray(new String[0]), cc.toArray(new String[0]),
                bcc.toArray(new String[0]), subject, body);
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

    // ------------------------------------------------------------------ the quick way to a new mail

    static final String HINT = "To write a new email, open a mailto: link with open_url instead; it fills everything in.";

    private static final Pattern COMPOSE_LABEL = Pattern.compile("(?iu)^[^\\p{L}]*(?:compose|(?:compose\\s+|write\\s+)?(?:an?\\s+)?"
            + "new\\s+(?:e-?mail|mail|message))(?:\\s+button)?[^\\p{L}]*$");
    private static final Pattern COMPOSE_ID = Pattern.compile("(?i)(?:^|/)(?:compose|fab_compose|compose_(?:button|fab|btn))$");

    /** What follows open_app's answer (a line of its own), for a listed mail app; "" for others. */
    static String openedHint(String pkg) {
        return SendRules.channelOf(pkg) == SendRules.Channel.MAIL ? "\n" + HINT : "";
    }

    /** What follows a tap's answer when it pressed Compose in a listed mail app; "" else. */
    static String composeHint(String pkg, String label, String viewId) {
        boolean compose = label != null && COMPOSE_LABEL.matcher(label).matches()
                || viewId != null && COMPOSE_ID.matcher(viewId).find();
        return compose ? openedHint(pkg) : "";
    }

    // ------------------------------------------------------------------ Send in a mail app

    /** Whole labels that send a mail, with or without "button". Not prefixes, Reply, Reply all, Forward or Sent. */
    private static final Pattern SEND_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:send(?:\\s+(?:mail|email|message|now))?|schedule\\s+send)(?:\\s+button)?[^\\p{L}]*$");

    private static final Set<String> SEND_IDS = new HashSet<>(Arrays.asList(
            "send", "send_button", "sendbutton", "btn_send", "input_send", "conversation_send", "fab_send",
            "ime_send", "send_btn", "action_send", "compose_send_btn", "send_mail", "send_email", "send_message",
            "schedule_send"));

    /** A native control in a listed mail app whose whole label or exact id name is a Send. */
    static boolean mailSend(String pkg, List<String> labels, String viewId) {
        if (SendRules.channelOf(pkg) != SendRules.Channel.MAIL) return false;
        if (labels != null) {
            for (String l : labels) {
                if (l != null && SEND_LABEL.matcher(l.trim()).matches()) return true;
            }
        }
        if (viewId == null) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1).trim().toLowerCase(Locale.ROOT);
        return SEND_IDS.contains(id);
    }

    // ------------------------------------------------------------------ Reply in a mail app

    /** Whole labels that only open the reply editor: Reply or Reply all, never a mixed label. */
    private static final Pattern REPLY_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:reply(?:\\s+all)?)(?:\\s+button)?[^\\p{L}]*$");

    /** True only when there is at least one label and EVERY label is Reply / Reply all. */
    static boolean replyOnly(List<String> labels) {
        if (labels == null || labels.isEmpty()) return false;
        for (String l : labels) {
            if (l == null || !REPLY_LABEL.matcher(l.trim()).matches()) return false;
        }
        return true;
    }
}
