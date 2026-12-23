package app.maya.lite

import app.maya.lite.ret.LeaveOrder
import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, r34 (phone run 28; owner-approved): a task of more than one step is split ONCE by the planner model into
 * structured steps; Maya's own code then runs them. Word rules (regex) took everything after "body" or "with the text"
 * as the content ("…body second test on the way. Take a screenshot … Then send the mail." became the mail's words, and
 * the plan had only write and send; "…with the text return check. Then go back to WhatsApp and send the message."
 * became the Keep note's words, and WhatsApp was never typed in).
 *
 * - [multiStep]: a cheap gate, no model: one app or action and no sequencing words is one step, and keeps today's
 *   deterministic paths and timing exactly (an SMS, a WhatsApp message, a Keep note, a plain mail).
 * - [ask]: one request to the planner model with a strict JSON schema ([SYSTEM]): ordered steps, each with its id,
 *   app, action, fields (to, subject, body, contact, text, title, picture_ref, crop_target), depends_on and
 *   must_happen_before, plus order constraints from the user's words. Read leniently ([PlanJson]); an unreadable answer
 *   is asked once more as "JSON only", a split that fails [validate] once more with its errors. Two requests at most.
 * - [validate]: every value copied from the user's words; no field holds another step's instructions (sequencing
 *   words with a verb, another step's app, another step's words); every app the task names has a step; references
 *   known, no cycle.
 * - [ordered]: the steps in an order that keeps every constraint; where the words don't fix it, [LeaveOrder]'s
 *   no-half-done preference (finish the item in its app, then the steps elsewhere: send-first).
 * - [route]: Maya's own mail run ([Route.MAIL], MailTask's steps fed from the split, see [mailOf]), Maya's own steps
 *   for chats and notes ([Route.OWN]), or the model's loop with the split's checklist ([Route.MODEL]).
 * - [activate]/[mailOf]: while a run uses a split, MailTask's readers take the split's values for that task, never
 *   the word rules.
 *
 * Pure, for JVM tests (no regex with a brace: Android's ICU regex, RegexIcuTest).
 */
object TaskSplit {
    enum class Action(val word: String, val tool: String) {
        COMPOSE_MAIL("compose_mail", "compose_mail"),
        SEND_MAIL("send_mail", "send_mail"),
        SCREENSHOT_CROP("screenshot_crop", "screenshot_region"),
        SCREENSHOT_FULL("screenshot_full", "screenshot"),
        WHATSAPP_SEND_TEXT("whatsapp_send_text", "whatsapp"),
        WHATSAPP_SEND_PICTURE("whatsapp_send_picture", "send_screenshot"),
        WHATSAPP_TYPE_NO_SEND("whatsapp_type_no_send", "type in WhatsApp, no Send"),
        KEEP_NOTE("keep_note", "keep_note"),
        SMS_SEND("sms_send", "send_sms"),
        CALL("call", "call"),
        OPEN_APP("open_app", "open_app"),
        OTHER("other", "your own steps"),
    }

    data class Fields(
        val to: String = "",
        val subject: String = "",
        val body: String = "",
        val contact: String = "",
        val text: String = "",
        val title: String = "",
        val pictureRef: String = "",
        val cropTarget: String = "",
        /** A few words saying what an "other" or "open_app" step is (not a value Maya types anywhere). */
        val what: String = "",
        /**
         * r35: compose_mail's picture from the phone's gallery ("latest_photo", "latest_screenshot", "name:<file>",
         * "date:<today|yesterday|YYYY-MM-DD>"; [GalleryPick.parseWant]), "" for none.
         */
        val attach: String = "",
    )

    data class Step(
        val id: String,
        val app: String,
        val action: Action,
        val fields: Fields,
        val dependsOn: List<String> = emptyList(),
        /** The ids this step must come before. */
        val mustHappenBefore: List<String> = emptyList(),
    )

    /** "[first] must happen before [then]", from the user's [words] where the planner gave them. */
    data class Order(val first: String, val then: String, val words: String = "")

    data class Split(
        val steps: List<Step>,
        val order: List<Order> = emptyList(),
        /** Action words the planner wrote that are none of Maya's (read as [Action.OTHER]; [validate] reports them). */
        val unknown: List<String> = emptyList(),
    ) {
        fun step(id: String): Step? = steps.firstOrNull { it.id == id }

        /** Every "a before b" edge: depends_on, must_happen_before and the order list. */
        val edges: List<Pair<String, String>>
            get() = (steps.flatMap { s -> s.dependsOn.map { it to s.id } + s.mustHappenBefore.map { s.id to it } } +
                order.map { it.first to it.then }).distinct()

        /** The user's own order constraints (must_happen_before and the order list; not depends_on). */
        val constraints: List<Pair<String, String>>
            get() = (steps.flatMap { s -> s.mustHappenBefore.map { s.id to it } } + order.map { it.first to it.then }).distinct()
    }

    /** What [ask] came to: the [split] when it is valid, else the last one read ([attempt]) and why it failed. */
    data class Result(val split: Split?, val attempt: Split?, val errors: List<String>, val requests: Int)

    const val MAX_STEPS = 8

    // ------------------------------------------------------------------ 1. the gate (no model)

    private val QUOTED = Regex("""(?s)["\u201C].*?["\u201D]""")

    /** The apps and actions a task may name, each a kind of step. */
    private val KINDS: List<Pair<String, Regex>> = listOf(
        "mail" to Regex("""(?iu)(?<![\p{L}])(?:e-?mails?|mails?|gmail)(?![\p{L}])"""),
        "whatsapp" to Regex("""(?iu)(?<![\p{L}])whats ?app(?![\p{L}])"""),
        "keep" to Regex("""(?iu)(?<![\p{L}])(?:google\s+keep|keep\s+notes?|in\s+keep|to\s+keep)(?![\p{L}])"""),
        "sms" to Regex("""(?iu)(?<![\p{L}])(?:sms|text\s+messages?|send\s+(?:an?\s+)?text)(?![\p{L}])"""),
        "call" to Regex("""(?iu)(?<![\p{L}])(?:call|dial|ring)(?![\p{L}])"""),
        "screenshot" to Regex("""(?iu)(?<![\p{L}])(?:screen\s?shots?|snapshot)(?![\p{L}])"""),
    )

    /** Words that put one step after another. */
    private val SEQUENCE = Regex(
        """(?iu)(?<![\p{L}])(?:then|first|before|after|afterwards|until|till|also|finally|next|meanwhile|later|""" +
            """once\s+(?:that|it|done|both|they)|go\s+back|come\s+back|don'?t\s+send|do\s+not\s+send|without\s+sending|""" +
            """and\s+(?:save|send|share|post|forward|put|keep)(?!\s+(?:an?\s+|the\s+)?(?:e-?mail|mail|message|sms|text)(?![\p{L}])))(?![\p{L}])""",
    )

    /** r35: [text] has words that put one step after another ("then", "after", "and send"…), quoted words aside. */
    @JvmStatic
    fun sequenced(text: String?): Boolean = SEQUENCE.containsMatchIn(text.orEmpty().replace(QUOTED, " "))

    /** The kinds of step [task] names ("mail", "whatsapp", "keep", "sms", "call", "screenshot"), quoted words aside. */
    @JvmStatic
    fun kinds(task: String?): Set<String> {
        val plain = task.orEmpty().replace(QUOTED, " ")
        return KINDS.filter { it.second.containsMatchIn(plain) }.map { it.first }.toSet()
    }

    /**
     * r34 item 1: is [task] more than one step? Two apps or actions, or one with words that order steps ("then",
     * "first", "until", "and send it"…). Not a price table, store research or a mini app (they have their own plan).
     * One-step tasks keep Maya's deterministic paths, with no model request.
     */
    @JvmStatic
    fun multiStep(task: String?): Boolean {
        val t = task?.trim().orEmpty()
        if (t.isEmpty()) return false
        if (PriceTable.wanted(t) || StoreResearch.leading(t) || app.maya.miniapp.MiniAppIntent.applies(t)) return false
        // r35: a mail with a gallery picture is one step when Maya's own word rules read it whole (the picture's words,
        // "my last screenshot", are no screenshot to take); else the planner splits it (its words for the mail)
        // ([MailTask.attachOrder] reads the words without the subject and the mail's words: a subject "Screenshot test"
        // is no screenshot step)
        if (GalleryPick.wanted(t) != null && kinds(t).contains("mail")) return MailTask.attachOrder(t) == null
        val k = kinds(t)
        if (k.size >= 2) return true
        return k.isNotEmpty() && SEQUENCE.containsMatchIn(t.replace(QUOTED, " "))
    }

    // ------------------------------------------------------------------ 2. the one request

    val SYSTEM = """
You split a phone task into its steps for Maya, an assistant that works the user's Android phone. Maya's own code
does each step; you only say what the steps are. Answer with ONE JSON object only, no other words:
{"steps":[{"id":"s1","app":"gmail|whatsapp|keep|sms|phone|<other app>",
  "action":"compose_mail|send_mail|screenshot_crop|screenshot_full|whatsapp_send_text|whatsapp_send_picture|whatsapp_type_no_send|keep_note|sms_send|call|open_app|other",
  "fields":{"to":"","subject":"","body":"","contact":"","text":"","title":"","picture_ref":"","crop_target":"","attach":""},
  "depends_on":[],"must_happen_before":[]}],
 "order":[{"first":"s2","then":"s3","words":"the user's words that fix this order"}]}
Steps:
- One step for each thing the user wants done, in the order the user said them. No step the user didn't ask for. No
  open_app step when a later step works in that app.
- compose_mail: a new mail in Gmail (to, subject, body); not sent. send_mail: Send on that mail, its own step, only when
  the user asks to send it ("send", "mail it to", "email it to" ask for it).
- attach (compose_mail only): a picture already in the phone's gallery to attach: "latest_photo" (the newest picture),
  "latest_screenshot" (the newest screenshot), "name:<file name as typed>", "date:today|yesterday|YYYY-MM-DD"
  ("screenshot_date:…" for a screenshot of that day). "Attach my last screenshot" or "mail the latest photo" is attach,
  never a screenshot step: screenshot steps are only for a NEW screenshot the user asks Maya to take.
- screenshot_crop: a screenshot of only some lines (crop_target: what it keeps, e.g. "To address and subject line").
  screenshot_full: the whole screen (crop_target: what it must show, e.g. "the mail with its content").
- whatsapp_send_picture: a screenshot to a contact on WhatsApp (contact; picture_ref: the screenshot step's id).
- keep_note: a Google Keep note (title; text for its words; picture_ref: a screenshot step's id for a picture).
- whatsapp_type_no_send: a WhatsApp message typed to a contact but not sent yet; the later whatsapp_send_text with the
  same contact and text sends it. whatsapp_send_text: a WhatsApp message sent (contact, text).
- sms_send: an SMS (contact, text). call: a phone call (contact). other: anything else ("what": a few words).
Fields:
- Copy every value exactly as the user typed it (address, subject, words, contact name, title): the same words, no
  more, no less. A field holds only its own value, never another step's instructions ("then …", "take a screenshot",
  "send it to …", another app's name).
- Leave out every field that doesn't apply, and every empty list (depends_on, must_happen_before, order): an empty
  field is never written. Keep the JSON short, on one line if you can.
- Read misspelled app and action words as the words meant ("screnshot" is screenshot, "watsapp" is WhatsApp, "gmal"
  is Gmail, "kep" is Keep): never an app's name.
Order:
- depends_on: the steps whose result this step uses (a picture's share on its screenshot; send_mail on compose_mail;
  whatsapp_send_text on the whatsapp_type_no_send it sends).
- must_happen_before and order: only an order the user's words make a condition: "don't send until …", "first …",
  "only after …", "then go back and …", "in this order". "Before sending, take a screenshot" fixes only the
  screenshot. Otherwise leave them empty: Maya picks the order.
""".trim()

    const val STRICT = "Your answer must be ONE JSON object and nothing else: start with { and end with }. No markdown, " +
        "no code fence, no tool call, no words before or after it. Use double quotes and no trailing commas."

    /**
     * r36 (phone run 29: every 4-5 step split was cut off at the answer's length limit, twice): the second request
     * when the first answer was cut off: shorter, no empty fields.
     */
    const val SHORTER = "Your last answer was cut off before its end. Answer again, shorter: omit empty fields and empty lists, " +
        "no spaces or line breaks between items, no words outside the JSON."

    private fun userText(task: String, earlier: String): String {
        val e = earlier.trim()
        return (if (e.isEmpty()) "" else "Earlier in this chat:\n" + e.takeLast(800) + "\n\n") + "Task: " + task.trim()
    }

    /** The split request: its rules, then the chat before (short) and the task. */
    @JvmStatic
    fun messages(task: String, earlier: String): List<Pair<String, String>> = listOf("system" to SYSTEM, "user" to userText(task, earlier))

    /** The second request when the first answer couldn't be read: JSON only. */
    @JvmStatic
    fun strictMessages(task: String, earlier: String): List<Pair<String, String>> =
        listOf("system" to (SYSTEM + "\n" + STRICT), "user" to (userText(task, earlier) + "\n\n" + STRICT))

    /** The second request when the split broke a rule: the errors, and the corrected split asked for. */
    @JvmStatic
    fun retryMessages(task: String, earlier: String, answer: String, errors: List<String>): List<Pair<String, String>> = listOf(
        "system" to (SYSTEM + "\n" + STRICT),
        "user" to userText(task, earlier),
        "assistant" to answer.trim().take(3000),
        "user" to ("Maya couldn't use that split:\n" + errors.take(6).joinToString("\n") { "- $it" } +
            "\nAnswer again with the corrected JSON only. Copy each value exactly from the task, and put each instruction in its own step.\n" + STRICT),
    )

    /** r36: the second request when the first answer was cut off: the rules, the task, and "shorter". */
    @JvmStatic
    fun shorterMessages(task: String, earlier: String): List<Pair<String, String>> =
        listOf("system" to (SYSTEM + "\n" + STRICT), "user" to (userText(task, earlier) + "\n\n" + SHORTER + " " + STRICT))

    /**
     * r34 item 2: the split, with at most two requests to the planner ([call]): the first; then once more as "JSON
     * only" when it couldn't be read, or with its errors when it broke a rule. r36 (phone run 29): an answer cut off at
     * its length limit ([cutOff]) is read up to its last whole step ([repaired]); when that isn't a valid split, the
     * second request asks for a shorter answer ([SHORTER]).
     */
    @JvmStatic
    fun ask(task: String, earlier: String, call: (List<Pair<String, String>>) -> String): Result {
        var answer = call(messages(task, earlier))
        var requests = 1
        val cut = cutOff(answer)
        var s = read(answer)?.let { attachFix(task, it) }
        var errors = if (s == null) listOf(if (cut) CUT_OFF else NOT_JSON) else validate(task, s)
        if (errors.isEmpty()) return Result(s, s, emptyList(), requests)
        answer = call(when {
            cut -> shorterMessages(task, earlier)
            s == null -> strictMessages(task, earlier)
            else -> retryMessages(task, earlier, answer, errors)
        })
        requests++
        val cut2 = cutOff(answer)
        val s2 = read(answer)?.let { attachFix(task, it) }
        if (s2 == null) return Result(null, s, if (s == null) listOf(if (cut2) CUT_OFF else NOT_JSON) else errors, requests)
        errors = validate(task, s2)
        return Result(if (errors.isEmpty()) s2 else null, s2, errors, requests)
    }

    const val NOT_JSON = "the answer couldn't be read as JSON"

    /** r36: the planner's answer stopped before its JSON closed (its length limit). */
    const val CUT_OFF = "the planner's answer was cut off before its end"

    /** r36: the split in [answer]: read as it is, else (an answer cut off) up to its last whole step. */
    @JvmStatic
    fun read(answer: String?): Split? = parse(answer) ?: if (cutOff(answer)) repaired(answer) else null

    /**
     * r36 (phone run 29): [answer] opened a JSON object that never closes (outside quotes): the model ran out of room
     * (finish_reason "length"). False for an answer with no JSON at all.
     */
    @JvmStatic
    fun cutOff(answer: String?): Boolean {
        val t = answer.orEmpty()
        val start = t.indexOf('{')
        if (start < 0) return false
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until t.length) {
            val c = t[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> {
                    depth--
                    if (depth == 0) return false
                }
            }
        }
        return depth > 0
    }

    /**
     * r36: a cut-off answer read up to an element that closed: each place where a bracket closed (outside quotes) is
     * tried from the last one back, the rest closed for it ([PlanJson.lenient]); the first that reads as a split with
     * steps. The step that was cut off is left out (the checks then say what is missing). Null when none reads.
     */
    @JvmStatic
    fun repaired(answer: String?): Split? {
        val t = answer.orEmpty()
        val start = t.indexOf('{')
        if (start < 0) return null
        val closes = mutableListOf<Int>()
        var inStr = false
        var esc = false
        for (i in start until t.length) {
            val c = t[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                continue
            }
            if (c == '"') inStr = true else if (c == '}' || c == ']') closes += i
        }
        for (i in closes.asReversed().take(60)) {
            val fixed = PlanJson.lenient(t.substring(start, i + 1)) ?: continue
            parse(fixed)?.let { return it }
        }
        return null
    }

    /**
     * r35: a split of a task that attaches a gallery picture, set right by Maya's own word rules ([GalleryPick.wanted]):
     * the mail's attach is the picture the words name; a screenshot step the planner made of the picture's words ("my
     * last screenshot") goes when the task asks for no new screenshot and no step uses it; and Send is a step when the
     * words ask for it ("mail … to x@y", "email it to …"). Unchanged when the task attaches nothing or writes no mail.
     */
    @JvmStatic
    fun attachFix(task: String, s: Split): Split {
        val w = GalleryPick.wanted(task) ?: return s
        val compose = s.steps.firstOrNull { it.action == Action.COMPOSE_MAIL } ?: return s
        val plain = GalleryPick.withoutAttach(task)
        val used = s.steps.map { it.fields.pictureRef }.filter { it.isNotBlank() }.toSet()
        val drop = if ("screenshot" in kinds(plain)) emptySet() else s.steps.filter {
            (it.action == Action.SCREENSHOT_CROP || it.action == Action.SCREENSHOT_FULL) && it.id !in used
        }.map { it.id }.toSet()
        fun keep(l: List<String>) = l.filter { it !in drop }
        var steps = s.steps.filter { it.id !in drop }.map { st ->
            val f = if (st.id == compose.id) st.fields.copy(attach = w.word) else st.fields
            st.copy(fields = f, dependsOn = keep(st.dependsOn), mustHappenBefore = keep(st.mustHappenBefore))
        }
        if (steps.none { it.action == Action.SEND_MAIL } && MailTask.wantsSend(task)) {
            val ids = steps.map { it.id }.toSet()
            val id = generateSequence(steps.size + 1) { it + 1 }.map { "s$it" }.first { it !in ids }
            val at = steps.indexOfFirst { it.id == compose.id } + 1
            steps = steps.take(at) + Step(id, "gmail", Action.SEND_MAIL, Fields(), dependsOn = listOf(compose.id)) + steps.drop(at)
        }
        return Split(steps, s.order.filter { it.first !in drop && it.then !in drop }, s.unknown)
    }

    // ------------------------------------------------------------------ reading the answer

    private fun str(o: JSONObject?, vararg keys: String): String {
        if (o == null) return ""
        for (k in keys) {
            val v = o.opt(k) ?: continue
            if (v == JSONObject.NULL) continue
            val s = v.toString().trim()
            if (s.isNotEmpty() && s != "null") return s
        }
        return ""
    }

    private fun ids(a: Any?): List<String> = when (a) {
        is JSONArray -> (0 until a.length()).mapNotNull { a.opt(it)?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() && s != "null" } }
        is String -> a.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        null -> emptyList()
        else -> listOf(a.toString())
    }

    /** An action word as the planner may write it, or null when it is none of Maya's. */
    @JvmStatic
    fun actionOf(word: String?): Action? {
        val w = word?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_').orEmpty()
        Action.values().firstOrNull { it.word == w }?.let { return it }
        return when (w) {
            "write_mail", "compose", "compose_email", "write_email", "new_mail", "draft_mail" -> Action.COMPOSE_MAIL
            "send_email", "mail_send", "send" -> Action.SEND_MAIL
            "screenshot_region", "crop", "screenshot_part", "region_screenshot", "screenshot_partial" -> Action.SCREENSHOT_CROP
            "screenshot", "screenshot_whole", "full_screenshot", "take_screenshot" -> Action.SCREENSHOT_FULL
            "whatsapp", "whatsapp_send", "whatsapp_message", "send_whatsapp", "whatsapp_text" -> Action.WHATSAPP_SEND_TEXT
            "send_screenshot", "whatsapp_picture", "whatsapp_send_image", "whatsapp_image", "whatsapp_send_screenshot" -> Action.WHATSAPP_SEND_PICTURE
            "whatsapp_type", "whatsapp_draft", "whatsapp_type_only", "type_whatsapp" -> Action.WHATSAPP_TYPE_NO_SEND
            "note", "keep", "google_keep", "keep_note_text", "create_note", "save_note" -> Action.KEEP_NOTE
            "sms", "send_sms", "text", "send_text", "sms_text" -> Action.SMS_SEND
            "phone_call", "dial", "make_call" -> Action.CALL
            "open", "launch", "open_application" -> Action.OPEN_APP
            else -> null
        }
    }

    /**
     * The split in a planner's answer, read leniently ([PlanJson]: a fence or none, words around it, single quotes,
     * trailing commas, a tool-call wrapper), or null when it holds none. An action Maya doesn't know becomes [Action.OTHER]
     * and is reported by [validate].
     */
    @JvmStatic
    fun parse(answer: String?): Split? {
        val o = splitObject(answer) ?: return null
        val arr = o.optJSONArray("steps") ?: return null
        val bad = mutableListOf<String>()
        val steps = mutableListOf<Step>()
        for (i in 0 until arr.length()) {
            val so = arr.optJSONObject(i) ?: continue
            // (r36: short keys too, for a compact answer)
            val f = so.optJSONObject("fields") ?: so.optJSONObject("f") ?: so
            val word = str(so, "action", "act", "a", "type", "kind")
            val a = actionOf(word) ?: Action.OTHER.also { if (word.isNotEmpty() && !word.equals("other", true)) bad += word }
            steps += Step(
                id = str(so, "id").ifEmpty { "s${i + 1}" },
                app = str(so, "app").lowercase(),
                action = a,
                fields = Fields(
                    to = str(f, "to", "address", "recipient"),
                    subject = str(f, "subject"),
                    body = str(f, "body"),
                    contact = str(f, "contact", "who", "name"),
                    text = str(f, "text", "message", "words"),
                    title = str(f, "title"),
                    pictureRef = str(f, "picture_ref", "pictureRef", "picture", "file"),
                    cropTarget = str(f, "crop_target", "cropTarget", "target"),
                    what = str(f, "what", "description").ifEmpty { str(so, "what", "description") },
                    attach = str(f, "attach", "attachment").ifEmpty { str(so, "attach", "attachment") },
                ),
                dependsOn = ids(so.opt("depends_on") ?: so.opt("dependsOn") ?: so.opt("dep") ?: so.opt("after")),
                mustHappenBefore = ids(so.opt("must_happen_before") ?: so.opt("mustHappenBefore") ?: so.opt("before")),
            )
        }
        if (steps.isEmpty()) return null
        val order = mutableListOf<Order>()
        val oa = o.optJSONArray("order") ?: o.optJSONArray("constraints")
        for (i in 0 until (oa?.length() ?: 0)) {
            val c = oa!!.optJSONObject(i) ?: continue
            val first = str(c, "first", "before")
            val then = str(c, "then", "after")
            if (first.isNotEmpty() && then.isNotEmpty()) order += Order(first, then, str(c, "words", "why"))
        }
        return dropOpens(Split(steps, order, bad))
    }

    private fun splitObject(answer: String?): JSONObject? {
        val t = answer?.trim().orEmpty().replace('｜', '|')
        if (t.isEmpty()) return null
        val found = mutableListOf<JSONObject>()
        if (ToolCallText.has(t)) ToolCallText.extract(t)?.let { found += it }
        for (body in PlanJson.fences(t)) found += PlanJson.objects(body)
        found += PlanJson.objects(t)
        for (o in found) withSteps(o, 0)?.let { return it }
        return null
    }

    private fun withSteps(o: JSONObject, depth: Int): JSONObject? {
        if (o.opt("steps") is JSONArray) return o
        if (depth >= 3) return null
        for (k in o.keys()) {
            val v = o.opt(k)
            val inner = when {
                v is JSONObject -> v
                v is String && v.trim().startsWith("{") -> PlanJson.objects(v).firstOrNull()
                v is JSONArray && v.length() > 0 && v.opt(0) is JSONObject && (v.getJSONObject(0).has("function") || v.getJSONObject(0).has("arguments")) -> v.getJSONObject(0)
                else -> null
            } ?: continue
            withSteps(inner, depth + 1)?.let { return it }
        }
        return null
    }

    private fun appKind(s: Step): String = when (s.action) {
        Action.COMPOSE_MAIL, Action.SEND_MAIL -> "mail"
        Action.WHATSAPP_SEND_TEXT, Action.WHATSAPP_SEND_PICTURE, Action.WHATSAPP_TYPE_NO_SEND -> "whatsapp"
        Action.KEEP_NOTE -> "keep"
        Action.SMS_SEND -> "sms"
        Action.CALL -> "call"
        Action.SCREENSHOT_CROP, Action.SCREENSHOT_FULL -> "screenshot"
        Action.OPEN_APP, Action.OTHER -> appWord(s.app)
    }

    private fun appWord(app: String): String {
        val a = app.lowercase()
        return when {
            a.contains("gmail") || a.contains("mail") -> "mail"
            a.contains("whatsapp") -> "whatsapp"
            a.contains("keep") -> "keep"
            a.contains("sms") || a.contains("messag") -> "sms"
            a.contains("phone") || a.contains("dial") -> "call"
            else -> a
        }
    }

    /** An open_app step whose app a later step works in is no step of its own ("Open Gmail and write a mail …"). */
    private fun dropOpens(s: Split): Split {
        val drop = s.steps.filterIndexed { i, st ->
            st.action == Action.OPEN_APP && s.steps.drop(i + 1).any { it.action != Action.OPEN_APP && appKind(it) == appKind(st) }
        }.map { it.id }.toSet()
        if (drop.isEmpty()) return s
        fun keep(l: List<String>) = l.filter { it !in drop }
        return Split(s.steps.filter { it.id !in drop }.map { it.copy(dependsOn = keep(it.dependsOn), mustHappenBefore = keep(it.mustHappenBefore)) },
            s.order.filter { it.first !in drop && it.then !in drop }, s.unknown)
    }

    // ------------------------------------------------------------------ 3. the checks

    /** Lower case, one space, curly quotes as plain ones. */
    @JvmStatic
    fun norm(s: String?): String = s.orEmpty().replace('\u201C', '"').replace('\u201D', '"').replace('\u2018', '\'').replace('\u2019', '\'')
        .lowercase().replace(Regex("""\s+"""), " ").trim()

    private fun core(v: String): String = norm(v).trim('"', '\'', ' ').trimEnd('.', ',', ';', ':', '!').trim()

    /** [value] is in the user's words, as typed (case, spacing and an end stop aside). */
    @JvmStatic
    fun typedIn(task: String, value: String): Boolean {
        val v = core(value)
        return v.isNotEmpty() && norm(task).contains(v)
    }

    /** [value] stands inside quotes in [task]: the user's own words, whatever they say. */
    private fun quotedIn(task: String, value: String): Boolean {
        val v = core(value)
        return v.isNotEmpty() && QUOTED.findAll(task).any { norm(it.value).contains(v) }
    }

    /** A sequencing word followed by a step's verb ("then send", "first create", "until both are done"). */
    private val INSTRUCTION = Regex(
        """(?iu)(?<![\p{L}])(?:then|first|before|after|afterwards|until|till|once|finally|and\s+then)(?![\p{L}])[^.;]{0,40}?""" +
            """(?<![\p{L}])(?:send|sending|sent|take|save|create|go|open|type|write|share|call|text|make|put|press|tap|done|both)(?![\p{L}])""" +
            """|(?<![\p{L}])(?:don'?t|do\s+not)\s+send(?![\p{L}])|(?<![\p{L}])take\s+a\s+screen\s?shot(?![\p{L}])|(?<![\p{L}])go\s+back(?![\p{L}])""",
    )

    /** The words that name each app in a value. */
    private val APP_WORDS: Map<String, Regex> = mapOf(
        "mail" to Regex("""(?iu)(?<![\p{L}])(?:gmail|e-?mail|the\s+mail)(?![\p{L}])"""),
        "whatsapp" to Regex("""(?iu)(?<![\p{L}])whats ?app(?![\p{L}])"""),
        "keep" to Regex("""(?iu)(?<![\p{L}])(?:google\s+keep|keep\s+note)(?![\p{L}])"""),
        "sms" to Regex("""(?iu)(?<![\p{L}])sms(?![\p{L}])"""),
        "screenshot" to Regex("""(?iu)(?<![\p{L}])screen\s?shot(?![\p{L}])"""),
    )

    private data class Valued(val step: Step, val name: String, val value: String)

    /** The values a step carries that are the user's words (typed somewhere by Maya, or a name). */
    private fun values(s: Step): List<Valued> = listOf(
        "to" to s.fields.to, "subject" to s.fields.subject, "body" to s.fields.body, "contact" to s.fields.contact,
        "text" to s.fields.text, "title" to s.fields.title,
    ).filter { it.second.isNotBlank() }.map { Valued(s, it.first, it.second) }

    /**
     * r34 item 2: what is wrong with [s] for [task] (empty: Maya can use it). Every value copied from the task; no
     * value with another step's instructions (sequencing words with a verb, an app another step works in, another
     * step's own words), unless the user quoted it; the fields each action needs; every app the task names has its step;
     * ids known and no cycle.
     */
    @JvmStatic
    fun validate(task: String, s: Split): List<String> {
        val e = mutableListOf<String>()
        if (s.steps.isEmpty()) return listOf("there are no steps")
        if (s.steps.size > MAX_STEPS) e += "more than $MAX_STEPS steps"
        s.unknown.forEach { e += "\"$it\" is not one of Maya's actions" }
        val ids = s.steps.map { it.id }
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach { e += "the id $it is used twice" }
        for ((a, b) in s.edges) {
            if (a !in ids) e += "$b refers to an unknown step $a"
            if (b !in ids) e += "$a refers to an unknown step $b"
        }
        if (e.isEmpty() && cyclic(s)) e += "the order has a cycle"
        for (st in s.steps) {
            val f = st.fields
            fun need(v: String, name: String) {
                if (v.isBlank()) e += "${st.id} (${st.action.word}) needs its $name"
            }
            when (st.action) {
                Action.COMPOSE_MAIL -> {
                    need(f.to, "to")
                    if (f.to.isNotBlank() && !MailTask.recipientTyped(task, f.to)) e += "${st.id}: the address \"${f.to}\" isn't one the user typed"
                    // r35: a gallery picture by its kind, or by a name the user typed
                    if (f.attach.isNotBlank()) {
                        val w = GalleryPick.parseWant(f.attach)
                        if (w == null) e += "${st.id}: attach \"${LitePrompt.cut(f.attach, 40)}\" isn't latest_photo, latest_screenshot, name:<file> or date:<day>"
                        else if (w.kind == GalleryPick.Kind.BY_NAME && !typedIn(task, w.name)) e += "${st.id}: the picture name \"${w.name}\" isn't in the user's words"
                    }
                }
                Action.WHATSAPP_SEND_TEXT, Action.WHATSAPP_TYPE_NO_SEND, Action.SMS_SEND -> {
                    need(f.contact, "contact")
                    need(f.text, "text")
                }
                Action.WHATSAPP_SEND_PICTURE -> {
                    need(f.contact, "contact")
                    need(f.pictureRef, "picture_ref")
                }
                Action.KEEP_NOTE -> if (f.title.isBlank() && f.text.isBlank()) e += "${st.id} (keep_note) needs its title or text"
                Action.CALL -> need(f.contact, "contact")
                Action.SCREENSHOT_CROP -> need(f.cropTarget, "crop_target")
                else -> Unit
            }
            if (f.pictureRef.isNotBlank() && st.action in PICTURE_USERS) {
                val ref = s.step(f.pictureRef)
                if (ref == null || (ref.action != Action.SCREENSHOT_CROP && ref.action != Action.SCREENSHOT_FULL))
                    e += "${st.id}: picture_ref \"${f.pictureRef}\" isn't the id of a screenshot step"
            }
        }
        // every value as the user typed it, and only its own
        val all = s.steps.flatMap { values(it) }
        val appsOf = s.steps.map { appKind(it) }
        for (v in all) {
            if (!typedIn(task, v.value)) {
                e += "${v.step.id} ${v.name} \"${LitePrompt.cut(v.value, 60)}\" isn't in the user's words: copy it exactly"
                continue
            }
            if (v.name == "to" || v.name == "contact" || quotedIn(task, v.value)) continue
            val own = appKind(v.step)
            val otherApp = APP_WORDS.entries.firstOrNull { (app, r) -> app != own && app in appsOf && r.containsMatchIn(v.value) }?.key
            val instr = INSTRUCTION.containsMatchIn(v.value)
            val other = all.firstOrNull { o -> o.step.id != v.step.id && (o.name == "text" || o.name == "body" || o.name == "title" || o.name == "subject") &&
                core(o.value).length >= 12 && core(o.value) != core(v.value) && core(v.value).contains(core(o.value)) }
            when {
                instr -> e += "${v.step.id} ${v.name} holds instructions for other steps (\"${LitePrompt.cut(v.value, 60)}\"): put only its own words there"
                otherApp != null -> e += "${v.step.id} ${v.name} names $otherApp, which another step does: put only its own words there"
                other != null -> e += "${v.step.id} ${v.name} holds ${other.step.id}'s ${other.name}: put only its own words there"
            }
        }
        // every app or action the task names has its step (the task's words without the values)
        // (r35: a gallery picture's words, "my last screenshot", are the attach, not a step of their own)
        var rest = if (s.steps.any { it.action == Action.COMPOSE_MAIL && it.fields.attach.isNotBlank() }) GalleryPick.withoutAttach(task) else task
        for (v in all.sortedByDescending { it.value.length }) rest = rest.replace(v.value.trim(), " ", ignoreCase = true)
        for (k in kinds(rest)) {
            val has = when (k) {
                "call" -> appsOf.contains("call")
                else -> appsOf.contains(k)
            }
            if (!has) e += "the task asks for something in ${KIND_WORDS[k] ?: k}, but no step does it"
        }
        // r36 (a split cut off before its last step): a mail the user asks to send has its send_mail step
        if (s.steps.any { it.action == Action.COMPOSE_MAIL } && s.steps.none { it.action == Action.SEND_MAIL } && MailTask.wantsSend(task))
            e += "the task asks to send the mail, but no send_mail step does it"
        return e.distinct()
    }

    private val KIND_WORDS = mapOf("mail" to "Gmail", "whatsapp" to "WhatsApp", "keep" to "Google Keep", "sms" to "an SMS",
        "call" to "a call", "screenshot" to "a screenshot")

    private val PICTURE_USERS = setOf(Action.WHATSAPP_SEND_PICTURE, Action.KEEP_NOTE)

    private fun cyclic(s: Split): Boolean = topo(s) == null

    /** The steps in an order that keeps every edge, the planner's order where free; null on a cycle. */
    private fun topo(s: Split): List<Step>? {
        val ids = s.steps.map { it.id }.toSet()
        val edges = s.edges.filter { it.first in ids && it.second in ids && it.first != it.second }
        val left = s.steps.toMutableList()
        val out = mutableListOf<Step>()
        while (left.isNotEmpty()) {
            val next = left.firstOrNull { st -> edges.none { (a, b) -> b == st.id && left.any { it.id == a } } } ?: return null
            out += next
            left.remove(next)
        }
        return out
    }

    // ------------------------------------------------------------------ 4. the order Maya runs

    /** The item a write step opens is finished by the later send of the same thing in the same app. */
    private fun commitOf(s: List<Step>, w: Step): Step? = when (w.action) {
        Action.COMPOSE_MAIL -> s.firstOrNull { it.action == Action.SEND_MAIL }
        Action.WHATSAPP_TYPE_NO_SEND -> s.firstOrNull { it.action == Action.WHATSAPP_SEND_TEXT && core(it.fields.contact) == core(w.fields.contact) }
        else -> null
    }

    private fun leaveSteps(s: Split, steps: List<Step>): List<LeaveOrder.Step> {
        val w = steps.firstOrNull { it.action == Action.COMPOSE_MAIL || it.action == Action.WHATSAPP_TYPE_NO_SEND }
        val c = w?.let { commitOf(steps, it) }
        // (what the finish uses: its depends_on; the user's order constraints are kept by [ordered] itself)
        val feeds = c?.dependsOn.orEmpty().toSet() - setOfNotNull(w?.id)
        return steps.map { st ->
            val app = appKind(st)
            val role = when {
                st === w -> LeaveOrder.Role.WRITE
                st === c -> LeaveOrder.Role.COMMIT
                w != null && w.action == Action.COMPOSE_MAIL && (st.action == Action.SCREENSHOT_CROP || st.action == Action.SCREENSHOT_FULL) -> LeaveOrder.Role.CAPTURE
                // (a step elsewhere that the item's finish doesn't wait for: done after it, unless the words say otherwise)
                st.id in feeds -> LeaveOrder.Role.OTHER
                else -> LeaveOrder.Role.SHARE
            }
            // (a screenshot of the mail is taken in Gmail)
            LeaveOrder.Step(st.id, if (role == LeaveOrder.Role.CAPTURE) "mail" else app, role)
        }
    }

    private fun keeps(order: List<String>, edges: List<Pair<String, String>>): Boolean =
        edges.all { (a, b) -> order.indexOf(a).let { i -> i < 0 || order.indexOf(b) < 0 || i < order.indexOf(b) } }

    /**
     * r34 item 3: the order Maya runs [s] in. Every edge (depends_on, must_happen_before, the order list) is kept;
     * where they leave it free, [LeaveOrder]'s no-half-done preference: the item finished in its app (the mail sent,
     * the typed message sent) before the steps elsewhere that don't feed it; when the user's words put a step elsewhere
     * before the finish, the captures still come first and the item is finished last (kept meanwhile).
     */
    @JvmStatic
    fun ordered(s: Split): List<Step> {
        val t = topo(s) ?: return s.steps
        val ls = leaveSteps(s, t)
        val byId = t.associateBy { it.id }
        for (fixed in listOf(false, true)) {
            val o = LeaveOrder.order(ls, fixed)
            if (keeps(o, s.edges)) return o.mapNotNull { byId[it] }
        }
        return t
    }

    /** The order finishes the written item after a step elsewhere (the user's words fixed it so). */
    @JvmStatic
    fun finishLast(s: Split): Boolean {
        val o = ordered(s)
        val w = o.firstOrNull { it.action == Action.COMPOSE_MAIL || it.action == Action.WHATSAPP_TYPE_NO_SEND } ?: return false
        val c = commitOf(o, w) ?: return false
        val between = o.subList(o.indexOf(w) + 1, o.indexOf(c).coerceAtLeast(o.indexOf(w) + 1))
        return between.any { appKind(it) != appKind(w) && it.action != Action.SCREENSHOT_CROP && it.action != Action.SCREENSHOT_FULL }
    }

    // ------------------------------------------------------------------ routes

    enum class Route { MAIL, OWN, MODEL }

    private val MAIL_PARTS = setOf(Action.COMPOSE_MAIL, Action.SEND_MAIL, Action.SCREENSHOT_CROP, Action.SCREENSHOT_FULL,
        Action.WHATSAPP_SEND_PICTURE, Action.KEEP_NOTE)

    private val OWN_PARTS = setOf(Action.WHATSAPP_TYPE_NO_SEND, Action.WHATSAPP_SEND_TEXT, Action.KEEP_NOTE, Action.SMS_SEND)

    /**
     * Who runs [s]: Maya's own mail run (one mail written and sent, its screenshots, each shared once by WhatsApp or
     * into a Keep note), Maya's own steps for typed and sent chats, text notes and SMS, else the model's loop with the
     * split's checklist.
     */
    @JvmStatic
    fun route(s: Split): Route {
        val a = s.steps.map { it.action }
        if (a.all { it in MAIL_PARTS } && a.count { it == Action.COMPOSE_MAIL } == 1 && a.count { it == Action.SEND_MAIL } == 1 &&
            a.count { it == Action.SCREENSHOT_CROP } <= 1 && a.count { it == Action.SCREENSHOT_FULL } <= 1 &&
            a.count { it == Action.WHATSAPP_SEND_PICTURE } <= 1 && a.count { it == Action.KEEP_NOTE } <= 1 &&
            s.steps.filter { it.action in PICTURE_USERS }.all { st -> s.step(st.fields.pictureRef)?.action.let { it == Action.SCREENSHOT_CROP || it == Action.SCREENSHOT_FULL } } &&
            ordered(s).let { o -> o.indexOfFirst { it.action == Action.COMPOSE_MAIL } < o.indexOfFirst { it.action == Action.SEND_MAIL } }
        ) return Route.MAIL
        if (a.all { it in OWN_PARTS } && s.steps.none { it.action == Action.KEEP_NOTE && it.fields.pictureRef.isNotBlank() }) return Route.OWN
        return Route.MODEL
    }

    // ------------------------------------------------------------------ the checklist from the split

    /** One checklist part for a step: its key, what the model is told, and the summary's words. */
    data class PartSpec(val key: String, val todo: String, val wanted: StepLedger.Wanted)

    /**
     * r34 item 3: the checklist key of [st] in [s]: a mail's steps are MailTask's keys; elsewhere the ledger's own
     * kinds (an SMS, a WhatsApp message, a picture on WhatsApp, a Keep note, a call), a typed WhatsApp message
     * "wa.typed"; another step "step:<id>".
     */
    @JvmStatic
    fun baseKey(s: Split, st: Step): String {
        val mail = s.steps.any { it.action == Action.COMPOSE_MAIL }
        return when (st.action) {
            Action.COMPOSE_MAIL -> MailTask.K_COMPOSE
            Action.SEND_MAIL -> MailTask.K_SEND
            Action.SCREENSHOT_CROP -> if (mail) MailTask.K_REGION else "shot:" + st.id
            Action.SCREENSHOT_FULL -> if (mail) MailTask.K_FULL else "shot:" + st.id
            Action.WHATSAPP_SEND_PICTURE -> if (mail) MailTask.K_WHATSAPP else TaskSteps.SCREENSHOT
            Action.KEEP_NOTE -> if (mail && st.fields.pictureRef.isNotBlank()) MailTask.K_KEEP else TaskSteps.NOTE
            Action.WHATSAPP_SEND_TEXT -> TaskSteps.WHATSAPP
            Action.WHATSAPP_TYPE_NO_SEND -> WA_TYPED
            Action.SMS_SEND -> TaskSteps.SMS
            Action.CALL -> TaskSteps.CALL
            Action.OPEN_APP, Action.OTHER -> "step:" + st.id
        }
    }

    /** The checklist key of a WhatsApp message typed and kept unsent. */
    const val WA_TYPED = "wa.typed"

    /** Each step's checklist key (a key used twice gets the step's id after it). */
    @JvmStatic
    fun keys(s: Split): Map<String, String> {
        val used = mutableSetOf<String>()
        val out = LinkedHashMap<String, String>()
        for (st in s.steps) {
            var k = baseKey(s, st)
            if (!used.add(k)) k = k + "#" + st.id.also { used += k + "#" + it }
            out[st.id] = k
        }
        return out
    }

    private fun q(v: String) = if (v.isBlank()) "" else " \"" + LitePrompt.cut(v.trim(), 60) + "\""

    /**
     * The checklist parts for [s], in the order Maya runs it. [values]: the parts may show the steps' words (false for
     * a split that failed its checks: only who and which note, never words that may be another step's instructions).
     */
    @JvmStatic
    @JvmOverloads
    fun parts(s: Split, values: Boolean = true): List<PartSpec> {
        val keys = keys(s)
        // (a split that failed its checks keeps the planner's own order)
        return (if (values && topo(s) != null) ordered(s) else s.steps).map { st ->
            val f = st.fields
            val who = f.contact.ifBlank { "the contact" }
            val words = if (values) q(f.text) else ""
            val title = q(f.title)
            val k = keys[st.id]!!
            val (todo, done, not) = when (st.action) {
                Action.COMPOSE_MAIL -> GalleryPick.parseWant(f.attach).let { pic ->
                    Triple("the mail to ${f.to.ifBlank { "the address the user typed" }} written in Gmail with its subject and words" +
                        (pic?.let { " and ${it.said} attached" } ?: ""),
                        "Wrote the mail to ${f.to} in Gmail" + (if (pic != null) " with the picture attached." else "."), "Mail not written in Gmail")
                }
                Action.SEND_MAIL -> Triple("the mail sent from Gmail", "Sent the mail from Gmail.", "Mail not sent")
                Action.SCREENSHOT_CROP -> Triple("the screenshot of only ${f.cropTarget.ifBlank { "part of the screen" }}",
                    "Took the screenshot of only ${f.cropTarget}.", "Screenshot of ${f.cropTarget.ifBlank { "part of the screen" }} not taken")
                Action.SCREENSHOT_FULL -> Triple("the screenshot" + (if (f.cropTarget.isBlank()) "" else " of ${f.cropTarget}"),
                    "Took the screenshot" + (if (f.cropTarget.isBlank()) "." else " of ${f.cropTarget}."), "Screenshot not taken")
                Action.WHATSAPP_SEND_PICTURE -> Triple("the screenshot sent to $who on WhatsApp", "Sent the screenshot to $who on WhatsApp.",
                    "Screenshot not sent to $who on WhatsApp")
                Action.KEEP_NOTE -> Triple("the Keep note$title saved" + (if (values && f.text.isNotBlank()) " with the text" + q(f.text) else ""),
                    "Saved the Keep note$title.", "Keep note$title not saved")
                Action.WHATSAPP_SEND_TEXT -> Triple("the WhatsApp message$words sent to $who", "Sent the WhatsApp message to $who.",
                    "WhatsApp message to $who not sent")
                Action.WHATSAPP_TYPE_NO_SEND -> Triple("the WhatsApp message$words typed to $who, not sent yet",
                    "Typed the WhatsApp message to $who (kept unsent until the steps before it were done).", "WhatsApp message to $who not typed")
                Action.SMS_SEND -> Triple("the SMS$words sent to $who", "Sent the SMS to $who.", "SMS to $who not sent")
                Action.CALL -> Triple("the call to $who placed", "Placed the call to $who.", "Call to $who not placed")
                Action.OPEN_APP -> Triple("${st.app.ifBlank { "the app" }} opened", "Opened ${st.app}.", "${st.app.ifBlank { "The app" }} not opened")
                Action.OTHER -> (f.what.ifBlank { "the step in " + st.app.ifBlank { "the app" } }).let { w -> Triple(w, "Done: $w.", "Not done: $w") }
            }
            PartSpec(k, "$todo (${st.action.tool})", StepLedger.Wanted(k, done, not))
        }
    }

    /** No step the checklist can't check (so every part done ends the run). */
    @JvmStatic
    fun covered(s: Split): Boolean = s.steps.none { it.action == Action.OTHER || it.action == Action.OPEN_APP }

    // ------------------------------------------------------------------ the mail's values from the split

    /**
     * r34: a mail task's values as the split gives them ([MailTask]'s readers use these while the split is active).
     * [before]: MailTask's step words (REGION, FULL, WHATSAPP, KEEP_NOTE) in the split's order; [shotOf]: the
     * screenshot each share sends; [ownOrder]: Maya's own mail run's order (null when it isn't a mail run).
     */
    data class MailFacts(
        val to: String,
        val subject: String,
        val body: String,
        val before: List<String>,
        val shotOf: Map<String, String>,
        val contact: String?,
        val keepTitle: String?,
        val cropItems: List<String>,
        val wantsSend: Boolean,
        val sharesFirst: Boolean,
        val ownOrder: List<String>?,
        /** r35: the gallery picture the mail attaches, or null. */
        val attach: GalleryPick.Want? = null,
    )

    private val CROP_WORDS = listOf("To" to Regex("""(?iu)(?<![\p{L}])(?:to|recipient)(?![\p{L}])"""),
        "Cc" to Regex("""(?iu)(?<![\p{L}])cc(?![\p{L}])"""), "From" to Regex("""(?iu)(?<![\p{L}])from(?![\p{L}])"""),
        "Subject" to Regex("""(?iu)(?<![\p{L}])subject(?![\p{L}])"""))

    /** The mail's lines a crop keeps, from its crop_target ("To address and subject line" → To, Subject). */
    @JvmStatic
    fun cropItems(target: String): List<String> = CROP_WORDS.filter { it.second.containsMatchIn(target) }.map { it.first }

    private fun mailWord(a: Action): String? = when (a) {
        Action.SCREENSHOT_CROP -> MailTask.REGION
        Action.SCREENSHOT_FULL -> MailTask.FULL
        Action.WHATSAPP_SEND_PICTURE -> MailTask.WHATSAPP
        Action.KEEP_NOTE -> MailTask.KEEP_NOTE
        else -> null
    }

    /** The mail's values in [s], or null when [s] writes no mail. */
    @JvmStatic
    fun mailFacts(s: Split): MailFacts? {
        val compose = s.steps.firstOrNull { it.action == Action.COMPOSE_MAIL } ?: return null
        val o = if (topo(s) != null) ordered(s) else s.steps
        val before = o.mapNotNull { mailWord(it.action) }.distinct()
        val shotOf = s.steps.filter { it.action in PICTURE_USERS }.mapNotNull { st ->
            val ref = s.step(st.fields.pictureRef) ?: return@mapNotNull null
            val share = mailWord(st.action) ?: return@mapNotNull null
            mailWord(ref.action)?.let { share to it }
        }.toMap()
        val crop = s.steps.firstOrNull { it.action == Action.SCREENSHOT_CROP }
        val send = s.steps.firstOrNull { it.action == Action.SEND_MAIL }
        val shareIds = s.steps.filter { it.action in PICTURE_USERS }.map { it.id }.toSet()
        val sharesFirst = send != null && o.indexOf(send).let { i -> o.take(i).any { it.id in shareIds } }
        val route = route(s)
        val ownOrder = if (route != Route.MAIL) null else
            LeaveOrder.order(LeaveOrder.mailSteps(before), fixed = sharesFirst)
        return MailFacts(
            to = compose.fields.to.trim(),
            subject = compose.fields.subject.trim(),
            body = compose.fields.body.trim(),
            before = before,
            shotOf = shotOf,
            contact = s.steps.firstOrNull { it.action == Action.WHATSAPP_SEND_PICTURE }?.fields?.contact?.trim()?.takeIf { it.isNotEmpty() },
            keepTitle = s.steps.firstOrNull { it.action == Action.KEEP_NOTE }?.fields?.title?.trim()?.takeIf { it.isNotEmpty() },
            cropItems = crop?.let { cropItems(it.fields.cropTarget) }.orEmpty(),
            wantsSend = send != null,
            sharesFirst = sharesFirst,
            ownOrder = ownOrder,
            attach = GalleryPick.parseWant(compose.fields.attach),
        )
    }

    // ------------------------------------------------------------------ the split in use, by task

    private val active = java.util.Collections.synchronizedMap(object : LinkedHashMap<String, Pair<Split, MailFacts?>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Split, MailFacts?>>?): Boolean = size > 16
    })

    /** r34: [s] is the validated split of [task] for this run: MailTask reads the mail's values from it. */
    @JvmStatic
    fun activate(task: String, s: Split) {
        active[task.trim()] = s to mailFacts(s)
    }

    /** The run of [task] ended: MailTask goes back to the task's words. */
    @JvmStatic
    fun release(task: String?) {
        if (task != null) active.remove(task.trim())
    }

    /** The active split of [task], or null. */
    @JvmStatic
    fun of(task: String?): Split? = task?.let { active[it.trim()]?.first }

    /** The active split's mail values for [task], or null (no split, or no mail in it). */
    @JvmStatic
    fun mailOf(task: String?): MailFacts? = task?.let { active[it.trim()]?.second }

    // ------------------------------------------------------------------ r35: fields the user didn't give

    /** r35: the required fields [s] leaves empty (the mail's address, subject, words; an empty note's title), one question each. */
    @JvmStatic
    fun gaps(task: String, s: Split): List<Planner.Gap> = TaskGaps.split(task, s)

    /**
     * r35: [s] with the user's answer for [field] ("to", "subject", "body": the mail's step; "title": the first Keep note
     * without one), so Maya's own steps use it like a value the user typed. Unchanged for any other field.
     */
    @JvmStatic
    fun withAnswer(s: Split, field: String, value: String): Split {
        val v = value.trim()
        val target = when (field) {
            TaskGaps.TO, TaskGaps.SUBJECT, TaskGaps.BODY -> s.steps.firstOrNull { it.action == Action.COMPOSE_MAIL }
            TaskGaps.TITLE -> s.steps.firstOrNull { it.action == Action.KEEP_NOTE && it.fields.title.isBlank() }
            else -> null
        } ?: return s
        val f = target.fields
        val nf = when (field) {
            TaskGaps.TO -> f.copy(to = v)
            TaskGaps.SUBJECT -> f.copy(subject = v)
            TaskGaps.BODY -> f.copy(body = v)
            else -> f.copy(title = v)
        }
        return s.copy(steps = s.steps.map { if (it === target) it.copy(fields = nf) else it })
    }

    /** The plan line Maya shows: "1. … 2. …". */
    @JvmStatic
    fun planLine(s: Split): String = parts(s).mapIndexed { i, p -> "${i + 1}. " + p.todo.substringBeforeLast(" (") }.joinToString(" ")
}
