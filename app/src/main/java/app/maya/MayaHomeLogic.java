package app.maya;

import android.content.SharedPreferences;

/** Decisions shared by the three Home styles. */
final class MayaHomeLogic {
    private static final String STYLE_KEY = "maya_home_style";

    enum Style {
        TALK("talk", R.string.maya_first_talk),
        CHAT("chat", R.string.maya_first_chat),
        CARDS("cards", R.string.maya_first_cards);

        final String key;
        final int label;

        Style(String key, int label) {
            this.key = key;
            this.label = label;
        }
    }

    enum Availability { READY, OFFLINE, FREE_BUSY, NO_BRAIN, NO_ACCESS }

    private MayaHomeLogic() { }

    static Style style(String value) {
        switch (MayaFirstRunLogic.homeStyle(value)) {
            case "chat": return Style.CHAT;
            case "cards": return Style.CARDS;
            default: return Style.TALK;
        }
    }

    static Style readStyle(SharedPreferences prefs) {
        return style(prefs.getString(STYLE_KEY, null));
    }

    static void writeStyle(SharedPreferences prefs, String value) {
        prefs.edit().putString(STYLE_KEY, style(value).key).apply();
    }

    static Availability availability(boolean online, boolean local, boolean agentReady,
                                     boolean serviceOn, boolean freeBusy) {
        if (!online && !local) return Availability.OFFLINE;
        if (!agentReady) return Availability.NO_BRAIN;
        if (!serviceOn) return Availability.NO_ACCESS;
        return freeBusy ? Availability.FREE_BUSY : Availability.READY;
    }

    /** Free AI can be retried with Send. Drafts elsewhere remain editable. */
    static boolean canSend(Availability availability, String draft) {
        return (availability == Availability.READY || availability == Availability.FREE_BUSY)
                && draft != null && !draft.trim().isEmpty();
    }

    /** Keep the text the person had before speaking and replace only this recording's partial result. */
    static String dictatedDraft(String before, String heard) {
        if (heard == null || heard.trim().isEmpty()) return before;
        if (before.trim().isEmpty()) return heard;
        return before + (Character.isWhitespace(before.charAt(before.length() - 1)) ? "" : " ") + heard;
    }
}
