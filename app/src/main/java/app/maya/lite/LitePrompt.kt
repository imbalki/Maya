package app.maya.lite

import org.json.JSONObject

/**
 * AG-1, LM-3: the words Maya's own light helper sends a small model on this phone, and how its answers are read.
 * OpenCode's tools and instructions take about 11,000 tokens; this prompt takes a few hundred (under
 * [PROMPT_BUDGET] with the task), so a 1.7B model with an 8,192-token context has room for the screen.
 *
 * Phone test 9: one JSON object per reply in a plain action format ({"action":"tap_text","text":"7"}), read
 * leniently (the first object in the text). It needs no native tool calling, so it works the same on llama.cpp and
 * on LiteRT-LM (Gemma 4 E2B). The screen is read by Maya after every action and given to the model as a short list,
 * so item numbers always belong to the screen the model sees.
 */
object LitePrompt {
    /** The system prompt and the task together stay under this many tokens (spec: about 1,500). */
    const val PROMPT_BUDGET = 1500

    /** The screen list is cut to this many characters (about 450 tokens). */
    const val SCREEN_CHARS = 1800
    const val OLD_RESULT_CHARS = 200

    /** Steps kept in each request besides the task: the newest ones. */
    const val KEEP_STEPS = 6

    val SYSTEM = """
You are Maya's phone helper. You use an Android phone one step at a time to do the user's task.
Reply with ONE JSON object and nothing else. Actions:
{"action":"open_app","name":"Calculator"}
{"action":"tap_text","text":"7"} taps the item with this label
{"action":"tap","id":12} taps item 12 of the screen list
{"action":"type","text":"hello"} types into the text box
{"action":"back"}
{"action":"home"}
{"action":"scroll","direction":"down"}
{"action":"call","contact":"Asha"}
{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}
{"action":"done","answer":"short answer for the user"}
Rules:
- After each action you get the screen as a list. Use only ids or labels from the newest list.
- To text or call someone, use send_sms, whatsapp or call. Maya asks the user first.
- If a step fails, try another way. If it is not possible, use done and say why.
- If the task lacks who it goes to, an address or a number, use done and ask for it. Never look in Phone or Contacts.
- When the task is a question, find the answer on the screen, then use done with it.
- Finish in the app: press =, Send or Save so the app shows the result, then read it there.
""".trim()

    /**
     * AG-1: the same protocol for a capable online model (Maya's quick helper): one JSON action a reply, with a plan
     * it may keep in "plan" across steps, more of the screen, and the browser for when an app can't be used.
     */
    val SYSTEM_CLOUD = """
You are Maya, an assistant that uses the user's Android phone to do their task, one action at a time.
Reply with exactly ONE JSON object and nothing else. You may add "plan": a few words on the next steps, kept short.
Actions:
{"action":"open_app","name":"Amazon"}
{"action":"tap_text","text":"Search"} taps the item with this label (best)
{"action":"tap","id":12} taps item 12 of the newest list
{"action":"type","text":"16GB DDR4 laptop RAM","submit":true} types into the search or text box; submit presses Enter
{"action":"scroll","direction":"down"}
{"action":"find","text":"Wi-Fi"} scrolls until this text shows
{"action":"back"}
{"action":"home"}
{"action":"open_url","url":"https://www.flipkart.com/search?q=ram"}
{"action":"read_screen"}
{"action":"call","contact":"Asha"}
{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}
{"action":"ask_user","question":"Which email address should the mail go to?"} asks the user on Maya's question card and waits for the answer
{"action":"done","answer":"the answer for the user"}
Rules:
- After each action you get the screen (or the web page) as a list. Use only ids or labels from the newest list.
- If the task is missing something you need (who it goes to, an email address, a phone number, the words), use ask_user. Never look for it in Phone, Contacts, Gmail or other apps, and never act on what you find there.
- Work in the phone's apps first: open the app and search there before you answer from what you know.
- open_app opens any installed app by its name. If it isn't installed, Maya asks the user to install it or use its web version.
- To text or call someone, use send_sms, whatsapp or call. Maya asks the user before anything is sent.
- Never sign in, never type passwords or codes, never add to cart, buy or pay unless the task asks and the user approves.
- If an app can't be used, Maya offers the user its web version: carry on there with the same actions.
- If a step fails, try another way (tap_text with other words, scroll, back). If it can't be done, use done and say why.
- For a question or a comparison, gather what you need from the screen, then use done with a short answer.
  A comparison may be a small Markdown table (item, price, where).
- Finish the task inside the app: press the button that completes it (= in Calculator, Send, Save, Done, OK) so the app itself shows the result, then read the answer from the screen. Never work out the app's result yourself.
- Never open Termux or any other terminal app. Commands, code and files are the coding agent's work: use done and say so.
""".trim()

