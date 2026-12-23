package app.maya.lite.ret

import app.maya.lite.LiteScreen
import app.maya.lite.MailTask
import app.maya.lite.TaskSteps

/**
 * AG-1, r33 item 5: the recipes Maya knows (Gmail, WhatsApp, Google Keep, Google Messages). Each is data plus small
 * screen matchers; any other app has no recipe and falls back to Recents, then the safe-redo rule.
 *
 * Gmail's recipe is r32's Drafts path, unchanged: Back to keep the mail as a draft (a "Save draft?" question's Save,
 * Gmail's "Saved as draft" notice, else the draft in Drafts), back by Gmail > menu > Drafts > the draft by subject and
 * recipient > pencil; never Recents (realme's Recents never reached the mail), never a second mail. Its matchers are
 * MailTask's own (the same functions r32's steps use).
 *
 * Pure, for JVM tests.
 */
object Recipes {
    const val GMAIL = MailTask.GMAIL
    const val WHATSAPP = "com.whatsapp"
    const val WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    const val KEEP = MailTask.KEEP
    const val MESSAGES = "com.google.android.apps.messaging"

    private fun n(x: String?): String = LiteScreen.norm(x.orEmpty())

    /** A box's words, unless it shows only its hint. */
    @JvmStatic
    fun typed(i: LiteScreen.Item?): String? = i?.takeIf { "hint" !in it.flags }?.text?.trim()?.takeIf { it.isNotEmpty() }

    private fun pkgOf(s: LiteScreen, i: LiteScreen.Item): String? = s.windows.getOrNull(i.window)?.pkg ?: s.front?.pkg

    private fun inAny(s: LiteScreen, i: LiteScreen.Item, pkgs: Set<String>): Boolean = pkgOf(s, i) in pkgs

    /** The typed words hold [words] (as a screen read shows a long box: its start). */
    private fun holds(box: String?, words: String?): Boolean {
        if (words.isNullOrBlank()) return true
        val want = n(LiteScreen.probe(words)).take(60)
        return want.isEmpty() || n(box).contains(want)
    }

    private fun digits(s: String?): String? = s?.filter { it.isDigit() }?.takeIf { it.length >= 7 }

    private val SEARCH = setOf("search", "search…", "search...", "search conversations", "search chats")

    // ------------------------------------------------------------------ Gmail (r32's Drafts path)

    val GMAIL_RECIPE = Recipe(
        pkg = GMAIL,
        app = "Gmail",
        kind = ScreenKind.MAIL,
        keep = Keep.Back(
            backs = 2,
            save = { MailTask.saveDraftButton(it) },
            notice = { MailTask.draftSavedNotice(it) },
            stillOpen = { s, b -> MailTask.ourMailOpen(s, b.key.subject) },
        ),
        route = listOf(
            Route.OpenApp,
            Route.Tap("Gmail's menu", { s, _ -> MailTask.drawerButton(s) }),
            Route.Tap("Drafts", { s, _ -> MailTask.draftsItem(s) }),
            Route.Row(),
            Route.Tap("the draft's pencil", { s, _ -> MailTask.draftEditButton(s) }, optional = true),
        ),
        labels = listOf(
            "Saved as draft / Draft saved (Gmail's notice after Back)", "Save (a \"Save draft?\" question)",
            "Open navigation drawer (Gmail's menu)", "Drafts (Gmail's menu)", "the draft's row: subject and recipient",
            "Edit (the draft's pencil)", "Subject box (id subject)", "the words box (id body)", "Send",
        ),
        recents = false,
        redo = false,
        unfinished = { MailTask.composeOpen(it) },
        keyOf = { s ->
            FindKey(
                subject = typed(MailTask.subjectBox(s)),
                recipient = MailTask.recipients(s.items.filter { pkgOf(s, it) == GMAIL }.flatMap { listOf(it.text, it.desc) }).firstOrNull(),
            )
        },
        wordsOf = { typed(MailTask.bodyBox(it)) },
        arrive = { s, b ->
            if (!MailTask.composeOpen(s)) Arrival.OTHER
            else {
                val f = MailTask.fields(s, b.key.recipient, b.key.subject, b.words)
                if (!f.to || !f.subject) Arrival.OTHER else Arrival(Seen.MATCH, intact = f.body)
            }
        },
        row = { s, b -> MailTask.draftRow(s, b.key.subject, b.words, b.key.recipient) },
        keptCheck = { s, b -> MailTask.draftRow(s, b.key.subject, b.words, b.key.recipient) != null },
    )

