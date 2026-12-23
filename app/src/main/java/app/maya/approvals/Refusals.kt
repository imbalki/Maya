package app.maya.approvals

import java.util.Locale

/**
 * AP-1, AP-3 (phone test: after Maya refused "open Messages", the agent opened Messages by its package name): what
 * was refused in a task stays refused by every other route until the task ends. A refusal is kept under keys for
 * what it was about: the app's package, the group of apps that do the same thing (every messaging app is one route
 * to the same message), and who a message or call was for. A later step with any of those keys is refused at once,
 * without a new card. Pure: Tools records and asks; the keys come from Maya's own reading (never the agent's words).
 */
class Refusals {
    private val byTask = HashMap<String, MutableMap<String, String>>()

    /** Remember that this step was refused in this task: keys (see [keysFor]), why: what to tell the agent. */
    @Synchronized
    fun record(task: String?, keys: Collection<String>, why: String) {
        if (task == null || keys.isEmpty()) return
        val m = byTask.getOrPut(task) { LinkedHashMap() }
        for (k in keys) m.putIfAbsent(k, why)
        if (byTask.size > 64) byTask.keys.firstOrNull { it != task }?.let { byTask.remove(it) }
    }

    /** The refusal a step with these keys falls under in this task, or null. */
    @Synchronized
    fun refused(task: String?, keys: Collection<String>): String? {
        if (task == null) return null
        val m = byTask[task] ?: return null
        return keys.firstNotNullOfOrNull { m[it] }
    }

    /** A task (a chat's run) starts or ends: its refusals go. */
    @Synchronized
    fun clear(task: String?) {
        if (task != null) byTask.remove(task)
    }

    /** r36 (memory): how many tasks' refusals are held now. */
    @Synchronized
    fun size(): Int = byTask.size

    companion object {
        /** The app-wide record (Tools). */
        @JvmField
        val INSTANCE = Refusals()

        /** Keys for an app (its package and its group). moneyApp: Maya's own check. */
        @JvmStatic
        @JvmOverloads
        fun appKeys(pkg: String?, moneyApp: Boolean = false): List<String> {
            if (pkg.isNullOrBlank()) return emptyList()
            val out = mutableListOf("app:" + pkg.lowercase(Locale.ROOT))
            CommitGuard.group(CommitGuard.appKind(pkg, moneyApp))?.let { out += "group:$it" }
            return out
        }

        /**
         * Keys for a link: sms:, smsto:, mms: and WhatsApp's links are messaging; tel: is a call; mailto: is email;
         * an intent: link names its package. Plain web pages have none (they are not a route to a refused step).
         */
        @JvmStatic
        fun urlKeys(url: String?): List<String> {
            val u = url?.trim() ?: return emptyList()
            val l = u.lowercase(Locale.ROOT)
            val scheme = l.substringBefore(':', "")
            val out = mutableListOf<String>()
            val target = u.substringAfter(':', "").substringBefore('?').removePrefix("//")
            when {
                scheme == "sms" || scheme == "smsto" || scheme == "mms" || scheme == "mmsto" -> {
                    out += "group:messaging"
                    CommitGuard.whoKey(decode(target))?.let { out += "to:$it" }
                }
                scheme == "tel" -> {
                    out += "group:calls"
                    CommitGuard.whoKey(decode(target))?.let { out += "to:$it" }
                }
                scheme == "mailto" -> out += "group:email"
                scheme == "whatsapp" || l.contains("://wa.me/") || l.contains("://api.whatsapp.com/") || l.contains("://web.whatsapp.com/") -> {
                    out += "app:com.whatsapp"
                    out += "group:messaging"
                    Regex("""(?:phone=|wa\.me/)(\+?\d{3,15})""").find(l)?.let { m -> CommitGuard.whoKey(m.groupValues[1])?.let { out += "to:$it" } }
                }
                scheme == "tg" || l.contains("://t.me/") -> {
                    out += "app:org.telegram.messenger"
                    out += "group:messaging"
                }
                scheme == "upi" -> out += "group:money"
                scheme == "intent" || scheme == "android-app" -> {
                    Regex("""(?:;package=|android-app://)([\w.]+)""").find(u)?.let { out += appKeys(it.groupValues[1]) }
                }
            }
            return out
        }

        private fun decode(s: String): String = runCatching { java.net.URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)

        /** Keys for a commit Maya found on the screen: its app, its group and who it was for. */
        @JvmStatic
        fun commitKeys(c: Commit, moneyApp: Boolean = false): List<String> {
            val out = appKeys(c.app, moneyApp).toMutableList()
            when (c.kind) {
                CommitKind.SEND_TEXT -> out += "group:messaging"
                CommitKind.CALL -> out += "group:calls"
                CommitKind.EMAIL -> out += "group:email"
                CommitKind.PAY -> out += "group:money"
                CommitKind.POST -> out += "group:posting"
                CommitKind.INSTALL -> out += "group:installs"
            }
            CommitGuard.whoKey(c.recipient)?.let { out += "to:$it" }
            return out.distinct()
        }

        /** Does a tool's answer say the step was refused (by Maya or by the user)? Not "not found" or a failure. */
        @JvmStatic
        fun isRefusal(answer: String?): Boolean {
            val a = answer?.trim() ?: return false
            return a.startsWith("BLOCKED") || a.startsWith("DENIED") || a.startsWith("Not tapped") ||
                    a.contains("did not approve") || a.contains("the user chose never") || a.startsWith("NOT ANSWERED")
        }

        /** The answer for a step that falls under an earlier refusal. */
        @JvmStatic
        fun answer(why: String): String =
            "BLOCKED by Maya: this was refused earlier in this task (" + CommitGuard.cut(why.trim(), 160) + "). Opening " +
                    "the app another way (its package name, a link, another app that does the same) is the same step, so it " +
                    "is refused too. Don't try again or another route; tell the user what you wanted to do and ask them."
    }
}
