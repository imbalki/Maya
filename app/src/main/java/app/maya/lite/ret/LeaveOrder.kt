package app.maya.lite.ret

import app.maya.lite.MailTask

/**
 * AG-1, r33 item 4 (generalises r32's send-first rule): when Maya orders a task's steps, it prefers an order that
 * never leaves work half done in one app: everything needed from the item's screen is captured there, the item is
 * finished (sent, saved) there, and only then does Maya move on to the steps elsewhere that use what it captured.
 * Not when the user's words fix the order ([fixed]: "don't send it until …", "in this order"): then the captures still
 * come first, the steps elsewhere follow, and the item is finished last (Maya keeps it meanwhile: [Recipe.keep]).
 *
 * Only steps elsewhere that use what was captured ([Role.SHARE]) are moved after the finish; a step elsewhere that
 * may bring something back to the item ([Role.OTHER]: look up an address, a price) keeps the task's order, and Maya
 * leaves and comes back for it (bookmark and return).
 *
 * Pure, for JVM tests.
 */
object LeaveOrder {
    enum class Role {
        /** Opens the work in its app (a new mail, a typed message, a note). */
        WRITE,
        /** Takes something from the item's screen (a screenshot of it). */
        CAPTURE,
        /** Finishes the item in its app (Send, Save). */
        COMMIT,
        /** A step elsewhere that only uses what was captured (the picture to WhatsApp, into a Keep note). */
        SHARE,
        /** Any other step. */
        OTHER,
    }

    data class Step(val key: String, val app: String, val role: Role)

    private val IN_ORDER = Regex("""(?iu)(?<![\p{L}])(?:in\s+(?:this|that|exactly\s+this|the\s+same)\s+order|in\s+the\s+order\s+(?:given|written|i\s+said)|exact\s+order)(?![\p{L}])""")

    /** The user's words fix the order: the item is finished only after the steps elsewhere (r32's sharesFirst, and "in this order"). */
    @JvmStatic
    fun fixed(task: String?): Boolean = app.maya.lite.TaskSplit.mailOf(task)?.sharesFirst ?: (MailTask.sharesFirst(task) || (!task.isNullOrBlank() && IN_ORDER.containsMatchIn(task)))

    /**
     * The keys of [steps] in the preferred order. The first [Role.WRITE] and its app's next [Role.COMMIT] bound the
     * item; the steps between them in the same app (captures) stay before any step elsewhere; the steps elsewhere go
     * after the finish unless [fixed]. Unchanged when the item has no finish, nothing elsewhere sits inside it, or a step
     * elsewhere isn't a [Role.SHARE].
     */
    @JvmStatic
    fun order(steps: List<Step>, fixed: Boolean): List<String> {
        val keys = steps.map { it.key }
        val w = steps.indexOfFirst { it.role == Role.WRITE }
        if (w < 0) return keys
        val app = steps[w].app
        val c = (w + 1 until steps.size).firstOrNull { steps[it].role == Role.COMMIT && steps[it].app == app } ?: return keys
        val inside = steps.subList(w + 1, c)
        val elsewhere = inside.filter { it.app != app }
        if (elsewhere.isEmpty() || elsewhere.any { it.role != Role.SHARE }) return keys
        val here = inside.filter { it.app == app }
        val mid = if (fixed) here + elsewhere + steps[c] else here + steps[c] + elsewhere
        return (steps.subList(0, w + 1) + mid + steps.subList(c + 1, steps.size)).map { it.key }
    }

    /** True when the preferred order finishes the item before the steps elsewhere. */
    @JvmStatic
    fun finishFirst(steps: List<Step>, fixed: Boolean): Boolean {
        val o = order(steps, fixed)
        val c = steps.firstOrNull { it.role == Role.COMMIT } ?: return false
        val firstShare = steps.firstOrNull { it.role == Role.SHARE } ?: return false
        return o.indexOf(c.key) < o.indexOf(firstShare.key)
    }

    /** r32's mail task as steps: the mail written (Gmail), each screenshot (Gmail), each share (elsewhere), Send (Gmail). */
    @JvmStatic
    fun mailSteps(before: List<String>): List<Step> {
        val out = mutableListOf(Step(MailTask.K_COMPOSE, Recipes.GMAIL, Role.WRITE))
        for (s in before) out += when (s) {
            MailTask.REGION, MailTask.FULL -> Step(MailTask.key(s), Recipes.GMAIL, Role.CAPTURE)
            MailTask.WHATSAPP -> Step(MailTask.key(s), Recipes.WHATSAPP, Role.SHARE)
            MailTask.KEEP_NOTE -> Step(MailTask.key(s), Recipes.KEEP, Role.SHARE)
            else -> Step(MailTask.key(s), "", Role.OTHER)
        }
        out += Step(MailTask.K_SEND, Recipes.GMAIL, Role.COMMIT)
        return out
    }
}
