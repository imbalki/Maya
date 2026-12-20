package app.maya.ui.permission

/**
 * UX-3/UX-4: the Android switches a task can need. Nothing is asked up front: a task names what it needs, and the
 * permission guide asks for the first one that is off, with a picture, then comes back and goes on by itself.
 * The words here are what the guide shows (mockup PermissionNeeded); [screenName] and [switchLabel] are what the
 * phone's own settings call the page and the switch, so the user can find them.
 */
enum class PermissionKind(
    val screenName: String,
    val switchLabel: String,
    /** "To <purpose>, ..." when a task gives its purpose; otherwise [whyPlain]. */
    val whyTemplate: String,
    val whyPlain: String,
    val turnOnStep: String,
) {
    ACCESSIBILITY(
        screenName = "Accessibility",
        switchLabel = "Maya",
        whyTemplate = "To %s, Maya needs to see and tap the screen.",
        whyPlain = "For this, Maya needs to see and tap the screen.",
        turnOnStep = "Turn on Maya",
    ),
    OVERLAY(
        screenName = "Display over other apps",
        switchLabel = "Allow",
        whyTemplate = "To %s, Maya needs to show its bubble over other apps.",
        whyPlain = "For this, Maya needs to show its bubble over other apps.",
        turnOnStep = "Turn on the switch for Maya",
    ),
    NOTIFICATION_ACCESS(
        screenName = "Notification access",
        switchLabel = "Maya",
        whyTemplate = "To %s, Maya needs to see your notifications.",
        whyPlain = "For this, Maya needs to see your notifications.",
        turnOnStep = "Turn on Maya",
    ),
    WIRELESS_DEBUGGING(
        screenName = "Developer options",
        switchLabel = "Wireless debugging",
        whyTemplate = "To %s, Maya needs one switch in Developer options.",
        whyPlain = "To work in the background, Maya needs one switch in Developer options.",
        turnOnStep = "Turn on Wireless debugging",
    );

    /** The line under the title. [purpose] reads after "To", e.g. "book your cab". */
    fun why(purpose: String?): String = if (purpose.isNullOrBlank()) whyPlain else whyTemplate.format(purpose)

    /**
     * The three numbered steps of the guide. Wireless debugging lives in Developer options, which a phone hides
     * until Build number is tapped 7 times: then that comes first, and the guide is used a second time.
     */
    fun steps(developerOptionsShown: Boolean = true): List<String> =
        if (this == WIRELESS_DEBUGGING && !developerOptionsShown) {
            listOf("Tap Take me there", "Tap Build number 7 times", "Press back, then Take me there again")
        } else {
            listOf("Tap Take me there", turnOnStep, "Press back. Maya continues by itself")
        }

    companion object {
        /**
         * UX-3: the first switch a task still needs, in the order the guide asks them; null when nothing is
         * missing. [isOn] is the phone's answer for each (PermissionChecks on a phone, a map in tests).
         */
        fun firstMissing(needs: Collection<PermissionKind>, isOn: (PermissionKind) -> Boolean): PermissionKind? =
            entries.firstOrNull { it in needs && !isOn(it) }

        fun fromName(name: String?): PermissionKind? = entries.firstOrNull { it.name == name }
    }
}

/**
 * UX-4: what the guide does at each moment. Pure, so it is unit-tested (PermissionGuideLogicTest).
 * - opened while the switch is already on: go on with the task at once;
 * - back from the phone's settings with the switch on: go on with the task by itself;
 * - back with it still off: say so, and offer Take me there again.
 */
class PermissionGuideLogic(sentToSettings: Boolean = false) {
    enum class Action { NONE, RESUME, STILL_OFF }

    var sentToSettings: Boolean = sentToSettings
        private set

    fun onOpen(granted: Boolean): Action = if (granted) Action.RESUME else Action.NONE

    fun onTakeMeThere() {
        sentToSettings = true
    }

    fun onResume(granted: Boolean): Action = when {
        granted -> Action.RESUME
        sentToSettings -> Action.STILL_OFF
        else -> Action.NONE
    }
}
