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
        return SendRules.mailApp(pkg) ? "\n" + HINT : "";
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
            "(?iu)^[^\\p{L}]*(?:send(?:\\s+(?:mail|email|message|now|again))?|re-?send|schedule\\s+send)(?:\\s+button)?[^\\p{L}]*$");

    private static final Set<String> SEND_IDS = new HashSet<>(Arrays.asList(
            "send", "send_button", "sendbutton", "btn_send", "input_send", "conversation_send", "fab_send",
            "ime_send", "send_btn", "action_send", "compose_send_btn", "send_mail", "send_email", "send_message",
            "schedule_send", "resend", "send_again", "btn_resend", "resend_button", "action_resend"));

    /** Does this label alone name a mail send control (including Schedule send)? */
    static boolean isSendLabel(String label) {
        return label != null && SEND_LABEL.matcher(label.trim()).matches();
    }

    /** A native control in a listed mail app whose whole label or exact id name is a Send. */
    static boolean mailSend(String pkg, List<String> labels, String viewId) {
        if (!SendRules.mailApp(pkg)) return false;
        if (labels != null) {
            for (String l : labels) {
                if (isSendLabel(l)) return true;
            }
        }
        if (viewId == null) return false;
        String id = idTail(viewId);
        return SEND_IDS.contains(id);
    }

    /** Enter/submit in a listed mail app asks on a Send card unless the field is a search box. */
    static boolean mailEnterNeedsCard(String pkg, boolean searchField) {
        return mailEnterNeedsCard(pkg, searchField, false);
    }

    /** headerField: To, Cc, Bcc or Subject, where Enter only moves on to the next field: no card there. */
    static boolean mailEnterNeedsCard(String pkg, boolean searchField, boolean headerField) {
        return SendRules.mailApp(pkg) && !searchField && !headerField;
    }

    /** Is this input a mail's To, Cc, Bcc or Subject field (not its body)? */
    static boolean headerField(String viewId, String hint, String desc) {
        String id = idTail(viewId);
        if (!id.isEmpty() && !ID_CC_BCC_TOGGLE.matcher(id).find() && !ID_BODY.matcher(id).find()
                && (ID_TO.matcher(id).find() || ID_CC.matcher(id).find() || ID_BCC.matcher(id).find()
                || ID_SUBJECT.matcher(id).find())) return true;
        for (String s : new String[]{hint, desc}) {
            String c = Guard.cleanText(s);
            if (c == null) continue;
            if (LABEL_TO.matcher(c).matches() || LABEL_CC.matcher(c).matches() || LABEL_BCC.matcher(c).matches()
                    || LABEL_SUBJECT.matcher(c).matches()) return true;
        }
        return false;
    }

    /** Keyboard keys that only move on from a header field (Next, Done, Go, Enter, Return). */
    private static final Pattern KEYBOARD_MOVES = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:next|done|go|enter|return)(?:\\s+(?:key|button))?[^\\p{L}]*$");

    private static final Pattern KEYBOARD_SEND_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:send|enter|return|done|go|submit)(?:\\s+(?:mail|email|message|now|key|button))?[^\\p{L}]*$");
    private static final Pattern KEYBOARD_NEXT_OR_SEARCH = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:next|search|previous|prev|backspace|delete|shift|space|emoji|symbols?)(?:\\s+(?:key|button))?[^\\p{L}]*$");

    /**
     * Tapping a soft-keyboard action key (Send/Enter/Done/Go/Return/Submit) while a listed mail app is in front
     * (outside a search box) gets the same mail Send card. Ordinary letters, Next and Search keys do not.
     */
    static boolean mailKeyboardSend(String frontPkg, boolean keyboardWindow, List<String> labels,
                                    String viewId, boolean searchField) {
        return mailKeyboardSend(frontPkg, keyboardWindow, labels, viewId, searchField, false);
    }

    /**
     * headerField: the focused input is To, Cc, Bcc or Subject: Next, Done, Go or Enter there only moves on to the next
     * field, so no card; a key that says Send still asks.
     */
    static boolean mailKeyboardSend(String frontPkg, boolean keyboardWindow, List<String> labels,
                                    String viewId, boolean searchField, boolean headerField) {
        if (!SendRules.mailApp(frontPkg) || !keyboardWindow || searchField) return false;
        boolean hasLabel = false;
        if (labels != null) {
            for (String l : labels) {
                String t = Guard.cleanText(l);
                if (t == null) continue;
                hasLabel = true;
                if (headerField && KEYBOARD_MOVES.matcher(t).matches()) return false;
                if (KEYBOARD_SEND_LABEL.matcher(t).matches()) return true;
                if (KEYBOARD_NEXT_OR_SEARCH.matcher(t).matches()) return false;
            }
        }
        if (viewId == null) return false;
        String id = idTail(viewId);
        if (id.contains("send") || id.contains("submit")) return true;
        if (headerField) return false; // (an unnamed action or Enter key in a header field moves on)
        if (id.contains("enter")) return true;
        return !hasLabel && (id.contains("ime_action") || id.equals("key_pos_ime_action"));
    }

    // ------------------------------------------------------------------ Schedule send

    static final String UNKNOWN_TIME = "Maya can't see the time";
    private static final Pattern SCHEDULE_LABEL = Pattern.compile("(?iu)^[^\\p{L}]*schedule\\s+send(?:\\s+button)?[^\\p{L}]*$");
    private static final Pattern TIME_CHOICE = Pattern.compile("(?iu)(?<![\\p{L}\\p{Nd}])(?:\\d{1,2}[:.]\\d{2}|\\d{1,2}\\s*[ap]\\.?m\\.?"
            + "|morning|afternoon|evening|tonight|tomorrow|today|monday|tuesday|wednesday|thursday|friday|saturday|sunday)(?![\\p{L}])");
    private static final Pattern NOT_A_TIME_CHOICE = Pattern.compile("(?iu)pick\\s+(?:a\\s+)?date|custom|cancel|date\\s*(?:&|and)\\s*time");
    private static final Pattern DATE_OR_TIME = Pattern.compile("(?iu)(?<![\\p{L}\\p{Nd}])(?:\\d{1,2}[:.]\\d{2}(?:\\s*[ap]\\.?m\\.?)?"
            + "|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?\\s+\\d{1,2}|\\d{1,2}\\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*"
            + "|\\d{1,2}/\\d{1,2}(?:/\\d{2,4})?)(?![\\p{L}\\p{Nd}])");

    /**
     * Schedule send in a listed mail app: the tap that fixes the time is the real send. A time choice on the Schedule
     * send sheet ("Tomorrow morning, Dec 31, 8:00 AM") returns that choice; a Schedule send button returns the date
     * and time its window shows, or UNKNOWN_TIME. Null for every other tap, and for "Pick date &amp; time".
     * row: the tapped control's own words; label: its button label; screen: short texts in its window.
     */
    static String scheduleAt(String row, String label, List<String> screen) {
        if (label != null && SCHEDULE_LABEL.matcher(label.trim()).matches()) {
            List<String> when = new ArrayList<>();
            if (screen != null) {
                for (String s : screen) {
                    String c = Guard.cleanText(s);
                    if (c != null && c.length() <= 40 && DATE_OR_TIME.matcher(c).find() && !when.contains(c)) when.add(c);
                }
            }
            return when.isEmpty() ? UNKNOWN_TIME : joinCsv(when);
        }
        boolean sheet = false;
        if (screen != null) {
            for (String s : screen) {
                String c = Guard.cleanText(s);
                if (c != null && SCHEDULE_LABEL.matcher(c).matches()) sheet = true;
            }
        }
        String r = Guard.cleanText(row);
        if (!sheet || r == null || r.length() > 80) return null;
        if (NOT_A_TIME_CHOICE.matcher(r).find() || !TIME_CHOICE.matcher(r).find()) return null;
        return r;
    }

    /** A Send card for Schedule send says when the mail goes. */
    static String withScheduleTime(String card, String when) {
        String w = Guard.cleanText(when);
        if (w == null) return card;
        return (card == null || card.isEmpty() ? "" : card + "\n") + "Schedule send: " + w;
    }

    // ------------------------------------------------------------------ mail compose snapshot and card

    /** One visible node from a mail compose screen, in tree order (pure Java for JVM tests). */
    static final class Node {
        final String viewId, hint, desc, text, cls, parentId, parentDesc;
        final boolean editable, clickable, scrollable, canScrollForward, canScrollBackward;
        final int depth;

        Node(String viewId, String hint, String desc, String text, String cls,
             boolean editable, boolean clickable, boolean scrollable,
             boolean canScrollForward, boolean canScrollBackward,
             int depth, String parentId, String parentDesc) {
            this.viewId = viewId;
            this.hint = hint;
            this.desc = desc;
            this.text = text;
            this.cls = cls;
            this.editable = editable;
            this.clickable = clickable;
            this.scrollable = scrollable;
            this.canScrollForward = canScrollForward;
            this.canScrollBackward = canScrollBackward;
            this.depth = depth;
            this.parentId = parentId;
            this.parentDesc = parentDesc;
        }
    }

    /** What Maya read on a mail compose screen at the card, and again just before pressing Send. */
    static final class Draft {
        final List<String> to, cc, bcc;
        final boolean receiversHidden;
        /** Both the Cc and the Bcc field were open and read (empty or not); false: folded in, or not found. */
        final boolean ccBccSeen;
        final String subject, body;
        /** null: Maya can't tell; true: an attachment is visible; false: none visible. */
        final Boolean attach;
        final List<String> attachNames;

        Draft(List<String> to, List<String> cc, List<String> bcc, boolean receiversHidden,
              String subject, String body, Boolean attach, List<String> attachNames) {
            this(to, cc, bcc, receiversHidden, false, subject, body, attach, attachNames);
        }

        Draft(List<String> to, List<String> cc, List<String> bcc, boolean receiversHidden, boolean ccBccSeen,
              String subject, String body, Boolean attach, List<String> attachNames) {
            this.to = cleanList(to);
            this.cc = cleanList(cc);
            this.bcc = cleanList(bcc);
            this.receiversHidden = receiversHidden;
            this.ccBccSeen = ccBccSeen;
            this.subject = Guard.cleanText(subject);
            this.body = Guard.cleanText(body);
            this.attach = attach;
            this.attachNames = cleanList(attachNames);
        }

        static Draft unreadable() {
            return new Draft(null, null, null, false, null, null, null, null);
        }

        static boolean same(Draft a, Draft b) {
            if (a == null && b == null) return true;
            if (a == null || b == null) return false;
            return a.to.equals(b.to)
                    && a.cc.equals(b.cc)
                    && a.bcc.equals(b.bcc)
                    && a.receiversHidden == b.receiversHidden
                    && a.ccBccSeen == b.ccBccSeen
                    && java.util.Objects.equals(a.subject, b.subject)
                    && java.util.Objects.equals(a.body, b.body)
                    && java.util.Objects.equals(a.attach, b.attach)
                    && a.attachNames.equals(b.attachNames);
        }
    }

    private enum Section { NONE, FROM, TO, CC, BCC, SUBJECT, BODY }

    private static final Pattern ID_TO = Pattern.compile("(?i)(?:^|_)(?:to|recipients?)(?:_|$)|peoplekit_autocomplete_to|compose_to|recipient_to|to_content|to_field");
    private static final Pattern ID_CC = Pattern.compile("(?i)(?:^|_)cc(?:_|$)|peoplekit_autocomplete_cc|compose_cc|recipient_cc|cc_content|cc_field");
    private static final Pattern ID_BCC = Pattern.compile("(?i)(?:^|_)bcc(?:_|$)|peoplekit_autocomplete_bcc|compose_bcc|recipient_bcc|bcc_content|bcc_field");
    private static final Pattern ID_FROM = Pattern.compile("(?i)(?:^|_)from(?:_|$)|from_account|from_picker|from_spinner|from_content");
    private static final Pattern ID_SUBJECT = Pattern.compile("(?i)subject");
    private static final Pattern ID_BODY = Pattern.compile("(?i)(?:^|_)(?:body|compose_body|message_body|composearea|compose_area|body_wrapper|message_content|email_body|editor)(?:_|$)");
    private static final Pattern ID_CC_BCC_TOGGLE = Pattern.compile("(?i)add_cc|cc_bcc|expand_cc|show_cc");
    private static final Pattern ID_ATTACH_BTN = Pattern.compile("(?i)(?:^|_)(?:add_attachment|attach_file|attach_button|attach_btn|menu_attach|action_attach|compose_attach)(?:_|$)");
    private static final Pattern ID_ATTACH_ITEM = Pattern.compile("(?i)attachment|attached_file|file_chip|remove_attachment|compose_attachment");
    private static final Pattern LABEL_TO = Pattern.compile("(?i)^to\\s*:?$|^add recipients?$|^recipients?\\s*:?$");
    private static final Pattern LABEL_CC = Pattern.compile("(?i)^cc\\s*:?$");
    private static final Pattern LABEL_BCC = Pattern.compile("(?i)^bcc\\s*:?$");
    private static final Pattern LABEL_FROM = Pattern.compile("(?i)^from\\s*:?$");
    private static final Pattern LABEL_SUBJECT = Pattern.compile("(?i)^subject\\s*:?$");
    private static final Pattern LABEL_BODY_HINT = Pattern.compile("(?i)^(?:compose\\s+(?:e-?mail|mail|message)|write\\s+(?:e-?mail|mail|message)|message|e-?mail\\s+body|body|reply|your\\s+message)\\s*:?$");
    private static final Pattern OVERFLOW_RECEIVERS = Pattern.compile("(?i)(?:^|\\s)\\+\\s*\\d+(?:\\s|$)|\\b\\d+\\s+(?:more|others?)\\b|\\band\\s+\\d+\\s+others?\\b");
    private static final Pattern SKIP_RECEIVER_UI = Pattern.compile(
            "(?i)^(?:to|cc|bcc|from|subject|add recipients?|recipients?|add cc/?bcc|show cc/?bcc|cc/?bcc|expand|collapse|more options|remove|clear|close|done|send|attach|add attachment|attach file|paperclip)\\s*:?$");

    /**
     * Extracts visible To, Cc, Bcc, Subject, Body and attachments from a mail compose screen.
     * Body text never overrides receiver or subject fields, even if the body contains "To:" or "Subject:".
     */
    static Draft extractDraft(List<Node> nodes) {
        return extractDraft(nodes, false);
    }

    /**
     * cut: the screen had more nodes than Maya reads (its node limit), so receivers may be missing: said on the card.
     */
    static Draft extractDraft(List<Node> nodes, boolean cut) {
        if (nodes == null || nodes.isEmpty()) return Draft.unreadable();
        boolean sawCc = false, sawBcc = false;
        List<String> to = new ArrayList<>(), cc = new ArrayList<>(), bcc = new ArrayList<>();
        List<String> attachNames = new ArrayList<>(), bodyParts = new ArrayList<>();
        String subject = null;
        boolean receiversHidden = false, hasAttach = false, canScrollDown = false, canScrollUp = false;
        Section section = Section.NONE;
        int bodyDepth = -1;

        for (Node n : nodes) {
            if (n == null) continue;
            if (n.scrollable) {
                if (n.canScrollForward) canScrollDown = true;
                if (n.canScrollBackward) canScrollUp = true;
            }
            if (bodyDepth >= 0 && n.depth <= bodyDepth) bodyDepth = -1;

            String id = idTail(n.viewId);
            String pid = idTail(n.parentId);
            String hint = Guard.cleanText(n.hint);
            String desc = Guard.cleanText(n.desc);
            String text = Guard.cleanText(n.text);
            String cls = n.cls == null ? "" : n.cls.toLowerCase(Locale.ROOT);

            // Stay inside body subtree so untrusted email text can never pose as To/Cc/Bcc/Subject or an attachment
            if (bodyDepth >= 0 && n.depth > bodyDepth) {
                if (text != null && !isBodyHintOnly(text, hint)) addUniqueLine(bodyParts, text);
                continue;
            }

            // Attachments anywhere in compose (never an editable field or empty Attach toolbar button)
            if (isAttachmentNode(id, pid, desc, text, n.clickable, n.editable)) {
                hasAttach = true;
                String name = attachmentName(text, desc);
                if (name != null && !attachNames.contains(name)) attachNames.add(name);
                continue;
            }

            Section explicit = explicitSection(id, pid, hint, desc, n.parentDesc, text, n.editable, cls);
            if (explicit == Section.CC) sawCc = true;
            if (explicit == Section.BCC) sawBcc = true;
            if (explicit != Section.NONE) {
                section = explicit;
                if (section == Section.BODY && bodyDepth < 0) bodyDepth = n.depth;
            } else if (section == Section.SUBJECT && (n.editable || cls.contains("webview"))) {
                section = Section.BODY;
                bodyDepth = n.depth;
            }

            if (section == Section.TO || section == Section.CC || section == Section.BCC) {
                if (ID_CC_BCC_TOGGLE.matcher(id).find()) {
                    if (text != null && OVERFLOW_RECEIVERS.matcher(text).find()
                            || desc != null && OVERFLOW_RECEIVERS.matcher(desc).find()) {
                        receiversHidden = true;
                    }
                    continue;
                }
                List<String> bucket = section == Section.TO ? to : section == Section.CC ? cc : bcc;
                String raw = pickReceiverText(text, desc, hint);
                if (raw != null) {
                    if (hasHiddenReceivers(raw)) receiversHidden = true;
                    addReceivers(bucket, raw);
                }
            } else if (section == Section.SUBJECT) {
                String s = pickFieldText(text, desc, LABEL_SUBJECT, "subject");
                if (s != null && subject == null) subject = s;
            } else if (section == Section.BODY) {
                if (text != null && !isBodyHintOnly(text, hint)) addUniqueLine(bodyParts, text);
            }
        }

        if (canScrollUp || cut) receiversHidden = true;
        Boolean attach = hasAttach ? Boolean.TRUE : canScrollDown ? null : Boolean.FALSE;
        String body = bodyParts.isEmpty() ? null : joinLines(bodyParts);
        return new Draft(to, cc, bcc, receiversHidden, sawCc && sawBcc, subject, body, attach, attachNames);
    }

    private static final Pattern LABEL_CC_BCC_TOGGLE = Pattern.compile(
            "(?i)^(?:(?:add|show|expand|open)\\s+)?cc\\s*(?:/|and|&)?\\s*bcc(?:\\s+fields?)?$");

    /** The control that unfolds the Cc and Bcc fields (Maya opens them itself before a mail Send card). */
    static boolean isCcBccToggle(String viewId, String desc, String text) {
        if (ID_CC_BCC_TOGGLE.matcher(idTail(viewId)).find()) return true;
        for (String s : new String[]{desc, text}) {
            String c = Guard.cleanText(s);
            if (c != null && LABEL_CC_BCC_TOGGLE.matcher(c).matches()) return true;
        }
        return false;
    }

    private static Section explicitSection(String id, String pid, String hint, String desc, String parentDesc,
                                           String text, boolean editable, String cls) {
        if (ID_CC_BCC_TOGGLE.matcher(id).find()) return Section.NONE;
        if (ID_BCC.matcher(id).find() || ID_BCC.matcher(pid).find()) return Section.BCC;
        if (ID_CC.matcher(id).find() || ID_CC.matcher(pid).find()) return Section.CC;
        if (ID_TO.matcher(id).find() || ID_TO.matcher(pid).find()) return Section.TO;
        if (ID_FROM.matcher(id).find() || ID_FROM.matcher(pid).find()) return Section.FROM;
        if (ID_SUBJECT.matcher(id).find() || ID_SUBJECT.matcher(pid).find()) return Section.SUBJECT;
        if (ID_BODY.matcher(id).find() || ID_BODY.matcher(pid).find()) return Section.BODY;

        for (String s : new String[]{hint, desc, parentDesc}) {
            if (s == null) continue;
            if (LABEL_BCC.matcher(s).matches() || startsWithField(s, "bcc")) return Section.BCC;
            if (LABEL_CC.matcher(s).matches() || startsWithField(s, "cc")) return Section.CC;
            if (LABEL_TO.matcher(s).matches() || startsWithField(s, "to")) return Section.TO;
            if (LABEL_FROM.matcher(s).matches() || startsWithField(s, "from")) return Section.FROM;
            if (LABEL_SUBJECT.matcher(s).matches() || startsWithField(s, "subject")) return Section.SUBJECT;
            if (LABEL_BODY_HINT.matcher(s).matches()) return Section.BODY;
        }
        if (!editable && text != null) {
            if (LABEL_BCC.matcher(text).matches()) return Section.BCC;
            if (LABEL_CC.matcher(text).matches()) return Section.CC;
            if (LABEL_TO.matcher(text).matches()) return Section.TO;
            if (LABEL_FROM.matcher(text).matches()) return Section.FROM;
            if (LABEL_SUBJECT.matcher(text).matches()) return Section.SUBJECT;
        }
        if (cls.contains("webview")) return Section.BODY;
        return Section.NONE;
    }

    private static boolean startsWithField(String s, String field) {
        String lo = s.trim().toLowerCase(Locale.ROOT);
        return lo.startsWith(field + ":") || lo.startsWith(field + " ");
    }

    private static boolean isAttachmentNode(String id, String pid, String desc, String text,
                                            boolean clickable, boolean editable) {
        if (editable) return false;
        if (ID_BODY.matcher(id).find() || ID_SUBJECT.matcher(id).find()
                || ID_TO.matcher(id).find() || ID_CC.matcher(id).find() || ID_BCC.matcher(id).find()) return false;
        if (ID_ATTACH_BTN.matcher(id).find()) return false;
        if (clickable && (isAttachButtonLabel(desc) || isAttachButtonLabel(text))) return false;
        if (ID_ATTACH_ITEM.matcher(id).find() || ID_ATTACH_ITEM.matcher(pid).find()) {
            return !isAttachButtonLabel(text) && !isAttachButtonLabel(desc);
        }
        String joined = ((desc == null ? "" : desc) + " " + (text == null ? "" : text)).toLowerCase(Locale.ROOT);
        return !isAttachButtonLabel(desc) && !isAttachButtonLabel(text)
                && (joined.contains("remove attachment") || joined.contains("attached") || joined.contains("attachment"));
    }

    private static boolean isAttachButtonLabel(String s) {
        if (s == null) return false;
        String t = s.trim();
        return t.equalsIgnoreCase("attach") || t.equalsIgnoreCase("add attachment")
                || t.equalsIgnoreCase("attach file") || t.equalsIgnoreCase("paperclip")
                || t.equalsIgnoreCase("attachments");
    }

    private static String attachmentName(String text, String desc) {
        String raw = text != null && !isAttachButtonLabel(text) ? text : desc;
        if (raw == null) return null;
        String s = raw.replaceFirst("(?i)^(?:remove\\s+attachment|attached|attachment)\\s*[:\\-]?\\s*", "").trim();
        if (s.isEmpty() || isAttachButtonLabel(s)) return null;
        return s;
    }

    private static String pickReceiverText(String text, String desc, String hint) {
        String cand = text;
        if (cand != null && !cand.contains("@") && desc != null && desc.contains("@")) cand = desc;
        if (cand == null && desc != null && !desc.equalsIgnoreCase(hint)) cand = desc;
        if (cand == null) return null;
        if (SKIP_RECEIVER_UI.matcher(cand).matches()) return null;
        if (hint != null && cand.equalsIgnoreCase(hint)) return null;
        return cand;
    }

    private static boolean hasHiddenReceivers(String raw) {
        if (raw == null) return false;
        if (OVERFLOW_RECEIVERS.matcher(raw).find()) return true;
        return SendRules.cutShort(raw);
    }

    private static void addReceivers(List<String> out, String raw) {
        String cleaned = raw.replaceFirst("(?i)^(?:to|cc|bcc)\\s*:\\s*", "")
                .replaceFirst("(?i)^remove\\s+", "").trim();
        if (cleaned.isEmpty() || SKIP_RECEIVER_UI.matcher(cleaned).matches()) return;
        String[] parts = cleaned.contains(";") || countChar(cleaned, '@') > 1 || (!cleaned.contains("<") && cleaned.contains(","))
                ? cleaned.split("[,;]") : new String[]{cleaned};
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty() || SKIP_RECEIVER_UI.matcher(t).matches()) continue;
            if (OVERFLOW_RECEIVERS.matcher(t).matches()) continue;
            if (!out.contains(t)) out.add(t);
        }
    }

    private static int countChar(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == c) n++;
        return n;
    }

    private static String pickFieldText(String text, String desc, Pattern labelPat, String prefix) {
        if (text != null && !labelPat.matcher(text).matches()) {
            String s = text.replaceFirst("(?i)^" + prefix + "\\s*:\\s*", "").trim();
            return s.isEmpty() ? null : s;
        }
        if (desc != null && startsWithField(desc, prefix)) {
            String s = desc.replaceFirst("(?i)^" + prefix + "\\s*:\\s*", "").trim();
            return s.isEmpty() || labelPat.matcher(s).matches() ? null : s;
        }
        return null;
    }

    private static boolean isBodyHintOnly(String text, String hint) {
        if (text == null) return true;
        if (hint != null && text.equalsIgnoreCase(hint)) return true;
        return LABEL_BODY_HINT.matcher(text).matches();
    }

    private static void addUniqueLine(List<String> lines, String text) {
        for (String existing : lines) {
            if (existing.equals(text) || existing.contains(text)) return;
        }
        lines.add(text);
    }

    private static String joinLines(List<String> lines) {
        StringBuilder b = new StringBuilder();
        for (String l : lines) {
            if (b.length() > 0) b.append('\n');
            b.append(l);
        }
        return b.toString();
    }

    private static List<String> cleanList(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String s : in) {
            String c = Guard.cleanText(s);
            if (c != null && !out.contains(c)) out.add(c);
        }
        return out;
    }

    private static String idTail(String viewId) {
        if (viewId == null) return "";
        int slash = viewId.lastIndexOf('/');
        return (slash >= 0 ? viewId.substring(slash + 1) : viewId).trim().toLowerCase(Locale.ROOT);
    }

    static final String UNKNOWN_RECEIVER = "Maya can't see who this goes to";
    static final String HIDDEN_RECEIVERS = "Some receivers can't be seen";
    static final String UNKNOWN_CC_BCC = "Maya can't see whether there are Cc or Bcc receivers";
    static final String UNKNOWN_ATTACH = "Maya can't tell if something is attached";
    static final String NOTIFY_OTHER_RECEIVERS = "Other receivers (Cc, Bcc) can't be seen from a notification";

    /**
     * Mail Send approval card: app name, every visible receiver (To, Cc, Bcc), subject, body text,
     * and attachment status; explicitly says when any receiver or attachment can't be seen.
     */
    static String cardText(String place, Draft d, String quote) {
        StringBuilder b = new StringBuilder();
        String app = Guard.cleanText(place);
        if (app != null) b.append(app).append('\n');
        if (d == null) {
            b.append(UNKNOWN_RECEIVER).append('\n').append(UNKNOWN_ATTACH);
            return b.toString();
        }
        boolean anyReceiver = !d.to.isEmpty() || !d.cc.isEmpty() || !d.bcc.isEmpty();
        List<String> lines = new ArrayList<>();
        if (!d.to.isEmpty()) lines.add("To: " + joinCsv(d.to));
        // Cc and Bcc are always accounted for: what was read ("none" when the open field is empty), or said unseen
        if (!d.cc.isEmpty()) lines.add("Cc: " + joinCsv(d.cc));
        else if (d.ccBccSeen) lines.add("Cc: none");
        if (!d.bcc.isEmpty()) lines.add("Bcc: " + joinCsv(d.bcc));
        else if (d.ccBccSeen) lines.add("Bcc: none");
        if (!anyReceiver) lines.add(UNKNOWN_RECEIVER);
        else if (d.receiversHidden || d.to.isEmpty()) lines.add(HIDDEN_RECEIVERS);
        if (!d.ccBccSeen) lines.add(UNKNOWN_CC_BCC);
        b.append(joinLines(lines));
        if (d.subject != null) b.append('\n').append("Subject: ").append(d.subject);
        String q = Guard.cleanText(quote);
        if (q == null && d.body != null) q = "\u201c" + d.body + "\u201d";
        if (q != null) b.append('\n').append(q);
        if (Boolean.TRUE.equals(d.attach)) {
            b.append('\n').append(d.attachNames.isEmpty() ? "with an attachment" : "with " + joinCsv(d.attachNames));
        } else if (d.attach == null) {
            b.append('\n').append(UNKNOWN_ATTACH);
        }
        return b.toString();
    }

    /** Approval card for replying to a mail from a notification (never skips the card). */
    static String notifyReplyCard(String app, String who, String text) {
        StringBuilder b = new StringBuilder();
        String a = Guard.cleanText(app);
        String w = Guard.cleanText(who);
        if (a != null && w != null && w.equalsIgnoreCase(a)) w = null;
        if (a != null) b.append(a).append('\n');
        if (w != null) {
            b.append("To: ").append(w).append('\n').append(NOTIFY_OTHER_RECEIVERS);
        } else {
            b.append(UNKNOWN_RECEIVER);
        }
        String t = Guard.cleanText(text);
        if (t != null) b.append('\n').append('\u201c').append(t).append('\u201d');
        b.append('\n').append(UNKNOWN_ATTACH);
        return b.toString();
    }

    private static String joinCsv(List<String> items) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) b.append(", ");
            b.append(items.get(i));
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ write the whole mail first, then send once

    /** Said when Send cannot be tapped in the compose window Maya opened after the mail was approved. */
    static final String SEND_CANT_TAP = "Can't tap Send here: the finished mail is open in the mail app. Tell the user "
            + "in one line to tap Send themselves; don't open another draft.";

    /** The exact final line after the mail card is approved and the mail app is left open for the user to send. */
    static String readyLine(String appName) {
        String app = Guard.cleanText(appName);
        return "Your mail is ready in " + (app == null ? "the mail app" : app) + ". Tap Send.";
    }

    private static final Pattern LINK = Pattern.compile("(?i)https?://[^\\s<>\"')]+|www\\.[^\\s<>\"')]+");
    private static final Pattern FULL_ADDRESS = Pattern.compile("[^\\s<>@]+@[^\\s<>@]+\\.[^\\s<>@]+");

    /** Links found in a mail body, in order, without trailing punctuation. */
    static List<String> linksIn(String body) {
        List<String> out = new ArrayList<>();
        if (body == null) return out;
        java.util.regex.Matcher m = LINK.matcher(body);
        while (m.find()) {
            String u = m.group();
            while (u.endsWith(".") || u.endsWith(",") || u.endsWith(";") || u.endsWith(":") || u.endsWith("!")) {
                u = u.substring(0, u.length() - 1);
            }
            if (!u.isEmpty() && !out.contains(u)) out.add(u);
        }
        return out;
    }

    /** True when s carries a full email address (name@example.com, or a display name with one in &lt;&gt;). */
    static boolean hasFullAddress(String s) {
        return s != null && FULL_ADDRESS.matcher(s.trim()).find();
    }

    /** Why this mail can't go on the card yet, or null when it has at least one full recipient address. */
    static String problem(Mailto m) {
        if (m == null || m.addresses.length == 0) {
            return "No recipient address. Ask the user for the full email address.";
        }
        for (String a : m.addresses) {
            if (!hasFullAddress(a)) {
                return "Not a full email address: \"" + a + "\". Ask the user for the full email address.";
            }
        }
        return null;
    }

    /**
     * Maya's own card for the whole mail before any mail app opens: full address(s), Cc/Bcc, subject, body and
     * links. A correction rewrites this same mail (never a second draft).
     */
    static String composeCard(String app, Mailto m) {
        StringBuilder b = new StringBuilder();
        String a = Guard.cleanText(app);
        if (a != null) b.append(a).append('\n');
        b.append("To: ").append(joinCsv(Arrays.asList(m.addresses)));
        if (m.cc.length > 0) b.append('\n').append("Cc: ").append(joinCsv(Arrays.asList(m.cc)));
        if (m.bcc.length > 0) b.append('\n').append("Bcc: ").append(joinCsv(Arrays.asList(m.bcc)));
        String subj = Guard.cleanText(m.subject);
        b.append('\n').append("Subject: ").append(subj == null ? "(none)" : subj);
        String body = m.body == null ? "" : m.body.trim();
        b.append('\n').append("Body:").append(body.isEmpty() ? " (empty)" : "\n" + body);
        List<String> links = linksIn(m.body);
        b.append('\n').append("Links: ").append(links.isEmpty() ? "none" : joinCsv(links));
        return b.toString();
    }

    private static final String[] WEBMAIL_HOSTS = {
            "mail.google.com", "gmail.com", "googlemail.com", "outlook.live.com", "outlook.office.com",
            "outlook.office365.com", "mail.yahoo.com", "mail.aol.com", "mail.proton.me", "mail.zoho.com",
            "mail.com", "fastmail.com", "app.fastmail.com", "tutanota.com", "mail.tutanota.com"};

    /** A web mail site's address (never to be opened when a mail app is installed). */
    static boolean isWebmailUrl(String url) {
        if (url == null) return false;
        String u = url.trim().toLowerCase(Locale.ROOT);
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return false;
        String host = u.substring(u.indexOf("://") + 3);
        int cut = host.length();
        for (char c : new char[]{'/', '?', '#'}) {
            int i = host.indexOf(c);
            if (i >= 0 && i < cut) cut = i;
        }
        host = host.substring(0, cut);
        int at = host.lastIndexOf('@');
        if (at >= 0) host = host.substring(at + 1);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        for (String h : WEBMAIL_HOSTS) {
            if (host.equals(h) || host.endsWith("." + h)) return true;
        }
        return host.equals("proton.me") && u.contains("/mail");
    }

    /** The mail app to open among installed packages, in Maya's preference order, or null. */
    static String mailAppFor(List<String> installed) {
        if (installed == null || installed.isEmpty()) return null;
        for (String wanted : SendRules.mailApps()) {
            for (String pkg : installed) {
                if (pkg != null && wanted.equals(pkg.trim().toLowerCase(Locale.ROOT))) return wanted;
            }
        }
        for (String pkg : installed) {
            if (pkg != null && SendRules.mailApp(pkg)) return pkg.trim().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    static boolean anyMailApp(List<String> installed) {
        return mailAppFor(installed) != null;
    }

    /** The one approved mail send of a run, opened once in the mail app. */
    private static final class Approved {
        final String chat, run, pkg;
        final Mailto mail;
        final long approvedAt;
        long openedAt, screenshotAt;
        int windowId = -1;
        boolean used, sent;

        Approved(String chat, String run, String pkg, Mailto mail, long approvedAt) {
            this.chat = chat;
            this.run = run;
            this.pkg = pkg;
            this.mail = mail;
            this.approvedAt = approvedAt;
        }
    }

    private static final long SEND_WINDOW_MS = 2 * 60_000L;
    /** Strict window for one Send tap in an unreadable compose window: within one minute of the approval. */
    private static final long UNREAD_SEND_MS = 60_000L;
    /** A screenshot used to place that one Send tap must be fresh. */
    private static final long FRESH_SCREENSHOT_MS = 30_000L;
    private static final long KEEP_MS = 15 * 60_000L;
    private static final java.util.Map<String, Approved> PENDING = new java.util.HashMap<>();

    private static String key(String chat, String run) {
        return String.valueOf(chat) + "\u0000" + String.valueOf(run);
    }

    private static void cleanup(long now) {
        PENDING.entrySet().removeIf(e -> {
            Approved p = e.getValue();
            long at = p.openedAt > 0 ? p.openedAt : p.approvedAt;
            return now - at > KEEP_MS || now < at - 60_000L;
        });
    }

    /** The user approved this exact mail on Maya's card. */
    static synchronized void approved(String chat, String run, String pkg, Mailto mail, long now) {
        cleanup(now);
        PENDING.put(key(chat, run), new Approved(chat, run, pkg, mail, now));
    }

    /** The mail app was opened once with the approved text (the compose window Maya itself opened). */
    static synchronized void opened(String chat, String run, int windowId, long now) {
        Approved p = PENDING.get(key(chat, run));
        if (p != null && p.openedAt == 0) {
            p.openedAt = now;
            p.windowId = windowId;
        }
    }

    static synchronized boolean hasPendingMail(String chat, String run) {
        cleanup(System.currentTimeMillis());
        return PENDING.containsKey(key(chat, run));
    }

    /** Is this the exact compose window Maya opened for the approved mail? */
    static synchronized boolean hasMailWindow(String chat, String run, int windowId) {
        cleanup(System.currentTimeMillis());
        Approved p = PENDING.get(key(chat, run));
        return p != null && p.openedAt > 0 && p.windowId >= 0 && p.windowId == windowId;
    }

    /** The mail app package of the approved mail of this run, or null. */
    static synchronized String pendingPackage(String chat, String run) {
        Approved p = PENDING.get(key(chat, run));
        return p == null ? null : p.pkg;
    }

    /** A draft from an approved mail is still open and not confirmed sent: never open a second one. */
    static synchronized boolean hasOpenUnsentMail(String chat, String run, long now) {
        cleanup(now);
        Approved p = PENDING.get(key(chat, run));
        return p != null && p.openedAt > 0 && !p.sent;
    }

    private static boolean pkgMatches(Approved p, String pkg) {
        if (pkg == null) return false;
        String got = pkg.trim().toLowerCase(Locale.ROOT);
        if (p.pkg != null) return p.pkg.equalsIgnoreCase(got);
        return SendRules.mailApp(got);
    }

    static String normText(String s) {
        if (s == null) return "";
        return s.replace("\r\n", "\n").replace('\r', '\n').trim();
    }

    private static List<String> emails(String[] raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        for (String r : raw) {
            if (r == null) continue;
            java.util.regex.Matcher m = FULL_ADDRESS.matcher(r);
            if (m.find()) {
                String e = m.group().toLowerCase(Locale.ROOT);
                if (!out.contains(e)) out.add(e);
            } else if (!r.trim().isEmpty()) {
                String e = r.trim().toLowerCase(Locale.ROOT);
                if (!out.contains(e)) out.add(e);
            }
        }
        java.util.Collections.sort(out);
        return out;
    }

    private static List<String> emailsOf(List<String> raw) {
        return emails(raw == null ? null : raw.toArray(new String[0]));
    }

    /** Does the compose screen still hold exactly the mail the user approved? */
    static boolean matches(Mailto mail, Draft d) {
        if (mail == null || d == null) return false;
        if (!d.ccBccSeen || d.receiversHidden) return false;
        return emails(mail.addresses).equals(emailsOf(d.to))
                && emails(mail.cc).equals(emailsOf(d.cc))
                && emails(mail.bcc).equals(emailsOf(d.bcc))
                && normText(mail.subject).equals(normText(d.subject))
                && normText(mail.body).equals(normText(d.body));
    }

    /**
     * A Send tap in a readable compose window: allowed once, without a second card, only when the window still
     * shows the exact approved mail. A changed mail drops the approval so Maya asks again on a Send card.
     */
    static synchronized boolean takeApprovedSendTap(String chat, String run, String pkg, int windowId,
                                                    Draft screen, long now) {
        cleanup(now);
        String k = key(chat, run);
        Approved p = PENDING.get(k);
        if (p == null || p.used || p.openedAt <= 0) return false;
        if (now - p.openedAt > SEND_WINDOW_MS || now < p.openedAt - 5000) return false;
        if (!pkgMatches(p, pkg)) return false;
        if (p.windowId < 0 || windowId != p.windowId) return false;
        if (screen == null || !matches(p.mail, screen)) {
            PENDING.remove(k); // (the text changed after approval: ask again)
            return false;
        }
        p.used = true;
        return true;
    }

    /** A fresh screenshot was taken in this run (needed before placing the one unreadable Send tap). */
    static synchronized void noteScreenshot(String chat, String run, long now) {
        Approved p = PENDING.get(key(chat, run));
        if (p != null && p.openedAt > 0) p.screenshotAt = now;
    }

    /** The small top-right area where a mail app puts Send (never the middle or bottom of the compose screen). */
    static boolean inUnreadSendArea(int x, int y, int width, int height) {
        if (width <= 0 || height <= 0 || x < 0 || y < 0 || x >= width || y >= height) return false;
        return y <= (int) Math.ceil(height * 0.18) && x >= (int) Math.floor(width * 0.60);
    }

    /**
     * A tap in a compose window Maya cannot read is allowed only for Send: one tap, inside the small top-right Send
     * area, in the exact compose window Maya just opened for the approved mail app package, within one minute of the
     * approval and with a fresh screenshot taken after opening. Everything else stays refused.
     */
    static synchronized boolean takeUnreadSendTap(String chat, String run, String windowPkg, int windowId,
                                                  int x, int y, int width, int height, long now) {
        cleanup(now);
        Approved p = PENDING.get(key(chat, run));
        if (p == null || p.used || p.openedAt <= 0 || p.approvedAt <= 0) return false;
        if (now < p.approvedAt || now - p.approvedAt > UNREAD_SEND_MS) return false;
        if (p.windowId < 0 || windowId != p.windowId) return false;
        if (p.pkg == null || windowPkg == null || !p.pkg.equalsIgnoreCase(windowPkg.trim())) return false;
        if (p.screenshotAt <= 0 || p.screenshotAt < p.openedAt || now < p.screenshotAt
                || now - p.screenshotAt > FRESH_SCREENSHOT_MS) return false;
        if (!inUnreadSendArea(x, y, width, height)) return false;
        p.used = true;
        return true;
    }

    enum Sent { SENT, NOT_SENT, UNKNOWN }

    /** After the one Send tap: did the mail go? (compose closed or a sent notice shown = sent). */
    static Sent afterSend(List<String> texts, boolean composeVisible, boolean mailAppInFront) {
        StringBuilder b = new StringBuilder();
        if (texts != null) {
            for (String t : texts) if (t != null) b.append(t.toLowerCase(Locale.ROOT)).append('\n');
        }
        String all = b.toString();
        if (all.contains("message sent") || all.contains("email sent") || all.contains("mail sent")
                || all.contains("message has been sent") || all.contains("sent successfully")) return Sent.SENT;
        if (composeVisible) return Sent.NOT_SENT;
        if (mailAppInFront) return Sent.SENT;
        return Sent.UNKNOWN;
    }

    static synchronized void sendChecked(String chat, String run, Sent state) {
        Approved p = PENDING.get(key(chat, run));
        if (p == null) return;
        if (state == Sent.SENT) p.sent = true;
    }

    static synchronized void clear(String chat, String run) {
        PENDING.remove(key(chat, run));
    }

    /** One-line result Maya tells the model after the Send tap was checked. */
    static String afterSendLine(Sent state) {
        if (state == Sent.SENT) return "Maya checked: the mail was sent.";
        if (state == Sent.NOT_SENT) return "Maya checked: the compose window is still open, so the mail was not sent. "
                + "Leave it open for the user to tap Send; don't open another draft.";
        return "Maya couldn't tell whether the mail went: check the screen once (the compose window or Sent) and tell "
                + "the user plainly; leave the finished mail open if it is still there.";
    }
}
