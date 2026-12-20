package app.maya.approvals

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentTextTest {
    @Test
    fun ap5_rupeeAmounts() {
        for (s in listOf("₹500", "₹ 1,299", "Rs. 250", "Rs 99.50", "INR 1,00,000", "500 ₹", "450/-", "200 rupees", "Total: ₹1,499.00")) {
            assertTrue(s, PaymentText.hasRupeeAmount(s))
        }
        for (s in listOf("500 messages", "Version 2.8", "Mrs. Rao", "rsvp 5", "First 3 items", "")) {
            assertFalse(s, PaymentText.hasRupeeAmount(s))
        }
    }

    @Test
    fun ap5_payButtonLabels() {
        for (s in listOf(
            "Pay", "PAY ₹500", "Pay Rs. 250", "Pay INR 99", "Proceed to pay", "Proceed to Pay ₹1,299", "Swipe to pay",
            "Pay now", "Pay securely", "Confirm payment", "Pay via UPI", "Enter UPI PIN", "UPI PIN", "₹ 1,299",
            "Send ₹500", "Confirm Rs 250", "Make payment", "भुगतान करें", "Send money", "Rs. 250 →",
        )) assertTrue(s, PaymentText.isPaymentLabel(s))
        for (s in listOf(
            "Send", "Payments history", "Paytm Mall offers", "Cancel", "Back", "₹500 cashback on your next order today only",
            "Reply", "Rs", "Add note", "",
        )) assertFalse(s, PaymentText.isPaymentLabel(s))
    }

    private val gpayScreen = """
        Paying Asha Kumar
        asha@okaxis
        ₹ 500
        Add a note
        Banking name: ASHA KUMAR
        Pay
    """.trimIndent()

    private val phonepeScreen = "To: Ravi Stores  ravistores@ybl  Enter amount  ₹ 250  Debit from  SBI A/c xx1234  Proceed to Pay"

    private val pinScreen = "State Bank of India XXXX1234  ENTER UPI PIN  1 2 3 4 5 6 7 8 9 0"

    private val checkout = "Order summary  Items: ₹1,299  Delivery: FREE  Total payable ₹1,299  Proceed to payment"

    @Test
    fun ap5_upiPayScreensAreRecognised() {
        assertTrue(PaymentText.isPaymentScreen(gpayScreen))
        assertTrue(PaymentText.isPaymentScreen(phonepeScreen))
        assertTrue(PaymentText.isPaymentScreen(pinScreen))
        assertTrue(PaymentText.isPaymentScreen(checkout))
    }

    @Test
    fun ap5_ordinaryScreensAreNot() {
        assertFalse(PaymentText.isPaymentScreen("Asha: are you coming at 5?  You: yes  Type a message"))
        assertFalse(PaymentText.isPaymentScreen("Settings  Wi-Fi  Bluetooth  Display  Payment methods"))
        assertFalse(PaymentText.isPaymentScreen("Weather 31°  Madurai  Humidity 70%"))
        assertFalse(PaymentText.isPaymentScreen(null))
        assertFalse(PaymentText.isPaymentScreen(""))
    }

    @Test
    fun ap5_upiPayScreenTriggersApproval() {
        // the pay button, an unlabeled arrow and a tick on a pay screen pay; the keypad and Add a note don't
        assertTrue(PaymentText.paymentTap("Pay", gpayScreen))
        assertTrue(PaymentText.paymentTap(null, phonepeScreen))
        assertTrue(PaymentText.paymentTap("✓", pinScreen))
        assertTrue(PaymentText.paymentTap("Next", gpayScreen))
        assertTrue(PaymentText.paymentTap("arrow forward", phonepeScreen))
        assertFalse(PaymentText.paymentTap("5", pinScreen))
        assertFalse(PaymentText.paymentTap("Add a note", gpayScreen))
        assertFalse(PaymentText.paymentTap("Back", gpayScreen))
        // off a pay screen, only payment labels count
        assertFalse(PaymentText.paymentTap("Next", "Photos  Albums  Next"))
        assertTrue(PaymentText.paymentTap("Pay ₹99", "Netflix plan"))
    }

    @Test
    fun ap5_upiAppsAreMoneyApps() {
        for (p in listOf("com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp", "com.sbi.lotusintouch")) {
            assertTrue(p, PaymentText.isUpiApp(p))
        }
        assertFalse(PaymentText.isUpiApp("com.whatsapp"))
        assertFalse(PaymentText.isUpiApp(null))
    }

    @Test
    fun ap5_confirmTextsWithRupeesOrUpiArentRoutine() {
        assertTrue(PaymentText.mentionsPayment("Send ₹200 to Asha"))
        assertTrue(PaymentText.mentionsPayment("Pay Rs 50 by UPI"))
        assertFalse(PaymentText.mentionsPayment("Send \"see you at 5\" to Asha"))
    }

    @Test
    fun ap5_onlyMovingOnButtonsNeedTheScreen() {
        for (s in listOf(null, "", "Next", "→", "✓", "Proceed", "arrow forward")) assertTrue("$s", PaymentText.movesOn(s))
        for (s in listOf("5", "Add a note", "Back", "Contacts")) assertFalse(s, PaymentText.movesOn(s))
    }
}
