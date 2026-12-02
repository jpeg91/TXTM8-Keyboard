// src/test/kotlin/predictive/UserDataBackupTest.kt
package predictive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UserDataBackupTest {

    private fun engine() = PredictiveEngine().apply {
        load(sequenceOf("good 700", "home 650", "gone 600", "hood 400", "hone 300", "the 900"))
    }

    @Test
    fun textRoundTripsThroughTheEngine() {
        val a = engine()
        a.learn("hood")
        a.learn("hood")
        a.addUserWord("hoof")
        a.learnPair("the", "gone")
        a.removeWord("hone")

        val backup = UserData.parse(a.exportUserData()).toText(withHeader = true)
        val b = engine()
        b.importUserData(backup.lineSequence()) // the header lines must be ignored by the engine
        assertEquals(a.exportUserData().lines().toSet(), b.exportUserData().lines().toSet())
        assertTrue(b.lookup("4663").any { it.word == "hoof" })
        assertFalse(b.lookup("4663").any { it.word == "hone" })
    }

    @Test
    fun parseSkipsJunkAndWindowsLineEndings() {
        val text = "# header\r\nW\tgood\t3\t0\r\nnonsense\r\nW\tbad\tx\t0\r\nB\tthe\thome\t2\r\nB\tthe\thome\t0\r\n\r\n"
        val d = UserData.parse(text)
        assertEquals(mapOf("good" to UserData.Word(3, false)), d.words)
        assertEquals(mapOf(("the" to "home") to 2), d.pairs)
        assertTrue(d.removed.isEmpty())
    }

    @Test
    fun aFileWithNothingUsableIsEmpty() {
        assertTrue(UserData.parse("hello\nthis is not a backup\n").isEmpty)
        assertTrue(UserData.parse("").isEmpty)
    }

    @Test
    fun mergeKeepsTheHigherCountAndEverythingAdded() {
        val current = UserData.parse("W\tgood\t5\t0\nW\thoof\t1\t1\nB\tthe\tgood\t4\n")
        val backup = UserData.parse("W\tgood\t2\t0\nW\thome\t7\t0\nW\tzog\t0\t1\nB\tthe\tgood\t9\nB\tthe\thome\t1\n")
        val m = UserData.merge(current, backup)
        assertEquals(5, m.words.getValue("good").count)
        assertEquals(7, m.words.getValue("home").count)
        assertTrue(m.words.getValue("hoof").added)
        assertTrue(m.words.getValue("zog").added)
        assertEquals(9, m.pairs.getValue("the" to "good"))
        assertEquals(1, m.pairs.getValue("the" to "home"))
    }

    @Test
    fun mergeLetsThePhoneWinWhenTheyDisagree() {
        val current = UserData.parse("X\thome\t0\t0\nW\thoof\t1\t1\n")
        val backup = UserData.parse("W\thome\t7\t0\nB\tthe\thome\t3\nX\thoof\t0\t0\nX\thone\t0\t0\n")
        val m = UserData.merge(current, backup)
        assertTrue("home" in m.removed)
        assertFalse("home" in m.words)
        assertTrue(m.pairs.isEmpty()) // a pair with a removed word goes too
        assertTrue("hoof" in m.words) // typed in on purpose since the backup
        assertFalse("hoof" in m.removed)
        assertTrue("hone" in m.removed) // removed in the backup only: stays removed
    }

    @Test
    fun mergingIntoNothingGivesTheBackup() {
        val backup = UserData.parse("W\tgood\t2\t0\nB\tthe\tgood\t3\nX\thone\t0\t0\n")
        val m = UserData.merge(UserData.parse(""), backup)
        assertEquals(backup.toText(), m.toText())
    }

    @Test
    fun mergedDataLoadsIntoTheEngine() {
        val a = engine()
        a.learn("good")
        val b = engine()
        b.learn("home")
        b.learnPair("the", "home")
        val merged = UserData.merge(UserData.parse(a.exportUserData()), UserData.parse(b.exportUserData()))
        val c = engine()
        c.importUserData(merged.toText().lineSequence())
        assertEquals(listOf("home"), c.nextWords("the"))
        val out = c.exportUserData()
        assertTrue("W\tgood\t1\t0" in out.lines())
        assertTrue("W\thome\t1\t0" in out.lines())
    }
}
