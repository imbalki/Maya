package app.maya.agents

/**
 * Maya's agent catalogue (AG-1..5): the six agents the store lists, what each installs, which shared runtimes it
 * needs and how it signs in. One place for the facts; Account.java (install, sign-in) and the screens read it.
 *
 * Sizes: [AgentSpec.approxMb] is what the store says before the first install ("about N MB"); after an install the
 * size measured on the phone is stored and shown instead (see [AgentSizes], AG-2). Figures come from the research notes
 * (research-local-harness.md section C, and the notes on the app Maya started from); null means no source gave one, and the store says so.
 */

/** A runtime shared by several agents, installed once inside Maya's Linux (AG-4). */
enum class SharedRuntime(
    val id: String,
    /** Alpine packages that bring it in. */
    val apkPackages: List<String>,
    /** Rough download size before it's installed; null when unknown. */
    val approxMb: Int?,
    /** Shell test that says it's already there. */
    val presentCheck: String,
) {
    // Node ~60-90 MB on arm64 (research-local-harness.md, unconfirmed): the middle of that range
    NODE("node", listOf("nodejs", "npm"), 75, "command -v node >/dev/null"),
    // Python: no measured figure in the notes yet
    // (an agent that needs uv brings it itself: Alpine's package where there is one, else from pip)
    PYTHON("python", listOf("python3", "py3-pip"), null, "command -v python3 >/dev/null"),
}

/** How an agent gets onto the phone. */
enum class InstallKind { NPM, PIP, INSTALL_SCRIPT }

data class Install(val kind: InstallKind, val source: String)

/** Ways to sign in, best first for a phone (AG-5). */
enum class SignIn {
    /** A code shown in Maya, confirmed on the provider's page. */
    DEVICE_CODE,

    /** The provider's page returns to a local address inside Linux. */
    BROWSER_CALLBACK,

    /** The provider's page shows a code the user pastes back into Maya. */
    PASTE_CODE,

    /** An API key pasted in Maya (the fallback). */
    API_KEY,
}

data class AgentSpec(
    /** Maya's id for the agent, as Account and maya-run use it ("opencode", "agy"...). */
    val id: String,
    val name: String,
    /** The command it runs as inside Linux. */
    val cli: String,
    val install: Install,
    val runtimes: Set<SharedRuntime>,
    val signIn: List<SignIn>,
    /** "About N MB" before the first install; null = unknown. */
    val approxMb: Int?,
    /** The command that starts its sign-in (device code where it has one), or null when it signs in elsewhere. */
    val signInCommand: List<String>?,
    /** Tried end to end on the test phone yet? */
    val phoneTested: Boolean = false,
) {
    val isDefault: Boolean get() = id == AgentCatalog.DEFAULT_ID
}

object AgentCatalog {
    /** AG-1: OpenCode is the default agent, signed in with OpenCode Go. */
    const val DEFAULT_ID = "opencode"

    /** OpenCode's account sign-in (OpenCode Go's subscription is on the account): a device code (research-signin.md). */
    @JvmField
    val OPENCODE_SIGN_IN = listOf("opencode", "auth", "login", "opencode", "--method", "device", "--standalone")

    /** Hermes Agent's Nous Portal sign-in: a device code, without opening a browser inside Linux. */
    @JvmField
    val HERMES_SIGN_IN = listOf("hermes", "auth", "add", "nous", "--type", "oauth", "--no-browser")

    /** The pip package for Hermes Agent (NousResearch, PyPI), with its MCP client for the phone tools. */
    const val HERMES_PACKAGE = "hermes-agent[mcp]"

