package app.maya;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The rules of the ask tool: when a question may go on without an answer (look-ups only), and which answer spoken words
 * mean. Plain rules, no Android.
 */
final class AskRules {
    /** A question that may go on by itself waits this long for an answer. */
    static final long NO_ANSWER_MS = 45_000;
    /** The person counts as using the phone for this long after a touch: the time doesn't run then. */
    static final long TOUCHING_MS = 3_000;

    /** Paying, ordering, deleting, and sending or calling, as whole words in any form (beside Guard's own words). */
    private static final Pattern ACTS = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(?:"
            + "(?:purchas|reserv|donat|delet|remov|eras|wip|messag|phon|shar|invit|approv|recharg)(?:e|es|ed|ing|ion|ions|al|ation|ations)"
            + "|(?:pay|buy|order|book|renew|transfer|refund|uninstall|clear|trash|discard|send|text|(?:e-?)?mail|call|dial|ring|forward|post|publish"
            + "|submit|confirm|install|cancel)(?:s|es|ed|ing|red|ring|ted|ting|led|ling|ment|ments|al|ation|lation|ings)?"
            + "|paid|payable|bought|check ?out|carts?|baskets?|subscri(?:be|bes|bed|bing|ptions?)|top[ -]?up|money|sent|sms|whatsapp"
            + "|repl(?:y|ies|ied|ying)|passwords?|pins?|otp)(?![\\p{L}\\p{M}])");

    private AskRules() {
    }

    /** Options that clearly ask to open an app, page or shop browser on the phone's screen. */
    private static final Pattern SCREEN_OPEN_YES = Pattern.compile(
            "(?iu)\\b(?:open\\s+(?:on\\s+(?:the\\s+)?phone|in\\s+(?:the\\s+)?browser|the\\s+(?:app|page|browser|shop)|"
                    + "(?!the\\s+door\\b)[\\p{L}0-9._-]+(?:\\s+[\\p{L}0-9._-]+){0,3}\\s+(?:on\\s+(?:the\\s+)?phone|in\\s+(?:the\\s+)?browser|app))|"
                    + "check\\s+[\\p{L}0-9._-]+(?:\\s+[\\p{L}0-9._-]+){0,3}\\s+(?:in\\s+(?:the\\s+)?browser|on\\s+(?:the\\s+)?phone)|"
                    + "use\\s+(?:the\\s+)?phone(?:\\s+instead)?|"
                    + "show\\s+(?:it\\s+)?on\\s+(?:the\\s+)?phone)\\b");
    private static final Pattern SCREEN_OPEN_NO = Pattern.compile(
            "(?iu)(?:^|\\b)(?:no|don['\u2019]?t|do\\s+not|never|not\\s+now|skip|cancel|stay|keep\\s+in\\s+background|background\\s+only)\\b");

    /**
     * True ONLY when the owner tapped a card button whose wording clearly says to open an app, page or browser
     * on the phone's screen. Unclear answers, typed/spoken text, timeouts and refusals never return true.
     */
    static boolean allowsPhoneScreen(String option, boolean tapped) {
        if (!tapped || option == null) return false;
        String s = option.trim();
        if (s.isEmpty() || VoiceAnswers.refuses(s) || SCREEN_OPEN_NO.matcher(s).find()) return false;
        return SCREEN_OPEN_YES.matcher(s).find();
    }

    static final String SKIPPED_PREFIX = "NO ANSWER: the user skipped the question.";
    /** Returned when the user skips a non-shopping, risky, or hands-on question. */
    static final String SKIPPED_STOP = SKIPPED_PREFIX
            + " Stop and ask in your reply; do not guess and do not do it. A skip is never an approval.";
    /** Returned when the app already knows this job is a shopping or price look-up and the question is a safe choice. */
    static final String SKIPPED_SHOPPING = SKIPPED_PREFIX
            + " Go on with Any for this shopping or price look-up and say which variant each price is for; "
            + "do not ask it again. This is not an approval of anything.";
    /** Returned when the job kind is unknown and there is no {@code if_no_answer} fallback. */
    static final String SKIPPED_NO_FALLBACK = SKIPPED_PREFIX
            + " Go on with Any only if this was a shopping or price look-up choice (such as size, type, or storage), "
            + "say which variant each price is for, and do not ask it again. "
            + "For every other question (including booking, travel, paying, ordering, deleting, sending, calling, "
            + "signing in, or a setting), stop and ask in your reply; do not guess and do not do it. "
            + "A skip is never an approval.";

    private static final Pattern SKIP_BLOCKED = Pattern.compile("(?iu)(?<![\\p{L}\\p{M}])(?:"
            + "sign(?:ing)?[\\s-]*(?:in(?:to)?|out)|log(?:ging)?[\\s-]*(?:in(?:to)?|out)|"
            + "one[\\s-]?click|enable|disable|"
            + "turn(?:ing)?\\s+(?:[\\p{L}0-9'\\u2019-]+\\s+){0,4}(?:on|off)|"
            + "switch(?:ing)?\\s+(?:[\\p{L}0-9'\\u2019-]+\\s+){0,4}(?:on|off)|"
            + "settings?|permissions?|allow|grant"
            + ")(?![\\p{L}\\p{M}])");

