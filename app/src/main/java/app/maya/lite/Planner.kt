package app.maya.lite

import app.maya.web.ProductCards
import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, r19 (owner-approved planning step): before Maya's quick helper touches the phone, one request to the planner
 * model (the model the user picked for planning in Settings, else their main quick-helper model; never one they didn't
 * pick) reads the request and the recent chat and answers with a plan as JSON: the kind of job, what it is about
 * (product, contact, app, stores), the gaps (anything unclear that changes the result), the ordered steps and what
 * "done" looks like. Maya asks the user about the gaps first ([Clarify]), the step model follows the plan, and before
 * the final answer Maya checks the results against it ([PlanCheck]). Pure, for JVM tests.
 */
object Planner {
    enum class Job(val words: String) {
        SHOPPING("price research"),
        MESSAGING("messaging"),
        CALL("a call"),
        APP_TASK("an app task"),
        SETTINGS("settings"),
        CODING("coding"),
        QUESTION("a question"),
        /** MA-5: build or change a widget or mini app (the user's model writes it; Maya runs it). */
        MINI_APP("a mini app"),
        OTHER("a phone task"),
    }

    /** One gap: [kind] "variant" (which model), "storage", "contact", "app" or "other"; the question and its options. */
    data class Gap(val kind: String, val question: String, val options: List<String>)

    data class Plan(
        val job: Job,
        val product: String = "",
        val contact: String = "",
        val app: String = "",
        val stores: List<String> = emptyList(),
        val gaps: List<Gap> = emptyList(),
        val steps: List<String> = emptyList(),
        val done: String = "",
    )

    /** At most this many questions before Maya goes. */
    const val MAX_QUESTIONS = 2

    /** Options on one question at most. */
    const val MAX_OPTIONS = 4

    const val MAX_STEPS = 6

    val SYSTEM = """
You plan a task for Maya, an assistant that works the user's Android phone (apps, a built-in browser, calls, SMS,
WhatsApp). Read the task (and the chat before it) and answer with ONE JSON object only, no other words:
{"job":"shopping|messaging|call|app|settings|coding|miniapp|question|other",
 "entities":{"product":"","contact":"","app":"","stores":[]},
 "gaps":[{"kind":"variant|storage|contact|app|other","question":"","options":[]}],
 "plan":{"steps":["",""],"done":""}}
Rules:
- job: shopping for price research or buying research; messaging for SMS/WhatsApp/sending something; call; app for
  using an app; settings for phone settings; coding for code; question when it is only a question; miniapp when the
  user asks to build or change a widget, a home-screen widget, a mini app or a tracker (Maya has their model write it
  as a small web app it runs itself; no gaps for it).
- gaps: only what is unclear AND changes the result. None when the task is already exact. At most 2.
  For a product whose line has several models or storage sizes with different prices (for example "iPhone 17" can
  mean iPhone 17, iPhone 17 Pro, iPhone 17 Pro Max), and the task doesn't say which: a "variant" gap ("Which iPhone
  17?") and, if the size isn't named, a "storage" gap. Options short (at most 4); Maya replaces product options with
  the ones the store's page lists.
- stores for shopping: the stores the task names; else Amazon, Flipkart, Croma, Reliance Digital (and Apple Store for
  an Apple product).
- steps: name Maya's own steps where they fit: open_app, compose_mail (a new mail in Gmail, fields filled in),
  screenshot_region (a screenshot of only some items, saved under a name), send_screenshot (a saved picture, by its
  name, on WhatsApp), keep_note (a Google Keep note with a title and a saved picture), send_mail (Send in Gmail),
  whatsapp, send_sms, call, search_store. Keep the task's order: what it says to do "before sending" comes before
  send_mail, and send_mail is the last step.
- steps: at most 6 short steps in order. done: one line saying what must be true when the task is finished (for
  example "every store searched, one row each with the exact or closest listing, price, link and picture; the report
  sent to the contact").
""".trim()

    /** The planner's request: its rules, then the chat before (short) and the task (as "Task: …", so it is masked as the step model's). */
    @JvmStatic
    fun messages(task: String, earlier: String): List<Pair<String, String>> {
        val e = earlier.trim()
        return listOf("system" to SYSTEM, "user" to (if (e.isEmpty()) "" else "Earlier in this chat:\n" + e.takeLast(1200) + "\n\n") +
            "Task: " + task.trim())
    }

