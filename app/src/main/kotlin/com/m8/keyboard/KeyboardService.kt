// app/src/main/kotlin/com/m8/keyboard/KeyboardService.kt
package com.m8.keyboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.InputMethodSubtype
import android.view.inputmethod.InputConnection
import android.widget.LinearLayout
import android.widget.Toast
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import predictive.Contractions
import predictive.PredictiveEngine
import predictive.KeypadMap
import predictive.PredictiveSession
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** When a keyboard view was last touched; lets the service tell its own cursor moves from taps in the text. */
object KeyTouch {
    @Volatile var at = 0L
}

/**
 * The keyboard service. Two layouts: the number pad and a plain QWERTY keyboard.
 *
 * Predictive mode: digits go to [PredictiveSession] and the best word is shown as composing text.
 * Multi-tap mode: repeated presses cycle letters (then the digit) with a timeout.
 * Holding a number key types the digit and keeps cycling: hold 7, tap 4 more times for S.
 *
 * Editing gestures: slide along the space key to move the cursor; slide left from backspace to
 * select text and let go to delete it; the paste key inserts the clipboard. With nothing being
 * typed, the suggestion strip offers the words that usually follow the previous word; holding a
 * suggestion removes it.
 */
class KeyboardService :
    InputMethodService(),
    NumberPadView.Listener,
    QwertyKeypadView.Listener,
    EmojiKeyboardView.Listener,
    NotepadView.Listener {

    private enum class CaseMode { LOWER, CAP_NEXT, UPPER }
    private enum class InputMode { PREDICTIVE, MULTI_TAP }

    // The dictionary (about 40,000 words) and the user's saved words are read on a background thread, so the keyboard
    // can appear straight away. [engineOrNull] and [sessionOrNull] stay null until that has finished and been picked
    // up (see [adoptEngine]). Anything that needs the engine just asks for [engine] or [session], which waits for the
    // load if it is still running (no worse than loading on the main thread, and only if someone types very early);
    // the start-up paths use the OrNull versions so they never wait.
    private var engineOrNull: PredictiveEngine? = null
    private var sessionOrNull: PredictiveSession? = null
    private val engine: PredictiveEngine get() = engineOrNull ?: adoptEngine()
    private val session: PredictiveSession
        get() {
            if (sessionOrNull == null) adoptEngine()
            return sessionOrNull!!
        }

    /** True while a word is being typed in predictive mode. False (without waiting) if the dictionary is still loading. */
    private val composing: Boolean get() = sessionOrNull?.isComposing == true
    private var engineLoad: Future<PredictiveEngine>? = null
    private var loadGeneration = 0
    private val loader = Executors.newSingleThreadExecutor { task ->
        Thread(task, "txtm8-dictionary").apply { isDaemon = true }
    }
    private lateinit var store: UserDataStore
    private val uiHandler = Handler(Looper.getMainLooper())

    private var settings = KeyboardSettings()
    private var kbTheme = KeyboardTheme.DARK
    private var padView: NumberPadView? = null
    private var qwertyView: QwertyKeypadView? = null
    private var emojiView: EmojiKeyboardView? = null
    private var shownView: View? = null
    private var host: LinearLayout? = null  // holds the notepad (when open) above the keyboard view

    // the notepad: while it is open the keyboard types into it instead of the app (see getCurrentInputConnection)
    private var notepadView: NotepadView? = null
    private var notepadOpen = false
    private var notepadFocused = true       // while the notepad is open: true = typing goes into it, false = into the app
    private var appSelectionQuietUntil = 0L // the app's cursor moves on its own just after we write to it: not a tap
    private var notesDirty = false
    private val notesStore by lazy { NotesStore(this) }
    private val notesSaveTask = Runnable { saveNotesNow() }

    private var emojiOpen = false       // the emoji page is showing (over either layout)
    private var fullKeyboard = false    // QWERTY layout showing
    private var userFull = false        // the user's own choice of layout
    private var caseMode = CaseMode.LOWER
    private var userMode = InputMode.PREDICTIVE
    private var forceMultiTap = false   // e.g. password fields
    private var digitsOnly = false      // number / phone fields
    private var learningEnabled = true

    // multi-tap state
    private var mtKey: Char? = null
    private var mtIndex = 0
    private val mtTimeout = Runnable { commitMultiTap() }

    // double-tap space -> ". "
    private var spaceTapAt = 0L

    // the space added after a tapped suggestion: punctuation typed next takes it back
    private var autoSpace = false
    private var autoSpaceAt = 0L
    private var mtDroppedSpace = false // the pending multi-tap punctuation took the automatic space back

    // next-word suggestions on show (dictionary forms), and backspace slide-to-select progress
    private var nextWords: List<String> = emptyList()
    private var slideSelected = 0

    // saving learned data
    private var lastSaved = 0
    private val saveTask = Runnable { saveNow() }
    private var clearToken = 0L

    private val mode: InputMode
        get() = if (forceMultiTap) InputMode.MULTI_TAP else userMode

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate() {
        super.onCreate()
        store = UserDataStore(this)
        settings = KeyboardSettings.load(this)
        kbTheme = KeyboardTheme.resolve(this, settings.theme, settings.p5Accent, settings.custom)
        userFull = settings.defaultQwerty
        userMode = startModeOf(settings)
        clearToken = getSharedPreferences(KeyboardSettings.PREFS, MODE_PRIVATE)
            .getLong(KeyboardSettings.KEY_CLEAR_TOKEN, 0L)
        publishLanguage()
        loadEngine()
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(mtTimeout)
        uiHandler.removeCallbacks(saveTask)
        saveNow()
        saveNotesNow()
        // Let a save that is still queued or running finish before the service goes (it is a small file).
        loader.shutdown()
        try {
            loader.awaitTermination(1, java.util.concurrent.TimeUnit.SECONDS)
        } catch (ex: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        super.onDestroy()
    }

    /**
     * Tells Android which English the keyboard is using, so the language shown for it in the phone's keyboard settings
     * (Languages and input) matches the dictionary in use. Only asks when it has changed.
     */
    private fun publishLanguage() {
        val uk = settings.ukDictionary
        val locale = if (uk) "en_GB" else "en_US"
        val prefs = getSharedPreferences(KeyboardSettings.PREFS, MODE_PRIVATE)
        if (prefs.getString(KEY_PUBLISHED_LANGUAGE, null) == locale) return
        try {
            val subtype = InputMethodSubtype.InputMethodSubtypeBuilder()
                .setSubtypeNameResId(if (uk) R.string.language_en_gb else R.string.language_en_us)
                .setSubtypeLocale(locale)
                .setSubtypeMode("keyboard")
                .setIsAsciiCapable(true)
                .build()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.setAdditionalInputMethodSubtypes(ComponentName(this, KeyboardService::class.java).flattenToShortString(), arrayOf(subtype))
            prefs.edit().putString(KEY_PUBLISHED_LANGUAGE, locale).apply()
        } catch (e: Exception) {
            // Best effort: the dictionary still works if the phone does not show the language.
        }
    }

    /** Starts reading the dictionary and the user's saved words in the background. */
    private fun loadEngine() {
        engineOrNull = null
        sessionOrNull = null
        val generation = ++loadGeneration
        val uk = settings.ukDictionary // read here, on the main thread, so the load uses the spelling chosen now
        engineLoad = loader.submit(
            Callable {
                val e = PredictiveEngine()
                try {
                    assets.open("dictionaries/en.txt").use { e.loadFrom(it, uk) } // one file: both spellings and the capitals
                } catch (ex: Exception) {
                    e.build() // no dictionary packaged: start empty, user words still work
                }
                for ((w, s) in Contractions.WORDS) e.add(w, s) // only adds the ones the dictionary lacks
                store.load(e)
                uiHandler.post { onEngineLoaded(generation) }
                e
            },
        )
    }

    /** The background load has finished: start using the engine and show the suggestions that were waiting for it. */
    private fun onEngineLoaded(generation: Int) {
        if (generation != loadGeneration || engineOrNull != null) return
        adoptEngine()
        refreshUi()
    }

    /** Takes the loaded engine into use, waiting for the load if it is still running. */
    private fun adoptEngine(): PredictiveEngine {
        val loaded = try {
            engineLoad?.get()
        } catch (ex: Exception) {
            null
        } ?: PredictiveEngine().also { it.build() }
        engineOrNull = loaded
        val s = PredictiveSession(loaded)
        s.learning = settings.learnWords
        sessionOrNull = s
        lastSaved = loaded.changeCount
        return loaded
    }

    override fun onCreateInputView(): View {
        val v = currentView()
        shownView = v
        val h = LinearLayout(this)
        h.orientation = LinearLayout.VERTICAL
        detach(v)
        h.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val np = notepadView
        if (notepadOpen && np != null) {
            detach(np)
            h.addView(np, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        host = h
        refreshUi()
        return h
    }

    private fun detach(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
    }

    /** The notepad, while it is open, takes everything the keyboard types; otherwise it is the app's text field. */
    override fun getCurrentInputConnection(): InputConnection? {
        val np = notepadView
        return if (notepadOpen && notepadFocused && np != null) np.connection else super.getCurrentInputConnection()
    }

    /** The user tapped in the app's text field while the notepad is showing: typing goes to the app until the note is tapped. */
    private fun focusApp() {
        if (!notepadOpen || !notepadFocused) return
        commitWord() // into the note: it is still the current connection
        resetState()
        notepadFocused = false
        notepadView?.setFocused(false)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    @Suppress("DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        focusApp()
    }

    /** The app's own text field, even while the notepad is open. */
    private fun appConnection(): InputConnection? = super.getCurrentInputConnection()

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (!restarting) closeNotepad() // a new text field: the notepad closes (its notes are saved)
        resetState()
        reloadSettings()
        sessionOrNull?.learning = settings.learnWords
        emojiOpen = false

        val type = info.inputType
        val cls = type and InputType.TYPE_MASK_CLASS
        val variation = type and InputType.TYPE_MASK_VARIATION
        digitsOnly = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
        val isPassword = cls == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            )
        forceMultiTap = isPassword
        learningEnabled = !isPassword
        fullKeyboard = (userFull || isPassword) && !digitsOnly
        caseMode = if (settings.autoCap && cursorWantsCaps(type)) CaseMode.CAP_NEXT else CaseMode.LOWER

        if (shownView != null) showView()
        padView?.showSymbols(false)
        refreshUi()
    }

    override fun onFinishInput() {
        closeNotepad()
        commitWord()
        saveNow()
        super.onFinishInput()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (notepadOpen && notepadFocused) {
            // The app's cursor is not the one being typed at. If it moved on its own, the user tapped in the app.
            val moved = newSelStart != oldSelStart || newSelEnd != oldSelEnd
            if (!moved || SystemClock.uptimeMillis() < appSelectionQuietUntil) return
            focusApp()
            return
        }
        val busy = composing || mtKey != null
        if (busy && candidatesEnd >= 0 && (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)) {
            // The cursor moved away from our word: drop our state.
            resetState()
            currentInputConnection?.finishComposingText()
            refreshUi()
        } else if (!busy) {
            // A tap in the text: the cursor moved on its own, with no key touched just before. Cheap checks first,
            // so ordinary typing never reaches the text lookups.
            if (settings.tapReopen && newSelStart == newSelEnd && newSelStart != oldSelStart &&
                candidatesStart < 0 && !fullKeyboard && !emojiOpen && mode == InputMode.PREDICTIVE &&
                SystemClock.uptimeMillis() - KeyTouch.at > TAP_QUIET_MS && reopenWordAtCursor(newSelStart)
            ) {
                refreshUi()
                return
            }
            refreshUi() // the cursor moved or the text changed: the next-word suggestions may differ
        }
    }

    // ---------------------------------------------------------------- views & settings

    private fun currentView(): View {
        return if (emojiOpen) {
            emojiView ?: EmojiKeyboardView(this, this, settings, kbTheme).also { emojiView = it }
        } else if (fullKeyboard) {
            qwertyView ?: QwertyKeypadView(this, this, settings, kbTheme).also { qwertyView = it }
        } else {
            padView ?: NumberPadView(this, this, settings, kbTheme).also { padView = it }
        }
    }

    private fun showView() {
        val v = currentView()
        if (shownView !== v) {
            val h = host
            if (h == null) {
                setInputView(v)
            } else {
                shownView?.let { h.removeView(it) }
                detach(v)
                h.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            shownView = v
        }
    }

    private fun reloadSettings() {
        val s = KeyboardSettings.load(this)
        val th = KeyboardTheme.resolve(this, s.theme, s.p5Accent, s.custom)
        val dictionaryChanged = s.ukDictionary != settings.ukDictionary
        if (s != settings || th !== kbTheme) {
            // A changed default applies at once; otherwise a layout or mode chosen while typing is kept.
            if (s.defaultQwerty != settings.defaultQwerty) userFull = s.defaultQwerty
            if (s.startMode != settings.startMode) userMode = startModeOf(s)
            closeNotepad() // it is drawn in the old theme; opening it again builds it afresh
            notepadView = null
            settings = s
            kbTheme = th
            publishLanguage()
            padView = null
            qwertyView = null
            emojiView = null
        }
        val token = getSharedPreferences(KeyboardSettings.PREFS, MODE_PRIVATE)
            .getLong(KeyboardSettings.KEY_CLEAR_TOKEN, 0L)
        if (token != clearToken) {
            // "Clear learned words" was pressed in the settings screen.
            clearToken = token
            uiHandler.removeCallbacks(saveTask)
            loadEngine()
        } else if (dictionaryChanged) {
            // The English spelling was changed in the settings screen: save what has been learned, then read the other word list.
            uiHandler.removeCallbacks(saveTask)
            saveNow()
            loadEngine()
        }
    }

    private fun startModeOf(s: KeyboardSettings): InputMode =
        if (s.startMode == KeyboardSettings.START_MULTI_TAP) InputMode.MULTI_TAP else InputMode.PREDICTIVE

    private fun openEmoji() {
        commitWord()
        spaceTapAt = 0L
        autoSpace = false
        emojiOpen = true
        showView()
        refreshUi()
    }

    private fun closeEmoji() {
        emojiOpen = false
        showView()
        refreshUi()
    }

    private fun switchLayout(full: Boolean) {
        commitWord()
        fullKeyboard = full
        userFull = full
        showView()
        refreshUi()
    }

    // ---------------------------------------------------------------- number pad events

    override fun onKeypadKey(key: Char) {
        if (key != '#') pulse()
        val hadAutoSpace = takeAutoSpace()
        if (digitsOnly) {
            currentInputConnection?.commitText(key.toString(), 1)
            return
        }
        if (key != '0') spaceTapAt = 0L
        when (key) {
            '1' -> {
                if (mtKey != '1') {
                    commitWord()
                    // . , ? ! right after a tapped suggestion sit against the word, not after its space
                    if (hadAutoSpace) mtDroppedSpace = removeAutoSpace()
                }
                multiTapPress('1')
            }
            in '2'..'9' -> onLetterKey(key)
            '0' -> onSpace()
            '*' -> onStar()
            '#' -> cycleCase()
        }
        refreshUi()
    }

    override fun onKeypadLongKey(key: Char) {
        spaceTapAt = 0L
        autoSpace = false
        if (key.isDigit()) pulse()
        if (digitsOnly) {
            currentInputConnection?.commitText(key.toString(), 1)
            return
        }
        when {
            key == '#' -> {
                commitWord()
                userMode = if (userMode == InputMode.PREDICTIVE) InputMode.MULTI_TAP else InputMode.PREDICTIVE
            }
            key == '*' -> {
                commitWord()
                padView?.showSymbols(true)
            }
            key == '0' -> {
                commitWord()
                currentInputConnection?.commitText("0", 1)
            }
            key.isDigit() -> startDigitCycle(key)
        }
        refreshUi()
    }

    override fun onKeypadBackspace() = doBackspace()

    override fun onKeypadBackspaceSlide(steps: Int) {
        pulse()
        slideSelect(steps)
    }

    override fun onKeypadBackspaceSlideEnd(delete: Boolean) = endSlideSelect(delete)

    override fun onKeypadBackspaceFlick() = deleteWordBack()

    /**
     * The 1 key was held on past the long press that typed a 1: take the 1 back and open the symbol page, the
     * same one holding * opens. Does nothing if that 1 is not still the pending character.
     */
    override fun onKeypadOneHeld() {
        if (digitsOnly || mtKey != '1') return
        uiHandler.removeCallbacks(mtTimeout)
        currentInputConnection?.setComposingText("", 1)
        mtKey = null
        mtIndex = 0
        mtDroppedSpace = false
        padView?.showSymbols(true)
        refreshUi()
    }

    /** The 0 key held for twice the time it takes to type a 0: opens the notepad. */
    override fun onKeypadZeroHeld() {
        if (notepadOpen) {
            // Holding 0 again, with the notepad showing, closes it. The 0 that the hold typed went to whichever field has focus.
            val typedInto = currentInputConnection
            if (typedInto?.getTextBeforeCursor(1, 0)?.toString() == "0") typedInto.deleteSurroundingText(1, 0)
            closeNotepad()
            return
        }
        if (digitsOnly || emojiOpen) return
        // Holding the key typed a 0 first (see onKeypadLongKey); take it back.
        val app = appConnection()
        if (app?.getTextBeforeCursor(1, 0)?.toString() == "0") app.deleteSurroundingText(1, 0)
        openNotepad()
    }

    override fun onKeypadNotepad() = openNotepad()

    override fun onKeypadEnter() = doEnter()

    override fun onKeypadCursorMove(steps: Int, startDirection: Int) {
        pulse()
        moveCursor(steps, startDirection)
    }

    override fun onKeypadPaste() = pasteClipboard()

    override fun onKeypadCopy() = copySelection()

    override fun onKeypadPasteSlide(steps: Int, startDirection: Int) {
        pulse()
        selectFromPasteKey(steps, startDirection)
    }

    override fun onKeypadSettings() = openSettings()

    override fun onKeypadCandidateLong(index: Int) = removeSuggestion(index)

    /** Tapping a suggestion types that word and a space after it. */
    override fun onKeypadCandidate(index: Int) {
        spaceTapAt = 0L
        autoSpace = false
        if (mode == InputMode.MULTI_TAP) {
            acceptTypedWord() // the strip shows the word typed so far; tapping it teaches the keyboard
            return
        }
        if (!composing) {
            acceptNextWord(index)
            return
        }
        pulse()
        session.select(index)
        commitWord()
        addSuggestionSpace()
        updateAutoCap()
        refreshUi()
    }

    override fun onKeypadSymbol(symbol: String) {
        spaceTapAt = 0L
        val hadAutoSpace = takeAutoSpace()
        pulse()
        commitWord()
        if (hadAutoSpace && symbol.firstOrNull()?.let { it in AUTO_SPACE_PUNCTUATION } == true) removeAutoSpace()
        currentInputConnection?.commitText(symbol, 1)
        refreshUi()
    }

    override fun onKeypadQwerty() = switchLayout(true)

    override fun onKeypadEmoji() = openEmoji()

    // ---------------------------------------------------------------- QWERTY events

    override fun onQwertyText(text: String, isLetter: Boolean) {
        val ic = currentInputConnection ?: return
        spaceTapAt = 0L
        val hadAutoSpace = takeAutoSpace()
        pulse()
        if (isLetter) {
            ic.commitText(caseAdjust(text), 1)
            if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        } else {
            if (hadAutoSpace && text.firstOrNull()?.let { it in AUTO_SPACE_PUNCTUATION } == true) removeAutoSpace()
            ic.commitText(text, 1)
        }
        refreshUi()
    }

    override fun onQwertySpace() {
        autoSpace = false
        pulse()
        fixContraction()
        if (fullKeyboard) learnTrailingWord() // not when the space comes from the emoji page over the number pad
        insertSpace()
        updateAutoCap()
        refreshUi()
    }

    override fun onQwertyBackspace() = doBackspace()

    override fun onQwertyBackspaceSlide(steps: Int) {
        pulse()
        slideSelect(steps)
    }

    override fun onQwertyBackspaceSlideEnd(delete: Boolean) = endSlideSelect(delete)

    override fun onQwertyBackspaceFlick() = deleteWordBack()

    override fun onQwertyCursorMove(steps: Int, startDirection: Int) {
        pulse()
        moveCursor(steps, startDirection)
    }

    override fun onQwertyPaste() = pasteClipboard()

    override fun onQwertyCopy() = copySelection()

    override fun onQwertyPasteSlide(steps: Int, startDirection: Int) {
        pulse()
        selectFromPasteKey(steps, startDirection)
    }

    override fun onQwertySettings() = openSettings()

    override fun onQwertyEnter() = doEnter()

    override fun onQwertyShift() {
        cycleCase()
        refreshUi()
    }

    override fun onQwertyPad() = switchLayout(false)

    override fun onQwertyEmoji() = openEmoji()

    override fun onQwertyNotepad() = openNotepad()

    // ---------------------------------------------------------------- notepad

    private fun openNotepad() {
        if (digitsOnly || notepadOpen) return
        commitWord()
        spaceTapAt = 0L
        autoSpace = false
        resetState()
        appSelectionQuietUntil = SystemClock.uptimeMillis() + APP_SELECTION_QUIET_MS // the word just committed moves the app's cursor
        notepadFocused = true
        val np = notepadView ?: NotepadView(this, this, settings, kbTheme).also { notepadView = it }
        np.setFocused(true)
        np.load(notesStore.load())
        notesDirty = false
        host?.let { h ->
            detach(np)
            h.addView(np, 0, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        notepadOpen = true
        padView?.showSymbols(false)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    private fun closeNotepad() {
        if (!notepadOpen) return
        commitWord() // into the notepad: it is still the current connection
        resetState()
        saveNotesNow()
        notepadOpen = false
        notepadView?.let { host?.removeView(it) }
        spaceTapAt = 0L
        autoSpace = false
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    /** Writes the notes if they changed. The text is built here, on the main thread; the file write is on the background thread. */
    private fun saveNotesNow() {
        uiHandler.removeCallbacks(notesSaveTask)
        if (!notesDirty) return
        val np = notepadView ?: return
        notesDirty = false
        val state = np.state()
        val text = notesStore.encode(state.notes, state.active)
        if (loader.isShutdown) notesStore.write(text) else loader.execute { notesStore.write(text) }
    }

    override fun onNotepadBeforeChange() {
        commitWord()
        spaceTapAt = 0L
        autoSpace = false
    }

    override fun onNotepadMoved() {
        spaceTapAt = 0L
        autoSpace = false
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    override fun onNotepadEdited() {
        notesDirty = true
        uiHandler.removeCallbacks(notesSaveTask)
        uiHandler.postDelayed(notesSaveTask, NOTES_SAVE_DELAY_MS)
    }

    override fun onNotepadToApp() = focusApp()

    override fun onNotepadFocus() {
        if (!notepadOpen || notepadFocused) return
        // Back to the note from the app: finish the word in the app first, then type into the note.
        commitWord()
        resetState()
        spaceTapAt = 0L
        autoSpace = false
        notepadFocused = true
        notepadView?.setFocused(true)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    /** A tap put the cursor in the note: a dictionary word under it comes back as the word being typed, as in the app. */
    override fun onNotepadTapped() {
        val np = notepadView ?: return
        if (!notepadOpen || !notepadFocused || composing) return
        if (!settings.tapReopen || fullKeyboard || emojiOpen || mode != InputMode.PREDICTIVE) return
        if (reopenWordAtCursor(np.cursor())) refreshUi()
    }

    override fun onNotepadInsert(text: String) {
        if (text.isEmpty()) return
        commitWord()
        spaceTapAt = 0L
        autoSpace = false
        appSelectionQuietUntil = SystemClock.uptimeMillis() + APP_SELECTION_QUIET_MS
        appConnection()?.commitText(text, 1)
    }

    override fun onNotepadHide() = closeNotepad()

    // ---------------------------------------------------------------- emoji page events

    override fun onEmojiText(text: String) {
        val ic = currentInputConnection ?: return
        spaceTapAt = 0L
        autoSpace = false
        pulse()
        commitWord()
        ic.commitText(text, 1)
        refreshUi()
    }

    override fun onEmojiBack() = closeEmoji()

    override fun onEmojiSpace() = onQwertySpace()

    override fun onEmojiBackspace() = doBackspace()

    override fun onEmojiBackspaceSlide(steps: Int) {
        pulse()
        slideSelect(steps)
    }

    override fun onEmojiBackspaceSlideEnd(delete: Boolean) = endSlideSelect(delete)

    override fun onEmojiBackspaceFlick() = deleteWordBack()

    override fun onEmojiEnter() = doEnter()

    // ---------------------------------------------------------------- key actions

    private fun onLetterKey(key: Char) {
        if (mode == InputMode.MULTI_TAP || mtKey == key) {
            // mtKey == key: continuing a hold-to-type-digit cycle, even in predictive mode
            multiTapPress(key)
        } else {
            commitMultiTap() // a pending punctuation mark or digit, if any
            if (!composing) session.previousWord = previousWordBefore(currentInputConnection)
            session.pressDigit(key)
            showComposing()
        }
    }

    private fun onSpace() {
        commitWord()
        // Multi-tap words are only learned when tapped in the strip (see acceptTypedWord), not by being typed.
        if (mode == InputMode.MULTI_TAP) fixContraction()
        insertSpace()
        updateAutoCap()
    }

    /** * = next candidate while composing; otherwise open the symbol picker. */
    private fun onStar() {
        if (mode == InputMode.PREDICTIVE && composing) {
            session.next()
            showComposing()
        } else {
            commitWord()
            padView?.showSymbols(true)
        }
    }

    /** # (and the QWERTY shift key) cycle abc -> Abc -> ABC. */
    private fun cycleCase() {
        caseMode = when (caseMode) {
            CaseMode.LOWER -> CaseMode.CAP_NEXT
            CaseMode.CAP_NEXT -> CaseMode.UPPER
            CaseMode.UPPER -> CaseMode.LOWER
        }
        if (composing) showComposing()
    }

    /** Hold a number key: type the digit and carry on cycling (hold 7, tap 4 more times -> S). */
    private fun startDigitCycle(key: Char) {
        commitWord()
        val symbols = symbolsFor(key)
        mtKey = key
        mtIndex = symbols.lastIndex // the digit is the last item in the cycle
        currentInputConnection?.setComposingText(symbols[mtIndex].toString(), 1)
        uiHandler.removeCallbacks(mtTimeout)
        uiHandler.postDelayed(mtTimeout, settings.multiTapMs.toLong())
    }

    private fun doBackspace() {
        val ic = currentInputConnection ?: return
        pulse()
        spaceTapAt = 0L
        autoSpace = false
        when {
            mtKey != null -> {
                uiHandler.removeCallbacks(mtTimeout)
                // cancelling punctuation that took the automatic space back gives the space back
                ic.setComposingText(if (mtDroppedSpace) " " else "", 1)
                if (mtDroppedSpace) ic.finishComposingText()
                mtDroppedSpace = false
                mtKey = null
                mtIndex = 0
            }
            mode == InputMode.PREDICTIVE && composing -> {
                session.backspace()
                showComposing()
            }
            tryReopenWord(ic) -> Unit
            else -> sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
        }
        refreshUi()
    }

    /**
     * A fast flick left from backspace: deletes the whole word before the cursor. A word being typed goes
     * entirely; otherwise spaces just before the cursor are taken along with the word (or the run of punctuation)
     * in front of them. With text selected, the selection is deleted instead.
     */
    private fun deleteWordBack() {
        val ic = currentInputConnection ?: return
        pulse()
        spaceTapAt = 0L
        autoSpace = false
        slideSelected = 0
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
            updateAutoCap()
            refreshUi()
            return
        }
        if (mtKey != null) {
            // a multi-tap character still being cycled goes first; the word it belonged to follows below
            uiHandler.removeCallbacks(mtTimeout)
            ic.setComposingText(if (mtDroppedSpace) " " else "", 1)
            if (mtDroppedSpace) ic.finishComposingText()
            mtDroppedSpace = false
            mtKey = null
            mtIndex = 0
        }
        if (composing) {
            // the word being typed is the word before the cursor
            session.cancel()
            ic.setComposingText("", 1)
        } else {
            val before = ic.getTextBeforeCursor(80, 0)?.toString().orEmpty()
            val spaces = before.takeLastWhile { it.isWhitespace() }.length
            val rest = before.dropLast(spaces)
            val wordLength = if (rest.isEmpty()) 0 else if (isWordChar(rest.last())) {
                rest.takeLastWhile { isWordChar(it) }.length
            } else {
                rest.takeLastWhile { !isWordChar(it) && !it.isWhitespace() }.length
            }
            val total = spaces + wordLength
            if (total == 0) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) // nothing before the cursor on this line to take
            } else {
                ic.deleteSurroundingText(total, 0)
            }
        }
        updateAutoCap()
        refreshUi()
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '\'' || c == '_'

    private fun doEnter() {
        spaceTapAt = 0L
        autoSpace = false
        commitWord()
        if (fullKeyboard || mode == InputMode.MULTI_TAP) fixContraction()
        if (fullKeyboard) learnTrailingWord() // the full keyboard has no strip, so typed words are learned as they are finished
        if (notepadOpen && notepadFocused) {
            // In the notepad, Enter is a new line (not the app's Go or Send).
            currentInputConnection?.commitText("\n", 1)
            if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
            updateAutoCap()
            refreshUi()
            return
        }
        val info = currentInputEditorInfo
        val ic = currentInputConnection
        if (info != null && ic != null) {
            val action = info.imeOptions and EditorInfo.IME_MASK_ACTION
            val noEnterAction = (info.imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
            if (!noEnterAction &&
                action != EditorInfo.IME_ACTION_NONE &&
                action != EditorInfo.IME_ACTION_UNSPECIFIED
            ) {
                ic.performEditorAction(action)
            } else {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
            }
        }
        updateAutoCap()
        refreshUi()
    }

    /**
     * Slide along space: move the cursor [steps] characters (negative = left). With text selected
     * it moves one end of the selection instead: a slide that started leftwards controls the
     * left end (left grows the selection, right shrinks it), and one that started rightwards
     * controls the right end (right grows it, left shrinks it).
     */
    private fun moveCursor(steps: Int, startDirection: Int) {
        if (steps == 0) return
        val ic = currentInputConnection ?: return
        autoSpace = false
        // With text selected, sliding grows the selection (left or right) instead of moving the cursor.
        if (!ic.getSelectedText(0).isNullOrEmpty()) {
            if (!moveSelectionEdge(ic, steps, startDirection, allowEmpty = false)) {
                sendShiftArrow(ic, if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT, abs(steps))
            }
            return
        }
        commitWord() // finish any word in progress; the cursor is about to leave it
        spaceTapAt = 0L
        val code = if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
        ic.beginBatchEdit()
        repeat(abs(steps)) { sendDownUpKeyEvents(code) }
        ic.endBatchEdit()
    }

    /**
     * Moves one end of the selection by [steps] characters (negative = left, positive = right):
     * the left end when [edge] is negative, the right end otherwise. The two ends never cross.
     * With [allowEmpty] false the selection keeps at least one character, and nothing happens if
     * there is no selection; with it true a bare cursor counts as an empty selection, so a
     * selection can start from the cursor and shrink back to it. Returns false if the editor will
     * not tell us where its text is.
     */
    private fun moveSelectionEdge(ic: InputConnection, steps: Int, edge: Int, allowEmpty: Boolean): Boolean {
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0) ?: return false
        val length = extracted.text?.length ?: return false
        var start = min(extracted.selectionStart, extracted.selectionEnd)
        var end = max(extracted.selectionStart, extracted.selectionEnd)
        if (start == end && !allowEmpty) return false
        val least = if (allowEmpty) 0 else 1
        if (edge < 0) start = (start + steps).coerceIn(0, end - least) else end = (end + steps).coerceIn(start + least, length)
        ic.setSelection(extracted.startOffset + start, extracted.startOffset + end)
        return true
    }

    /**
     * Hold paste and slide: starts a selection from the cursor (or moves an end of the current
     * one). Sliding left from the start controls the left end, sliding right the right end.
     */
    private fun selectFromPasteKey(steps: Int, startDirection: Int) {
        val ic = currentInputConnection ?: return
        autoSpace = false
        spaceTapAt = 0L
        commitWord() // finish any word in progress: the selection starts at the cursor after it
        if (!moveSelectionEdge(ic, steps, startDirection, allowEmpty = true)) {
            sendShiftArrow(ic, if (steps < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT, abs(steps))
        }
    }

    /** Hold paste (and let go): copies the selected text. */
    private fun copySelection() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        if (selected.isEmpty()) {
            Toast.makeText(this, "Select some text to copy it", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("", selected))
        // Android 13 and later shows its own "copied" confirmation.
        if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    /** The cog on the symbol pages: opens the keyboard's settings. */
    private fun openSettings() {
        commitWord()
        startActivity(Intent(this, SetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        requestHideSelf(0)
    }

    /** The space after a tapped suggestion, unless the setting for it is off. */
    private fun addSuggestionSpace() {
        if (!settings.spaceAfterSuggestion) return
        // Correcting a word in the middle of a sentence: a space already follows it, so none is added and the
        // cursor stays right after the word, in front of that space (punctuation then lands against the word).
        if (currentInputConnection?.getTextAfterCursor(1, 0)?.toString() == " ") return
        insertSpace()
        markAutoSpace()
    }

    /** Remembers that the space just typed was added automatically (after a tapped suggestion). */
    private fun markAutoSpace() {
        autoSpace = true
        autoSpaceAt = SystemClock.uptimeMillis()
    }

    /** True if the last thing typed was an automatic space, a moment ago. Either way, forgets it. */
    private fun takeAutoSpace(): Boolean {
        val fresh = autoSpace && SystemClock.uptimeMillis() - autoSpaceAt <= AUTO_SPACE_MS
        autoSpace = false
        return fresh
    }

    /** Takes back the automatic space, if the cursor is still right after it. */
    private fun removeAutoSpace(): Boolean {
        val ic = currentInputConnection ?: return false
        if (ic.getTextBeforeCursor(1, 0)?.toString() != " ") return false
        ic.deleteSurroundingText(1, 0)
        return true
    }

    /**
     * Slide left from backspace: [steps] > 0 selects that many more characters to the left,
     * [steps] < 0 gives characters back. The selection is deleted when the finger lifts.
     */
    private fun slideSelect(steps: Int) {
        val ic = currentInputConnection ?: return
        if (steps > 0) {
            if (slideSelected == 0) commitWord() // finish any word in progress first
            spaceTapAt = 0L
            autoSpace = false
            sendShiftArrow(ic, KeyEvent.KEYCODE_DPAD_LEFT, steps)
            slideSelected += steps
        } else if (steps < 0) {
            repeat(-steps) {
                if (slideSelected > 0) {
                    // Never step right unless something is selected, so the selection cannot flip over.
                    if (ic.getSelectedText(0).isNullOrEmpty()) {
                        slideSelected = 0
                    } else {
                        sendShiftArrow(ic, KeyEvent.KEYCODE_DPAD_RIGHT, 1)
                        slideSelected--
                    }
                }
            }
        }
    }

    private fun endSlideSelect(delete: Boolean) {
        val ic = currentInputConnection
        val moved = slideSelected
        slideSelected = 0
        if (delete && ic != null && moved > 0 && !ic.getSelectedText(0).isNullOrEmpty()) {
            sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) // deletes the selection
            updateAutoCap()
        }
        refreshUi()
    }

    /** Shift + arrow key, [count] times: extends (or shrinks) the selection in the editor. */
    private fun sendShiftArrow(ic: InputConnection, code: Int, count: Int) {
        val now = SystemClock.uptimeMillis()
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        ic.beginBatchEdit()
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SHIFT_LEFT, 0, shift))
        repeat(count) {
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, shift))
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0, shift))
        }
        ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0, 0))
        ic.endBatchEdit()
    }

    /** The paste key: types whatever text is on the clipboard. */
    private fun pasteClipboard() {
        val ic = currentInputConnection ?: return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = clipboard.primaryClip ?: return
        if (clip.itemCount == 0) return
        val text = clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
        if (text.isEmpty()) return
        spaceTapAt = 0L
        autoSpace = false
        pulse()
        commitWord()
        ic.commitText(text, 1)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        updateAutoCap()
        refreshUi()
    }

    /** Tapped a next-word suggestion: type it with a space after it, and learn the pair. */
    private fun acceptNextWord(index: Int) {
        val word = nextWords.getOrNull(index) ?: return
        val ic = currentInputConnection ?: return
        pulse()
        val prev = previousWordBefore(ic)
        ic.commitText(displayWord(word), 1)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        if (learningEnabled && settings.learnWords) {
            engine.learn(word)
            if (prev != null) engine.learnPair(prev, word)
            scheduleSave()
        }
        addSuggestionSpace()
        updateAutoCap()
        refreshUi()
    }

    /**
     * Held a suggestion: forget it. While typing a word, that removes the word from the
     * suggestions for good; on a next-word suggestion it only forgets that word pair.
     */
    private fun removeSuggestion(index: Int) {
        if (composing) {
            val word = session.stripWords.getOrNull(index) ?: return
            if (!engine.removeWord(word)) return
            session.restore(session.digitString) // look the keys up again, without the word
            showComposing()
            Toast.makeText(this, "Removed \"$word\"", Toast.LENGTH_SHORT).show()
        } else {
            val word = nextWords.getOrNull(index) ?: return
            val prev = previousWordBefore(currentInputConnection) ?: return
            if (!engine.forgetPair(prev, word)) return
            Toast.makeText(this, "Forgot \"$prev $word\"", Toast.LENGTH_SHORT).show()
        }
        scheduleSave()
        refreshUi()
    }

    /**
     * DEL right after a dictionary word re-opens it as the composing word, so the candidate
     * strip shows the alternatives. Pressing DEL again then removes keys as usual.
     */
    private fun tryReopenWord(ic: InputConnection): Boolean {
        if (!settings.reopenWord || fullKeyboard || emojiOpen || mode != InputMode.PREDICTIVE) return false
        if (!ic.getSelectedText(0).isNullOrEmpty()) return false
        val before = ic.getTextBeforeCursor(40, 0)?.toString() ?: return false
        val word = before.takeLastWhile { it.isLetter() || it == '\'' }
        if (word.length < 2) return false
        val keys = KeypadMap.encode(word) ?: return false
        val candidates = engine.lookup(keys)
        if (candidates.none { !it.isCompletion && it.word.equals(word, ignoreCase = true) }) return false

        ic.deleteSurroundingText(word.length, 0)
        caseMode = when {
            word.length > 1 && word.all { it.isUpperCase() || it == '\'' } -> CaseMode.UPPER
            word[0].isUpperCase() -> CaseMode.CAP_NEXT
            else -> CaseMode.LOWER
        }
        session.previousWord = previousWordBefore(ic)
        session.restore(keys)
        val idx = session.candidateList.indexOfFirst { it.word.equals(word, ignoreCase = true) }
        if (idx >= 0) session.select(idx)
        showComposing()
        return true
    }

    /**
     * The user tapped into a word in the text box: the whole word around the cursor (start, middle or end) becomes the
     * composing word again, as if they had typed it, so the suggestions return. Does nothing unless the word is a
     * dictionary word, so names, numbers and odd text are left alone.
     */
    private fun reopenWordAtCursor(cursor: Int): Boolean {
        val ic = currentInputConnection ?: return false
        if (!ic.getSelectedText(0).isNullOrEmpty()) return false
        val before = ic.getTextBeforeCursor(30, 0)?.toString() ?: return false
        val after = ic.getTextAfterCursor(30, 0)?.toString() ?: return false
        val head = before.takeLastWhile { it.isLetter() || it == '\'' }.trimStart('\'')
        val tail = after.takeWhile { it.isLetter() || it == '\'' }.trimEnd('\'')
        val word = head + tail
        if (word.length < 2 || word.length > 28) return false
        val keys = KeypadMap.encode(word) ?: return false
        val loaded = engineOrNull ?: return false // still loading: leave the word alone
        if (loaded.lookup(keys).none { !it.isCompletion && it.word.equals(word, ignoreCase = true) }) return false

        // Only plain cases (abc, Abc, ABC): a word like "iPhone" would change if it were typed back in.
        val plainCase = word == word.lowercase() || word == word.lowercase().replaceFirstChar { it.uppercaseChar() } || word == word.uppercase()
        if (!plainCase) return false

        ic.beginBatchEdit()
        try {
            ic.setComposingRegion(cursor - head.length, cursor + tail.length)
            caseMode = when {
                word.all { it.isUpperCase() || it == '\'' } -> CaseMode.UPPER
                word[0].isUpperCase() -> CaseMode.CAP_NEXT
                else -> CaseMode.LOWER
            }
            session.previousWord = PREV_WORD.find(before.dropLast(head.length))?.groupValues?.get(1)?.lowercase()
            session.restore(keys)
            val idx = session.candidateList.indexOfFirst { it.word.equals(word, ignoreCase = true) }
            if (idx >= 0) session.select(idx)
            showComposing()
        } finally {
            ic.endBatchEdit()
        }
        return true
    }

    // ---------------------------------------------------------------- composing / committing

    private fun showComposing() {
        val ic = currentInputConnection ?: return
        if (composing) {
            ic.setComposingText(displayWord(session.displayText), 1)
        } else {
            ic.setComposingText("", 1)
        }
    }

    /** Commits whatever is in progress: a predictive word and/or a pending multi-tap character. */
    private fun commitWord() {
        commitMultiTap()
        if (!composing) return
        val shown = displayWord(session.displayText)
        session.commit() // teaches the engine the dictionary form and the word pair
        currentInputConnection?.commitText(shown, 1)
        if (caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        scheduleSave()
    }

    private fun multiTapPress(key: Char) {
        val symbols = symbolsFor(key)
        if (mtKey == key) {
            mtIndex = (mtIndex + 1) % symbols.length
        } else {
            commitMultiTap()
            mtKey = key
            mtIndex = 0
        }
        val symbol = caseAdjust(symbols[mtIndex].toString())
        // Punctuation that took the automatic space back stays against the word; cycling on to
        // anything else (a bracket, a dash...) puts the space back in front of it.
        val text = if (mtDroppedSpace && symbol.firstOrNull()?.let { it !in AUTO_SPACE_PUNCTUATION } == true) " $symbol" else symbol
        currentInputConnection?.setComposingText(text, 1)
        uiHandler.removeCallbacks(mtTimeout)
        uiHandler.postDelayed(mtTimeout, settings.multiTapMs.toLong())
    }

    private fun commitMultiTap() {
        uiHandler.removeCallbacks(mtTimeout)
        val key = mtKey ?: return
        mtDroppedSpace = false
        currentInputConnection?.finishComposingText()
        mtKey = null
        mtIndex = 0
        if (key != '1' && caseMode == CaseMode.CAP_NEXT) caseMode = CaseMode.LOWER
        refreshUi()
    }

    /**
     * Inserts a space. A second space tapped quickly after the first one (right after a word)
     * turns the pair into ". ", in both layouts.
     */
    private fun insertSpace() {
        val ic = currentInputConnection ?: return
        val now = SystemClock.uptimeMillis()
        if (learningEnabled && settings.doubleSpace && spaceTapAt != 0L && now - spaceTapAt <= DOUBLE_SPACE_MS) {
            val before = ic.getTextBeforeCursor(2, 0)?.toString().orEmpty()
            if (before.length == 2 && before[1] == ' ' && (before[0].isLetterOrDigit() || before[0] in ")]\"'")) {
                ic.deleteSurroundingText(1, 0)
                ic.commitText(". ", 1)
                spaceTapAt = 0L
                return
            }
        }
        ic.commitText(" ", 1)
        spaceTapAt = now
    }

    /**
     * Typing letter by letter (QWERTY / multi-tap): "dont" becomes "don't", "im" becomes "I'm",
     * and so on, when space or enter finishes the word. Capitalisation is kept.
     */
    private fun fixContraction() {
        if (!learningEnabled || !settings.fixContractions) return // not in password fields
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(30, 0)?.toString() ?: return
        val raw = before.takeLastWhile { it.isLetter() }
        if (raw.length < 2) return
        val fixed = Contractions.FIXES[raw.lowercase()] ?: return
        var out = when {
            raw.all { it.isUpperCase() } -> fixed.uppercase()
            raw[0].isUpperCase() -> fixed.replaceFirstChar { it.uppercaseChar() }
            else -> fixed
        }
        if (settings.capitaliseI && fixed.startsWith("i'")) out = out.replaceFirstChar { it.uppercaseChar() }
        ic.deleteSurroundingText(raw.length, 0)
        ic.commitText(out, 1)
    }

    /**
     * Adds the word typed letter by letter before the cursor to the user dictionary, with the word that came before it.
     * A single letter is only added when [deliberate] (tapped in the multi-tap strip), never just from typing it.
     */
    private fun learnTrailingWord(deliberate: Boolean = false) {
        if (!learningEnabled || !settings.learnWords) return
        val before = currentInputConnection?.getTextBeforeCursor(60, 0)?.toString() ?: return
        val raw = before.takeLastWhile { it.isLetter() || it == '\'' }
        val word = raw.trim('\'').lowercase()
        if (word.length < (if (deliberate) 1 else 2)) return
        engine.addUserWord(word)
        val prev = PREV_WORD.find(before.dropLast(raw.length))?.groupValues?.get(1)?.lowercase()
        if (prev != null) engine.learnPair(prev, word)
        scheduleSave()
    }

    /**
     * The word typed letter by letter just before the cursor, for the strip in multi-tap mode; null when there is
     * none to show (no letters yet, learning switched off, or a password or number field).
     */
    private fun typedWord(): String? {
        if (!learningEnabled || !settings.learnWords || digitsOnly) return null
        val before = currentInputConnection?.getTextBeforeCursor(40, 0)?.toString() ?: return null
        val word = before.takeLastWhile { it.isLetter() || it == '\'' }.trim('\'')
        return word.ifEmpty { null }
    }

    /** Multi-tap: tapped the typed word in the strip. It is learned (with the word before it), and a space follows. */
    private fun acceptTypedWord() {
        commitMultiTap() // lock in a letter that is still being cycled
        if (typedWord() == null) return
        pulse()
        fixContraction()
        learnTrailingWord(deliberate = true)
        addSuggestionSpace()
        updateAutoCap()
        refreshUi()
    }

    private fun findNextWords(): List<String> {
        if (!settings.nextWord || digitsOnly || mtKey != null) return emptyList()
        val prev = previousWordBefore(currentInputConnection) ?: return emptyList()
        // Still loading: no suggestions yet; they are shown as soon as the engine is ready.
        return engineOrNull?.nextWords(prev) ?: emptyList()
    }

    private fun previousWordBefore(ic: InputConnection?): String? {
        val before = ic?.getTextBeforeCursor(40, 0)?.toString() ?: return null
        return PREV_WORD.find(before)?.groupValues?.get(1)?.lowercase()
    }

    private fun resetState() {
        uiHandler.removeCallbacks(mtTimeout)
        mtKey = null
        mtIndex = 0
        sessionOrNull?.cancel()
    }

    private fun scheduleSave() {
        val e = engineOrNull ?: return
        if (e.changeCount == lastSaved) return
        uiHandler.removeCallbacks(saveTask)
        uiHandler.postDelayed(saveTask, SAVE_DELAY_MS)
    }

    private fun saveNow() {
        // Nothing is saved while the dictionary is still loading, so the saved words are never overwritten by an empty engine.
        val e = engineOrNull ?: return
        if (e.changeCount == lastSaved) return
        // The engine is read here, on the main thread; only the file write happens on the background thread. That thread
        // does one job at a time, so saves land in order and never overlap with the load.
        val text = e.exportUserData()
        lastSaved = e.changeCount
        if (loader.isShutdown) store.write(text) else loader.execute { store.write(text) }
    }

    // ---------------------------------------------------------------- case & text helpers

    private fun symbolsFor(key: Char): String =
        if (key == '1') ".,?!'-@1" else KeypadMap.keyLetters.getValue(key) + key

    private fun caseAdjust(text: String): String = when (caseMode) {
        CaseMode.LOWER -> text
        CaseMode.CAP_NEXT -> text.replaceFirstChar { it.uppercaseChar() }
        CaseMode.UPPER -> text.uppercase()
    }

    private fun displayWord(w: String): String {
        val base = when {
            settings.capitaliseI && (w == "i" || w.startsWith("i'")) -> w.replaceFirstChar { it.uppercaseChar() }
            else -> engineOrNull?.properForm(w) ?: w // London, Monday, iPhone ...
        }
        return caseAdjust(base)
    }

    private fun cursorWantsCaps(inputType: Int): Boolean {
        if ((inputType and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT) return false
        return (currentInputConnection?.getCursorCapsMode(inputType) ?: 0) != 0
    }

    private fun updateAutoCap() {
        if (!settings.autoCap || caseMode != CaseMode.LOWER) return
        val type = currentInputEditorInfo?.inputType ?: return
        if (cursorWantsCaps(type)) caseMode = CaseMode.CAP_NEXT
    }

    /** Flash the keyboard background in the accent colour (if the setting is on). */
    private fun pulse() {
        padView?.pulse()
        qwertyView?.pulse()
        emojiView?.pulse()
    }

    private fun refreshUi() {
        val caseLabel = when (caseMode) {
            CaseMode.LOWER -> "abc"
            CaseMode.CAP_NEXT -> "Abc"
            CaseMode.UPPER -> "ABC"
        }
        padView?.let { k ->
            // Letters on the keys show the case the next letter will have. While a predictive
            // word is being typed the case is already fixed, so a one-shot capital is not shown.
            k.setUpperCase(
                caseMode == CaseMode.UPPER ||
                    (caseMode == CaseMode.CAP_NEXT && !(mode == InputMode.PREDICTIVE && composing)),
            )
            if (mode == InputMode.MULTI_TAP) {
                // The word typed so far sits in the strip; tap it to teach the keyboard the word.
                nextWords = emptyList()
                val typed = typedWord()
                if (typed != null) k.setCandidates(listOf(typed), 0) else k.setCandidates(emptyList(), -1)
            } else if (!composing) {
                // Nothing being typed: offer the words that usually come next.
                nextWords = findNextWords()
                k.setCandidates(nextWords.map { displayWord(it) }, -1)
            } else {
                nextWords = emptyList()
                val words = session.stripWords.map { displayWord(it) }
                k.setCandidates(
                    if (words.isEmpty()) listOf(displayWord(session.displayText)) else words,
                    session.stripSelected,
                )
            }
            k.setModeLabel("$caseLabel \u00B7 " + if (mode == InputMode.PREDICTIVE) "predict" else "multi")
        }
        qwertyView?.setCase(caseLabel, caseMode != CaseMode.LOWER)
    }

    private companion object {
        private const val TAP_QUIET_MS = 350L // a cursor move this soon after a key touch is our own typing, not a tap
        val PREV_WORD = Regex("([A-Za-z']+) $")
        const val SAVE_DELAY_MS = 4000L
        const val NOTES_SAVE_DELAY_MS = 1500L
        const val APP_SELECTION_QUIET_MS = 600L
        const val KEY_PUBLISHED_LANGUAGE = "published_language"
        const val DOUBLE_SPACE_MS = 500L

        /** How long after a tapped suggestion's automatic space punctuation may still take it back. */
        const val AUTO_SPACE_MS = 10_000L

        /** Punctuation that belongs right against the word before it: stops, and closing brackets and the percent sign. */
        const val AUTO_SPACE_PUNCTUATION = ".,!?;:)]}>%"
    }
}