horns// app/src/main/kotlin/com/m8/keyboard/NotepadView.kt
package com.m8.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.Selection
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputConnection
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

private const val BAR_HEIGHT_DP = 30
private const val NOTE_HEIGHT_DP = 88
private const val MAX_TABS = 30
private const val TAB_LABEL_CHARS = 14
private const val CONFIRM_DELETE_MS = 3000L

/**
 * The notepad that opens above the keyboard: a thin bar of tabs (each labelled with the start of its note) with a +
 * button for a new tab, then the text of the note showing. While it is open the keyboard types into it, through
 * [connection], instead of into the app. Notes are plain text; saving is the service's job (see [Listener]).
 */
class NotepadView(
    context: Context,
    private val listener: Listener,
    private val settings: KeyboardSettings,
    private val theme: KeyboardTheme,
) : LinearLayout(context) {

    interface Listener {
        /** The notepad is about to change the text or move the cursor on its own: finish any word being typed. */
        fun onNotepadBeforeChange()

        /** The cursor was moved by a tap in the note. */
        fun onNotepadMoved()

        /** The text of a note, or the tabs, changed: save soon. */
        fun onNotepadEdited()

        /** Put [text] into the app that the keyboard is typing for. */
        fun onNotepadInsert(text: String)

        fun onNotepadHide()
    }

    private val notes = ArrayList<String>()
    private var active = 0
    private var pendingDelete = false // the x on the showing tab was tapped once and now asks "delete?"
    private val handler = Handler(Looper.getMainLooper())
    private val clearPending = Runnable {
        if (pendingDelete) {
            pendingDelete = false
            rebuildTabs()
        }
    }

    private val ink = readableInk(theme)
    private val tabsRow = LinearLayout(context)
    private val scroller = HorizontalScrollView(context)
    private var activeLabel: TextView? = null

    private val note = NoteView(context, ink, theme.typeface) { before -> if (before) listener.onNotepadBeforeChange() else listener.onNotepadMoved() }

    /** The keyboard types into this while the notepad is open. */
    val connection: InputConnection get() = note.connection

    init {
        orientation = VERTICAL
        setBackgroundColor(theme.background)

        scroller.isHorizontalScrollBarEnabled = false
        scroller.overScrollMode = OVER_SCROLL_NEVER
        tabsRow.orientation = HORIZONTAL
        tabsRow.gravity = Gravity.CENTER_VERTICAL
        scroller.addView(tabsRow, FrameLayout.LayoutParams(WRAP, MATCH))

        val bar = LinearLayout(context)
        bar.orientation = HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(withAlpha(ink, 16))
        bar.addView(scroller, LinearLayout.LayoutParams(0, MATCH, 1f))
        bar.addView(barButton("Insert") { insertIntoApp() }, LinearLayout.LayoutParams(WRAP, MATCH))
        bar.addView(barButton("Hide") { hide() }, LinearLayout.LayoutParams(WRAP, MATCH))
        addView(bar, LinearLayout.LayoutParams(MATCH, dp(BAR_HEIGHT_DP)))

        val area = LinearLayout.LayoutParams(MATCH, dp(NOTE_HEIGHT_DP)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        note.setBackgroundColor(withAlpha(ink, 24))
        addView(note, area)

        note.onChanged = {
            val now = note.text.toString()
            if (active in notes.indices && now != notes[active]) {
                notes[active] = now
                activeLabel?.text = labelFor(now)
                if (pendingDelete) {
                    pendingDelete = false
                    rebuildTabs()
                }
                listener.onNotepadEdited()
            }
        }
        load(NotesState(listOf(""), 0))
    }

    // ---- what the service uses ----

    /** Shows the saved tabs, with the one that was showing last time. */
    fun load(state: NotesState) {
        notes.clear()
        notes.addAll(state.notes.take(MAX_TABS).ifEmpty { listOf("") })
        active = state.active.coerceIn(0, notes.size - 1)
        pendingDelete = false
        rebuildTabs()
        note.setContent(notes[active])
    }

    /** The tabs as they are now (for saving). */
    fun state(): NotesState = NotesState(ArrayList(notes), active)

    // ---- tabs ----

    private fun labelFor(text: String): String {
        val first = text.trimStart().lineSequence().firstOrNull().orEmpty().trim()
        if (first.isEmpty()) return "New"
        return if (first.length > TAB_LABEL_CHARS) first.substring(0, TAB_LABEL_CHARS).trimEnd() + "…" else first
    }

    private fun rebuildTabs() {
        tabsRow.removeAllViews()
        activeLabel = null
        for (i in notes.indices) tabsRow.addView(tabView(i), LinearLayout.LayoutParams(WRAP, MATCH))
        if (notes.size < MAX_TABS) {
            val plus = tabText("+", ink)
            plus.textSize = 16f
            plus.setPadding(dp(14), 0, dp(14), 0)
            plus.contentDescription = "New note"
            plus.setOnClickListener { newTab() }
            tabsRow.addView(plus, LinearLayout.LayoutParams(WRAP, MATCH))
        }
        // keep the showing tab in view
        scroller.post {
            val v = tabsRow.getChildAt(active) ?: return@post
            scroller.smoothScrollTo(max(0, v.left - dp(24)), 0)
        }
    }

    private fun tabView(i: Int): View {
        val tab = LinearLayout(context)
        tab.orientation = HORIZONTAL
        tab.gravity = Gravity.CENTER_VERTICAL
        val showing = i == active
        if (showing) tab.background = tabShape(withAlpha(ink, 48))

        val label = tabText(labelFor(notes[i]), if (showing) ink else withAlpha(ink, 190))
        label.setPadding(dp(10), 0, if (showing) dp(4) else dp(10), 0)
        label.setOnClickListener { if (!showing) switchTo(i) }
        tab.addView(label, LinearLayout.LayoutParams(WRAP, MATCH))
        if (showing) {
            activeLabel = label
            val close = tabText(if (pendingDelete) "Delete?" else "×", ink)
            close.setPadding(dp(6), 0, dp(10), 0)
            if (!pendingDelete) close.textSize = 16f
            close.contentDescription = "Close note"
            close.setOnClickListener { closeActive() }
            tab.addView(close, LinearLayout.LayoutParams(WRAP, MATCH))
        }
        return tab
    }

    private fun tabText(text: String, colour: Int): TextView {
        val tv = TextView(context)
        tv.text = text
        tv.textSize = 12f
        tv.typeface = theme.typeface
        tv.gravity = Gravity.CENTER
        tv.setTextColor(colour)
        tv.maxLines = 1
        return tv
    }

    private fun barButton(label: String, action: () -> Unit): TextView {
        val tv = tabText(if (theme.shoutLabels) label.uppercase() else label, ink)
        tv.setPadding(dp(10), 0, dp(10), 0)
        tv.setOnClickListener {
            settings.feedback(it)
            action()
        }
        return tv
    }

    private fun tabShape(colour: Int): GradientDrawable {
        val r = dp(6).toFloat()
        return GradientDrawable().apply {
            setColor(colour)
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        }
    }

    private fun switchTo(i: Int) {
        if (i == active || i !in notes.indices) return
        settings.feedback(this)
        listener.onNotepadBeforeChange()
        active = i
        pendingDelete = false
        rebuildTabs()
        note.setContent(notes[active])
        listener.onNotepadEdited()
        listener.onNotepadMoved()
    }

    private fun newTab() {
        settings.feedback(this)
        listener.onNotepadBeforeChange()
        notes.add("")
        active = notes.size - 1
        pendingDelete = false
        rebuildTabs()
        note.setContent("")
        listener.onNotepadEdited()
        listener.onNotepadMoved()
    }

    /** The x on the showing tab: an empty note closes at once; one with text asks first ("Delete?", tap again). */
    private fun closeActive() {
        settings.feedback(this)
        if (notes[active].isNotBlank() && !pendingDelete) {
            pendingDelete = true
            rebuildTabs()
            handler.removeCallbacks(clearPending)
            handler.postDelayed(clearPending, CONFIRM_DELETE_MS)
            return
        }
        handler.removeCallbacks(clearPending)
        listener.onNotepadBeforeChange()
        notes.removeAt(active)
        if (notes.isEmpty()) notes.add("")
        active = min(active, notes.size - 1)
        pendingDelete = false
        rebuildTabs()
        note.setContent(notes[active])
        listener.onNotepadEdited()
        listener.onNotepadMoved()
    }

    private fun insertIntoApp() {
        listener.onNotepadBeforeChange()
        // Selected text if there is some, otherwise the whole note.
        val selected = note.selectedText()
        listener.onNotepadInsert(if (selected.isNotEmpty()) selected else note.text.toString())
    }

    private fun hide() {
        handler.removeCallbacks(clearPending)
        listener.onNotepadHide()
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(clearPending)
        super.onDetachedFromWindow()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}

/** How bright a colour looks (0 black to 1 white), as in the web accessibility contrast rules. */
private fun luminance(colour: Int): Double {
    fun channel(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channel(Color.red(colour)) + 0.7152 * channel(Color.green(colour)) + 0.0722 * channel(Color.blue(colour))
}

private fun contrast(a: Int, b: Int): Double {
    val la = luminance(a)
    val lb = luminance(b)
    return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
}

/**
 * The lettering colour for the notepad, which sits on the theme's plain background colour. A theme's key lettering is
 * made for its keys and can match the background (white keys on a white background), so the first of the theme's
 * own colours that can be read on the background is used, and black or white if none can.
 */
private fun readableInk(theme: KeyboardTheme): Int {
    val bg = theme.background
    for (c in intArrayOf(theme.keyText, theme.text, theme.candidateText, theme.subText)) {
        val opaque = c or (0xFF shl 24)
        if (contrast(opaque, bg) >= 4.5) return opaque
    }
    return if (luminance(bg) > 0.4) Color.BLACK else Color.WHITE
}

private fun withAlpha(colour: Int, alpha: Int): Int = Color.argb(alpha, Color.red(colour), Color.green(colour), Color.blue(colour))

/**
 * The note's text area: draws the text, the cursor and any selection itself, and scrolls up and down by dragging.
 * It is not a real text field (Android does not allow one inside a keyboard); the keyboard edits it through [connection].
 */
private class NoteView(
    context: Context,
    private val inkColour: Int,
    face: android.graphics.Typeface,
    private val touched: (before: Boolean) -> Unit, // true: finish the word being typed first; false: the cursor was moved
) : View(context) {

    val text = SpannableStringBuilder()
    var onChanged: (() -> Unit)? = null
    val connection: InputConnection = NoteInputConnection(this)

    private var layout: StaticLayout? = null
    private var layoutWidth = -1
    private var dirty = true
    private var scrollPos = 0
    private var wantCursorVisible = false
    private val density = resources.displayMetrics.density
    private val pad = (8 * density).toInt()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = inkColour
        typeface = face
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
    }
    private val selectionPaint = Paint().apply { color = withAlpha(inkColour, 70) }
    private val cursorPaint = Paint().apply { color = inkColour }
    private val selectionPath = Path()

    private var downY = 0f
    private var lastY = 0f
    private var dragging = false

    init {
        Selection.setSelection(text, 0)
    }

    /** Puts [content] in the note, with the cursor at the end. */
    fun setContent(content: String) {
        text.replace(0, text.length, content)
        BaseInputConnection.removeComposingSpans(text)
        Selection.setSelection(text, text.length)
        scrollPos = 0 // scrolled to the cursor, at the end, when drawn
        contentChanged()
    }

    fun selectedText(): String {
        val a = Selection.getSelectionStart(text)
        val b = Selection.getSelectionEnd(text)
        return if (a < 0 || b < 0 || a == b) "" else text.subSequence(min(a, b), max(a, b)).toString()
    }

    /** Called after anything changes the text or the cursor. */
    fun contentChanged() {
        dirty = true
        wantCursorVisible = true
        invalidate()
        onChanged?.invoke()
    }

    // ---- keys sent by the service (backspace, cursor keys, enter) ----

    private var shiftHeld = false

    fun handleKey(event: KeyEvent) {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_SHIFT_LEFT || code == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            shiftHeld = event.action == KeyEvent.ACTION_DOWN
            return
        }
        if (event.action != KeyEvent.ACTION_DOWN) return
        val anchor = max(Selection.getSelectionStart(text), 0)
        val extent = max(Selection.getSelectionEnd(text), 0)
        val lo = min(anchor, extent)
        val hi = max(anchor, extent)
        when (code) {
            KeyEvent.KEYCODE_DEL -> {
                if (lo != hi) text.delete(lo, hi) else if (lo > 0) text.delete(TextUtils.getOffsetBefore(text, lo), lo)
            }
            KeyEvent.KEYCODE_FORWARD_DEL -> {
                if (lo != hi) text.delete(lo, hi) else if (hi < text.length) text.delete(hi, TextUtils.getOffsetAfter(text, hi))
            }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val left = code == KeyEvent.KEYCODE_DPAD_LEFT
                if ((shiftHeld || event.isShiftPressed)) {
                    val moved = if (left) TextUtils.getOffsetBefore(text, extent) else TextUtils.getOffsetAfter(text, extent)
                    Selection.setSelection(text, anchor, moved)
                } else if (lo != hi) {
                    Selection.setSelection(text, if (left) lo else hi)
                } else {
                    Selection.setSelection(text, if (left) TextUtils.getOffsetBefore(text, lo) else TextUtils.getOffsetAfter(text, lo))
                }
            }
            KeyEvent.KEYCODE_ENTER -> text.replace(lo, hi, "\n")
            else -> return
        }
        contentChanged()
    }

    // ---- drawing ----

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) (NOTE_HEIGHT_DP * density).toInt() else MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        dirty = true
        wantCursorVisible = true
    }

    private fun ensureLayout(): StaticLayout? {
        val w = width - 2 * pad
        if (w <= 0) return null
        if (dirty || layout == null || w != layoutWidth) {
            layout = StaticLayout.Builder.obtain(text, 0, text.length, textPaint, w).setIncludePad(false).build()
            layoutWidth = w
            dirty = false
        }
        return layout
    }

    private fun maxScroll(l: StaticLayout): Int = max(0, l.height - (height - 2 * pad))

    override fun onDraw(canvas: Canvas) {
        val l = ensureLayout() ?: return
        val visible = height - 2 * pad
        val a = Selection.getSelectionStart(text)
        val b = Selection.getSelectionEnd(text)
        if (wantCursorVisible) {
            wantCursorVisible = false
            if (b >= 0) {
                val line = l.getLineForOffset(b)
                if (l.getLineTop(line) < scrollPos) scrollPos = l.getLineTop(line)
                if (l.getLineBottom(line) > scrollPos + visible) scrollPos = l.getLineBottom(line) - visible
            }
        }
        scrollPos = scrollPos.coerceIn(0, maxScroll(l))

        canvas.save()
        canvas.clipRect(0, pad / 2, width, height - pad / 2)
        canvas.translate(pad.toFloat(), (pad - scrollPos).toFloat())
        if (a >= 0 && b >= 0 && a != b) {
            l.getSelectionPath(min(a, b), max(a, b), selectionPath)
            canvas.drawPath(selectionPath, selectionPaint)
        }
        l.draw(canvas)
        if (a >= 0 && a == b) {
            val line = l.getLineForOffset(b)
            val x = l.getPrimaryHorizontal(b)
            canvas.drawRect(x, l.getLineTop(line).toFloat(), x + max(2f, 1.5f * density), l.getLineBottom(line).toFloat(), cursorPaint)
        }
        canvas.restore()
    }

    // ---- touch: tap to place the cursor, drag to scroll ----

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y
                lastY = e.y
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && abs(e.y - downY) > slop) dragging = true
                if (dragging) {
                    val l = ensureLayout()
                    if (l != null) scrollPos = (scrollPos - (e.y - lastY).toInt()).coerceIn(0, maxScroll(l))
                    invalidate()
                }
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> if (!dragging) placeCursor(e.x, e.y)
        }
        return true
    }

    private fun placeCursor(x: Float, y: Float) {
        touched(true) // finish any word being typed: it may add text, so the position is worked out after
        val l = ensureLayout() ?: return
        val line = l.getLineForVertical((y - pad + scrollPos).toInt().coerceAtLeast(0))
        val offset = l.getOffsetForHorizontal(line, x - pad)
        BaseInputConnection.removeComposingSpans(text)
        Selection.setSelection(text, offset.coerceIn(0, text.length))
        wantCursorVisible = true
        invalidate()
        touched(false)
    }
}

