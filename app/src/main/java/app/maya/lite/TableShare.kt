package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, AP-1, phone test 18 (the MacBook Pro report to "big friend" on WhatsApp): share_table as one fixed sequence
 * of Maya's own steps, never the model's taps.
 *
 * Try 1: WhatsApp opened with the whole report in its box and Send on the screen, and a second later Maya reported
 * "found no box to type in": now text already in the box means the next step is Send. Try 2: the store pages'
 * pictures didn't go (their kept copies were gone: each new picture cleared the others), the model then sent a live
 * screenshot of the home screen captioned with a store, and WhatsApp's picker stayed open: now the pictures go as the
 * kept files of this run, by name (a missing one is left out and said), never a live screenshot, and a send screen
 * left open is closed afterwards.
 *
 * The sequence ([plan]): (1) the text with Android's share straight to the contact's chat (ACTION_SEND text/plain,
 * WhatsApp's package, the chat id "jid"), which opens the chat with the text in its box, then Send there, then the
 * bubble checked; (2) the table's picture, then the store pages' pictures, as files (share_image, by their share
 * names), each Send on WhatsApp's preview; (3) Back on any send screen left open, then back to Maya. Pure, for JVM
 * tests.
 */
object TableShare {
    /** Tools: the text handed to one app's chat with Android's share (nothing is sent by it). */
    const val SHARE_TEXT = "share_text"

    /** Tools: which of these share names Maya still keeps (put back from Pictures/Maya where it can). */
    const val KEPT = "kept_pictures"

    /** Tools: brings Maya's own screen back to the front. */
    const val BACK_TO_MAYA = "back_to_maya"

    /** WhatsApp's own ids (read_screen's vid) for its compose box and its Send button. */
    const val ENTRY_ID = "entry"
    const val SEND_ID = "send"

    /** What the model is told when it tries to send a live screenshot for the table's pictures. */
    const val NO_LIVE_SHOT = "The table and the store pages go only as the pictures Maya saved during this task, with " +
        "share_table. Maya doesn't send a screenshot of the screen for them. Use done and say what was sent."

    /** One picture of the share: its kept file's share [name] and its [caption]. [table]: the table's own picture. */
    data class Picture(val name: String, val caption: String, val table: Boolean)

    /** The sequence: the [text] first, then the [pictures] in order; [leftOut] the pictures no longer kept (captions). */
    data class Plan(val text: String, val jid: String, val pictures: List<Picture>, val leftOut: List<String>) {
        val steps: List<String>
            get() = listOf("text") + pictures.map { if (it.table) "table picture" else "store picture" } + "tidy"
    }

    /**
     * The share's sequence for [message] to the chat [jid]: the table's picture ([tableShot], [tableCaption]) and the
     * store pages ([pages]: share name, caption), each only when [kept] holds its name ([kept] null: not checked,
     * all kept). A store page's caption is its own store's (never another's); a page whose picture is the table's is
     * left out.
     */
    @JvmStatic
    fun plan(message: String, jid: String, tableShot: String?, tableCaption: String, pages: List<Pair<String, String>>, kept: Set<String>?): Plan {
        val pics = mutableListOf<Picture>()
        val out = mutableListOf<String>()
        fun ok(n: String) = ShareIntent.validName(n) && (kept == null || n in kept)
        if (tableShot != null) {
            if (ok(tableShot)) pics += Picture(tableShot, tableCaption, true) else out += "the picture of the table"
        }
        val seen = mutableSetOf<String>()
        for ((name, caption) in pages) {
            if (name == tableShot || !seen.add(name)) continue
            if (ok(name)) pics += Picture(name, caption, false) else out += caption
        }
        return Plan(message, jid, pics, out)
    }

    /** share_text's arguments: the whole text, WhatsApp's package and the chat id. */
    @JvmStatic
    fun textArgs(text: String, jid: String): JSONObject =
        JSONObject().put("text", text).put("package", ScreenshotShare.WHATSAPP).put("jid", jid)

    /** kept_pictures' arguments. */
    @JvmStatic
    fun keptArgs(names: List<String>): JSONObject = JSONObject().put("names", JSONArray(names))

    private val KEPT_LINE = Regex("""(?im)^\s*kept:\s*(.*)$""")

    /**
     * The names kept_pictures says are kept (its line "Kept: a.jpg, b.png"; "Kept: none"), of [asked]. Null when the
     * answer has no such line (an older phone tool): then nothing is left out.
     */
    @JvmStatic
    fun kept(answer: String?, asked: List<String>): Set<String>? {
        val line = answer?.let { KEPT_LINE.find(it) }?.groupValues?.get(1) ?: return null
        val names = line.split(',').map { it.trim().trimEnd('.') }.filter { it.isNotEmpty() && !it.equals("none", true) }.toSet()
        return asked.filter { it in names }.toSet()
    }

    /** What is said of the pictures left out ("" for none). */
    @JvmStatic
    fun leftOutWords(leftOut: List<String>): String = if (leftOut.isEmpty()) "" else
        " Left out, as Maya no longer had " + (if (leftOut.size == 1) "its picture" else "their pictures") + ": " + leftOut.joinToString("; ") + "."

    /**
     * Never a live screenshot in the table's share: the steps a share of the table may use (no save_screenshot, no
     * screenshot); [tool] is a phone tool's name.
     */
    @JvmStatic
    fun allowedInShare(tool: String): Boolean = tool !in LIVE_SHOTS

    private val LIVE_SHOTS = setOf(ScreenshotShare.SAVE, "screenshot")

    // ------------------------------------------------------------------ WhatsApp's chat screen

    private fun inWhatsApp(s: LiteScreen) = s.front?.pkg?.startsWith(ScreenshotShare.WHATSAPP) == true

    private fun inFront(s: LiteScreen, it: LiteScreen.Item): Boolean {
        val f = s.windows.indexOf(s.front)
        return f < 0 || it.window == f
    }

    /**
     * WhatsApp's compose box: by its id (vid "entry"), else the editable lowest on the chat's screen (never a caption
     * box, never the search box at the top). A box a card of Maya's covers still counts (it holds the text). Null
     * outside WhatsApp or with no box.
     */
    @JvmStatic
    fun composeBox(s: LiteScreen): LiteScreen.Item? {
        if (!inWhatsApp(s)) return null
        val edits = s.items.filter { it.editable && inFront(s, it) }
        return edits.firstOrNull { it.vid == ENTRY_ID }
            ?: edits.filter { ScreenshotShare.captionBox(s)?.id != it.id && !SEARCH.containsMatchIn(it.hint + " " + it.desc) }
                .maxByOrNull { it.y }
    }

    /** WhatsApp's Send button in the chat: by its id (vid "send"), else by its description or words. */
    @JvmStatic
    fun sendButton(s: LiteScreen): LiteScreen.Item? {
        if (!inWhatsApp(s)) return null
        val ok = s.items.filter { !it.editable && it.enabled && inFront(s, it) }
        return ok.firstOrNull { it.vid == SEND_ID } ?: ok.lastOrNull { LiteScreen.isSend(it) } ?: s.sendButton()
    }

    /** The compose box holds the text (its start, as a screen read shows a box). */
    @JvmStatic
    fun holds(s: LiteScreen, text: String): Boolean {
        val box = composeBox(s) ?: return false
        val w = LiteScreen.norm(LiteScreen.probe(text))
        return w.isNotEmpty() && "hint" !in box.flags && LiteScreen.norm(box.text).contains(w.take(60))
    }

    enum class Next { SEND, TYPE, WAIT, NO_BOX }

    /**
     * Phone test 18, try 1: the step after WhatsApp's chat opened. Text already in the box (put there by Android's
     * share, [prefilled], or a short one by the link) goes with Send; a long text the link put there is typed whole
     * again where the box can be typed in ([typeable]); an empty box is typed in; no box but Send on the screen with
     * the text showing: Send; nothing yet: wait (up to [waitsLeft] more reads), then "no box".
     */
    @JvmStatic
    fun next(box: Boolean, holds: Boolean, prefilled: Boolean, whole: Boolean, typeable: Boolean, sendVisible: Boolean, textShown: Boolean, waitsLeft: Int): Next = when {
        holds && (prefilled || !whole || !typeable) -> Next.SEND
        holds -> Next.TYPE
        box && typeable -> Next.TYPE
        sendVisible && textShown -> Next.SEND
        waitsLeft > 0 -> Next.WAIT
        box -> Next.TYPE
        else -> Next.NO_BOX
    }

    /** After Send: the message shows as a bubble (its start, not in a box). */
    @JvmStatic
    fun bubbleShown(s: LiteScreen, text: String): Boolean {
        val w = LiteScreen.norm(LiteScreen.probe(text)).take(40)
        return w.isNotEmpty() && s.items.any { !it.editable && (LiteScreen.norm(it.text).contains(w) || LiteScreen.norm(it.desc).contains(w)) }
    }

    /**
     * Phone test 18, try 2 (WhatsApp's picker was left open): a send screen of WhatsApp's still in front: the picture's
     * preview (caption box), its "Send to" list, a gallery or file picker, or Android's share sheet.
     */
    @JvmStatic
    fun leftOpen(s: LiteScreen): Boolean {
        val f = s.front ?: return false
        val title = LiteScreen.norm(f.title.orEmpty())
        if (f.pkg == "android" || f.pkg?.contains("intentresolver") == true || f.pkg?.contains("documentsui") == true) return true
        if (!inWhatsApp(s)) return false
        if (WhatsAppShare.preview(s)) return true
        return PICKER_TITLE.containsMatchIn(title) || s.items.any { inFront(s, it) && !it.editable && PICKER_TITLE.matches(LiteScreen.norm(it.text)) }
    }

    private val SEARCH = Regex("""(?i)search""")
    private val PICKER_TITLE = Regex("""^(send to|send to…|send to\.\.\.|gallery|recents|all media|select|choose|documents|browse)$|\bsend to\b""")
}
