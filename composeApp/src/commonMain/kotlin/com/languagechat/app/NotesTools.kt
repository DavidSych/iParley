package com.languagechat.app


// The tool the tutor can call to update its notes (OpenAI "function calling").
// It is the tutor's ONLY way to change anything, and it can only rewrite the master notes and
// the current language's notes. Everything else (e.g. the quiz templates) is read-only to it.
object NotesTools {

    const val WRITE_NOTES = "write_notes"

    // Tool definitions sent with every request.
    val definitions: JSONArray
        get() = JSONArray().put(
            JSONObject()
                .put("type", "function")
                .put("name", WRITE_NOTES)
                .put(
                    "description",
                    "Replace the full text of one of your private notes documents. " +
                        "Always send the complete updated document, keeping everything that is still useful."
                )
                .put(
                    "parameters",
                    JSONObject()
                        .put("type", "object")
                        .put(
                            "properties",
                            JSONObject()
                                .put(
                                    "document",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("enum", JSONArray(listOf("master", "language")))
                                        .put(
                                            "description",
                                            "\"master\" for the notes about the learner across all " +
                                                "languages, \"language\" for the notes about the current language."
                                        )
                                )
                                .put(
                                    "content",
                                    JSONObject()
                                        .put("type", "string")
                                        .put("description", "The complete new text of the document, in Markdown.")
                                )
                        )
                        .put("required", JSONArray(listOf("document", "content")))
                        .put("additionalProperties", false)
                )
                .put("strict", true)
        )

    // Runs a tool call from the model and returns the text sent back to it as the result.
    fun execute(call: ResponsesApi.FunctionCall, notes: LanguageNotes): String {
        if (call.name != WRITE_NOTES) return "Error: unknown tool ${call.name}."
        return try {
            val args = JSONObject(call.arguments)
            val document = args.optString("document")
            val content = args.optString("content")
            when {
                content.isBlank() -> "Error: content was empty, nothing saved."
                notes.write(document, content) -> "Saved the $document notes."
                else -> "Error: document must be \"master\" or \"language\"."
            }
        } catch (e: Exception) {
            "Error: could not save the notes (${e.message})."
        }
    }
}
