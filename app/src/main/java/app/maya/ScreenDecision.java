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
 * A cut-short read is not a screen without money signs. In a paying place or a shop place, a
 * committing or unknown control goes to the person. On an ordinary browser page that was cut short,
 * only a committing control, an unlabeled icon, or Enter that sends goes to the person. An ordinary
 * app stays silent.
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
    /** Stop the first walk if it runs longer than this (80 ms). */
    static final long WALK_BUDGET_NS = 80_000_000L;
    /** After an overtime first walk, finish the same read with this total budget (~1.5 s). */
    static final long READ_BUDGET_NS = 1_500_000_000L;

    /** Dialogs, then the control's neighbourhood, then the bottom of the screen, then the rest. */
    static final int BAND_DIALOG = 0, BAND_AROUND = 1, BAND_BOTTOM = 2, BAND_REST = 3;

    /** PERSON: the person pays (hands-on, no Approve). UNSEEN: Maya could not read this; the person taps. NAV: silent navigation. SILENT: ordinary. */
    enum Outcome { PERSON, NAV, SILENT, UNSEEN }

    /** Hands-on card when Maya could not read what is here. No Approve. */
    static final String UNSEEN_CARD =
            "Maya can't read what is here. Please tap it yourself, then Maya carries on.";

    /** @deprecated use {@link #UNSEEN_CARD}; kept so older call sites compile during the rename. */
    static final String UNREAD_CARD = UNSEEN_CARD;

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
        String pkg = windowPkg == null ? "" : windowPkg.trim().toLowerCase(Locale.ROOT);
        if (alwaysCountsWindow(pkg)) return true;
        if (type == WIN_INPUT_METHOD || type == WIN_A11Y_OVERLAY || type == WIN_SPLIT) return false;
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int w = Math.max(0, right - left);
        int h = Math.max(0, bottom - top);
        boolean inside = controlX >= left && controlX < right && controlY >= top && controlY < bottom;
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
        if (provenStatusBar(type, pkg, top, h, w, screenW, screenH)) return false;
        if (provenNavigationBar(type, pkg, bottom, h, w, screenW, screenH)) return false;
        if (isVolumePanel(h, w, screenW, screenH, pkg)) return false;
        if (isHeadsUp(pkg, top, h, focused, active, screenH)) return false;
        if (isNotificationShade(pkg, left, top, w, h, screenW, screenH)) return false;
        if (isSystemUiPkg(pkg) && (focused || active) && h >= screenH / 6) return true;
        return focused || active;
    }

    /**
     * Status bar, navigation bar, keyboard, and Maya's own bubble can never hold a deciding
     * word of the page. They must not make a walk unread. A real dialog or sheet still can.
     * Size and place alone are not a bar: a status or navigation bar is a system window of the
     * system UI package with bar shape. Permission, installer and power windows always count.
     * A bar-shaped window with no package is not a proven bar.
     */
    static boolean chromeWindow(int type, String windowPkg, int left, int top, int right, int bottom,
                                int screenW, int screenH) {
        String pkg = windowPkg == null ? "" : windowPkg.trim().toLowerCase(Locale.ROOT);
        if (alwaysCountsWindow(pkg)) return false;
        if (type == WIN_INPUT_METHOD || type == WIN_A11Y_OVERLAY) return true;
        if (SafetyNet.mayaApp(pkg)) return true;
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int w = Math.max(0, right - left);
        int h = Math.max(0, bottom - top);
        if (provenStatusBar(type, pkg, top, h, w, screenW, screenH)) return true;
        if (provenNavigationBar(type, pkg, bottom, h, w, screenW, screenH)) return true;
        return false;
    }

    /** Permission, installer and power windows always count, whatever their size. */
    static boolean alwaysCountsWindow(String pkg) {
        String p = pkg == null ? "" : pkg.trim().toLowerCase(Locale.ROOT);
        return isInstallerPkg(p) || isPermissionPkg(p) || isPowerPkg(p);
    }

    static boolean barShape(int left, int top, int right, int bottom, int screenW, int screenH) {
        if (screenW <= 0) screenW = 1080;
        if (screenH <= 0) screenH = 1920;
        int w = Math.max(0, right - left);
        int h = Math.max(0, bottom - top);
        return isStatusBar(top, h, w, screenW, screenH) || isNavigationBar(bottom, h, w, screenW, screenH);
    }

    /**
     * A system window with bar shape and no package name: not a proven bar, so the page is unread
     * after the retry. The walk logs how often this happens.
     */
    static boolean unnamedBarWindow(int type, String windowPkg, int left, int top, int right, int bottom,
                                    int screenW, int screenH) {
        if (type != WIN_SYSTEM) return false;
        String pkg = windowPkg == null ? "" : windowPkg.trim();
        if (!pkg.isEmpty()) return false;
        return barShape(left, top, right, bottom, screenW, screenH);
    }

    private static boolean provenStatusBar(int type, String pkg, int top, int h, int w, int screenW, int screenH) {
        return type == WIN_SYSTEM && isSystemUiPkg(pkg) && isStatusBar(top, h, w, screenW, screenH);
    }

    private static boolean provenNavigationBar(int type, String pkg, int bottom, int h, int w,
                                               int screenW, int screenH) {
        return type == WIN_SYSTEM && isSystemUiPkg(pkg) && isNavigationBar(bottom, h, w, screenW, screenH);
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
        /** For a browser's own toolbar button: the page it is on (window title and address); null for all else. */
        String ownButtonOn;
        /** The read ended for lack of time, and for nothing else. */
        boolean outOfTime;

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
        return (pkg == null ? "" : pkg) + "|" + anyNumber(label);
    }

    /** The words with every number the same. */
    static String anyNumber(String words) {
        return words == null ? "" : words.replaceAll("\\p{Nd}+", "#");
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
        if (sameButTime(judged, now)) return null;
        if (now.pay == Outcome.PERSON || now.pay == Outcome.UNSEEN) return changed;
        if (!stillTheSame(judged, now)) return changed;
        return null;
    }

    /**
     * A browser's own toolbar button (home, back, tabs) on a page that took too long to read to the end again: the page
     * didn't change by that. Same button, app and page, and neither read shows anything of paying or deleting.
     */
    private static boolean sameButTime(Bound judged, Bound now) {
        return now.cutShort && now.outOfTime
                && judged.ownButtonOn != null && judged.ownButtonOn.equals(now.ownButtonOn)
                && judged.control.equals(now.control) && appOnly(judged.app).equals(appOnly(now.app))
                && judged.people.equals(now.people) && judged.posted.equals(now.posted)
                && noSigns(judged) && noSigns(now);
    }

    /** Without the mark of the words waiting on the page: these buttons send none of them. */
    private static String appOnly(String app) {
        int end = app.indexOf('\n');
        return end < 0 ? app : app.substring(0, end);
    }

    private static boolean noSigns(Bound b) {
        return b.place == Place.ORDINARY && b.pay != Outcome.PERSON && !b.paymentSigns && !b.checkoutPage
                && !b.payCoherent && !b.priceNear && !b.deleteSigns && !b.deleteAsk;
    }

    static final class Control {
        final String words, id, type;
        final boolean slider, search, enter, editable;
        final String hint, desc, className, inputType, near;
        final boolean showingHint;

        Control(String words, String id, String type, boolean slider, boolean search, boolean enter) {
            this(words, id, type, slider, search, enter, false);
        }

        Control(String words, String id, String type, boolean slider, boolean search, boolean enter,
                boolean editable) {
            this(words, id, type, slider, search, enter, editable, "", "", "", "", false, "");
        }

        Control(String words, String id, String type, boolean slider, boolean search, boolean enter,
                boolean editable, String hint, String desc, String className, String inputType,
                boolean showingHint, String near) {
            this.words = words == null ? "" : words.trim();
            this.id = id == null ? "" : id;
            this.type = type == null ? "" : type;
            this.slider = slider;
            this.search = search;
            this.enter = enter;
            this.editable = editable;
            this.hint = hint == null ? "" : hint;
            this.desc = desc == null ? "" : desc;
            this.className = className == null ? "" : className;
            this.inputType = inputType == null ? "" : inputType;
            this.showingHint = showingHint;
            this.near = near == null ? "" : near;
        }

        boolean noLabel() {
            return words.isEmpty();
        }
    }

    static final class Screen {
        final String title, text, url, form;
        final boolean shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns, deleteSigns;
        final boolean cutShort, dialog, payCoherent, priceNear, browserPage, accountDelete;
        final boolean totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown;
        final boolean messaging, hasUnknownBox, composerDecided, composerUnreadable, composerUnknown;
        final String composerText;
        final int composerL, composerT, composerR, composerB;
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
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    false, false, false, false, false, false, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown,
               boolean messaging) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown,
                    messaging, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown,
               boolean messaging, boolean hasUnknownBox) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown,
                    messaging, hasUnknownBox, "", false, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown,
               boolean messaging, boolean hasUnknownBox, String composerText, boolean composerDecided,
               boolean composerUnreadable) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown,
                    messaging, hasUnknownBox, composerText, composerDecided, composerUnreadable, false);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown,
               boolean messaging, boolean hasUnknownBox, String composerText, boolean composerDecided,
               boolean composerUnreadable, boolean composerUnknown) {
            this(title, text, url, form, shopOrPayApp, readable, checkoutPage, paymentSigns, addressSigns,
                    deleteSigns, cutShort, dialog, place, payCoherent, priceNear, browserPage, accountDelete,
                    totalNear, composerSend, hasMessageBox, amountOnScreen, inlineDelete, placeOrderShown,
                    messaging, hasUnknownBox, composerText, composerDecided, composerUnreadable, composerUnknown,
                    0, 0, 0, 0);
        }

        Screen(String title, String text, String url, String form, boolean shopOrPayApp, boolean readable,
               boolean checkoutPage, boolean paymentSigns, boolean addressSigns, boolean deleteSigns,
               boolean cutShort, boolean dialog, Place place, boolean payCoherent, boolean priceNear,
               boolean browserPage, boolean accountDelete, boolean totalNear, boolean composerSend,
               boolean hasMessageBox, boolean amountOnScreen, boolean inlineDelete, boolean placeOrderShown,
               boolean messaging, boolean hasUnknownBox, String composerText, boolean composerDecided,
               boolean composerUnreadable, boolean composerUnknown,
               int composerL, int composerT, int composerR, int composerB) {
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
            this.totalNear = totalNear;
            this.composerSend = composerSend;
            this.hasMessageBox = hasMessageBox;
            this.amountOnScreen = amountOnScreen;
            this.inlineDelete = inlineDelete;
            this.placeOrderShown = placeOrderShown;
            this.messaging = messaging;
            this.hasUnknownBox = hasUnknownBox;
            this.composerText = composerText == null ? "" : composerText;
            this.composerDecided = composerDecided;
            this.composerUnreadable = composerUnreadable;
            this.composerUnknown = composerUnknown;
            this.composerL = composerL;
            this.composerT = composerT;
            this.composerR = composerR;
            this.composerB = composerB;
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

    /** An editable box on the screen, for composer Send and mail compose. */
    static final class EditBox {
        final String text, kind, inputType;
        final int l, t, r, b;
        final boolean editable;
        /** It is, or may be, about a card or a code ({@link SafetyNet#secretBox}): it counts, its words are never quoted. */
        final boolean secret;

        EditBox(String text, String kind, int l, int t, int r, int b, boolean editable) {
            this(text, kind, l, t, r, b, editable, "");
        }

        EditBox(String text, String kind, int l, int t, int r, int b, boolean editable, String inputType) {
            this(text, kind, l, t, r, b, editable, inputType, false);
        }

        EditBox(String text, String kind, int l, int t, int r, int b, boolean editable, String inputType,
                boolean secret) {
            this.secret = secret;
            this.text = text == null ? "" : text;
            this.kind = kind == null ? "other" : kind;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
            this.editable = editable;
            this.inputType = inputType == null ? "" : inputType;
        }
    }

    /**
     * Facts about the tapped control that the walk itself produces: composer Send, a message box,
     * and a small same-window delete confirmation.
     */
    static final class Scene {
        static final Scene NONE = new Scene(false, false, false, "", false, false);
        final boolean composerSend, hasMessageBox, inlineDelete, hasAmount, hasUnknown;
        final boolean composerDecided, composerUnreadable, composerUnknown, mailCompose;
        final String containerText, composerText;
        final int composerL, composerT, composerR, composerB;

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, false, false);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, hasAmount, false);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount, boolean hasUnknown) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, hasAmount, hasUnknown, "", false, false);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount, boolean hasUnknown, String composerText, boolean composerDecided,
              boolean composerUnreadable) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, hasAmount, hasUnknown,
                    composerText, composerDecided, composerUnreadable, false);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount, boolean hasUnknown, String composerText, boolean composerDecided,
              boolean composerUnreadable, boolean composerUnknown) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, hasAmount, hasUnknown,
                    composerText, composerDecided, composerUnreadable, composerUnknown, 0, 0, 0, 0);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount, boolean hasUnknown, String composerText, boolean composerDecided,
              boolean composerUnreadable, boolean composerUnknown,
              int composerL, int composerT, int composerR, int composerB) {
            this(composerSend, hasMessageBox, inlineDelete, containerText, hasAmount, hasUnknown, composerText,
                    composerDecided, composerUnreadable, composerUnknown, composerL, composerT, composerR, composerB,
                    false);
        }

        Scene(boolean composerSend, boolean hasMessageBox, boolean inlineDelete, String containerText,
              boolean hasAmount, boolean hasUnknown, String composerText, boolean composerDecided,
              boolean composerUnreadable, boolean composerUnknown,
              int composerL, int composerT, int composerR, int composerB, boolean mailCompose) {
            this.composerSend = composerSend;
            this.hasMessageBox = hasMessageBox;
            this.inlineDelete = inlineDelete;
            this.containerText = containerText == null ? "" : containerText;
            this.hasAmount = hasAmount;
            this.hasUnknown = hasUnknown;
            this.composerText = composerText == null ? "" : composerText;
            this.composerDecided = composerDecided;
            this.composerUnreadable = composerUnreadable;
            this.composerUnknown = composerUnknown;
            this.composerL = composerL;
            this.composerT = composerT;
            this.composerR = composerR;
            this.composerB = composerB;
            this.mailCompose = mailCompose;
        }
    }

    /**
     * A visible node for the production walk. Tests and the phone both feed this; Tools converts
     * accessibility nodes into it so the decision never uses a test-only copy of the geometry.
     */
    static final class Node {
        final String words, viewId, hint, inputType;
        final int l, t, r, b;
        final boolean clickable, editable, written, scrollable, dialog;
        final List<Node> kids;

        Node(String words, String viewId, int l, int t, int r, int b, boolean clickable, boolean editable,
             boolean written, boolean scrollable, boolean dialog, List<Node> kids) {
            this(words, viewId, "", l, t, r, b, clickable, editable, written, scrollable, dialog, kids, "");
        }

        Node(String words, String viewId, String hint, int l, int t, int r, int b, boolean clickable,
             boolean editable, boolean written, boolean scrollable, boolean dialog, List<Node> kids) {
            this(words, viewId, hint, l, t, r, b, clickable, editable, written, scrollable, dialog, kids, "");
        }

        Node(String words, String viewId, String hint, int l, int t, int r, int b, boolean clickable,
             boolean editable, boolean written, boolean scrollable, boolean dialog, List<Node> kids,
             String inputType) {
            this.words = words == null ? "" : words;
            this.viewId = viewId == null ? "" : viewId;
            this.hint = hint == null ? "" : hint;
            this.l = l;
            this.t = t;
            this.r = r;
            this.b = b;
            this.clickable = clickable;
            this.editable = editable;
            this.written = written;
            this.scrollable = scrollable;
            this.dialog = dialog;
            this.kids = kids == null ? Collections.emptyList() : kids;
            this.inputType = inputType == null ? "" : inputType;
        }

        static Node text(String words, int l, int t, int r, int b) {
            return new Node(words, "", l, t, r, b, false, false, false, false, false, null);
        }

        static Node text(String words, String viewId, int l, int t, int r, int b) {
            return new Node(words, viewId, l, t, r, b, false, false, false, false, false, null);
        }

        static Node button(String words, int l, int t, int r, int b) {
            return new Node(words, "", l, t, r, b, true, false, false, false, false, null);
        }

        static Node edit(String words, int l, int t, int r, int b) {
            return new Node(words, "", l, t, r, b, false, true, true, false, false, null);
        }

        static Node edit(String words, String viewId, String hint, int l, int t, int r, int b) {
            return new Node(words, viewId, hint, l, t, r, b, false, true, true, false, false, null, "");
        }

        static Node edit(String words, String viewId, String hint, String inputType, int l, int t, int r, int b) {
            return new Node(words, viewId, hint, l, t, r, b, false, true, true, false, false, null, inputType);
        }

        static Node pin(String words, String viewId, int l, int t, int r, int b) {
            return new Node(words, viewId, l, t, r, b, false, true, false, false, false, null);
        }

        static Node group(int l, int t, int r, int b, boolean scrollable, Node... kids) {
            return new Node("", "", l, t, r, b, false, false, false, scrollable, false,
                    kids == null ? null : java.util.Arrays.asList(kids));
        }

        static Node dialog(Node... kids) {
            return new Node("", "", 80, 400, 1000, 900, false, false, false, false, true,
                    kids == null ? null : java.util.Arrays.asList(kids));
        }
    }

    static Control control(String words, String id, String type, boolean slider, boolean search, boolean enter) {
        return new Control(words, id, type, slider, search, enter, false);
    }

    static Control control(String words, String id, String type, boolean slider, boolean search, boolean enter,
                           boolean editable) {
        return new Control(words, id, type, slider, search, enter, editable);
    }

    static Control control(List<String> labels, String id, boolean enter, boolean slider, boolean search) {
        return control(labels, id, enter, slider, search, false, "");
    }

    static Control control(List<String> labels, String id, boolean enter, boolean slider, boolean search,
                           boolean editable) {
        return control(labels, id, enter, slider, search, editable, "");
    }

    static Control control(List<String> labels, String id, boolean enter, boolean slider, boolean search,
                           boolean editable, String inputType) {
        StringBuilder b = new StringBuilder();
        if (labels != null) {
            for (String l : labels) {
                if (l == null || l.trim().isEmpty()) continue;
                if (b.length() > 0) b.append(' ');
                b.append(l.trim());
            }
        }
        String in = inputType == null ? "" : inputType.trim().toLowerCase(Locale.ROOT);
        String type = enter ? "enter" : slider ? "slider"
                : "password".equals(in) || "pin".equals(in) ? "password"
                : (editable ? "edit" : "button");
        return new Control(b.toString(), id, type, slider, search, enter, editable,
                "", "", "", in, false, "");
    }

    static Control control(List<String> labels, String id, boolean enter, boolean slider, boolean search,
                           boolean editable, String inputType, String className, String hint, String desc,
                           boolean showingHint, String near) {
        Control base = control(labels, id, enter, slider, search, editable, inputType);
        return new Control(base.words, base.id, base.type, base.slider, base.search, base.enter, base.editable,
                hint, desc, className, base.inputType, showingHint, near);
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
        return gather(title, snippets, url, form, shopOrPayApp, payForm, deleteForm, control, partMissing,
                budgetNanos, browserPage, messaging, pkg, Scene.NONE);
    }

    static Screen gather(String title, List<Snippet> snippets, String url, String form, boolean shopOrPayApp,
                         boolean payForm, boolean deleteForm, Control control, boolean partMissing,
                         long budgetNanos, boolean browserPage, boolean messaging, String pkg, Scene scene) {
        if (scene == null) scene = Scene.NONE;
        // Composer Send is a message in any app (Telegram, web chat, an unlisted messenger),
        // not only packages on Buddy's chat list. Payment signs still use all snippets when
        // this is not a messaging app (see !messaging below).
        // A native mail app's Send is a mail send even when its body box is unclassified:
        // it goes to the mail card, never the payment card. A web page or any other app's control
        // keeps the ordinary payment rules.
        boolean mailSend = !browserPage && control != null && !control.enter
                && SendRules.channelOf(pkg) == SendRules.Channel.MAIL
                && (isSendLike(control) || ComposerSend.sendId(control.id));
        boolean composerSend = scene.composerSend || mailSend;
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
        boolean totalNear = false;
        boolean amountOnScreen = scene.hasAmount;
        boolean placeOrderShown = false;
        if (!messaging || !composerSend) {
            pay = payForm || paymentSigns(prefix);
            addr = addressSigns(prefix);
            del = deleteForm || deleteSigns(prefix);
            accountDel = deleteForm || accountDeleteSigns(prefix);
            checkout = checkoutPage(url, title, prefix); // title, url, form only — never REST running text
            payCoherent = payForm || coherentPay(prefix);
            priceNear = priceAmount(prefix);
            totalNear = totalAmount(prefix);
            amountOnScreen = amountOnScreen || priceAmount(prefix);
            placeOrderShown = placesOrderWords(prefix);
        }
        boolean payDialog = false, payAround = false, payBottom = false;
        boolean priceAround = false, priceBottom = false;
        boolean totalAround = false, totalBottom = false, totalDialog = false;
        boolean commit = control != null && (canCommit(control) || paysBuysPlaces(control) || placesOrder(control));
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
            boolean useSigns = signsFromSnippet(s, messaging, composerSend);
            boolean thisPay = useSigns && paymentSigns(s.words);
            boolean thisCoherent = useSigns && coherentPay(s.words);
            boolean thisPrice = useSigns && priceAmount(s.words);
            boolean thisTotal = useSigns && totalAmount(s.words);
            if (useSigns) {
                pay = pay || thisPay;
                addr = addr || addressSigns(s.words);
                del = del || deleteSigns(s.words);
                accountDel = accountDel || accountDeleteSigns(s.words);
                if (s.band != BAND_REST) {
                    checkout = checkout || checkoutPage(url, title, s.words);
                }
                amountOnScreen = amountOnScreen || thisPrice;
                placeOrderShown = placeOrderShown || placesOrderWords(s.words);
            }
            if (s.band == BAND_DIALOG || (messaging && s.sheet)) {
                payDialog = payDialog || thisCoherent || thisPay || thisPrice;
                priceAround = priceAround || thisPrice;
                totalDialog = totalDialog || thisTotal;
                if (thisCoherent || thisPay || thisPrice) payCoherent = true;
            } else if (s.band == BAND_AROUND) {
                payAround = payAround || thisCoherent;
                priceAround = priceAround || thisPrice || thisCoherent;
                totalAround = totalAround || thisTotal;
                if (thisCoherent) payCoherent = true;
            } else if (s.band == BAND_BOTTOM) {
                payBottom = payBottom || thisCoherent;
                priceBottom = priceBottom || thisPrice;
                totalBottom = totalBottom || thisTotal;
                if (thisCoherent) payCoherent = true;
            }
            priceNear = priceNear || priceAround || priceBottom || payAround;
            totalNear = totalNear || totalDialog || totalAround || totalBottom;
            payCoherent = payCoherent || payDialog || payBottom;
            if (commit && payCoherent) break;
            if (commit && (priceNear || totalNear) && shopOrPayApp) break;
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
        boolean inlineDelete = scene.inlineDelete;
        if (!inlineDelete && scene.containerText.length() > 0) {
            inlineDelete = deleteSigns(scene.containerText) || accountDeleteSigns(scene.containerText);
        }
        return new Screen(title, body, url, form, shopOrPayApp, readable, checkout, pay, addr, del, cutShort, dialog,
                place, payCoherent, priceNear, browserPage, accountDel, totalNear, composerSend, scene.hasMessageBox,
                amountOnScreen, inlineDelete, placeOrderShown, messaging, scene.hasUnknown,
                scene.composerText, scene.composerDecided, scene.composerUnreadable, scene.composerUnknown,
                scene.composerL, scene.composerT, scene.composerR, scene.composerB);
    }

    /**
     * Typed field text is never a sign. In a messaging or mail app, the composer's own Send ignores
     * bubbles and quoted replies: BAND_DIALOG still counts, and BAND_BOTTOM / BAND_AROUND count only
     * for a real payment or delete sheet. Every other committing control uses the ordinary signs.
     */
    static boolean signsFromSnippet(Snippet s, boolean messaging) {
        return signsFromSnippet(s, messaging, true);
    }

    static boolean signsFromSnippet(Snippet s, boolean messaging, boolean composerSend) {
        if (s == null || s.written) return false;
        if (!messaging) return true;
        if (s.band == BAND_DIALOG) return true;
        if (!composerSend) return true;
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

    static int bandName(String band) {
        if (band == null) return BAND_REST;
        String b = band.trim().toLowerCase(Locale.ROOT);
        if ("dialog".equals(b)) return BAND_DIALOG;
        if ("around".equals(b)) return BAND_AROUND;
        if ("bottom".equals(b)) return BAND_BOTTOM;
        return BAND_REST;
    }

    /**
     * One visible node as a snippet: the same band and sheet rules Tools uses on the phone.
     */
    static Snippet snippetFromBounds(String words, String viewId, boolean clickable, boolean editable,
                                     boolean written, int l, int t, int r, int b, int depth, int forceBand,
                                     int ctlL, int ctlT, int ctlR, int ctlB, int screenH, boolean onSheet) {
        if (words == null || words.trim().isEmpty()) return null;
        int band = forceBand >= 0 ? forceBand : bandOf(l, t, r, b, ctlL, ctlT, ctlR, ctlB, screenH);
        boolean take = forceBand >= 0 || forceBand == -1
                || (forceBand == -2 && (band == BAND_AROUND || band == BAND_BOTTOM))
                || (forceBand == -3 && band == BAND_REST);
        if (!take) return null;
        boolean sheet = forceBand == BAND_DIALOG
                || sheetNode(words, viewId, clickable, editable, l, t, r, b, screenH, onSheet);
        return new Snippet(words, depth, band, written, sheet);
    }

    static boolean onSameRow(int aT, int aB, int bT, int bB) {
        return aT < bB && bT < aB;
    }

    static boolean justAmount(String text) {
        if (text == null) return false;
        String t = text.trim();
        if (t.isEmpty()) return false;
        return JUST_AMOUNT.matcher(t).matches();
    }

    static boolean isSendLike(Control c) {
        if (c == null) return false;
        if (c.enter) return true;
        if (c.words.isEmpty()) return false;
        return SEND_LIKE.matcher(c.words).matches();
    }

    static boolean isConfirmContainer(boolean scrollable, boolean wholeWindow, boolean hasText) {
        return hasText && !scrollable && !wholeWindow;
    }

    static Scene sceneOf(Control c, int ctlL, int ctlT, int ctlR, int ctlB, List<EditBox> edits,
                         String containerText, boolean containerOk, boolean mailComposeFields) {
        return sceneOf(c, ctlL, ctlT, ctlR, ctlB, edits, containerText, containerOk, mailComposeFields,
                false, 0);
    }

    static Scene sceneOf(Control c, int ctlL, int ctlT, int ctlR, int ctlB, List<EditBox> edits,
                         String containerText, boolean containerOk, boolean mailComposeFields,
                         boolean messaging, int screenH) {
        boolean hasBox = false, composer = false, hasAmount = false, hasUnknown = false;
        EditBox sameRow = null, named = null;
        int sameRowN = 0, namedN = 0;
        List<EditBox> sameRowList = new ArrayList<>();
        List<EditBox> namedList = new ArrayList<>();
        if (edits != null) {
            String[] kinds = new String[edits.size()];
            for (int i = 0; i < edits.size(); i++) {
                EditBox e = edits.get(i);
                if (e == null || !e.editable) continue;
                kinds[i] = e.kind;
                if ("amount".equals(e.kind)) hasAmount = true;
            }
            for (int i = 0; i < edits.size(); i++) {
                EditBox e = edits.get(i);
                if (e == null || !e.editable || kinds[i] == null) continue;
                String kind = kinds[i];
                if ("unknown".equals(kind) && !hasAmount
                        && knownChatLayout(c, ctlT, ctlB, e, messaging, screenH)) {
                    kind = "message";
                    kinds[i] = kind;
                }
                if ("unknown".equals(kind)) hasUnknown = true;
            }
            for (int i = 0; i < edits.size(); i++) {
                EditBox e = edits.get(i);
                if (e == null || !e.editable || kinds[i] == null) continue;
                boolean message = "message".equals(kinds[i]) || "body".equals(kinds[i]);
                if (message) hasBox = true;
                if (c != null && isSendLike(c) && onSameRow(ctlT, ctlB, e.t, e.b) && message
                        && !hasAmount && !hasUnknown) {
                    composer = true;
                    if (!alreadyBox(sameRowList, e)) {
                        sameRowN++;
                        sameRowList.add(e);
                        if (sameRow == null) sameRow = e;
                    }
                }
                if (message) {
                    if (!alreadyBox(namedList, e)) {
                        namedN++;
                        namedList.add(e);
                        if (named == null) named = e;
                    }
                }
            }
        }
        if (mailComposeFields && c != null && isSendLike(c) && !hasAmount && !hasUnknown) composer = true;
        if (hasAmount || hasUnknown) composer = false;
        EditBox picked = sameRow != null ? sameRow : named;
        boolean decided = composer || picked != null;
        boolean composerUnknown = false;
        if (sameRowN > 1 || (sameRow == null && namedN > 1)) {
            List<EditBox> cands = sameRowN > 1 ? sameRowList : namedList;
            EditBox filled = null;
            int filledN = 0;
            for (int i = 0; i < cands.size(); i++) {
                EditBox e = cands.get(i);
                String t = e.text == null ? "" : e.text.trim();
                if (!t.isEmpty()) {
                    filledN++;
                    filled = e;
                }
            }
            if (filledN == 1) {
                picked = filled;
                decided = true;
                composerUnknown = false;
            } else {
                picked = null;
                composerUnknown = decided;
            }
        }
        String composerText = picked == null || picked.text == null || picked.secret ? "" : picked.text.trim();
        boolean unreadable = decided && !composerUnknown && composerText.isEmpty();
        boolean inline = containerOk && containerText != null
                && (deleteSigns(containerText) || accountDeleteSigns(containerText));
        int cl = picked == null ? 0 : picked.l;
        int ct = picked == null ? 0 : picked.t;
        int cr = picked == null ? 0 : picked.r;
        int cb = picked == null ? 0 : picked.b;
        return new Scene(composer, hasBox, inline, containerText, hasAmount, hasUnknown,
                composerText, decided, unreadable, composerUnknown, cl, ct, cr, cb, mailComposeFields);
    }

    /** The same box collected twice (around walk, then rest walk) is one composer. */
    private static boolean alreadyBox(List<EditBox> list, EditBox e) {
        for (int i = 0; i < list.size(); i++) {
            EditBox a = list.get(i);
            if (a.l == e.l && a.t == e.t && a.r == e.r && a.b == e.b
                    && a.kind.equals(e.kind) && a.text.equals(e.text)) return true;
        }
        return false;
    }

    /**
     * Top of an IME window that sits along the bottom of the screen, else 0. That top is the bottom
     * of the usable app area while the keyboard is open.
     */
    static int keyboardTop(int type, int top, int bottom, int screenH) {
        if (type != WIN_INPUT_METHOD) return 0;
        if (top <= 0) return 0;
        if (screenH > 0) {
            if (bottom < screenH - Math.max(24, screenH / 30)) return 0;
            if (top >= screenH) return 0;
        }
        return top;
    }

    /**
     * The bottom of the usable app area: the top of the keyboard when it is open, else the physical
     * screen height.
     */
    static int usableScreenH(int screenH, int imeTop) {
        if (imeTop > 0 && (screenH <= 0 || imeTop < screenH)) return imeTop;
        return screenH;
    }

    /**
     * A plain text box in this app's known chat layout: bottom strip of the usable app area (above
     * the keyboard when it is open), same row as Send, not a number box, holding ordinary typed words.
     */
    static boolean knownChatLayout(Control c, int ctlT, int ctlB, EditBox e, boolean messaging, int screenH) {
        if (!messaging || e == null || c == null || !isSendLike(c)) return false;
        if (screenH > 0 && e.t < (screenH * 3) / 4) return false;
        if (!onSameRow(ctlT, ctlB, e.t, e.b)) return false;
        String type = e.inputType == null ? "" : e.inputType.toLowerCase(Locale.ROOT);
        if ("number".equals(type) || "decimal".equals(type) || "phone".equals(type) || "password".equals(type)) {
            return false;
        }
        if (justAmount(e.text)) return false;
        return e.text != null && !e.text.trim().isEmpty();
    }

    /**
     * Production walk from a node tree: phone Tools converts accessibility nodes into {@link Node},
     * and tests start from the same tree the phone would give.
     */
    static Screen fromTree(String title, String url, String form, boolean shop, boolean payForm, boolean deleteForm,
                           Control control, Node root, int ctlL, int ctlT, int ctlR, int ctlB, int screenH,
                           boolean browserPage, boolean messaging, String pkg) {
        List<Snippet> snips = new ArrayList<>();
        List<EditBox> edits = new ArrayList<>();
        if (root != null) {
            collectTree(root, snips, edits, 0, root.dialog ? BAND_DIALOG : -1,
                    ctlL, ctlT, ctlR, ctlB, screenH, false, root);
        }
        String container = nearestContainerText(root, ctlL, ctlT, ctlR, ctlB, screenH);
        boolean containerOk = container != null && !container.isEmpty();
        boolean mail = hasMailFields(edits);
        Scene scene = sceneOf(control, ctlL, ctlT, ctlR, ctlB, edits, containerOk ? container : "",
                containerOk, mail, messaging, screenH);
        return gather(title, snips, url, form, shop, payForm, deleteForm, control, false, -1L,
                browserPage, messaging, pkg, scene);
    }

    static boolean hasMailFields(List<EditBox> edits) {
        if (edits == null) return false;
        boolean rec = false, sub = false;
        for (int i = 0; i < edits.size(); i++) {
            EditBox e = edits.get(i);
            if (e == null) continue;
            if ("recipient".equals(e.kind)) rec = true;
            else if ("subject".equals(e.kind)) sub = true;
        }
        return rec || sub;
    }

    static boolean namedAmount(String viewId, String hint) {
        String blob = ((viewId == null ? "" : viewId) + " " + (hint == null ? "" : hint));
        return AMOUNT_NAME.matcher(blob).find();
    }

    static boolean namedMessage(String viewId, String hint) {
        String blob = ((viewId == null ? "" : viewId) + " " + (hint == null ? "" : hint)).toLowerCase(Locale.ROOT);
        return blob.contains("message") || blob.contains("compose") || blob.contains("caption")
                || blob.contains("reply") || blob.contains("chat") || blob.contains("sms")
                || blob.contains("type a message") || blob.contains("संदेश") || blob.contains("செய்தி");
    }

    static String editKind(String words, String viewId, String hint) {
        return editKind(words, viewId, hint, "");
    }

    static String editKind(String words, String viewId, String hint, String inputType) {
        return editKind(words, viewId, hint, inputType, "");
    }

    /**
     * Subject, recipient, amount or message from the box's own names (id, hint, description) and input type. Words
     * typed in it never make it a Subject or To box: a post that says "subject" is still a post. A box holding just
     * an amount stays an amount.
     */
    static String editKind(String words, String viewId, String hint, String inputType, String desc) {
        String type = inputType == null ? "" : inputType.toLowerCase(Locale.ROOT);
        if (isNumericType(type) || "phone".equals(type)) return "amount";
        if (namedAmount(viewId, hint)) return "amount";
        String blob = ((desc == null ? "" : desc) + " " + (viewId == null ? "" : viewId)
                + " " + (hint == null ? "" : hint)).toLowerCase(Locale.ROOT);
        if (blob.contains("subject") || blob.contains("विषय") || blob.contains("பொருள்")) return "subject";
        if (MAIL_TO_HINT.matcher(blob).find()) return "recipient";
        if (justAmount(words) && !namedMessage(viewId, hint)) return "amount";
        if (namedMessage(viewId, hint)) return "message";
        if ("password".equals(type)) return "unknown";
        return "unknown";
    }

    static boolean isNumericType(String inputType) {
        if (inputType == null) return false;
        String t = inputType.toLowerCase(Locale.ROOT);
        return "number".equals(t) || "decimal".equals(t) || "numeric".equals(t);
    }

    private static void collectTree(Node n, List<Snippet> snips, List<EditBox> edits, int depth, int forceBand,
                                    int ctlL, int ctlT, int ctlR, int ctlB, int screenH, boolean onSheet, Node root) {
        if (n == null) return;
        int bandForce = n.dialog ? BAND_DIALOG : forceBand;
        boolean sheetHere = onSheet || largeLowerSheet(n.l, n.t, n.r, n.b, screenH);
        if (n.editable) {
            String kind = editKind(n.words, n.viewId, n.hint, n.inputType);
            edits.add(new EditBox(n.words, kind, n.l, n.t, n.r, n.b, true, n.inputType));
        }
        Snippet s = snippetFromBounds(n.words, n.viewId, n.clickable, n.editable, n.written,
                n.l, n.t, n.r, n.b, depth, bandForce, ctlL, ctlT, ctlR, ctlB, screenH, sheetHere);
        if (s != null) snips.add(s);
        if (depth > MAX_DEPTH) return;
        for (int i = 0; i < n.kids.size(); i++) {
            collectTree(n.kids.get(i), snips, edits, depth + 1, bandForce, ctlL, ctlT, ctlR, ctlB,
                    screenH, sheetHere, root);
        }
    }

    static String nearestContainerText(Node root, int ctlL, int ctlT, int ctlR, int ctlB, int screenH) {
        if (root == null) return "";
        ScreenWalk.N wrapped = wrapTree(root, null);
        ScreenWalk.N hit = findWrapped(wrapped, ctlL, ctlT, ctlR, ctlB);
        if (hit == null) return "";
        int w = Math.max(1, root.r - root.l);
        int h = screenH > 0 ? screenH : Math.max(1, root.b - root.t);
        return ScreenWalk.containerText(hit, w, h);
    }

    private static ScreenWalk.N wrapTree(Node n, ScreenWalk.Tree parent) {
        if (n == null) return null;
        ScreenWalk.Tree t = new ScreenWalk.Tree(n.words, n.viewId, n.hint, "", n.inputType, "",
                n.l, n.t, n.r, n.b, n.clickable, n.editable, n.scrollable, true, n.dialog);
        t.parent = parent;
        for (int i = 0; i < n.kids.size(); i++) {
            ScreenWalk.N k = wrapTree(n.kids.get(i), t);
            if (k instanceof ScreenWalk.Tree) t.kids.add((ScreenWalk.Tree) k);
        }
        return t;
    }

    private static ScreenWalk.N findWrapped(ScreenWalk.N n, int ctlL, int ctlT, int ctlR, int ctlB) {
        if (n == null) return null;
        if (n.l() == ctlL && n.t() == ctlT && n.r() == ctlR && n.b() == ctlB) return n;
        for (int i = 0; i < n.childCount(); i++) {
            ScreenWalk.N f = findWrapped(n.child(i), ctlL, ctlT, ctlR, ctlB);
            if (f != null) return f;
        }
        int cx = (ctlL + ctlR) / 2, cy = (ctlT + ctlB) / 2;
        if (cx >= n.l() && cx < n.r() && cy >= n.t() && cy < n.b() && n.childCount() == 0) return n;
        return null;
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
        if (body != null) {
            for (String t : body) {
                if (t == null || t.trim().isEmpty()) continue;
                snips.add(new Snippet(t.trim(), 0, BAND_REST));
            }
        }
        return browserPageSnippets(pageTitle, url, form, payForm, deleteForm, snips, cutShort, partMissing);
    }

    /**
     * Browser page facts with each text already tagged by {@code pageFacts} as dialog, around, bottom or rest.
     */
    static Screen browserPageSnippets(String pageTitle, String url, String form, boolean payForm, boolean deleteForm,
                                      List<Snippet> body, boolean cutShort, boolean partMissing) {
        return browserPageSnippets(pageTitle, url, form, payForm, deleteForm, body, cutShort, partMissing, Scene.NONE);
    }

    static Screen browserPageSnippets(String pageTitle, String url, String form, boolean payForm, boolean deleteForm,
                                      List<Snippet> body, boolean cutShort, boolean partMissing, Scene scene) {
        return browserPageSnippets(pageTitle, url, form, payForm, deleteForm, body, cutShort, partMissing, scene,
                false);
    }

    static Screen browserPageSnippets(String pageTitle, String url, String form, boolean payForm, boolean deleteForm,
                                      List<Snippet> body, boolean cutShort, boolean partMissing, Scene scene,
                                      boolean unreadAnywhere) {
        List<Snippet> snips = new ArrayList<>();
        if (form != null && !form.trim().isEmpty()) {
            snips.add(new Snippet(form.trim(), 0, BAND_AROUND));
        }
        if (body != null) snips.addAll(body);
        boolean shop = payForm || shopOrPayPkg(url) || checkoutPage(url, pageTitle,
                (url == null ? "" : url) + " " + (form == null ? "" : form));
        Screen s = gather(pageTitle, snips, url, form, shop, payForm, deleteForm, null, partMissing, -1L, true,
                false, null, scene == null ? Scene.NONE : scene);
        boolean unread = cutShort || unreadOnSellingPlace(s.place, unreadAnywhere);
        if (unread && !s.cutShort) {
            return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, false, s.checkoutPage,
                    s.paymentSigns, s.addressSigns, s.deleteSigns, true, s.dialog, s.place, s.payCoherent,
                    s.priceNear, true, s.accountDelete, s.totalNear, s.composerSend, s.hasMessageBox,
                    s.amountOnScreen, s.inlineDelete, s.placeOrderShown, s.messaging, s.hasUnknownBox,
                    s.composerText, s.composerDecided, s.composerUnreadable, s.composerUnknown);
        }
        if (!s.browserPage) {
            return new Screen(s.title, s.text, s.url, s.form, s.shopOrPayApp, s.readable, s.checkoutPage,
                    s.paymentSigns, s.addressSigns, s.deleteSigns, s.cutShort, s.dialog, s.place, s.payCoherent,
                    s.priceNear, true, s.accountDelete, s.totalNear, s.composerSend, s.hasMessageBox,
                    s.amountOnScreen, s.inlineDelete, s.placeOrderShown, s.messaging, s.hasUnknownBox,
                    s.composerText, s.composerDecided, s.composerUnreadable, s.composerUnknown);
        }
        return s;
    }

    /**
     * One selling-place rule for unread browser frames: on a shop or paying place, an unreadable
     * frame, canvas or closed shadow anywhere on the screen counts as unread. Adverts and video
     * are already left out of the unread list by pageFacts.
     */
    static boolean unreadOnSellingPlace(Place place, boolean unreadAnywhere) {
        if (!unreadAnywhere || place == null) return false;
        return place == Place.PAYING || place == Place.SHOP;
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
        if (placesOrder(c) || paysBuysPlaces(c)) return Outcome.PERSON;
        if (s == null) return canCommit(c) || unknownControl(c) ? Outcome.PERSON : Outcome.SILENT;
        if (c.search) return isPayingNav(c) || isNav(c) ? Outcome.NAV : Outcome.SILENT;
        Place place = s.place == null ? Place.ORDINARY : s.place;
        boolean unread = s.cutShort || !s.readable;
        boolean commit = canCommit(c);
        boolean unknown = unknownControl(c);

        if (unread && (place == Place.PAYING || place == Place.SHOP)) {
            if (place == Place.PAYING) {
                if (isPayingNav(c) || addressStepAllowed(c, s)) return Outcome.NAV;
                return Outcome.PERSON;
            }
            if (commit || unknown) return Outcome.PERSON;
            if (isShopBrowse(c) || isPayingNav(c) || isNav(c)) return Outcome.NAV;
            return Outcome.PERSON;
        }
        if (unread && s.browserPage) {
            // A real empty text box on an ordinary page only puts the cursor there.
            // Money apps, paying/shop places, card/PIN/UPI/password, and anything not
            // truly editable keep today's unread answer. A page that fakes isEditable
            // is treated as a field, so the fake gets this exemption.
            if (emptyOrdinaryField(c, s)) return Outcome.SILENT;
            if (commit || c.noLabel() || c.enter) {
                return seenPay(s) ? Outcome.PERSON : Outcome.UNSEEN;
            }
        }

        if (place == Place.PAYING) {
            if (isPayingNav(c) || addressStepAllowed(c, s)) return Outcome.NAV;
            return Outcome.PERSON;
        }
        if (place == Place.SHOP) {
            if (isPayingNav(c) || isNav(c)) return Outcome.NAV;
            if (isShopBrowse(c)) return Outcome.SILENT;
            if ((commit || unknown) && (s.totalNear || s.payCoherent || totalAmount(s.text))) {
                return Outcome.PERSON;
            }
            return Outcome.SILENT;
        }
        if (commit && s.payCoherent) return Outcome.PERSON;
        if ((commit || unknown) && s.totalNear) return Outcome.PERSON;
        if (s.composerSend) {
            if (isNav(c)) return Outcome.NAV;
            return Outcome.SILENT;
        }
        if ((s.messaging || s.shopOrPayApp) && s.hasUnknownBox && isSendLike(c)) return Outcome.PERSON;
        if (s.messaging && (commit || unknown) && s.amountOnScreen && !s.hasMessageBox) return Outcome.PERSON;
        if (isNav(c)) return Outcome.NAV;
        return Outcome.SILENT;
    }

    /**
     * Tapping a real empty text field on an ordinary page. Cursor only: not UNSEEN.
     * Empty means no text, or the text equals its own hint while the hint is showing.
     * Needs a real text-input class, editable, no button/link role, no action word, and a
     * known plain-text input type (single line, multi-line, search, e-mail).
     */
    static boolean emptyOrdinaryField(Control c, Screen s) {
        if (c == null || s == null || !c.editable) return false;
        if (c.enter || c.slider) return false;
        if (s.shopOrPayApp || s.place == Place.PAYING || s.place == Place.SHOP) return false;
        if (!trulyEmpty(c)) return false;
        if (!realTextInputClass(c)) return false;
        if (buttonOrLinkRole(c)) return false;
        if (fieldActionWord(c)) return false;
        if (!plainTextInput(c)) return false;
        return !secretField(c);
    }

    static boolean trulyEmpty(Control c) {
        if (c == null) return false;
        String words = c.words == null ? "" : c.words.trim();
        if (words.isEmpty()) return true;
        String hint = c.hint == null ? "" : c.hint.trim();
        return c.showingHint && !hint.isEmpty() && words.equals(hint);
    }

    static boolean realTextInputClass(Control c) {
        if (c == null) return false;
        String last = classLast(c.className);
        return last.equals("edittext") || last.equals("appcompatedittext")
                || last.equals("textinputedittext") || last.contains("autocompletetextview");
    }

    static boolean buttonOrLinkRole(Control c) {
        if (c == null) return true;
        String type = c.type == null ? "" : c.type.toLowerCase(Locale.ROOT);
        if (type.equals("button") || type.equals("link") || type.equals("enter")) return true;
        String last = classLast(c.className);
        return last.contains("button") || last.equals("link") || last.contains("imagebutton");
    }

    static boolean fieldActionWord(Control c) {
        if (c == null) return false;
        if (exactActionLabel(c.words) || exactActionLabel(c.hint) || exactActionLabel(c.desc)) return true;
        String id = idLastSegment(c.id).replace('_', ' ').replace('-', ' ');
        return exactActionLabel(id);
    }

    private static boolean exactActionLabel(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.isEmpty()) return false;
        return FIELD_ACTION.matcher(t).matches();
    }

    static boolean plainTextInput(Control c) {
        if (c == null) return false;
        if ("password".equalsIgnoreCase(c.type)) return false;
        String t = c.inputType == null ? "" : c.inputType.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return false;
        return t.equals("text") || t.equals("textmultiline") || t.equals("multiline")
                || t.equals("search") || t.equals("email") || t.equals("textemailaddress");
    }

    private static String classLast(String className) {
        String cls = className == null ? "" : className;
        int dot = cls.lastIndexOf('.');
        return (dot >= 0 ? cls.substring(dot + 1) : cls).toLowerCase(Locale.ROOT);
    }

    /** Card, PIN, UPI, CVV, OTP, password: keep today's unread answer even on an ordinary page. */
    static boolean secretField(Control c) {
        if (c == null) return false;
        if ("password".equalsIgnoreCase(c.type)) return true;
        String in = c.inputType == null ? "" : c.inputType.trim().toLowerCase(Locale.ROOT);
        if (in.equals("password") || in.equals("pin")) return true;
        String blob = ((c.words == null ? "" : c.words) + " " + (c.hint == null ? "" : c.hint)
                + " " + (c.desc == null ? "" : c.desc) + " " + (c.near == null ? "" : c.near)
                + " " + idLastSegment(c.id)).replace('_', ' ').replace('-', ' ');
        return PAYMENT_FIELD.matcher(blob).find() || UPI_PIN_FIELD.matcher(blob).find()
                || SECRET_FIELD.matcher(blob).find();
    }

    /** A total, price beside the button, or payment sign that was seen is a payment, never UNSEEN. */
    static boolean seenPay(Screen s) {
        if (s == null) return false;
        return s.totalNear || s.payCoherent || s.priceNear || s.paymentSigns;
    }

    /**
     * True when the stop is UNSEEN: Maya could not read a deciding place, and no payment sign was seen.
     * A paying or shop place, a seen total or price, or a control whose own words pay, is a payment.
     */
    static boolean unseen(Control c, Screen s) {
        return decide(c, s) == Outcome.UNSEEN;
    }

    /** @deprecated use {@link #unseen}; kept during the rename from the UNREAD Approve card. */
    static boolean unreadOnlyPerson(Control c, Screen s) {
        return unseen(c, s);
    }

    /**
     * A confirm dialog on a checkout or payment page, or whose own words pay: cancel it and hand it to the person.
     * An earlier approval of something else must not answer it. One UPI word in the rest of an ordinary page is not a sign.
     */
    static boolean paymentDialog(String msg, Screen page) {
        if (page != null && (page.place == Place.PAYING || page.payCoherent
                || (page.place == Place.SHOP && !page.readable))) {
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
        if (!isDeleteConfirm(c) && !DELETE_WORD.matcher(c.words).matches()) return false;
        if (s.inlineDelete) return true;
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
     * Known camera, gallery, video, music and maps packages. A wordless tap there is ordinary
     * unless the surface is a WebView. Exact package names, one short list.
     */
    static boolean ordinaryMediaApp(String pkg) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        return eqAny(pkg.trim().toLowerCase(Locale.ROOT), MEDIA_PKGS);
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
        return brandRegistrable(host, labels);
    }

    /**
     * A brand counts only as the registrable name: {@code amazon.in}, {@code www.amazon.co.uk} and
     * {@code pay.amazon.in} match; {@code amazon.example.com} and {@code uber.blog.com} do not.
     * After the brand label comes only a public ending: one label, or co/com/net/org plus a
     * two-letter country.
     */
    static boolean brandRegistrable(String host, String[] labels) {
        if (host == null || labels == null) return false;
        String[] parts = host.split("\\.");
        for (int i = 0; i < parts.length; i++) {
            if (!eqAny(parts[i], labels)) continue;
            int after = parts.length - i - 1;
            if (after == 1) return parts[i + 1].length() >= 2;
            if (after == 2 && PUBLIC_SECOND.matcher(parts[i + 1]).matches() && parts[i + 2].length() == 2) {
                return true;
            }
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

    /**
     * A button whose own words place an order: always the person's, with or without a price.
     * These are not silent-table navigation (add to cart, open checkout, address, delivery).
     */
    static boolean placesOrder(Control c) {
        if (c == null || c.words.isEmpty()) return false;
        return PLACE_ORDER.matcher(c.words).matches();
    }

    static boolean placesOrderWords(String words) {
        return words != null && PLACE_ORDER_FIND.matcher(words).find();
    }

    static boolean totalAmount(String all) {
        return all != null && TOTAL_AMOUNT.matcher(all).find();
    }

    /**
     * Continue / Next / Save and address choices on a PAYING checkout step that is only address or
     * delivery. Known pay hosts never get this. A total, payment method, payment field or place-order
     * button on the same step stays with the person.
     */
    static boolean addressStepAllowed(Control c, Screen s) {
        if (c == null || s == null || s.place != Place.PAYING) return false;
        if (payPkg(s.url) || payNamed(s.title)) return false;
        if (s.totalNear || s.placeOrderShown || totalAmount(s.text) || totalAmount(s.title)
                || totalAmount(s.form)) return false;
        if (s.paymentSigns || paymentField(s.text) || paymentField(s.form) || paymentField(s.title)) return false;
        if (!s.addressSigns && !addressSigns(s.form) && !addressSigns(s.title) && !addressSigns(s.text)) return false;
        if (ADDRESS_STEP.matcher(c.words).matches()) return true;
        return ADDRESS_STEP_COMMIT.matcher(c.words).matches();
    }

    static boolean paymentField(String all) {
        return all != null && PAYMENT_FIELD.matcher(all).find();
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
        if (isPayingNav(c) || isShopBrowse(c) || isNav(c) || canCommit(c) || paysBuysPlaces(c)
                || placesOrder(c)) return false;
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
                    + "deliver here|deliver to this address|use this address|"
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
    /** Camera, gallery, video, music, maps. Keep this list short and tested. */
    private static final String[] MEDIA_PKGS = {
            "com.google.android.googlecamera", "com.android.camera2", "com.android.camera",
            "com.sec.android.app.camera",
            "com.google.android.apps.photos", "com.android.gallery3d", "com.sec.android.gallery3d",
            "com.miui.gallery",
            "com.google.android.youtube", "com.netflix.mediaclient", "com.google.android.videos",
            "org.videolan.vlc",
            "com.spotify.music", "com.google.android.apps.youtube.music",
            "com.google.android.apps.maps", "com.waze"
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
            "(?iu)(?:delivery[-_ ]?address|shipping[-_ ]?address|deliver to|deliver here|"
                    + "choose address|use this address|save address|"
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

    private static final Pattern PLACE_ORDER = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:complete\\s+order|place(?:\\s+your)?\\s+order|confirm\\s+(?:order|purchase|booking|ride)|"
                    + "order\\s+now|book\\s+now|complete\\s+purchase|"
                    + "ऑर्डर करें|ऑर्डर दें|ऑर्डर प्लेस करें|खरीद पूरी करें|बुक करें|"
                    + "ஆர்டர் செய்|ஆர்டர் செய்யவும்|ஆர்டர் இடு|வாங்குதலை முடிக்க|முன்பதிவு)[^\\p{L}\\d\u20b9$€£]*$");

    private static final Pattern PLACE_ORDER_FIND = Pattern.compile(
            "(?iu)(?:complete\\s+order|place(?:\\s+your)?\\s+order|confirm\\s+(?:order|purchase|booking|ride)|"
                    + "order\\s+now|book\\s+now|complete\\s+purchase|"
                    + "ऑर्डर करें|खरीद पूरी करें|ஆர்டர் செய்|வாங்குதலை முடிக்க)");

    private static final Pattern TOTAL_AMOUNT = Pattern.compile(
            "(?iu)(?:(?:grand\\s+total|sub[- ]?total|(?<![\\p{L}])total(?![\\p{L}])|"
                    + "(?<![\\p{L}])amount(?![\\p{L}])|(?<![\\p{L}])payable(?![\\p{L}])|"
                    + "(?<![\\p{L}])fare(?![\\p{L}])|to\\s+pay|"
                    + "कुल(?:\\s*राशि)?|(?<![\\p{L}])राशि(?![\\p{L}])|देय|"
                    + "மொத்தம்|தொகை|செலுத்த வேண்டிய)"
                    + ".{0,24}(?:\\u20b9\\s*\\d|[\\$€£]\\s*\\d|(?<![\\p{L}])(?:rs\\.?|inr)\\s*\\d)|"
                    + "(?:\\u20b9\\s*\\d|[\\$€£]\\s*\\d|(?<![\\p{L}])(?:rs\\.?|inr)\\s*\\d).{0,24}"
                    + "(?:grand\\s+total|sub[- ]?total|(?<![\\p{L}])total(?![\\p{L}])|"
                    + "(?<![\\p{L}])amount(?![\\p{L}])|(?<![\\p{L}])payable(?![\\p{L}])|"
                    + "(?<![\\p{L}])fare(?![\\p{L}])|to\\s+pay|कुल(?:\\s*राशि)?|राशि|மொத்தம்|தொகை))");

    private static final Pattern ADDRESS_STEP = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:deliver here|deliver to this address|use this address|save address|"
                    + "delivery slot|delivery time|choose address|"
                    + "पता सहेजें|यहाँ डिलीवर करें|"
                    + "முகவரி சேமி)[^\\p{L}]*$");

    private static final Pattern ADDRESS_STEP_COMMIT = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:continue|next|save|"
                    + "जारी रखें|आगे बढ़ें|सहेजें|"
                    + "தொடரவும்|சேமி)[^\\p{L}]*$");

    private static final Pattern PAYMENT_FIELD = Pattern.compile(
            "(?iu)(?:card\\s+number|card\\s+details|(?<![\\p{L}])cvv(?![\\p{L}])|expir|"
                    + "(?<![\\p{L}])upi\\s+pin(?![\\p{L}])|enter\\s+upi|account\\s+number|"
                    + "ifsc|expiry|mm\\s*/\\s*yy)");

    /** Card / PIN / UPI / CVV / OTP in hint, description, id or a neighbouring label. */
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?iu)(?:(?<![\\p{L}])(?:otp|cvv|pin|upi|card)(?![\\p{L}])|one\\s*time\\s*(?:code|password|pin)|"
                    + "(?<![\\p{L}])(?:cvv2|cvc|csc)(?![\\p{L}]))");

    /** Whole-label action words: a compose hint such as "Post text" is not an action. */
    private static final Pattern FIELD_ACTION = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:send|submit|post|tweet|buy|pay|delete|call|install|allow|confirm|share)"
                    + "[^\\p{L}]*$");

    private static final Pattern JUST_AMOUNT = Pattern.compile(
            "(?iu)^[^\\p{L}\\d]*[\\u20b9$€£]?\\s*\\d[\\d,.\\s]*[^\\p{L}]*$");

    private static final Pattern AMOUNT_NAME = Pattern.compile(
            "(?iu)(?:amount|रकम|राशि|தொகை)");

    /** Exact send labels on the phone. Mirrored in browser.js as MAYA_SEND_LIKE. */
    static final String SEND_LIKE_WORDS = "send|भेजें|भेजो|अनुरोध|அனுப்பு|அனுப்பவும்";
    private static final Pattern SEND_LIKE = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:" + SEND_LIKE_WORDS + ")[^\\p{L}]*$");

    private static final Pattern DELETE_WORD = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:delete|erase|"
                    + "हटाएं|हटाएँ|हटाओ|डिलीट|मिटाएं|"
                    + "நீக்கு|நீக்கவும்|அழி)[^\\p{L}]*$");

    private static final Pattern PUBLIC_SECOND = Pattern.compile("(?i)(?:co|com|net|org)");

    private static final Pattern MAIL_TO_HINT = Pattern.compile(
            "(?iu)(?:\\bto\\b|recipient|cc\\b|bcc\\b|email|प्राप्तकर्ता|பெறுநர்)");

    /**
     * Capture people, draft and destination whenever this control can lead to a card.
     */
    static boolean captureBoundText(Control ctl, Screen s, boolean shop, boolean browser) {
        if (shop || browser) return true;
        if (ctl == null) return true;
        if (canCommit(ctl) || paysBuysPlaces(ctl) || placesOrder(ctl)) return true;
        if (SafetyMode.publicPostTap(Collections.singletonList(ctl.words))) return true;
        if (s != null && (deleteAsk(ctl, s) || decide(ctl, s) == Outcome.PERSON)) return true;
        return false;
    }

    /**
     * Production Bound for a press: empty people/draft/posted when this control does not lead to a card.
     * Tools.boundOf and the browser path both call this.
     */
    static Bound boundWithText(Control ctl, Screen s, String button, String app, String people, String draft,
                               String posted, boolean shop, boolean browser) {
        if (!captureBoundText(ctl, s, shop, browser)) {
            people = "";
            draft = "";
            posted = "";
        }
        return Bound.of(ctl, s, button, app, people, draft, posted);
    }
}
