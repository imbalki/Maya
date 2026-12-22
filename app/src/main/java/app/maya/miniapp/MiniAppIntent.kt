package app.maya.miniapp

/**
 * MA-5, AG-1: is a message a request to build (or change) a mini app or a home-screen widget? Then Maya's quick
 * helper has the user's own model write it ([MiniAppMaker]) instead of an agent building an APK. Plain word rules,
 * easy to test. An Android app (an APK) stays with the agent's app-building skill. Pure.
 */
object MiniAppIntent {
    private const val VERB = "build|make|create|design|generate|write|code|develop"

    /** "build me a home-screen widget", "make a mini app", "create an expense tracker", "an app to track…". */
    private val NEW = Regex(
        "(?i)\\b($VERB)\\b.{0,60}?\\b(" +
            "widgets?|mini[ -]?apps?|tiny apps?|small apps?|web ?apps?|trackers?|dashboards?|" +
            "apps?\\s+(that|which|to|for)\\s+(track|log|count|record|note|list|keep|read|scan|calculate|show|remember|manage|split|sum)\\w*" +
            ")\\b",
    )

    /** The widget is placed on the home screen (a phone task: "add the clock widget"), not built. */
    private val PLACE_ONLY = Regex("(?i)^\\s*(please\\s+)?(add|put|place|remove|move|resize)\\b.{0,40}\\bwidget\\b(?!.{0,80}\\b(that|which|to track|for tracking|tracks|shows)\\b)")

    /** An Android app (an APK, Play Store, Kotlin/Java project): the agent's app-building skill. */
    private val APK = Regex("(?i)\\b(apk|android app|android studio|play store app|kotlin|jetpack|gradle|java app|flutter|react native)\\b")

    /** "change / update / edit / fix my <name> …", "add a column to my tracker". */
    private val EDIT = Regex("(?i)\\b(change|update|edit|modify|fix|improve|redesign|rename|add|remove|delete|turn)\\b.{0,60}?\\bmy\\s+([\\w' -]{2,40}?)\\s*(mini[ -]?app|widget|tracker|app)?\\b")

    /** Mini apps on this phone by name (lower case), kept up to date by [MiniAppStore]: an edit names one. */
    @Volatile
    @JvmStatic
    var known: Set<String> = emptySet()

    /** Is [text] a request for a new mini app or widget? */
    @JvmStatic
    fun isNew(text: String?): Boolean {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || APK.containsMatchIn(t)) return false
        if (PLACE_ONLY.containsMatchIn(t)) return false
        return NEW.containsMatchIn(t)
    }

    /**
     * The mini app [text] asks to change ("change my expense tracker to show…"), by its name in [names], or null.
     * A name matches by its words ("expense tracker" for "Expense tracker"), or "my widget"/"my mini app" when there is
     * exactly one.
     */
    @JvmStatic
    @JvmOverloads
    fun editTarget(text: String?, names: Collection<String> = known): String? {
        val t = text?.trim().orEmpty()
        if (t.isEmpty() || names.isEmpty() || APK.containsMatchIn(t)) return null
        if (!EDIT.containsMatchIn(t)) return null
        val low = norm(t)
        val hit = names.filter { n -> norm(n).let { it.isNotEmpty() && low.contains(it) } }.maxByOrNull { it.length }
        if (hit != null) return hit
        if (names.size == 1 && Regex("(?i)\\bmy\\s+(mini[ -]?app|widget|tracker)\\b").containsMatchIn(t)) return names.first()
        return null
    }

    /** Is [text] a mini-app request (new, or a change to one Maya has)? */
    @JvmStatic
    @JvmOverloads
    fun applies(text: String?, names: Collection<String> = known): Boolean = isNew(text) || editTarget(text, names) != null

    /** Does the request want it on the home screen (Maya offers the widget at the end either way)? */
    @JvmStatic
    fun wantsWidget(text: String?): Boolean = Regex("(?i)\\b(widget|home ?-?screen)\\b").containsMatchIn(text.orEmpty())

    private fun norm(s: String): String = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
}

/**
 * MA-4: where a picture shared to "Add to a Maya mini app" goes: straight to the one mini app that takes shared
 * pictures, else a choice among them (all mini apps when none says it takes them). Pure.
 */
object ShareRoute {
    sealed class Route {
        data class Direct(val id: String) : Route()
        data class Choose(val ids: List<String>) : Route()
        object None : Route()
    }

    @JvmStatic
    fun pick(apps: List<MiniAppManifest>, mime: String?): Route {
        if (apps.isEmpty()) return Route.None
        val takes = apps.filter { a -> a.share?.let { accepts(it.accepts, mime) } == true }
        return when {
            takes.size == 1 -> Route.Direct(takes[0].id)
            takes.size > 1 -> Route.Choose(takes.map { it.id })
            apps.size == 1 -> Route.Direct(apps[0].id)
            else -> Route.Choose(apps.map { it.id })
        }
    }

    /** Does a share's [pattern] ("image/*", "*/*", "image/png") take [mime] (null: an image)? */
    @JvmStatic
    fun accepts(pattern: String, mime: String?): Boolean {
        val m = (mime ?: "image/*").lowercase()
        val p = pattern.lowercase().trim()
        if (p == "*/*" || p == m) return true
        if (p.endsWith("/*")) return m.substringBefore('/') == p.substringBefore('/')
        return m.endsWith("/*") && m.substringBefore('/') == p.substringBefore('/')
    }

    /** The JavaScript that hands a shared picture (its path in the app's folder) to the mini app's onShare. */
    @JvmStatic
    fun script(path: String): String = "window.__mayaShare && window.__mayaShare(" + org.json.JSONObject.quote(path) + ");"
}
