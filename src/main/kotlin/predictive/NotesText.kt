// src/main/kotlin/predictive/NotesText.kt
package predictive

/**
 * The text form of the notepad's notes, one note per line, used for the notes file on the phone and for backups.
 * A note is written as `N`, a tab, then its text with backslash, tab, line breaks and carriage returns escaped
 * (`\\`, `\t`, `\n`, `\r`), so a note of any length stays on one line. Other lines (such as the learned-word lines
 * of a backup) are skipped, so the notes can sit in the same file as the learned words.
 * It has no Android dependencies, so it can be tested on its own.
 */
object NotesText {

    fun escape(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\")
            '\t' -> append("\\t")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            else -> append(c)
        }
    }

    fun unescape(s: String): String = buildString {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> append('\\')
                    't' -> append('\t')
                    'n' -> append('\n')
                    'r' -> append('\r')
                    else -> append(c).append(s[i + 1]) // not one of ours: keep it as written
                }
                i += 2
            } else {
                append(c)
                i++
            }
        }
    }

    /** One `N` line per note. Blank notes are left out unless [keepBlank] is set (the file on the phone keeps its empty tabs). */
    fun toLines(notes: List<String>, keepBlank: Boolean = false): String = buildString {
        for (n in notes) {
            if (!keepBlank && n.isBlank()) continue
            append("N\t").append(escape(n)).append('\n')
        }
    }

    /** The notes in [text], in order. Blank notes are skipped unless [keepBlank] is set. */
    fun parse(text: String, keepBlank: Boolean = false): List<String> {
        val notes = ArrayList<String>()
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r')
            if (!line.startsWith("N\t")) continue
            val note = unescape(line.substring(2))
            if (keepBlank || note.isNotBlank()) notes.add(note)
        }
        return notes
    }

    /**
     * Combines the notes on the phone ([current]) with a backup: all of the phone's notes stay, in order, and each
     * note of the backup that is not already there (the same text) is added after them.
     */
    fun merge(current: List<String>, backup: List<String>): List<String> {
        val result = ArrayList(current)
        val have = HashSet(current)
        for (n in backup) if (n.isNotBlank() && have.add(n)) result.add(n)
        return result
    }
}
