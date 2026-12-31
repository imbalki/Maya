package app.maya;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java rules for one-time codes: own-words gating, bank/payment copy-only policy, code-field and split-box
 * matching, target re-verification, digit redaction after fill, and scam warnings on outgoing messages and kept
 * screenshots. Never logs and never returns code digits in user/AI messages.
 */
final class OtpRules {
    static final String REASON_BANK_APP = "Bank and payment apps stay copy-only.";
    static final String REASON_PAY_PAGE = "Payment and card pages stay copy-only.";
    static final String REASON_PAY_MSG = "Bank, payment, card, UPI, transfer or PIN codes stay copy-only.";
    static final String REASON_UNSURE = "Maya isn't sure this isn't a bank or payment screen, so it stays copy-only.";
    static final String REASON_NO_FIELD = "No code field is in front, so Maya copied it instead.";
    static final String REASON_BOX_MISMATCH = "The code length didn't match the boxes on screen, so Maya copied it instead.";

    static final String SCREEN_CHANGED = "Not filled in: the screen or code field changed before Maya could type it. Nothing was typed.";
    static final String SCREENSHOT_BLOCKED = "Screenshot not taken: this screen still shows a one-time code Maya filled in. Use read_screen instead.";

    private OtpRules() {
    }

    // ------------------------------------------------------------------ 1. own-words gating

    private static final Pattern NON_OTP_CODE = Pattern.compile(
            "(?iu)\\b(?:pin\\s*code|pincode|zip\\s*code|zipcode|postal\\s*code|post\\s*code|area\\s*code"
                    + "|country\\s*code|dialling\\s*code|dialing\\s*code|promo\\s*code|coupon\\s*code"
                    + "|discount\\s*code|voucher\\s*code|gift\\s*code|referral\\s*code|invite\\s*code"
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

    private static final Pattern FILL_VERB = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:fill(?:\\s+in|\\s+out)?|auto[- ]?fill|use|enter|put(?:\\s+in)?|type(?:\\s+in)?"
                    + "|insert|input|apply|भरो|डालो|நிரப்பு|போடு)(?![\\p{L}])");

