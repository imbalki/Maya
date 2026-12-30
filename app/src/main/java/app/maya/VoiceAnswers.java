package app.maya;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Spoken yes / no / once for Maya's cards (S3). A spoken yes approves only a message or a call, this once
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
    private static final String[] YES_PHRASES = {
            "yes", "yeah", "yep", "yup", "sure", "ok", "okay", "approve", "approved", "confirm", "confirmed",
            "go ahead", "do it",
            "haan", "haa", "ha", "ji", "ji haan", "ji haanji",
            "हाँ", "हां", "जी", "जी हाँ", "जी हां",
            "aam", "aama", "ama", "sari",
            "ஆம்", "ஆமா", "ஆமாம்", "சரி"
    };

    // TODO(fluent-speaker-check): Hindi & Tamil "this time" / once (native + Latin).
    private static final String[] ONCE_PHRASES = {
            "once", "this time", "just this time", "this once", "just once",
            "is baar", "is bar", "ek baar", "sirf is baar", "sirf is bar",
            "इस बार", "इसी बार", "एक बार", "सिर्फ इस बार", "केवल इस बार",
            "intha murai", "inda murai", "oru murai", "intha thadavai",
            "இந்த முறை", "இந்த தடவை", "ஒரு முறை"
    };

    /** One polite word may sit before or after a yes / this-time phrase. */
    private static final String[] POLITE = {"please", "maya", "ji", "जी"};

    // TODO(fluent-speaker-check): Hindi & Tamil no (native + Latin). A no may stay generous.
    private static final Pattern NO = Pattern.compile(
            "(?:^| )(?:no|nope|nah|not|never|dont|do not|cancel|deny|stop|"
                    + "nahi|nahin|naa|na|mat|"
                    + "नहीं|नही|ना|मत|"
                    + "illai|illa|vendam|vendaam|"
                    + "இல்லை|வேண்டாம்|வேண்டா)(?: |$)");

    /** Any negation in the utterance means it is never a yes or a this-time. */
    private static final Pattern NEGATION = Pattern.compile(
            "(?:^| )(?:not|no|nope|nah|never|dont|do not|nahi|nahin|naa|na|mat|"
                    + "नहीं|नही|ना|मत|"
                    + "illai|illa|vendam|vendaam|"
                    + "இல்லை|வேண்டாம்|வேண்டா|"
                    + "but|except|however|lekin|magar|aanaal|aanaalum|"
                    + "लेकिन|मगर|ஆனால்|ஆனா)(?: |$)");

    private static final String[][] ORDINALS = {
            {"first", "1", "one", "1st", "first one", "the first", "the first one", "option 1", "option one"},
            {"second", "2", "two", "2nd", "second one", "the second", "the second one", "option 2", "option two"},
            {"third", "3", "three", "3rd", "third one", "the third", "the third one", "option 3", "option three"},
            {"fourth", "4", "four", "4th", "fourth one", "the fourth", "the fourth one", "option 4", "option four"}
    };

    static boolean spokenYesAllowed(MayaCards.Action action) {
        return action == MayaCards.Action.MESSAGE || action == MayaCards.Action.CALL;
    }

    /** Lowercase, strip punctuation, collapse spaces. Apostrophes drop so "don't" is "dont". */
    static String clean(String words) {
        if (words == null) return "";
        return words.toLowerCase(Locale.ROOT).replace("'", "").replace("’", "")
                .replaceAll("[\\p{Punct}¿¡。、！？，]+", " ").replaceAll("\\s+", " ").trim();
    }

    private static boolean wholePhrase(String cleaned, String[] phrases) {
        if (cleaned.isEmpty()) return false;
        for (String p : phrases) {
            if (cleaned.equals(p)) return true;
            for (String polite : POLITE) {
                if (cleaned.equals(polite + " " + p) || cleaned.equals(p + " " + polite)) return true;
            }
        }
        return false;
    }

    private static boolean containsPhrase(String cleaned, String[] phrases) {
        if (cleaned.isEmpty()) return false;
        String w = " " + cleaned + " ";
        for (String p : phrases) {
            if (w.contains(" " + p + " ")) return true;
        }
        return false;
    }

    static Heard parse(String words) {
        String cleaned = clean(words);
        if (cleaned.isEmpty()) return Heard.NONE;
        String padded = " " + cleaned + " ";
        boolean negation = NEGATION.matcher(padded).find();
        boolean no = NO.matcher(padded).find();
        boolean wholeYes = wholePhrase(cleaned, YES_PHRASES);
        boolean wholeOnce = wholePhrase(cleaned, ONCE_PHRASES);
        if (negation) {
            if (no) return Heard.NO;
            return Heard.NOT_A_YES;
        }
        if (wholeYes) return Heard.YES;
        if (wholeOnce) return Heard.ONCE;
        if (no) return Heard.NO;
        if (containsPhrase(cleaned, YES_PHRASES) || containsPhrase(cleaned, ONCE_PHRASES)) return Heard.NOT_A_YES;
        return Heard.NONE;
    }

    /**
     * The option whose words are the whole utterance, or a whole-utterance ordinal (first, 1, …).
     * Option words inside a sentence never count. Null when none or more than one match.
     */
    static String matchingOption(List<String> options, String words) {
        if (options == null || options.isEmpty()) return null;
        String cleaned = clean(words);
        if (cleaned.isEmpty()) return null;
        String found = null;
        int n = 0;
        for (String o : options) {
            if (o == null) continue;
            String oc = clean(o);
            if (oc.isEmpty()) continue;
            if (cleaned.equals(oc)) {
                found = o;
                n++;
            }
        }
        if (n == 1) return found;
        if (n > 1) return null;
        for (int i = 0; i < ORDINALS.length && i < options.size(); i++) {
            if (wholePhrase(cleaned, ORDINALS[i])) return options.get(i);
        }
        return null;
    }

    /** The single clear yes-option on a question card (e.g. "Yes" or "Yes, check it"), or null when none or ambiguous. */
    static String singleYesOption(List<String> options) {
        if (options == null || options.isEmpty()) return null;
        String found = null;
        int n = 0;
        for (String o : options) {
            if (o == null) continue;
            String oc = clean(o);
            if (oc.isEmpty()) continue;
            if (wholePhrase(oc, YES_PHRASES) || oc.startsWith("yes ") || oc.startsWith("ok ")
                    || oc.startsWith("okay ") || oc.startsWith("sure ")) {
                found = o;
                n++;
            }
        }
        return n == 1 ? found : null;
    }

    /**
     * Spoken words on an ask question card: returns the single clear option they pick (whole option, ordinal like
     * "first"/"second", "yes" for a clear single yes-option, or AskRules' unambiguous match), or null when the
     * card must hold the heard words with "Use this" and "Say it again".
     */
    static String questionOption(List<String> options, String words) {
        if (options == null || options.isEmpty()) return null;
        String pick = matchingOption(options, words);
        if (pick != null) return pick;
        if (parse(words) == Heard.YES) {
            String yesOpt = singleYesOption(options);
            if (yesOpt != null) return yesOpt;
        }
        return AskRules.spoken(options, words);
    }

    /**
     * Whether answerOption may submit option from origin. A spoken answer may only submit one of the card's own
     * options; arbitrary heard words must wait for a tap ("Use this") or typed input.
     */
    static boolean optionAllowed(MayaCards.Action action, List<String> options, String option, CardAnswer.Origin origin) {
        if (option == null || option.trim().isEmpty()) return false;
        if (origin == CardAnswer.Origin.SPOKEN) {
            return options != null && options.contains(option);
        }
        return true;
    }

    /** Short spoken line when heard words on a question card did not clearly match one option. */
    static String heardPrompt(String words) {
        String w = words == null ? "" : words.replaceAll("\\s+", " ").trim();
        if (w.length() > 80) w = w.substring(0, 79) + "\u2026";
        return "I heard \u201c" + w + "\u201d. Tap Use this, or say it again.";
    }

    /**
     * How a spoken answer meets a card. options: the question's buttons, or null for a yes/no approval.
     * A spoken yes on a message, mail or call with buttons picks This time; on a bare approval it goes once.
     */
    static Result decide(MayaCards.Action action, List<String> options, String words) {
        if (action == MayaCards.Action.LINUX_TOOLS) return Result.TAP_REQUIRED; // tap Turn on or Not now only
        Heard heard = parse(words);
        MayaCards.Action kind = MayaCards.orUnclear(action);
        boolean question = options != null && !options.isEmpty();
        if (heard == Heard.NO) return Result.DENY;
        if (heard == Heard.YES || heard == Heard.ONCE) {
            if (spokenYesAllowed(kind)) {
                return question ? Result.PICK_THIS_TIME : Result.APPROVE_ONCE;
            }
            // Ordinary questions are answered aloud by naming an option or speaking the answer; a bare yes on
            // a yes/no question goes through. Paying, deleting, commands and unclear steps need a tap.
            if (kind == MayaCards.Action.QUESTION) {
                return question ? Result.NONE : Result.APPROVE_ONCE;
            }
            return Result.TAP_REQUIRED;
        }
        return Result.NONE;
    }

    /**
     * Whether this origin may approve this kind. Paying: only a finger on the card itself.
     * Spoken yes only for a message or a call. Automatic only for a message (a notification rule's
     * countdown). Typed never approves (it is a change or the person's own words). A refusal (approved false)
     * is always allowed.
     */
    static boolean originMayApprove(MayaCards.Action action, CardAnswer.Origin origin, boolean approved) {
        if (!approved) return true;
        MayaCards.Action kind = MayaCards.orUnclear(action);
        if (kind == MayaCards.Action.PAYMENT) return origin == CardAnswer.Origin.TAP;
        CardAnswer.Origin from = origin == null ? CardAnswer.Origin.UNKNOWN : origin;
        switch (from) {
            case TAP:
                return true;
            case SPOKEN:
                return spokenYesAllowed(kind) || kind == MayaCards.Action.QUESTION;
            case AUTOMATIC:
                return kind == MayaCards.Action.MESSAGE;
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
     * still running, and the kind is one Automatic may approve (a message). An ordinary chat's
     * message card cannot approve itself.
     */
    static boolean countdownMayApprove(MayaCards.Action action, int countdownSeconds, boolean ruleRun) {
        if (!ruleRun || countdownSeconds <= 0) return false;
        return originMayApprove(action, CardAnswer.Origin.AUTOMATIC, true);
    }

    /**
     * The lock-screen notification may offer Approve only when Android can require the phone's own unlock
     * (API 31 / Android 12) and this origin may approve the kind. Paying not. Before Android 12 there is
     * no way to demand the fingerprint or PIN, so Approve stays off the notification.
     */
    static boolean notificationMayOfferApprove(MayaCards.Action action, int sdk) {
        if (sdk < 31) return false;
        return originMayApprove(action, CardAnswer.Origin.NOTIFICATION, true);
    }

    /** Where a card can show Approve. The waiting list never does. */
    enum Place { BUBBLE, CHAT, WEB, NOTIFICATION, WAITING }

    /**
     * Whether this place offers Approve for this kind. Bubble and chat use TAP; the web page uses REMOTE;
     * the lock-screen notification uses NOTIFICATION (and Android 12+); the waiting list never offers it.
     * Paying only in the bubble and the chat.
     */
    static boolean offersApprove(MayaCards.Action action, Place place) {
        return offersApprove(action, place, 31);
    }

    static boolean offersApprove(MayaCards.Action action, Place place, int sdk) {
        if (place == null || place == Place.WAITING) return false;
        if (place == Place.NOTIFICATION) return notificationMayOfferApprove(action, sdk);
        CardAnswer.Origin origin = place == Place.WEB ? CardAnswer.Origin.REMOTE : CardAnswer.Origin.TAP;
        return originMayApprove(action, origin, true);
    }

    /**
     * ChatActivity redraw key: card id, text, options, countdown, and the kind, so the card is
     * drawn again when the kind is known.
     */
    static String chatApprovalKey(String cardId, String ask, List<String> options, boolean countdown,
                                  MayaCards.Action action) {
        return chatApprovalKey(cardId, ask, options, countdown, action, null);
    }

    static String chatApprovalKey(String cardId, String ask, List<String> options, boolean countdown,
                                  MayaCards.Action action, String heard) {
        return (cardId == null ? "" : cardId) + "\u0003" + (ask == null ? "" : ask)
                + (options == null ? "" : "\u0000" + options)
                + (countdown ? "\u0001" : "")
                + "\u0004" + MayaCards.orUnclear(action).name()
                + (heard == null ? "" : "\u0005" + heard);
    }

    static final String WEB_ON_PHONE = "Do this on the phone.";
    static final String CARD_GONE = "that card isn't waiting any more";

    /**
     * Answer from the web page. An old page that still sends Approve for a card that cannot be approved
     * gets the on-phone sentence, not {@link #CARD_GONE}. Empty means the answer was applied.
     */
    static String webAnswerError(MayaCards.Action action, boolean approveRequested, boolean applied) {
        if (applied) return "";
        if (approveRequested && !offersApprove(action, Place.WEB)) return WEB_ON_PHONE;
        return CARD_GONE;
    }

    /**
     * A card for a text or a call is read and answered on the full card only: its notification says nothing of it.
     * otherReply: a notification rule's reply in an app that isn't for texts (its Approve stays).
     */
    static boolean onlyOnCard(MayaCards.Action action, boolean otherReply) {
        return action == MayaCards.Action.CALL || action == MayaCards.Action.MESSAGE && !otherReply;
    }

    /** A whole answer that cancels (as clean() leaves it). */
    private static final Pattern ONLY_NO = Pattern.compile("(?:(?:please|no|ok|okay|sorry|maya|actually|ji|जी) )*(?:no|nope|dont|nahi|नहीं|vendam|வேண்டாம்"
            + "|never ?mind|forget (?:it|this|that|about it)|(?:(?:dont|do not) send|cancel|stop)(?: (?:it|this|that|the|my))?(?: (?:text|message|sms))?)"
            + "(?: (?:please|maya|now|thanks|thank you|ji|जी))*");

    /** Where new words for a text are asked: is this a no, and not the new text ("No, I can't come" is one)? */
    static boolean onlyNo(String words) {
        return ONLY_NO.matcher(clean(words)).matches();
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

    private static final Pattern STOPS = Pattern.compile("(?:^| )(?:(?:dont|do not) (?:send|call|text)|cancel|stop)(?: |$)");

    /** Words written or said on the card of a text or a call that mean no; "say I'm not coming" is a change, not a no. */
    static boolean refuses(String words) {
        String cleaned = clean(words);
        if (parse(words) != Heard.NO) return false;
        return cleaned.split(" ").length <= 3 || NO.matcher(cleaned.split(" ")[0]).find() || cleaned.startsWith("do not ")
                || STOPS.matcher(cleaned).find();
    }

    /**
     * The Don't / Don't send button for a spoken no, or null: then the card closes as a no for this time. Never, which
     * is kept, only for a spoken "never" alone.
     */
    static String denyOption(List<String> options, String words) {
        if (options == null) return null;
        if (wholePhrase(clean(words), new String[]{"never"})) {
            for (String o : options) if (o != null && clean(o).equals("never")) return o;
        }
        for (String o : options) {
            if (o == null) continue;
            String n = o.trim().toLowerCase(Locale.ROOT).replace("'", "");
            if (n.equals("dont") || n.equals("don't") || n.equals("dont send")
                    || n.equals("don't send") || n.equals("cancel") || n.startsWith("dont")
                    || n.startsWith("don't") || n.equals("no")) return o;
        }
        return null;
    }
}
