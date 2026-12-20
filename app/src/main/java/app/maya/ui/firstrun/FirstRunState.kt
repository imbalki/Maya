package app.maya.ui.firstrun

/** UX-1: the four screens of the guided first run, in order. */
enum class FirstRunStep { WELCOME, HOW_IT_WORKS, CONNECT_BRAIN, FIRST_TASK }

/** UX-2: the two ways to connect Maya's brain, as one sign-in each. */
enum class BrainChoice(val title: String, val tag: String, val line: String, val signInLabel: String) {
    OPENROUTER("OpenRouter", "Free to start", "Many AI models, one sign-in", "Sign in with OpenRouter"),
    OPENCODE_GO("OpenCode Go", "\$10 a month", "Open models for everyday use", "Sign in with OpenCode Go"),
}

/**
 * Where the user is in the first run. Pure and immutable, so the flow is unit-tested (FirstRunStateTest).
 *
 * [signInStarted] is set when the user left for a sign-in, so that coming back connected moves on by itself.
 */
data class FirstRunState(
    val step: FirstRunStep = FirstRunStep.WELCOME,
    val choice: BrainChoice = BrainChoice.OPENROUTER,
    val signInStarted: Boolean = false,
) {
    val index: Int get() = step.ordinal
    val count: Int get() = FirstRunStep.entries.size

    fun next(): FirstRunState =
        if (step == FirstRunStep.FIRST_TASK) this else copy(step = FirstRunStep.entries[index + 1], signInStarted = false)

    /** Back from the first screen leaves the tour (null). */
    fun back(): FirstRunState? =
        if (step == FirstRunStep.WELCOME) null else copy(step = FirstRunStep.entries[index - 1], signInStarted = false)

    fun pick(c: BrainChoice): FirstRunState = copy(choice = c)

    fun signInStarted(): FirstRunState = copy(signInStarted = true)

    /**
     * Back in Maya (or a sign-in finished while Maya was open). After a sign-in the user started here, connected
     * moves on to the first task by itself; not connected stays, so the user can try again or use a key.
     */
    fun onReturn(connected: Boolean): FirstRunState =
        if (step == FirstRunStep.CONNECT_BRAIN && signInStarted && connected) {
            copy(step = FirstRunStep.FIRST_TASK, signInStarted = false)
        } else {
            this
        }
}
