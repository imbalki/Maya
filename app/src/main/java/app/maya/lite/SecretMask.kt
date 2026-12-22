package app.maya.lite

/**
 * AP-1, phone test 11 (the quick helper read an OpenRouter key that was visible in a WhatsApp chat and sent it to the
 * model as screen text): before any screen text, accessibility tree, web page or OCR text goes to a model, strings
 * that look like API keys, tokens or card numbers are replaced with a short placeholder. Pure and idempotent, so it
 * runs on every read (Tools' results for agents, and Maya's own helper) and has JVM tests.
 *
 * Kept narrow on purpose: product names, links, prices, phone numbers and order ids still reach the model, because
 * the helper needs them to do its work.
 */
object SecretMask {
    const val KEY = "[hidden key]"
    const val TOKEN = "[hidden token]"
    const val CARD = "[hidden card number]"

    /**
     * Phone test 12 (the key leaked again): an OpenRouter key as WhatsApp shows it. The prefix and whatever follows
     * it, also when the read cut it short (an ellipsis, the end of a node or of a line Maya clipped), and hex groups
     * after it that a line break or spaces split off (a pasted key wraps, or is typed in groups). The prefix alone
     * is enough: a key cut after 9 characters still never reaches a model.
     */
    private val OPENROUTER = Regex(
        """(?i)(?<![A-Za-z0-9])sk-or-v\d+-?[A-Za-z0-9]*(?:(?:[ \t\u00A0]|\r?\n){1,3}(?=[0-9a-f]*\d)[0-9a-f]{4,}(?![A-Za-z0-9]))*(?:\.{3}|\u2026)?""",
    )

    /** Zero-width spaces, joiners, direction marks and soft hyphens an app put inside a key (between key characters). */
    private val INVISIBLE_IN_WORD = Regex("""(?<=[A-Za-z0-9\-])[\u200B-\u200F\u2060\uFEFF\u00AD]+(?=[A-Za-z0-9\-])""")

    /**
     * A piece of a key that a read split into two items (a bubble wrapped over two text nodes): 16 or more hex digits
     * with both digits and letters. Order ids, prices and phone numbers have no a-f letters among their digits.
     */
    private val HEX_PIECE = Regex("""(?<![A-Za-z0-9])(?=[0-9a-fA-F]*[a-fA-F])(?=[0-9a-fA-F]*\d)[0-9a-fA-F]{16,}(?![A-Za-z0-9])""")

    /** Keys and tokens with a known shape (the service's own prefix). */
    private val KNOWN = listOf(
        Regex("""(?<![A-Za-z0-9])sk-(?:proj-|ant-(?:api\d\d-)?|svcacct-)?(?=[A-Za-z0-9_\-]*[A-Za-z0-9]{16})[A-Za-z0-9_\-]{20,}"""), // OpenAI, Anthropic and the like
        Regex("""(?<![A-Za-z0-9])(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}"""),      // GitHub tokens
        Regex("""(?<![A-Za-z0-9])github_pat_[A-Za-z0-9_]{20,}"""),
        Regex("""(?<![A-Za-z0-9])glpat-[A-Za-z0-9_\-]{16,}"""),                     // GitLab
        Regex("""AIza[0-9A-Za-z_\-]{30,}"""),                       // Google API keys
        Regex("""xox[abprs]-[A-Za-z0-9\-]{10,}"""),                 // Slack
        Regex("""\b(?:AKIA|ASIA)[0-9A-Z]{16}\b"""),                 // AWS access key ids
        Regex("""\bhf_[A-Za-z0-9]{20,}"""),                         // Hugging Face
        Regex("""\b(?:sk|pk|rk)_(?:live|test)_[A-Za-z0-9]{16,}"""), // Stripe
        Regex("""\bgsk_[A-Za-z0-9]{20,}"""),                        // Groq
        Regex("""\bpplx-[A-Za-z0-9]{20,}"""),                       // Perplexity
        Regex("""\beyJ[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}"""), // JWTs
    )

