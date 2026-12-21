package app.maya

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * The one door from the new Kotlin/Compose screens (app.maya.ui.*) into the existing Java code, whose classes and
 * methods are package-private. Kept in package app.maya on purpose, with only plain types (Context, Activity,
 * String, Boolean) in its signatures, so the new screens never depend on the Java classes themselves.
 */
object LegacyBridge {

    // ------------------------------------------------------------------ first run (UX-1, UX-7)

    /** Set up with the old guide (or by hand) before the new first run existed. */
    @JvmStatic
    fun onboarded(c: Context): Boolean = Prefs.onboarded(c)

    /** UX-4: new chats work in the background (true) or visibly, Watch (false). */
    @JvmStatic
    fun workInBackground(c: Context): Boolean = Prefs.backgroundDefault(c)

    @JvmStatic
    fun setWorkInBackground(c: Context, on: Boolean) = Prefs.setBackgroundDefault(c, on)

    /** "Answer calls for me": its switch or a permission changed; Maya starts or stops watching for calls. */
    @JvmStatic
    fun callsChanged() = MayaService.callsChanged()

    /** UX-4: Background mode is set up (paired), so a background task can use the hidden screen. */
    @JvmStatic
    fun backgroundReady(c: Context): Boolean = Background.setUp(c)

    @JvmStatic
    fun setOnboarded(c: Context) = Prefs.setOnboarded(c, true)

    // ------------------------------------------------------------------ Maya's brain (UX-2; PR-1, AG-1)

    /** OpenRouter is connected (signed in or a pasted key). */
    @JvmStatic
    fun openRouterConnected(): Boolean = Providers.all().any { Connections.isOpenRouter(it) }

    /** OpenCode has Maya's OpenCode Go key. */
    @JvmStatic
    fun openCodeGoConnected(): Boolean = Account.OPENCODE.goMaya

    /** Ask the existing code for fresh sign-in states (answers come back through its own listeners). */
    @JvmStatic
    fun refreshBrain(c: Context) {
        Account.OPENCODE.refresh(c)
    }

    /**
     * The address of OpenRouter's sign-in page, or null when the server that takes OpenRouter's answer isn't
     * running. Today that server runs inside Maya's accessibility service (McpServer), so a null here means the
     * accessibility switch is off. TODO(PR-1): move the sign-in callback out of the accessibility service so
     * signing in never needs a permission.
     */
    @JvmStatic
    fun openRouterSignInUrl(): String? = OpenRouterAuth.start(false)

    @JvmStatic
    fun openLink(c: Context, url: String) = Ui.openLink(c, url)

    /**
     * OpenCode Go: the existing OpenCode screen, which installs OpenCode if needed and takes the Go key.
     * TODO(AG-1): OpenCode ready on first launch, and a real sign-in instead of the key sheet.
     */
    @JvmStatic
    fun openOpenCodeGo(a: Activity) {
        a.startActivity(Intent(a, SignInActivity::class.java).putExtra("agent", "opencode"))
    }

    /** "I have a key": the existing screen for adding a service by key (PR-2). */
    @JvmStatic
    fun openAddKey(a: Activity) {
        a.startActivity(Intent(a, AddConnectionActivity::class.java))
    }

    // ------------------------------------------------------------------ Home (UX-5)

    /**
     * Sends [text] as a new chat with the agent that's ready (the same choice as New chat) and returns true. With
     * none ready, opens New chat, which leads to setting one up, and returns false: the words aren't carried there
     * yet, so the caller keeps them in its box.
     */
    @JvmStatic
    fun sendToChat(a: Activity, text: String): Boolean {
        val agent = SetupState.onlyReady(a)
            ?: Prefs.backend(a).takeIf { SetupState.signedIn(a, it) }
        if (agent == null) {
            a.startActivity(Intent(a, MainActivity::class.java).putExtra("newChat", true))
            return false
        }
        val hub = ChatHub.get(a)
        val ses = hub.create(agent, true, Prefs.devMode(a))
        hub.select(ses)
        a.startActivity(
            Intent(a, ChatActivity::class.java)
                .putExtra("id", ses.id)
                .putExtra("draft", text)
                .putExtra(ChatActivity.EXTRA_SEND_DRAFT, true),
        )
        return true
    }

    /** The big mic: as the assistant gesture when Maya's bubble is there, else a new chat (its mic is in the box). */
    @JvmStatic
    fun talk(a: Activity) {
        val bubble = MayaService.get()?.bubble()
        if (bubble != null) bubble.assist()
        else a.startActivity(Intent(a, MainActivity::class.java).putExtra("newChat", true))
    }

    /** Tasks tab: the existing list of chats and running work. */
    @JvmStatic
    fun openTasks(a: Activity) {
        a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    /** Number of chats working right now. */
    @JvmStatic
    fun runningCount(c: Context): Int = ChatHub.get(c).runningCount()

    // ------------------------------------------------------------------ Settings (UX-6)

    /** One page of the existing settings ("agents", "voice", "background", "tools", ...); null for its menu. */
    @JvmStatic
    fun openOldSettings(a: Activity, page: String?) {
        val i = Intent(a, SetupActivity::class.java)
        if (page != null) i.putExtra("page", page)
        a.startActivity(i)
    }

    /** Maya's brain: the existing list of AI services. */
    @JvmStatic
    fun openBrainSettings(a: Activity) {
        a.startActivity(Intent(a, AddConnectionActivity::class.java))
    }

    /**
     * The older "Models on this phone" screen (where models run, thinking, models downloaded before). Since the
     * first phone test it is reached only from the catalogue's Advanced link (LM-1); Settings opens the catalogue.
     */
    @JvmStatic
    fun openOnPhoneModels(a: Activity) {
        a.startActivity(Intent(a, OnPhoneActivity::class.java).putExtra(OnPhoneActivity.FROM_CATALOGUE, true))
    }

    // ------------------------------------------------------------------ permissions (UX-3, UX-4)

    @JvmStatic
    fun accessibilityOn(c: Context): Boolean = SetupState.accessibilityEnabled(c)

    @JvmStatic
    fun notificationAccessOn(c: Context): Boolean = NotificationWatcher.enabled(c)

    @JvmStatic
    fun wirelessDebuggingOn(c: Context): Boolean =
        Settings.Global.getInt(c.contentResolver, "adb_wifi_enabled", 0) == 1

    /** The class names Android settings should point at for Maya's own services. */
    @JvmStatic
    fun accessibilityServiceClass(): Class<*> = MayaService::class.java

    @JvmStatic
    fun notificationServiceClass(): Class<*> = NotificationWatcher::class.java
}
