package app.maya.approvals

/**
 * One node of a screen as Maya read it (Guard builds these from the accessibility tree). Pure data, so the rules
 * below run in JVM tests with sample screens. top: the node's top edge on the screen (-1: not known).
 */
data class UiNode @JvmOverloads constructor(
    val id: String? = null,
    val text: String? = null,
    val desc: String? = null,
    val hint: String? = null,
    val clickable: Boolean = false,
    val editable: Boolean = false,
    val focused: Boolean = false,
    val showingHint: Boolean = false,
    val top: Int = -1,
)

/** What a tap, a key or a gesture would commit: it can't be taken back once it lands. */
enum class CommitKind { SEND_TEXT, CALL, PAY, POST, EMAIL, INSTALL }

/**
 * A commit Maya found: which app, who it goes to (read from the screen, never from the agent: AP-3), the words
 * that go (the message box's text, or the amount for a payment) and the button's own label.
 */
data class Commit @JvmOverloads constructor(
    val kind: CommitKind,
    val app: String?,
    val recipient: String?,
    val text: String?,
    val label: String?,
    /** Phone test 21: a mail's subject, read from its Subject box (the card names it). */
    val subject: String? = null,
) {
    /** AP-6: only a text to a contact Maya read can get Always or Never. */
    val contact: String? get() = if (kind == CommitKind.SEND_TEXT) recipient else null

    /** Sends words (a send-only approval may cover it); else it calls or pays. */
    val sends: Boolean get() = kind == CommitKind.SEND_TEXT || kind == CommitKind.EMAIL || kind == CommitKind.POST

    /** The approval card's text (UX-8 plain words): the app, who, and what. appName: the app's name, or null. */
    fun summary(appName: String?): String {
        val inApp = appName?.takeIf { it.isNotBlank() }?.let { " in $it" } ?: ""
        val who = recipient?.takeIf { it.isNotBlank() }
        val words = text?.trim()?.takeIf { it.isNotEmpty() }?.let { "\n“" + CommitGuard.cut(it, 300) + "”" } ?: ""
        val btn = label?.trim()?.takeIf { it.isNotEmpty() }?.let { " (tap “" + CommitGuard.cut(it, 40) + "”)" } ?: ""
        return when (kind) {
            CommitKind.SEND_TEXT -> "Send a message$inApp to " + (who ?: "someone Maya can't read on the screen") + btn + words
            CommitKind.EMAIL -> "Send an email$inApp to " + (who ?: "someone Maya can't read on the screen") +
                (subject?.trim()?.takeIf { it.isNotEmpty() }?.let { ", subject \u201C" + CommitGuard.cut(it, 120) + "\u201D" } ?: "") + btn + words
            CommitKind.POST -> "Post$inApp" + (who?.let { " to $it" } ?: "") + btn + words
            CommitKind.CALL -> "Call " + (who ?: "a number Maya can't read on the screen") + (appName?.let { " from $it" } ?: "") + btn
            CommitKind.PAY -> "Pay or place an order$inApp" + btn + (text?.trim()?.takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "")
            CommitKind.INSTALL -> "Install an app$inApp" + btn + (text?.trim()?.takeIf { it.isNotEmpty() }?.let { ": $it" } ?: "")
        }
    }
}

/**
 * AP-1, AP-3 (phone test: an agent opened Messages by package name and typed into "Texting with 0000" with no card):
 * before any tap, key or gesture that would send a message, place a call, post, pay or submit an order, in any app,
 * Maya asks the user on its approval card. Decided here by the app and the button (its text, icon name and id) and
 * read from the screen, never from the agent. Pure: no Android, every rule has a JVM test.
 *
 * This holds whatever the app's own setting (Trust, Smart) or the built-in words switch says: only the user's answer
 * on the card, an approval they gave for this very action, or their Always for a contact (AP-6) lets it through.
 */
object CommitGuard {
    /** What kind of app a package is. */
    enum class AppKind { SMS, CHAT, DIALER, EMAIL, SOCIAL, MONEY, STORE, OTHER }

