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

    /**
     * AG-1, phone test 13: "build / make / write <a few words> app / widget / code / script …": the thing made is
     * the verb's own object (at most a few words between, none of them "in", "on", "to"…), so "make a note in the
     * Keep app" or "make a note: Maya test" is no coding task.
     */
    private val BUILD = Regex(
        "(?i)\\b(build|make|create|write|code|develop|program|generate|scaffold)\\s+(me\\s+)?" +
            "(?:(?!(?:in|on|at|into|to|for|with|from|using|and|then|called|named|saying)\\b)[\\w'-]+\\s+){0,4}?" +
            "(?<!qr |promo |otp |coupon |discount |pin )(apps?|widgets?|apk|code|scripts?|programs?|website|web ?site|web ?page|web ?app|games?|bots?|" +
            "extensions?|plugins?|functions?|class(es)?|api|server|cli|library|repo|project|modules?|components?)\\b",
    )

    /** Words that only come up in Maya's Linux, a terminal or a codebase: coding even after a phone verb. */
    private val STRONG_TECH = Regex(
        "(?i)\\b(linux|terminal|shell|bash|zsh|command line|command prompt|alpine|proot|npm|pip3?|gradle|docker(file)?|" +
            "compile|compiler|debug|debugger|stack ?trace|refactor|unit tests?|localhost|source code|codebase|" +
            "pull request|git (clone|commit|push|pull|status|init|log|diff|add|checkout|branch|merge|rebase|stash))\\b",
    )

    /** "run the date command", "run a script", "execute it in the terminal": terminal work. */
    private val RUN_CMD = Regex(
        "(?i)\\b(run|rerun|re-run|execute|exec)\\b.{0,30}?\\b(commands?|scripts?|code|programs?|tests?|in (the )?terminal)\\b|" +
            "\\b(the|a|this|that)\\s+[\\w-]+\\s+command\\b|^\\s*(ls|pwd|whoami|uname|mkdir|chmod)(\\s|$)",
    )

    /** Words that come up in coding, but also in a phone task ("search python tutorials on YouTube"). */
    private val TECH = Regex(
        "(?i)\\b(python|kotlin|javascript|typescript|java|html|css|node(js)?|git|repo|repository|sql|regex|yaml|" +
            "json file|markdown file|commit|script|scripts|folders?|directory|zip file)\\b",
    )

    /** Installing a language or a tool for code ("install python", "install git"): Linux work. */
    private val INSTALL_TECH = Regex(
        "(?i)\\b(install|uninstall|update|upgrade)\\b.{0,20}?\\b(python3?|node(js)?|npm|pip3?|git|gcc|clang|rust|" +
            "cargo|golang|jdk|openjdk|ffmpeg|apk add)\\b(?!\\s+app)",
    )

    /**
     * AG-1, phone test 11: a source file named by its name ("write a hello.py that prints the date and run it"): a
     * coding task, though no other coding word comes up.
     */
    private val CODE_FILE = Regex(
        "(?i)(?<![\\w/.])[\\w-]+\\.(py|js|mjs|cjs|ts|tsx|jsx|kt|kts|java|sh|bash|cpp|go|rs|rb|php|pl|lua|swift|dart|sql|" +
            "html?|css|ya?ml|toml|ipynb|gradle)\\b",
    )

    /** Files and folders in Maya's Linux (not a file on the phone's screen). */
    private val FILES = Regex("(?i)\\b(files? in linux|in linux|in my workspace|in the workspace)\\b")

    /**
     * AG-1, phone test 13: what the user does with the phone's apps: open, install, use an app, notes, messages,
     * calls, settings, search, alarms. With one of these, a weak coding word doesn't make it a coding task.
     */
    private val PHONE_VERB = Regex(
        "(?i)\\b(open|launch|start the|go to|install|uninstall|download the app|update the app|call|dial|ring|text|" +
            "sms|whatsapp|message|messages|send|reply|email|e-mail|mail|play|pause|search|look up|find|note|notes|" +
            "remind|reminder|alarm|timer|stopwatch|calendar|event|meeting|settings|wi-?fi|bluetooth|hotspot|" +
            "brightness|volume|ringtone|wallpaper|screenshot|screen shot|photo|photos|picture|selfie|camera|video|" +
            "navigate|directions|map|maps|order|buy|price|prices|compare|book|weather|news|tap|scroll|type|" +
            "contact|contacts|notification|notifications|battery|flashlight|torch|airplane mode|dark mode)\\b",
    )

    /** Apps people name in a phone task. */
    private val APP_NAME = Regex(
        "(?i)\\b(google keep|keep notes|keep app|whatsapp|telegram|instagram|facebook|messenger|twitter|" +
            "snapchat|linkedin|gmail|outlook|chrome|firefox|youtube|spotify|netflix|prime video|hotstar|amazon|" +
            "flipkart|myntra|meesho|swiggy|zomato|uber|paytm|phonepe|google pay|gpay|play store|google play|" +
            "calculator|clock|calendar|camera|gallery|google photos|files app|file manager|google maps|maps|" +
            "settings|contacts|phone app|dialer|messages app|google docs|google sheets|google drive|notion|" +
            "evernote|onenote|todoist|discord|slack|zoom|truecaller|github app|termux)\\b",
    )

    /** A phone action said first ("open …", "call …"): the quick helper even when a weak tech word follows ("open GitHub"). */
    private val PHONE_FIRST = Regex(
        "(?i)^\\s*(please\\s+|hey maya,?\\s+|maya,?\\s+)?(open|launch|start|go to|install|call|dial|ring|text|sms|" +
            "whatsapp|message|play|search|set|turn|take|send)\\b",
    )

    /**
     * Is this a coding or building task (the chat's agent)? AG-1, phone test 13: strong signs of code (a source file,
     * Linux or terminal words, a command to run, "build an app") win; then a phone verb or an app's name makes it a
     * phone task (the quick helper); only then do weaker coding words (python, git, html…) count.
     */
    @JvmStatic
    fun isCoding(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (CODE_FILE.containsMatchIn(t) || STRONG_TECH.containsMatchIn(t) || RUN_CMD.containsMatchIn(t) ||
            INSTALL_TECH.containsMatchIn(t) || FILES.containsMatchIn(t)) return true
        if (BUILD.containsMatchIn(t)) return true
        if (isPhoneTask(t)) return false
        return TECH.containsMatchIn(t)
    }

    /** Does the message name an app the phone has (Keep, WhatsApp, Calculator…)? */
    @JvmStatic
    fun namesApp(text: String): Boolean = APP_NAME.containsMatchIn(text)

    /** AG-1, phone test 13: a task done with the phone's apps (a phone verb, said first or anywhere, or an app's name). */
    @JvmStatic
    fun isPhoneTask(text: String): Boolean =
        PHONE_FIRST.containsMatchIn(text) || PHONE_VERB.containsMatchIn(text) || APP_NAME.containsMatchIn(text)

    /**
     * AG-1, phone test 13 (in a chat where OpenCode had just run hello.py, "run the date command" went to the quick
     * helper, which opened a terminal app): words that carry on a coding turn ("run it again", "what's the output",
     * "fix the error", "now print the time too"). Said right after a coding turn, the message stays with the agent,
     * unless it is plainly a phone task (an app's name, or a phone verb said first).
     */
    private val FOLLOW_UP = Regex(
        "(?i)\\b(run|rerun|re-run|execute|command|commands|script|scripts|file|files|folder|output|error|errors|bug|" +
            "bugs|fix|print|prints|again|code|function|line|lines|edit|rename|delete it|change it|add|test|tests|" +
            "ls|cd|cat|echo|pwd|whoami|uname|mkdir|rm|chmod|date|time|log|logs|result|it)\\b",
    )

    /** Follow-up words that are about the code itself ("open the file", "show the output"): the agent's, said any way. */
    private val CODE_FOLLOW = Regex("(?i)\\b(commands?|scripts?|files?|folders?|output|errors?|code|function|terminal)\\b")

    /** Does [text], said right after a coding turn, carry it on (the agent keeps it)? */
    @JvmStatic
    fun continuesCoding(text: String): Boolean {
        val t = text.trim()
        if (t.isEmpty()) return false
        if (isCoding(t)) return true
        if (APP_NAME.containsMatchIn(t)) return false
        if (CODE_FOLLOW.containsMatchIn(t)) return true
        if (PHONE_FIRST.containsMatchIn(t)) return false
        return FOLLOW_UP.containsMatchIn(t)
    }

    /**
     * The helper for this message: the chat's [pin] when set; else coding goes to the agent and everything else to
     * the quick helper. [quickReady]: an online service Maya can call itself is set up and the quick helper is on;
     * without it every message goes to the agent, as before.
     */
    @JvmStatic
    fun decide(text: String, pin: String?, quickReady: Boolean): Helper = decide(text, pin, quickReady, false)

    /**
     * As above; [afterCoding]: the chat's last message was a coding task its agent took. AG-1, phone test 13: a
     * follow-up that carries that work on ([continuesCoding]) stays with the agent.
     */
    @JvmStatic
    fun decide(text: String, pin: String?, quickReady: Boolean, afterCoding: Boolean): Helper = when {
        !quickReady -> Helper.AGENT
        pin == PIN_AGENT -> Helper.AGENT
        pin == PIN_QUICK -> Helper.QUICK
        // MA-5 (owner-approved "Maya writes, Maya runs"): a widget or mini app is written by the user's model through
        // the quick helper and run by Maya, not built as an APK by the agent (an Android app still is)
        app.maya.miniapp.MiniAppIntent.applies(text) -> Helper.QUICK
        isCoding(text) -> Helper.AGENT
        afterCoding && continuesCoding(text) -> Helper.AGENT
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

    // AG-1, PR-1 (phone test): no model picked for the quick helper: asked once in the chat, never picked silently
    private const val MODEL_ASK = "Which model should $QUICK_NAME use? Tap to choose."

    /** The chat's question when no model is picked for the quick helper (this task goes to the agent meanwhile). */
    @JvmStatic
    fun modelAskNote(agentName: String): String = "$agentName is doing this. $MODEL_ASK"

    /** Is this chat note that question (the chat makes it tappable, with a short list)? */
    @JvmStatic
    fun isModelAsk(text: String?): Boolean = text != null && text.endsWith(MODEL_ASK)

    /** Said after a model was chosen there. */
    @JvmStatic
    fun modelChosenNote(model: String): String =
        "$QUICK_NAME will use $model. You can change it in Settings, under Quick helper."
}

