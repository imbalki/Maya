package app.maya.lite

/**
 * AG-1, phone test 23 (Amazon, Flipkart and Reliance Digital came back "not found" for the iPhone 17 Pro 256 GB in two
 * runs, and Apple's row named an iPhone 18 Pro Max): which store listing is the product the user chose, read from its
 * words and, where those are short, from its address's words ("/apple-iphone-17-pro-deep-blue-256-gb/p/itm…"). The
 * model is compared as a whole and never loosely: "iPhone 17 Pro" is never the 17, the 17 Pro Max or the 18 Pro; the
 * storage by its size. Punctuation and brackets don't matter ("Apple iPhone 17 Pro (256 GB) - Deep Blue",
 * "iPhone 17 Pro, 256GB, Deep Blue", "iPhone 17Pro 256GB"). Pure, for JVM tests.
 */
object StoreMatch {
    private val PUNCT = Regex("[^\\p{L}\\p{N}+]+")
    private val GLUED_TIER = Regex("(?i)(\\d)(pro|max|plus|mini|ultra|air)\\b")

    /** A listing's words with punctuation as spaces and a glued tier apart ("17Pro" → "17 Pro"). */
    @JvmStatic
    fun norm(s: String): String = GLUED_TIER.replace(s.replace(PUNCT, " "), "$1 $2").replace(Regex("\\s+"), " ").trim()

    /** The words of a store address's product slug ("/apple-iphone-17-pro-deep-blue-256-gb/p/itm…" → "apple iphone 17 pro deep blue 256 gb"). */
    @JvmStatic
    fun slugWords(url: String?): String {
        val u = url?.trim().orEmpty()
        if (u.isEmpty()) return ""
        val path = u.substringAfter("://", u).substringAfter('/', "").substringBefore('?').substringBefore('#')
        val seg = path.split('/').filter { it.length >= 8 && it.count { c -> c == '-' } >= 2 }.maxByOrNull { it.length } ?: return ""
        return java.net.URLDecoder.decode(seg.replace("+", " "), "UTF-8").replace('-', ' ').replace('_', ' ').trim()
    }

    /** What a listing is: its words first, then its address's words for what the words don't say (model, storage). */
    @JvmStatic
    @JvmOverloads
    fun spec(words: String, href: String = ""): VariantMatch.Spec {
        val w = VariantMatch.parse(norm(words))
        val slug = slugWords(href)
        if (slug.isEmpty() || (w.model != null && w.storageGb != null)) return w
        val s = VariantMatch.parse(norm(slug))
        return w.copy(
            model = w.model ?: s.model,
            storageGb = w.storageGb ?: s.storageGb,
            accessory = w.accessory || s.accessory,
        )
    }

    /** How a listing compares with the phone the user chose. */
    enum class Fit {
        /** The same model and the same storage. */
        EXACT,

        /** The same model; its storage isn't shown (its page says). */
        SIZE_UNKNOWN,

        /** The same model with another storage. */
        OTHER_SIZE,

        /** Another model, another generation, an accessory, or no model named at all. */
        OTHER,
    }

    /** How the listing ([words], [href]) compares with [model] ("iPhone 17 Pro") and [storageGb] (null: any). */
    @JvmStatic
    fun fit(words: String, href: String, model: String, storageGb: Int?): Fit {
        val s = spec(words, href)
        if (s.accessory || s.model == null || !s.model.equals(model.trim(), ignoreCase = true)) return Fit.OTHER
        if (storageGb == null) return Fit.EXACT
        return when (s.storageGb) {
            null -> Fit.SIZE_UNKNOWN
            storageGb -> Fit.EXACT
            else -> Fit.OTHER_SIZE
        }
    }

    /** Is the listing the same phone model as [model] (never another generation or tier, never an accessory)? */
    @JvmStatic
    @JvmOverloads
    fun sameModel(words: String, model: String, href: String = ""): Boolean = fit(words, href, model, null) == Fit.EXACT

    /**
     * The exact variant a price is for, as people say it: "iPhone 17 Pro 256GB" (the listing's model and storage),
     * "iPhone 17 Pro" when the listing shows no storage; "" when it names no phone model.
     */
    @JvmStatic
    @JvmOverloads
    fun variant(words: String, href: String = ""): String {
        val s = spec(words, href)
        val m = s.model ?: return ""
        return m + (s.storageGb?.let { " " + VariantMatch.size(it) } ?: "")
    }
}

