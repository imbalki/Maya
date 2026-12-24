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
