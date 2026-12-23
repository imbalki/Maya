package app.maya.lite

import app.maya.lite.ret.Bookmark
import app.maya.lite.ret.Kept
import app.maya.lite.ret.LeaveWatch
import app.maya.lite.ret.Recipes
import app.maya.lite.ret.Returner
import app.maya.approvals.ApprovalAlertState
import app.maya.approvals.TaskIntent
import app.maya.run.RunStop
import app.maya.run.ScreenGate
import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, LM-3: Maya's own light helper for a small model on this phone. It asks the model for one step at a time
 * ([LitePrompt]), runs it with Maya's phone tools (the same ones agents call, so Guard's approval cards still come
 * for a send, a call or a payment), and tells the chat what happens in the events a run of maya-run sends (tool
 * steps, result, maya_done), so the chat shows it as any agent's run.
 *
 * Phone test 9:
 * - Maya reads the screen after every action and the model gets it as a short list ([LiteScreen.compact]): item
 *   numbers always belong to the read the tap uses. A tap by number that fails is tried again at the item's centre
 *   (Maya's own gesture), and tap_text finds an item by its label.
 * - call, send_sms and whatsapp are Maya's own steps here: they open the dialer or the conversation with Android's
 *   own links, then tap Call or Send through the tap tool, so Guard asks the user every time (Only this time / Always
 *   with this contact / Never for a text; a confirm card for a call).
 * - done is checked: never success after a step that failed, never "sent" when nothing was, and the answer of a task
 *   that did something on the phone says what the screen shows now.
 *
 * Everything that touches Android comes in from outside ([model], [tool], [emit], [stopped], [phone]), so the loop
 * runs in JVM tests.
 */
class LiteAgent(
    private val session: String,
    /** Asks the model; returns its answer's text. Throws with a plain message when it can't. */
    private val model: (List<Pair<String, String>>) -> String,
    /** Runs one of Maya's phone tools by its name with its arguments; returns what it said. */
    private val tool: (String, JSONObject) -> String,
    /** Hands one event to the chat (as maya-run's /event would). */
    private val emit: (JSONObject) -> Unit,
    /** The user pressed Stop. */
    private val stopped: () -> Boolean,
    private val maxSteps: Int = 25,
    /** The phone's contacts and number formats (empty in tests unless given). */
    private val phone: LitePhone = LitePhone.NONE,
    /** AG-1: an online model (Maya's quick helper): the longer prompt, more of the screen, plans across steps. */
    private val cloud: Boolean = false,
    /** AG-1: timing lines for each step (null: none). */
    private val clock: LiteClock? = null,
    /** AG-1, phone test 11: the run's time cap in ms (0: none); the model then answers with what it found. */
    private val timeCapMs: Long = 0L,
    /** The time now in ms (tests give their own). */
    private val now: () -> Long = { System.currentTimeMillis() },
    /** AG-1, phone test 16: waits [Long] ms before a model request is tried again (tests give their own). */
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    /** AP-1, phone test 16: a time as the summary says it ("12:10 PM"). */
    private val clockText: (Long) -> String = { java.text.SimpleDateFormat("h:mm a", java.util.Locale.getDefault()).format(java.util.Date(it)) },
    /**
     * AG-1, r19: the planner model (the one the user picked for planning, else their main model): asked once before
     * Maya touches the phone ([Planner]). Null: no planning step (the model on this phone, and older tests).
     */
    private val planner: ((List<Pair<String, String>>) -> String)? = null,
    /** The planner model's name, as the run's steps say it. */
    private val plannerName: String = "",
    /**
     * AP-1, phone test 20: an SMS task is Maya's own steps from start to end ([SmsTask]); the model never gets the
     * screen. (Off in older tests, which drive the model's own steps in Messages.)
     */
    private val ownSms: Boolean = false,
    /**
     * AG-1, AP-1, phone test 21: an answer to a planner question that came sooner than this after the card went up
     * can't have been read, and is asked again ([PlanAsk]). 0 in tests (their answers come at once).
     */
    private val minReadMs: Long = 0L,
    /**
     * MA-5 (owner-approved "Maya writes, Maya runs"): the user's model with room for a whole mini app in one answer
     * ([MiniAppMaker]); null: no mini apps from this helper (the model on this phone, and older tests).
     */
    private val writer: ((List<Pair<String, String>>) -> String)? = null,
    /** The writer model's name, as the run's steps say it. */
    private val writerName: String = "",
    /**
     * AG-1, r28: the user's model asked with a picture of the screen (a data: URL) on the last user message
     * ([ScreenToModel]); null: words only (the model on this phone, and older tests).
     */
    private val vision: ((List<Pair<String, String>>, String) -> String)? = null,
    /** r33: Maya leaves an app mid-task and comes back to the exact item (off only in tests that compare runs). */
    private val returns: Boolean = true,
) {
    private var toolIds = 0
    private var screen: LiteScreen? = null

    // AG-1, AP-1: the browser fallback. [web]: the task goes on in Maya's built-in browser ([page]: its newest read).
    private var web = false
    private var page: LitePage? = null
    /** The app the task last opened (what the fallback asks about), and failed taps in a row there. */
    private var currentApp: String? = null
    private var failedTaps = 0
    /** Apps the user was already asked about (asked once a run). */
    private val offered = mutableSetOf<String>()
    private var task = ""
    /** AG-9, phone test 11: a step found the app isn't installed before opening anything (an app's site): ask first. */
    private var pendingTrouble: Fallback.Trouble? = null
    /** The page of that app's site the model wanted (opened when the user picks the web version). */
    private var wantedUrl: String? = null

    // PC-2, PC-4, phone test 12: the hidden screen. [lastRaw]: the newest read's text; [hidden]: the app the task
    // opened is on Maya's hidden screen; [sawApp]: Maya saw an app (or a page) the task opened at work, not blank.
    private var lastRaw = ""
    private var hidden = false
    private var sawApp = false
    /** Apps told about once this run (HiddenScreen.NOTE). */
    private val movedApps = mutableSetOf<String>()

    /** PC-5, phone test 13: a screen tool said Maya's accessibility service isn't connected: the task ends. */
    private var screenGone = false

    // AG-1, phone test 11: the model's running notes (what is done, what it found), kept across steps; the loop check;
    // the newest screenshot's share name (send_screenshot right after screenshot sends that one)
    private var notes = ""
    private val loops = LoopGuard()
    // AG-1, phone test 15: the same step again and again (or back and forth) is refused, never a different one; two
    // refusals in a row end the run with the model's own last answer (what was done and what wasn't)
    private val repeats = RepeatGuard.forHelper()
    private var repeatRefusals = 0
    /** AG-1, r28: steps of done parts asked for again in a row. */
    private var doneRefusals = 0
    // AG-1, phone test 15: a calculation: keys of the sum were pressed ([calcTyped]), and "=" since the last of them
    private var calcTyped = false
    private var equalsPressed = false
    private var lastShot: String? = null
    private var lastShotStep = -1
    /** Steps taken before the one running now. */
    private var stepsTaken = 0

    /** The model's newest notes (tests). */
    val runningNotes: String get() = notes

    // AG-1, r19: the plan ([Planner]), the user's answers to its questions, and the plan as the step model reads it
    private var plan: Planner.Plan? = null
    private var planChosen: List<Pair<String, String>> = emptyList()
    private var planNote = ""
    /** The plan's questions are past: the run is at work (the plan check is said from then on). */
    private var acting = false

    /** The plan the planner made (tests). */
    val currentPlan: Planner.Plan? get() = plan

    /** The user's answers to the plan's questions (tests). */
    val planAnswers: List<Pair<String, String>> get() = planChosen

    /** What the stores are searched for (tests). */
    val searchQuery: String get() = query

    // AG-1, phone test 12: what the calls, texts and screenshots came to (the answer says these, not the model's
    // guess); a call placed (the task then ends, or goes on without calling again); who the last call or text was to
    private val log = ActionLog()

    // AG-1, phone test 14: Maya's own price table (add_row), its title, and whether share_table sent it
    private val table = PriceTable()
    private var tableTitle = ""
    private var tableShared = false

    // AG-1, phone test 15: research over several stores. [queue]: the stores in order, each with its slice of steps and
    // time; [query]: what the stores are searched for; [found]: each store's product list read from its page (P1…);
    // [listStore]/[listUrl]: the list shown above the page now. [pageOffset]: how far the model scrolled the page (the
    // part of it shown); [stepNow]: the time at the start of this step.
    private var queue: StoreResearch.Queue? = null
    private var query = ""
    private val found = HashMap<String, List<StoreResearch.Listed>>()
    private var listStore: String? = null
    private var listUrl: String? = null
    private var pageOffset = 0
    private var pageUrl: String? = null
    private var stepNow = 0L

    // AG-1, phone test 17: each store's product page as Maya read it (its specs and its picture), by the table's store
    private val details = LinkedHashMap<String, ProductReport.Detail>()
    private var runStarted = 0L

    /** Phone test 24: when this run began (before Maya's own first steps), for the rows Gmail lists from this run. */
    private var startedAt = 0L
    // (Send taps on WhatsApp's picture screens in the share running now: none means the pictures never got that far)
    private var pictureTaps = 0

    // AG-1, phone test 16: answers Maya couldn't use in a row on the store in work ([missStore]); the network dropped
    // and came back during the last model request ([recovered]); a message the run typed in WhatsApp, not sent yet
    // ([draft]), and who it is for ([draftWho])
    private var missStore: String? = null
    private var storeMisses = 0

    // AG-1, phone test 20: Maya's own record of the research, store by store, written to its files at the end
    // ([research]); Apple's buy page tried already ([appleTried]); the step log's per-store line written ([storesLogged])
    private var research = ResearchLog()
    private var appleTried = false
    private var storesLogged = false

    /** Maya's research log (tests). */
    val researchLog: ResearchLog get() = research
    private var recovered = false
    private var draft: String? = null
    private var draftWho: String? = null

    /** The store pages Maya read (tests). */
    val storeDetails: List<ProductReport.Detail> get() = details.values.toList()

    /** The stores' queue (tests). */
    val storeQueue: StoreResearch.Queue? get() = queue

    /** Maya's price table (tests). */
    val priceTable: PriceTable get() = table
    private var callPlaced = false
    private var lastWho: String? = null

    /** What Maya recorded of the run's calls and texts (tests). */
    val actions: ActionLog get() = log

    /** The task goes on in the browser now (tests). */
    val inBrowser: Boolean get() = web

    /** What one action came to: [failed] it didn't work, [denied] the user said no, [sent] a text went or a call began. */
    data class Outcome(val text: String, val failed: Boolean = false, val denied: Boolean = false, val sent: Boolean = false)

    /** AP-1, phone test 14: the phone numbers the user typed in this task's message (the only ones a model sees whole). */
    private var keep: Set<String> = emptySet()

    /** What a model reads: no key, token or card number, and phone numbers by their last 4 digits but [keep]'s. */
    private fun forModel(t: String?): String? = PhoneMask.forModel(t, keep)

    private fun forModelText(t: String): String = PhoneMask.forModelText(t, keep)

    fun run(taskIn: String, earlier: String, note: String? = null) {
        try {
            runTask(taskIn, earlier, note)
        } finally {
            // r34: MailTask goes back to the task's words once this run is over
            if (split != null) TaskSplit.release(task)
            // r36 (memory): what the run left in app-wide state goes with it
            app.maya.run.RunCleanup.ended(session)
        }
    }

    private fun runTask(taskIn: String, earlier: String, note: String? = null) {
        // (the task is the field from here on: an answer the user gives to Maya's question joins it, AP-1 phone test 23)
        // r36 item 4 (phone run 29: "screnshot" was read as an app's name): misspelled app and action words as meant
        this.task = TaskWords.normalize(taskIn)
        startedAt = now() // (phone test 24: what Gmail's lists show from this run is told by this time)
        // AP-1, phone test 15: Maya's tools know what this task asks for (a text never calls; a call's Always counts
        // only when the task is a call)
        TaskIntent.begin(session, task)
        keep = PhoneMask.numbersIn(task)
        // AG-1, phone test 15: a price table over stores is researched store by store, each with its slice
        if (PriceTable.wanted(task)) {
            val stores = StoreResearch.stores(task)
            if (stores.isNotEmpty()) {
                queue = StoreResearch.Queue(stores)
                query = StoreResearch.query(task)
                research = ResearchLog(task, now)
            }
        }
        if (note != null) emit(event("maya_step").put("text", note))
        // MA-5: a widget or mini app to build or change: the plan (its job), then the user's model writes it
        if (writer != null && app.maya.miniapp.MiniAppIntent.applies(task)) {
            if (planner != null && !planFirst(forModelText(earlier))) return
            return miniAppTask(task)
        }
        // AG-1, r34 (phone run 28: word rules took the rest of the task as the mail's words or the note's text): a task of
        // more than one step is split once by the planner model into structured steps, and Maya's own code runs them;
        // a one-step task keeps the paths below, with no model request ([TaskSplit.multiStep])
        if (ownSms && planner != null && !web && TaskSplit.multiStep(task)) {
            if (splitFirst(earlier)) return
        }
        if (!splitTried) {
            // AP-1, phone test 20: one SMS is Maya's own steps, start to end (no plan, no model step, no screen for it)
            if (ownSms && SmsTask.applies(task) && !MailTask.applies(task)) return smsTask(task)
            // AG-1, phone test 21 r24: a plain Google Keep note is Maya's own steps too (share, save, check in Keep's list)
            if (ownSms && NoteTask.keepPlain(task)) return keepTextTask(task)
            // r35: a mail's address, subject or words the user didn't give are asked first, one question each
            if (ownSms && !web && !askGaps(TaskGaps.mail(task))) return
            // r32 (runs 25-27: the model merged the two screenshots and the mail was lost between apps): a mail task Maya
            // understands whole is Maya's own steps, start to end, in a fixed order (no plan request, no model step)
            if (ownSms) MailTask.ownOrder(task)?.let { return ownMailTask(it) }
        }
        // AG-1, r19: the plan first, and its questions answered, before anything on the phone (r34: a split task's
        // steps are its plan: no second request)
        if (!splitTried && planner != null && !planFirst(forModelText(earlier))) return
        // MA-5: the planner said it is a mini app (words Maya's own rules didn't catch)
        if (writer != null && plan?.job == Planner.Job.MINI_APP) return miniAppTask(task)
        val steps = mutableListOf<LitePrompt.Step>()
        history = steps
        // AG-1, AP-1, phone test 21 r24 (the model filled only Gmail's To box and pressed Enter there): a mail to an
        // address the user typed is opened by Maya itself before the first model step, To, Subject and the words filled
        // in by Android's mailto: link (ACTION_SENDTO to Gmail); the model goes on from there
        // AP-1, phone test 23 (the typed task was cut off before its address, and Maya went looking for one in the
        // Phone app): a mail task with no address asks the user first; without one, nothing happens on the phone
        if (ownSms && !web && mailTo == null && MailTask.applies(task) && MailTask.address(task) == null) {
            val a = askUserFor(UserAsk.MAIL_TO, emptyList())
            if (stopped()) return stop()
            if (a == null || MailTask.address(task) == null) return finishOwn(UserAsk.MAIL_NO_ADDRESS)
        }
        // (r34: a split that failed its checks leaves the mail's words to the model, never the word rules)
        if (ownSms && !web && mailTo == null && MailTask.applies(task) && (!splitTried || split != null)) MailTask.address(task)?.let { to ->
            val r = composeMail(JSONObject().put("to", to))
            if (stopped()) return stop()
            if (r.denied) return finish(saidNo())
            steps += LitePrompt.Step(JSONObject().put("action", "compose_mail").put("to", to).toString(), forModelText(tidy(r.text)))
            lastKind = "compose_mail"
        }
        var misses = 0
        var markupMisses = 0
        var lastFailed = false
        var lastWhy = ""
        var refused = 0
        var acted = 0
        var sent = false
        val started = now()
        runStarted = started
        // AP-1, phone test 11: what the model reads never holds a key, a token or a card number
        val earlierSafe = forModelText(earlier)
        try {
            while (steps.size < maxSteps) {
                if (stopped()) return stop()
                // AG-1, phone test 11: out of time (or going round in loops): the answer with what was found
                if (timeCapMs > 0 && now() - started >= timeCapMs) return wrapUp(earlierSafe, steps)
                // AP-1, phone test 19b: an SMS Send was pressed and the phone's sent box now holds it: it went, the run
                // ends here (the truth comes from the phone, not from the model)
                if (!sent && !web) attempt?.let { a ->
                    if (inSentBox(a, settle = false) == true) {
                        provenSent(a)
                        sent = true
                        draft = null
                        if (!SendTask.moreAfterSend(task)) return finish("")
                        steps.removeLastOrNull()?.let { steps += it.copy(result = it.result + "\n" + SendTask.SENT_NOTE) }
                    }
                }
                // AP-1, phone test 18: Send was pressed with the words in the box and the screen now shows the message
                // gone (the box empty, the bubble with the words, or Send turned into a microphone): it went
                if (!sent && unconfirmed != null && !web && look().let { noticeSent() }) {
                    sent = true
                    draft = null
                    if (!SendTask.moreAfterSend(task)) return finish("")
                    steps.removeLastOrNull()?.let { steps += it.copy(result = it.result + "\n" + SentState.SEEN_SENT) }
                }
                clock?.stepStart(steps.size + 1)
                val shown = forModel(shownNow())
                stepNow = now()
                val budget = QuickBudget.wrapNote(maxSteps - steps.size,
                    if (timeCapMs > 0) timeCapMs - (stepNow - started) else Long.MAX_VALUE, sharePending())
                    ?: if (loops.stuck) QuickBudget.wrapNote(0, 0, sharePending()) else null
                // AG-1, r28: the checklist heads the request, and a picture of the screen goes with it after an acting step
                syncChecklist()
                val image = screenPicture()
                val answer = askModel(image) { LitePrompt.messages(task, earlierSafe, steps, shown, cloud, web, notesNow(), budget, checklistBlock()) }
                if (stopped()) return stop()
                // AG-1, phone test 16: the network came back with the run's message typed in WhatsApp, not sent: Maya
                // presses Send now (Guard still asks where the user's OK doesn't cover it), then asks for the next step
                if (recovered && !sent && draft != null) {
                    recovered = false
                    val r = resumeDraft()
                    if (r != null) {
                        steps += LitePrompt.Step("{\"action\":\"resume_send\"}", forModelText(tidy(r.text)) + if (r.sent) "\n" + NetRetry.RESUMED else "")
                        if (r.denied) return finish(saidNo())
                        if (r.sent) {
                            sent = true
                            draft = null
                            if (!SendTask.moreAfterSend(task)) return finish("")
                        }
                        continue
                    }
                }
                recovered = false
                // r36 item 3 (phone run 29: a final message was an internal instruction): the done answer keeps only the
                // model's sentences for the user, never Maya's instructions, JSON or its notes to itself
                val action = LitePrompt.parse(answer)?.let { a -> if (a.kind == "done") a.copy(answer = SummaryText.clean(a.answer)) else a }
                if (action == null) {
                    // AG-1, phone test 16 (Apple Store's buy page: 6 of the model's last 8 answers unusable, the run quit):
                    // two unusable answers in a row on one store skip that store ("couldn't read"); the run goes on
                    val cur = queue?.current()
                    if (cur != null) {
                        if (missStore != cur) {
                            missStore = cur
                            storeMisses = 0
                        }
                        if (++storeMisses >= STORE_MISSES) {
                            skipStore(cur, steps)
                            misses = 0
                            markupMisses = 0
                            continue
                        }
                    }
                    // AG-1, phone test 14: a tool call written as text Maya can't read: asked once for a JSON action,
                    // then the run ends with plain words (the markup itself is never shown)
                    val markup = ToolCallText.hasMarkup(answer)
                    if (markup && ++markupMisses >= 2) return giveUp(ToolCallText.GAVE_UP)
                    if (++misses >= 3) return giveUp(if (cloud) "The model didn't give a step Maya could use. Try another model in Settings, under Quick helper."
                    else "The model on this phone didn't give a step Maya could use. Try a bigger model, or ask in fewer words.")
                    steps += if (markup) LitePrompt.Step(ToolCallText.PLACEHOLDER, ToolCallText.RETRY)
                    else LitePrompt.Step(answer.trim().take(200), LitePrompt.NOT_UNDERSTOOD)
                    lastKind = null // (nothing happened on the phone: no new picture)
                    continue
                }
                misses = 0
                markupMisses = 0
                storeMisses = 0
                if (action.notes.isNotBlank()) notes = LitePrompt.cut(forModelText(action.notes.trim()), LitePrompt.NOTES_CHARS)
                if (action.kind == "done") {
                    // AG-1, r28 (item 6): before the run ends, the user is asked about each step the screen didn't confirm
                    if (!web) askAboutUnclear(all = true)
                    if (stopped()) return stop()
                    // r31: a Keep note the model typed is checked in Keep's saved note before the run is judged
                    proveTypedKeepNote()
                    if (stopped()) return stop()
                    // AG-1, phone test 22: a mail whose steps before Send are settled is sent before the run ends
                    sendWhenDue()?.let { o ->
                        if (stopped()) return stop()
                        if (o.denied) return finish(saidNo())
                        // (r28: the mail that went counts as sent: no "nothing was sent" that sends the picture again)
                        if (o.sent) sent = true
                    }
                    // AP-1, phone test 19b: a send that the phone shows went is recorded before the done is judged
                    if (!sent && !web && (attempt != null || unconfirmed != null) && goneNow(settle = true)) {
                        sent = true
                        draft = null
                    }
                    // AG-1, r28: a task with a checklist is judged by it alone: every part done ends the run; a part left
                    // gets one "not finished" with what is left and what is done. ("Your last step didn't work" and
                    // "nothing was sent" sent the model round the whole task again after its parts were done.)
                    val clOn = checklistOn().also { if (it) syncChecklist() }
                    val clWhy = if (!clOn) null else if (checklist().next() != null && !admitsFailure(action.answer)) "parts" else ""
                    val why = when {
                        clWhy == "parts" -> "parts"
                        // (AP-1, phone test 14: a text that went is the task's result; a later step's failure doesn't undo it)
                        !clOn && lastFailed && !admitsFailure(action.answer) && !(sent && !SendTask.moreAfterSend(task)) -> "failed"
                        // AG-1, phone test 21: a mail opened, not sent yet
                        !clOn && mailTo != null && !mailSent && !admitsFailure(action.answer) -> "mail"
                        !clOn && wantsSend(task) && !sent && !mailSent && !admitsFailure(action.answer) -> "unsent"
                        // AG-1, phone test 12: "use the calculator" answered from the model's own maths
                        HiddenScreen.wantsApp(task) && !sawApp && !sent && !admitsFailure(action.answer) -> "noapp"
                        // AG-1, phone test 13: "Calculator 17×23" typed but = never pressed, 391 from the model's maths
                        !web && acted > 0 && !admitsFailure(action.answer) &&
                            FinishInApp.resultMissing(task, action.answer, lastRaw) -> "unshown"
                        // AG-1, phone test 15: the number read from Calculator's preview line, "=" never pressed
                        !web && calcTyped && !equalsPressed && !admitsFailure(action.answer) && FinishInApp.calcTask(task) &&
                            (FinishInApp.numbers(action.answer) - FinishInApp.numbers(task)).isNotEmpty() -> "noequals"
                        // AG-1, PC-5, phone test 13: "accessibility isn't connected" while the screen steps worked
                        !screenGone && FinishInApp.claimsNoAccess(action.answer) -> "access"
                        // AG-1, phone test 14: a price table with a store still missing (or none at all)
                        PriceTable.wanted(task) && (table.isEmpty() || table.missing(task).isNotEmpty()) -> "rows"
                        else -> null
                    }
                    if (why != null && refused < 1) { // told once; the model may still put it right
                        refused++
                        steps += LitePrompt.Step(compact(action), when (why) {
                            "failed" -> "Not finished: your last step didn't work (${LitePrompt.cut(plain(lastWhy), 120)}). Try another way, or use done and say it didn't work."
                            "noapp" -> HiddenScreen.NO_APP_SEEN
                            "unshown" -> FinishInApp.NOT_SHOWN
                            "noequals" -> FinishInApp.NO_EQUALS
                            "access" -> FinishInApp.ACCESS_IS_ON
                            "rows" -> PriceTable.rowsMissing(table, task)
                            "parts" -> forModelText(checklist().notFinished())
                            "mail" -> "Not finished: the mail isn't sent yet." + mailLeft().let { l ->
                                if (l.isEmpty()) " Use send_mail, or use done and say why you can't." else " Before send_mail: " + l.joinToString("; ") { MailTask.said(it) } + "." }
                            else -> if (PriceTable.wanted(task)) "Nothing was sent yet. Use share_table to send the table, or use done and say why you can't."
                            else "Nothing was sent or called yet. Use send_sms, whatsapp or call, or use done and say why you can't."
                        })
                        continue
                    }
                    // AG-1, phone test 15: a price table ended without its send (or with stores never checked):
                    // Maya marks those stores and sends the table itself (its card asks the user first)
                    if ((why == "unsent" || why == "rows") && finishTable(action.answer)) return
                    return finish(when (why) {
                        "failed" -> "I couldn't finish this. The last step didn't work: " + LitePrompt.cut(plain(lastWhy), 200)
                        "unsent" -> "I couldn't do this: nothing was sent or called."
                        "mail" -> "The mail wasn't sent. " + action.answer
                        "noapp" -> HiddenScreen.NO_APP_ANSWER
                        "unshown" -> FinishInApp.NOT_SHOWN_ANSWER
                        "noequals" -> FinishInApp.NO_EQUALS_ANSWER
                        "access" -> FinishInApp.ACCESS_IS_ON_ANSWER
                        "rows" -> withScreen(action.answer.ifBlank { "Done." }, acted > 0)
                        else -> withScreen(action.answer.ifBlank { "Done." }, acted > 0)
                    })
                }
                // AG-1, phone test 13: the quick helper never opens a terminal app for commands (Maya's Linux runs them)
                if (action.kind == "open_app" && FinishInApp.blocksTerminal(action.args.optString("name"), task)) {
                    return finish(FinishInApp.TERMINAL_ANSWER)
                }
                // AG-1, phone test 11: the same app or link a third time is a loop: not opened, the model is told
                // (SM-1: not with fewer checks on: a loop is no safety matter, the model is told by the screen)
                val opened = if ((action.kind == "open_app" || action.kind == "open_url") && app.maya.approvals.SafetyMode.stopsRepeats())
                    loops.beforeOpen(action.kind, action.args.optString(if (action.kind == "open_app") "name" else "url")) else null
                stepsTaken = steps.size
                // AG-1, phone test 12: what a tap is about to press (a Send or a Call button in an app)
                val target = tapTarget(action)
                // AG-1, phone test 15: the same step (the same tool on the same target) again and again, or back and
                // forth between two: not done, the model is told (a different step always goes ahead)
                // AP-1, phone test 16 (Send pressed three times for one SMS, then the contact's details opened): a Send
                // press after the message went, and the contact's details in a text task, don't happen
                // (AG-1, phone test 21: Gmail's Send is Maya's own send_mail, with its own checks: not a chat's Send)
                val sendTap = target != null && isSendItem(target) && !gmailSendItem(target)
                val typedBefore = if (sendTap) typedNow() else null
                // AP-1, phone test 19b: Send again while an earlier press of these words isn't confirmed: the phone's
                // sent box and the screen (after a moment) are read first; gone means the run ends, no second press
                // (that press raced the app turning Send into a microphone)
                if (sendTap && !sent && !web && !rechecked && (attempt != null || unconfirmed != null) && sameWords(typedBefore)) {
                    rechecked = true
                    if (goneNow(settle = true)) {
                        sent = true
                        draft = null
                        if (!SendTask.moreAfterSend(task)) return finish("")
                        steps += LitePrompt.Step(compact(action), SendTask.SENT_NOTE)
                    } else {
                        // (the screen was read again: the item numbers the model used are an older read's, so this
                        // press doesn't happen; the model sees the newest list)
                        steps += LitePrompt.Step(compact(action), SEND_RECHECK)
                    }
                    continue
                }
                // AP-1, phone test 23: a task that isn't a call never opens or taps in the Phone, Dialer or Contacts app
                // AG-1, r28: a step of a part the checklist shows done isn't done again ("Already done: … Go on with: …")
                val doneNo = if (opened == null) doneRefusal(action) else null
                val msgNo = if (opened == null) doneNo ?: messageRefusal(action, target, sendTap, typedBefore) ?: phoneRefusal(action, target)
                    ?: pictureAgainRefusal(target) ?: noteRefusal(target) ?: gmailViewRefusal(target) else null
                // AP-1, phone test 23: was a call showing before this step (then a call after it isn't Maya's doing)
                val callBefore = !web && screen?.let { callShowing(it) } == true
                val stepStart = System.currentTimeMillis() // SM-1: a call approved after this is the user's
                val rkey = if (opened == null && msgNo == null) repeatKey(action, target) else null
                // (SM-1: repeats aren't refused with fewer checks on; a done part still is, by the checklist)
                val repeat = rkey?.takeIf { app.maya.approvals.SafetyMode.stopsRepeats() }?.let { repeats.check(it) }?.let { RepeatGuard.helperNote(it) }
                val loop = opened ?: msgNo ?: repeat
                val again = if (callPlaced) afterCall(action) else null
                lastWho = null
                val out = if (loop != null) Outcome(loop) else again ?: try {
                    perform(action)
                } catch (e: Exception) {
                    Outcome("ERROR: " + (e.message ?: e.javaClass.simpleName), failed = true)
                }
                clock?.actionDone(action.kind)
                // AG-1, phone test 10: Stop during the step (a card that waited, a tap): nothing more after it
                if (stopped()) return stop()
                // PC-5, phone test 13: no accessibility service: nothing more can work; the user is told how to fix it
                if (screenGone) return finish(ScreenGate.CHAT_TEXT)
                if (action.kind == "screenshot" && !out.failed) {
                    lastShot = ScreenshotShare.shareName(out.text)
                    lastShotStep = steps.size
                }
                // AG-1, phone test 15: a tap on a text box that already has the focus changed nothing: type now
                val focusNote = if (loop == null && target != null && target.editable && !out.failed &&
                    (out.text.contains(NOTHING_CHANGED) || "focused" in target.flags)) "\n" + RepeatGuard.focusedNote(target.label.ifEmpty { target.hint }) else ""
                steps += LitePrompt.Step(compact(action), forModelText(tidy(out.text)) + focusNote)
                lastKind = action.kind
                lastRefused = loop != null
                // AG-1, phone test 20: a note task's words typed in the notes app (the answer says only what was made)
                if (action.kind == "type" && !out.failed && !web && loop == null && NoteTask.applies(task) &&
                    NoteTask.typedIt(task, action.args.optString("text"))) {
                    noteApp = screen?.front?.pkg ?: currentApp
                    // r31: in Keep only the saved note proves it (proveTypedKeepNote); another notes app as before
                    noteTyped = true
                    keepSeen = null
                    if (keepApp(noteApp)) noteMade = false else noteMade = true
                }
                stepLine(action, out, target)?.let { stepLines += it }
                if (loop == null && rkey != null) {
                    // (a tap that failed is the browser question's to count: Fallback.FAILED_TAPS)
                    repeats.record(rkey, changedScreen = !out.text.contains(NOTHING_CHANGED))
                    calcKey(action, target, out)
                }
                // (the phone tools' own repeat check refused it: counted the same way)
                // (AG-1, r28: a done part asked for again is told what is next; three of those in a row end the run)
                if (doneNo != null) {
                    if (++doneRefusals >= DONE_REFUSALS) return wrapUp(earlierSafe, steps, RepeatGuard.FINAL_CALL, RepeatGuard.STOPPED_HEAD)
                } else {
                    doneRefusals = 0
                    if (repeat != null || msgNo != null || out.text.trim().startsWith(RepeatGuard.TOOLS_PREFIX)) {
                        if (++repeatRefusals >= 2) return wrapUp(earlierSafe, steps, RepeatGuard.FINAL_CALL, RepeatGuard.STOPPED_HEAD)
                    } else if (opened == null) repeatRefusals = 0
                }
                if (again == null && loop == null) record(action, out, target)
                if (out.denied) return finish(saidNo())
                // AG-1, phone test 22: the steps before Send are settled: Maya presses Gmail's Send itself, once
                if (loop == null && action.kind in MAIL_STEPS) sendWhenDue()?.let { o ->
                    steps += LitePrompt.Step(MAYA_SEND, forModelText(tidy(o.text)))
                    if (stopped()) return stop()
                    if (o.denied) return finish(saidNo())
                    if (o.sent) sent = true
                }
                // AG-1, phone test 22: every step the mail task asked for is done (Send last): the run ends here
                if (loop == null && allAskedDone()) return finish("")
                // AG-1, r28 (item 6): a result the screen didn't confirm: one more try for a step that sends nothing,
                // else (and after that try) the user is asked whether it worked; never a silent repeat
                if (loop == null && !web) askAboutUnclear(all = false)?.let { said ->
                    if (stopped()) return stop()
                    val last = steps.removeAt(steps.size - 1)
                    steps += last.copy(result = last.result + "\n" + forModelText(said))
                    sendWhenDue()?.let { o ->
                        steps += LitePrompt.Step(MAYA_SEND, forModelText(tidy(o.text)))
                        if (stopped()) return stop()
                        if (o.denied) return finish(saidNo())
                        if (o.sent) sent = true
                    }
                    if (allAskedDone()) return finish("")
                }
                if (stopped()) return stop()
                // AG-1, r28: every part on the checklist is done (Maya saw each on the phone) and it holds the whole
                // task: the run ends here, with Maya's summary (the model gets no more steps to start anything again)
                if (loop == null && checklistFinished()) return finish("")
                // AP-1, phone test 19b: a guard said the message already went ("use done"): the run ends here, with
                // what the phone shows (the model doesn't get the run back to wander and then say "nothing was sent")
                if (!sent && !web && !SendTask.moreAfterSend(task) && MessageGuard.wentRefusal(out.text) &&
                    (MessageGuard.recordedRefusal(out.text) || attempt != null || unconfirmed != null || sentMsgs.any || log.anyDone)) {
                    return endAfterGone(out.text)
                }
                // AG-1, phone test 18: once the table went, the run ends here with Maya's own answer, built from the
                // table's rows (the model takes no more steps, so it never takes over the share or retells the rows)
                if (tableShared && out.sent && PriceTable.wanted(task)) return finish("")
                // AP-1, phone test 16: the model's own Send press counts only once the box emptied; then a one-message
                // task ends there (no more presses, no detours), else the model is told it went
                var looked = false
                if (sendTap && again == null && loop == null && !out.failed) {
                    looked = true
                    if (confirmSendTap(target!!, typedBefore)) {
                        sent = true
                        if (!SendTask.moreAfterSend(task)) return finish("")
                        val last = steps.removeAt(steps.size - 1)
                        steps += last.copy(result = last.result + "\n" + MessageGuard.SENT_NOW)
                    } else if (!typedBefore.isNullOrBlank()) {
                        val last = steps.removeAt(steps.size - 1)
                        steps += last.copy(result = last.result + "\n" + MessageGuard.STILL_IN_BOX)
                    }
                }
                lastFailed = out.failed
                lastWhy = out.text
                if (out.sent) sent = true
                if (sent) draft = null
                // AP-1, phone test 14 (the SMS went at step 1, then the helper wandered into the contact's details and
                // tried again): a text Maya confirmed is recorded, and the task ends there unless it asks for more
                if (again == null && loop == null && out.sent && !out.failed && (action.kind == "send_sms" || action.kind == "whatsapp")) {
                    if (!SendTask.moreAfterSend(task)) return finish("")
                    val last = steps.removeAt(steps.size - 1)
                    steps += last.copy(result = last.result + "\n" + SendTask.SENT_NOTE)
                }
                // AG-1, phone test 12: a call is placed: hung up after the wait the task asks for, and the task ends
                // there unless it asks for more (then the Phone app is never opened again)
                val placed = again == null && loop == null && !out.failed && !out.denied &&
                    ((action.kind == "call" && out.sent) || (target != null && LiteScreen.isCall(target)))
                if (placed && !callPlaced) {
                    callPlaced = true
                    CallTask.hangUpAfterMs(task)?.let { hangUp(it) }
                    if (stopped()) return stop()
                    if (!CallTask.moreAfterCall(task)) return finish("")
                    val last = steps.removeAt(steps.size - 1)
                    steps += last.copy(result = last.result + "\n" + CallTask.PLACED_NOTE)
                }
                if (action.kind != "ask_ok" && action.kind != "add_row") acted++
                // the screen as it is after this step: what the model sees next, and what its numbers mean
                // (add_row only writes Maya's table: the screen is as it was)
                if (!looked && action.kind != "ask_ok" && action.kind != "read_screen" && action.kind != "add_row" && !out.read && loop == null) {
                    if (web) lookPage() else look()
                }
                // AP-1, phone test 23, defence in depth: a call that started with this step in a task that isn't a call
                // is ended at once, and the model is told
                if (!web && loop == null && action.kind in CALL_RISK && endUnapprovedCall(callBefore, stepStart)) {
                    val last = steps.removeAt(steps.size - 1)
                    steps += last.copy(result = last.result + "\n" + app.maya.approvals.CallSafety.ENDED)
                }
                // AG-1, phone test 16: words typed in WhatsApp for a send task (a share in progress until Send goes)
                if (action.kind == "type" && !out.failed && !web && !sent && wantsSend(task) && screen?.front?.pkg?.contains("whatsapp") == true) {
                    draft = action.args.optString("text").trim().takeIf { it.isNotEmpty() }
                    draftWho = StoreResearch.contact(task) ?: lastWho
                }
                // AG-1, phone test 11: the same screen three steps in a row: the model is told to try another way
                if (loop == null && action.kind != "ask_ok" && action.kind != "add_row") loops.afterStep(shownNow())?.let { said ->
                    val last = steps.removeAt(steps.size - 1)
                    steps += last.copy(result = last.result + "\n" + said)
                }
                // AG-1, phone test 15: the store in work used up its slice (or keeps going round): the run moves on
                queueCheck(action, steps)
                // AG-1, AP-1, phone test 12: App Lock over the app: the user unlocks it, or it's skipped
                if (!web && currentApp != null && screen?.let { AppLock.locked(it) } == true && !out.denied) {
                    if (appLocked(steps)) return
                    continue
                }
                // AG-1, AP-1: an app Maya can't open or use: ask the user about the browser (or the Play Store)
                val trouble = trouble(action, out)
                if (trouble != null) {
                    if (offer(trouble, steps)) return
                    lastFailed = false // (AG-9: it goes on, installed or on the web version: that step is past)
                }
            }
            wrapUp(earlierSafe, steps)
        } catch (e: Exception) {
            // AG-1, phone test 10: Stop closes the model's request, which throws here: that is a stop, not a failure
            when {
                stopped() -> stop()
                // AG-1, phone test 16: a minute without the network: the table goes (Maya's own card asks), else the
                // chat says plainly what wasn't sent
                NetRetry.transient(e) -> networkGone()
                else -> fail(e.message ?: if (cloud) "The model stopped answering." else "The model on this phone stopped answering.")
            }
        }
    }

    /**
     * AG-1, phone test 16: asks the model, and where the request fails for the network's sake (DNS, a timeout, a reset,
     * the service's 5xx) asks again after 2, 5, 10, 20 and 20 s, the run's state kept: the same step goes on once the
     * network is back ([recovered] is then set). [build] makes the messages again for each try. Throws what the last
     * try threw, at once on Stop or on a failure that isn't the network's.
     */
    private fun askModel(image: String? = null, build: () -> List<Pair<String, String>>): String {
        var tries = 0
        while (true) {
            try {
                val a = callModel(build(), image)
                if (tries > 0) {
                    recovered = true
                    emit(event("maya_step").put("text", NetRetry.BACK))
                }
                return a
            } catch (e: Exception) {
                if (stopped() || !NetRetry.transient(e) || tries >= NetRetry.DELAYS_MS.size) throw e
                val wait = NetRetry.DELAYS_MS[tries++]
                emit(event("maya_step").put("text", NetRetry.waiting(wait, tries)))
                if (!waitUnlessStopped(wait)) throw e
            }
        }
    }

    /**
     * AG-1, r28: one model request, with the picture of the screen when there is one and the model takes pictures. A
     * service that says it can't read pictures turns them off for the rest of the run, and the same request goes again
     * with words only.
     */
    private fun callModel(messages: List<Pair<String, String>>, image: String?): String {
        val v = vision
        if (image == null || v == null || imagesOff) return model(messages)
        return try {
            v(messages, ScreenToModel.dataUrl(image))
        } catch (e: Exception) {
            if (stopped() || !ScreenToModel.unsupported(e)) throw e
            imagesOff = true
            say(ScreenToModel.OFF_NOTE)
            model(messages)
        }
    }

    /** r31: the run's step history (tests: it holds words only, never picture data). */
    private var history: List<LitePrompt.Step> = emptyList()
    val stepHistory: List<LitePrompt.Step> get() = history

    /** AG-1, r28: pictures are off for this run (the model can't read them). */
    private var imagesOff = false

    /** AG-1, r28: the last step's action, and whether a guard refused it (no picture after either). */
    private var lastKind: String? = null
    private var lastRefused = false

    /** Pictures of the screen sent with the run's requests (tests). */
    var picturesSent = 0
        private set

    /**
     * AG-1, r28: the picture of the screen for the next request (its base64 JPEG), or null: none after a step that changed
     * nothing, in Maya's own browser (its page words are enough), on a private screen (the tool gives none), with
     * pictures off or no model that takes them.
     */
    private fun screenPicture(): String? {
        if (vision == null || !cloud || stopped()) return null
        if (!ScreenToModel.wanted(lastKind, web, lastRefused, imagesOff)) return null
        val r = try {
            tool(ScreenToModel.TOOL, JSONObject().put("width", ScreenToModel.WIDTH).put("quality", ScreenToModel.QUALITY))
        } catch (e: Exception) {
            return null
        }
        return ScreenToModel.picture(r)?.also { picturesSent++ }
    }

    /** Waits [ms] in short pieces; false when the user pressed Stop meanwhile. */
    private fun waitUnlessStopped(ms: Long): Boolean {
        var left = ms
        while (left > 0) {
            if (stopped()) return false
            val piece = minOf(left, 500L)
            try {
                sleep(piece)
            } catch (e: InterruptedException) {
                return false
            }
            left -= piece
        }
        return !stopped()
    }

    /**
     * AG-1, phone test 16: the network came back while the run's message was typed in WhatsApp: WhatsApp is still in
     * front with those words in its box, so Maya taps its Send (Guard asks where no OK covers it). Null when there is
     * nothing to resume there (the model goes on as usual).
     */
    private fun resumeDraft(): Outcome? {
        val words = draft ?: return null
        val s = look()
        if (s.front?.pkg?.contains("whatsapp") != true || !s.boxHolds(words)) return null
        val send = s.sendButton() ?: return Outcome(READ_MARK + "The message is still typed in WhatsApp, but Maya couldn't find its Send button. Tap Send (tap_text).", failed = true)
        emit(event("maya_step").put("text", "The connection is back: sending the message that was typed in WhatsApp."))
        val t = tapItem(send)
        if (t.denied || t.failed) return t
        val after = look()
        if (after.boxHolds(words)) return Outcome(READ_MARK + "Send was tapped, but the message is still in WhatsApp's box: it may not have gone.", failed = true)
        log.add(ActionLog.Kind.SEND_TAP, "WhatsApp", true)
        return Outcome(READ_MARK + "Sent the message that was typed in WhatsApp.", sent = true)
    }

    /**
     * AG-1, phone test 16: the model gave no usable step (or the network didn't come back): a price table with rows
     * still ends with the table (sent where the task asks, Maya's card first), never only an error.
     */
    private fun giveUp(why: String) {
        if (PriceTable.wanted(task) && !table.isEmpty()) {
            if (finishTable(why)) return
            return finish(why)
        }
        fail(why)
    }

    /** AG-1, phone test 16: the network stayed down for about a minute of tries. */
    private fun networkGone() {
        val who = draft?.let { draftWho ?: "the contact" }
        val why = NetRetry.gaveUp(who)
        if (who == null && PriceTable.wanted(task) && !table.isEmpty()) {
            if (finishTable(why)) return
        }
        fail(why)
    }

    /**
     * AG-1, phone test 16: the store in work gave the model a page it couldn't answer for twice in a row: it is marked
     * "couldn't read" and the model goes on with the next store (the run never quits for one store).
     */
    private fun skipStore(key: String, steps: MutableList<LitePrompt.Step>) {
        val q = queue ?: return
        val store = PriceTable.display(key)
        if (table.all.none { StoreResearch.keyOf(it.store) == key && it.found }) table.put(PriceTable.Row(store, "", "", "", PriceTable.COULDNT_READ))
        q.finish(key, PriceTable.COULDNT_READ)
        missStore = null
        storeMisses = 0
        loops.reset()
        val said = "Skipped $store: the model couldn't read its page, so Maya marked it \"${PriceTable.COULDNT_READ}\"."
        emit(event("maya_step").put("text", said))
        steps += LitePrompt.Step("(no usable step)", said + nextLine())
    }

    /** What the model sees of the screen (or the web page) now, before masking. */
    private fun shownNow(): String? {
        val full = if (cloud) LitePrompt.CLOUD_SCREEN_CHARS else LitePrompt.SCREEN_CHARS
        if (!web) return screen?.compact(full)
        // AG-1, phone test 16: after an answer Maya couldn't use on a store, less of its page
        val max = if (queue != null && storeMisses > 0) minOf(full, StorePage.TIGHT_CHARS) else full
        val p = viewPage() ?: return null
        if (p.url != pageUrl) { // (another page: shown from its top)
            pageUrl = p.url
            pageOffset = 0
        }
        // AG-1, phone test 15: Maya's list of the store's products (read from this page) above the page itself
        val list = listStore?.takeIf { listUrl != null && listUrl == p.url }?.let { StoreResearch.block(it, query, found[it].orEmpty()) }
        if (list == null) return p.window(pageOffset, max)
        return list + "\n\n" + p.window(pageOffset, maxOf(1500, max - list.length))
    }

    /**
     * AG-1, phone test 16: the page as the model reads it: in store research a long store page is cut down to the
     * product's parts ([StorePage]: name, prices, options, specs; no menus or footer), its item numbers kept.
     */
    private fun viewPage(): LitePage? {
        val p = page ?: return null
        if (queue == null || StoreResearch.keyOfUrl(p.url) == null || !StorePage.heavy(p.body)) return p
        return LitePage.parse(StorePage.compact(p.text))
    }

    /** AG-1, phone test 15: how far one scroll moves the part of the page the model reads. */
    private fun scrollPage(up: Boolean) {
        val p = viewPage() ?: return
        val shift = ((if (cloud) LitePrompt.CLOUD_SCREEN_CHARS else LitePrompt.SCREEN_CHARS) * 0.8).toInt()
        val end = maxOf(0, p.body.length - shift / 2)
        pageOffset = if (up) maxOf(0, pageOffset - shift) else minOf(end, pageOffset + shift)
    }

    /**
     * AG-1, phone test 11: the step budget or the time cap ran out without an answer. The model is asked once more,
     * for done with what it found so far (the table so far); without one, its notes are the answer. Only with neither
     * does the run end empty.
     */
    private fun wrapUp(earlier: String, steps: MutableList<LitePrompt.Step>, ask: String = QuickBudget.LAST_CALL,
                       head: String = QuickBudget.CUT_SHORT) {
        if (stopped()) return stop()
        // AG-1, phone test 22: a mail whose steps before Send are settled is sent before the run ends
        sendWhenDue()?.let { o ->
            if (stopped()) return stop()
            if (o.denied) return finish(saidNo())
            steps += LitePrompt.Step(MAYA_SEND, forModelText(tidy(o.text)))
        }
        val answer = try {
            syncChecklist()
            LitePrompt.parse(askModel { LitePrompt.messages(task, earlier, steps, forModel(shownNow()), cloud, web, notesNow(), ask, checklistBlock()) })
        } catch (e: Exception) {
            null
        }
        if (stopped()) return stop()
        if (answer != null && answer.notes.isNotBlank()) notes = LitePrompt.cut(forModelText(answer.notes.trim()), LitePrompt.NOTES_CHARS)
        // r36 item 3: only the model's sentences for the user (no instructions, JSON or notes to itself)
        val said = SummaryText.clean(answer?.takeIf { it.kind == "done" }?.answer)
        val noted = SummaryText.clean(notes)
        // AG-1, phone test 15: out of steps or time with the table found but not sent: Maya sends it (its card asks)
        if (PriceTable.wanted(task) && !table.isEmpty() && finishTable(if (said.isNotEmpty()) head + said else "")) return
        // AG-1, phone test 15: the run always ends with an answer in the chat (never only "stopped")
        val budget = ask == QuickBudget.LAST_CALL
        when {
            said.isNotEmpty() -> finish(head + said)
            noted.isNotBlank() -> finish(if (budget) QuickBudget.fromNotes(noted) else head + "What I noted so far:\n\n" + noted.trim())
            else -> finish(RepeatGuard.summary(task, steps.map { it.action },
                if (budget) "I reached my step limit before finishing." else RepeatGuard.LOOP_HEAD))
        }
    }

    /**
     * AG-1, phone test 15: what makes two steps the same for the repeat check: the same tool on the same target (a
     * tap by number or by label on one item is one target). Null for steps that go over a list or a page (scroll,
     * back, find, reading) or that have their own checks (open_app, sends, the price table, done).
     */
    private fun repeatKey(a: LitePrompt.Action, target: LiteScreen.Item?): String? = when (a.kind) {
        "tap", "tap_text" -> if (target != null) "tap:${target.label}@${target.x},${target.y}" else a.kind + ":" + a.args
        "type" -> "type:" + a.args.optString("text").trim() + if (a.args.optBoolean("submit")) "⏎" else ""
        "tap_keys", "home", "search_store" -> a.kind + ":" + a.args
        else -> null
    }

    /** AG-1, phone test 15: a calculation's keys and its "=" (what a done for it needs). */
    private fun calcKey(a: LitePrompt.Action, target: LiteScreen.Item?, out: Outcome) {
        if (out.failed || out.denied || web || !FinishInApp.calcTask(task)) return
        when {
            target != null && FinishInApp.isEquals(target) -> if (calcTyped) equalsPressed = true
            target != null && FinishInApp.isCalcInput(target) -> {
                calcTyped = true
                equalsPressed = false
            }
            a.kind == "type" -> {
                calcTyped = true
                equalsPressed = false
            }
        }
    }

    /**
     * AG-1, phone test 15: presses calculator keys by their labels, in order, in one step (×, "multiply" and the like
     * are one key). Stops at a key that isn't on the screen or a tap that didn't work, and says how far it got.
     */
    private fun tapKeys(keys: JSONArray): Outcome {
        if (keys.length() == 0) return Outcome("Give the keys to press, for example [\"1\",\"7\",\"=\"].", failed = true)
        if (keys.length() > MAX_KEYS) return Outcome("At most $MAX_KEYS keys in one tap_keys.", failed = true)
        var s = screen ?: look()
        if (AppLock.locked(s)) return Outcome(AppLock.NEVER_TYPE, failed = true)
        val done = ArrayList<String>()
        fun said(): String = if (done.isEmpty()) "Pressed nothing" else "Pressed " + done.joinToString(" ")
        for (i in 0 until keys.length()) {
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            val k = keys.optString(i).trim()
            if (k.isEmpty()) continue
            var item = FinishInApp.keyItem(s, k)
            if (item == null) { // (the app may have moved its keys: read it again once)
                s = look()
                item = FinishInApp.keyItem(s, k)
            }
            if (item == null) return Outcome(said() + ". There's no key \"$k\" on the screen now: use the labels in the newest list.",
                failed = done.isEmpty())
            val key = item
            val r = guarded(key.label, s.front?.title ?: currentApp ?: "the app") { tapItem(key) }
            if (r.failed || r.denied) return Outcome(said() + ". The \"$k\" key didn't work: " + plain(r.text).lineSequence().first(),
                failed = true, denied = r.denied)
            done += k
            if (FinishInApp.calcTask(task) && !web) {
                if (FinishInApp.isEquals(key)) {
                    if (calcTyped) equalsPressed = true
                } else if (FinishInApp.isCalcInput(key)) {
                    calcTyped = true
                    equalsPressed = false
                }
            }
        }
        return Outcome(said() + ".")
    }

    /** An outcome whose action read the screen itself at its end (no second read). */
    private val Outcome.read: Boolean get() = text.startsWith(READ_MARK)

    // ------------------------------------------------------------------ AG-1, phone test 12: what steps came to

    /** The item a tap or tap_text is about to press on the newest read (not in the browser), or null. */
    private fun tapTarget(a: LitePrompt.Action): LiteScreen.Item? {
        if (web || (a.kind != "tap" && a.kind != "tap_text")) return null
        // (phone test 16: the first step of a run reads the screen here, so its target is known too)
        val s = screen ?: look()
        return when (a.kind) {
            // (phone test 19b: in a text task a tap by place is what is at that place, so its checks apply)
            "tap" -> if (a.args.has("id")) s.byId(a.args.optInt("id"))
            else if (TaskIntent.textOnly(task) && a.args.has("x") && a.args.has("y")) s.near(a.args.optInt("x"), a.args.optInt("y"))
            else null
            "tap_text" -> s.find(a.args.optString("text"))
            else -> null
        }
    }

    /**
     * Records what a call, text or screenshot step came to (and a Call button the model tapped itself in an app). A
     * Send the model tapped itself is recorded once Maya saw the box empty ([confirmSendTap], phone test 16).
     */
    private fun record(a: LitePrompt.Action, out: Outcome, target: LiteScreen.Item?) {
        val ok = out.sent && !out.failed && !out.denied
        val why = if (ok) "" else plain(out.text).lineSequence().firstOrNull().orEmpty()
        val who = lastWho ?: a.args.optString("contact")
        when (a.kind) {
            "call" -> log.add(ActionLog.Kind.CALL, who, ok, why, if (ok) now() else 0L)
            "send_sms" -> log.add(ActionLog.Kind.SMS, who, ok, why, if (ok) now() else 0L)
            "whatsapp" -> log.add(ActionLog.Kind.WHATSAPP, who, ok, why, if (ok) now() else 0L)
            // (a "screenshot of the table" went as share_table, which records its own sends)
            "send_screenshot" -> if (!(PriceTable.tableShot(task) && !table.isEmpty())) log.add(ActionLog.Kind.SCREENSHOT, who, ok, why)
            "tap", "tap_text" -> if (target != null && !out.failed && !out.denied && !isSendItem(target) && LiteScreen.isCall(target)) {
                val app = currentApp?.let { AppFinder.displayName(it) } ?: screen?.front?.title ?: "the app"
                log.add(ActionLog.Kind.CALL_TAP, app, true)
            }
        }
    }

    // ------------------------------------------------------------------ AP-1, phone test 16: one press of Send

    /** What went in this run: Maya's own sends and the Send presses after which the box was empty. */
    private val sentMsgs = SentMessages()

    /** Who the run's newest text went (or was going) to, as the chat shows them. */
    private var lastTextTo: String? = null

    /** A Send button (by its words; in a text task also the unnamed icon beside the box). */
    private fun isSendItem(t: LiteScreen.Item): Boolean =
        LiteScreen.isSend(t) || (TaskIntent.textOnly(task) && screen?.sendButton()?.id == t.id)

    /** The words in the message box on the newest read (null: none, or only its hint). */
    private fun typedNow(): String? = screen?.textBox()?.takeIf { "hint" !in it.flags }?.text?.trim()?.takeIf { it.isNotEmpty() }

    /** Who the open chat is with: its title, unless that is the app's own name. */
    private fun chatWith(s: LiteScreen?): String? {
        val title = s?.front?.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val app = currentApp?.let { LiteScreen.norm(AppFinder.displayName(it)) }
        val t = LiteScreen.norm(title)
        if (t == app || t in APP_TITLES) return null
        return title
    }

    /**
     * AP-1, phone test 23 (a Gmail task cut off before its address: Maya opened the Phone app to look for one and
     * tapped a favourite tile, which dialled): in a task that doesn't ask for a call, the Phone, Dialer and Contacts
     * apps aren't opened, and nothing in them is tapped, typed or swiped (End call aside). Null: the step may go on.
     */
    private fun phoneRefusal(a: LitePrompt.Action, target: LiteScreen.Item?): String? {
        // SM-1: with fewer checks on the Phone apps open like any other (a call there gets the contact's card)
        if (web || !app.maya.approvals.SafetyMode.strict() || !app.maya.approvals.CallSafety.blocks(task)) return null
        return when (a.kind) {
            "open_app" -> app.maya.approvals.CallSafety.openRefusal(task, a.args.optString("name"))
            "tap", "tap_text", "tap_keys", "swipe", "type" -> {
                val s = screen ?: return null
                val pkg = target?.let { s.windows.getOrNull(it.window)?.pkg } ?: s.front?.pkg
                app.maya.approvals.CallSafety.tapRefusal(task, pkg, listOf(target?.text, target?.desc))
            }
            else -> null
        }
    }

    /** A call is on the screen (the in-call app, or an End call button in a Phone app). */
    private fun callShowing(s: LiteScreen): Boolean {
        val pkg = s.front?.pkg
        return (app.maya.approvals.CallSafety.inCallApp(pkg) || app.maya.approvals.CallSafety.phoneApp(pkg)) && s.endCallButton() != null
    }

    /**
     * AP-1, phone test 23: a call showing now that wasn't before Maya's step, in a task that isn't a call
     * ([app.maya.approvals.CallSafety.unapprovedCall]): ended (Android's call control, else the End call button) and
     * recorded. True when one was found.
     */
    private fun endUnapprovedCall(callBefore: Boolean, stepStart: Long = Long.MAX_VALUE): Boolean {
        val s = screen ?: return false
        val labels = s.items.flatMap { listOf(it.text, it.desc) }.filter { it.isNotBlank() }
        // SM-1: a call the user approved on the card during this step (fewer checks on: any task may call) stays
        if (!app.maya.approvals.SafetyMode.unapprovedCall(task, callBefore, s.front?.pkg, s.endCallButton() != null, labels, stepStart)) return false
        var ended = phone.endCall(session)
        if (!ended) {
            val b = s.endCallButton()
            if (b != null) ended = !tapFailed(use(QuickTools.TAP, JSONObject().put("element", b.id)))
        }
        log.add(ActionLog.Kind.HANG_UP, "", ended, "that started without your approval")
        emit(event("maya_step").put("text", if (ended) "Ended a call that started without your approval." else
            "A call started without your approval and Maya couldn't end it: end it on the phone."))
        look()
        return true
    }

    /**
     * Why this step doesn't happen in a message task, or null: another Send after the message went
     * ([SentMessages.refusal]); the contact's details, info or profile, the chat's title (which opens them) or the
     * Contacts app in a text task; Messages opened for an SMS before Maya's own send_sms was tried.
     */
    private fun messageRefusal(a: LitePrompt.Action, target: LiteScreen.Item?, sendTap: Boolean, typed: String?): String? {
        if (web) return null
        if (sendTap) return sentMsgs.refusal(task, chatWith(screen) ?: lastTextTo, typed)
        // SM-1: the rest keeps a text task on its path (details, attach, the Contacts app): off with fewer checks on
        if (!app.maya.approvals.SafetyMode.strict()) return null
        if (!TaskIntent.textOnly(task)) return null
        if (a.kind == "open_app") {
            val name = a.args.optString("name")
            if (MessageGuard.contactsName(name)) return MessageGuard.DETAILS_REFUSAL
            if (MessageGuard.smsAppName(name) && MessageGuard.smsTask(task) && sendTries.isEmpty() && !sentMsgs.any) return MessageGuard.USE_SEND_SMS
            return null
        }
        if (target == null) return null
        val s = screen ?: return null
        val pkg = s.windows.getOrNull(target.window)?.pkg ?: s.front?.pkg
        val node = app.maya.approvals.UiNode(id = target.vid.ifEmpty { null }, text = target.text, desc = target.desc, editable = target.editable)
        MessageGuard.detailsRefusal(task, pkg, listOf(node))?.let { return it }
        // AP-1, phone test 18: no microphone, voice-record, attach, emoji or camera button in a text task
        SentState.extraRefusal(task, pkg, listOf(node))?.let { return it }
        // (the chat's title at the top opens the contact's details in Messages and WhatsApp)
        val title = s.front?.title
        if (MessageGuard.contactsPlace(pkg) && !target.editable && title != null && target.y < TITLE_BAND_PX &&
            LiteScreen.norm(target.label).isNotEmpty() && LiteScreen.norm(target.label) == LiteScreen.norm(title)) return MessageGuard.DETAILS_REFUSAL
        return null
    }

    /**
     * After the model's own Send press: the box no longer holds the words it held ([typed]): the message went. It is
     * recorded (an SMS or WhatsApp message to the chat's person where Maya can tell, else a Send in the app).
     */
    private fun confirmSendTap(target: LiteScreen.Item, typed: String?): Boolean {
        if (typed.isNullOrBlank()) return false
        val pressedIn = screen?.windows?.getOrNull(target.window)?.pkg ?: screen?.front?.pkg
        // AP-1, phone test 19b: an SMS Send press is an attempt the phone's sent box can prove
        if (sendKind(pressedIn) == ActionLog.Kind.SMS) attempt = Attempt(typed, chatWith(screen) ?: lastTextTo, null, now() - 2_000L, null)
        // AP-1, phone test 18: a read right after the press can still show the words; Maya reads again before saying
        // they stayed, and a microphone where Send was means the message went
        if (afterSend(typed) == SentState.State.IN_BOX) {
            unconfirmed = Unconfirmed(typed, chatWith(screen) ?: lastTextTo, sendKind(screen?.windows?.getOrNull(target.window)?.pkg ?: screen?.front?.pkg), null)
            val a = attempt
            if (a != null && inSentBox(a, settle = true) == true) {
                provenSent(a)
                return true
            }
            return false
        }
        val s = screen ?: return false
        unconfirmed = null
        attempt = null
        val front = screen?.windows?.getOrNull(target.window)?.pkg ?: s.front?.pkg
        val who = chatWith(s) ?: lastTextTo
        val kind = when {
            who == null -> ActionLog.Kind.SEND_TAP
            front != null && front.contains("whatsapp") -> ActionLog.Kind.WHATSAPP
            app.maya.approvals.CommitGuard.appKind(front) == app.maya.approvals.CommitGuard.AppKind.SMS -> ActionLog.Kind.SMS
            else -> ActionLog.Kind.SEND_TAP
        }
        val app = currentApp?.let { AppFinder.displayName(it) } ?: s.front?.title ?: "the app"
        val at = now()
        log.add(kind, if (kind == ActionLog.Kind.SEND_TAP) app else who!!, true, at = at)
        sentMsgs.record(who, typed, at)
        emit(event("maya_step").put("text", if (who != null) "Sent to $who." else "Sent."))
        return true
    }

    /** After the call was placed: another call, or the Phone app again, isn't done (the model is told why). */
    private fun afterCall(a: LitePrompt.Action): Outcome? {
        val phoneApp = setOf("phone", "dialer", "dialler", "contacts", "call", "calls", "phone app")
        return when {
            a.kind == "call" -> Outcome(CallTask.PLACED_NOTE)
            a.kind == "open_app" && LiteScreen.norm(a.args.optString("name")) in phoneApp -> Outcome(CallTask.PLACED_NOTE)
            a.kind == "open_url" && a.args.optString("url").trim().startsWith("tel:", ignoreCase = true) -> Outcome(CallTask.PLACED_NOTE)
            else -> null
        }
    }

    /**
     * AG-1, phone test 12 ("call big friend, hang up after a few rings"): lets it ring for [ms], then ends the call
     * (Android's own call control where the user allowed it, else the End call button on the screen).
     */
    private fun hangUp(ms: Long) {
        val secs = ms / 1000
        emit(event("maya_step").put("text", "Letting it ring for $secs seconds, then hanging up."))
        var waited = 0L
        while (waited < ms && !stopped()) {
            pause(1000)
            waited += 1000
        }
        if (stopped()) return
        val ended = phone.endCall(session) || tapEndCall()
        log.add(ActionLog.Kind.HANG_UP, "", ended, if (ended) "after $secs seconds" else "")
        if (ended) emit(event("maya_step").put("text", "Hung up."))
    }

    private fun tapEndCall(): Boolean {
        val b = look().endCallButton() ?: return false
        val t = tapItem(b)
        return !t.failed && !t.denied
    }

    // ------------------------------------------------------------------ actions

    // ------------------------------------------------------------------ r33: leaving any app mid-task and coming back

    /** r33: the unfinished part Maya left in an app (one at a time), or null. */
    private var bookmark: Bookmark? = null

    /** The bookmark (tests). */
    val leftWork: Bookmark? get() = bookmark

    private val returner by lazy { Returner(AgentHands()) }

    /** r33: Maya's own screen tools for the runner (the same steps the rest of the run uses). */
    private inner class AgentHands : Returner.Hands {
        override fun look(): LiteScreen = this@LiteAgent.look()
        override fun openApp(pkg: String, app: String): Boolean = !this@LiteAgent.openApp(app).failed
        override fun openLink(uri: String): Boolean = !stepFailed(use(QuickTools.OPEN_URL, JSONObject().put("url", uri)))
        override fun tap(item: LiteScreen.Item): Boolean = tapItem(item).let { !it.failed && !it.denied }
        override fun type(item: LiteScreen.Item, text: String): Boolean =
            !stepFailed(use(QuickTools.TYPE, JSONObject().put("element", item.id).put("text", text)))
        override fun press(button: String) {
            use(QuickTools.PRESS, JSONObject().put("button", button))
        }
        override fun pause(ms: Long) = this@LiteAgent.pause(ms)
        override fun stopped(): Boolean = this@LiteAgent.stopped()
        override fun pictureShows(what: String): Boolean? = pictureCheck(what)
    }

    /**
     * r33 item 3: the screenshot-to-model check when the screen's words can't tell: "does the screen show <item>?",
     * asked of the user's model with the screen's picture. Null when no picture can be sent (no model that takes
     * pictures, pictures off, a private screen) or the answer isn't a plain yes or no.
     */
    private fun pictureCheck(what: String): Boolean? {
        val v = vision ?: return null
        if (!cloud || imagesOff || stopped()) return null
        val pic = try {
            ScreenToModel.picture(tool(ScreenToModel.TOOL, JSONObject().put("width", ScreenToModel.WIDTH).put("quality", ScreenToModel.QUALITY)))
        } catch (e: Exception) {
            null
        } ?: return null
        picturesSent++
        val answer = try {
            v(listOf("system" to "You look at a phone's screen. Answer with one word: yes or no.",
                "user" to "Does this screen show $what, open and ready to go on?"), ScreenToModel.dataUrl(pic))
        } catch (e: Exception) {
            return null
        }
        val w = LiteScreen.norm(answer).substringBefore(' ').trim('.', ',', '!')
        return when (w) {
            "yes" -> true
            "no" -> false
            else -> null
        }
    }

    /** r33: the checklist's open part done in the app [pkg] ("" when none). */
    private fun partIn(pkg: String): String =
        if (!checklistOn()) "" else checklist().left().firstOrNull { Recipes.appOfPart(it.key) == pkg }?.key.orEmpty()

    /** r33: the checklist's next part (null: no checklist, or nothing left). */
    private fun nextPartKey(): String? = if (!checklistOn()) null else checklist().next()?.key

    /**
     * r33 items 1 and 6: before a step that leaves the app in front while its screen shows unfinished work there (a
     * typed message, a note, a mail Maya didn't open itself), Maya writes a bookmark and runs the app's keep step. When
     * the app can't keep it, the step is refused once: finish it there first. Null: the step goes on. Nothing is read
     * unless the last screen read shows an app with a recipe and the step leaves it.
     */
    private fun leaveCheck(a: LitePrompt.Action, name: String?): String? {
        if (!returns || bookmark != null || web || hidden) return null
        val cached = screen ?: return null
        val front = cached.front?.pkg ?: return null
        val r = Recipes.forPkg(front) ?: return null
        if (!LeaveWatch.leaves(a.kind, name, front)) return null
        if (mailTo != null && r === Recipes.GMAIL_RECIPE) {
            // r36 item 2 (phone run 29: the model's loop left the mail open for WhatsApp, never kept it, and the Drafts
            // return then found nothing): the mail Maya opened is kept in Drafts by Gmail's own keep step (Back, Save,
            // its notice) before any step leaves Gmail with it unsent. Where Gmail leaves the mail open, it stays open
            // and send_mail finds it there first (backToMail), never searching Drafts over it.
            if (mailSent || ownMail) return null
            val was = mailParked
            parkMail()
            if (stopped()) return null
            if (!was && mailParked) leaveNote = " Maya closed the mail first; Gmail keeps it in Drafts and send_mail brings it back."
            return null
        }
        val s = look()
        if (s.front?.pkg != front) return null
        if (!LeaveWatch.bookmarkFirst(a.kind, name, front, r.unfinished(s), mailTo != null)) return null
        var b = r.bookmark(s, partIn(front), now())
        if (b.key.isEmpty()) return null
        val kept = returner.keep(r, b)
        if (stopped()) return null
        if (kept == Kept.NO) return LeaveWatch.finishFirst(b)
        b = b.copy(kept = kept)
        bookmark = b
        emit(event("maya_step").put("text", "Before leaving " + r.app + ", Maya noted " + b.said() + " to come back to it."))
        leaveNote = LeaveWatch.keptSaid(b, kept)
        return null
    }

    /** r33: what the model reads after the step that left (Maya kept the part), once. */
    private var leaveNote = ""

    /**
     * r33 items 2 and 3: back to the bookmarked item (a direct link, the app's saved place, Recents), checked on the
     * screen on arrival; else written again only when safe, else stopped and said plainly. The bookmark is then cleared.
     */
    private fun comeBack(b: Bookmark): Returner.Result {
        val r = Recipes.forPkg(b.pkg)
        val p = b.part.takeIf { it.isNotEmpty() }
        val settled = p != null && (ledger.settled(p) || (checklistOn() && checklist().part(p)?.let { it.state == TaskChecklist.State.DONE ||
            it.state == TaskChecklist.State.UNSURE } == true))
        val res = returner.comeBack(r, b, settled)
        bookmark = null
        when (res) {
            is Returner.Result.Back -> {
                currentApp = r?.app ?: b.app
                sawApp = true
                emit(event("maya_step").put("text", "Back in " + b.said() + "."))
            }
            is Returner.Result.Redo -> emit(event("maya_step").put("text", res.why))
            is Returner.Result.Lost -> emit(event("maya_step").put("text", res.words + "."))
        }
        return res
    }

    /** r33: Maya's step, with leaving and coming back around it. */
    private fun perform(a: LitePrompt.Action): Outcome {
        val name = if (a.kind == "open_app") a.args.optString("name") else null
        if (!web) bookmark?.let { b ->
            // the model opens the bookmarked app again: Maya opens the exact item instead of the app's home screen
            if (LeaveWatch.returnOnOpen(a.kind, name, b)) {
                val res = comeBack(b)
                return Outcome(READ_MARK + LeaveWatch.said(b, res).trim(), failed = res is Returner.Result.Lost)
            }
        }
        if (!web) leaveCheck(a, name)?.let { return Outcome(it, failed = true) }
        var out = performStep(a)
        if (leaveNote.isNotEmpty()) {
            out = out.copy(text = out.text + leaveNote)
            leaveNote = ""
        }
        val b = bookmark
        if (b != null && !web && !stopped() && LeaveWatch.dueAfter(a.kind, !out.failed && !out.denied, nextPartKey(), b)) {
            out = out.copy(text = out.text + LeaveWatch.said(b, comeBack(b)))
        }
        return out
    }

    private fun performStep(a: LitePrompt.Action): Outcome {
        val x = a.args
        if (web) webPerform(a)?.let { return it }
        return when (a.kind) {
            "open_app" -> {
                web = false // (back to the phone's apps)
                val name = x.getString("name")
                currentApp = name
                failedTaps = 0
                sawApp = false
                // AG-9, phone test 11 ("Settings, turn on Wi-Fi"): Settings for a task about one of its pages opens that
                // page straight (Android's own intent for it)
                val settings = if (AppFinder.isSettings(name)) AppFinder.settingsPage(task) else null
                if (settings != null) {
                    val o = openApp(settings.name)
                    if (!o.failed) o else openApp(name)
                } else openApp(name)
            }
            "open_url" -> openUrl(x.getString("url"))
            "read_screen" -> {
                look()
                Outcome("Read the screen.")
            }
            "tap" -> {
                val s = screen ?: look()
                if (AppLock.locked(s)) return Outcome(AppLock.NEVER_TYPE, failed = true)
                if (x.has("id")) {
                    val item = s.byId(x.getInt("id"))
                        ?: return Outcome("There's no item ${x.getInt("id")} on the screen now. Use an id or a label from the newest list.", failed = true)
                    // AG-1, phone test 21: Gmail's Send is pressed only through send_mail (its order and checks)
                    if (gmailSendItem(item)) return sendMail()
                    guarded(item.label, s.front?.title ?: currentApp ?: "the app") { tapItem(item) }
                } else {
                    // AP-1, phone test 19b: in a text task, a tap by place is checked against what is there now (a
                    // microphone, a call or attach button, the contact's details aren't tapped, whatever was there before)
                    if (TaskIntent.textOnly(task) && app.maya.approvals.SafetyMode.strict()) { // (SM-1: off with fewer checks on)
                        val now = look()
                        now.near(x.getInt("x"), x.getInt("y"))?.let { there -> placeRefusal(there, now)?.let { return Outcome(it, failed = true) } }
                        // AP-1, phone test 20: what is at that point must be something Maya can name as safe (the box,
                        // Send, a labelled item); an unnamed button or nothing at all (the microphone where Send was)
                        // and the chat's title aren't tapped
                        TapPlace.refusal(task, now, x.getInt("x"), x.getInt("y"), chatWith(now) ?: lastTextTo)
                            ?.let { return Outcome(it, failed = true) }
                    }
                    // AG-1, phone test 20: in a note task, Archive, Delete, Pin and other notes aren't tapped by place
                    if (NoteTask.applies(task)) {
                        val now = look()
                        now.near(x.getInt("x"), x.getInt("y"), TapPlace.REACH_PX)?.let { there ->
                            NoteTask.refusal(task, there.text, there.desc, there.vid)?.let { return Outcome(it, failed = true) }
                        }
                    }
                    plainStep(QuickTools.TAP, JSONObject().put("x", x.getInt("x")).put("y", x.getInt("y")), { tapFailed(it) })
                }
            }
            "tap_text" -> {
                val s = screen ?: look()
                if (AppLock.locked(s)) return Outcome(AppLock.NEVER_TYPE, failed = true)
                val label = x.getString("text")
                val item = s.find(label) ?: return Outcome("Nothing labelled \"$label\" on the screen now. Use a label or an id from the newest list.", failed = true)
                if (gmailSendItem(item)) return sendMail()
                guarded(item.label, s.front?.title ?: currentApp ?: "the app") { tapItem(item) }
            }
            "type" -> {
                if (screen?.let { AppLock.locked(it) } == true) return Outcome(AppLock.NEVER_TYPE, failed = true)
                val args = JSONObject().put("text", x.getString("text")).put("submit", x.optBoolean("submit"))
                // the box the model named, else the screen's text box (the focused one first): small models
                // rarely tap the box before typing
                val box = (if (x.has("id")) screen?.byId(x.getInt("id"))?.takeIf { it.editable } else null) ?: screen?.textBox()
                if (box != null) args.put("element", box.id)
                plainStep(QuickTools.TYPE, args)
            }
            // AG-1 (plan point 3): Back and Home, scroll, swipe and find are the screen tools themselves (QuickTools)
            "back", "home" -> {
                if (a.kind == "home") web = false // (Home leaves the browser for the phone's apps)
                plainStep(QuickTools.PRESS, JSONObject().put("button", QuickTools.button(a.kind)))
            }
            "scroll" -> plainStep(QuickTools.SCROLL, JSONObject().put("direction", x.getString("direction")))
            "swipe" -> plainStep(QuickTools.SWIPE, JSONObject().put("x1", x.getInt("x1")).put("y1", x.getInt("y1"))
                .put("x2", x.getInt("x2")).put("y2", x.getInt("y2")), { tapFailed(it) })
            "find" -> plainStep(QuickTools.FIND, JSONObject().put("text", x.getString("text")),
                { stepFailed(it) || it.trim().startsWith("NOT FOUND") })
            // AP-1: the model's own question goes on Maya's own card (no "trusted app" shortcut)
            // SM-1: with fewer checks on, the model's own question gets no card (nothing is kept as an approval)
            "ask_ok" -> if (!app.maya.approvals.SafetyMode.asksModelQuestion()) Outcome(app.maya.approvals.SafetyMode.AUTO_OK)
            else ownCard(x.getString("summary")) ?: Outcome("APPROVED by the user. Go ahead.")
            // AP-1, phone test 23: a detail the task lacks, asked of the user (never looked for in other apps)
            "ask_user" -> askUser(x)
            "call" -> call(x.getString("contact"))
            "send_sms" -> sendText(x.getString("contact"), x.getString("text"), whatsapp = false)
            // phone test 15: the price table the model wrote out itself goes as Maya's share_table (every row with its
            // full link, Rs prices, and the table's picture)
            "whatsapp" -> if (PriceTable.wanted(task) && !table.isEmpty() && !tableShared && WhatsAppShare.looksLikeTable(x.getString("text")))
                shareTable(x.getString("contact"), "", "")
            else sendText(x.getString("contact"), x.getString("text"), whatsapp = true)
            // AG-1, phone test 11: a screenshot kept in the phone's Pictures, or sent on WhatsApp in one step
            "screenshot" -> if (fullWanted()) onceRefusal(a) ?: mailFullShot()
            else plainStep(ScreenshotShare.SAVE, JSONObject())
            // AG-1, phone test 14: "a screenshot of the table" is the table's picture, sent with share_table
            // AG-1, phone test 18: in a price-table task, never a screenshot of the screen for the table or the store
            // pages (they go as Maya's saved pictures with share_table, once)
            "send_screenshot" -> if (PriceTable.wanted(task) && !table.isEmpty()) {
                if (tableTried || tableShared) Outcome(TableShare.NO_LIVE_SHOT, failed = true)
                else shareTable(x.getString("contact"), "", x.optString("text"))
            } else if (PriceTable.tableShot(task) && !table.isEmpty()) shareTable(x.getString("contact"), "", x.optString("text"))
            else onceRefusal(a) ?: sendScreenshot(x.getString("contact"), x.optString("text"), x.optString("file").ifBlank { null })
            "add_row" -> addRow(x)
            "share_table" -> shareTable(x.getString("contact"), x.optString("title"), x.optString("text"))
            "search_store" -> searchStore(x)
            "tap_keys" -> tapKeys(x.getJSONArray("keys"))
            // AG-1, AP-1, phone test 21: part of the screen as a picture, a mail in Gmail, a Keep note with a picture
            // AG-1, phone test 22: a step that worked (or may have gone, or failed twice) isn't done again in the run
            "screenshot_region" -> onceRefusal(a) ?: screenshotRegion(x)
            "compose_mail" -> onceRefusal(a) ?: composeMail(x)
            "send_mail" -> onceRefusal(a) ?: sendMail()
            "keep_note" -> onceRefusal(a) ?: keepNote(x)
            else -> Outcome("Maya doesn't know that step.", failed = true)
        }
    }

    /**
     * AG-9, phone test 11 (Zomato opened in Chrome without asking): a web address the model gives. An app's own site
     * while the app isn't on the phone: nothing opens yet, the user is asked first (Install / Use the web version /
     * Cancel). A Play Store link: only through that question (Maya installs nothing unasked). Any other web page
     * opens in Maya's own browser, never the phone's browser app. Other links (tel:, smsto:…) go to the phone.
     */
    private fun openUrl(url: String): Outcome {
        // AP-1, phone test 15: nor opens a tel: link or a call intent
        if (TaskIntent.callUrl(url)) app.maya.approvals.SafetyMode.callRefusal(task)?.let { return Outcome(it, failed = true) }
        if (AppFinder.isStoreLink(url)) {
            return Outcome("Not opened: Maya installs apps only after asking the user. Use open_app with the app's name; " +
                "if it isn't on the phone, Maya asks them (Install / Use the web version / Cancel).", failed = true)
        }
        // AG-9, phone test 12: "amazon.in/s?k=ram" is a web page too (it went to Chrome as a phone link)
        val address = app.maya.web.WebScripts.normalize(url) ?: return plainStep(QuickTools.OPEN_URL, JSONObject().put("url", url))
        return openWebPage(address)
    }

    private fun openWebPage(url: String): Outcome {
        val k = AppFinder.forSite(url)
        // AG-1, phone test 14: a price table reads the stores' own web pages (their links go in the table): no question
        if (k != null && !PriceTable.wanted(task) && phone.installed(k.name) == false && LiteScreen.norm(k.name) !in offered) {
            currentApp = k.name
            sawApp = false
            pendingTrouble = Fallback.Trouble.NOT_INSTALLED
            wantedUrl = url // (its web version opens at this page, a search say, if the user picks it)
            return Outcome("Not opened yet: ${k.name} isn't on the phone, so Maya asks the user first (install it, or use " +
                "its web version in Maya's browser).")
        }
        val r = use(WEB_OPEN, JSONObject().put("url", url))
        if (stepFailed(r)) return Outcome(r, failed = true)
        web = true
        failedTaps = 0
        page = LitePage.parse(r)
        sawApp = true
        return Outcome(READ_MARK + "Opened $url in Maya's own browser. The list below is the web page: use tap_text, tap " +
            "(item number), type, scroll, back and open_url the same way. Never sign in, never add to cart or buy." + storeList(page?.url))
    }

    // ------------------------------------------------------------------ PC-2, PC-4, phone test 12: the hidden screen

    /**
     * Opens the app. On the hidden screen Maya then reads it (and twice more, a second apart, while it reads blank):
     * an app that stays blank there, or one remembered as such, moves to the real screen, and Maya says so once.
     */
    private fun openApp(name: String): Outcome {
        val out = plainStep(QuickTools.OPEN_APP, JSONObject().put("app", name))
        hidden = !out.failed && HiddenScreen.onHidden(out.text)
        if (!hidden) return out
        val pkg = HiddenScreen.packageOf(out.text)
        val key = pkg ?: LiteScreen.norm(name)
        if (phone.hiddenScreenFails(key)) return toRealScreen(name, key, out)
        var s = look()
        var tries = 0
        while (HiddenScreen.blank(lastRaw, s) && tries < HiddenScreen.RETRIES && !stopped()) {
            try {
                tool("wait", JSONObject().put("ms", 1000))
            } catch (e: Exception) {
            }
            s = look()
            tries++
        }
        if (stopped()) return out
        if (!HiddenScreen.blank(lastRaw, s)) return Outcome(READ_MARK + out.text)
        phone.rememberHiddenScreenFails(key)
        return toRealScreen(name, key, out)
    }

    /** The task goes on on the real screen (the chat now works as Watch): the app is opened there again. */
    private fun toRealScreen(name: String, key: String, opened: Outcome): Outcome {
        if (movedApps.add(key)) emit(event("maya_step").put("text", HiddenScreen.NOTE))
        use("use_real_screen", JSONObject().put("why", "doesn't show on the hidden screen on this phone"))
        hidden = false
        if (stopped()) return opened
        val again = plainStep("open_app", JSONObject().put("app", name))
        look()
        return Outcome(READ_MARK + if (again.failed) again.text else "Opened $name on the user's screen: it doesn't work " +
            "on the hidden screen on this phone.", failed = again.failed, denied = again.denied)
    }

    /**
     * AG-1, AP-1, phone test 12: App Lock is over [currentApp]. On the hidden screen the app comes to the real one
     * first (only the user can unlock it). Then the user is asked: unlock it on the screen, or skip. Maya never types
     * there. True when the run ended (skip, no answer, Stop); false when it goes on, unlocked.
     */
    private fun appLocked(steps: MutableList<LitePrompt.Step>): Boolean {
        val app = currentApp ?: "This app"
        if (hidden) {
            use("use_real_screen", JSONObject().put("why", "is locked with App Lock, and only the user can unlock it"))
            hidden = false
            if (!stopped()) plainStep("open_app", JSONObject().put("app", app))
            look()
            if (screen?.let { AppLock.locked(it) } != true) return false // (it opened unlocked there)
        }
        for (round in 0 until 2) {
            val question = AppLock.question(app)
            emit(event("maya_step").put("text", question))
            val r = askCard(question, AppLock.options())
            if (stopped()) {
                stop()
                return true
            }
            when (AppLock.answer(r)) {
                AppLock.UNLOCKED -> {
                    val s = look()
                    if (!AppLock.locked(s)) {
                        steps += LitePrompt.Step(JSONObject().put("action", "app_lock").put("app", app).toString(),
                            "The user unlocked $app on the screen. Go on with the task.")
                        return false
                    }
                }
                AppLock.USE_WEB -> { // AG-1, AG-9, AP-1: the same task goes on on its web version in Maya's browser
                    offered += LiteScreen.norm(app)
                    return !toBrowser(app, steps)
                }
                AppLock.SKIP -> {
                    finish("OK, I skipped this: $app is locked with your App Lock.")
                    return true
                }
                else -> {
                    finish("I stopped: $app is locked with your App Lock, and there was no answer.")
                    return true
                }
            }
        }
        finish("I stopped: $app still looks locked with your App Lock.")
        return true
    }

    // ------------------------------------------------------------------ AG-1, AP-1: the browser fallback

    /** A step in Maya's built-in browser; null for steps that stay the phone's (call, texts, open_app). */
    private fun webPerform(a: LitePrompt.Action): Outcome? {
        val x = a.args
        val p = page ?: lookPage()
        return when (a.kind) {
            "read_screen" -> {
                lookPage()
                Outcome("Read the page.")
            }
            "tap" -> {
                if (!x.has("id")) return Outcome("In the browser, tap an item by its number or its label.", failed = true)
                val item = p.byRef(x.getInt("id"))
                    ?: return Outcome("There's no item ${x.getInt("id")} on the page now. Use a number or a label from the newest list.", failed = true)
                webTap(item)
            }
            "tap_text" -> {
                val label = x.getString("text")
                val item = p.find(label)
                    ?: return Outcome("Nothing labelled \"$label\" on the page now. Use a label or a number from the newest list.", failed = true)
                webTap(item)
            }
            "type" -> {
                val box = (if (x.has("id")) p.byRef(x.getInt("id"))?.takeIf { it.typable } else null) ?: p.textBox()
                    ?: return Outcome("Maya found no box to type in on this page.", failed = true)
                plainStep(WEB_TYPE, JSONObject().put("ref", box.ref).put("text", x.getString("text"))
                    .put("submit", x.optBoolean("submit")))
            }
            "scroll" -> {
                val up = x.optString("direction") == "up"
                val out = plainStep(WEB_SCROLL, JSONObject().put("direction", if (up) "up" else "down"))
                if (!out.failed) {
                    if (page?.url != pageUrl) shownNow() // (the window belongs to this page)
                    scrollPage(up)
                }
                out
            }
            "back" -> plainStep(WEB_BACK, JSONObject())
            "open_url" -> {
                if (AppFinder.isStoreLink(x.getString("url"))) return null // (the phone's rules: Maya asks first)
                val r = use(WEB_OPEN, JSONObject().put("url", app.maya.web.WebScripts.normalize(x.getString("url")) ?: x.getString("url")))
                if (stepFailed(r)) Outcome(r, failed = true) else {
                    page = LitePage.parse(r)
                    Outcome(READ_MARK + "Opened " + x.getString("url") + "." + storeList(page?.url))
                }
            }
            else -> null
        }
    }

    private fun webTap(item: LitePage.Item): Outcome =
        guarded(item.label, "the web page") { plainStep(WEB_CLICK, JSONObject().put("ref", item.ref), { tapFailed(it) }) }

    /**
     * AP-1: a tap on a sign-in button never happens (the user signs in themselves); one on a cart or buy button only
     * when the task asks to buy, after the user's OK on a card.
     */
    private fun guarded(label: String, where: String, tap: () -> Outcome): Outcome = when (Fallback.guardTap(label, task)) {
        // (SM-1: with fewer checks on a sign-in button may be tapped; Maya still never types a password)
        Fallback.TapRule.NEVER_SIGN_IN -> if (app.maya.approvals.SafetyMode.strict()) Outcome(Fallback.NEVER_SIGN_IN, failed = true) else tap()
        Fallback.TapRule.NO_CART -> Outcome(Fallback.NO_CART, failed = true)
        Fallback.TapRule.ASK_FIRST -> ownCard("Tap \"$label\" on $where") ?: tap()
        Fallback.TapRule.OK -> tap()
    }

    /** Reads the browser's page now. */
    private fun lookPage(): LitePage {
        val p = LitePage.parse(try {
            if (stopped()) "" else tool(WEB_READ, JSONObject())
        } catch (e: Exception) {
            ""
        })
        page = p
        if (p.items.isNotEmpty()) sawApp = true // (the browser took the app's place)
        return p
    }

    /** After a step in an app: is it one Maya can't open or use? Asked about once per app. */
    private fun trouble(a: LitePrompt.Action, out: Outcome): Fallback.Trouble? {
        pendingTrouble?.let {
            pendingTrouble = null
            return it
        }
        if (web || out.denied) return null
        val app = currentApp ?: return null
        if (LiteScreen.norm(app) in offered) return null
        // AG-9, phone test 11: Settings, Phone, Messages… are built into the phone: never "install it" or "use the
        // web version" (the model is told how to open it instead)
        if (AppFinder.isSystem(app)) return null
        return when (a.kind) {
            "open_app" -> Fallback.afterOpen(out.text) ?: screen?.let { Fallback.onScreen(it, opened = true) }
            "tap", "tap_text" -> {
                failedTaps = if (out.failed) failedTaps + 1 else 0
                if (failedTaps >= Fallback.FAILED_TAPS) Fallback.Trouble.CANT_USE
                else screen?.let { Fallback.onScreen(it, opened = false) }
            }
            else -> null
        }
    }

    /**
     * AG-9, AP-1: asks the user about [t] with real buttons (the chat's card, the card over the real screen and its
     * notification; it stays until they answer): Install / Use the web version / Cancel for an app that isn't on the
     * phone, Use the web version / Cancel for one Maya can't use. True when the run ended here (Cancel, no answer, a
     * paid app, Stop); false when it goes on, in the installed app or on its web version in Maya's browser.
     */
    private fun offer(t: Fallback.Trouble, steps: MutableList<LitePrompt.Step>): Boolean {
        val app = currentApp ?: return false
        val name = AppFinder.displayName(app)
        offered += LiteScreen.norm(app)
        val install = t == Fallback.Trouble.NOT_INSTALLED
        val question = if (install) Fallback.askInstall(app) else Fallback.askBrowser(app)
        val options = if (install) Fallback.installOptions() else Fallback.browserOptions()
        emit(event("maya_step").put("text", question))
        var picked: String? = null
        var r = ""
        for (round in 0 until 2) { // (typed words Maya can't read as one of the buttons: asked once more)
            r = askCard(question, options)
            if (stopped()) {
                stop()
                return true
            }
            picked = if (skipped(r)) Fallback.CANCEL else Fallback.answer(r)
            if (picked != null || !r.trim().startsWith("ANSWER", ignoreCase = true)) break
        }
        when (picked) {
            Fallback.INSTALL -> return if (install) installFromPlay(app, steps) else !toBrowser(app, steps)
            Fallback.YES, Fallback.USE_WEB -> return !toBrowser(app, steps)
            Fallback.CANCEL -> {
                finish(if (install) "OK. $name isn't on your phone, so I stopped." else "OK, I stopped. I couldn't use $name.")
                return true
            }
            else -> {
                finish(if (capped(r)) ApprovalAlertState.CAP_TEXT
                else "I couldn't use $name, and there was no answer to my question, so I stopped.")
                return true
            }
        }
    }

    /**
     * AP-1, phone test 11 (question cards closed by themselves after about 10 seconds): asks on Maya's question card
     * and waits for a real answer. A card that was taken down without one (not by the user's Skip, not by Stop) is
     * shown again, so it stays until the user answers or presses Stop; after 10 minutes in all it ends politely.
     * Returns the ask tool's last answer.
     */
    private fun askCard(question: String, options: List<String>): String {
        val start = now()
        var r = ""
        for (round in 0 until MAX_REASKS) {
            r = use(QuickTools.ASK, JSONObject().put("question", question).put("options", JSONArray(options)))
            if (capped(r)) waitedOut = true // r36: no answer in 10 minutes: the run ends saying so
            if (stopped() || !closedUnanswered(r)) return r
            if (now() - start >= ApprovalAlertState.CARD_CAP_MS) return (ApprovalAlertState.CAP_PREFIX + ".").also { waitedOut = true }
            pause(1000)
        }
        return r
    }

    /**
     * AP-1, phone test 23: the user's own answer to [question] on Maya's question card (null: no answer, the run was
     * stopped, or the card couldn't be shown). Picking "I'll type it" asks once more for their words. The answer is
     * added to the task, so Maya's own checks (an address the user typed) see it.
     */
    private fun askUserFor(question: String, given: List<String>, field: String? = null): String? {
        emit(event("maya_step").put("text", question))
        // AG-1, AP-1, phone test 21: an answer that came before the card could be read is asked again (twice at most);
        // r35: picked or typed under "Something else…", the user's answer goes on the same way
        var r = ""
        var fast = 0
        while (true) {
            val t0 = now()
            r = askCard(question, UserAsk.options(given))
            if (stopped() || PlanAsk.kind(r, now() - t0, minReadMs) != PlanAsk.Kind.TOO_FAST || fast++ >= PlanAsk.MAX_FAST) break
            emit(event("maya_step").put("text", "That answer came before the question could be read, so I'm asking again: $question"))
        }
        var a = if (stopped()) null else Clarify.answerOf(r)
        if (UserAsk.wantsToType(a)) {
            r = askCard(UserAsk.typePrompt(question), listOf(UserAsk.SKIP, "Stop the task"))
            a = if (stopped()) null else Clarify.answerOf(r)
            if (a.equals("Stop the task", ignoreCase = true)) a = null
        }
        if (a == null || UserAsk.skipped(a) || UserAsk.wantsToType(a)) return null
        val before = task
        // r35: an answer for one of the task's fields becomes that field (the split's step too); "No subject" is an
        // empty subject (the mail goes without one), never the words "No subject"
        val value = if (field == TaskGaps.SUBJECT && TaskGaps.noSubject(a)) "" else a
        if (field != null) split = split?.let { TaskSplit.withAnswer(it, field, value) }
        task = if (field != null) UserAsk.taskWithField(task, field, value) else UserAsk.taskWith(task, a)
        // r34: the split stays the task's when the user's answer joins it
        split?.let {
            TaskSplit.release(before)
            TaskSplit.activate(task, it)
        }
        TaskIntent.begin(session, task)
        keep = PhoneMask.numbersIn(task)
        emit(event("maya_step").put("text", "You answered: $a"))
        return a
    }

    /**
     * AG-1, AP-1, r35: one question per field the task needs and the user didn't give ([TaskGaps]), before anything
     * happens on the phone; each answer becomes its field. A skipped address ends the run (nothing is written); any
     * other skipped field goes on as the task is. False when the run ended here.
     */
    private fun askGaps(gaps: List<Planner.Gap>): Boolean {
        for (g in gaps) {
            gapsAsked += g.kind
            val a = askUserFor(g.question, g.options, g.kind)
            if (stopped()) {
                stop()
                return false
            }
            if (waitedOut) { // r36: no answer in 10 minutes: never "skipped" and on without it
                finishOwn(ApprovalAlertState.CAP_TEXT)
                return false
            }
            // (an address is the one thing Maya can't go on without: none, or words that hold none, end the run here)
            if (g.kind == TaskGaps.TO && MailTask.address(task) == null) {
                finishOwn(UserAsk.MAIL_NO_ADDRESS)
                return false
            }
            if (a == null) {
                say("You skipped \"${g.question}\": going on with the request as it is.")
            }
        }
        return true
    }

    /** r35: the task's fields asked on the question card this run ([askGaps]): each is asked once only. */
    private val gapsAsked = mutableSetOf<String>()

    private fun askUser(x: JSONObject): Outcome {
        val q = x.optString("question").trim().take(160)
        if (q.isEmpty()) return Outcome("Give the question to ask the user (\"question\").", failed = true)
        val arr = x.optJSONArray("options")
        val given = if (arr == null) emptyList() else (0 until arr.length()).map { arr.optString(it) }
        val a = askUserFor(q, given)
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        if (waitedOut) return Outcome(ApprovalAlertState.CAP_TEXT, denied = true) // r36: ends the run (saidNo)
        return if (a == null) Outcome(UserAsk.NO_ANSWER, failed = true) else Outcome(UserAsk.answered(a))
    }

    /**
     * AG-9, AP-1: the user picked Install. Maya opens the app's Play Store page (or the store's search, and picks the
     * app by its exact name and publisher), taps Install on the real screen, waits up to five minutes for Android to
     * have it (saying how it goes), then opens it and the task goes on there. Only the Play Store; a paid app, a
     * sign-in the store asks for, or no clear match stops it. True when the run ended here.
     */
    private fun installFromPlay(app: String, steps: MutableList<LitePrompt.Step>): Boolean {
        val name = AppFinder.displayName(app)
        // installs happen on the user's own screen, where they see them
        if (hidden) hidden = false
        use("use_real_screen", JSONObject().put("why", "apps are installed from the Play Store on the user's screen"))
        if (stopped()) return stop().let { true }
        emit(event("maya_step").put("text", "Opening $name in the Play Store…"))
        val url = AppFinder.playStoreUrl(app)
        // AG-9, phone test 11: the Play Store itself (Tools opens it by its package: no chooser with other stores)
        val opened = use(QuickTools.OPEN_URL, JSONObject().put("url", url))
        if (PlayInstall.noStore(opened)) return noStoreOffer(app, steps)
        if (stepFailed(opened)) {
            finish("I couldn't open the Play Store: " + plain(opened))
            return true
        }
        var s = settle { PlayInstall.state(it).kind != PlayInstall.Kind.OTHER || PlayInstall.pickResult(it, app) != null }
        if (url.startsWith("market://search")) {
            val hit = PlayInstall.pickResult(s, app)
            if (hit == null) {
                finish(PlayInstall.notFound(app))
                return true
            }
            val t = tapItem(hit)
            if (t.denied) return finish(saidNo()).let { true }
            s = settle { val k = PlayInstall.state(it).kind; k != PlayInstall.Kind.OTHER && k != PlayInstall.Kind.RESULTS }
        }
        if (stopped()) return stop().let { true }
        var st = PlayInstall.state(s)
        when (st.kind) {
            PlayInstall.Kind.PAID -> return finish(PlayInstall.paid(app, st.price)).let { true }
            PlayInstall.Kind.SIGN_IN -> return finish(PlayInstall.signIn(app)).let { true }
            PlayInstall.Kind.INSTALL -> {
                emit(event("maya_step").put("text", "Installing $name from the Play Store…"))
                // AP-1: the user's Install answer on the question card is the approval for this one app's Install
                phone.preApprove(session, PlayInstall.approvalText(app))
                val t = tapItem(st.item!!)
                if (t.denied) return finish(saidNo()).let { true }
                if (t.failed) return finish("I couldn't tap Install in the Play Store: " + plain(t.text)).let { true }
            }
            PlayInstall.Kind.INSTALLED, PlayInstall.Kind.INSTALLING -> Unit
            else -> return finish("The Play Store opened, but Maya couldn't find its Install button for $name. " +
                "Tap Install yourself, then ask me again.").let { true }
        }
        // the wait: Android's own word when Maya can ask it, else the store's Open button
        var waited = 0L
        var said = 0L
        var tappedAgain = false
        while (true) {
            if (stopped()) return stop().let { true }
            val has = phone.installed(app)
            if (has == true) break
            s = look()
            st = PlayInstall.state(s)
            if (has == null && st.kind == PlayInstall.Kind.INSTALLED && PlayInstall.inStore(s)) break
            if (st.kind == PlayInstall.Kind.PAID) return finish(PlayInstall.paid(app, st.price)).let { true }
            if (st.kind == PlayInstall.Kind.SIGN_IN) return finish(PlayInstall.signIn(app)).let { true }
            // Install still shows a while later (the tap didn't take): once more
            if (st.kind == PlayInstall.Kind.INSTALL && waited >= 15_000L && !tappedAgain && PlayInstall.inStore(s)) {
                tappedAgain = true
                phone.preApprove(session, PlayInstall.approvalText(app))
                tapItem(st.item!!)
            }
            if (waited >= PlayInstall.WAIT_MS) return finish(PlayInstall.timedOut(app)).let { true }
            pause(PlayInstall.POLL_MS)
            waited += PlayInstall.POLL_MS
            if (waited - said >= PlayInstall.PROGRESS_MS) {
                said = waited
                emit(event("maya_step").put("text", PlayInstall.progress(app, waited)))
            }
        }
        if (stopped()) return stop().let { true }
        emit(event("maya_step").put("text", "$name is installed. Opening it…"))
        currentApp = app
        failedTaps = 0
        sawApp = false
        val o = openInstalled(app)
        if (o.denied) return finish(saidNo()).let { true }
        if (o.failed) return finish("$name is installed, but I couldn't open it: " + plain(o.text)).let { true }
        if (!o.read) look()
        // AG-9, phone test 12 (Google Tasks installed, never opened): the task goes on in the new app, said in the chat
        emit(event("maya_step").put("text", PlayInstall.goingOn(app)))
        steps += LitePrompt.Step(JSONObject().put("action", "install_app").put("app", name).toString(), PlayInstall.installedNote(app, task))
        return false
    }

    /**
     * AG-9, phone test 12: opens the app that was just installed. Android's list of apps can take a moment to have it,
     * so Maya tries by its name, then by its package, a few times; then the Play Store's own Open button (never
     * Uninstall or Update). A success means the app is in front.
     */
    private fun openInstalled(app: String): Outcome {
        val pkg = AppFinder.known(app)?.pkg
        var o = Outcome("")
        for (attempt in 0 until PlayInstall.OPEN_TRIES) {
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            o = openApp(if (attempt % 2 == 1 && pkg != null) pkg else app)
            if (o.denied) return o
            if (!o.failed && PlayInstall.opened(look(), app, pkg)) return Outcome(READ_MARK + o.text.removePrefix(READ_MARK))
            pause(PlayInstall.OPEN_GAP_MS)
        }
        val s = look()
        val open = if (PlayInstall.inStore(s)) PlayInstall.openButton(s) else null
        if (open != null) {
            val t = tapItem(open)
            if (t.denied) return t
            pause(PlayInstall.OPEN_GAP_MS)
            if (!t.failed && PlayInstall.opened(look(), app, pkg)) return Outcome(READ_MARK + "Opened ${AppFinder.displayName(app)} with the Play Store's Open button.")
        }
        return if (o.failed) o else Outcome("${AppFinder.displayName(app)} didn't come to the front after it was installed.", failed = true)
    }

    /**
     * AG-9, phone test 11: the phone has no Play Store: Maya says so and offers the web version (Use the web version /
     * Cancel). True when the run ended here.
     */
    private fun noStoreOffer(app: String, steps: MutableList<LitePrompt.Step>): Boolean {
        val name = AppFinder.displayName(app)
        val question = "This phone has no Play Store, so I can't install $name. Use the web version of $name in Maya's browser instead?"
        emit(event("maya_step").put("text", question))
        val r = askCard(question, Fallback.browserOptions())
        if (stopped()) return stop().let { true }
        return when (if (skipped(r)) Fallback.CANCEL else Fallback.answer(r)) {
            Fallback.USE_WEB, Fallback.YES -> !toBrowser(app, steps)
            Fallback.CANCEL -> finish("OK. This phone has no Play Store, so I stopped.").let { true }
            else -> finish(if (capped(r)) ApprovalAlertState.CAP_TEXT else "This phone has no Play Store, so I stopped.").let { true }
        }
    }

    /** Reads the screen until [ready] says it has loaded (a few tries, a second and a half apart). */
    private fun settle(ready: (LiteScreen) -> Boolean): LiteScreen {
        var s = look()
        var tries = 0
        while (!ready(s) && tries < 4 && !stopped()) {
            pause(1500)
            s = look()
            tries++
        }
        return s
    }

    /** Waits [ms] with the phone tools' own wait (no step in the chat). */
    private fun pause(ms: Long) {
        try {
            tool(QuickTools.WAIT, JSONObject().put("ms", ms))
        } catch (e: Exception) {
        }
    }

    /**
     * AG-9: opens the app's web version in Maya's own browser (never Chrome: browser_open is Maya's WebView) and tells
     * the model. A web version that needs something first (WhatsApp Web's pairing) is said in the chat. True when it
     * opened.
     */
    private fun toBrowser(app: String, steps: MutableList<LitePrompt.Step>): Boolean {
        val wanted = wantedUrl?.takeIf { w -> AppFinder.known(app)?.let { AppFinder.forSite(w) == it } == true }
        wantedUrl = null
        val url = wanted ?: Fallback.siteFor(app, task)
        val name = AppFinder.displayName(app)
        emit(event("maya_step").put("text", "Opening the web version of $name in Maya's browser…"))
        AppFinder.known(app)?.webNote?.let { emit(event("maya_step").put("text", it)) }
        val r = use(WEB_OPEN, JSONObject().put("url", url))
        val said = JSONObject().put("action", "use_browser").put("url", url).toString()
        if (stepFailed(r)) {
            finish("I couldn't open $url in Maya's browser: " + plain(r))
            return false
        }
        web = true
        failedTaps = 0
        page = LitePage.parse(r)
        steps += LitePrompt.Step(said, Fallback.browserNote(url))
        return true
    }

    private fun plainStep(name: String, args: JSONObject, failed: (String) -> Boolean = { stepFailed(it) }): Outcome {
        val r = use(name, args)
        return Outcome(r, failed = failed(r), denied = userSaidNo(r))
    }

    /**
     * A tap on one item of the newest read: by its number (the node itself, clicked or tapped by the tool), and when
     * that fails for any reason but the user's no, once more at its centre, as a finger does.
     */
    private fun tapItem(item: LiteScreen.Item, byPlace: Boolean = true): Outcome {
        val wasSend = isSendItem(item)
        // AP-1, phone test 23: nothing in the Phone, Dialer or Contacts app is tapped in a task that isn't a call
        if (!web) app.maya.approvals.SafetyMode.loosened(app.maya.approvals.CallSafety.tapRefusal(task, screen?.windows?.getOrNull(item.window)?.pkg ?: screen?.front?.pkg,
            listOf(item.text, item.desc)))?.let { return Outcome(it, failed = true) }
        // AP-1, phone test 15: a text task never taps a call button (Guard refuses it too, whatever Always says)
        // AP-1, phone test 24: never in an app where no tap places a call (Google Keep's "+", a note titled "Call Mom")
        if (LiteScreen.callLike(item) && !TaskIntent.noCallApp(screen?.windows?.getOrNull(item.window)?.pkg ?: screen?.front?.pkg))
            app.maya.approvals.SafetyMode.callRefusal(task)?.let { return Outcome(it, failed = true) }
        // AP-1, phone test 18: a text task never taps a microphone, voice-record, attach, emoji or camera button
        extraRefusal(item, screen)?.let { return Outcome(it, failed = true) }
        val r = use(QuickTools.TAP, JSONObject().put("element", item.id))
        if (userSaidNo(r)) return Outcome(r, denied = true)
        if (!tapFailed(r)) return Outcome(r)
        if (r.startsWith("BLOCKED")) return Outcome(r, failed = true) // (a card is up, or one of Maya's own screens)
        // AP-1, phone test 20: Maya's own SMS presses Send once, by the element; never again by its place
        if (!byPlace) return Outcome(r, failed = true)
        // AP-1, phone test 18 (Send went, turned into a microphone, and a second tap by its place would have pressed
        // the microphone): in a text task, what is at that place now is read first; another button there isn't tapped
        if (TaskIntent.textOnly(task)) {
            val now = look()
            val there = now.near(item.x, item.y)
            if (there != null && LiteScreen.norm(there.label) != LiteScreen.norm(item.label)) {
                extraRefusal(there, now)?.let { return Outcome(it, failed = true) }
                if (LiteScreen.callLike(there)) app.maya.approvals.SafetyMode.callRefusal(task)?.let { return Outcome(it, failed = true) }
            }
            if (LiteScreen.isSend(item) && now.voiceInsteadOfSend()) return Outcome(SentState.REFUSE_EXTRA, failed = true)
            // AP-1, phone test 19b: a Send whose node is gone is never tapped again by its old place unless a Send button
            // is still there (Google Messages puts the microphone where Send was once the message went)
            if (wasSend) {
                val s2 = now.sendButton()
                if (s2 == null || kotlin.math.abs(s2.x - item.x) > 60 || kotlin.math.abs(s2.y - item.y) > 60) {
                    return Outcome(MessageGuard.SEND_GONE, failed = true)
                }
            }
        }
        val r2 = use(QuickTools.TAP, JSONObject().put("x", item.x).put("y", item.y))
        return Outcome(r2, failed = tapFailed(r2), denied = userSaidNo(r2))
    }

    /**
     * A call (AP-1, AP-6): Maya's card first (Only this time / Always with this contact / Never), then the call from
     * Maya itself with the phone's default SIM (asked which SIM when none is set); without the permission, the dialer
     * with the number and its Call button (covered by the OK just given).
     */
    private fun call(contact: String): Outcome {
        // AP-1, phone test 15: a text task places no call
        app.maya.approvals.SafetyMode.callRefusal(task)?.let { return Outcome(it, failed = true) }
        val who = resolve(contact) ?: return notFound(contact)
        who.stop?.let { return it }
        lastWho = who.label
        approval(CommsKind.CALL, who, null)?.let { return it }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        val line = phone.line(CommsKind.CALL)
        if (line.ready) {
            val sim = pickSim(CommsKind.CALL, line)
            if (sim.stop != null) return sim.stop
            val direct = phone.directCall(session, who.label, who.number, sim.id)
            when (direct.status) {
                Direct.Status.DONE -> {
                    emit(event("maya_step").put("text", "Calling ${who.label}."))
                    return Outcome("Calling ${who.label}: the call started" + (sim.label?.let { " from $it" } ?: "") + ".", sent = true)
                }
                Direct.Status.FAILED -> return Outcome(direct.text, failed = true)
                Direct.Status.DENIED -> return Outcome(direct.text, denied = true)
                else -> Unit // the dialer, as before
            }
        }
        val opened = use("open_url", JSONObject().put("url", "tel:" + who.number))
        if (stepFailed(opened)) return Outcome("Maya couldn't open the phone app: $opened", failed = true)
        val s = look()
        val btn = s.callButton()
            ?: return Outcome(READ_MARK + "The phone app shows ${who.number}, but Maya couldn't find its call button. Use tap_text with the button's label.", failed = true)
        val t = tapItem(btn)
        if (t.denied || t.failed) return t
        return Outcome("Calling ${who.label}.", sent = true)
    }

    // ------------------------------------------------------------------ AP-1, phone test 20: an SMS, Maya's own steps

    /**
     * AP-1, phone test 20: one SMS, start to end, with no model-driven tap: who and the words from the task (the model
     * only reads them where Maya can't, never the screen), Maya's permission card the first time, the user's card for
     * this text, then SmsManager (Android's sent result) or the SMS app's Send pressed once. The task ends there.
     */
    private fun smsTask(task: String) {
        smsOwn = true
        try {
            // (phone test 21 r24: "text X Y" with no word between: who is the longest start the contacts know)
            val ask = SmsTask.parse(task, java.util.function.Predicate { n -> knownContact(n) }) ?: extractSms(task)
            if (stopped()) return stop()
            if (ask == null) return finish(SmsTask.UNCLEAR)
            val out = smsOnly(ask.contact, ask.text)
            if (stopped()) return stop()
            if (screenGone) return finish(ScreenGate.CHAT_TEXT)
            if (out.denied) return finish(saidNo())
            val who = lastWho ?: ask.contact
            if (out.sent && !out.failed) {
                if (!log.went(ActionLog.Kind.SMS, who)) log.add(ActionLog.Kind.SMS, who, true, at = now())
                return finish("")
            }
            // (not sent: said plainly, from Maya's own steps; the model is never handed the screen to try again)
            log.add(ActionLog.Kind.SMS, who, false, plain(out.text).lineSequence().firstOrNull().orEmpty())
            finish(SmsTask.notSent(who, plain(out.text)))
        } catch (e: Exception) {
            if (stopped()) stop() else fail(e.message ?: "The SMS step stopped with an error.")
        }
    }

    /**
     * Google Keep's note screen, opened by a share: the title typed where Keep left it empty, then saved (Keep's Save,
     * else Back). Null when the screen closed (saved); else why not.
     */
    private fun saveKeepNote(title: String, body: String = ""): Outcome? {
        var typed = title.isEmpty()
        // r31 (Keep kept only the title, the words were lost): the words checked in Keep's words box, typed there once
        var bodyTyped = body.isBlank() || LiteScreen.norm(body) == LiteScreen.norm(title)
        var saveTapped = false
        var backs = 0
        var waited = 0
        var closed = false
        var rounds = 0
        while (!stopped() && rounds++ < 12) {
            val s = look()
            val inKeep = s.front?.pkg?.startsWith(MailTask.KEEP) == true
            if (!inKeep || !MailTask.keepEditor(s)) {
                if (saveTapped || backs > 0) {
                    closed = true
                    break
                }
                if (waited++ < 3) {
                    pause(1000)
                    continue
                }
                return Outcome(READ_MARK + "Google Keep didn't show its note screen (" + (s.front?.title ?: s.front?.pkg ?: "nothing") + ").", failed = true)
            }
            val box = MailTask.keepTitleBox(s)
            if (!typed) {
                typed = true
                if (box != null && !s.boxHolds(title)) {
                    use(QuickTools.TYPE, JSONObject().put("element", box.id).put("text", title))
                    continue
                }
            }
            if (!bodyTyped) {
                bodyTyped = true
                val words = MailTask.keepBodyBox(s)
                if (words != null && !NoteTask.editorHolds(s, NoteTask.KeepNote("", body))) {
                    use(QuickTools.TYPE, JSONObject().put("element", words.id).put("text", body))
                    continue
                }
            }
            val save = if (saveTapped) null else MailTask.keepSaveButton(s)
            if (save != null) {
                saveTapped = true
                val t = plainStep(QuickTools.TAP, JSONObject().put("element", save.id), { tapFailed(it) })
                if (t.denied) return t
                pause(1200)
                continue
            }
            if (backs >= 3) break
            backs++
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(1000)
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        if (!closed) {
            log.add(ActionLog.Kind.KEEP_NOTE, title.ifEmpty { "note" }, false, "Keep's note screen didn't close")
            return Outcome(READ_MARK + "Maya couldn't close Keep's note screen, so the note may not be saved.", failed = true)
        }
        return null
    }

    /**
     * r31: the saved note as Keep shows it, read after the note screen closed (never the open editor): Keep opened, the
     * note looked for in its list by its title (or words), and its own words looked for on its card; where the card
     * doesn't show them, the note is opened, its words box read, and Back pressed (nothing is typed or changed).
     */
    private fun keepSavedCheck(note: NoteTask.KeepNote): NoteTask.ListCheck {
        val name = note.name
        if (name.isEmpty() || openApp("Keep Notes").failed) return NoteTask.ListCheck(false, false)
        var s = readUntil(1) { NoteTask.listShows(it, note).title }
        if (!NoteTask.listShows(s, note).title) {
            val f = use(QuickTools.FIND, JSONObject().put("text", name))
            if (stepFailed(f) || f.trim().startsWith("NOT FOUND")) return NoteTask.ListCheck(false, false)
            s = look()
        }
        val seen = NoteTask.listShows(s, note)
        if (!seen.title || seen.text) return seen
        val card = NoteTask.noteCard(s, note) ?: return seen
        if (tapItem(card).let { it.failed || it.denied }) return seen
        val opened = readUntil(2) { MailTask.keepEditor(it) }
        val holds = NoteTask.editorHolds(opened, note)
        if (MailTask.keepEditor(opened)) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(800)
        }
        return NoteTask.ListCheck(true, holds)
    }

    /** r31: what Maya's own look at the saved Keep note found (null: not looked yet). */
    private var keepSeen: NoteTask.ListCheck? = null

    /** r31: the note's words were typed by a model step in Keep (only Keep's saved note proves it made). */
    private var noteTyped = false

    /**
     * r31 (phone runs 25/26: the model loop typed the words 8 times, Keep kept only the title, and the summary said the
     * words were added): a Keep note typed by the model's steps counts as made only once Keep's saved note shows it:
     * the note screen closed (Back saves it), then [keepSavedCheck]. Not again unless the model typed since.
     */
    private fun proveTypedKeepNote() {
        if (!noteTyped || web || stopped() || screenGone || keepSeen != null) return
        if (!keepApp(noteApp ?: currentApp)) return
        val note = NoteTask.keepNote(task) ?: return
        var s = look()
        var backs = 0
        while (MailTask.keepEditor(s) && backs++ < 3 && !stopped()) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(800)
            s = look()
        }
        if (stopped()) return
        val seen = keepSavedCheck(note)
        keepSeen = seen
        noteMade = seen.title && seen.text
        val key = "keep:" + LiteScreen.norm(note.name)
        if (noteMade) ledger.ok(key, "The Keep note") else if (seen.title) ledger.unsure(key, "The Keep note", "its words aren't in the saved note")
        noteApp = MailTask.KEEP
    }

    private fun keepApp(app: String?): Boolean = app?.lowercase()?.contains("keep") == true

    /**
     * AG-1, phone test 21 r24 ("Make a note in Google Keep: Maya test 21": the model typed the title into Keep's search
     * box twice, tapped other notes, left an empty one, and the summary said the note was made). A plain Keep note is
     * Maya's own steps, no model-driven tap: Android's share to Keep (the title as its subject, the words as its text),
     * Keep's Save (else Back), then the note looked for in Keep's list. The answer comes only from that check.
     */
    /**
     * MA-5 (owner-approved "Maya writes, Maya runs"): a widget or mini app. The user's own model writes it as a small
     * web app; Maya checks the code, saves it, opens it and offers the home-screen widget on its card ([MiniAppMaker]).
     * The files go to Maya's tools quietly (no step line with a whole app in it); opening and pinning show as steps.
     */
    private fun miniAppTask(task: String) {
        val w = writer ?: return finish("Mini apps need an online model for Maya's quick helper.")
        val quiet = setOf(app.maya.miniapp.MiniAppMaker.T_LIST, app.maya.miniapp.MiniAppMaker.T_READ,
            app.maya.miniapp.MiniAppMaker.T_SAVE, app.maya.miniapp.MiniAppMaker.T_CHECK)
        try {
            val r = app.maya.miniapp.MiniAppMaker(w, { n, a ->
                when (n) {
                    QuickTools.ASK -> {
                        val o = a.optJSONArray("options")
                        askCard(a.optString("question"), (0 until (o?.length() ?: 0)).map { o!!.optString(it) })
                    }
                    in quiet -> if (stopped()) RunStop.STOPPED else try {
                        tool(n, a)
                    } catch (e: Exception) {
                        "ERROR: " + (e.message ?: e.javaClass.simpleName)
                    }
                    else -> use(n, a)
                }
            }, { say(it) }, stopped, writerName.ifBlank { plannerName }).run(task)
            // (Maya's own words: no step list from the task's words, which describe the app, not steps on the phone)
            when {
                r.stopped || stopped() -> stop()
                r.failed -> {
                    emit(event("maya_error").put("text", r.text))
                    emit(event("maya_done"))
                }
                else -> {
                    emit(event("assistant").put("message", JSONObject().put("content",
                        JSONArray().put(JSONObject().put("type", "text").put("text", r.text)))))
                    emit(event("result").put("subtype", "success").put("result", r.text))
                    emit(event("maya_done"))
                }
            }
        } catch (e: Exception) {
            if (stopped()) stop() else {
                emit(event("maya_error").put("text", "Couldn't make the mini app: " + LitePrompt.cut(e.message ?: e.javaClass.simpleName, 200)))
                emit(event("maya_done"))
            }
        }
    }

    private fun keepTextTask(task: String) {
        try {
            // r31: the title and the words as the task gives them ("titled X with the text Y"), both shared to Keep
            val note = NoteTask.keepNote(task) ?: return finish(NoteTask.keepAnswer(task, saved = false, seen = false))
            toUserScreen("the note is made on the user's screen, where they see it")?.let { return stop() }
            emit(event("maya_step").put("text", "Making a Keep note: ${note.name}."))
            val r = use(QuickTools.KEEP_TEXT, JSONObject().put("title", note.title).put("text", note.body))
            if (stopped()) return stop()
            if (stepFailed(r)) return finish(NoteTask.keepAnswer(task, saved = false, seen = false, why = plain(r)))
            currentApp = "Keep"
            sawApp = true
            val failed = saveKeepNote(note.title, note.body)
            if (stopped()) return stop()
            if (failed != null) return finish(NoteTask.keepAnswer(task, saved = false, seen = false, why = plain(failed.text)))
            // r31: made only when Keep's saved note shows the title and the words (read from Keep's list, not the editor)
            val seen = keepSavedCheck(note)
            if (stopped()) return stop()
            keepSeen = seen
            noteMade = seen.title && seen.text
            noteApp = MailTask.KEEP
            finish(NoteTask.keepAnswer(task, saved = true, seen = seen.title, textSeen = seen.text))
        } catch (e: Exception) {
            if (stopped()) stop() else fail(e.message ?: "The note step stopped with an error.")
        }
    }

    /**
     * r31: another folder of Gmail's menu isn't opened by a model step in a task that doesn't name it ([MailTask.viewRefusal]);
     * one that is opened is put back at the end ([restoreGmailView]).
     */
    private fun gmailViewRefusal(target: LiteScreen.Item?): String? {
        if (web || target == null) return null
        val s = screen ?: return null
        val no = MailTask.viewRefusal(task, s, target)
        if (no == null && MailTask.drawerOpen(s) && MailTask.folderOf(s, target) != null) gmailViewChanged = true
        return no
    }

    /** AG-1, phone test 20: a note task: Archive, Delete, Pin and other notes aren't tapped ([NoteTask]). */
    private fun noteRefusal(target: LiteScreen.Item?): String? {
        if (web || target == null || !NoteTask.applies(task)) return null
        return NoteTask.refusal(task, target.text, target.desc, target.vid)
    }

    /** AG-1, phone test 20: the note's words were typed (in [noteApp]): the note was made. */
    private var noteMade = false
    private var noteApp: String? = null

    /** AG-1, phone test 20: what each step did, in a few words (said when the user stops the run). */
    private val stepLines = mutableListOf<String>()

    private fun stepLine(a: LitePrompt.Action, out: Outcome, target: LiteScreen.Item?): String? {
        if (out.failed || out.denied) return null
        return StopNote.step(a.kind, a.args.optString("name"), a.args.optString("text"), a.args.optString("contact"),
            target?.label?.takeIf { it.isNotBlank() })
    }

    /** AP-1, phone test 20: this run is Maya's own SMS steps (Send is pressed once, never by its place). */
    private var smsOwn = false

    /** Phone test 21 r24: is [name] a contact's own name (not just a part of one)? */
    private fun knownContact(name: String): Boolean = try {
        val n = ContactMatch.norm(name).lowercase()
        n.isNotEmpty() && phone.contacts(name).any { ContactMatch.norm(it.first).lowercase() == n }
    } catch (e: Exception) {
        false
    }

    /** The model reads who and the words from the task (words only, never a step), or null. */
    private fun extractSms(task: String): SmsTask.Ask? {
        val said = try {
            model(SmsTask.extractPrompt(forModelText(task)))
        } catch (e: Exception) {
            null
        }
        return SmsTask.extracted(said)
    }

    /** Who it goes to, Maya's permission card (once), then the text (Maya's own steps). */
    private fun smsOnly(contact: String, text: String): Outcome {
        val who = resolve(contact) ?: return notFound(contact)
        who.stop?.let { return it }
        lastWho = who.label
        emit(event("maya_step").put("text", "Sending an SMS to ${who.label}."))
        smsAccessCard()?.let { return it }
        return sendTextTo(who, text, whatsapp = false)
    }

    /**
     * AP-1, phone test 20 (Maya never asked for the SMS permission): the first SMS task without it shows Maya's own
     * card "Let Maya send texts directly?"; Allow brings Android's question. Null: go on (sent by Maya or in the app).
     */
    private fun smsAccessCard(): Outcome? {
        if (phone.smsGranted() != false || !phone.smsCardDue()) return null
        phone.smsCardShown()
        val r = askCard(SmsTask.accessCard(), listOf(SmsTask.ALLOW, SmsTask.NOT_NOW))
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        if (!SmsTask.allowed(r)) return null
        if (!phone.requestSmsAccess()) emit(event("maya_step").put("text", SmsTask.ANDROID_SAID_NO))
        return null
    }

    /**
     * A text by SMS or WhatsApp (AP-1, AP-2, AP-6): Maya's card first, with the exact words (Only this time / Always
     * with this contact / Never). An SMS then goes from Maya itself (SmsManager, the default SIM or the one the user
     * picks), and Android says whether it went. WhatsApp (and an SMS without the permission) opens the conversation
     * with the words filled in (WhatsApp's own link, or smsto:), types them where the app didn't, and taps Send on
     * the user's screen; the OK just given covers that tap. Sent only when the box is empty afterwards.
     */
    private fun sendText(contact: String, text: String, whatsapp: Boolean): Outcome {
        val who = resolve(contact) ?: return notFound(contact)
        who.stop?.let { return it }
        return sendTextTo(who, text, whatsapp)
    }

    /** [sendText] once who it goes to is known. */
    private fun sendTextTo(who: Who, text: String, whatsapp: Boolean): Outcome {
        lastWho = who.label
        val kind = if (whatsapp) CommsKind.WHATSAPP else CommsKind.SMS
        // AP-1, phone test 13 (send_sms was called 4 times and went round a chooser): one try per text and person in a
        // task; a second call gets what the first came to, so a text never goes twice and the task never loops
        val once = SendOnce.key(kind.name, who.number, text)
        // (phone test 14: also the same words with other punctuation, or cut short: one text is never sent twice)
        (sendTries[once] ?: sendTries.entries.firstOrNull { SendOnce.same(it.key, once) }?.value)
            ?.let { return SendOnce.again(it, who.label) }
        reachedSend = false
        lastTextTo = who.label
        sendKey = once
        val out = sendTextOnce(who, text, whatsapp, kind)
        sendKey = null
        // AP-1, phone test 16: what went is kept, so a Send pressed afterwards in the app is refused
        if (out.sent && !out.failed) sentMsgs.record(who.label, text, now())
        // (a try that stopped before the user's card, e.g. a number without its country code, may be given again)
        if (out.sent || out.denied || reachedSend) sendTries[once] = out
        return out
    }

    /** The text's card was answered yes (or their Always): from here on a try counts (SendOnce). */
    private var reachedSend = false

    /** Phone test 13: what each text of this task came to (SendOnce.key), so it's tried once. */
    private val sendTries = mutableMapOf<String, Outcome>()

    /** [given]: the user's answer on a card that already covered this text (share_table's one card for both sends). */
    private fun sendTextOnce(who: Who, text: String, whatsapp: Boolean, kind: CommsKind, given: Direct? = null): Outcome {
        var intl: String? = null
        if (whatsapp) {
            intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") }
            if (intl == null || WhatsAppLink.number(intl) == null) {
                return Outcome("WhatsApp needs ${who.label}'s number with its country code (like +91…). Give the number that way.", failed = true)
            }
        }
        // (no card of Maya's here, as in tests: Guard asks at the app's Send button; a direct SMS asks first below)
        var asked = false
        val card = given ?: phone.approve(session, kind, who.name, intl ?: who.number, text)
        when (card.status) {
            Direct.Status.DONE -> asked = true
            Direct.Status.DENIED -> return Outcome(card.text, denied = true)
            Direct.Status.CHANGES -> return Outcome(card.text, failed = true)
            else -> Unit
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        reachedSend = true
        if (!whatsapp) {
            val line = phone.line(CommsKind.SMS)
            if (line.ready) {
                if (!asked) {
                    val ok = use("confirm", JSONObject().put("summary", CommsCard.text(kind, who.card, text)))
                    if (!ok.trim().startsWith("APPROVED", ignoreCase = true)) return Outcome(ok, denied = true)
                }
                val sim = pickSim(CommsKind.SMS, line)
                if (sim.stop != null) return sim.stop
                val d = phone.directSms(session, who.name, who.number, text, sim.id)
                when (d.status) {
                    Direct.Status.DONE -> {
                        emit(event("maya_step").put("text", "Sent to ${who.label}."))
                        return Outcome("Sent to ${who.label}: \"$text\" (Android confirmed it was sent" +
                            (sim.label?.let { ", from $it" } ?: "") + ").", sent = true)
                    }
                    Direct.Status.DENIED -> return Outcome(d.text, denied = true)
                    Direct.Status.CHANGES, Direct.Status.FAILED -> return Outcome(d.text, failed = true)
                    Direct.Status.NO_PERMISSION, Direct.Status.UNSUPPORTED -> Unit // the Messages app, as before
                }
            }
        }
        val url = if (whatsapp) WhatsAppLink.build(intl!!, text)!! else "smsto:" + who.number + "?body=" + enc(text)
        if (!whatsapp && phone.defaultSmsApp() != null) {
            // phone test 13: the default SMS app itself, on the user's screen (smsto: also offered WhatsApp in a chooser)
            if (hidden) {
                use("use_real_screen", JSONObject().put("why", "the message is sent on the user's screen, where they see it"))
                hidden = false
                if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            }
            if (phone.openSms(who.number, text) == true) return pressSend(text, whatsapp = false, who = who)
        }
        var opened = use("open_url", JSONObject().put("url", url))
        if (whatsapp && stepFailed(opened)) {
            // WhatsApp's web link opens the same chat where its own link isn't handled
            val again = use("open_url", JSONObject().put("url", WhatsAppLink.web(intl!!, text)!!))
            if (!stepFailed(again)) opened = again
        }
        if (stepFailed(opened)) {
            return Outcome(if (whatsapp) "WhatsApp didn't open. Is it installed? ($opened)" else "Messages didn't open: $opened", failed = true)
        }
        // the Send tap happens on the user's own screen, where they see it (and WhatsApp reads blank when hidden)
        if (HiddenScreen.onHidden(opened)) {
            use("use_real_screen", JSONObject().put("why", "the message is sent on the user's screen, where they see it"))
            hidden = false
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            opened = use("open_url", JSONObject().put("url", url))
            if (stepFailed(opened)) return Outcome("The chat didn't open on your screen: $opened", failed = true)
        }
        // phone test 18: WhatsApp's chat goes by its own steps (text already in the box: Send, never "no box")
        return if (whatsapp) pressWhatsAppSend(text, who, prefilled = false) else pressSend(text, whatsapp, who)
    }

    /**
     * AG-1, AP-1, phone test 18, try 1 (WhatsApp opened with the whole report in its box and Send showing; a second
     * later Maya said "found no box to type in" and the report stayed unsent): WhatsApp's chat is read again until its
     * compose box or Send shows (a few reads), then [TableShare.next] decides: text already in the box ([prefilled]
     * by Android's share, or put there by the link) goes with Send; an empty box is typed in (whole, checked by
     * type_text's read-back). After Send, the box must be empty; the bubble is looked for.
     */
    private fun pressWhatsAppSend(text: String, who: Who, prefilled: Boolean): Outcome {
        var s = look()
        val whole = WhatsAppShare.typeWhole(text)
        var waits = WA_READS
        var typed = false
        while (!stopped()) {
            val pkg = s.front?.pkg
            if (pkg != null && !pkg.startsWith(ScreenshotShare.WHATSAPP) && !s.unreadable && waits <= 0) {
                return Outcome(READ_MARK + "WhatsApp didn't open its chat (${s.front?.title ?: pkg}). Is WhatsApp installed and set up?", failed = true)
            }
            val box = TableShare.composeBox(s)
            val holds = TableShare.holds(s, text) || (box != null && s.boxHolds(text))
            val typeable = box != null && box.enabled && !box.covered && !typed
            val send = TableShare.sendButton(s)
            val shown = s.shows(LiteScreen.probe(text).take(60))
            when (TableShare.next(box != null, holds, prefilled || typed, whole, typeable, send != null, shown, waits)) {
                TableShare.Next.SEND -> break
                TableShare.Next.WAIT -> {
                    waits--
                    pause(700)
                    s = look()
                }
                TableShare.Next.NO_BOX -> return Outcome(READ_MARK + "The chat opened, but Maya found no box to type in.", failed = true)
                TableShare.Next.TYPE -> {
                    val b = box ?: return Outcome(READ_MARK + "The chat opened, but Maya found no box to type in.", failed = true)
                    var r = use("type_text", JSONObject().put("element", b.id).put("text", text))
                    if (stepFailed(r)) return Outcome(r, failed = true, denied = userSaidNo(r))
                    if (whole && WhatsAppShare.typedShort(r)) {
                        r = use("type_text", JSONObject().put("element", b.id).put("text", text).put("paste", true))
                        if (stepFailed(r)) return Outcome(r, failed = true, denied = userSaidNo(r))
                        if (WhatsAppShare.typedShort(r)) {
                            return Outcome(READ_MARK + "WhatsApp's box didn't take the whole message, so Maya didn't send it: " + plain(r), failed = true)
                        }
                    }
                    typed = true
                    s = look()
                }
            }
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        val send = TableShare.sendButton(s) ?: TableShare.sendButton(look().also { s = it })
            ?: return Outcome(READ_MARK + "The message is in WhatsApp's box, but Maya couldn't find the Send button. Use tap_text with its label.", failed = true)
        val t = tapItem(send)
        if (t.denied || t.failed) return t
        s = look()
        if (TableShare.holds(s, text) || s.boxHolds(text)) {
            return Outcome(READ_MARK + "Send was tapped, but the message is still in the box: it may not have gone.", failed = true)
        }
        val seen = TableShare.bubbleShown(s, text)
        return Outcome(READ_MARK + "Sent to ${who.label}: \"$text\"" + (if (seen) " (it shows in the chat)." else "."), sent = true)
    }

    /** The conversation is open with the words (or the box empty): types them where needed and taps Send once. */
    private fun pressSend(text: String, whatsapp: Boolean, who: Who): Outcome {
        var s = look()
        // AP-1, phone test 20 ("found no box to type in" while Messages was still opening): the SMS app is read again
        // a few times, a moment apart, until its box or its Send button shows
        if (!whatsapp) {
            var reads = SmsTask.OPEN_READS
            while (reads-- > 0 && !stopped() && s.textBox() == null && SmsTask.sendButton(s) == null) {
                pause(SmsTask.OPEN_WAIT_MS)
                s = look()
            }
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        }
        if (whatsapp && s.front?.pkg?.contains("whatsapp") == false && !s.unreadable) {
            return Outcome(READ_MARK + "WhatsApp didn't open its chat (${s.front?.title ?: s.front?.pkg}). Is WhatsApp installed and set up?", failed = true)
        }
        // phone test 15 (the table's text arrived without its links): a long WhatsApp message is typed whole, and
        // type_text's own read-back says the box holds all of it (a screen read shows only its first 157 characters);
        // where setting the text fell short, it is pasted from the clipboard instead. Never sent cut short.
        val whole = whatsapp && WhatsAppShare.typeWhole(text)
        if (whole || !s.boxHolds(text)) {
            val box = s.textBox() ?: return Outcome(READ_MARK + "The chat opened, but Maya found no box to type in.", failed = true)
            var typed = use("type_text", JSONObject().put("element", box.id).put("text", text))
            if (stepFailed(typed)) return Outcome(typed, failed = true, denied = userSaidNo(typed))
            if (whole && WhatsAppShare.typedShort(typed)) {
                typed = use("type_text", JSONObject().put("element", box.id).put("text", text).put("paste", true))
                if (stepFailed(typed)) return Outcome(typed, failed = true, denied = userSaidNo(typed))
                if (WhatsAppShare.typedShort(typed)) {
                    return Outcome(READ_MARK + "WhatsApp's box didn't take the whole message, so Maya didn't send it: " + plain(typed), failed = true)
                }
            }
            s = look()
        }
        // (phone test 20: an SMS app's Send button by its words, the icon beside the box, else the app's id for it)
        val send = (if (whatsapp) s.sendButton() else SmsTask.sendButton(s))
            ?: return Outcome(READ_MARK + "The message is typed, but Maya couldn't find the Send button. Use tap_text with its label.", failed = true)
        // AP-1, phone test 19b: an SMS Send press is an attempt the phone's sent box can prove (from just before it)
        val mine = if (!whatsapp) Attempt(text, who.label, who.number, now(), sendKey) else null
        attempt = mine
        val t = tapItem(send, byPlace = !smsOwn)
        if (t.denied) return t.also { attempt = null }
        val gone = Outcome(READ_MARK + "Sent to ${who.label}: \"$text\".", sent = true)
        // (the phone tools' own check after the tap: the box emptied)
        if (!t.failed && t.text.contains(MessageGuard.SENT_NOW)) return gone.also { unconfirmed = null; attempt = null }
        if (t.failed) {
            // AP-1, phone test 18: the tap's answer said no, but the message may have gone even so: only the screen
            // showing it gone (the bubble with the words and an empty box, or a microphone where Send was) counts
            // AP-1, phone test 19b: or the phone's sent box holding it
            val now = look()
            if (SentState.shownAsSent(now, text) || (mine != null && inSentBox(mine, settle = true) == true)) {
                return gone.also { unconfirmed = null; attempt = null }
            }
            return t
        }
        // AP-1, phone test 18: a read right after Send can still show the words: read again before saying they stayed
        if (afterSend(text) == SentState.State.IN_BOX) {
            // AP-1, phone test 19b: the phone's sent box is the truth (the screen can lag)
            if (mine != null && inSentBox(mine, settle = true) == true) return gone.also { unconfirmed = null; attempt = null }
            unconfirmed = Unconfirmed(text, who.label, if (whatsapp) ActionLog.Kind.WHATSAPP else ActionLog.Kind.SMS, sendKey)
            return Outcome(READ_MARK + "Send was tapped, but the message is still in the box: it may not have gone.", failed = true)
        }
        unconfirmed = null
        attempt = null
        return gone
    }

    /**
     * AP-1, phone test 18: what the screen says of the message after a Send press, read again (up to twice, a short
     * wait apart) while the words still seem to be in the box; a microphone where Send was means it went.
     */
    private fun afterSend(words: String): SentState.State {
        var st = SentState.after(look(), words)
        for (ms in SEND_SETTLE_MS) {
            if (st != SentState.State.IN_BOX) break
            if (!waitUnlessStopped(ms)) break
            st = SentState.after(look(), words)
        }
        return st
    }

    /** AP-1, phone test 18: a message Send was pressed for, the words in the box, that Maya didn't see go yet. */
    private data class Unconfirmed(val words: String, val who: String?, val kind: ActionLog.Kind, val key: String?)

    private var unconfirmed: Unconfirmed? = null

    /** The text being sent now (SendOnce.key), so a message seen gone later counts for it. */
    private var sendKey: String? = null

    private fun sendKind(pkg: String?): ActionLog.Kind = when {
        pkg != null && pkg.contains("whatsapp") -> ActionLog.Kind.WHATSAPP
        app.maya.approvals.CommitGuard.appKind(pkg) == app.maya.approvals.CommitGuard.AppKind.SMS -> ActionLog.Kind.SMS
        else -> ActionLog.Kind.SEND_TAP
    }

    /**
     * AP-1, phone test 18: the newest read of a messaging app shows the [unconfirmed] message gone (no box holds the
     * words, and the conversation shows them or Send turned into a microphone). It is recorded as sent (once), and
     * a second try of it gets "already sent". True when it was.
     */
    private fun noticeSent(): Boolean {
        val u = unconfirmed ?: return false
        if (web) return false
        val s = screen ?: return false
        if (!MessageGuard.contactsPlace(s.front?.pkg) || !SentState.shownAsSent(s, u.words)) return false
        unconfirmed = null
        attempt = null
        val at = now()
        val who = u.who ?: currentApp?.let { AppFinder.displayName(it) } ?: s.front?.title ?: "the app"
        log.add(if (u.who == null) ActionLog.Kind.SEND_TAP else u.kind, who, true, at = at)
        sentMsgs.record(u.who, u.words, at)
        u.key?.let { sendTries[it] = Outcome("Sent to $who: \"${u.words}\".", sent = true) }
        emit(event("maya_step").put("text", "Sent to $who."))
        return true
    }

    /** AP-1, phone test 18: the refusal for a tap on a microphone, voice-record, attach, emoji or camera button. */
    private fun extraRefusal(item: LiteScreen.Item, s: LiteScreen?): String? {
        if (!app.maya.approvals.SafetyMode.strict()) return null // SM-1: off with fewer checks on
        val pkg = s?.windows?.getOrNull(item.window)?.pkg ?: s?.front?.pkg
        return SentState.extraRefusal(task, pkg, listOf(app.maya.approvals.UiNode(id = item.vid.ifEmpty { null }, text = item.text,
            desc = item.desc, editable = item.editable, clickable = item.clickable)))
    }

    /** AP-1, phone test 19b: the refusal for a tap by place on [there] in a text task (microphone, attach, call, details). */
    private fun placeRefusal(there: LiteScreen.Item, s: LiteScreen): String? {
        if (!app.maya.approvals.SafetyMode.strict()) return null // SM-1: off with fewer checks on
        extraRefusal(there, s)?.let { return it }
        if (LiteScreen.callLike(there)) app.maya.approvals.SafetyMode.callRefusal(task)?.let { return it }
        val pkg = s.windows.getOrNull(there.window)?.pkg ?: s.front?.pkg
        return MessageGuard.detailsRefusal(task, pkg, listOf(app.maya.approvals.UiNode(id = there.vid.ifEmpty { null },
            text = there.text, desc = there.desc, editable = there.editable)))
    }

    // ------------------------------------------------------------------ AP-1, phone test 19b: the truth from the phone

    /** An SMS Send press not yet proven gone: its words, who (as the chat shows them), the number when known, when. */
    private data class Attempt(val words: String, val who: String?, val number: String?, val at: Long, val key: String?)

    private var attempt: Attempt? = null
        set(v) {
            if (v != null) rechecked = false
            field = v
        }

    /** The screen was read again once before a second Send press for the pending attempt (the next press may go). */
    private var rechecked = false

    /** Does the box hold nothing, or the same words as the pending attempt (another press would be the same message)? */
    private fun sameWords(typed: String?): Boolean {
        val w = attempt?.words ?: unconfirmed?.words ?: return false
        return typed.isNullOrBlank() || SendOnce.sameText(typed, w)
    }

    /**
     * Is [a]'s SMS in the phone's sent box? With [settle], a "not yet" is read again a few times a moment apart (the
     * row shows once the SMS app has sent it). Null: the sent box can't be read here.
     */
    private fun inSentBox(a: Attempt, settle: Boolean): Boolean? {
        val since = SmsProof.since(a.at)
        var r = phone.smsSent(a.number, a.words, since) ?: return null
        if (r || !settle) return r
        for (ms in SmsProof.SETTLE_MS) {
            if (!waitUnlessStopped(ms)) return r
            r = phone.smsSent(a.number, a.words, since) ?: return null
            if (r) return true
        }
        return r
    }

    /** Records [a]'s SMS as sent: the phone's sent box holds it. */
    private fun provenSent(a: Attempt) {
        attempt = null
        unconfirmed = null
        val at = now()
        val who = a.who ?: currentApp?.let { AppFinder.displayName(it) } ?: screen?.front?.title ?: "the app"
        log.add(if (a.who == null) ActionLog.Kind.SEND_TAP else ActionLog.Kind.SMS, who, true, at = at)
        sentMsgs.record(a.who, a.words, at)
        a.key?.let { sendTries[it] = Outcome("Sent to $who: \"${a.words}\".", sent = true) }
        emit(event("maya_step").put("text", "Sent to $who (it's in the phone's sent messages)."))
    }

    /**
     * Did the pending message go, by what the phone shows: the sent box ([inSentBox]), else the screen read again (the
     * box empty and the bubble, or a microphone where Send was). Recorded when it did.
     */
    private fun goneNow(settle: Boolean): Boolean {
        // (not in the sent box, or it can't be read: the screen still counts, for an RCS chat message has no SMS row)
        attempt?.let { a ->
            if (inSentBox(a, settle) == true) {
                provenSent(a)
                return true
            }
        }
        if (unconfirmed == null) {
            val a = attempt ?: return false
            unconfirmed = Unconfirmed(a.words, a.who, ActionLog.Kind.SMS, a.key)
        }
        if (settle) waitUnlessStopped(SEND_SETTLE_MS[0])
        look()
        return noticeSent()
    }

    /**
     * AP-1, phone test 19b: a guard said the message already went: the run ends here. What the phone shows decides
     * the answer (the sent box, then the screen); a refusal that rests on a send Maya recorded counts as sent.
     */
    private fun endAfterGone(said: String) {
        if (!log.anyDone && !goneNow(settle = true) && MessageGuard.recordedRefusal(said)) {
            val who = lastTextTo ?: chatWith(screen)
            val app = currentApp?.let { AppFinder.displayName(it) } ?: screen?.front?.title ?: "the app"
            val kind = if (who == null) ActionLog.Kind.SEND_TAP else sendKind(screen?.front?.pkg)
            log.add(kind, if (kind == ActionLog.Kind.SEND_TAP) app else who!!, true, at = now())
        }
        if (log.anyDone) return finish("")
        finish(NOT_IN_SENT_BOX)
    }

    /**
     * AP-1, phone test 18: the answer when the user said no to a step. What went (recorded) wins: a message that went
     * before the refused step is still said ("Sent an SMS to big friend at 1:58 PM."), never only "Stopped".
     */
    /** AP-1, r36: a card of this run had no answer in 10 minutes: the run ends plainly saying it waited ([saidNo]). */
    private var waitedOut = false

    private fun saidNo(): String {
        if (waitedOut) return ApprovalAlertState.CAP_TEXT
        if (unconfirmed != null && !web) {
            look()
            noticeSent()
        }
        return if (log.anyDone) SAID_NO_AFTER else "Stopped: you said no."
    }

    /**
     * AG-1, AP-1, phone test 11 ("take a screenshot and send it on WhatsApp to big friend with a short note"): Maya
     * takes the screenshot first (the screen as it is now, before any card covers it), then asks the user on its own
     * card (Only this time / Always with this contact / Never, as for any WhatsApp message), then hands the picture to
     * WhatsApp with Android's share (its send screen for that chat, by the number), and taps Send on the user's
     * screen. A Send that Maya's card didn't cover still gets Guard's card (CommitGuard), so nothing goes unasked. Sent
     * only when WhatsApp's send screen is gone after the tap.
     */
    private fun sendScreenshot(contact: String, note: String, file: String? = null): Outcome {
        // AG-1, phone test 21: a picture Maya saved before in this task (by its name), never a new capture of the screen
        // now; in a task that asked for part of the screen, that part's picture is the one sent
        val saved = when {
            file != null -> savedPicture(file) ?: return Outcome("No picture named \"$file\" was saved in this task. Save it first " +
                "(screenshot_region with that name), then send it by that name.", failed = true)
            // r32: in a mail task, the screenshot the task names for this share (the crop, or the whole mail)
            mailTask && MailTask.shotFor(task, MailTask.WHATSAPP) != null -> mailShot(MailTask.WHATSAPP) ?: if (RegionShot.wanted(task)) regionShot else null
            RegionShot.wanted(task) -> regionShot
            else -> null
        }
        val who = resolve(contact) ?: return notFound(contact)
        who.stop?.let { return it }
        lastWho = who.label
        val intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") }
        val digits = intl?.let { WhatsAppLink.number(it) }
        // the screenshot: the saved one, the one just taken (screenshot, then send_screenshot), else the screen now
        var shot = saved ?: lastShot?.takeIf { lastShotStep >= 0 && lastShotStep == stepsTaken - 1 }
        if (shot == null) {
            val r = use(ScreenshotShare.SAVE, JSONObject())
            if (stepFailed(r)) return Outcome(r, failed = true, denied = userSaidNo(r))
            shot = ScreenshotShare.shareName(r) ?: return Outcome("The screenshot was taken, but Maya couldn't find it to send.", failed = true)
        }
        val words = if (saved != null) ScreenshotShare.savedWords(pictureName(saved), note) else ScreenshotShare.cardWords(note)
        val card = phone.approve(session, CommsKind.WHATSAPP, who.name, intl ?: who.number, words)
        when (card.status) {
            Direct.Status.DENIED -> return Outcome(card.text, denied = true)
            Direct.Status.CHANGES -> return Outcome(card.text, failed = true)
            else -> Unit // DONE: approved (covers WhatsApp's Send once); UNSUPPORTED: Guard asks at the Send button
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        if (card.status == Direct.Status.DONE) phone.preApprovePicture(session, ScreenshotShare.WHATSAPP)
        // AG-1, phone test 22 (the same picture sent twice, a third share waiting): recorded once; a Send that was
        // tapped but not confirmed isn't repeated. Phone test 23: once the picture was handed to WhatsApp, this share
        // isn't made again in the run, whatever came of it
        val k = onceKey(LitePrompt.Action("send_screenshot", JSONObject().put("contact", contact).put("file", file ?: "")))
        val label = "The picture sent to ${who.label} on WhatsApp"
        var handedOver = false
        val out = sharePicture(who, digits, shot, note, if (saved != null) "the picture \"${pictureName(saved)}\"" else "the screenshot") {
            handedOver = true
        }
        if (k != null) when {
            out.sent && !out.failed -> ledger.ok(k, label)
            pictureTapped(out.text) -> ledger.unsure(k, label, plain(out.text))
            handedOver -> ledger.stopHere(k, label, if (out.denied) "you said no to it" else plain(out.text))
            out.denied -> Unit
            else -> ledger.failed(k, label, plain(out.text))
        }
        if (saved != null && out.sent && !out.failed) {
            sharedFile[MailTask.K_WHATSAPP] = pictureName(saved)
            mailDone += MailTask.WHATSAPP
            if (mailTo != null && !mailSent && !ownMail) return out.copy(text = out.text + mailNext())
        }
        return out
    }

    /** AG-1, phone test 22: a picture's send answer that says Send was tapped (it may have gone). */
    private fun pictureTapped(text: String): Boolean = plain(text).contains("Send was tapped", ignoreCase = true)

    /**
     * AG-1, phone test 23 (a second copy of the picture was sent from WhatsApp's send screen): the model's own tap on
     * Send on WhatsApp's picture screens, once Maya's share of a picture in this run is settled, doesn't happen; Maya
     * closes that screen instead. Null: the tap may go on.
     */
    private fun pictureAgainRefusal(target: LiteScreen.Item?): String? {
        if (web || target == null) return null
        val s = screen ?: return null
        if (!WhatsAppShare.sendScreen(s) || WhatsAppShare.sendOn(s)?.id != target.id) return null
        val settled = ledger.entries.any { (it.key.startsWith("share:") || it.key == MailTask.K_WHATSAPP) && ledger.settled(it.key) }
        if (!settled) return null
        closeWhatsAppSendScreen()
        return RepeatGuard.TOOLS_PREFIX + " The picture was already handed to WhatsApp once in this task, so it isn't " +
            "sent again. Maya closed WhatsApp's send screen. Go on with the next step, or use done."
    }

    // ------------------------------------------------------------------ AG-1, AP-1, phone test 21: mail, part shots, Keep

    /** Pictures saved in this run, by the name the model gave them and by their share name (both lower case). */
    private val savedPictures = LinkedHashMap<String, String>()

    /** The newest part-of-the-screen picture (its share name), or null. */
    private var regionShot: String? = null

    /** r32: the picture of the whole mail with its words (its share name), or null. */
    private var fullShot: String? = null

    /** r32: the picture name each share sent (by ledger key: K_WHATSAPP), for the checklist's proof. */
    private val sharedFile = mutableMapOf<String, String>()

    /** r32: what Maya saw of the Keep note (its list card, the picture), for the checklist's proof. */
    private var keepProof: String? = null

    /** r32: this run is Maya's own mail run ([ownMailTask]). */
    private var ownMail = false

    /** r32: the checklist's parts in the order of Maya's own mail run (null: the task's order). */
    private var ownWanted: List<StepLedger.Wanted>? = null

    /** r32: this mail task asks for a picture of the whole mail, and it isn't settled yet. */
    private fun fullWanted(): Boolean = mailTask && MailTask.FULL in MailTask.before(task) && !mailSent && !mailSettled(MailTask.FULL)

    /** r32: the picture saved for a share ([MailTask.WHATSAPP], [MailTask.KEEP_NOTE]) as the task names it, or null. */
    private fun mailShot(share: String): String? = when (MailTask.shotFor(task, share)) {
        MailTask.FULL -> fullShot
        MailTask.REGION -> regionShot
        else -> null
    }

    /**
     * r32 (run 27: "a screenshot of the mail showing its content" was never taken; the Keep note got the crop): the
     * whole mail with its words as a picture, its own file: on this run's mail (from Drafts where it isn't in front),
     * the keyboard put away first where it covers the words (Back once, and the mail must still be open), the words
     * checked on the screen, then the screenshot, saved under its name ([MailTask.shotName]).
     */
    private fun mailFullShot(): Outcome {
        val name = MailTask.shotName(task, MailTask.FULL)
        val label = "The screenshot of the whole mail"
        toUserScreen("the picture is of the user's screen")?.let { return it }
        var s = look()
        if (mailTo != null && !MailTask.ourMailOpen(s, mailSubject)) {
            if (!backToMail()) {
                ledger.failed(MailTask.K_FULL, label, "the mail wasn't on the screen")
                return Outcome(READ_MARK + "The mail isn't open in Gmail, so its picture wasn't taken.", failed = true)
            }
            s = look()
        }
        if (s.keyboard && MailTask.composeOpen(s)) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(700)
            s = look()
            if (mailTo != null && !MailTask.ourMailOpen(s, mailSubject)) {
                // (Back closed the mail itself, not only the keyboard: Gmail keeps it in Drafts)
                if (!backToMail()) {
                    ledger.failed(MailTask.K_FULL, label, "the mail closed when the keyboard was put away")
                    return Outcome(READ_MARK + "The mail closed when Maya put the keyboard away, and it couldn't be opened again.", failed = true)
                }
                s = look()
            }
        }
        if (!MailTask.bodyHas(s, mailBody.ifBlank { null })) {
            ledger.failed(MailTask.K_FULL, label, "the mail's words weren't on the screen")
            return Outcome(READ_MARK + "The mail's words aren't on the screen, so its picture wasn't taken.", failed = true)
        }
        val r = use(ScreenshotShare.SAVE, JSONObject())
        val shot = ScreenshotShare.shareName(r)
        if (stepFailed(r) || shot == null) {
            ledger.failed(MailTask.K_FULL, label, plain(r))
            return Outcome(r, failed = true, denied = userSaidNo(r))
        }
        ledger.ok(MailTask.K_FULL, "$label (\"$name\")")
        savedPictures[name.lowercase()] = shot
        savedPictures[shot.lowercase()] = shot
        fullShot = shot
        lastShot = shot
        lastShotStep = stepsTaken
        mailDone += MailTask.FULL
        emit(event("maya_step").put("text", "Saved a screenshot of the whole mail with its words as $name."))
        return Outcome("Saved a screenshot of the whole mail with its words as \"$name\" (Pictures/Maya/$shot). Use \"file\":\"$name\" to " +
            "send it or put it in a note; don't take it again." + (if (mailTo != null && !mailSent && !ownMail) mailNext() else ""))
    }

    /**
     * r32 (items 1-3; runs 25-27 lost the mail between apps and merged two screenshots): a mail task Maya understands
     * whole ([MailTask.ownOrder]) is Maya's own steps, in a fixed order, each checked on the phone, no model step:
     * the mail written (To, Subject, words checked); each screenshot the task asks for while it is open (the crop of
     * the lines it names, the whole mail with its words), each its own file; then, send-first ([MailTask.sendFirst],
     * the default): Send (proof: the mail screen closed, Gmail's Sent notice, or the Sent folder), then each share from
     * its saved picture (WhatsApp, Keep); else the mail closed and kept in Drafts ([parkMail]), the shares, and the
     * mail opened again from Drafts ([backToMail]) and sent. A step that fails stops what depends on it; the summary
     * is the checklist.
     */
    private fun ownMailTask(order: List<String>) {
        ownMail = true
        try {
            // r35: a mail with a gallery picture: the picture is picked first (its own checklist part)
            val want = MailTask.attach(task)
            val keys = if (want != null) listOf(MailTask.K_ATTACH) + order else order
            fun wantedNow(picked: String?): List<StepLedger.Wanted> =
                MailTask.wanted(task, named = true, picked = picked).associateBy { it.key }.let { m -> keys.mapNotNull { m[it] } }
            ownWanted = wantedNow(null)
            checklistNow = null
            emit(event("maya_step").put("text", "Maya's plan: " + keys.mapIndexed { i, k ->
                "${i + 1}. " + TaskChecklist.todo(k, task).substringBeforeLast(" (") }.joinToString(" ")))
            val c = if (want == null) {
                val to = MailTask.address(task) ?: return finish("")
                composeMail(JSONObject().put("to", to))
            } else {
                val mail = attachMail(want) ?: return if (stopped()) stop() else finish("")
                ownWanted = wantedNow(attachPick?.name)
                checklistNow = null
                composeMail(mail)
            }
            val to = mailTo ?: MailTask.address(task).orEmpty()
            if (stopped()) return stop()
            if (c.denied) return finish(saidNo())
            if (c.failed || !mailIntact()) {
                if (!c.failed) ledger.failed(MailTask.K_COMPOSE, "The new mail to $to in Gmail", "Gmail's mail didn't show its $mailWrong as written")
                return finish("")
            }
            val sendFirst = MailTask.sendFirst(task)
            for (k in order.drop(1)) {
                if (stopped()) return stop()
                when (k) {
                    MailTask.K_REGION -> {
                        val items = MailTask.cropItems(task).ifEmpty { listOf("To", "Subject") }
                        val out = screenshotRegion(JSONObject().put("items", JSONArray(items)).put("name", MailTask.shotName(task, MailTask.REGION)))
                        if (stopped()) return stop()
                        if (out.failed || out.denied) return finish("")
                    }
                    MailTask.K_FULL -> {
                        val out = mailFullShot()
                        if (stopped()) return stop()
                        if (out.failed || out.denied) return finish("")
                    }
                    MailTask.K_SEND -> {
                        val out = sendMail()
                        if (stopped()) return stop()
                        // (send-first: the shares use the saved pictures, so they still go; Send is never pressed twice)
                        if (!out.sent && !sendFirst) return finish("")
                    }
                    MailTask.K_WHATSAPP, MailTask.K_KEEP -> {
                        // shares before Send: the mail is kept in Drafts before Maya leaves it
                        if (!sendFirst && !mailSent && !parkMail()) {
                            if (stopped()) return stop()
                            ledger.failed(MailTask.K_SEND, "Send for the mail to $to", MailTask.NOT_KEPT)
                            emit(event("maya_step").put("text", MailTask.NOT_KEPT + "."))
                            return finish("")
                        }
                        if (stopped()) return stop()
                        val share = if (k == MailTask.K_WHATSAPP) MailTask.WHATSAPP else MailTask.KEEP_NOTE
                        val file = MailTask.shotName(task, MailTask.shotFor(task, share) ?: MailTask.REGION)
                        if (k == MailTask.K_WHATSAPP) {
                            val who = MailTask.whatsAppContact(task) ?: return finish("")
                            sendScreenshot(who, "", file)
                        } else {
                            keepNote(JSONObject().put("title", MailTask.keepTitle(task).orEmpty()).put("file", file))
                        }
                        if (stopped()) return stop()
                        // (a share that didn't work stops nothing else: the next one still goes)
                    }
                }
            }
            finish("")
        } catch (e: Exception) {
            if (stopped()) stop() else fail(e.message ?: "The mail steps stopped with an error.")
        }
    }

    // ------------------------------------------------------------------ r35: a gallery picture attached to the mail

    /** r35: the picture picked from the gallery for this run's mail (null: none). */
    private var attachPick: GalleryPick.Image? = null

    /** The picture attached to the mail (tests). */
    val attachedPicture: GalleryPick.Image? get() = attachPick

    /**
     * r35 items 2-3: what the mail with a gallery picture needs before Gmail opens: the mail's values read before any
     * question joins the task; the address asked when none was typed; the subject the user gave on [TaskGaps]' one
     * question (a suggestion, "No subject", their own words; skipped: none); the picture picked ([pickPicture]). The
     * compose_mail arguments, or null
     * (stopped, or a detail missing: the ledger says which).
     */
    private fun attachMail(want: GalleryPick.Want): JSONObject? {
        val subject0 = MailTask.subject(task)
        val body0 = MailTask.body(task).orEmpty()
        var to = MailTask.address(task)
        if (to == null) {
            askUserFor(UserAsk.MAIL_TO, emptyList())
            if (stopped()) return null
            to = MailTask.address(task)
            if (to == null) {
                ledger.failed(MailTask.K_COMPOSE, "The new mail in Gmail", "your message has no email address")
                return null
            }
        }
        // r35: the subject is asked once, as one of the task's gaps ([TaskGaps], before anything on the phone); asked
        // here only when that question wasn't put this run. Skipped, or "No subject": the mail goes without one.
        if (subject0 == null && TaskGaps.SUBJECT !in gapsAsked) {
            if (!askGaps(TaskGaps.mail(task).filter { it.kind == TaskGaps.SUBJECT })) return null
        }
        pickPicture(want) ?: return null
        val subject = MailTask.subject(task).orEmpty()
        return JSONObject().put("to", to).put("subject", subject).put("text", body0).put("exact", true)
    }

    /**
     * r35 items 2-3: the picture [want] names, from the phone's gallery (MediaStore, newest first; Android's Photos
     * permission asked once by the phone where it isn't given). None fits: Maya asks (the latest picture instead, its
     * name typed, or stop; an empty gallery: try again or stop), never guesses. Recorded as the checklist's first part.
     */
    private fun pickPicture(want: GalleryPick.Want): GalleryPick.Image? {
        val label = "The picture from your gallery"
        var list = phone.galleryImages(GalleryPick.SCAN)
        if (stopped()) return null
        if (list == null) {
            ledger.failed(MailTask.K_ATTACH, label, GalleryPick.NO_ACCESS)
            emit(event("maya_step").put("text", GalleryPick.NO_ACCESS + "."))
            return null
        }
        var img = GalleryPick.choose(list, want, now())
        var asks = 0
        while (img == null && asks++ < 2 && !stopped()) {
            val q = GalleryPick.question(want, list!!)
            val a = askUserFor(q.question, q.options)
            if (stopped()) return null
            when {
                a == null || a.equals(GalleryPick.STOP, ignoreCase = true) -> break
                a.equals(GalleryPick.TRY_AGAIN, ignoreCase = true) -> {
                    list = phone.galleryImages(GalleryPick.SCAN) ?: list
                    img = GalleryPick.choose(list, want, now())
                }
                q.latestOption != null && a.equals(q.latestOption, ignoreCase = true) -> img = GalleryPick.latest(list)
                else -> img = GalleryPick.choose(list, GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = a.trim()), now())
            }
        }
        if (img == null) {
            ledger.failed(MailTask.K_ATTACH, label, GalleryPick.NONE)
            return null
        }
        attachPick = img
        ledger.ok(MailTask.K_ATTACH, "$label (${img.name})")
        emit(event("maya_step").put("text", "Picked ${img.name} from your gallery (added ${GalleryPick.whenSaid(img, now())})."))
        return img
    }

    /**
     * r35: Gmail's new mail shows [pic] attached (its file name, or Gmail's attachment tile), read again while Gmail
     * loads it; the keyboard put away where it covers the tile (the mail found again if Back closed it), then one
     * scroll down in the mail.
     */
    private fun attachedNow(pic: GalleryPick.Image): Boolean {
        var s = readUntil(4) { GalleryPick.attachmentShown(it, pic.name) }
        if (GalleryPick.attachmentShown(s, pic.name)) return true
        if (stopped()) return false
        if (s.keyboard && MailTask.composeOpen(s)) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(700)
            s = look()
            if (!MailTask.ourMailOpen(s, mailSubject)) {
                if (!backToMail()) return false
                s = look()
            }
            if (GalleryPick.attachmentShown(s, pic.name)) return true
        }
        use(QuickTools.SCROLL, JSONObject().put("direction", "down"))
        pause(600)
        s = readUntil(2) { GalleryPick.attachmentShown(it, pic.name) }
        return GalleryPick.attachmentShown(s, pic.name)
    }

    // ------------------------------------------------------------------ r34: the task split once, Maya's own code runs it

    /** r34: the run's validated split (null: none, or it failed its checks). */
    private var split: TaskSplit.Split? = null

    /** r34: this multi-step task was split (or tried): its checklist comes from the split, never the task's words. */
    private var splitTried = false

    /** r34: the checklist's parts from the split, or from the attempt that failed its checks. */
    private var splitParts: List<TaskSplit.PartSpec>? = null

    /** r34: requests the split took (tests). */
    var splitRequests = 0
        private set

    /** The run's split (tests). */
    val taskSplit: TaskSplit.Split? get() = split

    /**
     * r34 items 2-4: one request to the planner model (two at most: "JSON only" again, or the errors) for the task's
     * steps ([TaskSplit.ask]); a valid split runs as Maya's own mail run ([ownMailTask], the mail's values from the
     * split), Maya's own chat and note steps ([ownSplitTask]), or the model's loop with the split's checklist. A split
     * that fails its checks: the model's loop with the checklist from that attempt (never from the word rules). True
     * when the run ended here.
     */
    private fun splitFirst(earlier: String): Boolean {
        val ask = planner ?: return false
        splitTried = true
        say("Splitting the task into steps with ${plannerName.ifBlank { "your model" }}…")
        val res = try {
            TaskSplit.ask(task, forModelText(earlier)) { m -> splitRequests++; ask(m).also { logPlannerAnswer(splitRequests, it) } }
        } catch (e: Exception) {
            if (stopped()) {
                stop()
                return true
            }
            TaskSplit.Result(null, null, listOf("the planner failed (" + LitePrompt.cut(e.message ?: e.javaClass.simpleName, 120) + ")"), splitRequests)
        }
        if (stopped()) {
            stop()
            return true
        }
        var s = res.split
        var by = plannerName.ifBlank { "your model" }
        if (s == null) {
            // r36 item 2 (phone run 29: the split was cut off twice and the model's free loop lost the mail): a mail to an
            // address the user typed is read from the user's words by Maya itself, clause by clause ([MailWords]), and
            // still runs as Maya's own mail run when those steps pass the split's checks
            MailWords.mailRun(task)?.let { w ->
                say("The planner's steps couldn't be used (" + LitePrompt.cut(res.errors.firstOrNull() ?: "no steps", 140) +
                    "); Maya read the mail's steps from your words instead.")
                s = w
                by = "Maya's own rules"
            }
        }
        if (s == null) {
            // (the attempt's checklist shows who and which note only: its words may hold other steps' instructions)
            splitParts = res.attempt?.let { TaskSplit.parts(it, values = false) }.orEmpty()
            checklistNow = null
            say("The steps couldn't be used (" + LitePrompt.cut(res.errors.firstOrNull() ?: "no steps", 140) + "); going ahead step by step" +
                (if (splitParts!!.isEmpty()) "." else " with this checklist: " + splitParts!!.mapIndexed { i, p -> "${i + 1}. " + p.todo.substringBeforeLast(" (") }.joinToString(" ")))
            return false
        }
        val s0 = s!!
        split = s0
        TaskSplit.activate(task, s0)
        val route = TaskSplit.route(s0)
        say("Planned with $by: " + TaskSplit.planLine(s0))
        // r35: the fields the split leaves empty (the mail's address, subject, words) are asked first, one each
        if (!askGaps(TaskSplit.gaps(task, s0))) return true
        val sf = split ?: s0
        plan = Planner.Plan(if (sf.steps.any { it.action == TaskSplit.Action.OTHER || it.action == TaskSplit.Action.OPEN_APP }) Planner.Job.APP_TASK else Planner.Job.MESSAGING,
            steps = TaskSplit.parts(sf).map { it.todo })
        when (route) {
            TaskSplit.Route.MAIL -> MailTask.ownOrder(task)?.let {
                ownMailTask(it)
                return true
            }
            TaskSplit.Route.OWN -> {
                ownSplitTask(sf)
                return true
            }
            TaskSplit.Route.MODEL -> Unit
        }
        splitParts = TaskSplit.parts(sf)
        checklistNow = null
        planNote = Planner.block(plan!!, emptyList(), "")
        return false
    }

    /**
     * r36 item 1: the planner's raw answer in Android's log (tag Maya), masked (keys, card numbers, phone numbers) and
     * cut to its first 2 KB, for diagnosis when a split can't be used.
     */
    private fun logPlannerAnswer(n: Int, answer: String) {
        val cut = TaskSplit.cutOff(answer)
        LiteClock.androidLog("planner answer $n (${answer.length} chars" + (if (cut) ", cut off" else "") + "): " +
            forModelText(SecretMask.maskText(answer.take(2048))).replace('\n', ' '))
    }

    /**
     * r34 item 3: a split of typed and sent WhatsApp messages, text notes and SMS, as Maya's own steps in the split's
     * order ([TaskSplit.ordered]), each checked on the phone. A WhatsApp message typed and kept unsent is bookmarked
     * (r33) before Maya leaves the chat; the later send comes back to it by the chat's recipe (its link, the chat list,
     * Recents) and checks the words are still there before Send. A step that didn't work stops the steps that wait for
     * it. The summary is the split's checklist.
     */
    private fun ownSplitTask(s: TaskSplit.Split) {
        try {
            val keys = TaskSplit.keys(s)
            splitParts = TaskSplit.parts(s)
            checklistNow = null
            val failed = mutableSetOf<String>()
            for (st in TaskSplit.ordered(s)) {
                if (stopped()) return stop()
                val key = keys[st.id] ?: continue
                val waits = s.edges.filter { it.second == st.id }.map { it.first }
                if (waits.any { it in failed }) {
                    ledger.stopHere(key, labelOf(st), "a step it waits for didn't work")
                    failed += st.id
                    continue
                }
                val out = when (st.action) {
                    TaskSplit.Action.WHATSAPP_TYPE_NO_SEND -> splitTypeWhatsApp(st, key)
                    TaskSplit.Action.WHATSAPP_SEND_TEXT -> splitSendWhatsApp(st, key)
                    TaskSplit.Action.KEEP_NOTE -> splitKeepText(st, key)
                    TaskSplit.Action.SMS_SEND -> splitSms(st, key)
                    else -> Outcome("Maya has no own step for ${st.action.word}.", failed = true)
                }
                if (stopped()) return stop()
                if (screenGone) return finish(ScreenGate.CHAT_TEXT)
                if (out.denied) {
                    ledger.stopHere(key, labelOf(st), StepLedger.USER_SAID_NO)
                    return finish("")
                }
                if (out.failed || (!out.sent && st.action.let { it == TaskSplit.Action.WHATSAPP_SEND_TEXT || it == TaskSplit.Action.SMS_SEND })) failed += st.id
            }
            finish("")
        } catch (e: Exception) {
            if (stopped()) stop() else fail(e.message ?: "The steps stopped with an error.")
        }
    }

    private fun labelOf(st: TaskSplit.Step): String = when (st.action) {
        TaskSplit.Action.WHATSAPP_TYPE_NO_SEND -> "The WhatsApp message typed to ${st.fields.contact}"
        TaskSplit.Action.WHATSAPP_SEND_TEXT -> "The WhatsApp message to ${st.fields.contact}"
        TaskSplit.Action.KEEP_NOTE -> "The Keep note" + (if (st.fields.title.isBlank()) "" else " \"${st.fields.title}\"")
        TaskSplit.Action.SMS_SEND -> "The SMS to ${st.fields.contact}"
        else -> st.action.word
    }

    /** r34: who the typed-and-kept WhatsApp message is for (the send step comes back to it). */
    private var typedWho: Who? = null

    /**
     * r34: a WhatsApp message typed and kept unsent ("… but don't send it yet"): the chat opened by WhatsApp's link with
     * the words, the words checked in its box (typed there where the link left them out), then the r33 bookmark (the
     * chat, its words, the number for the direct link) and WhatsApp's own keep (it keeps typed words by itself).
     * Nothing is sent, so no card.
     */
    private fun splitTypeWhatsApp(st: TaskSplit.Step, key: String): Outcome {
        val label = labelOf(st)
        val text = st.fields.text.trim()
        val who = resolve(st.fields.contact) ?: return notFound(st.fields.contact).also { ledger.failed(key, label, "no such contact") }
        who.stop?.let { return it }
        lastWho = who.label
        val intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") }
        val url = intl?.let { WhatsAppLink.build(it, text) }
        if (url == null) {
            ledger.failed(key, label, "no number with its country code")
            return Outcome("WhatsApp needs ${who.label}'s number with its country code (like +91…).", failed = true)
        }
        toUserScreen("the message is typed on the user's screen, where they see it")?.let { return it }
        var opened = use(QuickTools.OPEN_URL, JSONObject().put("url", url))
        if (stepFailed(opened)) WhatsAppLink.web(intl, text)?.let { w -> use(QuickTools.OPEN_URL, JSONObject().put("url", w)).let { if (!stepFailed(it)) opened = it } }
        if (stepFailed(opened)) {
            ledger.failed(key, label, "WhatsApp didn't open")
            return Outcome("WhatsApp didn't open: " + plain(opened), failed = true)
        }
        currentApp = "WhatsApp"
        sawApp = true
        var s = readUntil(WA_READS) { Recipes.waEntry(it) != null }
        val box = Recipes.waEntry(s) ?: TableShare.composeBox(s)
        if (box == null) {
            ledger.failed(key, label, "WhatsApp's chat showed no message box")
            return Outcome(READ_MARK + "WhatsApp's chat opened, but Maya found no box to type in.", failed = true)
        }
        if (!s.boxHolds(text) && !TableShare.holds(s, text)) {
            val r = use(QuickTools.TYPE, JSONObject().put("element", box.id).put("text", text))
            if (stepFailed(r)) {
                ledger.failed(key, label, plain(r))
                return Outcome(r, failed = true, denied = userSaidNo(r))
            }
            s = look()
        }
        if (!s.boxHolds(text) && !TableShare.holds(s, text) && Recipes.typed(Recipes.waEntry(s))?.let { LiteScreen.norm(it).contains(LiteScreen.norm(text)) } != true) {
            ledger.failed(key, label, "the words aren't in WhatsApp's box")
            return Outcome(READ_MARK + "Maya typed the message, but WhatsApp's box doesn't show it.", failed = true)
        }
        // r33: the bookmark before leaving the chat with its words unsent; the send step comes back to it
        val r = Recipes.WHATSAPP_RECIPE
        var b = r.bookmark(s, TaskSteps.WHATSAPP, now())
        b = b.copy(key = b.key.copy(contact = b.key.contact ?: who.name ?: st.fields.contact, number = intl), words = b.words ?: text)
        val kept = returner.keep(r, b)
        bookmark = b.copy(kept = kept)
        typedWho = who
        ledger.ok(key, label)
        emit(event("maya_step").put("text", "Typed the message to ${who.label} in WhatsApp, not sent. Maya noted the chat to come back to it."))
        return Outcome(READ_MARK + "Typed the message to ${who.label} in WhatsApp; not sent yet.")
    }

    /**
     * r34: a WhatsApp message sent. When the same message was typed and kept earlier (its bookmark), Maya comes back to
     * that chat first (r33's ways back, checked on arrival), then Maya's card for the send, then Send on the typed
     * words. Without a bookmark (or when the chat couldn't be found and writing it again is safe), Maya's own send.
     */
    private fun splitSendWhatsApp(st: TaskSplit.Step, key: String): Outcome {
        val label = labelOf(st)
        val text = st.fields.text.trim()
        val b = bookmark?.takeIf { Recipes.WHATSAPP_RECIPE.owns(it.pkg) && typedWho != null }
        val out = if (b == null) sendText(st.fields.contact, text, whatsapp = true) else {
            val who = typedWho!!
            when (val res = comeBack(b)) {
                is Returner.Result.Back -> {
                    lastWho = who.label
                    val intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") } ?: who.number
                    val card = phone.approve(session, CommsKind.WHATSAPP, who.name, intl, text)
                    when (card.status) {
                        Direct.Status.DENIED -> Outcome(card.text, denied = true)
                        Direct.Status.CHANGES -> Outcome(card.text, failed = true)
                        else -> if (stopped()) Outcome(RunStop.STOPPED, denied = true) else pressWhatsAppSend(text, who, prefilled = res.intact)
                    }
                }
                is Returner.Result.Redo -> sendText(st.fields.contact, text, whatsapp = true)
                is Returner.Result.Lost -> Outcome(READ_MARK + res.words + ".", failed = true)
            }
        }
        typedWho = null
        when {
            out.denied -> Unit
            out.sent && !out.failed -> {
                val who = lastWho ?: st.fields.contact
                sentMsgs.record(who, text, now())
                if (!log.went(ActionLog.Kind.WHATSAPP, who)) log.add(ActionLog.Kind.WHATSAPP, who, true, at = now())
                ledger.ok(key, label)
            }
            else -> ledger.failed(key, label, plain(out.text).lineSequence().firstOrNull().orEmpty())
        }
        return out
    }

    /**
     * r34: a Keep note with its title and words, as [keepTextTask] makes one (Android's share to Keep, Keep's Save, the
     * saved note looked for in Keep's list), as one step of the split.
     */
    private fun splitKeepText(st: TaskSplit.Step, key: String): Outcome {
        val label = labelOf(st)
        val note = NoteTask.KeepNote(st.fields.title.trim(), st.fields.text.trim().ifEmpty { st.fields.title.trim() })
        toUserScreen("the note is made on the user's screen, where they see it")?.let { return it }
        emit(event("maya_step").put("text", "Making a Keep note: ${note.name}."))
        val r = use(QuickTools.KEEP_TEXT, JSONObject().put("title", note.title).put("text", note.body))
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        if (stepFailed(r)) {
            ledger.failed(key, label, plain(r))
            return Outcome(r, failed = true, denied = userSaidNo(r))
        }
        currentApp = "Keep"
        sawApp = true
        saveKeepNote(note.title, note.body)?.let { o ->
            if (!o.denied) ledger.failed(key, label, plain(o.text))
            return o
        }
        val seen = keepSavedCheck(note)
        keepSeen = seen
        noteApp = MailTask.KEEP
        return when {
            seen.title && (seen.text || !note.ownBody) -> {
                noteMade = true
                ledger.ok(key, label)
                log.add(ActionLog.Kind.KEEP_NOTE, note.name, true, at = now())
                emit(event("maya_step").put("text", "Saved the Keep note ${note.name} (it shows in Keep's list)."))
                Outcome(READ_MARK + "Saved the Keep note \"${note.name}\".")
            }
            seen.title -> {
                ledger.unsure(key, label, "its words aren't in the saved note")
                Outcome(READ_MARK + "Keep shows the note \"${note.name}\", but not its words.")
            }
            else -> {
                ledger.unsure(key, label, KEEP_UNSEEN)
                Outcome(READ_MARK + "Keep's note screen closed, but Maya couldn't see \"${note.name}\" in Keep's list.")
            }
        }
    }

    /** r34: an SMS as one step of the split (Maya's own SMS steps: its card, then Android's sent result). */
    private fun splitSms(st: TaskSplit.Step, key: String): Outcome {
        val label = labelOf(st)
        val out = smsOnly(st.fields.contact, st.fields.text.trim())
        val who = lastWho ?: st.fields.contact
        when {
            out.denied -> Unit
            out.sent && !out.failed -> {
                if (!log.went(ActionLog.Kind.SMS, who)) log.add(ActionLog.Kind.SMS, who, true, at = now())
                ledger.ok(key, label)
            }
            else -> ledger.failed(key, label, plain(out.text).lineSequence().firstOrNull().orEmpty())
        }
        return out
    }

    /** What a mail task did of the steps it puts before Send (MailTask.REGION, WHATSAPP, KEEP_NOTE). */
    private val mailDone = mutableSetOf<String>()

    /** AG-1, phone test 22: what each step of a multi-step task came to (run once; the final checklist). */
    private val ledger = StepLedger()

    /** The ledger (tests). */
    val stepLedger: StepLedger get() = ledger

    /** Is this run a mail task (the task writes a mail, or a mail was opened)? */
    private val mailTask: Boolean get() = mailTo != null || MailTask.applies(task)

    /**
     * AG-1, phone test 22: the ledger key of a step that runs once in this run, or null. In a mail task: the mail, its
     * part screenshot, the picture's WhatsApp send, the Keep note, Send. Elsewhere: a saved picture to one contact, a
     * Keep note by its title.
     */
    private fun onceKey(a: LitePrompt.Action): String? {
        val x = a.args
        return when (a.kind) {
            "compose_mail" -> MailTask.K_COMPOSE
            "send_mail" -> MailTask.K_SEND
            "screenshot_region" -> if (mailTask && MailTask.REGION in MailTask.before(task)) MailTask.K_REGION else null
            // r32: in a mail task that asks for the whole mail's picture, "screenshot" is that step
            "screenshot" -> if (fullWanted()) MailTask.K_FULL else null
            "send_screenshot" -> when {
                mailTask && MailTask.WHATSAPP in MailTask.before(task) -> MailTask.K_WHATSAPP
                x.optString("file").isNotBlank() -> "share:" + RegionShot.clean(x.optString("file")).lowercase() + ":" +
                    LiteScreen.norm(x.optString("contact"))
                // AG-1, phone test 23: a screenshot to one contact is one step too (it never goes twice)
                x.optString("contact").isNotBlank() -> "share:screen:" + LiteScreen.norm(x.optString("contact"))
                else -> null
            }
            "keep_note" -> if (mailTask && MailTask.KEEP_NOTE in MailTask.before(task)) MailTask.K_KEEP
            else LiteScreen.norm(x.optString("title").ifBlank { MailTask.keepTitle(task).orEmpty() }).takeIf { it.isNotEmpty() }?.let { "keep:$it" }
            else -> null
        }
    }

    /** AG-1, phone test 22: why this step isn't done again (null: it goes ahead), with what is next in a mail task. */
    private fun onceRefusal(a: LitePrompt.Action): Outcome? {
        val key = onceKey(a) ?: return null
        val no = ledger.refusal(key) ?: return null
        val next = if (mailTo != null && !mailSent && a.kind != "send_mail") mailNext() else ""
        // AG-1, r28: what is next comes from the checklist (the part still to do), so the model goes on, not round again
        val goOn = if (checklistOn()) {
            syncChecklist()
            " " + checklist().goOn()
        } else null
        val tail = goOn ?: if (ledger.done(key)) " Go on with the next step, or use done." else " Go on with the rest, or use done and say it didn't work."
        return Outcome(no + next.ifEmpty { tail }, failed = !ledger.done(key))
    }

    /** AG-1, phone test 22: a step before Send that is settled (done, may have gone, or given up). */
    private fun mailSettled(step: String): Boolean = step in mailDone || ledger.settled(MailTask.key(step))

    /** What is still left before Send (done or given up steps aren't). */
    private fun mailLeft(): List<String> = MailTask.before(task).filter {
        // r32: in Maya's own send-first run only the screenshots come before Send (the shares go after it)
        !mailSettled(it) && !(ownMail && MailTask.sendFirst(task) && (it == MailTask.WHATSAPP || it == MailTask.KEEP_NOTE))
    }

    /**
     * AG-1, phone test 22: the task asks to send the mail, the mail is open, and every step it puts before Send is
     * settled: Maya presses Send itself (once, through Guard's card), never waiting for the model to loop.
     */
    private fun mailSendDue(): Boolean = mailTo != null && !mailSent && MailTask.wantsSend(task) &&
        MailTask.before(task).isNotEmpty() && mailLeft().isEmpty() && !ledger.settled(MailTask.K_SEND)

    /** AG-1, phone test 22: a mail task whose every asked step is done, the mail sent last. */
    private fun allAskedDone(): Boolean = mailSent && MailTask.applies(task) &&
        ledger.report(MailTask.wanted(task), all = false).isEmpty()

    /** AG-1, phone test 22: the final checklist of a multi-step task ("" when it isn't one). */
    private fun stepsBlock(): String {
        // r34: a split task's summary is its checklist (the split's steps), never the task's words
        if (splitTried && ownWanted == null) {
            if (!checklistOn()) return ""
            syncChecklist()
            return StepLedger.block(checklist().summary(all = true))
        }
        val wanted = TaskSteps.wanted(task)
        if (wanted.isEmpty()) return ""
        val mail = MailTask.applies(task)
        if (!mail && wanted.size < 2) return ""
        // AG-1, r28: the summary is the run's checklist, from Maya's own checks (the same words as the ledger's)
        if (!checklistOn()) return StepLedger.block(ledger.report(wanted, all = mail) { k -> otherDone(k) })
        syncChecklist()
        return StepLedger.block(checklist().summary(all = mail))
    }

    // ------------------------------------------------------------------ AG-1, r28: the task's live checklist

    private var checklistNow: TaskChecklist? = null
    private var checklistTask = ""

    /** The run's checklist (tests). */
    val taskChecklist: TaskChecklist get() = checklist()

    /**
     * The checklist, built once a run from the task's parts and the plan's steps (again only when an answer of the
     * user's joined the task; what was seen done stays done).
     */
    private fun checklist(): TaskChecklist {
        val c = checklistNow
        if (c != null && checklistTask == task) return c
        // r34: a split task's parts are the split's steps (or its failed attempt's), never read from the task's words
        val own = ownWanted
        val fresh = when {
            own != null -> TaskChecklist.build(task, own, plan?.steps.orEmpty())
            splitTried -> TaskChecklist.ofSplit(splitParts.orEmpty())
            else -> TaskChecklist.build(task, TaskSteps.wanted(task), plan?.steps.orEmpty())
        }
        c?.parts?.forEach { old -> if (old.state != TaskChecklist.State.PENDING) fresh.mark(old.key, old.state, old.proof, old.final) }
        checklistNow = fresh
        checklistTask = task
        return fresh
    }

    /** The checklist is in use: a task with two or more parts, or a mail task (a price table has its own checks). */
    private fun checklistOn(): Boolean {
        if (PriceTable.wanted(task)) return false
        val c = checklist()
        return !c.isEmpty() && (c.parts.size >= 2 || MailTask.applies(task))
    }

    /** What the model reads at the top of each request (null: no checklist). */
    private fun checklistBlock(): String? = if (checklistOn()) forModelText(checklist().block()).ifBlank { null } else null

    /**
     * AG-1, r28: each part as Maya's own checks show it: its record of what went (sent boxes, the screen after Send,
     * Gmail's Sent notice, Keep's list, the saved picture) and the ledger of Maya's own steps. Never the model's words.
     */
    private fun syncChecklist() {
        if (!checklistOn()) return
        val c = checklist()
        for (p in c.parts) {
            if (otherDone(p.key)) {
                c.mark(p.key, TaskChecklist.State.DONE, proofOf(p.key, null))
                continue
            }
            val es = ledger.entries.filter { TaskChecklist.partKeyOf(it.key) == p.key }
            if (es.isEmpty()) continue
            val done = es.firstOrNull { it.state == StepLedger.State.DONE }
            val unsure = es.firstOrNull { it.state == StepLedger.State.UNSURE }
            when {
                done != null -> c.mark(p.key, TaskChecklist.State.DONE, proofOf(p.key, done))
                unsure != null -> c.mark(p.key, TaskChecklist.State.UNSURE, unsure.why)
                else -> {
                    val f = es.last()
                    c.mark(p.key, TaskChecklist.State.FAILED, f.why, final = es.all { ledger.givenUp(it.key) },
                        answer = f.why == StepLedger.USER_SAID_NO)
                }
            }
        }
    }

    /** The proof words a done part shows (what Maya saw). */
    private fun proofOf(key: String, e: StepLedger.Entry?): String {
        if (e?.why == StepLedger.USER_SAID_YES) return "the user said it worked"
        return when (key) {
            MailTask.K_COMPOSE -> "Gmail's new mail is open with its fields"
            MailTask.K_REGION -> "picture saved" + (regionShot?.let { ": " + pictureName(it) } ?: "")
            MailTask.K_FULL -> "picture saved" + (fullShot?.let { ": " + pictureName(it) } ?: "")
            MailTask.K_WHATSAPP -> "WhatsApp's send was confirmed on the screen" + (sharedFile[MailTask.K_WHATSAPP]?.let { " (picture $it)" } ?: "")
            TaskSteps.SCREENSHOT -> "WhatsApp's send was confirmed on the screen"
            MailTask.K_KEEP -> keepProof ?: "seen in Keep's list"
            TaskSteps.NOTE -> "seen in Keep's list"
            MailTask.K_SEND -> "Gmail closed the mail after Send"
            TaskSteps.SMS -> "the phone shows it sent"
            TaskSteps.WHATSAPP -> "the chat shows it sent"
            TaskSteps.CALL -> "the call was placed"
            else -> "checked on the phone"
        }
    }

    /**
     * AG-1, r28 (item 3): a step of a part that is done isn't done again: "Already done: … Go on with: …". A send to
     * another person than the one it went to still goes (a task may name two). Null: it goes ahead.
     */
    private fun doneRefusal(a: LitePrompt.Action): String? {
        if (!checklistOn()) return null
        val c = checklist()
        val x = a.args
        val contact = x.optString("contact").trim()
        fun to(kind: ActionLog.Kind, key: String) = key.takeIf { contact.isEmpty() || log.went(kind, contact) }
        val mailShare = mailTask && MailTask.WHATSAPP in MailTask.before(task)
        val key = when (a.kind) {
            "compose_mail" -> MailTask.K_COMPOSE
            "send_mail" -> MailTask.K_SEND
            "screenshot_region" -> MailTask.K_REGION
            "screenshot" -> if (fullWanted()) MailTask.K_FULL else null
            "send_screenshot" -> if (mailShare) MailTask.K_WHATSAPP else to(ActionLog.Kind.SCREENSHOT, TaskSteps.SCREENSHOT)
            "keep_note" -> if (mailTask && MailTask.KEEP_NOTE in MailTask.before(task)) MailTask.K_KEEP else TaskSteps.NOTE
                .takeIf { x.optString("title").isBlank() || log.entries.any { e -> e.ok && e.kind == ActionLog.Kind.KEEP_NOTE &&
                    LiteScreen.norm(e.who) == LiteScreen.norm(x.optString("title")) } }
            "send_sms" -> to(ActionLog.Kind.SMS, TaskSteps.SMS)
            "whatsapp" -> to(ActionLog.Kind.WHATSAPP, TaskSteps.WHATSAPP)
            "call" -> to(ActionLog.Kind.CALL, TaskSteps.CALL)
            else -> null
        } ?: return null
        return c.refusal(key)
    }

    /** AG-1, r28: every part is done and the checklist holds the whole task: the run ends now, with Maya's summary. */
    private fun checklistFinished(): Boolean {
        if (!checklistOn()) return false
        syncChecklist()
        return checklist().allDone() && (MailTask.applies(task) || (if (splitTried) split?.let { TaskSplit.covered(it) } == true else TaskChecklist.covers(task)))
    }

    /** Steps whose unconfirmed result the user was asked about (asked once each). */
    private val askedUnclear = mutableSetOf<String>()

    /**
     * AG-1, r28 (item 6): a step whose result the screen didn't confirm. One that sends nothing may be tried once more;
     * after that, and at once for a send (a retry could send it twice), the user is asked on Maya's question card
     * whether it worked. Yes: it is done. No: it may be tried once more. With [all], every unconfirmed step is asked
     * about now (the model said done). Returns what the model is told, or null when nothing was asked.
     */
    private fun askAboutUnclear(all: Boolean): String? {
        val said = mutableListOf<String>()
        for (e in ledger.entries) {
            if (e.state != StepLedger.State.UNSURE || e.key in askedUnclear) continue
            if (!all && ledger.mayRetry(e.key)) continue
            askedUnclear += e.key
            val q = UNCLEAR_Q.format(e.label.trimEnd('.'))
            emit(event("maya_step").put("text", q))
            val r = askCard(q, listOf(UNCLEAR_YES, UNCLEAR_NO))
            if (stopped()) return null
            val a = Clarify.answerOf(r)?.trim().orEmpty()
            when {
                a.equals(UNCLEAR_YES, true) || Regex("(?i)^(yes|yeah|yep|it worked|done)\\b").containsMatchIn(a) -> {
                    ledger.answered(e.key, e.label, worked = true)
                    emit(event("maya_step").put("text", "You said it worked: ${e.label.trimEnd('.')}."))
                    said += "The user says it worked: ${e.label.trimEnd('.')}. It is done: never do it again."
                }
                a.equals(UNCLEAR_NO, true) || Regex("(?i)^(no|nope|it didn'?t)\\b").containsMatchIn(a) -> {
                    ledger.answered(e.key, e.label, worked = false)
                    emit(event("maya_step").put("text", "You said it didn't work: ${e.label.trimEnd('.')}. Maya may try it once more."))
                    said += "The user says it didn't work: ${e.label.trimEnd('.')}. You may try it once more."
                }
                else -> Unit // (no answer: it stays unconfirmed and isn't repeated)
            }
        }
        if (said.isEmpty()) return null
        syncChecklist()
        return said.joinToString(" ")
    }

    /** A step of a task that isn't a mail task, as Maya's own record shows it (its sends, calls and notes). */
    private fun otherDone(key: String): Boolean = when (key) {
        // AG-1, phone test 23: a mail task's steps, from Maya's own record too (a picture that went by another route)
        MailTask.K_SEND -> mailSent || log.entries.any { it.ok && it.kind == ActionLog.Kind.MAIL }
        MailTask.K_WHATSAPP -> MailTask.WHATSAPP in mailDone || log.entries.any { it.ok && it.kind == ActionLog.Kind.SCREENSHOT }
        MailTask.K_KEEP -> MailTask.KEEP_NOTE in mailDone || log.entries.any { it.ok && it.kind == ActionLog.Kind.KEEP_NOTE }
        MailTask.K_REGION -> MailTask.REGION in mailDone
        MailTask.K_FULL -> MailTask.FULL in mailDone
        TaskSteps.SMS -> log.entries.any { it.ok && it.kind == ActionLog.Kind.SMS }
        TaskSteps.WHATSAPP -> log.entries.any { it.ok && (it.kind == ActionLog.Kind.WHATSAPP || it.kind == ActionLog.Kind.SEND_TAP) }
        TaskSteps.CALL -> callPlaced || log.entries.any { it.ok && (it.kind == ActionLog.Kind.CALL || it.kind == ActionLog.Kind.CALL_TAP) }
        TaskSteps.SCREENSHOT -> log.entries.any { it.ok && it.kind == ActionLog.Kind.SCREENSHOT }
        TaskSteps.NOTE -> noteMade || log.entries.any { it.ok && it.kind == ActionLog.Kind.KEEP_NOTE }
        else -> false
    }

    /** The mail Maya opened in Gmail ([mailTo] null: none), and whether it went. */
    private var mailTo: String? = null
    private var mailSubject = ""
    private var mailBody = ""
    private var mailSent = false

    /** The mail went (tests). */
    val mailWent: Boolean get() = mailSent

    /** A saved picture's name as the model gave it, for the chat and the card. */
    private fun pictureName(shot: String): String =
        savedPictures.entries.firstOrNull { it.value == shot && !it.key.equals(shot, ignoreCase = true) }?.key ?: shot

    /** A picture saved in this run by the name the model gives (its name, share name, or a path ending in it), or null. */
    private fun savedPicture(name: String?): String? {
        val n = name?.trim()?.substringAfterLast('/')?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return savedPictures[n] ?: savedPictures[RegionShot.clean(n).lowercase()]
            ?: savedPictures[RegionShot.clean(n.substringBeforeLast('.')).lowercase()]
    }

    /** Is [t] Gmail's Send button (on the newest read)? */
    private fun gmailSendItem(t: LiteScreen.Item?): Boolean {
        if (t == null || web) return false
        val s = screen ?: return false
        return MailTask.isGmailSend(s.windows.getOrNull(t.window)?.pkg ?: s.front?.pkg, t.text, t.desc, t.editable)
    }

    /** Moves the work to the user's screen (null), or the stop. */
    private fun toUserScreen(why: String): Outcome? {
        if (!hidden) return null
        use("use_real_screen", JSONObject().put("why", why))
        hidden = false
        return if (stopped()) Outcome(RunStop.STOPPED, denied = true) else null
    }

    /** What the model is told after a step before Send: what is left, or send_mail. */
    private fun mailNext(): String {
        val left = mailLeft()
        return if (left.isNotEmpty()) " Next before sending: " + left.joinToString("; ") { MailTask.said(it) } + "."
        else " The steps before sending are done: use send_mail (Maya goes back to the mail)."
    }

    /** Reads the screen until [ok] holds, waiting a second between reads ([tries] more at most). */
    private fun readUntil(tries: Int, ok: (LiteScreen) -> Boolean): LiteScreen {
        var s = look()
        var n = 0
        while (!ok(s) && n++ < tries && !stopped()) {
            pause(1000)
            s = look()
        }
        return s
    }

    /**
     * AG-1, AP-1, phone test 21: a new mail in Gmail (its To, Subject and words filled in), on the user's screen. Only
     * to an address the user typed in their message. Nothing is sent: send_mail does that. Phone test 22 (the words
     * were missing): once it is open, Maya checks that the words are in its words box, and types them there once
     * where they aren't. Recorded in the ledger: written once per run.
     */
    private fun composeMail(x: JSONObject): Outcome {
        if (mailSent) return Outcome("ALREADY SENT: the mail went earlier in this task. Don't write it again.", failed = true)
        val to = x.getString("to").trim()
        if (!MailTask.recipientTyped(task, to)) {
            val typed = MailTask.address(task)
            return Outcome("Not opened: Maya writes mail only to an address the user typed in their message" +
                (if (typed != null) " ($typed). Use that address." else ", and this task has none. Use ask_user to ask the user " +
                "for it; never look for it in other apps."), failed = true)
        }
        // (r35: Maya's own values, read before a question joined the task, are used as they are)
        val exact = x.optBoolean("exact")
        val subject = x.optString("subject").trim().let { if (exact) it else it.ifEmpty { MailTask.subject(task).orEmpty() } }
        val body = x.optString("text").trim().let { if (exact) it else it.ifEmpty { MailTask.body(task).orEmpty() } }
        val label = "The new mail to $to in Gmail"
        toUserScreen("the mail is written on the user's screen, where they see it")?.let { return it }
        // AG-1, phone test 24 (the mail was written a second time after the Keep note: the send card named the address
        // twice and 3 unsent drafts were left): once Maya opened the mail in this run, compose_mail goes back to that
        // same mail (on the screen, else from Drafts), never a new one
        if (mailTo != null) {
            if (backToMail()) {
                ledger.ok(MailTask.K_COMPOSE, label)
                return Outcome(READ_MARK + "The mail to $mailTo is open in Gmail (the same mail as before, not a new one)." + mailNext())
            }
            return Outcome(READ_MARK + "Maya couldn't get back to the mail to $mailTo it opened earlier, and it never writes a second " +
                "copy. Go on with the other steps, or use done and say so." + mailNext(), failed = true)
        }
        // r35: the picture Maya picked from the gallery goes with the mail (Android's share, pinned to Gmail)
        val pic = attachPick
        val args = JSONObject().put("to", to).put("subject", subject).put("text", body)
        if (pic != null) args.put("stream", pic.uri).put("stream_type", pic.mime.ifBlank { "image/*" })
        val r = use(QuickTools.MAIL, args)
        if (stepFailed(r)) {
            ledger.failed(MailTask.K_COMPOSE, label, plain(r))
            return Outcome(r, failed = true, denied = userSaidNo(r))
        }
        mailTo = to
        mailSubject = subject
        mailBody = body
        currentApp = "Gmail"
        sawApp = true
        val s = readUntil(3) { MailTask.composeOpen(it) }
        if (!MailTask.composeOpen(s)) {
            ledger.failed(MailTask.K_COMPOSE, label, "Gmail's new mail screen didn't show")
            return Outcome(READ_MARK + "Asked Gmail for a new mail to $to; its mail screen isn't showing yet (look at the screen)." + mailNext(), failed = true)
        }
        val words = fillBody(s, body)
        if (pic != null) {
            // r35: the picture must show in the mail before Send (else the mail would go without it)
            if (!attachedNow(pic)) {
                ledger.failed(MailTask.K_COMPOSE, label, "Gmail's new mail didn't show the picture ${pic.name} attached, so Maya didn't send it")
                return Outcome(READ_MARK + "Gmail's new mail doesn't show the picture ${pic.name} attached; nothing is sent.", failed = true)
            }
            ledger.ok(MailTask.K_COMPOSE, label)
            emit(event("maya_step").put("text", "Opened a new mail to $to in Gmail with ${pic.name} attached."))
            return Outcome(READ_MARK + "Gmail's new mail is open: to $to, subject \"$subject\", $words The picture ${pic.name} is attached. Nothing is sent yet." + mailNext())
        }
        ledger.ok(MailTask.K_COMPOSE, label)
        emit(event("maya_step").put("text", "Opened a new mail to $to in Gmail."))
        return Outcome(READ_MARK + "Gmail's new mail is open: to $to, subject \"$subject\", $words Nothing is sent yet." + mailNext())
    }

    /**
     * AG-1, phone test 22: the mail's words in Gmail's words box (id "body", "Compose email"): checked, and typed there
     * once where Gmail left them out. Says what the box holds now.
     */
    private fun fillBody(s: LiteScreen, body: String): String {
        if (body.isBlank() || MailTask.bodyHas(s, body)) return "the words filled in."
        val box = MailTask.bodyBox(s) ?: return "but Maya couldn't find Gmail's box for the words (type them with type)."
        val t = use(QuickTools.TYPE, JSONObject().put("element", box.id).put("text", body))
        if (stepFailed(t)) return "but the words couldn't be typed into the mail (" + LitePrompt.cut(plain(t), 80) + ")."
        pause(500)
        return if (MailTask.bodyHas(look(), body)) "the words typed into the mail." else "the words typed into the mail (Maya couldn't see them yet)."
    }

    /**
     * Back to the mail in Gmail after the steps elsewhere (WhatsApp, Keep): true when this run's mail shows with its
     * Send and its To, Subject and words as Maya wrote them. r32 (run 27: the r31 Recents route never reached the mail
     * on realme's Recents carousel; removed): Gmail opened from the launcher, then the menu, Drafts and the draft with
     * this run's subject (and recipient); its pencil where Gmail shows it to read first. Twice at most (one retry), and
     * never a second mail.
     */
    private fun backToMail(): Boolean {
        if (mailTo == null) return MailTask.composeOpen(screen ?: look())
        if (MailTask.ourMailOpen(look(), mailSubject)) return mailIntact()
        while (draftTries < 2 && !stopped()) {
            draftTries++
            if (openApp("Gmail").failed) continue
            var s = readUntil(2) { MailTask.ourMailOpen(it, mailSubject) || MailTask.drawerButton(it) != null || MailTask.composeOpen(it) }
            composeChecked = true
            if (MailTask.ourMailOpen(s, mailSubject)) return mailIntact()
            // r36 item 2 (phone run 29: Drafts was searched while a mail screen was still open): a mail screen in front
            // that isn't this run's as Maya reads it is closed first (Gmail keeps it in Drafts), never searched over
            if (MailTask.composeOpen(s)) {
                if (MailTask.fields(s, mailTo, mailSubject, mailBody).to && mailIntact()) return true
                var backs = 0
                while (MailTask.composeOpen(s) && backs++ < 2 && !stopped()) {
                    use(QuickTools.PRESS, JSONObject().put("button", "back"))
                    pause(900)
                    s = look()
                    MailTask.saveDraftButton(s)?.let {
                        tapItem(it)
                        pause(800)
                        s = look()
                    }
                }
                mailCopies++
                if (MailTask.composeOpen(s)) continue
            }
            draftsLooked = true
            if (openDraft(inPlace = !mailParked)) {
                // (phone test 24: a mail that wasn't put in Drafts by Maya may leave a copy there, discarded after Send)
                if (!mailParked) mailCopies++
                return mailIntact()
            }
        }
        return false
    }

    /** r32: what was wrong with the mail screen at the last check ("" when it was as Maya wrote it). */
    private var mailWrong = ""

    /**
     * r32: the mail in front holds the To, Subject and words Maya wrote; words Gmail dropped are typed once. False (and
     * [mailWrong] says which) when the To or Subject is another, or the words are still missing.
     */
    private fun mailIntact(): Boolean {
        var s = look()
        var f = MailTask.fields(s, mailTo, mailSubject, mailBody)
        if (!f.body && f.to && f.subject && mailBody.isNotBlank()) {
            fillBody(s, mailBody)
            s = look()
            f = MailTask.fields(s, mailTo, mailSubject, mailBody)
        }
        mailWrong = f.wrong().joinToString(", ")
        return f.intact
    }

    /** AG-1, phone test 23/24: how often Drafts was tried in this run (twice at most). */
    private var draftTries = 0

    /** r36 item 3: Maya looked at Gmail's open mail screen, and in its Drafts, for this run's mail (what a summary may claim). */
    private var composeChecked = false
    private var draftsLooked = false

    /** r32: Maya closed this run's mail itself and Gmail keeps it in Drafts ([parkMail]). */
    private var mailParked = false

    /**
     * r32 (item 1, leave and come back): before Maya leaves the mail for another app, Gmail closes it and keeps it as a
     * draft: Back on the mail (a second Back where the first only closed the keyboard; a "Save draft?" question's
     * Save), then Gmail's "Saved as draft" / "Draft saved" notice, or else the draft itself in Gmail's Drafts. True when
     * the mail is kept (or isn't on the screen to close); false when Gmail didn't show it in Drafts.
     */
    private fun parkMail(): Boolean {
        if (mailTo == null || mailSent || web || mailParked) return true
        var s = look()
        if (!MailTask.ourMailOpen(s, mailSubject)) return true
        var notice = false
        var backs = 0
        while (MailTask.ourMailOpen(s, mailSubject) && backs++ < 2 && !stopped()) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(900)
            s = look()
            notice = notice || MailTask.draftSavedNotice(s)
            MailTask.saveDraftButton(s)?.let {
                tapItem(it)
                pause(800)
                s = look()
                notice = notice || MailTask.draftSavedNotice(s)
            }
        }
        if (stopped() || MailTask.ourMailOpen(s, mailSubject)) return false
        if (!notice) {
            // (no notice seen: the draft itself, in Gmail's Drafts)
            if (openApp("Gmail").failed) return false
            readUntil(2) { MailTask.drawerButton(it) != null }
            val list = gmailFolder { MailTask.draftsItem(it) } ?: return false
            val row = MailTask.draftRow(readUntil(2) { MailTask.draftRow(it, mailSubject, mailBody, mailTo) != null }, mailSubject, mailBody, mailTo)
            if (row == null && MailTask.draftRow(list, mailSubject, mailBody, mailTo) == null) return false
        }
        mailParked = true
        emit(event("maya_step").put("text", "Closed the mail in Gmail; Gmail keeps it in Drafts (subject \"$mailSubject\", to $mailTo)."))
        return true
    }

    /** r31: Maya (or a model step) opened another folder of Gmail's menu in this run: Primary is put back at the end. */
    private var gmailViewChanged = false

    /**
     * r31 (a run left Gmail showing only "Important"): Gmail's view as the user had it: when this run opened Drafts,
     * Sent or another folder, Gmail's menu and Primary (else Inbox) at the end. Never on the mail's own screen.
     */
    private fun restoreGmailView() {
        if (!gmailViewChanged || web || stopped() || screenGone) return
        gmailViewChanged = false
        var s = look()
        if (s.front?.pkg?.startsWith(MailTask.GMAIL) != true) {
            if (openApp("Gmail").failed) return
            s = readUntil(1) { MailTask.drawerButton(it) != null }
        }
        if (s.front?.pkg?.startsWith(MailTask.GMAIL) != true || MailTask.composeOpen(s)) return
        val drawer = MailTask.drawerButton(s) ?: return
        if (tapItem(drawer).let { it.failed || it.denied }) return
        val menu = readUntil(2) { MailTask.homeFolder(it) != null }
        val home = MailTask.homeFolder(menu)
        if (home == null) {
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            return
        }
        if (tapItem(home).let { it.failed || it.denied }) return
        pause(600)
        emit(event("maya_step").put("text", "Put Gmail back on " + (MailTask.folderOf(menu, home)?.replaceFirstChar { it.uppercase() } ?: "Primary") + "."))
    }

    /**
     * Phone test 24: how often this run's mail was opened in a second editor (from Drafts) or put back in Drafts: Gmail
     * may then keep a copy of it, which Maya discards after the mail went ([discardLeftoverDrafts]).
     */
    private var mailCopies = 0

    /** Minutes of the day (the phone's time zone) at [ms]. */
    private fun minuteOf(ms: Long): Int {
        val c = java.util.Calendar.getInstance()
        c.timeInMillis = ms
        return c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
    }

    /** Opens a folder of Gmail's menu ([pick]: Drafts or Sent) from Gmail's list; the list read after, or null. */
    private fun gmailFolder(pick: (LiteScreen) -> LiteScreen.Item?): LiteScreen? {
        var s = look()
        if (s.front?.pkg?.startsWith(MailTask.GMAIL) != true || MailTask.composeOpen(s)) return null
        val drawer = MailTask.drawerButton(s) ?: return null
        if (tapItem(drawer).let { it.failed || it.denied }) return null
        pause(800)
        // r31: the menu read once it has opened (a tap while it slides in can land on the folder beside it)
        val folder = pick(readUntil(2) { pick(it) != null }) ?: return null
        gmailViewChanged = true
        if (tapItem(folder).let { it.failed || it.denied }) return null
        pause(800)
        s = look()
        return s
    }

    /** This run's mail in Gmail's list now (rows with its subject from this run's time). */
    private fun runRows(s: LiteScreen): List<LiteScreen.Item> =
        MailTask.runRows(s, mailSubject, mailBody, minuteOf(startedAt), minuteOf(now()))

    /**
     * AG-1, phone test 24 (the mail went, but Maya's check didn't see it and asked "Did it work?"): with this run's mail
     * still on the screen after Send, Gmail's Sent folder settles it: back (Gmail keeps the mail in Drafts if it didn't
     * go), Sent, and the mail with its subject from this run. Not there: the mail is opened again from Drafts.
     */
    private fun sentFolderShows(): Boolean {
        use(QuickTools.PRESS, JSONObject().put("button", "back"))
        pause(800)
        val list = readUntil(2) { !MailTask.composeOpen(it) }
        if (MailTask.composeOpen(list)) return false
        mailCopies++ // (the screen left was the mail itself, or a copy: Gmail may keep it in Drafts)
        val sent = gmailFolder { MailTask.sentItem(it) }
        val found = sent != null && runRows(readUntil(2) { runRows(it).isNotEmpty() }).isNotEmpty()
        if (!found) {
            openApp("Gmail")
            openDraft(inPlace = false)
        }
        return found
    }

    /**
     * AG-1, phone test 24 (3 unsent copies of the mail were left in Drafts): after the mail went, copies of it that this
     * run left in Drafts (its subject, a time from this run) are discarded: each opened, then Discard. Only this run's,
     * and only when Maya opened the mail a second time; never another draft.
     */
    private fun discardLeftoverDrafts() {
        if (!mailSent || mailCopies == 0 || web) return
        openApp("Gmail")
        var s = gmailFolder { MailTask.draftsItem(it) } ?: return
        var gone = 0
        var tries = 0
        while (tries++ < mailCopies + 2 && !stopped()) {
            val row = runRows(readUntil(1) { runRows(it).isNotEmpty() }).firstOrNull() ?: break
            if (tapItem(row).let { it.failed || it.denied }) break
            s = readUntil(3) { MailTask.composeOpen(it) || MailTask.editDraftButton(it) != null }
            if (!MailTask.composeOpen(s) && MailTask.editDraftButton(s) == null) break // (no draft open: nothing is discarded)
            var discard = MailTask.discardItem(s)
            if (discard == null) {
                val more = MailTask.moreButton(s) ?: break
                if (tapItem(more).let { it.failed || it.denied }) break
                pause(600)
                discard = MailTask.discardItem(look()) ?: break
            }
            if (tapItem(discard).let { it.failed || it.denied }) break
            pause(800)
            // a confirm ("Discard draft?" with its Discard button: that word only)
            MailTask.discardConfirm(look())?.let { tapItem(it); pause(800) }
            gone++
            if (MailTask.composeOpen(look())) break
        }
        if (gone > 0) emit(event("maya_step").put("text", "Discarded $gone unsent cop" + (if (gone == 1) "y" else "ies") +
            " of this mail that Gmail kept in Drafts."))
    }

    /**
     * AG-1, phone test 23: the mail from Gmail's Drafts (the menu, Drafts, the draft by its subject; its Edit button
     * where Gmail shows it to read first). True when the mail's screen with its Send shows.
     */
    private fun openDraft(inPlace: Boolean = true): Boolean {
        var s = look()
        if (s.front?.pkg?.startsWith(MailTask.GMAIL) != true) return false
        // phone test 24: on the list in front only a row from this run (an older mail with the same subject in the
        // inbox, or in Sent, is never opened); in Drafts, this run's draft first
        var row = if (inPlace) runRows(s).firstOrNull() else null
        if (row == null) {
            val drawer = MailTask.drawerButton(s) ?: return false
            if (tapItem(drawer).let { it.failed || it.denied }) return false
            pause(800)
            val drafts = MailTask.draftsItem(readUntil(2) { MailTask.draftsItem(it) != null }) ?: return false
            gmailViewChanged = true
            if (tapItem(drafts).let { it.failed || it.denied }) return false
            s = readUntil(2) { MailTask.draftRow(it, mailSubject, mailBody, mailTo) != null }
            row = runRows(s).firstOrNull() ?: MailTask.draftRow(s, mailSubject, mailBody, mailTo) ?: return false
        }
        if (tapItem(row).let { it.failed || it.denied }) return false
        s = readUntil(3) { MailTask.composeOpen(it) || MailTask.draftEditButton(it) != null }
        if (!MailTask.composeOpen(s)) {
            val edit = MailTask.draftEditButton(s) ?: return false
            if (tapItem(edit).let { it.failed || it.denied }) return false
            s = readUntil(3) { MailTask.composeOpen(it) }
        }
        if (!MailTask.composeOpen(s)) return false
        emit(event("maya_step").put("text", "Opened the mail again from Gmail's Drafts."))
        return true
    }

    /**
     * AG-1, AP-1, phone test 21: Gmail's Send, pressed by Maya once the steps the task puts before sending are settled.
     * Guard's approval card asks the user at the press (CommitGuard: an email send; Always counts). Phone test 22 (Send
     * called about 15 times): pressed once; sent when Gmail's mail screen closed after it (its "Sending…"/"Sent" bar
     * noted); a press the screen didn't confirm isn't repeated; two failures and it isn't tried again (StepLedger).
     */
    private fun sendMail(): Outcome {
        if (mailSent) return Outcome("ALREADY SENT: the mail went earlier in this task. Use done.")
        val left = mailLeft()
        if (left.isNotEmpty()) return Outcome(MailTask.notYet(left), failed = true)
        val label = "Send for the mail" + (mailTo?.let { " to $it" } ?: "")
        toUserScreen("the mail is sent on the user's screen, where they see it")?.let { return it }
        if (!backToMail()) {
            // r32: the mail found but changed, or not found in Drafts: stopped, said plainly (never a second mail)
            val lost = when {
                mailTo == null -> "there's no mail open in Gmail"
                mailWrong.isNotEmpty() && MailTask.composeOpen(screen ?: look()) ->
                    "the mail in Gmail no longer had its $mailWrong as Maya wrote it, so Maya didn't press Send"
                // r36 item 3: "not found" only when Maya looked at Gmail's open mail screen AND in its Drafts
                else -> MailTask.lostWords(mailParked, composeChecked, draftsLooked)
            }
            ledger.failed(MailTask.K_SEND, label, lost)
            if (mailTo != null) emit(event("maya_step").put("text", lost.replaceFirstChar { it.uppercase() } + "."))
            return Outcome(READ_MARK + (if (mailTo == null) "There's no mail open in Gmail to send. Use compose_mail first."
            else lost.replaceFirstChar { it.uppercase() } + ". Don't open it again; use done and say so."), failed = true)
        }
        val s = screen ?: look()
        val who = mailTo ?: app.maya.approvals.CommitGuard.recipient(app.maya.approvals.CommitKind.EMAIL,
            s.items.map { app.maya.approvals.UiNode(text = it.text, desc = it.desc) }) ?: "the address in the mail"
        val send = MailTask.gmailSend(s)
        if (send == null) {
            ledger.failed(MailTask.K_SEND, label, "Gmail's Send button wasn't on the screen")
            return Outcome(READ_MARK + "Gmail's Send button isn't on the screen, so the mail wasn't sent.", failed = true)
        }
        val t = tapItem(send, byPlace = false)
        if (t.denied) return t
        if (t.failed) {
            val why = plain(t.text).lineSequence().firstOrNull().orEmpty()
            ledger.failed(MailTask.K_SEND, label, why)
            log.add(ActionLog.Kind.MAIL, who, false, why)
            return t
        }
        pause(1500)
        // AG-1, phone test 23 (the summary said the mail "might not have gone" when it went): Gmail's own "Sending…" or
        // "Sent" notice counts as gone, also with another mail's screen in front (a copy opened again earlier)
        // AG-1, phone test 24: this run's mail screen closing (another mail's screen in front counts as closed), Gmail's
        // "Sending…"/"Sent" bar, or the mail in Gmail's Sent folder: each is proof that it went
        var noticed = false
        val after = readUntil(6) { noticed = noticed || MailTask.sentNotice(it); !MailTask.ourMailOpen(it, mailSubject) || noticed }
        val inSent = MailTask.ourMailOpen(after, mailSubject) && !noticed && sentFolderShows()
        if (MailTask.ourMailOpen(after, mailSubject) && !noticed && !inSent) {
            ledger.unsure(MailTask.K_SEND, label, "Send was tapped, but Gmail still showed the mail")
            log.add(ActionLog.Kind.MAIL, who, false, "Gmail still showed the mail after Send")
            return Outcome(READ_MARK + "Send was tapped, but Gmail still shows the mail: it may not have gone. Don't press Send again; use done and say so.", failed = true)
        }
        mailSent = true
        ledger.ok(MailTask.K_SEND, label)
        log.add(ActionLog.Kind.MAIL, who, true, at = now())
        emit(event("maya_step").put("text", "Sent the mail to $who."))
        val bar = if (noticed || MailTask.sentNotice(after)) " and Gmail showed its Sent notice" else ""
        val proof = if (inSent) "it shows in Gmail's Sent folder" else "its mail screen closed after Send$bar"
        discardLeftoverDrafts()
        restoreGmailView()
        return Outcome(READ_MARK + "Sent the mail to $who from Gmail ($proof).", sent = true)
    }

    /**
     * AG-1, phone test 22: after a step, the mail is sent by Maya when it is due ([mailSendDue]); null when it isn't.
     * The step's words get the send's result.
     */
    private fun sendWhenDue(): Outcome? = if (mailSendDue()) sendMail() else null

    /**
     * AG-1, AP-1, phone test 21: a screenshot of only some items of the screen (their rows: RegionShot), keys, tokens,
     * card and phone numbers masked but for what the user typed (their own mail address stays), saved in
     * Pictures/Maya under the name the model gives; later steps send it or put it in a note by that name.
     */
    private fun screenshotRegion(x: JSONObject): Outcome {
        toUserScreen("the picture is of the user's screen")?.let { return it }
        val s = look()
        val labels = mutableListOf<String>()
        val items = x.optJSONArray("items") ?: JSONArray()
        for (i in 0 until items.length()) items.optString(i).trim().takeIf { it.isNotEmpty() }?.let { labels += it }
        val ids = x.optJSONArray("ids") ?: JSONArray()
        if (labels.isEmpty() && ids.length() == 0) labels += MailTask.cropItems(task)
        val points = JSONArray()
        for (i in 0 until ids.length()) s.byId(ids.optInt(i, -1))?.let { points.put(JSONObject().put("x", it.x).put("y", it.y)) }
        for (l in labels) s.find(l)?.let { points.put(JSONObject().put("x", it.x).put("y", it.y)) }
        if (labels.isEmpty() && points.length() == 0) {
            return Outcome("Name the items to keep in the picture: their labels or item numbers from the newest list.", failed = true)
        }
        val name = RegionShot.clean(x.optString("name")).ifEmpty { RegionShot.clean(MailTask.keepTitle(task)) }.ifEmpty { "part" }
        val r = use(QuickTools.REGION, JSONObject().put("labels", JSONArray(labels)).put("points", points).put("name", name).put("keep", task))
        val shot = ScreenshotShare.shareName(r)
        val regionKey = if (mailTask && MailTask.REGION in MailTask.before(task)) MailTask.K_REGION else null
        if (stepFailed(r) || shot == null) {
            regionKey?.let { ledger.failed(it, "The screenshot of part of the mail", plain(r)) }
            return Outcome(r, failed = true, denied = userSaidNo(r))
        }
        regionKey?.let { ledger.ok(it, "The screenshot of part of the mail (\"$name\")") }
        savedPictures[name.lowercase()] = shot
        savedPictures[shot.lowercase()] = shot
        regionShot = shot
        lastShot = shot
        lastShotStep = stepsTaken
        mailDone += MailTask.REGION
        emit(event("maya_step").put("text", "Saved a screenshot of part of the screen as $name."))
        val what = if (labels.isNotEmpty()) labels.joinToString(" and ") else "those items"
        return Outcome("Saved a screenshot of only $what as \"$name\" (Pictures/Maya/$shot). Use \"file\":\"$name\" to send it or " +
            "put it in a note; don't take it again." + (if (mailTo != null && !mailSent) mailNext() else ""))
    }

    /**
     * AG-1, phone test 21: a Google Keep note with a title and a picture saved in this run: shared to Keep (Android's
     * share, the title as its subject), the title typed where Keep left it empty, saved (Keep's Save, else Back), then
     * looked for in Keep's list. In a mail task Maya goes back to the mail afterwards.
     */
    private fun keepNote(x: JSONObject): Outcome {
        val title = x.optString("title").trim().ifEmpty { MailTask.keepTitle(task).orEmpty() }
        val file = x.optString("file").trim()
        val named = if (file.isNotEmpty()) savedPicture(file) else null
        if (file.isNotEmpty() && named == null) return Outcome("No picture named \"$file\" was saved in this task. " +
            "Save it first (screenshot_region with that name).", failed = true)
        val shot = named ?: (if (mailTask) mailShot(MailTask.KEEP_NOTE) else null) ?: regionShot ?: lastShot ?: return Outcome("No picture was saved in this task yet: take it first " +
            "(screenshot_region), then keep_note with its name.", failed = true)
        toUserScreen("the note is made on the user's screen, where they see it")?.let { return it }
        val args = JSONObject().put("name", shot).put("title", title)
        x.optString("text").trim().takeIf { it.isNotEmpty() }?.let { args.put("text", it) }
        val keepKey = onceKey(LitePrompt.Action("keep_note", JSONObject().put("title", title)))
        val keepLabel = "The Keep note" + (if (title.isEmpty()) "" else " \"$title\"")
        val opened = use(QuickTools.KEEP_NOTE, args)
        if (stepFailed(opened)) {
            keepKey?.let { ledger.failed(it, keepLabel, "Google Keep didn't open with the picture") }
            return Outcome("Google Keep didn't open with the picture: " + plain(opened), failed = true, denied = userSaidNo(opened))
        }
        // r32: the picture shows in Keep's note screen (the share handed it over)
        val picInEditor = MailTask.keepPicture(readUntil(1) { MailTask.keepEditor(it) })
        saveKeepNote(title)?.let { o ->
            if (!o.denied) keepKey?.let { ledger.failed(it, keepLabel, plain(o.text)) }
            return o
        }
        val seen = keepSavedCheck(NoteTask.KeepNote(title, title)).title
        val picture = picInEditor || (seen && MailTask.keepCardPicture(screen ?: look(), title))
        // r32 (the Keep note got the wrong picture in run 27): in Maya's own mail run the note counts only with its
        // picture seen; the proof says which picture went
        val noPicture = ownMail && seen && !picture
        keepProof = "seen in Keep's list" + if (picture) ", with the picture " + pictureName(shot) else ""
        if (noPicture) {
            keepKey?.let { ledger.unsure(it, keepLabel, KEEP_NO_PICTURE) }
            emit(event("maya_step").put("text", "Keep shows the note \"$title\", but Maya couldn't see the picture in it."))
            return Outcome(READ_MARK + "Keep shows the note \"$title\", but Maya couldn't see the picture " + pictureName(shot) + " in it.")
        }
        // AG-1, r28: the note counts as saved only when Keep's list shows it (Maya's own check); otherwise it is
        // unconfirmed: one more try, then the user is asked
        if (seen || title.isEmpty()) {
            keepKey?.let { ledger.ok(it, keepLabel) }
            mailDone += MailTask.KEEP_NOTE
            log.add(ActionLog.Kind.KEEP_NOTE, title.ifEmpty { "note" }, true, at = now())
            emit(event("maya_step").put("text", "Saved a Keep note" + (if (title.isEmpty()) "" else " titled $title") + " with the picture."))
        } else {
            keepKey?.let { ledger.unsure(it, keepLabel, KEEP_UNSEEN) }
            emit(event("maya_step").put("text", "Keep's note screen closed, but Maya couldn't see \"$title\" in Keep's list."))
        }
        val back = if (mailTo != null && !mailSent && !ownMail) {
            if (backToMail()) " Back in the mail in Gmail." + mailNext() else " Maya couldn't get back to the mail in Gmail yet." + mailNext()
        } else ""
        if (!seen && title.isNotEmpty()) return Outcome(READ_MARK + "Keep's note screen closed, but Maya couldn't see the note \"$title\" in " +
            "Keep's list, so it isn't confirmed" + (if (ledger.mayRetry(keepKey ?: "")) " (you may try keep_note once more)." else ".") + back)
        return Outcome(READ_MARK + "Saved the note" + (if (title.isEmpty()) "" else " \"$title\"") + " in Google Keep with the picture" +
            (if (title.isEmpty()) "." else " (it shows in Keep's list).") + back)
    }

    /**
     * AG-1, AP-1: hands a kept picture ([shot], its share name) to WhatsApp for [who]'s chat and taps Send on the
     * user's screen, after the user's OK on Maya's card (asked before this). [what] names the picture in the chat.
     */
    private fun sharePicture(who: Who, digits: String?, shot: String, note: String, what: String, more: List<String> = emptyList(),
                             handed: (() -> Unit)? = null): Outcome =
        try {
            sharePictureOnce(who, digits, shot, note, what, more, handed)
        } finally {
            phone.preApprovePicture(session, "") // (the OK for this picture's Send taps ends with it)
        }

    /**
     * Phone test 15 (the table's picture stayed on WhatsApp's send screen): Android's share straight to WhatsApp
     * (ACTION_SEND, the picture's content address with read permission, and the chat id "jid" = number@s.whatsapp.net),
     * which opens the preview in that contact's chat; Send there is found by its description. Where WhatsApp shows its
     * contact list instead, the contact is picked (searched for when not in the first rows), then its Send. Afterwards
     * Maya looks for the picture in the chat.
     */
    private fun sharePictureOnce(who: Who, digits: String?, shot: String, note: String, what: String, more: List<String> = emptyList(),
                                 handed: (() -> Unit)? = null): Outcome {
        if (hidden) { // sent on the user's own screen, where they see it
            use("use_real_screen", JSONObject().put("why", "the picture is sent on the user's screen, where they see it"))
            hidden = false
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        }
        val args = JSONObject().put("name", shot).put("package", ScreenshotShare.WHATSAPP).put("text", note.trim())
        if (digits != null) args.put("jid", ScreenshotShare.jid(digits))
        // phone test 17: several pictures as one share (share_image's ACTION_SEND_MULTIPLE)
        if (more.isNotEmpty()) args.put("names", JSONArray(listOf(shot) + more))
        val opened = use(ScreenshotShare.SHARE, args)
        if (stepFailed(opened)) return Outcome("WhatsApp didn't open with $what. Is it installed? (${plain(opened)})", failed = true)
        // AG-1, phone test 23: from here the picture is WhatsApp's: this share is never made again in the run
        handed?.invoke()
        // AG-1, phone test 23 (the picture went twice; a second copy waited on WhatsApp's send screen): Send is tapped
        // once on each of WhatsApp's screens (the contact list's, then the preview's), never twice on one
        val tappedOn = mutableSetOf<String>()
        var taps = 0
        var pickedContact = false
        var searched = false
        var waited = 0
        var last: LiteScreen? = null
        while (!stopped()) {
            val s = look()
            last = s
            val pkg = s.front?.pkg
            if (pkg != null && !pkg.startsWith(ScreenshotShare.WHATSAPP) && !s.unreadable) {
                if (taps > 0) break // (back in another app after the send: it went)
                if (waited++ < 2) {
                    pause(1000)
                    continue
                }
                return Outcome(READ_MARK + "WhatsApp didn't open its send screen (${s.front?.title ?: pkg}).", failed = true)
            }
            val send = WhatsAppShare.sendOn(s)
            if (send == null) {
                if (taps > 0) break // the send screen is gone: sent
                // WhatsApp's own list of chats (it didn't take the number): pick the contact, once
                val row = if (pickedContact) null else ScreenshotShare.contactRow(s, who.name, who.number)
                if (row != null) {
                    pickedContact = true
                    val t = tapItem(row)
                    if (t.denied) return t
                    continue
                }
                // not among the first rows: WhatsApp's search, then the contact's name
                val search = if (pickedContact || searched) null else WhatsAppShare.searchButton(s)
                if (search != null) {
                    searched = true
                    val t = tapItem(search)
                    if (t.denied) return t
                    look().textBox()?.let { box ->
                        use(QuickTools.TYPE, JSONObject().put("element", box.id).put("text", who.name ?: who.number))
                        pause(800)
                    }
                    continue
                }
                if (waited++ < 2) {
                    pause(1000)
                    continue
                }
                val closed = closeWhatsAppSendScreen()
                return Outcome(READ_MARK + "WhatsApp's send screen opened with $what, but Maya couldn't find " +
                    (who.name ?: who.number) + " or its Send button, so it wasn't sent" +
                    (if (closed) " (Maya closed WhatsApp's send screen, so nothing waits there)." else "."), failed = true)
            }
            val stage = if (WhatsAppShare.preview(s)) "preview" else "list"
            if (stage in tappedOn || taps >= 2) {
                // (Send on this screen was tapped already: it isn't tapped again; a little longer to close, then the
                // screen is closed so no copy waits there)
                if (waited++ < SHARE_SETTLE_READS) {
                    pause(1000)
                    continue
                }
                val closed = closeWhatsAppSendScreen()
                return Outcome(READ_MARK + "Send was tapped once, but WhatsApp still showed its send screen: $what may not have gone" +
                    (if (closed) " (Maya closed WhatsApp's send screen, so no copy waits there)." else "."), failed = true)
            }
            // the note as the picture's caption, where WhatsApp didn't fill it in (on the preview only)
            var target: LiteScreen.Item = send
            if (note.isNotBlank() && WhatsAppShare.preview(s) && !s.boxHolds(note)) ScreenshotShare.captionBox(s)?.let { box ->
                use(QuickTools.TYPE, JSONObject().put("element", box.id).put("text", note.trim()))
                target = WhatsAppShare.sendOn(look()) ?: send
            }
            val t = tapItem(target)
            if (t.denied || t.failed) {
                closeWhatsAppSendScreen()
                return t
            }
            tappedOn += stage
            waited = 0
            taps++
            pictureTaps++
            pause(1500)
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        val seen = last?.let { WhatsAppShare.pictureInChat(it, note) } == true || WhatsAppShare.pictureInChat(look(), note)
        emit(event("maya_step").put("text", "Sent $what to ${who.label} on WhatsApp."))
        return Outcome(READ_MARK + "Sent $what to ${who.label} on WhatsApp" +
            (if (note.isBlank()) "" else " with \"${note.trim()}\"") +
            (if (seen) " (it shows in the chat)." else " (WhatsApp's send screen closed after Send)."), sent = true)
    }

    /**
     * AG-1, phone test 23 (a second copy of the picture was left waiting on WhatsApp's send screen): backs out of
     * WhatsApp's picture preview or its contact list (Back, and Discard where WhatsApp asks), three tries at most. True
     * when no send screen is left in front.
     */
    private fun closeWhatsAppSendScreen(): Boolean {
        for (i in 0 until 3) {
            if (stopped()) return false
            val s = look()
            val discard = WhatsAppShare.discardButton(s)
            if (discard != null) {
                use(QuickTools.TAP, JSONObject().put("element", discard.id))
                pause(600)
                continue
            }
            if (!WhatsAppShare.sendScreen(s)) return true
            use(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(600)
        }
        return !WhatsAppShare.sendScreen(look())
    }

    // ------------------------------------------------------------------ AG-1, phone test 14: the price table

    /** The model's notes, with Maya's table so far for a price-table task (the model keeps it across steps). */
    private fun notesNow(): String? {
        val t = if (PriceTable.wanted(task)) table.summary(task) else ""
        val q = queue?.takeIf { !it.allDone }?.line().orEmpty()
        // AG-1, r28 (the plan said "follow it" from step 1 on every request, so a model that lost track began again): with
        // a checklist, the plan is only the order; what is done is the checklist's
        val p = if (planNote.isNotBlank() && checklistOn()) planNote.replace(PLAN_FOLLOW, PLAN_ORDER) else planNote
        return listOf(p, notes.trim(), t, q).filter { it.isNotBlank() }.joinToString("\n").ifBlank { null }
    }

    // ------------------------------------------------------------------ AG-1, r19: plan, ask, then act

    private fun say(text: String) {
        emit(event("maya_step").put("text", text))
    }

    /**
     * AG-1, r19: the planner reads the task and the chat before it and plans (job, entities, gaps, steps, done). The
     * run's steps say which model planned and the plan. Where the plan has gaps, Maya asks the user on its question card
     * (real buttons; it stays open until answered or Stop) before any browsing; for a product, the options are the
     * models and sizes a store's search page lists. The answers make the exact search. False when the run ended here
     * (Stop, or no answer in 10 minutes). A planner that fails or answers something unreadable never stops the task.
     */
    private fun planFirst(earlier: String): Boolean {
        val ask = planner ?: return true
        say("Planning the task with ${plannerName.ifBlank { "your model" }}…")
        // AG-1, phone test 22 (tries 2 and 3: "The plan couldn't be read", so no question was asked): the answer read
        // leniently; an unreadable one asked once more as "JSON only"; still unreadable (or the planner failed), Maya's
        // own plan from the task's words, which still asks about an unclear product
        var p0: Planner.Plan? = null
        var why = ""
        for (round in 0 until 2) {
            val answer = try {
                ask(if (round == 0) Planner.messages(task, earlier) else Planner.strictMessages(task, earlier))
            } catch (e: Exception) {
                if (stopped()) {
                    stop()
                    return false
                }
                why = "Couldn't make a plan first (" + LitePrompt.cut(e.message ?: e.javaClass.simpleName, 120) + ")"
                break
            }
            if (stopped()) {
                stop()
                return false
            }
            p0 = Planner.parse(answer)
            if (p0 != null) break
            why = "The plan couldn't be read"
            if (round == 0) say("The plan couldn't be read; asking the planner once more for the plan alone…")
        }
        val made = p0 ?: Planner.fallback(task).takeIf { it.job == Planner.Job.SHOPPING || it.job == Planner.Job.MINI_APP }?.also {
            say("$why, so Maya made the plan from your request.")
        } ?: run {
            say("$why; going ahead step by step.")
            return true
        }
        // AG-1, phone test 21: a mail task's steps in the task's order (the steps before sending, then Send last)
        // AG-1, phone test 22: a shopping plan for a known line without its exact model or storage still asks about it
        val p = Planner.withProductGaps(Planner.ordered(made, task), task).let {
            // MA-5: Maya's own rules saw a widget or mini app: that is the job, whatever the planner called it
            if (writer != null && it.job != Planner.Job.MINI_APP && app.maya.miniapp.MiniAppIntent.applies(task)) it.copy(job = Planner.Job.MINI_APP, gaps = emptyList()) else it
        }
        plan = p
        say(Planner.stepLine(p, if (p0 == null) "Maya's own rules" else plannerName))
        val c = if (p.job == Planner.Job.CODING || p.job == Planner.Job.MINI_APP || p.gaps.isEmpty()) null else {
            val product = p.job == Planner.Job.SHOPPING && p.gaps.any { it.kind == "variant" || it.kind == "storage" }
            val looked = if (product) lookUpVariants(p) else Looked()
            Clarify(p, task, looked.cards, looked.lineup) { m -> sizesFor(m, looked) }
        }
        while (c != null) {
            if (stopped()) {
                stop()
                return false
            }
            val q = c.next() ?: break
            say(q.text + " (" + q.options.joinToString(" / ") + ")")
            // AG-1, AP-1, phone test 21: only the user's own answer counts (an option they picked, or their words), never
            // one that came before the card could be read; a card that couldn't be shown ends the run before any
            // search, and only the user's Skip goes on with the request as it is
            var fast = 0
            var a: String? = null
            var skipped = false
            while (true) {
                val t0 = now()
                val r = askCard(q.text, q.options)
                val took = now() - t0
                research.note("clarify", PlanAsk.logLine(q.text, q.options.size, r, took, minReadMs))
                if (stopped()) {
                    stop()
                    return false
                }
                when (PlanAsk.kind(r, took, minReadMs)) {
                    PlanAsk.Kind.STOPPED -> {
                        stop()
                        return false
                    }
                    PlanAsk.Kind.CAPPED -> {
                        finish(ApprovalAlertState.CAP_TEXT)
                        return false
                    }
                    PlanAsk.Kind.ANSWER -> a = Clarify.answerOf(r)
                    PlanAsk.Kind.TOO_FAST -> if (fast++ < PlanAsk.MAX_FAST) {
                        say("That answer came before the question could be read, so I'm asking again: ${q.text}")
                        continue
                    } else a = Clarify.answerOf(r)
                    PlanAsk.Kind.SKIPPED -> skipped = true
                    PlanAsk.Kind.NOT_SHOWN -> {
                        finish("I couldn't show you my question (\"${q.text}\"), so I stopped before searching any store: " +
                            plain(r) + " Ask me again with the exact model and storage.")
                        return false
                    }
                }
                break
            }
            c.answer(a)
            if (a != null) say("You chose: $a")
            if (skipped) {
                say("You skipped \"${q.text}\": going on with the request as it is.")
                break
            }
        }
        if (c != null) {
            planChosen = c.chosen.toList()
            if (p.job == Planner.Job.SHOPPING && (c.model != null || c.storage != null)) {
                query = c.query(query.ifEmpty { StoreResearch.query(task) })
                say("Searching the stores for: $query")
            }
        }
        planNote = Planner.block(p, planChosen, query)
        acting = true
        return true
    }

    /** AG-1, phone test 20: what the silent lookup found: cards with prices, the line's model names, the pages' words. */
    private class Looked(
        val cards: List<app.maya.web.ProductCards.Card> = emptyList(),
        val lineup: List<String> = emptyList(),
        val texts: List<String> = emptyList(),
    )

    /**
     * AG-1, r19: the real models and sizes of a product. AG-1, phone test 20 ("Which iPhone 17?" offered no 17 Pro or
     * Pro Max, and Maya's browser opened on the phone before the question): the brand's lineup page, its buy page and
     * the first store's search are read silently (web_lookup: plain HTTPS, nothing shown on the phone, about
     * Lineup.CAP_MS for all), and their models merged: the lineup page's names, the stores' titles (with prices).
     */
    private fun lookUpVariants(p: Planner.Plan): Looked {
        val base = p.product.ifBlank { query.ifEmpty { StoreResearch.query(task) } }
        if (base.isBlank()) return Looked()
        val variant = p.gaps.any { it.kind == "variant" }
        val urls = mutableListOf<String>()
        app.maya.web.Lineup.lineupUrl(base)?.let { urls += it }
        BrandPage.url(base, variant)?.let { urls += it }
        val keys = (queue?.stores ?: p.stores.mapNotNull { StoreResearch.keyOf(it) }).filter { it != "apple" }.ifEmpty { listOf("amazon") }
        for (k in keys.take(2)) StoreResearch.searchUrl(k, base)?.let { urls += it }
        say("Checking which $base models are on sale (a quick look, nothing opens on the screen)…")
        val pages = app.maya.web.Lineup.pages(use(WEB_LOOKUP, JSONObject().put("urls", JSONArray(urls.distinct())).put("wait_ms", app.maya.web.Lineup.CAP_MS)))
        if (stopped()) return Looked()
        val texts = pages.map { it.text }
        val pageModel = VariantMatch.phoneModel(base)?.takeIf { !variant }
        val cards = pages.flatMap { pg ->
            if (Regex("(?i)apple\\.com/in/shop/buy-").containsMatchIn(pg.url)) AppleStore.cards(pg.text, pg.url, pageModel)
            else app.maya.web.Lineup.cards(pg.text, pg.url)
        }
        // AG-1, phone test 21: the line's models from the brand's lineup page only (17, Air, 17 Pro, 17 Pro Max, 17e if
        // listed); the stores' pages only when that page named fewer than two
        val brandUrl = app.maya.web.Lineup.lineupUrl(base)
        val brandHost = brandUrl?.let { SiteHost.of(it) }
        val brandTexts = pages.filter { brandHost != null && SiteHost.of(it.url) == brandHost && !Regex("(?i)/shop/buy-").containsMatchIn(it.url) }.map { it.text }
        val lineup = app.maya.web.Lineup.family(brandTexts, base).ifEmpty { app.maya.web.Lineup.models(texts, base) }
        research.note("clarify", "lookup read " + pages.size + " of " + urls.distinct().size + " pages: " + pages.joinToString(", ") { it.url } +
            "; models: " + lineup.joinToString(", ").ifEmpty { "none" })
        return Looked(cards, lineup, texts)
    }

    /**
     * AG-1, phone test 20: the storage sizes for the model picked: Apple's buy page for it (read silently), else the
     * sizes the lookup's pages list near its name.
     */
    private fun sizesFor(model: String, looked: Looked): List<String> {
        val url = AppleStore.buyUrl(model)
        if (url != null && url.contains("/buy-iphone/") && !stopped()) {
            val pg = app.maya.web.Lineup.pages(use(WEB_LOOKUP, JSONObject().put("urls", JSONArray().put(url)).put("wait_ms", 6_000L)))
            val cards = pg.flatMap { AppleStore.cards(it.text, it.url, VariantMatch.phoneModel(model)) }
            val sizes = Clarify.storages(cards, model)
            if (sizes.size >= 2) return sizes
        }
        return app.maya.web.Lineup.sizes(looked.texts, model)
    }

    /** AG-1, r19: the results against the plan's done ("" when nothing is missing, or no plan was made). */
    private fun planCheckLine(): String {
        val p = plan ?: return ""
        if (!acting) return ""
        val price = PriceTable.wanted(task)
        val stores = queue?.stores.orEmpty()
        val pictures = details.values.filter { !it.shot.isNullOrBlank() }.map { it.key }.toSet()
        val shareWanted = price && wantsSend(task)
        val msgWanted = !price && p.job == Planner.Job.MESSAGING && wantsSend(task)
        val callWanted = p.job == Planner.Job.CALL
        val f = PlanCheck.Facts(
            stores = if (price) stores else emptyList(),
            rows = table.all,
            pictures = pictures,
            sendWanted = shareWanted || msgWanted,
            // (phone test 19b: a recorded send is done, never "not done")
            sent = if (shareWanted) tableShared else (log.anyDone || sentMsgs.any),
            callWanted = callWanted,
            called = callPlaced,
            contact = (StoreResearch.contact(task) ?: p.contact),
        )
        return PlanCheck.line(PlanCheck.gaps(p, f))
    }

    // ------------------------------------------------------------------ AG-1, phone test 15: research over stores

    /**
     * Opens the store's search page for the product in Maya's browser and reads its product cards itself (no
     * scrolling by the model): the list (P1, P2…, best variant match first) shows above the page.
     */
    private fun searchStore(x: JSONObject): Outcome {
        val key = StoreResearch.keyOf(x.optString("store")) ?: queue?.current()
            ?: return Outcome("Name the store: Amazon, Flipkart, Croma, Reliance Digital, Apple Store or Google Shopping.", failed = true)
        val q = fixQuery(x.optString("query").trim().ifEmpty { query }.ifEmpty { StoreResearch.query(task) })
        if (q.isEmpty()) return Outcome("Say what to search for: search_store with \"query\".", failed = true)
        if (query.isEmpty()) query = q
        // AG-1, phone test 20 (Apple stayed "not found" though Apple India sells the iPhone 17 Pro): Apple's own buy page
        // for the model first, its price read from the page's words, before any search
        if (key == "apple") appleRoute(q)?.let { return it }
        val url = StoreResearch.searchUrl(key, q)
            ?: return Outcome("Maya has no search page for ${PriceTable.display(key)}: use open_url with its search address.", failed = true)
        research.tried(key, url)
        val r = use(WEB_OPEN, JSONObject().put("url", url))
        if (stepFailed(r)) {
            research.note(key, "search page didn't open: " + LitePrompt.cut(r, 120))
            return Outcome(r + " (If it doesn't load after one more try, add_row with \"status\":\"page didn't load\".)", failed = true)
        }
        web = true
        failedTaps = 0
        page = LitePage.parse(r)
        sawApp = true
        var listLine = storeList(page?.url, key)
        // AG-1, r19: with a plan, a store whose page lists nothing like the exact product is skipped, never scrolled
        // around; AG-1, phone test 20 (the log said Amazon and Flipkart "don't list it", then "do after all"): read
        // twice more over a few seconds first, for a page still building its results
        if (plan != null && queue != null && found[key].isNullOrEmpty()) {
            for (wait in listOf(1500L, 2500L)) {
                pause(wait)
                if (stopped()) return Outcome(RunStop.STOPPED)
                listLine = storeList(page?.url, key)
                if (!found[key].isNullOrEmpty()) break
            }
            if (found[key].isNullOrEmpty()) {
                val store = PriceTable.display(key)
                // AG-1, phone test 21: Flipkart's search page read again for the exact variant (its own product page links)
                if (key == "flipkart") flipkartRetry(q)?.let { return it }
                if (table.all.none { StoreResearch.keyOf(it.store) == key && it.found }) {
                    table.put(PriceTable.Row(store, "", "", "", PriceTable.NOT_FOUND))
                    verdicts[key] = StoreVerdict.Verdict.NO_MATCH
                }
                queue?.finish(key, PriceTable.NOT_FOUND)
                research.note(key, "no matching product on its search page (read 3 times): " + whyNone(key, q))
                return Outcome(READ_MARK + "Opened $store's search for \"$q\": no matching product, so Maya marked it not found." + nextLine())
            }
        }
        return Outcome(READ_MARK + "Opened ${PriceTable.display(key)}'s search for \"$q\" in Maya's browser." + listLine)
    }

    /** AG-1, phone test 21: each store's newest page of product cards as read (for the log's "why none"). */
    private val lastCards = HashMap<String, app.maya.web.ProductCards.Page>()

    /** AG-1, phone test 21: why the store's search page gave nothing to list, for the research log. */
    private fun whyNone(key: String, q: String): String = StoreResearch.whyNone(lastCards[key], q)

    private var flipkartRetried = false

    /**
     * AG-1, phone test 21 (Flipkart was "not found" with no reason): before Flipkart is marked not found, its search for
     * the exact variant as it names its listings ([StoreResearch.flipkartUrl]) in Maya's browser; when that lists
     * nothing either, the same search read silently for its links to products' own pages (/p/itm…), the best match
     * opened and its row taken from that page (its price, its own address, its picture). Each try is in the log. Null
     * when neither found it (Flipkart is then marked not found, with why).
     */
    private fun flipkartRetry(q: String): Outcome? {
        if (flipkartRetried || stopped()) return null
        flipkartRetried = true
        val url = StoreResearch.flipkartUrl(q) ?: return null
        val store = PriceTable.display("flipkart")
        research.note("flipkart", "first search: " + whyNone("flipkart", q) + "; searching again for the exact variant")
        if (url != LinkTidy.clean(page?.url)) {
            research.tried("flipkart", url)
            val r = use(WEB_OPEN, JSONObject().put("url", url))
            if (stopped()) return Outcome(RunStop.STOPPED)
            if (!stepFailed(r)) {
                page = LitePage.parse(r)
                pause(1500)
                val line = storeList(page?.url, "flipkart")
                if (!found["flipkart"].isNullOrEmpty()) {
                    research.note("flipkart", "the exact-variant search listed ${found["flipkart"]?.size} product(s)")
                    return Outcome(READ_MARK + "Opened $store's search for the exact variant (its first search listed nothing like \"$q\")." + line)
                }
                research.note("flipkart", "the exact-variant search: " + whyNone("flipkart", q))
            } else research.note("flipkart", "the exact-variant search didn't open: " + LitePrompt.cut(r, 100))
        }
        if (stopped()) return Outcome(RunStop.STOPPED)
        val pages = app.maya.web.Lineup.pages(use(WEB_LOOKUP, JSONObject().put("urls", JSONArray().put(url)).put("wait_ms", 8_000L).put("links", true)))
        val links = pages.flatMap { it.links }
        val picks = StoreResearch.productPicks(links, q)
        research.note("flipkart", "the search read silently: " + (if (pages.isEmpty()) "it didn't answer" else "${links.size} product page links, ${picks.size} for \"$q\"") +
            (picks.firstOrNull()?.let { " (best: ${it.card.title.take(60)}, ${it.match.label})" } ?: ""))
        val best = picks.firstOrNull() ?: return null
        val href = best.card.href
        research.tried("flipkart", href)
        val o = use(WEB_OPEN, JSONObject().put("url", href))
        if (stopped()) return Outcome(RunStop.STOPPED)
        if (stepFailed(o)) {
            research.note("flipkart", "its product page didn't open: " + LitePrompt.cut(o, 100))
            return null
        }
        web = true
        page = LitePage.parse(o)
        val info = app.maya.web.ProductInfo.parse(use(WEB_PAGE_INFO, JSONObject()))
        val price = info?.price ?: run {
            research.note("flipkart", "its product page showed no price")
            return null
        }
        val title = info.title.ifBlank { best.card.title }
        table.put(PriceTable.Row(store, title, price, LinkTidy.clean(href), closest = best.match.differs.joinToString(", "), exact = best.match.exact))
        research.price("flipkart", "$price (its product page)")
        val seen = visitProduct("flipkart", store, LinkTidy.clean(href), best.match.exact, href, alts = picks.drop(1))
        val kept = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }
        queue?.finish("flipkart", kept?.let { if (it.found) it.price else it.note } ?: price)
        noteRow(kept)
        return Outcome(READ_MARK + "$store's search listed nothing at first; Maya found its product page for \"$q\" and added the row: " +
            (kept?.let { if (it.found) it.productWords + " – " + it.priceWords + " – " + it.link.ifEmpty { "no link" } else it.note } ?: price) + "." +
            seen + " " + table.summary(task) + nextLine())
    }

    /**
     * AG-1, phone test 20 (the user typed "17 Pro" and the stores were searched for "17 Pro 256GB"): a search that
     * names a model without its line's name is read against the product ("iPhone 17 Pro 256GB").
     */
    private fun fixQuery(q: String): String {
        if (q.isBlank() || VariantMatch.phoneModel(q) != null) return q
        val product = plan?.product?.ifBlank { null } ?: StoreResearch.query(task)
        if (VariantMatch.phoneModel(product) == null) return q
        val m = Clarify.typedModel(q.replace(Regex("(?i)\\b\\d{1,4}\\s?(gb|tb)\\b"), " ").trim(), product)
        if (VariantMatch.phoneModel(m) == null) return q
        return (m + (Clarify.sizeWords(q)?.let { " $it" } ?: "")).trim()
    }

    /** AG-1, phone test 20: Apple India's buy page for the product searched, read against the task when the search is short. */
    private fun appleUrl(q: String): String? {
        AppleStore.buyUrl(q)?.let { return it }
        val product = plan?.product.orEmpty()
        AppleStore.buyUrl(Clarify.typedModel(q, product.ifBlank { StoreResearch.query(task) }))?.let { return it }
        AppleStore.buyUrl("$product $q")?.let { return it }
        return AppleStore.buyUrl(task)
    }

    /**
     * AG-1, phone test 20: Apple's own store, by its buy page for the model (never its search page, which lists no
     * prices): opened, its words read in full once its prices show (up to about 8 s), the price picked from them
     * ([appleRow]). Tried once a run, wherever the run gets to Apple (search_store, a "not found" row, its slice used
     * up, the run's end). Null when the page shows no price Maya can read (the usual steps go on).
     */
    private fun appleRoute(q: String): Outcome? {
        if (appleTried) return null
        appleTried = true
        val url = appleUrl(q) ?: run {
            research.note("apple", "no Apple buy page for \"$q\"")
            return null
        }
        research.tried("apple", url)
        val r = use(WEB_OPEN, JSONObject().put("url", url))
        if (stopped()) return Outcome(RunStop.STOPPED)
        if (stepFailed(r)) {
            research.note("apple", "buy page didn't open: " + LitePrompt.cut(r, 120))
            return null
        }
        web = true
        failedTaps = 0
        page = LitePage.parse(r)
        sawApp = true
        val fq = fixQuery(q)
        val phone = VariantMatch.phoneModel(fq) != null
        var listLine = ""
        // (a Mac or an iPad: its configurations show as cards, read the usual way, so the exact one can be picked)
        if (!phone) {
            listLine = storeList(page?.url, "apple")
            if (!found["apple"].isNullOrEmpty()) return Outcome(READ_MARK + "Opened Apple Store's buy page in Maya's browser." + listLine)
        }
        var full = ""
        for (i in 0 until 5) {
            val c = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", app.maya.web.PageCheck.MAX_TEXT_LONG)))
            if (stopped()) return Outcome(RunStop.STOPPED)
            full = c?.text.orEmpty()
            if (c == null || Regex("₹\\s?[0-9]").containsMatchIn(full)) break
            if (i < 4) pause(1500)
        }
        appleRow(fq, listOf(full, page?.text.orEmpty(), page?.text.orEmpty() + "\n" + full))?.let { return it }
        if (phone) listLine = storeList(page?.url, "apple")
        return Outcome(READ_MARK + "Opened Apple Store's buy page in Maya's browser; Maya couldn't read a price for \"$fq\" from it." + listLine)
    }

    /** AG-1, phone test 20: the Apple Store row has a price. */
    private fun appleFound(): Boolean = table.all.any { StoreResearch.keyOf(it.store) == "apple" && it.found }

    /**
     * AG-1, phone test 19b (Apple was marked "not found" though Apple India sells the iPhone 17 Pro): on Apple's buy
     * page for the model, where it starts and the chosen storage's price (when the page shows it) read from the page's
     * words ([AppleStore.prices]); the row is the storage's price (exact) or the starting price. [texts]: the page's
     * words as read, tried in turn. Null when the page shows no price for the model (the usual steps go on).
     */
    private fun appleRow(q: String, texts: List<String>): Outcome? {
        if (queue == null && !PriceTable.wanted(task)) return null
        val phone = VariantMatch.phoneModel(q)
        val model = phone ?: AppleStore.macModel(q) ?: return null
        // (a Mac's or an iPad's size alone doesn't name its configuration: only where the model starts)
        val gb = if (phone != null) VariantMatch.parse(q).storageGb else null
        val p = texts.filter { it.isNotBlank() }.map { AppleStore.prices(it, model, gb) }.firstOrNull { it.price != null } ?: run {
            research.note("apple", "no price for $model in the buy page's words")
            return null
        }
        val price = p.price ?: return null
        val store = PriceTable.display("apple")
        val link = LinkTidy.clean(page?.url).takeIf { it.isNotEmpty() && !LinkTidy.isSearch(it) } ?: appleUrl(q).orEmpty()
        research.price("apple", (if (p.exact) "" else "from ") + price)
        table.put(PriceTable.Row(store, p.title, price, link, starting = !p.exact, exact = p.exact))
        val seen = visitProduct("apple", store, link, p.exact, fromPage = true)
        val kept = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }
        queue?.finish("apple", kept?.let { if (it.found) it.price else it.note } ?: price)
        noteRow(kept)
        return Outcome(READ_MARK + "Opened $store's buy page for $model; Maya read its price and added the row: ${p.title} – " +
            (if (p.exact) price else "$price (starting price; the page shows no price for the storage asked for)") + " – " +
            (kept?.link?.ifEmpty { null } ?: link) + "." + seen + " " + table.summary(task) + nextLine())
    }

    /**
     * After a store's page opened in a price-table task: its product cards read from the page (web_products), ranked
     * by the task's variant, shown above the page from now on. Its line for the step's result ("" for no store page).
     */
    private fun storeList(url: String?, known: String? = null): String {
        if (queue == null && !PriceTable.wanted(task)) return ""
        val key = known ?: StoreResearch.keyOfUrl(url) ?: return ""
        val q = query.ifEmpty { StoreResearch.query(task) }.ifEmpty { return "" }
        val r = use(WEB_PRODUCTS, JSONObject())
        val pg = app.maya.web.ProductCards.parse(r)
        val listed = StoreResearch.rank(pg.cards, q)
        found[key] = listed
        lastCards[key] = pg
        // AG-1, phone test 21: a newer search that lists the product opens the store again
        if (listed.isNotEmpty() && verdicts[key] == StoreVerdict.Verdict.NO_MATCH) verdicts.remove(key)
        listStore = key
        listUrl = page?.url
        val best = listed.firstOrNull()
        return when {
            best == null -> " Maya found no matching product cards on it: look at the page once, or add_row \"not found\"."
            best.match.exact -> " Maya listed ${listed.size} product${if (listed.size == 1) "" else "s"} above the page; ${best.id} is an exact match: add_row with \"pick\":\"${best.id}\"."
            else -> " Maya listed ${listed.size} product${if (listed.size == 1) "" else "s"} above the page (no exact match; ${best.id} is the closest): pick one with add_row \"pick\"."
        }
    }

    /** What the model is told after a store's row: the next store, or the send (or done) once every store has one. */
    private fun nextLine(): String {
        val q = queue ?: return ""
        val next = q.current()
        return when {
            next != null -> " Next: ${PriceTable.display(next)} (search_store)."
            PriceTable.wanted(task) && wantsSend(task) && !tableShared ->
                " Every store has a row: now use share_table" + (StoreResearch.contact(task)?.let { " with \"$it\"" } ?: "") + "."
            else -> " Every store has a row: use done."
        }
    }

    /**
     * After each step: it counts against the store in work. When that store used up its slice of steps or time (or
     * the model keeps going round), Maya adds its exact match from the list if it has one, else marks it not found,
     * and the model is told to go on with the next store.
     */
    private fun queueCheck(a: LitePrompt.Action, steps: MutableList<LitePrompt.Step>) {
        val q = queue ?: return
        if (a.kind == "add_row" || a.kind == "share_table" || a.kind == "done") return
        val cur = q.current() ?: return
        q.step(cur, stepNow)
        if (!q.over(cur, stepNow) && !loops.stuck) return
        val store = PriceTable.display(cur)
        val best = found[cur]?.firstOrNull()?.takeIf { it.match.exact }
        // AG-1, phone test 20: Apple's own buy page before Apple is given up
        if (cur == "apple" && !appleTried) appleRoute(query.ifEmpty { StoreResearch.query(task) })?.takeIf { appleFound() }?.let { o ->
            loops.reset()
            if (steps.isNotEmpty()) {
                val last = steps.removeAt(steps.size - 1)
                steps += last.copy(result = last.result + "\n" + o.text.removePrefix(READ_MARK))
            }
            return
        }
        val said = if (best != null) {
            val cleaned = LinkTidy.clean(best.card.href)
            table.put(PriceTable.Row(store, best.card.title, best.card.price, if (app.maya.web.PageCheck.unstable(cleaned)) "" else cleaned,
                starting = best.card.starting, exact = true))
            research.price(cur, best.card.price)
            // (its product page too: the row's link is the page's final address, and its picture)
            visitProduct(cur, store, cleaned.ifEmpty { best.card.href }, true, best.card.href)
            q.finish(cur, table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }?.let { if (it.found) it.price else it.note } ?: best.card.price)
            storeSaid[cur] = true
            "Moving on: $store took its share of steps, so Maya added its exact match (${best.id}, ${best.card.price})."
        } else {
            if (table.all.none { StoreResearch.keyOf(it.store) == cur }) table.put(PriceTable.Row(store, "", "", "", PriceTable.NOT_FOUND))
            q.finish(cur, PriceTable.NOT_FOUND)
            storeSaid[cur] = false
            "Moving on: $store took its share of steps without a row, so Maya marked it not found."
        }
        loops.reset()
        // AG-1, phone test 20: the step log says each store's result once, from the final rows (sayStores)
        emit(event("maya_step").put("text", "Moving on from $store to the next store."))
        if (steps.isNotEmpty()) {
            val last = steps.removeAt(steps.size - 1)
            steps += last.copy(result = last.result + "\n" + said + nextLine())
        }
    }

    /**
     * AG-1, phone test 15: the model ended a price-table task (done, or out of steps or time) with stores never
     * checked or without the send the task asks for. Those stores are marked "not checked", and the table goes to the
     * contact the task names with share_table (Maya's own card asks the user first). False when there is nothing to
     * do here (no table, or no contact named): the usual answer then.
     */
    private fun finishTable(answer: String): Boolean {
        if (!PriceTable.wanted(task) || table.isEmpty()) return false
        // AG-1, phone test 20: Apple's own buy page before Apple is left unchecked
        if ("apple" in table.missingKeys(task) && queue != null && !appleTried && !stopped()) appleRoute(query.ifEmpty { StoreResearch.query(task) })
        for (k in table.missingKeys(task)) {
            table.put(PriceTable.Row(PriceTable.display(k), "", "", "", NOT_CHECKED))
            queue?.finish(k, NOT_CHECKED)
        }
        if (!wantsSend(task) || tableShared) return false
        val who = StoreResearch.contact(task) ?: return false
        if (stopped()) {
            stop()
            return true
        }
        emit(event("maya_step").put("text", "Sending the table to $who…"))
        val out = shareTable(who, "", "")
        if (stopped()) {
            stop()
            return true
        }
        finish(when {
            out.denied -> saidNo()
            out.failed -> answer.ifBlank { "I couldn't send the table: " + plain(out.text) }
            else -> answer
        })
        return true
    }

    /** The task asks to send the table, it has rows, and it hasn't gone yet. */
    private fun sharePending(): Boolean = PriceTable.wanted(task) && wantsSend(task) && !table.isEmpty() && !tableShared

    /** AG-1, phone test 19b: the last "Result per store" line the log showed. */
    private var storesSaid = ""

    /** AG-1, phone test 19b: the step log's line of every store's result, from the table's own rows (once per change). */
    private fun sayStores() {
        // AG-1, phone test 20: once a run, from the final rows (the table and the log never disagree)
        if (storesLogged) return
        val line = ProductReport.storesLine(table, query.ifEmpty { StoreResearch.query(task) }, details)
        if (line.isEmpty() || line == storesSaid) return
        storesSaid = line
        storesLogged = true
        say(line)
    }

    /** AG-1, phone test 19b: what the step log last said of each store (place key): true it has a price, false none. */
    private val storeSaid = HashMap<String, Boolean>()

    /**
     * AG-1, phone test 21 (the log said Amazon had "no matching product (read 3 times)" while its row said ₹1,19,990;
     * Reliance's log "no matching product", its row "page didn't load"): each store's verdict from Maya's own check of
     * its pages ([StoreVerdict]). A row comes only from it: the model's own status or a price it saw elsewhere never
     * replaces it.
     */
    private val verdicts = HashMap<String, StoreVerdict.Verdict>()

    /**
     * AG-1, phone test 19b (the log said Amazon and Flipkart "don't list" the phone while the table had them at
     * ₹1,30,900): a store's row recorded after the log said otherwise is said again in the log, from the row itself.
     */
    private fun noteRow(r: PriceTable.Row?) {
        r ?: return
        val k = StoreResearch.keyOf(r.store) ?: LiteScreen.norm(r.store)
        val before = storeSaid[k]
        storeSaid[k] = r.found
        // AG-1, phone test 20: no "after all" lines: each store's result is said once, from the final rows (sayStores)
        if (before == null || before == r.found) return
    }

    /**
     * A row of Maya's price table. The price is kept only when the page (or the screen) Maya read shows it, and as
     * the page shows it; never the model's own figure. The link is the page's: the web address of the item the model
     * named (web_link reads it from the page), else the page's own address; none in an app. A store without the
     * product is kept as "not found" (or why: "page didn't load").
     */
    private fun addRow(x: JSONObject): Outcome {
        val store = x.optString("store").trim().take(40)
        if (store.isEmpty()) return Outcome("Give the store's name.", failed = true)
        val product = SecretMask.maskText(x.optString("product").trim()).take(140)
        val price = x.optString("price").trim()
        val status = x.optString("status").trim()
        val key = StoreResearch.keyOf(store)
        val pick = x.optString("pick").trim()
        // AG-1, phone test 20: Apple is never "not found" before its own buy page was read
        if (key == "apple" && queue != null && !appleTried && pick.isEmpty() && (price.isEmpty() || PriceTable.saysNotFound(status))) {
            appleRoute(query.ifEmpty { StoreResearch.query(task) })?.let { if (appleFound()) return it }
        }
        // AG-1, phone test 15: a product from Maya's list (read from the store's page): its name, price and link
        if (pick.isNotEmpty() && !PriceTable.saysNotFound(status)) {
            val list = (key?.let { found[it] } ?: listStore?.let { found[it] }).orEmpty()
            val item = list.firstOrNull { it.id.equals(pick, ignoreCase = true) }
                ?: return Outcome("Not added: there's no $pick in Maya's list for $store. Use an id from the newest list (P1, P2…), " +
                    "or add_row with \"status\":\"not found\".", failed = true)
            // AG-1, phone test 20 (Flipkart's row kept its short /tyy/…/pr link): the listing's own address is only where
            // Maya goes; the row's link is the product page's final address once it loaded (visitProduct), never this
            val raw = item.card.href
            val cleaned = LinkTidy.clean(raw)
            val link = if (app.maya.web.PageCheck.unstable(cleaned)) "" else cleaned
            key?.let { research.price(it, item.card.price) }
            // phone test 15: what differs from the variant asked for is kept apart (the WhatsApp text says "closest
            // match"), and Apple's price for another configuration is only where the asked one starts from
            val row = PriceTable.Row(store, item.card.title, item.card.price, link,
                closest = item.match.differs.joinToString(", "), starting = item.card.starting || key == "apple" && !item.match.exact,
                exact = item.match.exact)
            table.put(row)
            // phone test 17: its product page, for the specs and a picture
            val seen = visitProduct(key, store, cleaned.ifEmpty { raw }, item.match.exact, raw)
            val kept = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) } ?: row
            key?.let { queue?.finish(it, if (kept.found) kept.price else kept.note) }
            noteRow(kept)
            if (!kept.found) return Outcome(seen.trim() + " " + table.summary(task) + nextLine())
            return Outcome("Added to the table: $store – ${StoreResearch.product(item)} – ${kept.priceWords} – " +
                kept.link.ifEmpty { "no link" } + "." + seen + " " + table.summary(task) + nextLine())
        }
        // AG-1, phone test 21: Maya's own check of the store's pages decides its row, never the model's status
        val verdict = key?.let { verdicts[it] }
        val have = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }
        if (key != null && verdict != null && have != null && StoreVerdict.keeps(verdict, pick.isNotEmpty())) {
            research.note(key, "the model's row (" + (if (price.isNotEmpty()) price else status.ifBlank { "no price" }) + ") not used: " + verdict.words)
            return Outcome("Kept $store's row from Maya's own check of its pages (${verdict.words}): " +
                (if (have.found) have.priceWords else have.note.ifBlank { PriceTable.NOT_FOUND }) + ". " + table.summary(task) + nextLine())
        }
        if (price.isEmpty() || PriceTable.saysNotFound(status)) {
            val note = PriceTable.note(status)
            table.put(PriceTable.Row(store, "", "", "", note))
            key?.let { queue?.finish(it, note) }
            noteRow(table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) })
            return Outcome("Added to the table: $store – $note. " + table.summary(task) + nextLine())
        }
        // AG-1, phone test 21: a price is only taken from the store's own page (never one seen on another store's)
        if (web && key != null) {
            val on = StoreResearch.keyOfUrl(page?.url)
            if (on != key) return Outcome("Not added: the page open in Maya's browser is " + (on?.let { PriceTable.display(it) + "'s" } ?: "not $store's") +
                ", not $store's. Use search_store for $store and add_row with \"pick\" from Maya's list.", failed = true)
        }
        val pageText = if (web) page?.text.orEmpty() else lastRaw
        // phone test 15 (Apple's row came from its general MacBook Pro page): the configuration asked for, where
        // Maya's list of that store's page has it exactly, is the row
        val exact = key?.let { found[it] }?.firstOrNull { it.match.exact }
        if (key == "apple" && exact != null && PriceText.digits(exact.card.price) != PriceText.digits(price)) {
            val link = LinkTidy.clean(exact.card.href)
            table.put(PriceTable.Row(store, exact.card.title, exact.card.price, link, starting = exact.card.starting, exact = true))
            visitProduct("apple", store, link, true)
            queue?.finish("apple", exact.card.price)
            return Outcome("Added to the table: $store – ${exact.card.title} – ${exact.card.price} – " + link.ifEmpty { "no link" } +
                " (the configuration asked for, ${exact.id} in Maya's list, instead of $price). " + table.summary(task) + nextLine())
        }
        val shown = PriceText.onPage(price, pageText) ?: return Outcome("Not added: the page Maya read doesn't show the " +
            "price \"$price\". Add only a price you see in the newest page list (scroll to the product first), or add_row " +
            "with \"status\":\"not found\".", failed = true)
        var link = ""
        var said = ""
        if (web) {
            if (x.has("id")) {
                val r = use(WEB_LINK, JSONObject().put("ref", x.getInt("id")))
                link = LinkTidy.clean(app.maya.web.WebScripts.linkFrom(r))
                if (link.isEmpty()) said = " (item ${x.getInt("id")} has no link, so the page's own address is used)"
            }
            if (link.isEmpty()) link = LinkTidy.clean(page?.url)
        }
        // AG-1, phone test 16: a store's search page is never a product's link
        if (link.isNotEmpty() && LinkTidy.isSearch(link)) {
            return Outcome("Not added: that is ${store}'s search page, not the product's own page. Use add_row with \"pick\" from " +
                "Maya's list (it has each product's own link), or the id of the product's own link on the page; if there is no " +
                "product page for it, add_row with \"status\":\"${PriceTable.NO_LISTING}\".", failed = true)
        }
        // phone test 15: a price the page gives as a starting one ("From ₹…"), or Apple's general page for a model
        val starting = PriceText.startsFrom(shown, pageText) || key == "apple" && StoreResearch.appleGeneralPage(page?.url)
        val row = PriceTable.Row(store, product, shown, link, starting = starting)
        table.put(row)
        key?.let { research.price(it, (if (starting) "from " else "") + shown + " (read on " + LinkTidy.clean(page?.url).ifEmpty { "the screen" } + ")") }
        // phone test 17: the product page it came from (in Maya's browser), for the specs and a picture
        val seen = if (web && link.isNotEmpty()) visitProduct(key, store, link, ProductReport.exact(row, query.ifEmpty { StoreResearch.query(task) }) == true) else ""
        val kept = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) } ?: row
        key?.let { queue?.finish(it, if (kept.found) kept.price else kept.note) }
        noteRow(kept)
        if (!kept.found) return Outcome(seen.trim() + " " + table.summary(task) + nextLine())
        return Outcome("Added to the table: $store – ${product.ifEmpty { "(no name)" }} – ${kept.priceWords} – " +
            kept.link.ifEmpty { "no link (seen in an app)" } + said + "." + seen + " " + table.summary(task) + nextLine())
    }

    /**
     * AG-1, phone test 17: the store's product page ([link], the listing picked for the table) opened in Maya's browser:
     * what it says of the product (its name, price, description and key specs: [app.maya.web.ProductInfo]) and a
     * picture of it scrolled to its title and price (masked like every step picture, kept in Pictures/Maya). Read only
     * in store research, with enough of the store's slice and of the run's time left. Where the page shows another
     * price than the search card did (an offer that changed), the table takes the page's. Its words for the step's
     * result ("" when the page wasn't read).
     */
    private fun visitProduct(key: String?, store: String, link: String, exact: Boolean, raw: String = link, fromPage: Boolean = false,
                             alts: List<StoreResearch.Listed> = emptyList()): String {
        val q = queue ?: return ""
        if (link.isBlank() || stopped()) return ""
        val rk = key ?: LiteScreen.norm(store)
        val t = now()
        // AG-1, phone test 20 (Flipkart's row kept its short link and had no picture: the visit was skipped for time):
        // the page is always opened and checked, and its picture taken; only its description is left out when short
        val short = (key != null && q.timeLeft(key, t) < VISIT_MIN_MS) || (timeCapMs > 0 && timeCapMs - (t - runStarted) < VISIT_RESERVE_MS)
        // (the listing's tidy address when it is a product page's; else its own address as the page had it: Flipkart's
        // short /tyy/…/pr link needs its query, without which it opens "E002")
        val target = if (raw.isNotBlank() && raw != link && (link.isBlank() || app.maya.web.PageCheck.unstable(link))) raw else link
        fun go(u: String): Boolean {
            research.tried(rk, u)
            val r = use(WEB_OPEN, JSONObject().put("url", u))
            if (stepFailed(r)) {
                research.note(rk, "didn't open: " + LitePrompt.cut(r, 100))
                return false
            }
            web = true
            page = LitePage.parse(r)
            return true
        }
        val onIt = web && LinkTidy.clean(page?.url).let { it.isNotEmpty() && (it == link || it == LinkTidy.clean(target)) }
        if (!onIt && !go(target) && stopped()) return ""
        if (stopped()) return ""
        // AG-1, phone test 19b/20: the product page really showed (a title and a price, no "Something went wrong",
        // "E002", "404", "Access denied") and its final address is a product page's (never a short or search link)
        var check = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", VISIT_CHECK_CHARS)))
        // AG-1, phone test 21 (Apple's buy page: "it showed no price", its price far down the page): read in full once
        if (check != null && app.maya.web.PageCheck.noPrice(check)) {
            val more = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", app.maya.web.PageCheck.MAX_TEXT_LONG)))
            if (more != null) check = more
        }
        var fin = finalLink(check, target)
        val first = check
        // a listing that opened a list instead of the product (Flipkart's ~cs-…/pr page): its best matching product
        val alt = if (fin == null && first != null && app.maya.web.PageCheck.error(first.title + " " + first.h1, first.text) == null) listingProduct(key) else null
        if (alt != null) {
            research.note(rk, "the listing opened a list; its product: $alt")
            if (go(alt)) {
                check = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", VISIT_CHECK_CHARS)))
                fin = finalLink(check, alt)
            }
        }
        // AG-1, phone test 21: the row's price was read from this very page's words (Apple's buy page, "From ₹…"): the
        // page counts as checked for it; the row keeps its (starting) price, never "page didn't load"
        if (fin == null && fromPage && check?.let { app.maya.web.PageCheck.error(it.title + " " + it.h1, it.text) } == null) {
            check?.let { research.note(rk, "page check: " + (app.maya.web.PageCheck.why(it) ?: "its address isn't a product page's") +
                "; the row keeps the price read from the page's own words") }
            fin = LinkTidy.clean(page?.url).takeIf { it.isNotEmpty() && !LinkTidy.isSearch(it) } ?: link
        }
        if (fin == null) {
            check?.let { research.note(rk, "page check: " + (app.maya.web.PageCheck.why(it) ?: "not a product page's address (${it.url})")) }
            pause(1500)
            if (stopped()) return ""
            if (go(target)) {
                check = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", VISIT_CHECK_CHARS)))
                fin = finalLink(check, target)
            }
        }
        // AG-1, phone test 22 (Flipkart's found link opened its "E002" error page, round after round): the next search
        // results' own product links (up to 3), each checked the same way; the first that loads is the row's listing
        var exactNow = exact
        if (fin == null && key != null && key != "apple" && !fromPage) {
            val tried = mutableSetOf(LinkTidy.clean(target), LinkTidy.clean(link), LinkTidy.clean(raw)).filter { it.isNotEmpty() }.toMutableSet()
            // (the store's other listings: the silent search's product links, Maya's list for the store, its last page's cards)
            val pool = alts + found[key].orEmpty().ifEmpty {
                lastCards[key]?.let { StoreResearch.rank(it.cards, query.ifEmpty { StoreResearch.query(task) }) }.orEmpty()
            }
            for (alt in StoreResearch.alternates(pool, tried)) {
                if (stopped()) return ""
                val why = check?.let { app.maya.web.PageCheck.why(it) } ?: "its address isn't a product page's"
                research.note(rk, "the listing's page didn't load ($why); trying the next search result: " + alt.card.href)
                tried += LinkTidy.clean(alt.card.href)
                if (!go(alt.card.href)) continue
                check = app.maya.web.PageCheck.parse(use(WEB_CHECK, JSONObject().put("max", VISIT_CHECK_CHARS)))
                val f = finalLink(check, alt.card.href) ?: continue
                fin = f
                exactNow = alt.match.exact
                table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }?.let { r ->
                    table.put(r.copy(product = alt.card.title, price = alt.card.price.ifBlank { r.price }, link = f,
                        starting = alt.card.starting, exact = alt.match.exact, closest = if (alt.match.exact) "" else alt.match.differs.joinToString(", ")))
                }
                research.price(rk, alt.card.price + " (the next search result, ${alt.id}: the first listing's page didn't load)")
                break
            }
        }
        if (fin == null) {
            val why = check?.let { app.maya.web.PageCheck.why(it) } ?: "its address isn't a product page's"
            val note = PriceTable.note("page didn't load")
            table.put(PriceTable.Row(store, "", "", "", note))
            details.remove(LiteScreen.norm(store))
            verdicts[rk] = StoreVerdict.Verdict.PAGE_FAILED
            research.note(rk, "marked \"$note\" ($why)")
            research.capture(rk, "none (page didn't load)")
            return " Its product page didn't load after one more try ($why), so Maya marked $store \"$note\" (no link, no picture)."
        }
        // AG-1, phone test 20: the row's link is always the loaded product page's own address, read from the page
        val pageLink: String = fin
        verdicts[rk] = StoreVerdict.Verdict.VERIFIED
        research.finalUrl(rk, pageLink)
        table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }?.let { if (it.link != pageLink) table.put(it.copy(link = pageLink)) }
        val info = if (short) null else app.maya.web.ProductInfo.parse(use(WEB_PAGE_INFO, JSONObject()))
        if (stopped()) return ""
        val rowNow = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }
        // AG-1, phone test 20 (Croma's picture was black): when no picture of the page comes out, a card of its words
        val shotArgs = JSONObject().put("store", key ?: store).put("product", true).put("store_name", store)
            .put("fallback_title", (info?.title ?: check?.h1?.ifBlank { null } ?: check?.title ?: rowNow?.product).orEmpty().take(200))
            .put("fallback_price", (rowNow?.takeIf { it.found }?.let { (if (it.starting) "from " else "") + it.price } ?: info?.price).orEmpty())
            .put("fallback_url", pageLink)
        // AG-1, phone test 22: the row's price scrolled into view, so the picture shows the price the row has
        rowNow?.takeIf { it.found }?.let { shotArgs.put("price", it.price) }
        val shotAnswer = use(WEB_SHOT, shotArgs)
        val shot = if (stepFailed(shotAnswer)) null else ScreenshotShare.shareName(shotAnswer)
        research.capture(rk, when {
            shot == null -> "none: " + LitePrompt.cut(shotAnswer, 120)
            app.maya.web.PageTextCard.isCard(shot) -> "page text card ($shot): " + (Regex("\\(capture: ([^)]*)\\)").find(shotAnswer)?.groupValues?.get(1) ?: "blank")
            else -> "picture ok ($shot" + (Regex("\\(capture: ([^)]*)\\)").find(shotAnswer)?.groupValues?.get(1)?.let { ", $it" } ?: "") + ")"
        })
        val listing = rowNow?.product.orEmpty()
        details[LiteScreen.norm(store)] = ProductReport.Detail(key.orEmpty(), store, pageLink, info, shot, exactNow, listing)
        var said = ""
        val row = table.all.firstOrNull { LiteScreen.norm(it.store) == LiteScreen.norm(store) }
        val pagePrice = info?.price
        if (row != null && row.found && !row.starting && pagePrice != null && PriceText.digits(pagePrice) != PriceText.digits(row.price)) {
            val a = PriceText.digits(pagePrice)?.toDoubleOrNull()
            val b = PriceText.digits(row.price)?.toDoubleOrNull()
            if (a != null && b != null && b > 0 && a / b in 0.6..1.4) {
                table.put(row.copy(price = pagePrice))
                research.price(rk, pagePrice + " (the product page's; the card showed ${row.price})")
                said += " Its product page shows $pagePrice (the search card showed ${row.price}): the table has the page's price."
            }
        }
        val specs = info?.specs?.lines()?.filter { it.second != app.maya.web.ProductInfo.NOT_LISTED }?.joinToString("; ") { "${it.first} ${it.second}" }
        said += when {
            info == null && shot == null -> " (Maya couldn't read its product page.)"
            else -> " Read its product page" + (if (!specs.isNullOrBlank()) " ($specs)" else "") + (if (shot != null) " and took a picture of it" else "") + "."
        }
        return said
    }

    /**
     * AG-1, phone test 20: the page's final address for the table when it is a loaded product page (a title and a
     * price, no error words; its canonical or own address on the store's site, not a search, short or tracking link);
     * null when it isn't. Without a check's answer (none came back), the address the browser shows, under the same
     * rules about short and search links.
     */
    private fun finalLink(check: app.maya.web.PageCheck.Check?, fallback: String): String? {
        if (check == null) {
            val u = LinkTidy.clean(page?.url).ifEmpty { LinkTidy.clean(fallback) }
            return u.takeIf { it.isNotEmpty() && !LinkTidy.isSearch(it) && !app.maya.web.PageCheck.unstable(it) }
        }
        if (!app.maya.web.PageCheck.loaded(check)) return null
        val c = app.maya.web.PageCheck.canonical(check, "")
        return c.takeIf { it.isNotEmpty() && !LinkTidy.isSearch(it) && !app.maya.web.PageCheck.unstable(it) }
    }

    /**
     * AG-1, phone test 20: on a store page that is a list (a listing's link opened a list of variants), the best match
     * for the search with a product page's own link, or null.
     */
    private fun listingProduct(key: String?): String? {
        key ?: return null
        val q = query.ifEmpty { StoreResearch.query(task) }.ifEmpty { return null }
        val listed = StoreResearch.rank(app.maya.web.ProductCards.parse(use(WEB_PRODUCTS, JSONObject())).cards, q)
        return listed.map { it.card.href }.firstOrNull { h ->
            val c = LinkTidy.clean(h)
            c.isNotEmpty() && !LinkTidy.isSearch(c) && !app.maya.web.PageCheck.unstable(c)
        }
    }

    /**
     * AG-1, phone test 20: the research log written to Maya's files (Android/data/app.maya/files/research/latest.txt),
     * once, at the run's end.
     */
    private var researchSaved = false

    private fun saveResearch() {
        if (researchSaved || research.isEmpty || stopped()) return
        researchSaved = true
        use(SAVE_RESEARCH_LOG, JSONObject().put("text", research.text(table)))
    }

    /** AG-1, phone test 17: the product's bio from the store pages Maya read (null when none could be read). */
    private fun bioNow(): ProductReport.Bio? =
        ProductReport.bio(details.values.toList(), PriceTable.title(tableTitle.ifBlank { null }, task).removePrefix("Prices: "),
            query.ifEmpty { StoreResearch.query(task) })

    /** AG-1, phone test 16: the table's labels and links checked (exact only when shown, no search page as a link). */
    private fun relabel() = ProductReport.relabel(table, query.ifEmpty { StoreResearch.query(task) }, details)

    /**
     * AG-1, AP-1, phone test 14: sends Maya's table to [contact] on WhatsApp: first the message (every row, with its
     * full link), then the picture of the table (made by save_table_image, kept in Pictures/Maya) with a short caption.
     * One card of Maya's names both (Only this time / Always with this contact / Never); without one (or where the
     * user's Always isn't there), Guard asks at each Send button. Sent once per table and person.
     */
    private fun shareTable(contact: String, titleIn: String, captionIn: String): Outcome {
        if (table.isEmpty()) return Outcome(PriceTable.EMPTY, failed = true)
        val who = resolve(contact) ?: return notFound(contact)
        who.stop?.let { return it }
        lastWho = who.label
        val intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") }
        val digits = intl?.let { WhatsAppLink.number(it) }
        if (intl == null || digits == null) {
            return Outcome("WhatsApp needs ${who.label}'s number with its country code (like +91…). Give the number that way.", failed = true)
        }
        // AG-1, phone test 16: labels and links checked first (and the same table is never sent twice)
        relabel()
        sayStores()
        val once = SendOnce.key("TABLE", who.number, table.signature())
        sendTries[once]?.let { return SendOnce.again(it, who.label) }
        val title = PriceTable.title(titleIn, task)
        tableTitle = title
        // AG-1, phone test 17: the bio (name, what it is, key specs) first, then a line a store with its listing, exact
        // or closest match, price and link; the store pages' pictures after the table's
        val message = ProductReport.whatsappText(table, title, bioNow(), query.ifEmpty { StoreResearch.query(task) }, details)
        val caption = captionIn.trim().ifEmpty { PriceTable.caption(title) }
        val pages = ProductReport.shots(table, details)
        // the picture first, so the one card names every send
        val made = use(TABLE_IMAGE, table.toJson(title))
        val shot = if (stepFailed(made)) null else ScreenshotShare.shareName(made)
        // AG-1, phone test 18: the pictures are this run's kept files, by name (one Maya no longer has is left out and
        // said, never replaced by a screenshot of the screen); the whole share is one fixed sequence (TableShare)
        val asked = listOfNotNull(shot) + pages.map { it.first }
        val kept = if (asked.isEmpty()) null else TableShare.kept(use(TableShare.KEPT, TableShare.keptArgs(asked)), asked)
        val plan = TableShare.plan(message, ScreenshotShare.jid(digits), shot, caption, pages, kept)
        val tablePic = plan.pictures.firstOrNull { it.table }
        val storePics = plan.pictures.filter { !it.table }.map { it.name to it.caption }
        val words = ProductReport.cardWords(message, tablePic != null, caption, storePics.map { it.second })
        val card = phone.approve(session, CommsKind.WHATSAPP, who.name, intl, words)
        when (card.status) {
            Direct.Status.DENIED -> return Outcome(card.text, denied = true).also { sendTries[once] = it }
            Direct.Status.CHANGES -> return Outcome(card.text, failed = true)
            else -> Unit
        }
        if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        tableTried = true
        sharingTable = true
        try {
            val text = sendTableText(who, plan, card)
            log.add(ActionLog.Kind.WHATSAPP, who.label, text.sent, if (text.sent) "" else plain(text.text).lineSequence().firstOrNull().orEmpty())
            if (!text.sent) {
                val out = if (text.denied) text else Outcome(text.text, failed = true)
                sendTries[once] = out
                return out
            }
            tableShared = true
            val left = TableShare.leftOutWords(plan.leftOut)
            shareNote = left.trim()
            if (tablePic == null && storePics.isEmpty()) {
                return Outcome(READ_MARK + "Sent the table to ${who.label} on WhatsApp (the message with every link)." +
                    (if (shot == null) " The picture of the table couldn't be made: ${plain(made)}" else "") + left, sent = true).also { sendTries[once] = it }
            }
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            // the user's one OK named every send: it covers WhatsApp's Send for the pictures too
            if (card.status == Direct.Status.DONE) {
                phone.preApprove(session, CommsCard.text(CommsKind.WHATSAPP, if (who.name == null) intl else "${who.name} ($intl)", words))
                // (WhatsApp's picture screens show no words Guard could match to that OK: it covers their Send taps for
                // this one picture, in WhatsApp only, for a short while)
                phone.preApprovePicture(session, ScreenshotShare.WHATSAPP)
            }
            var pic: Outcome? = null
            if (tablePic != null) {
                // (WhatsApp's chat is in front after the message: Home first, so the picture's send screen is the one read next)
                plainStep(QuickTools.PRESS, JSONObject().put("button", "home"))
                pic = sharePicture(who, digits, tablePic.name, tablePic.caption, "the picture of the table")
                log.add(ActionLog.Kind.TABLE_PICTURE, who.label, pic.sent, if (pic.sent) "" else plain(pic.text).lineSequence().firstOrNull().orEmpty())
            }
            // phone test 17: then the store pages' pictures (the same one OK covers them), each with its own store's caption
            val more = if (pic?.denied == true || storePics.isEmpty() || stopped()) null else {
                val p = sendStorePictures(who, digits, storePics, card.status == Direct.Status.DONE)
                log.add(ActionLog.Kind.STORE_PICTURES, who.label, p.sent, if (p.sent) "" else plain(p.text).lineSequence().firstOrNull().orEmpty())
                p
            }
            val pagesWords = when {
                more == null -> ""
                more.sent -> ", then the store pages' pictures"
                else -> " (the store pages' pictures didn't go: " + plain(more.text) + ")"
            }
            val noTable = if (shot == null) " The picture of the table couldn't be made." else ""
            val out = when {
                pic == null -> Outcome(READ_MARK + "Sent the table to ${who.label} on WhatsApp: the message with every link" + pagesWords + "." + noTable + left, sent = true)
                pic.sent -> Outcome(READ_MARK + "Sent the table to ${who.label} on WhatsApp: the message with every link, then the picture of the table" + pagesWords + "." + left, sent = true)
                pic.denied -> pic
                else -> Outcome(READ_MARK + "Sent the table's message with every link to ${who.label} on WhatsApp, but the picture didn't go: " + plain(pic.text) + pagesWords + left, sent = true)
            }
            sendTries[once] = out
            return out
        } finally {
            sharingTable = false
            tidyAfterShare()
        }
    }

    /** AG-1, phone test 18: the pictures the table's share left out (no longer kept), said in the answer. */
    private var shareNote = ""

    /** AG-1, phone test 18: a share of the table was tried in this run (the model never sends a live screenshot for it). */
    private var tableTried = false

    /** AG-1, phone test 18: share_table is running: no screenshot of the screen is taken (TableShare.allowedInShare). */
    private var sharingTable = false

    /**
     * AG-1, AP-1, phone test 18: the table's text first: Android's share straight to the contact's chat (ACTION_SEND
     * text/plain, WhatsApp, the chat id), which opens the chat with the whole text in its box; then Send there. Where
     * that chat doesn't come up with the text, WhatsApp's link opens it instead (sendTextOnce, the same card).
     */
    private fun sendTableText(who: Who, plan: TableShare.Plan, card: Direct): Outcome {
        if (hidden) { // sent on the user's own screen, where they see it
            use("use_real_screen", JSONObject().put("why", "the message is sent on the user's screen, where they see it"))
            hidden = false
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
        }
        val opened = use(TableShare.SHARE_TEXT, TableShare.textArgs(plan.text, plan.jid))
        if (!stepFailed(opened) && !stopped()) {
            reachedSend = true
            var s = look()
            var n = 0
            while (!TableShare.holds(s, plan.text) && n < WA_READS && !stopped()) {
                pause(700)
                s = look()
                n++
            }
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            if (TableShare.holds(s, plan.text)) return pressWhatsAppSend(plan.text, who, prefilled = true)
            // WhatsApp showed its own list (or no chat): out of it, then the link's way
            if (s.front?.pkg?.startsWith(ScreenshotShare.WHATSAPP) == true || TableShare.leftOpen(s)) {
                plainStep(QuickTools.PRESS, JSONObject().put("button", "back"))
            }
        }
        return sendTextOnce(who, plan.text, whatsapp = true, kind = CommsKind.WHATSAPP, given = card)
    }

    /**
     * AG-1, phone test 18, try 2 (WhatsApp's file picker was left open): after the share, Back on any send screen,
     * picker or share sheet still in front (three at most), then Maya's own screen comes back.
     */
    private fun tidyAfterShare() {
        if (stopped()) return
        for (i in 0 until 3) {
            if (!TableShare.leftOpen(look())) break
            plainStep(QuickTools.PRESS, JSONObject().put("button", "back"))
            pause(400)
        }
        if (!stopped()) use(TableShare.BACK_TO_MAYA, JSONObject())
    }

    /**
     * AG-1, AP-1, phone test 17: the store pages' pictures to [who] on WhatsApp after the table; phone test 19b: one
     * by one, each with its own caption "Store – Rs price" (sent together, WhatsApp gave every picture one caption).
     * [approved]: the user's one OK on Maya's card covered them, so it covers WhatsApp's Send for these pictures too.
     */
    private fun sendStorePictures(who: Who, digits: String, pages: List<Pair<String, String>>, approved: Boolean): Outcome {
        fun ready() {
            if (approved) phone.preApprovePicture(session, ScreenshotShare.WHATSAPP)
            plainStep(QuickTools.PRESS, JSONObject().put("button", "home"))
        }
        if (pages.size == 1) {
            ready()
            return sharePicture(who, digits, pages[0].first, pages[0].second, "the picture of the store page")
        }
        // AG-1, phone test 19b (sent together, all three pictures carried one caption): one by one, each picture with
        // its own store's caption ("Croma – Rs 1,34,900")
        var sent = 0
        var last: Outcome? = null
        for ((name, cap) in pages) {
            if (stopped()) return Outcome(RunStop.STOPPED, denied = true)
            ready()
            val o = sharePicture(who, digits, name, cap, "the picture of $cap")
            if (o.denied) return o
            if (o.sent) sent++ else last = o
        }
        return if (sent > 0) Outcome(READ_MARK + "Sent $sent of ${pages.size} store pages' pictures to ${who.label} on WhatsApp, one by one, each with its store's caption.", sent = true)
        else last ?: Outcome("The store pages' pictures didn't go.", failed = true)
    }

    /**
     * The user's OK for a call (AP-1, AP-6) on Maya's own card; null when approved, else what stops it. Where Maya has
     * no card of its own (tests), the confirm tool asks.
     */
    private fun approval(kind: CommsKind, who: Who, text: String?): Outcome? {
        val d = phone.approve(session, kind, who.name, who.number, text)
        return when (d.status) {
            Direct.Status.DONE -> null
            Direct.Status.DENIED -> Outcome(d.text, denied = true)
            Direct.Status.CHANGES -> Outcome(d.text, failed = true)
            else -> {
                val ok = use("confirm", JSONObject().put("summary", CommsCard.text(kind, who.card, text)))
                if (ok.trim().startsWith("APPROVED", ignoreCase = true)) null else Outcome(ok, denied = true)
            }
        }
    }

    /**
     * AP-1: the user's OK on Maya's own card (no "trusted app" shortcut, which the confirm tool has); null when approved,
     * else what stops it. Where Maya has no card of its own (tests), the confirm tool asks.
     */
    private fun ownCard(summary: String): Outcome? {
        val d = phone.confirm(session, summary)
        return when (d.status) {
            Direct.Status.DONE -> null
            Direct.Status.CHANGES -> Outcome(d.text, failed = true)
            Direct.Status.DENIED -> Outcome(d.text, denied = true).also { if (capped(d.text)) waitedOut = true }
            else -> {
                val ok = use("confirm", JSONObject().put("summary", summary))
                if (capped(ok)) waitedOut = true
                if (ok.trim().startsWith("APPROVED", ignoreCase = true)) null else Outcome(ok, denied = true)
            }
        }
    }

    private data class SimPick(val id: String? = null, val label: String? = null, val stop: Outcome? = null)

    /** AP-1, AG-1: the phone's default SIM, the only one, or (dual-SIM with no default) the one the user picks. */
    private fun pickSim(kind: CommsKind, line: Line): SimPick = when (val c = Sims.choose(line.sims)) {
        Sims.Choice.UseSystem -> SimPick()
        is Sims.Choice.Use -> SimPick(c.sim.id, if (line.sims.size > 1) c.sim.label else null)
        is Sims.Choice.Ask -> {
            val q = Sims.question(kind)
            emit(event("maya_step").put("text", q))
            val r = askCard(q, Sims.options(c.sims))
            val sim = Sims.answer(r, c.sims)
            when {
                stopped() -> SimPick(stop = Outcome(RunStop.STOPPED, denied = true))
                sim == null -> SimPick(stop = Outcome("No SIM was chosen, so nothing was sent or called. ($r)", failed = true))
                else -> SimPick(sim.id, sim.label)
            }
        }
    }

    private data class Who(val name: String?, val number: String, val stop: Outcome? = null) {
        /** As the chat and the model see it: phone test 12, the number by its last 4 digits only. */
        val label: String get() = (PhoneMask.short(number) ?: number).let { n -> if (name == null) n else "$name ($n)" }

        /** On an approval card: the whole number, so the user sees exactly who it goes to. */
        val card: String get() = if (name == null) number else "$name ($number)"
    }

    /**
     * AG-1, AP-2: a number as it was given, or the one contact the name points to. With several, Maya asks which
     * one (never picks for the user); [Who.stop] then says why it stopped. Null when nobody is found.
     */
    private fun resolve(contact: String): Who? {
        val c = contact.trim()
        // AP-6, phone test 12: a number given as such still finds its contact (the user's Always for them applies)
        // phone test 13: of two contacts on one number, the name the user typed ("big friend", not "My Jio")
        if (looksLikeNumber(c)) return Who(ContactMatch.preferName(phone.namesFor(c), task), ContactMatch.digits(c))
        return when (val m = ContactMatch.pick(c, phone.contacts(c))) {
            ContactMatch.Match.None -> null
            is ContactMatch.Match.One -> Who(m.name, m.number)
            is ContactMatch.Match.Many -> {
                val q = ContactMatch.question(c, m)
                emit(event("maya_step").put("text", q))
                val r = askCard(q, ContactMatch.options(m))
                val p = ContactMatch.answer(r, m)
                when {
                    stopped() -> Who(null, "", Outcome(RunStop.STOPPED, denied = true))
                    p == null -> Who(null, "", Outcome("The user didn't pick one of the contacts named \"$c\", so nothing was sent " +
                        "or called. Ask them for the full name or the number. ($r)", failed = true))
                    else -> Who(p.first, p.second)
                }
            }
        }
    }

    private fun notFound(contact: String) = Outcome(
        "Maya couldn't find \"$contact\" in the phone's contacts. Give the phone number, or open the app and do it step by step.",
        failed = true,
    )

    // ------------------------------------------------------------------ reading the screen, calls, events

    /** Reads the screen now (the tool's read: its numbers are the ones a tap uses). */
    private fun look(): LiteScreen {
        val raw = try {
            if (stopped()) "" else tool(QuickTools.READ_SCREEN, JSONObject())
        } catch (e: Exception) {
            ""
        }
        if (ScreenGate.isNotConnected(raw)) screenGone = true
        val s = LiteScreen.parse(raw)
        lastRaw = raw
        screen = s
        // AG-1, phone test 12: Maya saw the opened app at work (not blank, not its App Lock)
        if (currentApp != null && !HiddenScreen.blank(raw, s) && !AppLock.locked(s)) sawApp = true
        return s
    }

    /** A phone tool's step, shown in the chat as the agent's (mcp__phone__…). */
    private fun use(name: String, args: JSONObject): String {
        // AG-1, AP-1, phone test 10: after Stop no phone action runs, and no approval card shows
        if (stopped()) return RunStop.STOPPED
        // AG-1, phone test 18: while share_table runs, no screenshot of the screen is taken for its pictures
        if (sharingTable && !TableShare.allowedInShare(name)) return "ERROR: " + TableShare.NO_LIVE_SHOT
        emit(toolUse(name, args))
        return try {
            tool(name, args).also { if (ScreenGate.isNotConnected(it)) screenGone = true }
        } catch (e: Exception) {
            "ERROR: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** The answer, with what the app in front shows when the task did something on the phone. */
    private fun withScreen(answer: String, acted: Boolean): String {
        if (!acted || web) return answer
        // AG-1, phone test 20 (a note task's summary pasted another, pinned note's words): no screen text in a note task
        if (NoteTask.applies(task)) return answer
        val shown = try {
            look().summary()
        } catch (e: Exception) {
            ""
        }
        return if (shown.isBlank() || answer.contains(shown)) answer else "$answer\n\nOn the screen now: $shown"
    }

    private fun compact(a: LitePrompt.Action): String {
        val o = JSONObject().put("action", a.kind)
        for (k in a.args.keys()) o.put(k, a.args.get(k))
        if (a.kind == "done") o.put("answer", a.answer)
        return o.toString()
    }

    private fun toolUse(name: String, args: JSONObject): JSONObject {
        val use = JSONObject().put("type", "tool_use").put("id", "lite_" + (++toolIds))
            .put("name", TOOL_PREFIX + name).put("input", args)
        return event("assistant").put("message", JSONObject().put("content", JSONArray().put(use)))
    }

    private fun finish(answer: String) {
        // AG-1, phone test 12: what was sent or called comes from Maya's own record of the steps
        // AG-1, phone test 14: Maya's own price table (prices checked on the pages) takes the place of the model's
        // AG-1, phone test 18: the model's sentences that call a closest (or starting-price) row the cheapest, the best
        // or the exact model are taken out; the answer's first line comes from the table's rows (below)
        if (!table.isEmpty()) {
            relabel()
            sayStores()
        }
        saveResearch()
        // AG-1, phone test 22: no model and storage pinned (the questions weren't answered): no row is called exact
        val pinned = TableAnswer.pinned(query.ifEmpty { StoreResearch.query(task) })
        val words = if (table.isEmpty()) answer else TableAnswer.clean(PriceTable.stripTables(answer), table, pinned)
        // AG-1, AP-1, phone test 14: never markup in the chat, and phone numbers by their last 4 digits (but the
        // user's own); Maya's table (its links) is added after
        // AP-1, phone test 16: a task that asked for one message ends with one line from Maya's own record ("Sent an
        // SMS to big friend at 12:10 PM."), never the model's words (which said "sent" and "not sent" together)
        val one = if (table.isEmpty() && !SendTask.moreAfterSend(task)) log.oneLine(clockText) else null
        var text = one?.let { forModelText(it) }
            ?: forModelText(ToolCallText.clean(log.answer(words.ifBlank { "Done." }))).ifBlank { "Done." }
        // AG-1, phone test 20: a note task says only what Maya made, never the model's words or the screen's other text
        // r31: Gmail's view put back where this run changed it; a Keep note's answer only from Maya's look at the saved
        // note (title and words), never the editor
        if (table.isEmpty()) restoreGmailView()
        if (table.isEmpty()) proveTypedKeepNote()
        val kept = keepSeen
        if (table.isEmpty() && log.isEmpty && kept != null && NoteTask.applies(task))
            text = NoteTask.keepAnswer(task, saved = true, seen = kept.title, textSeen = kept.text)
        else if (table.isEmpty() && log.isEmpty && noteMade && NoteTask.applies(task)) text = NoteTask.answer(task, true, noteApp ?: currentApp)
        if (!table.isEmpty()) {
            // AG-1, phone test 17: the bio (name, what it is, key specs) above the table, the store pages' pictures after
            // AG-1, phone test 18: first Maya's own line from the rows (cheapest exact match, or the closest ones)
            val spec = ProductReport.wanted(query.ifEmpty { StoreResearch.query(task) })?.let { ProductReport.specWords(it) }.orEmpty()
            val md = listOf(TableAnswer.verdict(table, spec, pinned), ProductReport.chatBio(bioNow()), table.markdown(tableTitle.ifBlank { PriceTable.title(null, task) }),
                ProductReport.picturesNote(details.values.toList())).filter { it.isNotBlank() }.joinToString("\n\n")
            if (shareNote.isNotBlank() && !text.contains(shareNote)) text = if (text == "Done.") shareNote else "$text\n\n$shareNote"
            text = if (text == "Done.") md else "$text\n\n$md"
        }
        // AG-1, phone test 22: a multi-step task ends with each step it asked for, done or not done (a mail task: all
        // of them, from Maya's own record; others: the ones that didn't happen)
        val block = if (table.isEmpty()) stepsBlock() else ""
        // AG-1, phone test 23 (the summary said the mail "might not have gone" when it went, and that the picture
        // wasn't sent when it was): a multi-step task's summary is Maya's own record (the checklist from the ledger, and
        // for others the lines of what went); of the model's words only what says nothing about a step stays
        if (block.isNotBlank()) {
            // r32 (run 27: page text trailed the checklist): a mail task's summary is the checklist alone; elsewhere the
            // model's words stay only where they read as sentences, never screen text
            val words = if (MailTask.applies(task)) "" else forModelText(ToolCallText.clean(StepLedger.extras(log.wordsOnly(answer)))).trim()
            val head = if (MailTask.applies(task)) "" else forModelText(log.answer("")).trim()
            text = listOf(head, block, words.takeUnless { block.contains(it) }.orEmpty()).filter { it.isNotBlank() }.joinToString("\n\n")
        } else {
            // AG-1, r19: before the final answer, the results against the plan (what wasn't done, said plainly)
            val check = planCheckLine()
            if (check.isNotBlank()) text = "$text\n\n$check"
        }
        emit(event("assistant").put("message", JSONObject().put("content",
            JSONArray().put(JSONObject().put("type", "text").put("text", text)))))
        emit(event("result").put("subtype", "success").put("result", text))
        emit(event("maya_done"))
    }

    /** Maya's own words as the run's whole answer (nothing of the model's, no checklist: nothing was done). */
    private fun finishOwn(text: String) {
        emit(event("assistant").put("message", JSONObject().put("content",
            JSONArray().put(JSONObject().put("type", "text").put("text", text)))))
        emit(event("result").put("subtype", "success").put("result", text))
        emit(event("maya_done"))
    }

    private fun fail(why: String) {
        // AG-1, phone test 22: what the task asked for that didn't happen, when the run ends on an error too
        val block = if (ledger.isEmpty() && log.isEmpty) "" else stepsBlock()
        emit(event("maya_error").put("text", if (block.isBlank()) why else "$why\n\n$block"))
        emit(event("maya_done"))
    }

    private var ended = false

    private fun stop() {
        if (ended) return
        ended = true
        // AP-1, phone test 18: what went before Stop is still said (Maya's own record)
        // AG-1, phone test 20 (a stopped run showed "11 tool calls ✓" and no reply): otherwise one line of what was done
        val said0 = if (log.anyDone) forModelText(log.oneLine(clockText) ?: log.answer(""))
        else forModelText(StopNote.line(stepLines))
        // AG-1, phone test 22: what the task asked for that didn't happen, after a Stop too
        val block = if (ledger.isEmpty() && log.isEmpty) "" else stepsBlock()
        val said = listOf(said0, block).filter { it.isNotBlank() }.joinToString("\n\n")
        // (the chat's "Stopped" first, so the step log shows it, then the line of what was done under it)
        emit(event("maya_stopped"))
        if (said.isNotBlank()) emit(event("assistant").put("message", JSONObject().put("content",
            JSONArray().put(JSONObject().put("type", "text").put("text", said)))))
        emit(event("maya_done"))
    }

    private fun event(type: String) = JSONObject().put("type", type).put("maya_session", session)

    companion object {
        /** AP-1, phone test 16: how far down the screen (pixels) a chat's title bar reaches. */
        private const val TITLE_BAND_PX = 400

        /** Window titles that name an app or a list, not the person a chat is with. */
        private val APP_TITLES = setOf("whatsapp", "messages", "messaging", "message", "chats", "new message",
            "new conversation", "start chat", "select contact", "send to", "conversations", "sms")

        /** AG-1, phone test 22: the steps after which Maya may press Gmail's Send itself. */
        /** AG-1, phone test 23: reads (a second apart) for WhatsApp's send screen to close after its Send. */
        private const val SHARE_SETTLE_READS = 4

        private val MAIL_STEPS = setOf("compose_mail", "screenshot_region", "send_screenshot", "keep_note")

        /** AP-1, phone test 23: the steps after which Maya looks for a call it didn't have approval for. */
        private val CALL_RISK = setOf("open_app", "open_url", "tap", "tap_text", "tap_keys", "swipe", "type", "back")

        /** AG-1, phone test 22: how Maya's own Send press shows in the model's step list. */
        private const val MAYA_SEND = "{\"action\":\"send_mail\",\"by\":\"Maya\"}"

        /** AG-1, r28: the question about a step whose result the screen didn't confirm, and its two answers. */
        const val UNCLEAR_Q = "Maya couldn't confirm on the screen that this worked: %s. Did it work?"
        const val UNCLEAR_YES = "Yes, it worked"
        const val UNCLEAR_NO = "No, it didn't"

        /** AG-1, r28: steps of done parts asked for in a row before the run ends with what was done. */
        const val DONE_REFUSALS = 3

        /** AG-1, r28: the plan's heading, and the same with a checklist (done parts are never done again). */
        const val PLAN_FOLLOW = "Maya's plan (follow it):"
        const val PLAN_ORDER = "Maya's plan (the order only; skip what the checklist shows done):"

        /** AG-1, r28: a Keep note whose screen closed but that Keep's list didn't show. */
        const val KEEP_UNSEEN = "Maya couldn't see it in Keep's list"
        /** r32: Keep showed the note, but no picture in it. */
        const val KEEP_NO_PICTURE = "Keep shows the note, but Maya couldn't see the picture in it"

        /** r35: the subject question's answer for a mail with no subject. */
        const val NO_SUBJECT = TaskGaps.NO_SUBJECT

        /** How the chat knows a step is the phone's (ChatHub's TOOL_PREFIX). */
        const val TOOL_PREFIX = "mcp__phone__"

        /** What the phone tools say after an action that changed nothing on the screen (Tools.afterAction). */
        const val NOTHING_CHANGED = "NOTHING CHANGED"

        /** AP-1, phone test 18: the waits (ms) before reading the box again after Send, while it still shows the words. */
        private val SEND_SETTLE_MS = longArrayOf(600L, 900L)

        /** AP-1, phone test 19b: Send again before the last press was confirmed: the screen was read again first. */
        const val SEND_RECHECK = "Not pressed: Send was already pressed for these words and Maya read the screen again " +
            "to see whether they went. Look at the newest list: if the box is empty or the message shows in the chat, it " +
            "went (use done); press Send only if the words are still in the box."

        /** AP-1, phone test 19b: a guard saw Send turn into something else, but neither the phone nor the screen shows the message. */
        const val NOT_IN_SENT_BOX = "Send was pressed for the message, but the phone doesn't show it among the messages " +
            "that went, nor in the chat, so it may not have gone. Check the chat in Messages."

        /** AP-1, phone test 18: said after what went, when the user said no to a later step. */
        const val SAID_NO_AFTER = "You said no to the next step, so Maya stopped there."

        /** AG-1, phone test 16: unusable answers in a row on one store before Maya skips it. */
        const val STORE_MISSES = 2

        /** AG-1, phone test 15: the most keys one tap_keys presses. */
        const val MAX_KEYS = 40

        /**
         * AG-9, phone test 12: Maya's own built-in browser (MayaWeb, a WebView inside Maya: no setting, on the phone's
         * screen in Watch mode), never the phone's browser app.
         */
        const val WEB_OPEN = "web_open"
        const val WEB_READ = "web_read"
        const val WEB_CLICK = "web_click"
        const val WEB_TYPE = "web_type"
        const val WEB_SCROLL = "web_scroll"
        const val WEB_BACK = "web_back"

        /** AG-1, phone test 14: the web address of an item on the page (MayaWeb, from the page itself). */
        const val WEB_LINK = "web_link"

        /** AG-1, phone test 15: the product cards of a store's page, read by Maya (MayaWeb, ProductCards). */
        const val WEB_PRODUCTS = "web_products"

        /** AG-1, phone test 14: draws Maya's price table as a picture, kept in Pictures/Maya (Tools). */
        const val TABLE_IMAGE = "save_table_image"

        /** AG-1, phone test 17: what a product page says of the product (ProductInfo), and its picture (PageShot). */
        const val WEB_PAGE_INFO = "web_page_info"
        const val WEB_SHOT = "web_shot"

        /** AG-1, phone test 19b: the page's canonical link, title and first words (MayaWeb, PageCheck). */
        const val WEB_CHECK = "web_check"

        /** AG-1, phone test 20: pages read silently over HTTPS for the clarify question (Tools, WebLookup). */
        const val WEB_LOOKUP = "web_lookup"

        /** AG-1, phone test 20: Maya's research log, written to its files (Tools). */
        const val SAVE_RESEARCH_LOG = "save_research_log"

        /** A store's product page is read only with this much of its slice left (and of the run's time, [VISIT_RESERVE_MS]). */
        const val VISIT_MIN_MS = 25_000L

        /** AG-1, phone test 20: a product page's words read for its check (a long menu can push its price far down). */
        const val VISIT_CHECK_CHARS = 12_000
        const val VISIT_RESERVE_MS = 150_000L

        /** A store the run never got to (phone test 15): its row in the table. */
        const val NOT_CHECKED = "not checked"

        /** AP-1, phone test 11: how many times a card that closed by itself is shown again (10 minutes cap it first). */
        private const val MAX_REASKS = 120

        /** The ask tool's answer for a card taken down without an answer (not the user's Skip, not Stop). */
        @JvmStatic
        fun closedUnanswered(r: String): Boolean {
            val t = r.trim()
            return t.startsWith("NO ANSWER", ignoreCase = true) && t.contains("taken down before the user answered")
        }

        /** The user pressed Skip on the question (taken as Cancel). */
        @JvmStatic
        fun skipped(r: String): Boolean = r.trim().startsWith("NO ANSWER: the user closed the question")

        /** The card had no answer in 10 minutes. */
        @JvmStatic
        fun capped(r: String): Boolean = r.trim().startsWith(ApprovalAlertState.CAP_PREFIX)

        /** (An outcome's text starts with it when its step read the screen at its end: not read twice. Never shown.) */
        private const val READ_MARK = "\u200B"

        /** Phone test 18: reads of WhatsApp's chat while it opens, before Maya says it found no box. */
        private const val WA_READS = 4

        /** A tool's answer that means the step didn't happen. */
        @JvmStatic
        fun stepFailed(r: String): Boolean {
            val t = r.trim().removePrefix(READ_MARK)
            return FAILED_STARTS.any { t.startsWith(it, ignoreCase = true) } || t.contains("no longer on screen")
                || t.contains("is from the other screen") || t.contains("cannot be launched")
        }

        /** A tap's answer that means nothing was tapped (or the gesture didn't go through). */
        @JvmStatic
        fun tapFailed(r: String): Boolean = stepFailed(r) || r.trim().startsWith("Gesture was cancelled") ||
            r.trim().startsWith("Element is not visible")

        private val FAILED_STARTS = listOf(
            "ERROR", "BLOCKED", "DENIED", "Not ", "No ", "Unknown element", "Element ", "Could not", "Couldn't",
            "Can't", "Cannot", "Phone is locked", "Give ", "That's not", "Several apps match", "There's no item",
        )

        /** A tool's answer as the model reads it: without the tool's own "call read_screen" (Maya reads it anyway). */
        @JvmStatic
        fun tidy(r: String): String = r.removePrefix(READ_MARK)
            .replace(Regex("\\s*Call read_screen (to see (it|the result)|again)\\.?"), "").trim()

        /** The user's own no: a card's Deny, their Never for a contact, or a safety card they didn't approve. */
        @JvmStatic
        fun userSaidNo(r: String): Boolean {
            val t = r.trim()
            return t.startsWith("DENIED", ignoreCase = true) || t.startsWith("BLOCKED by Maya's safety rule")
                || t.startsWith("BLOCKED by Maya: the user chose never")
        }

        /** Does the model's answer itself say the task didn't work? Then it isn't a false success. */
        @JvmStatic
        fun admitsFailure(answer: String): Boolean =
            Regex("(?i)\\b(couldn'?t|could not|can'?t|cannot|unable|not possible|failed|didn'?t|did not|wasn'?t|not sent|no such)\\b")
                .containsMatchIn(answer)

        /** A task that asks to send a text or make a call (its done must follow one that went). */
        @JvmStatic
        fun wantsSend(task: String): Boolean =
            Regex("(?i)\\b(send|sms|whatsapp|call|dial|text (him|her|them|my|to))\\b").containsMatchIn(task) &&
                !Regex("(?i)\\b(call log|missed calls?|read|show|what|which|who|list)\\b").containsMatchIn(task)

        @JvmStatic
        fun looksLikeNumber(s: String): Boolean =
            s.count { it.isDigit() } >= 5 && s.all { it.isDigit() || it in "+-() ." }

        private fun plain(r: String): String = r.trim().removePrefix(READ_MARK).removePrefix("ERROR: ")

        private fun enc(s: String): String = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        /** Chats whose helper runs now, with its thread. (Stopped chats: [RunStop].) */
        private val running = java.util.concurrent.ConcurrentHashMap<String, Thread>()

        /** Is Maya's own helper at work in this chat? */
        @JvmStatic
        fun isRunning(session: String): Boolean = running.containsKey(session)

        /**
         * AG-1, phone test 10: Stop, at once: the chat is marked stopped ([RunStop]: no tool runs after it, a card that
         * waits is taken down within a second, MayaService.card), and the model's request in flight is closed (its
         * canceller). (The thread isn't interrupted: a card it waits on must still be taken down by its own loop.)
         * False when the helper wasn't at work in this chat.
         */
        @JvmStatic
        fun stopRun(session: String): Boolean {
            if (!running.containsKey(session)) return false
            RunStop.stop(session)
            return true
        }

        /**
         * Starts the helper for [session] on a thread of its own (for ChatHub, in Java). [note] is said first in the
         * chat when not null (ChatHub says its own note itself, at once). [prepare] runs first on that thread: it
         * starts a model when none runs, and returns why it couldn't (null when one runs). The model is the one in
         * Maya's built-in server ([LiteModel]).
         */
        @JvmStatic
        fun start(
            session: String, task: String, earlier: String, note: String?,
            emit: java.util.function.Consumer<JSONObject>,
            tool: java.util.function.BiFunction<String, JSONObject, String>,
            phone: LitePhone,
            prepare: java.util.function.Function<java.util.function.Consumer<String>, String?>?,
        ) {
            RunStop.clear(session)
            val thread = Thread({
                try {
                    val say = java.util.function.Consumer<String> { line ->
                        emit.accept(JSONObject().put("type", "maya_step").put("maya_session", session).put("text", line))
                    }
                    val why = prepare?.apply(say)
                    if (why != null) {
                        emit.accept(JSONObject().put("type", "maya_error").put("maya_session", session).put("text", why))
                        emit.accept(JSONObject().put("type", "maya_done").put("maya_session", session))
                        return@Thread
                    }
                    if (RunStop.isStopped(session)) { // stopped while the model was starting
                        emit.accept(JSONObject().put("type", "maya_stopped").put("maya_session", session))
                        emit.accept(JSONObject().put("type", "maya_done").put("maya_session", session))
                        return@Thread
                    }
                    LiteAgent(session, { LiteModel.ask(it, session) }, { n, a -> tool.apply(n, a) }, { emit.accept(it) },
                        { RunStop.isStopped(session) }, phone = phone, ownSms = true, minReadMs = PlanAsk.MIN_READ_MS).run(task, earlier, note)
                } finally {
                    running.remove(session, Thread.currentThread())
                    TaskIntent.end(session)
                }
            }, "maya-lite-$session")
            running[session] = thread
            thread.start()
        }

        /**
         * AG-1: Maya's quick helper: the same loop with an online model, asked directly over HTTPS from Maya
         * ([CloudModel]: [base] is the service's OpenAI-style address, [key] its key from Maya's Secrets, null for a
         * server of the user's own). [note] is said first in the chat when not null. Timing lines go to the log.
         */
        @JvmStatic
        fun startCloud(
            session: String, task: String, earlier: String, note: String?,
            emit: java.util.function.Consumer<JSONObject>,
            tool: java.util.function.BiFunction<String, JSONObject, String>,
            phone: LitePhone,
            base: String, key: String?, model: String,
        ) = startCloud(session, task, earlier, note, emit, tool, phone, base, key, model, null, null, null)

        /**
         * AG-1, r19: as above, with the planner model ([plannerBase], [plannerKey], [plannerModel]: the one the user
         * picked for planning in Settings; null or blank: the same model and service as the steps).
         */
        @JvmStatic
        fun startCloud(
            session: String, task: String, earlier: String, note: String?,
            emit: java.util.function.Consumer<JSONObject>,
            tool: java.util.function.BiFunction<String, JSONObject, String>,
            phone: LitePhone,
            base: String, key: String?, model: String,
            plannerBase: String?, plannerKey: String?, plannerModel: String?,
        ) {
            RunStop.clear(session)
            val clock = LiteClock("quick helper ($model)")
            val pm = plannerModel?.trim().takeUnless { it.isNullOrEmpty() } ?: model
            val own = plannerModel.isNullOrBlank() || plannerBase.isNullOrBlank()
            val thread = Thread({
                try {
                    val cm = CloudModel(base, key, model, session, clock)
                    val wm = CloudModel(base, key, model, session, null, app.maya.miniapp.MiniAppMaker.MAX_TOKENS)
                    // r36 (phone run 29): the planner's answers have room for a whole split (PLANNER_MAX_TOKENS)
                    val planModel = if (own) CloudModel(base, key, pm, session, null, CloudModel.PLANNER_MAX_TOKENS)
                    else CloudModel(plannerBase!!, plannerKey, pm, session, null, CloudModel.PLANNER_MAX_TOKENS)
                    // AG-1, phone test 11: 120 steps for a task over several apps or sites (40 otherwise), ten minutes
                    LiteAgent(session, { cm.ask(it) }, { n, a -> tool.apply(n, a) }, { emit.accept(it) },
                        { RunStop.isStopped(session) }, maxSteps = QuickBudget.steps(task), phone = phone, cloud = true,
                        clock = clock, timeCapMs = QuickBudget.timeCapMs(task),
                        planner = { planModel.ask(it) }, plannerName = pm, ownSms = true, minReadMs = PlanAsk.MIN_READ_MS,
                        // MA-5: the same model the user picked, with room for a whole mini app in one answer
                        writer = { wm.ask(it) }, writerName = model,
                        // AG-1, r28: the same model, with a picture of the screen after each acting step (ScreenToModel)
                        vision = { m, image -> cm.ask(m, image) })
                        .run(task, earlier, note)
                    clock.finished(if (RunStop.isStopped(session)) "stopped" else "ended")
                } finally {
                    running.remove(session, Thread.currentThread())
                    TaskIntent.end(session)
                }
            }, "maya-quick-$session")
            running[session] = thread
            thread.start()
        }
    }
}

/** AP-1, AG-1: what [LitePhone.line] found: Maya may call or text itself, and the phone's SIMs (empty: one, or not known). */
data class Line(val ready: Boolean, val sims: List<Sims.Sim> = emptyList()) {
    companion object {
        @JvmField
        val NONE = Line(false)
    }
}

/** AG-1, phone test 9: what the light helper needs of the phone besides its tools (contacts, number formats). */
interface LitePhone {
    /** Contacts whose name matches [name], as (name, number); empty when none, or when the user didn't allow it. */
    fun contacts(name: String): List<Pair<String, String>>

    /** The number in international form ("+919876543210"), or null when Maya can't tell its country. */
    fun international(number: String): String?

    /**
     * AP-1, AP-2, AP-6: Maya's own card for this call or text (Only this time / Always with this contact / Never, or
     * the user's stored choice for [name]), shown on the real screen and in a notification until answered or stopped.
     * Asked directly, never through the confirm tool (whose "trusted app" shortcut must not cover a call or a text).
     * DONE: approved (the next app button for it is covered once); DENIED / CHANGES: not approved; UNSUPPORTED: no
     * card here (tests): the agent uses the confirm tool, or Guard asks at the app's button.
     */
    fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?): Direct = Direct.UNSUPPORTED

    /** AP-1: a plain yes/no card from Maya itself (a cart or buy button the user asked for). UNSUPPORTED as above. */
    fun confirm(session: String, summary: String): Direct = Direct.UNSUPPORTED

    /**
     * AP-1, AG-1: can Maya call or text itself (the permission, asked once and explained first), and from which SIMs
     * (with the phone's default marked)? Not ready: Maya uses the Phone or Messages app instead.
     */
    fun line(kind: CommsKind): Line = Line.NONE

    /**
     * AP-1, phone test 12: places the call itself (Android's call intent, or Telecom with the chosen [sim]), after the
     * user's OK on the card (asked before this). NO_PERMISSION or UNSUPPORTED: Maya taps the Phone app instead.
     */
    fun directCall(session: String, label: String, number: String, sim: String?): Direct = Direct.UNSUPPORTED

    /**
     * AP-1, phone test 12: sends the SMS itself (SmsManager, from [sim] when given) after the user's OK on the card
     * (asked before this), and says whether Android sent it.
     */
    fun directSms(session: String, name: String?, number: String, text: String, sim: String?): Direct = Direct.UNSUPPORTED

    /**
     * AG-9: is the app [app] names installed now (its known package, or one launchable app matching it)? Null when
     * Maya can't tell here (tests): then the Play Store's own Open button says it.
     */
    fun installed(app: String): Boolean? = null

    /**
     * AG-9, AP-1, phone test 11: the user's answer on Maya's own question card (Install) is their approval for one
     * step Guard would ask about again (the Play Store's Install button for that app): it covers that step once.
     */
    fun preApprove(session: String, summary: String) {}

    /**
     * AP-1, phone test 15: the user's OK on Maya's card for a picture covers the Send taps on [pkg]'s picture screens
     * (the contact list's and the preview's, which show no words Guard could match), for a short while; "" ends it.
     */
    fun preApprovePicture(session: String, pkg: String) {}

    /** AP-6, phone test 12: the contact saved under this number, or null (none, or contacts not allowed). */
    fun nameFor(number: String): String? = null

    /** Phone test 13: every contact name saved under this number (two contacts can share one). */
    fun namesFor(number: String): List<String> = listOfNotNull(nameFor(number))

    /**
     * AP-1, phone test 13 (smsto: opened a Messages / WhatsApp chooser): opens the phone's default SMS app itself on the
     * conversation with [number], the words filled in, on the user's screen (no chooser). Null when Maya can't here
     * (tests, no default SMS app): the smsto: link as before.
     */
    fun openSms(number: String, text: String): Boolean? = null

    /** The phone's default SMS app (its package), or null (tests, or none set). */
    fun defaultSmsApp(): String? = null

    /**
     * AP-1, phone test 19b: is [text] in the phone's sent SMS box, to [number] (null: any), dated [since] or later?
     * True: found (the SMS went); false: the sent box was read and it isn't there (yet); null: Maya can't read it here
     * (no permission and no shell helper, or tests): the screen decides instead.
     */
    fun smsSent(number: String?, text: String, since: Long): Boolean? = null

    /**
     * AP-1, phone test 20: may Maya send texts itself (SEND_SMS granted)? Null: not known here (tests): no card.
     */
    fun smsGranted(): Boolean? = null

    /** AP-1, phone test 20: Maya's "Let Maya send texts directly?" card wasn't shown yet (it is shown once). */
    fun smsCardDue(): Boolean = false

    /** AP-1, phone test 20: the card was shown (not again). */
    fun smsCardShown() {}

    /**
     * AP-1, phone test 20: after Allow on that card: Android's own question for SEND_SMS (with READ_SMS for the proof
     * and the phone state for the SIM). True when sending is allowed afterwards.
     */
    fun requestSmsAccess(): Boolean = false

    /**
     * AG-1, phone test 12: ends the call in progress with Android's own call control (only where the user allowed
     * Maya to answer and end calls). False when Maya can't: the End call button on the screen is tapped instead.
     */
    fun endCall(session: String): Boolean = false

    /**
     * r35: the newest [limit] images in the phone's gallery (MediaStore, newest DATE_ADDED first), or null when Maya
     * may not read them (Android's Photos permission, asked once here where it isn't given) or can't here (tests).
     */
    fun galleryImages(limit: Int): List<GalleryPick.Image>? = null

    /** PC-2, phone test 12: was this app (its package, or its name) found blank on the hidden screen before? */
    fun hiddenScreenFails(app: String): Boolean = false

    /** Remembers that this app reads blank on the hidden screen on this phone. */
    fun rememberHiddenScreenFails(app: String) {}

    companion object {
        @JvmField
        val NONE: LitePhone = object : LitePhone {
            override fun contacts(name: String) = emptyList<Pair<String, String>>()
            override fun international(number: String): String? = number.takeIf { it.startsWith("+") }
        }
    }
}
