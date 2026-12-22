package app.maya.lite

/**
 * AG-1, phone test 21 ("take a screenshot of only the To address and subject line"): a screenshot cropped to a part of
 * the screen. The quick helper names the screen items (their labels, or item numbers that Maya turns into the items'
 * centres); on the phone, Tools reads every item's bounds ([ShotMask.Item]) and this picks the region:
 *
 * - each label or point gives an anchor: the item whose words are the label (else start with it, else hold it), or the
 *   smallest item that holds the point; items as big as most of the screen are never anchors;
 * - each anchor grows to its row: the items beside it whose height overlaps most of its own (Gmail's "To" label and
 *   the address chip next to it are one row);
 * - the region is the union of the rows, with [MARGIN] pixels round it, clipped to the picture.
 *
 * Pure, for JVM tests; the screenshot, masking and crop are Android's (Tools.saveScreenshotRegion).
 */
object RegionShot {
    /** A box in screen pixels. */
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width: Int get() = right - left
        val height: Int get() = bottom - top
        val empty: Boolean get() = width <= 0 || height <= 0
        fun holds(x: Int, y: Int): Boolean = x in left until right && y in top until bottom
        fun union(o: Box): Box = Box(minOf(left, o.left), minOf(top, o.top), maxOf(right, o.right), maxOf(bottom, o.bottom))
        val area: Long get() = width.toLong() * height.toLong()
    }

    /** Pixels kept round the items, so no letter is cut. */
    const val MARGIN = 16

    /** An item covering more than this share of the screen is a container, never an anchor or a row's part. */
    private const val MAX_SHARE = 0.4

    private fun box(i: ShotMask.Item) = Box(i.left, i.top, i.right, i.bottom)

    /** The anchors for these labels and points on a screen [w] x [h]. */
    @JvmStatic
    fun anchors(items: List<ShotMask.Item>, labels: List<String>, points: List<IntArray>, w: Int, h: Int): List<Box> {
        val usable = items.filter { !box(it).empty && box(it).area <= (w.toLong() * h.toLong() * MAX_SHARE).toLong() }
        val out = mutableListOf<Box>()
        for (p in points) {
            if (p.size < 2) continue
            usable.filter { box(it).holds(p[0], p[1]) }.minByOrNull { box(it).area }?.let { out += box(it) }
        }
        for (label in labels) {
            val want = LiteScreen.norm(label)
            if (want.isEmpty()) continue
            fun pick(m: (String) -> Boolean): Box? = usable.filter { m(LiteScreen.norm(it.text.orEmpty())) }
                .minWithOrNull(compareBy<ShotMask.Item>({ it.top }, { box(it).area }))?.let { box(it) }
            val hit = pick { it == want }
                ?: if (want.length < 3) null else pick { it.startsWith(want) } ?: pick { it.contains(want) }
            if (hit != null) out += hit
        }
        return out.distinct()
    }

    /** [anchor] grown to its row: the items whose height overlaps at least half of the smaller of the two. */
    @JvmStatic
    fun row(anchor: Box, items: List<ShotMask.Item>, w: Int, h: Int): Box {
        var r = anchor
        val limit = (w.toLong() * h.toLong() * MAX_SHARE).toLong()
        for (it in items) {
            val b = box(it)
            if (b.empty || b.area > limit) continue
            // (a row's part is about as tall as the anchor: never a tall panel that happens to overlap it)
            if (b.height > maxOf(anchor.height * 3, 1)) continue
            val overlap = minOf(b.bottom, anchor.bottom) - maxOf(b.top, anchor.top)
            if (overlap * 2 >= minOf(b.height, anchor.height)) r = r.union(b)
        }
        return r
    }

    /** The union of [boxes] with [margin] round it, clipped to [w] x [h]; null when nothing is left. */
    @JvmStatic
    @JvmOverloads
    fun crop(boxes: List<Box>, w: Int, h: Int, margin: Int = MARGIN): Box? {
        if (boxes.isEmpty() || w <= 0 || h <= 0) return null
        val u = boxes.reduce { a, b -> a.union(b) }
        val c = Box(maxOf(0, u.left - margin), maxOf(0, u.top - margin), minOf(w, u.right + margin), minOf(h, u.bottom + margin))
        return if (c.empty) null else c
    }

    /** The whole pick: anchors for the labels and points, each grown to its row, then [crop]. Null: none found. */
    @JvmStatic
    @JvmOverloads
    fun region(items: List<ShotMask.Item>, labels: List<String>, points: List<IntArray>, w: Int, h: Int, margin: Int = MARGIN): Box? {
        val a = anchors(items, labels, points, w, h)
        if (a.isEmpty()) return null
        return crop(a.map { row(it, items, w, h) }, w, h, margin)
    }

    /** The saved picture's file name: Maya_<name>_<time>.jpg, the name kept to letters, digits, _ . and -. */
    @JvmStatic
    fun fileName(name: String?, stamp: String): String {
        val n = clean(name)
        return if (n.isEmpty()) "Maya_part_$stamp.jpg" else "Maya_${n}_$stamp.jpg"
    }

    /** A picture's name as the model gives it, kept to letters, digits, _ . and - (at most 40). */
    @JvmStatic
    fun clean(name: String?): String = name.orEmpty().trim().replace(Regex("""\s+"""), "_")
        .replace(Regex("""[^A-Za-z0-9_.\-]"""), "").trim('.', '_', '-').take(40)

    /** "only the To address and subject line", "part of the screen", "crop": the task wants part of the screen. */
    private val PART = Regex("""(?iu)screen ?shot\s+of\s+(?:only|just)\b|(?:only|just)\s+the\s+[\p{L} ]{1,40}?\s+(?:in|on)\s+(?:the\s+)?screen ?shot|""" +
        """\b(?:crop(?:ped)?|part of the screen|region of the screen)\b""")

    /** Does [task] ask for a screenshot of only part of the screen? */
    @JvmStatic
    fun wanted(task: String?): Boolean = !task.isNullOrBlank() && PART.containsMatchIn(task)

    /** The items a mail's region names: "the To address and subject line" gives To and Subject. */
    @JvmStatic
    fun mailItems(task: String?): List<String> {
        val t = task.orEmpty()
        val out = mutableListOf<String>()
        if (Regex("""(?iu)(?<![\p{L}])(?:to address|to field|to line|recipient|the to)(?![\p{L}])""").containsMatchIn(t)) out += "To"
        if (Regex("""(?iu)(?<![\p{L}])subject(?![\p{L}])""").containsMatchIn(t)) out += "Subject"
        return out
    }
}
