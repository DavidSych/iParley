package com.languagechat.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

// A readable error message that the chat (or sign-in screen) can show to the user.
class BackendException(message: String) : Exception(message)

// Reads a text field from JSON, returning null when it's missing, null or empty.
fun JSONObject.str(name: String): String? =
    if (!has(name) || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

// Sends one request (with the backend's own sign-in), streaming text to the callback.
typealias ResponseSender =
    suspend (body: JSONObject, onText: suspend (String) -> Unit) -> ResponsesApi.StreamResult

// Talks to OpenAI's Responses API with streaming, so replies arrive word by word.
// Used both with an API key and with a Sign in with ChatGPT access token.
object ResponsesApi {

    const val BASE_URL = "https://api.openai.com/v1"

    // How many times in one reply the tutor may call a tool (write notes) before answering.
    private const val MAX_TOOL_ROUNDS = 4

    // How many of the most recent messages are sent to the tutor as context.
    private const val MAX_CONTEXT_MESSAGES = 60

    // An error reported by OpenAI. httpCode is 200 when the error arrived inside the stream.
    class ApiError(val httpCode: Int, val errorCode: String?, val detail: String) :
        Exception("OpenAI error $httpCode ${errorCode.orEmpty()}: $detail")

    // A tool call the model asked for.
    data class FunctionCall(val callId: String, val name: String, val arguments: String)

    // What one streamed request produced: text and/or tool calls.
    data class StreamResult(val text: String, val functionCalls: List<FunctionCall>)

    // One tutor reply, including any note-writing in between:
    // ask the model; if it calls write_notes, save the notes, send the result back, and ask again.
    suspend fun tutorReply(
        model: String,
        reasoningEffort: String?,
        language: Language,
        history: List<ChatMessage>,
        notes: LanguageNotes,
        quizzes: QuizAvailability,
        onText: suspend (String) -> Unit,
        send: ResponseSender
    ): String = withContext(Dispatchers.IO) {
        // The recent conversation (older parts are covered by the tutor's notes).
        val input = JSONArray()
        for (msg in history.takeLast(MAX_CONTEXT_MESSAGES)) {
            input.put(message(if (msg.fromUser) "user" else "assistant", msg.text))
        }

        var reply = ""
        repeat(MAX_TOOL_ROUNDS) {
            // Re-read the notes each round, so the model sees what it just saved.
            val instructions = TutorPrompt.instructions(language, notes.readMaster(), notes.readLanguage(), quizzes)
            val body = requestBody(model, instructions, input, reasoningEffort)

            val before = reply
            val result = send(body) { partial -> onText(joinParts(before, partial)) }
            reply = joinParts(before, result.text)

            if (result.functionCalls.isEmpty()) {
                if (reply.isBlank()) throw BackendException("OpenAI sent an empty answer. Try again.")
                return@withContext reply.trim()
            }

            // Run the tool calls and add them (with their results) to the conversation.
            if (result.text.isNotBlank()) input.put(message("assistant", result.text))
            for (call in result.functionCalls) {
                input.put(
                    JSONObject()
                        .put("type", "function_call")
                        .put("call_id", call.callId)
                        .put("name", call.name)
                        .put("arguments", call.arguments)
                )
                input.put(
                    JSONObject()
                        .put("type", "function_call_output")
                        .put("call_id", call.callId)
                        .put("output", NotesTools.execute(call, notes))
                )
            }
        }
        if (reply.isBlank()) throw BackendException("The tutor got stuck. Try again.")
        reply.trim()
    }

    private fun joinParts(first: String, second: String): String = when {
        first.isBlank() -> second
        second.isBlank() -> first
        else -> first.trimEnd() + "\n\n" + second.trimStart()
    }

    private fun requestBody(
        model: String,
        instructions: String,
        input: JSONArray,
        reasoningEffort: String?
    ): JSONObject {
        val body = JSONObject()
            .put("model", model)
            .put("instructions", instructions)
            .put("input", JSONArray(input.toString())) // a copy, as input keeps growing
            .put("tools", NotesTools.definitions)
            .put("store", false) // don't keep the conversation on OpenAI's servers
            .put("stream", true)
        if (reasoningEffort != null) {
            body.put("reasoning", JSONObject().put("effort", reasoningEffort))
        }
        return body
    }

    private fun message(role: String, text: String) =
        JSONObject().put("role", role).put("content", text)

    // Sends one request and reads the stream of events.
    // onText is called with the full text so far each time more arrives.
    // Throws ApiError (reported by OpenAI) or BackendException (network etc.).
    suspend fun stream(
        bearerToken: String,
        body: JSONObject,
        onText: suspend (String) -> Unit
    ): StreamResult = withContext(Dispatchers.IO) {
        try {
            Http.streamJson(
                url = "$BASE_URL/responses",
                headers = mapOf(
                    "Authorization" to "Bearer $bearerToken",
                    "Accept" to "text/event-stream"
                ),
                body = body.toString()
            ) { code, readLine, readAll ->
                if (code !in 200..299) {
                    val text = readAll()
                    throw ApiError(
                        httpCode = code,
                        errorCode = errorField(text, "code") ?: errorField(text, "type"),
                        detail = errorField(text, "message") ?: "unknown error"
                    )
                }

                val text = StringBuilder()
                val calls = LinkedHashMap<String, FunctionCall>()
                while (true) {
                    val line = readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data.isEmpty() || data == "[DONE]") continue
                    val event = try {
                        JSONObject(data)
                    } catch (e: Exception) {
                        continue
                    }

                    when (event.optString("type")) {
                        "response.output_text.delta" -> {
                            text.append(event.optString("delta"))
                            onText(text.toString())
                        }

                        "response.output_item.done" ->
                            event.optJSONObject("item")?.let { addFunctionCall(it, calls) }

                        "response.completed" -> {
                            // The final response lists every output item; pick up any tool calls we missed.
                            val output = event.optJSONObject("response")?.optJSONArray("output")
                            if (output != null) {
                                for (i in 0 until output.length()) {
                                    output.optJSONObject(i)?.let { addFunctionCall(it, calls) }
                                }
                            }
                            return@streamJson StreamResult(text.toString(), calls.values.toList())
                        }

                        "response.failed" -> {
                            val error = event.optJSONObject("response")?.optJSONObject("error")
                            throw ApiError(
                                httpCode = 200,
                                errorCode = error?.str("code"),
                                detail = error?.str("message") ?: "The reply failed."
                            )
                        }

                        "response.incomplete" -> {
                            val reason = event.optJSONObject("response")
                                ?.optJSONObject("incomplete_details")?.str("reason")
                            throw BackendException(
                                "The reply was cut off" +
                                    (reason?.let { " ($it)" } ?: "") + ". Try again."
                            )
                        }

                        "error" -> {
                            val error = event.optJSONObject("error") ?: event
                            throw ApiError(
                                httpCode = 200,
                                errorCode = error.str("code"),
                                detail = error.str("message") ?: "unknown error"
                            )
                        }
                    }
                }
                throw BackendException("The connection to OpenAI was interrupted. Try again.")
            }
        } catch (e: IOException) {
            throw BackendException("Couldn't reach OpenAI. Check your internet connection.")
        }
    }

    private fun addFunctionCall(item: JSONObject, calls: MutableMap<String, FunctionCall>) {
        if (item.optString("type") != "function_call") return
        val callId = item.str("call_id") ?: return
        val name = item.str("name") ?: return
        calls[callId] = FunctionCall(callId, name, item.str("arguments") ?: "{}")
    }

    // Reads a field (e.g. "message", "code", "type") from OpenAI's error JSON.
    fun errorField(body: String?, field: String): String? =
        try {
            JSONObject(body ?: "").optJSONObject("error")?.str(field)
        } catch (e: Exception) {
            null
        }
}
