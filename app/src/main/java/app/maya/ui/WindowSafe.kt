package app.maya.ui

/**
 * PC-5, phone test 13: a window of Maya's (the bubble) is changed safely. "View not attached to window manager" ended
 * Maya when a card opened the bubble's panel after Android had taken the window away (the service had lost its
 * connection). [relayout]: the window is updated when it's added ([added]), added again when it isn't, and false
 * (never an exception) when neither works. Pure, so it is unit-tested.
 */
object WindowSafe {
    @JvmStatic
    fun relayout(added: Boolean, update: Runnable, add: Runnable, log: ((String) -> Unit)? = null): Boolean = try {
        if (added) update.run() else add.run()
        true
    } catch (e: RuntimeException) { // IllegalArgumentException (not attached), WindowManager.BadTokenException, ...
        log?.invoke(e.toString())
        false
    }
}
