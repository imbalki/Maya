package app.maya.lite

import app.maya.approvals.TaskIntent
import app.maya.approvals.UiNode
import kotlin.math.abs

/**
 * AP-1, phone test 20: the SMS went, then the model tapped (648,1440), where Google Messages had put its microphone in
 * place of Send, then the contact's title (its details opened). The 19b place check let both through: it refused only
 * a node it could name as a microphone (by words or id), but the button there was read with no words and no id, or not
 * within 60 px of the point, and the title check needed the window's title to match. A tap by place in a text task, in
 * a messaging, phone or contacts app, now resolves what is at that point and goes ahead only for something Maya can
 * name as safe: the message box, a Send button, or a labelled item that is none of the refused kinds.
 *
 * Refused: nothing Maya can name there (an unlabelled button, or no item at all); a microphone, voice, attach, emoji or
 * camera button anywhere within reach of the finger; a call button; the contact's details; the chat's title (the
 * contact's name in the top band). Pure, for JVM tests.
 */
object TapPlace {
    /** How far (px, each way) from the point an item's centre may be and still be under the finger. */
    const val REACH_PX = 72

    /** How far down the screen (px) a chat's title bar reaches. */
    const val TITLE_BAND_PX = 400

    const val UNKNOWN_SPOT = "BLOCKED by Maya: Maya can't tell what is at that spot in this chat (an unnamed button, " +
        "maybe the microphone where Send was), so nothing was tapped. If the box is empty, the message already went: " +
        "use done. Otherwise tap by an item's number from the newest list."

    /**
     * Why a tap by place at ([x], [y]) doesn't happen in [task], on [s], or null when it may. [chat]: who the chat is
     * with, as Maya knows it (the chat's title or the person the text goes to), or null.
     */
    @JvmStatic
    fun refusal(task: String?, s: LiteScreen, x: Int, y: Int, chat: String?): String? {
        if (!TaskIntent.textOnly(task)) return null
        val reach = s.items.filter {
            abs(it.x - x) <= REACH_PX && abs(it.y - y) <= REACH_PX && s.windows.getOrNull(it.window)?.pkg?.startsWith(LiteScreen.OWN) != true
        }
        val nearest = reach.minByOrNull { abs(it.x - x) + abs(it.y - y) }
        val pkg = nearest?.let { s.windows.getOrNull(it.window)?.pkg } ?: s.front?.pkg
        if (!MessageGuard.contactsPlace(pkg)) return null
        // a microphone, attach, emoji or camera button anywhere under the finger (the nearest centre may be a label)
        SentState.extraRefusal(task, pkg, reach.map { node(it) })?.let { return it }
        if (nearest == null) return UNKNOWN_SPOT
        if (nearest.editable) return null
        if (LiteScreen.callLike(nearest)) app.maya.approvals.SafetyMode.callRefusal(task)?.let { return it }
        MessageGuard.detailsRefusal(task, pkg, listOf(node(nearest)))?.let { return it }
        if (titleLike(nearest, s, chat)) return MessageGuard.DETAILS_REFUSAL
        if (LiteScreen.isSend(nearest) || SmsTask.sendId(nearest.vid) || s.sendButton()?.id == nearest.id) return null
        // an unnamed button: Maya can't say what it does (Google Messages' microphone read this way)
        if (nearest.label.isBlank()) return UNKNOWN_SPOT
        return null
    }

    /** The chat's title at the top: the window's title, or the contact's name, in the top band, not a box. */
    @JvmStatic
    fun titleLike(it: LiteScreen.Item, s: LiteScreen, chat: String?): Boolean {
        if (it.editable || it.y >= TITLE_BAND_PX) return false
        val label = LiteScreen.norm(it.label)
        if (label.isEmpty()) return false
        val names = listOfNotNull(s.front?.title, chat, chat?.substringBefore(" ("))
            .map { LiteScreen.norm(it) }.filter { it.isNotEmpty() }
        return names.any { it == label }
    }

    private fun node(it: LiteScreen.Item) =
        UiNode(id = it.vid.ifEmpty { null }, text = it.text, desc = it.desc, editable = it.editable, clickable = it.clickable)
}
