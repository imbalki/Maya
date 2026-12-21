package app.maya.run

/**
 * UX-4, PC-2, PC-4 (user request after phone test 11): each task can run in the background, on Maya's hidden screen
 * while the user keeps using the phone, or visibly on the real screen so the user watches it go through apps and the
 * browser. A chat's choice (its "Watch" / "Background" chip on the message box, default in Settings) decides where
 * its phone tools work: the quick helper's and every agent's (Background.onFor reads the same switch). Background
 * needs Background mode set up; until then the task works on the real screen and the chat says so once. Pure.
 */
object WorkMode {
    const val WATCH = "Watch"
    const val BACKGROUND = "Background"

    // PC-2, PC-4, UX-4 (owner-approved plan): Watch, on the real screen with Maya's accessibility screen tools, is the
    // default everywhere. Background (Maya's hidden screen) is offered only on Android 13 (SDK 33) or newer: the
    // hidden screen's trusted and own-display-group flags (Shell's virtual display) only apply there, so on Android
    // 11 and 12 apps on it read blank or steal the user's focus. On older phones the option is hidden, with one line.

    /** The oldest Android (API level) that offers Background. */
    const val MIN_BACKGROUND_SDK = 33

    /** The one line shown where Background would be on an older phone. */
    const val OLD_PHONE = "Background mode needs Android 13 or newer. Maya works on your screen."

    /** Is Background offered on a phone with this Android API level? */
    @JvmStatic
    fun backgroundSupported(sdk: Int): Boolean = sdk >= MIN_BACKGROUND_SDK

    /** This phone (Build.VERSION.SDK_INT). */
    @JvmStatic
    fun supported(): Boolean = backgroundSupported(android.os.Build.VERSION.SDK_INT)

    /**
     * A stored or asked-for Background choice as it holds on this phone: kept on Android 13+, Watch on older phones
     * (existing users on an old phone are switched to Watch when their chats and settings are read).
     */
    @JvmStatic
    fun allowed(background: Boolean, sdk: Int): Boolean = background && backgroundSupported(sdk)

    /** New chats' default: Watch unless the user chose Background, and only where it is offered. */
    @JvmStatic
    fun defaultBackground(saved: Boolean, sdk: Int): Boolean = allowed(saved, sdk)

    /** Settings, the chat's chip and set-up screens show the Background option (else [OLD_PHONE]). */
    @JvmStatic
    fun showBackgroundOption(sdk: Int): Boolean = backgroundSupported(sdk)

    /** [describe] on a phone with this API level: on an older phone the one line instead. */
    @JvmStatic
    fun describeFor(background: Boolean, ready: Boolean, sdk: Int): String =
        if (!backgroundSupported(sdk)) OLD_PHONE else describe(background, ready)

    /** The chip's words: what the chat asked for (Background shows even before it is ready, so the choice is seen). */
    @JvmStatic
    fun label(background: Boolean): String = if (background) BACKGROUND else WATCH

    /** Read aloud and for a long press: what the choice does now. */
    @JvmStatic
    fun describe(background: Boolean, ready: Boolean): String = when {
        !background -> "Watch: Maya works on your screen, so you can see each step."
        ready -> "Background: Maya works on a hidden screen while you use your phone."
        else -> "Background (not set up yet): Maya works on your screen for now."
    }

    /** Does the task work on the hidden screen? Only when asked for and ready. */
    @JvmStatic
    fun hidden(background: Boolean, ready: Boolean): Boolean = background && ready

    /** The chat's one note when Background is asked for but can't be used yet (null: nothing to say). */
    @JvmStatic
    fun fallbackNote(background: Boolean, ready: Boolean): String? =
        if (background && !ready) "Background mode isn't set up yet, so Maya works on your screen where you can watch. " +
            "Set it up in Settings, under Background mode, to let Maya work out of sight." else null

    /** The chip toggles between the two. */
    @JvmStatic
    fun toggled(background: Boolean): Boolean = !background
}
