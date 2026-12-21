package app.maya.lite

import android.content.Context

/**
 * AG-1, UX-8: which helper does a chat's message. Everyday phone tasks (open an app, tap, type, call, SMS, WhatsApp,
 * search in an app, compare prices, read the screen) go to Maya's quick helper ([LiteAgent] with an online model,
 * one plain HTTPS request a step from Maya itself: no Linux, no proot, a short prompt). Coding and building tasks
 * (an app or a widget, code, files in Linux) stay with the chat's agent (OpenCode by default), as does a chat where
 * the user picked the agent themselves ([PIN_AGENT]).
 *
 * Plain keyword rules, so they are easy to test and to explain: no model is asked.
 */
object QuickRoute {
    enum class Helper { QUICK, AGENT }

    /** The chat's pin ([Sessions.Session.helper]): none (Maya decides), the quick helper, or the chat's agent. */
    const val PIN_NONE = ""
    const val PIN_QUICK = "quick"
    const val PIN_AGENT = "agent"

    /** The quick helper's name in the chat (UX-8: plain words). */
    const val QUICK_NAME = "Maya's quick helper"

    /** Status line while it works. */
    const val QUICK_STATUS = "Maya's quick helper is working…"

    /** "build / make / write … app / widget / code …": a coding task. */
    private val BUILD = Regex(
        "(?i)\\b(build|make|create|write|code|develop|program|generate|scaffold)\\b.{0,40}?\\b" +
            "(apps?|widgets?|apk|code|scripts?|programs?|website|web ?site|web ?page|games?|bots?|extensions?|" +
            "plugins?|functions?|class|api|server|tool|cli|library|tests?|repo|project)\\b",
    )

    /** Words that only come up in coding or in Maya's Linux. */
    private val TECH = Regex(
        "(?i)\\b(python|kotlin|javascript|typescript|java|html|css|node(js)?|npm|pip|gradle|git|repo|repository|" +
            "compile|compiler|debug|stack ?trace|refactor|unit tests?|linux|terminal|shell|bash|sql|docker(file)?|regex|" +
            "yaml|source code|codebase|pull request|commit|branch|localhost|json file|markdown file|alpine|proot)\\b",
    )

    /** Files and folders in Maya's Linux (not a file on the phone's screen). */
    private val FILES = Regex("(?i)\\b(files? in linux|in linux|in my workspace|folders?|directory|spreadsheet|excel|csv|zip file)\\b")

    /** A phone action said first ("open …", "call …"): the quick helper even when a tech word follows ("open GitHub"). */
    private val PHONE_FIRST = Regex(
        "(?i)^\\s*(please\\s+|hey maya,?\\s+|maya,?\\s+)?(open|launch|start|go to|call|dial|ring|text|sms|whatsapp|" +
            "message|play)\\b",
    )

    /** Is this a coding or building task (the chat's agent)? */
    @JvmStatic
    fun isCoding(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        val build = BUILD.containsMatchIn(t)
        if (build) return true
        if (PHONE_FIRST.containsMatchIn(t)) return false
        return TECH.containsMatchIn(t) || FILES.containsMatchIn(t)
    }

    /**
     * The helper for this message: the chat's [pin] when set; else coding goes to the agent and everything else to
     * the quick helper. [quickReady]: an online service Maya can call itself is set up and the quick helper is on;
     * without it every message goes to the agent, as before.
     */
    @JvmStatic
    fun decide(text: String, pin: String?, quickReady: Boolean): Helper = when {
        !quickReady -> Helper.AGENT
        pin == PIN_AGENT -> Helper.AGENT
        pin == PIN_QUICK -> Helper.QUICK
        isCoding(text) -> Helper.AGENT
        else -> Helper.QUICK
    }

    // ------------------------------------------------------------------ the note in the chat and its switch

    private const val TAP_FOR_AGENT = "Tap to use "
    private const val INSTEAD = " instead."

    /** Said in the chat when the quick helper takes a message: which helper, and the one-tap switch to the agent. */
    @JvmStatic
    fun quickNote(agentName: String): String = "$QUICK_NAME is doing this. $TAP_FOR_AGENT$agentName$INSTEAD"

    /** Said when the agent takes a message Maya could have given the quick helper. */
    @JvmStatic
    fun agentNote(agentName: String): String = "$agentName is doing this. $TAP_FOR_AGENT$QUICK_NAME$INSTEAD"

    /** Is this chat note one of the two above (the chat makes it tappable)? */
    @JvmStatic
    fun isSwitchNote(text: String?): Boolean =
        text != null && text.contains(" is doing this. $TAP_FOR_AGENT") && text.endsWith(INSTEAD)

