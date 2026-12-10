package com.kabir.core

import kotlinx.serialization.json.*

/** Calls the backend; returns the assistant content blocks. Throws on failure. */
fun interface AiClient {
    suspend fun chat(messages: JsonArray, memories: List<String>): JsonArray
}

/** notice=true means this is a status message, not an answer from the AI or a phone action. */
data class Turn(val reply: String, val offline: Boolean = false, val notice: Boolean = false)

/**
 * Runs one user request: AI -> validated tool calls -> real results -> AI reply.
 */
class Assistant(
    private val ai: AiClient?,
    private val pipeline: ActionPipeline,
    /** Receives the user's message and returns only the memories relevant to it. */
    private val memories: (String) -> List<String> = { emptyList() },
    private val onStatus: (String, Boolean?) -> Unit = { _, _ -> },
    private val agent: AgentTools? = null,
) {
    private val history = mutableListOf<JsonObject>()

    fun reset() = history.clear()

    suspend fun handle(text: String): Turn {
        pipeline.newTurn()
        val client = ai ?: return offline(text, "The AI backend isn't set up yet.")
        val start = history.size
        history += message("user", JsonPrimitive(text))
        val results = mutableListOf<Outcome>()
        val relevant = memories(text)
        try {
            repeat(MAX_ROUNDS) {
                val content = client.chat(JsonArray(history.toList()), relevant)
                val blocks = content.filterIsInstance<JsonObject>()
                val calls = blocks.filter { it.str("type") == "tool_use" }
                val reply = blocks.filter { it.str("type") == "text" }.joinToString("\n") { it.str("text") }.trim()
                if (content.isEmpty()) error("The AI sent an empty response.")
                history += message("assistant", content)
                if (calls.isEmpty()) {
                    trim()
                    return Turn(reply.ifEmpty { results.lastOrNull()?.message ?: "I didn't get an answer. Please try again." })
                }
                val toolResults = calls.map { call ->
                    val outcome = perform(call.str("name"), call["input"] as? JsonObject ?: JsonObject(emptyMap()))
                    results += outcome
                    buildJsonObject {
                        put("type", "tool_result")
                        put("tool_use_id", call.str("id"))
                        put("content", outcome.message)
                        put("is_error", !outcome.ok)
                    }
                }
                history += message("user", JsonArray(toolResults))
            }
            // Too many rounds: drop the unfinished exchange so history stays well formed.
            rollback(start)
            return Turn(results.lastOrNull()?.message ?: "I couldn't finish that request.")
        } catch (e: kotlinx.coroutines.CancellationException) {
            rollback(start)
            throw e
        } catch (e: Exception) {
            rollback(start)
            val why = e.message ?: "I couldn't reach the AI service."
            // If something already ran, report it and never run it again offline.
            return if (results.isNotEmpty()) Turn(results.joinToString(" ") { it.message } + " ($why)", true)
            else offline(text, why)
        }
    }

    private suspend fun offline(text: String, why: String): Turn {
        agent?.matchRoutine(text)?.let { r ->
            val outcome = agent.runRoutine(r, Trigger.VOICE)
            onStatus(outcome.message, outcome.ok)
            return Turn(outcome.message, true)
        }
        val action = OfflineIntents.parse(text)
            ?: return Turn("$why Phone commands such as torch, volume, brightness and opening apps still work.", offline = true, notice = true)
        onStatus(describe(action), null)
        val outcome = execute(action)
        onStatus(outcome.message, outcome.ok)
        return Turn(outcome.message, true)
    }

    private suspend fun perform(name: String, input: JsonObject): Outcome {
        val outcome = when (val parsed = ToolValidator.parse(name, input)) {
            is Parsed.Invalid -> Outcome.failure(parsed.reason)
            is Parsed.Ok -> {
                onStatus(describe(parsed.action), null)
                execute(parsed.action)
            }
        }
        onStatus(outcome.message, outcome.ok)
        return outcome
    }

    private suspend fun execute(action: Action): Outcome = agent?.execute(action) ?: pipeline.run(action)

    private fun describe(a: Action) =
        "Working on: " + (a::class.simpleName ?: "action").replace(Regex("(?<=[a-z])(?=[A-Z])"), " ").lowercase()

    private fun rollback(size: Int) {
        while (history.size > size) history.removeAt(history.lastIndex)
    }

    /** Keeps recent turns, always cutting at a plain user message so tool pairs stay intact. */
    private fun trim() {
        while (history.size > MAX_HISTORY) {
            val next = (1 until history.size).firstOrNull {
                history[it].str("role") == "user" && history[it]["content"] is JsonPrimitive
            } ?: return
            repeat(next) { history.removeAt(0) }
        }
    }

    private fun message(role: String, content: JsonElement) = buildJsonObject {
        put("role", role)
        put("content", content)
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private companion object {
        const val MAX_ROUNDS = 5
        const val MAX_HISTORY = 30
    }
}
