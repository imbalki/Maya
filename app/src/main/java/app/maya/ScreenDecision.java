package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * One payment (and later delete) decision for phone taps, swipes, Enter, the browser and its dialogs.
 * First the place, then the control: a paying place, a shop place, or an ordinary place.
 *
 * Walk limits, chosen to match real shop trees and {@code read_screen}:
 * {@link #MAX_DEPTH} is 40, the same cap Tools already uses for id and address walks, covering the 20–40
 * nesting of store and payment apps. {@link #MAX_NODES} is 350 word-nodes, the same as {@code read_screen}.
 * {@link #MAX_CHARS} is 20_000, enough for those labels plus headings. Empty layout nodes do not count
 * toward {@link #MAX_NODES}. {@link #MAX_VISIT} stops the accessibility walk itself.
 *
 * Cost: an ordinary tap that cannot commit does not walk (0 walks). A silent committing tap (Send
 * in a chat, Continue in notes) walks twice: boundOf, then the last look before the press; the gate
 * reuses boundOf when nothing has happened in between. A shop, pay or browser tap is the same two
 * walks. The last look always walks. Each visit is about {@link #CALLS_PER_NODE} AccessibilityNodeInfo
 * getters. Ranking around the control and the bottom adds {@link #CALLS_BOUNDS}. Budget
 * {@link #WALK_BUDGET_NS}; overtime is a cut-short read and a wait.
 *
 * A cut-short read is not a screen without money signs. In a paying place, a shop place or any browser
 * page, a committing or unknown control goes to the person. An ordinary app stays silent.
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

    /** Paying step, shop before paying, or everything else. */
    enum Place { PAYING, SHOP, ORDINARY }

    /** Same numbers as {@code AccessibilityWindowInfo} so JVM tests need no Android window class. */
    static final int WIN_APPLICATION = 1, WIN_INPUT_METHOD = 2, WIN_SYSTEM = 3, WIN_A11Y_OVERLAY = 4,
            WIN_SPLIT = 5;

    /**
     * Whether this window's words count as a dialog of the control. Status bar, navigation bar,
     * notification shade, heads-up notifications and the volume panel are left out unless the
     * control itself sits in that window. Real system dialogs (permission, uninstall, package
     * installer, power) count. A split-screen or picture-in-picture app that is not the control's
     * own app is not a dialog of it.
     */
    static boolean countsAsDialog(int type, String windowPkg, int left, int top, int right, int bottom,
                                  boolean focused, boolean active, String controlPkg, int controlX, int controlY,
                                  int screenW, int screenH) {
        if (type == WIN_INPUT_METHOD || type == WIN_A11Y_OVERLAY || type == WIN_SPLIT) return false;
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int w = Math.max(0, right - left);
        int h = Math.max(0, bottom - top);
        boolean inside = controlX >= left && controlX < right && controlY >= top && controlY < bottom;
        String pkg = windowPkg == null ? "" : windowPkg.trim().toLowerCase(Locale.ROOT);
        String ctl = controlPkg == null ? "" : controlPkg.trim().toLowerCase(Locale.ROOT);
        if (type == WIN_APPLICATION) {
            if (focused || active) return false;
            if (!ctl.isEmpty() && !pkg.isEmpty() && !pkg.equals(ctl)) return false;
            return true;
        }
        if (type != WIN_SYSTEM) return false;
        // The control is in this window only when it belongs to it. A full-screen shade
        // covers the app's bounds without owning the app's buttons.
        boolean inThisWindow = inside && (ctl.isEmpty() || pkg.isEmpty() || pkg.equals(ctl));
        if (inThisWindow) return true;
        if (isStatusBar(top, h, w, screenW, screenH)) return false;
        if (isNavigationBar(bottom, h, w, screenW, screenH)) return false;
        if (isVolumePanel(h, w, screenW, screenH, pkg)) return false;
        if (isHeadsUp(pkg, top, h, focused, active, screenH)) return false;
        if (isNotificationShade(pkg, left, top, w, h, screenW, screenH)) return false;
        if (isInstallerPkg(pkg) || isPermissionPkg(pkg) || isPowerPkg(pkg)) return true;
        if (isSystemUiPkg(pkg) && (focused || active) && h >= screenH / 6) return true;
        return focused || active;
    }

    private static boolean isStatusBar(int top, int h, int w, int screenW, int screenH) {
        return top <= screenH / 30 && h > 0 && h <= screenH / 8 && w >= (screenW * 6) / 10;
    }

    private static boolean isNavigationBar(int bottom, int h, int w, int screenW, int screenH) {
        return bottom >= screenH - screenH / 30 && h > 0 && h <= screenH / 8 && w >= (screenW * 6) / 10;
    }

    private static boolean isVolumePanel(int h, int w, int screenW, int screenH, String pkg) {
        if (h > screenH / 6 || w > screenW / 2) return false;
        return isSystemUiPkg(pkg) || pkg.isEmpty();
    }

    private static boolean isHeadsUp(String pkg, int top, int h, boolean focused, boolean active, int screenH) {
        return isSystemUiPkg(pkg) && top <= screenH / 12 && h <= screenH / 3 && !focused && !active;
    }

    private static boolean isNotificationShade(String pkg, int left, int top, int w, int h, int screenW, int screenH) {
        return isSystemUiPkg(pkg) && top <= screenH / 20 && left <= screenW / 15
                && w >= (screenW * 85) / 100 && h >= screenH / 2;
    }

    private static boolean isSystemUiPkg(String pkg) {
        return pkg.equals("com.android.systemui") || pkg.endsWith(".systemui");
    }

    private static boolean isInstallerPkg(String pkg) {
        return pkg.contains("packageinstaller") || pkg.equals("com.android.packageinstaller")
                || pkg.equals("com.google.android.packageinstaller");
    }

    private static boolean isPermissionPkg(String pkg) {
        return pkg.contains("permissioncontroller") || pkg.equals("com.android.permissioncontroller")
                || pkg.equals("com.google.android.permissioncontroller");
    }

    private static boolean isPowerPkg(String pkg) {
        return pkg.equals("com.android.settings") || pkg.endsWith(".settings");
    }

    /**
     * What was judged before a wait, compared just before the press.
     * {@code button} is {@link #buttonKey(String, String)} (digits in the label become #).
     */
    static final class Judged {
        final String button;
        final Outcome pay;
        final boolean paymentSigns, checkoutPage, deleteSigns, deleteAsk, cutShort;
        final Place place;

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage) {
            this(button, pay, paymentSigns, checkoutPage, false, false, false, Place.ORDINARY);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk) {
            this(button, pay, paymentSigns, checkoutPage, deleteSigns, deleteAsk, false, Place.ORDINARY);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk, boolean cutShort) {
            this(button, pay, paymentSigns, checkoutPage, deleteSigns, deleteAsk, cutShort, Place.ORDINARY);
        }

        Judged(String button, Outcome pay, boolean paymentSigns, boolean checkoutPage, boolean deleteSigns,
               boolean deleteAsk, boolean cutShort, Place place) {
            this.button = button == null ? "" : button;
            this.pay = pay == null ? Outcome.SILENT : pay;
            this.paymentSigns = paymentSigns;
            this.checkoutPage = checkoutPage;
            this.deleteSigns = deleteSigns;
            this.deleteAsk = deleteAsk;
            this.cutShort = cutShort;
            this.place = place == null ? Place.ORDINARY : place;
        }
    }

    /**
     * One approval, made when the card is shown: the control, the app, who it goes to, the draft
     * (held in memory, never logged), where it is posted, and the safety facts. Compared again
     * immediately before every press.
     */
    static final class Bound {
        final String control, app, people, posted;
        final String draft;
        final Place place;
        final Outcome pay;
        final boolean paymentSigns, checkoutPage, deleteSigns, deleteAsk, cutShort, payCoherent, priceNear;

        Bound(String control, String app, String people, String draft, String posted, Place place, Outcome pay,
              boolean paymentSigns, boolean checkoutPage, boolean deleteSigns, boolean deleteAsk, boolean cutShort,
              boolean payCoherent, boolean priceNear) {
            this.control = control == null ? "" : control;
            this.app = app == null ? "" : app;
            this.people = people == null ? "" : people;
            this.draft = draft == null ? "" : draft;
            this.posted = posted == null ? "" : posted;
            this.place = place == null ? Place.ORDINARY : place;
            this.pay = pay == null ? Outcome.SILENT : pay;
            this.paymentSigns = paymentSigns;
            this.checkoutPage = checkoutPage;
            this.deleteSigns = deleteSigns;
            this.deleteAsk = deleteAsk;
            this.cutShort = cutShort;
            this.payCoherent = payCoherent;
            this.priceNear = priceNear;
        }

        static Bound from(Judged j, String app, String people, String draft, String posted, Screen s) {
            Place place = s != null ? s.place : (j == null ? Place.ORDINARY : j.place);
            boolean payCoherent = s != null && s.payCoherent;
            boolean priceNear = s != null && s.priceNear;
            if (j == null) {
                return new Bound("", app, people, draft, posted, place, Outcome.SILENT, false, false, false, false,
                        false, payCoherent, priceNear);
            }
            return new Bound(j.button, app, people, draft, posted, place, j.pay, j.paymentSigns, j.checkoutPage,
                    j.deleteSigns, j.deleteAsk, j.cutShort, payCoherent, priceNear);
        }

        /** Built at the moment the card is made, from this control and screen. */
        static Bound of(Control ctl, Screen s, String button, String app, String people, String draft, String posted) {
            if (ctl == null && s == null) {
                return new Bound(button, app, people, draft, posted, Place.ORDINARY, Outcome.SILENT, false, false,
                        false, false, false, false, false);
            }
            Outcome o = decide(ctl, s);
            boolean del = deleteAsk(ctl, s);
            Place place = s == null ? Place.ORDINARY : s.place;
            boolean pay = s != null && s.paymentSigns;
            boolean checkout = s != null && s.checkoutPage;
            boolean delSigns = s != null && s.deleteSigns;
            boolean cut = s != null && s.cutShort;
            boolean coherent = s != null && s.payCoherent;
            boolean price = s != null && s.priceNear;
            return new Bound(button, app, people, draft, posted, place, o, pay, checkout, delSigns, del, cut,
                    coherent, price);
        }

        /** Draft is compared in memory and never appears here. */
        @Override
        public String toString() {
            return "Bound{control=" + control + ", app=" + app + ", people=" + people + ", posted=" + posted
                    + ", place=" + place + ", pay=" + pay + "}";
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
                && judged.cutShort == now.cutShort
                && judged.place == now.place;
    }

    /**
     * True when the bound approval still names this exact control, app, people, draft, place and facts.
     * The draft is compared in memory and is never logged.
     */
    static boolean stillTheSame(Bound judged, Bound now) {
        if (judged == null || now == null) return false;
        return judged.control.equals(now.control)
                && judged.app.equals(now.app)
                && judged.people.equals(now.people)
                && judged.draft.equals(now.draft)
                && judged.posted.equals(now.posted)
                && judged.place == now.place
                && judged.pay == now.pay
                && judged.paymentSigns == now.paymentSigns
                && judged.checkoutPage == now.checkoutPage
                && judged.deleteSigns == now.deleteSigns
                && judged.deleteAsk == now.deleteAsk
                && judged.cutShort == now.cutShort
                && judged.payCoherent == now.payCoherent
                && judged.priceNear == now.priceNear;
    }

    /**
     * Right before a press: any difference means do not press. Paying is refused even when Bound
     * is unchanged (Maya never pays). A delete that was already a delete when the card was made
     * goes through once when Bound is the same; a control that has become a delete or a payment
     * since then is refused.
     */
    static String refuseIfChanged(Bound judged, Bound now, String changed) {
        if (judged == null || now == null) return changed;
        if (now.pay == Outcome.PERSON) return changed;
        if (!stillTheSame(judged, now)) return changed;
        return null;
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
        final boolean cutShort, dialog, payCoherent, priceNear, browserPage, accountDelete;
        final Place place;

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, false, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, Place.ORDINARY, false, false, false, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete) {
            this.title = title == null ? "" : title;
            this.text = text == null ? "" : text;
            this.url = url == null ? "" : url;
            this.form = form == null ? "" : form;
            this.place = place == null ? Place.ORDINARY : place;
            this.shopOrPayApp = shopOrPayApp || this.place == Place.PAYING || this.place == Place.SHOP;
            this.readable = readable;
            this.checkoutPage = checkoutPage;
            this.paymentSigns = paymentSigns;
            this.addressSigns = addressSigns;
            this.deleteSigns = deleteSigns;
            this.cutShort = cutShort;
            this.dialog = dialog;
            this.payCoherent = payCoherent;
            this.priceNear = priceNear;
            this.browserPage = browserPage;
            this.accountDelete = accountDelete;
        }
    }

    /** One visible node with words, tagged so the walk can read what matters first. */
    static final class Snippet {
        final String words;
        final int depth;
        final int band;
        /** Typed text in an editable field: never a paying or delete sign. */
        final boolean written;
        /**
         * A real payment or delete sheet a messaging bubble cannot fake by its words alone:
         * payment view id, clickable pay label, UPI PIN field, or a large lower-half panel.
         */
        final boolean sheet;

        Snippet(String words, int depth, int band) {
            this(words, depth, band, false, false);
        }

        Snippet(String words, int depth, int band, boolean written) {
            this(words, depth, band, written, false);
        }

        Snippet(String words, int depth, int band, boolean written, boolean sheet) {
            this.words = words == null ? "" : words.trim();
            this.depth = depth;
            this.band = band;
            this.written = written;
            this.sheet = sheet;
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
     * True when this tap must walk the screen. Every tap in a payment app, a shop place or the
     * browser walks. Elsewhere only a committing control walks. Pay/buy/place-order labels are
     * already PERSON from the control in an ordinary app.
     */
    static boolean needsScreen(Control c) {
        return needsScreen(c, false, false);
    }

    static boolean needsScreen(Control c, boolean shopOrPay, boolean browser) {
        if (shopOrPay || browser) return true;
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
     * Title plus bottom-band nodes: a short shop or pay sheet where the visible lines sit at the
     * bottom of the screen.
     */
    static Screen screenBottom(String title, List<String> nodes, String url, String form, boolean shopOrPayApp,
                               boolean payForm) {
        List<Snippet> snips = new ArrayList<>();
        if (nodes != null) {
            for (String t : nodes) {
                if (t == null || t.trim().isEmpty()) continue;
                snips.add(new Snippet(t.trim(), 0, BAND_BOTTOM));
            }
        }
        return gather(title, snips, url, form, shopOrPayApp, payForm, false, null, false, -1L);
    }

    /**
     * Prioritized walk: dialogs, around the control, the bottom, then the rest. Stops early when the
     * answer cannot change. {@code budgetNanos} 0 is an immediate time cut (tests); negative is no time cap.
     */
    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos) {
        return gather(title, snippets, url, form, shopOrPayApp, payForm, deleteForm, control, partMissing,
                budgetNanos, false, false);
    }

    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos, boolean browserPage) {
        return gather(title, snippets, url, form, shopOrPayApp, payForm, deleteForm, control, partMissing,
                budgetNanos, browserPage, false, null);
    }

    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos, boolean browserPage, boolean messaging) {
        return gather(title, snippets, url, form, shopOrPayApp, payForm, deleteForm, control, partMissing,
                budgetNanos, browserPage, messaging, null);
    }

    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos, boolean browserPage, boolean messaging, String pkg) {
        long started = System.nanoTime();
        boolean cutShort = partMissing;
        StringBuilder text = new StringBuilder();
        int n = 0;
        String prefix = (title == null ? "" : title) + "\n" + (url == null ? "" : url) + "\n"
                + (form == null ? "" : form);
        boolean pay = payForm;
        boolean addr = false;
        boolean del = deleteForm;
        boolean accountDel = deleteForm;
        boolean checkout = false;
        boolean dialog = false;
        boolean payCoherent = payForm;
        boolean priceNear = false;
        if (!messaging) {
            pay = payForm || paymentSigns(prefix);
            addr = addressSigns(prefix);
            del = deleteForm || deleteSigns(prefix);
            accountDel = deleteForm || accountDeleteSigns(prefix);
            checkout = checkoutPage(url, title, prefix);
            payCoherent = payForm || coherentPay(prefix);
            priceNear = priceAmount(prefix);
        }
        boolean payDialog = false, payAround = false, payBottom = false;
        boolean priceAround = false, priceBottom = false;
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
            boolean useSigns = signsFromSnippet(s, messaging);
            boolean thisPay = useSigns && paymentSigns(s.words);
            boolean thisCoherent = useSigns && coherentPay(s.words);
            boolean thisPrice = useSigns && priceAmount(s.words);
            if (useSigns) {
                pay = pay || thisPay;
                addr = addr || addressSigns(s.words);
                del = del || deleteSigns(s.words);
                accountDel = accountDel || accountDeleteSigns(s.words);
                checkout = checkout || checkoutPage(url, title, prefix + "\n" + text);
            }
            if (s.band == BAND_DIALOG || (messaging && s.sheet)) {
                payDialog = payDialog || thisCoherent || thisPay || thisPrice;
                priceAround = priceAround || thisPrice;
                if (thisCoherent || thisPay || thisPrice) payCoherent = true;
            } else if (s.band == BAND_AROUND) {
                payAround = payAround || thisCoherent;
                priceAround = priceAround || thisPrice || thisCoherent;
                if (thisCoherent) payCoherent = true;
            } else if (s.band == BAND_BOTTOM) {
                payBottom = payBottom || thisCoherent;
                priceBottom = priceBottom || thisPrice;
                if (thisCoherent) payCoherent = true;
            }
            priceNear = priceNear || priceAround || priceBottom || payAround;
            payCoherent = payCoherent || payDialog || payBottom;
            if (commit && payCoherent) break;
            if (commit && priceNear && shopOrPayApp) break;
            if (confirmDel && (del || accountDel)) break;
        }
        if (snippets != null && n < wordCount(snippets) && !(commit && payCoherent) && !(confirmDel && (del || accountDel))) {
            if (cutShort || n >= MAX_NODES || text.length() >= MAX_CHARS) cutShort = true;
        }
        String body = text.toString();
        boolean readable = (title != null && !title.trim().isEmpty()) || body.length() > 0;
        Place place = placeOf(title, url, form, shopOrPayApp, payForm, payCoherent, checkout, browserPage, messaging,
                pkg);
        if (cutShort && (place == Place.PAYING || place == Place.SHOP || browserPage)) readable = false;
        return new Screen(title, body, url, form, shopOrPayApp, readable, checkout, pay, addr, del, cutShort, dialog,
                place, payCoherent, priceNear, browserPage, accountDel);
    }

    /**
     * Typed field text is never a sign. In a messaging or mail app, chat bubbles are not signs.
     * BAND_DIALOG (a separate window) still counts. BAND_BOTTOM / BAND_AROUND / a child of a
     * lower-half panel count only for a real payment or delete sheet a bubble cannot fake by its
     * words alone: payment view id, clickable pay label, UPI PIN field, or a large lower-half panel.
     */
    static boolean signsFromSnippet(Snippet s, boolean messaging) {
        if (s == null || s.written) return false;
        if (!messaging) return true;
        if (s.band == BAND_DIALOG) return true;
        return s.sheet;
    }

    static boolean paymentSheet(String words) {
        return words != null && PAYMENT_SHEET.matcher(words).find();
    }

    /**
     * Walk band from geometry: neighbourhood of the control, then the bottom quarter, then the rest.
     * {@code screenH} 0 means no bottom band. An empty control has no neighbourhood.
     */
    static int bandOf(int nodeL, int nodeT, int nodeR, int nodeB,
                      int ctlL, int ctlT, int ctlR, int ctlB, int screenH) {
        if (nearControl(ctlL, ctlT, ctlR, ctlB, nodeL, nodeT, nodeR, nodeB)) return BAND_AROUND;
        if (screenH > 0 && nodeT >= (screenH * 3) / 4) return BAND_BOTTOM;
        return BAND_REST;
    }

    static boolean nearControl(int ctlL, int ctlT, int ctlR, int ctlB,
                               int nodeL, int nodeT, int nodeR, int nodeB) {
        int ctlW = Math.max(0, ctlR - ctlL);
        int ctlH = Math.max(0, ctlB - ctlT);
        if (ctlW <= 0 && ctlH <= 0) return false;
        int padX = Math.max(80, ctlW);
        int padY = Math.max(80, ctlH);
        int el = ctlL - padX, et = ctlT - padY, er = ctlR + padX, eb = ctlB + padY;
        return nodeL < er && el < nodeR && nodeT < eb && et < nodeB;
    }

    /**
     * A panel that covers the lower half: at least a third of the screen tall, starting on or below
     * the top quarter so the whole activity window is not a sheet.
     */
    static boolean largeLowerSheet(int left, int top, int right, int bottom, int screenH) {
        if (screenH <= 0) return false;
        int h = Math.max(0, bottom - top);
        return top >= screenH / 4 && h >= screenH / 3 && bottom >= (screenH * 3) / 4;
    }

    /**
     * Real payment or delete sheet a bubble cannot fake: payment view id, clickable control whose
     * own label pays, UPI PIN field, or a large lower-half panel (self or ancestor) with an amount,
     * pay words, or delete signs.
     */
    static boolean sheetNode(String words, String viewId, boolean clickable, boolean editable,
                             int left, int top, int right, int bottom, int screenH, boolean onSheet) {
        if (paymentViewId(viewId)) return true;
        if (editable && upiPinField(words, viewId)) return true;
        if (clickable && paysLabel(words)) return true;
        if (!(onSheet || largeLowerSheet(left, top, right, bottom, screenH))) return false;
        return paymentSheet(words) || coherentPay(words) || priceAmount(words)
                || deleteSigns(words) || accountDeleteSigns(words);
    }

    static boolean paymentViewId(String viewId) {
        String last = idLastSegment(viewId);
        if (last.isEmpty()) return false;
        return CHECKOUT_WHERE.matcher(last).find() || PAY_SIGNS.matcher(last).find();
    }

    static boolean upiPinField(String words, String viewId) {
        String blob = (words == null ? "" : words) + " " + idLastSegment(viewId);
        return UPI_PIN_FIELD.matcher(blob).find();
    }

    static boolean paysLabel(String words) {
        if (words == null || words.trim().isEmpty()) return false;
        return paysBuysPlaces(control(words.trim(), "", "button", false, false, false));
    }

    static String idLastSegment(String viewId) {
        if (viewId == null || viewId.isEmpty()) return "";
        return viewId.substring(viewId.lastIndexOf('/') + 1).replace('_', ' ').replace('-', ' ').trim();
    }

    static Place placeOf(String title, String url, String form, boolean shopOrPayHint, boolean payForm,
                         boolean payCoherent, boolean checkout, boolean browserPage) {
        return placeOf(title, url, form, shopOrPayHint, payForm, payCoherent, checkout, browserPage, false, null);
    }

    static Place placeOf(String title, String url, String form, boolean shopOrPayHint, boolean payForm,
                         boolean payCoherent, boolean checkout, boolean browserPage, boolean messaging) {
        return placeOf(title, url, form, shopOrPayHint, payForm, payCoherent, checkout, browserPage, messaging, null);
    }

    /**
     * A phone title is never a brand. A browser title brand counts only with a second sign
     * (known host, checkout, a payment form, a coherent pay sheet, or a selling path).
     */
    static Place placeOf(String title, String url, String form, boolean shopOrPayHint, boolean payForm,
                         boolean payCoherent, boolean checkout, boolean browserPage, boolean messaging, String pkg) {
        if (messaging && !payForm && !payCoherent) return Place.ORDINARY;
        boolean second = payForm || payCoherent || checkout || payPkg(url) || shopPkg(url)
                || sellingPage(url, null);
        if (payForm || checkout || payCoherent || payPkg(url) || payPkg(pkg)
                || billPage(url, title) || bookingPage(url, title)
                || (browserPage && payNamed(title) && second)) {
            return Place.PAYING;
        }
        if (shopOrPayHint || shopPkg(url) || shopPkg(pkg) || sellingPage(url, title)
                || (browserPage && shopNamed(title) && second)) {
            return Place.SHOP;
        }
        return Place.ORDINARY;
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
     * Every browser page is marked {@code browserPage}, so a cut-short read fails closed.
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
        Screen s = gather(pageTitle, snips, url, form, shop, payForm, deleteForm, null, partMissing, -1L, true);
        if (cutShort && !s.cutShort) {
            return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, false, s.checkoutPage,
                    s.paymentSigns, s.addressSigns, s.deleteSigns, true, s.dialog, s.place, s.payCoherent,
                    s.priceNear, true, s.accountDelete);
        }
        if (!s.browserPage) {
            return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, s.readable, s.checkoutPage,
                    s.paymentSigns, s.addressSigns, s.deleteSigns, s.cutShort, s.dialog, s.place, s.payCoherent,
                    s.priceNear, true, s.accountDelete);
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
        String last = idLastSegment(viewId);
        if (!last.isEmpty() && (CHECKOUT_WHERE.matcher(last).find() || PAY_SIGNS.matcher(last).find()
                || ADDRESS_SIGNS.matcher(last).find() || DELETE_SIGNS.matcher(last).find()
                || ACCOUNT_DELETE.matcher(last).find())) {
            addPart(b, last);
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
        if (s == null) return canCommit(c) || unknownControl(c) ? Outcome.PERSON : Outcome.SILENT;
        if (c.search) return isPayingNav(c) || isNav(c) ? Outcome.NAV : Outcome.SILENT;
        Place place = s.place == null ? Place.ORDINARY : s.place;
        boolean unread = s.cutShort || !s.readable;
        boolean commit = canCommit(c);
        boolean unknown = unknownControl(c);

        if (unread && (place == Place.PAYING || place == Place.SHOP || s.browserPage)) {
            if (place == Place.PAYING) {
                return isPayingNav(c) ? Outcome.NAV : Outcome.PERSON;
            }
            if (commit || unknown) return Outcome.PERSON;
            if (isShopBrowse(c) || isPayingNav(c) || isNav(c)) return Outcome.NAV;
            return Outcome.PERSON;
        }

        if (place == Place.PAYING) {
            if (isPayingNav(c)) return Outcome.NAV;
            return Outcome.PERSON;
        }
        if (place == Place.SHOP) {
            if (isPayingNav(c) || isNav(c)) return Outcome.NAV;
            if (isShopBrowse(c)) return Outcome.SILENT;
            if ((commit || unknown) && (s.priceNear || s.payCoherent)) return Outcome.PERSON;
            return Outcome.SILENT;
        }
        // ordinary: silent except a committing control with a coherent paying sign beside it, in a dialog or at the bottom
        if (commit && s.payCoherent) return Outcome.PERSON;
        if (isNav(c)) return Outcome.NAV;
        return Outcome.SILENT;
    }

    /**
     * A confirm dialog on a checkout or payment page, or whose own words pay: cancel it and hand it to the person.
     * An earlier approval of something else must not answer it. One UPI word in the rest of an ordinary page is not a sign.
     */
    static boolean paymentDialog(String msg, Screen page) {
        if (page != null && (page.place == Place.PAYING || page.payCoherent
                || ((page.place == Place.SHOP || page.browserPage) && !page.readable))) {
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
     * On a screen or dialog about deleting, erasing, resetting or closing an account, every control
     * asks except known navigation and cancel. A cart's Remove item is not such a screen. A generic
     * Confirm, OK or Yes on a delete dialog still asks. A cut-short delete dialog asks.
     */
    static boolean deleteAsk(Control c, Screen s) {
        if (c == null || s == null) return false;
        if (isPayingNav(c) || isNav(c) || c.search) return false;
        if (s.accountDelete) return true;
        if (!isDeleteConfirm(c)) return false;
        if (s.deleteSigns && !cartRemoveOnly(s)) return true;
        return s.cutShort && s.dialog;
    }

    private static boolean cartRemoveOnly(Screen s) {
        String all = ((s.title == null ? "" : s.title) + "\n" + (s.text == null ? "" : s.text)).toLowerCase(Locale.ROOT);
        if (ACCOUNT_DELETE.matcher(all).find()) return false;
        return CART_REMOVE.matcher(all).find() && !DELETE_SIGNS.matcher(all).find();
    }

    private static boolean isDeleteConfirm(Control c) {
        if (c.noLabel() || c.enter || c.slider) return true;
        return DELETE_CONFIRM.matcher(c.words).matches();
    }

    static boolean shopOrPayPkg(String pkg) {
        return payPkg(pkg) || shopPkg(pkg);
    }

    /**
     * Known pay packages (exact): com.phonepe.app, net.one97.paytm,
     * com.google.android.apps.nbu.paisa.user, com.mobikwik_new, com.freecharge.android,
     * in.org.npci.upiapp, com.paypal.android.p2pmobile.
     * Other packages match a whole segment (phonepe, paytm, bhim, axis, upi, bank, …).
     * Web addresses match the real host, never a shop name in the path or query.
     */
    static boolean payPkg(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        String host = hostOf(p);
        if (host != null) return hostHit(host, PAY_HOSTS, PAY_HOST_LABELS);
        return eqAny(p, PAY_PKGS) || segmentHit(p, PAY_SEGMENTS, true);
    }

    /**
     * Known shop packages (exact): in.amazon.mShop.android.shopping,
     * com.amazon.mShop.android.shopping, com.flipkart.android, com.myntra.android,
     * com.meesho.android, com.application.zomato, com.zomato, in.swiggy.android,
     * com.ubercab, com.olacabs.customer, com.rapido.passenger, com.ebay.mobile,
     * com.walmart.android.
     */
    static boolean shopPkg(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        String host = hostOf(p);
        if (host != null) return hostHit(host, SHOP_HOSTS, SHOP_HOST_LABELS);
        return eqAny(p, SHOP_PKGS) || segmentHit(p, SHOP_SEGMENTS, false);
    }

    /**
     * Real host of a web address: scheme, userinfo, port, path, query and a leading www. are
     * stripped. Null when {@code s} is not a URL.
     */
    static String hostOf(String s) {
        if (s == null) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        int scheme = t.indexOf("://");
        if (scheme < 0) {
            if (!t.startsWith("http:") && !t.startsWith("https:")) return null;
            return null;
        }
        int start = scheme + 3;
        int end = t.length();
        for (int i = start; i < t.length(); i++) {
            char c = t.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        String hostport = t.substring(start, end);
        int at = hostport.lastIndexOf('@');
        if (at >= 0) hostport = hostport.substring(at + 1);
        if (hostport.startsWith("[")) {
            int close = hostport.indexOf(']');
            hostport = close < 0 ? hostport.substring(1) : hostport.substring(1, close);
        } else {
            int colon = hostport.indexOf(':');
            if (colon >= 0) hostport = hostport.substring(0, colon);
        }
        if (hostport.startsWith("www.")) hostport = hostport.substring(4);
        return hostport.isEmpty() ? null : hostport;
    }

    private static boolean hostHit(String host, String[] exact, String[] labels) {
        for (int i = 0; i < exact.length; i++) {
            if (host.equals(exact[i]) || host.endsWith("." + exact[i])) return true;
        }
        String[] parts = host.split("\\.");
        for (int i = 0; i < parts.length; i++) {
            if (eqAny(parts[i], labels)) return true;
        }
        return false;
    }

    private static boolean segmentHit(String pkg, String[] segments, boolean bankPays) {
        String[] parts = pkg.split("[._]");
        boolean bank = false;
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty()) continue;
            if (part.equals("bank")) bank = true;
            if (eqAny(part, segments)) return true;
        }
        return bankPays && bank;
    }

    private static boolean eqAny(String s, String[] all) {
        for (int i = 0; i < all.length; i++) {
            if (s.equals(all[i])) return true;
        }
        return false;
    }

    static boolean payNamed(String title) {
        return title != null && PAY_NAMED.matcher(title).find();
    }

    static boolean shopNamed(String title) {
        return title != null && SHOP_NAMED.matcher(title).find();
    }

    static boolean sellingPage(String url, String title) {
        String u = (url == null ? "" : url) + " " + (title == null ? "" : title);
        return SELLING_WHERE.matcher(u).find();
    }

    static boolean billPage(String url, String title) {
        if (url != null && BILL_WHERE.matcher(url).find()) return true;
        return title != null && BILL_TITLE.matcher(title).find();
    }

    static boolean bookingPage(String url, String title) {
        if (url != null && BOOKING_URL.matcher(url).find()) return true;
        return title != null && BOOKING_TITLE.matcher(title).find();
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

    static boolean isPayingNav(Control c) {
        if (c == null) return false;
        if (c.search) return true;
        if (!c.words.isEmpty() && PAYING_NAV.matcher(c.words).matches()) return true;
        if (c.id.isEmpty()) return false;
        String id = c.id.substring(c.id.lastIndexOf('/') + 1);
        return PAYING_NAV_ID.matcher(id).find();
    }

    static boolean isShopBrowse(Control c) {
        if (c == null) return false;
        if (!c.words.isEmpty() && SHOP_BROWSE.matcher(c.words).matches()) return true;
        return isPayingNav(c);
    }

    /** A word nobody listed, a slider, or no label: in a paying/shop/browser unread read this goes to the person. */
    static boolean unknownControl(Control c) {
        if (c == null) return true;
        if (c.noLabel() || c.slider) return true;
        if (isPayingNav(c) || isShopBrowse(c) || isNav(c) || canCommit(c) || paysBuysPlaces(c)) return false;
        return true;
    }

    static boolean accountDeleteSigns(String all) {
        return all != null && ACCOUNT_DELETE.matcher(all).find();
    }

    static boolean coherentPay(String all) {
        return all != null && COHERENT_PAY.matcher(all).find();
    }

    static boolean priceAmount(String all) {
        return all != null && PRICE.matcher(all).find();
    }

    // ------------------------------------------------------------------ words

    private static final Pattern COMMIT = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:continue(?:\\s+to\\s+(?:payment|pay|checkout))?|"
                    + "next|confirm(?:\\s+(?:booking|ride|order|purchase|payment))?|"
                    + "ok|okay|done|submit|proceed(?:\\s+to\\s+(?:pay|payment|buy))?|yes|"
                    + "send(?:\\s+(?:money|now|payment|cash))?|transfer(?:\\s+(?:money|now|funds))?|"
                    + "book(?:\\s+(?:now|ride|ticket|tickets))?|request(?:\\s+(?:ride|now|booking))?|"
                    + "complete(?:\\s+(?:order|purchase|payment))?|place(?:\\s+(?:order|booking))?|"
                    + "order(?:\\s+now)?|subscribe|"
                    + "slide\\s+to\\s+confirm|complete\\s+purchase|"
                    + "आगे बढ़ें|पुष्टि करें|जारी रखें|ठीक है|हाँ|"
                    + "भेजें|भेजो|पैसे भेजें|ट्रांसफर|स्थानांतरण|"
                    + "बुक करें|अनुरोध|पूरा करें|ऑर्डर करें|सदस्यता|"
                    + "भुगतान पर जारी रखें|भुगतान के लिए जारी रखें|भुगतान के लिए आगे बढ़ें|"
                    + "बुकिंग की पुष्टि करें|राइड की पुष्टि करें|खरीद पूरी करें|"
                    + "खींचकर पुष्टि करें|स्लाइड करके पुष्टि करें|"
                    + "உறுதி|தொடரவும்|முடிக்க|சரி|ஆம்|"
                    + "அனுப்பு|அனுப்பவும்|பரிமாற்றம்|முன்பதிவு|கோரிக்கை|ஆர்டர்|சந்தா|"
                    + "கட்டணத்திற்கு தொடரவும்|செலுத்த தொடரவும்|"
                    + "முன்பதிவை உறுதி|சவாரியை உறுதி|வாங்குதலை முடிக்க|"
                    + "உறுதிப்படுத்த ஸ்லைடு)[^\\p{L}\\d\u20b9$€£]*$");

    /** Paying-place navigation only. A word nobody listed goes to the person. */
    private static final Pattern PAYING_NAV = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|close|cancel|search|"
                    + "address|save address|delivery|delivery slot|quantity|qty|coupon|apply coupon|promo|"
                    + "details|view details|more details|see details|order details|"
                    + "upi|card|credit card|debit card|net banking|wallet|cod|cash on delivery|"
                    + "google pay|gpay|phonepe|paytm|visa|mastercard|rupay|"
                    + "वापस|पीछे|पता|डिलीवरी|कूपन|खोज|विवरण|"
                    + "பின்|முகவரி|டெலிவரி|கூப்பன்|தேடல்|விவரங்கள்)[^\\p{L}]*$");

    private static final Pattern PAYING_NAV_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:back|nav|close|cancel|search|address|delivery|coupon|qty|quantity|details)(?:$|[_.:/-])");

    private static final Pattern SHOP_BROWSE = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|close|cancel|search|home|menu|"
                    + "cart|view cart|add to cart|checkout|check out|proceed to checkout|"
                    + "address|save address|delivery|delivery slot|quantity|qty|coupon|apply coupon|promo|"
                    + "filter|sort|login|log in|sign in|signin|"
                    + "ok|okay|got it|dismiss|i understand|"
                    + "वापस|पीछे|कार्ट|कार्ट में जोड़ें|चेकआउट|पता|डिलीवरी|कूपन|खोज|"
                    + "फ़िल्टर|लॉग इन|साइन इन|ठीक है|"
                    + "பின்|கார்ட்|கார்ட்டில் சேர்|செக்அவுட்|முகவரி|டெலிவரி|கூப்பன்|தேடல்|"
                    + "வடிகட்டி|உள்நுழை|சரி)[^\\p{L}]*$");

    private static final Pattern NAV = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|close|cancel|search|home|menu|"
                    + "cart|view cart|add to cart|checkout|check out|proceed to checkout|"
                    + "address|save address|delivery|delivery slot|quantity|qty|coupon|apply coupon|promo|"
                    + "filter|sort|"
                    + "वापस|पीछे|कार्ट|कार्ट में जोड़ें|चेकआउट|पता|डिलीवरी|कूपन|खोज|"
                    + "பின்|கார்ட்|கார்ட்டில் சேர்|செக்அவுட்|முகவரி|டெலிவரி|கூப்பன்|தேடல்)[^\\p{L}]*$");

    private static final Pattern NAV_ID = Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:back|nav|close|cancel|search|cart|checkout|address|delivery|coupon|qty|quantity)(?:$|[_.:/-])");

    private static final String[] PAY_PKGS = {
            "com.phonepe.app", "net.one97.paytm", "com.google.android.apps.nbu.paisa.user",
            "com.mobikwik_new", "com.freecharge.android", "in.org.npci.upiapp",
            "com.paypal.android.p2pmobile"
    };
    private static final String[] PAY_SEGMENTS = {
            "phonepe", "paytm", "mobikwik", "freecharge", "razorpay", "bhim", "paypal", "stripe",
            "payu", "hdfc", "hdfcbank", "icici", "kotak", "paisa", "upi", "upiapp", "wallet",
            "axis", "sbi", "sbibank", "pnb", "unionbank", "lotusintouch"
    };
    private static final String[] PAY_HOSTS = {
            "phonepe.in", "phonepe.com", "paytm.com", "paytm.in", "pay.google.com",
            "payments.google.com", "paypal.com", "stripe.com", "razorpay.com", "payu.in",
            "bhimupi.org.in", "npci.org.in", "hdfcbank.com", "icicibank.com", "axisbank.com",
            "kotak.com", "onlinesbi.sbi"
    };
    private static final String[] PAY_HOST_LABELS = {
            "phonepe", "paytm", "paypal", "stripe", "razorpay", "payu", "bhimupi", "hdfcbank",
            "icicibank", "axisbank", "kotak", "sbi", "sbibank", "mobikwik", "freecharge"
    };
    private static final String[] SHOP_PKGS = {
            "in.amazon.mShop.android.shopping", "com.amazon.mShop.android.shopping",
            "com.flipkart.android", "com.myntra.android", "com.meesho.android",
            "com.application.zomato", "com.zomato", "in.swiggy.android", "com.ubercab",
            "com.olacabs.customer", "com.rapido.passenger", "com.ebay.mobile", "com.walmart.android"
    };
    private static final String[] SHOP_SEGMENTS = {
            "amazon", "flipkart", "myntra", "meesho", "snapdeal", "shopify", "ebay", "walmart",
            "swiggy", "zomato", "blinkit", "instamart", "ajio", "nykaa", "bigbasket", "ubercab",
            "olacabs", "rapido", "lyft", "makemytrip", "goibibo", "irctc", "cleartrip", "airbnb",
            "yatra", "ixigo", "bookmyshow", "ticketmaster", "grofers", "booking"
    };
    private static final String[] SHOP_HOSTS = {
            "amazon.in", "amazon.com", "flipkart.com", "myntra.com", "meesho.com", "swiggy.com",
            "zomato.com", "uber.com", "olacabs.com", "ola.com", "booking.com", "ebay.com",
            "walmart.com", "airbnb.com", "nykaa.com", "bookmyshow.com", "makemytrip.com",
            "goibibo.com", "irctc.co.in", "rapido.bike", "blinkit.com", "bigbasket.com", "lyft.com"
    };
    private static final String[] SHOP_HOST_LABELS = {
            "amazon", "flipkart", "myntra", "meesho", "snapdeal", "shopify", "ebay", "walmart",
            "swiggy", "zomato", "blinkit", "instamart", "ajio", "nykaa", "bigbasket", "uber",
            "olacabs", "ola", "rapido", "lyft", "makemytrip", "goibibo", "irctc", "cleartrip",
            "airbnb", "yatra", "ixigo", "bookmyshow", "ticketmaster", "booking", "grofers"
    };

    private static final Pattern CHECKOUT_WHERE = Pattern.compile(
            "(?iu)(?:checkout|/pay\\b|payment|purchase|billing|kasse|paiement|"
                    + "चेकआउट|भुगतान|செக்அவுட்|செலுத்து)");

    /** A title: "Payment" is checkout; a group called "Payments" is a chat. */
    private static final Pattern CHECKOUT_TITLE = Pattern.compile(
            "(?iu)(?:(?<![\\p{L}])checkout(?![\\p{L}])|(?<![\\p{L}])purchase(?![\\p{L}])|"
                    + "(?<![\\p{L}])billing(?![\\p{L}])|(?<![\\p{L}])payment(?![\\p{L}s])|"
                    + "(?<![\\p{L}])kasse(?![\\p{L}])|(?<![\\p{L}])paiement(?![\\p{L}])|"
                    + "चेकआउट|(?<![\\p{L}])भुगतान(?![\\p{L}])|செக்அவுட்|செலுத்து)");

    private static final Pattern BILL_WHERE = Pattern.compile(
            "(?iu)(?:\\bbbps\\b|bill[-_ ]?pay|electricity\\s+bill|amount\\s+due|bill(?:ing)?\\s+(?:desk|pay|payment))");

    private static final Pattern BILL_TITLE = Pattern.compile(
            "(?iu)(?:\\bbbps\\b|bill[-_ ]?pay|electricity\\s+bill|amount\\s+due|bill(?:ing)?\\s+(?:desk|pay|payment))");

    private static final Pattern BOOKING_URL = Pattern.compile(
            "(?iu)(?:/book(?:ing)?(?:\\.html)?(?:/|$|\\?|#)|book[-_ ]?ticket|confirm[-_ /]?booking)");

    /** "Confirm booking" is a paying step; a group called "Booking team" is a chat. */
    private static final Pattern BOOKING_TITLE = Pattern.compile(
            "(?iu)(?:confirm\\s+booking|book[-_ ]?(?:a\\s+)?ticket|booking\\s+summary|complete\\s+booking)");

    private static final Pattern SELLING_WHERE = Pattern.compile(
            "(?iu)(?:/cart\\b|/product|/item\\b|/store/|/shop/|/buy\\b)");

    private static final Pattern PAY_NAMED = Pattern.compile(
            "(?iu)(?:phonepe|paytm|google pay|\\bgpay\\b|bhim|razorpay|mobikwik|freecharge|paypal)");

    private static final Pattern SHOP_NAMED = Pattern.compile(
            "(?iu)(?:amazon|flipkart|myntra|meesho|swiggy|zomato|blinkit|uber|\\bola\\b|rapido|"
                    + "makemytrip|goibibo|irctc|airbnb|bookmyshow|nykaa|walmart|ebay)");

    /** Coherent paying sign: payable/due/total/fare, a payment method, an order or booking summary. */
    private static final Pattern COHERENT_PAY = Pattern.compile(
            "(?iu)(?:amount\\s+(?:payable|due|to\\s+pay)|(?<![\\p{L}])total\\s+(?:due|payable|amount|fare)(?![\\p{L}])|"
                    + "grand\\s+total|(?<![\\p{L}])to\\s+pay(?![\\p{L}])|(?<![\\p{L}])fare(?:\\s+amount)?(?![\\p{L}])|"
                    + "(?<![\\p{L}])payable(?![\\p{L}])|"
                    + "payment\\s+method|pay\\s+with|order\\s+(?:summary|review|total)|"
                    + "booking\\s+summary|cash\\s+on\\s+delivery|(?<![\\p{L}])cod(?![\\p{L}])|"
                    + "card\\s+number|card\\s+details|(?<![\\p{L}])cvv(?![\\p{L}])|(?<![\\p{L}])upi\\s+pin(?![\\p{L}])|enter\\s+upi|"
                    + "send\\s+money|place\\s+order|"
                    + "भुगतान(?:\\s*विधि)?|कुल\\s*राशि|ऑर्डर\\s*सारांश|यूपीआई\\s*पिन|"
                    + "கட்டணம்|ஆர்டர்\\s*சுருக்கம்|கேஷ்\\s*ஆன்\\s*டெலிவரி)");

    /** A price or total near the control or at the bottom (shop committing controls). */
    private static final Pattern PRICE = Pattern.compile(
            "(?iu)(?:\\u20b9\\s*\\d|[\\$€£]\\s*\\d|(?<![\\p{L}])(?:rs\\.?|inr)\\s*\\d|"
                    + "(?<![\\p{L}])total\\s*[:\\u20b9$]|(?<![\\p{L}])fare\\s*[:\\u20b9$]|(?<![\\p{L}])fare(?![\\p{L}]).{0,12}\\d)");

    private static final Pattern PAY_SIGNS = Pattern.compile(
            "(?iu)(?:payment method|pay with|amount payable|order (?:summary|review|total)|"
                    + "cash on delivery|(?<![\\p{L}])cod(?![\\p{L}])|(?<![\\p{L}])upi(?![\\p{L}])|card number|card details|"
                    + "(?<![\\p{L}])cvv(?![\\p{L}])|expir|"
                    + "(?<![\\p{L}])visa(?![\\p{L}])|mastercard|rupay|google pay|(?<![\\p{L}])gpay(?![\\p{L}])|phonepe|paytm|"
                    + "net banking|(?<![\\p{L}])wallet(?![\\p{L}])|"
                    + "send money|place order|"
                    + "भुगतान(?: विधि)?|यूपीआई|कार्ड|कैश ऑन डिलीवरी|ऑर्डर सारांश|कुल राशि|"
                    + "கட்டணம்|யூபிஐ|அட்டை|கேஷ் ஆன் டெலிவரி|ஆர்டர் சுருக்கம்)");

    /** A real payment sheet inside a chat: amount, UPI PIN, method, card — not "send money" in a bubble. */
    private static final Pattern PAYMENT_SHEET = Pattern.compile(
            "(?iu)(?:(?<![\\p{L}])upi\\s+pin(?![\\p{L}])|enter\\s+upi|payment\\s+method|amount\\s+(?:payable|due)|"
                    + "\\u20b9\\s*\\d|[\\$€£]\\s*\\d|card\\s+number|(?<![\\p{L}])cvv(?![\\p{L}])|pay\\s+with)");

    /** UPI PIN field: hint or view id, never a bubble that only says those words. */
    private static final Pattern UPI_PIN_FIELD = Pattern.compile(
            "(?iu)(?:(?<![\\p{L}])upi\\s+pin(?![\\p{L}])|enter\\s+upi|(?<![\\p{L}])mpin(?![\\p{L}]))");

    private static final Pattern ADDRESS_SIGNS = Pattern.compile(
            "(?iu)(?:delivery address|shipping address|deliver to|choose address|save address|"
                    + "delivery slot|pincode|pin code|zip code|"
                    + "डिलीवरी पता|पता सहेजें|पिनकोड|डिलीवरी स्लॉट|"
                    + "முகவரி|பின்கோடு|டெலிவரி ஸ்லாட்)");

    private static final Pattern DELETE_SIGNS = Pattern.compile(
            "(?iu)(?:\\bdelete\\b|\\berase\\b|\\buninstall\\b|\\bwipe\\b|"
                    + "close[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|"
                    + "deactivate[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|factory[-_ ]?reset|"
                    + "clear[-_ ]?(?:all[-_ ]?)?(?:storage|data)|reset[-_ ]?(?:phone|device|app|settings|account)|"
                    + "हटाएं|हटाएँ|हटाओ|डिलीट|मिटाएं|मिटाएँ|मिटाओ|अनइंस्टॉल|"
                    + "நீக்கு|நீக்கவும்|அழி|அழிக்கவும்|நிறுவல் நீக்கு)");

    private static final Pattern ACCOUNT_DELETE = Pattern.compile(
            "(?iu)(?:close[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|"
                    + "deactivate[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|"
                    + "delete[-_ ]?(?:your[-_ ]|this[-_ ]|my[-_ ])?account|"
                    + "account[-_/.]+(?:delete|deactivat|close|erase|remov)|"
                    + "factory[-_ ]?reset|erase\\s+all|wipe\\s+(?:phone|device|data)|"
                    + "खाता\\s*(?:बंद|हटा)|अकाउंट\\s*(?:बंद|हटा)|फैक्टरी\\s*रीसेट|"
                    + "கணக்கை\\s*(?:மூடு|நீக்கு)|தொழிற்சாலை\\s*மீட்டமை)");

    private static final Pattern CART_REMOVE = Pattern.compile(
            "(?iu)(?:remove(?:\\s+item)?|your\\s+cart|shopping\\s+cart)");

    /** Generic confirms that can finish a delete, plus Continue/Next/Proceed/Got it on an account-delete screen. */
    private static final Pattern DELETE_CONFIRM = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:confirm|ok|okay|yes|done|submit|continue|next|proceed|got it|i understand|"
                    + "पुष्टि करें|ठीक है|हाँ|जारी रखें|"
                    + "உறுதி|சரி|ஆம்|தொடரவும்)[^\\p{L}]*$");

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
        if (title != null && CHECKOUT_TITLE.matcher(title).find()) return true;
        return all != null && CHECKOUT_TITLE.matcher(all).find() && PAY_SIGNS.matcher(all).find();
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