    static boolean isSkippedReply(String text) {
        return text != null && text.startsWith(SKIPPED_PREFIX);
    }

    /** Reply returned when the user skips or closes a question card (with optional {@code if_no_answer} fallback). */
    static String skippedReply(String fallback) {
        return skippedReply(fallback, null, null, null, false);
    }

    /**
     * Reply when the user skips a question. Uses {@code fallback} when set; otherwise lets the app choose
     * {@link #SKIPPED_SHOPPING} when {@code shoppingLookUp} is {@code true} (and the question is neither hands-on
     * nor risky), {@link #SKIPPED_STOP} when {@code shoppingLookUp} is {@code false} or the question is hands-on/risky,
     * and {@link #SKIPPED_NO_FALLBACK} only when the job kind is unknown ({@code null}).
     */
    static String skippedReply(String fallback, Boolean shoppingLookUp, String question, List<String> options, boolean handsOn) {
        if (handsOn || skipBlocked(question, options)) return SKIPPED_STOP;
        if (fallback != null && !fallback.trim().isEmpty()) {
            return SKIPPED_PREFIX + " Go on with \u201c" + fallback.trim()
                    + "\u201d and tell the user that you chose it; do not ask it again. This is not an approval of anything.";
        }
        if (Boolean.TRUE.equals(shoppingLookUp)) return SKIPPED_SHOPPING;
        if (Boolean.FALSE.equals(shoppingLookUp)) return SKIPPED_STOP;
        return SKIPPED_NO_FALLBACK;
    }

    private static boolean skipBlocked(String question, List<String> options) {
        if (acts(question) || (question != null && SKIP_BLOCKED.matcher(question).find())) return true;
        if (options != null) {
            for (String o : options) {
                if (acts(o) || allowsPhoneScreen(o, true) || (o != null && SKIP_BLOCKED.matcher(o).find())) return true;
            }
        }
        return false;
    }

    /** May this question go on by itself with fallback? If not, it is shown all the same, and waits for the person. */
    static boolean mayGoOn(String question, List<String> options, String fallback, boolean step) {
        if (step || options == null || !options.contains(fallback) || skipBlocked(question, options)) return false;
        return true;
    }

    private static boolean acts(String s) {
        return s != null && (Guard.mustIn(s) != null || Guard.risky(s) || ACTS.matcher(s).find());
    }

    /** The time a question has waited; it stands still while the person is using the phone or can't see the card. */
    static final class Clock {
        private long left = NO_ANSWER_MS, last = -1;

        /** True when the time is over. */
        boolean over(long now, boolean held) {
            if (last >= 0 && !held) left -= Math.max(0, now - last);
            last = now;
            return !held && left <= 0;
        }
    }

    // ------------------------------------------------------------------ spoken answers

    private static final Set<String> SMALL = new HashSet<>(Arrays.asList("the", "one", "a", "an", "please", "maya", "i", "id", "ill", "want", "would",
            "like", "lets", "go", "with", "for", "me", "take", "choose", "pick", "it", "that", "this", "ok", "okay", "just", "is", "option", "thanks", "to"));
    private static final Set<String> NOISE = new HashSet<>(Arrays.asList("um", "uh", "uhm", "hm", "hmm", "mm", "ah", "er", "oh", "eh"));

    /** Nothing that could be an answer. */
    static boolean noise(String words) {
        for (String w : VoiceAnswers.clean(words).split(" ")) if (!w.isEmpty() && !NOISE.contains(w)) return false;
        return true;
    }

    /** The one option these spoken words mean, or null: then they are the person's own answer. */
    static String spoken(List<String> options, String words) {
        String whole = VoiceAnswers.matchingOption(options, words);
        if (whole != null || options == null) return whole;
        VoiceAnswers.Heard h = VoiceAnswers.parse(words);
        if (h == VoiceAnswers.Heard.NO) return null; // "not the big one"
        Set<String> said = tokens(words);
        said.removeAll(SMALL);
        said.removeAll(NOISE);
        if (said.isEmpty()) return null;
        String found = null;
        for (String o : options) {
            if (!tokens(o).containsAll(said)) continue;
            if (found != null) return null; // it could be either
            found = o;
        }
        // (an option that itself says no is only meant when it's said whole)
        return found != null && VoiceAnswers.parse(found) == VoiceAnswers.Heard.NO ? null : found;
    }

    private static Set<String> tokens(String s) {
        return new HashSet<>(Arrays.asList(VoiceAnswers.clean(s).toLowerCase(Locale.ROOT).split(" ")));
    }
}