    /** "Bearer <token>" and "Authorization: <token>". */
    private val BEARER = Regex("""(?i)\b(bearer|authorization:)\s+[A-Za-z0-9._~+/=\-]{12,}""")

    /** A long hex string (a key, a hash used as a secret): 32 or more hex digits. */
    private val HEX = Regex("""(?<![A-Za-z0-9])[0-9a-fA-F]{32,}(?![A-Za-z0-9])""")

    /** A candidate token: 32 or more key characters in one word. */
    private val LONG_WORD = Regex("""(?<![A-Za-z0-9_\-+/=])[A-Za-z0-9_\-+/]{32,}={0,2}(?![A-Za-z0-9_\-+/=])""")

    /** Inside a token: one run of 24 or more base64 characters (no -, _ or /), which slugs and links don't have. */
    private val RUN = Regex("""[A-Za-z0-9+]{24,}""")

    /** Card-like: 13 to 19 digits, maybe in groups split by spaces or dashes. */
    private val CARD_LIKE = Regex("""(?<![\d])\d(?:[ \-]?\d){12,18}(?![\d])""")

    /** [text] with every key, token and card number replaced. Null stays null. */
    @JvmStatic
    fun mask(text: String?): String? {
        if (text == null || text.length < 9) return text
        var t: String = text
        if (t.any { it in '\u200B'..'\u200F' || it == '\u2060' || it == '\uFEFF' || it == '\u00AD' }) t = INVISIBLE_IN_WORD.replace(t, "")
        t = OPENROUTER.replace(t, KEY)
        for (r in KNOWN) t = r.replace(t, KEY)
        t = BEARER.replace(t) { it.groupValues[1] + " " + TOKEN }
        t = HEX.replace(t, TOKEN)
        t = HEX_PIECE.replace(t, TOKEN)
        t = LONG_WORD.replace(t) { m -> if (looksLikeToken(m.value)) TOKEN else m.value }
        t = CARD_LIKE.replace(t) { m -> if (cardNumber(m.value)) CARD else m.value }
        return t
    }

    /** The same, for Java callers that never pass null. */
    @JvmStatic
    fun maskText(text: String): String = mask(text) ?: text

    /** Does this long word read as a random token (not a slug, a path or a word)? */
    @JvmStatic
    fun looksLikeToken(w: String): Boolean {
        if (w.contains("/") && w.split('/').all { it.length < 24 }) return false // a path
        val run = RUN.findAll(w).map { it.value }.maxByOrNull { it.length } ?: return false
        return run.any { it.isDigit() } && run.any { it.isUpperCase() } && run.any { it.isLowerCase() }
    }

    /** 13 to 19 digits that pass the Luhn check (a card number). */
    @JvmStatic
    fun cardNumber(s: String): Boolean {
        val d = s.filter { it.isDigit() }
        if (d.length !in 13..19) return false
        if (d.all { it == d[0] }) return false
        var sum = 0
        var dbl = false
        for (i in d.length - 1 downTo 0) {
            var n = d[i] - '0'
            if (dbl) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            dbl = !dbl
        }
        return sum % 10 == 0
    }
}

/**
 * Phone test 12: full phone numbers in Maya's chat (the steps list, "Calling big friend (+91…)") show only their
 * last 4 digits. 10 to 15 digits, maybe in groups split by spaces (also no-break ones), dashes, dots or brackets;
 * dates, times, prices, coordinates and long order numbers stay as they are. Pure and idempotent, for JVM tests.
 *
 * AP-1, phone test 14 (a contact card's whole number reached the model and the chat): [forModel] masks every number
 * in what goes to a model or into Maya's answer, except the numbers the user typed in their own message for this
 * task ([numbersIn] of it), and except digits inside a web address (a product's link), which aren't phone numbers
 * there (a wa.me or tel: link's number is still masked).
 */
object PhoneMask {
    const val DOTS = "\u2022\u2022\u2022\u2022"

