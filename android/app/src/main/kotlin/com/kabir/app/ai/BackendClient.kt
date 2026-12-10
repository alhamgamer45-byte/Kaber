package com.kabir.app.ai

import com.kabir.core.AiClient
import com.kabir.core.Report
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

class BackendException(message: String, val status: Int? = null) : Exception(message)

data class ServerStatus(
    val httpStatus: Int?,
    val aiOk: Boolean?,
    val detail: String,
    val model: String = "",
    val researchConfigured: Boolean = false,
)

/** Talks only to your own backend. No provider API keys exist in the app. */
class BackendClient(private val baseUrl: String, private val token: String) : AiClient {

    override suspend fun chat(messages: JsonArray, memories: List<String>): JsonArray {
        val body = buildJsonObject {
            put("messages", messages)
            put("memories", JsonArray(memories.map(::JsonPrimitive)))
        }
        val json = request("POST", "/api/assistant/chat", body)
        // Transparent provider fallback: the engine shows this once if another provider had to answer.
        providerNote = (json["fallbackFrom"] as? JsonPrimitive)?.contentOrNull?.let { from ->
            "${name(from)} was unavailable, so ${name((json["provider"] as? JsonPrimitive)?.contentOrNull.orEmpty())} answered."
        }
        return json["content"] as? JsonArray ?: throw BackendException("The server sent an empty response.")
    }

    @Volatile var providerNote: String? = null
    private fun name(id: String) = when (id) { "anthropic" -> "Claude"; "gemini" -> "Gemini"; else -> id }

    suspend fun briefing(place: String, events: List<JsonObject>, tasks: List<String>): JsonObject =
        request("POST", "/api/briefing", buildJsonObject {
            put("place", place)
            put("events", JsonArray(events))
            put("tasks", JsonArray(tasks.map(::JsonPrimitive)))
        })

    suspend fun analyze(mime: String, bytes: ByteArray, mode: String, question: String): String {
        val body = buildJsonObject {
            put("file", buildJsonObject { put("mime", mime); put("data", java.util.Base64.getEncoder().encodeToString(bytes)) })
            put("mode", mode)
            put("question", question)
        }
        return (request("POST", "/api/analyze", body)["text"] as? JsonPrimitive)?.contentOrNull
            ?: throw BackendException("The server sent no analysis.")
    }

    suspend fun study(body: JsonObject): JsonObject = request("POST", "/api/study", body)

    suspend fun summarizeNotifications(items: List<Map<String, String>>): JsonObject =
        request("POST", "/api/notifications/summarize", buildJsonObject {
            put("items", JsonArray(items.map { m -> buildJsonObject { m.forEach { (k, v) -> put(k, v) } } }))
        })

    suspend fun research(topic: String, mode: String): Report {
        val body = buildJsonObject { put("topic", topic); put("mode", mode) }
        return Report.fromJson(request("POST", "/api/research", body))
    }

    suspend fun weather(place: String): String =
        (request("GET", "/api/weather?place=${URLEncoder.encode(place, "UTF-8")}", null)["summary"] as? JsonPrimitive)
            ?.contentOrNull ?: throw BackendException("The server sent no weather data.")

    /** Authenticated check that makes the server prove the AI answers. */
    suspend fun status(fresh: Boolean): ServerStatus = try {
        val json = request("GET", "/api/status" + if (fresh) "?fresh=1" else "", null)
        val ai = json["ai"] as? JsonObject
        val research = json["research"] as? JsonObject
        ServerStatus(
            200,
            (ai?.get("ok") as? JsonPrimitive)?.booleanOrNull,
            (ai?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty(),
            (json["model"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            (research?.get("configured") as? JsonPrimitive)?.booleanOrNull == true,
        )
    } catch (e: BackendException) {
        ServerStatus(e.status, null, e.message.orEmpty())
    }

    private suspend fun request(method: String, path: String, body: JsonObject?): JsonObject = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val c = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
            connection = c
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 120_000
            c.instanceFollowRedirects = false
            c.setRequestProperty("authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("content-type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            val stream = if (status in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val json = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull()
            if (status !in 200..299) {
                throw BackendException((json?.get("error") as? JsonPrimitive)?.contentOrNull ?: "Server error $status.", status)
            }
            json ?: throw BackendException("The server sent an unreadable response.")
        } catch (e: BackendException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw BackendException("The server took too long to answer.")
        } catch (e: UnknownHostException) {
            throw BackendException("No internet, or the server address is wrong.")
        } catch (e: IOException) {
            throw BackendException("I couldn't reach the Kabir server.")
        } catch (e: IllegalArgumentException) {
            throw BackendException("The server address in Settings isn't valid.")
        } finally {
            connection?.disconnect()
        }
    }
}
