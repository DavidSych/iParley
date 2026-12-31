package com.languagechat.app

// One language you can practise. "code" is a short ID used for its notes file name.
data class Language(
    val code: String,
    val name: String,
    val nativeName: String
)

// Languages offered in the "+" dialog. You can also type any other language there.
val suggestedLanguages = listOf(
    Language("es", "Spanish", "Español"),
    Language("fr", "French", "Français"),
    Language("de", "German", "Deutsch"),
    Language("it", "Italian", "Italiano"),
    Language("pt", "Portuguese", "Português"),
    Language("en", "English", "English"),
    Language("nl", "Dutch", "Nederlands"),
    Language("cs", "Czech", "Čeština"),
    Language("pl", "Polish", "Polski"),
    Language("uk", "Ukrainian", "Українська"),
    Language("ru", "Russian", "Русский"),
    Language("sv", "Swedish", "Svenska"),
    Language("no", "Norwegian", "Norsk"),
    Language("el", "Greek", "Ελληνικά"),
    Language("tr", "Turkish", "Türkçe"),
    Language("ar", "Arabic", "العربية"),
    Language("he", "Hebrew", "עברית"),
    Language("hi", "Hindi", "हिन्दी"),
    Language("ja", "Japanese", "日本語"),
    Language("ko", "Korean", "한국어"),
    Language("zh", "Chinese (Mandarin)", "中文"),
    Language("vi", "Vietnamese", "Tiếng Việt"),
    Language("th", "Thai", "ไทย"),
    Language("id", "Indonesian", "Bahasa Indonesia"),
    // Read aloud with the free "Klingon TTS add-on for boQwI'" (Play Store); no mic.
    Language("klingon", "Klingon", "tlhIngan Hol")
)

// Turns a typed language name (e.g. "Welsh") into a Language, reusing a suggestion if it matches.
fun languageFromName(name: String): Language {
    val trimmed = name.trim()
    suggestedLanguages.firstOrNull {
        it.name.equals(trimmed, ignoreCase = true) || it.nativeName.equals(trimmed, ignoreCase = true)
    }?.let { return it }

    val slug = trimmed.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
    val code = slug.ifEmpty { "lang" + trimmed.hashCode().toUInt().toString() }
    val displayName = trimmed.replaceFirstChar { it.uppercase() }
    return Language(code = code, name = displayName, nativeName = "")
}
