package com.languagechat.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

// Main backend: talks to OpenAI using your "Sign in with ChatGPT" session, so replies count
// toward your ChatGPT plan (shared with Codex) instead of a paid API key.
class ChatGptBackend(private val auth: ChatGptAuth) : ChatBackend {

    companion object {
        // Models to use, in order of preference, if your plan offers them.
        // Lighter models use less of your plan's allowance.
        val PREFERRED_MODELS = listOf("gpt-6.1-terra", "gpt-6-luna", "gpt-6.1-sol", "gpt-6.2-sol")

        // How hard the model "thinks" before answering. Low keeps replies quick.
        const val REASONING_EFFORT = "low"
    }

    @kotlin.concurrent.Volatile
    private var model: String? = null

    override suspend fun reply(
        language: Language,
        history: List<ChatMessage>,
        notes: LanguageNotes,
        quizzes: QuizAvailability,
        onPartialText: suspend (String) -> Unit
    ): String {
        val chosenModel = model ?: pickModel(auth.accessToken()).also { model = it }
        return ResponsesApi.tutorReply(
            model = chosenModel,
            reasoningEffort = REASONING_EFFORT,
            language = language,
            history = history,
            notes = notes,
            quizzes = quizzes,
            onText = onPartialText
        ) { body, onText -> send(body, onText) }
    }

    // Sends one request with the ChatGPT sign-in, renewing it once if OpenAI says it expired.
    private suspend fun send(
        body: JSONObject,
        onText: suspend (String) -> Unit
    ): ResponsesApi.StreamResult {
        var forceRefresh = false
        repeat(2) { attempt ->
            val token = auth.accessToken(forceRefresh)
            try {
                return ResponsesApi.stream(token, body, onText)
            } catch (e: ResponsesApi.ApiError) {
                if (e.httpCode == 401 && attempt == 0) {
                    forceRefresh = true // token may have just expired: renew it and try once more
                    return@repeat
                }
                if (e.httpCode == 401) {
                    auth.forgetSignIn()
                    throw BackendException("Your ChatGPT sign-in has expired. Please sign in again.")
                }
                if (e.httpCode == 404 || e.errorCode == "model_not_found") model = null
                throw BackendException(friendlyError(e))
            }
        }
        throw BackendException("Something went wrong. Try again.")
    }

    // Asks OpenAI which models this ChatGPT account may use, and picks one.
    private suspend fun pickModel(token: String): String = withContext(Dispatchers.IO) {
        val available = try {
            val response = Http.get(
                "${ResponsesApi.BASE_URL}/models",
                mapOf("Authorization" to "Bearer $token")
            )
            if (response.isSuccessful) parseModelSlugs(response.body) else emptyList()
        } catch (e: IOException) {
            emptyList()
        }
        PREFERRED_MODELS.firstOrNull { it in available }
            ?: available.firstOrNull()
            ?: PREFERRED_MODELS.first()
    }

    private fun parseModelSlugs(text: String): List<String> = try {
        val models = JSONObject(text).optJSONArray("models")
        if (models == null) emptyList()
        else (0 until models.length())
            .mapNotNull { models.optJSONObject(it) }
            .filter { it.optString("visibility", "list") == "list" }
            .mapNotNull { it.str("slug") }
    } catch (e: Exception) {
        emptyList()
    }

    private fun friendlyError(e: ResponsesApi.ApiError): String = when {
        e.errorCode == "subscription_sharing_usage_limit_exceeded" ->
            "You've used up your ChatGPT plan's allowance for now. On Plus, the limit resets every " +
                "five hours and is shared with Codex. You can also check this app's limit in " +
                "ChatGPT Settings → Usage."
        e.errorCode == "subscription_sharing_usage_unavailable" ->
            "ChatGPT plan usage isn't available for this account right now. " +
                "It needs a Plus or Pro plan.\n\nOpenAI says: ${e.detail}"
        e.httpCode == 429 ->
            "OpenAI is limiting requests. Wait a moment and try again.\n\nOpenAI says: ${e.detail}"
        e.httpCode >= 500 ->
            "OpenAI is having problems right now. Try again in a minute."
        else -> "OpenAI error: ${e.detail}"
    }
}
