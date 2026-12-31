package com.languagechat.app


// A language you have started, with when its notes were last updated.
data class StartedLanguage(val language: Language, val lastUpdatedMillis: Long)

// The tutor's private notes, stored as text (Markdown) files inside the app:
//   notes/master.md            what you learned across languages, strengths, struggles
//   notes/languages/<code>.md  notes from the sessions in one language
// The files are private to the app; you never see them in the UI.
class NotesRepository {

    private val root = File(appFilesDir(), "notes")
    private val languagesDir = File(root, "languages")
    private val masterFile = File(root, "master.md")

    init {
        languagesDir.mkdirs()
    }

    @kotlin.jvm.Synchronized
    fun readMaster(): String {
        if (!masterFile.exists()) writeAtomically(masterFile, MASTER_TEMPLATE)
        return masterFile.readText()
    }

    @kotlin.jvm.Synchronized
    fun writeMaster(content: String) = writeAtomically(masterFile, content)

    @kotlin.jvm.Synchronized
    fun readLanguage(language: Language): String {
        val file = languageFile(language)
        if (!file.exists()) writeAtomically(file, languageTemplate(language))
        return file.readText()
    }

    @kotlin.jvm.Synchronized
    fun writeLanguage(language: Language, content: String) {
        // The first line always names the language, so the app can show it on the home screen.
        val heading = "# ${language.name}"
        val text = if (content.trimStart().startsWith(heading)) content else "$heading\n\n$content"
        writeAtomically(languageFile(language), text)
    }

    // "+" on the home screen: creates the notes file for a new language.
    @kotlin.jvm.Synchronized
    fun addLanguage(language: Language) {
        val file = languageFile(language)
        if (!file.exists()) writeAtomically(file, languageTemplate(language))
    }

    // Languages that have a notes file, most recently practised first.
    @kotlin.jvm.Synchronized
    fun startedLanguages(): List<StartedLanguage> {
        val files = languagesDir.listFiles { file -> file.isFile && file.name.endsWith(".md") }
            ?: return emptyList()
        return files.map { file ->
            val code = file.nameWithoutExtension
            val suggestion = suggestedLanguages.firstOrNull { it.code == code }
            val heading = file.useLines { lines -> lines.firstOrNull() }
                ?.removePrefix("#")?.trim()?.takeIf { it.isNotEmpty() }
            val language = Language(
                code = code,
                name = heading ?: suggestion?.name ?: code,
                nativeName = suggestion?.nativeName.orEmpty()
            )
            StartedLanguage(language, file.lastModified())
        }.sortedByDescending { it.lastUpdatedMillis }
    }

    private fun languageFile(language: Language) = File(languagesDir, "${language.code}.md")

    // Write to a temporary file first, then swap it in, so a crash can't leave half a file.
    private fun writeAtomically(file: File, content: String) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(content)
        if (!temp.renameTo(file)) {
            file.writeText(content)
            temp.delete()
        }
    }

    private fun languageTemplate(language: Language) = """
        # ${language.name}

        ## Level
        Unknown, no sessions yet.

        ## Session log

        ## Things to review

        ## Plan for next time
        First session: find out the learner's level and interests.
    """.trimIndent() + "\n"

    private companion object {
        val MASTER_TEMPLATE = """
            # Learner profile

            ## Languages

            ## Strengths

            ## Struggles

            ## Interests and preferences
        """.trimIndent() + "\n"
    }
}

// The notes the tutor may read and write during one chat: the master notes and the notes
// for the language being practised (and no other language).
class LanguageNotes(
    private val repository: NotesRepository,
    val language: Language,
    private val onChanged: () -> Unit
) {
    // When the language notes were last written in this chat (0 = not yet).
    @kotlin.concurrent.Volatile
    var lastLanguageWriteMillis = 0L
        private set

    fun readMaster(): String = repository.readMaster()
    fun readLanguage(): String = repository.readLanguage(language)

    // document is "master" or "language". Returns false for an unknown document.
    fun write(document: String, content: String): Boolean {
        when (document) {
            "master" -> repository.writeMaster(content)
            "language" -> {
                repository.writeLanguage(language, content)
                lastLanguageWriteMillis = nowMillis()
            }
            else -> return false
        }
        onChanged()
        return true
    }
}
