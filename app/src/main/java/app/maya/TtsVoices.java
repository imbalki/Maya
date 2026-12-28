package app.maya;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Choosing the phone's text-to-speech engine and voice: plain Java rules with no Android. The phone's private
 * Samsung engine cannot be bound by an app, so use the one that works. Among installed, offline voices for the
 * language take the highest quality, then the person's own country, then the engine's default; ties by name so the
 * choice is the same every time.
 */
final class TtsVoices {
    static final String GOOGLE = "com.google.android.tts";
    private static final String SAMSUNG_PRIVATE = "com.samsung.SMT";

    private TtsVoices() {
    }

    /** False for an engine this app can't bind (the phone's private engine). */
    static boolean bindableEngine(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim();
        return !p.isEmpty() && !SAMSUNG_PRIVATE.equalsIgnoreCase(p);
    }

    /** Pinned bindable engine wins, then the phone's default if bindable, then Google TTS, then any bindable one. */
    static String pickEngine(String pinned, String system, Collection<String> installed) {
        if (bindableEngine(pinned)) return pinned.trim();
        if (bindableEngine(system)) return system.trim();
        if (installed != null) {
            if (installed.contains(GOOGLE)) return GOOGLE;
            String first = null;
            for (String p : installed) {
                if (!bindableEngine(p)) continue;
                String s = p.trim();
                if (first == null || s.compareTo(first) < 0) first = s;
            }
            return first;
        }
        return null;
    }

    /** One voice on the list, as facts only. */
    static final class Voice {
        final String name, language, country;
        final int quality;
        final boolean network, notInstalled, engineDefault;

        Voice(String name, String language, String country, int quality, boolean network, boolean notInstalled,
              boolean engineDefault) {
            this.name = name == null ? "" : name;
            this.language = language == null ? "" : language;
            this.country = country == null ? "" : country;
            this.quality = quality;
            this.network = network;
            this.notInstalled = notInstalled;
            this.engineDefault = engineDefault;
        }
    }

    /**
     * chosen: a voice the person picked earlier (wins when still there); else an installed offline voice for the
     * language ranked by quality, country, default and name. Null when no installed voice fits.
     */
    static String pickVoice(List<Voice> voices, String language, String country, String chosen, String defaultName) {
        if (voices == null || voices.isEmpty()) return null;
        if (chosen != null && !chosen.isEmpty()) {
            for (Voice v : voices) if (v.name.equals(chosen)) return v.name;
        }
        String lang = language == null ? "" : language.trim();
        String land = country == null ? "" : country.trim();
        java.util.ArrayList<Voice> ok = new java.util.ArrayList<>();
        for (Voice v : voices) {
            if (v.network || v.notInstalled) continue;
            if (!lang.isEmpty() && !v.language.equalsIgnoreCase(lang)) continue;
            ok.add(v);
        }
        if (ok.isEmpty()) return null;
        Collections.sort(ok, new Comparator<Voice>() {
            @Override
            public int compare(Voice a, Voice b) {
                if (a.quality != b.quality) return b.quality - a.quality;
                boolean ac = !land.isEmpty() && a.country.equalsIgnoreCase(land);
                boolean bc = !land.isEmpty() && b.country.equalsIgnoreCase(land);
                if (ac != bc) return ac ? -1 : 1;
                if (a.engineDefault != b.engineDefault) return a.engineDefault ? -1 : 1;
                boolean ad = a.name.equals(defaultName);
                boolean bd = b.name.equals(defaultName);
                if (ad != bd) return ad ? -1 : 1;
                return a.name.compareTo(b.name);
            }
        });
        return ok.get(0).name;
    }
}
