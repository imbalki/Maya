package app.maya;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java rules for one-time codes: own-words gating, strict sender/message-to-target matching, bank/payment
 * copy-only policy (English, Hindi, Tamil), explicit code-field / split-box selection, target re-verification,
 * screen-scoped post-fill redaction, and scam warnings. Never logs and never returns code digits.
 */
final class OtpRules {
    static final String REASON_BANK_APP = "Bank and payment apps stay copy-only.";
    static final String REASON_PAY_PAGE = "Payment and card pages stay copy-only.";
    static final String REASON_PAY_MSG = "Bank, payment, card, UPI, transfer or PIN codes stay copy-only.";
    static final String REASON_MESSAGING_APP = "Messaging and mail apps stay copy-only.";
    static final String REASON_UNMATCHED = "I can't tell which app this code is for, so I only copied it.";
    static final String REASON_UNSURE = "Maya isn't sure this isn't a bank or payment screen, so it stays copy-only.";
    static final String REASON_NO_FIELD = "No code field is in front, so Maya copied it instead.";
    static final String REASON_BOX_MISMATCH = "The code length didn't match the boxes on screen, so Maya copied it instead.";

    static final String SCREEN_CHANGED = "Not filled in: the screen or code field changed before Maya could type it. Nothing was typed.";
    static final String SCREENSHOT_BLOCKED = "Screenshot not taken: this screen still shows a one-time code Maya filled in. Use read_screen instead.";
    static final String FILL_SCAM_WARNING = "Only say yes if you asked for this code. Maya never sends it to anyone.";
    static final String BANK_COPY_SCAM_WARNING = "Never share this code with anyone who calls or messages you.";

    private OtpRules() {
    }

    // ------------------------------------------------------------------ 1. own-words gating

    private static final Pattern NON_OTP_CODE = Pattern.compile(
            "(?iu)\\b(?:pin\\s*code|pincode|zip\\s*code|zipcode|postal\\s*code|post\\s*code|area\\s*code"
                    + "|country\\s*code|dialling\\s*code|dialing\\s*code|promo\\s*code|coupon\\s*code"
                    + "|discount\\s*code|voucher\\s*code|gift\\s*code|referral\\s*code|invite\\s*code"
                    + "|meeting\\s*code|order\\s*code|room\\s*code|class\\s*code|join\\s*code"
                    + "|qr\\s*code|bar\\s*code|barcode|source\\s*code|code\\s*base|codebase|code\\s*review"
                    + "|exit\\s*code|error\\s*code|status\\s*code|http\\s*code|colou?r\\s*code|dress\\s*code"
                    + "|cheat\\s*code|swift\\s*code|ifsc\\s*code|hs\\s*code|hsn\\s*code|morse\\s*code"
                    + "|door\\s*code|gate\\s*code|building\\s*code|wi-?fi\\s*code|product\\s*code|item\\s*code"
                    + "|(?:write|fix|run|read|debug|edit|delete|review|refactor|explain|format|compile|test)"
                    + "\\s+(?:the\\s+|my\\s+|this\\s+|some\\s+)?code"
                    + "|(?:python|java|javascript|js|ts|html|css|sql|bash|shell|rust|go|c\\+\\+)\\s+code"
                    + "|code\\s+(?:in|for)\\s+(?:python|java|javascript|js|ts|html|css|sql|bash|shell|rust|go))\\b");