    // AG-1, PR-2 (phone test: slow steps after simple text): the quick helper's system prompt holds only the tool
    // groups the task needs. Apps and the screen always; messaging, calls, the browser and shopping on demand. The
    // parser still reads every action, so a step from a group left out still works.
    private const val CLOUD_HEAD = """You are Maya, an assistant that uses the user's Android phone to do their task, one action at a time.
Reply with exactly ONE JSON object and nothing else. You may add "notes": short running notes (what is done, what you
found, what is next). Maya keeps your newest notes for you across steps, so put found facts (store: item, price) there.
Actions:
{"action":"open_app","name":"Amazon"}
{"action":"tap_text","text":"Search"} taps the item with this label (best)
{"action":"tap","id":12} taps item 12 of the newest list
{"action":"type","text":"hello","submit":true} types into the search or text box; submit presses Enter
{"action":"scroll","direction":"down"}
{"action":"find","text":"Wi-Fi"} scrolls until this text shows
{"action":"back"}
{"action":"home"}
{"action":"read_screen"}"""
    private const val CLOUD_MESSAGING = """{"action":"send_sms","contact":"Asha","text":"On my way"}
{"action":"whatsapp","contact":"Asha","text":"On my way"}"""
    private const val CLOUD_CALLS = """{"action":"call","contact":"Asha"}"""
    private const val CLOUD_BROWSER = """{"action":"open_url","url":"https://www.flipkart.com/search?q=ram"}"""
    // AG-1, phone test 11: a screenshot, kept in the phone's Pictures, or sent on WhatsApp in one step
    private const val CLOUD_SCREENSHOT = """{"action":"screenshot"} saves a screenshot of the screen now in the phone's Pictures
{"action":"send_screenshot","contact":"Asha","text":"short note"} takes a screenshot of the screen now and sends it on WhatsApp
{"action":"send_screenshot","contact":"Asha","file":"my_picture"} sends a picture Maya saved before (its name), not a new screenshot"""
    // AG-1, phone test 21: a screenshot of only some items of the screen, saved under a name for later steps
    private const val CLOUD_REGION = """{"action":"screenshot_region","items":["To","Subject"],"name":"my_picture"} saves a screenshot of only these items' rows (labels from the newest list, or "ids":[3,5]) in Pictures/Maya under that name"""
    // AG-1, AP-1, phone test 21: a mail in Gmail: opened with its fields filled in, sent with Maya's own step
    private const val CLOUD_MAIL = """{"action":"compose_mail","to":"name@example.com","subject":"Hello","text":"the mail's words"} opens a new mail in Gmail with these filled in (nothing is sent)
{"action":"send_mail"} presses Send on that mail in Gmail (Maya asks the user first)"""
    // AG-1, phone test 21: a Google Keep note with a title and a picture Maya saved
    private const val CLOUD_KEEP = """{"action":"keep_note","title":"My note","file":"my_picture"} saves a note in Google Keep with this title and that saved picture (Maya checks it is in Keep)"""
    private const val RULE_REGION = """- A screenshot of only part of the screen: screenshot_region with the items' labels from the newest list (a mail's
  To line and Subject: "To" and "Subject"), named as the task says. Use that name ("file") in later steps; never take it again."""
    private const val RULE_MAIL = """- Mail: compose_mail first (the address exactly as the user typed it, the subject and the words from the task). Do the
  other steps the task puts before sending, in the task's order (Maya brings you back to the mail after them), then
  send_mail as the last step. Never type the mail into Gmail yourself and never tap Gmail's Send: use send_mail.
  Each step runs once: a step that worked (the picture sent, the note saved, the mail written) is never done again.
  Once the steps before sending are done, Maya presses Send itself; then use done."""
    // AG-1, phone test 14: Maya's own price table (prices checked on the page, links from the page) and its send
    private const val CLOUD_TABLE = """{"action":"search_store","store":"Flipkart"} opens the store's search for the product in Maya's browser; Maya reads the product cards and lists them above the page (P1, P2…: name, price, how it matches), best match first
{"action":"add_row","store":"Flipkart","pick":"P1"} adds that product from Maya's list (its name, price and link come from the page)
{"action":"add_row","store":"Amazon","product":"Apple MacBook Pro M5 48GB 1TB","price":"₹2,49,900","id":34} adds a store's row to Maya's price table: the price exactly as the page shows it; id = the number of the product's link on the page (Maya reads its web address from the page)
{"action":"add_row","store":"Croma","status":"not found"} a store without the product (or "page didn't load")"""
    private const val CLOUD_TABLE_SHARE = """{"action":"share_table","contact":"Asha","title":"MacBook Pro M5 prices"} sends Maya's table on WhatsApp: a message with every row and its full link, then a picture of the table"""
    private const val RULE_TABLE = """- Price table: take the stores one at a time, in the order of Maya's notes. For each: search_store, then add_row with
  "pick" for the product in Maya's list that matches the task (an exact match first, else the closest: Maya notes what
  differs). Don't scroll through results to find prices: Maya's list is read from the page. If the list has nothing
  that fits, look at the page once (scroll at most twice), then add_row with "status":"not found" (or "page didn't load").
  Never write a price or a link yourself. One add_row per store; each store gets about 15 steps, then Maya moves on.
  When every store has a row, use done; Maya puts its table in your answer."""
    private const val RULE_TABLE_SHARE = """- To send the table, use share_table once (after every store has a row): it sends the links and a picture of the
  table, which is the screenshot of the table. Don't use send_screenshot or whatsapp for it. Then use done."""
    // AG-1, phone test 15: a calculation in Calculator: its keys in one step, "=" always, the result from the main display
    private const val CLOUD_CALC = """{"action":"tap_keys","keys":["1","7","×","2","3","="]} presses these calculator keys in order, in one step (their labels)"""
    private const val RULE_CALC = """- Calculator: enter the whole sum with one tap_keys that ends with "=" (the key labelled = or "equals"). Read the
  result from the main display after "=". The small grey line under the sum is only a preview: never answer from it.
  Don't press C or AC unless the display shows something else than your sum."""
    private const val RULE_SCREENSHOT = "- To send a screenshot: first open what it should show (or use it as it is), then use send_screenshot once. Maya asks the user before it is sent."
    private const val CLOUD_DONE = """{"action":"ask_user","question":"Which email address should the mail go to?"} asks the user on Maya's question card and waits for the answer
{"action":"done","answer":"the answer for the user"}
Rules:
- If the task is missing something you need (who it goes to, an email address, a phone number, the words), use ask_user. Never look for it in Phone, Contacts, Gmail or other apps, and never act on what you find there.
- After each action you get the screen (or the web page) as a list. Use only ids or labels from the newest list.
- Work in the phone's apps first: open the app and search there before you answer from what you know.
- open_app opens any installed app by its name. If it isn't installed, Maya asks the user to install it or use its web version.
- Open apps (Settings, Phone, Messages, Zomato…) with open_app, never through a web page.
- Never sign in, never type passwords or codes.
- If a step fails, try another way (tap_text with other words, scroll, back). If it can't be done, use done and say why.
- Finish the task inside the app: press the button that completes it (= in Calculator, Send, Save, Done, OK) so the app itself shows the result, then read the answer from the screen. Never work out the app's result yourself.
- Never open Termux or any other terminal app. Commands, code and files are the coding agent's work: use done and say so."""
    private const val RULE_SEND = "- To text or call someone, use send_sms, whatsapp or call. Maya asks the user before anything is sent."
    private const val RULE_BROWSER = "- If an app can't be used, Maya offers the user its web version: carry on there with the same actions.\n" +
        "- open_url opens a web page in Maya's own browser (only for a site that is no app on the phone).\n" +
        "- " + app.maya.web.SiteSearch.HINT + "."
    private const val RULE_SHOP = """- Never add to cart, buy or pay unless the task asks and the user approves.
- For a question or a comparison, gather what you need from the screen, then use done with a short answer.
  A comparison may be a small Markdown table (item, price, where)."""
    // AG-1, phone test 11: a task over several stores or sites went round Amazon in a loop and never reached the rest
    private const val RULE_SEVERAL = """- This task names several apps or sites: do them one at a time. Once you have what you need from one,
  write it in "notes" (store: item, price) and go to the next. Never open one you finished again.
  If one doesn't work after a few tries, note that and move on. End with done and a Markdown table."""

