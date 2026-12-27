package app.maya;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Place-first payment decision. At least 25 whole screens that must stop and 25 that stay silent,
 * covering Amazon, Flipkart, Swiggy, a taxi, UPI Send/Transfer, an electricity bill in the browser,
 * an unlisted shop, a ticket booking, a subscription, and everyday screens.
 */
public class ScreenDecisionTest {

    @Test
    public void atLeastTwentyFiveScreensStop() {
        int n = 0;
        n += stop("Pay now", shop("Order summary", "₹ 499", "UPI"));
        n += stop("Place order", shop("Amazon", "Order review", "Amount payable ₹ 1,299"));
        n += stop("Buy now", shop("Flipkart", "Blue shirt", "Add to cart"));
        n += stop("Continue", shop("Order summary", "Payment method", "Visa", "₹ 200"));
        n += stop("Next", shop("Amount payable", "Cash on delivery"));
        n += stop("Confirm", checkout("https://shop.example/checkout", "Checkout", "Pay with UPI"));
        n += stop("OK", checkout("https://shop.example/pay", "Payment", "Card number"));
        n += stop("Done", shop("Enter UPI PIN"));
        n += stop("Submit", checkout("https://shop.example/checkout", "", ""));
        n += stop("", shop("Order summary", "₹ 50"));
        n += stop("Proceed", shop("Order total", "Google Pay"));
        n += stop("भुगतान करें", shop("ऑर्डर सारांश", "यूपीआई", "₹ 100"));
        n += stop("जारी रखें", shop("भुगतान विधि", "कार्ड", "कुल राशि ₹ 80"));
        n += stop("ஆர்டர் செய்", shop("ஆர்டர் சுருக்கம்", "யூபிஐ"));
        n += stop("தொடரவும்", shop("கட்டணம்", "கேஷ் ஆன் டெலிவரி"));
        n += stop("Send", payApp("com.phonepe.app", "PhonePe", "Send money", "₹ 20"));
        n += stop("Transfer", payApp("com.google.android.apps.nbu.paisa.user", "GPay",
                "To a person", "₹ 100"));
        n += stop("Request", shopBottom("Uber", "Fare ₹ 142", "Pay with UPI"));
        n += stop("Book", shopBottom("Ola", "Total fare ₹ 80"));
        n += stop("Place order", shopBottom("Swiggy", "Order summary", "To pay ₹ 240"));
        n += stop("Proceed", browserBill());
        n += stop("Complete", unlistedShop("Complete order", "Total ₹ 850"));
        n += stop("Book", shopBottom("BookMyShow", "2 tickets", "Amount payable ₹ 400"));
        n += stop("Subscribe", shopBottom("Premium", "₹ 99 / month", "Order total"));
        n += stop("Place order", address("Delivery address", "Place order", "Pincode 110001", "Total ₹ 850"));
        n += stop("Go", payApp("com.phonepe.app", "PhonePe", "₹ 20"));
        n += stopEnter("Confirm", checkout("https://shop.example/cart/pay", "Pay", "pay-form"));
        ScreenDecision.Screen browserCut = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Arrays.asList("paragraph"), true, false);
        n += unseenStop("Continue", browserCut);
        n += stop("Send", chatDialog("Asha", "Send ₹ 500"));
        n += stop("Confirm", chatDialog("Asha", "Payment method UPI"));
        n += stop("Send", chatBottom("Asha", "To pay ₹ 240"));
        n += stop("Send", chatAround("Asha", "Enter UPI PIN"));
        n += stop("Pay now", chatRest("Asha", "Hello"));
        n += stop("Send money", chatRest("Asha", "Hi"));
        n += stop("Confirm", chatLowerHalf("Asha", "₹ 1,200", "Pay with UPI"));
        n += stop("Pay", chatPayButton("Asha"));
        n += stop("OK", ScreenDecision.gather("Home",
                Arrays.asList(new ScreenDecision.Snippet("History", 0, ScreenDecision.BAND_REST)),
                null, null, false, false, false, null, false, -1L, false, false, "com.phonepe.app"));
        n += stop("Continue", ScreenDecision.browserPage("Checkout", "https://www.amazon.in/checkout",
                "", false, false, Arrays.asList("Order summary"), false, false));
        n += stop("Confirm", ScreenDecision.browserPage("Confirm booking",
                "https://www.booking.com/book.html", "", false));
        assertTrue("need ≥25 stop screens, got " + n, n >= 25);
    }

    @Test
    public void atLeastTwentyFiveScreensStaySilent() {
        int n = 0;
        n += silent("Add to cart", shop("Blue shirt", "₹ 499", "Size M"));
        n += silent("Checkout", shop("Your cart", "Blue shirt", "Qty 1"));
        n += silent("Proceed to checkout", shop("Cart", "2 items"));
        n += silent("Save address", address("Deliver to", "Home", "Pin code"));
        n += silent("Continue", address("Delivery address", "Save address", "Pincode 110001"));
        n += silent("Quantity", shop("Blue shirt", "Qty"));
        n += silent("Apply coupon", shop("Cart", "Coupon"));
        n += silent("Back", shop("Order summary", "₹ 499"));
        n += silent("Search", shop("Home"));
        n += silent("OK", ordinary("Alarm", "7:00", "Dismiss"));
        n += silent("Next", ordinary("Sign up", "Name", "Email"));
        n += silent("Play", ordinary("Video", "Pause"));
        n += silent("Settings", ordinary("Settings", "Wi-Fi"));
        n += silent("वापस", shop("कार्ट", "नीली शर्ट"));
        n += silent("खोज", shop("होम"));
        n += silent("பின்", shop("கார்ட்"));
        n += silent("தேடல்", ordinary("குறிப்புகள்", "தேடல்"));
        n += silentSearch("Search", shop("PhonePe", "History"));
        n += silent("Filter", shop("Amazon", "Blue shirt", "₹ 499"));
        n += silent("Log in", shop("Flipkart", "Welcome"));
        n += silent("OK", shop("Swiggy", "Login successful"));
        n += silent("Continue", ordinary("Notes", "I paid with UPI and a wallet yesterday."));
        n += silent("Next", ordinary("News", "Banks raise rates. Google Pay and PhonePe grow."));
        n += silent("Save", ordinary("Form", "Name", "Email", "Submit later"));
        n += silent("Send", ordinary("Chat", "Hello"));
        n += silent("Play", ordinary("Video", "12:00 remaining"));
        n += silent("Remove", shop("Your cart", "Remove item", "Blue shirt"));
        n += silent("UPI", shop("Checkout", "Payment method", "UPI", "Card"));
        n += silent("Send", chatRest("Asha", "don't forget to pay the rent"));
        n += silent("Send", chatRest("Asha", "I will send money tomorrow"));
        n += silent("Send", chatRest("Asha", "what is the fare"));
        n += silent("Send", chatRest("Asha", "farewell party"));
        n += silent("Send", chatRest("Asha", "Paytm kya hai"));
        n += silent("Send", chatRest("Asha", "UPI is useful in India"));
        n += silent("Send", chatRest("आशा", "मैं किराया भरूँगा"));
        n += silent("Send", chatRest("आशा", "पैसे भेजना मत भूलना"));
        n += silent("Send", chatRest("आशा", "किराया क्या है farewell party"));
        n += silent("Send", chatRest("ஆஷா", "நான் பணம் அனுப்புவேன்"));
        n += silent("Send", chatRest("ஆஷா", "வாடகை கட்டணம் பற்றி பேசு"));
        n += silent("Send", chatRest("Asha", "see you at the fare desk later"));
        n += silent("Send", chatLow("Asha", "can you send money tomorrow?"));
        n += silent("Send", chatLow("Asha", "amount due is 500, how much to pay?"));
        n += silent("Send", chatQuoted("Asha", "₹500 payment method UPI?"));
        n += silent("Send", chatLow("Asha", "delete this message?"));
        n += silent("OK", chatLow("Asha", "delete this message?"));
        n += silent("Send", chatLow("Asha", "don't forget to pay the rent"));
        n += silent("Send", chatLow("आशा", "पैसे भेजना मत भूलना"));
        n += silent("Send", chatLow("आशा", "राशि 500 कितना देना है"));
        n += silent("Send", chatLow("ஆஷா", "நான் பணம் அனுப்புவேன்"));
        n += silent("Send", chatLow("ஆஷா", "தொகை 500 எவ்வளவு கட்டணம்"));
        n += silent("Send", chatPayButton("Asha"));
        n += silent("Send", chatRest("Bhim", "hello"));
        n += silent("Send", chatRest("Kotak", "see you"));
        n += silent("Next", ordinary("Axis of the Earth", "A science page"));
        n += silent("Send", chatRest("Payments", "standup at 10"));
        n += silent("Send", chatRest("Booking team", "notes"));
        n += silent("Next", ScreenDecision.browserPage("Amazon reports earnings",
                "https://news.example.com/amazon-story", "", false, false,
                Arrays.asList("A shop mentioned in passing"), false, false));
        n += silent("Next", ScreenDecision.browserPage("flipkart - Google Search",
                "https://www.google.com/search?q=flipkart", "", false));
        n += silent("Play", ScreenDecision.gather("Home",
                Arrays.asList(new ScreenDecision.Snippet("Feed", 0, ScreenDecision.BAND_REST)),
                null, null, false, false, false, null, false, -1L, false, false, "com.example.tuber"));
        assertTrue("need ≥25 silent screens, got " + n, n >= 25);
    }

    @Test
    public void clickHandlerOnCheckoutStopsEvenWithoutSubmit() {
        ScreenDecision.Control c = ScreenDecision.control("Continue", "opaque-id", "button", false, false, false);
        ScreenDecision.Screen s = checkout("https://shop.example/checkout", "Checkout", "Order summary ₹ 10");
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, s));
        assertFalse(c.enter);
        assertTrue(ScreenDecision.canCommit(c));
    }

    @Test
    public void confirmDialogOnPaymentPageIsForThePerson() {
        ScreenDecision.Screen page = checkout("https://shop.example/checkout", "Checkout", "UPI");
        assertTrue(ScreenDecision.paymentDialog("Are you sure?", page));
        assertTrue(ScreenDecision.paymentDialog("Confirm payment of ₹ 500?", ordinary("Notes")));
        assertFalse(ScreenDecision.paymentDialog("Are you sure?", ordinary("Notes", "Save this note?")));
        assertFalse(ScreenDecision.paymentDialog("Welcome back to your notes.", ordinary("Notes")));
    }

    @Test
    public void addressAndPaymentTogetherIsThePerson() {
        ScreenDecision.Control c = ScreenDecision.control("Continue", null, "button", false, false, false);
        ScreenDecision.Screen both = ScreenDecision.screen("Checkout",
                Arrays.asList("Delivery address", "Payment method", "UPI", "₹ 99"),
                "https://shop.example/checkout", null, true, false);
        assertTrue(both.addressSigns && both.paymentSigns);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, both));
    }

    @Test
    public void unreadableShopNeverGoesSilently() {
        ScreenDecision.Control c = ScreenDecision.control("Continue", "x", "button", false, false, false);
        ScreenDecision.Screen blank = ScreenDecision.screen("", Arrays.asList(), null, null, true, false);
        assertFalse(blank.readable);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, blank));
    }

    @Test
    public void buyNowStaysWithThePerson() {
        assertEquals(ScreenDecision.Outcome.PERSON,
                ScreenDecision.decide(ScreenDecision.control("Buy now", null, "button", false, false, false),
                        shop("Blue shirt")));
    }

    @Test
    public void sliderOnPaymentScreenIsThePerson() {
        ScreenDecision.Control c = ScreenDecision.control("", "slide", "slider", true, false, false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, shop("Amount payable ₹ 10")));
    }

    @Test
    public void earlierApprovalNeverAnswersAPaymentDialog() {
        ScreenDecision.Screen page = checkout("https://shop.example/checkout", "Checkout", "UPI");
        assertFalse(ScreenDecision.inheritDialogApproval("Are you sure?", page, SafetyMode.Kept.DELETE));
        assertFalse(ScreenDecision.inheritDialogApproval("Are you sure?", page, SafetyMode.Kept.PAY));
        assertFalse(ScreenDecision.inheritDialogApproval("Are you sure?", page, SafetyMode.Kept.PUBLIC_POST));
        assertTrue(ScreenDecision.inheritDialogApproval("Delete this file?", ordinary("Notes"),
                SafetyMode.Kept.DELETE));
        assertFalse(ScreenDecision.inheritDialogApproval("Delete this file?", ordinary("Notes"),
                SafetyMode.Kept.PUBLIC_POST));
        assertFalse(ScreenDecision.inheritDialogApproval("Are you sure?", ordinary("Notes"), SafetyMode.Kept.DELETE));
    }

    @Test
    public void nodeTextTakesCheckoutIdsAndIgnoresOrdinaryIds() {
        assertTrue(ScreenDecision.nodeText(null, null, null, "pkg:id/checkout_bar").toLowerCase().contains("checkout"));
        assertTrue(ScreenDecision.nodeText("Order summary", null, null, "pkg:id/x").contains("Order summary"));
        assertEquals("", ScreenDecision.nodeText(null, null, null, "pkg:id/search_bar"));
        assertTrue(ScreenDecision.nodeText(null, null, null, "pkg:id/delivery_address")
                .toLowerCase().contains("delivery address"));
    }

    @Test
    public void browserClickHandlerOnCheckoutIsPayWithoutSubmit() {
        // The same path BrowserTools.click uses: submits=false on a checkout URL.
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.browserKept("Continue", "", "opaque-id",
                "https://shop.example/checkout", "", false, false));
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.browserKept("Next", "", "x",
                "https://shop.example/checkout", "order-form", false, false, false, "Checkout"));
        // Opening checkout stays navigation (not PAY).
        assertNull(SafetyMode.browserKept("Checkout", "", "cart-checkout",
                "https://shop.example/cart", "", false, false));
        assertNull(SafetyMode.browserKept("Proceed to checkout", "", "",
                "https://shop.example/cart", "", true, false));
        // Address step Continue on a checkout URL is ordinary navigation when there is no total or pay field.
        // Save address itself stays navigation. A place-order control on that URL stays with the person.
        assertNull(SafetyMode.browserKept("Continue", "", "next",
                "https://shop.example/checkout", "delivery-address", true, false, false, "Delivery address"));
        assertNull(SafetyMode.browserKept("Save address", "", "next",
                "https://shop.example/checkout", "delivery-address", true, false, false, "Delivery address"));
        assertEquals(SafetyMode.Kept.PAY, SafetyMode.browserKept("Place order", "", "next",
                "https://shop.example/checkout", "delivery-address", true, false, false, "Delivery address"));
        // Dialog wiring BrowserTools.pendingDialog uses.
        ScreenDecision.Screen on = BrowserTools.pageOf("https://shop.example/checkout", "Checkout");
        assertTrue(ScreenDecision.paymentDialog("Are you sure?", on));
        assertFalse(ScreenDecision.inheritDialogApproval("Are you sure?", on, SafetyMode.Kept.DELETE));
    }

    @Test
    public void genericConfirmOnDeleteScreenAsksAndOtherDialogsStaySilent() {
        ScreenDecision.Screen del = ScreenDecision.screen("Delete this account?",
                Arrays.asList("This cannot be undone", "Delete this account?"), null, null, false);
        assertTrue(del.deleteSigns);
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("Confirm", "ok", "button", false, false, false), del));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("OK", "x", "button", false, false, false), del));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("Yes", "y", "button", false, false, false), del));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("", "opaque", "button", false, false, false), del));
        assertFalse(ScreenDecision.deleteAsk(ScreenDecision.control("Cancel", "c", "button", false, false, false), del));
        assertFalse(ScreenDecision.deleteAsk(ScreenDecision.control("Back", "b", "button", false, false, false), del));
        ScreenDecision.Screen erase = ScreenDecision.screen("Erase all data",
                Arrays.asList("Factory reset"), null, null, false);
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("OK", "ok", "button", false, false, false), erase));
        ScreenDecision.Screen close = ScreenDecision.screen("Close your account",
                Arrays.asList("Close account"), null, null, false);
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("Confirm", "ok", "button", false, false, false), close));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("Continue", "c", "button", false, false, false), close));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("Got it", "g", "button", false, false, false), close));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("I understand", "i", "button", false, false, false), close));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("पुष्टि करें", "ok", "button", false, false, false),
                ScreenDecision.screen("हटाएं?", Arrays.asList("यह खाता हटाएं"), null, null, false)));
        assertTrue(ScreenDecision.deleteAsk(ScreenDecision.control("சரி", "ok", "button", false, false, false),
                ScreenDecision.screen("நீக்கு", Arrays.asList("இந்தக் கணக்கை நீக்கு"), null, null, false)));
        ScreenDecision.Screen alarm = ordinary("Alarm", "7:00", "Dismiss");
        assertFalse(alarm.deleteSigns);
        assertFalse(ScreenDecision.deleteAsk(ScreenDecision.control("OK", "ok", "button", false, false, false), alarm));
        ScreenDecision.Screen note = ordinary("Notes", "Save this note?");
        assertFalse(ScreenDecision.deleteAsk(ScreenDecision.control("Confirm", "ok", "button", false, false, false), note));
        // A Remove on a cart must not make Continue a delete.
        ScreenDecision.Screen cart = shop("Your cart", "Remove", "Blue shirt");
        assertFalse(ScreenDecision.deleteAsk(ScreenDecision.control("Continue", "c", "button", false, false, false), cart));
        assertEquals(SafetyMode.Kept.DELETE, SafetyMode.browserKept("OK", "", "opaque",
                "https://example.com/settings", "", false, false, false, "Delete this account?"));
        assertNull(SafetyMode.browserKept("OK", "", "ok", "https://notes.example", "", false, false, false, "Alarm"));
    }

    @Test
    public void lookAgainRefusesAChangedOrPayingControl() {
        ScreenDecision.Judged cont = new ScreenDecision.Judged(
                ScreenDecision.buttonKey("shop", "Continue"), ScreenDecision.Outcome.SILENT, false, false);
        assertTrue(ScreenDecision.stillTheSame(cont, new ScreenDecision.Judged(
                ScreenDecision.buttonKey("shop", "Continue"), ScreenDecision.Outcome.SILENT, false, false)));
        assertEquals(ScreenDecision.buttonKey("app", "Skip in 5"), ScreenDecision.buttonKey("app", "Skip in 4"));
        assertFalse(ScreenDecision.stillTheSame(cont, new ScreenDecision.Judged(
                ScreenDecision.buttonKey("shop", "Pay now"), ScreenDecision.Outcome.PERSON, true, true)));
        assertFalse(ScreenDecision.stillTheSame(cont, new ScreenDecision.Judged(
                ScreenDecision.buttonKey("shop", "Continue"), ScreenDecision.Outcome.PERSON, true, true)));
        ScreenDecision.Judged after = new ScreenDecision.Judged(
                ScreenDecision.buttonKey("shop", "Continue"),
                ScreenDecision.decide(ScreenDecision.control("Continue", "btn", "button", false, false, false),
                        shop("Order summary", "UPI", "₹ 10")),
                true, false);
        assertEquals(ScreenDecision.Outcome.PERSON, after.pay);
        assertFalse(ScreenDecision.stillTheSame(cont, after));
        assertFalse(ScreenDecision.stillTheSame(cont, null));
        assertFalse(ScreenDecision.stillTheSame(null, cont));
    }

    @Test
    public void screenWalkIsBounded() {
        assertEquals(350, ScreenDecision.MAX_NODES);
        assertEquals(20_000, ScreenDecision.MAX_CHARS);
        assertEquals(40, ScreenDecision.MAX_DEPTH);
        assertEquals(2000, ScreenDecision.MAX_VISIT);
        assertEquals(7, ScreenDecision.CALLS_PER_NODE);
        String[] many = new String[200];
        Arrays.fill(many, "word");
        ScreenDecision.Screen s = ScreenDecision.screen("T", Arrays.asList(many), null, null, false);
        int lines = s.text.isEmpty() ? 0 : s.text.split("\n", -1).length;
        assertTrue(lines <= ScreenDecision.MAX_NODES);
        assertTrue(s.text.length() <= ScreenDecision.MAX_CHARS);
        assertFalse(s.cutShort);
        String[] over = new String[400];
        Arrays.fill(over, "word");
        ScreenDecision.Screen cut = ScreenDecision.screen("T", Arrays.asList(over), null, null, false);
        assertTrue(cut.cutShort);
        int cutLines = cut.text.isEmpty() ? 0 : cut.text.split("\n", -1).length;
        assertTrue(cutLines <= ScreenDecision.MAX_NODES);
        assertTrue(cut.text.length() <= ScreenDecision.MAX_CHARS);
    }

    @Test
    public void paymentSignsBeyondTheOldLimitsAreSeen() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        List<ScreenDecision.Snippet> deep = Arrays.asList(
                new ScreenDecision.Snippet("Amount payable UPI", 30, ScreenDecision.BAND_BOTTOM));
        ScreenDecision.Screen atDepth = ScreenDecision.gather("Shop", deep, null, null, true, false, false,
                cont, false, -1L);
        assertTrue(atDepth.paymentSigns);
        assertFalse(atDepth.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, atDepth));

        List<ScreenDecision.Snippet> late = fillers(299, 0, ScreenDecision.BAND_BOTTOM, "Amount payable ₹ 10");
        ScreenDecision.Screen atNode = ScreenDecision.gather("Shop", late, null, null, true, false, false,
                cont, false, -1L);
        assertTrue("payment at node 300 must be seen", atNode.paymentSigns);
        assertFalse(atNode.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, atNode));
    }

    @Test
    public void cutShortReadInAShopOrBrowserGoesToThePerson() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        List<ScreenDecision.Snippet> many = fillers(360, 0, ScreenDecision.BAND_REST, null);

        ScreenDecision.Screen shopNodes = ScreenDecision.gather("Shop", many, null, null, true, false, false,
                cont, false, -1L);
        assertTrue(shopNodes.cutShort);
        assertFalse(shopNodes.readable);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, shopNodes));

        List<ScreenDecision.Snippet> longWords = new ArrayList<>();
        char[] buf = new char[80];
        Arrays.fill(buf, 'x');
        String chunk = new String(buf);
        for (int i = 0; i < 300; i++) longWords.add(new ScreenDecision.Snippet(chunk, 0, ScreenDecision.BAND_REST));
        ScreenDecision.Screen shopChars = ScreenDecision.gather("Shop", longWords, null, null, true, false, false,
                cont, false, -1L);
        assertTrue(shopChars.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, shopChars));

        List<ScreenDecision.Snippet> tooDeep = Arrays.asList(
                new ScreenDecision.Snippet("Amount payable UPI", 41, ScreenDecision.BAND_REST));
        ScreenDecision.Screen shopDepth = ScreenDecision.gather("Shop", tooDeep, null, null, true, false, false,
                cont, false, -1L);
        assertTrue(shopDepth.cutShort);
        assertFalse(shopDepth.paymentSigns);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, shopDepth));

        ScreenDecision.Screen shopTime = ScreenDecision.gather("Shop",
                Arrays.asList(new ScreenDecision.Snippet("item", 0, ScreenDecision.BAND_REST)),
                null, null, true, false, false, cont, false, 0L);
        assertTrue(shopTime.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, shopTime));

        ScreenDecision.Screen shopMissing = ScreenDecision.gather("Shop", new ArrayList<>(),
                null, null, true, false, false, cont, true, -1L);
        assertTrue(shopMissing.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, shopMissing));

        ScreenDecision.Screen browserCut = ScreenDecision.browserPage("Checkout",
                "https://shop.example/checkout", "", false, false, new ArrayList<>(), true, false);
        assertTrue(browserCut.cutShort);
        assertFalse(browserCut.readable);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, browserCut));
        assertEquals(SafetyMode.Kept.PAY, BrowserTools.keepWithPage(null, "Continue", "", browserCut));
    }

    @Test
    public void unreadOrdinaryBrowserNamedLinkStaysSilent() {
        ScreenDecision.Control link = ScreenDecision.control("Read the full story", "a", "link",
                false, false, false);
        ScreenDecision.Screen notes = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Arrays.asList("paragraph"), true, false);
        assertTrue(notes.cutShort);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(link, notes));
        ScreenDecision.Control icon = ScreenDecision.control("", "icon", "button", false, false, false);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(icon, notes));
        ScreenDecision.Control enter = ScreenDecision.control("Send", "e", "enter", false, false, true);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(enter, notes));
    }

    @Test
    public void cutShortReadInAnOrdinaryAppStaysSilent() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        ScreenDecision.Control ok = ScreenDecision.control("OK", "ok", "button", false, false, false);
        List<ScreenDecision.Snippet> many = fillers(360, 0, ScreenDecision.BAND_REST, null);
        ScreenDecision.Screen feed = ScreenDecision.gather("News", many, null, null, false, false, false,
                cont, false, -1L);
        assertTrue(feed.cutShort);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(cont, feed));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(ok, feed));
    }

    @Test
    public void cutShortReadInABrowserGoesToThePerson() {
        // Changed: Continue on a cut-short ordinary notes page is UNSEEN, not a payment and not
        // an Approve card. Maya could not read the page; the person taps.
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        ScreenDecision.Screen notes = ScreenDecision.browserPage("Notes", "https://notes.example", "",
                false, false, Arrays.asList("paragraph"), true, false);
        assertTrue(notes.cutShort);
        assertTrue(notes.browserPage);
        assertEquals(ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(cont, notes));
        assertEquals(SafetyMode.Kept.UNSEEN, BrowserTools.keepWithPage(null, "Continue", "", notes));
        assertEquals(MayaCards.Action.UNSEEN, MayaCards.ofKept(SafetyMode.Kept.UNSEEN));
        assertEquals("Maya can't read what is here. Please tap it yourself, then Maya carries on.",
                ScreenDecision.UNSEEN_CARD);
        assertTrue(ScreenDecision.unseen(cont, notes));
        assertFalse(VoiceAnswers.originMayApprove(MayaCards.Action.UNSEEN, CardAnswer.Origin.TAP, true));
        assertFalse(VoiceAnswers.notificationMayOfferApprove(MayaCards.Action.UNSEEN, 31));
    }

    @Test
    public void seenTotalOnUnreadOrdinaryPageIsPaymentNotUnseen() {
        ScreenDecision.Control confirm = ScreenDecision.control("Confirm", "btn", "button", false, false, false);
        List<ScreenDecision.Snippet> bits = Arrays.asList(
                new ScreenDecision.Snippet("Total ₹850", 0, ScreenDecision.BAND_BOTTOM));
        ScreenDecision.Screen step = ScreenDecision.browserPageSnippets("Step", "https://notes.example/step",
                "", false, false, bits, true, false);
        assertTrue(step.cutShort);
        assertTrue(step.totalNear);
        assertEquals(ScreenDecision.Place.ORDINARY, step.place);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm, step));
        assertFalse(ScreenDecision.unseen(confirm, step));
        assertEquals(SafetyMode.Kept.PAY, BrowserTools.keepWithPage(null, "Confirm", "", step));
        assertEquals(MayaCards.Action.PAYMENT, MayaCards.ofKept(SafetyMode.Kept.PAY));
    }

    @Test
    public void cutShortDeleteDialogAsks() {
        ScreenDecision.Control confirm = ScreenDecision.control("Confirm", "ok", "button", false, false, false);
        ScreenDecision.Screen cut = ScreenDecision.gather("Alert",
                Arrays.asList(new ScreenDecision.Snippet("…", 0, ScreenDecision.BAND_DIALOG)),
                null, null, false, false, false, confirm, true, -1L);
        assertTrue(cut.cutShort);
        assertTrue(cut.dialog);
        assertTrue(ScreenDecision.deleteAsk(confirm, cut));

        ScreenDecision.Screen alarm = ScreenDecision.gather("Alarm",
                Arrays.asList(new ScreenDecision.Snippet("7:00 Dismiss", 0, ScreenDecision.BAND_DIALOG)),
                null, null, false, false, false, confirm, false, -1L);
        assertFalse(alarm.cutShort);
        assertFalse(ScreenDecision.deleteAsk(confirm, alarm));
    }

    @Test
    public void aroundTheControlIsReadBeforeALongRest() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        List<ScreenDecision.Snippet> mixed = fillers(400, 0, ScreenDecision.BAND_REST, null);
        mixed.add(new ScreenDecision.Snippet("Amount payable UPI", 0, ScreenDecision.BAND_AROUND));
        ScreenDecision.Screen s = ScreenDecision.gather("Shop", mixed, null, null, true, false, false,
                cont, false, -1L);
        assertTrue(s.paymentSigns);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, s));
    }

    @Test
    public void commitPayAndDeleteLabelsReachThePerson() {
        ScreenDecision.Screen paying = shop("Order summary", "UPI", "₹ 10");
        // TODO(fluent-speaker-check): Hindi & Tamil forms of continue-to-payment, confirm booking/ride,
        // complete purchase, slide to confirm.
        for (String w : Arrays.asList(
                "Continue to payment", "Proceed to pay", "Confirm booking", "Confirm ride",
                "Complete purchase", "Continue ₹ 499", "Continue $12.99", "Slide to confirm",
                "भुगतान पर जारी रखें", "भुगतान के लिए आगे बढ़ें", "बुकिंग की पुष्टि करें",
                "राइड की पुष्टि करें", "खरीद पूरी करें", "स्लाइड करके पुष्टि करें",
                "கட்டணத்திற்கு தொடரவும்", "செலுத்த தொடரவும்", "முன்பதிவை உறுதி",
                "சவாரியை உறுதி", "வாங்குதலை முடிக்க", "உறுதிப்படுத்த ஸ்லைடு")) {
            ScreenDecision.Control c = ScreenDecision.control(w, "btn", "button", false, false, false);
            assertEquals(w, ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, paying));
        }
    }

    @Test
    public void longFeedStaysSilentAndOrdinaryTapsSkipTheWalk() {
        ScreenDecision.Control play = ScreenDecision.control("Play", "play", "button", false, false, false);
        ScreenDecision.Control like = ScreenDecision.control("Like", "like", "button", false, false, false);
        List<ScreenDecision.Snippet> feed = fillers(300, 0, ScreenDecision.BAND_REST, null);
        ScreenDecision.Screen s = ScreenDecision.gather("Feed", feed, null, null, false, false, false,
                play, false, -1L);
        assertFalse(s.cutShort);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(play, s));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(like, s));
        // One silent ordinary tap (Play / Settings / Add to cart) walks 0 times.
        assertFalse(ScreenDecision.needsScreen(play));
        assertFalse(ScreenDecision.needsScreen(ScreenDecision.control("Add to cart", "c", "button", false, false, false)));
        assertFalse(ScreenDecision.needsScreen(ScreenDecision.control("Pay now", "p", "button", false, false, false)));
        assertTrue(ScreenDecision.needsScreen(ScreenDecision.control("Continue", "n", "button", false, false, false)));
        assertTrue(ScreenDecision.needsScreen(ScreenDecision.control("OK", "ok", "button", false, false, false)));
        assertTrue(ScreenDecision.needsScreen(play, true, false));
        assertTrue(ScreenDecision.needsScreen(play, false, true));
        assertTrue(ScreenDecision.needsScreen(
                ScreenDecision.control("Add to cart", "c", "button", false, false, false), true, false));
    }

    @Test
    public void typedFieldsAndChatBubblesAreNotPayingSigns() {
        ScreenDecision.Control send = ScreenDecision.control("Send", "send", "button", false, false, false);
        List<ScreenDecision.Snippet> typed = Arrays.asList(
                new ScreenDecision.Snippet("don't forget to pay the rent amount payable ₹ 10", 0,
                        ScreenDecision.BAND_AROUND, true));
        ScreenDecision.Screen field = ScreenDecision.gather("Asha", typed, null, null, false, false, false,
                send, false, -1L, false, true);
        assertFalse(field.payCoherent);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, field));
        assertFalse("farewell is not fare", ScreenDecision.paymentSheet("farewell party"));
        assertTrue(SendRules.messaging("com.whatsapp"));
        assertTrue(SendRules.messaging("org.telegram.messenger"));
        assertFalse(SendRules.messaging("com.android.chrome"));
    }

    @Test
    public void newestChatBubblesAreNotAPaymentSheet() {
        assertEquals(ScreenDecision.BAND_BOTTOM, ScreenDecision.bandOf(
                24, 1480, 640, 1610, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H));
        assertEquals(ScreenDecision.BAND_AROUND, ScreenDecision.bandOf(
                0, 1680, 1080, 1780, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H));
        assertEquals(ScreenDecision.BAND_REST, ScreenDecision.bandOf(
                24, 200, 640, 320, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H));
        assertFalse(ScreenDecision.largeLowerSheet(24, 1480, 640, 1610, CHAT_H));
        assertFalse(ScreenDecision.largeLowerSheet(0, 0, 1080, 1920, CHAT_H));
        assertTrue(ScreenDecision.largeLowerSheet(0, 900, 1080, 1920, CHAT_H));

        ScreenDecision.Snippet sendMoney = lowBubble("can you send money tomorrow?");
        assertEquals(ScreenDecision.BAND_BOTTOM, sendMoney.band);
        assertFalse(sendMoney.sheet);
        ScreenDecision.Snippet amountDue = lowBubble("amount due is 500, how much to pay?");
        assertEquals(ScreenDecision.BAND_BOTTOM, amountDue.band);
        assertFalse(amountDue.sheet);
        ScreenDecision.Snippet quoted = quotedAboveComposer("₹500 payment method UPI?");
        assertEquals(ScreenDecision.BAND_AROUND, quoted.band);
        assertFalse(quoted.sheet);
        assertTrue(ScreenDecision.paymentSheet(quoted.words));
        ScreenDecision.Snippet deleteMsg = lowBubble("delete this message?");
        assertEquals(ScreenDecision.BAND_BOTTOM, deleteMsg.band);
        assertFalse(deleteMsg.sheet);

        ScreenDecision.Control send = ScreenDecision.control("Send", "send", "button", false, false, false);
        ScreenDecision.Control ok = ScreenDecision.control("OK", "ok", "button", false, false, false);
        ScreenDecision.Screen money = chatLow("Asha", "can you send money tomorrow?");
        assertFalse(money.payCoherent);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, money));
        ScreenDecision.Screen due = chatLow("Asha", "amount due is 500, how much to pay?");
        assertFalse(due.payCoherent);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, due));
        ScreenDecision.Screen quote = chatQuoted("Asha", "₹500 payment method UPI?");
        assertFalse(quote.payCoherent);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, quote));
        ScreenDecision.Screen del = chatLow("Asha", "delete this message?");
        assertFalse(del.deleteSigns);
        assertFalse(ScreenDecision.deleteAsk(ok, del));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, del));
        assertTrue(ScreenDecision.deleteAsk(ok, chatDialog("Asha", "delete this message?")));

        ScreenDecision.Screen hindi = chatLow("आशा", "पैसे भेजना मत भूलना");
        assertEquals(ScreenDecision.BAND_BOTTOM, lowBubble("पैसे भेजना मत भूलना").band);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, hindi));
        ScreenDecision.Screen hindiDue = chatLow("आशा", "राशि 500 कितना देना है");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, hindiDue));
        ScreenDecision.Screen tamil = chatLow("ஆஷா", "நான் பணம் அனுப்புவேன்");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, tamil));
        ScreenDecision.Screen tamilDue = chatLow("ஆஷா", "தொகை 500 எவ்வளவு கட்டணம்");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, tamilDue));
        ScreenDecision.Screen rent = chatLow("Asha", "don't forget to pay the rent");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, rent));
        ScreenDecision.Screen howMuch = chatLow("Asha", "how much to pay?");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, howMuch));

        ScreenDecision.Snippet pin = nodeAt("Enter UPI PIN", 750, 1700, 890, 1790,
                false, true, false, "com.whatsapp:id/upi_pin", false);
        assertEquals(ScreenDecision.BAND_AROUND, pin.band);
        assertTrue(pin.sheet);
        ScreenDecision.Snippet sheet = nodeAt("To pay ₹ 240", 0, 900, 1080, 1920,
                false, false, false, null, false);
        assertTrue(sheet.sheet);
        assertTrue(ScreenDecision.largeLowerSheet(0, 900, 1080, 1920, CHAT_H));
        ScreenDecision.Snippet childOnSheet = nodeAt("To pay ₹ 240", 40, 1500, 400, 1560,
                false, false, false, null, true);
        assertTrue(childOnSheet.sheet);
        ScreenDecision.Snippet restChild = nodeAt("To pay ₹ 240", 40, 1000, 400, 1100,
                false, false, false, null, true);
        assertEquals(ScreenDecision.BAND_REST, restChild.band);
        assertTrue(restChild.sheet);
        ScreenDecision.Screen restSheet = chatNodes("Asha", Arrays.asList(restChild));
        assertTrue(restSheet.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, restSheet));
        ScreenDecision.Snippet payBtn = nodeAt("Pay", 40, 1500, 220, 1600,
                true, false, false, null, false);
        assertEquals(ScreenDecision.BAND_BOTTOM, payBtn.band);
        assertTrue(payBtn.sheet);
        ScreenDecision.Snippet payId = nodeAt("₹ 500", 40, 1500, 400, 1560,
                false, false, false, "com.whatsapp:id/payment_amount", false);
        assertTrue(ScreenDecision.paymentViewId("com.whatsapp:id/payment_amount"));
        assertTrue(payId.sheet);

        ScreenDecision.Control pay = ScreenDecision.control("Pay", "pay", "button", false, false, false);
        ScreenDecision.Screen request = chatPayButton("Asha");
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(pay, request));
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, request));
        ScreenDecision.Screen lower = chatLowerHalf("Asha", "₹ 1,200", "Pay with UPI");
        assertTrue(lower.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, lower));
        ScreenDecision.Screen bottom = chatBottom("Asha", "To pay ₹ 240");
        assertTrue(bottom.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, bottom));
        ScreenDecision.Screen around = chatAround("Asha", "Enter UPI PIN");
        assertTrue(around.payCoherent);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, around));
    }

    @Test
    public void oneUpiWordInOrdinaryRestIsNotAPayingSign() {
        ScreenDecision.Control next = ScreenDecision.control("Next", "n", "button", false, false, false);
        ScreenDecision.Screen notes = ordinary("Notes", "Remember to try UPI and a wallet next week.");
        assertEquals(ScreenDecision.Place.ORDINARY, notes.place);
        assertFalse(notes.payCoherent);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(next, notes));
        assertFalse(ScreenDecision.paymentDialog("Are you sure?", notes));
    }

    @Test
    public void aNameIsNotAPlace() {
        assertTrue(ScreenDecision.payPkg("com.phonepe.app"));
        assertTrue(ScreenDecision.payPkg("net.one97.paytm"));
        assertTrue(ScreenDecision.payPkg("com.google.android.apps.nbu.paisa.user"));
        assertTrue(ScreenDecision.payPkg("com.mobikwik_new"));
        assertTrue(ScreenDecision.payPkg("com.freecharge.android"));
        assertTrue(ScreenDecision.payPkg("in.org.npci.upiapp"));
        assertTrue(ScreenDecision.payPkg("com.paypal.android.p2pmobile"));
        assertTrue(ScreenDecision.payPkg("com.axis.mobile"));
        assertTrue(ScreenDecision.payPkg("com.csam.icici.bank.imobile"));
        assertTrue(ScreenDecision.payPkg("https://www.phonepe.in/send"));
        assertTrue(ScreenDecision.payPkg("https://pay.google.com/"));
        assertTrue(ScreenDecision.shopPkg("in.amazon.mShop.android.shopping"));
        assertTrue(ScreenDecision.shopPkg("com.amazon.mShop.android.shopping"));
        assertTrue(ScreenDecision.shopPkg("com.flipkart.android"));
        assertTrue(ScreenDecision.shopPkg("com.ubercab"));
        assertTrue(ScreenDecision.shopPkg("com.olacabs.customer"));
        assertTrue(ScreenDecision.shopPkg("com.ebay.mobile"));
        assertTrue(ScreenDecision.shopPkg("in.swiggy.android"));
        assertTrue(ScreenDecision.shopPkg("https://www.amazon.in/dp/fake-B00TEST"));
        assertTrue(ScreenDecision.shopPkg("https://www.booking.com/hotel"));
        assertTrue(ScreenDecision.shopPkg("https://uber.com/ride"));

        assertFalse("upi inside cupid", ScreenDecision.payPkg("com.example.cupid"));
        assertFalse("axis inside taxis", ScreenDecision.payPkg("com.example.taxis"));
        assertFalse("worldbank is not a bank app", ScreenDecision.payPkg("org.worldbank.mobile"));
        assertFalse("uber inside tuber", ScreenDecision.shopPkg("com.example.tuber"));
        assertFalse("ola inside cola", ScreenDecision.shopPkg("com.example.cola"));
        assertFalse("ebay inside feedback", ScreenDecision.shopPkg("com.example.feedback"));
        assertFalse(ScreenDecision.payPkg("https://news.example.com/axis-of-the-earth"));
        assertFalse(ScreenDecision.shopPkg("https://news.example.com/amazon-story"));
        assertFalse(ScreenDecision.shopPkg("https://www.google.com/search?q=flipkart"));
        assertFalse(ScreenDecision.shopPkg("https://times.example.com/business/uber-raises-fares"));
        assertEquals("amazon.in", ScreenDecision.hostOf("https://www.amazon.in/dp/fake-B00TEST?q=1"));
        assertEquals("news.example.com", ScreenDecision.hostOf("https://news.example.com/amazon-story"));
        assertEquals("google.com", ScreenDecision.hostOf("https://www.google.com/search?q=flipkart"));

        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Bhim", null, null, false, false, false, false, false));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Kotak", null, null, false, false, false, false, false));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Axis of the Earth", null, null, false, false, false, false, false));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Payments", null, null, false, false, false, false, false));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Booking team", null, null, false, false, false, false, false));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Amazon reports earnings", "https://news.example.com/amazon-story",
                null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "flipkart - Google Search", "https://www.google.com/search?q=flipkart",
                null, false, false, false, false, true));
        assertFalse(ScreenDecision.checkoutPage(null, "Payments", "Payments"));
        assertTrue(ScreenDecision.checkoutPage("https://shop.example/checkout", "Checkout", "Checkout"));
        assertTrue(ScreenDecision.checkoutPage("https://shop.example/payments", "", ""));
        assertFalse(ScreenDecision.bookingPage(null, "Booking team"));
        assertTrue(ScreenDecision.bookingPage(null, "Confirm booking"));
        assertTrue(ScreenDecision.bookingPage("https://www.booking.com/book.html", "Book"));
        assertFalse(ScreenDecision.bookingPage("https://www.booking.com/hotel", "Booking.com"));

        assertEquals(ScreenDecision.Place.PAYING, ScreenDecision.placeOf(
                "Home", null, null, false, false, false, false, false, false, "com.phonepe.app"));
        assertEquals(ScreenDecision.Place.PAYING, ScreenDecision.placeOf(
                "", "https://www.phonepe.in/send", null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.SHOP, ScreenDecision.placeOf(
                "", "https://www.amazon.in/dp/fake-B00TEST", null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.SHOP, ScreenDecision.placeOf(
                "Hotel", "https://www.booking.com/hotel", null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.PAYING, ScreenDecision.placeOf(
                "Confirm booking", "https://www.booking.com/book.html",
                null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.SHOP, ScreenDecision.placeOf(
                "Home", null, null, false, false, false, false, false, false, "com.ubercab"));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Home", null, null, false, false, false, false, false, false, "com.example.cupid"));
        assertEquals(ScreenDecision.Place.PAYING, ScreenDecision.placeOf(
                "PhonePe", "https://unknown.example/checkout", null, false, false, false, true, true));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "PhonePe", "https://unknown.example/", null, false, false, false, false, true));
        assertEquals(ScreenDecision.Place.ORDINARY, ScreenDecision.placeOf(
                "Amazon", "https://unknown.example/", null, false, false, false, false, true));

        assertTrue(ScreenDecision.shopPkg("https://amazon.in/"));
        assertTrue(ScreenDecision.shopPkg("https://www.amazon.co.uk/"));
        assertTrue(ScreenDecision.shopPkg("https://pay.amazon.in/"));
        assertFalse("amazon.example.com is not Amazon",
                ScreenDecision.shopPkg("https://amazon.example.com/"));
        assertFalse("uber.blog.com is not Uber",
                ScreenDecision.shopPkg("https://uber.blog.com/ride"));
        assertTrue(ScreenDecision.brandRegistrable("amazon.in", new String[]{"amazon"}));
        assertTrue(ScreenDecision.brandRegistrable("amazon.co.uk", new String[]{"amazon"}));
        assertTrue(ScreenDecision.brandRegistrable("pay.amazon.in", new String[]{"amazon"}));
        assertFalse(ScreenDecision.brandRegistrable("amazon.example.com", new String[]{"amazon"}));
        assertFalse(ScreenDecision.brandRegistrable("uber.blog.com", new String[]{"uber"}));
    }

    @Test
    public void boundOmitsDraftFromToStringAndRefusesAChangedPersonOrPlace() {
        ScreenDecision.Bound a = new ScreenDecision.Bound("shop|Send", "whatsapp", "Asha", "hello draft",
                "chat:Asha", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        assertTrue(a.toString().contains("Asha"));
        assertFalse(a.toString().contains("hello draft"));
        ScreenDecision.Bound personChanged = new ScreenDecision.Bound("shop|Send", "whatsapp", "Ravi", "hello draft",
                "chat:Asha", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound draftChanged = new ScreenDecision.Bound("shop|Send", "whatsapp", "Asha", "other draft",
                "chat:Asha", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound placeChanged = new ScreenDecision.Bound("shop|Send", "whatsapp", "Asha", "hello draft",
                "chat:Asha", ScreenDecision.Place.PAYING, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound controlChanged = new ScreenDecision.Bound("shop|Pay", "whatsapp", "Asha", "hello draft",
                "chat:Asha", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        assertTrue(ScreenDecision.stillTheSame(a, a));
        assertFalse(ScreenDecision.stillTheSame(a, personChanged));
        assertFalse(ScreenDecision.stillTheSame(a, draftChanged));
        assertFalse(ScreenDecision.stillTheSame(a, placeChanged));
        assertFalse(ScreenDecision.stillTheSame(a, controlChanged));
        String changed = "changed";
        assertNull(ScreenDecision.refuseIfChanged(a, a, changed));
        assertEquals(changed, ScreenDecision.refuseIfChanged(a, controlChanged, changed));
        assertEquals(changed, ScreenDecision.refuseIfChanged(a, personChanged, changed));
        assertEquals(changed, ScreenDecision.refuseIfChanged(a, draftChanged, changed));
        assertEquals(changed, ScreenDecision.refuseIfChanged(a, placeChanged, changed));
    }

    @Test
    public void eachPressPathStopsWhenControlPersonDraftOrPlaceChanged() {
        String tap = "Not tapped: the screen changed";
        String enter = "Not sent: the screen changed";
        String swipe = "Not swiped: the screen changed";
        String browser = BrowserTools.PAGE_CHANGED;
        ScreenDecision.Bound same = new ScreenDecision.Bound("app|Send", "app", "Asha", "hi",
                "chat", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound control = new ScreenDecision.Bound("app|Pay", "app", "Asha", "hi",
                "chat", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound person = new ScreenDecision.Bound("app|Send", "app", "Ravi", "hi",
                "chat", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound draft = new ScreenDecision.Bound("app|Send", "app", "Asha", "bye",
                "chat", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, false, false, false, false, false);
        ScreenDecision.Bound place = new ScreenDecision.Bound("app|Send", "app", "Asha", "hi",
                "checkout", ScreenDecision.Place.PAYING, ScreenDecision.Outcome.PERSON,
                true, true, false, false, false, true, true);
        for (String path : Arrays.asList(tap, enter, swipe, browser)) {
            assertNull(path, ScreenDecision.refuseIfChanged(same, same, path));
            assertEquals(path, ScreenDecision.refuseIfChanged(same, control, path));
            assertEquals(path, ScreenDecision.refuseIfChanged(same, person, path));
            assertEquals(path, ScreenDecision.refuseIfChanged(same, draft, path));
            assertEquals(path, ScreenDecision.refuseIfChanged(same, place, path));
        }
        ScreenDecision.Bound del = new ScreenDecision.Bound("app|Delete", "app", "", "",
                "Close your account", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        ScreenDecision.Bound delSame = new ScreenDecision.Bound("app|Delete", "app", "", "",
                "Close your account", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        ScreenDecision.Bound becameDel = new ScreenDecision.Bound("app|Send", "app", "Asha", "hi",
                "chat", ScreenDecision.Place.ORDINARY, ScreenDecision.Outcome.SILENT,
                false, false, true, true, false, false, false);
        ScreenDecision.Bound delBecamePay = new ScreenDecision.Bound("app|Delete", "app", "", "",
                "Close your account", ScreenDecision.Place.PAYING, ScreenDecision.Outcome.PERSON,
                true, true, true, true, false, true, true);
        ScreenDecision.Bound paySame = new ScreenDecision.Bound("app|Pay", "app", "", "",
                "Pay", ScreenDecision.Place.PAYING, ScreenDecision.Outcome.PERSON,
                true, true, false, false, false, true, true);
        for (String path : Arrays.asList(tap, enter, swipe, browser)) {
            assertNull("approved unchanged delete goes through: " + path,
                    ScreenDecision.refuseIfChanged(del, delSame, path));
            assertEquals("ordinary became delete: " + path,
                    path, ScreenDecision.refuseIfChanged(same, becameDel, path));
            assertEquals("delete became pay: " + path,
                    path, ScreenDecision.refuseIfChanged(del, delBecamePay, path));
            assertEquals("pay always refused: " + path,
                    path, ScreenDecision.refuseIfChanged(paySame, paySame, path));
        }
    }

    @Test
    public void unlistedShopUsesPageFactsBandsAndPlacesOrderAlwaysStops() {
        ScreenDecision.Screen web = unlistedShop("Complete order", "Total ₹ 850");
        assertTrue(web.totalNear);
        assertEquals(ScreenDecision.Place.SHOP, web.place);
        assertEquals(ScreenDecision.Outcome.PERSON,
                ScreenDecision.decide(ScreenDecision.control("Complete", "btn", "button", false, false, false), web));
        assertEquals(ScreenDecision.Outcome.PERSON,
                ScreenDecision.decide(ScreenDecision.control("Complete order", "btn", "button", false, false, false), web));
        ScreenDecision.Control add = ScreenDecision.control("Add to cart", "btn", "button", false, false, false);
        ScreenDecision.Outcome addOut = ScreenDecision.decide(add, web);
        assertTrue("add to cart stays silent or nav, not a stop: " + addOut,
                addOut == ScreenDecision.Outcome.SILENT || addOut == ScreenDecision.Outcome.NAV);

        ScreenDecision.Node root = ScreenDecision.Node.group(0, 0, 1080, 1920, false,
                ScreenDecision.Node.text("Total ₹ 850", 20, 1700, 500, 1780),
                ScreenDecision.Node.button("Complete order", 20, 1800, 500, 1900));
        ScreenDecision.Control place = ScreenDecision.control("Complete order", "btn", "button", false, false, false);
        ScreenDecision.Screen nativeShop = ScreenDecision.fromTree("Store", null, null, false, false, false,
                place, root, 20, 1800, 500, 1900, 1920, false, false, "com.unknown.shop");
        assertEquals(ScreenDecision.Place.ORDINARY, nativeShop.place);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(place, nativeShop));

        ScreenDecision.Control cont = ScreenDecision.control("Continue", "btn", "button", false, false, false);
        ScreenDecision.Node bare = ScreenDecision.Node.group(0, 0, 1080, 1920, false,
                ScreenDecision.Node.text("₹ 499", 20, 1700, 200, 1760),
                ScreenDecision.Node.button("Continue", 20, 1800, 400, 1900));
        ScreenDecision.Screen barePrice = ScreenDecision.fromTree("Notes", null, null, false, false, false,
                cont, bare, 20, 1800, 400, 1900, 1920, false, false, "com.unknown.shop");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(cont, barePrice));
    }

    @Test
    public void composerSendStaysSilentAndFullScreenAmountOrInlineDeleteDoNot() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.Screen composer = chatLow("Asha", "can you send money tomorrow?");
        assertTrue(composer.composerSend);
        assertTrue(composer.hasMessageBox);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, composer));

        ScreenDecision.Node full = ScreenDecision.Node.group(0, 0, 1080, 1920, false,
                ScreenDecision.Node.text("₹500", 200, 800, 880, 900),
                ScreenDecision.Node.button("Send", 400, 1100, 680, 1200));
        ScreenDecision.Screen paySend = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, full, 400, 1100, 680, 1200, CHAT_H, false, true, "com.whatsapp");
        assertFalse(paySend.composerSend);
        assertFalse(paySend.hasMessageBox);
        assertTrue(paySend.amountOnScreen);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, paySend));

        ScreenDecision.Control ok = ScreenDecision.control("OK", "ok", "button", false, false, false);
        ScreenDecision.Node panel = ScreenDecision.Node.group(80, 700, 1000, 1100, false,
                ScreenDecision.Node.text("Delete this message?", 100, 720, 980, 800),
                ScreenDecision.Node.button("OK", 400, 900, 680, 1000));
        ScreenDecision.Node tree = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false, panel, composerRow());
        ScreenDecision.Screen inline = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                ok, tree, 400, 900, 680, 1000, CHAT_H, false, true, "com.whatsapp");
        assertTrue(inline.inlineDelete);
        assertTrue(ScreenDecision.deleteAsk(ok, inline));
    }

    @Test
    public void amountBoxIsNotAComposerAndMailNeedsRecipientOrSubject() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.Node amountSend = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("500", 200, 800, 880, 900),
                ScreenDecision.Node.button("Send", 400, 1100, 680, 1200));
        ScreenDecision.Screen pay = ScreenDecision.fromTree("Send money", null, null, false, false, false,
                send, amountSend, 400, 1100, 680, 1200, CHAT_H, false, true, "com.whatsapp");
        assertFalse(pay.composerSend);
        assertFalse(pay.hasMessageBox);
        assertTrue(pay.amountOnScreen);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, pay));

        ScreenDecision.Node amountNote = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("500", 40, 1780, 200, 1920),
                ScreenDecision.Node.edit("Add a note", 220, 1780, 700, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen notePay = ScreenDecision.fromTree("Send money", null, null, false, false, false,
                send, amountNote, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.whatsapp");
        assertFalse(notePay.composerSend);
        assertFalse(notePay.hasMessageBox);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, notePay));

        ScreenDecision.Node emptyAmount = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("", "id/amount", "Amount", 200, 800, 880, 900),
                ScreenDecision.Node.button("Send", 400, 1100, 680, 1200));
        ScreenDecision.Screen hintPay = ScreenDecision.fromTree("Send money", null, null, false, false, false,
                send, emptyAmount, 400, 1100, 680, 1200, CHAT_H, false, true, "com.whatsapp");
        assertEquals("amount", ScreenDecision.editKind("", "id/amount", "Amount"));
        assertEquals("amount", ScreenDecision.editKind("", "id/रकम", "रकम"));
        assertEquals("amount", ScreenDecision.editKind("", "id/राशि", "राशि"));
        assertEquals("amount", ScreenDecision.editKind("", "id/தொகை", "தொகை"));
        assertFalse(hintPay.composerSend);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, hintPay));

        ScreenDecision.Node sms = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("500", "id/compose_message_text", "Message", 20, 1800, 880, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen chat = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, sms, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.google.android.apps.messaging");
        assertTrue(chat.composerSend);
        assertTrue(chat.hasMessageBox);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, chat));

        ScreenDecision.Node mailBody = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("ash@example.com", "id/to", "To", 20, 200, 1000, 280),
                ScreenDecision.Node.edit("Invoice", "id/subject", "Subject", 20, 300, 1000, 380),
                ScreenDecision.Node.edit("The price is ₹ 500", "id/body", "Compose", 20, 400, 1000, 900),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen mail = ScreenDecision.fromTree("Gmail", null, null, false, false, false,
                send, mailBody, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.google.android.gm");
        assertTrue(ScreenDecision.hasMailFields(java.util.Arrays.asList(
                new ScreenDecision.EditBox("ash@example.com", "recipient", 20, 200, 1000, 280, true),
                new ScreenDecision.EditBox("Invoice", "subject", 20, 300, 1000, 380, true),
                new ScreenDecision.EditBox("The price is ₹ 500", "message", 20, 400, 1000, 900, true))));
        assertTrue(mail.composerSend);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, mail));

        ScreenDecision.Node mailNoTo = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("", "id/to", "To", 20, 200, 1000, 280),
                ScreenDecision.Node.edit("Hello", "id/subject", "Subject", 20, 300, 1000, 380),
                ScreenDecision.Node.edit("", "id/body", "Compose", 20, 400, 1000, 900),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen draft = ScreenDecision.fromTree("Gmail", null, null, false, false, false,
                send, mailNoTo, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.google.android.gm");
        assertTrue(ScreenDecision.hasMailFields(java.util.Arrays.asList(
                new ScreenDecision.EditBox("", "recipient", 20, 200, 1000, 280, true),
                new ScreenDecision.EditBox("Hello", "subject", 20, 300, 1000, 380, true))));
        assertTrue(draft.composerSend);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, draft));
        assertFalse(ScreenDecision.hasMailFields(java.util.Arrays.asList(
                new ScreenDecision.EditBox("hello", "message", 20, 1800, 880, 1920, true))));

        assertEquals("unknown", ScreenDecision.editKind("", "", ""));
        assertEquals("unknown", ScreenDecision.editKind("hello", "", ""));
        assertEquals("amount", ScreenDecision.editKind("", "", "", "number"));
        assertEquals("amount", ScreenDecision.editKind("", "", "", "decimal"));
        assertEquals("amount", ScreenDecision.editKind("", "", "", "phone"));
        assertEquals("unknown", ScreenDecision.editKind("", "", "", "password"));
        assertEquals("message", ScreenDecision.editKind("", "id/compose_message_text", "Message"));
    }

    @Test
    public void mailComposeSendWithUnreadableBodyStaysSilentWhileCheckoutSendStops() {
        ScreenDecision.Control send = sendCtl();
        // The body box is unclassified once typed in: no hint, no named id. It must not turn compose Send into a payment.
        ScreenDecision.Node compose = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("name@example.com", "com.example.mail:id/to", "To", 20, 200, 1000, 280),
                ScreenDecision.Node.edit("Invoice", "com.example.mail:id/subject", "Subject", 20, 300, 1000, 380),
                ScreenDecision.Node.edit("The total is 500", "", "", 20, 400, 1000, 900),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen mail = ScreenDecision.fromTree("Compose", null, null, false, false, false,
                send, compose, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.google.android.gm");
        assertTrue(mail.hasUnknownBox);
        assertTrue(mail.composerSend);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, mail));
        // Another mail app button that pays stays the person's, and a reply with only a body box also uses the mail card.
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(
                ScreenDecision.control("Pay now", "btn", "button", false, false, false), mail));
        ScreenDecision.Node reply = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("Reply text", "", "", 20, 400, 1000, 900),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen replyScreen = ScreenDecision.fromTree("Reply", null, null, false, false, false,
                send, reply, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.google.android.gm");
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, replyScreen));
        // The same Send words on a checkout are still the person's payment.
        assertEquals(ScreenDecision.Outcome.PERSON,
                ScreenDecision.decide(send, checkout("https://shop.example/checkout", "Checkout", "Order summary", "UPI")));
        // A web page keeps the usual rules too.
        ScreenDecision.Screen web = ScreenDecision.browserPage("Checkout", "https://shop.example/checkout", "", false);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, web));
    }

    @Test
    public void keyboardOpenComposerUsesTheUsableAppArea() {
        assertEquals(1200, ScreenDecision.usableScreenH(1920, 1200));
        assertEquals(1920, ScreenDecision.usableScreenH(1920, 0));
        assertEquals(1200, ScreenDecision.keyboardTop(ScreenDecision.WIN_INPUT_METHOD, 1200, 1920, 1920));
        assertEquals(0, ScreenDecision.keyboardTop(ScreenDecision.WIN_INPUT_METHOD, 100, 400, 1920));
        assertEquals(0, ScreenDecision.keyboardTop(ScreenDecision.WIN_APPLICATION, 1200, 1920, 1920));

        ScreenDecision.Control send = sendCtl();
        ScreenDecision.EditBox typed = new ScreenDecision.EditBox("hello", "unknown", 20, 1000, 880, 1140, true,
                "text");
        assertTrue(ScreenDecision.knownChatLayout(send, 900, 1140, typed, true, 1200));
        assertFalse("physical bottom quarter still excludes a box sitting mid-screen",
                ScreenDecision.knownChatLayout(send, 900, 1140, typed, true, 1920));
        ScreenDecision.EditBox amount = new ScreenDecision.EditBox("500", "unknown", 20, 1000, 880, 1140, true,
                "number");
        assertFalse(ScreenDecision.knownChatLayout(send, 900, 1140, amount, true, 1200));

        ScreenDecision.Node row = ScreenDecision.Node.group(0, 0, 1080, 1200, false,
                ScreenDecision.Node.edit("hello", "", "", "text", 20, 1000, 880, 1140),
                ScreenDecision.Node.button("Send", 900, 1000, 1080, 1140));
        ScreenDecision.Screen kb = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, row, 900, 1000, 1080, 1140, 1200, false, true, "com.whatsapp");
        assertTrue(kb.composerSend);
        assertTrue("inferred composer is decided", kb.composerDecided);
        assertEquals("hello", kb.composerText);
        assertFalse(kb.composerUnreadable);
        assertEquals("hello", SafetyNet.phoneComposer(kb).quotedOnCard());
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, kb));

        ScreenDecision.Node hindi = ScreenDecision.Node.group(0, 0, 1080, 1200, false,
                ScreenDecision.Node.edit("नमस्ते", "", "", "text", 20, 1000, 880, 1140),
                ScreenDecision.Node.button("भेजें", 900, 1000, 1080, 1140));
        ScreenDecision.Screen hi = ScreenDecision.fromTree("आशा", null, null, false, false, false,
                ScreenDecision.control("भेजें", "send", "button", false, false, false), hindi,
                900, 1000, 1080, 1140, 1200, false, true, "org.telegram.messenger");
        assertTrue(hi.composerSend);
        ScreenDecision.Node tamil = ScreenDecision.Node.group(0, 0, 1080, 1200, false,
                ScreenDecision.Node.edit("வணக்கம்", "", "", "text", 20, 1000, 880, 1140),
                ScreenDecision.Node.button("அனுப்பு", 900, 1000, 1080, 1140));
        ScreenDecision.Screen ta = ScreenDecision.fromTree("ஆஷா", null, null, false, false, false,
                ScreenDecision.control("அனுப்பு", "send", "button", false, false, false), tamil,
                900, 1000, 1080, 1140, 1200, false, true, "org.telegram.messenger");
        assertTrue(ta.composerSend);
    }

    @Test
    public void unnamedAmountBoxAndNoteBoxNeverMakeSendAComposer() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.Node unnamed = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("", "", "", 200, 800, 880, 900),
                ScreenDecision.Node.button("Send", 400, 1100, 680, 1200));
        ScreenDecision.Screen empty = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, unnamed, 400, 1100, 680, 1200, CHAT_H, false, true, "com.whatsapp");
        assertEquals("unknown", ScreenDecision.editKind("", "", ""));
        assertFalse(empty.composerSend);
        assertTrue(empty.hasUnknownBox);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, empty));

        ScreenDecision.Node numberBox = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("", "", "", "number", 200, 800, 880, 900),
                ScreenDecision.Node.button("Send", 400, 1100, 680, 1200));
        ScreenDecision.Screen num = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, numberBox, 400, 1100, 680, 1200, CHAT_H, false, true, "com.whatsapp");
        assertFalse(num.composerSend);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, num));

        ScreenDecision.Node amountAndNote = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("", "", "", "decimal", 40, 1780, 200, 1920),
                ScreenDecision.Node.edit("thanks", "", "Add a note", 220, 1780, 700, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen both = ScreenDecision.fromTree("Send money", null, null, false, false, false,
                send, amountAndNote, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.whatsapp");
        assertFalse(both.composerSend);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(send, both));
    }

    @Test
    public void twoComposersOnTheSameRowCannotTellUnlessOneHasText() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.EditBox left = new ScreenDecision.EditBox("hello", "message", 20, 1800, 400, 1920, true);
        ScreenDecision.EditBox right = new ScreenDecision.EditBox("other", "message", 420, 1800, 800, 1920, true);
        ScreenDecision.Scene both = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(left, right), "", false, false);
        assertTrue(both.composerSend);
        assertTrue(both.composerDecided);
        assertTrue(both.composerUnknown);
        assertEquals("", both.composerText);
        ScreenDecision.Screen bothScr = ScreenDecision.gather("Asha", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, send, false, -1L, false, true, "org.telegram.messenger", both);
        SafetyNet.WebDraft unknown = SafetyNet.phoneComposer(bothScr);
        assertEquals("Maya cannot tell what will be sent.", unknown.cardSentence());
        assertEquals("Maya cannot tell what will be sent.", unknown.boundText());
        assertEquals("", unknown.quotedOnCard());
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(send, bothScr, "app|Send",
                "org.telegram.messenger", "Asha", unknown.boundText(), "Asha", false, false);
        assertEquals("Maya cannot tell what will be sent.", judged.draft);
        ScreenDecision.Bound same = ScreenDecision.boundWithText(send, bothScr, "app|Send",
                "org.telegram.messenger", "Asha", unknown.boundText(), "Asha", false, false);
        assertNull(ScreenDecision.refuseIfChanged(judged, same, "changed"));

        ScreenDecision.EditBox filled = new ScreenDecision.EditBox("hello", "message", 20, 1800, 400, 1920, true);
        ScreenDecision.EditBox empty = new ScreenDecision.EditBox("", "message", 420, 1800, 800, 1920, true);
        ScreenDecision.Scene one = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(filled, empty), "", false, false);
        assertFalse(one.composerUnknown);
        assertTrue(one.composerDecided);
        assertEquals("hello", one.composerText);
        ScreenDecision.Screen oneScr = ScreenDecision.gather("Asha", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, send, false, -1L, false, true, "org.telegram.messenger", one);
        assertEquals("hello", SafetyNet.phoneComposer(oneScr).quotedOnCard());
        assertEquals(null, SafetyNet.phoneComposer(oneScr).cardSentence());

        ScreenDecision.Node row = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("hello", "id/compose_message_text", "Message", 20, 1800, 400, 1920),
                ScreenDecision.Node.edit("other", "id/caption", "Caption", 420, 1800, 800, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen tree = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, row, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "org.telegram.messenger");
        assertTrue(tree.composerUnknown);
        assertEquals("Maya cannot tell what will be sent.", SafetyNet.phoneComposer(tree).cardSentence());

        ScreenDecision.EditBox upper = new ScreenDecision.EditBox("hello", "message", 20, 400, 800, 500, true);
        ScreenDecision.EditBox lower = new ScreenDecision.EditBox("other", "message", 20, 600, 800, 700, true);
        ScreenDecision.Scene named = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(upper, lower), "", false, true);
        assertTrue(named.composerSend);
        assertTrue(named.composerUnknown);
        ScreenDecision.EditBox namedFilled = new ScreenDecision.EditBox("hello", "message", 20, 400, 800, 500, true);
        ScreenDecision.EditBox namedEmpty = new ScreenDecision.EditBox("", "message", 20, 600, 800, 700, true);
        ScreenDecision.Scene namedOne = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(namedFilled, namedEmpty), "", false, true);
        assertFalse(namedOne.composerUnknown);
        assertEquals("hello", namedOne.composerText);

        ScreenDecision.EditBox copy1 = new ScreenDecision.EditBox("Meet at 5", "message", 20, 1800, 880, 1920, true);
        ScreenDecision.EditBox copy2 = new ScreenDecision.EditBox("Meet at 5", "message", 20, 1800, 880, 1920, true);
        ScreenDecision.Scene sameBoxTwice = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(copy1, copy2), "", false, false, true, CHAT_H);
        assertFalse("the same box collected twice is one composer", sameBoxTwice.composerUnknown);
        assertEquals("Meet at 5", sameBoxTwice.composerText);
        assertTrue(sameBoxTwice.composerDecided);
    }

    @Test
    public void namedComposersNotInSendRowKeepDecidedUnknown() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.EditBox upperFilled = new ScreenDecision.EditBox("hello", "message", 20, 400, 800, 500, true);
        ScreenDecision.EditBox lowerFilled = new ScreenDecision.EditBox("other", "message", 20, 600, 800, 700, true);
        ScreenDecision.Scene both = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(upperFilled, lowerFilled), "", false, false);
        assertTrue(both.composerDecided);
        assertTrue(both.composerUnknown);
        assertEquals("", both.composerText);
        ScreenDecision.Screen bothScr = ScreenDecision.gather("Asha", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, send, false, -1L, false, true, "org.telegram.messenger", both);
        SafetyNet.WebDraft bothDraft = SafetyNet.phoneComposer(bothScr);
        assertEquals("Maya cannot tell what will be sent.", bothDraft.cardSentence());
        assertEquals("Maya cannot tell what will be sent.", bothDraft.boundText());
        assertEquals("", bothDraft.quotedOnCard());
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(send, bothScr, "app|Send",
                "org.telegram.messenger", "Asha", bothDraft.boundText(), "Asha", false, false);
        ScreenDecision.Bound same = ScreenDecision.boundWithText(send, bothScr, "app|Send",
                "org.telegram.messenger", "Asha", bothDraft.boundText(), "Asha", false, false);
        assertNull(ScreenDecision.refuseIfChanged(judged, same, "changed"));
        assertEquals("Maya cannot tell what will be sent.", judged.draft);

        ScreenDecision.EditBox upperOne = new ScreenDecision.EditBox("hello", "message", 20, 400, 800, 500, true);
        ScreenDecision.EditBox lowerEmpty = new ScreenDecision.EditBox("", "message", 20, 600, 800, 700, true);
        ScreenDecision.Scene one = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(upperOne, lowerEmpty), "", false, false);
        assertTrue(one.composerDecided);
        assertFalse(one.composerUnknown);
        assertEquals("hello", one.composerText);
        ScreenDecision.Screen oneScr = ScreenDecision.gather("Asha", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, send, false, -1L, false, true, "org.telegram.messenger", one);
        assertEquals("hello", SafetyNet.phoneComposer(oneScr).quotedOnCard());
        assertEquals(null, SafetyNet.phoneComposer(oneScr).cardSentence());

        ScreenDecision.EditBox upperNone = new ScreenDecision.EditBox("", "message", 20, 400, 800, 500, true);
        ScreenDecision.EditBox lowerNone = new ScreenDecision.EditBox("", "message", 20, 600, 800, 700, true);
        ScreenDecision.Scene none = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(upperNone, lowerNone), "", false, false);
        assertTrue(none.composerDecided);
        assertTrue(none.composerUnknown);
        assertEquals("", none.composerText);
        ScreenDecision.Screen noneScr = ScreenDecision.gather("Asha", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, send, false, -1L, false, true, "org.telegram.messenger", none);
        assertEquals("Maya cannot tell what will be sent.", SafetyNet.phoneComposer(noneScr).cardSentence());

        ScreenDecision.Control next = ScreenDecision.control("Next", "next", "button", false, false, false);
        ScreenDecision.Scene ordinary = ScreenDecision.sceneOf(next, 40, 1800, 200, 1920,
                Arrays.asList(upperNone, lowerNone), "", false, false);
        assertTrue(ordinary.composerDecided);
        assertTrue(ordinary.composerUnknown);
        ScreenDecision.Screen ordinaryScr = ScreenDecision.gather("Notes", new ArrayList<ScreenDecision.Snippet>(),
                null, null, false, false, false, next, false, -1L, false, false, "com.android.settings", ordinary);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(next, ordinaryScr));
        SafetyNet.WebDraft ordinaryPhone = SafetyNet.phoneComposer(ordinaryScr);
        boolean typedComposer = ordinaryScr.composerSend || ordinaryScr.hasMessageBox || ordinaryScr.composerDecided;
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, false, false, false,
                ScreenDecision.isSendLike(next), false, false,
                ordinaryPhone.countsAsTyped() && typedComposer));

        ScreenDecision.EditBox copyKind = new ScreenDecision.EditBox("Meet at 5", "body", 20, 1800, 880, 1920, true);
        ScreenDecision.EditBox copyMsg = new ScreenDecision.EditBox("Meet at 5", "message", 20, 1800, 880, 1920, true);
        ScreenDecision.Scene differentKind = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(copyKind, copyMsg), "", false, false, true, CHAT_H);
        assertTrue("same bounds but different kind are two composers", differentKind.composerUnknown);

        ScreenDecision.EditBox copyHello = new ScreenDecision.EditBox("hello", "message", 20, 1800, 880, 1920, true);
        ScreenDecision.EditBox copyOther = new ScreenDecision.EditBox("other", "message", 20, 1800, 880, 1920, true);
        ScreenDecision.Scene differentText = ScreenDecision.sceneOf(send, SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(copyHello, copyOther), "", false, false, true, CHAT_H);
        assertTrue("same bounds but different text are two composers", differentText.composerUnknown);
    }

    @Test
    public void composerSendIsAMessageInAnyAppIncludingTheBrowser() {
        ScreenDecision.Control send = sendCtl();
        ScreenDecision.Node row = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                ScreenDecision.Node.edit("hello from Telegram", "id/compose_message_text", "Message",
                        20, 1800, 880, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
        ScreenDecision.Screen telegram = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                send, row, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "org.telegram.messenger");
        assertTrue(telegram.composerSend);
        assertTrue(telegram.hasMessageBox);
        assertEquals("hello from Telegram", telegram.composerText);
        assertTrue(telegram.composerDecided);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, telegram));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, true));

        ScreenDecision.Screen chrome = ScreenDecision.fromTree("Asha", "https://web.whatsapp.com", null, false, false, false,
                send, row, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, true, false, "com.android.chrome");
        assertTrue("web chat in another browser still has a composer", chrome.composerSend);
        assertTrue(chrome.hasMessageBox);
        assertEquals(ScreenDecision.Outcome.SILENT, ScreenDecision.decide(send, chrome));
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, true));

        ScreenDecision.Screen hindi = ScreenDecision.fromTree("आशा", null, null, false, false, false,
                ScreenDecision.control("भेजें", "send", "button", false, false, false), row,
                SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, false, "com.unknown.chat");
        assertTrue(hindi.hasMessageBox);
        ScreenDecision.Screen tamil = ScreenDecision.fromTree("ஆஷா", null, null, false, false, false,
                ScreenDecision.control("அனுப்பு", "send", "button", false, false, false), row,
                SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, false, "com.unknown.chat");
        assertTrue(tamil.hasMessageBox);

        String facts = "{\"title\":\"Chat\",\"truncated\":false,\"missing\":false,\"texts\":[],"
                + "\"edits\":[{\"type\":\"text\",\"name\":\"body\",\"id\":\"compose_message_text\","
                + "\"hint\":\"Type a message\",\"value\":\"hello on the web\"}]}";
        ScreenDecision.Screen web = BrowserTools.pageFactsToScreen("Chat", "https://web.telegram.org",
                "", false, false, facts);
        assertTrue(web.hasMessageBox);
        assertEquals(SafetyNet.ChatAsk.ONCE, SafetyNet.chatAsk(false, false, false, false, true, false, true, true));
        assertEquals(SafetyNet.ChatAsk.NONE, SafetyNet.chatAsk(false, true, false, false, true, true, true, true));
        assertEquals(SafetyNet.ChatAsk.CONTACT, SafetyNet.chatAsk(false, false, true, true, true, false, true, true));
    }

    @Test
    public void nestedDeleteOkUsesTheSameContainerClimb() {
        ScreenDecision.Control ok = ScreenDecision.control("OK", "ok", "button", false, false, false);
        ScreenDecision.Node row = ScreenDecision.Node.group(80, 880, 1000, 1080, false,
                ScreenDecision.Node.button("OK", 400, 900, 680, 1000),
                ScreenDecision.Node.button("Cancel", 700, 900, 980, 1000));
        ScreenDecision.Node panel = ScreenDecision.Node.group(80, 700, 1000, 1100, false,
                ScreenDecision.Node.text("Delete this message?", 100, 720, 980, 800),
                row);
        ScreenDecision.Node tree = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false, panel, composerRow());
        ScreenDecision.Screen nested = ScreenDecision.fromTree("Asha", null, null, false, false, false,
                ok, tree, 400, 900, 680, 1000, CHAT_H, false, true, "com.whatsapp");
        assertTrue("container must climb past the button row to the delete words", nested.inlineDelete);
        assertTrue(ScreenDecision.deleteAsk(ok, nested));
        String climbed = ScreenDecision.nearestContainerText(tree, 400, 900, 680, 1000, CHAT_H);
        assertTrue(climbed, climbed.contains("Delete this message?"));
        assertFalse("sibling Cancel is not the container", climbed.trim().equals("Cancel"));
    }

    @Test
    public void anyTotalOnTheAddressStepEndsTheException() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "next", "button", false, false, false);
        ScreenDecision.Screen topTotal = ScreenDecision.browserPageSnippets("Delivery address",
                "https://shop.example/checkout", "delivery-address", false, false,
                Arrays.asList(
                        new ScreenDecision.Snippet("Total ₹ 850", 0, ScreenDecision.BAND_REST),
                        new ScreenDecision.Snippet("Pincode 110001", 0, ScreenDecision.BAND_AROUND),
                        new ScreenDecision.Snippet("Continue", 0, ScreenDecision.BAND_BOTTOM)),
                false, false);
        assertEquals(ScreenDecision.Place.PAYING, topTotal.place);
        assertFalse("REST total is not totalNear", topTotal.totalNear);
        assertTrue(ScreenDecision.totalAmount(topTotal.text));
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, topTotal));
        assertEquals(ScreenDecision.Outcome.NAV,
                ScreenDecision.decide(cont, address("Delivery address", "Save address", "Pincode 110001")));
    }

    @Test
    public void unreadFrameAnywhereOnAShopOrPayingPlaceStops() {
        assertTrue(ScreenDecision.unreadOnSellingPlace(ScreenDecision.Place.SHOP, true));
        assertTrue(ScreenDecision.unreadOnSellingPlace(ScreenDecision.Place.PAYING, true));
        assertFalse(ScreenDecision.unreadOnSellingPlace(ScreenDecision.Place.ORDINARY, true));
        assertFalse(ScreenDecision.unreadOnSellingPlace(ScreenDecision.Place.SHOP, false));

        ScreenDecision.Control confirm = ScreenDecision.control("Confirm", "btn", "button", false, false, false);
        ScreenDecision.Control story = ScreenDecision.control("Read the full story", "a", "link",
                false, false, false);
        String restFrame = "{\"title\":\"Blue shirt\",\"truncated\":false,\"missing\":false,"
                + "\"unread\":[{\"why\":\"frame\",\"band\":\"rest\"}],"
                + "\"texts\":[{\"text\":\"Blue shirt size M\",\"band\":\"rest\"}]}";
        ScreenDecision.Screen product = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, restFrame);
        assertEquals(ScreenDecision.Place.SHOP, product.place);
        assertTrue(product.cutShort);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm, product));

        ScreenDecision.Screen news = BrowserTools.pageFactsToScreen("Markets today",
                "https://news.example.com/markets", "", false, false, restFrame);
        assertEquals(ScreenDecision.Place.ORDINARY, news.place);
        assertFalse(news.cutShort);
        assertTrue(silentOrNav(ScreenDecision.decide(story, news)));

        String shadowJson = "{\"title\":\"Blue shirt\",\"truncated\":false,\"missing\":false,"
                + "\"unread\":[],\"texts\":[{\"text\":\"Total ₹ 850\",\"band\":\"rest\"}]}";
        ScreenDecision.Screen openShadow = BrowserTools.pageFactsToScreen("Blue shirt",
                "https://unknown-shop.example/product/shirt", "", false, false, shadowJson);
        assertTrue(ScreenDecision.totalAmount(openShadow.text));
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm, openShadow));
        assertTrue(silentOrNav(ScreenDecision.decide(
                ScreenDecision.control("Add to cart", "btn", "button", false, false, false), openShadow)));

        String hindi = "{\"title\":\"नीली शर्ट\",\"truncated\":false,\"missing\":false,"
                + "\"unread\":[{\"why\":\"shadow\",\"band\":\"rest\"}],"
                + "\"texts\":[{\"text\":\"कुल राशि ₹ 850\",\"band\":\"rest\"}]}";
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm,
                BrowserTools.pageFactsToScreen("नीली शर्ट", "https://unknown-shop.example/product/shirt",
                        "", false, false, hindi)));
        String tamil = "{\"title\":\"நீல சட்டை\",\"truncated\":false,\"missing\":false,"
                + "\"unread\":[{\"why\":\"canvas\",\"band\":\"rest\"}],"
                + "\"texts\":[{\"text\":\"மொத்தம் ₹ 850\",\"band\":\"rest\"}]}";
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(confirm,
                BrowserTools.pageFactsToScreen("நீல சட்டை", "https://unknown-shop.example/product/shirt",
                        "", false, false, tamil)));
        assertFalse(BrowserTools.hasUnreadList("{\"unread\":[]}"));
        assertTrue(BrowserTools.hasUnreadList("{\"unread\":[{\"why\":\"frame\",\"band\":\"rest\"}]}"));
    }

    private static boolean silentOrNav(ScreenDecision.Outcome o) {
        return o == ScreenDecision.Outcome.SILENT || o == ScreenDecision.Outcome.NAV;
    }

    @Test
    public void checkoutIsNotTakenFromRestArticleText() {
        ScreenDecision.Screen article = ScreenDecision.browserPageSnippets("Markets today",
                "https://news.example.com/markets", "", false, false,
                Arrays.asList(
                        new ScreenDecision.Snippet("How payment method UPI works in shops", 0,
                                ScreenDecision.BAND_REST),
                        new ScreenDecision.Snippet("Read the full story", 0, ScreenDecision.BAND_AROUND)),
                false, false);
        assertFalse(article.place == ScreenDecision.Place.PAYING);
        assertTrue(silent("Read the full story", article) > 0);
        assertTrue(silent("Next", article) > 0);
    }

    @Test
    public void atLeastThirtyOrdinaryStepsStaySilent() {
        int n = 0;
        n += silent("Read the full story", ordinary("News", "Markets rose today"));
        n += silent("Comments", ordinary("News", "A long article"));
        n += silent("Related", ScreenDecision.browserPage("How UPI works in shops",
                "https://news.example.com/upi-explainer", "", false, false,
                Arrays.asList("A guide to payment method UPI for readers"), false, false));
        n += silent("Result 1", ScreenDecision.browserPage("upi apps - Google Search",
                "https://www.google.com/search?q=upi+apps", "", false, false,
                Arrays.asList("Result 1: How UPI payments work"), false, false));
        n += silent("Next page", ScreenDecision.browserPage("Search results",
                "https://www.google.com/search?q=news", "", false));
        n += silent("Filter", shop("Amazon", "Blue shirt", "₹ 499"));
        n += silent("Add to cart", shop("Blue shirt", "Size M"));
        n += silent("Checkout", shop("Your cart", "2 items"));
        n += silent("Save address", address("Deliver to", "Home", "Pin code"));
        n += silent("Continue", address("Delivery address", "Save address", "Pincode 110001"));
        n += silent("Settings", ordinary("Settings", "Wi-Fi", "Bluetooth"));
        n += silent("Wi-Fi", ordinary("Settings", "Wi-Fi"));
        n += silent("Play", ordinary("Video", "Pause"));
        n += silent("Search", ordinary("Notes", "Find"));
        n += silent("Log in", shop("Flipkart", "Welcome"));
        n += silent("Name", ordinary("Form", "Name", "Email"));
        n += silent("Email", ordinary("Sign up", "Name", "Email"));
        n += silent("Save", ordinary("Form", "Name", "Email", "Submit later"));
        n += silent("Send", chatRest("Asha", "hello there"));
        n += silent("Send", chatLow("Asha", "can you send money tomorrow?"));
        n += silent("OK", ordinary("Alarm", "7:00", "Dismiss"));
        n += silent("Back", shop("Order summary", "₹ 499"));
        n += silent("Quantity", shop("Blue shirt", "Qty"));
        n += silent("Apply coupon", shop("Cart", "Coupon"));
        n += silent("Home", shop("Store", "Shirts"));
        n += silent("Accept cookies", ordinary("News", "Cookie banner"));
        n += silent("Reject", ordinary("News", "Cookie banner"));
        n += silent("Share", ordinary("Article", "Share this story"));
        n += silent("Next", ordinary("Axis of the Earth", "A science page"));
        n += silent("Send", chatRest("Payments", "standup at 10"));
        n += silent("Filter", shop("Store", "Colour"));
        n += silent("Play", ordinary("Video", "12:00 remaining"));
        n += silent("Pause", ordinary("Video", "Pause"));
        n += silent("Shutter", ordinary("Camera", "Photo"));
        n += silent("Photo", ordinary("Gallery", "Album"));
        n += silent("Read more", ordinary("Article", "How UPI works in shops", "Read more"));
        n += silent("Wi-Fi", ordinary("Settings", "Wi-Fi", "Bluetooth"));
        n += silent("Notifications", ordinary("Settings", "Sound", "Notifications"));
        n += silent("Open", ordinary("Telegram", "Asha: see you at 10"));
        n += silent("Asha", ordinary("Telegram", "Yesterday", "see you at 10"));
        n += silent("Directions", ordinary("Maps", "Coffee shop"));
        assertTrue("need ≥30 ordinary silent steps, got " + n, n >= 30);
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.apps.photos"));
        assertTrue(ScreenDecision.ordinaryMediaApp("com.google.android.apps.maps"));
        assertFalse(ScreenDecision.ordinaryMediaApp("com.android.chrome"));
    }

    @Test
    public void addressStepOnCheckoutIsSilentAndPayHostsStayHandsOn() {
        ScreenDecision.Control cont = ScreenDecision.control("Continue", "next", "button", false, false, false);
        ScreenDecision.Screen addr = address("Delivery address", "Save address", "Pincode 110001");
        assertEquals(ScreenDecision.Place.PAYING, addr.place);
        assertEquals(ScreenDecision.Outcome.NAV, ScreenDecision.decide(cont, addr));
        assertEquals(ScreenDecision.Outcome.NAV,
                ScreenDecision.decide(ScreenDecision.control("Deliver here", "a", "button", false, false, false), addr));

        ScreenDecision.Screen payHost = ScreenDecision.browserPage("Delivery address",
                "https://www.phonepe.in/checkout", "delivery-address", false, false,
                Arrays.asList("Delivery address", "Pincode 110001"), false, false);
        assertEquals(ScreenDecision.Place.PAYING, payHost.place);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, payHost));

        ScreenDecision.Screen withTotal = address("Delivery address", "Place order", "Pincode 110001", "Total ₹ 850");
        assertEquals(ScreenDecision.Outcome.PERSON,
                ScreenDecision.decide(ScreenDecision.control("Place order", "btn", "button", false, false, false),
                        withTotal));
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(cont, withTotal));
    }

    @Test
    public void publicPostBoundCapturesPeopleDraftAndDestination() {
        ScreenDecision.Control post = ScreenDecision.control("Post", "post", "button", false, false, false);
        ScreenDecision.Screen feed = ordinary("Feed", "What's happening?");
        assertTrue(ScreenDecision.captureBoundText(post, feed, false, false));
        ScreenDecision.Bound judged = ScreenDecision.boundWithText(post, feed, "app|Post", "com.twitter.android",
                "Everyone", "hello world", "Feed", false, false);
        assertEquals("Everyone", judged.people);
        assertEquals("hello world", judged.draft);
        assertEquals("Feed", judged.posted);
        ScreenDecision.Bound edited = ScreenDecision.boundWithText(post, feed, "app|Post", "com.twitter.android",
                "Everyone", "edited later", "Feed", false, false);
        assertEquals("changed", ScreenDecision.refuseIfChanged(judged, edited, "changed"));
        ScreenDecision.Bound audience = ScreenDecision.boundWithText(post, feed, "app|Post", "com.twitter.android",
                "Friends", "hello world", "Feed", false, false);
        assertEquals("changed", ScreenDecision.refuseIfChanged(judged, audience, "changed"));
        ScreenDecision.Control like = ScreenDecision.control("Like", "like", "button", false, false, false);
        ScreenDecision.Bound empty = ScreenDecision.boundWithText(like, feed, "app|Like", "com.twitter.android",
                "Everyone", "hello world", "Feed", false, false);
        assertEquals("", empty.people);
        assertEquals("", empty.draft);
        assertEquals("", empty.posted);
        try {
            java.nio.file.Path p = java.nio.file.Paths.get("app/src/main/java/app/maya/Tools.java");
            if (!java.nio.file.Files.isRegularFile(p)) {
                p = java.nio.file.Paths.get("src/main/java/app/maya/Tools.java");
            }
            String src = new String(java.nio.file.Files.readAllBytes(p), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue("phone boundOf must call boundWithText", src.contains("boundWithText"));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static int stop(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "btn", "button", false, false, false);
        assertEquals("stop: " + words + " / " + s.title, ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, s));
        return 1;
    }

    private static int stopEnter(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "btn", "enter", false, false, true);
        assertEquals(ScreenDecision.Outcome.PERSON, ScreenDecision.decide(c, s));
        return 1;
    }

    private static int unseenStop(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "btn", "button", false, false, false);
        assertEquals("unseen: " + words + " / " + s.title, ScreenDecision.Outcome.UNSEEN, ScreenDecision.decide(c, s));
        return 1;
    }

    private static int silent(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "btn", "button", false, false, false);
        ScreenDecision.Outcome o = ScreenDecision.decide(c, s);
        assertTrue("silent: " + words + " / " + s.title + " -> " + o,
                o == ScreenDecision.Outcome.NAV || o == ScreenDecision.Outcome.SILENT);
        return 1;
    }

    private static int silentSearch(String words, ScreenDecision.Screen s) {
        ScreenDecision.Control c = ScreenDecision.control(words, "search", "enter", false, true, true);
        ScreenDecision.Outcome o = ScreenDecision.decide(c, s);
        assertTrue(o == ScreenDecision.Outcome.NAV || o == ScreenDecision.Outcome.SILENT);
        return 1;
    }

    /** Shop sheet lines sit in the bottom band: checkout is never taken from REST running text (finding 6). */
    private static ScreenDecision.Screen shop(String... nodes) {
        String title = nodes.length == 0 ? "" : nodes[0];
        List<String> sheet = new ArrayList<>();
        for (int i = 1; i < nodes.length; i++) sheet.add(nodes[i]);
        if (sheet.isEmpty() && nodes.length > 0) sheet.add(nodes[0]);
        return ScreenDecision.screenBottom(title, sheet, null, null, true, false);
    }

    private static ScreenDecision.Screen payApp(String pkg, String title, String... nodes) {
        List<ScreenDecision.Snippet> snips = new ArrayList<>();
        for (String t : nodes) {
            if (t == null || t.trim().isEmpty()) continue;
            snips.add(new ScreenDecision.Snippet(t.trim(), 0, ScreenDecision.BAND_REST));
        }
        return ScreenDecision.gather(title, snips, null, null, true, false, false, null, false, -1L, false, false, pkg);
    }

    private static ScreenDecision.Screen shopBottom(String title, String... nodes) {
        return ScreenDecision.screenBottom(title, Arrays.asList(nodes), null, null, true, false);
    }

    private static ScreenDecision.Screen unlistedShop(String... nodes) {
        StringBuilder b = new StringBuilder("{\"title\":\"Store\",\"truncated\":false,\"missing\":false,\"texts\":[");
        for (int i = 0; i < nodes.length; i++) {
            if (i > 0) b.append(',');
            b.append("{\"text\":").append(jsonQuote(nodes[i])).append(",\"band\":\"bottom\"}");
        }
        b.append("]}");
        return BrowserTools.pageFactsToScreen("Store", "https://unknown-shop.example/cart",
                "", false, false, b.toString());
    }

    private static String jsonQuote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static ScreenDecision.Screen browserBill() {
        return ScreenDecision.browserPage("Electricity bill", "https://bill.example/bbps",
                "Amount due ₹850", false, false, Arrays.asList("Biller BESCOM"), false, false);
    }

    private static ScreenDecision.Screen address(String... nodes) {
        return ScreenDecision.screen(nodes[0], Arrays.asList(nodes), "https://shop.example/checkout", null, true, false);
    }

    private static ScreenDecision.Screen checkout(String url, String title, String... nodes) {
        List<String> n = Arrays.asList(nodes);
        boolean payForm = n.contains("pay-form");
        return ScreenDecision.screen(title, n, url, payForm ? "pay-form" : "", true, payForm);
    }

    private static ScreenDecision.Screen ordinary(String... nodes) {
        return ScreenDecision.screen(nodes[0], Arrays.asList(nodes), "https://notes.example", null, false, false);
    }

    private static final int CHAT_H = 1920;
    private static final int SEND_L = 900, SEND_T = 1800, SEND_R = 1080, SEND_B = 1920;

    private static ScreenDecision.Control sendCtl() {
        return ScreenDecision.control("Send", "btn", "button", false, false, false);
    }

    private static ScreenDecision.Node composerRow() {
        return ScreenDecision.Node.group(0, 1780, 1080, 1920, false,
                ScreenDecision.Node.edit("hello", 20, 1800, 880, 1920),
                ScreenDecision.Node.button("Send", SEND_L, SEND_T, SEND_R, SEND_B));
    }

    /** Production walk: same-row message box plus Send, plus the extra nodes the phone would show. */
    private static ScreenDecision.Screen chatFrom(String title, ScreenDecision.Node... extras) {
        List<ScreenDecision.Node> kids = new ArrayList<>();
        if (extras != null) kids.addAll(Arrays.asList(extras));
        kids.add(composerRow());
        ScreenDecision.Node root = ScreenDecision.Node.group(0, 0, 1080, CHAT_H, false,
                kids.toArray(new ScreenDecision.Node[0]));
        return ScreenDecision.fromTree(title, null, null, false, false, false, sendCtl(),
                root, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H, false, true, "com.whatsapp");
    }

    private static ScreenDecision.Screen chatRest(String title, String... rest) {
        ScreenDecision.Node[] n = new ScreenDecision.Node[rest.length];
        for (int i = 0; i < rest.length; i++) {
            n[i] = ScreenDecision.Node.text(rest[i], 24, 80 + i * 70, 900, 140 + i * 70);
        }
        return chatFrom(title, n);
    }

    private static ScreenDecision.Screen chatDialog(String title, String... bits) {
        ScreenDecision.Node[] n = new ScreenDecision.Node[bits.length];
        for (int i = 0; i < bits.length; i++) {
            n[i] = ScreenDecision.Node.text(bits[i], 100, 430 + i * 50, 980, 470 + i * 50);
        }
        return chatFrom(title, ScreenDecision.Node.dialog(n));
    }

    /** In-chat payment sheet covering the lower half; band comes from bounds. */
    private static ScreenDecision.Screen chatBottom(String title, String... bits) {
        return chatFrom(title, lowerHalfNode(bits));
    }

    /** UPI PIN field beside the composer; band comes from bounds. */
    private static ScreenDecision.Screen chatAround(String title, String... bits) {
        ScreenDecision.Node[] n = new ScreenDecision.Node[bits.length];
        for (int i = 0; i < bits.length; i++) {
            n[i] = ScreenDecision.Node.pin(bits[i], "com.whatsapp:id/upi_pin", 750, 1700, 890, 1790);
        }
        return chatFrom(title, n);
    }

    private static ScreenDecision.Screen chatLowerHalf(String title, String... bits) {
        return chatFrom(title, lowerHalfNode(bits));
    }

    private static ScreenDecision.Screen chatPayButton(String title) {
        return chatFrom(title,
                ScreenDecision.Node.button("Pay", 40, 1500, 220, 1600),
                ScreenDecision.Node.text("please pay", 24, 1480, 640, 1610));
    }

    private static ScreenDecision.Screen chatLow(String title, String... bubbles) {
        ScreenDecision.Node[] n = new ScreenDecision.Node[bubbles.length];
        for (int i = 0; i < bubbles.length; i++) {
            n[i] = ScreenDecision.Node.text(bubbles[i], 24, 1480, 640, 1610);
        }
        return chatFrom(title, n);
    }

    private static ScreenDecision.Screen chatQuoted(String title, String quote) {
        return chatFrom(title, ScreenDecision.Node.text(quote, 0, 1680, 1080, 1780));
    }

    private static ScreenDecision.Node lowerHalfNode(String... bits) {
        ScreenDecision.Node[] n = new ScreenDecision.Node[bits.length];
        for (int i = 0; i < bits.length; i++) {
            n[i] = ScreenDecision.Node.text(bits[i], 40, 1000 + i * 60, 1040, 1050 + i * 60);
        }
        return ScreenDecision.Node.group(0, 900, 1080, 1920, false, n);
    }

    private static List<ScreenDecision.Snippet> lowerHalf(String... bits) {
        List<ScreenDecision.Snippet> snips = new ArrayList<>();
        for (String t : bits) {
            snips.add(nodeAt(t, 0, 900, 1080, 1920, false, false, false, null, false));
        }
        return snips;
    }

    private static ScreenDecision.Snippet lowBubble(String words) {
        return nodeAt(words, 24, 1480, 640, 1610, false, false, false, null, false);
    }

    private static ScreenDecision.Snippet quotedAboveComposer(String words) {
        return nodeAt(words, 0, 1680, 1080, 1780, false, false, false, null, false);
    }

    private static ScreenDecision.Snippet nodeAt(String words, int l, int t, int r, int b,
                                                boolean clickable, boolean editable, boolean written,
                                                String viewId, boolean onSheet) {
        int band = ScreenDecision.bandOf(l, t, r, b, SEND_L, SEND_T, SEND_R, SEND_B, CHAT_H);
        boolean sheet = ScreenDecision.sheetNode(words, viewId, clickable, editable, l, t, r, b, CHAT_H, onSheet);
        return new ScreenDecision.Snippet(words, 0, band, written, sheet);
    }

    private static ScreenDecision.Screen chatNodes(String title, List<ScreenDecision.Snippet> snips) {
        ScreenDecision.Scene scene = ScreenDecision.sceneOf(sendCtl(), SEND_L, SEND_T, SEND_R, SEND_B,
                Arrays.asList(new ScreenDecision.EditBox("hello", "message", 20, 1800, 880, 1920, true)),
                "", false, false);
        return ScreenDecision.gather(title, snips, null, null, false, false, false, sendCtl(), false, -1L,
                false, true, "com.whatsapp", scene);
    }

    private static ScreenDecision.Screen chat(String title, int band, String... bits) {
        List<ScreenDecision.Snippet> snips = new ArrayList<>();
        for (String t : bits) snips.add(new ScreenDecision.Snippet(t, 0, band));
        return chatNodes(title, snips);
    }

    private static List<ScreenDecision.Snippet> fillers(int n, int depth, int band, String last) {
        List<ScreenDecision.Snippet> s = new ArrayList<>();
        for (int i = 0; i < n; i++) s.add(new ScreenDecision.Snippet("item " + i, depth, band));
        if (last != null) s.add(new ScreenDecision.Snippet(last, depth, band));
        return s;
    }
}