/**
 * AG-1, phone test 23: a store page that is a robot check, not the store's page ("Enter the characters you see below",
 * "Are you a human?", "Press & Hold", "Access Denied … Reference #", "Just a moment…"). Its row then says so (never
 * "not found"). A long page of results that mentions one of these words far down is not one. Pure.
 */
object BotCheck {
    /** The row's words for a store whose page was a robot check. */
    const val NOTE = "blocked by a robot check"

    private val WORDS = Regex(
        """(?i)\bcaptcha\b|\bnot a robot\b|\bare you (a )?(human|robot)\b|\bverify (that )?you('re| are) (a )?human\b|""" +
            """\benter the characters you see\b|\btype the characters you see\b|\bunusual traffic\b|\bautomated (access|queries|requests|traffic)\b|""" +
            """\bpress (&|and) hold\b|\bchecking (if the site connection is secure|your browser)\b|\bjust a moment\.\.\.|\baccess denied\b|""" +
            """\brequest (was )?blocked\b|\bpardon our interruption\b|\bbot (detection|protection|check)\b|\byou have been blocked\b""",
    )

    /** The robot check's words on the page ([title], [text]), or null when the page isn't one. */
    @JvmStatic
    fun reason(title: String?, text: String?): String? {
        WORDS.find(title.orEmpty())?.let { return it.value.trim() }
        val t = text.orEmpty()
        // (a page of results is long; a robot check says so near its top and has little else)
        if (t.length > 4_000) return null
        return WORDS.find(t.take(1_500))?.value?.trim()
    }
}

/**
 * AG-1, phone test 23 (Maya asked which iPhone 17 but never which storage, and searched for 256 GB): the storage sizes
 * a phone model is sold in, so the storage question always has the model's real options even when the store pages
 * read before it list only one. Pure.
 */
object VariantOptions {
    private val KNOWN: Map<String, List<Int>> = mapOf(
        "iphone 17" to listOf(256, 512),
        "iphone 17e" to listOf(256, 512),
        "iphone air" to listOf(256, 512, 1024),
        "iphone 17 pro" to listOf(256, 512, 1024),
        "iphone 17 pro max" to listOf(256, 512, 1024, 2048),
        "iphone 16" to listOf(128, 256, 512),
        "iphone 16 plus" to listOf(128, 256, 512),
        "iphone 16e" to listOf(128, 256, 512),
        "iphone 16 pro" to listOf(128, 256, 512, 1024),
        "iphone 16 pro max" to listOf(256, 512, 1024),
        "iphone 15" to listOf(128, 256, 512),
        "iphone 15 plus" to listOf(128, 256, 512),
        "iphone 15 pro" to listOf(128, 256, 512, 1024),
        "iphone 15 pro max" to listOf(256, 512, 1024),
    )

    /** "256 GB", "1 TB" as the question shows them. */
    @JvmStatic
    fun words(gb: Int): String = if (gb >= 1024 && gb % 1024 == 0) "${gb / 1024} TB" else "$gb GB"

    /** The sizes [model] is sold in ("256 GB", "512 GB", "1 TB"), or empty for a model Maya doesn't know. */
    @JvmStatic
    fun storages(model: String?): List<String> {
        val m = model?.let { VariantMatch.phoneModel(it) }?.lowercase() ?: return emptyList()
        return KNOWN[m]?.map { words(it) }.orEmpty()
    }

    private fun gb(s: String): Int? = Regex("(?i)(\\d{1,4})\\s?(GB|TB)").find(s)?.let { m ->
        m.groupValues[1].toInt() * if (m.groupValues[2].equals("TB", true)) 1024 else 1
    }

    /**
     * The storage question's options: the sizes the store pages list for the model when they list two or more; else
     * the sizes the model is sold in ([known]); else the planner's ([planner]); else the usual phone sizes. Smallest
     * first. One size only when the model is sold in just that one (nothing to ask).
     */
    @JvmStatic
    fun pick(page: List<String>, known: List<String>, planner: List<String>): List<String> {
        fun sorted(xs: List<String>) = xs.mapNotNull { gb(it) }.distinct().sorted().map { words(it) }
        val p = sorted(page)
        if (p.size >= 2) return p
        val k = sorted(known)
        if (k.isNotEmpty()) return k
        val pl = sorted(planner)
        if (pl.size >= 2) return sorted(pl + p)
        return sorted(listOf("128 GB", "256 GB", "512 GB") + p)
    }
}