    // separators: space, no-break spaces, dashes (also Unicode hyphens and the en dash), dots, brackets
    private const val SEP = """ \-.()\u00A0\u2007\u202F\u2010\u2011\u2012\u2013"""
    private val CANDIDATE = Regex("""(?<![\w+])\+?\d[\d$SEP]{7,18}\d(?![\w])""")
    private val DATE = Regex("""^\d{4}[-./]\d{1,2}[-./]\d{1,2}.*""")
    private val GAP = Regex("""[$SEP]{3,}""")

    /** [text] with every full phone number shown as its last 4 digits. Null stays null. */
    @JvmStatic
    fun mask(text: String?): String? {
        if (text == null || text.count { it.isDigit() } < 10) return text
        return CANDIDATE.replace(text) { m -> short(m.value) ?: m.value }
    }

    /** The same, for Java callers that never pass null. */
    @JvmStatic
    fun maskText(text: String): String = mask(text) ?: text

    /** One number as the chat shows it ("••••3210"), or null when [s] isn't a phone number. */
    @JvmStatic
    fun short(s: String): String? {
        val d = s.filter { it.isDigit() }
        if (d.length !in 10..15 || DATE.matches(s) || s.contains("..") || GAP.containsMatchIn(s)) return null
        return DOTS + d.takeLast(4)
    }

    /** For the chat: keys, tokens and card numbers hidden, phone numbers cut to their last 4 digits. */
    @JvmStatic
    fun forChat(text: String?): String? = mask(SecretMask.mask(text))

    /** The key a number is compared by: its last 10 digits (+91 98765 43210 and 098765-43210 are the same number). */
    @JvmStatic
    fun key(number: String): String = number.filter { it.isDigit() }.takeLast(10)

    /** AP-1, phone test 14: the phone numbers in [text] (the user's own message for the task), by [key]. */
    @JvmStatic
    fun numbersIn(text: String?): Set<String> {
        if (text == null || text.count { it.isDigit() } < 10) return emptySet()
        return CANDIDATE.findAll(text).filter { short(it.value) != null }.map { key(it.value) }.toSet()
    }

    /**
     * AP-1, phone test 14: [text] with every phone number but the [keep] ones (by [key]) cut to its last 4 digits;
     * digits inside a web address stay (a product's link), but a wa.me, WhatsApp or tel: link's number is masked.
     */
    @JvmStatic
    @JvmOverloads
    fun maskExcept(text: String?, keep: Set<String> = emptySet()): String? {
        if (text == null || text.count { it.isDigit() } < 10) return text
        return CANDIDATE.replace(text) { m ->
            val short = short(m.value)
            when {
                short == null -> m.value
                key(m.value) in keep -> m.value
                inLink(text, m.range.first) -> m.value
                else -> short
            }
        }
    }

    /** For a model, or Maya's answer in the chat: keys, tokens and card numbers hidden, and [maskExcept]. */
    @JvmStatic
    @JvmOverloads
    fun forModel(text: String?, keep: Set<String> = emptySet()): String? = maskExcept(SecretMask.mask(text), keep)

    /** The same, for callers that never pass null. */
    @JvmStatic
    @JvmOverloads
    fun forModelText(text: String, keep: Set<String> = emptySet()): String = forModel(text, keep) ?: text

    private val PHONE_LINK = Regex("""(?i)(wa\.me|whatsapp|phone=|tel:|sms:|smsto:|callto:)""")

    /** Is the number at [at] part of a web address (not a phone link)? */
    private fun inLink(text: String, at: Int): Boolean {
        var start = at
        while (start > 0 && !text[start - 1].isWhitespace() && text[start - 1] != '"' && text[start - 1] != '(') start--
        val before = text.substring(start, at)
        if (!(before.contains("://") || before.startsWith("www.", ignoreCase = true))) return false
        return !PHONE_LINK.containsMatchIn(before)
    }
}
