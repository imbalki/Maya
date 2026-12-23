package app.maya.lite.ret

import app.maya.lite.LiteScreen
import app.maya.lite.MailTask
import app.maya.lite.PhoneTest21MailTest
import app.maya.lite.R32Test
import app.maya.lite.TaskSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r33 (owner-approved general design): Maya leaves any app mid-task and comes back, depending on the situation:
 * 1. a bookmark and the app's keep step before leaving; 2. back in order of reliability (link, saved place, Recents,
 * then safe redo or a plain stop); 3. a screen check on arrival (words first, the picture when the words can't tell);
 * 4. the planner prefers orders that never leave work half done; 5. one recipe per app; 6. no hurdles.
 */
class R33ReturnTest {
    companion object {
        const val WA = "com.whatsapp"
        const val GM = "com.google.android.gm"
        const val KP = "com.google.android.keep"
        const val MS = "com.google.android.apps.messaging"
        const val WORDS = "test test test test 21 on the way"

        val chatList = """
## App window [$WA] "WhatsApp" (active)
[0] TextView "Chats" @200,200 {click}
[1] ImageButton desc="Search" @900,100 {click}
[2] TextView "big friend" vid="com.whatsapp:id/conversations_row_contact_name" @300,500 {click}
[3] TextView "Amma" vid="com.whatsapp:id/conversations_row_contact_name" @300,700 {click}
""".trimIndent()
        val chatListNoRow = """
## App window [$WA] "WhatsApp" (active)
[0] TextView "Chats" @200,200 {click}
[1] ImageButton desc="Search" @900,100 {click}
[3] TextView "Amma" vid="com.whatsapp:id/conversations_row_contact_name" @300,700 {click}
""".trimIndent()
        val waSearch = "## App window [$WA] \"WhatsApp\" (active)\n[0] EditText \"Search…\" (hint) vid=\"com.whatsapp:id/search_src_text\" @300,100 {click edit focused}"
        val waSearchNone = "## App window [$WA] \"WhatsApp\" (active)\n[0] EditText \"big friend\" vid=\"com.whatsapp:id/search_src_text\" @300,100 {click edit focused}\n[5] TextView \"No results\" @300,600"
        fun chat(who: String, typed: String?) = """
## App window [$WA] "$who" (active)
[0] TextView "$who" vid="com.whatsapp:id/conversation_contact_name" @300,100
""".trimIndent() + "\n" + (if (typed != null) "[1] EditText \"$typed\" vid=\"com.whatsapp:id/entry\" @300,1400 {click edit focused}\n[2] ImageButton desc=\"Send\" vid=\"com.whatsapp:id/send\" @650,1400 {click}"
        else "[1] EditText \"Message\" (hint) vid=\"com.whatsapp:id/entry\" @300,1400 {click edit}")
        val amazon = "## App window [in.amazon.mShop.android.shopping] \"Amazon\" (active)\n[0] EditText \"kindle\" @300,100 {click edit}"
        fun recents(vararg apps: String) = "## App window [com.android.launcher] \"Recents\" (active)\n" +
            apps.mapIndexed { i, a -> "[$i] TextView \"$a\" @540,${300 + i * 400} {click}" }.joinToString("\n")

        val compose = """
## App window [$GM] "Gmail" (active)
[0] TextView "To" @80,445
[1] EditText "kris@example.com" vid="to" @430,445 {click edit}
[2] EditText "Test Maya" hint="Subject" vid="subject" @540,540 {click edit}
[3] EditText "$WORDS" vid="body" @540,1000 {click edit focused}
[4] ImageButton desc="Send" vid="send" @930,150 {click}
""".trimIndent()
        val home = "## App window [com.android.launcher] \"Home\" (active)\n[0] TextView \"Gmail\" @100,100 {click}"
        val inbox = "## App window [$GM] \"Gmail\" (active)\n[0] ImageButton desc=\"Open navigation drawer\" @60,150 {click}\n[1] TextView \"Primary\" @200,300"
        val drawer = """
## App window [$GM] "Gmail" (active)
[0] TextView "Primary" @200,300 {click}
[1] TextView "Important" @200,400 {click}
[2] TextView "Starred" @200,500 {click}
[3] TextView "Drafts" @200,600 {click}
[4] TextView "Sent" @200,700 {click}
""".trimIndent()
        val draftsList = inbox + """

[20] TextView "Draft" @100,300
[21] TextView "Test Maya" @300,300 {click}
[22] TextView "other@example.com" @300,260
[10] TextView "Draft" @100,500
[11] TextView "Test Maya" @300,500 {click}
[12] TextView "kris@example.com" @300,460
""".trimIndent()
        val draftsEmpty = inbox + "\n[9] TextView \"Nothing in Drafts\" @540,900"
        val draftRead = "## App window [$GM] \"Gmail\" (active)\n[0] TextView \"Test Maya\" @300,200\n[1] TextView \"$WORDS\" @300,400\n[5] ImageButton desc=\"Edit\" @900,1800 {click}"

        fun keepEditor(title: String?, body: String) = "## App window [$KP] \"Keep Notes\" (active)\n" +
            (if (title != null) "[0] EditText \"$title\" hint=\"Title\" @540,300 {click edit}\n" else "") +
            "[1] EditText \"$body\" vid=\"com.google.android.keep:id/edit_note_text\" @540,500 {click edit focused}"
        val keepList = "## App window [$KP] \"Keep Notes\" (active)\n[0] TextView \"Search your notes\" @540,150 {click}\n[1] TextView \"Shopping list\" @300,500 {click}"
        val keepListEmpty = "## App window [$KP] \"Keep Notes\" (active)\n[0] TextView \"Search your notes\" @540,150 {click}\n[1] TextView \"Old note\" @300,500 {click}"
        val keepSearchBox = "## App window [$KP] \"Keep Notes\" (active)\n[0] EditText \"Search your notes\" (hint) vid=\"com.google.android.keep:id/search_box\" @540,150 {click edit focused}"
        val keepSearchNone = "## App window [$KP] \"Keep Notes\" (active)\n[0] EditText \"Shopping list\" vid=\"com.google.android.keep:id/search_box\" @540,150 {click edit focused}"

        fun thread(who: String, typed: String?) = "## App window [$MS] \"$who\" (active)\n[0] TextView \"$who\" vid=\"com.google.android.apps.messaging:id/conversation_title\" @300,100\n" +
            (if (typed != null) "[1] EditText \"$typed\" vid=\"com.google.android.apps.messaging:id/compose_message_text\" @300,1400 {click edit focused}"
            else "[1] EditText \"Text message\" (hint) vid=\"com.google.android.apps.messaging:id/compose_message_text\" @300,1400 {click edit}")
        val msgList = "## App window [$MS] \"Messages\" (active)\n[0] ImageButton desc=\"Search\" @900,100 {click}\n" +
            "[1] TextView \"big friend\" vid=\"com.google.android.apps.messaging:id/conversation_name\" @300,500 {click}\n[2] Button \"Start chat\" vid=\"com.google.android.apps.messaging:id/start_chat_fab\" @800,2000 {click}"

        fun s(t: String): LiteScreen = LiteScreen.parse(t)
    }

    /** A pretend phone for the runner: screens change by taps, Back, Recents, opening an app or a link. */
    private class Phone(var screen: String) : Returner.Hands {
        val log = mutableListOf<String>()
        var onOpen: (String) -> String = { screen }
        var onLink: ((String) -> String?)? = null
        val taps = mutableMapOf<Pair<String, Int>, String>()
        val backs = mutableMapOf<String, String>()
        var recentsScreen: String? = null
        var onType: ((String) -> String)? = null
        var picture: Boolean? = null
        override fun look(): LiteScreen = LiteScreen.parse(screen)
        override fun openApp(pkg: String, app: String): Boolean {
            log += "open $app"; screen = onOpen(app); return true
        }
        override fun openLink(uri: String): Boolean {
            log += "link $uri"; val n = onLink?.invoke(uri) ?: return false; screen = n; return true
        }
        override fun tap(item: LiteScreen.Item): Boolean {
            log += "tap ${item.id}"; screen = taps[screen to item.id] ?: screen; return true
        }
        override fun type(item: LiteScreen.Item, text: String): Boolean {
            log += "type $text"; onType?.let { screen = it(text) }; return true
        }
        override fun press(button: String) {
            log += "press $button"
            screen = if (button == "recents") recentsScreen ?: screen else backs[screen] ?: screen
        }
        override fun pause(ms: Long) {}
        override fun stopped(): Boolean = false
        override fun pictureShows(what: String): Boolean? {
            log += "picture"; return picture
        }
    }

    private val waChat = chat("big friend", "hello there")
    private fun waMark(kept: Kept = Kept.BY_APP, number: String? = null) =
        Recipes.WHATSAPP_RECIPE.bookmark(s(waChat), TaskSteps.WHATSAPP, 1L).let { it.copy(kept = kept, key = it.key.copy(number = number)) }
    private val mailMark = Bookmark(GM, "Gmail", ScreenKind.MAIL, MailTask.K_SEND, FindKey(subject = "Test Maya", recipient = "kris@example.com"), WORDS, 1L, Kept.YES)

    // ------------------------------------------------------------------ 1. bookmark and keep before leaving

    @Test
    fun r33_1_bookmark_readsTheUnfinishedPart_ineachRecipe() {
        val wa = Recipes.WHATSAPP_RECIPE
        assertTrue(wa.unfinished(s(waChat)))
        assertFalse(wa.unfinished(s(chat("big friend", null)))) // (only the box's hint: nothing typed)
        assertFalse(wa.unfinished(s(chatList)))
        val b = waMark()
        assertEquals("big friend", b.key.contact)
        assertEquals("hello there", b.words)
        assertEquals(ScreenKind.CHAT, b.screen)
        assertEquals("the chat with big friend in WhatsApp", b.said())

        val g = Recipes.GMAIL_RECIPE.bookmark(s(compose), MailTask.K_SEND, 1L)
        assertEquals(FindKey(subject = "Test Maya", recipient = "kris@example.com"), g.key)
        assertEquals(WORDS, g.words)
        assertTrue(Recipes.GMAIL_RECIPE.unfinished(s(compose)))

        val k = Recipes.KEEP_RECIPE.bookmark(s(keepEditor("Shopping list", "milk eggs")), TaskSteps.NOTE, 1L)
        assertEquals("Shopping list", k.key.title)
        assertEquals("milk eggs", k.words)
        assertFalse(Recipes.KEEP_RECIPE.unfinished(s(keepList)))
        // (a note with no title is found by the start of its words)
        assertEquals("milk eggs", Recipes.KEEP_RECIPE.bookmark(s(keepEditor(null, "milk eggs")), "", 1L).key.subject)

        val m = Recipes.MESSAGES_RECIPE.bookmark(s(thread("big friend", "on my way")), TaskSteps.SMS, 1L)
        assertEquals("big friend", m.key.contact)
        assertTrue(Recipes.MESSAGES_RECIPE.unfinished(s(thread("big friend", "on my way"))))
        assertFalse(Recipes.MESSAGES_RECIPE.unfinished(s(thread("big friend", null))))
    }

    @Test
    fun r33_1_keep_gmailBackKeepsTheDraft_keepBackSavesTheNote_chatsKeepThemselves() {
        val p = Phone(compose)
        p.backs[compose] = "$home\n[9] TextView \"Draft saved\" @540,2000"
        assertEquals(Kept.YES, Returner(p).keep(Recipes.GMAIL_RECIPE, mailMark))
        assertEquals(listOf("press back"), p.log)

        val k = Phone(keepEditor("Shopping list", "milk eggs"))
        k.backs[k.screen] = keepList
        val kb = Recipes.KEEP_RECIPE.bookmark(k.look(), TaskSteps.NOTE, 1L)
        assertEquals(Kept.YES, Returner(k).keep(Recipes.KEEP_RECIPE, kb)) // (the note shows in Keep's list)

        val stuck = Phone(keepEditor("Shopping list", "milk eggs")) // (Back doesn't close it)
        assertEquals(Kept.NO, Returner(stuck).keep(Recipes.KEEP_RECIPE, kb))
        assertEquals(2, stuck.log.count { it == "press back" })

        val w = Phone(waChat)
        assertEquals(Kept.BY_APP, Returner(w).keep(Recipes.WHATSAPP_RECIPE, waMark()))
        assertTrue(w.log.isEmpty()) // (nothing pressed)
        assertEquals(Kept.UNKNOWN, Returner(w).keep(null, waMark())) // (an app with no recipe: nothing pressed)
        assertTrue(w.log.isEmpty())
    }

    // ------------------------------------------------------------------ 2. back in order of reliability

    @Test
    fun r33_2_ladder_linkThenSavedPlaceThenRecents_gmailOnlyDrafts_unknownOnlyRecents() {
        assertEquals(listOf(Returner.Rung.SAVED_PLACE), Returner.ladder(Recipes.GMAIL_RECIPE, mailMark))
        assertEquals(listOf(Returner.Rung.SAVED_PLACE, Returner.Rung.RECENTS), Returner.ladder(Recipes.WHATSAPP_RECIPE, waMark()))
        assertEquals(listOf(Returner.Rung.LINK, Returner.Rung.SAVED_PLACE, Returner.Rung.RECENTS),
            Returner.ladder(Recipes.WHATSAPP_RECIPE, waMark(number = "98765 43210")))
        assertEquals("whatsapp://send?phone=9876543210", Recipes.WHATSAPP_RECIPE.deepLink(waMark(number = "98765 43210")))
        assertNull(Recipes.KEEP_RECIPE.deepLink(waMark())) // (Keep has no link to one note)
        assertNull(Recipes.GMAIL_RECIPE.deepLink(mailMark)) // (Gmail has no link to one draft)
        val other = Bookmark("com.example.shop", "Example", ScreenKind.OTHER, "", FindKey(title = "Order 42"), null, 1L)
        assertEquals(listOf(Returner.Rung.RECENTS), Returner.ladder(null, other))
    }

    @Test
    fun r33_2b_gmail_isR32sDraftsPath_menuDraftsRowPencil_neverRecents() {
        val p = Phone(home)
        p.onOpen = { inbox }
        p.taps[inbox to 0] = drawer
        p.taps[drawer to 3] = draftsList
        p.taps[draftsList to 11] = draftRead
        p.taps[draftsList to 21] = compose.replace("kris@example.com", "other@example.com")
        p.taps[draftRead to 5] = compose
        val r = Returner(p).comeBack(Recipes.GMAIL_RECIPE, mailMark, settled = false)
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), r)
        // (the draft with this recipient, not the other one with the same subject)
        assertEquals(listOf("open Gmail", "tap 0", "tap 3", "tap 11", "tap 5"), p.log)
    }

    @Test
    fun r33_2d_gmail_draftNotFound_stopsPlainly_neverASecondMail_neverRecents() {
        val p = Phone(home)
        p.onOpen = { inbox }
        p.taps[inbox to 0] = drawer
        p.taps[drawer to 3] = draftsEmpty
        val r = Returner(p).comeBack(Recipes.GMAIL_RECIPE, mailMark, settled = false)
        assertTrue(r.toString(), r is Returner.Result.Lost)
        val w = (r as Returner.Result.Lost).words
        assertTrue(w, w.contains("Gmail's Drafts") && w.contains("never writes a second copy"))
        assertFalse(p.log.toString(), p.log.contains("press recents"))
        assertFalse(Returner.safeRedo(Recipes.GMAIL_RECIPE, mailMark.copy(kept = Kept.UNKNOWN), false, true, false))
    }

    @Test
    fun r33_2b_whatsapp_backByTheChatList_orStraightWhenItOpensOnTheChat() {
        val p = Phone(amazon)
        p.onOpen = { chatList }
        p.taps[chatList to 2] = waChat
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), Returner(p).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false))
        assertEquals(listOf("open WhatsApp", "tap 2"), p.log)

        val q = Phone(amazon)
        q.onOpen = { waChat }
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), Returner(q).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false))
        assertEquals(listOf("open WhatsApp"), q.log)

        // (another chat open: Back to the list first, then the row)
        val o = Phone(amazon)
        o.onOpen = { chat("Amma", null) }
        o.backs[chat("Amma", null)] = chatList
        o.taps[chatList to 2] = waChat
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), Returner(o).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false))
        assertEquals(listOf("open WhatsApp", "back", "tap 2"), o.log.map { if (it == "press back") "back" else it })
    }

    @Test
    fun r33_2a_whatsapp_directLinkFirst_whenTheNumberIsKnown() {
        val p = Phone(amazon)
        p.onLink = { waChat }
        val r = Returner(p).comeBack(Recipes.WHATSAPP_RECIPE, waMark(number = "98765 43210"), false)
        assertEquals(Returner.Result.Back(Returner.Rung.LINK, true), r)
        assertEquals(listOf("link whatsapp://send?phone=9876543210"), p.log)
    }

    @Test
    fun r33_2c_whatsapp_searchThenRecents_whenTheListDoesntShowIt() {
        val p = Phone(amazon)
        p.onOpen = { chatListNoRow }
        p.taps[chatListNoRow to 1] = waSearch
        p.onType = { waSearchNone }
        p.recentsScreen = recents("Amazon", "WhatsApp")
        p.taps[p.recentsScreen!! to 1] = waChat
        val r = Returner(p).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false)
        assertEquals(Returner.Result.Back(Returner.Rung.RECENTS, true), r)
        assertEquals(listOf("open WhatsApp", "tap 1", "type big friend", "press recents", "tap 1"), p.log)
    }

    @Test
    fun r33_2_whatsapp_wordsGone_backButNotIntact_andRedoOnlyWhenNotSent() {
        val p = Phone(amazon)
        p.onOpen = { chat("big friend", null) }
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, false), Returner(p).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false))
        // chat not found anywhere: the words may be typed again (nothing was sent); never once the checklist settled it
        val lost = Phone(amazon)
        lost.onOpen = { chatListNoRow }
        lost.recentsScreen = recents("Amazon")
        assertTrue(Returner(lost).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), false) is Returner.Result.Redo)
        val lost2 = Phone(amazon)
        lost2.onOpen = { chatListNoRow }
        lost2.recentsScreen = recents("Amazon")
        assertTrue(Returner(lost2).comeBack(Recipes.WHATSAPP_RECIPE, waMark(), settled = true) is Returner.Result.Lost)
    }

    @Test
    fun r33_2_keep_backByItsListAndTitle_redoOnlyWhenNoCopyExists() {
        val kb = Recipes.KEEP_RECIPE.bookmark(s(keepEditor("Shopping list", "milk eggs")), TaskSteps.NOTE, 1L)
        val p = Phone(amazon)
        p.onOpen = { keepList }
        p.taps[keepList to 1] = keepEditor("Shopping list", "milk eggs")
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), Returner(p).comeBack(Recipes.KEEP_RECIPE, kb.copy(kept = Kept.YES), false))
        assertEquals(listOf("open Google Keep", "tap 1"), p.log)

        // not in the list, nor by Keep's search, nor in Recents: a copy can't exist (Maya never saw it kept): redo is safe
        fun missing(): Phone = Phone(amazon).apply {
            onOpen = { keepListEmpty }
            taps[keepListEmpty to 0] = keepSearchBox
            onType = { keepSearchNone }
            recentsScreen = recents("Chrome")
        }
        val m = missing()
        assertTrue(Returner(m).comeBack(Recipes.KEEP_RECIPE, kb.copy(kept = Kept.UNKNOWN), false) is Returner.Result.Redo)
        assertTrue(m.log.toString(), m.log.containsAll(listOf("tap 0", "type Shopping list", "press recents")))
        // seen kept earlier but not found now: a copy exists somewhere: never a second note
        assertTrue(Returner(missing()).comeBack(Recipes.KEEP_RECIPE, kb.copy(kept = Kept.YES), false) is Returner.Result.Lost)
        // found but the wrong note opened: never redo (a copy exists)
        assertFalse(Returner.safeRedo(Recipes.KEEP_RECIPE, kb, false, searched = true, found = true))
        assertFalse(Returner.safeRedo(Recipes.KEEP_RECIPE, kb, false, searched = false, found = false))
    }

    @Test
    fun r33_2_messages_backByTheConversationList() {
        val mb = Recipes.MESSAGES_RECIPE.bookmark(s(thread("big friend", "on my way")), TaskSteps.SMS, 1L)
        val p = Phone(amazon)
        p.onOpen = { msgList }
        p.taps[msgList to 1] = thread("big friend", "on my way")
        assertEquals(Returner.Result.Back(Returner.Rung.SAVED_PLACE, true), Returner(p).comeBack(Recipes.MESSAGES_RECIPE, mb, false))
        assertEquals("smsto:919876543210", Recipes.MESSAGES_RECIPE.deepLink(mb.copy(key = mb.key.copy(number = "+91 98765 43210"))))
    }

    @Test
    fun r33_2c_unknownApp_recentsThenItsWordsOnTheScreen_neverRedone() {
        val b = Bookmark("com.example.shop", "Example", ScreenKind.OTHER, "", FindKey(title = "Order 42"), null, 1L)
        val p = Phone(amazon)
        p.recentsScreen = recents("Amazon", "Example")
        p.taps[p.recentsScreen!! to 1] = "## App window [com.example.shop] \"Example\" (active)\n[0] TextView \"Order 42\" @300,300"
        assertEquals(Returner.Result.Back(Returner.Rung.RECENTS, true), Returner(p).comeBack(null, b, false))
        val q = Phone(amazon)
        q.recentsScreen = recents("Amazon")
        assertTrue(Returner(q).comeBack(null, b, false) is Returner.Result.Lost)
    }

    // ------------------------------------------------------------------ 3. the screen check on arrival

    @Test
    fun r33_3_arrival_wordsFirst_otherItemIsNotArrived() {
        val b = waMark()
        assertEquals(Arrival(Seen.MATCH, true), Recipes.WHATSAPP_RECIPE.arrive(s(waChat), b))
        assertEquals(Seen.OTHER, Recipes.WHATSAPP_RECIPE.arrive(s(chat("Amma", "hello there")), b).seen)
        assertEquals(Seen.OTHER, Recipes.WHATSAPP_RECIPE.arrive(s(chatList), b).seen)
        assertEquals(Seen.OTHER, Recipes.GMAIL_RECIPE.arrive(s(compose.replace("Test Maya", "Other subject")), mailMark).seen)
        assertEquals(Arrival(Seen.MATCH, true), Recipes.GMAIL_RECIPE.arrive(s(compose), mailMark))
        val kb = Recipes.KEEP_RECIPE.bookmark(s(keepEditor("Shopping list", "milk eggs")), TaskSteps.NOTE, 1L)
        assertEquals(Seen.OTHER, Recipes.KEEP_RECIPE.arrive(s(keepEditor("Old note", "x")), kb).seen)
    }

    @Test
    fun r33_3_arrival_pictureCheck_onlyWhenTheWordsCantTell() {
        val kb = Recipes.KEEP_RECIPE.bookmark(s(keepEditor("Shopping list", "milk eggs")), TaskSteps.NOTE, 1L)
        val noTitle = s(keepEditor(null, "milk eggs")) // (the title box isn't readable)
        assertEquals(Seen.UNSURE, Recipes.KEEP_RECIPE.arrive(noTitle, kb).seen)
        val p = Phone(amazon)
        p.picture = true
        assertEquals(Seen.MATCH, Returner(p).see(Recipes.KEEP_RECIPE, kb, noTitle).seen)
        p.picture = false
        assertEquals(Seen.OTHER, Returner(p).see(Recipes.KEEP_RECIPE, kb, noTitle).seen)
        p.picture = null // (no model that reads pictures: not confirmed, never assumed)
        assertEquals(Seen.OTHER, Returner(p).see(Recipes.KEEP_RECIPE, kb, noTitle).seen)
        // (words enough: no picture asked)
        val q = Phone(amazon)
        assertEquals(Seen.MATCH, Returner(q).see(Recipes.KEEP_RECIPE, kb, s(keepEditor("Shopping list", "milk eggs"))).seen)
        assertFalse(q.log.contains("picture"))
    }

    // ------------------------------------------------------------------ 4. the planner's preference

    @Test
    fun r33_4_leaveOrder_isR32sSendFirst_forEveryMailTask() {
        for (t in listOf(R32Test.TASK, R32Test.SHARES_FIRST, PhoneTest21MailTest.TASK)) {
            val steps = LeaveOrder.mailSteps(MailTask.before(t))
            assertEquals(t, MailTask.ownOrder(t), LeaveOrder.order(steps, LeaveOrder.fixed(t)))
            assertEquals(t, MailTask.sendFirst(t), LeaveOrder.finishFirst(steps, LeaveOrder.fixed(t)))
        }
        assertEquals(listOf(MailTask.K_COMPOSE, MailTask.K_REGION, MailTask.K_FULL, MailTask.K_SEND, MailTask.K_WHATSAPP, MailTask.K_KEEP),
            MailTask.ownOrder(R32Test.TASK))
    }

    @Test
    fun r33_4_leaveOrder_general_capturesAndFinishBeforeSharing_unlessTheWordsFixTheOrder() {
        val R = LeaveOrder.Role.WRITE
        val steps = listOf(
            LeaveOrder.Step("note", KP, R),
            LeaveOrder.Step("shot", KP, LeaveOrder.Role.CAPTURE),
            LeaveOrder.Step("wa", WA, LeaveOrder.Role.SHARE),
            LeaveOrder.Step("save", KP, LeaveOrder.Role.COMMIT),
        )
        assertEquals(listOf("note", "shot", "save", "wa"), LeaveOrder.order(steps, fixed = false))
        assertEquals(listOf("note", "shot", "wa", "save"), LeaveOrder.order(steps, fixed = true))
        // a step elsewhere that may bring something back (a price to put in the note): the task's order, bookmark and return
        val lookup = listOf(
            LeaveOrder.Step("note", KP, R),
            LeaveOrder.Step("price", "in.amazon.mShop.android.shopping", LeaveOrder.Role.OTHER),
            LeaveOrder.Step("save", KP, LeaveOrder.Role.COMMIT),
        )
        assertEquals(listOf("note", "price", "save"), LeaveOrder.order(lookup, fixed = false))
        assertTrue(LeaveOrder.fixed("Write the note, share it, then save it, in this order"))
        assertFalse(LeaveOrder.fixed(R32Test.TASK))
        assertTrue(LeaveOrder.fixed(R32Test.SHARES_FIRST))
    }

    // ------------------------------------------------------------------ 5/6. when Maya bookmarks and comes back

    @Test
    fun r33_6_leaveWatch_onlyStepsThatLeaveAnAppWithUnfinishedWork() {
        assertFalse(LeaveWatch.leaves("open_app", "WhatsApp", WA))
        assertTrue(LeaveWatch.leaves("open_app", "Amazon", WA))
        assertFalse(LeaveWatch.leaves("type", null, WA))
        assertFalse(LeaveWatch.leaves("tap", null, WA))
        assertFalse(LeaveWatch.leaves("whatsapp", null, WA)) // (Maya's own WhatsApp send stays in WhatsApp)
        assertTrue(LeaveWatch.leaves("whatsapp", null, KP))
        assertTrue(LeaveWatch.leaves("keep_note", null, WA))
        assertFalse(LeaveWatch.leaves("keep_note", null, KP))
        assertEquals(MS, LeaveWatch.pkgOf("Messages"))
        assertEquals(KP, LeaveWatch.pkgOf("Keep"))
        assertTrue(LeaveWatch.bookmarkFirst("open_app", "Amazon", WA, unfinished = true, gmailOwnedByMailSteps = false))
        assertFalse(LeaveWatch.bookmarkFirst("open_app", "Amazon", WA, unfinished = false, gmailOwnedByMailSteps = false))
        // (a mail Maya opened itself keeps r32's own park-and-return; an app without a recipe is never bookmarked)
        assertFalse(LeaveWatch.bookmarkFirst("open_app", "WhatsApp", GM, unfinished = true, gmailOwnedByMailSteps = true))
        assertTrue(LeaveWatch.bookmarkFirst("open_app", "WhatsApp", GM, unfinished = true, gmailOwnedByMailSteps = false))
        assertFalse(LeaveWatch.bookmarkFirst("open_app", "WhatsApp", "in.amazon.mShop.android.shopping", unfinished = true, gmailOwnedByMailSteps = false))
        val b = waMark()
        assertTrue(LeaveWatch.returnOnOpen("open_app", "WhatsApp", b))
        assertFalse(LeaveWatch.returnOnOpen("open_app", "Amazon", b))
        assertFalse(LeaveWatch.returnOnOpen("open_app", "WhatsApp", null))
        assertTrue(LeaveWatch.dueAfter("keep_note", true, TaskSteps.WHATSAPP, b))
        assertFalse(LeaveWatch.dueAfter("keep_note", false, TaskSteps.WHATSAPP, b))
        assertFalse(LeaveWatch.dueAfter("open_app", true, TaskSteps.WHATSAPP, b))
        assertFalse(LeaveWatch.dueAfter("keep_note", true, TaskSteps.CALL, b))
    }

    @Test
    fun r33_5_recipes_oneEachForGmailWhatsAppKeepMessages_unknownHasNone() {
        assertEquals(Recipes.GMAIL_RECIPE, Recipes.forPkg(GM))
        assertNull(Recipes.forPkg("com.google.android.gms")) // (Play services is no Gmail)
        assertEquals(Recipes.WHATSAPP_RECIPE, Recipes.forPkg("com.whatsapp.w4b"))
        assertEquals(Recipes.KEEP_RECIPE, Recipes.forPkg(KP))
        assertEquals(Recipes.MESSAGES_RECIPE, Recipes.forPkg(MS))
        assertNull(Recipes.forPkg("in.amazon.mShop.android.shopping"))
        assertFalse(Recipes.GMAIL_RECIPE.recents)
        assertFalse(Recipes.GMAIL_RECIPE.redo)
        for (r in Recipes.ALL) assertTrue(r.app, r.labels.isNotEmpty() && r.route.first() == Route.OpenApp)
        assertEquals(GM, Recipes.appOfPart(MailTask.K_SEND))
        assertEquals(KP, Recipes.appOfPart(TaskSteps.NOTE))
        assertNull(Recipes.appOfPart(TaskSteps.CALL))
    }
}
