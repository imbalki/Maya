package app.maya;

import java.util.List;
import java.util.regex.Pattern;

/**
 * SMS and WhatsApp send detection (S2). Tools.mayaGate, Enter, coordinates, do_steps and saved
 * routines call this; the last phone press stays in Tools. In those apps the control beside a filled
 * message box is Send, including a blank label or one that still reads as a voice-message button.
 */
final class ComposerSend {
    private ComposerSend() {
    }

    private static final Pattern SEND_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:send|send_button|sendbutton|btn_send|input_send|conversation_send|"
                    + "fab_send|ime_send|send_btn|action_send)(?:$|[_.:/-])");

    /** Morphing mic/send controls: a voice label while the box holds text is Send. */
    private static final Pattern VOICE_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:(?:hold|tap|press(?: and hold)?) to )?(?:record(?: a)?(?: an)? voice message|"
                    + "hold to record(?: audio)?|voice message|voice note|record audio|record|mic|microphone|dictate|"
                    + "आवाज़ संदेश|आवाज संदेश|वॉइस मैसेज|वॉइस संदेश|रिकॉर्ड|"
                    + "குரல் செய்தி|குரல் செய்தியைப் பதிவு|பதிவு)[^\\p{L}]*$");

    private static final Pattern VOICE_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:voice|mic|microphone|record|ptt|voice_note|voicenote|"
                    + "voice_btn|entry_action)(?:$|[_.:/-])");

    private static final Pattern SHARE_TITLE = Pattern.compile(
            "(?iu)^(?:send to|share(?: with)?|forward(?: to)?|select conversation|choose recipient|"
                    + "भेजें|साझा करें(?: के साथ)?|अग्रेषित(?: करें)?|"
                    + "பகிர்(?:வும்)?|அனுப்பு(?:வும்)?)(?:\\u2026|\\.\\.\\.)?$");

    /** Control words that may go in the task record. Exact control words only, no digits around them. */
    private static final Pattern CONTROL_LABEL = Pattern.compile(
            "(?iu)^(?:send|share|forward|ok|okay|done|next|enter|ime|"
                    + "(?:(?:hold|tap|press(?: and hold)?) to )?(?:record(?: a)?(?: an)? voice message|"
                    + "hold to record(?: audio)?|voice message|voice note|record audio|record|mic|microphone|dictate|"
                    + "आवाज़ संदेश|आवाज संदेश|वॉइस मैसेज|वॉइस संदेश|रिकॉर्ड|"
                    + "குரல் செய்தி|குரல் செய்தியைப் பதிவு|பதிவு)|"
                    + "भेजें|साझा करें|अग्रेषित|பகிர்|அனுப்பு)$");

    private static final Pattern LIST_CLASS = Pattern.compile(
            "(?i)(?:RecyclerView|ListView|GridView|ScrollView|AbsListView|AdapterView|LazyColumn)$");

    private static final Pattern TAB_CLASS = Pattern.compile(
            "(?i)(?:^|[.$])(?:Tab|TabView|TabWidget|TabItem|TabBar)$");

    private static final ThreadLocal<String> LAST_BUTTON = new ThreadLocal<>();

    /** Window title of a share or picker where one tap sends. Whole title only; never a conversation title. */
    static boolean sharePicker(String windowTitle) {
        return sharePicker(windowTitle, false);
    }

    static boolean sharePicker(String realWindowTitle, boolean conversationTitleOnScreen) {
        if (conversationTitleOnScreen) return false;
        if (realWindowTitle == null) return false;
        String t = realWindowTitle.trim();
        return !t.isEmpty() && t.length() <= 60 && SHARE_TITLE.matcher(t).matches();
    }

    static boolean isListClass(String className) {
        return className != null && LIST_CLASS.matcher(className.trim()).find();
    }

    static boolean isTab(String className, String roleDescription) {
        if (roleDescription != null && roleDescription.trim().equalsIgnoreCase("tab")) return true;
        return className != null && TAB_CLASS.matcher(className.trim()).find();
    }

    /** On a picker only these stay silent: editable fields, the list container itself, tabs, and exact nav words outside a list. */
    static boolean pickerControlAsks(java.util.List<String> labels, String viewId, boolean editable,
                                     boolean scrollable) {
        if (editable) return false;
        if (scrollable && labelsEmpty(labels)) return false;
        return ApprovalRules.unclearOnSharePicker(labels, viewId);
    }

    static boolean pickerControlAsks(java.util.List<String> labels, String viewId, boolean editable,
                                     boolean scrollable, boolean clickable, boolean inList,
                                     String className, String roleDescription) {
        if (editable) return false;
        if (inList) return true;
        if (scrollable && !clickable && isListClass(className)) return false;
        return ApprovalRules.unclearOnSharePicker(labels, viewId, inList, isTab(className, roleDescription));
    }

    private static boolean labelsEmpty(List<String> labels) {
        if (labels == null) return true;
        for (String l : labels) {
            if (l != null && !l.trim().isEmpty()) return false;
        }
        return true;
    }

    static boolean sendId(String viewId) {
        return viewId != null && !viewId.isEmpty() && SEND_ID.matcher(viewId).find();
    }

    static boolean voiceHolding(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                if (l != null && VOICE_LABEL.matcher(l.trim()).matches()) return true;
            }
        }
        return viewId != null && VOICE_ID.matcher(viewId).find();
    }

    /**
     * SMS or WhatsApp: this control sends. Mail is not this (Enter adds a line).
     * sharePicker: a share or contact-picker screen of these apps, where one tap can send.
     */
    static boolean isSend(SendRules.Channel ch, boolean enter, boolean guardSends, boolean sendLike,
                          List<String> labels, String viewId, boolean besideFilled, boolean sharePicker) {
        if (ch != SendRules.Channel.SMS && ch != SendRules.Channel.WHATSAPP) return false;
        if (enter) return true;
        if (guardSends || sendLike) return true;
        if (sendId(viewId)) return true;
        if (sharePicker && ApprovalRules.unclearOnSharePicker(labels, viewId)) return true;
        if (besideFilled && ApprovalRules.unclearSendBesideFilled(labels, viewId)) return true;
        return false;
    }

    static boolean isSend(SendRules.Channel ch, boolean enter, boolean guardSends, boolean sendLike,
                          List<String> labels, String viewId, boolean besideFilled, boolean sharePicker,
                          boolean editable, boolean scrollable, boolean clickable, boolean inList,
                          String className, String roleDescription) {
        if (ch != SendRules.Channel.SMS && ch != SendRules.Channel.WHATSAPP) return false;
        if (enter) return true;
        if (guardSends || sendLike) return true;
        if (sendId(viewId)) return true;
        if (sharePicker && pickerControlAsks(labels, viewId, editable, scrollable, clickable, inList,
                className, roleDescription)) {
            return true;
        }
        if (besideFilled && ApprovalRules.unclearSendBesideFilled(labels, viewId)) return true;
        return false;
    }

    /**
     * What the button said before the tap, for the task record. Never the message, a name or a number.
     */
    static String logButton(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                String s = safeLabel(l);
                if (s != null) return s;
            }
        }
        if (viewId == null || viewId.isEmpty()) return "unlabeled";
        String id = viewId.substring(viewId.lastIndexOf('/') + 1).replace('_', ' ').trim();
        String s = safeLabel(id);
        return s == null ? "unlabeled" : s;
    }

    static void note(List<String> labels, String viewId) {
        LAST_BUTTON.set(logButton(labels, viewId));
    }

    static String take() {
        String s = LAST_BUTTON.get();
        LAST_BUTTON.remove();
        return s;
    }

    static String peek() {
        return LAST_BUTTON.get();
    }

    /**
     * A control label for the task record: short, no digits that look like a number, no mail, no @.
     * Null when it looks like message text or a name.
     */
    static String safeLabel(String raw) {
        if (raw == null) return null;
        String s = raw.trim().replaceAll("\\s+", " ");
        if (s.isEmpty() || s.length() > 40) return null;
        if (s.indexOf('@') >= 0) return null;
        if (s.split(" ").length > 8) return null;
        if (CONTROL_LABEL.matcher(s).matches()) return s;
        if (glyph(s)) return s;
        return null;
    }

    /** A short icon with no letter and no digit, such as →. */
    static boolean glyph(String s) {
        if (s == null || s.isEmpty() || s.length() > 2) return false;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.isLetter(cp) || Character.isDigit(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }
}