/**
 * AG-1, PR-1 (phone test: Maya used Gemini 2.5 Flash Lite while the user had picked DeepSeek): the service and model
 * the quick helper uses are always the user's own pick. The chat's model when it is an online service with an
 * OpenAI-style address Maya holds the key for, or an OpenRouter model of the chat's agent ("openrouter/vendor/model",
 * as OpenCode names them); else the model set in Settings ([QuickSettings]); else the model the user picked for the
 * service ([Svc.defaultModel], their own pick only). With none of these the choice has no model: Maya asks once in the
 * chat which one to use, and never picks one silently.
 */
object QuickService {
    /**
     * A service as the quick helper sees it ([base]: its OpenAI-style address; [hasKey]: a key is saved, or none is
     * needed; [defaultModel]: the model the user picked for this service, "" when they picked none).
     */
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

    /** [model] "": no model picked anywhere; ask the user ([needsModel]). */
    data class Choice(val svc: Svc, val model: String) {
        val needsModel: Boolean get() = model.isBlank()
    }

    /**
     * [chatRef]: the chat's model as "@id/model", an agent's own model ("openrouter/vendor/model", a plan model) or "".
     * [setting]: the model set in Settings as "@id/model" or a bare OpenRouter model id ("" for none). Null when no
     * service can be used; a choice with no model when none was picked (PR-1: ask, don't pick).
     */
    @JvmStatic
    fun pick(chatRef: String?, setting: String?, services: List<Svc>): Choice? {
        val usable = services.filter { it.usable }
        if (usable.isEmpty()) return null
        ref(chatRef)?.let { (id, model) ->
            usable.firstOrNull { it.id == id }?.let { if (model.isNotBlank()) return Choice(it, model) }
        }
        val or = usable.firstOrNull { it.openRouter }
        // the chat's agent runs an OpenRouter model of its own list: the same model, with Maya's OpenRouter key
        val c = chatRef?.trim().orEmpty()
        if (or != null && c.startsWith("openrouter/", ignoreCase = true) && c.length > "openrouter/".length) {
            return Choice(or, c.substring("openrouter/".length))
        }
        val s = setting?.trim().orEmpty()
        ref(s)?.let { (id, model) ->
            usable.firstOrNull { it.id == id }?.let { if (model.isNotBlank()) return Choice(it, model) }
        }
        if (or != null) {
            val model = if (s.isNotEmpty() && !s.startsWith("@")) s else or.defaultModel
            return Choice(or, model)
        }
        val any = usable.firstOrNull { it.defaultModel.isNotBlank() } ?: usable.first()
        return Choice(any, any.defaultModel)
    }