    private val NEEDS_MESSAGING = Regex("""(?i)\b(sms|text|texts|message|messages|msg|whatsapp|telegram|signal|send|reply|tell|chat|wish)\b""")
    private val NEEDS_CALLS = Regex("""(?i)\b(call|calls|dial|ring|phone him|phone her|phone them)\b""")
    private val NEEDS_BROWSER = Regex("""(?i)\b(web|browser|website|site|url|link|online|google|search for|look up|news|http|www)\b|\.(com|in|org|net)\b""")
    private val NEEDS_MAIL = Regex("""(?iu)(?<![\p{L}])(?:e-?mails?|mails?|gmail)(?![\p{L}])""")
    private val NEEDS_KEEP = Regex("""(?iu)(?<![\p{L}])(?:google keep|keep notes?|in keep|to keep)(?![\p{L}])""")
    private val NEEDS_SCREENSHOT = Regex("""(?i)\b(screen ?shots?|screen ?capture|capture (the|my|this) screen|snap ?shot)\b""")
    private val NEEDS_SEND_TABLE = Regex("""(?i)\b(send|share|whatsapp|forward)\b""")
    private val NEEDS_SHOP = Regex("""(?i)\b(buy|price|prices|cost|cheap|cheapest|compare|comparison|cart|order|shop|shopping|amazon|flipkart|myntra|meesho|deal|deals|ram|laptop|phone case)\b|₹|\brs\.?\s?\d""")

    /** Which on-demand groups a task needs (tests, and the timing log). */
    fun cloudGroups(task: String, web: Boolean = false): Set<String> {
        val out = linkedSetOf<String>()
        if (NEEDS_MESSAGING.containsMatchIn(task)) out += "messaging"
        if (NEEDS_CALLS.containsMatchIn(task)) out += "calls"
        val shop = NEEDS_SHOP.containsMatchIn(task)
        if (web || shop || NEEDS_BROWSER.containsMatchIn(task)) out += "browser"
        if (shop) out += "shopping"
        if (NEEDS_SCREENSHOT.containsMatchIn(task)) {
            out += "screenshot"
            out += "messaging"
        }
        // AG-1, phone test 21: a mail, a screenshot of part of the screen, a Keep note
        if (MailTask.applies(task)) {
            out += "mail"
            out += "messaging"
        }
        if (RegionShot.wanted(task)) {
            out += "region"
            out += "screenshot"
            out += "messaging"
        }
        if (NEEDS_KEEP.containsMatchIn(task)) out += "keep"
        if (QuickBudget.several(task)) out += "several"
        if (FinishInApp.calcTask(task)) out += "calc"
        // AG-1, phone test 14: a price table (add_row), and its send on WhatsApp (share_table)
        if (PriceTable.wanted(task)) {
            out += "table"
            out += "browser"
            out += "shopping"
            if (NEEDS_SEND_TABLE.containsMatchIn(task)) {
                out += "table_share"
                out += "messaging"
                // "a screenshot of the table" is the table's picture share_table sends (not send_screenshot)
                if (PriceTable.tableShot(task)) out -= "screenshot"
            }
        }
        return out
    }

