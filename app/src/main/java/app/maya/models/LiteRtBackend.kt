package app.maya.models

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * LM-4: a `.litertlm` model (Gemma 4) on Google's LiteRT-LM, CPU backend (the Narzo 20's Mali-G52 isn't a tested GPU
 * for it). It runs inside Maya's own process, so a model too big for the phone gets Maya closed by Android: the RAM
 * tiers (LM-1) keep such models out of the list. Each request is a fresh conversation built from the request's
 * messages (the OpenAI API sends the whole chat each time). Not on the main thread: loading takes seconds.
 */
class LiteRtBackend(modelPath: String, requested: Int = MAX_TOKENS) : ChatBackend, AutoCloseable {
    /**
     * LM-4, phone test 8: the engine's token limit (prompt and answer together), asked as [requested] (8,192);
     * when the engine refuses that, the model's own default is used and this is 0 (unknown).
     */
    var maxTokens: Int = requested
        private set

    private val engine: Engine = try {
        Engine(EngineConfig(modelPath = modelPath, backend = Backend.CPU(), maxNumTokens = requested)).also { it.initialize() }
    } catch (e: Exception) {
        maxTokens = 0
        Engine(EngineConfig(modelPath = modelPath, backend = Backend.CPU())).also { it.initialize() }
    }

    companion object {
        /** LM-4, phone test 8: at least 8,192 tokens, so a phone task's prompt and steps fit. */
        const val MAX_TOKENS = 8192
    }

    override fun complete(messages: List<ChatMessage>, maxTokens: Int?, onText: (String) -> Unit): String {
        val split = splitForConversation(messages)
        val history = split.history.map { if (it.role == "assistant") Message.model(it.content) else Message.user(it.content) }
        val config = if (split.system.isNotEmpty()) {
            ConversationConfig(systemInstruction = Contents.of(split.system), initialMessages = history)
        } else {
            ConversationConfig(initialMessages = history)
        }
        val out = StringBuilder()
        var error: Throwable? = null
        val done = CountDownLatch(1)
        cancelled = false
        engine.createConversation(config).use { conversation ->
            latch = done
            canceller = Runnable { conversation.cancelProcess() }
            conversation.sendMessageAsync(split.last, object : MessageCallback {
                override fun onMessage(message: Message) {
                    val piece = message.toString()
                    out.append(piece)
                    onText(piece)
                }

                override fun onDone() {
                    done.countDown()
                }

                override fun onError(throwable: Throwable) {
                    error = throwable
                    done.countDown()
                }
            })
            try {
                if (!done.await(10, TimeUnit.MINUTES)) conversation.cancelProcess()
                if (cancelled) conversation.cancelProcess() // (Stop: the native side ends before the conversation closes)
            } finally {
                canceller = null
                latch = null
            }
        }
        if (cancelled) throw IllegalStateException("Stopped.")
        error?.let { throw it }
        return out.toString()
    }

    @Volatile
    private var cancelled = false

    @Volatile
    private var canceller: Runnable? = null

    @Volatile
    private var latch: CountDownLatch? = null

    /** AG-1, phone test 10: the user's Stop: the answer being written now ends at once ([complete] throws). */
    override fun cancel() {
        cancelled = true
        try {
            canceller?.run()
        } catch (ignored: Exception) {
        }
        latch?.countDown()
    }

    override fun close() = engine.close()
}

/** LM-4: the request's messages as LiteRT-LM wants them: one system text, earlier turns, and the message to answer. */
data class ConversationSplit(val system: String, val history: List<ChatMessage>, val last: String)

/** LM-4: see [ConversationSplit]. Tool results are passed as user text (tool calls aren't mapped yet). */
fun splitForConversation(messages: List<ChatMessage>): ConversationSplit {
    val system = messages.filter { it.role == "system" || it.role == "developer" }.joinToString("\n\n") { it.content }
    val turns = messages.filter { it.role == "user" || it.role == "assistant" || it.role == "tool" }
        .map { if (it.role == "tool") ChatMessage("user", "Tool result: " + it.content) else it }
    val lastUser = turns.indexOfLast { it.role == "user" }
    if (lastUser < 0) return ConversationSplit(system, emptyList(), turns.lastOrNull()?.content ?: "")
    return ConversationSplit(system, turns.subList(0, lastUser) + turns.subList(lastUser + 1, turns.size), turns[lastUser].content)
}
