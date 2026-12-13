// src/test/kotlin/predictive/NotesTextTest.kt
package predictive

import kotlin.test.Test
import kotlin.test.assertEquals

class NotesTextTest {

    @Test
    fun notesRoundTripWithLineBreaksTabsAndBackslashes() {
        val notes = listOf("shopping\nmilk\n\teggs", "C:\\temp\\new", "plain", "two\r\nlines")
        assertEquals(notes, NotesText.parse(NotesText.toLines(notes)))
    }

    @Test
    fun aNoteStaysOnOneLine() {
        val text = NotesText.toLines(listOf("a\nb\nc"))
        assertEquals(1, text.trimEnd('\n').lines().size)
    }

    @Test
    fun blankNotesAreDroppedUnlessKept() {
        val notes = listOf("first", "", "  ", "last")
        assertEquals(listOf("first", "last"), NotesText.parse(NotesText.toLines(notes)))
        assertEquals(notes, NotesText.parse(NotesText.toLines(notes, keepBlank = true), keepBlank = true))
    }

    @Test
    fun otherLinesInTheFileAreSkipped() {
        val file = "# header\nW\thello\t3\t0\nX\tgone\t0\t0\nN\tmy note\nB\ta\tb\t2\n"
        assertEquals(listOf("my note"), NotesText.parse(file))
    }

    @Test
    fun learnedWordParserIgnoresNoteLines() {
        val file = "W\thello\t3\t0\n" + NotesText.toLines(listOf("a note"))
        val data = UserData.parse(file)
        assertEquals(1, data.words.size)
        assertEquals(0, data.removed.size)
    }

    @Test
    fun mergeKeepsThePhonesNotesAndAddsNewOnes() {
        val merged = NotesText.merge(listOf("one", "two"), listOf("two", "three", " "))
        assertEquals(listOf("one", "two", "three"), merged)
    }

    @Test
    fun unknownEscapesAreKeptAsWritten() {
        assertEquals("a\\qb", NotesText.unescape("a\\qb"))
    }
}
