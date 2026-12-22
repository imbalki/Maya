package app.maya.lite

/**
 * AG-1, r28 (item 5: the quick helper's model read only the screen's words, so it couldn't see whether a step worked):
 * after each acting step a small picture of the screen goes with the request, as an OpenAI-style image_url part on the
 * last user message. The picture is taken by Maya's phone tool [TOOL] (about [WIDTH] px wide, JPEG quality [QUALITY],
 * keys, tokens, card and phone numbers blacked out; none at all for a lock, password or PIN screen, ShotMask). When
 * the model's service says it can't read pictures, the run goes on with words only ([unsupported]). Pure, for JVM tests.
 */
object ScreenToModel {
    /** The switch (no setting): false sends words only, as before r28. */
    const val ON = true

    /** Maya's phone tool that gives the picture ("IMAGE " and its base64 JPEG, or "NONE: why"). */
    const val TOOL = "model_view"

    /** The picture's width in pixels, and its JPEG quality (small enough for a 4 GB phone and a quick request). */
    const val WIDTH = 720
    const val QUALITY = 60

    /** A base64 JPEG longer than this is left out (about 400 KB of picture). */
    const val MAX_BASE64 = 560_000

    const val IMAGE_PREFIX = "IMAGE "
    const val NONE_PREFIX = "NONE"

    /** Said once in the run's steps when the model can't read pictures. */
    const val OFF_NOTE = "This model can't read pictures of the screen, so Maya goes on with the screen's words only."

    /** Actions after which the screen is as it was (no picture is needed for the next request). */
    private val NO_CHANGE = setOf("read_screen", "add_row", "ask_ok", "ask_user", "done")

    /**
     * Does the next request get a picture? [kind]: the last step's action (null before the first step); [web]: the task
     * is in Maya's own browser, whose page words are enough; [refused]: the last step didn't happen (a guard's no).
     */
    @JvmStatic
    fun wanted(kind: String?, web: Boolean, refused: Boolean, off: Boolean): Boolean =
        ON && !off && !web && !refused && kind != null && kind !in NO_CHANGE

    /**
     * The base64 JPEG in the tool's answer, or null (none, an error, or too large). r31 (memory): checked in place and
     * copied once (no trimmed copies of a picture-sized string).
     */
    @JvmStatic
    fun picture(answer: String?): String? {
        val a = answer ?: return null
        var start = 0
        while (start < a.length && a[start].isWhitespace()) start++
        if (!a.startsWith(IMAGE_PREFIX, start)) return null
        start += IMAGE_PREFIX.length
        var end = a.length
        while (end > start && a[end - 1].isWhitespace()) end--
        while (start < end && a[start].isWhitespace()) start++
        val n = end - start
        if (n <= 0 || n > MAX_BASE64) return null
        for (i in start until end) {
            val c = a[i]
            if (!((c in 'A'..'Z') || (c in 'a'..'z') || (c in '0'..'9') || c == '+' || c == '/' || c == '=')) return null
        }
        return if (start == 0 && end == a.length) a else a.substring(start, end)
    }

    /** The picture as the request's data: URL. */
    @JvmStatic
    fun dataUrl(base64: String): String = "data:image/jpeg;base64,$base64"

    private val NO_PICTURES = Regex("""(?i)image|vision|multimodal|modalit|picture|image_url|content type|input type|not support|unsupported""")

    /**
     * Does the service's error mean the model can't take a picture ([code]: the HTTP status, [said]: its words)? 400,
     * 404, 415 or 422 that speak of images or support, or 413 (the request too large): the run then sends words only.
     */
    @JvmStatic
    fun unsupported(code: Int, said: String?): Boolean = when (code) {
        413, 415 -> true
        400, 404, 422 -> NO_PICTURES.containsMatchIn(said.orEmpty())
        else -> false
    }

    /** The same for an exception a model request threw (CloudModel's [CloudModel.HttpError]). */
    @JvmStatic
    fun unsupported(e: Throwable?): Boolean {
        var t = e
        var depth = 0
        while (t != null && depth < 4) {
            if (t is CloudModel.HttpError) return unsupported(t.code, t.said + " " + t.message)
            t = t.cause
            depth++
        }
        return false
    }
}