    /** The job a word means ("price research", "SMS", "app task"…). */
    @JvmStatic
    fun jobOf(s: String?): Job {
        val t = s?.trim()?.lowercase().orEmpty()
        return when {
            t.isEmpty() -> Job.OTHER
            // MA-5 (before coding's "build"): a widget, a mini app or a tracker
            Regex("mini.?app|widget|tracker").containsMatchIn(t) -> Job.MINI_APP
            Regex("shop|price|buy|compar|product").containsMatchIn(t) -> Job.SHOPPING
            Regex("messag|sms|whatsapp|text|send|share|e-?mail|\\bmail|gmail").containsMatchIn(t) -> Job.MESSAGING
            Regex("\\bcall|dial|phone call").containsMatchIn(t) -> Job.CALL
            Regex("setting").containsMatchIn(t) -> Job.SETTINGS
            Regex("cod|program|script|build").containsMatchIn(t) -> Job.CODING
            Regex("question|answer|info|explain").containsMatchIn(t) -> Job.QUESTION
            Regex("\\bapp").containsMatchIn(t) -> Job.APP_TASK
            else -> Job.OTHER
        }
    }

    private val KINDS = setOf("variant", "storage", "contact", "app", "other")

    private fun kindOf(s: String?): String {
        val t = s?.trim()?.lowercase().orEmpty()
        return when {
            t in KINDS -> t
            Regex("model|variant|version|which product").containsMatchIn(t) -> "variant"
            Regex("storage|size|capacity|memory|gb|tb").containsMatchIn(t) -> "storage"
            Regex("contact|person|who|recipient").containsMatchIn(t) -> "contact"
            Regex("\\bapp").containsMatchIn(t) -> "app"
            else -> "other"
        }
    }

    private fun strings(a: JSONArray?, max: Int, cut: Int = 80): List<String> {
        if (a == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until a.length()) {
            val v = a.opt(i)
            val s = (if (v is JSONObject) v.optString("name", v.optString("label", v.optString("text"))) else v?.toString()).orEmpty()
                .trim().take(cut)
            if (s.isNotEmpty() && s != "null" && out.none { it.equals(s, ignoreCase = true) }) out += s
            if (out.size >= max) break
        }
        return out
    }

    /**
     * The JSON object in a model's answer, or null. AG-1, phone test 22: read leniently ([PlanJson]: fenced or not,
     * words around it, single quotes, trailing commas, a tool-call wrapper such as DeepSeek's DSML).
     */
    @JvmStatic
    fun jsonIn(answer: String?): JSONObject? = PlanJson.read(answer)

    /** The planner's answer read; null when it holds no plan Maya can use. */
    @JvmStatic
    fun parse(answer: String?): Plan? {
        val o = jsonIn(answer) ?: return null
        if (!o.has("job") && !o.has("plan") && !o.has("gaps") && !o.has("entities")) return null
        val ent = o.optJSONObject("entities") ?: JSONObject()
        fun entity(name: String): String = (ent.optString(name).ifBlank { o.optString(name) }).trim().take(100).takeIf { it != "null" }.orEmpty()
        val planObj = o.optJSONObject("plan")
        val steps = strings(planObj?.optJSONArray("steps") ?: o.optJSONArray("plan") ?: o.optJSONArray("steps"), MAX_STEPS, 120)
        val stores = strings(ent.optJSONArray("stores") ?: planObj?.optJSONArray("stores") ?: o.optJSONArray("stores"), 8, 40)
        val done = (planObj?.optString("done").orEmpty().ifBlank { o.optString("done") }).trim().take(240).takeIf { it != "null" }.orEmpty()
        val gaps = mutableListOf<Gap>()
        val ga = o.optJSONArray("gaps")
        for (i in 0 until (ga?.length() ?: 0)) {
            val g = ga!!.optJSONObject(i) ?: continue
            val q = g.optString("question").trim().take(120)
            if (q.isEmpty() || q == "null") continue
            gaps += Gap(kindOf(g.optString("kind")), q, strings(g.optJSONArray("options"), MAX_OPTIONS, 40))
        }
        return Plan(jobOf(o.optString("job")), entity("product"), entity("contact"), entity("app"), stores, gaps.take(MAX_QUESTIONS + 1), steps, done)
    }

    /**
     * AG-1, phone test 22: the second try when the first answer couldn't be read: the same task, with the rules said
     * once more as "JSON only" (no fence, no tool call, no words around it).
     */
    const val STRICT = "Your answer must be ONE JSON object and nothing else: start with { and end with }. No markdown, " +
        "no code fence, no tool call, no words before or after it. Use double quotes and no trailing commas."

    @JvmStatic
    fun strictMessages(task: String, earlier: String): List<Pair<String, String>> {
        val m = messages(task, earlier)
        return listOf("system" to (SYSTEM + "\n" + STRICT), m[1].first to (m[1].second + "\n\n" + STRICT))
    }

