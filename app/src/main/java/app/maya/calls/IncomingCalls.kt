package app.maya.calls

/**
 * PC-6 / AP-1 (user request, phone test 12): "Answer calls for me", off by default. A first version that needs no
 * default-phone-app role: while a call rings, Maya shows who is calling (a heads-up notification) with Answer,
 * Decline and "Text: I'll call you back"; the user's tap is the OK. Answering and declining use Android's own call
 * controls (the "Answer phone calls" permission); the reply goes by SMS. Being the phone app itself (InCallService,
 * the default dialer role) is left for later. Pure: the ringing state and the words are unit-tested.
 */
class IncomingCalls {
    /** What to do on the screen. */
    sealed class Action {
        data class Show(val caller: String, val number: String?) : Action()
        object Hide : Action()
        object None : Action()
    }

    /** The number ringing now (null: none, or Android didn't say it). */
    var ringing: Boolean = false
        private set
    var number: String? = null
        private set

    /**
     * Android's call state ([state]: 0 idle, 1 ringing, 2 off the hook) with the number it gave (may be empty), and the
     * caller's name from the contacts (null: not a contact).
     */
    fun onState(state: Int, incoming: String?, name: String?): Action {
        val num = incoming?.trim()?.takeIf { it.isNotEmpty() }
        return when (state) {
            RINGING -> {
                val same = ringing && (num == null || num == number)
                ringing = true
                if (num != null) number = num
                if (same && num == null) Action.None else Action.Show(label(name, number), number)
            }
            else -> {
                val was = ringing
                ringing = false
                number = null
                if (was) Action.Hide else Action.None
            }
        }
    }

    companion object {
        const val IDLE = 0
        const val RINGING = 1
        const val OFFHOOK = 2

        /** The default reply, sent only when the user taps it. */
        const val REPLY = "I'll call you back."

        /** Who is calling, as the notification says it. */
        @JvmStatic
        fun label(name: String?, number: String?): String = when {
            !name.isNullOrBlank() && !number.isNullOrBlank() -> "${name.trim()} (${number.trim()})"
            !name.isNullOrBlank() -> name.trim()
            !number.isNullOrBlank() -> number.trim()
            else -> "Unknown number"
        }

        /**
         * PC-6 (owner's plan, Dec 21): Maya picking up a call and talking to the caller itself needs Android 13 or
         * newer (call audio through Background mode's helper, as a call companion); older phones keep this tap-to-answer
         * notification. That talking mode isn't in this build yet, so no phone gets it: [talkNote] says so plainly.
         */
        const val TALK_MIN_SDK = 33

        @JvmStatic
        fun canTalk(sdk: Int, built: Boolean = TALK_BUILT): Boolean = built && sdk >= TALK_MIN_SDK

        /** Not built yet: turning this true is the job of the port that adds the call companion. */
        const val TALK_BUILT = false

        /** What the setup screen says about Maya talking to callers on this phone. */
        @JvmStatic
        fun talkNote(sdk: Int, built: Boolean = TALK_BUILT): String = when {
            sdk < TALK_MIN_SDK -> "On this phone Maya shows the call and you choose. Maya picking up and talking to " +
                "callers for you needs Android 13 or newer."
            !built -> "Maya picking up and talking to callers for you (Android 13 and newer, with Background mode) " +
                "isn't ready yet. For now Maya shows the call and you choose."
            else -> "Maya can pick up and talk to callers for you when Background mode is on."
        }

        /** Can Maya watch for calls now? The switch is on and Android lets it read the call state. */
        @JvmStatic
        fun canWatch(switchOn: Boolean, phoneState: Boolean): Boolean = switchOn && phoneState

        /** Can it text back? Only with a number to text and the SMS permission. */
        @JvmStatic
        fun canReply(number: String?, sms: Boolean): Boolean = sms && !number.isNullOrBlank()

        /** The permissions the setup screen asks for, with why (shown before Android asks). */
        @JvmField
        val WHY: List<Pair<String, String>> = listOf(
            "android.permission.READ_PHONE_STATE" to "See when your phone rings",
            "android.permission.READ_CALL_LOG" to "See the number that calls",
            "android.permission.READ_CONTACTS" to "Show the caller's name",
            "android.permission.ANSWER_PHONE_CALLS" to "Answer or decline when you tap it",
            "android.permission.SEND_SMS" to "Text back \"$REPLY\" when you tap it",
        )
    }
}
