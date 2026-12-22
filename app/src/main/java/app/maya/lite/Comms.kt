package app.maya.lite

import java.text.Normalizer
import java.util.Locale

/** What the quick helper is about to do for the user: a call, an SMS, or a WhatsApp message (AP-1, AP-6). */
enum class CommsKind { CALL, SMS, WHATSAPP }

/**
 * AG-1, AP-2: who a call or a text goes to. A name the user gave is looked up in the phone's contacts and used only
 * when it points to exactly one person; with more than one, Maya asks which one (it never picks for the user). Pure.
 */
object ContactMatch {
    sealed class Match {
        data class One(val name: String, val number: String) : Match()
        data class Many(val people: List<Pair<String, String>>) : Match()
        object None : Match()
    }

    /** At most this many people go on the question card (it holds four answers; the last is "None of these"). */
    const val MAX_ASKED = 3
    const val NONE_OF_THESE = "None of these"

    /** A name as compared: case, width, accents' forms and spacing don't matter. */
    @JvmStatic
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC).trim()
        .replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

    /** A number as dialled: digits, and a leading +. */
    @JvmStatic
    fun digits(n: String): String {
        val t = n.trim()
        val d = t.filter { it.isDigit() }
        return if (t.startsWith("+")) "+$d" else d
    }

    /**
     * [found]: the contacts whose name contains [query] (name, number). One person (the same name and number counted
     * once) is One; a name that is exactly [query] wins over longer names that only contain it, when it is the only
     * such name with one number; otherwise Many, for the user to choose; nothing is None.
     */
    @JvmStatic
    fun pick(query: String, found: List<Pair<String, String>>): Match {
        val people = found.map { it.first.trim() to digits(it.second) }
            .filter { it.first.isNotEmpty() && it.second.count { c -> c.isDigit() } >= 3 }
            .distinctBy { norm(it.first) to same(it.second) }
        if (people.isEmpty()) return Match.None
        if (people.size == 1) return Match.One(people[0].first, people[0].second)
        val q = norm(query)
        // phone test 13: two contacts saved under one number ("big friend" and "My Jio") are one person: the name the
        // user typed, else the first
        if (people.map { same(it.second) }.distinct().size == 1) {
            val name = preferName(people.map { it.first }, query) ?: people[0].first
            return Match.One(name, people.first { it.first == name }.second)
        }
        val exact = people.filter { norm(it.first) == q }
        if (exact.size == 1) return Match.One(exact[0].first, exact[0].second)
        // one person whose whole words are the query ("Ravi" in "Ravi Kumar", not in "Ravindra")
        if (exact.isEmpty() && q.isNotEmpty()) {
            val words = Regex("(^|\\s)" + Regex.escape(q) + "($|\\s)")
            val byWord = people.filter { words.containsMatchIn(norm(it.first)) }
            if (byWord.size == 1) return Match.One(byWord[0].first, byWord[0].second)
        }
        return Match.Many(if (exact.size > 1) exact else people)
    }

    /**
     * Phone test 13 (the card named "My Jio" though the user asked for "big friend", both saved under one number):
     * of the names saved under one number, the one the user's own words name (whole words, the longest first), else
     * the first; null when there are none.
     */
    @JvmStatic
    fun preferName(names: List<String>, said: String?): String? {
        val clean = names.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (clean.size <= 1) return clean.firstOrNull()
        val words = " " + norm(said.orEmpty()).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim() + " "
        val hit = clean.sortedByDescending { it.length }.firstOrNull { n ->
            val k = norm(n).replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            k.isNotEmpty() && words.contains(" $k ")
        }
        return hit ?: clean.first()
    }

    /** One number however it was written: "+91 98765 43210", "098765 43210" and "9876543210" are the same. */
    @JvmStatic
    fun same(number: String): String = number.filter { it.isDigit() }.takeLast(10)

    /** How a person shows on the question card: name and number (the user can tell two "Ravi"s apart). */
    @JvmStatic
    fun label(p: Pair<String, String>): String = "${p.first} (${p.second})"

    /** The question card's answers for [m]: up to three people, then "None of these". */
    @JvmStatic
    fun options(m: Match.Many): List<String> = m.people.take(MAX_ASKED).map { label(it) } + NONE_OF_THESE

    @JvmStatic
    fun question(query: String, m: Match.Many): String =
        if (m.people.size > MAX_ASKED) "Several contacts match \u201c$query\u201d. Which one? (Or type the full name or the number.)"
        else "Which \u201c$query\u201d do you mean?"

    /** The person the user picked on that card (the button, or the name or number typed), or null. */
    @JvmStatic
    fun answer(result: String, m: Match.Many): Pair<String, String>? {
        val t = result.trim()
        if (!t.startsWith("ANSWER", ignoreCase = true)) return null
        val said = t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.')
        val n = norm(said)
        if (n.isEmpty() || n == norm(NONE_OF_THESE)) return null
        m.people.firstOrNull { norm(label(it)) == n }?.let { return it }
        val d = said.filter { it.isDigit() }
        if (d.length >= 5) m.people.firstOrNull { it.second.endsWith(d) || d.endsWith(it.second.filter { c -> c.isDigit() }) }?.let { return it }
        val byName = m.people.filter { norm(it.first) == n }
        return byName.singleOrNull()
    }
}

