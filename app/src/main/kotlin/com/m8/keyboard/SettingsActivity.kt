// app/src/main/kotlin/com/m8/keyboard/SettingsActivity.kt
package com.m8.keyboard

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import predictive.SpellingRegion
import predictive.NotesText
import predictive.UserData

private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

private const val REQUEST_BACKUP = 41
private const val REQUEST_RESTORE = 42
private const val STATE_MERGE = "restore_merge"
private const val MAX_BACKUP_BYTES = 16 * 1024 * 1024 // a real backup is far smaller; this stops a huge wrong file being read

/** Set when Reset settings is used here, so the main screen rebuilds itself with the default look when it comes back. */
internal var settingsWereReset = false

/**
 * The Settings page, opened by the gear at the top right of the main screen: layout, typing, gestures, feedback, the
 * learned words, and the About page and reset. The theme picker stays on the main screen, beside the test box.
 */
class SettingsActivity : ThemedScreen() {

    /** Whether the Restore that is waiting for a file should merge (true) or replace (false). Kept across a rotation. */
    private var restoreMerges = true

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_MERGE, restoreMerges)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreMerges = savedInstanceState?.getBoolean(STATE_MERGE, true) ?: true

        val root = newPage()
        val anchors = LinkedHashMap<String, View>() // section headings the shortcut chips scroll to
        root.addView(title("Settings"))
        root.addView(body("Layout, typing, gestures, feedback and your learned words. The look is on the main page."))

        // Shortcuts to each section, filled in once the headings exist (below).
        val jumpRow = LinearLayout(this)
        jumpRow.orientation = LinearLayout.HORIZONTAL
        val jumpScroll = HorizontalScrollView(this)
        jumpScroll.isHorizontalScrollBarEnabled = false
        jumpScroll.addView(jumpRow, FrameLayout.LayoutParams(WRAP, WRAP))
        root.addView(jumpScroll, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })

        // ---- Layout ----
        addHeading(root, anchors, "Layout", "Which keyboard opens, and where the keys sit.")
        val layoutCard = card()
        root.addView(layoutCard)
        addToggle(
            layoutCard, "Default to QWERTY", KeyboardSettings.KEY_DEFAULT_QWERTY, false,
            note = "The keyboard opens on the QWERTY layout instead of the number pad. The keyboard key still switches between them while you type. Number and phone fields always use the number pad.",
        )
        layoutCard.addView(divider())
        addToggle(
            layoutCard, "Number row on QWERTY", KeyboardSettings.KEY_QWERTY_NUMBER_ROW, false,
            note = "Adds a row of digits above the letters. It makes the keyboard one row taller.",
        )
        layoutCard.addView(divider())
        addChoice(
            layoutCard, "Letter layout", KeyboardSettings.KEY_QWERTY_LAYOUT,
            listOf("QWERTY", "Dvorak"),
            listOf(KeyboardSettings.LAYOUT_QWERTY, KeyboardSettings.LAYOUT_DVORAK),
            KeyboardSettings.LAYOUT_QWERTY,
            note = "Where the letters sit on the full keyboard. Dvorak puts the apostrophe, comma and full stop at the top left, " +
                "and the semicolon is on the symbols page. The number pad is not affected.",
        )
        layoutCard.addView(divider())
        addToggle(
            layoutCard, "Hold a letter for numbers and symbols", KeyboardSettings.KEY_QWERTY_HOLD, true,
            note = "Small characters show above the letters on the full keyboard: hold a key to type one instead of the letter. " +
                "The digits sit over the top row, as on the QWERTY layout, and Dvorak keeps the same positions. " +
                "With the number row switched on, the digits are not shown again.",
        )
        layoutCard.addView(divider())
        layoutCard.addView(label("Swap Enter and Backspace"))
        layoutCard.addView(hint("A separate switch for each screen. On the number pad and the emoji page Backspace comes before Enter. On QWERTY, Enter moves to the bottom row and Backspace to the end of the row above."))
        addToggle(layoutCard, "Number pad", KeyboardSettings.KEY_SWAP_PAD, false)
        addToggle(layoutCard, "QWERTY keyboard", KeyboardSettings.KEY_SWAP_QWERTY, false)
        addToggle(layoutCard, "Emoji page", KeyboardSettings.KEY_SWAP_EMOJI, false)

        // ---- Typing ----
        addHeading(root, anchors, "Typing", "Suggestions, capitals and punctuation.")
        val typingCard = card()
        root.addView(typingCard)
        addToggle(
            typingCard, "Suggest the next word", KeyboardSettings.KEY_NEXT_WORD, true,
            note = "After a word and a space, the strip offers the words that usually follow it.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Add a space after a suggestion", KeyboardSettings.KEY_SPACE_AFTER_SUGGESTION, true,
            note = "Tapping a suggestion types the word and a space. Switch off to get the word alone; the next-word suggestions then wait until you type a space.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Capitalise sentences", KeyboardSettings.KEY_AUTO_CAP, true,
            note = "The first letter after a full stop, and at the start of a field, is a capital.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Double space adds a full stop", KeyboardSettings.KEY_DOUBLE_SPACE, true,
            note = "Tap space twice quickly after a word to get \". \".",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Capitalise I and I'm", KeyboardSettings.KEY_CAPITALISE_I, true,
            note = "I, I'm, I'll, I've and I'd always get a capital I.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Fix contractions", KeyboardSettings.KEY_CONTRACTIONS, true,
            note = "When typing letter by letter, dont becomes don't and im becomes I'm.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Backspace re-opens the previous word", KeyboardSettings.KEY_REOPEN, true,
            note = "Backspace straight after a word brings its suggestions back, so you can pick another.",
        )
        typingCard.addView(divider())
        addToggle(
            typingCard, "Tapping a word re-opens it", KeyboardSettings.KEY_TAP_REOPEN, true,
            note = "Tap a word you already typed and its suggestions come back, so you can pick another.",
        )
        typingCard.addView(divider())
        addChoice(
            typingCard, "Start typing in", KeyboardSettings.KEY_START_MODE,
            listOf("Predictive", "Multi-tap"), listOf(KeyboardSettings.START_PREDICTIVE, KeyboardSettings.START_MULTI_TAP),
            KeyboardSettings.START_PREDICTIVE,
            note = "The mode the number pad starts in. Holding # still switches between them. Password fields always use multi-tap.",
        )
        typingCard.addView(divider())
        addChoice(
            typingCard, "Multi-tap timeout", KeyboardSettings.KEY_TIMEOUT,
            listOf("Fast (500 ms)", "Normal (800 ms)", "Slow (1200 ms)"), listOf(500, 800, 1200), 800,
            note = "How long to wait before a multi-tap letter is locked in.",
        )

        // ---- Gestures ----
        addHeading(root, anchors, "Gestures", "Slide controls for the cursor and for selecting text.")
        val gesturesCard = card()
        root.addView(gesturesCard)
        addToggle(
            gesturesCard, "Slide gestures", KeyboardSettings.KEY_SLIDE, true,
            note = "Slide along space to move the cursor, or to adjust a selection. Slide left from backspace to select text, then let go to delete it, or flick quickly left to delete the whole word. Hold the paste key and slide to select from the cursor. Switch off if they trigger by accident.",
        )
        gesturesCard.addView(divider())
        addChoice(
            gesturesCard, "Slide speed", KeyboardSettings.KEY_SLIDE_SPEED,
            listOf("Slow", "Normal", "Fast"), listOf(0, 1, 2), 1,
            note = "How far your finger travels for each character.",
        )

        // ---- Feedback ----
        addHeading(root, anchors, "Feedback", "What you feel and hear as you type.")
        val feedbackCard = card()
        root.addView(feedbackCard)
        addToggle(feedbackCard, "Vibrate on key press", KeyboardSettings.KEY_HAPTIC, true)
        feedbackCard.addView(divider())
        addToggle(feedbackCard, "Key click sound", KeyboardSettings.KEY_SOUND, false)

        // ---- Your words ----
        addHeading(root, anchors, "Your words", "What the keyboard learns from you. It never leaves your phone.")
        val wordsCard = card()
        root.addView(wordsCard)
        val autoDictionary = if (SpellingRegion.usesUk(KeyboardSettings.systemRegion())) "Automatic (UK)" else "Automatic (US)"
        addChoice(
            wordsCard, "Dictionary", KeyboardSettings.KEY_DICTIONARY,
            listOf(autoDictionary, "English (US)", "English (UK)"),
            listOf(KeyboardSettings.DICTIONARY_AUTO, KeyboardSettings.DICTIONARY_US, KeyboardSettings.DICTIONARY_UK),
            KeyboardSettings.DICTIONARY_AUTO,
            note = "The spelling of the word list: color or colour, realize or realise. Automatic follows the region your " +
                "phone is set to. Both lists have the same words. What you have learned stays when you switch, and it " +
                "carries over for every word spelled the same in both.",
        )
        wordsCard.addView(divider())
        addToggle(
            wordsCard, "Learn new words", KeyboardSettings.KEY_LEARN, true,
            note = "Words you use rank higher. A word typed in multi-tap is added when you tap it in the strip, and words typed on the full keyboard are added as you go. Nothing is learned in password fields, and it all stays on your phone.",
        )
        wordsCard.addView(label("Back up and restore"))
        wordsCard.addView(
            hint(
                "Save your learned words and your notepad notes to a text file, to keep safe or move to another phone. " +
                    "Restore can merge a backup into what you have now, or replace it.",
            ).apply { setPadding(0, 0, 0, dp(4)) },
        )
        wordsCard.addView(
            button("Back up words and notes", action = true) { startBackup() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) },
        )
        wordsCard.addView(
            button("Restore words and notes", action = false) { askHowToRestore() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
        )
        wordsCard.addView(
            button("Clear learned words", action = false) {
                AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Clear learned words?")
                    .setMessage("This forgets the words and word pairs the keyboard has learned from you, and brings back any suggestions you removed.")
                    .setPositiveButton("Clear") { _, _ ->
                        UserDataStore(this).clear()
                        prefs.edit().putLong(KeyboardSettings.KEY_CLEAR_TOKEN, System.currentTimeMillis()).apply()
                        Toast.makeText(this, "Learned words cleared", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
        )

        // ---- More ----
        addHeading(root, anchors, "More", "The full feature guide, and a way back to the defaults.")
        root.addView(
            button("About and feature guide", action = true) {
                startActivity(Intent(this, AboutActivity::class.java))
            },
        )
        root.addView(
            button("Reset settings", action = false) {
                AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle("Reset settings?")
                    .setMessage("Every setting goes back to its default. Your learned words are kept.")
                    .setPositiveButton("Reset") { _, _ ->
                        val token = prefs.getLong(KeyboardSettings.KEY_CLEAR_TOKEN, 0L)
                        prefs.edit().clear().putLong(KeyboardSettings.KEY_CLEAR_TOKEN, token).apply()
                        settingsWereReset = true // the main page rebuilds itself when it comes back
                        recreate()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) },
        )

        val footer = TextView(this)
        val version = versionName()
        footer.text = "TXTM8 Keyboard" + (if (version.isNotEmpty()) "  \u00B7  version $version" else "") + "\nMade in England"
        footer.textSize = 12f
        footer.setTextColor(look.subText)
        footer.gravity = Gravity.CENTER
        footer.setLineSpacing(0f, 1.2f)
        footer.setPadding(0, dp(28), 0, dp(4))
        root.addView(footer, LinearLayout.LayoutParams(MATCH, WRAP))

        for ((name, heading) in anchors) {
            jumpRow.addView(
                chip(name) { pageScroll?.smoothScrollTo(0, (heading.top - dp(8)).coerceAtLeast(0)) },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(2) },
            )
        }

        showPage(root)
    }

    // ---- Back up and restore the learned words (a plain text file, chosen with the system file picker) ----

    private fun startBackup() {
        if (UserDataStore(this).current().isEmpty && NotesStore(this).currentNotes().isEmpty()) {
            Toast.makeText(this, "Nothing learned or written yet, so there is nothing to back up", Toast.LENGTH_LONG).show()
            return
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TITLE, "txtm8-backup-$stamp.txt")
        launchPicker(intent, REQUEST_BACKUP)
    }

    /** Asks whether the backup should be merged into the current words or replace them, then lets the user pick the file. */
    private fun askHowToRestore() {
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Restore words and notes")
            .setMessage(
                "Merge adds the backup to your current words and notes. Nothing you have learned or written since is lost, " +
                    "and a word in both keeps its higher count.\n\n" +
                    "Replace wipes your current words and uses only the backup, so words learned since the backup are lost. " +
                    "Notepad notes are replaced only if the backup has some.",
            )
            .setPositiveButton("Merge") { _, _ -> pickBackupFile(merge = true) }
            .setNegativeButton("Replace") { _, _ -> pickBackupFile(merge = false) }
            .setNeutralButton("Cancel", null)
            .show()
    }

    private fun pickBackupFile(merge: Boolean) {
        restoreMerges = merge
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*") // some file managers label .txt files oddly, so anything can be chosen and is checked after
        launchPicker(intent, REQUEST_RESTORE)
    }

    private fun launchPicker(intent: Intent, request: Int) {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, request)
        } catch (e: Exception) {
            Toast.makeText(this, "No file picker is available on this phone", Toast.LENGTH_LONG).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return // cancelled
        when (requestCode) {
            REQUEST_BACKUP -> writeBackup(uri)
            REQUEST_RESTORE -> readBackupAndRestore(uri)
        }
    }

    private fun writeBackup(uri: Uri) {
        val learned = UserDataStore(this).current() // read now, so the file holds what was saved up to this moment
        val notes = NotesStore(this).currentNotes()
        if (learned.isEmpty && notes.isEmpty()) {
            Toast.makeText(this, "Nothing learned or written yet, so there is nothing to back up", Toast.LENGTH_LONG).show()
            return
        }
        try {
            val out = contentResolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("no stream")
            var text = learned.toText(withHeader = true)
            if (notes.isNotEmpty()) {
                text += "# N = a notepad note (line breaks written as \\n).\n" + NotesText.toLines(notes)
            }
            out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(this, "Backed up ${describe(learned, notes)}", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not save the backup there", Toast.LENGTH_LONG).show()
        }
    }

    private fun readBackupAndRestore(uri: Uri) {
        val text = readSmallText(uri)
        val backup = if (text == null) null else UserData.parse(text)
        val notes = if (text == null) emptyList() else NotesText.parse(text)
        if (backup == null || (backup.isEmpty && notes.isEmpty())) {
            Toast.makeText(this, "That file is not a TXTM8 backup", Toast.LENGTH_LONG).show()
            return
        }
        if (restoreMerges) {
            applyRestore(backup, notes, merge = true)
        } else {
            AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Replace your words and notes?")
                .setMessage("What the backup holds will replace what you have now. The backup has ${describe(backup, notes)}.")
                .setPositiveButton("Replace") { _, _ -> applyRestore(backup, notes, merge = false) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun applyRestore(backup: UserData, notes: List<String>, merge: Boolean) {
        val store = UserDataStore(this)
        if (!backup.isEmpty) { // a backup with only notes leaves the learned words alone
            store.replaceWith(if (merge) UserData.merge(store.current(), backup) else backup)
            // Tells the keyboard to read the saved words again the next time it opens, the same as Clear learned words does.
            prefs.edit().putLong(KeyboardSettings.KEY_CLEAR_TOKEN, System.currentTimeMillis()).apply()
        }
        val notesStore = NotesStore(this)
        if (notes.isNotEmpty()) { // the keyboard reads the notes each time the notepad opens
            notesStore.replaceWith(if (merge) NotesText.merge(notesStore.currentNotes(), notes) else notes)
        }
        Toast.makeText(this, (if (merge) "Merged. You now have " else "Restored ") + describe(store.current(), notesStore.currentNotes()), Toast.LENGTH_LONG).show()
    }

    private fun describe(d: UserData, notes: List<String> = emptyList()): String {
        val words = "${d.words.size} " + (if (d.words.size == 1) "word" else "words") + " and ${d.pairs.size} word " + (if (d.pairs.size == 1) "pair" else "pairs")
        return if (notes.isEmpty()) words else words + " and ${notes.size} " + (if (notes.size == 1) "note" else "notes")
    }

    /** The file's text, or null if it cannot be read or is too large to be a backup. */
    private fun readSmallText(uri: Uri): String? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                total += n
                if (total > MAX_BACKUP_BYTES) return null
                out.write(chunk, 0, n)
            }
            out.toString("UTF-8")
        }
    } catch (e: Exception) {
        null
    }

    /** A section heading with a line of explanation under it; the heading is remembered so a chip can scroll to it. */
    private fun addHeading(root: LinearLayout, anchors: MutableMap<String, View>, name: String, blurb: String) {
        val heading = sectionTitle(name)
        anchors[name] = heading
        root.addView(heading)
        root.addView(sectionBlurb(blurb))
    }

    /** A small tappable pill that scrolls to a section. */
    private fun chip(text: String, onClick: () -> Unit): TextView {
        val tv = TextView(this)
        tv.text = text.uppercase()
        tv.textSize = 12.5f
        tv.typeface = look.typeface
        tv.setTextColor(look.keyText)
        tv.gravity = Gravity.CENTER
        tv.minHeight = dp(40)
        tv.setPadding(dp(14), 0, dp(14), 0)
        tv.background = look.keyBackground(density, false, 3, 3, 10)
        tv.setOnClickListener { onClick() }
        return tv
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    } catch (e: Exception) {
        ""
    }
}
