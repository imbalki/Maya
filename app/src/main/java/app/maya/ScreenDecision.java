package app.maya;

import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One payment (and later delete) decision for phone taps, swipes, Enter, the browser and its dialogs.
 * Input is the control's words, id and type plus facts from the whole visible screen or page, not only ancestors.
 * Screen reading is bounded: {@link #MAX_NODES} visible nodes and {@link #MAX_CHARS} characters, depth
 * {@link #MAX_DEPTH}. A typical screen is tens of nodes; the walk stays a few milliseconds.
 */
final class ScreenDecision {
    private ScreenDecision() {
    }

    static final int MAX_NODES = 80;
    static final int MAX_CHARS = 2500;
    static final int MAX_DEPTH = 12;

    /** PERSON: the person pays (hands-on, no Approve). NAV: silent navigation. SILENT: ordinary. */
    enum Outcome { PERSON, NAV, SILENT }

    /**
     * What was judged before a wait, compared just before the press.
     * {@code button} is {@link #buttonKey(String, String)} (digits in the label become #).
     */
    static final class Judged {
        final String button;
        final Outcome pay;
        final boolean paymentSigns, checkoutPage, deleteSigns, deleteAsk;

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage) {
            this(button, pay, paymentSigns, checkoutPage, false, false);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk) {
            this.button = button == null ? "" : button;
            this.pay = pay == null ? Outcome.SILENT : pay;
            this.paymentSigns = paymentSigns;
            this.checkoutPage = checkoutPage;
            this.deleteSigns = deleteSigns;
            this.deleteAsk = deleteAsk;
        }
    }

    /** App plus label, with digits dropped so a "Skip in 5" countdown still matches. */
    static String buttonKey(String pkg, String label) {
        String l = label == null ? "" : label.replaceAll("\\p{Nd}+", "#");
        return (pkg == null ? "" : pkg) + "|" + l;
    }

    /**
     * True when the control and screen facts are still what was judged.
     * The press path also refuses {@link Outcome#PERSON} on the current control.
     */
    static boolean stillTheSame(Judged judged, Judged now) {
        if (judged == null || now == null) return false;
        return judged.button.equals(now.button)
                && judged.pay == now.pay
                && judged.paymentSigns == now.paymentSigns
                && judged.checkoutPage == now.checkoutPage
                && judged.deleteSigns == now.deleteSigns
                && judged.deleteAsk == now.deleteAsk;
    }

    static final class Control {
        final String words, id, type;
        final boolean slider, search, enter;

        Control(String words, String id, String type, boolean slider, boolean search, boolean enter) {
            this.words = words == null ? "" : words.trim();
            this.id = id == null ? "" : id;
            this.type = type == null ? "" : type;
            this.slider = slider;
            this.search = search;
            this.enter = enter;
        }

        boolean noLabel() {
            return words.isEmpty();
        }
    }

    static final class Screen {
        final String title, text, url, form;
        final boolean shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns, deleteSigns;

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns) {
            this.title = title == null ? "" : title;
            this.text = text == null ? "" : text;
            this.url = url == null ? "" : url;
            this.form = form == null ? "" : form;
            this.shopOrPayApp = shopOrPayApp;
            this.readable = readable;
            this.checkoutPage = checkoutPage;
            this.paymentSigns = paymentSigns;
            this.addressSigns = addressSigns;
            this.deleteSigns = deleteSigns;
        }
    }

    static Control control(String words, String id, String type, boolean slider, boolean search, boolean enter) {
        return new Control(words, id, type, slider, search, enter);
    }

    static Control control(List<String> labels, String id, boolean enter, boolean slider, boolean search) {
        StringBuilder b = new StringBuilder();
        if (labels != null) {
            for (String l : labels) {
                if (l == null || l.trim().isEmpty()) continue;
                if (b.length() > 0) b.append(' ');
                b.append(l.trim());
            }
        }
        String type = enter ? "enter" : slider ? "slider" : "button";
        return control(b.toString(), id, type, slider, search, enter);
    }

    /**
     * Builds screen facts from a title and the visible node texts, already bounded by the caller to
     * {@link #MAX_NODES}. {@code payForm} is a payment form the page itself marked.
     */
    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp,
                         boolean payForm) {
        StringBuilder text = new StringBuilder();
        int n = 0;
        if (nodes != null) {
            for (String t : nodes) {
                if (t == null) continue;
                String s = t.trim();
                if (s.isEmpty()) continue;
                if (n >= MAX_NODES || text.length() >= MAX_CHARS) break;
                n++;
                if (text.length() > 0) text.append('\n');
                int room = MAX_CHARS - text.length();
                if (room <= 0) break;
                text.append(s.length() <= room ? s : s.substring(0, room));
            }
        }
        String body = text.toString();
        String all = (title == null ? "" : title) + "\n" + body + "\n" + (url == null ? "" : url) + "\n"
                + (form == null ? "" : form);
        boolean readable = (title != null && !title.trim().isEmpty()) || body.length() > 0;
        boolean checkout = checkoutPage(url, title, all);
        boolean pay = payForm || paymentSigns(all);
        boolean addr = addressSigns(all);
        boolean del = deleteSigns(all);
        return new Screen(title, body, url, form, shopOrPayApp, readable, checkout, pay, addr, del);
    }

    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp) {
        return screen(title, nodes, url, form, shopOrPayApp, false);
    }

    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm) {
        Screen s = screen(title, nodes, url, form, shopOrPayApp, payForm);
        if (!deleteForm || s.deleteSigns) return s;
        return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, s.readable, s.checkoutPage, s.paymentSigns,
                s.addressSigns, true);
    }

    /**
     * Browser page facts: title, address and form, plus whether the page itself marked a payment form.
     * A shop host with no title or form is unreadable, so a committing control does not go silently.
     */
    static Screen browserPage(String pageTitle, String url, String form, boolean payForm) {
        return browserPage(pageTitle, url, form, payForm, false);
    }

    static Screen browserPage(String pageTitle, String url, String form, boolean payForm, boolean deleteForm) {
        List<String> nodes = new java.util.ArrayList<>();
        if (pageTitle != null && !pageTitle.trim().isEmpty()) nodes.add(pageTitle.trim());
        if (form != null && !form.trim().isEmpty()) nodes.add(form.trim());
        boolean shop = payForm || shopOrPayPkg(url) || checkoutPage(url, pageTitle,
                (url == null ? "" : url) + " " + (form == null ? "" : form));
        return screen(pageTitle, nodes, url, form, shop, payForm, deleteForm);
    }

    /**
     * Visible words of one node for screen facts. View ids count only when they name checkout, payment or address.
     */
    static String nodeText(String text, String desc, String hint, String viewId) {
        StringBuilder b = new StringBuilder();
        addPart(b, text);
        addPart(b, desc);
        addPart(b, hint);
        if (viewId != null && !viewId.isEmpty()) {
            String last = viewId.substring(viewId.lastIndexOf('/') + 1).replace('_', ' ').replace('-', ' ');
            if (!last.isEmpty() && (CHECKOUT_WHERE.matcher(last).find() || PAY_SIGNS.matcher(last).find()
                    || ADDRESS_SIGNS.matcher(last).find() || DELETE_SIGNS.matcher(last).find())) {
                addPart(b, last);
            }
        }
        return b.toString();
    }

    private static void addPart(StringBuilder b, String s) {
        if (s == null) return;
        String t = s.trim();
        if (t.isEmpty()) return;
        if (b.length() > 0) b.append(' ');
        b.append(t);
    }

    static Outcome decide(Control c, Screen s) {
        if (c == null) return Outcome.PERSON;
        if (paysBuysPlaces(c)) return Outcome.PERSON;
        if (s == null) return canCommit(c) ? Outcome.PERSON : Outcome.SILENT;
        if (c.search) return isNav(c) ? Outcome.NAV : Outcome.SILENT;
        boolean commit = canCommit(c);
        if (commit && !s.readable && (s.shopOrPayApp || s.checkoutPage)) return Outcome.PERSON;
        if (commit && s.paymentSigns) return Outcome.PERSON;
        if (commit && s.checkoutPage && s.addressSigns && s.paymentSigns) return Outcome.PERSON;
        if (commit && s.checkoutPage && s.addressSigns) return Outcome.NAV;
        if (commit && s.checkoutPage) return Outcome.PERSON;
        if (isNav(c)) return Outcome.NAV;
        if (commit && s.addressSigns && !s.paymentSigns) return Outcome.NAV;
        return Outcome.SILENT;
    }

    /**
     * A confirm dialog on a checkout or payment page, or whose own words pay: cancel it and hand it to the person.
     * An earlier approval of something else must not answer it.
     */
    static boolean paymentDialog(String msg, Screen page) {
        if (page != null && (page.paymentSigns || page.checkoutPage || (page.shopOrPayApp && !page.readable))) {
            return true;
        }
        return msg != null && SafetyMode.keptDialog(msg) == SafetyMode.Kept.PAY;
    }

    /**
     * True only when the click that opened this dialog was already approved for the same kind.
     * Payment-context dialogs never inherit an earlier approval.
     */
    static boolean inheritDialogApproval(String msg, Screen page, SafetyMode.Kept approvedKept) {
        if (approvedKept == null || paymentDialog(msg, page)) return false;
        SafetyMode.Kept d = SafetyMode.keptDialog(msg);
        return d != null && d == approvedKept;
    }

    /**
     * A generic Confirm, OK or Yes on a dialog or page about deleting, removing, erasing, resetting or
     * closing an account. Back and Cancel stay silent. A dialog about something else stays silent.
     */
    static boolean deleteAsk(Control c, Screen s) {
        if (c == null || s == null || !s.deleteSigns) return false;
        if (isNav(c)) return false;
        if (c.search) return false;
        if (c.noLabel() || c.enter || c.slider) return true;
        return DELETE_CONFIRM.matcher(c.words).matches();
    }

    static boolean shopOrPayPkg(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        return p.contains("amazon") || p.contains("flipkart") || p.contains("myntra") || p.contains("meesho")
                || p.contains("snapdeal") || p.contains("shopify") || p.contains("ebay") || p.contains("walmart")
                || p.contains("phonepe") || p.contains("paytm") || p.contains("mobikwik") || p.contains("freecharge")
                || p.contains("razorpay") || p.contains("bhim") || p.contains("upi")
                || p.contains("google.android.apps.nbu") || p.contains("com.google.android.apps.nbu.paisa")
                || p.contains("swiggy") || p.contains("zomato") || p.contains("blinkit") || p.contains("instamart")
                || p.contains("ajio") || p.contains("nykaa") || p.contains("bigbasket");
    }

    static boolean paysBuysPlaces(Control c) {
        if (c == null || c.words.isEmpty()) return false;
        return SafetyMode.payTap(Collections.singletonList(c.words));
    }

    static boolean canCommit(Control c) {
        if (c == null) return false;
        if (c.slider || c.enter || c.noLabel()) return true;
        return COMMIT.matcher(c.words).matches();
    }

    static boolean isNav(Control c) {
        if (c == null) return false;
        if (!c.words.isEmpty() && NAV.matcher(c.words).matches()) return true;
        if (c.id.isEmpty()) return false;
        String id = c.id.substring(c.id.lastIndexOf('/') + 1);
        return NAV_ID.matcher(id).find();
    }

    // ------------------------------------------------------------------ words

    private static final Pattern COMMIT = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:continue|next|confirm|ok|okay|done|submit|proceed|yes|"
                    + "आगे बढ़ें|पुष्टि करें|जारी रखें|ठीक है|"
                    + "உறுதி|தொடரவும்|முடிக்க|சரி)[^\\p{L}]*$");

    private static final Pattern NAV = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|close|cancel|search|home|menu|"
                    + "cart|view cart|add to cart|checkout|check out|proceed to checkout|"
                    + "address|save address|delivery|delivery slot|quantity|qty|coupon|apply coupon|promo|"
                    + "filter|sort|"
                    + "वापस|पीछे|कार्ट|कार्ट में जोड़ें|चेकआउट|पता|डिलीवरी|कूपन|खोज|"
                    + "பின்|கார்ட்|கார்ட்டில் சேர்|செக்அவுட்|முகவரி|டெலிவரி|கூப்பன்|தேடல்)[^\\p{L}]*$");

    private static final Pattern NAV_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:back|nav|close|cancel|search|cart|checkout|address|delivery|coupon|qty|quantity)(?:$|[_.:/-])");

    private static final Pattern CHECKOUT_WHERE = Pattern.compile(
            "(?iu)(?:checkout|/pay\\b|payment|purchase|billing|kasse|paiement|"
                    + "चेकआउट|भुगतान|செக்அவுட்|செலுத்து)");

    private static final Pattern PAY_SIGNS = Pattern.compile(
            "(?iu)(?:payment method|pay with|amount payable|order (?:summary|review|total)|"
                    + "cash on delivery|\\bcod\\b|upi|card number|card details|cvv|expir|"
                    + "visa|mastercard|rupay|google pay|gpay|phonepe|paytm|net banking|wallet|"
                    + "send money|place order|"
                    + "भुगतान(?: विधि)?|यूपीआई|कार्ड|कैश ऑन डिलीवरी|ऑर्डर सारांश|कुल राशि|"
                    + "கட்டணம்|யூபிஐ|அட்டை|கேஷ் ஆன் டெலிவரி|ஆர்டர் சுருக்கம்)");

    private static final Pattern ADDRESS_SIGNS = Pattern.compile(
            "(?iu)(?:delivery address|shipping address|deliver to|choose address|save address|"
                    + "delivery slot|pincode|pin code|zip code|"
                    + "डिलीवरी पता|पता सहेजें|पिनकोड|डिलीवरी स्लॉट|"
                    + "முகவரி|பின்கோடு|டெலிவரி ஸ்லாட்)");

    private static final Pattern DELETE_SIGNS = Pattern.compile(
            "(?iu)(?:\\bdelete\\b|\\bremove\\b|\\berase\\b|\\buninstall\\b|\\bwipe\\b|"
                    + "close[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|"
                    + "deactivate[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|factory[-_ ]?reset|"
                    + "clear[-_ ]?(?:all[-_ ]?)?(?:storage|data)|reset[-_ ]?(?:phone|device|app|settings|account)|"
                    + "हटाएं|हटाएँ|हटाओ|डिलीट|मिटाएं|मिटाएँ|मिटाओ|अनइंस्टॉल|"
                    + "நீக்கு|நீக்கவும்|அழி|அழிக்கவும்|நிறுவல் நீக்கு)");

    /** Generic confirms that can finish a delete; Continue/Next/Proceed stay with payment/nav. */
    private static final Pattern DELETE_CONFIRM = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:confirm|ok|okay|yes|done|submit|"
                    + "पुष्टि करें|ठीक है|हाँ|"
                    + "உறுதி|சரி|ஆம்)[^\\p{L}]*$");

    static boolean checkoutPage(String url, String title, String all) {
        if (url != null && CHECKOUT_WHERE.matcher(url).find()) return true;
        if (title != null && CHECKOUT_WHERE.matcher(title).find()) return true;
        return all != null && CHECKOUT_WHERE.matcher(all).find() && PAY_SIGNS.matcher(all).find();
    }

    static boolean paymentSigns(String all) {
        return all != null && PAY_SIGNS.matcher(all).find();
    }

    static boolean addressSigns(String all) {
        return all != null && ADDRESS_SIGNS.matcher(all).find();
    }

    static boolean deleteSigns(String all) {
        return all != null && DELETE_SIGNS.matcher(all).find();
    }
}
