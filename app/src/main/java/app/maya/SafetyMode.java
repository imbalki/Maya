package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maya's kept safety checks (S3): paying, deleting and public posts, plus phone-command refusals. The old
 * "Fewer checks while testing" switch is gone: its saved value is never read and has no effect.
 *
 * S1 additions (pure Java, covered by JVM tests):
 *  - Every phone command asks (no Always answer); commands that touch the screen, Maya itself (app.maya and its
 *    build variants), calls or message sending are refused.
 *  - Swipe / drag sampling and slide-to-pay / slide-to-delete detection.
 *  - Browser kept-check rules so paying and deleting always ask even on allow-listed sites.
 *  - Hindi and Tamil safety words (native script + Latin transliteration), marked for fluent-speaker review.
 *
 * S3: public posts (social post, story, status, comment, review) always ask, including in the browser.
 */
final class SafetyMode {
    private SafetyMode() {
    }

    // ------------------------------------------------------------------ the kept kinds of tap

    /** Which kept check a tap's own words call for. */
    enum Kept { DELETE, PAY, PUBLIC_POST, UNSEEN }

    private static final String ACTION_PREFIX =
            "(?:(?:proceed|continue|go|slide|swipe|drag|pull|tap|click|hold|press)"
                    + "(?:\\s+(?:right|left|up|down|here|across|the\\s+slider|slider|button|bar|handle))?\\s+to\\s+)?";

    // TODO(fluent-speaker-check): Hindi & Tamil delete/uninstall/clear words (native script + Latin transliteration).
    // Verify wording and false positives with fluent Hindi and Tamil speakers before release.
    private static final Pattern DELETE_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*" + ACTION_PREFIX + "(?:delete|delete forever|delete permanently|delete all|delete app|delete files?|delete folder|"
                    + "delete repository|delete this repository|delete account|delete chat|delete note|uninstall|uninstall app|"
                    + "uninstall updates|remove app|remove repository|erase|erase all data|wipe|wipe data|empty (?:the )?(?:trash|bin)|"
                    + "move to (?:the )?(?:trash|bin)|clear (?:storage|data|all data|app data)|factory (?:data )?reset|"
                    + "supprimer|löschen|eliminar|elimina|削除|삭제|删除|desinstalar|désinstaller|deinstallieren|"
                    // Hindi (Devanagari)
                    + "हटाएं|हटाएँ|हटाओ|हटा दें|डिलीट|डिलीट करें|डिलीट करो|मिटाएं|मिटाएँ|मिटाओ|"
                    + "अनइंस्टॉल|अनइंस्टॉल करें|डेटा साफ़ करें|स्टोरेज साफ़ करें|ट्रैश में ले जाएं|रद्दी में डालें|"
                    // Hindi (Latin transliteration)
                    + "hatao|hatayein|hataen|hata do|hata den|delete karo|delete karein|"
                    + "mitao|mitayein|mitaen|mita do|uninstall karo|uninstall karein|data saaf karo|storage saaf karo|"
                    // Tamil (native script)
                    + "நீக்கு|நீக்கவும்|நீக்குக|அழி|அழிக்கவும்|அழிக்க|முழுமையாக நீக்கு|நிரந்தரமாக நீக்கு|"
                    + "நிறுவல் நீக்கு|நிறுவல் நீக்கவும்|தரவை அழி|குப்பைத் தொட்டிக்கு நகர்த்து|"
                    // Tamil (Latin transliteration)
                    + "neekku|neekkavum|neekka|azhi|azhikkavum|azhikka|niruval neekku|tharavai azhi|"
                    + "delete pannu|delete seyyavum|uninstall pannu|uninstall seyyavum"
                    + ")(?![\\p{L}\\p{M}])(?:\\s+[^\\s]+){0,3}[^\\p{L}\\p{M}]*$");
    /** A dialer's key that takes back a digit (Delete, Backspace): nothing is deleted there. */
    private static final Pattern BACKSPACE = Pattern.compile("(?iu)^[^\\p{L}]*(?:delete|backspace|delete digit|erase)[^\\p{L}]*$");