    /**
     * AG-1, phone test 22: the plan Maya makes itself when the planner's answers couldn't be read (or the planner
     * failed): the job from the task's words; for shopping the product, the contact and the stores from the task, and
     * where the product is a known line (iPhone, Galaxy S, Pixel, MacBook) without its exact model or storage, the
     * same questions the planner would ask ([productGaps]), so an unclear product is never searched as it is.
     */
    @JvmStatic
    fun fallback(task: String): Plan {
        val t = task.trim()
        val mail = MailTask.steps(t)
        val job = when {
            // MA-5: a widget or mini app to build (or one to change)
            app.maya.miniapp.MiniAppIntent.applies(t) -> Job.MINI_APP
            mail.isNotEmpty() -> Job.MESSAGING
            PriceTable.wanted(t) || StoreResearch.leading(t) || Regex("(?i)\\b(price|prices|cost|cheapest|buy)\\b").containsMatchIn(t) -> Job.SHOPPING
            else -> jobOf(t)
        }
        if (job != Job.SHOPPING) return ordered(Plan(job, contact = StoreResearch.contact(t).orEmpty()), t)
        val product = StoreResearch.query(t)
        val keys = StoreResearch.stores(t).ifEmpty {
            listOf("amazon", "flipkart", "croma", "reliance") + if (Regex("(?i)\\b(iphone|ipad|mac ?book|imac|airpods|apple)\\b").containsMatchIn(t)) listOf("apple") else emptyList()
        }
        val contact = StoreResearch.contact(t).orEmpty()
        val steps = mutableListOf("search_store each store for the product", "add_row for each store (price, link, picture)")
        if (contact.isNotEmpty()) steps += "send the report to $contact"
        return Plan(
            job = Job.SHOPPING,
            product = product,
            contact = contact,
            stores = keys.map { PriceTable.display(it) },
            gaps = productGaps(product, t),
            steps = steps,
            done = "every store searched, one row each with the exact or closest listing, price, link and picture" +
                if (contact.isNotEmpty()) "; the report sent to $contact" else "",
        )
    }

    /**
     * AG-1, phone test 22: a shopping plan with the product questions it lacks: the planner made a plan with no
     * question although the product is a known line without its exact model and storage. Other plans as they are.
     */
    @JvmStatic
    fun withProductGaps(plan0: Plan, task: String): Plan {
        if (plan0.job != Job.SHOPPING) return plan0
        val plan = ownProduct(plan0, task)
        if (plan.gaps.any { it.kind == "variant" || it.kind == "storage" }) return plan
        val gaps = productGaps(plan.product.ifBlank { StoreResearch.query(task) }, task)
        if (gaps.isEmpty()) return plan
        return plan.copy(gaps = (gaps + plan.gaps).take(MAX_QUESTIONS + 1))
    }

    /**
     * AG-1, phone test 23: the planner's product when it guessed more than the request says ("iPhone 17 Pro 256GB" for
     * "iPhone 17": a model or a storage the user never named) is the request's own product, so the questions are asked
     * and nothing is searched on a guess.
     */
    @JvmStatic
    fun ownProduct(plan: Plan, task: String): Plan {
        val own = StoreResearch.query(task)
        if (own.isBlank() || plan.product.isBlank()) return plan
        val ownModel = VariantMatch.phoneModel(own) ?: return plan
        val guessedSize = Clarify.namesSize(plan.product) && !Clarify.namesSize(task)
        val guessedModel = VariantMatch.phoneModel(plan.product)?.let { !it.equals(ownModel, ignoreCase = true) } ?: false
        return if (guessedSize || guessedModel) plan.copy(product = own) else plan
    }

    private val BASE = Regex("(?i)\\b(base|standard|regular|vanilla|non-?pro)\\b")

    private val TIER = Regex("(?i)\\b(pro|max|plus|mini|ultra|fe|edge|xl|fold|flip|air|se)\\b|\\+|\\d[ae]\\b")

