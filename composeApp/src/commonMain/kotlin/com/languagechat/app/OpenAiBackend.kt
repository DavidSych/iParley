package com.languagechat.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

// Backup backend: talks to OpenAI with your own API key (billed by OpenAI's API platform,
// separately from a ChatGPT subscription). The main backend is ChatGptBackend.
class OpenAiBackend(private val apiKey: String) : ChatBackend {

    companion object {
        // Change the model here. "gpt-6-luna" is about 10x cheaper; "gpt-6.2-sol" is smarter.
        const val MODEL = "gpt-6.1-terra"

        // How hard the model "thinks" before answering: none, low, medium, high.
        // Low keeps replies quick, which matters in a chat.
        const val REASONING_EFFORT = "low"

        // Checks a key by asking OpenAI for its model list (this costs nothing).
        // Returns null if the key works, otherwise a message explaining the problem.
        suspend fun checkApiKey(apiKey: String): String? = withContext(Dispatchers.IO) {
            try {
                val response = Http.get(
                    "${ResponsesApi.BASE_URL}/models",
                    mapOf("Authorization" to "Bearer $apiKey")
                )
                when {
                    response.isSuccessful -> null
                    response.code == 401 ->
                        "OpenAI didn't accept this key. Check that you copied all of it."
                    else ->
                        "OpenAI returned an error (${response.code}): " +
                            (ResponsesApi.errorField(response.body, "message") ?: "unknown error")
                }
            } catch (e: IllegalArgumentException) {
                "That doesn't look like an API key."
            } catch (e: IOException) {
                "Couldn't reach OpenAI. Check your internet connection."
            }
        }
    }

    override suspend fun reply(
        language: Language,
        history: List<ChatMessage>,
        notes: LanguageNotes,
        quizzes: QuizAvailability,
        onPartialText: suspend (String) -> Unit
    ): String = ResponsesApi.tutorReply(
        model = MODEL,
        reasoningEffort = REASONING_EFFORT,
        language = language,
        history = history,
        notes = notes,
        quizzes = quizzes,
        onText = onPartialText
    ) { body, onText ->
        try {
            ResponsesApi.stream(apiKey, body, onText)
        } catch (e: ResponsesApi.ApiError) {
            throw BackendException(friendlyError(e))
        }
    }

    private fun friendlyError(e: ResponsesApi.ApiError): String {
        val codes = e.errorCode.orEmpty()
        val outOfCredit = listOf("quota", "billing", "credit").any {
            codes.contains(it, ignoreCase = true) || e.detail.contains(it, ignoreCase = true)
        }
        return when {
            e.httpCode == 401 ->
                "OpenAI rejected the API key. Remove it with the settings button on the main menu."
            e.httpCode == 429 && outOfCredit ->
                "Your OpenAI API account has no credit. Add credit at " +
                    "platform.openai.com/settings/organization/billing (this is separate from " +
                    "a ChatGPT subscription).\n\nOpenAI says: ${e.detail}"
            e.httpCode == 429 ->
                "OpenAI is limiting requests. Wait a moment and try again.\n\nOpenAI says: ${e.detail}"
            e.httpCode >= 500 ->
                "OpenAI is having problems right now. Try again in a minute."
            else -> "OpenAI error: ${e.detail}"
        }
    }
}
