package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Pure rules that keep Maya open unless the task needs another app or the owner asked for Home or Recents. */
final class StayOpen {
    private StayOpen() {
    }

    /**
     * Negated Home/Recents instructions ("don't press home", "without opening recent apps"):
     * stripped before checking whether the owner asked for Home or Recents.
     */
    private static final Pattern NO_HOME = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:(?:do|does|did|ca|could|should|would|wo|must|need)n['\u2019]?t|do not|not|cannot|never|no|without|instead of|rather than|avoid|stop)\\s+"
                    + "(?:(?!(?:forget|hesitate|fail|cancel|just|only|but|and|then|you)\\b)[\\p{L}]+\\s+){0,4}?"
                    + "(?:(?:press|tap|hit|click|push|use|go(?:\\s+back)?\\s+to|return\\s+to|back\\s+to|switch\\s+to|show|open|view|see|exit\\s+to|leave\\s+to)\\s+)?"
                    + "(?:(?:the|my|phone(?:'s|\u2019s)?)\\s+){0,2}"
                    + "home(?:\\s*(?:screen|button|key))?)(?![\\p{L}\\p{M}])");

    private static final Pattern NO_RECENTS = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(?:(?:do|does|did|ca|could|should|would|wo|must|need)n['\u2019]?t|do not|not|cannot|never|no|without|instead of|rather than|avoid|stop)\\s+"
                    + "(?:(?!(?:forget|hesitate|fail|cancel|just|only|but|and|then|you)\\b)[\\p{L}]+\\s+){0,4}?"
                    + "(?:(?:press|tap|hit|click|push|use|open|show|view|check|go\\s+to|switch\\s+to|bring\\s+up|pull\\s+up|clear|close)\\s+)?"
                    + "(?:(?:the|my|all)\\s+){0,2}"
                    + "(?:recents(?:\\s+(?:button|key|screen|apps?|list|view))?|recent\\s+apps?(?:\\s+(?:button|screen|list|switcher|view))?|app\\s+switcher|open\\s+apps\\s+list))(?![\\p{L}\\p{M}])");

    /**
     * A clear request for the phone's home screen, as a whole clause: "go to the home screen", "press the home
     * button", "show my home screen". Nothing else in the clause: no app or other noun before or after ("in Maps tap
     * Home", "use home wifi", "home screen settings").
     */
    private static final Pattern HOME_CLAUSE = Pattern.compile(
            "(?iu)^(?:(?:(?:go|get|head|return|switch|exit|jump|come)(?:\\s+back)?\\s+to|take\\s+me(?:\\s+back)?\\s+to|back\\s+to"
                    + "|(?:show|open|view|see)(?:\\s+me)?|(?:press|tap|hit|click|push|use))\\s+)?"
                    + "(?:the\\s+|my\\s+)?(?:phone(?:'s|\u2019s)?\\s+)?home\\s*(?:screen|button|key)"
                    + "|^(?:(?:go|get|head|return)(?:\\s+back)?\\s+to|back\\s+to)\\s+(?:the\\s+|my\\s+)?phone(?:'s|\u2019s)?\\s+home$");

    /** "Go home", "press home": only as the whole request ("open Maps and go home" is a way home in Maps). */
    private static final Pattern HOME_WHOLE = Pattern.compile(
            "(?iu)^(?:(?:go|get|head)(?:\\s+back)?\\s+home|(?:press|hit|push)\\s+(?:the\\s+)?home)$");

    /** Where one request ends and another begins inside a message. */
    private static final Pattern CLAUSES = Pattern.compile(
            "(?iu)\\s*(?:[.;!?,\\n]+|\\s(?:and\\s+then|and|then|after\\s+that|also)\\s)\\s*");
    private static final Pattern POLITE_START = Pattern.compile(
            "(?iu)^(?:(?:please|pls|kindly|hey|maya|ok|okay|now|just|so|first|then|and|also|after\\s+that|can\\s+you|could\\s+you|would\\s+you|will\\s+you)\\s+)+");
    private static final Pattern POLITE_END = Pattern.compile(
            "(?iu)(?:\\s+(?:please|now|maya|for\\s+me|thanks|thank\\s+you|first))+$");

    /** Did the owner clearly ask for the phone's home screen in this message (see HOME_CLAUSE and HOME_WHOLE)? */
    static boolean asksHome(String said) {
        if (said == null) return false;
        List<String> clauses = new ArrayList<>();
        for (String c : CLAUSES.split(said.trim())) {
            String t = POLITE_END.matcher(POLITE_START.matcher(c.trim()).replaceAll("")).replaceAll("").trim();
            if (!t.isEmpty()) clauses.add(t);
        }
        for (String c : clauses) if (HOME_CLAUSE.matcher(c).matches()) return true;
        return clauses.size() == 1 && HOME_WHOLE.matcher(clauses.get(0)).matches();
    }

    /** Clear owner requests for Android's Recents / Recent apps / App switcher (not recent calls, messages, or emails). */
    private static final Pattern ASK_RECENTS = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:"
                    + "(?:press|tap|hit|click|push|use|open|show|view|check|go\\s+to|switch\\s+to|bring\\s+up|pull\\s+up)\\s+(?:the\\s+|my\\s+)?"
                    + "(?:recents(?:\\s+(?:button|key|screen|apps?|list|view))?|recent\\s+apps?(?:\\s+(?:button|screen|list|switcher|view))?|app\\s+switcher|open\\s+apps\\s+list)"
                    + "|(?:clear|close)\\s+(?:all\\s+)?recent\\s+apps?"
                    + "|^\\s*(?:the\\s+|my\\s+)?(?:recents(?:\\s+(?:button|key|screen|apps?))?|recent\\s+apps?|app\\s+switcher)\\s*[.!]?\\s*$"
                    + ")(?![\\p{L}\\p{M}])");

    /**
     * True when a Maya chat's agent asks to leave Maya with Home or Recents while one of Maya's own screens is in front,
     * and the owner did not ask for it in their own words. Opening another app with open_app is still allowed.
     */
    static boolean refusesSystemButton(String button, boolean mayaInFront, boolean fromMayaChat) {
        return refusesSystemButton(button, mayaInFront, fromMayaChat, null);
    }

    static boolean refusesSystemButton(String button, boolean mayaInFront, boolean fromMayaChat, String ownWords) {
        if (!fromMayaChat || !mayaInFront) return false;
        if (!"home".equals(button) && !"recents".equals(button)) return false;
        return !askedFor(button, ownWords);
    }

    /** Did the owner ask for this system button ("home" or "recents") in their own words? */
    static boolean askedFor(String button, String ownWords) {
        if (ownWords == null || ownWords.trim().isEmpty()) return false;
        Pattern ask, neg;
        if ("home".equals(button)) {
            ask = null;
            neg = NO_HOME;
        } else if ("recents".equals(button)) {
            ask = ASK_RECENTS;
            neg = NO_RECENTS;
        } else {
            return false;
        }
        String[] messages = ownWords.split("\\n");
        for (int k = messages.length - 1; k >= 0; k--) {
            String said = SendRules.instruction(messages[k]);
            if (said.isEmpty()) continue;
            String stripped = neg.matcher(said).replaceAll(" ; ");
            if (ask == null ? asksHome(stripped) : ask.matcher(stripped).find()) return true;
            if (!stripped.equals(said)) return false;
        }
        return false;
    }
}