    /**
     * AG-1, phone test 22: the questions for a product of a known line, from the line's usual lineup (Maya replaces
     * the options with the ones the brand's page lists when it reads it): which model, when the product names the
     * line without its model ("iPhone 17": 17, Air, 17 Pro, 17 Pro Max), and which storage, when the task names no
     * size. None for a product Maya knows no line for, or an exact one ("iPhone 17 Pro Max 256GB").
     */
    @JvmStatic
    fun productGaps(product: String, task: String = product): List<Gap> {
        val p = product.trim()
        if (p.isEmpty()) return emptyList()
        val sized = Clarify.namesSize(p) || Clarify.namesSize(task)
        val model = VariantMatch.phoneModel(p)
        val out = mutableListOf<Gap>()
        if (model != null) {
            val n = Regex("\\d+").find(model)?.value?.toIntOrNull()
            val tiered = TIER.containsMatchIn(model.substringAfter(' '))
            // (a size named with the line alone, "iPhone 17 256GB", or "base model": that line's own model)
            val lineup: List<String> = when {
                tiered || n == null || sized || BASE.containsMatchIn(task) -> emptyList()
                model.startsWith("iPhone") -> (n ?: 0).let { k ->
                    listOf("iPhone $k") + (if (k == 17) listOf("iPhone Air") else emptyList()) +
                        (if (k in 14..16) listOf("iPhone $k Plus") else emptyList()) + listOf("iPhone $k Pro", "iPhone $k Pro Max")
                }
                Regex("^Galaxy S\\d").containsMatchIn(model) -> listOf(model, "$model+", "$model Ultra")
                model.startsWith("Pixel") -> listOf(model, "$model Pro", "$model Pro XL")
                else -> emptyList()
            }
            if (lineup.size >= 2) out += Gap("variant", "Which $model?", lineup.take(MAX_OPTIONS))
            if (!sized) {
                val sizes = if (model.startsWith("iPhone") && (n ?: 0) >= 17) listOf("256 GB", "512 GB", "1 TB") else listOf("128 GB", "256 GB", "512 GB")
                // (a known line whose models come in several sizes)
                out += Gap("storage", "Which storage?", sizes)
            }
            return out
        }
        if (Regex("(?i)\\bmac ?book\\b").containsMatchIn(p)) {
            if (!Regex("(?i)\\bmac ?book\\s*(air|pro)\\b").containsMatchIn(p)) out += Gap("variant", "Which MacBook?", listOf("MacBook Air", "MacBook Pro"))
            if (!sized) out += Gap("storage", "Which storage?", listOf("256 GB", "512 GB", "1 TB"))
        }
        return out
    }

    /**
     * AG-1, phone test 21: the plan as Maya follows it. For a mail task the steps are Maya's own, in the task's order
     * ([MailTask.steps]: the mail opened, the steps the task puts before sending, Send last), whatever order the
     * planner wrote; the job is messaging. Other plans stay as the planner made them.
     */
    @JvmStatic
    fun ordered(plan: Plan, task: String): Plan {
        val mail = MailTask.steps(task)
        if (mail.isEmpty()) return plan
        return plan.copy(
            job = if (plan.job == Job.CODING || plan.job == Job.SHOPPING) Job.MESSAGING else plan.job,
            steps = mail.take(MAX_STEPS),
            // (a mail task has nothing to ask about a product or its storage)
            gaps = plan.gaps.filter { it.kind != "variant" && it.kind != "storage" },
            done = plan.done.ifBlank { "the steps before sending done in order, then the mail sent from Gmail" },
        )
    }

    /** The run's step that says which model planned and what: "Planned with vendor/model: price research (4 steps)…". */
    @JvmStatic
    fun stepLine(plan: Plan, model: String): String {
        val what = plan.product.ifBlank { plan.contact.ifBlank { plan.app } }
        val head = "Planned with " + model.ifBlank { "your model" } + ": " + plan.job.words + (if (what.isEmpty()) "" else " ($what)")
        val steps = plan.steps.take(MAX_STEPS).mapIndexed { i, s -> "${i + 1}. $s" }
        return if (steps.isEmpty()) "$head." else head + ". " + steps.joinToString(" ")
    }

    /**
     * The plan as the step model reads it, first in its notes (short: the notes are cut at LitePrompt.NOTES_CHARS):
     * the steps, the user's answers, the exact search, and what done means.
     */
    @JvmStatic
    fun block(plan: Plan, chosen: List<Pair<String, String>>, query: String): String {
        val b = StringBuilder("Maya's plan (follow it):")
        plan.steps.take(MAX_STEPS).forEachIndexed { i, s -> b.append(' ').append(i + 1).append(". ").append(LitePrompt.cut(s, 90)) }
        if (chosen.isNotEmpty()) b.append("\nThe user's answers: ").append(chosen.joinToString("; ") { "${it.first} → ${it.second}" }).append('.')
        if (plan.job == Job.SHOPPING && query.isNotBlank()) b.append("\nSearch each store for exactly: \"").append(query)
            .append("\" (search_store). A store without it: add_row \"not found\" and go on; no scrolling around.")
        if (plan.done.isNotBlank()) b.append("\nDone means: ").append(LitePrompt.cut(plan.done, 160))
        return LitePrompt.cut(b.toString(), 700)
    }
}

/**
 * AG-1, r19: the questions before any browsing. For a product, the options are the real ones: the model names and
 * storage sizes read from a store's search page for the product ([cards]), not the planner's guesses (those are used
 * only when the page gave none). At most [Planner.MAX_QUESTIONS]; none when the plan has no gaps (an exact request).
 * [next] gives the question to ask, [answer] takes the user's pick (null: no answer, go on as asked). Pure.
 */