/** The connection the keyboard types through while the notepad is open: the usual text editing, on the note's own text. */
private class NoteInputConnection(private val view: NoteView) : BaseInputConnection(view, true) {

    override fun getEditable(): Editable = view.text

    override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean =
        super.commitText(text, newCursorPosition).also { view.contentChanged() }

    override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean =
        super.setComposingText(text, newCursorPosition).also { view.contentChanged() }

    override fun setComposingRegion(start: Int, end: Int): Boolean =
        super.setComposingRegion(start, end).also { view.contentChanged() }

    override fun finishComposingText(): Boolean =
        super.finishComposingText().also { view.contentChanged() }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
        super.deleteSurroundingText(beforeLength, afterLength).also { view.contentChanged() }

    override fun setSelection(start: Int, end: Int): Boolean =
        super.setSelection(start, end).also { view.contentChanged() }

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        view.handleKey(event)
        return true
    }
}

/**
 * Watches the touches on a key without consuming them: if the finger stays down for the long press time plus
 * [extraMs] without sliding away, [onHeld] is called once.
 */
class HoldOpenTouch(
    private val extraMs: Long,
    private val onHeld: () -> Unit,
) : View.OnTouchListener {

    private val handler = Handler(Looper.getMainLooper())
    private val task = Runnable { onHeld() }
    private var downX = 0f
    private var downY = 0f

    override fun onTouch(v: View, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                handler.removeCallbacks(task)
                handler.postDelayed(task, ViewConfiguration.getLongPressTimeout() + extraMs)
            }
            MotionEvent.ACTION_MOVE ->
                if (hypot(e.x - downX, e.y - downY) > ViewConfiguration.get(v.context).scaledTouchSlop) handler.removeCallbacks(task)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(task)
        }
        return false
    }
}

/** Gives a touch to two listeners in turn (the key keeps its own listener and gains another). */
class ChainedTouch(
    private val first: View.OnTouchListener,
    private val second: View.OnTouchListener,
) : View.OnTouchListener {
    override fun onTouch(v: View, e: MotionEvent): Boolean {
        val a = first.onTouch(v, e)
        val b = second.onTouch(v, e)
        return a || b
    }
}