    // TODO(fluent-speaker-check): Hindi & Tamil pay/buy/transfer/place-order words (native script + Latin transliteration),
    // plus continue-to-payment, confirm booking/ride, complete purchase, slide to confirm.
    // Verify wording and false positives with fluent Hindi and Tamil speakers before release.
    private static final Pattern PAY_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}\\d\u20b9]*" + ACTION_PREFIX + "(?:"
                    + "pay|pay now|pay securely|pay bill|pay via upi|pay with upi|pay using upi|make payment|"
                    + "confirm payment|confirm and pay|confirm & pay|complete payment|send money|transfer money|"
                    + "buy|buy now|purchase|complete purchase|place (?:your )?order|order now|confirm (?:order|purchase|booking|ride)|"
                    + "proceed to buy|proceed to payment|continue to payment|slide to confirm|swipe to confirm|"
                    + "subscribe|start (?:free )?trial|donate|recharge now|"
                    // Hindi (Devanagari)
                    + "भुगतान|भुगतान करें|भुगतान करो|अभी भुगतान करें|पे करें|पेमेंट करें|पेमेंट करो|पैसे भेजें|रुपये भेजें|ट्रांसफर करें|ट्रांसफर करो|"
                    + "खरीदें|अभी खरीदें|खरीदना|ऑर्डर करें|आर्डर करें|ऑर्डर दें|ऑर्डर प्लेस करें|"
                    + "भुगतान पर जारी रखें|भुगतान के लिए जारी रखें|भुगतान के लिए आगे बढ़ें|"
                    + "बुकिंग की पुष्टि करें|राइड की पुष्टि करें|खरीद पूरी करें|"
                    + "खींचकर पुष्टि करें|स्लाइड करके पुष्टि करें|"
                    // Hindi (Latin transliteration)
                    + "bhugtan|bhugtan karein|bhugtan karo|bhugtaan|paise bhejo|paise bhejein|paise bhejna|rupaye bhejo|"
                    + "khareedo|khareedein|kharido|kharidein|kharidna|order karo|order karein|order place karo|"
                    + "payment karo|payment karein|pay karo|pay karein|"
                    // Tamil (native script)
                    + "பணம் செலுத்து|பணம் செலுத்துக|பணம் செலுத்தவும்|செலுத்து|செலுத்துக|செலுத்தவும்|"
                    + "பணம் அனுப்பு|பணம் அனுப்பவும்|வாங்கு|வாங்கவும்|இப்போதே வாங்கு|"
                    + "ஆர்டர் செய்|ஆர்டர் செய்யவும்|ஆர்டர் இடு|ஆர்டர் உறுதி|"
                    + "கட்டணத்திற்கு தொடரவும்|செலுத்த தொடரவும்|முன்பதிவை உறுதி|சவாரியை உறுதி|"
                    + "வாங்குதலை முடிக்க|உறுதிப்படுத்த ஸ்லைடு|"
                    // Tamil (Latin transliteration)
                    + "panam seluthu|panam seluththu|seluthu|seluththu|seluthavum|"
                    + "panam anuppu|panam anuppavum|vaangu|vaangavum|vangu|"
                    + "order podu|order sei|order seiyavum|order seiyungal"
                    + ")(?![\\p{L}\\p{M}])(?:\\s+[^\\s]+){0,3}[^\\p{L}\\p{M}]*$");
    private static final Pattern RUPEES = Pattern.compile("(?iu)(?:\u20b9|(?<![\\p{L}])(?:rs\\.?|inr)(?![\\p{L}]))\\s*\\d");
    private static final Pattern UPI_PIN = Pattern.compile("(?iu)(?<![\\p{L}])(?:upi[\\s-]*pin|mpin)(?![\\p{L}])");

    /**
     * Slide / swipe / drag controls whose action is sensitive (e.g. "Slide to pay", "Swipe right to buy",
     * "Drag to delete", "Slide to send", "Slide to confirm order"). Ordinary swipe labels such as
     * "Swipe to refresh", "Swipe left to archive" or "Drag to reorder" do NOT match.
     */
    // TODO(fluent-speaker-check): includes Hindi & Tamil equivalents; verify with fluent speakers before release.
    private static final Pattern SLIDE_ACTION = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:slide|swipe|drag|pull)"
                    + "(?:\\s+(?:right|left|up|down|here|across|the\\s+slider|slider|button|bar|handle))?"
                    + "\\s+(?:to|and)\\s+"
                    + "(?:pay|buy|purchase|order|place\\s+(?:your\\s+)?order|checkout|check\\s+out|send|transfer|donate|"
                    + "subscribe|delete|remove|erase|uninstall|wipe|call|dial|confirm(?:\\s+(?:order|payment|purchase|transfer))?|"
                    + "authorize|authorise|complete\\s+payment|"
                    + "भुगतान|पे\\s+करें|खरीदें|ऑर्डर|भेजें|हटाएं|हटाएँ|डिलीट|कॉल|"
                    + "பணம்\\s+செலுத்து|செலுத்து|வாங்கு|ஆர்டர்|அனுப்பு|நீக்கு|அழி|அழை|"
                    + "bhugtan|khareedo|kharido|paise\\s+bhejo|bhejo|hatao|mitao|"
                    + "panam\\s+seluthu|seluthu|vaangu|vangu|anuppu|neekku|azhi|"
                    + "post|publish|tweet)(?![\\p{L}\\p{M}])");

    // TODO(fluent-speaker-check): Hindi & Tamil public-post / story / comment / review words.
    // Verify wording and false positives with fluent Hindi and Tamil speakers before release.
    private static final Pattern PUBLIC_POST_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*" + ACTION_PREFIX + "(?:"
                    + "post|post now|post update|publish|publish now|tweet|retweet|"
                    + "add to (?:your )?story|share to story|share story|your story|"
                    + "my status|post (?:a )?status|add status|share status|"
                    + "post comment|leave a comment|add a comment|post (?:a )?review|"
                    + "leave a review|write a review|publish review|"
                    // Hindi (Devanagari)
                    + "पोस्ट|पोस्ट करें|पोस्ट करो|पब्लिश|ट्वीट|स्टोरी|"
                    + "कमेंट करें|टिप्पणी करें|समीक्षा लिखें|रिव्यू लिखें|"
                    // Hindi (Latin)
                    + "post karo|post karein|publish karo|tweet karo|story daalo|story dalo|"
                    + "comment karo|review likho|review do|"
                    // Tamil (native)
                    + "போஸ்ட்|பதிவிடு|பதிவிடவும்|கதை|கருத்து|விமர்சனம்|"
                    // Tamil (Latin)
                    + "post pannu|post seyyavum|story podu|comment podu|review ezhuthu"
                    + ")(?![\\p{L}\\p{M}])(?:\\s+[^\\s]+){0,3}[^\\p{L}\\p{M}]*$");

    private static List<String> words(List<String> labels, int max) {
        List<String> out = new ArrayList<>();
        if (labels == null) return out;
        for (String l : labels) {
            if (l == null) continue;
            String s = l.trim().replaceAll("\\s+", " ");
            if (!s.isEmpty() && s.length() <= max) out.add(s);
        }
        return out;
    }

    /** Does a button with these words delete something (a file, a note, an app, its data)? */
    static boolean deleteTap(List<String> labels, String pkg) {
        List<String> w = words(labels, 40);
        if (SendRules.dialer(pkg)) {
            boolean allBack = !w.isEmpty();
            for (String s : w) allBack &= BACKSPACE.matcher(s).matches();
            if (allBack) return false;
        }
        for (String s : w) if (DELETE_LABEL.matcher(s).matches()) return true;
        return false;
    }

    /** Does a button with these words publish a public post, story, status, comment or review? */
    static boolean publicPostTap(List<String> labels) {
        for (String s : words(labels, 60)) {
            if (PUBLIC_POST_LABEL.matcher(s).matches()) return true;
        }
        return false;
    }

    /**
     * Maya never pays. After the person answers the hands-on question, this is what the agent hears.
     * "That's not paying" (a wrong match) goes another way; every other answer, skip or timeout stops
     * without Maya pressing, swiping, typing a PIN or submitting.
     */
    static String payStopped(String questionAnswer) {
        String a = questionAnswer == null ? "" : questionAnswer.toLowerCase(Locale.ROOT);
        if (a.contains("not paying")) {
            return "BLOCKED by Maya's safety rule: that step is not a payment. Maya did not press it. Go another way.";
        }
        return "STOPPED: Maya never pays. You pay in the store app. Maya did not press, swipe, type a PIN or submit. "
                + "Call read_screen before going on.";
    }

    /** After the unseen card: Maya never presses. The person taps, then Maya carries on. */
    static String unseenStopped() {
        return "STOPPED: Maya can't read what is here. Please tap it yourself, then Maya carries on. "
                + "Call read_screen before going on.";
    }

    /** Does a button with these words pay, buy or place an order? */
    static boolean payTap(List<String> labels) {
        for (String s : words(labels, 60)) {
            if (PAY_LABEL.matcher(s).matches() || UPI_PIN.matcher(s).find()) return true;
            if (s.length() <= 40 && RUPEES.matcher(s).find()) return true; // "₹ 1,299", "Pay Rs 250"
        }
        return false;
    }

    /** Does a slider / draggable bar with these labels perform a sensitive action? */
    static boolean slideAction(List<String> labels) {
        for (String s : words(labels, 60)) {
            if (SLIDE_ACTION.matcher(s).find()) return true;
        }
        return false;
    }

    /**
     * A real slider / SeekBar, not an ordinary scrollable list. Range, class or id counts even when the control is
     * also marked scrollable; a list has no range and no slider class/id.
     */
    static boolean sliderNode(boolean hasRange, String className, String viewId) {
        if (hasRange) return true;
        String cls = className == null ? "" : className.toLowerCase(Locale.ROOT);
        if (cls.contains("seekbar") || cls.contains("slider") || cls.contains("swipebutton")) return true;
        if (viewId == null) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return id.matches(".*(?:slider|slide_to|swipe_to|seekbar|drag_thumb).*");
    }

    /** Which kept check a tap's words call for (pay first), or null. */
    static Kept keptTap(List<String> labels, String pkg) {
        if (payTap(labels)) return Kept.PAY;
        if (deleteTap(labels, pkg)) return Kept.DELETE;
        if (publicPostTap(labels)) return Kept.PUBLIC_POST;
        return null;
    }

    /**
     * Sample points along a swipe/drag path from (x1, y1) to (x2, y2), always including both endpoints and intermediate
     * points about every 80 px (capped at 12 segments) so a slider or button crossed mid-swipe is checked too.
     */
    static int[][] sampleLine(int x1, int y1, int x2, int y2) {
        double dist = Math.hypot(x2 - x1, y2 - y1);
        int segments = dist <= 1.0 ? 0 : Math.max(2, Math.min(12, (int) Math.ceil(dist / 80.0)));
        if (segments == 0) return new int[][]{{x1, y1}};
        int[][] out = new int[segments + 1][2];
        for (int i = 0; i <= segments; i++) {
            out[i][0] = Math.round(x1 + (x2 - x1) * (i / (float) segments));
            out[i][1] = Math.round(y1 + (y2 - y1) * (i / (float) segments));
        }
        return out;
    }

    // ------------------------------------------------------------------ phone shell commands (S1)

    private static final Pattern SHELL_DELETE = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`$])(?:sudo\\s+)?(?:rm|rmdir|unlink|shred|truncate)(?:\\s|$)|"
                    + "(?:^|[\\s;&|(])find\\s[^;&|]*\\s-delete\\b|"
                    + "(?:^|[\\s;&|(])(?:pm|cmd\\s+package)\\s+(?:uninstall|clear)\\b|"
                    + "(?:^|[\\s;&|(])gh\\s+repo\\s+delete\\b|"
                    + "(?:^|[\\s;&|(])git\\s+(?:-C\\s+\\S+\\s+)?(?:clean\\b|rm\\b|reset\\b[^;&|]*--hard\\b|"
                    + "branch\\b[^;&|]*\\s(?:-D|-d|--delete)\\b|push\\b[^;&|]*\\s(?:-f|--force|--force-with-lease|--delete)\\b)");

    private static final Pattern SHELL_SCREEN = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`])(?:/system/bin/)?(?:input|sendevent|monkey|uiautomator)(?:\\s|$)|"
                    + "\\bcmd\\s+input\\b|enabled_accessibility_services|accessibility_enabled");

    private static final Pattern SHELL_CALL = Pattern.compile(
            "(?i)android\\.intent\\.action\\.CALL(?:_PRIVILEGED|_EMERGENCY)?|"
                    + "android\\.intent\\.action\\.DIAL|"
                    + "\\b(?:cmd\\s+telecom|telecom\\s+call|service\\s+call\\s+(?:phone|telecom))\\b|"
                    + "(?:\\bam\\s+start|\\bcmd\\s+activity\\s+start-activity)[^;&|\\n]*\\btel:");

    private static final Pattern SHELL_SEND = Pattern.compile(
            "(?i)\\b(?:service\\s+call\\s+isms|cmd\\s+isms)\\b|"
                    + "\\bcontent\\s+insert\\b[^;&|\\n]*\\bcontent://(?:sms|mms)\\b|"
                    + "android\\.intent\\.action\\.(?:SENDTO|SEND_MULTIPLE)\\b|"
                    + "(?:\\bam\\s+start|\\bcmd\\s+activity\\s+start-activity|\\bam\\s+broadcast)[^;&|\\n]*"
                    + "(?:android\\.intent\\.action\\.SEND\\b|\\b(?:smsto|sms|mmsto|mms|mailto):|whatsapp://send|wa\\.me/|"
                    + "com\\.whatsapp(?:\\.w4b)?\\b|com\\.google\\.android\\.apps\\.messaging\\b|com\\.android\\.mms\\b|"
                    + "com\\.google\\.android\\.gm\\b)|"
                    + "\\bam\\s+broadcast\\b[^;&|\\n]*(?:SMS_SENT|SEND_SMS|SENDTO)");

    private static final Pattern SHELL_SELF_VARIANTS = Pattern.compile(
            "(?i)(?<![\\w.])app\\.maya(?:\\.(?:assistant|debug|release|github|fdroid|beta|dev|test|staging|foss|nightly|canary))*"
                    + "(?!\\.apk(?![\\w.]))(?![\\w.-])");

    /** Does a phone-shell command delete files, folders, code or an app (rm, git clean, git reset --hard, pm uninstall)? */
    static boolean deleteCommand(String cmd) {
        return cmd != null && !cmd.trim().isEmpty() && SHELL_DELETE.matcher(cmd).find();
    }

    /** Every phone shell command asks (no Always answer). */
    static boolean shellAlwaysAsks() {
        return true;
    }

    /**
     * Checks a phone-shell command before asking the user. Returns a refusal message if it must be refused outright,
     * or null if it may be shown on an approval card (with no Always answer). selfPkg: Maya's own package name
     * (usually "app.maya"); null defaults to "app.maya". Quotes and backslashes are also compared on a stripped copy,
     * so {@code 'input'} and {@code in""put} still match. A command that hides what it runs is refused in plain words.
     */
    static String shellRefusal(String cmd, String selfPkg) {
        if (cmd == null || cmd.trim().isEmpty()) return "Give the command.";
        String plain = stripQuotesAndSlashes(cmd);
        if (hidesWhatItRuns(cmd) || hidesWhatItRuns(plain)) {
            return HIDDEN_COMMAND_CARD;
        }
        if (SHELL_SCREEN.matcher(cmd).find() || SHELL_SCREEN.matcher(plain).find()) {
            return "BLOCKED: phone commands cannot touch the screen or accessibility settings.";
        }
        if (targetsSelf(cmd, selfPkg) || targetsSelf(plain, selfPkg)) {
            return "BLOCKED: phone commands cannot stop, disable, uninstall, clear or modify Maya itself.";
        }
        if (SHELL_CALL.matcher(cmd).find() || SHELL_CALL.matcher(plain).find()) {
            return "BLOCKED: phone commands cannot place or dial phone calls.";
        }
        if (SHELL_SEND.matcher(cmd).find() || SHELL_SEND.matcher(plain).find()) {
            return "BLOCKED: phone commands cannot send messages, texts or emails.";
        }
        return null;
    }

    static final String HIDDEN_COMMAND_CARD = "Maya can't tell what this command does.";

    /** Quotes and backslashes used to hide a token. A quoted path with spaces stays an ordinary path. */
    static String stripQuotesAndSlashes(String cmd) {
        if (cmd == null) return "";
        StringBuilder b = new StringBuilder(cmd.length());
        for (int i = 0; i < cmd.length(); i++) {
            char c = cmd.charAt(i);
            if (c != '\'' && c != '"' && c != '\\') b.append(c);
        }
        return b.toString();
    }

    private static final Pattern HIDDEN_EVAL = Pattern.compile("(?i)(?:^|[\\s;&|(`])(?:eval|exec)\\b");
    private static final Pattern HIDDEN_SUB = Pattern.compile("(?i)\\$\\(|`");
    private static final Pattern HIDDEN_B64 = Pattern.compile("(?i)(?:^|[\\s;&|(`])base64\\b");
    private static final Pattern HIDDEN_SCRIPT = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`])(?:(?:ba)?sh|source|\\.)\\s+\\S+\\.(?:sh|bash|zsh|ksh)\\b");
    private static final Pattern HIDDEN_VAR_CMD = Pattern.compile(
            "(?i)(?:^|[;&|(`\\n])\\s*(?:\\$\\w+|\\$\\{\\w+\\})");

    static boolean hidesWhatItRuns(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return false;
        return HIDDEN_EVAL.matcher(cmd).find() || HIDDEN_SUB.matcher(cmd).find()
                || HIDDEN_B64.matcher(cmd).find() || HIDDEN_SCRIPT.matcher(cmd).find()
                || HIDDEN_VAR_CMD.matcher(cmd).find();
    }

    /**
     * {@code adb … shell} aimed at a phone, including flags ({@code -s}, {@code -P}) and a wrapping prefix
     * ({@code timeout}, {@code ssh}, {@code bash -c}). null when this is not adb shell. Empty when the inner
     * command cannot be told.
     */
    private static final Pattern ADB_SHELL = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`'\"]|&&|\\|\\|)(?:\\S*/)?adb(?:\\.exe)?(?:\\s+-\\S+(?:\\s+\\S+)?){0,12}\\s+shell\\b");

    static String adbShellInner(String command) {
        if (command == null || command.trim().isEmpty()) return null;
        Matcher m = ADB_SHELL.matcher(command);
        if (!m.find()) return null;
        String rest = command.substring(m.end()).trim();
        if (rest.isEmpty() || rest.equals("-")) return "";
        if (rest.charAt(0) == '"' || rest.charAt(0) == '\'') {
            char q = rest.charAt(0);
            int end = rest.indexOf(q, 1);
            if (end < 0) return "";
            return rest.substring(1, end).trim();
        }
        return rest.split("[\\n;&|]", 2)[0].trim();
    }

    /**
     * Refusal for a computer command that is really {@code adb shell} on a phone. Does not describe a wrapped
     * command as if its effect were known: an inner command that cannot be read is blocked.
     */
    static String computerAdbRefusal(String command, String selfPkg) {
        String inner = adbShellInner(command);
        if (inner == null) return null;
        if (inner.isEmpty()) {
            return "BLOCKED: Maya cannot tell what this adb shell command would do on the phone.";
        }
        String plainCmd = stripQuotesAndSlashes(command);
        if (hidesWhatItRuns(command) || hidesWhatItRuns(plainCmd)
                || hidesWhatItRuns(inner) || hidesWhatItRuns(stripQuotesAndSlashes(inner))) {
            return HIDDEN_COMMAND_CARD;
        }
        return shellRefusal(inner, selfPkg);
    }

    /** Does a command mention Maya's real app id (app.maya and its build variants), legacy name, or selfPkg? */
    static boolean targetsSelf(String cmd, String selfPkg) {
        if (cmd == null) return false;
        if (SHELL_SELF_VARIANTS.matcher(cmd).find()) return true;
        String pkg = selfPkg == null ? "" : selfPkg.trim();
        if (!pkg.isEmpty() && !"app.maya".equalsIgnoreCase(pkg)) {
            Pattern own = Pattern.compile("(?i)(?<![\\w.])" + Pattern.quote(pkg) + "(?!\\.apk(?![\\w.]))(?![\\w.-])");
            return own.matcher(cmd).find();
        }
        return false;
    }

    // ------------------------------------------------------------------ browser kept checks (S1)

    private static final Pattern CHECKOUT_URL = Pattern.compile(
            "(?i)checkout|payment|/pay\\b|purchase|billing|kasse|paiement|pago|pagamento|zahlung|bestell");
    private static final Pattern DELETE_URL = Pattern.compile(
            "(?i)(?:delete[-_]?account|close[-_]?account|deactivate(?:[-_]?account)?|erase[-_]?account|unregister|"
                    + "account[-_/.]+(?:delete|deactivat(?:e|ion)?|close|eras(?:e|ure)?|remov(?:e|al)?)|"
                    + "(?:delete|deactivat(?:e|ion)?|close|erase)[-_/.]+account|"
                    + "supprimer[-_]?compte|konto[-_]?l(?:oe|\u00f6)?sch|eliminar[-_]?cuenta)");
    private static final Pattern GENERIC_SUBMIT = Pattern.compile(
            "(?i)\\s*(submit|continue|next|ok|go|done|confirm|weiter|continuer|suivant|continuar|siguiente|avanti|doorgaan|"
                    + "bestätigen|confirmer|confirmar)\\s*");
    private static final Pattern BROWSER_PAY_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:pay|buy|purchase|place[_-]?order|confirm[_-]?order|payment|subscribe|donate|transfer)(?:$|[_.:/-])");
    private static final Pattern BROWSER_DELETE_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:delete|remove|uninstall|erase|clear[_-]?data|deactivate)(?:$|[_.:/-])");
    private static final Pattern BROWSER_POST_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:post|publish|tweet|share[_-]?story|add[_-]?story|story[_-]?share|leave[_-]?review|write[_-]?review)(?:$|[_.:/-])");
    // TODO(fluent-speaker-check): includes Hindi & Tamil words for JS confirm dialogs; verify with fluent speakers.
    private static final Pattern DIALOG_PAY = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:pay|payment|purchase|buy|order|place order|checkout|subscribe|transfer|donate|"
                    + "payer|acheter|commander|bezahlen|kaufen|bestellen|pagar|comprar|pagare|acquista|"
                    + "भुगतान|पे करें|पैसे भेजें|खरीदें|ऑर्डर|चेकआउट|bhugtan|khareedo|kharido|paise bhejo|order karo|"
                    + "பணம் செலுத்து|செலுத்து|பணம் அனுப்பு|வாங்கு|ஆர்டர்|panam seluthu|seluthu|panam anuppu|vaangu|vangu|order podu|"
                    + "upi[\\s-]*pin|mpin)(?![\\p{L}\\p{M}])|"
                    + "(?:\u20b9|(?<![\\p{L}])(?:rs\\.?|inr)(?![\\p{L}]))\\s*\\d");
    private static final Pattern DIALOG_DELETE = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:delete|remove|erase|uninstall|wipe|clear (?:storage|data|all data)|"
                    + "supprimer|löschen|eliminar|elimina|apagar|excluir|"
                    + "हटाएं|हटाएँ|हटाओ|डिलीट|मिटाएं|मिटाएँ|मिटाओ|अनइंस्टॉल|hatao|hatayein|mitao|delete karo|uninstall karo|"
                    + "நீக்கு|நீக்கவும்|அழி|அழிக்கவும்|நிறுவல் நீக்கு|neekku|azhi|uninstall pannu|delete pannu)(?![\\p{L}\\p{M}])");
    // TODO(fluent-speaker-check): Hindi & Tamil public-post words for JS confirm dialogs.
    private static final Pattern DIALOG_POST = Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{M}])(?:post|publish|tweet|retweet|add to story|share to story|"
                    + "leave a (?:comment|review)|write a review|"
                    + "पोस्ट|पब्लिश|ट्वीट|स्टोरी|कमेंट|समीक्षा|post karo|tweet karo|"
                    + "போஸ்ட்|பதிவிடு|கதை|கருத்து|post pannu)(?![\\p{L}\\p{M}])");

    /** Returns PAY or DELETE if a browser tap pays, buys, orders or deletes (including generic submit on checkout). */
    static Kept browserKept(String label, String title, String ids, String url, String form,
                            boolean submits, boolean payForm) {
        return browserKept(label, title, ids, url, form, submits, payForm, false);
    }

    static Kept browserKept(String label, String title, String ids, String url, String form,
                            boolean submits, boolean payForm, boolean deleteForm) {
        return browserKept(label, title, ids, url, form, submits, payForm, deleteForm, null);
    }

    /** {@code pageTitle} is the tab's title; {@code title} is the control's. A click handler counts as a submit. */
    static Kept browserKept(String label, String title, String ids, String url, String form,
                            boolean submits, boolean payForm, boolean deleteForm, String pageTitle) {
        String screenTitle = pageTitle != null && !pageTitle.trim().isEmpty() ? pageTitle : title;
        List<String> labels = new ArrayList<>();
        if (label != null && !label.trim().isEmpty()) labels.add(label.trim());
        if (title != null && !title.trim().isEmpty()) labels.add(title.trim());
        Kept byText = keptTap(labels, null);
        if (byText == Kept.DELETE || byText == Kept.PUBLIC_POST) return byText;
        String idText = ids == null ? "" : ids.toLowerCase(Locale.ROOT).replace(' ', '_');
        if (!idText.isEmpty()) {
            if (BROWSER_DELETE_ID.matcher(idText).find()) return Kept.DELETE;
            if (BROWSER_POST_ID.matcher(idText).find()) return Kept.PUBLIC_POST;
        }
        String lbl = label == null ? "" : label.trim();
        String where = (url == null ? "" : url) + " " + (form == null ? "" : form);
        ScreenDecision.Screen page = ScreenDecision.browserPage(screenTitle, url, form, payForm, deleteForm);
        ScreenDecision.Control ctl = ScreenDecision.control(lbl, ids, "button", false, false, false);
        if (ScreenDecision.deleteAsk(ctl, page)) return Kept.DELETE;
        boolean generic = lbl.isEmpty() || GENERIC_SUBMIT.matcher(lbl).matches();
        if (generic && (deleteForm || DELETE_URL.matcher(where).find())) {
            return Kept.DELETE;
        }
        if (ScreenDecision.decide(ctl, page) == ScreenDecision.Outcome.PERSON) return Kept.PAY;
        if (!idText.isEmpty() && BROWSER_PAY_ID.matcher(idText).find() && page.shopOrPayApp) return Kept.PAY;
        return null;
    }

    /** Returns PAY or DELETE if pressing Enter in a browser field submits a pay/buy/order/delete form. */
    static Kept browserKeptSubmit(String submitLabel, String form, String url, boolean payForm) {
        return browserKeptSubmit(submitLabel, form, url, payForm, false);
    }

    static Kept browserKeptSubmit(String submitLabel, String form, String url, boolean payForm, boolean deleteForm) {
        return browserKept(submitLabel, null, null, url, form, true, payForm, deleteForm);
    }

    /** Returns PAY, DELETE or PUBLIC_POST if a browser JS confirm dialog asks about those. */
    static Kept keptDialog(String msg) {
        if (msg == null || msg.trim().isEmpty()) return null;
        if (DIALOG_PAY.matcher(msg).find()) return Kept.PAY;
        if (DIALOG_DELETE.matcher(msg).find()) return Kept.DELETE;
        if (DIALOG_POST.matcher(msg).find()) return Kept.PUBLIC_POST;
        return null;
    }

    /**
     * In Maya's browser, paying, deleting and public posts always ask — even when the button or site is on the
     * user's allow list, and even when built-in risky-word checks are turned off.
     */
    static boolean browserMustAsk(Kept kept, boolean allowListed, boolean guardBuiltin, boolean askListed,
                                  boolean otherRisky) {
        if (kept != null) return true;
        return !allowListed && (askListed || (guardBuiltin && otherRisky));
    }
}
