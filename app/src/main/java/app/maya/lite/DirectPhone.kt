package app.maya.lite

/**
 * AP-1, AG-1 (phone test 12): calls and SMS placed by Maya itself after the user's OK on Maya's card, instead of
 * tapping through the Phone or Messages app (more reliable, and Maya hears from Android whether an SMS went). Where the
 * user refuses the permission, Maya taps the app's buttons as before. WhatsApp always goes through its app.
 */
data class Direct(val status: Status, val text: String = "") {
    enum class Status {
        /** The call started, or the SMS was sent (Android said so). */
        DONE,
        /** It didn't work; [text] says why. An SMS is never tried a second way: it may have partly gone. */
        FAILED,
        /** The user didn't give the permission: Maya uses the app's buttons instead. */
        NO_PERMISSION,
        /** The user said no on the card, or chose Never for this contact; [text] is the answer. */
        DENIED,
        /** The user asked for changes on the card; [text] says which. */
        CHANGES,
        /** Not available here (tests, no phone): the app's buttons. */
        UNSUPPORTED,
    }

    companion object {
        @JvmField
        val UNSUPPORTED = Direct(Status.UNSUPPORTED)

        /** Android's SmsManager result code for a part that wasn't sent, in plain words. */
        @JvmStatic
        fun smsFailure(code: Int): String = when (code) {
            1 -> "the phone couldn't send it (check your balance or SMS plan)" // RESULT_ERROR_GENERIC_FAILURE
            2 -> "the mobile network is off (airplane mode?)" // RESULT_ERROR_RADIO_OFF
            3 -> "the phone couldn't build the message" // RESULT_ERROR_NULL_PDU
            4 -> "there is no mobile signal" // RESULT_ERROR_NO_SERVICE
            5 -> "the phone sends too many texts right now; try again in a minute" // RESULT_ERROR_LIMIT_EXCEEDED
            6 -> "fixed dialing on the SIM doesn't allow this number" // RESULT_ERROR_FDN_CHECK_FAILURE
            7 -> "the phone doesn't allow sending texts to short codes" // RESULT_ERROR_SHORT_CODE_NOT_ALLOWED
            8 -> "the phone doesn't allow sending texts to short codes" // RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED
            else -> "the phone reported error $code"
        }

        /** The words on the card for a direct SMS (AP-2: who, and the words). */
        @JvmStatic
        fun smsCard(label: String, text: String): String = "Send an SMS to $label:\n\u201c$text\u201d"
    }
}