    private static final Pattern COPY_ONLY_VERB = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:just|only)\\s+copy|copy\\s+only|copy\\s+(?:it\\s+)?(?:to|onto)\\s+(?:the\\s+)?clipboard"
                    + "|don['\u2019]?t\\s+fill|do\\s+not\\s+fill|don['\u2019]?t\\s+type|do\\s+not\\s+type)(?![\\p{L}])");

    /** True only when the user's own words ask Maya for a one-time code (never page/message text). */
    static boolean asksForCode(String ownWords) {
        if (ownWords == null || ownWords.trim().isEmpty()) return false;
        String[] messages = ownWords.split(SendRules.NEXT_MESSAGE + "|\\n");
        for (int k = messages.length - 1; k >= 0; k--) {
            String raw = messages[k] == null ? "" : messages[k].trim();
            if (raw.isEmpty()) continue;
            String stripped = NON_OTP_CODE.matcher(raw).replaceAll(" ");
            String withoutNeg = NO_CODE.matcher(stripped).replaceAll(" ; ");
            if (CODE_ASK.matcher(withoutNeg).find()) return true;
            if (!withoutNeg.equals(stripped)) return false;
        }
        return false;
    }

    /**
     * True when the user's own words ask Maya to use or fill in a code (not copy-only).
     * Never true unless {@link #asksForCode(String)} is true.
     */
    static boolean asksToFill(String ownWords) {
        if (!asksForCode(ownWords)) return false;
        String[] messages = ownWords.split(SendRules.NEXT_MESSAGE + "|\\n");
        for (int k = messages.length - 1; k >= 0; k--) {
            String raw = messages[k] == null ? "" : messages[k].trim();
            if (raw.isEmpty()) continue;
            String stripped = NON_OTP_CODE.matcher(raw).replaceAll(" ");
            String withoutNeg = NO_CODE.matcher(stripped).replaceAll(" ; ");
            if (!CODE_ASK.matcher(withoutNeg).find()) continue;
            if (COPY_ONLY_VERB.matcher(withoutNeg).find()) return false;
            return FILL_VERB.matcher(withoutNeg).find();
        }
        return false;
    }

    // ------------------------------------------------------------------ 2. bank / payment copy-only

    private static final Pattern BANK_OR_PAY_APP = Pattern.compile(
            "(?i)(?:bank|bnk|pay(?:ment|tm|pal|u|zapp|oneer|sera)?|upi|wallet|bhim|gpay|paisa|phonepe|cred"
                    + "|razorpay|stripe|venmo|cashapp|zelle|wise|revolut|monzo|chase|hdfc|icici|sbi|axis|kotak"
                    + "|hsbc|citi|amex|barclays|natwest|wellsfargo|bofa|capitalone|discover|finance|fintech"
                    + "|broker|trading|crypto|coinbase|binance|zerodha|groww|mobikwik|freecharge|bharatpe"
                    + "|juspay|ccavenue|billdesk|cashfree|idfc|indusind|yesbank|pnb|canara|rblbank|idbi"
                    + "|bandhan|federalbank|scb|dreamplug|slice|jupiter|fi\\.money|niyo)");

    private static final Pattern PAY_SITE = Pattern.compile(
            "(?i)(?:bank|pay(?:ment|tm|pal|u|oneer|zapp)?|checkout|billing|3ds|3dsecure|securepay|acs\\."
                    + "|verifiedbyvisa|mastercard|rupay|upi|netbanking|razorpay|stripe|adyen|billdesk"
                    + "|ccavenue|juspay|cashfree|hdfc|icici|sbi|axis|kotak|amex|chase|citi|hsbc|visa|card)");

    private static final Pattern PAY_PAGE_TEXT = Pattern.compile(
            "(?i)(?:3[- ]?d\\s*secure|verified\\s+by\\s+visa|mastercard\\s+id\\s*check|safekey|paysecure"
                    + "|card\\s+payment|credit\\s+card|debit\\s+card|card\\s+number|card\\s+ending|\\bcvv\\b|\\bcvc\\b"
                    + "|expir(?:y|ation)\\s+date|\\bpay\\s+now\\b|complete\\s+payment|confirm\\s+payment"
                    + "|authori[sz]e\\s+(?:this\\s+)?(?:payment|transaction)|payment\\s+of|net\\s*banking"
                    + "|internet\\s+banking|mobile\\s+banking|\\bupi\\b|bank\\s+transfer|wire\\s+transfer"
                    + "|fund\\s+transfer|money\\s+transfer|send\\s+money|add\\s+money|\\b(?:imps|neft|rtgs)\\b"
                    + "|\\bmerchant\\b|\\btransaction\\b|\\btxn\\b|\\b(?:mpin|tpin|atm\\s*pin|upi\\s*pin)\\b"
                    + "|\\b(?:enter|your|card|bank|debit|credit|wallet|[46][- ]?digit)\\s+pin\\b|\\bpin\\s+(?:number|required)\\b"
                    + "|\\ba/c\\b|account\\s+ending)");

    private static final Pattern CURRENCY_AMOUNT = Pattern.compile(
            "(?i)(?:Rs\\.?\\s*|INR\\s*|₹\\s*|USD\\s*|\\$\\s*|EUR\\s*|€\\s*|GBP\\s*|£\\s*|AED\\s*|AUD\\s*|CAD\\s*|SGD\\s*)"
                    + "\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?"
                    + "|\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?\\s*(?:Rs\\.?|INR|USD|EUR|GBP|rupees?|dollars?)\\b");

    private static final Pattern PAY_MSG_WORD = Pattern.compile(
            "(?i)(?:\\b(?:pay|paid|payment|payments|purchase|merchant|checkout|spent|charged|debited|credited"
                    + "|txn|transaction|amount|transfer|imps|neft|rtgs|wire|remit|beneficiary|payee"
                    + "|withdraw|withdrawal|fund|funds|upi|vpa|bhim|card|visa|mastercard|rupay|amex|cvv"
                    + "|net\\s*banking|netbanking|internet\\s+banking|mobile\\s+banking|bank|banking"
                    + "|ifsc|iban|swift|mpin|tpin|account\\s+ending|card\\s+ending|bill|wallet)\\b"
                    + "|\\ba/c\\b|\\bxx\\d{3,4}\\b"
                    + "|@[a-z0-9]*(?:ok(?:sbi|icici|hdfcbank|axis)|ybl|ibl|axl|paytm|upi)\\b"
                    + "|(?<![a-z])pin(?![a-z])(?!\\s*code))");

    private static final Pattern BANK_SENDER = Pattern.compile(
            "(?i)(?:bank|bnk|bk$|hdfc|icici|sbi|axis|kotak|paytm|phonepe|gpay|razorpay|paypal|stripe"
                    + "|amex|chase|citi|hsbc|upi|pay|card|visa|rupay|cred|bhim|mobikwik|yesbnk|idfc"
                    + "|indus|pnb|canbnk|fedbnk|rbl|idbi|juspay|billdk|ccaven|payu)");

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

    static boolean isPaymentOrCardPage(String site, String pageTitle, String screenText) {
        if (site != null && PAY_SITE.matcher(site).find()) return true;
        if (pageTitle != null && PAY_PAGE_TEXT.matcher(pageTitle).find()) return true;
        if (screenText != null) {
            if (PAY_PAGE_TEXT.matcher(screenText).find()) return true;
            if (CURRENCY_AMOUNT.matcher(screenText).find()) return true;
        }
        return false;
    }

    static boolean isBankOrPaymentMessage(String sender, String body) {
        if (sender != null && BANK_SENDER.matcher(sender.trim()).find()) return true;
        if (body == null || body.trim().isEmpty()) return true; // unsure -> copy-only
        return PAY_MSG_WORD.matcher(body).find() || CURRENCY_AMOUNT.matcher(body).find();
    }

    /**
     * Returns null only when filling is clearly safe; otherwise returns a one-line explanation of why the code stays
     * copy-only. Never returns digits.
     */
    static String copyOnlyReason(FillTarget target, String sender, String body, boolean moneyAppFlag) {
        if (target == null || !target.readable || isBlank(target.pkg)) return REASON_UNSURE;
        if (moneyAppFlag || isBankOrPaymentApp(target.pkg, target.appName)) return REASON_BANK_APP;
        if (target.inBrowser && isBlank(target.site)) return REASON_UNSURE;
        if (isPaymentOrCardPage(target.site, target.pageTitle, target.screenText)) return REASON_PAY_PAGE;
        if (isBlank(body)) return REASON_UNSURE;
        if (isBankOrPaymentMessage(sender, body)) return REASON_PAY_MSG;
        return null;
    }

    // ------------------------------------------------------------------ 3. code field & split-box detection

    /** Pure-Java snapshot of one editable box on screen. */
    static final class Box {
        final int index;
        final String viewId, className, hint, desc, text;
        final int left, top, right, bottom, maxLen;
        final boolean focused, password, editable, enabled, visible, inWeb;

        Box(int index, String viewId, String className, String hint, String desc, String text,
            int left, int top, int right, int bottom, int maxLen,
            boolean focused, boolean password, boolean editable, boolean enabled, boolean visible, boolean inWeb) {
            this.index = index;
            this.viewId = clean(viewId);
            this.className = clean(className);
            this.hint = clean(hint);
            this.desc = clean(desc);
            this.text = text;
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.maxLen = maxLen;
            this.focused = focused;
            this.password = password;
            this.editable = editable;
            this.enabled = enabled;
            this.visible = visible;
            this.inWeb = inWeb;
        }

        int width() {
            return Math.max(0, right - left);
        }

        int height() {
            return Math.max(0, bottom - top);
        }

        int centerY() {
            return (top + bottom) / 2;
        }

        String labelText() {
            StringBuilder b = new StringBuilder();
            if (viewId != null) b.append(viewId).append(' ');
            if (hint != null) b.append(hint).append(' ');
            if (desc != null) b.append(desc).append(' ');
            return b.toString().trim();
        }

        String sig() {
            return safe(viewId) + "|" + safe(className) + "|" + safe(hint) + "|" + safe(desc) + "|" + inWeb;
        }
    }

    /** Pure-Java snapshot of the app/site and code field(s) in front for card display and pre-type re-check. */
    static final class FillTarget {
        final String pkg, appName, site, pageTitle, screenText;
        final boolean inBrowser, readable, split;
        final int windowId;
        final List<Box> boxes;

        FillTarget(String pkg, String appName, String site, String pageTitle, String screenText,
                   boolean inBrowser, boolean readable, int windowId, List<Box> boxes) {
            this.pkg = clean(pkg);
            this.appName = clean(appName);
            this.site = clean(site);
            this.pageTitle = clean(pageTitle);
            this.screenText = screenText == null ? "" : screenText;
            this.inBrowser = inBrowser;
            this.readable = readable && this.pkg != null;
            this.windowId = windowId;
            this.boxes = boxes == null ? Collections.<Box>emptyList() : Collections.unmodifiableList(new ArrayList<>(boxes));
            this.split = this.boxes.size() > 1;
        }

        boolean hasField() {
            return readable && !boxes.isEmpty();
        }

        /** Human app name or site host for the card; null if unknown. */
        String destLabel() {
            if (inBrowser) return site != null ? site : null;
            return appName != null ? appName : pkg;
        }

        String fieldSignature() {
            StringBuilder b = new StringBuilder();
            b.append(windowId).append('|').append(split).append('|').append(boxes.size());
            for (Box box : boxes) b.append('#').append(box.sig());
            return b.toString();
        }

        /**
         * True only when the exact same app (and site, if in a browser) and the exact same code field(s) are still
         * in front right before typing.
         */
        boolean sameTarget(FillTarget other) {
            if (!readable || other == null || !other.readable) return false;
            if (!eq(pkg, other.pkg) || inBrowser != other.inBrowser) return false;
            if (inBrowser) {
                if (site == null || other.site == null || !site.equalsIgnoreCase(other.site)) return false;
            }
            if (windowId != other.windowId || split != other.split || boxes.size() != other.boxes.size() || boxes.isEmpty()) {
                return false;
            }
            return fieldSignature().equals(other.fieldSignature());
        }
    }

    private static final Pattern CODE_FIELD_HINT = Pattern.compile(
            "(?i)(?:\\botp\\b|one[- ]?time|verification|verify|passcode|\\b2fa\\b|\\bmfa\\b|security\\s*code"
                    + "|sms\\s*code|login\\s*code|auth\\s*code|confirm(?:ation)?\\s*code|\\bcode\\b|digit\\s*[1-8]|\\btoken\\b)");

    private static final Pattern CODE_SCREEN_HINT = Pattern.compile(
            "(?i)(?:enter\\s+(?:the\\s+|your\\s+)?(?:[4-8][- ]?digit\\s+)?(?:verification\\s+|security\\s+|login\\s+|one[- ]?time\\s+|sms\\s+)?code"
                    + "|verification\\s+code|one[- ]?time\\s+(?:code|password|passcode)|\\botp\\b|\\b2fa\\b|two[- ]factor"
                    + "|we\\s+sent\\s+(?:a\\s+|you\\s+a\\s+)?code|sent\\s+a\\s+[4-8][- ]?digit\\s+code"
                    + "|check\\s+your\\s+(?:messages|sms|email|inbox|phone)|security\\s+code|confirm(?:ation)?\\s+code"
                    + "|[4-8][- ]?digit\\s+code)");

    private static final Pattern NON_CODE_FIELD = Pattern.compile(
            "(?i)(?:\\bsearch\\b|url_bar|omnibox|address_bar|location_bar|email|e-mail|username|user_name"
                    + "|first_?name|last_?name|full_?name|password|passwd|pwd|card_?number|\\bcvv\\b|\\bcvc\\b"
                    + "|expir(?:y|ation)|\\bmm\\s*/\\s*yy\\b|\\bmonth\\b|\\byear\\b|\\bday\\b|zip\\s*code|postal"
                    + "|pin\\s*code|pincode|delivery|address|phone\\s*number|mobile\\s*number|message|caption"
                    + "|reply|comment|subject|compose|promo|coupon|voucher|discount|referral)");

    private static final Pattern SPLIT_DISALLOWED_BOX = Pattern.compile(
            "(?i)(?:\\bmm\\b|\\byy\\b|\\byyyy\\b|\\bdd\\b|month|year|day|cvv|cvc|card|email|password|search|phone|zip)");

    /**
     * Selects either a horizontal row of split single-digit boxes (ordered left-to-right) or a single code field.
     * Returns an empty list when no code field is in front.
     */
    static List<Box> selectCodeBoxes(List<Box> editables, String screenText, int codeLength) {
        if (editables == null || editables.isEmpty()) return Collections.emptyList();
        List<Box> usable = new ArrayList<>();
        for (Box b : editables) {
            if (b == null || !b.visible || !b.enabled || !b.editable) continue;
            usable.add(b);
        }
        if (usable.isEmpty()) return Collections.emptyList();

        boolean screenSaysCode = screenText != null && CODE_SCREEN_HINT.matcher(screenText).find();

        // 1. Check for horizontally aligned split boxes (one character/digit each)
        List<Box> splitRow = findSplitRow(usable, screenSaysCode, codeLength);
        if (!splitRow.isEmpty()) return splitRow;

        // 2. Otherwise look for a single code field
        List<Box> explicit = new ArrayList<>();
        List<Box> plain = new ArrayList<>();
        for (Box b : usable) {
            String lbl = b.labelText();
            boolean explicitCode = CODE_FIELD_HINT.matcher(lbl).find();
            if (b.password && !explicitCode) continue;
            if (NON_CODE_FIELD.matcher(lbl).find() && !explicitCode) continue;
            if (explicitCode) explicit.add(b);
            else plain.add(b);
        }
        if (explicit.size() == 1) return Collections.singletonList(explicit.get(0));
        if (explicit.size() > 1) {
            for (Box b : explicit) if (b.focused) return Collections.singletonList(b);
            return Collections.singletonList(explicit.get(0));
        }
        if (screenSaysCode) {
            for (Box b : plain) if (b.focused) return Collections.singletonList(b);
            if (plain.size() == 1) return Collections.singletonList(plain.get(0));
        }
        return Collections.emptyList();
    }

    private static List<Box> findSplitRow(List<Box> usable, boolean screenSaysCode, int codeLength) {
        List<Box> candidates = new ArrayList<>();
        for (Box b : usable) {
            String lbl = b.labelText();
            if (SPLIT_DISALLOWED_BOX.matcher(lbl).find() && !CODE_FIELD_HINT.matcher(lbl).find()) continue;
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
                if (CODE_FIELD_HINT.matcher(b.labelText()).find()) anyCodeLabel = true;
                if (b.focused) anyFocused = true;
                if (b.maxLen != 1) allMaxOne = false;
            }
            boolean matchesLen = codeLength > 0 && row.size() == codeLength;
            if (!matchesLen && !anyCodeLabel && !screenSaysCode && !allMaxOne) continue;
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
        // boxes must sit side-by-side left-to-right (not stacked on top of each other)
        for (int i = 1; i < row.size(); i++) {
            if (row.get(i).left <= row.get(i - 1).left) return false;
        }
        return true;
    }

    /**
     * Normalizes a code for typing into either split boxes or a single field.
     * Returns null when split box count does not match the code length (do not guess; fall back to copy-only).
     */
    static String codeCharsForBoxes(String code, int boxCount, boolean split, String screenText) {
        if (code == null || code.trim().isEmpty()) return null;
        String raw = code.trim();
        // Split digit runs like "482 917", "482-917", "12 34 56" -> "482917"
        String compact = raw.matches("\\d+(?:[ -]\\d+)+") ? raw.replaceAll("[ -]", "") : raw;
        // Prefixed code like "G-482913": strip prefix when split boxes match the digit count or screen shows "G-"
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
        if (split) {
            return compact.length() == boxCount ? compact : null;
        }
        return compact;
    }

    /** Formats the one fill card naming who sent the message and which app or site gets the code (never digits). */
    static String fillCardText(String template, String sender, String destination) {
        String from = clean(sender);
        if (from == null) from = "a message";
        String dest = clean(destination);
        if (dest == null) dest = "this screen";
        return String.format(Locale.ROOT, template, from, dest);
    }

    // ------------------------------------------------------------------ 4. post-fill redaction (zero digit leaks)

    /** In-memory record of the last code Maya filled directly; never written to disk or logs. */
    static final class FilledState {
        final String pkg;
        final String rawCode;
        final String compactCode;
        final boolean split;
        final long filledAt;

        FilledState(String pkg, String rawCode, String typedCode, boolean split, long filledAt) {
            this.pkg = clean(pkg);
            this.rawCode = rawCode == null ? "" : rawCode.trim();
            this.compactCode = typedCode == null ? "" : typedCode.trim();
            this.split = split;
            this.filledAt = filledAt;
        }

        boolean active(long nowMs) {
            return nowMs >= filledAt && nowMs - filledAt <= OtpCopy.WINDOW_MS
                    && (!rawCode.isEmpty() || !compactCode.isEmpty());
        }
    }

    /** Replaces the filled code (raw, compact, or spaced/dashed variants) with [code hidden]. */
    static String redact(String text, FilledState state, long nowMs) {
        if (text == null || text.isEmpty() || state == null || !state.active(nowMs)) return text;
        String out = text;
        if (!state.rawCode.isEmpty()) out = out.replace(state.rawCode, "[code hidden]");
        if (!state.compactCode.isEmpty()) {
            out = out.replace(state.compactCode, "[code hidden]");
            // Spaced/dashed forms like "482 917", "482-917", "4 8 2 9 1 7"
            Pattern spaced = spacedPattern(state.compactCode);
            if (spaced != null) out = spaced.matcher(out).replaceAll("[code hidden]");
        }
        return out;
    }

    /** True when a UI node's text should be hidden in read_screen after a fill. */
    static boolean shouldHideNodeText(String nodePkg, boolean editable, String nodeText, FilledState state, long nowMs) {
        if (state == null || !state.active(nowMs) || nodeText == null || nodeText.trim().isEmpty()) return false;
        if (!nodeText.equals(redact(nodeText, state, nowMs))) return true;
        if (editable && state.split && eq(clean(nodePkg), state.pkg)) {
            String t = nodeText.trim();
            if (t.length() == 1 && (state.compactCode.indexOf(t.charAt(0)) >= 0 || Character.isDigit(t.charAt(0)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Blocks screenshots while the filled app is still showing the filled code (or its tree is unreadable),
     * so pictures sent to the AI never contain the digits.
     */
    static boolean shouldBlockScreenshot(String frontPkg, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts,
                                         FilledState state, long nowMs) {
        if (state == null || !state.active(nowMs)) return false;
        if (!eq(clean(frontPkg), state.pkg)) return false;
        if (!treeReadable) return true;
        if (visibleTexts != null) {
            for (String t : visibleTexts) {
                if (t != null && !t.equals(redact(t, state, nowMs))) return true;
            }
        }
        if (editableTexts != null) {
            int singleCharMatches = 0;
            for (String t : editableTexts) {
                if (t == null) continue;
                if (!t.equals(redact(t, state, nowMs))) return true;
                String trimmed = t.trim();
                if (state.split && trimmed.length() == 1
                        && (state.compactCode.indexOf(trimmed.charAt(0)) >= 0 || Character.isDigit(trimmed.charAt(0)))) {
                    singleCharMatches++;
                }
            }
            if (state.split && singleCharMatches >= 1) return true;
        }
        return false;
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

    private static final Pattern GENERIC_CODE_WORD = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:my|the|your|this|that|here(?:'s|\\s+is)?(?:\\s+the|\\s+my)?)\\s+code"
                    + "|code\\s*(?:is|:|=|-)|code)(?![\\p{L}])");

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
                    + "|order|invoice|receipt|ticket|flight|train|bus|seat|pnr|booking|tracking|pin\\s*code|pincode"
                    + "|zip\\s*code|zip|postal\\s*code|postcode|area\\s*code|ext|extension|page|chapter|line|step|ref)"
                    + "\\s*(?:no\\.?|num\\.?|number|#|:|=)?\\s*[A-Z0-9\\-]{2,12}\\b");

    private static final Pattern SHOP_SCREEN = Pattern.compile(
            "(?i)(?:add\\s+to\\s+cart|buy\\s+now|add\\s+to\\s+bag|in\\s+stock|out\\s+of\\s+stock|delivery\\s+by|pin\\s*code\\s+for\\s+delivery|free\\s+delivery)");

    /**
     * True when an outgoing message contains a code from a recent notification OR OTP/verification wording with
     * code digits. Ordinary numbers (prices, phone numbers, dates, door numbers, postal PINs) return false.
     */
    static boolean needsScamWarning(String outgoingText, Collection<String> recentCodes) {
        if (outgoingText == null || outgoingText.trim().isEmpty()) return false;
        if (matchesAnyRecentCode(outgoingText, recentCodes)) return true;
        String stripped = NON_OTP_CODE.matcher(outgoingText).replaceAll(" ");
        boolean hasOtpWord = SCAM_OTP_WORDS.matcher(stripped).find() || GENERIC_CODE_WORD.matcher(stripped).find();
        if (!hasOtpWord) return false;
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
            if (compact.length() >= 4 && !compact.equals(raw)) {
                if (containsStandalone(text, compact)) return true;
            }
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
        if (token == null || token.length() < 4) return false;
        Pattern p = Pattern.compile("(?<![\\p{L}\\d])" + Pattern.quote(token) + "(?![\\p{L}\\d])");
        return p.matcher(text).find();
    }

    /**
     * Detects a one-time code on a screenshot even WITHOUT words like "OTP" or "verification code":
     * 1) Matches any recent notification code, OR
     * 2) Shows a bare split/prefixed/standalone code (e.g. "482 917", "G-482913", or standalone "482917" on a
     *    non-shop screen), OR
     * 3) Shows code digits with short sign-in / "don't share" / "valid for" phrasing.
     * Ordinary numbers (prices, phone numbers, dates, door numbers, postal PINs) return false.
     */
    static boolean screenTextHasBareCode(String nodeText, String fullScreenText, Collection<String> recentCodes) {
        if (nodeText == null || nodeText.trim().isEmpty()) return false;
        if (matchesAnyRecentCode(nodeText, recentCodes)) return true;
        String trimmed = nodeText.trim();
        String withoutOrdinary = ORDINARY_NUMBER.matcher(NON_OTP_CODE.matcher(trimmed).replaceAll(" ")).replaceAll(" ").trim();
        if (withoutOrdinary.isEmpty()) return false;

        // Split code ("482 917", "482-917", "12 34 56") or prefixed ("G-482913") anywhere in node
        if (trimmed.matches("(?:\\d{3}[ -]\\d{3}|\\d{2} \\d{2} \\d{2}|[A-Z]{1,3}-\\d{4,8})")) {
            return true;
        }
        boolean isShop = fullScreenText != null && SHOP_SCREEN.matcher(fullScreenText).find();
        // Standalone 6-digit code (not a round hundred like 500000, not a shop/postal screen)
        if (!isShop && trimmed.matches("\\d{6}") && !trimmed.endsWith("000")) {
            return true;
        }
        // Code digits paired with code-delivery phrasing (even without the words "OTP" or "verification code")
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

    // ------------------------------------------------------------------ helpers

    private static boolean isBlank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static String clean(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
