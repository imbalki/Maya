package app.maya.lite

/**
 * AG-1, r31 (phone runs 25/26: app.maya's memory rose from about 156 MB to 330-415 MB and kept climbing in long tasks on
 * a 4 GB phone): what a step of the run's history keeps. Picture data (a data: URL, Maya's "IMAGE " answer, any long
 * base64 run) never stays in the history: only the newest screen picture goes to the model, with its own request. A
 * long text keeps its start and its end (notes added at the end stay). Pure, for JVM tests.
 */
object StepText {
    /** A picture's data: a data: URL, or a run of 200 or more base64 characters (words and links never have one). */
    private val PICTURE = Regex("""(?:IMAGE\s+)?(?:data:image/[A-Za-z0-9.+-]+;base64,)?[A-Za-z0-9+/]{200,}={0,2}""")

    /** How much of a long text's end is kept. */
    private const val TAIL = 1200

    /** [text] with picture data left out, at most [max] characters (its start and its end). */
    @JvmStatic
    fun keep(text: String, max: Int): String {
        val t = if (mayHoldPicture(text)) PICTURE.replace(text, LitePrompt.PICTURE_LEFT_OUT) else text
        if (t.length <= max) return t
        val tail = minOf(TAIL, max / 3)
        return t.substring(0, max - tail) + " …(cut)… " + t.substring(t.length - tail)
    }

    /** A quick look first: no long run of base64 characters, no regex (most steps). */
    @JvmStatic
    fun mayHoldPicture(text: String): Boolean {
        var run = 0
        for (c in text) {
            if ((c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '+' || c == '/') {
                if (++run >= 200) return true
            } else run = 0
        }
        return false
    }

    /** Does [text] hold picture data (tests)? */
    @JvmStatic
    fun holdsPicture(text: String): Boolean = text.contains("data:image/") || mayHoldPicture(text)
}