    @JvmField
    val ALL: List<AgentSpec> = listOf(
        AgentSpec(
            id = "opencode", name = "OpenCode", cli = "opencode",
            install = Install(InstallKind.NPM, "@opencode/cli"),
            runtimes = setOf(SharedRuntime.NODE),
            signIn = listOf(SignIn.DEVICE_CODE, SignIn.API_KEY),
            approxMb = 220, // npm opencode-linux-arm64-musl ~219 MB unpacked
            signInCommand = OPENCODE_SIGN_IN,
        ),
        AgentSpec(
            id = "codex", name = "Codex", cli = "codex",
            install = Install(InstallKind.NPM, "@openai/codex"),
            runtimes = setOf(SharedRuntime.NODE),
            signIn = listOf(SignIn.DEVICE_CODE, SignIn.BROWSER_CALLBACK, SignIn.API_KEY),
            approxMb = 430, // npm @openai/codex linux-arm64 ~433 MB unpacked
            signInCommand = listOf("codex", "login", "--device-auth"),
        ),
        AgentSpec(
            id = "claude", name = "Claude Code", cli = "claude",
            install = Install(InstallKind.INSTALL_SCRIPT, "https://claude.ai/install.sh"),
            runtimes = emptySet(),
            signIn = listOf(SignIn.PASTE_CODE, SignIn.API_KEY),
            approxMb = 230, // native binary, ~230 MB (research notes)
            signInCommand = listOf("claude", "auth", "login"),
        ),
        AgentSpec(
            id = "pi", name = "Pi", cli = "pi",
            install = Install(InstallKind.NPM, "@earendil-works/pi-coding-agent"),
            runtimes = setOf(SharedRuntime.NODE),
            // Pi's /login runs in Maya's terminal (it has no non-interactive login)
            signIn = listOf(SignIn.BROWSER_CALLBACK, SignIn.DEVICE_CODE, SignIn.API_KEY),
            approxMb = 25, // npm ~25 MB unpacked, plus Node (shared)
            signInCommand = null,
        ),
        AgentSpec(
            id = "hermes", name = "Hermes Agent", cli = "hermes",
            install = Install(InstallKind.PIP, HERMES_PACKAGE),
            // Python for Hermes itself; Node for the tools it runs (its installer brings both)
            runtimes = setOf(SharedRuntime.PYTHON, SharedRuntime.NODE),
            signIn = listOf(SignIn.DEVICE_CODE, SignIn.API_KEY),
            approxMb = null, // not stated anywhere; measured after the first install
            signInCommand = HERMES_SIGN_IN,
        ),
        AgentSpec(
            id = "agy", name = "Antigravity", cli = "agy",
            install = Install(InstallKind.INSTALL_SCRIPT, "https://antigravity.google/cli/install.sh"),
            runtimes = emptySet(),
            // a Google account: the page shows a code to paste; serves Antigravity only
            signIn = listOf(SignIn.PASTE_CODE),
            approxMb = null,
            signInCommand = null,
        ),
    )

    /**
     * Agents Maya still runs that aren't in the store's list of six (kept from before): only what the install needs.
     */
    private val OTHER_RUNTIMES: Map<String, Set<SharedRuntime>> = mapOf(
        "grok" to emptySet(),
        "copilot" to setOf(SharedRuntime.NODE),
        // (Vibe's Python and zstd come from its own line in Account.install, for maya-vibe: not the shared Python)
        "vibe" to emptySet(),
        "muse" to emptySet(),
    )

    @JvmStatic
    fun byId(id: String?): AgentSpec? = ALL.firstOrNull { it.id == id }

    @JvmStatic
    fun default(): AgentSpec = byId(DEFAULT_ID)!!

    /** The shared runtimes an agent needs; empty for one Maya doesn't know. */
    @JvmStatic
    fun runtimesFor(id: String?): Set<SharedRuntime> = byId(id)?.runtimes ?: OTHER_RUNTIMES[id] ?: emptySet()

    /** The sign-in command as an array for ProcessBuilder, or null. */
    @JvmStatic
    fun signInCommand(id: String?): Array<String>? = byId(id)?.signInCommand?.toTypedArray()
}