    /** The pin a tap on that note sets: the helper it offers. */
    @JvmStatic
    fun switchTarget(text: String): String =
        if (text.contains("$TAP_FOR_AGENT$QUICK_NAME$INSTEAD")) PIN_QUICK else PIN_AGENT

    /** Said after the tap. */
    @JvmStatic
    fun switchedNote(pin: String, agentName: String): String =
        if (pin == PIN_QUICK) "Your next messages in this chat go to $QUICK_NAME."
        else "Your next messages in this chat go to $agentName."
}

/**
 * AG-1: the service and model the quick helper uses. The chat's own model when it is an online service with an
 * OpenAI-style address Maya holds the key for; else the model set in Settings ([QuickSettings]); else the first
 * OpenRouter service, with [QuickModels.choose]. OpenCode Go's key lives only in OpenCode's own store (Maya keeps
 * none), so Go chats use the OpenRouter key when there is one.
 */
object QuickService {
    /** A service as the quick helper sees it ([base]: its OpenAI-style address; [hasKey]: a key is saved, or none is needed). */
    data class Svc(
        val id: String,
        val name: String,
        val base: String,
        val hasKey: Boolean,
        val off: Boolean,
        val models: List<String> = emptyList(),
        val defaultModel: String = "",
    ) {
        val usable: Boolean get() = !off && hasKey && base.isNotBlank()
        val openRouter: Boolean get() = base.contains("openrouter.ai", ignoreCase = true)
    }

    data class Choice(val svc: Svc, val model: String)

    /**
     * [chatRef]: the chat's model as "@id/model" (or a plan model, or ""). [setting]: the model set in Settings as
     * "@id/model" or a bare OpenRouter model id ("" for the default). Null when no service can be used.
     */
    @JvmStatic
    fun pick(chatRef: String?, setting: String?, services: List<Svc>): Choice? {
        val usable = services.filter { it.usable }
        if (usable.isEmpty()) return null
        ref(chatRef)?.let { (id, model) ->
            usable.firstOrNull { it.id == id }?.let { if (model.isNotBlank()) return Choice(it, model) }
        }
        val s = setting?.trim().orEmpty()
        ref(s)?.let { (id, model) ->
            usable.firstOrNull { it.id == id }?.let { if (model.isNotBlank()) return Choice(it, model) }
        }
        val or = usable.firstOrNull { it.openRouter }
        if (or != null) {
            val model = if (s.isNotEmpty() && !s.startsWith("@")) s else QuickModels.choose(or.models)
            return Choice(or, model)
        }
        val any = usable.first()
        val model = any.defaultModel.ifBlank { any.models.firstOrNull().orEmpty() }
        return if (model.isBlank()) null else Choice(any, model)
    }

    private fun ref(r: String?): Pair<String, String>? {
        if (r == null || !r.startsWith("@") || r.indexOf('/') < 0) return null
        return r.substring(1, r.indexOf('/')) to r.substring(r.indexOf('/') + 1)
    }
}

/** AG-1: the quick helper's default OpenRouter model: fast, cheap, follows a JSON format well, no long thinking. */
object QuickModels {
    /** Best first; the first one OpenRouter still lists is used (all when the list isn't known yet). */
    val PREFERRED = listOf(
        "google/gemini-2.5-flash-lite",
        "openai/gpt-4.1-mini",
        "google/gemini-2.0-flash-001",
        "openai/gpt-4o-mini",
        "mistralai/mistral-small-3.2-24b-instruct",
        "meta-llama/llama-3.3-70b-instruct",
    )

    @JvmStatic
    val DEFAULT: String get() = PREFERRED.first()

    @JvmStatic
    fun choose(listed: List<String>): String {
        if (listed.isEmpty()) return DEFAULT
        val set = listed.toHashSet()
        return PREFERRED.firstOrNull { it in set } ?: DEFAULT
    }
}

/** AG-1: the quick helper's settings (Settings → Quick helper): on or off, and its model ("": the default). */
object QuickSettings {
    private const val FILE = "maya_quick"
    private const val ON = "on"
    private const val MODEL = "model"

    @JvmStatic
    fun on(c: Context): Boolean = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(ON, true)

    @JvmStatic
    fun model(c: Context): String = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(MODEL, "").orEmpty()

    @JvmStatic
    fun set(c: Context, on: Boolean, model: String) {
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(ON, on).putString(MODEL, model.trim()).apply()
    }

    /** The line under "Quick helper" in Settings. */
    @JvmStatic
    fun summary(on: Boolean, model: String): String =
        if (!on) "Off: every task goes to your agent" else "Phone tasks, fast · " + model.ifBlank { QuickModels.DEFAULT + " (default)" }
}
