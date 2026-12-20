package app.maya.agents

import java.util.regex.Pattern

/**
 * AG-5: reads an agent's sign-in output (ANSI codes already stripped) for the page to open and, for a device-code
 * flow, the code to show. Output comes in pieces, so each call gets everything read so far; a pattern that needs the
 * whitespace after a link only matches once the link is whole. Account.startLogin calls these.
 */
object SignInParser {
    private val OPENCODE_URL = Pattern.compile("(?s)Authorization started.*?(https://(?:[a-z0-9-]+\\.)*opencode\\.ai/\\S*)\\s")
    private val VIBE_URL = Pattern.compile("VIBE_SIGN_IN_URL (https://console\\.mistral\\.ai/\\S+)\\s")
    private val AGY_URL = Pattern.compile("https://accounts\\.google\\.com/o/oauth2/auth\\?\\S+")
    private val GROK_URL = Pattern.compile("https://accounts\\.x\\.ai/oauth2/device\\S*")
    private val MUSE_URL = Pattern.compile("https://auth\\.meta\\.com/\\S*device\\S*")
    private val COPILOT_URL = Pattern.compile("https://github\\.com/login/device")

    /** Hermes Agent (Nous Portal): "  1. Open: https://portal.nousresearch.com/…", only Nous's own site. */
    private val HERMES_URL = Pattern.compile("Open:\\s*(https://(?:[a-z0-9-]+\\.)*nousresearch\\.com/\\S*)\\s")
    private val CODEX_DEVICE_URL = Pattern.compile("https://\\S*/codex/device\\S*")
    private val OAUTH_URL = Pattern.compile("https://\\S*/oauth/authorize\\?\\S+")

    /** OpenCode: "Enter code: ABCD-1234". */
    private val OPENCODE_CODE = Pattern.compile("Enter code:\\s*([A-Za-z0-9][A-Za-z0-9-]{3,19})\\s")

    /** Hermes Agent: "  2. If prompted, enter code: ABCD-1234". */
    private val HERMES_CODE = Pattern.compile("enter code:\\s*([A-Za-z0-9][A-Za-z0-9-]{3,19})\\s")

    /** Codex: "one-time code" on one line, the code on the next. */
    private val ONE_TIME_CODE = Pattern.compile("one-time code[^\\n]*\\n\\s*([A-Z0-9][A-Z0-9-]{4,15})")
    private val DASHED_CODE = Pattern.compile("\\b([A-Z0-9]{4,5}-[A-Z0-9]{4,6})\\b")

    /** Does this agent's sign-in show a device code (rather than a page that returns, or a code to paste)? */
    @JvmStatic
    fun isDeviceFlow(agent: String, onOtherDevice: Boolean): Boolean = when (agent) {
        "grok", "copilot", "opencode", "muse", "hermes" -> true
        "claude", "agy", "vibe" -> false
        else -> onOtherDevice // Codex: its device code when signing in on another device
    }

    /** The page to open, or null until the output has it whole. */
    @JvmStatic
    fun url(agent: String, device: Boolean, output: String): String? {
        val (p, group) = when (agent) {
            "opencode" -> OPENCODE_URL to 1
            "vibe" -> VIBE_URL to 1
            "agy" -> AGY_URL to 0
            "grok" -> GROK_URL to 0
            "muse" -> MUSE_URL to 0
            "copilot" -> COPILOT_URL to 0
            "hermes" -> HERMES_URL to 1
            else -> (if (device) CODEX_DEVICE_URL else OAUTH_URL) to 0
        }
        val m = p.matcher(output)
        return if (m.find()) m.group(group) else null
    }

    /** The device code to show, or null until the output has it. */
    @JvmStatic
    fun code(agent: String, output: String): String? {
        val tries = when (agent) {
            "opencode" -> listOf(OPENCODE_CODE)
            "hermes" -> listOf(HERMES_CODE)
            else -> listOf(ONE_TIME_CODE, DASHED_CODE)
        }
        for (p in tries) {
            val m = p.matcher(output)
            if (m.find()) return m.group(1)
        }
        return null
    }
}