/**
 * AP-1 / AG-1: which SIM a call or an SMS goes from on a dual-SIM phone. The phone's default for calls (or texts) is
 * used when there is one; with none set ("Ask every time") Maya asks which SIM. Pure.
 */
object Sims {
    /** One SIM: [id] the subscription's id, [label] as the user knows it ("SIM 1 · Jio"). */
    data class Sim(val id: String, val label: String, val isDefault: Boolean = false)

    sealed class Choice {
        /** Maya doesn't know the SIMs (one SIM, or not allowed to look): Android uses its own default or asks. */
        object UseSystem : Choice()
        data class Use(val sim: Sim) : Choice()
        data class Ask(val sims: List<Sim>) : Choice()
    }

    @JvmStatic
    fun choose(sims: List<Sim>): Choice {
        val list = sims.distinctBy { it.id }
        return when {
            list.isEmpty() -> Choice.UseSystem
            list.size == 1 -> Choice.Use(list[0])
            else -> list.firstOrNull { it.isDefault }?.let { Choice.Use(it) } ?: Choice.Ask(list)
        }
    }

    @JvmStatic
    fun question(kind: CommsKind): String =
        if (kind == CommsKind.CALL) "Which SIM should Maya call from?" else "Which SIM should Maya send the SMS from?"

    @JvmStatic
    fun options(sims: List<Sim>): List<String> = sims.take(4).map { it.label }

    /** The SIM the user picked ("SIM 2", "Jio", "2", or the button), or null. */
    @JvmStatic
    fun answer(result: String, sims: List<Sim>): Sim? {
        val t = result.trim()
        if (!t.startsWith("ANSWER", ignoreCase = true)) return null
        val said = ContactMatch.norm(t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.'))
        if (said.isEmpty()) return null
        sims.firstOrNull { ContactMatch.norm(it.label) == said }?.let { return it }
        val slot = Regex("^(sim\\s*)?(\\d)$").find(said)?.groupValues?.get(2)
        if (slot != null) sims.firstOrNull { Regex("(?i)\\bsim\\s*$slot\\b").containsMatchIn(it.label) }?.let { return it }
        return sims.filter { ContactMatch.norm(it.label).contains(said) }.singleOrNull()
    }

    /** "SIM 1 · Jio": the slot (from 0) and the carrier's name as Android gives it. */
    @JvmStatic
    fun label(slot: Int, name: String?): String {
        val n = name?.trim()?.takeIf { it.isNotEmpty() && !Regex("(?i)^sim\\s*\\d$").matches(it) }
        return if (n == null) "SIM ${slot + 1}" else "SIM ${slot + 1} \u00b7 $n"
    }
}

/**
 * AP-1, AG-1: WhatsApp's own link that opens the chat with a number and the words already in the box. Maya then taps
 * Send on the screen (after the user's OK on Maya's card). Pure.
 */
object WhatsAppLink {
    /** The number as WhatsApp wants it: country code and number, digits only ("+91 98765-43210" → "919876543210"). */
    @JvmStatic
    fun number(international: String): String? {
        val t = international.trim()
        var d = t.filter { it.isDigit() }
        if (!t.startsWith("+") && d.startsWith("00")) d = d.drop(2)
        else if (!t.startsWith("+")) return null // no country code: WhatsApp would guess wrong
        return d.takeIf { it.length in 8..15 }
    }

    /** whatsapp://send?phone=…&text=… (null when the number has no country code). */
    @JvmStatic
    fun build(international: String, text: String): String? {
        val n = number(international) ?: return null
        return "whatsapp://send?phone=$n&text=" + enc(text)
    }

    /** https://wa.me/…?text=… : the same chat by the web link, for when WhatsApp's own link isn't handled. */
    @JvmStatic
    fun web(international: String, text: String): String? {
        val n = number(international) ?: return null
        return "https://wa.me/$n?text=" + enc(text)
    }

    private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}

/** AP-1, AP-2: the words on Maya's card for a call or a text (who, and the exact words). Pure. */
object CommsCard {
    @JvmStatic
    fun text(kind: CommsKind, label: String, words: String?): String = when (kind) {
        CommsKind.CALL -> "Call $label"
        CommsKind.SMS -> "Send an SMS to $label:\n\u201c${words.orEmpty()}\u201d"
        CommsKind.WHATSAPP -> "Send a WhatsApp message to $label:\n\u201c${words.orEmpty()}\u201d"
    }
}