    // ------------------------------------------------------------------ WhatsApp

    private val WA = setOf(WHATSAPP, WHATSAPP_BUSINESS)

    /** WhatsApp's message box in a chat (id "entry"), or null. */
    @JvmStatic
    fun waEntry(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull { it.editable && inAny(s, it, WA) && (it.vid == "entry" || it.vid.endsWith(":id/entry")) }

    /** Who the open WhatsApp chat is with (its contact name in the bar, else the window's title), or null. */
    @JvmStatic
    fun waChatTitle(s: LiteScreen): String? {
        s.items.firstOrNull { inAny(s, it, WA) && it.vid.endsWith("conversation_contact_name") && it.text.isNotBlank() }?.let { return it.text.trim() }
        val t = s.front?.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return t.takeIf { n(it) != "whatsapp" && n(it) != "whatsapp business" }
    }

    /** WhatsApp's list of chats is in front (no message box; a chat row or the Chats tab shows). */
    @JvmStatic
    fun waList(s: LiteScreen): Boolean = s.front?.pkg in WA && waEntry(s) == null &&
        s.items.any { inAny(s, it, WA) && (it.vid.endsWith("conversations_row_contact_name") || n(it.text) == "chats" || n(it.desc) == "chats") }

    val WHATSAPP_RECIPE = Recipe(
        pkg = WHATSAPP,
        also = listOf(WHATSAPP_BUSINESS),
        app = "WhatsApp",
        kind = ScreenKind.CHAT,
        keep = Keep.ByApp,
        route = listOf(
            Route.OpenApp,
            Route.BackUntil("WhatsApp's chat list", 3) { waList(it) },
            Route.Row(
                search = { s -> s.items.firstOrNull { !it.editable && inAny(s, it, WA) && (n(it.desc) in SEARCH || n(it.text) in SEARCH || it.vid.endsWith("menuitem_search")) } },
                box = { s -> s.items.firstOrNull { it.editable && inAny(s, it, WA) && (it.vid.endsWith("search_src_text") || n(it.hint).startsWith("search")) } },
            ),
        ),
        labels = listOf(
            "the message box (id entry)", "the contact's name in the chat's bar (id conversation_contact_name or the window title)",
            "Chats (the chat list) and its rows (id conversations_row_contact_name)", "Search (the chat list's search)",
            "the typed words still in the box after coming back",
        ),
        deepLink = { b -> digits(b.key.number)?.let { "whatsapp://send?phone=$it" } },
        unfinished = { s -> s.front?.pkg in WA && typed(waEntry(s)) != null },
        keyOf = { s -> FindKey(contact = waChatTitle(s)) },
        wordsOf = { typed(waEntry(it)) },
        arrive = { s, b ->
            val box = waEntry(s)
            val title = waChatTitle(s)
            val want = n(b.key.contact)
            when {
                s.front?.pkg !in WA || box == null -> Arrival.OTHER
                title == null || want.isEmpty() -> Arrival.UNSURE.copy(intact = holds(typed(box), b.words))
                n(title) == want || n(title).startsWith(want) -> Arrival(Seen.MATCH, holds(typed(box), b.words))
                else -> Arrival.OTHER
            }
        },
        row = { s, b -> nameRow(s, WA, b.key.contact, "contact_name", noEditor = waEntry(s) == null) },
    )

    /** The row on an app's list whose words are [name] (exactly first, then starting with it), never a box. */
    private fun nameRow(s: LiteScreen, pkgs: Set<String>, name: String?, vidHint: String, noEditor: Boolean): LiteScreen.Item? {
        val want = n(name)
        if (!noEditor || want.length < 2) return null
        val rows = s.items.filter { !it.editable && inAny(s, it, pkgs) && it.window >= 0 }
        val exact = rows.filter { n(it.text) == want || n(it.desc) == want }
        val start = rows.filter { n(it.text).startsWith(want) }
        return (exact.ifEmpty { start }).sortedWith(compareByDescending<LiteScreen.Item> { it.vid.contains(vidHint) }
            .thenByDescending { it.clickable }).firstOrNull()
    }

    // ------------------------------------------------------------------ Google Keep

    private val KEEPS = setOf(KEEP)

    val KEEP_RECIPE = Recipe(
        pkg = KEEP,
        app = "Google Keep",
        kind = ScreenKind.NOTE,
        keep = Keep.Back(
            backs = 2,
            save = { MailTask.keepSaveButton(it) },
            notice = { false },
            stillOpen = { s, _ -> MailTask.keepEditor(s) },
        ),
        route = listOf(
            Route.OpenApp,
            Route.BackUntil("Keep's list of notes", 2) { it.front?.pkg == KEEP && !MailTask.keepEditor(it) },
            Route.Row(
                search = { s -> s.items.firstOrNull { !it.editable && inAny(s, it, KEEPS) && (MailTask.keepSearch(it) || n(it.text).startsWith("search your notes")) } },
                box = { s -> s.items.firstOrNull { it.editable && inAny(s, it, KEEPS) && MailTask.keepSearch(it) } },
            ),
        ),
        labels = listOf(
            "the title box (hint Title)", "the note box (id edit_note_text, hint Note)", "Search your notes (Keep's list)",
            "the note's card in the list, by its title",
        ),
        unfinished = { s -> MailTask.keepEditor(s) && (typed(MailTask.keepTitleBox(s)) != null || typed(MailTask.keepBodyBox(s)) != null) },
        keyOf = { s ->
            val title = typed(MailTask.keepTitleBox(s))
            FindKey(title = title, subject = if (title == null) typed(MailTask.keepBodyBox(s))?.let { LiteScreen.probe(it).take(40) } else null)
        },
        wordsOf = { typed(MailTask.keepBodyBox(it)) },
        arrive = { s, b ->
            if (!MailTask.keepEditor(s)) Arrival.OTHER
            else {
                val body = typed(MailTask.keepBodyBox(s))
                val title = b.key.title
                if (title != null) {
                    val tb = MailTask.keepTitleBox(s)
                    when {
                        tb == null -> Arrival.UNSURE.copy(intact = holds(body, b.words))
                        n(typed(tb)) == n(title) -> Arrival(Seen.MATCH, holds(body, b.words))
                        else -> Arrival.OTHER
                    }
                } else if (holds(body, b.key.subject)) Arrival(Seen.MATCH, holds(body, b.words)) else Arrival.OTHER
            }
        },
        row = { s, b -> keepRow(s, b) },
        keptCheck = { s, b -> keepRow(s, b) != null },
    )

    /** The note's card on Keep's list: its title (else the start of its words), never the search box; null in the editor. */
    private fun keepRow(s: LiteScreen, b: Bookmark): LiteScreen.Item? {
        if (MailTask.keepEditor(s)) return null
        val rows = s.items.filter { !it.editable && inAny(s, it, KEEPS) && !MailTask.keepSearch(it) && !n(it.text).startsWith("search your notes") }
        val t = b.key.title
        val k = n(b.key.subject).take(30)
        val hit = when {
            t != null -> rows.filter { n(it.text) == n(t) }
            k.length >= 3 -> rows.filter { n(it.text).contains(k) }
            else -> emptyList()
        }
        return hit.sortedByDescending { it.clickable }.firstOrNull()
    }

    // ------------------------------------------------------------------ Google Messages

    private val MSGS = setOf(MESSAGES)

    /** Messages' message box in a conversation (id compose_message_text), or null. */
    @JvmStatic
    fun msgBox(s: LiteScreen): LiteScreen.Item? = s.items.firstOrNull { it.editable && inAny(s, it, MSGS) && it.vid.endsWith("compose_message_text") }

    /** Who the open conversation is with (its title in the bar, else the window's title), or null. */
    @JvmStatic
    fun msgTitle(s: LiteScreen): String? {
        s.items.firstOrNull { inAny(s, it, MSGS) && it.vid.endsWith("conversation_title") && it.text.isNotBlank() }?.let { return it.text.trim() }
        val t = s.front?.title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return t.takeIf { n(it) != "messages" }
    }

    val MESSAGES_RECIPE = Recipe(
        pkg = MESSAGES,
        app = "Messages",
        kind = ScreenKind.THREAD,
        keep = Keep.ByApp,
        route = listOf(
            Route.OpenApp,
            Route.BackUntil("Messages' list of conversations", 3) { s ->
                s.front?.pkg == MESSAGES && msgBox(s) == null &&
                    s.items.any { inAny(s, it, MSGS) && (it.vid.endsWith("start_chat_fab") || n(it.text) == "start chat" || n(it.desc) == "start chat") }
            },
            Route.Row(
                search = { s -> s.items.firstOrNull { !it.editable && inAny(s, it, MSGS) && (n(it.desc) in SEARCH || it.vid.endsWith("action_zero_state_search")) } },
                box = { s -> s.items.firstOrNull { it.editable && inAny(s, it, MSGS) && msgBox(s) !== it } },
            ),
        ),
        labels = listOf(
            "the message box (id compose_message_text)", "the conversation's title (id conversation_title or the window title)",
            "Start chat (the list of conversations)", "Search (the list's search)", "the conversation's row by contact name",
        ),
        deepLink = { b -> digits(b.key.number)?.let { "smsto:$it" } },
        unfinished = { s -> s.front?.pkg == MESSAGES && typed(msgBox(s)) != null },
        keyOf = { s -> FindKey(contact = msgTitle(s)) },
        wordsOf = { typed(msgBox(it)) },
        arrive = { s, b ->
            val box = msgBox(s)
            val title = msgTitle(s)
            val want = n(b.key.contact)
            when {
                s.front?.pkg != MESSAGES || box == null -> Arrival.OTHER
                title == null || want.isEmpty() -> Arrival.UNSURE.copy(intact = holds(typed(box), b.words))
                n(title) == want || n(title).startsWith(want) -> Arrival(Seen.MATCH, holds(typed(box), b.words))
                else -> Arrival.OTHER
            }
        },
        row = { s, b -> nameRow(s, MSGS, b.key.contact, "conversation_name", noEditor = msgBox(s) == null) },
    )

    // ------------------------------------------------------------------

    val ALL: List<Recipe> = listOf(GMAIL_RECIPE, WHATSAPP_RECIPE, KEEP_RECIPE, MESSAGES_RECIPE)

    /** The recipe for the app [pkg], or null (an app Maya has no recipe for). */
    @JvmStatic
    fun forPkg(pkg: String?): Recipe? = ALL.firstOrNull { it.owns(pkg) }

    /** The app a checklist part is done in (a mail's parts in Gmail, a WhatsApp message, a note, an SMS), or null. */
    @JvmStatic
    fun appOfPart(key: String?): String? = when {
        key == null -> null
        key == MailTask.K_COMPOSE || key == MailTask.K_SEND || key == MailTask.K_REGION || key == MailTask.K_FULL -> GMAIL
        key == TaskSteps.WHATSAPP || key == app.maya.lite.TaskSplit.WA_TYPED -> WHATSAPP
        key == TaskSteps.NOTE || key.startsWith("keep:") -> KEEP
        key == TaskSteps.SMS -> MESSAGES
        else -> null
    }

    /** Are [a] and [b] the same app (WhatsApp and WhatsApp Business count apart)? */
    @JvmStatic
    fun sameApp(a: String?, b: String?): Boolean = a != null && b != null && a == b
}
