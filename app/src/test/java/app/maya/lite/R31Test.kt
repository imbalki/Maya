package app.maya.lite

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * r31: phone runs 25 (DeepSeek V4.1 Flash) and 26 (GLM 5.3 Flash) on the Narzo 20 gave the same results, so these are
 * Maya's own bugs, each reproduced here first:
 * 1. "Create a Google Keep note titled Maya test 25 with the text checklist test" went to the model loop ("checklist"
 *    in the note's words read as a list), Keep kept only the title, and the summary said the text was added.
 * 2. The Gmail task: after the Keep note Gmail's icon opened its inbox; the mail Maya opened by its share stayed in
 *    Recents (its own task) and was never sent. One run also left Gmail showing only "Important".
 * 3. Memory: picture data must never stay in the run's step history.
 * 4. The "Fewer checks while testing" switch wasn't on the Settings screen the app opens.
 */
class R31Test {
    private val keepTask = "Create a Google Keep note titled Maya test 25 with the text checklist test"
    private val keep = "com.google.android.keep"

    // ------------------------------------------------------------------ 1. the Keep note: title and words

    @Test
    fun ag1_r31_keepTitleAndText_isMayasOwnPath() {
        assertTrue(NoteTask.keepPlain(keepTask)) // (it went to the model loop: "checklist" read as a list)
        assertEquals(NoteTask.KeepNote("Maya test 25", "checklist test"), NoteTask.keepNote(keepTask))
        assertEquals("Maya test 25", NoteTask.keepTitle(keepTask))
        assertEquals("checklist test", NoteTask.keepBody(keepTask))
        assertEquals("checklist test", NoteTask.words(keepTask))
    }

    @Test
    fun ag1_r31_keepPhrasings() {
        fun n(t: String) = NoteTask.keepNote(t)
        assertEquals(NoteTask.KeepNote("Shopping", "milk and eggs"), n("Make a Keep note called Shopping saying milk and eggs"))
        assertEquals(NoteTask.KeepNote("Groceries", "milk, eggs"), n("Add a note in Keep with title Groceries and body milk, eggs"))
        assertEquals(NoteTask.KeepNote("Shopping", "milk, eggs"), n("Make a Keep note Shopping: milk, eggs"))
        assertEquals(NoteTask.KeepNote("Trip", "pack bags"), n("Create a Google Keep note titled \"Trip\" with the text \"pack bags\"."))
        assertEquals(NoteTask.KeepNote("Trip", "pack bags"), n("Make a Keep note titled Trip: pack bags"))
        assertEquals(NoteTask.KeepNote("", "buy bread"), n("Make a Keep note saying buy bread"))
        // as before: the words alone are the title and the words; "called" after a colon is part of the words
        assertEquals(NoteTask.KeepNote("Maya test 21", "Maya test 21"), n("Make a note in Google Keep: Maya test 21"))
        assertEquals(NoteTask.KeepNote("the book called Dune", "the book called Dune"), n("Make a note in Keep: the book called Dune"))
        assertEquals(NoteTask.KeepNote("Groceries", "Groceries"), n("Make a Keep note titled Groceries"))
        for (t in listOf("Make a Keep note called Shopping saying milk and eggs", "Add a note in Keep with title Groceries and body milk, eggs",
            "Make a Keep note Shopping: milk, eggs", "Make a Keep note saying buy bread", "Create a Keep note titled To do saying my list of jobs"))
            assertTrue(t, NoteTask.keepPlain(t))
        // a picture or a real checklist still goes the other way
        assertFalse(NoteTask.keepPlain("Make a note in Keep with the screenshot"))
        assertFalse(NoteTask.keepPlain("Make a checklist in Keep titled Trip saying bags"))
        assertFalse(NoteTask.keepPlain(PhoneTest21MailTest.TASK))
    }

    @Test
    fun ag1_r31_keepAnswer_saysBothOnlyWhenSeen() {
        assertEquals("Made a Keep note: Maya test 25, with the text \u201Cchecklist test\u201D.",
            NoteTask.keepAnswer(keepTask, saved = true, seen = true, textSeen = true))
        val lost = NoteTask.keepAnswer(keepTask, saved = true, seen = true, textSeen = false)
        assertFalse(lost, lost.startsWith("Made"))
        assertTrue(lost, lost.contains("checklist test"))
        assertEquals("Made a Keep note: Maya test 21.", NoteTask.keepAnswer("Make a note in Google Keep: Maya test 21", saved = true, seen = true))
    }

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
        fun taps(id: Int) = calls.count { it.first == "tap" && it.second.optInt("element", -1) == id }
        fun presses(b: String) = calls.count { it.first == "press" && it.second.optString("button") == b }
    }

    private class Fake : LitePhone {
        override fun contacts(name: String) = listOf("big friend" to "98765 43210").filter { it.first.contains(name, true) }
        override fun international(number: String): String? = "+91" + number.filter { it.isDigit() }.takeLast(10)
        override fun approve(session: String, kind: CommsKind, name: String?, number: String, text: String?) = Direct(Direct.Status.DONE)
    }

    private fun editor(title: String, body: String) = """
## App window [$keep] "Keep Notes" (active)
[0] ImageButton desc="Navigate up" @40,80 {click}
""".trimIndent() + "\n" +
        (if (title.isEmpty()) "[1] EditText \"Title\" (hint) vid=\"editable_title\" @360,200 {click edit}"
        else "[1] EditText \"$title\" vid=\"editable_title\" @360,200 {click edit}") + "\n" +
        (if (body.isEmpty()) "[2] EditText \"Note\" (hint) vid=\"edit_note_text\" @360,300 {click edit}"
        else "[2] EditText \"$body\" vid=\"edit_note_text\" @360,300 {click edit}")

    private fun list(title: String?, body: String?) = """
## App window [$keep] "Keep Notes" (active)
[0] EditText "Search your notes" (hint) vid="open_search_bar" @360,80 {click edit}
[1] TextView "Shopping" vid="index_note_title" @360,400 {click}
[2] TextView "milk, eggs" vid="index_note_text_description" @360,460
""".trimIndent() + (if (title != null) "\n[3] TextView \"$title\" vid=\"index_note_title\" @360,700 {click}" else "") +
        (if (body != null) "\n[4] TextView \"$body\" vid=\"index_note_text_description\" @360,760" else "")

    private class Run(val agent: LiteAgent, val events: List<JSONObject>, val asked: Int) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
    }

    private fun run(p: Phone, task: String, answers: List<String> = emptyList(), own: Boolean = true,
                    vision: ((List<Pair<String, String>>, String) -> String)? = null,
                    requests: MutableList<List<Pair<String, String>>> = mutableListOf()): Run {
        val q = ArrayDeque(answers)
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val model = { m: List<Pair<String, String>> -> asked++; requests += m; q.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }
        val a = LiteAgent("r31-" + System.nanoTime(), model, p::tool, { events += it }, { false }, phone = Fake(), cloud = true,
            sleep = {}, ownSms = own, vision = vision?.let { v -> { m: List<Pair<String, String>>, img: String -> asked++; requests += m; v(m, img) } })
        a.run(task, "")
        return Run(a, events, asked)
    }

    @Test
    fun ag1_r31_keepRun_titleAndText_sharedSavedAndSeen_noModel() {
        val p = Phone(list(null, null))
        p.on["keep_note_text"] = { p.screen = editor("Maya test 25", "checklist test"); "Opened Google Keep with the note. Not saved yet." }
        p.on["press"] = { p.screen = list("Maya test 25", "checklist test"); "Pressed back." }
        val r = run(p, keepTask)
        assertEquals(0, r.asked) // (no model step at all)
        val share = p.calls.first { it.first == "keep_note_text" }.second
        assertEquals("Maya test 25", share.getString("title"))
        assertEquals("checklist test", share.getString("text"))
        assertEquals(0, p.count("type_text"))
        assertEquals("Made a Keep note: Maya test 25, with the text \u201Cchecklist test\u201D.", r.result)
    }

    @Test
    fun ag1_r31_keepRun_keepDroppedTheWords_mayaTypesThemOnce() {
        val p = Phone(list(null, null))
        p.on["keep_note_text"] = { p.screen = editor("Maya test 25", ""); "Opened Google Keep with the note. Not saved yet." }
        p.on["type_text"] = { a -> if (a.optInt("element") == 2) p.screen = editor("Maya test 25", a.optString("text")); "Typed." }
        p.on["press"] = { p.screen = if (p.screen.contains("\"checklist test\"")) list("Maya test 25", "checklist test") else list("Maya test 25", null); "Pressed back." }
        val r = run(p, keepTask)
        val typed = p.calls.filter { it.first == "type_text" }
        assertEquals(1, typed.size)
        assertEquals(2, typed[0].second.optInt("element"))
        assertEquals("checklist test", typed[0].second.optString("text"))
        assertTrue(r.result, r.result.startsWith("Made a Keep note: Maya test 25, with the text"))
    }

    @Test
    fun ag1_r31_keepRun_savedNoteHasOnlyTheTitle_isNotCalledMade() {
        // Keep's list shows the title only; the note opened shows an empty words box (as in runs 25 and 26)
        val p = Phone(list(null, null))
        p.on["keep_note_text"] = { p.screen = editor("Maya test 25", "checklist test"); "Opened Google Keep with the note. Not saved yet." }
        p.on["press"] = { p.screen = list("Maya test 25", null); "Pressed back." }
        p.on["tap"] = { a -> if (a.optInt("element") == 3) p.screen = editor("Maya test 25", ""); "Tapped." }
        val r = run(p, keepTask)
        assertFalse(r.result, r.result.startsWith("Made"))
        assertTrue(r.result, r.result.contains("isn't in the saved note"))
        assertEquals(1, p.taps(3)) // (the note opened once to read it; nothing typed there)
    }

    @Test
    fun ag1_r31_modelLoopKeep_proofReadsTheSavedNote_notTheEditor() {
        // the model types title and words into Keep's editor (the open editor shows both), but the saved note lost
        // the words: the answer must not say they were added
        val p = Phone(editor("", ""))
        p.on["type_text"] = { a ->
            val s = p.screen
            p.screen = if (a.optInt("element") == 1) s.replace("[1] EditText \"Title\" (hint)", "[1] EditText \"${a.optString("text")}\"")
            else s.replace("[2] EditText \"Note\" (hint)", "[2] EditText \"${a.optString("text")}\"")
            "Typed."
        }
        p.on["press"] = { p.screen = list("Maya test 25", null); "Pressed back." }
        p.on["tap"] = { a -> if (a.optInt("element") == 3) p.screen = editor("Maya test 25", ""); "Tapped." }
        val r = run(p, keepTask, listOf(
            """{"action":"type","id":1,"text":"Maya test 25"}""",
            """{"action":"type","id":2,"text":"checklist test"}""",
            """{"action":"done","answer":"Created the note with the text checklist test."}""",
        ), own = false)
        assertFalse(r.result, r.result.startsWith("Made"))
        assertFalse(r.result, r.result.contains("Created the note"))
        assertTrue(r.result, r.result.contains("isn't in the saved note"))
    }

    // ------------------------------------------------------------------ 2. Gmail: the mail back from Recents

    private val words = PhoneTest22MailTest.WORDS
    private val compose = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" @540,540 {click edit}
