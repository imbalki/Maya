package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Maya's approvals as fixed rules (UX-AP1, the owner's pick of Dec 23, "Approvals controls" option A), with no
 * "Approvals" bar in the chat unless Advanced is on:
 * <ul>
 * <li>Sending (a text, a WhatsApp message, an email), calling, paying and deleting always ask. Sends and calls use the
 * per-contact card (This time / Always / Never, {@link SendRules}); paying and deleting use the usual approval card.
 * No per-app level and no "Fewer checks while testing" turns these off.</li>
 * <li>Choosing Always needs a second tap on a confirm card (UX-AP2): a stray tap on Always must not save a rule
 * (phone test 23 saved a broad WhatsApp Always that way).</li>
 * <li>Every saved Always and Never is listed in Settings, Saved choices, with Remove (UX-AP3).</li>
 * </ul>
 * Pure Java: the JVM tests cover it; Tools reads the screen and shows the cards.
 */
final class ApprovalRules {
    private ApprovalRules() {
    }

    /** What a step does, as far as the fixed rules care. UNKNOWN means nobody could classify it. */
    enum Kind { CALL, SEND, PAY, DELETE, UNKNOWN, OTHER }

    /** What happens to a step: refused, goes ahead, a card asks, or the per-app (Advanced) rules decide. */
    enum Step { REFUSE, GO, ASK, UPSTREAM }

    /** Do steps of this kind always ask (unless the user saved an Always for that contact)? */
    static boolean alwaysAsks(Kind kind) {
        return kind == null || kind == Kind.UNKNOWN || kind == Kind.CALL || kind == Kind.SEND || kind == Kind.PAY
                || kind == Kind.DELETE;
    }

    /**
     * UX-AP1: the fixed rule for a step. saved: the contact's saved answer for a call or a send (null when none or a
     * vague recipient); alwaysCounts: whether a saved Always applies to this step ({@link SendRules#alwaysCounts}).
     * Paying and deleting always ask: no saved answer, no per-app level, no "Fewer checks" skips them.
     */
    static Step decide(Kind kind, boolean fewerChecks, SendRules.Choice saved, boolean alwaysCounts) {
        if (kind == null) return Step.ASK;
        switch (kind) {
            case CALL:
            case SEND:
                if (saved == SendRules.Choice.NEVER) return Step.REFUSE;
                if (saved == SendRules.Choice.ALWAYS && alwaysCounts) return Step.GO;
                return Step.ASK;
            case PAY:
            case DELETE:
            case UNKNOWN:
                return Step.ASK;
            case OTHER:
                // Only a step positively classified as ordinary may use the fast path.
                return fewerChecks ? Step.GO : Step.UPSTREAM;
            default:
                // A future kind this version does not recognise must fail closed too.
                return Step.ASK;
        }
    }

    // ------------------------------------------------------------------ S1: classify unclassified steps

