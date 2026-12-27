package app.maya;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * While the person has control of the phone, live voice listens only for these: the words that hand it back, and stop.
 * The words must be all that was said; anything else is NONE and is dropped. Plain rules, no Android.
 *
 * TODO(fluent-speaker-check): the Hindi and Tamil words.
 */
final class HandBackWords {
    enum Said { CONTINUE, NOT_YET, STOP, NONE }

    private static final String FILL = "maya|please|ok|okay|now|so|alright|all right|right|hey|thanks|thank you|yes|yeah|ji|जी";
    private static final String DONE = "done|im done|i am done|all done|im all done|were done|finished|im finished|i am finished|ive finished"
            + "|i have finished|i finished|continue|you can continue|you may continue|go on|you can go on|carry on|you can carry on"
            + "|go ahead|you can go ahead|keep going|resume|you can resume|your turn|back to you|over to you"
            + "|ho gaya|ho gya|jaari rakho|jari rakho|aage badho|हो गया|जारी रखो|जारी रखें|आगे बढ़ो|आगे बढ़ो"
            + "|mudinjathu|mudinjithu|mudinjiduchu|thodaru|thodarung[ao]l|முடிந்தது|முடிஞ்சுது|தொடரு|தொடரவும்|தொடருங்கள்";
    private static final String STOP = "stop|stop it|stop now|stop maya|stop the task|stop this|cancel|cancel it|cancel the task"
            + "|ruko|ruk jao|रुको|रुक जाओ|niruthu|niruththu|நிறுத்து|நிறுத்தவும்";
    private static final Pattern ALL_DONE = whole(DONE), ALL_STOP = whole(STOP);
    private static final Pattern WAIT = Pattern.compile("(?:(?:please|maya|ok|okay) )*(?:not yet|wait|hold on|one minute|one moment|a minute"
            + "|just a minute|give me a minute|not now|later|abhi nahi|अभी नहीं|innum illai|இன்னும் இல்லை)(?: (?:please|maya|thanks))*");

    private HandBackWords() {
    }

    /** Only these phrases and small polite words, with one of the phrases at least. */
    private static Pattern whole(String core) {
        return Pattern.compile("(?:(?:" + FILL + ") )*(?:" + core + ")(?: (?:" + FILL + "|" + core + "))*");
    }

    /** asked: the question "Have you finished? Can I continue?" is showing, so a plain yes or no answers it. */
    static Said said(String words, boolean asked) {
        String w = VoiceAnswers.clean(words);
        if (w.isEmpty()) return Said.NONE;
        if (matches(ALL_STOP, w)) return Said.STOP;
        if (matches(ALL_DONE, w)) return Said.CONTINUE;
        if (!asked) return Said.NONE;
        if (matches(WAIT, w)) return Said.NOT_YET;
        switch (VoiceAnswers.parse(words)) {
            case YES: return Said.CONTINUE;
            case NO: return Said.NOT_YET;
            default: return Said.NONE;
        }
    }

    private static boolean matches(Pattern p, String w) {
        Matcher m = p.matcher(w);
        return m.matches();
    }
}
