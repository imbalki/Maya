package app.maya.lite

import org.json.JSONArray
import org.json.JSONObject

/**
 * AG-1, LM-3, phone test 8: Maya's own light helper for a small model on this phone. It asks the model for one
 * step at a time ([LitePrompt]), runs it with Maya's phone tools (the same ones agents call, so Guard's approval
 * cards still come for a send, a call or a payment), and tells the chat what happens in the events a run of
 * maya-run sends (assistant text and tool steps, result, maya_done), so the chat shows it as any agent's run.
 *
 * Everything that touches Android comes in from outside ([model], [tool], [emit], [stopped]), so the loop runs in
 * JVM tests.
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
) {
    private var toolIds = 0

    fun run(task: String, earlier: String, note: String? = null) {
        if (note != null) emit(event("maya_step").put("text", note))
        val steps = mutableListOf<LitePrompt.Step>()
        var misses = 0
        try {
            while (steps.size < maxSteps) {
                if (stopped()) return stop()
                val answer = model(LitePrompt.messages(task, earlier, steps))
                if (stopped()) return stop()
                val action = LitePrompt.parse(answer)
                if (action == null) {
                    if (++misses >= 3) return fail("The model on this phone didn't give a step Maya could use. Try a bigger model, or ask in fewer words.")
                    steps += LitePrompt.Step(answer.trim().take(200), LitePrompt.NOT_UNDERSTOOD)
                    continue
                }
                misses = 0
                if (action.tool == "done") return finish(action.answer)
                emit(toolUse(action))
                val said = try {
                    tool(action.mayaTool!!, action.args)
                } catch (e: Exception) {
                    "ERROR: " + (e.message ?: e.javaClass.simpleName)
                }
                steps += LitePrompt.Step(compact(action), said)
                // the user said no on an approval card: the task ends here, as the prompt tells the model
                if (action.tool == "ask_ok" && said.trim().startsWith("DENIED", ignoreCase = true)) {
                    return finish("Stopped: you said no.")
                }
            }
            fail("Maya's helper stopped after $maxSteps steps without finishing. Try a shorter task.")
        } catch (e: Exception) {
            fail(e.message ?: "The model on this phone stopped answering.")
        }
    }

    private fun compact(a: LitePrompt.Action): String {
        val o = JSONObject().put("tool", a.tool)
        for (k in a.args.keys()) if (!(a.tool == "back" && k == "button")) o.put(k, a.args.get(k))
        return o.toString()
    }

    private fun toolUse(a: LitePrompt.Action): JSONObject {
        val use = JSONObject().put("type", "tool_use").put("id", "lite_" + (++toolIds))
            .put("name", TOOL_PREFIX + a.mayaTool).put("input", a.args)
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

    private fun stop() {
        emit(event("maya_stopped"))
        emit(event("maya_done"))
    }

    private fun event(type: String) = JSONObject().put("type", type).put("maya_session", session)

    companion object {
        /** How the chat knows a step is the phone's (ChatHub's TOOL_PREFIX). */
        const val TOOL_PREFIX = "mcp__phone__"

        /** Chats whose helper runs now, and those the user stopped. */
        private val running = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        private val stops = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        /** Is Maya's own helper at work in this chat? */
        @JvmStatic
        fun isRunning(session: String): Boolean = session in running

        /** Stop: the helper ends after the step it's on. False when it wasn't at work in this chat. */
        @JvmStatic
        fun stopRun(session: String): Boolean {
            if (session !in running) return false
            stops += session
            return true
        }

        /**
         * Starts the helper for [session] on a thread of its own (for ChatHub, in Java). [note] is said first in the
         * chat when not null. The model is the one in Maya's built-in server ([LiteModel]).
         */
        @JvmStatic
        fun start(
            session: String, task: String, earlier: String, note: String?,
            emit: java.util.function.Consumer<JSONObject>,
            tool: java.util.function.BiFunction<String, JSONObject, String>,
        ) {
            stops -= session
            running += session
            Thread({
                try {
                    LiteAgent(session, { LiteModel.ask(it) }, { n, a -> tool.apply(n, a) }, { emit.accept(it) },
                        { session in stops }).run(task, earlier, note)
                } finally {
                    running -= session
                    stops -= session
                }
            }, "maya-lite-$session").start()
        }
    }
}
