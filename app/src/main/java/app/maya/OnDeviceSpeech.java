package app.maya;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionSupport;
import android.speech.RecognitionSupportCallback;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which languages the phone's on-device recogniser has installed: asked ahead of time and kept, so a tap never waits
 * for the answer. Maya downloads none.
 */
final class OnDeviceSpeech {
    private static final String PREFS = "on_device_speech", INSTALLED = "installed";

    private OnDeviceSpeech() {
    }

    /** Asks again (app start, a language chosen); the answer replaces the kept one when it comes. */
    static void refresh(Context c) {
        if (c == null || android.os.Build.VERSION.SDK_INT < 33) return;
        final Context app = c.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> ask(app));
    }

    @android.annotation.TargetApi(33)
    private static void ask(final Context app) {
        final SpeechRecognizer probe;
        try {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(app)) return;
            probe = SpeechRecognizer.createOnDeviceSpeechRecognizer(app);
        } catch (Exception e) {
            return;
        }
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Prefs.voiceLang(app));
            probe.checkRecognitionSupport(i, new Handler(Looper.getMainLooper())::post, new RecognitionSupportCallback() {
                @Override
                public void onSupportResult(RecognitionSupport support) {
                    app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                            .putStringSet(INSTALLED, new HashSet<>(support.getInstalledOnDeviceLanguages())).apply();
                    destroy(probe);
                }

                @Override
                public void onError(int error) {
                    destroy(probe);
                }
            });
        } catch (Exception e) {
            destroy(probe);
        }
    }

    private static void destroy(SpeechRecognizer r) {
        try {
            r.destroy();
        } catch (Exception ignored) {
        }
    }

    /** Whether a listening in these languages can use it (on the kept answer). */
    static boolean usable(Context c, String lang, List<String> langs) {
        if (android.os.Build.VERSION.SDK_INT < 33) return false;
        try {
            return choose(android.os.Build.VERSION.SDK_INT, SpeechRecognizer.isOnDeviceRecognitionAvailable(c),
                    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(INSTALLED, null), lang, langs);
        } catch (Exception e) {
            return false;
        }
    }

    /** Android 13+, the recogniser there, and the language (in mixed mode: every one of them) installed. */
    static boolean choose(int sdk, boolean available, Collection<String> installed, String lang, List<String> langs) {
        if (sdk < 33 || !available || installed == null || installed.isEmpty()) return false;
        Set<String> have = new HashSet<>();
        for (String tag : installed) if (tag != null) have.add(plain(tag));
        if (!has(have, lang)) return false;
        if (langs != null) for (String l : langs) if (!has(have, l)) return false;
        return true;
    }

    private static boolean has(Set<String> have, String tag) {
        if (tag == null || tag.trim().isEmpty()) return false;
        String t = plain(tag);
        int dash = t.indexOf('-');
        return have.contains(t) || (dash > 0 && have.contains(t.substring(0, dash)));
    }

    private static String plain(String tag) {
        return tag.trim().replace('_', '-').toLowerCase(Locale.ROOT);
    }
}