class Clarify @JvmOverloads constructor(
    private val plan: Planner.Plan,
    private val task: String,
    private val cards: List<ProductCards.Card> = emptyList(),
    /** AG-1, phone test 20: the line's models the brand's lineup page and the stores' search titles name (Lineup.models). */
    private val lineup: List<String> = emptyList(),
    /** AG-1, phone test 20: the storage sizes a silent look at the picked model's page lists ("256 GB"…), or none. */
    private val sizesFor: (String) -> List<String> = { emptyList() },
) {
    /** [asked]: the question the answer is recorded under (the first one, when the user is asked to type it). */
    data class Question(val kind: String, val text: String, val options: List<String>, val asked: String = text)

    private val product = plan.product.ifBlank { StoreResearch.query(task) }
    private val todo = ArrayDeque<Planner.Gap>()
    private var asked = 0
    private var pending: Question? = null

    /** What the user chose: (the question, the answer). */
    val chosen = mutableListOf<Pair<String, String>>()

    /** The model and storage picked (by the user, or the only one the page lists). */
    var model: String? = null
        private set
    var storage: String? = null
        private set

    init {
        val gaps = plan.gaps
        val pg = gaps.firstOrNull { it.kind == "variant" }
        val sg = gaps.firstOrNull { it.kind == "storage" }
        if (plan.job == Planner.Job.SHOPPING && (pg != null || sg != null)) {
            // the model first, then its storage (asked whenever the model was unclear and the size isn't named)
            if (pg != null) todo += pg else model = VariantMatch.phoneModel(product)
            if (!namesSize(task)) todo += sg ?: Planner.Gap("storage", "", emptyList())
        }
        gaps.filter { it.kind != "variant" && it.kind != "storage" }.forEach { todo += it }
    }

    /** The next question, or null when Maya goes (every gap settled, or two asked already). */
    fun next(): Question? {
        pending?.let { return it }
        while (todo.isNotEmpty()) {
            val g = todo.removeFirst()
            val q = when (g.kind) {
                "variant" -> variantQuestion(g)
                "storage" -> storageQuestion(g)
                // (Maya's question card takes 2 to 4 buttons; the user can always type their own answer)
                else -> if (g.question.isBlank() || g.options.size < 2) null else Question(g.kind, g.question, g.options.take(Planner.MAX_OPTIONS))
            } ?: continue
            if (asked >= Planner.MAX_QUESTIONS) return null
            asked++
            pending = q
            return q
        }
        return null
    }

    /** The user's answer to the question [next] gave ([text]: the option or their own words; null: no answer). */
    fun answer(text: String?) {
        val q = pending ?: return
        pending = null
        val a = text?.trim()?.takeIf { it.isNotEmpty() } ?: return
        // AG-1, phone test 20: "Other (type it)": the same question again, for the user's own words (not a new question)
        if (isOther(a) && (q.kind == "variant" || q.kind == "storage")) {
            val rest = q.options.filterNot { isOther(it) }
            pending = Question(q.kind, "Type the " + (if (q.kind == "variant") product.ifBlank { "model" } else "storage") +
                " you want in the chat box.", if (rest.size >= 2) rest else q.options, q.asked)
            return
        }
        val typed = when (q.kind) {
            "variant" -> typedModel(a, product)
            "storage" -> typedSize(a)
            else -> a
        }
        val picked = q.options.firstOrNull { it.equals(a, ignoreCase = true) || it.equals(typed, ignoreCase = true) } ?: typed
        chosen += q.asked to picked
        when (q.kind) {
            "variant" -> model = picked
            "storage" -> storage = picked
        }
    }

    private fun variantQuestion(g: Planner.Gap): Question? {
        // AG-1, phone test 21: the brand's lineup page's models of the named line when it names two or more (iPhone 17:
        // 17e if listed, 17, Air, 17 Pro, 17 Pro Max); else the store pages' models and the lineup's, merged and deduped
        val brand = lineup.filter { app.maya.web.Lineup.sameLine(it, product) }
        val real = if (brand.size >= 2) brand.distinctBy { VariantMatch.phoneModel(it)?.lowercase() ?: it.lowercase() }
            .withIndex().sortedWith(compareBy<IndexedValue<String>>({ app.maya.web.Lineup.tierRank(it.value) }, { it.index })).map { it.value }
        else merged(cards, lineup, product)
        // (the pages' own names; else the planner's options the page shows; else the planner's, when the pages had none)
        val shown = onPage(g.options, cards)
        val options = when {
            real.isNotEmpty() -> real
            shown.size >= 2 -> shown
            else -> g.options
        }.take(MODEL_OPTIONS)
        if (options.size == 1) model = options[0]
        if (options.size < 2) return null
        val text = g.question.ifBlank { "Which ${product.ifBlank { "model" }}?" }
        return Question("variant", text, options + OTHER)
    }

    private fun storageQuestion(g: Planner.Gap): Question? {
        val real = storages(cards, model).ifEmpty { model?.let { m -> sizesFor(m) }.orEmpty() }
        // AG-1, phone test 23 (Maya asked which iPhone 17 but never which storage, and searched for 256 GB: the pages
        // read before it listed one size, or none, and the question was dropped): the sizes the model is sold in when
        // the pages list fewer than two, so the question is always asked; only a model sold in one size isn't asked
        val options = VariantOptions.pick(real, VariantOptions.storages(model ?: product), g.options).take(MODEL_OPTIONS)
        if (options.size == 1) storage = options[0]
        if (options.size < 2) return null
        val text = g.question.ifBlank { "Which storage?" }.let { if (it.equals("Which storage?", true) && model != null) "Which storage for the $model?" else it }
        return Question("storage", text, options + OTHER)
    }

    /** What to search the stores for now: the picked model (else the product), and the size as shops write it. */
    fun query(base: String): String {
        val m = model ?: base.ifBlank { product }
        // (the size picked, else the one the request named)
        val s = storage?.let { sizeWords(it) } ?: sizeWords(base) ?: sizeWords(task)
        if (s == null || namesSize(m)) return m.trim()
        return (m.trim() + " " + s).trim()
    }

    companion object {
        /** AG-1, phone test 20: the option for the user's own words, on every model and storage question. */
        const val OTHER = "Other (type it)"

        /** Models (or sizes) on one question at most, besides [OTHER] (the card takes six buttons). */
        const val MODEL_OPTIONS = 5

        @JvmStatic
        fun isOther(s: String?): Boolean = s?.trim()?.let { it.equals(OTHER, true) || Regex("(?i)^other\\b").containsMatchIn(it) } ?: false

        /**
         * AG-1, phone test 20 (the user typed "17 Pro" and every store was searched for "17 Pro 256GB", Apple's buy page
         * never found): a typed model read against the product's line: "17 pro" → "iPhone 17 Pro", "pro max" →
         * "iPhone 17 Pro Max", "s25 ultra" → "Galaxy S25 Ultra"; the words as typed when they name no model.
         */
        @JvmStatic
        fun typedModel(typed: String, product: String): String {
            val t = typed.trim()
            VariantMatch.phoneModel(t)?.let { return it }
            val want = VariantMatch.phoneModel(product) ?: return t
            val family = want.substringBefore(' ')
            VariantMatch.phoneModel("$family $t")?.let { return it }
            // (a tier alone: "pro max", "ultra")
            if (Regex("(?i)^(pro\\s*max|pro\\s*xl|pro|plus|max|mini|ultra|fe|edge|xl|fold)$").matches(t)) VariantMatch.phoneModel("$want $t")?.let { return it }
            return t
        }

        /** A typed size: "256" → "256 GB", "1tb" → "1 TB"; the words as typed otherwise. */
        @JvmStatic
        fun typedSize(typed: String): String {
            val t = typed.trim()
            SIZE.find(t)?.let { return it.groupValues[1] + " " + it.groupValues[2].uppercase() }
            val n = Regex("^(\\d{1,4})$").find(t)?.groupValues?.get(1)?.toIntOrNull() ?: return t
            return if (n in 1..4) "$n TB" else "$n GB"
        }

        /**
         * AG-1, phone test 20: the store cards' models ([models], with their prices) and the lineup page's [lineup]
         * (same line only), deduped. By price when every one has a price (cheapest first); else by the line's order
         * (e, base, Air, Pro, Pro Max), so a model with no price on the pages still shows.
         */
        @JvmStatic
        fun merged(cards: List<ProductCards.Card>, lineup: List<String>, product: String): List<String> {
            val priced = models(cards, product)
            val want = VariantMatch.phoneModel(product)
            val family = want?.substringBefore(' ')?.lowercase()
            val number = want?.let { Regex("\\d+").find(it)?.value }
            val out = LinkedHashMap<String, String>()
            for (m in priced) out.putIfAbsent(m.lowercase(), m)
            for (raw in lineup) {
                val m = VariantMatch.phoneModel(raw) ?: continue
                if (family != null && m.substringBefore(' ').lowercase() != family) continue
                val n = Regex("\\d+").find(m)?.value
                if (n != null && number != null && n != number) continue
                if (want != null && !app.maya.web.Lineup.sameLine(m, want)) continue
                out.putIfAbsent(m.lowercase(), m)
            }
            val all = out.values.toList()
            if (all.size == priced.size) return all
            val price = HashMap<String, Long>()
            for (c in cards) {
                val m = VariantMatch.phoneModel(c.title)?.lowercase() ?: continue
                price[m] = minOf(price[m] ?: Long.MAX_VALUE, amount(c))
            }
            return all.withIndex().sortedWith(compareBy<IndexedValue<String>>({ app.maya.web.Lineup.tierRank(it.value) }, { price[it.value.lowercase()] ?: Long.MAX_VALUE }, { it.index }))
                .map { it.value }
        }

        private val SIZE = Regex("""(?i)\b(\d{1,4})\s?(GB|TB)\b""")

        /** Does the text name a size ("256GB", "1 TB")? */
        @JvmStatic
        fun namesSize(text: String): Boolean = SIZE.containsMatchIn(text)

        /** "256 GB" → "256GB" (as the shops write it). */
        @JvmStatic
        fun sizeWords(s: String): String? = SIZE.find(s)?.let { it.groupValues[1] + it.groupValues[2].uppercase() }

        private fun amount(c: ProductCards.Card): Long = PriceText.digits(c.price)?.toLongOrNull() ?: Long.MAX_VALUE

        /**
         * The phone models a store's page lists for [product] ("iPhone 17" → iPhone 17, iPhone Air, iPhone 17 Pro,
         * iPhone 17 Pro Max): the ones of the same line (same number, or a line without one, such as "Air"), never an
         * accessory or another generation; cheapest first.
         */
        @JvmStatic
        fun models(cards: List<ProductCards.Card>, product: String): List<String> {
            val want = VariantMatch.phoneModel(product) ?: return emptyList()
            val family = want.substringBefore(' ').lowercase()
            val number = Regex("\\d+").find(want)?.value
            val best = LinkedHashMap<String, Long>()
            val names = HashMap<String, String>()
            for (c in cards) {
                if (VariantMatch.parse(c.title).accessory) continue
                val m = VariantMatch.phoneModel(c.title) ?: continue
                if (m.substringBefore(' ').lowercase() != family) continue
                val n = Regex("\\d+").find(m)?.value
                if (n != null && number != null && n != number) continue
                // AG-1, phone test 21: never an older line without a number (iPhone SE) for a numbered product
                if (!app.maya.web.Lineup.sameLine(m, want)) continue
                val k = m.lowercase()
                names.putIfAbsent(k, m)
                best[k] = minOf(best[k] ?: Long.MAX_VALUE, amount(c))
            }
            return best.entries.toList().sortedBy { it.value }.map { names.getValue(it.key) } // (stable: page order for ties)
        }

        /** The storage sizes the page lists ("256 GB", "512 GB", "1 TB"), for [model] when one was picked; smallest first. */
        @JvmStatic
        fun storages(cards: List<ProductCards.Card>, model: String?): List<String> {
            val sizes = sortedSetOf<Int>()
            for (c in cards) {
                val s = VariantMatch.parse(c.title)
                if (s.accessory) continue
                if (model != null && !matches(c.title, s, model)) continue
                s.storageGb?.let { sizes += it }
            }
            return sizes.map { if (it >= 1024 && it % 1024 == 0) "${it / 1024} TB" else "$it GB" }
        }

        private fun matches(title: String, s: VariantMatch.Spec, model: String): Boolean {
            val want = VariantMatch.phoneModel(model)
            if (want != null) return s.model.equals(want, ignoreCase = true)
            return wordsIn(model, title)
        }

        private fun wordsIn(option: String, title: String): Boolean {
            val t = title.lowercase().replace(Regex("[^a-z0-9]+"), " ")
            val words = option.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 2 || it.any(Char::isDigit) }
            return words.isNotEmpty() && words.all { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(t) }
        }

        /** The planner's options that the page shows (every word of the option in one product's name). */
        @JvmStatic
        fun onPage(options: List<String>, cards: List<ProductCards.Card>): List<String> =
            options.filter { o -> cards.any { wordsIn(o, it.title) } }

        /** The user's pick from the ask tool's answer ("ANSWER: “iPhone 17 Pro”", typed words too), or null for none. */
        @JvmStatic
        fun answerOf(result: String?): String? {
            val t = result?.trim().orEmpty()
            if (!t.startsWith("ANSWER", ignoreCase = true)) return null
            val quoted = Regex("[\u201c\"](.*?)[\u201d\"]").find(t)?.groupValues?.get(1)
            return (quoted ?: t.substringAfter(':').substringBefore("\n")).trim().trim('"', '\u201c', '\u201d', '.').trim().takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * AG-1, r19: before the final answer, the results against the plan's "done": every planned store tried, each row
 * labelled (exact or closest) with its link and page picture, and the send confirmed when the task asks for one; a
 * message or call that was asked for actually went. Each gap is said in plain words (UX-8); none when all is done. Pure.
 */
object PlanCheck {
    data class Facts(
        /** The stores planned, as place keys ("amazon", "reliance"). */
        val stores: List<String> = emptyList(),
        val rows: List<PriceTable.Row> = emptyList(),
        /** Stores (place keys) whose product page picture was saved. */
        val pictures: Set<String> = emptySet(),
        val sendWanted: Boolean = false,
        val sent: Boolean = false,
        val callWanted: Boolean = false,
        val called: Boolean = false,
        val contact: String = "",
    )

    @JvmStatic
    fun gaps(plan: Planner.Plan, f: Facts): List<String> {
        val out = mutableListOf<String>()
        if (plan.job == Planner.Job.SHOPPING) {
            for (k in f.stores) {
                val s = PriceTable.display(k)
                val row = f.rows.firstOrNull { StoreResearch.keyOf(it.store) == k || LiteScreen.norm(it.store) == LiteScreen.norm(s) }
                when {
                    row == null || row.note == LiteAgent.NOT_CHECKED -> out += "$s wasn't checked"
                    row.found && row.link.isBlank() -> out += "$s has no link"
                    row.found && row.exact != true && row.closest.isBlank() && !row.starting -> out += "$s's listing isn't confirmed as the exact model"
                    row.found && k !in f.pictures -> out += "no page picture for $s"
                }
            }
        }
        if (f.sendWanted && !f.sent) out += if (f.contact.isNotBlank()) "nothing was sent to ${f.contact}" else "nothing was sent"
        if (f.callWanted && !f.called) out += "no call was made"
        return out
    }

    /** The answer's last line: "Checked against the plan: …" with the gaps; "" when nothing is missing. */
    @JvmStatic
    fun line(gaps: List<String>): String = if (gaps.isEmpty()) "" else "Checked against the plan, not done: " + gaps.joinToString("; ") + "."
}

/**
 * AG-1, AP-1, phone test 21 (the planner's two questions, "Which iPhone 17?" and "Which storage?", were done within
 * about 20 seconds with no card in sight, and Maya searched for "iPhone 17 512 GB": both picks were the card's second
 * button, the one a stray tap at the top of the screen lands on, and the planner took any answer at once, and went on
 * "with the request as it is" on anything that wasn't one). What one try of a planner question came to, so Maya
 * only goes on with the user's own answer: [kind] reads the ask tool's result and how long it took. Pure.
 */
object PlanAsk {
    enum class Kind {
        /** The user picked an option or typed an answer. */
        ANSWER,

        /** An answer that came before anyone could have read the card: asked again. */
        TOO_FAST,

        /** The user pressed Skip on the card: Maya goes on with the request as it is, and says so. */
        SKIPPED,

        /** The user pressed Stop. */
        STOPPED,

        /** No answer in 10 minutes: the run ends politely. */
        CAPPED,

        /** Anything else (the card couldn't be shown, a refusal, an error): the run ends before any search. */
        NOT_SHOWN,
    }

    /** The shortest time in which a person can read a question card and tap an answer. */
    const val MIN_READ_MS = 1_500L

    /** Answers that came too fast that are asked again before the next one is taken. */
    const val MAX_FAST = 2

    @JvmStatic
    @JvmOverloads
    fun kind(result: String?, tookMs: Long, minReadMs: Long = MIN_READ_MS): Kind {
        val t = result?.trim().orEmpty()
        return when {
            t.startsWith(app.maya.run.RunStop.STOPPED) || t.startsWith("STOPPED") -> Kind.STOPPED
            t.startsWith(app.maya.approvals.ApprovalAlertState.CAP_PREFIX) -> Kind.CAPPED
            t.startsWith("NO ANSWER: the user closed the question") -> Kind.SKIPPED
            Clarify.answerOf(t) != null -> if (tookMs < minReadMs) Kind.TOO_FAST else Kind.ANSWER
            else -> Kind.NOT_SHOWN
        }
    }

    /** The research log's line for one try: "asked \"Which iPhone 17?\" (6 options): answer \"iPhone 17\" after 12 s". */
    @JvmStatic
    @JvmOverloads
    fun logLine(question: String, options: Int, result: String?, tookMs: Long, minReadMs: Long = MIN_READ_MS): String {
        val t = result?.trim().orEmpty()
        val what = when (kind(t, tookMs, minReadMs)) {
            Kind.ANSWER -> "answer \"" + Clarify.answerOf(t) + "\"" + (if (t.contains("typed by the user")) " (typed)" else "")
            Kind.TOO_FAST -> "answer \"" + Clarify.answerOf(t) + "\" too fast to be read, asked again"
            Kind.SKIPPED -> "skipped by the user"
            Kind.STOPPED -> "stopped"
            Kind.CAPPED -> "no answer in 10 minutes"
            Kind.NOT_SHOWN -> "not shown: " + t.take(120)
        }
        return "asked \"" + question.take(80) + "\" (" + options + " options): " + what + " after " + (tookMs / 100) / 10.0 + " s"
    }
}
