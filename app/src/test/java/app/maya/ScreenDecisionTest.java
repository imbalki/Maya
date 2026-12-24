package app.maya;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Whole-screen payment decision (review findings 2, 3, 8). At least 15 screens that must stop and 15 that
 * stay silent, in English, Hindi and Tamil where words matter.
 */
public class ScreenDecisionTest {

    @Test
    public void atLeastFifteenScreensStop() {
        int n = 0;
        n += stop("Pay now", shop("Order summary", "₹ 499", "UPI"));
        n += stop("Place order", shop("Order review", "Amount payable ₹ 1,299"));
        n += stop("Buy now", shop("Blue shirt", "Add to cart"));
        n += stop("Continue", shop("Order summary", "Payment method", "Visa", "₹ 200"));
        n += stop("Next", shop("Amount payable", "Cash on delivery"));
        n += stop("Confirm", checkout("https://shop.example/checkout", "Checkout", "Pay with UPI"));
        n += stop("OK", checkout("https://shop.example/pay", "Payment", "Card number"));
        n += stop("Done", shop("Enter UPI PIN"));
        n += stop("Submit", checkout("https://shop.example/checkout", "", "")); // unreadable checkout
        n += stop("", shop("Order summary", "₹ 50")); // no label on a paying screen
        n += stop("Proceed", shop("Order total", "Google Pay"));
        n += stop("भुगतान करें", shop("ऑर्डर सारांश", "यूपीआई", "₹ 100"));
        n += stop("जारी रखें", shop("भुगतान विधि", "कार्ड", "कुल राशि ₹ 80"));
        n += stop("ஆர்டர் செய்", shop("ஆர்டர் சுருக்கம்", "யூபிஐ"));
        n += stop("தொடரவும்", shop("கட்டணம்", "கேஷ் ஆன் டெலிவரி"));
        n += stop("Continue", ScreenDecision.screen("PhonePe", Arrays.asList("Send money", "₹ 20"),
                null, null, true, false));
        n += stopEnter("Confirm", checkout("https://shop.example/cart/pay", "Pay", "pay-form"));
        assertTrue("need ≥15 stop screens, got " + n, n >= 15);
    }

    @Test
    public void atLeastFifteenScreensStaySilent() {
        int n = 0;
        n += silent("Add to cart", shop("Blue shirt", "₹ 499", "Size M"));
        n += silent("Checkout", shop("Your cart", "Blue shirt", "Qty 1"));
        n += silent("Proceed to checkout", shop("Cart", "2 items"));
        n += silent("Continue", address("Delivery address", "Save address", "Pincode 110001"));
        n += silent("Save address", address("Deliver to", "Home", "Pin code"));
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
        assertTrue("need ≥15 silent screens, got " + n, n >= 15);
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
        // Address step Continue on a checkout URL is navigation, not PAY.
        assertNull(SafetyMode.browserKept("Continue", "", "next",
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
        assertEquals(80, ScreenDecision.MAX_NODES);
        assertEquals(2500, ScreenDecision.MAX_CHARS);
        assertEquals(12, ScreenDecision.MAX_DEPTH);
        String[] many = new String[200];
        Arrays.fill(many, "word");
        ScreenDecision.Screen s = ScreenDecision.screen("T", Arrays.asList(many), null, null, false);
        int lines = s.text.isEmpty() ? 0 : s.text.split("\n", -1).length;
        assertTrue(lines <= ScreenDecision.MAX_NODES);
        assertTrue(s.text.length() <= ScreenDecision.MAX_CHARS);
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

    private static ScreenDecision.Screen shop(String... nodes) {
        String title = nodes.length == 0 ? "" : nodes[0];
        return ScreenDecision.screen(title, Arrays.asList(nodes), null, null, true, false);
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
}
