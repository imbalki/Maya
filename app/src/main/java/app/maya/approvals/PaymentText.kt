package app.maya.approvals

/**
 * AP-5: rupee amounts and Indian payment (UPI) screens count as payments. Pure text checks, used by Guard on a
 * button's label and on the text of the screen it sits on.
 */
object PaymentText {
    private const val NUM = """\d{1,3}(?:,\d{2,3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?"""

    /** ₹ 1,299 · Rs. 500 · INR 250.50 · 500 ₹ · 500/- · 500 rupees */
    private val AMOUNT = Regex(
        """(?iu)(?:₹|(?<![\p{L}])(?:rs\.?|inr|rupees?)(?![\p{L}]))\s*(?:$NUM)|(?<![\d.,])(?:$NUM)\s*(?:₹|/-|(?<![\p{L}])(?:rs|inr|rupees?)(?![\p{L}]))"""
    )

    /** A button that pays: "Pay", "Pay ₹500", "Proceed to pay", "Swipe to pay", "Confirm payment", "Pay via UPI". */
    private val PAY_LABEL = Regex(
        """(?iu)^[^\p{L}\d₹]*(?:(?:proceed|continue|go|slide|swipe|tap|click|hold|press) to )?(?:""" +
                """pay|pay now|pay securely|pay bill|pay via upi|pay with upi|pay using upi|make payment|""" +
                """confirm payment|confirm and pay|confirm & pay|complete payment|payment|send money|transfer money|""" +
                """request money|add money|recharge now|""" +
                // Hindi: "pay", "pay now", "make payment"; Tamil "pay"
                """भुगतान करें|अभी भुगतान करें|भुगतान|पे करें|पैसे भेजें|பணம் செலுத்து|செலுத்து""" +
                """)(?![\p{L}])"""
    )

    /** UPI's own words: the PIN screen and its handles. */
    private val UPI_PIN = Regex("""(?iu)(?<![\p{L}])(?:upi[\s-]*pin|mpin)(?![\p{L}])""")

    /** A screen that is about paying (with an amount on it): UPI, a VPA handle, a bank account, "to pay". */
    private val PAY_CONTEXT = Regex(
        """(?iu)(?<![\p{L}])(?:upi|vpa|bhim|phonepe|google pay|gpay|paytm|amazon pay|cred|""" +
                """proceed to pay|pay now|pay securely|paying|payment|amount to pay|total payable|amount payable|""" +
                """to pay|debit(?:ed)? from|bank account|a/c|send money|transfer|scan (?:&|and) pay|""" +
                """भुगतान|पेमेंट)(?![\p{L}])|@(?:ok(?:axis|hdfcbank|icici|sbi)|ybl|ibl|axl|apl|paytm|upi|oksbi|axisbank|hdfcbank|icici|sbi)\b"""
    )

    /** A button on a pay screen that moves the payment on: Next, Proceed, a tick or an arrow, or no label at all. */
    private val PROCEED = Regex(
        """(?iu)^[^\p{L}\d]*(?:next|continue|proceed|confirm|done|ok|okay|submit|send|pay|go|forward|arrow forward|""" +
                """arrow right|navigate next|आगे बढ़ें|आगे)?[^\p{L}\d]*$"""
    )

    /** Packages of India's UPI and wallet apps, and of large Indian banks whose package names don't say "bank". */
    private val UPI_APPS = setOf(
        "com.google.android.apps.nbu.paisa.user", // Google Pay (India)
        "com.phonepe.app", "net.one97.paytm", "in.org.npci.upiapp", // PhonePe, Paytm, BHIM
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android", "money.super.payments",
        "in.amazon.mShop.android.shopping.pay", "com.whatsapp.payments",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.sbi.upi", "com.snapwork.hdfc", "com.csam.icici.bank.imobile",
        "com.axis.mobile", "com.msf.kbank.mobile", "com.bankofbaroda.mconnect", "com.infrasofttech.indianbank",
        "com.canarabank.mobility", "com.fss.unbipay", "com.fss.pnbpsp", "com.idbibank.abhay_card",
    )

    @JvmStatic
    fun hasRupeeAmount(text: String?): Boolean = text != null && AMOUNT.containsMatchIn(text)

    /** Is this short button label a payment? (AP-5) */
    @JvmStatic
    fun isPaymentLabel(label: String?): Boolean {
        val s = label?.trim()?.replace(Regex("""\s+"""), " ") ?: return false
        if (s.isEmpty() || s.length > 40 || s.split(' ').size > 6) return false
        if (PAY_LABEL.containsMatchIn(s) || UPI_PIN.containsMatchIn(s)) return true
        // an amount on a button: "₹ 1,299" alone, or with a verb ("Send ₹500", "Confirm Rs 250")
        if (!hasRupeeAmount(s)) return false
        val rest = AMOUNT.replace(s, " ").trim()
        return rest.none { it.isLetter() } || Regex("""(?iu)^[^\p{L}]*(?:pay|send|transfer|confirm|proceed|continue|buy|place order|checkout)(?![\p{L}])""")
            .containsMatchIn(rest)
    }

    /** Is this screen's text a payment screen: the UPI PIN, or a rupee amount with payment words? (AP-5) */
    @JvmStatic
    fun isPaymentScreen(screen: String?): Boolean {
        if (screen.isNullOrBlank()) return false
        if (UPI_PIN.containsMatchIn(screen)) return true
        return hasRupeeAmount(screen) && PAY_CONTEXT.containsMatchIn(screen)
    }

    /**
     * Does a tap on a button with this label (null: no label) on a screen with this text pay? A pay button anywhere,
     * or on a payment screen a button that moves on (Next, Proceed, a tick, an arrow) or an unlabeled one. Digits,
     * the amount field and other buttons on that screen stay free.
     */
    @JvmStatic
    fun paymentTap(label: String?, screen: String?): Boolean {
        if (isPaymentLabel(label)) return true
        return movesOn(label) && isPaymentScreen(screen)
    }

    /**
     * Could a button with this label move a payment on, if its screen is a pay screen (Next, a tick, an arrow, no
     * label)? Asked first, so the screen is read only for such buttons.
     */
    @JvmStatic
    fun movesOn(label: String?): Boolean {
        val l = label?.trim().orEmpty()
        return l.isEmpty() || PROCEED.matches(l)
    }

    /** A UPI, wallet or Indian bank app, by its package. */
    @JvmStatic
    fun isUpiApp(pkg: String?): Boolean = pkg != null && pkg in UPI_APPS

    /** Payment words a confirm's text may hold (₹, Rs, INR, UPI): such a text is never routine. */
    @JvmStatic
    fun mentionsPayment(text: String?): Boolean =
        text != null && (hasRupeeAmount(text) || UPI_PIN.containsMatchIn(text) ||
                Regex("""(?iu)(?<![\p{L}])upi(?![\p{L}])|₹""").containsMatchIn(text))
}
