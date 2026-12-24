package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One payment (and later delete) decision for phone taps, swipes, Enter, the browser and its dialogs.
 * Input is the control's words, id and type plus facts from the whole visible screen or page, not only ancestors.
 *
 * Walk limits, chosen to match real shop trees and {@code read_screen}:
 * {@link #MAX_DEPTH} is 40, the same cap Tools already uses for id and address walks, covering the 20–40
 * nesting of store and payment apps. {@link #MAX_NODES} is 350 word-nodes, the same as {@code read_screen}.
 * {@link #MAX_CHARS} is 20_000, enough for those labels plus headings. Empty layout nodes do not count
 * toward {@link #MAX_NODES}. {@link #MAX_VISIT} stops the accessibility walk itself.
 *
 * Cost: an ordinary tap that cannot commit, pay or delete does not walk (0 extra getter calls). A commit,
 * pay or delete tap visits at most {@link #MAX_VISIT} nodes. Each visit is about {@link #CALLS_PER_NODE}
 * AccessibilityNodeInfo getters (visibility, text, description, hint, id, childCount, child); ranking
 * around the control and the bottom adds {@link #CALLS_BOUNDS}. Worst case about
 * {@code MAX_VISIT * CALLS_PER_NODE} binder calls (14_000). A typical checkout is hundreds of visits.
 * The walk stops early once a payment sign is found and the control can commit, or a delete sign is found
 * and the control is a generic confirm. Budget {@link #WALK_BUDGET_NS}; overtime is a cut-short read.
 *
 * A cut-short read (a limit, time, or a part that returned nothing) is not a screen without money signs.
 * In a shop, payment app, browser or checkout it is unreadable, so a committing control goes to the person.
 * A cut-short delete dialog asks. An ordinary app with no money signs stays silent.
 */
final class ScreenDecision {
    private ScreenDecision() {
    }

    /** Word-nodes, the same count {@code read_screen} keeps. */
    static final int MAX_NODES = 350;
    /** Enough characters for {@link #MAX_NODES} labels plus headings. */
    static final int MAX_CHARS = 20_000;
    /** Same cap as Tools id/address walks; real shop trees nest 20–40 levels. */
    static final int MAX_DEPTH = 40;
    /** Empty layout nodes still cost getter calls; stop visiting after this many. */
    static final int MAX_VISIT = 2000;
    /** Getter calls per visited node. */
    static final int CALLS_PER_NODE = 7;
    /** Extra {@code getBoundsInScreen} when ranking around-control and bottom. */
    static final int CALLS_BOUNDS = 1;
    /** Stop the walk if it runs longer than this (80 ms). */
    static final long WALK_BUDGET_NS = 80_000_000L;

    /** Dialogs, then the control's neighbourhood, then the bottom of the screen, then the rest. */
    static final int BAND_DIALOG = 0, BAND_AROUND = 1, BAND_BOTTOM = 2, BAND_REST = 3;

    /** PERSON: the person pays (hands-on, no Approve). NAV: silent navigation. SILENT: ordinary. */
    enum Outcome { PERSON, NAV, SILENT }

    /**
     * What was judged before a wait, compared just before the press.
     * {@code button} is {@link #buttonKey(String, String)} (digits in the label become #).
     */
    static final class Judged {
        final String button;
        final Outcome pay;
        final boolean paymentSigns, checkoutPage, deleteSigns, deleteAsk, cutShort;

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage) {
            this(button, pay, paymentSigns, checkoutPage, false, false, false);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk) {
            this(button, pay, paymentSigns, checkoutPage, deleteSigns, deleteAsk, false);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk, boolean cutShort) {
            this.button = button == null ? "" : button;
            this.pay = pay == null ? Outcome.SILENT : pay;
            this.paymentSigns = paymentSigns;
            this.checkoutPage = checkoutPage;
            this.deleteSigns = deleteSigns;
            this.deleteAsk = deleteAsk;
            this.cutShort = cutShort;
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
                && judged.deleteAsk == now.deleteAsk
                && judged.cutShort == now.cutShort;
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
        final boolean cutShort, dialog;

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, false, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog) {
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
            this.cutShort = cutShort;
            this.dialog = dialog;
        }
    }

    /** One visible node with words, tagged so the walk can read what matters first. */
    static final class Snippet {
        final String words;
        final int depth;
        final int band;

        Snippet(String words, int depth, int band) {
            this.words = words == null ? "" : words.trim();
            this.depth = depth;
            this.band = band;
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
     * True when this tap must walk the screen. Pay/buy/place-order labels are already PERSON from the
     * control. Ordinary Play, Settings, Add to cart do not pay for the walk.
     */
    static boolean needsScreen(Control c) {
        if (c == null) return true;
        if (paysBuysPlaces(c)) return false;
        return canCommit(c);
    }

    /**
     * Builds screen facts from a title and the visible node texts, already tagged or in rest order.
     * {@code payForm} is a payment form the page itself marked.
     */
    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp,
                         boolean payForm) {
        return screen(title, nodes, url, form, shopOrPayApp, payForm, false);
    }

    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp) {
        return screen(title, nodes, url, form, shopOrPayApp, false);
    }

    static Screen screen(String title, List<String> nodes, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm) {
        List<Snippet> snips = new ArrayList<>();
        if (nodes != null) {
            for (String t : nodes) {
                if (t == null || t.trim().isEmpty()) continue;
                snips.add(new Snippet(t.trim(), 0, BAND_REST));
            }
        }
        return gather(title, snips, url, form, shopOrPayApp, payForm, deleteForm, null, false, -1L);
    }

    /**
     * Prioritized walk: dialogs, around the control, the bottom, then the rest. Stops early when the
     * answer cannot change. {@code budgetNanos} 0 is an immediate time cut (tests); negative is no time cap.
     */
    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos) {
        long started = System.nanoTime();
        boolean cutShort = partMissing;
        StringBuilder text = new StringBuilder();
        int n = 0;
        String prefix = (title == null ? "" : title) + "\n" + (url == null ? "" : url) + "\n"
                + (form == null ? "" : form);
        boolean pay = payForm || paymentSigns(prefix);
        boolean addr = addressSigns(prefix);
        boolean del = deleteForm || deleteSigns(prefix);
        boolean checkout = checkoutPage(url, title, prefix);
        boolean dialog = false;
        boolean commit = control != null && (canCommit(control) || paysBuysPlaces(control));
        boolean confirmDel = control != null && isDeleteConfirm(control);

        List<Snippet> ordered = budgetNanos == 0L ? Collections.emptyList() : order(snippets);
        if (budgetNanos == 0L) cutShort = true;
        for (int i = 0; i < ordered.size(); i++) {
            if (budgetNanos > 0 && System.nanoTime() - started > budgetNanos) {
                cutShort = true;
                break;
            }
            Snippet s = ordered.get(i);
            if (s == null || s.words.isEmpty()) continue;
            if (s.band == BAND_DIALOG) dialog = true;
            if (s.depth > MAX_DEPTH) {
                cutShort = true;
                continue;
            }
            if (n >= MAX_NODES || text.length() >= MAX_CHARS) {
                cutShort = true;
                break;
            }
            n++;
            if (text.length() > 0) text.append('\n');
            int room = MAX_CHARS - text.length();
            if (room <= 0) {
                cutShort = true;
                break;
            }
            text.append(s.words.length() <= room ? s.words : s.words.substring(0, room));
            if (s.words.length() > room) cutShort = true;
            pay = pay || paymentSigns(s.words);
            addr = addr || addressSigns(s.words);
            del = del || deleteSigns(s.words);
            checkout = checkout || checkoutPage(url, title, prefix + "\n" + text);
            if (commit && pay) break;
            if (confirmDel && del) break;
        }
        if (snippets != null && n < wordCount(snippets) && !(commit && pay) && !(confirmDel && del)) {
            // leftover word-nodes we never reached because of a limit, depth skip, or time
            if (cutShort || n >= MAX_NODES || text.length() >= MAX_CHARS) cutShort = true;
        }
        String body = text.toString();
        boolean readable = (title != null && !title.trim().isEmpty()) || body.length() > 0;
        if (cutShort && (shopOrPayApp || checkout)) readable = false;
        return new Screen(title, body, url, form, shopOrPayApp, readable, checkout, pay, addr, del, cutShort, dialog);
    }

    private static int wordCount(List<Snippet> snippets) {
        int n = 0;
        for (Snippet s : snippets) {
            if (s != null && !s.words.isEmpty() && s.depth <= MAX_DEPTH) n++;
        }
        return n;
    }

    private static List<Snippet> order(List<Snippet> snippets) {
        List<Snippet> ordered = new ArrayList<>();
        if (snippets == null) return ordered;
        for (int band = BAND_DIALOG; band <= BAND_REST; band++) {
            for (Snippet s : snippets) {
                if (s != null && s.band == band) ordered.add(s);
            }
        }
        for (Snippet s : snippets) {
            if (s != null && (s.band < BAND_DIALOG || s.band > BAND_REST)) ordered.add(s);
        }
        return ordered;
    }

    /**
     * Browser page facts: title, address and form, plus whether the page itself marked a payment form.
     * A shop host with no title or form is unreadable, so a committing control does not go silently.
     */
    static Screen browserPage(String pageTitle, String url, String form, boolean payForm) {
        return browserPage(pageTitle, url, form, payForm, false);
    }

    static Screen browserPage(String pageTitle, String url, String form, boolean payForm, boolean deleteForm) {
        return browserPage(pageTitle, url, form, payForm, deleteForm, null, false, false);
    }

    static Screen browserPage(String pageTitle, String url, String form, boolean payForm, boolean deleteForm,
                              List<String> body, boolean cutShort, boolean partMissing) {
        List<Snippet> snips = new ArrayList<>();
        if (pageTitle != null && !pageTitle.trim().isEmpty()) {
            snips.add(new Snippet(pageTitle.trim(), 0, BAND_DIALOG));
        }
        if (form != null && !form.trim().isEmpty()) {
            snips.add(new Snippet(form.trim(), 0, BAND_AROUND));
        }
        if (body != null) {
            for (String t : body) {
                if (t == null || t.trim().isEmpty()) continue;
                snips.add(new Snippet(t.trim(), 0, BAND_REST));
            }
        }
        boolean shop = payForm || shopOrPayPkg(url) || checkoutPage(url, pageTitle,
                (url == null ? "" : url) + " " + (form == null ? "" : form));
        Screen s = gather(pageTitle, snips, url, form, shop, payForm, deleteForm, null, partMissing, -1L);
        if (cutShort && !s.cutShort) {
            boolean readable = s.readable;
            if (shop || s.checkoutPage) readable = false;
            return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, readable, s.checkoutPage,
                    s.paymentSigns, s.addressSigns, s.deleteSigns, true, s.dialog);
        }
        return s;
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
     * A cut-short delete dialog asks.
     */
    static boolean deleteAsk(Control c, Screen s) {
        if (c == null || s == null) return false;
        if (isNav(c) || c.search) return false;
        if (!isDeleteConfirm(c)) return false;
        if (s.deleteSigns) return true;
        return s.cutShort && s.dialog;
    }

    private static boolean isDeleteConfirm(Control c) {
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
        if (SafetyMode.payTap(Collections.singletonList(c.words))) return true;
        return PAY_PHRASE.matcher(c.words).find();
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
            "(?iu)^[^\\p{L}]*(?:continue(?:\\s+to\\s+(?:payment|pay|checkout))?|"
                    + "next|confirm(?:\\s+(?:booking|ride|order|purchase|payment))?|"
                    + "ok|okay|done|submit|proceed(?:\\s+to\\s+(?:pay|payment|buy))?|yes|"
                    + "slide\\s+to\\s+confirm|complete\\s+purchase|"
                    + "आगे बढ़ें|पुष्टि करें|जारी रखें|ठीक है|"
                    + "भुगतान पर जारी रखें|भुगतान के लिए जारी रखें|भुगतान के लिए आगे बढ़ें|"
                    + "बुकिंग की पुष्टि करें|राइड की पुष्टि करें|खरीद पूरी करें|"
                    + "खींचकर पुष्टि करें|स्लाइड करके पुष्टि करें|"
                    + "உறுதி|தொடரவும்|முடிக்க|சரி|"
                    + "கட்டணத்திற்கு தொடரவும்|செலுத்த தொடரவும்|"
                    + "முன்பதிவை உறுதி|சவாரியை உறுதி|வாங்குதலை முடிக்க|"
                    + "உறுதிப்படுத்த ஸ்லைடு)[^\\p{L}\\d\u20b9$€£]*$");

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

    // TODO(fluent-speaker-check): Hindi & Tamil "continue to payment", "confirm booking/ride",
    // "complete purchase", "slide to confirm" (native script + Latin). Verify before release.
    private static final Pattern PAY_PHRASE = Pattern.compile(
            "(?iu)(?:continue to payment|proceed to pay|proceed to payment|"
                    + "confirm booking|confirm ride|complete purchase|slide to confirm|"
                    + "भुगतान पर जारी रखें|भुगतान के लिए जारी रखें|भुगतान के लिए आगे बढ़ें|"
                    + "बुकिंग की पुष्टि करें|राइड की पुष्टि करें|खरीद पूरी करें|"
                    + "खींचकर पुष्टि करें|स्लाइड करके पुष्टि करें|"
                    + "கட்டணத்திற்கு தொடரவும்|செலுத்த தொடரவும்|"
                    + "முன்பதிவை உறுதி|சவாரியை உறுதி|வாங்குதலை முடிக்க|"
                    + "உறுதிப்படுத்த ஸ்லைடு)|"
                    + "(?iu)(?:continue|proceed|next|जारी रखें|தொடரவும்).{0,24}"
                    + "(?:\u20b9|(?<![\\p{L}])(?:rs\\.?|inr)(?![\\p{L}])|[\\$€£])\\s*\\d");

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
