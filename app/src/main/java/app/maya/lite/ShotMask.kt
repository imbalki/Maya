package app.maya.lite

/**
 * AP-1, phone test 13 (the Steps screen's pictures showed an OpenRouter key and a contact's whole phone number): what
 * is blacked out of a screenshot before Maya keeps it or sends it to a model. Each item on the screen whose words the
 * text masks would change (keys, tokens and card numbers: [SecretMask]; phone numbers: [PhoneMask], which keeps the
 * last 4 digits) gets a black box over its bounds, with the masked words written on it. A screen Maya can't read
 * surely, or a lock, password or PIN screen, isn't kept at all: a plain placeholder goes in its place. Step pictures
 * are kept [KEEP_DAYS] days at most. Pure, for JVM tests; the drawing is Android's (ShotRedact).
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
    fun boxes(items: List<Item>, scale: Float, width: Int, height: Int, phones: Boolean = true): List<Box> {
        val out = mutableListOf<Box>()
        for (it in items) {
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
     * Is a placeholder kept instead of the picture? A lock, password or PIN screen ([secret]), or a screen whose items
     * Maya couldn't read ([readable] false: it can't tell what the picture shows).
     */
    @JvmStatic
    fun placeholder(secret: Boolean, readable: Boolean): Boolean = secret || !readable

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
