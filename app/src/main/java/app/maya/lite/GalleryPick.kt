package app.maya.lite

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * AG-1, AP-1, r35 (owner's new phone test: "attach an image from the Gallery to a mail and send it"): a picture that is
 * already in the phone's gallery, attached to a mail Maya writes.
 *
 * - [wanted]: the task attaches a gallery picture ("attach the latest photo from my gallery", "mail my last screenshot
 *   to …", "attach the most recent picture from gallery and email it …"), and which one: the newest image
 *   ([Kind.LATEST_PHOTO]), the newest in the Screenshots folder ([Kind.LATEST_SCREENSHOT]), one by its file name
 *   ([Kind.BY_NAME]) or the newest of a day ([Kind.BY_DATE]).
 * - [withoutAttach]: the task's words without that phrase, so the mail's own word rules (To, subject, words, Send)
 *   read only the mail ("…and body photo attached" stays the words; "my last screenshot" is no screenshot to take).
 * - [choose]: the picture from the phone's list (MediaStore: newest DATE_ADDED first), never one of Maya's own saved
 *   step pictures (Pictures/Maya).
 * - [attachmentShown]: Gmail's new mail shows the attachment (its file name, or Gmail's attachment tile), checked before
 *   Send.
 *
 * Pure, for JVM tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object GalleryPick {
    enum class Kind(val word: String) {
        LATEST_PHOTO("latest_photo"),
        LATEST_SCREENSHOT("latest_screenshot"),
        BY_NAME("by_name"),
        BY_DATE("by_date"),
    }

    /**
     * Which picture: [kind]; [name] the file name the user typed ([Kind.BY_NAME]); [day] "today", "yesterday" or
     * "YYYY-MM-DD" ([Kind.BY_DATE]), with [screenshot] when only screenshots count.
     */
    data class Want(val kind: Kind, val name: String = "", val day: String = "", val screenshot: Boolean = false) {
        /** The split's attach value ("latest_photo", "name:IMG_1.jpg", "date:yesterday", "screenshot_date:today"). */
        val word: String
            get() = when (kind) {
                Kind.LATEST_PHOTO, Kind.LATEST_SCREENSHOT -> kind.word
                Kind.BY_NAME -> "name:$name"
                Kind.BY_DATE -> (if (screenshot) "screenshot_date:" else "date:") + day
            }

        /** A few words for the plan and the questions ("the latest photo in your gallery"). */
        val said: String
            get() = when (kind) {
                Kind.LATEST_PHOTO -> "the latest photo in your gallery"
                Kind.LATEST_SCREENSHOT -> "the latest screenshot in your gallery"
                Kind.BY_NAME -> "the picture \"$name\" in your gallery"
                Kind.BY_DATE -> "the latest " + (if (screenshot) "screenshot" else "photo") + " from $day in your gallery"
            }
    }

    /**
     * One image in the phone's gallery, as MediaStore lists it: [uri] its content address (content://media/…),
     * [dateAdded] seconds since 1970 (DATE_ADDED), [path] its folder (RELATIVE_PATH, "DCIM/Screenshots/").
     */
    data class Image(
        val id: Long,
        val name: String,
        val bucket: String,
        val path: String,
        val dateAdded: Long,
        val mime: String,
        val uri: String,
        val size: Long = 1,
    )

    /** How many of the newest images the phone lists for a pick. */
    const val SCAN = 400

    // ------------------------------------------------------------------ the task's words

    private const val NOUN = """(?:photos?|pictures?|pics?|images?|screen\s?shots?|snaps?)"""
    private const val NEWEST = """(?:latest|last|most\s+recent|newest|recent|recently\s+(?:taken|saved))"""
    private const val PLACE = """(?:\s+(?:from|in|on)\s+(?:my\s+|the\s+|your\s+)?(?:phone'?s?\s+)?(?:gallery|photos(?:\s+app)?|camera\s+roll|album|phone|screenshots(?:\s+folder)?))"""
    private const val DAY = """(?:today|yesterday|\d{4}-\d{2}-\d{2})"""
    private const val FILE = """[\p{L}\p{N}_.\-]+\.(?:jpe?g|png|webp|heic|gif)"""

    /** "attach the latest photo from my gallery", "attach my last screenshot", "attaching the most recent picture". */
    private val ATTACH_NEWEST = Regex(
        """(?iu)(?<![\p{L}])(?:attach|attaching|add|include|with)\s+(?:the\s+|my\s+|a\s+)?""" + NEWEST + """\s+""" + NOUN + PLACE + "?" +
            """(?![\p{L}])""",
    )

    /** "attach a photo from my gallery", "attach the picture from gallery" (no "latest": the newest one). */
    private val ATTACH_PLACE = Regex(
        """(?iu)(?<![\p{L}])(?:attach|attaching|add|include)\s+(?:the\s+|my\s+|a\s+|an\s+)?""" + NOUN + PLACE + """(?![\p{L}])""",
    )

    /** "mail my last screenshot to …", "email the latest photo from my gallery to …", "send my newest picture by mail". */
    private val SEND_NEWEST = Regex(
        """(?iu)(?<![\p{L}])(?:e-?mail|mail|send|share|forward)\s+(?:me\s+)?(?:the\s+|my\s+)""" + NEWEST + """\s+""" + NOUN + PLACE + "?" +
            """(?![\p{L}])""",
    )

    /** "attach the photo named IMG_20241223.jpg", "attach IMG_1234.jpg", "attach the picture called beach". */
    private val ATTACH_NAMED = Regex(
        """(?iu)(?<![\p{L}])(?:attach|attaching|add|include)\s+(?:the\s+|my\s+)?(?:""" + NOUN + """\s+|files?\s+)?(?:(?:named|called|titled)\s+)?""" +
            """["\u201C]?(""" + FILE + """)["\u201D]?""" + PLACE + "?",
    )
    private val ATTACH_CALLED = Regex(
        """(?iu)(?<![\p{L}])(?:attach|attaching|add|include)\s+(?:the\s+|my\s+)?(?:""" + NOUN + """|files?)\s+(?:named|called|titled)\s+""" +
            """["\u201C]([^"\u201D]+)["\u201D]""" + PLACE + "?",
    )

    /** "attach the photo from yesterday", "attach my screenshot from today", "attach the picture taken on 2026-12-20". */
    private val ATTACH_DAY = Regex(
        """(?iu)(?<![\p{L}])(?:attach|attaching|add|include)\s+(?:the\s+|my\s+)?(?:""" + NEWEST + """\s+)?(""" + NOUN + """)\s+""" +
            """(?:(?:taken|saved|made)\s+)?(?:from|of|on)\s+(""" + DAY + """)""" + PLACE + """?(?![\p{L}])""",
    )

    /** "… and the latest photo from my gallery", "with my newest screenshot in the gallery" (its place named). */
    private val NEWEST_PLACE = Regex(
        """(?iu)(?<![\p{L}])(?:the\s+|my\s+)""" + NEWEST + """\s+""" + NOUN + PLACE + """(?![\p{L}])""",
    )

    private val SHOT_NOUN = Regex("""(?iu)screen\s?shots?""")

    /** The phrase in [task] that asks for a gallery picture, with what it asks for; null when there is none. */
    private fun find(task: String?): Pair<IntRange, Want>? {
        val t = task ?: return null
        ATTACH_CALLED.find(t)?.let { m -> return m.range to Want(Kind.BY_NAME, name = m.groupValues[1].trim()) }
        ATTACH_NAMED.find(t)?.let { m -> return m.range to Want(Kind.BY_NAME, name = m.groupValues[1].trim()) }
        ATTACH_DAY.find(t)?.let { m ->
            return m.range to Want(Kind.BY_DATE, day = m.groupValues[2].lowercase(), screenshot = SHOT_NOUN.containsMatchIn(m.groupValues[1]))
        }
        for (r in listOf(ATTACH_NEWEST, SEND_NEWEST, ATTACH_PLACE, NEWEST_PLACE)) r.find(t)?.let { m ->
            val shot = SHOT_NOUN.containsMatchIn(m.value)
            return m.range to Want(if (shot) Kind.LATEST_SCREENSHOT else Kind.LATEST_PHOTO)
        }
        return null
    }

    /** r35: the gallery picture [task] asks to attach, or null. Quoted words (a message's own) don't count. */
    @JvmStatic
    fun wanted(task: String?): Want? {
        val t = task ?: return null
        val f = find(t) ?: return null
        // (inside quotes it is the mail's or a message's own words)
        if (QUOTED.findAll(t).any { q -> f.first.first >= q.range.first && f.first.last <= q.range.last }) return null
        return f.second
    }

    private val QUOTED = Regex("""(?s)["\u201C].*?["\u201D]""")

    /**
     * r35: [task] without its gallery phrase, so the mail's own word rules read only the mail: "…, and attach the
     * latest photo from my gallery" goes; "mail my last screenshot to x@y" reads "mail to x@y"; a leading "attach … and"
     * leaves the rest. [task] as it is when it asks for no gallery picture.
     */
    @JvmStatic
    fun withoutAttach(task: String?): String {
        val t = task.orEmpty()
        if (wanted(t) == null) return t
        val f = find(t) ?: return t
        val m = f.first
        val sendVerb = SEND_NEWEST.find(t)?.range == m
        val before = t.substring(0, m.first)
        val after = t.substring(m.last + 1)
        val out = if (sendVerb) {
            // keep the verb: "mail my last screenshot to x" → "mail to x"
            val verb = Regex("""(?iu)^\S+""").find(t.substring(m.first))?.value.orEmpty()
            before + verb + after
        } else {
            before.replace(Regex("""(?iu)[,;]?\s*(?:and\s+|with\s+|plus\s+|along\s+with\s+)?(?:also\s+)?(?:please\s+)?$"""), "") +
                after.replace(Regex("""(?iu)^\s*(?:and|,)\s+"""), " ")
        }
        return out.replace(Regex("""\s+([,.;])"""), "$1").replace(Regex("""([.,;])[.,;]+"""), "$1").replace(Regex("""\s{2,}"""), " ")
            .trim().trimStart(',', ';', ' ')
    }

    /** r35: the split's attach value ("latest_photo", "latest_screenshot", "name:…", "date:…") as a [Want], or null. */
    @JvmStatic
    fun parseWant(word: String?): Want? {
        val w = word?.trim().orEmpty()
        if (w.isEmpty()) return null
        val low = w.lowercase().replace('-', '_').replace(' ', '_')
        Kind.values().firstOrNull { it.word == low && (it == Kind.LATEST_PHOTO || it == Kind.LATEST_SCREENSHOT) }?.let { return Want(it) }
        when (low) {
            "latest_image", "latest_picture", "last_photo", "newest_photo", "photo", "latest" -> return Want(Kind.LATEST_PHOTO)
            "last_screenshot", "newest_screenshot", "screenshot" -> return Want(Kind.LATEST_SCREENSHOT)
        }
        val i = w.indexOf(':')
        if (i <= 0) return null
        val k = w.substring(0, i).trim().lowercase().replace('-', '_').replace(' ', '_')
        val v = w.substring(i + 1).trim().trim('"', '\'')
        if (v.isEmpty()) return null
        return when (k) {
            "name", "by_name", "file" -> Want(Kind.BY_NAME, name = v)
            "date", "by_date", "day" -> Regex("(?i)^$DAY$").takeIf { it.matches(v) }?.let { Want(Kind.BY_DATE, day = v.lowercase()) }
            "screenshot_date" -> Regex("(?i)^$DAY$").takeIf { it.matches(v) }?.let { Want(Kind.BY_DATE, day = v.lowercase(), screenshot = true) }
            else -> null
        }
    }

    // ------------------------------------------------------------------ the phone's list

    /** A screenshot: in a Screenshots folder, or its file named Screenshot…. */
    @JvmStatic
    fun isScreenshot(i: Image): Boolean = i.bucket.contains("screenshot", true) || i.path.contains("screenshot", true) ||
        i.name.startsWith("screenshot", true)

    /** One of Maya's own saved pictures (step screenshots, tables: Pictures/Maya), never the user's gallery picture. */
    @JvmStatic
    fun own(i: Image): Boolean = i.bucket.equals("Maya", true) || Regex("""(?iu)(?:^|/)pictures/maya/?$""").containsMatchIn(i.path.trim()) ||
        i.name.startsWith("Maya_", false)

    private fun usable(i: Image): Boolean = !own(i) && i.size > 0 && i.uri.isNotBlank() && (i.mime.isBlank() || i.mime.startsWith("image/"))

    private fun dayOf(i: Image, zone: ZoneId): LocalDate = Instant.ofEpochSecond(i.dateAdded).atZone(zone).toLocalDate()

    private fun dateOf(day: String, nowMs: Long, zone: ZoneId): LocalDate? {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return when (day.lowercase()) {
            "today" -> today
            "yesterday" -> today.minusDays(1)
            else -> try {
                LocalDate.parse(day)
            } catch (e: Exception) {
                null
            }
        }
    }

    private fun stem(n: String): String = n.substringBeforeLast('.').lowercase()

    /**
     * r35: the picture [want] names in [images] (any order): the newest by DATE_ADDED of the user's own pictures
     * (never Maya's step pictures); in the Screenshots folder for a screenshot; by its file name (the whole name, or
     * without its ending, else a name that holds it); the newest of that day. Null when none fits.
     */
    @JvmStatic
    @JvmOverloads
    fun choose(images: List<Image>, want: Want, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Image? {
        val mine = images.filter { usable(it) }.sortedWith(compareByDescending<Image> { it.dateAdded }.thenByDescending { it.id })
        return when (want.kind) {
            Kind.LATEST_PHOTO -> mine.firstOrNull()
            Kind.LATEST_SCREENSHOT -> mine.firstOrNull { isScreenshot(it) }
            Kind.BY_NAME -> {
                val n = want.name.trim().lowercase()
                if (n.isEmpty()) null
                else mine.firstOrNull { it.name.lowercase() == n } ?: mine.firstOrNull { stem(it.name) == stem(n) || stem(it.name) == n }
                    ?: mine.firstOrNull { n.length >= 3 && it.name.lowercase().contains(n) }
            }
            Kind.BY_DATE -> {
                val d = dateOf(want.day, nowMs, zone) ?: return null
                mine.firstOrNull { dayOf(it, zone) == d && (!want.screenshot || isScreenshot(it)) }
            }
        }
    }

    /** The newest of the user's own pictures in [images] (for the question's "the latest one instead"), or null. */
    @JvmStatic
    fun latest(images: List<Image>): Image? = choose(images, Want(Kind.LATEST_PHOTO))

    /** "today at 10:42" / "on 21 Dec" for the chat (when it was added). */
    @JvmStatic
    @JvmOverloads
    fun whenSaid(i: Image, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String {
        val at = Instant.ofEpochSecond(i.dateAdded).atZone(zone)
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val clock = "%02d:%02d".format(at.hour, at.minute)
        return when (at.toLocalDate()) {
            today -> "today at $clock"
            today.minusDays(1) -> "yesterday at $clock"
            else -> "on " + at.dayOfMonth + " " + at.month.name.lowercase().replaceFirstChar { it.uppercase() }.take(3)
        }
    }

    // ------------------------------------------------------------------ the questions when nothing fits

    /** What Maya asks when no picture fits, and its options ([LATEST]'s words name the newest picture). */
    data class Ask(val question: String, val options: List<String>, val latestOption: String?)

    const val TRY_AGAIN = "Try again"
    const val STOP = "Stop the task"

    /** r35 item 3: no picture fits [want]: Maya asks the user (never guesses). [images]: what the gallery holds. */
    @JvmStatic
    fun question(want: Want, images: List<Image>): Ask {
        val newest = latest(images)
        if (newest == null) return Ask("I can't find any pictures in your gallery. Take or save one, then tap $TRY_AGAIN.", listOf(TRY_AGAIN, STOP), null)
        val latest = LitePrompt.cut("Attach the latest picture: " + newest.name, 40)
        return Ask("I can't find ${want.said}. Which picture should I attach?", listOf(latest, UserAsk.TYPE, STOP), latest)
    }

    /** What the pick step says when Maya can't read the gallery (the user didn't allow Photos). */
    const val NO_ACCESS = "Maya isn't allowed to see your photos. Allow Photos for Maya (Android settings > Apps > Maya > Permissions), then ask me again"

    /** What the pick step says when no picture fits after the question. */
    const val NONE = "no picture in your gallery fits, so the mail wasn't written"

    // ------------------------------------------------------------------ Gmail's new mail with the attachment

    private val NOT_TILE = setOf("attach file", "attach", "add attachment", "insert from drive", "attach a file")

    private fun inGmail(s: LiteScreen, it: LiteScreen.Item): Boolean =
        (s.windows.getOrNull(it.window)?.pkg ?: s.front?.pkg)?.startsWith(MailTask.GMAIL) == true

    /**
     * r35: Gmail's new mail shows the attached picture [name]: an item of Gmail's (never a box Maya types in) whose words
     * or description hold the file name (or the name without its ending), or Gmail's attachment tile (an id or a
     * description with "attachment", such as "Remove attachment"; never the toolbar's "Attach file").
     */
    @JvmStatic
    fun attachmentShown(s: LiteScreen, name: String?): Boolean {
        if (!MailTask.composeOpen(s)) return false
        val full = name?.trim()?.lowercase().orEmpty()
        val st = stem(full).takeIf { it.length >= 3 }
        return s.items.any { i ->
            if (i.editable || !inGmail(s, i)) return@any false
            val words = listOf(LiteScreen.norm(i.text), LiteScreen.norm(i.desc))
            val named = full.isNotEmpty() && words.any { w -> w.contains(full) || (st != null && w.contains(st)) }
            val tile = (i.vid.contains("attachment", true) && !i.vid.contains("add_attachment", true) && !i.vid.contains("attach_file", true)) ||
                words.any { w -> w.contains("attachment") && w !in NOT_TILE }
            named || tile
        }
    }
}
