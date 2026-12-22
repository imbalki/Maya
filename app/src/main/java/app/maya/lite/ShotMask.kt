package app.maya.lite

/**
 * AP-1, phone test 13 (the Steps screen's pictures showed an OpenRouter key and a contact's whole phone number): what
 * is blacked out of a screenshot before Maya keeps it or sends it to a model. Each item on the screen whose words the
 * text masks would change (keys, tokens and card numbers: [SecretMask]; phone numbers: [PhoneMask], which keeps the
 * last 4 digits) gets a black box over its bounds, with the masked words written on it. A screen Maya can't read
 * surely, or a lock, password or PIN screen, isn't kept at all: a plain placeholder goes in its place. Step pictures
 * are kept [KEEP_DAYS] days at most. Pure, for JVM tests; the drawing is Android's (ShotRedact).
 *
 * Known limit (phone test 15): only words the screen reader gives are covered. Numbers drawn inside a picture on the
 * screen (a screenshot shown in a chat, a photo of a card) stay readable in step pictures: covering them would need
 * text recognition on every picture, which is too heavy for this phone. Step pictures stay on the phone and go after
 * [KEEP_DAYS] days.
 */
object ShotMask {
    /** Days a step's pictures are kept. */
    const val KEEP_DAYS = 7

    /** The words on a placeholder picture. */
    const val PLACEHOLDER = "Private screen: picture not kept"

    /** One item of the screen: its words (text, description or hint) and its bounds in screen pixels. */
    data class Item(val text: String?, val left: Int, val top: Int, val right: Int, val bottom: Int)

    /** A black box to draw, in the picture's pixels, with the masked words to write on it. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int, val label: String)

    /**
     * The words that go over an item's [text], or null when nothing in it needs hiding. [phones]: phone numbers too
     * (Maya's own records); false keeps them (a screenshot the user asked to send keeps the numbers it shows).
     */
    @JvmStatic
    fun cover(text: String?, phones: Boolean = true): String? {
        if (text.isNullOrBlank()) return null
        val masked = (if (phones) PhoneMask.forChat(text) else SecretMask.mask(text)) ?: return null
        if (masked == text) return null
        val one = masked.replace(Regex("\\s+"), " ").trim()
        return if (one.length > 60) one.take(59) + "\u2026" else one
    }

    /**
     * The boxes for these items, in the picture's pixels ([scale]: picture pixels per screen pixel), clipped to the
     * picture ([width] x [height]) and a little larger than the item, so no edge of a digit shows.
     */
    @JvmStatic
    @JvmOverloads
    fun boxes(items: List<Item>, scale: Float, width: Int, height: Int, phones: Boolean = true, said: String? = null): List<Box> {
        val out = mutableListOf<Box>()
        for (it in items) {
            // AP-1, phone test 21: what the user typed in their own message (their own mail address) stays readable
            if (typedByUser(it.text, said)) continue
            val label = cover(it.text, phones) ?: continue
            if (it.right <= it.left || it.bottom <= it.top) continue
            val l = maxOf(0, Math.floor(it.left * scale.toDouble()).toInt() - PAD)
            val t = maxOf(0, Math.floor(it.top * scale.toDouble()).toInt() - PAD)
            val r = minOf(width, Math.ceil(it.right * scale.toDouble()).toInt() + PAD)
            val b = minOf(height, Math.ceil(it.bottom * scale.toDouble()).toInt() + PAD)
            if (r <= l || b <= t) continue
            val box = Box(l, t, r, b, label)
            if (out.none { o -> o.left == l && o.top == t && o.right == r && o.bottom == b }) out += box
        }
        return out
    }

    private const val PAD = 2

    /**
     * AP-1, phone test 21: are these words ones the user typed in their own message ([said]: the task)? The whole item
     * appears in it (case and spacing don't matter), or every phone number in it is one the user typed. Such an item
     * isn't covered in a picture the user asked for (their own mail address in a mail's To line stays readable).
     */
    @JvmStatic
    fun typedByUser(text: String?, said: String?): Boolean {
        if (text.isNullOrBlank() || said.isNullOrBlank()) return false
        val t = text.lowercase().replace(Regex("\\s+"), " ").trim()
        val s = said.lowercase().replace(Regex("\\s+"), " ")
        // (a key or card number is never kept, even if pasted in the message)
        if (SecretMask.mask(text) != text) return false
        if (t.length >= 3 && s.contains(t)) return true
        val nums = PhoneMask.numbersIn(text)
        return nums.isNotEmpty() && PhoneMask.numbersIn(said).containsAll(nums)
    }

    /**
     * Is a placeholder kept instead of the picture? A lock, password or PIN screen ([secret]), or a screen whose items
     * Maya couldn't read ([readable] false: it can't tell what the picture shows).
     */
    @JvmStatic
    fun placeholder(secret: Boolean, readable: Boolean): Boolean = secret || !readable

    /**
     * AP-1, phone test 14: the masking version a run folder's pictures and words were saved with (its "masked" file).
     * 1: keys, tokens, card numbers and phone numbers (phone test 13); 2: phone numbers also with no-break spaces and
     * Unicode dashes. A folder with an older mark (or none) has its pictures deleted and its words masked again, once.
     */
    const val MASK_VERSION = 2

    /** Does a run folder with this "masked" file's text ([mark], null: none) need its pictures deleted and words re-masked? */
    @JvmStatic
    fun stale(mark: String?): Boolean = (mark?.trim()?.toIntOrNull() ?: 0) < MASK_VERSION

    /**
     * One line of a run's steps.jsonl ({"label":…,"result":…}) with its words masked again (keys, tokens, card numbers;
     * phone numbers by their last 4 digits). A line that isn't JSON is masked as text.
     */
    @JvmStatic
    fun remaskLine(line: String): String {
        if (line.isBlank()) return line
        return try {
            val o = org.json.JSONObject(line)
            for (k in listOf("label", "result")) if (o.has(k)) o.put(k, PhoneMask.forChat(o.optString(k)) ?: "")
            o.toString()
        } catch (e: Exception) {
            PhoneMask.forChat(line) ?: line
        }
    }

    /**
     * Of a chat's run folders (named by the time the run started, in ms), those older than [days] at [now]: deleted
     * with their pictures. A folder whose name isn't a time is left alone.
     */
    @JvmStatic
    @JvmOverloads
    fun expiredRuns(names: List<String>, now: Long, days: Int = KEEP_DAYS): List<String> {
        val limit = now - days * 24L * 60 * 60 * 1000
        return names.filter { n -> n.toLongOrNull()?.let { it < limit } == true }
    }
}
