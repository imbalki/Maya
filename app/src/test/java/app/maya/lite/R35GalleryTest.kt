package app.maya.lite

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * r35 (owner's new phone test): attach an image from the Gallery to a mail and send it. The picture is picked from the
 * phone's gallery (MediaStore: the newest by DATE_ADDED, the newest in the Screenshots folder, by name or by day), the
 * mail opened in Gmail with Android's share (EXTRA_STREAM, pinned to Gmail), the attachment checked on Gmail's screen,
 * then Send through the usual card and proof. Nothing fits: Maya asks. One-step wordings run as Maya's own steps with
 * no model request; the split carries the picture as compose_mail's "attach".
 */
class R35GalleryTest {
    companion object {
        const val TO = "rbkrishna79@gmail.com"
        const val T1 = "Send a mail to $TO with subject Gallery test and body photo attached, and attach the latest photo from my gallery"
        const val T2 = "mail my last screenshot to $TO, subject Screenshot test"
        const val T3 = "attach the most recent picture from gallery and email it to $TO"

        val UTC: ZoneId = ZoneId.of("UTC")
        /** 2026-12-23 10:00 UTC. */
        const val NOW = 1_798_020_000_000L
        const val DAY = 86_400L

        private fun img(id: Long, name: String, bucket: String, path: String, ago: Long, mime: String = "image/jpeg") =
            GalleryPick.Image(id, name, bucket, path, NOW / 1000 - ago, mime, "content://media/external/images/media/$id", 1000)

        /** The pretend gallery: Maya's own step picture newest, then a screenshot, then a camera photo, an older shot. */
        val GALLERY = listOf(
            img(9, "Maya_crop.jpg", "Maya", "Pictures/Maya/", 60),
            img(8, "Screenshot_20261223-093000.png", "Screenshots", "DCIM/Screenshots/", 1800, "image/png"),
            img(7, "IMG_20261223_091500.jpg", "Camera", "DCIM/Camera/", 2700),
            img(5, "Screenshot_20261222-180000.png", "Screenshots", "DCIM/Screenshots/", DAY - 3600 + 2 * 3600, "image/png"),
            img(3, "beach.jpg", "Camera", "DCIM/Camera/", 3 * DAY),
        )
    }

    @After
    fun clean() {
        for (t in listOf(T1, T2, T3)) TaskSplit.release(t)
    }

    // ------------------------------------------------------------------ the words

    @Test
    fun r35_1_wordings_whichPicture_andTheMailsOwnWords() {
        assertEquals(GalleryPick.Kind.LATEST_PHOTO, GalleryPick.wanted(T1)!!.kind)
        assertEquals(GalleryPick.Kind.LATEST_SCREENSHOT, GalleryPick.wanted(T2)!!.kind)
        assertEquals(GalleryPick.Kind.LATEST_PHOTO, GalleryPick.wanted(T3)!!.kind)
        assertEquals(GalleryPick.Kind.BY_NAME, GalleryPick.wanted("Mail $TO with subject Hi and attach IMG_20261223_091500.jpg")!!.kind)
        assertEquals("beach", GalleryPick.wanted("send a mail to $TO and attach the photo called \"beach\"")!!.name)
        GalleryPick.wanted("email $TO and attach my screenshot from yesterday")!!.let {
            assertEquals(GalleryPick.Kind.BY_DATE, it.kind)
            assertEquals("yesterday", it.day)
            assertTrue(it.screenshot)
        }
        // (no gallery picture: a new screenshot, the words "photo attached", quoted words)
        for (t in listOf("Send a mail to $TO with subject Hi and body photo attached", "take a screenshot and attach it to a mail to $TO",
            "Send a mail to $TO with body \"attach the latest photo from my gallery\""))
            assertNull(t, GalleryPick.wanted(t))
        // the mail's word rules read the task without the picture's words
        assertEquals("Send a mail to $TO with subject Gallery test and body photo attached", GalleryPick.withoutAttach(T1))
        assertEquals("mail to $TO, subject Screenshot test", GalleryPick.withoutAttach(T2))
        assertEquals("Gallery test", MailTask.subject(T1))
        assertEquals("photo attached", MailTask.body(T1))
        assertEquals("Screenshot test", MailTask.subject(T2))
        assertNull(MailTask.body(T2))
        assertNull(MailTask.subject(T3))
        for (t in listOf(T1, T2, T3)) {
            assertTrue(t, MailTask.applies(t))
            assertTrue(t, MailTask.wantsSend(t))
            assertEquals(t, TO, MailTask.address(t))
            // one step: Maya's own run, no model request
            assertFalse(t, TaskSplit.multiStep(t))
            assertEquals(t, listOf(MailTask.K_COMPOSE, MailTask.K_SEND), MailTask.ownOrder(t))
        }
        // more wordings: the picture's place named after "and"/"with", an "Attach …" sentence after the mail
        for (t in listOf("Email $TO with subject Trip and the latest photo from my gallery", "Send an email to $TO with my latest screenshot, subject Bug",
            "Open Gmail and send a mail to $TO with subject Gallery test and body photo attached. Attach the latest photo from the gallery.")) {
            assertNotNull(t, GalleryPick.wanted(t))
            assertEquals(t, listOf(MailTask.K_COMPOSE, MailTask.K_SEND), MailTask.ownOrder(t))
            assertFalse(t, TaskSplit.multiStep(t))
        }
        assertEquals("Trip", MailTask.subject("Email $TO with subject Trip and the latest photo from my gallery"))
        assertEquals("photo attached", MailTask.body("Open Gmail and send a mail to $TO with subject Gallery test and body photo attached. Attach the latest photo from the gallery."))
        // words the rules can't place go to the planner (the split)
        val saying = "attach my latest photo and email it to $TO saying see you at the station"
        assertNull(MailTask.ownOrder(saying))
        assertTrue(TaskSplit.multiStep(saying))
        // a picture and a WhatsApp share: more than one step
        assertTrue(TaskSplit.multiStep("$T1, then send it to big friend on WhatsApp"))
        // (tasks without a picture read as before)
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_SEND), MailTask.ownOrder("Send a mail to kris@example.com with subject Hello and body see you at 5"))
        assertNull(MailTask.attach("Send a mail to kris@example.com with subject Hello and body see you at 5"))
    }

    // ------------------------------------------------------------------ the gallery

    @Test
    fun r35_2_latestPhoto_isTheNewestOfTheUsersPictures_neverMayasOwn() {
        val p = GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), NOW, UTC)!!
        assertEquals("Screenshot_20261223-093000.png", p.name) // (newest by DATE_ADDED; Maya_crop.jpg is Maya's own)
        assertEquals(8L, p.id)
        // a list in any order, and an image with no bytes, are fine
        val shuffled = GALLERY.reversed() + img(10, "empty.jpg", "Camera", "DCIM/Camera/", 10).copy(size = 0)
        assertEquals(8L, GalleryPick.choose(shuffled, GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), NOW, UTC)!!.id)
        assertNull(GalleryPick.choose(emptyList(), GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), NOW, UTC))
        assertNull(GalleryPick.choose(GALLERY.take(1), GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), NOW, UTC))
    }

    @Test
    fun r35_2_latestScreenshot_isTheNewestInTheScreenshotsBucket() {
        val camFirst = listOf(img(20, "IMG_new.jpg", "Camera", "DCIM/Camera/", 5)) + GALLERY
        assertEquals("Screenshot_20261223-093000.png", GalleryPick.choose(camFirst, GalleryPick.Want(GalleryPick.Kind.LATEST_SCREENSHOT), NOW, UTC)!!.name)
        // a screenshot kept in Pictures/Screenshots (another phone), or named Screenshot… only
        val other = listOf(img(1, "a.jpg", "Camera", "DCIM/Camera/", 5), img(2, "s.png", "Screenshots", "Pictures/Screenshots/", 50),
            img(4, "Screenshot_1.png", "Download", "Download/", 500))
        assertEquals(2L, GalleryPick.choose(other, GalleryPick.Want(GalleryPick.Kind.LATEST_SCREENSHOT), NOW, UTC)!!.id)
        assertNull(GalleryPick.choose(listOf(img(1, "a.jpg", "Camera", "DCIM/Camera/", 5)), GalleryPick.Want(GalleryPick.Kind.LATEST_SCREENSHOT), NOW, UTC))
    }

    @Test
    fun r35_2_byName_andByDay() {
        assertEquals(3L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "beach"), NOW, UTC)!!.id)
        assertEquals(3L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "BEACH.JPG"), NOW, UTC)!!.id)
        assertEquals(7L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "IMG_20261223_091500.jpg"), NOW, UTC)!!.id)
        assertNull(GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "holiday"), NOW, UTC))
        assertEquals(8L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_DATE, day = "today"), NOW, UTC)!!.id)
        assertEquals(5L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_DATE, day = "yesterday", screenshot = true), NOW, UTC)!!.id)
        assertEquals(3L, GalleryPick.choose(GALLERY, GalleryPick.Want(GalleryPick.Kind.BY_DATE, day = "2026-12-20"), NOW, UTC)!!.id)
        // the split's values
        assertEquals(GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), GalleryPick.parseWant("latest_photo"))
        assertEquals(GalleryPick.Want(GalleryPick.Kind.LATEST_SCREENSHOT), GalleryPick.parseWant("latest-screenshot"))
        assertEquals(GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "beach.jpg"), GalleryPick.parseWant("name: beach.jpg"))
        assertEquals(GalleryPick.Want(GalleryPick.Kind.BY_DATE, day = "yesterday"), GalleryPick.parseWant("date:yesterday"))
        assertNull(GalleryPick.parseWant("date:last week"))
        assertNull(GalleryPick.parseWant("a nice one"))
        for (w in listOf(GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), GalleryPick.Want(GalleryPick.Kind.BY_NAME, name = "x.jpg"),
            GalleryPick.Want(GalleryPick.Kind.BY_DATE, day = "today", screenshot = true)))
            assertEquals(w, GalleryPick.parseWant(w.word))
    }

    // ------------------------------------------------------------------ the intent and Gmail's screen

    @Test
    fun r35_2_composeWays_withAPicture_shareOnly_pinnedToGmail() {
        val ways = MailTask.composeWays(TO, "Gallery test", "photo attached", MailTask.GMAIL, "image/png")
        assertEquals(listOf(MailTask.SEND, MailTask.SEND), ways.map { it.action })
        assertEquals(listOf("image/png", "message/rfc822"), ways.map { it.type })
        assertTrue(ways.all { it.pkg == MailTask.GMAIL && it.uri == null })
        // (without a picture: as before, the mailto: link last)
        assertEquals(4, MailTask.composeWays(TO, "s", "b").size)
    }

    private val gm = "com.google.android.gm"
    private fun compose(subject: String, body: String, tile: String = "") = """
## App window [$gm] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "$TO" vid="to" @430,445 {click edit}
[2] EditText "$subject" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$body" vid="body" @540,800 {click edit focused}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
[6] ImageButton desc="Attach file" vid="add_attachment" @800,150 {click}
""".trimIndent() + tile

    private fun tile(name: String) = "\n[7] TextView \"$name\" vid=\"attachment_tile_title\" @300,1100\n[8] TextView \"1.2 MB\" @300,1150\n" +
        "[9] ImageButton desc=\"Remove attachment\" @900,1100 {click}"

    @Test
    fun r35_2_attachmentChip_byFileName_orGmailsTile_neverTheToolbarButton() {
        val name = "IMG_20261223_091500.jpg"
        assertTrue(GalleryPick.attachmentShown(LiteScreen.parse(compose("Gallery test", "photo attached", tile(name))), name))
        // the name without its ending, or only Gmail's tile ("Remove attachment")
        assertTrue(GalleryPick.attachmentShown(LiteScreen.parse(compose("s", "b", "\n[7] TextView \"IMG_20261223_091500\" @300,1100")), name))
        assertTrue(GalleryPick.attachmentShown(LiteScreen.parse(compose("s", "b", "\n[9] ImageButton desc=\"Remove attachment\" @900,1100 {click}")), name))
        // the toolbar's Attach file button alone, the name typed in a box, another app: no
        assertFalse(GalleryPick.attachmentShown(LiteScreen.parse(compose("s", "b")), name))
        assertFalse(GalleryPick.attachmentShown(LiteScreen.parse(compose("s", name)), name))
        assertFalse(GalleryPick.attachmentShown(LiteScreen.parse(tile(name).replace("\n[7]", "## App window [com.whatsapp] \"WhatsApp\" (active)\n[7]")), name))
    }

    // ------------------------------------------------------------------ the pretend phone

    private class Phone(var screen: String) {
        val calls = mutableListOf<Pair<String, JSONObject>>()
        val on = mutableMapOf<String, (JSONObject) -> String>()
        fun tool(n: String, a: JSONObject): String {
            calls += n to JSONObject(a.toString())
            if (n == "read_screen") return screen
            return on[n]?.invoke(a) ?: "ok"
        }
        fun count(n: String) = calls.count { it.first == n }
        fun first(n: String) = calls.first { it.first == n }.second
        fun log() = calls.filter { it.first != "read_screen" }.joinToString("\n") { it.first + " " + it.second }
    }

    private class Fake(var gallery: List<GalleryPick.Image>?, val later: List<GalleryPick.Image>? = null) : LitePhone {
        var reads = 0
        override fun contacts(name: String) = emptyList<Pair<String, String>>()
        override fun international(number: String): String? = null
        override fun galleryImages(limit: Int): List<GalleryPick.Image>? {
            reads++
            return if (reads > 1 && later != null) later else gallery
        }
    }

    private class Run(val agent: LiteAgent, val events: List<JSONObject>, val asked: Int) {
        val result: String get() = events.last { it.getString("type") == "result" }.getString("result")
        fun steps(): List<String> = events.filter { it.optString("type") == "maya_step" }.map { it.optString("text") }
        fun marks(): List<String> = result.lines().filter { it.startsWith("\u2713") || it.startsWith("\u2717") || it.startsWith("?") }
    }

    private fun run(p: Phone, task: String, fake: Fake = Fake(GALLERY)): Run {
        val events = mutableListOf<JSONObject>()
        var asked = 0
        val model = { _: List<Pair<String, String>> -> asked++; """{"action":"done","answer":"Done."}""" }
        val a = LiteAgent("r35-" + System.nanoTime(), model, p::tool, { events += it }, { false }, phone = fake, cloud = true,
            now = { NOW }, sleep = {}, ownSms = true)
        a.run(task, "")
        return Run(a, events, asked)
    }

    private val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
    private val sentInbox = "## App window [$gm] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n" +
        "[1] TextView \"Primary\" @200,300\n[2] TextView \"Sent\" @300,2200"

    /** Gmail opens the mail with what the share gave it (the picture's tile when [showsTile]); Send closes it. */
    private fun wire(p: Phone, showsTile: Boolean = true, answers: List<String> = emptyList()) {
        val q = ArrayDeque(answers)
        p.on["compose_mail"] = { a ->
            val stream = a.optString("stream")
            val name = GALLERY.firstOrNull { it.uri == stream }?.name
            p.screen = compose(a.optString("subject"), a.optString("text"), if (name != null && showsTile) tile(name) else "")
            "Opened a new mail in Gmail."
        }
        p.on["ask"] = {
            val a = q.removeFirstOrNull() ?: "Stop the task"
            // (a card's own result as it comes back: Skip's "NO ANSWER …", a typed "ANSWER (typed by the user): …")
            if (a.startsWith("NO ANSWER") || a.startsWith("ANSWER")) a else "ANSWER: \u201c" + a + "\u201d"
        }
        p.on["tap"] = { a ->
            if (p.screen.contains("desc=\"Send\"") && a.optInt("element", -1) == 4) p.screen = sentInbox
            "Tapped."
        }
        p.on["press"] = { "Pressed." }
        p.on["open_app"] = { "Opened." }
    }

    // ------------------------------------------------------------------ the runs

    @Test
    fun r35_run1_latestPhoto_attached_checked_sent_summaryNamesTheFile_noModel() {
        val p = Phone(home)
        wire(p)
        val r = run(p, T1)
        val log = p.log()
        assertEquals(log, 0, r.asked)
        assertTrue(log + "\n" + r.result, r.agent.mailWent)
        assertEquals(log, 1, p.count("compose_mail"))
        val c = p.first("compose_mail")
        assertEquals(TO, c.getString("to"))
        assertEquals("Gallery test", c.getString("subject"))
        assertEquals("photo attached", c.getString("text"))
        assertEquals("content://media/external/images/media/8", c.getString("stream"))
        assertEquals("image/png", c.getString("stream_type"))
        assertEquals(8L, r.agent.attachedPicture!!.id)
        assertEquals(0, p.count("ask"))
        assertEquals(r.result, listOf(
            "\u2713 Picked the picture Screenshot_20261223-093000.png from your gallery (latest photo).",
            "\u2713 Wrote the mail to $TO in Gmail with the picture Screenshot_20261223-093000.png attached.",
            "\u2713 Sent the mail to $TO from Gmail with the picture Screenshot_20261223-093000.png attached.",
        ), r.marks())
        assertTrue(r.steps().toString(), r.steps().any { it.startsWith("Picked Screenshot_20261223-093000.png from your gallery (added today at 09:30)") })
    }

    @Test
    fun r35_run2_lastScreenshot_fromTheScreenshotsBucket() {
        val p = Phone(home)
        wire(p)
        val camNewest = listOf(img(20, "IMG_new.jpg", "Camera", "DCIM/Camera/", 5)) + GALLERY
        val r = run(p, T2, Fake(camNewest))
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals("Screenshot test", p.first("compose_mail").getString("subject"))
        assertEquals("", p.first("compose_mail").getString("text"))
        assertEquals("content://media/external/images/media/8", p.first("compose_mail").getString("stream"))
        assertTrue(r.result, r.result.contains("(latest screenshot)"))
    }

    @Test
    fun r35_run3_noSubject_askedWithOptions_theAnswerIsTheSubject() {
        val p = Phone(home)
        wire(p, answers = listOf("Photo"))
        val r = run(p, T3)
        assertEquals(1, p.count("ask"))
        val ask = p.first("ask")
        assertEquals("What should the mail's subject be?", ask.getString("question"))
        // (the new card: its own Skip and "Something else…" rows stand for skipping and typing)
        assertEquals(listOf("Photo", LiteAgent.NO_SUBJECT), (0 until ask.getJSONArray("options").length()).map { ask.getJSONArray("options").getString(it) })
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals("Photo", p.first("compose_mail").getString("subject"))
        assertEquals("", p.first("compose_mail").getString("text"))
        // (one subject question, TaskGaps', before anything on the phone; the picture is still the checklist's first part)
        assertTrue(r.result, r.marks().first().startsWith("\u2713 Picked the picture"))
    }

    @Test
    fun r35_run3_noSubjectPicked_sendsWithoutOne() {
        val p = Phone(home)
        wire(p, answers = listOf(LiteAgent.NO_SUBJECT))
        val r = run(p, T3)
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals("", p.first("compose_mail").getString("subject"))
    }

    @Test
    fun r35_run3_subjectSkippedOnTheCard_sendsWithoutOne_askedOnce() {
        val p = Phone(home)
        wire(p, answers = listOf("NO ANSWER: the user closed the question."))
        val r = run(p, T3)
        assertEquals(p.log(), 1, p.count("ask"))
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals("", p.first("compose_mail").getString("subject"))
    }

    @Test
    fun r35_run3_subjectTypedOnTheCard_isTheSubject() {
        val p = Phone(home)
        wire(p, answers = listOf("ANSWER (typed by the user): \u201cTrip pics\u201d"))
        val r = run(p, T3)
        assertEquals(p.log(), 1, p.count("ask"))
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals("Trip pics", p.first("compose_mail").getString("subject"))
    }

    @Test
    fun r35_gaps_aPictureMail_needsNoWords_itsSubjectAskedOnce_withNoSubject() {
        // the picture is what the mail sends: no words question; a subject given: nothing asked
        assertTrue(TaskGaps.mail(T1).isEmpty())
        assertTrue(TaskGaps.mail(T2).isEmpty())
        val g = TaskGaps.mail(T3)
        assertEquals(listOf(TaskGaps.SUBJECT), g.map { it.kind })
        assertEquals(listOf("Photo", TaskGaps.NO_SUBJECT), g[0].options)
        assertEquals(listOf("Screenshot", TaskGaps.NO_SUBJECT), TaskGaps.mail("mail my last screenshot to $TO").single().options)
        // "No subject" answered: the subject is empty, never the words
        val t = UserAsk.taskWithField(T3, TaskGaps.SUBJECT, "")
        assertNull(MailTask.subject(t))
        assertTrue(TaskGaps.noSubject("no subject."))
        // (a mail without a picture asks as before)
        assertEquals(listOf(TaskGaps.SUBJECT, TaskGaps.BODY), TaskGaps.mail("Send a mail to $TO").map { it.kind })
    }

    @Test
    fun r35_3_emptyGallery_asks_tryAgain_findsTheNewPicture() {
        val p = Phone(home)
        wire(p, answers = listOf(GalleryPick.TRY_AGAIN))
        val r = run(p, T1, Fake(emptyList(), later = GALLERY))
        val ask = p.first("ask")
        assertTrue(ask.getString("question"), ask.getString("question").startsWith("I can't find any pictures in your gallery"))
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals(8L, r.agent.attachedPicture!!.id)
    }

    @Test
    fun r35_3_noScreenshot_asks_neverGuesses_stopMeansNoMail() {
        val p = Phone(home)
        wire(p, answers = listOf(GalleryPick.STOP))
        val noShots = GALLERY.filter { !GalleryPick.isScreenshot(it) }
        val r = run(p, T2, Fake(noShots))
        val ask = p.first("ask")
        assertEquals("I can't find the latest screenshot in your gallery. Which picture should I attach?", ask.getString("question"))
        assertTrue(ask.toString(), ask.getJSONArray("options").getString(0).startsWith("Attach the latest picture: IMG_2026"))
        assertEquals(0, p.count("compose_mail"))
        assertFalse(r.agent.mailWent)
        assertEquals(r.result, "\u2717 Picture not picked from your gallery: ${GalleryPick.NONE}.", r.marks().first())
    }

    @Test
    fun r35_3_noScreenshot_theUserPicksTheLatestPictureInstead() {
        val p = Phone(home)
        val noShots = GALLERY.filter { !GalleryPick.isScreenshot(it) }
        val opt = GalleryPick.question(GalleryPick.Want(GalleryPick.Kind.LATEST_SCREENSHOT), noShots).latestOption!!
        wire(p, answers = listOf(opt))
        val r = run(p, T2, Fake(noShots))
        assertTrue(p.log() + "\n" + r.result, r.agent.mailWent)
        assertEquals(7L, r.agent.attachedPicture!!.id)
    }

    @Test
    fun r35_2_notAllowedToSeePhotos_saysHow_noMail() {
        val p = Phone(home)
        wire(p)
        val r = run(p, T1, Fake(null))
        assertEquals(0, p.count("compose_mail"))
        assertFalse(r.agent.mailWent)
        assertEquals(r.result, "\u2717 Picture not picked from your gallery: ${GalleryPick.NO_ACCESS}.", r.marks().first())
    }

    @Test
    fun r35_2_attachmentNotShownInGmail_sendIsNeverPressed() {
        val p = Phone(home)
        wire(p, showsTile = false)
        val r = run(p, T1)
        assertFalse(r.agent.mailWent)
        assertEquals(p.log(), 0, p.calls.count { it.first == "tap" && it.second.optInt("element") == 4 })
        assertTrue(r.result, r.result.contains("\u2717 Mail with the picture not written in Gmail: Gmail's new mail didn't show the picture " +
            "Screenshot_20261223-093000.png attached, so Maya didn't send it."))
    }

    // ------------------------------------------------------------------ the split carries the picture

    @Test
    fun r35_1_split_attachField_fixedByTheWords_validated_runsAsMayasMailRun() {
        val task = "attach my latest photo and email it to $TO saying see you at the station"
        // the planner reads the picture's words as a screenshot to take, and leaves Send out
        val answer = """{"steps":[
 {"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"","body":"see you at the station","attach":""}},
 {"id":"s2","app":"gmail","action":"screenshot_full","fields":{"crop_target":"latest photo"},"depends_on":["s1"]}]}"""
        val r = TaskSplit.ask(task, "") { answer }
        assertEquals(r.errors.toString(), 1, r.requests)
        val s = r.split!!
        assertEquals(listOf(TaskSplit.Action.COMPOSE_MAIL, TaskSplit.Action.SEND_MAIL), s.steps.map { it.action })
        assertEquals("latest_photo", s.steps[0].fields.attach)
        assertEquals(TaskSplit.Route.MAIL, TaskSplit.route(s))
        TaskSplit.activate(task, s)
        try {
            assertEquals(GalleryPick.Want(GalleryPick.Kind.LATEST_PHOTO), MailTask.attach(task))
            assertEquals("see you at the station", MailTask.body(task))
            assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_SEND), MailTask.ownOrder(task))
            assertEquals(listOf(MailTask.K_ATTACH, MailTask.K_COMPOSE, MailTask.K_SEND), MailTask.wanted(task, named = true).map { it.key })
            assertTrue(TaskSplit.planLine(s), TaskSplit.planLine(s).contains("the latest photo in your gallery attached"))
        } finally {
            TaskSplit.release(task)
        }
        // a name that isn't in the user's words, or an attach Maya doesn't know: errors
        val bad = TaskSplit.parse(answer.replace("\"attach\":\"\"", "\"attach\":\"name:holiday.jpg\""))!!
        assertTrue(TaskSplit.validate("email $TO the photo", bad).toString(), TaskSplit.validate("email $TO the photo", bad).any { it.contains("holiday.jpg") })
        val odd = TaskSplit.parse(answer.replace("\"attach\":\"\"", "\"attach\":\"a nice one\""))!!
        assertTrue(TaskSplit.validate(task, odd).any { it.contains("isn't latest_photo") })
    }

    @Test
    fun r35_run_splitPath_planner_pictureAttached_subjectAsked_sent() {
        val task = "attach my latest photo and email it to $TO saying see you at the station"
        val answer = """{"steps":[{"id":"s1","app":"gmail","action":"compose_mail","fields":{"to":"$TO","subject":"","body":"see you at the station","attach":"latest_photo"}},
 {"id":"s2","app":"gmail","action":"send_mail","fields":{},"depends_on":["s1"]}]}"""
        val p = Phone(home)
        wire(p, answers = listOf("Photo"))
        val events = mutableListOf<JSONObject>()
        var planned = 0
        var asked = 0
        val a = LiteAgent("r35s-" + System.nanoTime(), { asked++; """{"action":"done","answer":"Done."}""" }, p::tool, { events += it }, { false },
            phone = Fake(GALLERY), cloud = true, now = { NOW }, sleep = {}, ownSms = true, planner = { planned++; answer })
        a.run(task, "")
        val result = events.last { it.getString("type") == "result" }.getString("result")
        assertEquals(1, planned)
        assertEquals(0, asked)
        assertTrue(p.log() + "\n" + result, a.mailWent)
        val c = p.first("compose_mail")
        assertEquals("see you at the station", c.getString("text"))
        assertEquals("Photo", c.getString("subject"))
        assertEquals("content://media/external/images/media/8", c.getString("stream"))
        assertTrue(result, result.contains("\u2713 Sent the mail to $TO from Gmail with the picture Screenshot_20261223-093000.png attached."))
    }
}