[3] EditText "$words" vid="body" @540,1000 {click edit}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()
    private val drawer = """
## App window [com.google.android.gm] "Gmail" (active)
[0] TextView "Primary" @200,300 {click}
[1] TextView "Important" @200,400 {click}
[2] TextView "Starred" @200,500 {click}
[3] TextView "Drafts" @200,600 {click}
[4] TextView "Sent" @200,700 {click}
""".trimIndent()
    private val inbox = "## App window [com.google.android.gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n[1] TextView \"Primary\" @200,300"
    private val sent = inbox + "\n[2] TextView \"Sent\" @300,2200"
    private val preview = """
## App window [com.whatsapp] "WhatsApp" (active)
[0] TextView "big friend" @200,100
[1] EditText "Add a caption…" (hint) @300,1400 {click edit focused}
[2] ImageButton desc="Send" @650,1400 {click}
""".trimIndent()
    private val chat = "## App window [com.whatsapp] \"WhatsApp\" (active)\n[0] TextView \"big friend\" @200,100\n[1] EditText \"Message\" (hint) @300,1400 {click edit}"
    private val keepEditor = "## App window [$keep] \"Keep Notes\" (active)\n[0] EditText \"Title\" (hint) @540,300 {click edit}\n[1] EditText \"Note\" (hint) @540,500 {click edit}"
    private val keepTitled = keepEditor.replace("[0] EditText \"Title\" (hint)", "[0] EditText \"test_mail-maya\" hint=\"Title\"")
    private val keepList = "## App window [$keep] \"Keep Notes\" (active)\n[0] TextView \"test_mail-maya\" @300,500 {click}"
    private val recents = """
## App window [com.android.launcher] "Recents" (active)
[0] TextView "Keep Notes" @540,300
[1] View desc="Keep Notes" @540,1200 {click}
[2] ImageView desc="Gmail" vid="icon" @1300,300 {click}
[3] View desc="Gmail" @1300,1200 {click}
[4] Button "Clear all" @540,2200 {click}
""".trimIndent()

    private val c = """{"action":"compose_mail","to":"kris@example.com","subject":"Test Maya","text":"$words"}"""
    private val region = """{"action":"screenshot_region","items":["To","Subject"],"name":"test_mail-maya"}"""
    private val pic = """{"action":"send_screenshot","contact":"big friend","file":"test_mail-maya"}"""
    private val keepStep = """{"action":"keep_note","title":"test_mail-maya","file":"test_mail-maya"}"""
    private val send = """{"action":"send_mail"}"""

    private val draftRows = inbox + "\n[10] TextView \"Draft\" @100,500\n[11] TextView \"Test Maya\" @300,500 {click}\n[12] TextView \"now\" @950,500"

    /**
     * The Gmail task on a pretend phone: Gmail's icon opens its inbox (the mail is only in Recents, its own task).
     * [draftsOpen]: the mail can be opened from Drafts (until it is sent).
     */
    private fun wire(p: Phone, recentsHasGmail: Boolean = true, draftsOpen: Boolean = false) {
        var inRecents = false
        var drafts = if (draftsOpen) draftRows else inbox
        p.on["compose_mail"] = { p.screen = compose; "Opened a new mail in Gmail." }
        p.on["save_screenshot_region"] = { "Took a screenshot of part of the screen. file: Pictures/Maya/${PhoneTest21MailTest.SHARE} share name: ${PhoneTest21MailTest.SHARE}" }
        p.on["share_image"] = { p.screen = preview; "Opened WhatsApp with the screenshot." }
        p.on["keep_note_image"] = { p.screen = keepEditor; "Opened Google Keep with the picture. Not saved yet." }
        p.on["type_text"] = { a -> if (p.screen == keepEditor && a.optString("text") == "test_mail-maya") p.screen = keepTitled; "Typed." }
        p.on["press"] = { a ->
            when (a.optString("button")) {
                "recents" -> { inRecents = true; p.screen = if (recentsHasGmail) recents else recents.replace("Gmail", "Clock") }
                else -> p.screen = when {
                    p.screen == keepTitled || p.screen == keepEditor -> keepList
                    p.screen == preview -> chat
                    inRecents -> { inRecents = false; keepList }
                    p.screen == drawer -> inbox
                    else -> p.screen
                }
            }
            "Pressed."
        }
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = inbox; "Opened." }
        p.on["tap"] = { a ->
            val id = a.optInt("element", -1)
            p.screen = when {
                p.screen == preview -> chat
                p.screen == recents && id == 3 -> compose
                p.screen == compose && id == 4 -> { drafts = inbox; sent }
                p.screen == draftRows && id == 11 -> compose
                p.screen.contains("Open navigation drawer") && id == 0 -> drawer
                p.screen == drawer && id == 0 -> inbox
                p.screen == drawer && id == 3 -> drafts
                else -> p.screen
            }
            "Tapped."
        }
    }

    @Test
    fun ag1_r31_afterTheKeepNote_theMailComesBackFromRecents_andIsSent() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p)
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, send), own = false)
        assertTrue(r.result, r.agent.mailWent)
        assertEquals(1, p.count("compose_mail")) // (never a second mail)
        val log = p.calls.filter { it.first != "read_screen" && it.first != "wait" }.joinToString("\n") { it.first + " " + it.second }
        assertTrue(log, p.calls.any { it.first == "press" && it.second.optString("button") == "recents" })
        // (Gmail's card, never its small icon or Clear all: back after WhatsApp and again after the Keep note)
        val n = p.taps(3)
        val rp = p.presses("recents")
        assertTrue(log, n != 0)
        assertTrue(log, n != 1)
        assertTrue(log, n != 3)
        assertTrue(log, n != 4)
        assertTrue(log, n < 5)
        assertTrue(log, rp != 1)
        assertTrue(log, rp != 3)
        assertTrue(log, rp != 4)
        assertTrue(log, rp < 5)
        assertFalse(p.calls.any { it.first == "open_app" && it.second.optString("app").contains("Gmail", true) }) // (not Gmail's icon)
        assertTrue(r.steps().toString(), r.steps().any { it.contains("from the phone's recent apps") })
        assertTrue(r.result, r.result.contains("\u2713 Sent the mail to kris@example.com from Gmail."))
    }

    @Test
    fun ag1_r31_recentsCards_bestFirst_neverCloseButtons() {
        val s = LiteScreen.parse(recents)
        assertEquals(listOf(3, 2), MailTask.recentsCards(s, "Test Maya").map { it.id })
        assertTrue(MailTask.inRecents(s))
        val named = LiteScreen.parse(recents + "\n[5] View desc=\"Gmail, Test Maya\" @2000,1200 {click}\n[6] ImageButton desc=\"Close Gmail\" @1300,2000 {click}")
        assertEquals(5, MailTask.recentsCards(named, "Test Maya").first().id)
        assertFalse(MailTask.recentsCards(named, "Test Maya").any { it.id == 6 })
        assertTrue(MailTask.recentsCards(LiteScreen.parse(compose), "Test Maya").isEmpty()) // (not on Recents)
    }

    @Test
    fun ag1_r31_noGmailCardInRecents_backThenTheOldWay_noSecondMail() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p, recentsHasGmail = false)
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, send, send), own = false)
        assertEquals(1, p.count("compose_mail"))
        assertFalse(r.agent.mailWent)
        assertTrue(p.presses("back") >= 1) // (Recents left with Back)
        assertTrue(r.result, r.result.contains(MailTask.LOST))
    }

    @Test
    fun ag1_r31_gmailFolders_otherThanTheInbox_areNotOpened() {
        val s = LiteScreen.parse(drawer)
        assertTrue(MailTask.drawerOpen(s))
        val t = PhoneTest21MailTest.TASK
        assertEquals(MailTask.VIEW_REFUSAL, MailTask.viewRefusal(t, s, s.byId(1))) // Important
        assertEquals(MailTask.VIEW_REFUSAL, MailTask.viewRefusal(t, s, s.byId(2))) // Starred
        assertNull(MailTask.viewRefusal(t, s, s.byId(0))) // Primary puts it back
        assertNull(MailTask.viewRefusal("open my important mails in Gmail", s, s.byId(1)))
        assertEquals(0, MailTask.homeFolder(s)!!.id)
        assertNull(MailTask.viewRefusal(t, LiteScreen.parse(inbox), LiteScreen.parse(inbox).byId(1))) // (menu not open)
    }

    @Test
    fun ag1_r31_modelTapOnImportant_isNotTapped() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p)
        p.on["open_app"] = { a -> if (a.optString("app").contains("Gmail", true)) p.screen = drawer; "Opened." }
        run(p, "Open Gmail and tell me how many mails are in my inbox", listOf(
            """{"action":"open_app","name":"Gmail"}""", """{"action":"tap","id":1}""", """{"action":"done","answer":"Done."}"""), own = false)
        assertEquals(0, p.taps(1)) // (Important: never tapped)
    }

    @Test
    fun ag1_r31_mayasTripToDrafts_endsWithGmailBackOnPrimary() {
        val p = Phone("## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}")
        wire(p, recentsHasGmail = false, draftsOpen = true)
        val r = run(p, PhoneTest21MailTest.TASK, listOf(c, region, pic, keepStep, send), own = false)
        assertTrue(r.result, r.agent.mailWent)
        assertEquals(1, p.count("compose_mail"))
        assertTrue(r.steps().toString(), r.steps().contains("Put Gmail back on Primary."))
        assertEquals(inbox, p.screen)
    }

    // ------------------------------------------------------------------ 3. memory: no picture in the step history

    private val b64 = "QUJD".repeat(2000) // (8000 base64 characters: a small JPEG)

    @Test
    fun ag1_r31_stepText_leavesPictureDataOut_andKeepsTheEnd() {
        val r = StepText.keep("Took it. IMAGE $b64 done", 6000)
        assertFalse(StepText.holdsPicture(r))
        assertTrue(r, r.contains(LitePrompt.PICTURE_LEFT_OUT))
        assertTrue(r.endsWith("done"))
        assertFalse(StepText.holdsPicture(StepText.keep("see data:image/jpeg;base64,$b64", 6000)))
        val long = "a ".repeat(5000) + "THE END"
        val k = StepText.keep(long, 6000)
        assertTrue(k.length <= 6000 + 20)
        assertTrue(k.endsWith("THE END"))
        assertEquals("Tapped \"Send\".", StepText.keep("Tapped \"Send\".", 6000))
        val step = LitePrompt.Step("""{"action":"tap"}""", "ok $b64")
        assertFalse(StepText.holdsPicture(step.result))
        assertFalse(StepText.holdsPicture(step.copy(result = step.result + " data:image/png;base64,$b64").result))
    }

    @Test
    fun ag1_r31_runHistory_holdsNoImageBytes_andEachRequestOnlyTheNewestPicture() {
        val screen = "## App window [com.android.settings] \"Settings\" (active)\n[0] TextView \"Wi-Fi\" @200,300 {click}\n[1] TextView \"Battery\" @200,400 {click}"
        val p = Phone(screen)
        var shot = 0
        p.on[ScreenToModel.TOOL] = { shot++; "IMAGE " + "QUJD".repeat(500 + shot) }
        // a tool that answers with picture data in its words too (as a screenshot tool might)
        p.on["tap"] = { "Tapped. data:image/jpeg;base64,$b64" }
        val pictures = mutableListOf<String>()
        val requests = mutableListOf<List<Pair<String, String>>>()
        val answers = ArrayDeque(listOf("""{"action":"tap","id":0}""", """{"action":"tap","id":1}""", """{"action":"tap","id":0}""",
            """{"action":"done","answer":"Done."}"""))
        val r = run(p, "Open Settings and look at Wi-Fi and Battery", listOf("""{"action":"tap","id":0}"""), own = false,
            vision = { _, img -> pictures += img; answers.removeFirstOrNull() ?: """{"action":"done","answer":"Done."}""" }, requests = requests)
        assertTrue(pictures.isNotEmpty())
        for (img in pictures) assertTrue(img.startsWith("data:image/jpeg;base64,"))
        assertTrue(r.agent.stepHistory.isNotEmpty())
        for (s in r.agent.stepHistory) {
            assertFalse(s.toString(), StepText.holdsPicture(s.action))
            assertFalse(s.toString(), StepText.holdsPicture(s.result))
        }
        for (m in requests) for ((_, text) in m) assertFalse(text.take(200), StepText.holdsPicture(text))
        // the request's body carries one picture, on the last user message
        val body = JSONObject(CloudModel.body("m", requests.last(), image = pictures.last()))
        val parts = (0 until body.getJSONArray("messages").length()).map { body.getJSONArray("messages").getJSONObject(it).opt("content") }
        assertEquals(1, parts.count { it is org.json.JSONArray && it.toString().contains("image_url") })
    }

    @Test
    fun ag1_r31_screenToModelPicture_checkedInPlace() {
        assertEquals("QUJD", ScreenToModel.picture("IMAGE QUJD"))
        assertEquals("QUJD", ScreenToModel.picture("  IMAGE  QUJD \n"))
        assertNull(ScreenToModel.picture("IMAGE QU JD"))
        assertNull(ScreenToModel.picture("NONE: a private screen"))
        assertNull(ScreenToModel.picture("IMAGE "))
    }

    // ------------------------------------------------------------------ 4. Settings: the switch on the first screen

    @Test
    fun sm1_r31_fewerChecksSwitch_onTheSettingsScreenTheAppOpens() {
        val root = listOf(File("src/main/java/app/maya"), File("app/src/main/java/app/maya")).first { it.isDirectory }
        // the Settings tab (bottom bar) and the chat open SetupActivity; its first screen (menu) holds the switch
        val ui = File(root, "Ui.java").readText()
        assertTrue(ui.contains("ui_nav_settings), SetupActivity.class}"))
        val setup = File(root, "SetupActivity.java").readText()
        val menu = setup.substring(setup.indexOf("private void menu()"), setup.indexOf("private void setupSection()"))
        assertTrue(menu.contains("SafetyMode.TITLE"))
        assertTrue(menu.contains("SafetyMode.save(this"))
        assertNotNull(app.maya.approvals.SafetyMode.TITLE)
    }
}
