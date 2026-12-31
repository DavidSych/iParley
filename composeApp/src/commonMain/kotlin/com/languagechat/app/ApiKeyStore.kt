package com.languagechat.app

// Saves the (optional) OpenAI API key, encrypted, using SecureStore.
class ApiKeyStore(private val secure: SecureStore) {
    fun load(): String? = secure.get(NAME)
    fun save(apiKey: String) = secure.put(NAME, apiKey)
    fun clear() = secure.remove(NAME)

    private companion object {
        const val NAME = "openai_api_key"
    }
}