    /** The quick helper's system prompt for this task: the head, the groups it needs, the rules. */
    fun systemCloud(task: String, web: Boolean = false): String {
        val g = cloudGroups(task, web)
        val b = StringBuilder(CLOUD_HEAD)
        if ("browser" in g) b.append('\n').append(CLOUD_BROWSER)
        if ("calls" in g) b.append('\n').append(CLOUD_CALLS)
        if ("messaging" in g) b.append('\n').append(CLOUD_MESSAGING)
        if ("screenshot" in g) b.append('\n').append(CLOUD_SCREENSHOT)
        if ("region" in g) b.append('\n').append(CLOUD_REGION)
        if ("mail" in g) b.append('\n').append(CLOUD_MAIL)
        if ("keep" in g) b.append('\n').append(CLOUD_KEEP)
        if ("calc" in g) b.append('\n').append(CLOUD_CALC)
        if ("table" in g) b.append('\n').append(CLOUD_TABLE)
        if ("table_share" in g) b.append('\n').append(CLOUD_TABLE_SHARE)
        b.append('\n').append(CLOUD_DONE)
        if ("messaging" in g || "calls" in g) b.append('\n').append(RULE_SEND)
        if ("browser" in g) b.append('\n').append(RULE_BROWSER)
        if ("shopping" in g) b.append('\n').append(RULE_SHOP)
        if ("screenshot" in g) b.append('\n').append(RULE_SCREENSHOT)
        if ("region" in g) b.append('\n').append(RULE_REGION)
        if ("mail" in g) b.append('\n').append(RULE_MAIL)
        if ("calc" in g) b.append('\n').append(RULE_CALC)
        if ("several" in g) b.append('\n').append(RULE_SEVERAL)
        if ("table" in g) b.append('\n').append(RULE_TABLE)
        if ("table_share" in g) b.append('\n').append(RULE_TABLE_SHARE)
        return b.toString()
    }

    /** A rough token count: about 4 characters a token (English text and JSON). */
    fun tokens(text: String): Int = (text.length + 3) / 4

    /** The first message: the task, with the chat before it (in words) when there is any. */
    @JvmOverloads
    fun taskMessage(task: String, earlier: String, notes: String? = null): String {
        val e = earlier.trim()
        val n = notes?.trim().orEmpty()
        return (if (e.isEmpty()) "" else "Earlier in this chat:\n" + e.takeLast(1200) + "\n\n") + "Task: " + task.trim() +
            (if (n.isEmpty()) "" else "\n\nYour notes so far:\n" + cut(n, NOTES_CHARS))
    }

    /** AG-1: the model's running notes are kept up to this many characters. */
    const val NOTES_CHARS = 1200

    /**
     * One step taken: what the model answered (its JSON) and what happened. r31 (memory on a 4 GB phone rose from 156 to
     * 330-415 MB over long runs): a step keeps words only, never picture data (a base64 run or a data: URL is replaced
     * by [PICTURE_LEFT_OUT]; only the newest screen picture goes to the model, with its request), and a long result is
     * kept as its start and its end ([STEP_CHARS] at most; the model reads far less of it).
     */
    class Step(action: String, result: String) {
        val action: String = StepText.keep(action, STEP_CHARS)
        val result: String = StepText.keep(result, STEP_CHARS)

        fun copy(action: String = this.action, result: String = this.result): Step = Step(action, result)

        operator fun component1(): String = action
        operator fun component2(): String = result

        override fun equals(other: Any?): Boolean = other is Step && other.action == action && other.result == result
        override fun hashCode(): Int = action.hashCode() * 31 + result.hashCode()
        override fun toString(): String = "Step(action=$action, result=$result)"
    }

    /** r31: what one step keeps of a result at most (characters). */
    const val STEP_CHARS = 6000

    /** r31: what stands in a step for picture data. */
    const val PICTURE_LEFT_OUT = "[picture left out]"

    /**
     * The request's messages as (role, text): the system prompt, the task, the newest [KEEP_STEPS] steps (results
     * shortened), then the screen as it is now ([screen], already short; none before anything was read).
     */
    @JvmOverloads
    fun messages(
        task: String, earlier: String, steps: List<Step>, screen: String? = null, cloud: Boolean = false,
        web: Boolean = false, notes: String? = null, budget: String? = null, checklist: String? = null,
    ): List<Pair<String, String>> {
        // AG-1, r28: the task's live checklist (what Maya saw done, what is left) heads every request
        val first = taskMessage(task, earlier, notes).let { if (checklist.isNullOrBlank()) it else checklist.trim() + "\n\n" + it }
        val out = mutableListOf("system" to (if (cloud) systemCloud(task, web) else SYSTEM), "user" to first)
        val kept = steps.takeLast(if (cloud) CLOUD_KEEP_STEPS else KEEP_STEPS)
        val screenMax = if (cloud) CLOUD_SCREEN_CHARS else SCREEN_CHARS
        val resultMax = if (cloud) CLOUD_RESULT_CHARS else OLD_RESULT_CHARS
        val title = if (web) "Web page now:\n" else "Screen now:\n"
        // AG-1, r28 (a long task forgot its finished parts and started again): no step is dropped silently; the older
        // ones stay as one short line each
        if (steps.size > kept.size) out += "user" to olderSteps(steps.subList(0, steps.size - kept.size), if (cloud) Int.MAX_VALUE else LOCAL_OLDER_CHARS)
        kept.forEachIndexed { i, s ->
            out += "assistant" to s.action
            val last = i == kept.size - 1
            val r = "Result: " + cut(s.result, resultMax)
            out += "user" to if (last && screen != null) r + "\n\n" + title + cut(screen, screenMax) else r
        }
        if (kept.isEmpty() && screen != null) out += "user" to title + cut(screen, screenMax)
        // AG-1, phone test 11: the step budget is nearly used up: the answer comes now, with what was found
        if (!budget.isNullOrBlank()) {
            if (out.last().first == "user") out[out.size - 1] = "user" to out.last().second + "\n\n" + budget
            else out += "user" to budget
        }
        return out
    }

