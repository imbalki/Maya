package app.maya;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/**
 * Maya's Settings front page (UX-ST1, "Settings" option B in the review of Dec 23): the rows a non-technical user
 * needs, in plain words, and one row, "Advanced settings", that opens the full settings unchanged. Also the Advanced
 * switch (Prefs key {@code maya_advanced}, off by default): it shows the power-user parts again (the chat's Approvals
 * bar, the per-app Trust / Hard / Smart levels).
 *
 * {@link #rows} is pure, for the JVM tests; the rest reads and writes the app's preferences.
 */
final class MayaSettings {
    private MayaSettings() {
    }

    /** The Advanced switch: the same Prefs file and key the other Maya screens read. */
    static final String PREFS = "maya", KEY_ADVANCED = "maya_advanced";

    static boolean advanced(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ADVANCED, false);
    }

    static void setAdvanced(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ADVANCED, on).apply();
    }

    /** The front page's rows, top to bottom. HEADER_* rows are small labels over a group. */
    enum Row {
        BRAIN, VOICE, SAVED_CHOICES, SHOW_ME_HOW,
        HEADER_EXTRAS, BACKGROUND, MEMORY, MINI_APPS, ON_PHONE, MORE_AGENTS,
        HEADER_CHECKS, FEWER_CHECKS, ADVANCED,
        ADVANCED_SETTINGS, ABOUT
    }

    /** Which features this build has: a row for a feature that isn't there is not shown. */
    static final class Features {
        final boolean background, memory, miniApps, onPhone;

        Features(boolean background, boolean memory, boolean miniApps, boolean onPhone) {
            this.background = background;
            this.memory = memory;
            this.miniApps = miniApps;
            this.onPhone = onPhone;
        }
    }

    /**
     * This build: Background (hidden screen, Wireless debugging) and Models on this phone are there; Memory and Mini
     * apps are not ported yet, so their rows stay hidden.
     */
    static final Features BUILD = new Features(true, false, false, true);

    /** UX-ST1: the rows of the front page for these features. */
    static List<Row> rows(Features f) {
        List<Row> r = new ArrayList<>();
        r.add(Row.BRAIN);
        r.add(Row.VOICE);
        r.add(Row.SAVED_CHOICES);
        r.add(Row.SHOW_ME_HOW);
        List<Row> extras = new ArrayList<>();
        if (f.background) extras.add(Row.BACKGROUND);
        if (f.memory) extras.add(Row.MEMORY);
        if (f.miniApps) extras.add(Row.MINI_APPS);
        if (f.onPhone) extras.add(Row.ON_PHONE);
        extras.add(Row.MORE_AGENTS);
        r.add(Row.HEADER_EXTRAS);
        r.addAll(extras);
        r.add(Row.HEADER_CHECKS);
        r.add(Row.FEWER_CHECKS);
        r.add(Row.ADVANCED);
        r.add(Row.ADVANCED_SETTINGS);
        r.add(Row.ABOUT);
        return r;
    }

    /** UX-AP1: the chat shows its Approvals bar only with Advanced on (and only where upstream shows it). */
    static boolean showApprovalsBar(boolean advanced, boolean editable) {
        return advanced && editable;
    }

    /** UX-AP1: the per-app Trust / Hard / Smart levels are reachable only with Advanced on. */
    static boolean showAppLevels(boolean advanced) {
        return advanced;
    }
}
