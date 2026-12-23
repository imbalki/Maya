package app.maya.lite

/**
 * AG-1, r36 item 4 (phone run 29: "take a screnshot …" was read as an app called "screnshot"): common misspellings of
 * the app and action words Maya's own rules look for ("screnshot", "watsapp", "gmal", "googel keep"), written as the
 * words meant before anything reads the task (the one-step gate, the split's gate, the planner, the model). Words in
 * quotes are the user's own and stay exactly as typed; so does every word that isn't such a misspelling. Pure, for JVM
 * tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object TaskWords {
    private val QUOTED = Regex("""(?s)["\u201C].*?["\u201D]""")

    private val WORD = Regex("""\p{L}+""")

    /** Two-word misspellings ("wats app", "googel keep", "kep note"), each with the words meant. */
    private val PAIRS: List<Pair<Regex, String>> = listOf(
        Regex("""(?iu)(?<![\p{L}])wh?att?s?\s+ap{1,2}(?![\p{L}])""") to "WhatsApp",
        Regex("""(?iu)(?<![\p{L}])(?:googel|gogle|googl|goggle|gooogle|googlr)\s+(?:keep|kep|keap)(?![\p{L}])""") to "Google Keep",
        Regex("""(?iu)(?<![\p{L}])google\s+(?:kep|keap|kepp)(?![\p{L}])""") to "Google Keep",
        Regex("""(?iu)(?<![\p{L}])(?:kep|keap|kepp)\s+(note|notes)(?![\p{L}])""") to "Keep $1",
        Regex("""(?iu)(?<![\p{L}])scre+n\s+sho+t(s?)(?![\p{L}])""") to "screenshot$1",
    )

    /** One-word misspellings Maya knows exactly (words too short or too near real words for the distance check). */
    private val EXACT: Map<String, String> = mapOf(
        "gmal" to "Gmail", "gmial" to "Gmail", "gamil" to "Gmail", "gmali" to "Gmail", "gmil" to "Gmail", "gmaill" to "Gmail",
        "gmai" to "Gmail", "gmaul" to "Gmail", "gnail" to "Gmail",
        "emial" to "email", "emal" to "email", "emaill" to "email", "eamil" to "email", "emali" to "email",
        "sned" to "send", "sedn" to "send", "semd" to "send",
        "mesage" to "message", "messge" to "message", "mesaage" to "message", "messsage" to "message", "meesage" to "message",
        "whatsaap" to "WhatsApp", "watsap" to "WhatsApp", "whatsap" to "WhatsApp", "watsapp" to "WhatsApp", "whtsapp" to "WhatsApp",
        "whatapp" to "WhatsApp", "whatspp" to "WhatsApp", "watspp" to "WhatsApp", "wtsapp" to "WhatsApp",
    )

    /** Words a near-miss check would wrongly change. */
    private val REAL = setOf("screenshot", "screenshots", "whatsapp", "whatsup", "massage", "message", "messages")

    /** Long words matched by spelling distance: a word at most two edits from one of these is that word. */
    private val NEAR: List<Pair<String, String>> = listOf("screenshot" to "screenshot", "whatsapp" to "WhatsApp")

    /** [task] with its misspelled app and action words written as meant (quoted words as typed). */
    @JvmStatic
    fun normalize(task: String?): String {
        val t = task.orEmpty()
        if (t.isBlank()) return t
        // the quoted parts as they are; each part between them normalized
        val out = StringBuilder()
        var at = 0
        for (q in QUOTED.findAll(t)) {
            out.append(fix(t.substring(at, q.range.first)))
            out.append(q.value)
            at = q.range.last + 1
        }
        out.append(fix(t.substring(at)))
        return out.toString()
    }

    /** Does [task] hold a misspelling [normalize] writes as meant? */
    @JvmStatic
    fun misspelled(task: String?): Boolean = normalize(task) != task.orEmpty()

    private fun fix(part: String): String {
        var p = part
        for ((r, w) in PAIRS) p = r.replace(p, w)
        return WORD.replace(p) { m -> word(m.value) ?: m.value }
    }

    /** The word [w] means, or null when it is no misspelling Maya knows. */
    private fun word(w: String): String? {
        val l = w.lowercase()
        EXACT[l]?.let { return it }
        if (l in REAL || l.length < 6) return null
        for ((target, meant) in NEAR) {
            // (a plural first: "screnshots" is screenshots)
            if (target == "screenshot" && l.endsWith("s") && l.length > 7) {
                val b = l.dropLast(1)
                if (b != target && distance(b, target) <= 2) return meant + "s"
            }
            if (l != target && distance(l, target) <= 2) return meant
        }
        return null
    }

    /** Edit distance with a swap of two letters side by side as one edit (Damerau, optimal string alignment). */
    @JvmStatic
    fun distance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 2) return 3
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
