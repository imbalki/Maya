package app.maya;

import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Pure helpers for Maya's All chats screen: the time words on a row, a plain one-line preview, and the row icon.
 * No Android classes, so the JVM tests can check them directly.
 */
final class MayaChatListLogic {
    private MayaChatListLogic() {
    }

    /**
     * Time words as in the approved drawing: today shows the clock time in the phone's 12/24-hour setting, days
     * earlier this week (including yesterday) show the day's name, and older days show a short date.
     */
    static String timeLabel(long timestamp, long now, TimeZone tz, Locale locale, boolean use24Hour) {
        if (timestamp <= 0) return "";
        TimeZone zone = tz == null ? TimeZone.getDefault() : tz;
        Locale loc = locale == null ? Locale.getDefault() : locale;
        MayaActivityLogic.DayKind kind = MayaActivityLogic.dayKind(timestamp, now, zone);
        Date date = new Date(timestamp);
        if (kind == MayaActivityLogic.DayKind.TODAY) {
            SimpleDateFormat time = new SimpleDateFormat(use24Hour ? "H:mm" : "h:mm a", loc);
            time.setTimeZone(zone);
            String out = time.format(date);
            if (!use24Hour && "en".equalsIgnoreCase(loc.getLanguage())) out = out.toLowerCase(loc);
            return out;
        }
        if (kind == MayaActivityLogic.DayKind.YESTERDAY || kind == MayaActivityLogic.DayKind.THIS_WEEK) {
            return MayaActivityLogic.weekdayName(timestamp, zone, loc);
        }
        DateFormat shortDate = DateFormat.getDateInstance(DateFormat.SHORT, loc);
        shortDate.setTimeZone(zone);
        return shortDate.format(date);
    }

    /** One plain line for a row's preview: markdown marks and table bars gone, links as their names, one line. */
    static String plainPreview(String text) {
        String plain = MayaHomeLogic.plainAnswer(text == null ? "" : text);
        plain = PlainWords.line(plain);
        if (plain == null) return "";
        return plain.replaceAll("\\s+", " ").trim();
    }

    /** A kept draft's first words on one line: mic dots gone, spaces collapsed, trimmed. */
    static String draftWords(String raw) {
        if (raw == null) return "";
        String t = raw.replace(" " + ManualMic.DOTS, "").replace(ManualMic.DOTS, "");
        return t.replaceAll("\\s+", " ").trim();
    }

    /** True when a kept draft has half-typed words or attached files waiting. */
    static boolean draftExists(String rawText, int files) {
        return !draftWords(rawText).isEmpty() || files > 0;
    }

    /** A draft-only chat's row name: its title when it has one, else the draft's first words, else its normal label. */
    static String draftRowName(String sessionTitle, String normalLabel, String draftWords) {
        if (sessionTitle != null && !sessionTitle.trim().isEmpty()) {
            String t = normalLabel == null ? "" : normalLabel.trim();
            return t.isEmpty() ? sessionTitle.trim() : t;
        }
        if (draftWords != null && !draftWords.trim().isEmpty()) return draftWords.trim();
        return normalLabel == null ? "" : normalLabel;
    }

    /** The icon tile a chat row uses, reusing the shared Activity tile palette roles. */
    enum ChatIcon {
        CART("cart", MayaActivityLogic.Tile.ORANGE),
        MAIL("mail", MayaActivityLogic.Tile.BLUE),
        PLAY("play", MayaActivityLogic.Tile.PURPLE),
        ALARM("alarm", MayaActivityLogic.Tile.GOLD),
        CHAT("chat", MayaActivityLogic.Tile.BLUE);

        final String icon;
        final MayaActivityLogic.Tile tile;

        ChatIcon(String icon, MayaActivityLogic.Tile tile) {
            this.icon = icon;
            this.tile = tile;
        }
    }

    /** Picks a chat's icon from its title and last words (shopping, mail/travel, music, alarm, else chat). */
    static ChatIcon iconFor(String title, String preview) {
        String words = ((title == null ? "" : title) + " " + (preview == null ? "" : preview))
                .toLowerCase(Locale.ROOT);
        if (hasAny(words, "alarm", "wake", "remind", "timer")) return ChatIcon.ALARM;
        if (hasAny(words, "charger", "price", "compare", "shop", "buy", "order", "cart", "amazon", "flipkart",
                "store", "deliver")) return ChatIcon.CART;
        if (hasAny(words, "play", "song", "music", "youtube", "spotify", "video", "movie", "listen")) return ChatIcon.PLAY;
        if (hasAny(words, "mail", "email", "gmail", "message", "send", "inbox", "reply", "letter", "trip",
                "travel", "train", "flight", "ticket", "booking", "hotel")) return ChatIcon.MAIL;
        return ChatIcon.CHAT;
    }

    private static boolean hasAny(String words, String... keys) {
        for (String key : keys) if (words.contains(key)) return true;
        return false;
    }
}
