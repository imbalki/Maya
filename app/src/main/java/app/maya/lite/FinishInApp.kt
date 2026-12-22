package app.maya.lite

/**
 * AG-1, phone test 13. Pure, so the rules are unit-tested.
 * - "Calculator 17×23": the helper typed 17×23 but never pressed "=", and answered 391 from its own maths. A done for
 *   a calculation in an app is not taken while the app's screen doesn't show the answer's number: the helper is told
 *   once to press = (or the app's last button) and read the result there.
 * - "run the date command" went to the quick helper, which opened the separate Termux app: the quick helper never opens
 *   a terminal app for a task that didn't name one; commands run in Maya's Linux, through the coding agent.
 * - The helper said Maya's accessibility service wasn't connected while its screen steps worked: such an answer is
 *   not taken unless a screen tool really said so.
 */
object FinishInApp {
    private val CALC = Regex("(?i)\\b(calculator|calculate|calc)\\b")
    private val SUM = Regex("\\d\\s*[×xX*÷/+−-]\\s*\\d")
    private val NUM = Regex("\\d+(?:[.,]\\d+)*")

    /** Is the task a calculation done in an app (Calculator, or a sum the task says to do in an app)? */
    @JvmStatic
    fun calcTask(task: String): Boolean = CALC.containsMatchIn(task) || (SUM.containsMatchIn(task) && HiddenScreen.wantsApp(task))

    /** The numbers in [text], written alike ("1,234" and "1234" are one number; "391.0" is "391"). */
    @JvmStatic
    fun numbers(text: String): Set<String> = NUM.findAll(text).map { m ->
        var n = m.value.replace(",", "")
        if (n.contains('.')) n = n.trimEnd('0').trimEnd('.')
        n
    }.filter { it.isNotEmpty() }.toSet()

    /**
     * Does the helper's [answer] to a calculation [task] give a number the app's screen ([screen]: the newest read)
     * doesn't show? Numbers the task itself names don't count (17 and 23 in "17×23").
     */
    @JvmStatic
    fun resultMissing(task: String, answer: String, screen: String): Boolean {
        if (!calcTask(task)) return false
        val fresh = numbers(answer) - numbers(task)
        if (fresh.isEmpty()) return false
        val shown = numbers(screen.replace(Regex("@\\d+,\\d+"), " "))
        return fresh.none { it in shown }
    }

    /** What the helper is told when its answer isn't on the app's screen. */
    const val NOT_SHOWN = "Not finished: the app doesn't show this result. Press the button that finishes it in the " +
        "app (= in Calculator, or Send, Save, Done), then read the result from the screen and use done with it."

    /** The answer when the helper still gives a result the app never showed. */
    const val NOT_SHOWN_ANSWER = "I typed it in the app, but the app never showed the result, so I won't give an answer of my own."

    private val TERMINAL_APP = Regex("(?i)\\b(termux|terminal|terminal emulator|console|shell|jackpal|com\\.termux)\\b")
    private val NAMES_TERMINAL = Regex("(?i)\\b(termux|terminal emulator|terminal app)\\b")

    /** Should the quick helper not open [app] for [task]? A terminal app the task didn't name itself. */
    @JvmStatic
    fun blocksTerminal(app: String, task: String): Boolean = TERMINAL_APP.containsMatchIn(app) && !NAMES_TERMINAL.containsMatchIn(task)

    /** UX-8: the answer then (plain words, and what to do instead). */
    const val TERMINAL_ANSWER = "Commands run in Maya's own Linux, not in a terminal app, so I didn't open one. Your " +
        "coding agent runs them: send it as a coding task (for example \"run the date command\")."

    private val NO_ACCESS = Regex(
        "(?i)(accessibility service|maya'?s accessibility|maya.{0,20}accessibility)\\b.{0,40}?\\b(not|isn't|is not|" +
            "wasn't|was not|isn’t)\\s+(connected|enabled|on|turned on|running|working|available)",
    )

    /** Does the helper's answer say Maya's accessibility service is off? */
    @JvmStatic
    fun claimsNoAccess(answer: String): Boolean = NO_ACCESS.containsMatchIn(answer)

    /** What the helper is told when it says so while the service is working. */
    const val ACCESS_IS_ON = "Not finished: Maya's accessibility service is connected and working (your screen steps " +
        "worked). Don't say it is off. Carry on with the task in the app, or use done and say what really went wrong."

    /** The answer when it still says so. */
    const val ACCESS_IS_ON_ANSWER = "I couldn't finish this. Maya's accessibility service is on and working, so try again, or ask in other words."
}
