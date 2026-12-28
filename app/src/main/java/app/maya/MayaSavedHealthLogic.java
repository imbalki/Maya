package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java rules for Maya's Saved choices and health screens (N8: Saved, Check, CheckOff).
 *
 * <p>No Android imports, so JVM tests cover the lists, statuses and safety directions. The screens map these
 * choices to text and draw them with MayaLook.
 */
final class MayaSavedHealthLogic {
    private MayaSavedHealthLogic() {
    }

    // ------------------------------------------------------------------ Saved choices

    /**
     * Loading state for the Saved screen. The rules file is read off the main thread; onStart() resets to checking
     * so a return to the screen never shows an old list as current.
     */
    static final class SavedSnapshot {
        List<SendRules.Store.Rule> items;
        boolean checking = true;
        boolean failed;

        void onStart() {
            items = null;
            checking = true;
            failed = false;
        }

        void finished(List<SendRules.Store.Rule> next) {
            checking = false;
            if (next == null) {
                items = Collections.emptyList();
                failed = true;
            } else {
                items = new ArrayList<>(next);
                failed = false;
            }
        }

        boolean isEmpty() {
            return items != null && items.isEmpty();
        }

        List<SendRules.Store.Rule> with(SendRules.Choice choice) {
            return MayaSavedHealthLogic.withChoice(items, choice);
        }
    }

    /**
     * Every saved Always and Never the app really uses (Tools.contactRules' SendRules.Store), one item per contact
     * and channel, sorted by the contact's name, then by channel (calls, texts, WhatsApp, email). A rule with no name
     * shows its key. Null only when the store itself is null (could not be read).
     */
    static List<SendRules.Store.Rule> savedChoices(SendRules.Store store) {
        if (store == null) return null;
        List<SendRules.Store.Rule> out = new ArrayList<>();
        for (SendRules.Store.Rule r : store.all()) {
            if (r == null) continue;
            String name = r.name == null || r.name.trim().isEmpty() ? r.key : r.name.trim();
            out.add(new SendRules.Store.Rule(r.channel, r.choice, r.key, name));
        }
        Collections.sort(out, (a, b) -> {
            int c = a.name.toLowerCase(Locale.ROOT).compareTo(b.name.toLowerCase(Locale.ROOT));
            return c != 0 ? c : a.channel.compareTo(b.channel);
        });
        return out;
    }

    /** Removes only this one saved answer (its channel and key): the next card for that contact asks again. */
    static void remove(SendRules.Store store, SendRules.Store.Rule saved) {
        if (store != null && saved != null) store.remove(saved.channel, saved.key);
    }

    /** The saved rules with this choice, in the sorted order savedChoices returned. */
    static List<SendRules.Store.Rule> withChoice(List<SendRules.Store.Rule> all, SendRules.Choice choice) {
        List<SendRules.Store.Rule> out = new ArrayList<>();
        if (all == null || choice == null) return out;
        for (SendRules.Store.Rule saved : all) {
            if (saved != null && saved.choice == choice) out.add(saved);
        }
        return out;
    }

    /** The channel name shown under a contact on the Saved screen (the app's two saved channels: calls and texts). */
    static int channelLabelRes(SendRules.Channel channel) {
        return channel == SendRules.Channel.CALL ? R.string.maya_saved_calls : R.string.maya_saved_texts;
    }

    /**
     * The channel words on a saved row. An Always answer allows both calls and texts to that contact
     * (DirectRules checks rules.always for both), so say so; Never stays the channel it was saved for.
     */
    static int savedRowLabelRes(SendRules.Store.Rule item) {
        if (item != null && item.choice == SendRules.Choice.ALWAYS) return R.string.maya_saved_calls_texts;
        return channelLabelRes(item == null ? null : item.channel);
    }

    /** True when the list still has this exact saved rule (used to confirm a removal actually happened). */
    static boolean containsRule(List<SendRules.Store.Rule> items, SendRules.Store.Rule rule) {
        if (items == null || rule == null) return false;
        for (SendRules.Store.Rule saved : items) {
            if (saved == null) continue;
            if (saved.channel == rule.channel && saved.choice == rule.choice
                    && eq(saved.key, rule.key)) return true;
        }
        return false;
    }

