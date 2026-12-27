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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maya's send approvals per contact (AP-6) and the call-safety rule (AP-1, CS-1). Pure Java (no Android), so the JVM
 * tests cover it; Tools reads the screen and shows the cards.
 *
 * - A call, an SMS, a WhatsApp message or an email to a person gets a card with three answers: This time, Always,
 *   Never. Always and Never are kept for that one named contact and that one channel only ({@link Store}).
 * - A recipient Maya can't name surely (no single title on the screen, several mail recipients, a group word) is
 *   vague: its card offers This time and Don't, never Always.
 * - A call's Always counts only when the task's own words ask for a call to that contact; any other call still asks.
 * - A task that doesn't ask for a call never places one: a Call button, or a tap in a real dialer that could dial
 *   (a favourite's tile, a recent call, a contact), is refused with a line for the model (phone tests 23, 27, 29).
 */
final class SendRules {
    private SendRules() {
    }

    /** Where a send goes: a phone call (any app's call button), a text, a WhatsApp message, an email. */
    enum Channel { CALL, SMS, WHATSAPP, MAIL }

    /** A saved answer for one contact and one channel. */
    enum Choice { ALWAYS, NEVER }

    // ------------------------------------------------------------------ apps

    /** Real dialer and in-call packages (r29: only these, not every app whose name ends in "contacts"). */
    private static final java.util.Set<String> DIALERS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.android.dialer", "com.google.android.dialer", "com.samsung.android.dialer", "com.oplus.dialer",
            "com.coloros.dialer", "com.realme.dialer", "com.oppo.dialer", "com.oneplus.dialer", "com.miui.voip",
            "com.android.incallui", "com.samsung.android.incallui", "com.android.server.telecom",
            "org.fossify.phone", "com.simplemobiletools.dialer", "com.android.contacts"));

    private static final java.util.Set<String> SMS_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.apps.messaging", "com.android.mms", "com.android.messaging",
            "com.samsung.android.messaging", "com.oneplus.mms", "com.coloros.mms", "com.oplus.mms", "com.miui.mms",
            "com.motorola.messaging", "com.textra", "com.simplemobiletools.smsmessenger", "org.fossify.messages"));

    private static final java.util.Set<String> MAIL_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail",
            "ch.protonmail.android", "com.samsung.android.email.provider", "com.android.email", "com.google.android.gm.lite",
            "me.proton.android.mail", "com.fsck.k9", "com.zoho.mail"));

    /** Is this a real dialer or in-call app (where one tap can place a call)? */
    static boolean dialer(String pkg) {
        return pkg != null && DIALERS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    /** The channel of a send button in this app, or null for an app that isn't a phone, SMS, WhatsApp or mail app. */
    static Channel channelOf(String pkg) {
        if (pkg == null) return null;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        if (DIALERS.contains(p)) return Channel.CALL;
        if (SMS_APPS.contains(p) || p.endsWith(".mms")) return Channel.SMS;
        if (p.equals("com.whatsapp") || p.equals("com.whatsapp.w4b")) return Channel.WHATSAPP;
        if (MAIL_APPS.contains(p)) return Channel.MAIL;
        return null;
    }

    /** Messaging and mail apps Buddy already knows, including Telegram, Signal, Messenger, Instagram, Discord. */
    private static final java.util.Set<String> CHAT_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "org.telegram.messenger", "org.thoughtcrime.securesms", "com.facebook.orca",
            "com.instagram.android", "com.snapchat.android", "com.twitter.android",
            "com.zhiliaoapp.musically", "com.linkedin.android", "com.discord", "com.slack", "com.viber.voip"));

    /** True for SMS, WhatsApp, mail, and the other chat apps Buddy knows. */
    static boolean messaging(String pkg) {
        Channel ch = channelOf(pkg);
        if (ch == Channel.SMS || ch == Channel.WHATSAPP || ch == Channel.MAIL) return true;
        return pkg != null && CHAT_APPS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    /** Calculators: nothing in them sends, posts or calls. */
    private static final java.util.Set<String> CALCULATORS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.calculator", "com.coloros.calculator", "com.oplus.calculator", "com.android.calculator2",
            "com.sec.android.app.popupcalculator"));

    static boolean calculator(String pkg) {
        return pkg != null && CALCULATORS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    /** Apps where no tap places a call (notes, calculator, clock, camera, gallery, files): phone test 24. */
    private static final java.util.Set<String> NO_CALL_APPS = new java.util.HashSet<>(java.util.Arrays.asList(
            "com.google.android.keep", "com.google.android.deskclock", "com.coloros.alarmclock", "com.oplus.alarmclock",
            "com.android.deskclock", "com.oplus.camera", "com.coloros.camera", "com.android.camera",
            "com.coloros.gallery3d", "com.oplus.gallery", "com.google.android.apps.photos", "com.coloros.filemanager",
            "com.google.android.apps.nbu.files", "com.coloros.note", "com.oplus.note", "com.samsung.android.app.notes",
            "com.android.settings", "com.oplus.settings", "com.coloros.settings"));

    static boolean noCallApp(String pkg) {
        return calculator(pkg) || pkg != null && NO_CALL_APPS.contains(pkg.trim().toLowerCase(Locale.ROOT));
    }

    // ------------------------------------------------------------------ call buttons

    private static final Pattern CALL_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:start (?:an? )?|make (?:an? )?|place (?:an? )?)?(?:voice |video |audio |phone |whatsapp |wi-?fi |hd |volte )?"
                    + "(?:call|dial|redial|voip)(?: button| now)?(?: [\\p{L}\\p{N}+ ()-]{1,40})?[^\\p{L}\\p{N}]*$|^[^\\p{L}]*phone(?: call)?[^\\p{L}]*$|"
                    + "^[^\\p{L}]*(?:कॉल करें|कॉल|அழை|appeler|llamar|anrufen|chiama|позвонить|拨打|発信)[^\\p{L}]*$");
    /** Words that hold "call" but open a list or a setting, not a call. */
    private static final Pattern NOT_A_CALL_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:calls|call log|call logs|call history|call settings|calling accounts|call me .*|called .*|"
                    + "dial ?pad|dialpad|call forwarding|call waiting|call barring|call recording.*|missed call.*)[^\\p{L}]*$");
    private static final Pattern CALL_ID = Pattern.compile(
            "(?i)(?:^|[_.:/ -])(?:call|dial|redial|voip|voicecall|videocall|audiocall|callbutton|phonecall|startcall|makecall|"
                    + "voice_call|video_call|audio_call|call_button|dial_button)(?:$|[_.: -])");
    private static final Pattern NOT_CALL_ID = Pattern.compile("(?i)(log|history|tab|list|setting|ringtone|record|filter|block|speed_?dial|fab_?dial|dialpad|dial_pad)");

    /** Does a button with these words or this view id place a call (in an app where a tap can call)? */
    static boolean callButton(String pkg, List<String> labels, String viewId) {
        if (noCallApp(pkg)) return false;
        for (String l : labels) {
            if (l == null) continue;
            String t = l.trim().replaceAll("\\s+", " ");
            if (t.isEmpty() || t.length() > 60) continue;
            if (NOT_A_CALL_LABEL.matcher(t).matches()) continue;
            if (CALL_LABEL.matcher(t).matches()) return true;
        }
        if (viewId == null) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1);
        return !id.isEmpty() && CALL_ID.matcher(id).find() && !NOT_CALL_ID.matcher(id).find();
    }

    private static final Pattern KEYPAD = Pattern.compile("^\\s*[0-9*#+]\\s*(?:[A-Za-z]{0,4}|\\+)?\\s*$");
    private static final Pattern DIALER_NAV = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:favou?rites?|recents?|recent calls|call history|call log|contacts?|keypad|dial ?pad|dialpad|"
                    + "search|search contacts|voicemail|more|more options|settings|back|navigate up|close|cancel|ok|done|menu|"
                    + "all|missed|edit|add|add contact|create new contact|new contact|delete|backspace|clear|end call|end|hang up|"
                    + "mute|speaker|hold|add call|merge|bluetooth|message|send message|text|sms|info|details|share)[^\\p{L}]*$");

    /**
     * In a real dialer, could a tap on an item with these words place a call (a favourite's tile, a recent call's row,
     * a contact)? Not the keypad's keys, the tabs and menus, a field, or the in-call screen's buttons (End call, Mute).
     */
    static boolean dialerTapMayCall(String pkg, List<String> labels, boolean editable) {
        if (editable || !dialer(pkg)) return false;
        List<String> words = new ArrayList<>();
        for (String l : labels) if (l != null && !l.trim().isEmpty()) words.add(l.trim());
        if (words.isEmpty()) return false;
        for (String w : words) if (KEYPAD.matcher(w).matches() || DIALER_NAV.matcher(w).matches()) return false;
        return true;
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

    /** Does the task ask for a call (not just mention one inside the message's words)? */
    static boolean asksCall(String task) {
        String i = instruction(task);
        return CALL_ASK.matcher(i).find() || PHONE_VERB.matcher(i).find();
    }

    /** Does the task's instruction name this contact, by name or by number? */
    static boolean namesContact(String task, String contact) {
        if (task == null || contact == null) return false;
        String said = " " + normName(instruction(task)) + " ";
        String name = normName(contact);
        if (digits(contact) == null && !name.isEmpty() && said.contains(" " + name + " ")) return true;
        String d = digits(contact);
        if (d == null) return false;
        Matcher m = Pattern.compile("\\+?\\d[\\d \\-().]{5,}\\d").matcher(task);
        while (m.find()) if (sameNumber(d, digits(m.group()))) return true;
        return false;
    }

    /** What the model is told when a call is refused in a task that doesn't ask for one (nothing was called). */
    static final String NOT_A_CALL = "BLOCKED by Maya: this task doesn't ask for a call, so Maya places no call "
            + "(nothing was called). Never tap Call, a contact's tile, a favourite or a recent call in the Phone app. "
            + "To send a message, use the Send button. If the task is missing a detail (who it goes to, an address, a "
            + "number), use ask to ask the user.";

    /**
     * How a call goes in a task. task: the user's words for this run, or null when Maya can't read them (a session
     * outside Maya): then the card asks. Returns NOT_A_CALL's line when refused, or null when the call may go to the
     * card (or to the user's Always, see {@link #alwaysCounts}).
     */
    static String callRefusal(String task) {
        if (task == null || task.trim().isEmpty()) return null;
        return asksCall(task) ? null : NOT_A_CALL;
    }

    /** May a saved Always skip the card? For a call only when the task asks for a call to that very contact. */
    static boolean alwaysCounts(Channel ch, String task, String contact) {
        if (ch != Channel.CALL) return true;
        return task != null && asksCall(task) && namesContact(task, contact);
    }

    // ------------------------------------------------------------------ who it goes to

    /** View ids that messaging apps give a conversation's title (WhatsApp, Google Messages, Signal...). */
    private static final Pattern TITLE_ID = Pattern.compile(
            "(?i)(?:^|[_/.:])(?:conversation_contact_name|contact_name|conversation_title|conversation_name|chat_title|"
                    + "chat_name|thread_title|contact_title|toolbar_title|action_bar_title|top_app_bar_title|title_view|"
                    + "name|contact_display_name|caller_name|primary_name)$");
    /** Status nodes that must never be taken as the conversation title. */
    private static final Pattern STATUS_ID = Pattern.compile(
            "(?i)(?:^|[_/.:])(?:conversation_contact_status|contact_status|conversation_status|last_seen|"
                    + "online_status|presence|status_text|tv_status|contact_online)$");
    /** Conversation chrome (not a share-picker toolbar) that means a chat is on screen. */
    private static final Pattern CONVERSATION_TITLE_ID = Pattern.compile(
            "(?i)(?:^|[_/.:])(?:conversation_contact_name|conversation_title|conversation_name|chat_title|"
                    + "chat_name|thread_title|contact_display_name|caller_name|primary_name)$");
    private static final Pattern NOT_A_NAME = Pattern.compile(
            "(?iu)^(?:online|offline|typing\u2026?|typing\\.\\.\\.|recording audio\u2026?|last seen.*|tap here for contact info|"
                    + "click here for contact info|\\d+ (?:members|participants|unread).*|chats?|messages?|calls?|status|updates|"
                    + "new message|new conversation|compose|inbox|drafts?|sent|favou?rites?|recents?|contacts?|keypad)$");
    /** Words that mean a content description is not a name completion. */
    private static final Pattern STATUS_WORDING = Pattern.compile(
            "(?iu)(?:^|[\\s,])(?:online|offline|typing\u2026?|typing\\.\\.\\.|last seen|recording audio|"
                    + "business account|tap here for contact info|click here for contact info)(?:$|[\\s,])");

    /**
     * One title node on the screen: its view id, visible text and content description.
     * The parent row is not a source of names.
     */
    static final class TitleBit {
        final String viewId, text, desc, row;

        TitleBit(String viewId, String text, String desc, String row) {
            this.viewId = viewId;
            this.text = text;
            this.desc = desc;
            this.row = row;
        }
    }

    /**
     * The visible conversation title, and an optional completion of a cut title from that same
     * node's content description.
     */
    static final class TitlePick {
        final String shown;
        final String completed;

        TitlePick(String shown, String completed) {
            this.shown = shown;
            this.completed = completed;
        }

        static TitlePick shown(String shown) {
            if (shown == null) return null;
            String s = shown.trim();
            return s.isEmpty() ? null : new TitlePick(s, null);
        }
    }

    /**
     * The one contact named by a conversation's title on the screen: (view id, text) pairs, top of the screen first.
     * null when none, or when the screen shows several (a list, a picker): then the card offers no Always.
     */
    static String titleContact(List<String[]> idText) {
        if (idText == null) return null;
        List<TitleBit> bits = new ArrayList<>();
        for (String[] it : idText) {
            if (it == null || it.length < 2) continue;
            bits.add(new TitleBit(it[0], it[1], it.length > 2 ? it[2] : null, it.length > 3 ? it[3] : null));
        }
        TitlePick p = titlePick(bits);
        return p == null ? null : p.shown;
    }

    /**
     * The conversation title as shown. Whole visible text always wins; a parent row is never a name.
     * Several different names: null (no Always).
     */
    static String titleFromBits(List<TitleBit> bits) {
        TitlePick p = titlePick(bits);
        return p == null ? null : p.shown;
    }

    /** Visible title plus an optional content-description completion of a cut name. */
    static TitlePick titlePick(List<TitleBit> bits) {
        if (bits == null) return null;
        Map<String, TitleBit> names = new LinkedHashMap<>();
        for (TitleBit it : bits) {
            if (it == null || it.viewId == null) continue;
            String raw = it.viewId.substring(it.viewId.lastIndexOf('/') + 1);
            if (STATUS_ID.matcher(raw).find()) continue;
            if (!TITLE_ID.matcher(raw).find()) continue;
            String n = cleanName(it.text);
            if (n == null) continue;
            String k = normName(n);
            if (k.isEmpty()) continue;
            if (!names.containsKey(k)) names.put(k, it);
        }
        if (names.size() != 1) return null;
        TitleBit it = names.values().iterator().next();
        String shown = cleanName(it.text);
        if (shown == null) return null;
        return new TitlePick(shown, completeCutName(it.text, it.desc));
    }

    /** A chat's own title view is on screen (not a share-picker toolbar). */
    static boolean conversationTitleOnScreen(List<TitleBit> bits) {
        if (bits == null) return false;
        for (TitleBit it : bits) {
            if (it == null || it.viewId == null) continue;
            String raw = it.viewId.substring(it.viewId.lastIndexOf('/') + 1);
            if (STATUS_ID.matcher(raw).find()) continue;
            if (!CONVERSATION_TITLE_ID.matcher(raw).find()) continue;
            if (cleanName(it.text) != null) return true;
        }
        return false;
    }

    /**
     * A content description of the same title node may complete a cut visible text: it is not cut
     * itself, begins with the visible part, and has no comma, line break or status wording.
     */
    static String completeCutName(String visible, String desc) {
        if (!cutShort(visible) || desc == null) return null;
        String vis = visiblePrefix(visible);
        if (vis.isEmpty()) return null;
        String d = desc.replace('\u00a0', ' ').trim();
        if (d.isEmpty() || cutShort(d)) return null;
        if (d.indexOf(',') >= 0 || d.indexOf('\n') >= 0 || d.indexOf('\r') >= 0) return null;
        if (STATUS_WORDING.matcher(" " + d + " ").find()) return null;
        String cleaned = cleanName(d);
        if (cleaned == null || cutShort(cleaned)) return null;
        if (cleaned.startsWith(vis)) return cleaned;
        String nv = normName(vis), nc = normName(cleaned);
        if (!nv.isEmpty() && nc.startsWith(nv)) return cleaned;
        return null;
    }

    static String cleanName(String text) {
        if (text == null) return null;
        String s = text.replaceAll("\\s+", " ").replaceAll("\\s*\\(\\d+[^)]*\\)\\s*$", "").trim();
        if (s.isEmpty() || s.length() > 80 || NOT_A_NAME.matcher(s).matches()) return null;
        return s;
    }

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

    /** The email addresses in a mail's To field (its texts and chips), each once, in order. */
    static List<String> mailRecipients(List<String> toTexts) {
        List<String> out = new ArrayList<>();
        for (String t : toTexts) {
            if (t == null) continue;
            Matcher m = EMAIL.matcher(t);
            while (m.find()) {
                String e = m.group().toLowerCase(Locale.ROOT);
                if (!out.contains(e)) out.add(e);
            }
        }
        return out;
    }

    private static final Pattern MAIL_TO_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:to|to_field|to_content|to_edit|recipient[a-z0-9_]*|peoplekit[a-z0-9_]*|cc|bcc)(?:$|[_.:/-])");
    private static final Pattern MAIL_TO_LABEL = Pattern.compile("(?iu)^\\s*(?:to|recipient|recipients|cc|bcc|email address)\\s*$");
    private static final Pattern MAIL_BODY_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:body|message|compose|compose_body|email_body|message_body|editor|input_text|content)(?:$|[_.:/-])");

    /**
     * What a field on a mail compose screen is: "recipient", "subject", "body" or "" when it is something else.
     * View ids and hints only; words typed in the field never decide this.
     */
    static String mailFieldKind(String viewId, String hint, String desc) {
        String raw = viewId == null ? "" : viewId.trim();
        int slash = raw.lastIndexOf('/');
        String id = (slash >= 0 ? raw.substring(slash + 1) : raw).toLowerCase(Locale.ROOT);
        String h = hint == null ? "" : hint.trim().toLowerCase(Locale.ROOT);
        String d = desc == null ? "" : desc.trim().toLowerCase(Locale.ROOT);
        if (MAIL_TO_ID.matcher(id).find() || MAIL_TO_LABEL.matcher(h).matches() || MAIL_TO_LABEL.matcher(d).matches()) {
            return "recipient";
        }
        String blob = id + " " + h + " " + d;
        if (blob.contains("subject") || blob.contains("विषय") || blob.contains("பொருள்")) return "subject";
        if (MAIL_BODY_ID.matcher(id).find() || h.contains("compose") || h.contains("body") || h.contains("message")
                || d.contains("body") || d.contains("message")) return "body";
        return "";
    }

    /** One mail compose screen: its recipients, whether they could be read, its subject and its body. */
    static final class MailDraft {
        final List<String> recipients;
        final boolean recipientUnreadable;
        final String subject, body;

        MailDraft(List<String> recipients, String subject, String body) {
            this.recipients = recipients == null ? new ArrayList<String>() : new ArrayList<>(recipients);
            this.recipientUnreadable = this.recipients.isEmpty();
            this.subject = cleanField(subject);
            this.body = cleanField(body);
        }

        /** All recipients, in order, separated by a comma; null when none could be read. */
        String recipientText() {
            if (recipientUnreadable) return null;
            StringBuilder b = new StringBuilder();
            for (String r : recipients) {
                if (r == null || r.trim().isEmpty()) continue;
                if (b.length() > 0) b.append(", ");
                b.append(r.trim());
            }
            return b.length() == 0 ? null : b.toString();
        }

        /** The contact title for the card: the one address or all of them (null when unreadable). */
        String who() {
            return recipientText();
        }

        /** Never an Always for several or unreadable recipients. */
        boolean vague() {
            return recipientUnreadable || recipients.size() != 1 || SendRules.vague(recipientText());
        }

        /** Same mail: the same recipients, subject and body. */
        String key() {
            return (recipientUnreadable ? "?" : String.valueOf(recipientText())) + "\n" + subject + "\n" + body;
        }
    }

    static MailDraft mailDraft(List<String> toTexts, List<String> subjectTexts, List<String> bodyTexts) {
        return new MailDraft(mailRecipients(toTexts), joinField(subjectTexts), joinField(bodyTexts));
    }

    private static String joinField(List<String> texts) {
        StringBuilder b = new StringBuilder();
        if (texts == null) return "";
        for (String t : texts) {
            String s = cleanField(t);
            if (s.isEmpty()) continue;
            if (b.length() > 0) b.append('\n');
            b.append(s);
        }
        return b.toString();
    }

    private static String cleanField(String s) {
        return s == null ? "" : s.trim();
    }

    /** A dialer item's own words that name one contact or a number (a favourite's tile: "big friend"), or null. */
    static String dialerContact(List<String> labels) {
        for (String l : labels) {
            String n = cleanName(l);
            if (n != null && !DIALER_NAV.matcher(n).matches() && !CALL_LABEL.matcher(n).matches()) return n;
        }
        return null;
    }

    private static final Pattern GROUPISH = Pattern.compile(
            "(?iu)(?:^|\\s)(?:everyone|everybody|all|group|team|family|friends|contacts|people|someone|somebody|anyone|"
                    + "broadcast|broadcast list)(?:$|\\s)|,|;|\\s&\\s|\\sand\\s");

    /** Several people, a group, a broadcast list: no Always. */
    static boolean groupish(String contact) {
        if (contact == null) return false;
        String c = contact.trim();
        return !c.isEmpty() && GROUPISH.matcher(c).find();
    }

    /** A name WhatsApp (or Maya's old 40-char cut) shortened with "…" or "...". */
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

    /**
     * Prefer the uncut string. Maya itself must not cut a title; if one candidate is shortened
     * and the other is whole, keep the whole one.
     */
    static String preferUncut(String a, String b) {
        String ca = cleanName(a), cb = cleanName(b);
        boolean aCut = cutShort(a), bCut = cutShort(b);
        if (ca == null && cb == null) return null;
        if (ca == null) return cb;
        if (cb == null) return ca;
        if (aCut && !bCut) return cb;
        if (bCut && !aCut) return ca;
        return cb.length() > ca.length() ? cb : ca;
    }

    /** A recipient Maya can't hold an Always for: none, several, a group or list word, a name cut short. */
    static boolean vague(String contact) {
        if (contact == null) return true;
        String c = contact.trim();
        if (c.isEmpty() || cutShort(c)) return true;
        return groupish(c);
    }

    // ------------------------------------------------------------------ names and numbers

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

    /** Two numbers are the same when one ends with the other's last 10 digits (a country code or a 0 in front). */
    static boolean sameNumber(String a, String b) {
        if (a == null || b == null) return false;
        String x = a.length() > 10 ? a.substring(a.length() - 10) : a, y = b.length() > 10 ? b.substring(b.length() - 10) : b;
        return x.equals(y);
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
     * "v1 TAB channel TAB choice TAB key TAB name", fields URL-encoded.
     */
    static final class Store {
        private final File file;

        Store(File file) {
            this.file = file;
        }

        static final class Rule {
            final Channel channel;
            final Choice choice;
            final String key, name;

            Rule(Channel channel, Choice choice, String key, String name) {
                this.channel = channel;
                this.choice = choice;
                this.key = key;
                this.name = name;
            }
        }

        synchronized List<Rule> all() {
            List<Rule> out = new ArrayList<>();
            if (!file.exists()) return out;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split("\t", -1);
                    if (f.length != 5 || !"v1".equals(f[0])) continue;
                    try {
                        out.add(new Rule(Channel.valueOf(f[1]), Choice.valueOf(f[2]), dec(f[3]), dec(f[4])));
                    } catch (Exception ignored) { // a broken line is dropped, not guessed
                    }
                }
            } catch (Exception ignored) {
            }
            return out;
        }

        /** The saved answer for this contact on this channel, or null. Any Never of the key wins. */
        synchronized Choice get(Channel ch, String contact) {
            if (vague(contact)) return null;
            String k = key(contact);
            Choice found = null;
            for (Rule r : all()) {
                if (r.channel != ch || !r.key.equals(k)) continue;
                if (r.choice == Choice.NEVER) return Choice.NEVER;
                found = r.choice;
            }
            return found;
        }

        /**
         * A saved Always for a number counts if any Always of that key matches the full
         * international number, and no Never exists for the key. Names use the key.
         */
        synchronized boolean alwaysApplies(Channel ch, String contact, ContactNames.NumberNorm numbers,
                                           String region) {
            if (vague(contact) || neverApplies(ch, contact)) return false;
            String k = key(contact);
            ContactNames.NumberNorm n = numbers == null ? ContactNames.PLUS_ONLY : numbers;
            for (Rule r : all()) {
                if (r.channel != ch || r.choice != Choice.ALWAYS || !r.key.equals(k)) continue;
                if (digits(contact) == null && digits(r.name) == null) return true;
                String a = n.toE164(r.name, region);
                String b = n.toE164(contact, region);
                if (a != null && a.equals(b)) return true;
            }
            return false;
        }

        synchronized boolean neverApplies(Channel ch, String contact) {
            return get(ch, contact) == Choice.NEVER;
        }

        /** Keeps an answer for this one contact and channel (a vague recipient is never kept). */
        synchronized boolean put(Channel ch, String contact, Choice choice) {
            if (vague(contact)) return false;
            String k = key(contact);
            List<Rule> rules = all();
            List<Rule> keep = new ArrayList<>();
            keep.add(new Rule(ch, choice, k, contact.trim()));
            for (Rule r : rules) if (!(r.channel == ch && r.key.equals(k))) keep.add(r);
            save(keep);
            return true;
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
                    w.write("v1\t" + r.channel.name() + "\t" + r.choice.name() + "\t" + enc(r.key) + "\t" + enc(r.name) + "\n");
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

    // ------------------------------------------------------------------ the card's answers

    static final String THIS_TIME = "This time", ALWAYS = "Always", NEVER = "Never", DONT = "Don't";

    /** The card's answers: three for a named contact, two (no Always) for a vague one. */
    static List<String> options(boolean vague) {
        List<String> o = new ArrayList<>();
        o.add(THIS_TIME);
        if (vague) o.add(DONT);
        else {
            o.add(ALWAYS);
            o.add(NEVER);
        }
        return o;
    }

    /** The answer picked on the question card ("ANSWER: “Always”"), or null when typed, skipped or not answered. */
    static String picked(String cardAnswer) {
        if (cardAnswer == null || !cardAnswer.startsWith("ANSWER: \u201c")) return null;
        String a = cardAnswer.substring("ANSWER: \u201c".length());
        int end = a.indexOf('\u201d');
        return end < 0 ? null : a.substring(0, end);
    }
}
