package app.maya;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class OnDeviceSpeechTest {

    private static final List<String> EN = Collections.singletonList("en-IN");

    private static boolean choose(int sdk, boolean available, List<String> installed, String lang, List<String> langs) {
        return OnDeviceSpeech.choose(sdk, available, installed, lang, langs);
    }

    @Test
    public void usedWhereTheLanguageIsInstalled() {
        assertTrue(choose(33, true, EN, "en-IN", EN));
        assertTrue(choose(36, true, Collections.singletonList("en_in"), "en-IN", null));
    }

    @Test
    public void notForALanguageThatIsNot() {
        assertFalse(choose(36, true, EN, "ta-IN", null));
        assertFalse(choose(36, true, EN, "en-US", null));
        assertFalse(choose(36, true, null, "en-IN", null));
    }

    @Test
    public void mixedNeedsEveryLanguage() {
        List<String> mixed = Arrays.asList("hi-IN", "en-IN");
        assertFalse(choose(36, true, EN, "hi-IN", mixed));
        assertTrue(choose(36, true, mixed, "hi-IN", mixed));
    }

    @Test
    public void notBelowAndroid13OrWithoutTheRecogniser() {
        assertFalse(choose(32, true, EN, "en-IN", EN));
        assertFalse(choose(36, false, EN, "en-IN", EN));
    }
}
