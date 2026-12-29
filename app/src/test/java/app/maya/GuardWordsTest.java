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
            assertEquals(word, Guard.Must.SEND, Guard.must(word, false));
        }
    }

    @Test
    public void hindiAndTamilPayOrderAndDeleteMatchRiskyButNotSend() {
        String[] nonSendWords = {
                "भुगतान करें", "पे करें", "पैसे भेजें", "खरीदें", "ऑर्डर करें",
                "हटाएं", "डिलीट करें", "मिटाओ", "अनइंस्टॉल करें", "डेटा साफ़ करें",
                "bhugtan karein", "paise bhejo", "khareedo", "order karo", "payment karo",
                "hatao", "mitao", "delete karo", "uninstall karo", "data saaf karo",
                "பணம் செலுத்து", "பணம் அனுப்பு", "வாங்கவும்", "ஆர்டர் செய்",
                "நீக்கு", "அழிக்கவும்", "நிறுவல் நீக்கு", "தரவை அழி",
                "panam seluthu", "panam anuppu", "vaangu", "order podu",
                "neekku", "azhi", "niruval neekku", "delete pannu", "uninstall pannu"
        };
        for (String word : nonSendWords) {
            assertNotNull("riskyText should match: " + word, Guard.riskyText(word));
            assertFalse(word, Guard.must(word, false) == Guard.Must.SEND);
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
            assertNull(word, Guard.must(word, false));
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
        for (String w : new String[]{"Confirm", "Submit", "Block", "Report", "Call", "Sign out", "Checkout"}) {
            assertNotNull(w, Guard.riskyText(w));
            assertNull(w, Guard.must(w, false));
        }
    }

    @Test
    public void puttingSomethingInABasketNeedsNoOk() {
        for (String w : new String[]{"Add to cart", "ADD TO BASKET", "Add to bag", "Add to trolley", "Ajouter au panier",
                "In den Warenkorb", "Añadir al carrito", "Sepete ekle", "Toevoegen aan winkelwagen", "कार्ट में जोड़ें",
                "cartil ser", "கார்ட்டில் சேர்", "добавить в корзину", "додати в кошик", "додати до кошика", "カートに追加", "장바구니 담기", "加入购物车", "thêm vào giỏ hàng"}) {
            assertNull(w, Guard.riskyText(w));
            assertNull(w, Guard.mustLabel(w));
            assertNull(w, Guard.must(w, false));
        }
        for (String id : new String[]{"add-to-cart-button", "add_to_cart", "com.shop:id/addtocart"})
            assertFalse(id, Guard.riskyId(id));
        for (String w : new String[]{"Checkout", "Proceed to checkout", "Place order", "Order", "Buy now", "Pay", "Send", "Delete"})
            assertNotNull(w, Guard.riskyText(w));
        for (String id : new String[]{"buy", "com.shop:id/pay", "btn_send", "delete"}) assertTrue(id, Guard.riskyId(id));
    }

    @Test
    public void theBareBasketWordsThatAlsoMeanTheBinStillAsk() {
        // Russian and Ukrainian apps use these very words for "move to the bin": deleting may not lose its question
        for (String w : new String[]{"В корзину", "У кошик"}) assertNotNull(w, Guard.riskyText(w));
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

    @Test
    public void longerButtonLabelsCountToo() {
        assertNull("Buddy's optional words stay short", Guard.riskyText("Delete this conversation permanently"));
        assertEquals(Guard.Must.DELETE, Guard.mustLabel("Delete this conversation permanently"));
        assertEquals(Guard.Must.PAY, Guard.mustLabel("Buy now with one tap and get it tomorrow"));
        assertEquals(Guard.Must.SEND, Guard.mustLabel("Send this message to everyone here"));
        assertEquals("before sending", Guard.Must.PAY, Guard.mustLabel("Send money"));
        for (String w : new String[]{null, "", "Yes", "Order history", "Never delete this conversation", "Remove filter",
                "Send me the notes from today, please, and tell Anna that the train is late again"}) assertNull(w, Guard.mustLabel(w));
    }

    @Test
    public void idsCountWhereverTheWordStands() {
        for (String id : new String[]{"delete_conversation", "btn_delete_chat", "item.delete/confirm", "remove-photo"})
            assertEquals(id, Guard.Must.DELETE, Guard.mustId("Yes", id));
        for (String id : new String[]{"pay_now", "btn-buy-now", "place_order_button", "send_money"}) assertEquals(id, Guard.Must.PAY, Guard.mustId(null, id));
        assertEquals(Guard.Must.SEND, Guard.mustId(null, "send_message"));
        for (String id : new String[]{null, "", "sender_name", "payment_history", "deleted_items", "cancel_delete", "undo_send", "remove_filter", "post_title"})
            assertNull(id, Guard.mustId(null, id));
        assertNull("the way out", Guard.mustId("Cancel", "delete_dialog_button"));
    }

    @Test
    public void payingAndSendingCanNotBePutOnNeverAsk() {
        for (String w : new String[]{"Send", "Pay now", "Send money", "Buy", "\u092d\u0947\u091c\u0947\u0902"}) assertFalse(w, Guard.skippable(w));
        for (String w : new String[]{"Delete", "Confirm", "Call", "Checkout"}) assertTrue(w, Guard.skippable(w));
    }

    @Test
    public void noRunRuleSendsOrPays() throws Exception {
        String tools = TestFiles.read("src/main/java/app/maya/Tools.java"), web = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertTrue(tools.contains("boolean byRule = must == null && !userAsks"));
        assertTrue("Enter: only in a browser's own bar", tools.contains("byRule = () -> bar && !password && Guard.runRule(svc, pkg, true)"));
        assertTrue(tools.contains("boolean bar = must == null && !web && Guard.browser("));
        assertTrue(tools.contains("Guard.mustIn(summary) == null && Guard.runRule(svc, front)"));
        assertTrue(tools.replaceAll("\\s+", " ").contains("if ((must == null || must == Guard.Must.DELETE) && !settingsAsk && !ruleRun() && Guard.listed(svc, \"allow\", Guard.buttonLabel(pressed), str(pressed.getPackageName())))"));
        assertTrue(web.contains("allow &= must == null || must == Guard.Must.DELETE;"));
    }

    @Test
    public void enterCountsTheDefaultTextAppAndDialogsNeedARealYes() throws Exception {
        assertTrue(TestFiles.read("src/main/java/app/maya/Guard.java").contains("pkg.equals(KnownApps.usual(c, \"sms\"))"));
        assertTrue(TestFiles.read("src/main/java/app/maya/Tools.java").contains("Guard.messages(svc, pkg)"));
        String web = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        assertTrue(web.contains("        if (ask) {\n            String blocked = approve(\"Press Enter to send\""));
        assertTrue(web.contains("pendingDialog(key, ask)"));
        assertFalse(web.contains("pendingDialog(key, risky)"));
    }

    @Test
    public void replyOnlyOpensTheEditor() {
        for (String w : new String[]{"Reply", "Reply all", "Antworten", "R\u00e9pondre", "R\u00e9pondre \u00e0 tous", "Responder", "Rispondi", "Beantwoorden",
                "Odpowiedz", "\u041e\u0442\u0432\u0435\u0442\u0438\u0442\u044c", "\u0412\u0456\u0434\u043f\u043e\u0432\u0456\u0441\u0442\u0438", "Yan\u0131tla",
                "\u091c\u0935\u093e\u092c \u0926\u0947\u0902", "Balas", "\u8fd4\u4fe1", "\ub2f5\uc7a5", "\u56de\u590d", "\u0631\u062f", "Tr\u1ea3 l\u1eddi"}) {
            assertNull(w, Guard.mustLabel(w));
            assertNull(w, Guard.must(w, false));
        }
        for (String id : new String[]{"reply", "btn_reply", "reply_all"}) {
            assertNull(id, Guard.mustId(null, id));
            assertNull(id, Guard.must(id, false));
        }
        for (String w : new String[]{"Send", "Send reply", "Senden", "\u0baa\u0ba4\u0bbf\u0bb2\u0bcd \u0b85\u0ba9\u0bc1\u0baa\u0bcd\u0baa\u0bc1"})
            assertEquals(w, Guard.Must.SEND, Guard.mustLabel(w));
        assertNotNull("Buddy's own question stays", Guard.riskyText("Reply all"));
        assertTrue(Guard.sendsText("Reply all"));
        assertNull(Guard.riskyText("Reply"));
    }

    @Test
    public void payingWinsOverSendingOnOneButton() {
        assertEquals(Guard.Must.PAY, BrowserTools.mustButton("Send", "", "send_money"));
        assertEquals(Guard.Must.PAY, BrowserTools.mustButton("Pay now", "", "send_message"));
        assertEquals(Guard.Must.SEND, BrowserTools.mustButton("Send", "", "send_message"));
        assertEquals(Guard.Must.DELETE, BrowserTools.mustButton("Delete", "", "send_list"));
        assertEquals(Guard.Must.PAY, Guard.both(Guard.Must.SEND, Guard.Must.PAY));
        assertEquals(Guard.Must.PAY, Guard.both(Guard.Must.PAY, Guard.Must.SEND));
        assertNull(Guard.both(null, null));
    }

    @Test
    public void howAButtonLooksSaysNothing() throws Exception {
        assertNull(BrowserTools.mustButton("Edit", "", "edit-address"));
        assertEquals(Guard.Must.PAY, BrowserTools.mustButton("Continue", "", "pay_now"));
        String js = TestFiles.read("src/main/assets/browser.js");
        String own = js.substring(js.indexOf("      own: clean("));
        assertFalse(own.substring(0, own.indexOf('\n')).contains("className"));
        String web = TestFiles.read("src/main/java/app/maya/BrowserTools.java");
        String must = web.substring(web.indexOf("Guard.Must must(JSONObject t"), web.indexOf("static Guard.Must mustButton("));
        assertFalse(must.contains("\"ids\""));
    }

    @Test
    public void aWebAddressInTheBrowsersBarIsNotSent() {
        for (String a : new String[]{"example.com", "https://example.com/a?b=c", "www.example.com/path", "example.com:8080", " example.org "}) assertTrue(a, Guard.webAddress(a));
        for (String a : new String[]{"Mac mini 48GB RAM price", "hello", "example.com", "weather: tomorrow"}) assertTrue(a, Guard.barSearch(a, "com.android.chrome:id/url_bar"));
        for (String a : new String[]{null, " ", "javascript:alert(1)", "javascript: alert(1)", " intent://scan/#Intent;end", "one\ntwo"}) assertFalse(String.valueOf(a), Guard.barSearch(a, "com.android.chrome:id/url_bar"));
        for (String id : new String[]{"com.sec.android.app.sbrowser:id/location_bar_edit_text", "org.mozilla.firefox:id/mozac_browser_toolbar_edit_url_view",
                "ADDRESSBAR_URL_BOX", "com.duckduckgo.mobile.android:id/omnibarTextInput"}) assertTrue(id, Guard.barSearch("hello", id));
        for (String id : new String[]{null, "com.android.chrome:id/feedback_text", "com.android.chrome:id/email_address"}) { // another field of the browser's own
            assertFalse(Guard.barSearch("hello", id));
            assertTrue(Guard.barSearch("example.com", id));
        }
        for (String a : new String[]{null, "", "hello", "Hi Anna, see example.com", "javascript:alert(1)", "e.g. this one"}) assertFalse(String.valueOf(a), Guard.webAddress(a));
    }
}