    private fun ref(r: String?): Pair<String, String>? {
        if (r == null || !r.startsWith("@") || r.indexOf('/') < 0) return null
        return r.substring(1, r.indexOf('/')) to r.substring(r.indexOf('/') + 1)
    }
}

/**
 * AG-1, PR-1: fast OpenRouter models that follow a JSON format well, offered (never picked) when the user hasn't chosen
 * a model for the quick helper.
 */
object QuickModels {
    val PREFERRED = listOf(
        "google/gemini-2.5-flash-lite",
        "openai/gpt-4.1-mini",
        "google/gemini-2.0-flash-001",
        "openai/gpt-4o-mini",
        "mistralai/mistral-small-3.2-24b-instruct",
        "meta-llama/llama-3.3-70b-instruct",
    )

    /** A short list to offer: the service's own pick and the chat's first, then fast ones OpenRouter still lists. */
    @JvmStatic
    fun suggestions(listed: List<String>, first: List<String> = emptyList(), max: Int = 5): List<String> {
        val set = listed.toHashSet()
        val fast = if (set.isEmpty()) PREFERRED else PREFERRED.filter { it in set }
        return (first.filter { it.isNotBlank() } + fast).distinct().take(max)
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

    private const val PLANNER = "planner"

    /** AG-1, r19: the planner model ("" : the same model as the quick helper's steps). */
    @JvmStatic
    fun planner(c: Context): String = c.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(PLANNER, "").orEmpty()

    @JvmStatic
    fun setPlanner(c: Context, model: String) {
        c.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(PLANNER, model.trim()).apply()
    }

    /** The planner's line in the quick helper's setting. */
    @JvmStatic
    fun plannerSummary(model: String): String = "Plans with " + model.trim().ifBlank { "the same model" }

    /** The line under "Quick helper" in Settings. */
    @JvmStatic
    fun summary(on: Boolean, model: String): String =
        if (!on) "Off: every task goes to your agent" else "Phone tasks, fast · " + model.ifBlank { "the model you picked for your chat" }
}

/**
 * AG-1, PR-1 (phone test 11): the chat model reference ("@service/model") for the OpenRouter model the user picked,
 * which OpenCode then runs through Maya's relay with the saved key. A model written as OpenCode names it
 * ("openrouter/vendor/model") is taken as the same model.
 */
object OpenRouterPick {
    @JvmStatic
    fun ref(serviceId: String, model: String): String? {
        val m = model.trim().removePrefix("openrouter/")
        if (serviceId.isBlank() || m.isBlank()) return null
        return "@$serviceId/$m"
    }
}
