package app.maya.approvals

import java.util.Locale

/**
 * AP-1, phone test 12: how a question card shows over the phone's screen.
 * - The card adds its own Skip only when the question has no answer of its own that skips ("Skip", "Cancel"…): the
 *   App Lock question showed "Skip" twice.
 * - Over a lock, password or PIN screen (realme's App Lock, an app's own lock) the card shrinks to a small banner at
 *   the top and the bubble keeps out of the way, so the keypad stays free and touches go through to it: a full-height
 *   Maya window had covered the App Lock keypad.
 * Pure, so it is unit-tested; the windows are Android's (ApprovalAlert, Bubble).
 */
object CardButtons {
    private val SKIPS = Regex("(?i)^(skip|cancel|no|not now|never ?mind|stop|close|dismiss|no thanks|not yet)$")

    /** Does the card need its own Skip (no answer of the question skips by itself)? Approvals (null) keep theirs. */
    @JvmStatic
    fun extraSkip(options: List<String>?): Boolean =
        options == null || options.none { SKIPS.matches(it.trim().trimEnd('.', '!')) }

    /** The question's answers, then the card's Skip when it needs one (never two). */
    @JvmStatic
    fun withSkip(options: List<String>, skip: String): List<String> {
        val out = LinkedHashSet<String>()
        for (o in options) if (o.isNotBlank() && out.none { it.equals(o.trim(), ignoreCase = true) }) out += o.trim()
        if (extraSkip(options) && out.none { it.equals(skip, ignoreCase = true) }) out += skip
        return out.toList()
    }

    private val LOCK_PKG = Regex("(?i)(\\.safecenter\\b|com\\.oplus\\.safecenter|com\\.coloros\\.safecenter|applock|app\\.lock|privacy\\.?lock|\\.securitycheck|lockscreen)")
    private val LOCK_WORDS = Regex(
        "(?i)^(app lock|privacy password|enter (your |the )?(privacy |app lock )?(password|passcode|pin|pattern)( to (open|unlock|use|continue)\\b.*)?|" +
            "(draw|confirm) (your )?(privacy |app lock |unlock )?(pattern|pin|password)\\b.*|unlock to (open|use)\\b.*|" +
            "use (your )?fingerprint( to unlock)?\\b.*|verify (your )?(privacy )?(password|pin|identity)|(enter|type) (your )?(upi )?pin|forgot (password|pin|pattern)\\??)$",
    )

    /** Is this package a lock screen of its own (realme / OPPO App Lock, a lock app)? */
    @JvmStatic
    fun lockPackage(pkg: String?): Boolean = pkg != null && LOCK_PKG.containsMatchIn(pkg)

    /**
     * Is a lock, password or PIN screen in front? [pkg]: the front app's package; [title]: its window title; [texts]:
     * the words of its items (labels, hints); [passwordBox]: it shows a password field.
     */
    @JvmStatic
    fun secretScreen(pkg: String?, title: String?, texts: List<String>, passwordBox: Boolean): Boolean {
        if (lockPackage(pkg)) return true
        if (passwordBox) return true
        fun lock(t: String?) = t != null && LOCK_WORDS.matches(t.replace(Regex("\\s+"), " ").trim().trimEnd('.', ':').lowercase(Locale.ROOT))
        return lock(title) || texts.any { lock(it) }
    }
}
