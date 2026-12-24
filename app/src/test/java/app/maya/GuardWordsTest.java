package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** S1: Hindi and Tamil safety words (native script + Latin transliteration) and money-app name detection. */
public class GuardWordsTest {
    @Test
    public void hindiAndTamilSendWordsMatchRiskyAndSends() {
        String[] sendWords = {
                "भेजें", "भेजो", "सेंड करें", "मैसेज भेजें",
                "bhejo", "bhejein", "bhej do", "send karo", "message bhejo", "msg bhejo",
                "அனுப்பு", "அனுப்பவும்", "அனுப்புங்கள்", "செய்தி அனுப்பு",
                "anuppu", "anuppavum", "anuppungal", "send pannu", "msg anuppu", "mail anuppu"
        };
        for (String word : sendWords) {
            assertNotNull("riskyText should match: " + word, Guard.riskyText(word));
            assertTrue("sendsText should match: " + word, Guard.sendsText(word));
        }
    }

    @Test
    public void hindiAndTamilPayOrderAndDeleteMatchRiskyButNotSend() {
        String[] nonSendWords = {
                "भुगतान करें", "पे करें", "पैसे भेजें", "खरीदें", "ऑर्डर करें", "कार्ट में जोड़ें",
                "हटाएं", "डिलीट करें", "मिटाओ", "अनइंस्टॉल करें", "डेटा साफ़ करें",
                "bhugtan karein", "paise bhejo", "khareedo", "order karo", "payment karo",
                "hatao", "mitao", "delete karo", "uninstall karo", "data saaf karo",
                "பணம் செலுத்து", "பணம் அனுப்பு", "வாங்கவும்", "ஆர்டர் செய்", "கார்ட்டில் சேர்",
                "நீக்கு", "அழிக்கவும்", "நிறுவல் நீக்கு", "தரவை அழி",
                "panam seluthu", "panam anuppu", "vaangu", "order podu", "cartil ser",
                "neekku", "azhi", "niruval neekku", "delete pannu", "uninstall pannu"
        };
        for (String word : nonSendWords) {
            assertNotNull("riskyText should match: " + word, Guard.riskyText(word));
            assertFalse("sendsText must NOT match non-send: " + word, Guard.sendsText(word));
        }
    }

    @Test
    public void ordinaryWordsDoNotMatchGuard() {
        String[] ordinary = {
                "vanakkam", "namaste", "settings", "search", "back", "next", "profile",
                "vanguard", "azhagiya", "saaf weather", "messages", "chats", "home"
        };
        for (String word : ordinary) {
            assertNull("riskyText must NOT match ordinary word: " + word, Guard.riskyText(word));
            assertFalse("sendsText must NOT match ordinary word: " + word, Guard.sendsText(word));
        }
    }

    @Test
    public void moneyAppNameDetectsSensitiveAppsAndLeavesOrdinaryAppsAlone() {
        assertTrue(Guard.moneyAppName("com.phonepe.app", "PhonePe"));
        assertTrue(Guard.moneyAppName("in.org.npci.upiapp", "BHIM"));
        assertTrue(Guard.moneyAppName("com.google.android.apps.nbu.paisa.user", "Google Pay"));
        assertTrue(Guard.moneyAppName("com.example.unknown", "My Bank"));
        assertTrue(Guard.moneyAppName(null, null));
        assertFalse(Guard.moneyAppName("com.google.android.keep", "Keep Notes"));
        assertFalse(Guard.moneyAppName("com.whatsapp", "WhatsApp"));
        assertFalse(Guard.moneyAppName("com.android.settings", "Settings"));
    }
}
