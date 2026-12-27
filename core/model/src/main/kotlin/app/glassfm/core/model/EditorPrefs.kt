package app.glassfm.core.model

enum class IndentMode(val label: String, val text: String) {
    TWO("2 пробела", "  "),
    FOUR("4 пробела", "    "),
    TAB("Табуляция", "\t"),
}

/** Только оформление и ввод. Содержимое открытых документов здесь не хранится. */
data class EditorPrefs(
    val textSize: Int = 15,
    val indent: IndentMode = IndentMode.TWO,
    val wrap: Boolean = true,
    val wrapReadOnly: Boolean = false,
    val showNumbers: Boolean = true,
    val syntax: Boolean = true,
    val codeBar: Boolean = true,
) {
    fun checked() = if (textSize in MIN_SIZE..MAX_SIZE) this else copy(textSize = textSize.coerceIn(MIN_SIZE, MAX_SIZE))

    companion object {
        const val MIN_SIZE = 11
        const val MAX_SIZE = 24
    }
}