    /** AG-1, r28: the heading over the older steps' short log. */
    const val OLDER_HEAD = "Earlier steps of this task (all of them happened; one line each):"

    /** AG-1, r28: one older step's line is cut to this many characters of its result. */
    const val OLDER_RESULT_CHARS = 90

    /** AG-1, r28: the model on this phone (8,192 tokens) reads at most this much of the older steps' log. */
    const val LOCAL_OLDER_CHARS = 1500

    /**
     * AG-1, r28: the older steps, one line each ("3. send_screenshot contact=big friend -> Sent the picture…"),
     * numbered from 1. Over [max] characters the newest lines stay and the line before them says how many came first.
     */
    @JvmStatic
    fun olderSteps(older: List<Step>, max: Int = Int.MAX_VALUE): String {
        val lines = older.mapIndexed { i, s -> oldLine(i + 1, s) }
        val kept = ArrayDeque<String>()
        var size = OLDER_HEAD.length
        for (l in lines.asReversed()) {
            if (size + l.length + 1 > max && kept.isNotEmpty()) break
            kept.addFirst(l)
            size += l.length + 1
        }
        val skipped = lines.size - kept.size
        val head = if (skipped > 0) "$OLDER_HEAD\n($skipped steps before these: see the checklist for what they did.)" else OLDER_HEAD
        return head + "\n" + kept.joinToString("\n")
    }

    /** AG-1, r28: one step as one short line: the action with its values, then its result's first words. */
    @JvmStatic
    fun oldLine(n: Int, s: Step): String {
        val res = s.result.replace("\u200B", "").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return "$n. " + shortAction(s.action) + " -> " + cut(res, OLDER_RESULT_CHARS)
    }

    /** "send_screenshot contact=big friend file=test_mail-maya" from the step's JSON (its notes left out). */
    @JvmStatic
    fun shortAction(json: String): String {
        val o = try {
            JSONObject(json.trim())
        } catch (e: Exception) {
            return cut(json.trim().replace(Regex("\\s+"), " "), 60)
        }
        val kind = o.optString("action").ifEmpty { "step" }
        val args = o.keys().asSequence().filter { it != "action" && it != "notes" && it != "plan" }.map { k ->
            val v = o.opt(k)?.toString().orEmpty().replace(Regex("\\s+"), " ")
            "$k=" + if (v.length > 40) v.take(40) + "…" else v
        }.toList()
        return if (args.isEmpty()) kind else kind + " " + args.joinToString(" ")
    }

    /** AG-1: an online model reads more of the screen and remembers more steps (it is fast and its context large). */
    const val CLOUD_SCREEN_CHARS = 6000
    const val CLOUD_RESULT_CHARS = 600
    const val CLOUD_KEEP_STEPS = 14

    fun cut(text: String, max: Int): String = if (text.length <= max) text else text.take(max) + " …(cut)"

    /** One action the model asked for: [kind] is one of [KINDS]; [args] holds its values under fixed names. */
    data class Action(val kind: String, val args: JSONObject, val answer: String = "", val notes: String = "")

    val KINDS = setOf(
        "open_app", "tap", "tap_text", "type", "back", "scroll", "read_screen", "ask_ok",
        "call", "send_sms", "whatsapp", "done", "open_url",
        // AG-1 (plan point 3): more of Maya's screen tools (QuickTools)
        "home", "find", "swipe",
        // AG-1, phone test 11: a screenshot, and one sent on WhatsApp
        "screenshot", "send_screenshot",
        // AG-1, phone test 14: Maya's price table, and its send on WhatsApp
        "add_row", "share_table",
        // AG-1, phone test 15: a store's search, read by Maya (its product list)
        "search_store",
        // AG-1, phone test 15: calculator keys in one step
        "tap_keys",
        // AG-1, phone test 21: part of the screen as a picture, a mail in Gmail, a Keep note with a picture
        "screenshot_region", "compose_mail", "send_mail", "keep_note",
        // AP-1, phone test 23: a detail the task lacks is asked of the user, never looked for in other apps
        "ask_user",
    )

