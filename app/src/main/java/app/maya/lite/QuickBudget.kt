package app.maya.lite

/**
 * AG-1, phone test 11 ("Find a 16 GB DDR4 laptop RAM on Amazon, Flipkart and Google Shopping, and give me a price
 * comparison table" hit the 40-step limit twice, never reached the second store and gave no table): how many steps
 * and how much time the quick helper gets for a task, and when it is told to answer with what it has. Pure.
 */
object QuickBudget {
    /** Steps for an ordinary task. */
    const val STEPS = 40

    /** Steps for a task that names several apps, stores or sites. */
    const val STEPS_SEVERAL = 120

    /** A run's time cap (the model is then asked for its answer with what it found). */
    const val TIME_CAP_MS = 10 * 60_000L

    /** The model is told to wrap up when this few steps are left... */
    const val WRAP_STEPS = 5

    /** ...or this little time. */
    const val WRAP_MS = 75_000L

    /** Apps, stores and sites a task may name (one entry per place: "Google Shopping" counts once, as Google). */
    private val PLACES = linkedMapOf(
        "amazon" to Regex("""(?i)\bamazon\b"""),
        "flipkart" to Regex("""(?i)\bflipkart\b"""),
        "google" to Regex("""(?i)\bgoogle( shopping)?\b"""),
        "myntra" to Regex("""(?i)\bmyntra\b"""),
        "meesho" to Regex("""(?i)\bmeesho\b"""),
        "croma" to Regex("""(?i)\bcroma\b"""),
        "reliance" to Regex("""(?i)\breliance( digital)?\b"""),
        // AG-1, phone test 14: Apple's own store ("Apple Store India", apple.com/in)
        "apple" to Regex("""(?i)\bapple\s+(online\s+)?(store|india)\b|\bapple\.com\b"""),
        "vijay sales" to Regex("""(?i)\bvijay sales\b"""),
        "snapdeal" to Regex("""(?i)\bsnapdeal\b"""),
        "tata cliq" to Regex("""(?i)\btata ?cliq\b"""),
        "jiomart" to Regex("""(?i)\bjio ?mart\b"""),
        "ajio" to Regex("""(?i)\bajio\b"""),
        "nykaa" to Regex("""(?i)\bnykaa\b"""),
        "bigbasket" to Regex("""(?i)\bbig ?basket\b"""),
        "blinkit" to Regex("""(?i)\bblinkit\b"""),
        "zepto" to Regex("""(?i)\bzepto\b"""),
        "swiggy" to Regex("""(?i)\bswiggy\b"""),
        "zomato" to Regex("""(?i)\bzomato\b"""),
        "youtube" to Regex("""(?i)\byou ?tube\b"""),
        "ebay" to Regex("""(?i)\bebay\b"""),
        "walmart" to Regex("""(?i)\bwalmart\b"""),
        "best buy" to Regex("""(?i)\bbest ?buy\b"""),
        "makemytrip" to Regex("""(?i)\bmake ?my ?trip\b"""),
        "goibibo" to Regex("""(?i)\bgoibibo\b"""),
        "irctc" to Regex("""(?i)\birctc\b"""),
        "uber" to Regex("""(?i)\buber\b"""),
        "ola" to Regex("""(?i)\bola\b"""),
        "rapido" to Regex("""(?i)\brapido\b"""),
    )

    /** "on Amazon, Flipkart and the Croma site": a list of three or more places joined by commas and "and". */
    private val LIST = Regex("""(?i)\b(on|from|in|across|at)\s+[\w .'-]{2,30}(,\s*[\w .'-]{2,30}){1,}\s*(,\s*)?(and|&)\s+[\w .'-]{2,30}""")

    /** The places this task names. */
    @JvmStatic
    fun places(task: String): Set<String> = PLACES.filterValues { it.containsMatchIn(task) }.keys

    /** The places this task names, in the order the task names them (phone test 15: the stores' queue). */
    @JvmStatic
    fun placesInOrder(task: String): List<String> = PLACES.mapNotNull { (k, r) -> r.find(task)?.let { k to it.range.first } }
        .sortedBy { it.second }.map { it.first }

    /**
     * Does the task name several apps, stores or sites (or compare across a list of them)? Phone test 15: also "the
     * leading e-commerce stores" or "compare prices" with no store named (StoreResearch picks the stores then).
     */
    @JvmStatic
    fun several(task: String): Boolean = places(task).size >= 2 || LIST.containsMatchIn(task) || StoreResearch.leading(task)

    /** The step budget for this task. */
    @JvmStatic
    fun steps(task: String): Int = if (several(task)) STEPS_SEVERAL else STEPS

    /**
     * What the model is told when the budget is nearly used up; null while there is room. [share]: the task asks to
     * send Maya's price table and it hasn't gone yet (phone test 14): it is sent with what was found first.
     */
    @JvmStatic
    @JvmOverloads
    fun wrapNote(stepsLeft: Int, msLeft: Long, share: Boolean = false): String? {
        val head = when {
            stepsLeft <= WRAP_STEPS -> "Only $stepsLeft step${if (stepsLeft == 1) "" else "s"} left."
            msLeft <= WRAP_MS -> "Time is nearly up."
            else -> return null
        }
        return if (share) "$head Finish now: use share_table to send the table with what you found (add_row with " +
            "\"status\":\"not found\" for a store you couldn't check), then done."
        else "$head Finish now: use done with what you found so far (a Markdown table if you compared), and say what " +
            "you couldn't check."
    }

    /** AG-1, phone test 14: a price table over several stores that is then sent gets more time (15 minutes). */
    const val TIME_CAP_TABLE_MS = 15 * 60_000L

    /** The run's time cap for this task. */
    @JvmStatic
    fun timeCapMs(task: String): Long = if (several(task) && PriceTable.wanted(task)) TIME_CAP_TABLE_MS else TIME_CAP_MS

    /** The last request when the budget ran out without an answer. */
    const val LAST_CALL = "No steps are left. Reply now with done: give what you found so far (a Markdown table if you " +
        "compared), and say what you couldn't check."

    /** Put before an answer given at the end of the budget. */
    const val CUT_SHORT = "I reached my step limit, so this may be incomplete.\n\n"

    /** The answer when the model gave none at the end but left notes. */
    @JvmStatic
    fun fromNotes(notes: String): String = "I reached my step limit before finishing. What I found so far:\n\n" + notes.trim()
}
