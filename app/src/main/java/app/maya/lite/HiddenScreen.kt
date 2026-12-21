package app.maya.lite

/**
 * PC-2, PC-4, AG-1 (phone test 12): on realme, an app opened on Maya's hidden screen can read as empty to the
 * accessibility reader (Calculator showed nothing, and the helper then gave an answer it worked out itself). After an
 * app opens there, Maya reads it up to three times; still blank, the task moves to the real screen (as Watch), Maya
 * says so once, and remembers the app so it goes to the real screen straight away next time. Pure: unit-tested.
 */
object HiddenScreen {
    /** Said once, the first time an app is moved for this reason. */
    const val NOTE = "This app doesn't work on the hidden screen on this phone, so I'm doing it on your screen."

    /** Extra reads after the first, a second apart, before an app counts as blank there. */
    const val RETRIES = 2

    /** Did open_app put the app on the hidden screen? (its answer says "… background screen") */
    @JvmStatic
    fun onHidden(openResult: String): Boolean = openResult.contains("background screen")

    /** The package open_app named ("Opened Calculator (com.coloros.calculator) …"), or null. */
    @JvmStatic
    fun packageOf(openResult: String): String? =
        Regex("""Opened .*?\(([A-Za-z][\w]*(?:\.[\w]+)+)\)""").find(openResult)?.groupValues?.get(1)

    /**
     * Does this read show nothing of the app? No items outside Maya's own windows, or only one bare node (a root
     * with no words); also a read that fell back to the user's own screen because the hidden one had no app on it.
     */
    @JvmStatic
    fun blank(raw: String, s: LiteScreen): Boolean {
        if (raw.contains(USER_SCREEN)) return true
        val own = s.items.filter { s.windows.getOrNull(it.window)?.pkg?.startsWith(LiteScreen.OWN) != true }
        if (own.isEmpty()) return true
        return own.size == 1 && own[0].label.isBlank() && own[0].hint.isBlank() && !own[0].editable
    }

    /** How read_screen starts when it shows the user's real screen in place of the chat's own (Tools.readScreen). */
    const val USER_SCREEN = "This is the user's real screen, read only"

    private val USE_APP = Regex(
        "(?i)\\b(use|using|open|opening|in|with|via|through)\\s+(the\\s+|my\\s+)?[\\p{L}\\d][\\p{L}\\d'-]*(\\s+[\\p{L}\\d][\\p{L}\\d'-]*){0,2}\\s+(app|application)\\b",
    )
    private val USE_NAMED = Regex(
        "(?i)\\b(use|using|open|opening|with|via)\\s+(the\\s+|my\\s+)?(calculator|calendar|clock|camera|gallery|photos|settings|notes|files|maps|chrome|youtube|whatsapp|amazon|flipkart|play store|contacts|messages)\\b",
    )

    /**
     * AG-1: does the task say to do it in an app? Then done must follow a read where Maya saw that app working; an
     * answer the model worked out itself (Calculator read empty, "391") doesn't count.
     */
    @JvmStatic
    fun wantsApp(task: String): Boolean = USE_APP.containsMatchIn(task) || USE_NAMED.containsMatchIn(task)

    /** What the model is told when its done came without the app ever being seen at work. */
    const val NO_APP_SEEN = "Not finished: the task says to use the app, and Maya never saw the app working, so an " +
        "answer you worked out yourself doesn't count. Open the app and do it there, or use done and say you couldn't."

    /** The answer when the model still gives one of its own. */
    const val NO_APP_ANSWER = "I couldn't do this in the app: Maya never saw the app working, so I won't give an " +
        "answer of my own."
}

/**
 * AG-1, AP-1 (phone test 12): realme's App Lock (the "Privacy password" screen of com.coloros.safecenter) over an app
 * Maya opened. Maya never types or taps there: it asks the user to unlock it on the screen, or to skip. Pure.
 */
object AppLock {
    private val PKG = Regex("(?i)(\\.safecenter\\b|com\\.oplus\\.safecenter|applock|app\\.lock|privacy\\.?lock|\\.securitycheck)")
    private val TEXT = Regex(
        "(?i)^(privacy password|enter (your |the )?privacy password|enter (your )?(privacy )?(pin|pattern)|app lock|" +
            "enter (your )?app lock (password|pin|pattern)|enter (your )?(password|pin|pattern) to (open|unlock|use)\\b.*|" +
            "draw (your )?(privacy |app lock |unlock )?pattern( to (open|unlock)\\b.*)?|unlock to (open|use)\\b.*|" +
            "use (your )?fingerprint to unlock\\b.*|verify (your )?(privacy )?password)$",
    )

    /** Is an App Lock screen in front (its package, or its words)? */
    @JvmStatic
    fun locked(s: LiteScreen): Boolean {
        val front = s.front
        if (front?.pkg != null && PKG.containsMatchIn(front.pkg)) return true
        if (front?.title != null && TEXT.matches(LiteScreen.norm(front.title))) return true
        return s.items.any { TEXT.matches(LiteScreen.norm(it.label)) || (it.editable && TEXT.matches(LiteScreen.norm(it.hint))) }
    }

    @JvmStatic
    fun question(app: String): String = "${AppFinder.displayName(app)} is locked with your App Lock. Unlock it on the screen, use the web version, or skip?"

    const val UNLOCKED = "Unlock done"
    /** AG-1, AG-9, AP-1: go on with the same task on the app's web version in Maya's own browser instead. */
    const val USE_WEB = Fallback.USE_WEB
    const val SKIP = "Skip"

    @JvmStatic
    fun options(): List<String> = listOf(UNLOCKED, USE_WEB, SKIP)

    /** The user's answer as one of the options (typed words read loosely); null: none. */
    @JvmStatic
    fun answer(result: String): String? {
        val t = result.trim()
        if (!t.startsWith("ANSWER", ignoreCase = true)) return null
        val said = t.substringAfter(':').trim().trim('"', '\u201c', '\u201d', ' ', '.').lowercase()
        return when {
            said.contains("browser") || Regex("\\bweb\\b").containsMatchIn(said) -> USE_WEB
            said.startsWith("skip") || said.startsWith("no") || said.startsWith("stop") || said.startsWith("cancel") -> SKIP
            said.startsWith("unlock") || said.startsWith("done") || said.startsWith("yes") || said == "ok" || said.contains("unlocked") -> UNLOCKED
            else -> null
        }
    }

    /** What the model is told when it tries to type or tap on the lock. */
    const val NEVER_TYPE = "Maya never types or taps on an App Lock screen: only the user unlocks it."
}
