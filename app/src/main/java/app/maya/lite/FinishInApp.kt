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
        "app (= in Calculator, or Send, Save, Done), then read the result from the screen and use done with it. " +
        "In Calculator that is the \"=\" key (labelled = or \"equals\"); the small grey line under the sum is only a preview."

    // ------------------------------------------------------------ AG-1, phone test 15: "=" really pressed

    private val EQUALS = setOf("=", "equals", "equal", "equal to", "equals sign", "result")
    private val CALC_INPUT = Regex("^(\\d+|[×xX*÷/+−\\-.,%()]|plus|minus|multiply|times|divide|divided by|point|decimal point|percent)$")

    /** Is this item a calculator's "=" key (its label, or its description "equals")? */
    @JvmStatic
    fun isEquals(item: LiteScreen.Item): Boolean = !item.editable &&
        (item.text.trim() == "=" || item.desc.trim() == "=" || LiteScreen.norm(item.text) in EQUALS || LiteScreen.norm(item.desc) in EQUALS)

    /** Is this item a digit or an operator key (what makes the sum, before "=")? */
    @JvmStatic
    fun isCalcInput(item: LiteScreen.Item): Boolean = !item.editable && !isEquals(item) &&
        (CALC_INPUT.matches(item.text.trim()) || CALC_INPUT.matches(LiteScreen.norm(item.desc)))

    /**
     * Phone test 15: Calculator answered from its small live preview ("shows 391") while "=" was never pressed. A done
     * for a calculation is taken only after "=" was pressed since the last key of the sum.
     */
    const val NO_EQUALS = "Not finished: you haven't pressed \"=\" yet. The small grey number under the sum is only a " +
        "preview, not the result. Press the \"=\" key (labelled = or \"equals\"), then read the result from the main " +
        "display and use done with it."

    /** The answer when the helper still answers without pressing "=". */
    const val NO_EQUALS_ANSWER = "I typed the sum in the calculator, but \"=\" was never pressed, so the app didn't show " +
        "the result and I won't give an answer of my own."

    /**
     * Other labels a calculator's key goes by: the model writes ×, x or *, a calculator shows × with the description
     * "multiply", and so on. The label itself comes first.
     */
    @JvmStatic
    fun keyLabels(key: String): List<String> {
        val k = key.trim()
        val more = when (k.lowercase()) {
            "×", "x", "*", "multiply", "times" -> listOf("×", "multiply", "times", "*", "x")
            "÷", "/", "divide" -> listOf("÷", "divide", "divided by", "/")
            "-", "−", "minus", "subtract" -> listOf("−", "-", "minus", "subtract")
            "+", "plus", "add" -> listOf("+", "plus", "add")
            "=", "equals", "equal" -> listOf("=", "equals", "equal")
            ".", ",", "point", "decimal" -> listOf("point", "decimal point", "decimal", ".", ",")
            "%", "percent" -> listOf("%", "percent")
            "c", "ac", "clear", "all clear" -> listOf("AC", "C", "clear", "all clear")
            "⌫", "del", "delete", "backspace" -> listOf("backspace", "delete", "del", "⌫")
            else -> emptyList()
        }
        return (listOf(k) + more).distinct()
    }

    /** The key to tap for [key] on [screen] (its label, else another name it goes by), or null. */
    @JvmStatic
    fun keyItem(screen: LiteScreen, key: String): LiteScreen.Item? {
        for (l in keyLabels(key)) {
            // (punctuation keys: norm() trims "." and ",", so they are matched as they are written)
            screen.items.firstOrNull { !it.editable && it.clickable && (it.text.trim() == l || it.desc.trim() == l) }?.let { return it }
            if (LiteScreen.norm(l).isNotEmpty()) screen.find(l)?.takeIf { !it.editable }?.let { return it }
        }
        return null
    }

    /** "17×23=" written as one word: its keys one by one (digits each on their own; AC and DEL kept whole). */
    @JvmStatic
    fun splitKeys(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        val t = text.trim()
        while (i < t.length) {
            val rest = t.substring(i)
            val word = Regex("^(?i)(AC|DEL|clear|equals|plus|minus|times|divide)").find(rest)?.value
            if (word != null) {
                out += word
                i += word.length
                continue
            }
            val c = t[i]
            if (!c.isWhitespace()) out += c.toString()
            i++
        }
        return out
    }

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
