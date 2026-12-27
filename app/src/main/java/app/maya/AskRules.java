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

    /** May this question go on by itself with fallback? If not, it is shown all the same, and waits for the person. */
    static boolean mayGoOn(String question, List<String> options, String fallback, boolean step) {
        if (step || options == null || !options.contains(fallback) || acts(question)) return false;
        for (String o : options) if (acts(o)) return false;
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
