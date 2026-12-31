package com.languagechat.app


// Saves each language's conversation inside the app (chats/<code>.json),
// so opening a language continues where you left off.
class ChatHistoryStore {

    private val dir = File(appFilesDir(), "chats").apply { mkdirs() }

    @kotlin.jvm.Synchronized
    fun load(language: Language): List<ChatMessage> {
        val file = fileFor(language)
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                ChatMessage(
                    fromUser = item.optBoolean("from_user"),
                    text = item.optString("text"),
                    hidden = item.optBoolean("hidden"),
                    automated = item.optBoolean("automated"),
                    timeMillis = item.optLong("time")
                )
            }
        } catch (e: Exception) {
            emptyList() // a damaged file just means starting fresh
        }
    }

    @kotlin.jvm.Synchronized
    fun save(language: Language, messages: List<ChatMessage>) {
        val array = JSONArray()
        messages.filter { !it.isError }.takeLast(MAX_SAVED_MESSAGES).forEach { message ->
            array.put(
                JSONObject()
                    .put("from_user", message.fromUser)
                    .put("text", message.text)
                    .put("hidden", message.hidden)
                    .put("automated", message.automated)
                    .put("time", message.timeMillis)
            )
        }
        val file = fileFor(language)
        val temp = File(dir, "${file.name}.tmp")
        temp.writeText(array.toString())
        if (!temp.renameTo(file)) {
            file.writeText(array.toString())
            temp.delete()
        }
    }

    private fun fileFor(language: Language) = File(dir, "${language.code}.json")

    private companion object {
        // Older messages are dropped from the saved chat (the tutor's notes keep the summary).
        const val MAX_SAVED_MESSAGES = 400
    }
}
