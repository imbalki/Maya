package app.maya.lite

/**
 * AG-1, PC-2, PC-4 (owner-approved plan, point 3): the quick helper's steps are Maya's own accessibility screen tools,
 * called by name through the phone tools' one entry point (Tools.call, the same one agents reach over MCP), never a
 * separate implementation. Each action the model may give maps to one of these tools; the rest of the helper's
 * actions (call, send_sms, whatsapp, ask_ok, done) are built from them and from the confirm and ask cards.
 *
 * In Watch (the default) the tools work on the real screen; in Background (Android 13+ only) the same tools work on
 * Maya's hidden screen. Pure, so the mapping is unit-tested.
 */
object QuickTools {
    const val READ_SCREEN = "read_screen"
    const val FIND = "find"
    const val TAP = "tap"
    const val TYPE = "type_text"
    const val SWIPE = "swipe"
    const val SCROLL = "scroll"
    const val OPEN_APP = "open_app"
    const val OPEN_URL = "open_url"
    /** Back and Home: Tools' press, with button "back" or "home". */
    const val PRESS = "press"

    /** AG-1, phone test 21: Tools' screenshot of part of the screen (RegionShot), a Keep note with a picture, a new mail. */
    const val REGION = "save_screenshot_region"
    const val KEEP_NOTE = "keep_note_image"
    /** AG-1, phone test 21 r24: Tools' plain Keep note (Android's share, text/plain, the title as its subject). */
    const val KEEP_TEXT = "keep_note_text"
    const val MAIL = "compose_mail"
    const val WAIT = "wait"
    const val CONFIRM = "confirm"
    const val ASK = "ask"

    /** The screen tools the quick helper uses (all of them Tools.call names). */
    val SCREEN_TOOLS = setOf(READ_SCREEN, FIND, TAP, TYPE, SWIPE, SCROLL, OPEN_APP, OPEN_URL, PRESS, WAIT)

    /** The Tools entry point for one of the model's actions, or null for one that is no single screen tool. */
    @JvmStatic
    fun toolFor(action: String): String? = when (action) {
        "read_screen" -> READ_SCREEN
        "find" -> FIND
        "tap", "tap_text", "tap_keys" -> TAP // (phone test 15: tap_keys is taps in a row)
        "type" -> TYPE
        "swipe" -> SWIPE
        "scroll" -> SCROLL
        "open_app" -> OPEN_APP
        "open_url" -> OPEN_URL
        "back", "home" -> PRESS
        "ask_ok" -> CONFIRM
        // AP-1, phone test 23: a detail the task lacks, on Maya's question card
        "ask_user" -> ASK
        "screenshot" -> ScreenshotShare.SAVE
        // AG-1, phone test 21: part of the screen as a picture, a new mail in Gmail
        "screenshot_region" -> REGION
        "compose_mail" -> MAIL
        else -> null
    }

    /** press's button for back and home. */
    @JvmStatic
    fun button(action: String): String? = when (action) {
        "back" -> "back"
        "home" -> "home"
        else -> null
    }
}