    private val SMS_APPS = setOf(
        "com.google.android.apps.messaging", "com.android.mms", "com.android.messaging", "com.samsung.android.messaging",
        "com.oneplus.mms", "com.coloros.mms", "com.oppo.mms", "com.realme.mms", "com.miui.mms", "com.xiaomi.mms",
        "com.motorola.messaging", "com.textra", "com.handcent.app.nextsms", "org.fossify.messages", "com.simplemobiletools.smsmessenger",
        "com.truecaller.messenger",
    )
    private val CHAT_APPS = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram",
        "org.thoughtcrime.securesms", "com.facebook.orca", "com.facebook.mlite", "com.viber.voip", "com.discord", "com.Slack",
        "jp.naver.line.android", "com.kakao.talk", "com.tencent.mm", "com.imo.android.imoim", "com.google.android.apps.dynamite",
        "com.microsoft.teams", "ch.threema.app", "im.vector.app", "com.snapchat.android", "com.skype.raider",
        "com.google.android.apps.tachyon", "com.truecaller",
    )
    private val DIALER_APPS = setOf(
        "com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer", "com.oneplus.dialer",
        "com.android.contacts", "com.google.android.contacts", "com.samsung.android.app.contacts", "com.coloros.dialer",
        "com.android.incallui", "com.android.server.telecom", "org.fossify.phone", "com.simplemobiletools.dialer",
    )
    private val EMAIL_APPS = setOf(
        "com.google.android.gm", "com.microsoft.office.outlook", "com.yahoo.mobile.client.android.mail", "ch.protonmail.android",
        "com.samsung.android.email.provider", "com.android.email", "me.proton.android.mail", "com.fsck.k9", "com.zoho.mail",
        "eu.faircode.email", "net.thunderbird.android",
    )
    private val SOCIAL_APPS = setOf(
        "com.twitter.android", "com.facebook.katana", "com.facebook.lite", "com.instagram.android", "com.instagram.barcelona",
        "com.linkedin.android", "com.reddit.frontpage", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
        "com.pinterest", "org.joinmastodon.android", "xyz.blueskyweb.app", "com.google.android.youtube",
    )

    /** App stores and Android's installer: their Install button puts a new app on the phone (phone test 11). */
    private val STORE_APPS = setOf(
        "com.android.vending", "com.google.android.packageinstaller", "com.android.packageinstaller",
        "com.samsung.android.packageinstaller", "com.sec.android.app.samsungapps", "com.heytap.market", "com.oppo.market",
        "com.xiaomi.market", "com.huawei.appmarket", "com.amazon.venezia", "org.fdroid.fdroid", "com.looker.droidify",
        "com.aurora.store", "com.machiav3lli.fdroid", "app.obtainium", "com.aptoide.pt", "com.apkpure.aegon",
        "com.uptodown", "com.bbk.appstore", "com.vivo.appstore", "com.oplus.market",
    )
    private val STORE_NAME = Regex("""(?i)(packageinstaller|fdroid|droidify|obtainium|aptoide|apkpure|uptodown|appmarket|appstore|""" +
            """\.market$|\.market\.|samsungapps|appgallery|galaxystore)""")

    /** The app's kind by its package; moneyApp: Maya's own money-app check (banks, UPI, wallets: AP-4, AP-5). */
    @JvmStatic
    @JvmOverloads
    fun appKind(pkg: String?, moneyApp: Boolean = false): AppKind = when {
        pkg == null -> AppKind.OTHER
        moneyApp || PaymentText.isUpiApp(pkg) -> AppKind.MONEY
        pkg in STORE_APPS || STORE_NAME.containsMatchIn(pkg) -> AppKind.STORE
        pkg in SMS_APPS || pkg.endsWith(".mms") || pkg.endsWith(".messaging") -> AppKind.SMS
        pkg in CHAT_APPS -> AppKind.CHAT
        pkg in DIALER_APPS || pkg.endsWith(".dialer") || pkg.endsWith(".incallui") -> AppKind.DIALER
        pkg in EMAIL_APPS || pkg.endsWith(".email") || pkg.endsWith(".mail") -> AppKind.EMAIL
        pkg in SOCIAL_APPS -> AppKind.SOCIAL
        else -> AppKind.OTHER
    }

    /** Apps where Enter in a text box (not a search box) sends what's typed to someone. Phone test 21: never a mail app. */
    @JvmStatic
    fun enterSends(kind: AppKind): Boolean =
        kind == AppKind.SMS || kind == AppKind.CHAT || kind == AppKind.SOCIAL

    /**
     * AP-1, phone test 21: a mail (Gmail's Send, an email send like any message send) to an address the user typed in
     * their own message for this task: they named it. The card still asks; it says the address is the one they typed.
     */
    @JvmStatic
    fun namedByUser(c: Commit, task: String?): Boolean = c.kind == CommitKind.EMAIL && app.maya.lite.MailTask.recipientTyped(task, c.recipient)

    /** The card's text with "(the address you typed)" after its first line. */
    @JvmStatic
    fun withNamed(summary: String): String {
        val i = summary.indexOf('\n')
        return if (i < 0) summary + TYPED_NOTE else summary.substring(0, i) + TYPED_NOTE + summary.substring(i)
    }

    const val TYPED_NOTE = " (the address you typed)"

    /** The groups a refusal holds for (Refusals): every messaging app is one route to the same message. */
    @JvmStatic
    fun group(kind: AppKind): String? = when (kind) {
        AppKind.SMS, AppKind.CHAT -> "messaging"
        AppKind.DIALER -> "calls"
        AppKind.EMAIL -> "email"
        AppKind.MONEY -> "money"
        AppKind.SOCIAL -> "posting"
        AppKind.STORE -> "installs"
        AppKind.OTHER -> null
    }

    // ------------------------------------------------------------------ the button

    private const val END = """(?![\p{L}])"""

    /**
     * A send button's words. English as the whole label ("Send", "Send SMS", "Send end-to-end encrypted message",
     * "Send to Asha"), so a chat preview that starts with the word ("Send me the doc") isn't taken for the button;
     * Maya's other languages by the word at the start of a short label.
     */
    private val SEND_EN = Regex(
        """(?iu)^[^\p{L}]*send(?: now| message| sms| mms| text| text message| rcs message| rcs| encrypted message|""" +
                """ end-to-end encrypted message| end-to-end encrypted sms| chat message| reply| button| email| mail)?[^\p{L}]*$"""
    )

    /**
     * Phone test 11 (an SMS went as an RCS chat in Google Messages with no card): a messaging app's send button
     * names how it sends, often with the SIM or the person ("Send RCS message", "Send end-to-end encrypted message
     * with SIM 1", "Send SMS via Jio", "Send message to Big Friend"). Read at any length (the 40-character cut for
     * other labels dropped these), in messaging apps only.
     */
    private val SEND_TRANSPORT = Regex(
        """(?iu)^[^\p{L}]*send(?:\s+(?:an?|the|your))?(?:\s+end-to-end)?(?:\s+encrypted)?(?:\s+(?:rcs|sms|mms|chat|text|""" +
                """whatsapp|signal|telegram|group|voice|media|photo|video|file|attachment))*\s+(?:message|messages|text|sms|mms|""" +
                """rcs|chat|reply|now)(?![\p{L}])"""
    )

    /** Any label that starts with the send word: counts as the send button in a messaging app while a message is typed. */
    private val SEND_WORD = Regex("""(?iu)^[^\p{L}]*send(?![\p{L}])""")

    /** What Google Messages and others print on their send button instead of a name: how it goes, or the SIM. */
    private val TRANSPORT_TAG = Regex("""(?iu)^[^\p{L}\d]*(?:sms|mms|rcs|chat|text|rcs chat|sim\s?\d|\d)(?:\s?\d)?[^\p{L}\d]*$""")

    /** Ids and names of the buttons beside a compose box that send nothing (attach, emoji, camera, voice note…). */
    private val NOT_SEND = Regex(
        """(?iu)(attach|emoji|sticker|gif|camera|gallery|photo|media|mic|voice|record|audio|plus|more|add|keyboard|""" +
                """location|contact|expand|collapse|back|navigate|cancel|close|delete|clear|search|menu|option|schedule|smart|suggest)"""
    )

    /** Install words, in an app store or Android's installer only (phone test 11: installing always asks). */
    private val INSTALL = Regex(
        """(?iu)^[^\p{L}]*(?:install|install anyway|install app|install update|reinstall|update|update all|update app|get|""" +
                """download|installieren|aktualisieren|instalar|actualizar|installa|aggiorna|installer|mettre à jour|""" +
                """установить|обновить|yükle|güncelle|pasang|perbarui|cài đặt|cập nhật|इंस्टॉल करें|इंस्टॉल|अपडेट करें|""" +
                """நிறுவு|安装|更新|インストール|설치|업데이트|تثبيت|تحديث)$END"""
    )
    private val SEND_OTHER = Regex(
        """(?iu)^[^\p{L}]*(?:भेजें|भेजो|அனுப்பு|పంపు|পাঠান|ಕಳುಹಿಸಿ|അയയ്ക്കുക|envoyer|enviar|senden|absenden|invia|""" +
                """verzenden|versturen|wyślij|отправить|надіслати|gönder|kirim|gửi|发送|送信|전송|보내기|إرسال|ارسال|أرسل)$END"""
    )

    private fun sendLabel(s: String): Boolean {
        if (SEND_EN.matches(s) || SEND_OTHER.containsMatchIn(s)) return true
        val l = s.trim()
        return l.startsWith("send to ", ignoreCase = true) && names(l.substring(8))
    }

    /** A call button, in the same way: "Call", "Dial", "Video call", "Call Asha", "Call Mobile 98765 43210". */
    private val CALL_WORD = Regex(
        """(?iu)^[^\p{L}]*(?:call|dial|voice call|video call|audio call|start call|start voice call|start video call|""" +
                """call back|redial|make a call|place call|call now|कॉल करें|कॉल|அழை|appeler|llamar|anrufen|chiama|bellen|""" +
                """zadzwoń|позвонить|telepon|gọi|拨打|発信|전화 걸기)[^\p{L}\d]*$"""
    )
    private val CALL_PREFIX = Regex("""(?iu)^(?:call|dial|voice call|video call|audio call|start voice call with|start video call with)\s+""")
    private val NUMBER_TYPE = Regex("""(?iu)^(?:mobile|work|home|main|other|phone|landline|office)\s+""")

    /** A call button's label ("Call", "Video call", "Call Asha"), for [TaskIntent]. */
    @JvmStatic
    fun isCallLabel(s: String): Boolean = callLabel(s)

    private fun callLabel(s: String): Boolean {
        val l = s.trim()
        if (CALL_WORD.matches(l)) return true
        val m = CALL_PREFIX.find(l) ?: return false
        return names(l.substring(m.range.last + 1).replace(NUMBER_TYPE, ""))
    }

    /** A phone number, or a name of capitalised words (1 to 4): "Asha", "Asha Kumar", "098765 43210". */
    private fun names(rest: String): Boolean {
        val r = rest.trim()
        if (r.isEmpty()) return false
        if (r.count { it.isDigit() } >= 3 && Regex("""^\+?[\d\s().-]+$""").matches(r)) return true
        val w = r.split(Regex("""\s+"""))
        return w.size <= 4 && w.all { it.isNotEmpty() && (Character.isUpperCase(it[0]) || !Character.isLetter(it[0]) && it.any(Char::isLetter)) }
    }

    /** Posting words. ("Share" alone opens a share sheet: not a commit.) */
    private val POST = Regex(
        """(?iu)^[^\p{L}]*(?:post|post now|tweet|publish|share now|पोस्ट करें|publier|publicar|pubblica|posten|""" +
                """veröffentlichen|opublikuj|опубликовать|yayınla|投稿|发布|게시)$END"""
    )
    /** Buying and ordering words (pay words come from PaymentText too). Not "Add to cart" (that buys nothing yet). */
    private val ORDER = Regex(
        """(?iu)^[^\p{L}]*(?:place (?:your )?order|place order and pay|buy now|buy|purchase|complete purchase|""" +
                """complete order|confirm order|confirm purchase|confirm booking|book now|submit order|order now|""" +
                """checkout|check out|proceed to checkout|proceed to buy|proceed to pay|continue to payment|""" +
                """go to payment|pay|pay now|make payment|confirm and pay|confirm & pay|slide to pay|swipe to pay|""" +
                """ऑर्डर करें|अभी खरीदें|खरीदें|commander|comprar|kaufen|jetzt kaufen|acquista|bestellen|kup teraz|""" +
                """купить|satın al|beli sekarang|mua ngay|立即购买|下单|購入|구매하기)$END"""
    )

    /** Words that send only when a message is typed ("Reply" on a mail or a post opens a box; in a box it sends). */
    private val REPLY = Regex("""(?iu)^[^\p{L}]*(?:reply|reply all|comment|respond|antworten|répondre|responder|rispondi|ответить|जवाब दें|回复|返信|답장)$END""")

    /** Ids of such buttons (icon-only send and call buttons, order buttons). */
    private val SEND_ID = Regex("""(?i)(?:^|[_.:/ -])(?:send|sendbutton|send_button|btn_send|send_btn|send_message|compose_send|""" +
            """send_message_button|send_message_button_icon|compose_message_send_button|send_icon|sendbtn|reply_send)(?:$|[_ -])""")
    private val CALL_ID = Regex("""(?i)(?:^|[_.:/ -])(?:dialpad_floating_action_button|dial_button|dialbutton|call_button|callbutton|""" +
            """btn_call|call_btn|voice_call|video_call|audio_call|start_call|dial_action_button|floating_call_button|""" +
            """menuitem_call|menu_call|call_icon|dialpad_voice_call_button)(?:$|[_ -])""")
    private val INSTALL_ID = Regex("""(?i)(?:^|[_.:/ -])(?:install|install_button|ok_button|button_install|update_button)(?:$|[_ -])""")
    private val ORDER_ID = Regex("""(?i)(?:^|[_.:/ -])(?:place_?order|placeyourorder\d*|buy_?now|buynow|checkout|proceed_?to_?checkout|""" +
            """submit_?order|confirm_?order|pay_?now|paynow|pay_button|btn_pay)(?:$|[_ -]|button)""")

    /** Screen words that say this is a review-and-pay page, for an unlabeled or "Continue" button on it. */
    private val CHECKOUT_SCREEN = Regex(
        """(?iu)(?<![\p{L}])(?:place (?:your )?order|order total|order summary|review (?:your )?order|payment method|""" +
                """total payable|amount payable|grand total|pay now|proceed to pay|cash on delivery)(?![\p{L}])"""
    )

    private fun labels(n: UiNode): List<String> = listOfNotNull(n.text, n.desc).map { it.trim().replace(Regex("""\s+"""), " ") }
        .filter { it.isNotEmpty() && it.length <= 40 && it.split(' ').size <= 6 }

    private fun idTail(n: UiNode): String? = n.id?.substringAfterLast('/')?.takeIf { it.isNotBlank() }

    /** Every label at any length (up to 120 characters), for the messaging send rules. */
    private fun longLabels(n: UiNode): List<String> = listOfNotNull(n.text, n.desc).map { it.trim().replace(Regex("""\s+"""), " ") }
        .filter { it.isNotEmpty() && it.length <= 120 }

    /**
     * Phone test 11: in a messaging app (texts, chats; mail too) with words typed in its box, is this the button that
     * sends them? A label that starts with "send" at any length; how it sends or the SIM as its only words ("RCS",
     * "SMS", "1"); or a button with no words in the box's row (an icon only, no name, no telling id). Without words
     * in the box, a send label that names how it sends ("Send RCS message with SIM 1").
     */
    private fun messagingSend(kind: AppKind, target: List<UiNode>, screen: List<UiNode>, typed: String?): Boolean {
        if (kind != AppKind.SMS && kind != AppKind.CHAT && kind != AppKind.EMAIL) return false
        // phone test 15 (an SMS task called the contact): a call button (Call, Voice call, an id with call/dial) is never Send
        if (TaskIntent.callLike(target)) return false
        val long = target.flatMap { longLabels(it) }
        if (long.any { SEND_TRANSPORT.containsMatchIn(it) }) return true
        // a suggested reply under the last message: one tap sends it (Google Messages)
        if (kind != AppKind.EMAIL && target.any { n -> idTail(n)?.let { SMART_REPLY_ID.containsMatchIn(it) } == true }) return true
        if (typed == null) return false
        if (long.any { SEND_WORD.containsMatchIn(it) }) return true
        if (kind == AppKind.EMAIL) return false // (a mail's body sits mid-screen: no "row" of its own)
        if (target.any { it.editable } || long.any { NOT_SEND.containsMatchIn(it) }) return false
        val ids = target.mapNotNull { idTail(it) }
        if (ids.any { NOT_SEND.containsMatchIn(it.replace('_', ' ')) }) return false
        if (long.isNotEmpty() && !long.all { TRANSPORT_TAG.matches(it) }) return false
        // an icon with no words (or only "RCS", "SMS", "1"): only the one in the compose box's row sends. Phone test 15:
        // never an icon in the top bar or the toolbar (the call icon there), and never one whose place Maya can't tell
        val box = screen.filter { it.editable && !it.showingHint && !it.text.isNullOrBlank() }.let { b -> b.firstOrNull { it.focused } ?: b.lastOrNull() }
        val top = target.firstOrNull { it.clickable }?.top ?: target.first().top
        return inComposeRow(top, box)
    }

    /** Phone test 15: is a button whose top edge is [top] in the compose [box]'s row (beside it, not in a bar above)? */
    @JvmStatic
    fun inComposeRow(top: Int, box: UiNode?): Boolean {
        if (box == null || box.top < 0 || top < 0) return false
        return top >= box.top - ROW_SLACK && top <= box.top + ROW_BELOW
    }

    /** Ids of suggested-reply chips, which send their words at one tap. */
    private val SMART_REPLY_ID = Regex("""(?i)(smart_?reply|suggested_?repl|quick_?reply|reply_?chip|reply_?suggestion|""" +
            """suggestion_?chip|conversation_?suggestion)""")

    /** How far above a compose box's top edge its row's buttons may start (pixels: a tall icon beside a one-line box). */
    private const val ROW_SLACK = 160

    /** How far below a compose box's top edge its row's buttons may start (a box of several lines, its Send at the bottom). */
    private const val ROW_BELOW = 600

    /**
     * Does a tap on this button commit something? target: the node the tap lands on, the button it belongs to and
     * that button's label children (closest first); screen: the window's nodes, top first; moneyApp: Maya's own check.
     * Null when it doesn't (Maya's other rules still apply).
     */
    @JvmStatic
    @JvmOverloads
    fun classify(pkg: String?, target: List<UiNode>, screen: List<UiNode>, moneyApp: Boolean = false): Commit? {
        if (target.isEmpty()) return null
        val kind = appKind(pkg, moneyApp)
        val words = target.flatMap { labels(it) }
        val ids = target.mapNotNull { idTail(it) }
        val label = words.firstOrNull() ?: ids.firstOrNull()?.replace('_', ' ')

        // 1. a button whose own words or id pay, buy or order (in a money app a Send sends money)
        val pays = words.any { PaymentText.isPaymentLabel(it) || ORDER.containsMatchIn(it) } || ids.any { ORDER_ID.containsMatchIn(it) }
                || (kind == AppKind.MONEY && (words.any { sendLabel(it) } || ids.any { SEND_ID.containsMatchIn(it) }))
        if (pays) return Commit(CommitKind.PAY, pkg, null, amount(screen), label)

        // 1b. an app store's or the installer's Install (phone test 11: installing always asks, in every mode)
        if (kind == AppKind.STORE && (words.any { INSTALL.containsMatchIn(it) } || ids.any { INSTALL_ID.containsMatchIn(it) }))
            return Commit(CommitKind.INSTALL, pkg, null, null, label)

        // 2. send, call, post: by the button alone (a chat about money isn't a pay screen)
        val typed = draft(screen)
        val namedSend = words.any { sendLabel(it) } || ids.any { SEND_ID.containsMatchIn(it) }
        // phone test 15 (an SMS task tapped the call icon in Messages' top bar and called): a call button is a call,
        // never a send, in a messaging or phone app also when its only sign is its id or an icon's name
        if (!namedSend && (kind == AppKind.SMS || kind == AppKind.CHAT || kind == AppKind.DIALER) && TaskIntent.callLike(target))
            return Commit(CommitKind.CALL, pkg, recipient(CommitKind.CALL, screen), null, label)
        val sends = namedSend
                || (typed != null && words.any { REPLY.containsMatchIn(it) })
                || messagingSend(kind, target, screen, typed)
        if (sends) {
            val k = when (kind) {
                AppKind.EMAIL -> CommitKind.EMAIL
                AppKind.SOCIAL -> if (recipient(CommitKind.SEND_TEXT, screen) == null) CommitKind.POST else CommitKind.SEND_TEXT
                else -> CommitKind.SEND_TEXT
            }
            return Commit(k, pkg, recipient(k, screen), if (k == CommitKind.EMAIL) mailBody(screen) ?: typed else typed, label,
                if (k == CommitKind.EMAIL) mailSubject(screen) else null)
        }
        val calls = words.any { callLabel(it) } || ids.any { CALL_ID.containsMatchIn(it) }
        if (calls) return Commit(CommitKind.CALL, pkg, recipient(CommitKind.CALL, screen), null, label)
        if (words.any { POST.containsMatchIn(it) }) return Commit(CommitKind.POST, pkg, null, typed, label)

        // 3. on a pay or review-your-order screen, a button that moves it on (Continue, a tick, no label)
        if (words.isEmpty() || words.any { PaymentText.movesOn(it) }) {
            val text = screenText(screen)
            if (PaymentText.isPaymentScreen(text) || (words.isNotEmpty() && words.all { PROCEED.matches(it) } && CHECKOUT_SCREEN.containsMatchIn(text)))
                return Commit(CommitKind.PAY, pkg, null, amount(screen), label)
        }
        return null
    }

    /**
     * Enter pressed in this app's text box (not a search box): the message goes, as by its Send button. Phone test 21
     * (Enter in Gmail's To box was carded as "Send an email … to <the signed-in account>"): in a mail app Enter never
     * sends (in To it ends an address, in the words it starts a new line); only the Send button does.
     */
    @JvmStatic
    fun enterCommit(pkg: String?, typed: String?, screen: List<UiNode>, moneyApp: Boolean = false): Commit? {
        val kind = appKind(pkg, moneyApp)
        if (!enterSends(kind) || kind == AppKind.EMAIL) return null
        val k = when (kind) {
            AppKind.SOCIAL -> if (recipient(CommitKind.SEND_TEXT, screen) == null) CommitKind.POST else CommitKind.SEND_TEXT
            else -> CommitKind.SEND_TEXT
        }
        return Commit(k, pkg, recipient(k, screen), typed?.takeIf { it.isNotBlank() } ?: draft(screen), "Enter")
    }

    /** A keyboard key that ends a line or sends: Enter, Return, Send, Go, Done, the return arrow. */
    private val IME_ENTER = Regex("""(?iu)^[^\p{L}\d]*(?:enter|return|send|go|done|ok|new line|newline|eingabe|entrée|intro|invio|ввод|enter key|""" +
            """भेजें|發送|发送|送信|전송|↵|⏎|⮐)[^\p{L}\d]*$""")

    /**
     * Phone test 11: a tap on the keyboard's own Enter or Send key while a messaging app's box has the focus sends the
     * message as Enter would. keyLabels: the key's words (empty for an unnamed key, which isn't taken for Enter).
     */
    @JvmStatic
    fun imeEnterKey(keyLabels: List<String?>): Boolean {
        val l = keyLabels.mapNotNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }
        return l.any { IME_ENTER.matches(it) }
    }

    private val PROCEED = Regex("""(?iu)^[^\p{L}\d]*(?:continue|proceed|next|confirm|done|submit)?[^\p{L}\d]*$""")

    // ------------------------------------------------------------------ who and what

    private val PHONE_STRICT = Regex("""^\+?[\d\s().-]{3,20}$""")
    private val EMAIL_ADDR = Regex("""[\w.+-]+@[\w-]+(?:\.[\w-]+)+""")
    /** A compose box's or title's own words that name who it is for: "Texting with 0000 (SMS/MMS)", "Message Asha". */
    private val WITH = Regex(
        """(?iu)^(?:texting|chatting|messaging|sms|mms|rcs chat|chat|conversation) with\s+(.+?)(?:\s*\((?:sms|mms|rcs|text)[^)]*\))?\s*$"""
    )
    private val MESSAGE_TO = Regex("""(?iu)^(?:message|text message|send message to|send a message to|reply to|write to|to:)\s+(.+?)\s*$""")
    private val NOT_RECIPIENT = Regex("""(?iu)^(?:text message|sms message|rcs message|message|type a message|chat message|""" +
            """write a message|aa|send message|search.*|new conversation|start chat)$""")
    private val TO_ID = Regex("""(?i)(?:^|[_.:/])(?:to|to_field|to_recipients?|recipients?|recipient_text_view|recipient_chip|""" +
            """chip_text|peoplekit_chip|contact_chip|to_address|recipients_editor)(?:$|[_])""")
    private val DIGITS_ID = Regex("""(?i)(?:^|[_.:/])(?:digits|dialpad_digits|digits_text|number_field|phone_number|""" +
            """dial_number|call_number|caller_name|name|contact_name|contactgrid_contact_name|calling_number)(?:$|[_])""")

    /** Who this goes to, read from the screen; null when Maya can't tell surely. */
    @JvmStatic
    fun recipient(kind: CommitKind, screen: List<UiNode>): String? {
        when (kind) {
            CommitKind.PAY, CommitKind.POST, CommitKind.INSTALL -> return null
            CommitKind.EMAIL -> {
                val to = screen.filter { n -> idTail(n)?.let { TO_ID.containsMatchIn(it) } == true }
                    .flatMap { listOfNotNull(it.text.takeIf { _ -> !it.showingHint }, it.desc) }
                    .map { it.trim() }.filter { it.isNotEmpty() && !it.equals("to", true) }
                // phone test 24 (the send card listed the recipient twice: Gmail's chip text "a@b.com, " and its
                // description "a@b.com"): each address once, whatever its case or the commas around it
                val addrs = LinkedHashMap<String, String>()
                for (v in to) for (m in EMAIL_ADDR.findAll(v)) addrs.putIfAbsent(m.value.trimEnd('.').lowercase(), m.value.trimEnd('.'))
                if (addrs.isNotEmpty()) return cut(addrs.values.joinToString(", "), 120)
                if (to.isNotEmpty()) return cut(to.map { it.trim(',', ' ', ';') }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.joinToString(", "), 120)
                // phone test 21: never the From line (the signed-in account): an address by a From label or in a From box
                // doesn't count; the first other address on the screen does
                var afterFrom = false
                for (n in screen) {
                    val words = listOfNotNull(n.text?.takeIf { _ -> !n.showingHint }, n.desc).map { it.trim() }
                    if (words.any { FROM_LABEL.matches(it) }) {
                        afterFrom = true
                        continue
                    }
                    val addr = words.firstNotNullOfOrNull { EMAIL_ADDR.find(it)?.value }
                    if (addr == null) continue
                    val fromBox = idTail(n)?.let { FROM_ID.containsMatchIn(it) } == true || words.any { FROM_WORDS.containsMatchIn(it) }
                    if (afterFrom || fromBox) {
                        afterFrom = false
                        continue
                    }
                    return addr
                }
                return null
            }
            CommitKind.CALL -> {
                // the number in the dial pad's field, else a name or number the call screen shows
                screen.firstOrNull { it.editable && !it.showingHint && it.text?.let { t -> PHONE_STRICT.matches(t.trim()) } == true }
                    ?.let { return it.text!!.trim() }
                screen.filter { n -> idTail(n)?.let { DIGITS_ID.containsMatchIn(it) } == true }
                    .firstNotNullOfOrNull { ContactOnScreen.clean(it.text ?: "") }?.let { return it }
                return byWords(screen) ?: titleContact(screen) ?: firstNumber(screen)
            }
            CommitKind.SEND_TEXT -> return titleContact(screen) ?: byWords(screen) ?: toChips(screen) ?: firstNumber(screen)
        }
    }

    private fun titleContact(screen: List<UiNode>): String? =
        ContactOnScreen.pick(screen.map { it.id to (it.text ?: it.desc) })

    /** "Texting with 0000", "Message Asha" in a box's hint or a title. */
    private fun byWords(screen: List<UiNode>): String? {
        for (n in screen) {
            for (s in listOfNotNull(n.hint, if (n.showingHint) n.text else null, if (!n.editable) n.text else null, n.desc)) {
                val t = s.trim()
                if (t.length > 80) continue
                val m = WITH.find(t) ?: MESSAGE_TO.find(t) ?: continue
                val who = ContactOnScreen.clean(m.groupValues[1]) ?: continue
                if (!NOT_RECIPIENT.matches(who)) return who
            }
        }
        return null
    }

    /** A new message's To chips (Google Messages' and Samsung's recipient fields). */
    private fun toChips(screen: List<UiNode>): String? {
        val to = screen.filter { n -> idTail(n)?.let { TO_ID.containsMatchIn(it) } == true }
            .mapNotNull { n -> (n.text?.takeIf { !n.showingHint } ?: n.desc)?.let { ContactOnScreen.clean(it) } }
            .filter { !it.equals("to", true) && !NOT_RECIPIENT.matches(it) }
        return to.distinct().takeIf { it.isNotEmpty() }?.joinToString(", ")
    }

    /** A phone number shown on its own (a conversation with a number, not a contact). */
    private fun firstNumber(screen: List<UiNode>): String? =
        screen.filter { !it.editable }.firstNotNullOfOrNull { n ->
            n.text?.trim()?.takeIf { PHONE_STRICT.matches(it) && it.count { c -> c.isDigit() } >= 3 }
        }

    private val FROM_LABEL = Regex("""(?iu)^(?:from|from:|von|de|da|desde|от|से|发件人|差出人|보낸사람)$""")
    private val FROM_ID = Regex("""(?i)(?:^|[_.:/])(?:from|from_account|from_account_name|from_address|sender|account_address|account_name)(?:$|[_])""")
    private val FROM_WORDS = Regex("""(?iu)^from[:\s]""")
    private val SUBJECT_ID = Regex("""(?i)(?:^|[_.:/])(?:subject|subject_field|subject_text|compose_subject)(?:$|[_])""")
    private val BODY_ID = Regex("""(?i)(?:^|[_.:/])(?:body|compose_body|body_field|wc_body|message_content|composearea_tap_trap_bottom)(?:$|[_])""")

    /** Phone test 21: a new mail's subject, from its Subject box (its own words, not the hint), or null. */
    @JvmStatic
    fun mailSubject(screen: List<UiNode>): String? = screen.firstOrNull { n ->
        idTail(n)?.let { SUBJECT_ID.containsMatchIn(it) } == true && !n.showingHint && !n.text.isNullOrBlank()
    }?.text?.trim()?.takeIf { !it.equals("subject", true) }

    /** Phone test 21: a new mail's words, from its body box (not the hint), or null. */
    @JvmStatic
    fun mailBody(screen: List<UiNode>): String? = screen.firstOrNull { n ->
        idTail(n)?.let { BODY_ID.containsMatchIn(it) } == true && n.editable && !n.showingHint && !n.text.isNullOrBlank()
    }?.text?.trim()?.takeIf { !it.equals("compose email", true) }

    /** The message about to go: the box's own text (not its hint), the focused box first. */
    @JvmStatic
    fun draft(screen: List<UiNode>): String? {
        val boxes = screen.filter { it.editable && !it.showingHint && !it.text.isNullOrBlank() }
        val box = boxes.firstOrNull { it.focused } ?: boxes.lastOrNull() // the compose box sits at the bottom
        return box?.text?.trim()
    }

    /** A payment's amount on the screen: the line with a total, else the last rupee amount. */
    @JvmStatic
    fun amount(screen: List<UiNode>): String? {
        val lines = screen.flatMap { listOfNotNull(it.text, it.desc) }.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 60 }
        val totalAt = lines.indexOfFirst { Regex("""(?iu)(?:order total|grand total|total payable|amount payable|total|to pay)""").containsMatchIn(it) }
        if (totalAt >= 0) {
            lines.getOrNull(totalAt)?.takeIf { PaymentText.hasRupeeAmount(it) || it.any(Char::isDigit) && it.contains('$') }?.let { return it }
            lines.drop(totalAt + 1).take(3).firstOrNull { PaymentText.hasRupeeAmount(it) || Regex("""[$€£]\s?\d""").containsMatchIn(it) }
                ?.let { return lines[totalAt] + " " + it }
        }
        return lines.lastOrNull { PaymentText.hasRupeeAmount(it) }
    }

    private fun screenText(screen: List<UiNode>): String =
        screen.flatMap { listOfNotNull(it.text, it.desc) }.joinToString("\n").take(4000)

    /** For a phone number or name compared across routes (Refusals): digits for a number, else the name. */
    @JvmStatic
    fun whoKey(who: String?): String? {
        val w = who?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val digits = w.filter { it.isDigit() }
        if (PHONE_STRICT.matches(w) && digits.length >= 3) return "n:" + digits.takeLast(10)
        return "c:" + Contact.normName(w)
    }

    @JvmStatic
    fun cut(s: String, max: Int): String = if (s.length <= max) s else s.take(max - 1) + "…"
}