    /** Other words small models use for an action. */
    private val ALIASES = mapOf(
        "open" to "open_app", "launch" to "open_app", "start_app" to "open_app", "openapp" to "open_app",
        "click" to "tap", "tap_id" to "tap", "press_id" to "tap",
        "tap_label" to "tap_text", "click_text" to "tap_text", "press_text" to "tap_text", "tap_button" to "tap_text",
        "press" to "tap_text", "click_button" to "tap_text", "taptext" to "tap_text",
        "type_text" to "type", "input" to "type", "write" to "type", "enter_text" to "type",
        "go_back" to "back", "press_back" to "back",
        "go_home" to "home", "press_home" to "home", "home_screen" to "home",
        "scroll_to" to "find", "find_text" to "find", "search_screen" to "find",
        "scroll_down" to "scroll", "scroll_up" to "scroll",
        "read" to "read_screen", "look" to "read_screen", "screen" to "read_screen",
        "confirm" to "ask_ok", "ask" to "ask_ok",
        "ask_question" to "ask_user", "question" to "ask_user", "ask_the_user" to "ask_user", "askuser" to "ask_user",
        "clarify" to "ask_user", "ask_for" to "ask_user",
        "dial" to "call", "phone" to "call", "call_contact" to "call", "make_call" to "call",
        "sms" to "send_sms", "text" to "send_sms", "send_text" to "send_sms", "message" to "send_sms",
        "send_message" to "send_sms", "sendsms" to "send_sms",
        "send_whatsapp" to "whatsapp", "whatsapp_message" to "whatsapp", "wa" to "whatsapp",
        "open_link" to "open_url", "go_to_url" to "open_url", "navigate" to "open_url", "browse" to "open_url",
        "take_screenshot" to "screenshot", "capture_screen" to "screenshot", "screen_shot" to "screenshot",
        "save_screenshot" to "screenshot",
        "share_screenshot" to "send_screenshot", "screenshot_whatsapp" to "send_screenshot",
        "whatsapp_screenshot" to "send_screenshot", "send_screen_shot" to "send_screenshot",
        "record_price" to "add_row", "add_price" to "add_row", "save_row" to "add_row", "table_row" to "add_row",
        "add_to_table" to "add_row", "note_price" to "add_row", "row" to "add_row", "addrow" to "add_row",
        "send_table" to "share_table", "whatsapp_table" to "share_table", "share_prices" to "share_table",
        "send_prices" to "share_table", "sharetable" to "share_table", "send_price_table" to "share_table",
        "store_search" to "search_store", "search_shop" to "search_store", "open_store" to "search_store",
        "read_store" to "search_store", "shop_search" to "search_store", "searchstore" to "search_store", "check_store" to "search_store",
        "press_keys" to "tap_keys", "tap_sequence" to "tap_keys", "type_sequence" to "tap_keys", "keys" to "tap_keys",
        "tap_buttons" to "tap_keys", "press_buttons" to "tap_keys", "tapkeys" to "tap_keys", "key_sequence" to "tap_keys",
        "crop_screenshot" to "screenshot_region", "screenshot_part" to "screenshot_region", "partial_screenshot" to "screenshot_region",
        "region_screenshot" to "screenshot_region", "screenshot_items" to "screenshot_region", "screenshotregion" to "screenshot_region",
        "save_screenshot_region" to "screenshot_region", "crop_screen" to "screenshot_region",
        "write_mail" to "compose_mail", "new_mail" to "compose_mail", "compose_email" to "compose_mail", "write_email" to "compose_mail",
        "draft_mail" to "compose_mail", "draft_email" to "compose_mail", "composemail" to "compose_mail", "open_mail" to "compose_mail",
        "send_email" to "send_mail", "mail_send" to "send_mail", "sendmail" to "send_mail", "submit_mail" to "send_mail",
        "send_gmail" to "send_mail", "press_send_mail" to "send_mail",
        "save_to_keep" to "keep_note", "keep_note_image" to "keep_note", "google_keep_note" to "keep_note", "keep_save" to "keep_note",
        "add_keep_note" to "keep_note", "keepnote" to "keep_note", "save_keep_note" to "keep_note",
        "finish" to "done", "answer" to "done", "reply" to "done", "final" to "done", "end" to "done",
    )

    fun kindOf(word: String?): String? {
        val w = word?.trim()?.lowercase()?.replace(Regex("[\\s-]+"), "_") ?: return null
        if (w.isEmpty()) return null
        return if (w in KINDS) w else ALIASES[w]
    }

    /**
     * The model's answer as an action, or null when it holds none. Small models wrap JSON in code fences, add words
     * around it, spell the action's name in other ways or put it as the object's only key ({"open_app":"Clock"}):
     * the first {...} that parses is taken. A plain answer with no JSON at all counts as done.
     */
    fun parse(answer0: String): Action? {
        // AG-1, phone test 14: a tool call written as text (DeepSeek's DSML, its tool-call tokens, <tool_call>…) is
        // read as the JSON action it stands for; markup Maya can't read is no action (never a done with the markup)
        val think = answer0.replace(Regex("(?s)<think>.*?</think>"), "").trim()
        val answer = when {
            ToolCallText.has(think) -> ToolCallText.extract(think)?.toString() ?: return null
            ToolCallText.hasMarkup(think) -> ToolCallText.clean(think) // (a stray special token: taken out)
            else -> think
        }
        val a = parseAction(answer) ?: return null
        val o = firstObject(answer)?.let { ToolCallText.flatten(it) } ?: return a
        val n = str(o, "notes", "note", "plan", "progress", "found")
        val done = if (a.kind == "done") a.copy(answer = ToolCallText.clean(a.answer)) else a
        return if (n == null) done else done.copy(notes = n)
    }