    private static final Pattern CODE_ASK = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:otp|o\\.t\\.p\\.?|one[- ]time\\s+(?:code|password|passcode|pin)"
                    + "|verification\\s+code|verify\\s+code|security\\s+code|login\\s+code|log\\s+in\\s+code"
                    + "|sign[- ]?in\\s+code|2fa(?:\\s+code)?|two[- ]factor(?:\\s+code)?|mfa(?:\\s+code)?"
                    + "|auth(?:entication)?\\s+code|sms\\s+code|confirmation\\s+code|passcode"
                    + "|code|ओटीपी|कोड|ஓடிபி|கோட்)(?![\\p{L}])");

    private static final Pattern NO_CODE = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:do|does|did|ca|could|should|would|wo|must|need)n['\u2019]?t"
                    + "|do\\s+not|cannot|never|don't|not|no|without|stop)\\s+"
                    + "(?:(?:copy|fill|enter|use|type|put|paste|get|grab|read|insert|send)\\s+)?"
                    + "(?:in\\s+)?(?:the\\s+|my\\s+|that\\s+|this\\s+|any\\s+)?(?:otp|one[- ]time\\s+code|verification\\s+code|code)(?![\\p{L}])");

    private static final String FILL_WORDS =
            "(?:fill(?:\\s+in|\\s+out)?|auto[- ]?fill|use|enter|put(?:\\s+in)?|type(?:\\s+in)?|insert|input|apply)";

    private static final Pattern FILL_VERB = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:" + FILL_WORDS + "|भरो|डालो|நிரப்பு|போடு)(?![\\p{L}])");

    private static final Pattern COPY_ONLY_VERB = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:just|only)\\s+copy|copy\\s+only"
                    + "|(?:copy|put)\\s+(?:(?:it|that|this|the\\s+\\w+|my\\s+\\w+)\\s+)?(?:to|onto|on|in)\\s+(?:the\\s+)?clipboard"
                    + "|(?:don['\u2019]?t|do\\s+not)\\s+(?:auto[- ]?)?(?:fill|type|enter|put|insert))(?![\\p{L}])");

    /** Clauses where the user says THEY will use/enter/fill the code themselves, or asks to copy it for that purpose. */
    private static final Pattern SELF_FILL = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:i(?:\\s+(?:can|could|will|would|shall|should|may|might|want\\s+to|need\\s+to|have\\s+to|am\\s+going\\s+to))?"
                    + "|i['\u2019](?:ll|d|m\\s+going\\s+to)|let\\s+me|for\\s+me\\s+to|so\\s+(?:that\\s+)?i(?:\\s+\\w+)?)"
                    + "\\s+(?:(?:just|also|still|then)\\s+)?" + FILL_WORDS
                    + "|" + FILL_WORDS + "\\s+(?:(?:it|that|this|the\\s+\\w+|my\\s+\\w+)(?:\\s+in|\\s+out)?\\s+)?myself"
                    + "|copy\\b[^,;.]*?\\b(?:to|for|so)\\s+" + FILL_WORDS + ")(?![\\p{L}])");

    /** Latest non-negated user message asking for a one-time code, with non-OTP phrases stripped; null if none. */
    private static String latestCodeAsk(String ownWords) {
        if (isBlank(ownWords)) return null;
        String[] messages = ownWords.split(SendRules.NEXT_MESSAGE + "|\\n");
        for (int k = messages.length - 1; k >= 0; k--) {
            String raw = messages[k] == null ? "" : messages[k].trim();
            if (raw.isEmpty()) continue;
            String stripped = NON_OTP_CODE.matcher(raw).replaceAll(" ");
            String withoutNeg = NO_CODE.matcher(stripped).replaceAll(" ; ");
            if (CODE_ASK.matcher(withoutNeg).find()) return withoutNeg;
            if (!withoutNeg.equals(stripped)) return null;
        }
        return null;
    }

    static boolean asksForCode(String ownWords) {
        return latestCodeAsk(ownWords) != null;
    }

    /** True only when the user's own words ask Maya to fill in, enter, put in or use the code for them. */
    static boolean asksToFill(String ownWords) {
        String msg = latestCodeAsk(ownWords);
        if (msg == null || COPY_ONLY_VERB.matcher(msg).find()) return false;
        return FILL_VERB.matcher(SELF_FILL.matcher(msg).replaceAll(" ")).find();
    }

    // ------------------------------------------------------------------ 2. bank/payment/messaging copy-only & positive target match

    private static final Pattern BANK_OR_PAY_APP = Pattern.compile(
            "(?i)(?:bank|bnk|pay(?:ment|tm|pal|u)?|upi|wallet|bhim|gpay|paisa|phonepe|razorpay|stripe"
                    + "|venmo|cashapp|zelle|finance|fintech|broker|trading|crypto)");

    private static final Pattern MESSAGING_OR_MAIL_APP = Pattern.compile(
            "(?i)(?:whatsapp|messaging|\\bmms\\b|\\bsms\\b|telegram|messenger|signal|viber|discord|slack"
                    + "|wechat|skype|gmail|outlook|protonmail|\\.mail\\b|email)");

    private static final Pattern PAY_SITE = Pattern.compile(
            "(?i)(?:bank|pay(?:ment)?|checkout|billing|3ds|3dsecure|securepay|acs\\."
                    + "|verifiedbyvisa|mastercard|rupay|upi|netbanking|razorpay|stripe|paypal|adyen)");

    private static final Pattern PAY_PAGE_TEXT = Pattern.compile(
            "(?iu)(?:3[- ]?d\\s*secure|verified\\s+by\\s+visa|mastercard\\s+id\\s*check|safekey|paysecure"
                    + "|card\\s+payment|credit\\s+card|debit\\s+card|card\\s+number|card\\s+ending|\\bcvv\\b|\\bcvc\\b"
                    + "|expir(?:y|ation)\\s+date|\\bpay\\s+now\\b|complete\\s+payment|confirm\\s+payment"
                    + "|authori[sz]e\\s+(?:this\\s+)?(?:payment|transaction)|payment\\s+of|net\\s*banking"
                    + "|internet\\s+banking|mobile\\s+banking|\\bupi\\b|bank\\s+transfer|wire\\s+transfer"
                    + "|fund\\s+transfer|money\\s+transfer|send\\s+money|add\\s+money|\\b(?:imps|neft|rtgs)\\b"
                    + "|\\bmerchant\\b|\\btransaction\\b|\\btxn\\b|\\b(?:mpin|tpin|atm\\s*pin|upi\\s*pin)\\b"
                    + "|\\b(?:enter|your|card|bank|debit|credit|wallet|[46][- ]?digit)\\s+pin\\b|\\bpin\\s+(?:number|required)\\b"
                    + "|\\ba/c\\b|account\\s+ending"
                    + "|भुगतान|पेमेंट|रुपये|रुपए|राशि|रकम|बैंक|खाता|खाते|कार्ड|डेबिट|क्रेडिट|ट्रांसफर|ट्रांसफ़र|यूपीआई|नेट\\s*बैंकिंग|लेनदेन|लेन-देन|ट्रांजैक्शन|एमपिन"
                    + "|பணம்|கட்டணம்|ரூபாய்|தொகை|வங்கி|கணக்கு|கார்டு|அட்டை|டெபிட்|கிரெடிட்|பரிமாற்றம்|யுபிஐ|நெட்\\s*பேங்கிங்|பரிவர்த்தனை|எம்பின்)");

    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(?iu)(?:Rs\\.?\\s*|INR\\s*|₹\\s*|USD\\s*|\\$\\s*|EUR\\s*|€\\s*|GBP\\s*|£\\s*|AED\\s*|AUD\\s*|CAD\\s*|SGD\\s*|रु\\.?\\s*|ரூ\\.?\\s*)"
                    + "\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?"
                    + "|\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?\\s*(?:Rs\\.?|INR|USD|EUR|GBP|rupees?|dollars?|रुपये|रुपए|रूपये|ரூபாய்)");

    private static final Pattern PAY_MSG_WORD = Pattern.compile(
            "(?iu)(?:\\b(?:pay|paid|payment|payments|purchase|merchant|checkout|spent|charged|debited|credited"
                    + "|txn|transaction|amount|transfer|imps|neft|rtgs|wire|remit|beneficiary|payee"
                    + "|withdraw|withdrawal|fund|funds|upi|vpa|bhim|card|visa|mastercard|rupay|amex|cvv"
                    + "|net\\s*banking|netbanking|internet\\s+banking|mobile\\s+banking|bank|banking"
                    + "|ifsc|iban|swift|mpin|tpin|atm(?:\\s*pin)?|upi\\s*pin|card\\s*pin|bank\\s*pin|account\\s+ending|card\\s+ending|bill|wallet)\\b"
                    + "|\\ba/c\\b|\\bxx\\d{3,4}\\b"
                    + "|@[a-z0-9]*(?:ok(?:sbi|icici|hdfcbank|axis)|ybl|ibl|axl|paytm|upi)\\b"
                    + "|(?<![a-z])pin(?![a-z])(?!\\s*code)"
                    + "|भुगतान|पेमेंट|रुपये|रुपए|रूपये|राशि|रकम|बैंक|खाता|खाते|कार्ड|डेबिट|क्रेडिट|ट्रांसफर|ट्रांसफ़र|अंतरण|यूपीआई|नेट\\s*बैंकिंग|लेनदेन|लेन-देन|ट्रांजैक्शन|खरीदारी|ख़रीदारी|पैसा|पैसे|एमपिन"
                    + "|(?<![\\p{L}\\p{M}])पिन(?![\\p{L}\\p{M}])"
                    + "|பணம்|கட்டணம்|ரூபாய்|தொகை|வங்கி|கணக்கு|கார்டு|அட்டை|டெபிட்|கிரெடிட்|பரிமாற்றம்|யுபிஐ|நெட்\\s*பேங்கிங்|பரிவர்த்தனை|கொள்முதல்|கழிக்கப்பட்டது|பிடித்தம்|எம்பின்"
                    + "|(?<![\\p{L}\\p{M}])பின்(?![\\p{L}\\p{M}]))");

    private static final Set<String> SECOND_LEVEL_TLDS = new HashSet<>(Arrays.asList(
            "co", "com", "org", "net", "gov", "edu", "ac", "nic", "res", "mil"));

    private static final Set<String> GENERIC_SEGMENTS = new HashSet<>(Arrays.asList(
            "com", "org", "net", "io", "co", "in", "uk", "de", "fr", "jp", "us", "ca", "au", "sg", "gov", "edu",
            "app", "apps", "dev", "me", "ai", "tv", "gg", "android", "google", "mobile", "web", "www", "site",
            "client", "main", "core", "prod", "beta", "lite", "pro", "plus", "free", "new", "the", "for", "and",
            "official", "shop", "shopping", "store", "mshop", "notes", "note", "mail", "chat", "message", "messages",
            "login", "signin", "auth", "account", "accounts", "verify", "secure", "portal", "service", "services",
            "viewer", "reader", "player", "editor", "manager", "helper", "assistant", "user", "home", "settings",
            "bank", "pay", "wallet", "browser", "cloud", "drive", "music", "video", "photos", "camera", "calendar",
            "clock", "nbu", "paisa", "id", "ui", "view"));

    /** Extracts a clean host from a browser URL bar string (e.g. "https://www.example.com/otp" -> "example.com"). */
    static String siteHost(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty() || s.contains(" ") || s.contains("\n")) return null;
        String low = s.toLowerCase(Locale.ROOT);
        if (low.startsWith("about:") || low.startsWith("chrome:") || low.startsWith("edge:")
                || low.startsWith("file:") || low.startsWith("javascript:") || low.startsWith("data:")) {
            return null;
        }
        String candidate = low.contains("://") ? s : "https://" + s;
        try {
            URI u = URI.create(candidate);
            String host = u.getHost();
            if (host == null || host.trim().isEmpty()) return null;
            host = host.trim().toLowerCase(Locale.ROOT);
            if (host.startsWith("www.") && host.length() > 4) host = host.substring(4);
            if (!host.contains(".") && !"localhost".equals(host)) return null;
            return host;
        } catch (Exception e) {
            return null;
        }
    }

    static boolean isBankOrPaymentApp(String pkg, String appName) {
        if (pkg != null && BANK_OR_PAY_APP.matcher(pkg).find()) return true;
        return appName != null && BANK_OR_PAY_APP.matcher(appName).find();
    }

    static boolean isMessagingOrMailApp(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        return SendRules.mailApp(pkg) || MESSAGING_OR_MAIL_APP.matcher(pkg).find();
    }

    static boolean isPaymentOrCardPage(String site, String pageTitle, String screenText) {
        if (site != null && PAY_SITE.matcher(site).find()) return true;
        if (pageTitle != null && PAY_PAGE_TEXT.matcher(pageTitle).find()) return true;
        if (screenText != null) {
            if (PAY_PAGE_TEXT.matcher(screenText).find()) return true;
            if (CURRENCY_AMOUNT.matcher(screenText).find()) return true;
        }
        return false;
    }

    static boolean isBankOrPaymentMessage(String body) {
        if (body == null || body.trim().isEmpty()) return true;
        return PAY_MSG_WORD.matcher(body).find() || CURRENCY_AMOUNT.matcher(body).find();
    }

    /**
     * Strict positive match: true ONLY when the message (its text or sender name) clearly names the real app
     * (from appName or package) or the real site address (from browser URL bar — NEVER what the page claims).
     * Whole names only; names shorter than 3 letters do not count.
     */
    static boolean messageNamesTarget(FillTarget target, String sender, String body) {
        if (target == null || !target.readable) return false;
        Set<String> names = targetNames(target);
        if (names.isEmpty()) return false;
        String haystack = (sender == null ? "" : sender) + "\n" + (body == null ? "" : body);
        for (String name : names) {
            if (containsWholeName(haystack, name)) return true;
        }
        return false;
    }

    static Set<String> targetNames(FillTarget target) {
        Set<String> out = new LinkedHashSet<>();
        if (target == null || !target.readable) return out;
        if (target.inBrowser) {
            if (target.site == null) return out;
            String host = target.site.trim().toLowerCase(Locale.ROOT);
            String[] parts = host.split("\\.");
            if (parts.length < 2) return out;
            int stemIdx = parts.length - 2;
            if (parts.length >= 3 && parts[parts.length - 1].length() == 2
                    && SECOND_LEVEL_TLDS.contains(parts[parts.length - 2])) {
                stemIdx = parts.length - 3;
            }
            String stem = parts[stemIdx];
            if (letterCount(stem) >= 3 && (!GENERIC_SEGMENTS.contains(stem) || isRealGoogleHost(parts, stemIdx))) {
                out.add(stem);
                StringBuilder domain = new StringBuilder();
                for (int i = stemIdx; i < parts.length; i++) {
                    if (domain.length() > 0) domain.append('.');
                    domain.append(parts[i]);
                }
                out.add(domain.toString());
            }
            return out;
        }
        // Native app: trusted appName and package segments only (never screen text or window title)
        if ("com.google.android.gms".equalsIgnoreCase(target.pkg)) {
            out.add("google");
        }
        if (target.appName != null) {
            String full = target.appName.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
            if (letterCount(full) >= 3 && !GENERIC_SEGMENTS.contains(full)) out.add(full);
            for (String w : full.split("[^\\p{L}\\p{N}]+")) {
                if (letterCount(w) >= 3 && !GENERIC_SEGMENTS.contains(w)) out.add(w);
            }
        }
        if (target.pkg != null) {
            for (String seg : target.pkg.toLowerCase(Locale.ROOT).split("\\.")) {
                if (letterCount(seg) >= 3 && !GENERIC_SEGMENTS.contains(seg)) out.add(seg);
            }
        }
        return out;
    }

    private static boolean isRealGoogleHost(String[] parts, int stemIdx) {
        if (parts == null || stemIdx < 0 || stemIdx >= parts.length || !"google".equals(parts[stemIdx])) return false;
        int rem = parts.length - 1 - stemIdx;
        if (rem == 1) {
            String tld = parts[parts.length - 1];
            return "com".equals(tld) || (tld.length() == 2 && letterCount(tld) == 2);
        }
        if (rem == 2) {
            String sld = parts[parts.length - 2], tld = parts[parts.length - 1];
            return SECOND_LEVEL_TLDS.contains(sld) && tld.length() == 2 && letterCount(tld) == 2;
        }
        return false;
    }

    private static int letterCount(String s) {
        if (s == null) return 0;
        int n = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) n++;
        return n;
    }

    private static boolean containsWholeName(String haystack, String name) {
        if (haystack == null || name == null || letterCount(name) < 3) return false;
        Pattern p = Pattern.compile("(?iu)(?<![\\p{L}\\p{N}])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}])");
        return p.matcher(haystack).find();
    }

    /**
     * Returns null ONLY when filling is clearly safe AND the message names the app or site in front;
     * otherwise returns a one-line copy-only reason (never digits).
     */
    static String copyOnlyReason(FillTarget target, String sender, String body,
                                 boolean moneyAppFlag, boolean messagingAppFlag) {
        if (target == null || !target.readable || isBlank(target.pkg)) return REASON_UNSURE;
        if (messagingAppFlag || isMessagingOrMailApp(target.pkg)) return REASON_MESSAGING_APP;
        if (moneyAppFlag || isBankOrPaymentApp(target.pkg, target.appName)) return REASON_BANK_APP;
        if (target.inBrowser && isBlank(target.site)) return REASON_UNSURE;
        if (isPaymentOrCardPage(target.site, target.pageTitle, target.screenText)) return REASON_PAY_PAGE;
        if (isBlank(body)) return REASON_UNSURE;
        if (isBankOrPaymentMessage(body)) return REASON_PAY_MSG;
        if (!messageNamesTarget(target, sender, body)) return REASON_UNMATCHED;
        return null;
    }

    static String copyOnlyReason(FillTarget target, String sender, String body, boolean moneyAppFlag) {
        return copyOnlyReason(target, sender, body, moneyAppFlag, false);
    }

    // ------------------------------------------------------------------ 3. explicit code field & split-box detection

    static final class Box {
        final int index, left, top, right, bottom, maxLen;
        final String viewId, className, hint, desc, label, autofillHint, text;
        final boolean focused, password, editable, enabled, visible, inWeb, multiLine;

        Box(int index, String viewId, String className, String hint, String desc, String text,
            int left, int top, int right, int bottom, int maxLen,
            boolean focused, boolean password, boolean editable, boolean enabled, boolean visible, boolean inWeb) {
            this(index, viewId, className, hint, desc, null, null, text,
                    left, top, right, bottom, maxLen, focused, password, editable, enabled, visible, inWeb, false);
        }

        Box(int index, String viewId, String className, String hint, String desc, String label, String autofillHint,
            String text, int left, int top, int right, int bottom, int maxLen,
            boolean focused, boolean password, boolean editable, boolean enabled, boolean visible, boolean inWeb,
            boolean multiLine) {
            this.index = index;
            this.viewId = clean(viewId); this.className = clean(className);
            this.hint = clean(hint); this.desc = clean(desc);
            this.label = clean(label); this.autofillHint = clean(autofillHint);
            this.text = text;
            this.left = left; this.top = top; this.right = right; this.bottom = bottom; this.maxLen = maxLen;
            this.focused = focused; this.password = password; this.editable = editable;
            this.enabled = enabled; this.visible = visible; this.inWeb = inWeb; this.multiLine = multiLine;
        }

        int width() { return Math.max(0, right - left); }
        int height() { return Math.max(0, bottom - top); }
        int centerY() { return (top + bottom) / 2; }

        String labelText() {
            StringBuilder b = new StringBuilder();
            for (String s : new String[]{viewId, hint, desc, label}) if (s != null) b.append(s).append(' ');
            return b.toString().trim();
        }

        String sig() {
            return safe(viewId) + "|" + safe(className) + "|" + safe(hint) + "|" + safe(desc)
                    + "|" + safe(label) + "|" + safe(autofillHint) + "|" + inWeb;
        }
    }

    static final class FillTarget {
        final String pkg, appName, site, pageTitle, screenText;
        final boolean inBrowser, readable, split;
        final int windowId;
        final List<Box> boxes;

        FillTarget(String pkg, String appName, String site, String pageTitle, String screenText,
                   boolean inBrowser, boolean readable, int windowId, List<Box> boxes) {
            this.pkg = clean(pkg); this.appName = clean(appName);
            this.site = clean(site); this.pageTitle = clean(pageTitle);
            this.screenText = screenText == null ? "" : screenText;
            this.inBrowser = inBrowser;
            this.readable = readable && this.pkg != null;
            this.windowId = windowId;
            this.boxes = boxes == null ? Collections.<Box>emptyList() : Collections.unmodifiableList(new ArrayList<>(boxes));
            this.split = this.boxes.size() > 1;
        }

        boolean hasField() { return readable && !boxes.isEmpty(); }
        String destLabel() { return inBrowser ? site : (appName != null ? appName : pkg); }

        String boxesSignature() {
            StringBuilder b = new StringBuilder().append(split).append('|').append(boxes.size());
            for (Box box : boxes) b.append('#').append(box.sig());
            return b.toString();
        }

        String fieldSignature() {
            return windowId + "|" + boxesSignature();
        }

        boolean sameTarget(FillTarget other) {
            if (!readable || other == null || !other.readable || !eq(pkg, other.pkg) || inBrowser != other.inBrowser) return false;
            if (inBrowser && (site == null || other.site == null || !site.equalsIgnoreCase(other.site))) return false;
            return windowId == other.windowId && split == other.split && !boxes.isEmpty()
                    && boxes.size() == other.boxes.size() && fieldSignature().equals(other.fieldSignature());
        }
    }

    private static final Pattern AUTOFILL_OTP = Pattern.compile(
            "(?i)(?:smsotpcode|one[-_]?time[-_]?code|\\botp\\b|2fa|verification[-_]?code)");

    private static final Pattern EXPLICIT_OTP_FIELD = Pattern.compile(
            "(?i)(?:\\botp\\b|one[- ]?time|onetime|verification|verify\\s*code|passcode|\\b2fa\\b|two[- ]?factor"
                    + "|\\bmfa\\b|security\\s*code|sms\\s*code|login\\s*code|sign[- ]?in\\s*code|auth(?:entication)?\\s*code"
                    + "|confirm(?:ation)?\\s*code|digit\\s*[1-8]|enter\\s+(?:the\\s+|your\\s+)?(?:[4-8][- ]?digit\\s+)?code"
                    + "|(?:^|[:/_\\s])(?:otp|totp|mfa|2fa|verification|passcode|code_input|input_code|code_field|et_code|otp_\\w+)(?:$|[:/_\\s]))");

    /** Rejected FIRST even if the word "code" appears (promo, coupon, PIN code, ZIP, message, comment, search, compose). */
    private static final Pattern DISALLOWED_FIELD = Pattern.compile(
            "(?i)(?:promo|coupon|voucher|discount|referral|gift|invite|pin\\s*code|pincode|postal|post\\s*code"
                    + "|\\bzip\\b|zipcode|area\\s*code|country\\s*code|ifsc|swift|sort\\s*code|routing|order|tracking"
                    + "|meeting|room\\s*code|class\\s*code|join\\s*code|door\\s*code|gate\\s*code|wi-?fi|qr\\s*code|barcode"
                    + "|\\bsearch\\b|query|url_bar|omnibox|address|location_bar|email|e-mail|username|user_name"
                    + "|first_?name|last_?name|full_?name|password|passwd|pwd|card_?number|\\bcvv\\b|\\bcvc\\b"
                    + "|expir(?:y|ation)|\\bmm\\s*/\\s*yy\\b|\\bmonth\\b|\\byear\\b|\\bday\\b|delivery|phone|mobile"
                    + "|message|chat|caption|reply|comment|subject|compose|body|note|memo|tweet|status|bio|title)");

    private static final Pattern SPLIT_DISALLOWED_BOX = Pattern.compile(
            "(?i)(?:\\bmm\\b|\\byy\\b|\\byyyy\\b|\\bdd\\b|month|year|day|cvv|cvc|card|email|password|search"
                    + "|phone|zip|postal|pin\\s*code|pincode|promo|coupon|message|chat|comment|compose)");

    /**
     * Selects ONLY either:
     * 1) A horizontal row of 4-8 single-digit split boxes, OR
     * 2) A single-line editable field that is itself recognisably a one-time-code field (autofill hint, hint, label,
     *    desc or id). Never falls back to an unlabelled/message/comment/search/compose/promo/ZIP/PIN-code field.
     */
    static List<Box> selectCodeBoxes(List<Box> editables, String screenText, int codeLength) {
        if (editables == null || editables.isEmpty()) return Collections.emptyList();
        List<Box> usable = new ArrayList<>();
        for (Box b : editables) {
            if (b == null || !b.visible || !b.enabled || !b.editable || b.multiLine) continue;
            usable.add(b);
        }
        if (usable.isEmpty()) return Collections.emptyList();

        List<Box> splitRow = findSplitRow(usable, codeLength);
        if (!splitRow.isEmpty()) return splitRow;

        List<Box> explicit = new ArrayList<>();
        for (Box b : usable) {
            if (isRecognisedCodeField(b)) explicit.add(b);
        }
        if (explicit.size() == 1) return Collections.singletonList(explicit.get(0));
        if (explicit.size() > 1) {
            for (Box b : explicit) if (b.focused) return Collections.singletonList(b);
            return Collections.emptyList();
        }
        return Collections.emptyList();
    }

    static boolean isRecognisedCodeField(Box b) {
        if (b == null || !b.visible || !b.enabled || !b.editable || b.multiLine) return false;
        String lbl = b.labelText();
        if (DISALLOWED_FIELD.matcher(lbl).find()) return false;
        if (b.autofillHint != null && AUTOFILL_OTP.matcher(b.autofillHint).find()) return true;
        return EXPLICIT_OTP_FIELD.matcher(lbl).find();
    }

    private static List<Box> findSplitRow(List<Box> usable, int codeLength) {
        List<Box> candidates = new ArrayList<>();
        for (Box b : usable) {
            String lbl = b.labelText();
            if (SPLIT_DISALLOWED_BOX.matcher(lbl).find()) continue;
            boolean narrow = b.maxLen == 1 || (b.width() > 0 && b.height() > 0 && b.width() <= Math.max(b.height() * 3, 240));
            if (narrow) candidates.add(b);
        }
        if (candidates.size() < 4) return Collections.emptyList();

        List<List<Box>> rows = new ArrayList<>();
        for (Box b : candidates) {
            boolean placed = false;
            for (List<Box> row : rows) {
                Box ref = row.get(0);
                int tol = Math.max(Math.max(ref.height(), b.height()), 48);
                if (Math.abs(b.centerY() - ref.centerY()) <= tol) {
                    row.add(b);
                    placed = true;
                    break;
                }
            }
            if (!placed) {
                List<Box> row = new ArrayList<>();
                row.add(b);
                rows.add(row);
            }
        }

        List<Box> best = Collections.emptyList();
        int bestScore = -1;
        for (List<Box> row : rows) {
            if (row.size() < 4 || row.size() > 8) continue;
            row.sort(Comparator.comparingInt((Box b) -> b.left).thenComparingInt(b -> b.top));
            if (!uniformSplitRow(row)) continue;
            boolean anyCodeLabel = false;
            boolean anyFocused = false;
            boolean allMaxOne = true;
            for (Box b : row) {
                if (isRecognisedCodeField(b)) anyCodeLabel = true;
                if (b.focused) anyFocused = true;
                if (b.maxLen != 1) allMaxOne = false;
            }
            boolean matchesLen = codeLength > 0 && row.size() == codeLength;
            if (!anyCodeLabel && !allMaxOne) continue;
            int score = (matchesLen ? 4 : 0) + (anyFocused ? 2 : 0) + (anyCodeLabel ? 2 : 0) + (allMaxOne ? 1 : 0);
            if (score > bestScore) {
                bestScore = score;
                best = row;
            }
        }
        return best;
    }

    private static boolean uniformSplitRow(List<Box> row) {
        int minW = Integer.MAX_VALUE, maxW = 0;
        for (Box b : row) {
            if (b.width() > 0) {
                minW = Math.min(minW, b.width());
                maxW = Math.max(maxW, b.width());
            }
        }
        if (minW < Integer.MAX_VALUE && maxW > minW * 2.5) return false;
        for (int i = 1; i < row.size(); i++) {
            if (row.get(i).left <= row.get(i - 1).left) return false;
        }
        return true;
    }

    /** Normalizes a code for typing into split boxes or a single field; null on split box length mismatch. */
    static String codeCharsForBoxes(String code, int boxCount, boolean split, String screenText) {
        if (code == null || code.trim().isEmpty()) return null;
        String raw = code.trim();
        String compact = raw.matches("\\d+(?:[ -]\\d+)+") ? raw.replaceAll("[ -]", "") : raw;
        int dash = compact.indexOf('-');
        if (dash > 0 && dash <= 3 && compact.substring(0, dash).matches("[A-Z]{1,3}")
                && compact.substring(dash + 1).matches("\\d{4,8}")) {
            String digits = compact.substring(dash + 1);
            String prefix = compact.substring(0, dash + 1);
            if ((split && boxCount == digits.length())
                    || (!split && screenText != null && screenText.contains(prefix))) {
                compact = digits;
            }
        }
        return split ? (compact.length() == boxCount ? compact : null) : compact;
    }

    static String fillCardText(String template, String sender, String destination) {
        return fillCardText(template, sender, destination, FILL_SCAM_WARNING);
    }

    static String fillCardText(String template, String sender, String destination, String warning) {
        String from = clean(sender), dest = clean(destination);
        String base = String.format(Locale.ROOT, template, from == null ? "a message" : from, dest == null ? "this screen" : dest);
        String warn = clean(warning);
        return warn == null || base.contains(warn) ? base : base + "\n" + warn;
    }

    /** True when a code copy card is for a bank or payment code (sender, message, payment amount, or bank/pay reason). */
    static boolean isBankOrPaymentCopy(String service, String body, String payment, String copyOnlyReason) {
        if (clean(payment) != null) return true;
        if (isBankOrPaymentApp(null, service)) return true;
        if (clean(body) != null && isBankOrPaymentMessage(body)) return true;
        return REASON_BANK_APP.equals(copyOnlyReason)
                || REASON_PAY_PAGE.equals(copyOnlyReason)
                || REASON_PAY_MSG.equals(copyOnlyReason);
    }

    // ------------------------------------------------------------------ 4. fail-closed per-(display, window) post-fill hiding

    static final class WindowSnap {
        final int windowId;
        final String pkg, site;
        final boolean readable;
        final List<String> visibleTexts, editableTexts;
        final List<Box> boxes;

        WindowSnap(int windowId, String pkg, String site, boolean readable,
                   List<String> visibleTexts, List<String> editableTexts, List<Box> boxes) {
            this.windowId = windowId;
            this.pkg = clean(pkg);
            this.site = clean(site);
            this.readable = readable && this.pkg != null;
            this.visibleTexts = visibleTexts == null ? Collections.<String>emptyList() : visibleTexts;
            this.editableTexts = editableTexts == null ? Collections.<String>emptyList() : editableTexts;
            this.boxes = boxes == null ? Collections.<Box>emptyList() : boxes;
        }

        static WindowSnap unreadable(int windowId, String pkg) {
            return new WindowSnap(windowId, pkg, null, false, null, null, null);
        }
    }

    static final class FilledState {
        final int displayId, windowId;
        final String pkg, site, rawCode, compactCode, boxesSig, runKey;
        final Set<String> boxKeys;
        final Pattern[] hidePatterns;
        final boolean split;
        final long filledAt;

        FilledState(String pkg, int windowId, String site, String rawCode, String typedCode, boolean split, long filledAt) {
            this(0, windowId, pkg, site, Collections.<Box>emptyList(), rawCode, typedCode, split, filledAt, null, null);
        }

        FilledState(int displayId, int windowId, String pkg, String site, Collection<Box> boxes,
                    String rawCode, String typedCode, boolean split, long filledAt) {
            this(displayId, windowId, pkg, site, boxes, rawCode, typedCode, split, filledAt, null, null);
        }

        FilledState(int displayId, int windowId, String pkg, String site, Collection<Box> boxes,
                    String rawCode, String typedCode, boolean split, long filledAt, String boxesSig, String runKey) {
            this.displayId = displayId; this.windowId = windowId;
            this.pkg = clean(pkg); this.site = clean(site);
            this.rawCode = rawCode == null ? "" : rawCode.trim();
            this.compactCode = typedCode == null ? "" : typedCode.trim();
            this.boxesSig = clean(boxesSig); this.runKey = clean(runKey);
            this.split = split; this.filledAt = filledAt;
            Set<String> keys = new HashSet<>();
            if (boxes != null) for (Box b : boxes) if (b != null) {
                if (b.viewId != null && !DISALLOWED_FIELD.matcher(b.viewId).find()) {
                    keys.add("id:" + safe(b.className) + "|" + b.viewId);
                    keys.add("vid:" + b.viewId);
                }
                if (!b.labelText().isEmpty() || b.autofillHint != null) keys.add("sig:" + b.sig());
            }
            this.boxKeys = keys.isEmpty() ? Collections.<String>emptySet() : Collections.unmodifiableSet(keys);
            this.hidePatterns = buildHidePatterns(this.rawCode, this.compactCode);
        }

        private FilledState(int displayId, int windowId, String pkg, String site, String rawCode, String compactCode,
                            String boxesSig, String runKey, Set<String> boxKeys, Pattern[] hidePatterns, boolean split, long filledAt) {
            this.displayId = displayId; this.windowId = windowId;
            this.pkg = pkg; this.site = site;
            this.rawCode = rawCode; this.compactCode = compactCode;
            this.boxesSig = boxesSig; this.runKey = runKey;
            this.boxKeys = boxKeys; this.hidePatterns = hidePatterns;
            this.split = split; this.filledAt = filledAt;
        }

        FilledState withDisplayAndWindow(int newDisplayId, int newWindowId) {
            return (displayId == newDisplayId && windowId == newWindowId) ? this
                    : new FilledState(newDisplayId, newWindowId, pkg, site, rawCode, compactCode, boxesSig, runKey, boxKeys, hidePatterns, split, filledAt);
        }

        boolean sameFilledTarget(String curRunKey, int curDisplay, FillTarget target, String typedCode, long nowMs) {
            if (!active(nowMs) || target == null || !target.hasField() || isBlank(typedCode)) return false;
            if (!compactCode.equals(typedCode.trim())) return false;
            if (!eq(clean(curRunKey), runKey)) return false;
            if (displayId != curDisplay || !eq(pkg, target.pkg)) return false;
            if (target.inBrowser) {
                if (site == null || target.site == null || !site.equalsIgnoreCase(target.site)) return false;
            } else if (site != null) {
                return false;
            }
            if (windowId >= 0 && target.windowId >= 0 && windowId != target.windowId) return false;
            if (split != target.split) return false;
            if (boxesSig != null) return boxesSig.equals(target.boxesSignature());
            if (boxKeys.isEmpty()) return false;
            for (Box b : target.boxes) if (!matchesBox(b)) return false;
            return true;
        }

        boolean active(long nowMs) {
            return nowMs >= filledAt && nowMs - filledAt <= OtpCopy.WINDOW_MS && (!rawCode.isEmpty() || !compactCode.isEmpty());
        }

        boolean matchesWindow(int curDisplay, int curWindow, String curPkg, String curSite) {
            if (displayId != curDisplay) return false;
            if (pkg != null) {
                if (curPkg != null && !eq(clean(curPkg), pkg)) return false;
            } else if (windowId >= 0 && curWindow >= 0 && windowId != curWindow) {
                return false;
            }
            return site == null || curSite == null || site.equalsIgnoreCase(curSite.trim());
        }

        boolean matchesScreen(String curPkg, int curWindow, String curSite) {
            return curPkg != null && matchesWindow(displayId, curWindow, curPkg, curSite);
        }

        boolean matchesBox(Box b) {
            return b != null && (boxKeys.contains("sig:" + b.sig())
                    || (b.viewId != null && boxKeys.contains("id:" + safe(b.className) + "|" + b.viewId)));
        }

        boolean hasViewId(String viewId) {
            String id = clean(viewId);
            return id != null && boxKeys.contains("vid:" + id);
        }
    }

    /** Hides the exact filled code, split digits, and masked last-digit reveals for one matching window. */
    static String scrubText(String text, FilledState state, boolean editableValue) {
        if (text == null || text.isEmpty() || state == null) return text;
        if (editableValue) {
            String t = text.trim();
            if (state.split && t.length() == 1
                    && (state.compactCode.indexOf(t.charAt(0)) >= 0 || Character.isDigit(t.charAt(0)))) {
                return "[code hidden]";
            }
            if (isMaskedCodeReveal(t, state.compactCode)) return "[code hidden]";
        }
        return redactExact(text, state);
    }

    private static final Pattern SPACE_OR_DASH = Pattern.compile("[\\s\\-]");

    private static boolean isMaskedCodeReveal(String trimmed, String compact) {
        if (compact == null || compact.isEmpty() || trimmed.length() < 2) return false;
        String plain = SPACE_OR_DASH.matcher(trimmed).replaceAll("");
        int i = 0;
        while (i < plain.length() && "•●*·".indexOf(plain.charAt(i)) >= 0) i++;
        String tail = plain.substring(i);
        return i > 0 && !tail.isEmpty() && plain.length() <= compact.length() && compact.endsWith(tail);
    }

    static String redactForScreen(String text, String currentPkg, int currentWindowId, String currentSite,
                                  FilledState state, long nowMs) {
        if (text == null || text.isEmpty() || state == null || !state.active(nowMs)) return text;
        return state.matchesScreen(currentPkg, currentWindowId, currentSite) ? redactExact(text, state) : text;
    }

    static String redact(String text, FilledState state, long nowMs) {
        return (text == null || text.isEmpty() || state == null || !state.active(nowMs)) ? text : redactExact(text, state);
    }

    private static Pattern[] buildHidePatterns(String raw, String compact) {
        List<Pattern> list = new ArrayList<>(3);
        if (!raw.isEmpty()) list.add(standalonePattern(raw));
        if (!compact.isEmpty()) {
            if (!compact.equals(raw)) list.add(standalonePattern(compact));
            Pattern spaced = spacedPattern(compact);
            if (spaced != null) list.add(spaced);
        }
        return list.toArray(new Pattern[0]);
    }

    private static Pattern standalonePattern(String token) {
        return Pattern.compile("(?<![\\p{L}\\d])" + Pattern.quote(token) + "(?![\\p{L}\\d])");
    }

    private static String redactExact(String text, FilledState state) {
        String out = text;
        for (Pattern p : state.hidePatterns) out = p.matcher(out).replaceAll("[code hidden]");
        return out;
    }

    static boolean shouldHideNodeText(String nodePkg, int nodeWindowId, String currentSite,
                                      boolean editable, String nodeText, FilledState state, long nowMs) {
        if (state == null || !state.active(nowMs) || nodeText == null || nodeText.trim().isEmpty()) return false;
        return state.matchesScreen(nodePkg, nodeWindowId, currentSite)
                && !nodeText.equals(scrubText(nodeText, state, editable));
    }

    /**
     * Fail-closed check of whether a matching window still shows (or may show) the filled code:
     * unreadable/capped trees, visible code digits, split digits, OR a code widget that takes text and reports none
     * all count as showing the code.
     */
    static boolean windowShowsCode(FilledState state, String currentSite, boolean treeReadable,
                                   List<String> visibleTexts, List<String> editableTexts, List<Box> pageBoxes) {
        if (state == null) return false;
        boolean differentSite = state.site != null && currentSite != null
                && !state.site.equalsIgnoreCase(currentSite.trim());
        if (!treeReadable) return !differentSite;
        if (visibleTexts != null) {
            for (String t : visibleTexts) {
                if (t != null && !t.equals(redactExact(t, state))) return true;
            }
        }
        if (editableTexts != null) {
            for (String t : editableTexts) {
                if (t != null && !t.equals(scrubText(t, state, true))) return true;
            }
        }
        if (differentSite) return false;
        return hasCodeWidgetOnPage(pageBoxes, state);
    }

    static boolean hasCodeWidgetOnPage(List<Box> pageBoxes, FilledState state) {
        if (pageBoxes == null || pageBoxes.isEmpty()) return false;
        List<Box> usable = new ArrayList<>(pageBoxes.size());
        int matched = 0;
        for (Box b : pageBoxes) {
            if (b == null || !b.visible) continue;
            if (state != null && state.matchesBox(b)) matched++;
            if (b.editable && !b.multiLine) {
                usable.add(b.enabled ? b : new Box(b.index, b.viewId, b.className, b.hint, b.desc, b.label,
                        b.autofillHint, b.text, b.left, b.top, b.right, b.bottom, b.maxLen,
                        b.focused, b.password, true, true, true, b.inWeb, false));
            }
        }
        if (state != null && matched > 0 && (!state.split || matched >= 4)) return true;
        return !selectCodeBoxes(usable, "", state == null ? 0 : state.compactCode.length()).isEmpty();
    }

    static boolean shouldBlockScreenshot(String frontPkg, int frontWindowId, String currentSite, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts, List<Box> pageBoxes,
                                         FilledState state, long nowMs) {
        return state != null && state.active(nowMs)
                && state.matchesScreen(frontPkg, frontWindowId, currentSite)
                && windowShowsCode(state, currentSite, treeReadable, visibleTexts, editableTexts, pageBoxes);
    }

    static boolean shouldBlockScreenshot(String frontPkg, int frontWindowId, String currentSite, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts,
                                         FilledState state, long nowMs) {
        return shouldBlockScreenshot(frontPkg, frontWindowId, currentSite, treeReadable,
                visibleTexts, editableTexts, Collections.<Box>emptyList(), state, nowMs);
    }

    /**
     * Positively true ONLY when 10 minutes passed, the window closed, or the same window is readable and shows
     * another site or a page without that code field/widget and without the code. Another app in front, hidden URL bar,
     * unknown site, or a code field reporting no text NEVER ends the fill.
     */
    static boolean shouldEndFill(String frontPkg, int frontWindowId, String currentSite, boolean treeReadable,
                                 List<String> visibleTexts, List<String> editableTexts, List<Box> pageBoxes,
                                 boolean windowClosed, FilledState state, long nowMs) {
        if (state == null) return false;
        if (!state.active(nowMs) || windowClosed) return true;
        String pkg = clean(frontPkg);
        if (pkg == null || !eq(pkg, state.pkg)) return false;
        return !windowShowsCode(state, currentSite, treeReadable, visibleTexts, editableTexts, pageBoxes);
    }

    static boolean shouldEndFill(String frontPkg, int frontWindowId, String currentSite, boolean treeReadable,
                                 List<String> visibleTexts, List<String> editableTexts,
                                 FilledState state, long nowMs) {
        return shouldEndFill(frontPkg, frontWindowId, currentSite, treeReadable,
                visibleTexts, editableTexts, Collections.<Box>emptyList(), false, state, nowMs);
    }

    private static Pattern spacedPattern(String compact) {
        if (compact == null || compact.length() < 4 || compact.length() > 10) return null;
        StringBuilder regex = new StringBuilder("(?<![\\p{L}\\d])");
        for (int i = 0; i < compact.length(); i++) {
            if (i > 0) regex.append("[\\s\\-]?");
            regex.append(Pattern.quote(String.valueOf(compact.charAt(i))));
        }
        regex.append("(?![\\p{L}\\d])");
        return Pattern.compile(regex.toString());
    }

    // ------------------------------------------------------------------ 5. scam warning (outgoing text & pictures)

    private static final Pattern SCAM_OTP_WORDS = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:otp|o\\.t\\.p\\.?|one[- ]time\\s+(?:code|password|passcode|pin)"
                    + "|verification\\s+code|verify\\s+code|security\\s+code|login\\s+code|log\\s+in\\s+code"
                    + "|sign[- ]?in\\s+code|2fa(?:\\s+code)?|two[- ]factor(?:\\s+code)?|mfa(?:\\s+code)?"
                    + "|auth(?:entication)?\\s+code|sms\\s+code|confirmation\\s+code|passcode|recovery\\s+code"
                    + "|secret\\s+code|whatsapp\\s+code|bank\\s+code|ओटीपी|ஓடிபி)(?![\\p{L}])");

    /** Ordinary numbers that must NEVER trigger the scam warning on their own. */
    private static final Pattern ORDINARY_NUMBER = Pattern.compile(
            "(?i)(?:Rs\\.?|INR|₹|USD|\\$|EUR|€|GBP|£)\\s*\\d[\\d,]*(?:\\.\\d{1,2})?"
                    + "|\\b\\d[\\d,]*(?:\\.\\d{1,2})?\\s*(?:Rs\\.?|INR|USD|EUR|GBP|rupees?|dollars?|euros?|pounds?|bucks)\\b"
                    + "|\\b(?:price|cost|total|bill|rent|fee|salary|mrp|amount)\\s*(?:is|of|:|=)?\\s*(?:Rs\\.?|INR|₹|\\$|€|£)?\\s*\\d[\\d,]*(?:\\.\\d{1,2})?"
                    + "|(?:\\+\\d{1,3}[\\s\\-]?)?\\b\\d{3}[\\s\\-]\\d{3}[\\s\\-]\\d{4}\\b"
                    + "|\\+?\\d{10,15}\\b"
                    + "|\\b(?:call|phone|mobile|tel|number|contact|reach)\\s*(?:me\\s+)?(?:on|at|is|:)?\\s*\\+?\\d[\\d\\s\\-()]{5,}\\d"
                    + "|\\b\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}\\b|\\b\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}\\b"
                    + "|\\b(?:19|20)\\d{2}\\b"
                    + "|\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\s*(?:am|pm)?\\b"
                    + "|\\b(?:door|flat|apt|apartment|house|home|room|plot|block|floor|street|lane|gate|suite|unit|box"
                    + "|order|invoice|receipt|ticket|flight|train|bus|seat|pnr|booking|tracking|meeting|promo|coupon"
                    + "|pin\\s*code|pincode|zip\\s*code|zip|postal\\s*code|postcode|area\\s*code|ext|extension|page|chapter|line|step|ref)"
                    + "\\s*(?:code|no\\.?|num\\.?|number|#|:|=)?\\s*[A-Z0-9\\-]{2,12}\\b");

    /**
     * True when an outgoing message contains a code from a recent notification OR explicit OTP/verification wording
     * with code digits. Ordinary numbers, meeting codes, order codes and promo codes return false unless matching a
     * recent notification code.
     */
    static boolean needsScamWarning(String outgoingText, Collection<String> recentCodes) {
        if (outgoingText == null || outgoingText.trim().isEmpty()) return false;
        if (matchesAnyRecentCode(outgoingText, recentCodes)) return true;
        String stripped = NON_OTP_CODE.matcher(outgoingText).replaceAll(" ");
        if (!SCAM_OTP_WORDS.matcher(stripped).find()) return false;
        String withoutOrdinary = ORDINARY_NUMBER.matcher(stripped).replaceAll(" ");
        return OtpCopy.firstCode(withoutOrdinary) != null;
    }

    /** True when text contains any code from recent notifications as a standalone token (not inside a phone number). */
    static boolean matchesAnyRecentCode(String text, Collection<String> recentCodes) {
        if (text == null || text.isEmpty() || recentCodes == null || recentCodes.isEmpty()) return false;
        for (String code : recentCodes) {
            if (code == null || code.trim().isEmpty()) continue;
            String raw = code.trim();
            if (containsStandalone(text, raw)) return true;
            String compact = raw.replaceAll("[\\s\\-]", "");
            if (compact.length() >= 4 && !compact.equals(raw) && containsStandalone(text, compact)) return true;
            int dash = raw.indexOf('-');
            if (dash > 0 && dash <= 3 && raw.substring(0, dash).matches("[A-Z]{1,3}")
                    && raw.substring(dash + 1).matches("\\d{4,8}")) {
                String digits = raw.substring(dash + 1);
                if (containsStandalone(text, digits)) return true;
                Pattern spacedDigits = spacedPattern(digits);
                if (spacedDigits != null && spacedDigits.matcher(text).find()) return true;
            }
            Pattern spaced = spacedPattern(compact);
            if (spaced != null && spaced.matcher(text).find()) return true;
        }
        return false;
    }

    private static boolean containsStandalone(String text, String token) {
        return token != null && token.length() >= 4 && standalonePattern(token).matcher(text).find();
    }

    /**
     * Detects a one-time code on a screenshot even WITHOUT words like "OTP":
     * 1) Matches any recent notification code, OR
     * 2) Shows a bare split/prefixed code ("482 917", "G-482913") or code digits paired with sign-in/"don't share"
     *    phrasing (excluding ordinary prices, phone numbers, dates, door/order/postal numbers).
     */
    static boolean screenTextHasBareCode(String nodeText, Collection<String> recentCodes) {
        if (nodeText == null || nodeText.trim().isEmpty()) return false;
        if (matchesAnyRecentCode(nodeText, recentCodes)) return true;
        String trimmed = nodeText.trim();
        String withoutOrdinary = ORDINARY_NUMBER.matcher(NON_OTP_CODE.matcher(trimmed).replaceAll(" ")).replaceAll(" ").trim();
        if (withoutOrdinary.isEmpty()) return false;
        if (trimmed.matches("(?:\\d{3}[ -]\\d{3}|\\d{2} \\d{2} \\d{2}|[A-Z]{1,3}-\\d{4,8})")) return true;
        String code = OtpCopy.firstCode(withoutOrdinary);
        if (code != null) {
            String low = withoutOrdinary.toLowerCase(Locale.ROOT);
            if (low.contains("do not share") || low.contains("don't share") || low.contains("don\u2019t share")
                    || low.contains("never share") || low.contains("to sign in") || low.contains("to log in")
                    || low.contains("to verify") || low.contains("to confirm")
                    || low.matches("(?s).*\\b(?:use|enter)\\s+\\S*\\d{4,8}.*")
                    || low.matches("(?s).*\\b(?:valid|expires?)\\s+(?:for|in)\\s+\\d+\\s*(?:min|sec|minute|second).*")) {
                return true;
            }
        }
        return false;
    }

    /** Prepends the scam warning as the first line of a send card (never duplicating it). */
    static String withScamWarning(String warning, String cardText) {
        String w = clean(warning);
        String c = clean(cardText);
        if (w == null) return cardText;
        if (c == null) return w;
        if (c.startsWith(w)) return c;
        return w + "\n\n" + c;
    }

    // ------------------------------------------------------------------ 6. sensitive draft filter (codes & passwords)

    private static final Pattern PASSWORD_EXPLICIT = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:password|passwd|pwd|passcode|passphrase|secret\\s*key|api\\s*key"
                    + "|mpin|tpin|upi\\s*pin|atm\\s*pin|card\\s*pin|bank\\s*pin|cvv|cvc)"
                    + "(?>\\s*(?:is\\b|=|:|-)|\\s+)"
                    + "(?!\\s*(?:for|on|of|to|in|at|by|with|from|reset|change|changed|update"
                    + "|help|manager|field|box|screen|page|recovery|recover|please|not|doesn['\u2019]?t|won['\u2019]?t"
                    + "|can['\u2019]?t|check|issue|problem|wrong|expired|forgotten|forgot|again|now|yet|here|there)\\b)"
                    + "\\s*\\S+");

    /**
     * True when draft text holds a recent one-time code, OTP wording with code digits, or a password/PIN value,
     * so it must never be kept in memory or on disk. Ordinary messages (including "help me reset my password") return false.
     */
    static boolean isSensitiveDraft(String text, Collection<String> recentCodes) {
        if (isBlank(text)) return false;
        if (matchesAnyRecentCode(text, recentCodes)) return true;
        if (needsScamWarning(text, recentCodes)) return true;
        return PASSWORD_EXPLICIT.matcher(text).find();
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isBlank(String s) { return s == null || s.trim().isEmpty(); }
    private static String clean(String s) { return isBlank(s) ? null : s.trim(); }
    private static String safe(String s) { return s == null ? "" : s; }
    private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }
}
