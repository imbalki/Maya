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

    /** Keys and tokens with a known shape (the service's own prefix). */
    private val KNOWN = listOf(
        Regex("""(?<![A-Za-z0-9])sk-or-v\d-[A-Za-z0-9]{16,}"""),                   // OpenRouter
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
        if (text == null || text.length < 13) return text
        var t: String = text
        for (r in KNOWN) t = r.replace(t, KEY)
        t = BEARER.replace(t) { it.groupValues[1] + " " + TOKEN }
        t = HEX.replace(t, TOKEN)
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