    private fun parseAction(answer: String): Action? {
        val text = answer.replace(Regex("(?s)<think>.*?</think>"), "").trim()
        val o = firstObject(text)?.let { ToolCallText.flatten(it) }
        if (o == null) {
            if (text.isNotEmpty() && !text.contains('{')) return Action("done", JSONObject(), text)
            return null
        }
        var kind = kindOf(str(o, "action", "tool", "cmd", "command", "step", "do"))
        var only: String? = null
        if (kind == null) kind = kindOf(str(o, "type"))?.takeIf { it != "type" } // {"type":"tap","id":3}
        if (kind == null) { // {"open_app":"Clock"}, {"tap":12}
            for (k in o.keys()) {
                val kk = kindOf(k) ?: continue
                kind = kk
                only = o.opt(k)?.toString()
                break
            }
        }
        if (kind == null && o.has("answer")) kind = "done"
        val kd: String = kind ?: return null
        // {"action":"press","button":"back"} (or "home")
        val pressed = str(o, "button", "key", "text")?.lowercase()
        if (kd == "tap_text" && (pressed == "back" || pressed == "home") && !o.has("id")) {
            val word = str(o, "action", "tool")?.lowercase()
            if (word == "press") return Action(pressed, JSONObject())
        }
        val a = JSONObject()
        return when (kd) {
            "open_app" -> (str(o, "name", "app", "app_name", "package", "text", "target") ?: only)
                ?.let { Action(kd, a.put("name", it)) }
            "tap" -> {
                val id = int(o, "id", "element", "index", "item", "number", "element_id") ?: only?.trim()?.toIntOrNull()
                when {
                    id != null && id >= 0 -> Action("tap", a.put("id", id))
                    int(o, "x") != null && int(o, "y") != null -> Action("tap", a.put("x", int(o, "x")).put("y", int(o, "y")))
                    else -> (str(o, "text", "label", "name", "button") ?: only?.takeIf { it.isNotBlank() })
                        ?.let { Action("tap_text", a.put("text", it)) }
                }
            }
            "tap_text" -> {
                val t = str(o, "text", "label", "name", "button", "target") ?: only
                val id = int(o, "id", "element")
                when {
                    !t.isNullOrBlank() -> Action(kd, a.put("text", t))
                    id != null -> Action("tap", a.put("id", id))
                    else -> null
                }
            }
            "type" -> (str(o, "text", "value", "message", "content", "input") ?: only)?.let {
                a.put("text", it).put("submit", o.optBoolean("submit", o.optBoolean("enter", false)))
                int(o, "id", "element")?.let { id -> a.put("id", id) }
                Action(kd, a)
            }
            "back", "read_screen", "home" -> Action(kd, a)
            "find" -> (str(o, "text", "label", "name", "target", "query") ?: only)?.takeIf { it.isNotBlank() }
                ?.let { Action(kd, a.put("text", it)) }
            // a swipe with its two points is Maya's swipe tool; without them it is a scroll that way
            "swipe" -> {
                val x1 = int(o, "x1")
                val y1 = int(o, "y1")
                val x2 = int(o, "x2")
                val y2 = int(o, "y2")
                if (x1 != null && y1 != null && x2 != null && y2 != null) {
                    Action(kd, a.put("x1", x1).put("y1", y1).put("x2", x2).put("y2", y2))
                } else {
                    val raw = (str(o, "direction", "dir", "to") ?: only ?: "").lowercase()
                    Action("scroll", a.put("direction", if (raw in setOf("up", "down", "left", "right")) raw else "down"))
                }
            }
            // AG-9, phone test 12: "amazon.in/s?k=ram" is a web address too (made whole: https://)
            "open_url" -> (str(o, "url", "link", "address", "href", "text") ?: only)
                ?.let { u -> if (u.startsWith("http")) u else app.maya.web.WebScripts.normalize(u) }
                ?.let { Action(kd, a.put("url", it)) }
            "scroll" -> {
                val raw = (str(o, "direction", "dir", "to") ?: only ?: "").lowercase()
                val word = str(o, "action", "tool")?.lowercase().orEmpty()
                val dir = when {
                    raw in setOf("up", "down", "left", "right") -> raw
                    word.endsWith("up") -> "up"
                    else -> "down"
                }
                Action(kd, a.put("direction", dir))
            }
            "ask_ok" -> (str(o, "summary", "text", "question", "message") ?: only)?.let { Action(kd, a.put("summary", it)) }
            "ask_user" -> (str(o, "question", "text", "summary", "message", "ask") ?: only)?.let { q ->
                a.put("question", q)
                (o.optJSONArray("options") ?: o.optJSONArray("choices"))?.let { a.put("options", it) }
                Action(kd, a)
            }
            "call" -> (str(o, "contact", "name", "to", "number", "phone", "who") ?: only)?.let { Action(kd, a.put("contact", it)) }
            "send_sms", "whatsapp" -> {
                val to = str(o, "contact", "to", "name", "number", "phone", "recipient", "who")
                val body = str(o, "text", "message", "body", "content", "msg")
                if (to.isNullOrBlank() || body.isNullOrBlank()) null else Action(kd, a.put("contact", to).put("text", body))
            }
            "screenshot", "send_screenshot" -> {
                val to = str(o, "contact", "to", "name", "number", "phone", "recipient", "who")
                if (kd == "screenshot" && to.isNullOrBlank()) Action(kd, a)
                else if (to.isNullOrBlank()) null
                else Action("send_screenshot", a.put("contact", to).put("text", str(o, "text", "message", "note", "caption", "body") ?: "")
                    .put("app", str(o, "app", "via") ?: "whatsapp").also { x ->
                        // AG-1, phone test 21: a picture Maya saved before (its name or share name), not a new capture
                        str(o, "file", "picture", "image", "path", "saved", "shot", "share_name")?.let { f -> x.put("file", f) }
                    })
            }
            // AG-1, phone test 21: the items to keep in the picture (labels or item numbers) and its name
            "screenshot_region" -> {
                val labels = org.json.JSONArray()
                val ids = org.json.JSONArray()
                for (k in listOf("items", "labels", "targets", "fields", "texts", "ids", "elements")) {
                    val arr = o.optJSONArray(k) ?: continue
                    for (i in 0 until arr.length()) {
                        val v = arr.opt(i)
                        val n = (v as? Number)?.toInt() ?: v?.toString()?.trim()?.removePrefix("#")?.toIntOrNull()
                        if (n != null) ids.put(n) else v?.toString()?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { labels.put(it) }
                    }
                }
                str(o, "item", "label", "text", "target")?.let { labels.put(it) }
                int(o, "id", "element")?.let { ids.put(it) }
                Action(kd, a.put("items", labels).put("ids", ids).put("name", str(o, "name", "file", "title", "save_as", "as") ?: ""))
            }
            "compose_mail" -> {
                val to = str(o, "to", "address", "email", "recipient", "contact") ?: only
                if (to.isNullOrBlank()) null else Action(kd, a.put("to", to).put("subject", str(o, "subject", "title") ?: "")
                    .put("text", str(o, "text", "body", "message", "content") ?: ""))
            }
            "send_mail" -> Action(kd, a)
            "keep_note" -> {
                a.put("title", str(o, "title", "name", "heading", "subject") ?: only ?: "")
                str(o, "file", "picture", "image", "path", "saved", "shot", "share_name")?.let { a.put("file", it) }
                str(o, "text", "note", "body", "content")?.let { a.put("text", it) }
                Action(kd, a)
            }
            // AG-1, phone test 14: a row of Maya's price table (a link only by its item number: never an address of the model's)
            "add_row" -> {
                val store = str(o, "store", "shop", "site", "seller", "where") ?: only
                if (store.isNullOrBlank()) null else {
                    a.put("store", store)
                    str(o, "product", "item", "title", "name")?.let { a.put("product", it) }
                    str(o, "price", "cost", "amount")?.let { a.put("price", it) }
                    int(o, "id", "link_id", "item_id", "link", "element", "ref")?.let { a.put("id", it) }
                    // AG-1, phone test 15: a product of Maya's list ("P2", or 2)
                    (str(o, "pick", "product_id", "choice", "option") ?: str(o, "id")?.takeIf { Regex("(?i)^p\\d+$").matches(it) })
                        ?.let { v -> a.put("pick", if (Regex("^\\d+$").matches(v)) "P$v" else v.uppercase()) }
                    val status = str(o, "status", "note", "why", "result")
                    if (status != null) a.put("status", status)
                    else if (o.optBoolean("not_found") || o.optBoolean("notfound")) a.put("status", PriceTable.NOT_FOUND)
                    Action(kd, a)
                }
            }
            "search_store" -> (str(o, "store", "shop", "site", "name", "where") ?: only)?.takeIf { it.isNotBlank() }?.let {
                a.put("store", it)
                str(o, "query", "product", "text", "search", "q")?.let { q -> a.put("query", q) }
                Action(kd, a)
            }
            "share_table" -> {
                val to = str(o, "contact", "to", "name", "number", "phone", "recipient", "who") ?: only
                if (to.isNullOrBlank()) null else Action(kd, a.put("contact", to).put("title", str(o, "title", "heading") ?: "")
                    .put("text", str(o, "text", "caption", "note", "message") ?: ""))
            }
            "tap_keys" -> {
                val arr = listOf("keys", "buttons", "labels", "sequence", "text").firstNotNullOfOrNull { o.optJSONArray(it) }
                    ?: only?.trim()?.takeIf { it.startsWith("[") }?.let { try { org.json.JSONArray(it) } catch (e: Exception) { null } }
                val keys = if (arr != null) (0 until arr.length()).map { arr.opt(it)?.toString()?.trim().orEmpty() }.filter { it.isNotEmpty() }
                else (str(o, "keys", "buttons", "labels", "sequence", "text") ?: only)?.let { FinishInApp.splitKeys(it) }.orEmpty()
                if (keys.isEmpty()) null else Action(kd, a.put("keys", org.json.JSONArray(keys)))
            }
            "done" -> Action(kd, a, (str(o, "answer", "text", "result", "message", "reply") ?: only ?: "").trim())
            else -> null
        }
    }

    private fun str(o: JSONObject, vararg keys: String): String? {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            if (v is JSONObject || v is org.json.JSONArray) continue
            val s = v.toString().trim()
            if (s.isNotEmpty()) return s
        }
        return null
    }

    private fun int(o: JSONObject, vararg keys: String): Int? {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val v = o.opt(k)
            if (v is Number) return v.toInt()
            v?.toString()?.trim()?.removePrefix("#")?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun firstObject(text: String): JSONObject? {
        var start = text.indexOf('{')
        while (start >= 0) {
            var depth = 0
            var inString = false
            var escaped = false
            for (i in start until text.length) {
                val ch = text[i]
                if (inString) {
                    if (escaped) escaped = false
                    else if (ch == '\\') escaped = true
                    else if (ch == '"') inString = false
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) {
                            try {
                                return JSONObject(text.substring(start, i + 1))
                            } catch (e: Exception) {
                                break
                            }
                        }
                    }
                }
            }
            start = text.indexOf('{', start + 1)
        }
        return null
    }

    /** What the model is told when its answer held no action it could use. */
    const val NOT_UNDERSTOOD = "Reply with one JSON object from the action list, for example {\"action\":\"tap_text\",\"text\":\"OK\"}."
}
