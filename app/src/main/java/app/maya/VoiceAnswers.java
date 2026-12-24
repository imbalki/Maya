package app.maya;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Spoken yes / no / once for Maya's cards (S3). A spoken yes approves only a message, mail or call, this once
 * (on a contact card it picks This time). Everything else stays open and asks for a tap. A spoken no always works.
 * Ordinary questions can be answered aloud.
 *
 * TODO(fluent-speaker-check): English, Hindi and Tamil yes/no/once words (native script and common Latin spellings).
 * Verify wording, false positives and mixed-language speech with fluent Hindi and Tamil speakers before release.
 */
final class VoiceAnswers {
    private VoiceAnswers() {
    }

    /** What the person said, after punctuation is stripped. */
    enum Heard { YES, NO, ONCE, NOT_A_YES, NONE }

    /**
     * What to do with a spoken answer on a card. TAP_REQUIRED leaves the card open; the voice path must not say
     * the step was approved.
     */
    enum Result { APPROVE_ONCE, PICK_THIS_TIME, DENY, TAP_REQUIRED, NONE }

    static final String TAP_PLEASE = "Please tap to confirm";

    // TODO(fluent-speaker-check): Hindi & Tamil yes (native + Latin).
    private static final Pattern YES = Pattern.compile(
            "(?:^| )(?:yes|yeah|yep|yup|sure|ok|okay|approve|approved|confirm|confirmed|go ahead|do it|"
                    + "haan|haa|ha|ji|ji haan|ji haanji|"
                    + "हाँ|हां|जी|जी हाँ|जी हां|"
                    + "aam|aama|ama|sari|"
                    + "ஆம்|ஆமா|ஆமாம்|சரி)(?: |$)");

    // TODO(fluent-speaker-check): Hindi & Tamil no (native + Latin).
    private static final Pattern NO = Pattern.compile(
            "(?:^| )(?:no|nope|nah|don t|dont|do not|cancel|deny|stop|"
                    + "nahi|nahin|naa|na|mat|"
                    + "नहीं|नही|ना|मत|"
                    + "illai|illa|vendam|vendaam|"
                    + "இல்லை|வேண்டாம்|வேண்டா)(?: |$)");

    // TODO(fluent-speaker-check): Hindi & Tamil "this time" / once (native + Latin).
    private static final Pattern ONCE = Pattern.compile(
            "(?:^| )(?:once|this time|just this time|this once|just once|"
                    + "is baar|is bar|ek baar|sirf is baar|sirf is bar|"
                    + "इस बार|इसी बार|एक बार|सिर्फ इस बार|केवल इस बार|"
                    + "intha murai|inda murai|oru murai|intha thadavai|"
                    + "இந்த முறை|இந்த தடவை|ஒரு முறை)(?: |$)");

    /** "yes but change it" is not a yes. */
    // TODO(fluent-speaker-check): Hindi lekin / Tamil aanaal as "but".
    private static final Pattern QUALIFIED = Pattern.compile(
            "(?:yes|yeah|yep|ok|okay|haan|haa|हाँ|हां|aam|aama|ஆம்|ஆமா)\\s+"
                    + "(?:but|except|however|change|except that|lekin|magar|aanaal|aanaalum|"
                    + "लेकिन| मगर|ஆனால்|ஆனா)");

    static boolean spokenYesAllowed(MayaCards.Action action) {
        return MayaCards.allowsAlways(MayaCards.orUnclear(action));
    }

    static Heard parse(String words) {
        if (words == null) return Heard.NONE;
        String w = " " + words.toLowerCase(Locale.ROOT).replaceAll("[\\p{Punct}¿¡。、！？，]+", " ")
                .replaceAll("\\s+", " ").trim() + " ";
        if (w.trim().isEmpty()) return Heard.NONE;
        boolean no = NO.matcher(w).find();
        boolean yes = YES.matcher(w).find();
        boolean once = ONCE.matcher(w).find();
        if (no && !yes) return Heard.NO;
        if (no) return Heard.NOT_A_YES;
        if (QUALIFIED.matcher(w).find()) return Heard.NOT_A_YES;
        int count = w.trim().isEmpty() ? 0 : w.trim().split(" ").length;
        if (yes && count <= 4) return Heard.YES;
        if (once && count <= 6) return Heard.ONCE;
        if (yes) return Heard.NOT_A_YES;
        return Heard.NONE;
    }

