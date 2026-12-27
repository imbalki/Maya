package app.maya;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The words Guard asks about, in several languages, and which of the three rules (delete, pay, send) each belongs to. */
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

    private static void all(Guard.Must kind, String... words) {
        for (String w : words) {
            assertNotNull("risky: " + w, Guard.riskyText(w));
            assertEquals(w, kind, Guard.must(w, false));
        }
    }

    @Test
    public void theThreeRulesInEveryLanguage() {
        all(Guard.Must.DELETE, "Delete", "Delete all", "Uninstall", "Move to trash", "Supprimer", "L\u00f6schen", "Eliminar",
                "\u0939\u091f\u093e\u090f\u0902", "\u0ba8\u0bc0\u0b95\u0bcd\u0b95\u0bc1", "delete karo");
        all(Guard.Must.PAY, "Pay", "Pay now", "Buy now", "Place order", "Place your order", "Send money", "Slide to pay", "Payer", "Kaufen",
                "\u092d\u0941\u0917\u0924\u093e\u0928 \u0915\u0930\u0947\u0902", "\u0baa\u0ba3\u0bae\u0bcd \u0b9a\u0bc6\u0bb2\u0bc1\u0ba4\u0bcd\u0ba4\u0bc1", "order karo");
        all(Guard.Must.SEND, "Send", "Envoyer", "Senden", "\u092d\u0947\u091c\u0947\u0902", "\u0b85\u0ba9\u0bc1\u0baa\u0bcd\u0baa\u0bc1", "bhejo");
        assertEquals("in a money app Send pays", Guard.Must.PAY, Guard.must("Send", true));
    }

    @Test
    public void otherRiskyWordsAreBuddysOwn() {
        for (String w : new String[]{"Confirm", "Submit", "Block", "Report", "Call", "Sign out", "Add to cart"}) {
            assertNotNull(w, Guard.riskyText(w));
            assertNull(w, Guard.must(w, false));
        }
    }

    @Test
    public void wordsThatOnlyLookLikeThem() {
        for (String w : new String[]{"Order history", "Payments made easy", "Sender", "Deleted scenes", "Payday", "Search", "Home"})
            assertNull(w, Guard.must(w, false));
        assertNull(Guard.must(null, true));
    }

    @Test
    public void aButtonKnownOnlyByItsId() {
        assertEquals(Guard.Must.PAY, Guard.must("pay-button", false));
        assertEquals(Guard.Must.DELETE, Guard.must("btn_delete", false));
        assertEquals(Guard.Must.SEND, Guard.must("send_button", false));
    }

    @Test
    public void theAgentsQuestionCoversWhatItNames() {
        assertEquals(Guard.Must.PAY, Guard.mustIn("Pay 20 for the ticket and delete the draft"));
        assertEquals(Guard.Must.DELETE, Guard.mustIn("Delete the note Groceries"));
        assertEquals(Guard.Must.SEND, Guard.mustIn("Send \"hi\" to Anna"));
        assertNull(Guard.mustIn("Turn on Bluetooth"));
        assertEquals(MayaCards.Action.PAYMENT, Guard.cardKind(Guard.Must.PAY));
        assertEquals(MayaCards.Action.DELETE, Guard.cardKind(Guard.Must.DELETE));
        assertEquals(MayaCards.Action.MESSAGE, Guard.cardKind(Guard.Must.SEND));
        assertEquals(MayaCards.Action.UNCLEAR, Guard.cardKind(null));
    }

    @Test
    public void anOkForOneThingNeverPaysOrDeletes() {
        Guard.approved("Send \"hi\" to Anna");
        assertFalse(Guard.takeApproval(Guard.Must.PAY, false, null, true));
        Guard.approved("Turn on Bluetooth");
        assertFalse(Guard.takeApproval(Guard.Must.DELETE, false, null, true));
        Guard.approved("Delete the note Groceries");
        assertTrue(Guard.takeApproval(Guard.Must.DELETE, false, null, true));
        assertFalse("used up", Guard.takeApproval(Guard.Must.DELETE, false, null, true));
    }

    private static final java.util.List<String> NONE = java.util.Collections.emptyList();
    private static final java.util.List<String> PAD = java.util.Arrays.asList("1", "2 ABC", "3, DEF", "4", "5", "6", "7", "8", "9", "0 +", "00", "+");

    @Test
    public void aKeyThatErasesTypedCharactersIsNotDeleting() {
        for (String w : new String[]{"Delete", "delete", "Delete digit", "Erase", "Remove", "L\u00f6schen", "\u0939\u091f\u093e\u090f\u0902", "timer setup delete"})
            assertTrue(w, Guard.erasesTyping(w, null, PAD, false));
        for (String id : new String[]{"com.example:id/backspace", "com.example:id/keypad_btn_delete", "com.example:id/clear_text", "com.example:id/search_close_btn"})
            assertTrue(id, Guard.erasesTyping("Delete", id, NONE, false));
        java.util.List<String> letters = java.util.Arrays.asList("qwertyuiop".split(""));
        assertTrue("a keyboard", Guard.erasesTyping("Delete", null, letters, true));
        assertFalse("letters in an app", Guard.erasesTyping("Delete", null, letters, false));
        for (String w : new String[]{"Backspace", "Clear"}) assertNull(w, Guard.riskyText(w));
    }

    @Test
    public void deletingWhatThePersonHasStillAsks() {
        for (String w : new String[]{"Delete contact", "Delete call", "Delete alarm", "Delete timer", "Delete note", "Delete photo", "Delete file", "Delete all",
                "Delete search history", "Uninstall", "Factory reset", "Clear data", "contact delete"}) {
            assertFalse(w, Guard.erasesTyping(w, null, PAD, false));
            assertFalse(w, Guard.erasesTyping(w, "com.example:id/clear_text", PAD, false));
        }
        assertFalse("an alarm's, a call's", Guard.erasesTyping("Delete", "com.example:id/delete", NONE, false));
        assertFalse(Guard.erasesTyping("Delete", "com.example:id/clear_search_history", NONE, false));
        java.util.List<String> month = new java.util.ArrayList<>();
        for (int i = 1; i <= 31; i++) month.add(String.valueOf(i));
        assertFalse("beside a calendar", Guard.erasesTyping("Delete", null, month, false));
        assertEquals(Guard.Must.DELETE, Guard.must("Delete", false));
    }

    @Test
    public void removingAFilterIsNotDeleting() {
        for (String w : new String[]{"Remove filter", "Remove all filters"}) assertNull(w, Guard.riskyText(w));
        for (String w : new String[]{"Remove", "Remove filter preset", "Remove photo"}) assertEquals(w, Guard.Must.DELETE, Guard.must(w, false));
    }
}
