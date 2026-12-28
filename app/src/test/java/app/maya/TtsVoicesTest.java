package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Phone TTS engine and voice choice: skip the private engine, rank installed offline voices deterministically. */
public class TtsVoicesTest {
    private static TtsVoices.Voice v(String name, String lang, String country, int quality) {
        return new TtsVoices.Voice(name, lang, country, quality, false, false, false);
    }

    @Test
    public void privateSamsungEngineIsSkippedAndGoogleIsUsed() {
        assertFalse(TtsVoices.bindableEngine("com.samsung.SMT"));
        assertFalse(TtsVoices.bindableEngine(""));
        assertFalse(TtsVoices.bindableEngine(null));
        assertTrue(TtsVoices.bindableEngine("com.google.android.tts"));
        assertEquals("com.google.android.tts", TtsVoices.pickEngine("com.samsung.SMT", "com.samsung.SMT",
                Arrays.asList("com.samsung.SMT", "com.google.android.tts")));
        assertEquals("com.google.android.tts", TtsVoices.pickEngine("", "com.samsung.SMT",
                Arrays.asList("com.samsung.SMT", "com.google.android.tts")));
        assertEquals("com.example.tts", TtsVoices.pickEngine("com.example.tts", "com.samsung.SMT",
                Arrays.asList("com.example.tts")));
        assertEquals("a.tts", TtsVoices.pickEngine("", "", Arrays.asList("b.tts", "com.samsung.SMT", "a.tts")));
        assertNull(TtsVoices.pickEngine("", "com.samsung.SMT", Collections.singletonList("com.samsung.SMT")));
    }

    @Test
    public void highestQualityInstalledOfflineVoiceWinsThenCountryThenDefaultThenName() {
        TtsVoices.Voice low = v("low", "en", "US", 1);
        TtsVoices.Voice highUs = v("high-us", "en", "US", 4);
        TtsVoices.Voice highGb = v("high-gb", "en", "GB", 4);
        TtsVoices.Voice highIn = v("high-in", "en", "IN", 4);
        TtsVoices.Voice network = new TtsVoices.Voice("net", "en", "IN", 5, true, false, true);
        TtsVoices.Voice missing = new TtsVoices.Voice("missing", "en", "IN", 5, false, true, true);
        List<TtsVoices.Voice> all = Arrays.asList(low, highUs, highGb, highIn, network, missing);

        assertEquals("highest quality, then the person's country", "high-in",
                TtsVoices.pickVoice(all, "en", "IN", null, "high-us"));
        assertEquals("country then engine default", "high-us",
                TtsVoices.pickVoice(Arrays.asList(low, highUs, highGb), "en", "CA", null, "high-us"));
        assertEquals("no country or default match: same name order every time", "high-a",
                TtsVoices.pickVoice(Arrays.asList(v("high-z", "en", "US", 4), v("high-a", "en", "GB", 4)), "en", "IN", null, "none"));
        assertEquals("a person's chosen voice always wins", "low",
                TtsVoices.pickVoice(all, "en", "IN", "low", "high-us"));
        assertNull("no installed offline voice for the language", TtsVoices.pickVoice(all, "fr", "FR", null, "x"));
        assertNull(TtsVoices.pickVoice(Collections.<TtsVoices.Voice>emptyList(), "en", "IN", null, "x"));
    }

    @Test
    public void voiceCodeUsesBindableEnginesAndInstalledOfflineRanking() throws Exception {
        String voice = TestFiles.read("src/main/java/app/maya/Voice.java");
        assertTrue(voice.contains("TtsVoices.bindableEngine(pkg)"));
        assertTrue(voice.contains("TtsVoices.pickEngine(pinned, systemEngine(c), enginePackages(c))"));
        assertTrue(voice.contains("TtsVoices.pickVoice(facts, language, country, explicit, defName)"));
        assertTrue(voice.contains("KEY_FEATURE_NOT_INSTALLED"));
        assertTrue(voice.contains("isNetworkConnectionRequired()"));
    }
}
