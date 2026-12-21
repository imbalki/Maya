package app.maya.lite

import app.maya.run.RunStop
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
) {
    private var toolIds = 0
    private var screen: LiteScreen? = null

    /** What one action came to: [failed] it didn't work, [denied] the user said no, [sent] a text went or a call began. */
    data class Outcome(val text: String, val failed: Boolean = false, val denied: Boolean = false, val sent: Boolean = false)

    fun run(task: String, earlier: String, note: String? = null) {
        if (note != null) emit(event("maya_step").put("text", note))
        val steps = mutableListOf<LitePrompt.Step>()
        var misses = 0
        var lastFailed = false
        var lastWhy = ""
        var refused = 0
        var acted = 0
        var sent = false
        try {
            while (steps.size < maxSteps) {
                if (stopped()) return stop()
                val answer = model(LitePrompt.messages(task, earlier, steps, screen?.compact()))
                if (stopped()) return stop()
                val action = LitePrompt.parse(answer)
                if (action == null) {
                    if (++misses >= 3) return fail("The model on this phone didn't give a step Maya could use. Try a bigger model, or ask in fewer words.")
                    steps += LitePrompt.Step(answer.trim().take(200), LitePrompt.NOT_UNDERSTOOD)
                    continue
                }
                misses = 0
                if (action.kind == "done") {
                    val why = when {
                        lastFailed && !admitsFailure(action.answer) -> "failed"
                        wantsSend(task) && !sent && !admitsFailure(action.answer) -> "unsent"
                        else -> null
                    }
                    if (why != null && refused < 1) { // told once; the model may still put it right
                        refused++
                        steps += LitePrompt.Step(compact(action), if (why == "failed")
                            "Not finished: your last step didn't work (${LitePrompt.cut(plain(lastWhy), 120)}). Try another way, or use done and say it didn't work."
                        else "Nothing was sent or called yet. Use send_sms, whatsapp or call, or use done and say why you can't.")
                        continue
                    }
                    return finish(when (why) {
                        "failed" -> "I couldn't finish this. The last step didn't work: " + LitePrompt.cut(plain(lastWhy), 200)
                        "unsent" -> "I couldn't do this: nothing was sent or called."
                        else -> withScreen(action.answer.ifBlank { "Done." }, acted > 0)
                    })
                }
                val out = try {
                    perform(action)
                } catch (e: Exception) {
                    Outcome("ERROR: " + (e.message ?: e.javaClass.simpleName), failed = true)
                }
                // AG-1, phone test 10: Stop during the step (a card that waited, a tap): nothing more after it
                if (stopped()) return stop()
                steps += LitePrompt.Step(compact(action), tidy(out.text))
                if (out.denied) return finish("Stopped: you said no.")
                lastFailed = out.failed
                lastWhy = out.text
                if (out.sent) sent = true
                if (action.kind != "ask_ok") acted++
                // the screen as it is after this step: what the model sees next, and what its numbers mean
                if (action.kind != "ask_ok" && action.kind != "read_screen" && !out.read) look()
            }
            fail("Maya's helper stopped after $maxSteps steps without finishing. Try a shorter task.")
        } catch (e: Exception) {
            // AG-1, phone test 10: Stop closes the model's request, which throws here: that is a stop, not a failure
            if (stopped()) stop() else fail(e.message ?: "The model on this phone stopped answering.")
        }
    }

    /** An outcome whose action read the screen itself at its end (no second read). */
    private val Outcome.read: Boolean get() = text.startsWith(READ_MARK)

    // ------------------------------------------------------------------ actions

    private fun perform(a: LitePrompt.Action): Outcome {
        val x = a.args
        return when (a.kind) {
            "open_app" -> plainStep("open_app", JSONObject().put("app", x.getString("name")))
            "read_screen" -> {
                look()
                Outcome("Read the screen.")
            }
            "tap" -> {
                val s = screen ?: look()
                if (x.has("id")) {
                    val item = s.byId(x.getInt("id"))
                        ?: return Outcome("There's no item ${x.getInt("id")} on the screen now. Use an id or a label from the newest list.", failed = true)
                    tapItem(item)
                } else plainStep("tap", JSONObject().put("x", x.getInt("x")).put("y", x.getInt("y")), { tapFailed(it) })
            }
            "tap_text" -> {
                val s = screen ?: look()
                val label = x.getString("text")
                val item = s.find(label) ?: return Outcome("Nothing labelled \"$label\" on the screen now. Use a label or an id from the newest list.", failed = true)
                tapItem(item)
            }
            "type" -> {
                val args = JSONObject().put("text", x.getString("text")).put("submit", x.optBoolean("submit"))
                // the box the model named, else the screen's text box (the focused one first): small models
                // rarely tap the box before typing
                val box = (if (x.has("id")) screen?.byId(x.getInt("id"))?.takeIf { it.editable } else null) ?: screen?.textBox()
                if (box != null) args.put("element", box.id)
                plainStep("type_text", args)
            }
            "back" -> plainStep("press", JSONObject().put("button", "back"))
            "scroll" -> plainStep("scroll", JSONObject().put("direction", x.getString("direction")))
            "ask_ok" -> {
                val r = use("confirm", JSONObject().put("summary", x.getString("summary")))
                Outcome(r, denied = !r.trim().startsWith("APPROVED", ignoreCase = true))
            }
            "call" -> call(x.getString("contact"))
            "send_sms" -> sendText(x.getString("contact"), x.getString("text"), whatsapp = false)
            "whatsapp" -> sendText(x.getString("contact"), x.getString("text"), whatsapp = true)
            else -> Outcome("Maya doesn't know that step.", failed = true)
        }
    }

    private fun plainStep(name: String, args: JSONObject, failed: (String) -> Boolean = { stepFailed(it) }): Outcome {
        val r = use(name, args)
        return Outcome(r, failed = failed(r), denied = userSaidNo(r))
    }

    /**
     * A tap on one item of the newest read: by its number (the node itself, clicked or tapped by the tool), and when
     * that fails for any reason but the user's no, once more at its centre, as a finger does.
     */
    private fun tapItem(item: LiteScreen.Item): Outcome {
        val r = use("tap", JSONObject().put("element", item.id))
        if (userSaidNo(r)) return Outcome(r, denied = true)
        if (!tapFailed(r)) return Outcome(r)
        if (r.startsWith("BLOCKED")) return Outcome(r, failed = true) // (a card is up, or one of Maya's own screens)
        val r2 = use("tap", JSONObject().put("x", item.x).put("y", item.y))
        return Outcome(r2, failed = tapFailed(r2), denied = userSaidNo(r2))
    }

    /** A call: the user's OK on a card first (every time), then the dialer with the number and its Call button. */
    private fun call(contact: String): Outcome {
        val who = resolve(contact) ?: return notFound(contact)
        val ok = use("confirm", JSONObject().put("summary", "Call ${who.label}"))
        if (!ok.trim().startsWith("APPROVED", ignoreCase = true)) return Outcome(ok, denied = true)
        val opened = use("open_url", JSONObject().put("url", "tel:" + who.number))
        if (stepFailed(opened)) return Outcome("Maya couldn't open the phone app: $opened", failed = true)
        val s = look()
        val btn = s.callButton()
            ?: return Outcome(READ_MARK + "The phone app shows ${who.number}, but Maya couldn't find its call button. Use tap_text with the button's label.", failed = true)
        val t = tapItem(btn)
        if (t.denied || t.failed) return t
        return Outcome("Calling ${who.label}.", sent = true)
    }

    /**
     * A text by SMS or WhatsApp: the conversation opened with the words filled in (Android's smsto: link, WhatsApp's
     * own link), typed into its box where the app didn't fill them, then its Send button tapped through the tap tool,
     * where Guard asks the user (AP-6: Only this time / Always with this contact / Never). Sent only when the box
     * is empty afterwards.
     */
    private fun sendText(contact: String, text: String, whatsapp: Boolean): Outcome {
        val who = resolve(contact) ?: return notFound(contact)
        val url = if (whatsapp) {
            val intl = phone.international(who.number) ?: who.number.takeIf { it.startsWith("+") }
                ?: return Outcome("WhatsApp needs ${who.label}'s number with its country code (like +91…). Give the number that way.", failed = true)
            "whatsapp://send?phone=" + intl.filter { it.isDigit() } + "&text=" + enc(text)
        } else "smsto:" + who.number + "?body=" + enc(text)
        val opened = use("open_url", JSONObject().put("url", url))
        if (stepFailed(opened)) {
            return Outcome(if (whatsapp) "WhatsApp didn't open. Is it installed? ($opened)" else "Messages didn't open: $opened", failed = true)
        }
        var s = look()
        if (whatsapp && s.front?.pkg?.contains("whatsapp") == false && !s.unreadable) {
            return Outcome(READ_MARK + "WhatsApp didn't open its chat (${s.front?.title ?: s.front?.pkg}). Is WhatsApp installed and set up?", failed = true)
        }
        if (!s.boxHolds(text)) {
            val box = s.textBox() ?: return Outcome(READ_MARK + "The chat opened, but Maya found no box to type in.", failed = true)
            val typed = use("type_text", JSONObject().put("element", box.id).put("text", text))
            if (stepFailed(typed)) return Outcome(typed, failed = true, denied = userSaidNo(typed))
            s = look()
        }
        val send = s.sendButton()
            ?: return Outcome(READ_MARK + "The message is typed, but Maya couldn't find the Send button. Use tap_text with its label.", failed = true)
        val t = tapItem(send)
        if (t.denied || t.failed) return t
        s = look()
        return if (s.boxHolds(text)) {
            Outcome(READ_MARK + "Send was tapped, but the message is still in the box: it may not have gone.", failed = true)
        } else Outcome(READ_MARK + "Sent to ${who.label}: \"$text\".", sent = true)
    }

    private data class Who(val name: String?, val number: String) {
        val label: String get() = if (name == null) number else "$name ($number)"
    }

    /** A number as it was given, or the contact's number (its exact name first). Null when none is found. */
    private fun resolve(contact: String): Who? {
        val c = contact.trim()
        if (looksLikeNumber(c)) return Who(null, c.filter { it.isDigit() || it == '+' })
        val found = phone.contacts(c)
        if (found.isEmpty()) return null
        val exact = found.firstOrNull { LiteScreen.norm(it.first) == LiteScreen.norm(c) } ?: found.first()
        return Who(exact.first, exact.second.filter { it.isDigit() || it == '+' })
    }

    private fun notFound(contact: String) = Outcome(
        "Maya couldn't find \"$contact\" in the phone's contacts. Give the phone number, or open the app and do it step by step.",
        failed = true,
    )

    // ------------------------------------------------------------------ reading the screen, calls, events

    /** Reads the screen now (the tool's read: its numbers are the ones a tap uses). */
    private fun look(): LiteScreen {
        val s = LiteScreen.parse(try {
            if (stopped()) "" else tool("read_screen", JSONObject())
        } catch (e: Exception) {
            ""
        })
        screen = s
        return s
    }

    /** A phone tool's step, shown in the chat as the agent's (mcp__phone__…). */
    private fun use(name: String, args: JSONObject): String {
        // AG-1, AP-1, phone test 10: after Stop no phone action runs, and no approval card shows
        if (stopped()) return RunStop.STOPPED
        emit(toolUse(name, args))
        return try {
            tool(name, args)
        } catch (e: Exception) {
            "ERROR: " + (e.message ?: e.javaClass.simpleName)
        }
    }

    /** The answer, with what the app in front shows when the task did something on the phone. */
    private fun withScreen(answer: String, acted: Boolean): String {
        if (!acted) return answer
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
        val text = answer.ifBlank { "Done." }
        emit(event("assistant").put("message", JSONObject().put("content",
            JSONArray().put(JSONObject().put("type", "text").put("text", text)))))
        emit(event("result").put("subtype", "success").put("result", text))
        emit(event("maya_done"))
    }

    private fun fail(why: String) {
        emit(event("maya_error").put("text", why))
        emit(event("maya_done"))
    }

    private var ended = false

    private fun stop() {
        if (ended) return
        ended = true
        emit(event("maya_stopped"))
        emit(event("maya_done"))
    }

    private fun event(type: String) = JSONObject().put("type", type).put("maya_session", session)

    companion object {
        /** How the chat knows a step is the phone's (ChatHub's TOOL_PREFIX). */
        const val TOOL_PREFIX = "mcp__phone__"

        /** (An outcome's text starts with it when its step read the screen at its end: not read twice. Never shown.) */
        private const val READ_MARK = "\u200B"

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
            "Can't", "Cannot", "Phone is locked", "Give ", "That's not", "Several apps match",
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
                        { RunStop.isStopped(session) }, phone = phone).run(task, earlier, note)
                } finally {
                    running.remove(session, Thread.currentThread())
                }
            }, "maya-lite-$session")
            running[session] = thread
            thread.start()
        }
    }
}

/** AG-1, phone test 9: what the light helper needs of the phone besides its tools (contacts, number formats). */
interface LitePhone {
    /** Contacts whose name matches [name], as (name, number); empty when none, or when the user didn't allow it. */
    fun contacts(name: String): List<Pair<String, String>>

    /** The number in international form ("+919876543210"), or null when Maya can't tell its country. */
    fun international(number: String): String?

    companion object {
        @JvmField
        val NONE: LitePhone = object : LitePhone {
            override fun contacts(name: String) = emptyList<Pair<String, String>>()
            override fun international(number: String): String? = number.takeIf { it.startsWith("+") }
        }
    }
}