    private static final java.util.regex.Pattern SAFE_NAV_LABEL = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:back|navigate up|up|close|dismiss|cancel|search|home|menu|more|more options|"
                    + "tabs?|profile|account|history|transactions?|statement|help|support|info|details|settings|"
                    + "notifications?|inbox|messages?|chats?|calls?|status|updates|contacts?|favorites?|favourites?|"
                    + "recents?|keypad|dial ?pad|clear|filter|sort|share|copy|refresh|expand|collapse|skip|later|"
                    + "not now|no thanks|got it|allow once|open|view|show|hide|edit|save draft|discard|"
                    + "attach|attachment|camera|photo|photos|gallery|image|picture|video|emoji|emojis|"
                    + "sticker|stickers|gif|gifs|plus|add|schedule|location|poll|document|file|"
                    + "voice|voice message|mic|microphone|record|dictate|format|bold|italic|undo|redo|"
                    + "communities|channels|payments|new chat|new message)[^\\p{L}]*$");

    private static final java.util.regex.Pattern SAFE_COMPOSER_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:emoji|sticker|gif|attach|attachment|camera|gallery|photo|image|video|plus|"
                    + "back|nav|navigate|up|close|cancel|clear|search|menu|more|overflow|toolbar|header|"
                    + "voice|mic|microphone|record|dictate|format|bold|italic|undo|redo|discard|draft|"
                    + "schedule|location|poll|doc|document|file)(?:$|[_.:/-])");

    private static final java.util.regex.Pattern SAFE_NAV_ID = java.util.regex.Pattern.compile(
            "(?i)(?:^|[_.:/-])(?:back|nav|navigate|up|close|cancel|dismiss|clear|search|menu|more|overflow|"
                    + "home|tab|profile|history|help|info|settings|filter|sort|refresh|scroll|list|row|"
                    + "toolbar|header|title|bottom_nav|fab_new|compose|new_chat|new_message)(?:$|[_.:/-])");

    private static final java.util.regex.Pattern AMBIGUOUS_MONEY_CONFIRM = java.util.regex.Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:confirm|continue|proceed|submit|next|done|ok|okay|yes|verify|authorize|authorise|"
                    + "complete|finish|agree|accept|approve|tap to confirm|slide|swipe|drag|authenticate|"
                    + "आगे बढ़ें|पुष्टि करें|जारी रखें|உறுதி|தொடரவும்|முடிக்க)[^\\p{L}]*$");

    /**
     * Pure-Java geometry check: is a button's bounds right beside a filled message box (same horizontal row, left or
     * right to support RTL, not the box itself, and not a full-screen toolbar/container)?
     */
    static boolean isBeside(int bx1, int by1, int bx2, int by2, int tx1, int ty1, int tx2, int ty2) {
        int bw = bx2 - bx1, bh = by2 - by1, tw = tx2 - tx1, th = ty2 - ty1;
        if (bw <= 0 || bh <= 0 || tw <= 0 || th <= 0) return false;
        if (tx1 == bx1 && ty1 == by1 && tx2 == bx2 && ty2 == by2) return false;
        int ref = Math.max(48, Math.min(bh, 160));
        if (tw > ref * 3 || th > ref * 3) return false;
        boolean sameRow = ty2 >= by1 - bh / 2 && ty1 <= by2 + bh / 2;
        if (!sameRow) return false;
        boolean rightOfBox = tx1 >= bx2 - ref && tx1 <= bx2 + ref * 3;
        boolean leftOfBox = tx2 <= bx1 + ref && tx2 >= bx1 - ref * 3;
        return rightOfBox || leftOfBox;
    }

    /**
     * Classifies a step that did not already match an explicit call, send, pay, or delete check. Returns:
     * <ul>
     * <li>{@link Kind#SEND} for an unclear button beside a filled message box in SMS or WhatsApp;</li>
     * <li>{@link Kind#UNKNOWN} when Maya cannot tell whether a step in a sensitive app (or unknown app) could send,
     * call, pay or delete;</li>
     * <li>{@link Kind#OTHER} only for steps known to be ordinary (navigation, editable fields, ordinary apps).</li>
     * </ul>
     */
    static Kind classifyUnclassified(boolean enter, String pkg, boolean moneyApp, SendRules.Channel channel,
                                       List<String> labels, String viewId, boolean editable,
                                       boolean besideFilledMessageBox, boolean hasMailRecipients, boolean isSlider) {
        if (pkg == null || pkg.trim().isEmpty()) {
            return hasSafeNavLabel(labels, viewId) ? Kind.OTHER : Kind.UNKNOWN;
        }
        if (enter) {
            if (moneyApp) return Kind.UNKNOWN;
            if (channel == SendRules.Channel.SMS || channel == SendRules.Channel.WHATSAPP) return Kind.SEND;
            return Kind.OTHER;
        }
        if (editable) return Kind.OTHER;
        if (channel == SendRules.Channel.SMS || channel == SendRules.Channel.WHATSAPP) {
            if (besideFilledMessageBox && isUnclearComposerButton(labels, viewId)) return Kind.SEND;
            return Kind.OTHER;
        }
        if (channel == SendRules.Channel.MAIL) {
            if (hasMailRecipients && labelsEmpty(labels) && !matchesId(SAFE_COMPOSER_ID, viewId)) {
                return Kind.UNKNOWN;
            }
            return Kind.OTHER;
        }
        if (SendRules.dialer(pkg)) {
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        if (moneyApp) {
            if (isSlider) return Kind.UNKNOWN;
            if (hasAmbiguousMoneyLabel(labels)) return Kind.UNKNOWN;
            if (labelsEmpty(labels) && !matchesId(SAFE_NAV_ID, viewId)) return Kind.UNKNOWN;
            return Kind.OTHER;
        }
        return Kind.OTHER;
    }

    private static boolean labelsEmpty(List<String> labels) {
        if (labels == null) return true;
        for (String l : labels) {
            if (l != null && !l.trim().isEmpty()) return false;
        }
        return true;
    }

    private static boolean hasSafeNavLabel(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                if (l != null && SAFE_NAV_LABEL.matcher(l.trim()).matches()) return true;
            }
        }
        return matchesId(SAFE_NAV_ID, viewId);
    }

    private static boolean isUnclearComposerButton(List<String> labels, String viewId) {
        if (labels != null) {
            for (String l : labels) {
                if (l != null && SAFE_NAV_LABEL.matcher(l.trim()).matches()) return false;
            }
        }
        if (labelsEmpty(labels) && matchesId(SAFE_COMPOSER_ID, viewId)) return false;
        return true;
    }

    private static boolean hasAmbiguousMoneyLabel(List<String> labels) {
        if (labels == null) return false;
        for (String l : labels) {
            if (l != null && AMBIGUOUS_MONEY_CONFIRM.matcher(l.trim()).matches()) return true;
        }
        return false;
    }

    private static boolean matchesId(java.util.regex.Pattern p, String viewId) {
        if (viewId == null || viewId.trim().isEmpty()) return false;
        String id = viewId.substring(viewId.lastIndexOf('/') + 1);
        return p.matcher(id).find();
    }

    // ------------------------------------------------------------------ Always takes a second tap (UX-AP2)

    static final String YES_ALWAYS = "Yes, always", JUST_THIS_TIME = "Just this time", DONT_SEND = "Don't send";

    /** The confirm card's answers, after the user picked Always on the contact's card. */
    static List<String> confirmOptions() {
        List<String> o = new ArrayList<>();
        o.add(YES_ALWAYS);
        o.add(JUST_THIS_TIME);
        o.add(DONT_SEND);
        return o;
    }

    /** What the second answer means. TAP_REQUIRED sends and saves nothing until both choices are tapped. */
    enum AfterAlways { SAVE_AND_GO, GO_ONCE, STOP, TAP_REQUIRED }

    /** Only a physical tap on Maya's first card may proceed to the second Always confirmation card. */
    static boolean canConfirmAlways(CardAnswer.Origin firstOrigin) {
        return firstOrigin == CardAnswer.Origin.TAP;
    }

    /**
     * UX-AP2: the confirm card's answer (one of {@link #confirmOptions}, or null for typed, skipped or unanswered),
     * plus how each of the two cards was answered. Only two physical taps on Maya's own cards save an Always.
     * "Just this time" goes once and saves nothing; anything else stops, since the first tap may have been a stray one.
     */
    static AfterAlways afterAlways(String picked, CardAnswer.Origin firstOrigin, CardAnswer.Origin secondOrigin) {
        if (YES_ALWAYS.equals(picked)) {
            return canConfirmAlways(firstOrigin) && secondOrigin == CardAnswer.Origin.TAP
                    ? AfterAlways.SAVE_AND_GO : AfterAlways.TAP_REQUIRED;
        }
        if (JUST_THIS_TIME.equals(picked)) return AfterAlways.GO_ONCE;
        return AfterAlways.STOP;
    }

    // ------------------------------------------------------------------ Saved choices (UX-AP3)

    /** One saved answer as the Saved choices screen lists it. */
    static final class Saved {
        final SendRules.Channel channel;
        final SendRules.Choice choice;
        final String key, name;

        Saved(SendRules.Channel channel, SendRules.Choice choice, String key, String name) {
            this.channel = channel;
            this.choice = choice;
            this.key = key;
            this.name = name;
        }
    }

    /**
     * Every saved Always and Never, one item per contact and channel, sorted by the contact's name, then by channel
     * (calls, texts, WhatsApp, email). A rule with no name shows its key.
     */
    static List<Saved> savedChoices(SendRules.Store store) {
        List<Saved> out = new ArrayList<>();
        for (SendRules.Store.Rule r : store.all()) {
            String name = r.name == null || r.name.trim().isEmpty() ? r.key : r.name.trim();
            out.add(new Saved(r.channel, r.choice, r.key, name));
        }
        Collections.sort(out, (a, b) -> {
            int c = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            return c != 0 ? c : a.channel.compareTo(b.channel);
        });
        return out;
    }

    /** Removes one saved answer: the next card for that contact and channel asks again. */
    static void remove(SendRules.Store store, Saved s) {
        store.remove(s.channel, s.key);
    }
}
