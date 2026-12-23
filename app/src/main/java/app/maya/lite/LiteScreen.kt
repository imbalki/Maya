package app.maya.lite

import app.maya.approvals.TaskIntent
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * AG-1, phone test 9: one read of the screen (the text Maya's read_screen tool gives), as items the light helper can
 * act on. The item numbers are read_screen's own, so a tap by number goes to the node of this very read; a tap by
 * label ([find]) picks the item whose words match; every item keeps its centre, for a tap where the node itself
 * takes none.
 */
class LiteScreen private constructor(val items: List<Item>, val windows: List<Window>, val keyboard: Boolean = false) {
    data class Window(val kind: String, val pkg: String?, val title: String?, val active: Boolean, val unreadable: Boolean)

    data class Item(
        val id: Int,
        val cls: String,
        val text: String,
        val desc: String,
        val hint: String,
        val x: Int,
        val y: Int,
        val flags: Set<String>,
        /** The window it is in ([windows]' index). */
        val window: Int,
        val covered: Boolean,
        /** Phone test 18: the app's own id for it (read_screen's vid, WhatsApp's "entry", "send"), or "". */
        val vid: String = "",
    ) {
        val label: String get() = text.ifEmpty { desc }
        val clickable: Boolean get() = "click" in flags
        val editable: Boolean get() = "edit" in flags
        val enabled: Boolean get() = "disabled" !in flags
    }

    fun byId(id: Int): Item? = items.firstOrNull { it.id == id }

    /** Items Maya may act on: not in Maya's own windows (the bubble, its cards), enabled, not covered. */
    private val usable: List<Item>
        get() = items.filter { it.enabled && !it.covered && windows.getOrNull(it.window)?.pkg?.startsWith(OWN) != true }

    /** The app window in front (the active one, else the last application window), or null. */
    val front: Window? get() = windows.lastOrNull { it.active && it.kind == "App" } ?: windows.lastOrNull { it.kind == "App" }

    /** Only windows Maya can't read are on the screen (realme's Settings, a protected app). */
    val unreadable: Boolean get() = items.isEmpty() && windows.any { it.unreadable }

    /**
     * The item to tap for a label the model gave: the same words first (case, accents and spacing don't matter),
     * then an item whose words start with it, then one that holds it (labels of three letters or more only, so "7"
     * never taps "17"). Clickable, enabled items in the app in front win a tie. Null when none matches.
     */
    fun find(label: String): Item? {
        val want = norm(label)
        if (want.isEmpty()) return null
        val all = usable
        fun best(m: (Item) -> Boolean): Item? = all.filter(m).maxByOrNull { score(it) }
        return best { norm(it.text) == want || norm(it.desc) == want }
            ?: best { norm(it.hint) == want }
            ?: if (want.length < 3) null else best { norm(it.text).startsWith(want) || norm(it.desc).startsWith(want) }
                ?: best { norm(it.text).contains(want) || norm(it.desc).contains(want) }
    }

    private fun score(it: Item): Int {
        var s = 0
        if (it.clickable) s += 4
        val w = windows.getOrNull(it.window)
        if (w != null && w.kind == "App") s += 2
        if (w != null && w.active) s += 1
        return s
    }

    /** The first text box (focused first), or null. */
    fun textBox(): Item? = usable.filter { it.editable }.let { e -> e.firstOrNull { "focused" in it.flags } ?: e.firstOrNull() }

    /**
     * A Send button (by its words: Send, Send message, Send SMS, Send via SIM 1), or null. Phone test 12 (an SMS was
     * left as a draft): the button's text and its description are both looked at, since Messages shows "SMS" or
     * "SIM 1" under the icon and says "Send SMS" only in the description.
     */
    fun sendButton(): Item? = usable.filter { isSend(it) }
        .maxWithOrNull(compareBy<Item>({ score(it) }, { it.y }))
        ?: composeRowSend()

    /**
     * AP-1, phone test 15 (an SMS task typed the words, found no Send by its words, and the call icon in Messages' top
     * bar was tapped): the button beside the compose box when it has no telling words (an icon, or only "SMS", "RCS",
     * "SIM 1"): in the box's row, to its right, clickable, never a call button, never one in a bar above the box.
     */
    private fun composeRowSend(): Item? {
        val box = usable.filter { it.editable && "hint" !in it.flags && it.text.isNotBlank() }
            .let { b -> b.firstOrNull { "focused" in it.flags } ?: b.lastOrNull() } ?: return null
        return usable.filter {
            it.clickable && !it.editable && it.window == box.window && it.x > box.x && abs(it.y - box.y) <= ROW_PX &&
                !callLike(it) && (it.label.isEmpty() || TRANSPORT.matches(norm(it.text)) && (it.desc.isEmpty() || isSend(it))) &&
                !NOT_SEND.containsMatchIn(norm(it.text + " " + it.desc))
        }.maxByOrNull { it.x }
    }

    /**
     * AP-1, phone test 18: the Send button turned into a microphone / voice-record button (Google Messages and
     * WhatsApp do this once the box is empty, so the message went): no Send button by its words, and a voice button
     * in the box's row (or anywhere, when no box is read).
     */
    fun voiceInsteadOfSend(): Boolean {
        val u = usable
        if (u.any { isSend(it) }) return false
        val box = u.filter { it.editable }.let { b -> b.firstOrNull { "focused" in it.flags } ?: b.lastOrNull() }
        return u.any {
            !it.editable && it.clickable && SentState.voiceLike(it.text, it.desc) &&
                (box == null || (it.window == box.window && abs(it.y - box.y) <= ROW_PX))
        }
    }

    /** AP-1, phone test 18: the item Maya may act on nearest to a point ([px] pixels at most each way), or null. */
    fun near(x: Int, y: Int, px: Int = 60): Item? =
        usable.filter { abs(it.x - x) <= px && abs(it.y - y) <= px }.minByOrNull { abs(it.x - x) + abs(it.y - y) }

    /** The dialer's call button (Call, Dial, Voice call), or null. */
    fun callButton(): Item? = usable.filter { !it.editable && isCall(it) }
        .maxByOrNull { score(it) }

    /** AG-1, phone test 12: the in-call screen's End call button (End call, Hang up, End), or null. */
    fun endCallButton(): Item? = usable.filter { !it.editable && (END_CALL.matches(norm(it.text)) || END_CALL.matches(norm(it.desc))) }
        .maxByOrNull { score(it) }

    /** Does any item show these words (a sent message in the conversation, a result)? */
    fun shows(words: String): Boolean {
        val w = norm(words)
        return w.isNotEmpty() && items.any { !it.editable && (norm(it.text).contains(w) || norm(it.desc).contains(w)) }
    }

    /** Does a text box still hold these words (the message wasn't sent)? */
    fun boxHolds(words: String): Boolean {
        val w = norm(probe(words))
        return w.isNotEmpty() && items.any { it.editable && "hint" !in it.flags && norm(it.text).contains(w) }
    }

    /**
     * The screen as the model reads it: the app in front, then one short line an item ("12: "7" button"). Items
     * with no words and no use are left out; the list stops at [max] characters.
     */
    fun compact(max: Int = LitePrompt.SCREEN_CHARS): String {
        val b = StringBuilder()
        front?.let { b.append("App: ").append(it.title ?: it.pkg ?: "?").append('\n') }
        if (items.isEmpty()) {
            b.append(if (unreadable) "(Maya can't read this screen. Try back, or open_app.)" else "(Nothing on the screen.)")
            return b.toString()
        }
        for (it in items) {
            if (windows.getOrNull(it.window)?.pkg?.startsWith(OWN) == true) continue // (Maya's own bubble and cards)
            // AP-1, phone test 12: masked before it is cut to 60 characters (a key cut short no longer looked like one)
            val words = SecretMask.maskText(it.label)
            val kind = when {
                it.editable -> "text box"
                it.cls.contains("Button", true) || it.clickable -> "button"
                "checked" in it.flags -> "on"
                "unchecked" in it.flags -> "off"
                else -> ""
            }
            if (words.isEmpty() && !it.editable && !it.clickable) continue
            val line = StringBuilder().append(it.id).append(": ")
            if (words.isNotEmpty()) line.append('"').append(words.take(60)).append('"') else line.append("(no label)")
            if (it.editable && it.hint.isNotEmpty() && it.label != it.hint) line.append(" hint \"").append(SecretMask.maskText(it.hint).take(40)).append('"')
            if (kind.isNotEmpty()) line.append(' ').append(kind)
            if ("checked" in it.flags && kind != "on") line.append(" on")
            if (!it.enabled) line.append(" (disabled)")
            if (b.length + line.length + 1 > max) {
                b.append("…(more below: scroll)")
                break
            }
            b.append(line).append('\n')
        }
        return b.toString().trimEnd()
    }

    /** What the app in front shows, in a few words (for the answer of a task with a visible result). */
    fun summary(maxItems: Int = 6, maxChars: Int = 200): String {
        val f = windows.indexOf(front)
        val words = items.filter { (f < 0 || it.window == f) && it.text.isNotBlank() && !it.editable }
            .map { it.text.trim() }.distinct().take(maxItems)
        return LitePrompt.cut(words.joinToString(" · "), maxChars)
    }

    companion object {
        /** Maya's own package: its windows are never acted on. */
        const val OWN = "app.maya"
        private val ITEM = Regex("""^(\s*)\[(\d+)]\s+(\S+)(.*?)\s@(-?\d+),(-?\d+)(?:\s\{([^}]*)\})?(\s\(covered by .*\))?\s*$""")
        private val HEADER = Regex("""^##\s+(\S+)\s+window(?:\s+\[([^\]]+)])?(?:\s+"(.*?)")?(.*)$""")
        private val UNREADABLE = Regex("""^##\s+App window(?:\s+"(.*?)")?.*can't read this window.*$""")
        // phone test 15: also how it goes and the SIM ("Send RCS message with SIM 1", "Send encrypted message via Jio")
        private val SEND = Regex(
            """^(send( (an?|the|your))?( end-to-end)?( encrypted)?( (sms|mms|rcs|chat|text|whatsapp))*( (message|text message|text|sms|mms|rcs))?""" +
                """( (via|with|from|using|to) .{1,30})?|sms senden|enviar|envoyer|invia)$""",
        )
        /** What Messages prints under its send icon instead of a name: how it goes, or the SIM. */
        private val TRANSPORT = Regex("""^(|sms|mms|rcs|chat|text|sim ?\d|\d)$""")
        /** Buttons beside a compose box that send nothing. */
        private val NOT_SEND = Regex("""(attach|emoji|sticker|gif|camera|gallery|photo|media|mic|voice|record|audio|plus|more|add|""" +
            """keyboard|location|contact|expand|collapse|back|navigate|cancel|close|delete|clear|search|menu|option|schedule)""")
        /** How far from the box's centre (pixels, up or down) its row's buttons' centres are. */
        private const val ROW_PX = 150
        private val END_CALL = Regex("""^(end call|end|hang up|end the call|disconnect|decline|end voice call)$""")
        private val CALL = Regex("""^(call|dial|voice call|audio call|make a call|call button|place call|dial button)$""")

        /** AG-1, phone test 12: an item that sends a message (its text or its description says so). */
        @JvmStatic
        fun isSend(it: Item): Boolean = !it.editable && !callLike(it) && (SEND.matches(norm(it.text)) || SEND.matches(norm(it.desc)))

        /** AP-1, phone test 15: an item that looks like a call button (Call, Voice call, Video call, Dial, Phone). */
        @JvmStatic
        fun callLike(it: Item): Boolean =
            TaskIntent.callLike(app.maya.approvals.UiNode(text = it.text, desc = it.desc, editable = it.editable))

        /** AG-1, phone test 12: an item that places a call. */
        @JvmStatic
        fun isCall(it: Item): Boolean = !it.editable && (CALL.matches(norm(it.text)) || CALL.matches(norm(it.desc)))

        /** Reads read_screen's text. Lines it doesn't know are skipped. */
        fun parse(text: String): LiteScreen {
            val items = mutableListOf<Item>()
            val windows = mutableListOf<Window>()
            var keyboard = false
            for (raw in text.lineSequence()) {
                val line = raw.trimEnd()
                // r32: read_screen's line when the on-screen keyboard is up
                if (line.contains("on-screen keyboard is open", ignoreCase = true)) keyboard = true
                if (line.startsWith("## ")) {
                    val u = UNREADABLE.matchEntire(line)
                    if (u != null) {
                        windows += Window("App", null, u.groupValues[1].ifEmpty { null }, line.contains("(active)"), true)
                        continue
                    }
                    val h = HEADER.matchEntire(line) ?: continue
                    windows += Window(
                        h.groupValues[1], h.groupValues[2].ifEmpty { null }, h.groupValues[3].ifEmpty { null },
                        h.groupValues[4].contains("(active)"), false,
                    )
                    continue
                }
                val m = ITEM.matchEntire(line) ?: continue
                val rest = m.groupValues[4]
                val text0 = Regex("""^\s*"((?:[^"\\]|\\.)*)"""").find(rest)?.groupValues?.get(1) ?: ""
                val desc = Regex("""\sdesc="((?:[^"\\]|\\.)*)"""").find(rest)?.groupValues?.get(1) ?: ""
                val hint = Regex("""\shint="((?:[^"\\]|\\.)*)"""").find(rest)?.groupValues?.get(1) ?: ""
                val vid = Regex("""\svid="([^"]*)"""").find(rest)?.groupValues?.get(1) ?: ""
                val flags = m.groupValues[7].split(' ').filter { it.isNotBlank() }.toMutableSet()
                if (Regex("""\s\(hint\)""").containsMatchIn(rest)) flags += "hint"
                items += Item(
                    m.groupValues[2].toInt(), m.groupValues[3], text0, desc,
                    if ("hint" in flags) text0 else hint,
                    m.groupValues[5].toInt(), m.groupValues[6].toInt(), flags,
                    windows.size - 1, m.groupValues[8].isNotEmpty(), vid,
                )
            }
            return LiteScreen(items, windows, keyboard)
        }

        /** Words as compared: case, accents, punctuation at the ends and spacing don't matter. */
        /**
         * AG-1, phone test 14: the part of a long message that a screen read shows of a text box (read_screen gives a
         * box's text on one line, double quotes as single ones, cut at 157 characters): its first 120 characters.
         */
        @JvmStatic
        fun probe(words: String): String = words.replace('\n', ' ').replace('"', '\'').trim().take(120)

        fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('.', ',', ':', ';', '!', '?', '"', '\'', '“', '”')
            .trim()
    }
}