    /**
     * How a spoken answer meets a card. options: the question's buttons, or null for a yes/no approval.
     * A spoken yes on a message, mail or call with buttons picks This time; on a bare approval it goes once.
     */
    static Result decide(MayaCards.Action action, List<String> options, String words) {
        Heard heard = parse(words);
        MayaCards.Action kind = MayaCards.orUnclear(action);
        boolean question = options != null && !options.isEmpty();
        if (heard == Heard.NO) return Result.DENY;
        if (heard == Heard.YES || heard == Heard.ONCE) {
            if (spokenYesAllowed(kind)) {
                return question ? Result.PICK_THIS_TIME : Result.APPROVE_ONCE;
            }
            // Ordinary questions are answered aloud by naming an option or speaking the answer; a bare yes on
            // a yes/no question goes through. Paying never has an Approve to tap: the person pays themself.
            // Deleting, public posts, commands and unclear steps need a tap.
            if (kind == MayaCards.Action.QUESTION) {
                return question ? Result.NONE : Result.APPROVE_ONCE;
            }
            if (kind == MayaCards.Action.PAYMENT) return Result.NONE;
            return Result.TAP_REQUIRED;
        }
        return Result.NONE;
    }

    /**
     * Whether this origin may approve this kind. Paying never: Maya never presses pay, from a tap included.
     * Spoken yes only for message, mail or call. Automatic only for a message or mail (a notification rule's
     * countdown). Typed never approves (it is a change or the person's own words). A refusal (approved false)
     * is always allowed.
     */
    static boolean originMayApprove(MayaCards.Action action, CardAnswer.Origin origin, boolean approved) {
        if (!approved) return true;
        MayaCards.Action kind = MayaCards.orUnclear(action);
        if (kind == MayaCards.Action.PAYMENT) return false;
        CardAnswer.Origin from = origin == null ? CardAnswer.Origin.UNKNOWN : origin;
        switch (from) {
            case TAP:
                return true;
            case SPOKEN:
                return spokenYesAllowed(kind) || kind == MayaCards.Action.QUESTION;
            case AUTOMATIC:
                return kind == MayaCards.Action.MESSAGE || kind == MayaCards.Action.MAIL;
            case TYPED:
                return kind == MayaCards.Action.QUESTION;
            case NOTIFICATION:
                return true;
            case REMOTE:
                return true;
            case UNKNOWN:
                return false;
            default:
                return false;
        }
    }

    /**
     * A notification rule's countdown may approve this card only when the person set that countdown, it is
     * still running, and the kind is one Automatic may approve (a message or mail). An ordinary chat's
     * message card cannot approve itself.
     */
    static boolean countdownMayApprove(MayaCards.Action action, int countdownSeconds, boolean ruleRun) {
        if (!ruleRun || countdownSeconds <= 0) return false;
        return originMayApprove(action, CardAnswer.Origin.AUTOMATIC, true);
    }

    /**
     * The lock-screen notification may offer Approve only when Android can require the phone's own unlock
     * (API 31 / Android 12) and this origin may approve the kind. Paying never. Before Android 12 there is
     * no way to demand the fingerprint or PIN, so Approve stays off the notification.
     */
    static boolean notificationMayOfferApprove(MayaCards.Action action, int sdk) {
        if (sdk < 31) return false;
        return originMayApprove(action, CardAnswer.Origin.NOTIFICATION, true);
    }

    /** The This time / Just this time button on a contact or Always-confirm card, or null. */
    static String thisTimeOption(List<String> options) {
        if (options == null) return null;
        for (String o : options) {
            if (o == null) continue;
            String n = o.trim().toLowerCase(Locale.ROOT);
            if (n.equals("this time") || n.equals("just this time") || n.equals("once")
                    || n.contains("this time") || n.contains("just this")) return o;
        }
        return null;
    }

    /** The Don't / Never / Don't send button, or null. */
    static String denyOption(List<String> options) {
        if (options == null) return null;
        for (String o : options) {
            if (o == null) continue;
            String n = o.trim().toLowerCase(Locale.ROOT).replace("'", "");
            if (n.equals("dont") || n.equals("don't") || n.equals("never") || n.equals("dont send")
                    || n.equals("don't send") || n.equals("cancel") || n.startsWith("dont")
                    || n.startsWith("don't") || n.equals("no") || n.contains("not paying")) return o;
        }
        return null;
    }
}
