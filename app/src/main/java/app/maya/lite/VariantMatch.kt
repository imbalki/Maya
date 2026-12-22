package app.maya.lite

/**
 * AG-1, phone test 15 (MacBook Pro M5 48 GB / 1 TB over five stores): which listed product matches the variant the
 * task asks for. RAM, storage, chip (M5, M5 Pro…), model line (Pro / Air) and accessories are read from the words of
 * the task and of each product's title, and compared: an exact match comes first, else the closest, with what differs
 * said ("closest: 24GB RAM (wanted 48GB)"). Pure, for JVM tests.
 */
object VariantMatch {
    /** What a text says of a product: [ramGb], [storageGb], [chip] ("m5"), [chipTier] ("pro", "max"), [line] ("pro", "air"). */
    data class Spec(
        val ramGb: Int? = null,
        val storageGb: Int? = null,
        val chip: String? = null,
        val chipTier: String? = null,
        val line: String? = null,
        val accessory: Boolean = false,
    ) {
        val empty: Boolean get() = ramGb == null && storageGb == null && chip == null && line == null
    }

    /** One product compared with the task's variant: [exact] (nothing differs, nothing missing), what differs. */
    data class Match(val score: Int, val exact: Boolean, val differs: List<String>, val unknown: List<String>) {
        /** The words the model and the table read: "exact match", or "closest: 24GB RAM (wanted 48GB)". */
        val label: String
            get() = when {
                exact -> "exact match"
                differs.isNotEmpty() -> "closest: " + differs.joinToString(", ")
                unknown.isNotEmpty() -> "likely match (" + unknown.joinToString(", ") + " not in the title)"
                else -> "match"
            }
    }

    private val SIZE = Regex("""(?i)(\d{1,4}(?:\.\d)?)\s?(GB|TB)\b""")
    private val STORAGE_AFTER = Regex("""(?i)^\W{0,3}(ssd|storage|hdd|rom|flash|nvme|solid|of storage)""")
    private val RAM_AFTER = Regex("""(?i)^\W{0,3}(ram|unified|memory|lpddr\w*|ddr\w*)""")
    private val CHIP = Regex("""(?i)\bM([1-9])(?:\s*(Pro|Max|Ultra))?(?![\w])""")
    private val SLOPPY_CHIP = Regex("""(?i)\bmac\s?book\s+(?:m\s?)?([1-9])\s+(pro|air)\b""")
    private val LINE = Regex("""(?i)\bmac\s?book\s+(pro|air)\b""")
    private val ACCESSORY = Regex("""(?i)\b(sleeve|case|cover|skin|shell|charger|adapter|adaptor|protector|guard|keyboard cover|""" +
        """bag|backpack|stand|hub|dock|docking|cable|stickers?|decal|film|mouse|pouch|organi[sz]er|replacement|battery for)\b""")

    /** Reads a task's or a title's words. */
    @JvmStatic
    fun parse(text: String): Spec {
        val t = SLOPPY_CHIP.replace(text) { "MacBook ${it.groupValues[2]} M${it.groupValues[1]}" }
        var ram: Int? = null
        var storage: Int? = null
        for (m in SIZE.findAll(t)) {
            val n = m.groupValues[1].toDoubleOrNull() ?: continue
            val tb = m.groupValues[2].equals("TB", true)
            val after = t.substring(m.range.last + 1).take(25)
            val gb = if (tb) (n * 1024).toInt() else n.toInt()
            when {
                tb || STORAGE_AFTER.containsMatchIn(after) || gb >= 256 -> if (storage == null) storage = gb
                RAM_AFTER.containsMatchIn(after) -> ram = gb
                gb in 2..128 -> if (ram == null) ram = gb
            }
        }
        val chip = CHIP.find(t)
        return Spec(
            ramGb = ram, storageGb = storage,
            chip = chip?.let { "m" + it.groupValues[1] },
            chipTier = chip?.groupValues?.get(2)?.lowercase()?.takeIf { it.isNotEmpty() },
            line = LINE.find(t)?.groupValues?.get(1)?.lowercase(),
            accessory = ACCESSORY.containsMatchIn(t),
        )
    }

    /** "48GB", "1TB" as people write them. */
    @JvmStatic
    fun size(gb: Int): String = if (gb >= 1024 && gb % 1024 == 0) "${gb / 1024}TB" else "${gb}GB"

    /** How well a product's [title] matches the task's [want]. */
    @JvmStatic
    fun compare(want: Spec, title: String): Match = compareSpec(want, parse(title))

    /** How well a product whose spec is [have] (its title's, or its title's and its page's) matches [want]. */
    @JvmStatic
    fun compareSpec(want: Spec, have: Spec): Match {
        val differs = mutableListOf<String>()
        val unknown = mutableListOf<String>()
        var score = 100
        if (have.accessory) {
            differs += "an accessory, not the product"
            score -= 200
        }
        if (want.line != null) {
            if (have.line == null) {
                unknown += "model"
                score -= 5
            } else if (have.line != want.line) {
                differs += "MacBook ${cap(have.line)} (wanted ${cap(want.line)})"
                score -= 60
            }
        }
        if (want.chip != null) {
            if (have.chip == null) {
                unknown += "chip"
                score -= 10
            } else if (have.chip != want.chip) {
                differs += "${have.chip.uppercase()} chip (wanted ${want.chip.uppercase()})"
                score -= 40
            } else if (want.chipTier != null && have.chipTier != want.chipTier) {
                differs += chipName(have) + " (wanted " + chipName(want) + ")"
                score -= 15
            }
        }
        if (want.ramGb != null) {
            if (have.ramGb == null) {
                unknown += "RAM"
                score -= 10
            } else if (have.ramGb != want.ramGb) {
                differs += "${size(have.ramGb)} RAM (wanted ${size(want.ramGb)})"
                score -= 25 + minOf(10, kotlin.math.abs(have.ramGb - want.ramGb) / 8)
            }
        }
        if (want.storageGb != null) {
            if (have.storageGb == null) {
                unknown += "storage"
                score -= 10
            } else if (have.storageGb != want.storageGb) {
                differs += "${size(have.storageGb)} storage (wanted ${size(want.storageGb)})"
                score -= 20
            }
        }
        return Match(score, differs.isEmpty() && unknown.isEmpty() && !have.accessory, differs, unknown)
    }

    /** [items] best first (by [title]), each with its match; the order kept for ties. */
    @JvmStatic
    fun <T> rank(want: Spec, items: List<T>, title: (T) -> String): List<Pair<T, Match>> =
        items.map { it to compare(want, title(it)) }.withIndex()
            .sortedWith(compareByDescending<IndexedValue<Pair<T, Match>>> { it.value.second.score }.thenBy { it.index })
            .map { it.value }

    private fun chipName(s: Spec): String = (s.chip ?: "").uppercase() + (s.chipTier?.let { " " + cap(it) } ?: "")

    private fun cap(s: String): String = s.replaceFirstChar { it.uppercase() }
}
