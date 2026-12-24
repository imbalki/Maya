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

    // ------------------------------------------------------------------ the shared look (N1): Look, LookDark, LookAdvanced

    /** Saved keys for the three choices on the Look and Colours screens. All in the same "maya" prefs file. */
    static final String KEY_COLOUR = "maya_look_colour", KEY_MODE = "maya_look_mode", KEY_TEXT = "maya_look_text";

    /** Starting colour (the approved default is Butter, the light version of marigold). */
    static final String COLOUR_DEFAULT = "Butter";

    /** Every light colour, in the order the Colours screen shows them. Dark mode keeps its own colours. */
    static final String[] COLOURS = {"Butter", "Marigold", "Peach", "Mint", "Sky", "Lavender"};

    /** Mode values: follow the phone (default), always light, always dark. */
    static final String MODE_PHONE = "phone", MODE_LIGHT = "light", MODE_DARK = "dark";
    static final String[] MODES = {MODE_PHONE, MODE_LIGHT, MODE_DARK};

    /** Text size values: Standard (100%), Large (130%), Largest (200%). */
    static final String TEXT_STANDARD = "standard", TEXT_LARGE = "large", TEXT_LARGEST = "largest";
    static final String[] TEXT_SIZES = {TEXT_STANDARD, TEXT_LARGE, TEXT_LARGEST};

    /** A tiny key/value store so the choices can be tested on the JVM without Android's SharedPreferences. */
    interface Store {
        String get(String key, String fallback);

        void put(String key, String value);
    }

    /** In-memory store for tests (the same logic the screens use, backed by a map). */
    static final class MemoryStore implements Store {
        final java.util.Map<String, String> values = new java.util.HashMap<>();

        @Override
        public String get(String key, String fallback) {
            String v = values.get(key);
            return v == null ? fallback : v;
        }

        @Override
        public void put(String key, String value) {
            values.put(key, value);
        }
    }

    private static Store store(final Context c) {
        final android.content.SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new Store() {
            @Override
            public String get(String key, String fallback) {
                return sp.getString(key, fallback);
            }

            @Override
            public void put(String key, String value) {
                sp.edit().putString(key, value).apply();
            }
        };
    }

    /** Any unknown or missing colour falls back to Butter; only the six names are accepted. */
    static String colourName(String saved) {
        if (saved != null) {
            for (String c : COLOURS) if (c.equals(saved)) return c;
        }
        return COLOUR_DEFAULT;
    }

    static String modeName(String saved) {
        if (saved != null) {
            for (String m : MODES) if (m.equals(saved)) return m;
        }
        return MODE_PHONE;
    }

    static String textSizeName(String saved) {
        if (saved != null) {
            for (String t : TEXT_SIZES) if (t.equals(saved)) return t;
        }
        return TEXT_STANDARD;
    }

    /** Look screen: the colour chosen (always one of {@link #COLOURS}). */
    static String colour(Store store) {
        return colourName(store.get(KEY_COLOUR, COLOUR_DEFAULT));
    }

    static void setColour(Store store, String colour) {
        store.put(KEY_COLOUR, colourName(colour));
    }

    /** Look screen: Follow phone, Light or Dark. */
    static String mode(Store store) {
        return modeName(store.get(KEY_MODE, MODE_PHONE));
    }

    static void setMode(Store store, String mode) {
        store.put(KEY_MODE, modeName(mode));
    }

    /** Look screen: Standard, Large or Largest. */
    static String textSize(Store store) {
        return textSizeName(store.get(KEY_TEXT, TEXT_STANDARD));
    }

    static void setTextSize(Store store, String size) {
        store.put(KEY_TEXT, textSizeName(size));
    }

    static String colour(Context c) {
        return colour(store(c));
    }

    static void setColour(Context c, String colour) {
        setColour(store(c), colour);
    }

    static String mode(Context c) {
        return mode(store(c));
    }

    static void setMode(Context c, String mode) {
        setMode(store(c), mode);
    }

    static String textSize(Context c) {
        return textSize(store(c));
    }

    static void setTextSize(Context c, String size) {
        setTextSize(store(c), size);
    }
}
