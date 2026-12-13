// app/src/main/kotlin/com/m8/keyboard/NotesStore.kt
package com.m8.keyboard

import android.content.Context
import java.io.File
import predictive.NotesText

/** The notepad's tabs as saved on the phone: the text of each tab, and which one was showing. */
class NotesState(val notes: List<String>, val active: Int)

/** Saves and loads the notepad's notes (a small text file; see [NotesText] for the format). */
class NotesStore(context: Context) {
    private val file = File(context.filesDir, "notes.txt")
    private val tmp = File(context.filesDir, "notes.txt.tmp")

    /** The saved tabs; always at least one (empty) tab. */
    fun load(): NotesState {
        val text = try {
            if (file.exists()) file.readText(Charsets.UTF_8) else ""
        } catch (e: Exception) {
            "" // a damaged file just means starting fresh
        }
        val notes = NotesText.parse(text, keepBlank = true).ifEmpty { listOf("") }
        var active = 0
        for (line in text.lineSequence()) {
            if (line.startsWith("A\t")) active = line.substring(2).trim().toIntOrNull() ?: 0
        }
        return NotesState(notes, active.coerceIn(0, notes.size - 1))
    }

    /** The text to save for [notes] with tab [active] showing. Built on the main thread, written with [write]. */
    fun encode(notes: List<String>, active: Int): String = "A\t$active\n" + NotesText.toLines(notes, keepBlank = true)

    fun write(text: String) {
        try {
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
        } catch (e: Exception) {
            // Best effort: losing one save is not worth crashing the keyboard.
        }
    }

    /** The notes that are saved right now, without the blank tabs (used by Back up and Restore). */
    fun currentNotes(): List<String> = load().notes.filter { it.isNotBlank() }

    /** Makes [notes] the saved tabs (the first one showing). */
    fun replaceWith(notes: List<String>) = write(encode(notes.ifEmpty { listOf("") }, 0))
}
