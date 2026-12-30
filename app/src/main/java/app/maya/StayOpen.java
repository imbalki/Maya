package app.maya;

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

    /** Clear owner requests for Android's Home button or home screen (not navigation home, Google Home, or home page). */
    private static final Pattern ASK_HOME = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:"
                    + "(?:press|tap|hit|click|push|use)\\s+(?:the\\s+|my\\s+)?home(?:\\s*(?:button|key|screen))?(?!\\s*(?:page|depot|app|address|delivery|loan|insurance|decor|office)\\b)"
                    + "|(?:go(?:\\s+back)?|back|return|switch|take\\s+me|exit|leave)\\s+to\\s+(?:the\\s+|my\\s+)?(?:phone(?:'s|\u2019s)?\\s+)?home\\s*screen"
                    + "|(?:show|open|view|see)\\s+(?:the\\s+|my\\s+)?(?:phone(?:'s|\u2019s)?\\s+)?home\\s*screen"
                    + "|(?:go\\s+to|return\\s+to|back\\s+to)\\s+(?:the\\s+)?phone(?:'s|\u2019s)?\\s+home"
                    + "|^\\s*(?:go\\s+to\\s+)?(?:the\\s+|my\\s+)?home\\s*(?:screen|button|key)\\s*[.!]?\\s*$"
                    + ")(?![\\p{L}\\p{M}])");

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
            ask = ASK_HOME;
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
            if (ask.matcher(stripped).find()) return true;
            if (!stripped.equals(said)) return false;
        }
        return false;
    }
}