    /** The one fixed list things Maya always stops for, including public posts. */
    static List<MayaYouLogic.Stop> alwaysStops() {
        return MayaYouLogic.alwaysStops();
    }

    private static boolean eq(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }

    // ------------------------------------------------------------------ Check and CheckOff

    enum Screen { CHECK, CHECK_OFF }

    enum Row { SEE_AND_TAP, MICROPHONE, NOTIFICATIONS, INTERNET, BRAIN, KEEPS_RUNNING }

    /** One reading of the phone's health, taken off the main thread. Defaults are false, never a guessed pass. */
    static final class Health {
        boolean accessibility;
        boolean microphone;
        boolean notifications;
        boolean internet;
        boolean brain;
        boolean keepsRunning;
    }

    /** Off means the CheckOff state: the red "See and tap is off" screen. */
    static Screen screen(boolean accessibilityOn) {
        return accessibilityOn ? Screen.CHECK : Screen.CHECK_OFF;
    }

    /** The rows each health screen shows, in the approved order. */
    static List<Row> rows(Screen screen) {
        List<Row> out = new ArrayList<>();
        if (screen == Screen.CHECK) out.add(Row.SEE_AND_TAP);
        out.add(Row.MICROPHONE);
        out.add(Row.NOTIFICATIONS);
        out.add(Row.INTERNET);
        out.add(Row.BRAIN);
        return out;
    }

    static boolean rowOk(Health health, Row row) {
        if (health == null || row == null) return false;
        switch (row) {
            case SEE_AND_TAP: return health.accessibility;
            case MICROPHONE: return health.microphone;
            case NOTIFICATIONS: return health.notifications;
            case INTERNET: return health.internet;
            case BRAIN: return health.brain;
            case KEEPS_RUNNING: return health.keepsRunning;
            default: return false;
        }
    }

    /** The red "Keeps running" row appears on Check when battery saving is on. */
    static boolean showKeepsRunningWarning(Screen screen, Health health) {
        return screen == Screen.CHECK && health != null && !health.keepsRunning;
    }

    /**
     * How many things the gold banner on Check counts: every shown row that is off, plus battery saving when it is
     * on. Zero when everything passes; CheckOff has its own red banner instead.
     */
    static int problemCount(Screen screen, Health health) {
        if (screen != Screen.CHECK || health == null) return 0;
        int count = 0;
        for (Row row : rows(screen)) {
            if (!rowOk(health, row)) count++;
        }
        if (!health.keepsRunning) count++;
        return count;
    }

    static int labelRes(Row row) {
        if (row == null) return R.string.maya_health_see_and_tap;
        switch (row) {
            case SEE_AND_TAP: return R.string.maya_health_see_and_tap;
            case MICROPHONE: return R.string.maya_health_microphone;
            case NOTIFICATIONS: return R.string.maya_health_notifications;
            case INTERNET: return R.string.maya_health_internet;
            case BRAIN: return R.string.maya_health_brain;
            case KEEPS_RUNNING:
            default: return R.string.maya_health_keeps_running;
        }
    }

    static String iconName(Row row) {
        if (row == null) return "info";
        switch (row) {
            case SEE_AND_TAP: return "hand";
            case MICROPHONE: return "mic";
            case NOTIFICATIONS: return "bell";
            case INTERNET: return "globe";
            case BRAIN: return "spark";
            case KEEPS_RUNNING:
            default: return "bolt";
        }
    }

    /** Maya's brain is ready when the default agent is installed and its account check says ready. */
    static boolean brainReady(boolean installed, boolean signedIn) {
        return installed && signedIn;
    }

    /**
     * Notifications are ready when Android lets Maya post them, and when a notification rule is on, notification
     * access is also allowed.
     */
    static boolean notificationsOk(boolean notificationPermission, boolean rulesWanted, boolean listenerAccess) {
        return notificationPermission && (!rulesWanted || listenerAccess);
    }
}
