// app/src/main/kotlin/com/m8/keyboard/QwertyKeypadView.kt
package com.m8.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT

// Visible gaps between keys. They are drawn *inside* each key's touch area (see
// KeyboardTheme.keyBackground), so there are no dead zones between keys.
private const val GAP_X_DP = 2
private const val GAP_Y_DP = 3

// What a held letter key types, by its position in the row: digits over the top row, then the symbols over the home and bottom rows.
private const val HOLD_TOP = "1234567890"
private const val HOLD_HOME = "@#\u00A3_&-+()"
private const val HOLD_BOTTOM = "*\"':;!?"

/** A plain full QWERTY keyboard (letters page and numbers/symbols page) with a key to switch back to the number pad. */
class QwertyKeypadView(
    context: Context,
    private val listener: Listener,
    private val settings: KeyboardSettings,
    private val theme: KeyboardTheme,
) : LinearLayout(context) {

    interface Listener {
        fun onQwertyText(text: String, isLetter: Boolean)
        fun onQwertySpace()
        fun onQwertyBackspace()
        fun onQwertyBackspaceSlide(steps: Int)
        fun onQwertyBackspaceSlideEnd(delete: Boolean)
        fun onQwertyBackspaceFlick()
        fun onQwertyCursorMove(steps: Int, startDirection: Int)
        fun onQwertyPaste()
        fun onQwertyCopy()
        fun onQwertyPasteSlide(steps: Int, startDirection: Int)
        fun onQwertySettings()
        fun onQwertyEnter()
        fun onQwertyShift()
        fun onQwertyPad()
        fun onQwertyEmoji()
        fun onQwertyNotepad()
    }

    private val layers = ThemeLayers(this, theme, settings)
    private val letterKeys = ArrayList<Pair<TextView, Char>>()
    private var shiftKey: TextView? = null
    private var shiftLabel = "abc"
    private var showUpper = false
    private var symbolsPage = false

    init {
        orientation = VERTICAL
        background = layers.background
        layers.foreground?.let { foreground = it }
        setPadding(0, dp(4), 0, 0) // no side padding: the outer keys reach the screen edge
        buildPage()
    }

    /** Flashes the background in the accent colour (a character was typed). */
    /** Starts the tap animation (bubbles, embers and so on) wherever a finger touches down. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        KeyTouch.at = android.os.SystemClock.uptimeMillis()
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val x = ev.getX(ev.actionIndex)
            val y = ev.getY(ev.actionIndex)
            layers.touchDown(x, y)
        }
        return super.dispatchTouchEvent(ev)
    }

    fun pulse() = layers.pulse()

    /** [label] is the shift key text (abc / Abc / ABC); [upper] shows capital letters on the keys. */
    fun setCase(label: String, upper: Boolean) {
        shiftLabel = label
        showUpper = upper
        shiftKey?.text = label
        for ((tv, ch) in letterKeys) tv.text = shown(ch)
    }

    private fun shown(ch: Char): String = if (showUpper) ch.uppercaseChar().toString() else ch.toString()

    private fun buildPage() {
        removeAllViews()
        letterKeys.clear()
        shiftKey = null

        // With the swap setting, enter takes backspace's place in the bottom row and backspace goes to the end of the row above.
        val swap = settings.swapQwertyKeys
        if (!symbolsPage) {
            // The symbols page already starts with the digits, so only the letters page needs the extra row.
            if (settings.qwertyNumberRow) addKeysRow("1234567890", isLetter = false)
            // What each key types when held, by position in its row (so Dvorak shares them). With a number row, the digits are already there.
            val holdTop = if (settings.qwertyNumberRow) null else HOLD_TOP
            val holdHome = HOLD_HOME
            val holdBottom = HOLD_BOTTOM
            val dvorak = settings.qwertyLayout == KeyboardSettings.LAYOUT_DVORAK
            if (dvorak) {
                // Dvorak: the apostrophe, comma and full stop are keys in the top row, as on the real layout.
                addKeysRow("',.pyfgcrl", isLetter = true, holds = holdTop)
                addKeysRow("aoeuidhtns", isLetter = true, holds = holdHome)
            } else {
                addKeysRow("qwertyuiop", isLetter = true, holds = holdTop)
                addKeysRow("asdfghjkl", isLetter = true, pad = 0.5f, holds = holdHome)
            }
            val shift = makeKey(shiftLabel, 13f, action = true, actionSlot = 2)
            shift.setOnClickListener {
                settings.feedback(it)
                listener.onQwertyShift()
            }
            shiftKey = shift
            val last = if (swap) makeDelKey() else makeEnterKey()
            if (dvorak) {
                // nine letters, so the end keys are a little narrower to keep the keys a usable size
                addKeysRow("qjkxbmwvz", isLetter = true, leading = shift, trailing = last, edge = 1f, holds = holdBottom)
            } else {
                addKeysRow("zxcvbnm", isLetter = true, leading = shift, trailing = last, holds = holdBottom)
            }
        } else {
            addKeysRow("1234567890", isLetter = false)
            addKeysRow("@#\$%&-+()/", isLetter = false)
            addKeysRow("*\"':;!?", isLetter = false, leading = makeSettingsKey(), trailing = if (swap) makeDelKey() else makeEnterKey())
        }
        addBottomRow()
    }

    private fun addKeysRow(
        chars: String,
        isLetter: Boolean,
        leading: View? = null,
        trailing: View? = null,
        pad: Float = 0f,
        edge: Float = 1.5f,
        holds: String? = null, // what the key at each position types when held, shown small above the letter
    ) {
        val row = newRow()
        if (leading != null) row.addView(leading, keyParams(edge))
        for ((i, ch) in chars.withIndex()) {
            // An indented row (pad > 0) folds the indent into its first and last key, so the
            // blank space at the row ends still registers taps on the nearest key.
            val first = pad > 0f && i == 0
            val last = pad > 0f && i == chars.lastIndex
            val weight = 1f + (if (first) pad else 0f) + (if (last) pad else 0f)
            val leftFrac = if (first) pad / weight else 0f
            val rightFrac = if (last) pad / weight else 0f
            // a row of letters can hold a few punctuation keys (Dvorak): those are typed and coloured as symbols
            val letter = isLetter && ch.isLetter()
            val keyColour = when {
                letter -> theme.keyCycle?.let { it[(ch.lowercaseChar() - 'a').mod(it.size)] }
                else -> theme.keyCycle?.let { it[ch.code.mod(it.size)] } // symbols and digits take the colours too
            }
            val hold = if (settings.qwertyHold) holds?.getOrNull(i)?.toString() else null
            val key = makeKey(if (letter) shown(ch) else ch.toString(), 20f, leftFrac, rightFrac, keyColour = keyColour, hint = hold)
            key.setOnClickListener {
                settings.feedback(it)
                listener.onQwertyText(ch.toString(), letter)
            }
            if (hold != null) {
                // Held: types the small character instead (the tap that follows a long press is not sent).
                key.setOnLongClickListener {
                    settings.feedback(it, isLong = true)
                    listener.onQwertyText(hold, false)
                    true
                }
            }
            if (letter) letterKeys.add(Pair(key, ch))
            row.addView(key, keyParams(weight))
        }
        if (trailing != null) row.addView(trailing, keyParams(edge))
        addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun addBottomRow() {
        val row = newRow()

        val page = makeKey(if (symbolsPage) "ABC" else "?123", 14f)
        page.setOnClickListener {
            settings.feedback(it)
            symbolsPage = !symbolsPage
            buildPage()
        }
        val pad = makeKey("PAD", 14f)
        pad.setOnClickListener {
            settings.feedback(it)
            listener.onQwertyPad()
        }
        val comma = makeKey(",")
        comma.setOnClickListener {
            settings.feedback(it)
            listener.onQwertyText(",", false)
        }
        val paste = theme.iconKey(context, KeyIcon.PASTE, false, GAP_X_DP, GAP_Y_DP, 8, "Paste")
        // Tap to paste. Hold and let go to copy the selection. Hold and slide to select from the cursor.
        paste.setOnTouchListener(
            PasteTouch(
                settings,
                onPaste = { listener.onQwertyPaste() },
                onCopy = { listener.onQwertyCopy() },
                onSelect = { steps, dir -> listener.onQwertyPasteSlide(steps, dir) },
            ),
        )
        // The symbols page also has the emoji key.
        val emoji = if (symbolsPage) makeKey(";)", 14f) else null
        emoji?.setOnClickListener {
            settings.feedback(it)
            listener.onQwertyEmoji()
        }
        // The symbols page also has the notepad key.
        val notepad = if (symbolsPage) makeKey(if (theme.shoutLabels) "NOTE" else "note", 12f) else null
        notepad?.setOnClickListener {
            settings.feedback(it)
            symbolsPage = false // back to the letters, ready to type in the notepad
            buildPage()
            listener.onQwertyNotepad()
        }
        val space = makeKey(if (theme.shoutLabels) "SPACE" else "space", 14f)
        space.setOnClickListener {
            settings.feedback(it)
            listener.onQwertySpace()
        }
        // Slide along the space key to move the cursor.
        space.setOnTouchListener(SpaceSlideTouch(settings) { steps, dir -> listener.onQwertyCursorMove(steps, dir) })
        val period = makeKey(".")
        period.setOnClickListener {
            settings.feedback(it)
            listener.onQwertyText(".", false)
        }
        val end = if (settings.swapQwertyKeys) makeEnterKey() else makeDelKey()

        row.addView(page, keyParams(1.4f))
        row.addView(pad, keyParams(1.2f))
        row.addView(paste, keyParams(1.2f))
        if (emoji != null) row.addView(emoji, keyParams(1.2f))
        if (notepad != null) row.addView(notepad, keyParams(1.2f))
        row.addView(comma, keyParams(1f))
        row.addView(space, keyParams(if (emoji != null) 1.6f else 3.4f))
        row.addView(period, keyParams(1f))
        row.addView(end, keyParams(1.6f))
        addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun makeDelKey(): TextView {
        val del = theme.iconKey(context, KeyIcon.BACKSPACE, true, GAP_X_DP, GAP_Y_DP, 8, "Backspace", actionSlot = 1)
        // Tap or hold to delete; slide left to select text and let go to delete it.
        del.setOnTouchListener(
            BackspaceTouch(
                settings,
                onDelete = { listener.onQwertyBackspace() },
                onSlide = { listener.onQwertyBackspaceSlide(it) },
                onSlideEnd = { listener.onQwertyBackspaceSlideEnd(it) },
                onFlick = { listener.onQwertyBackspaceFlick() },
            ),
        )
        return del
    }

    private fun makeSettingsKey(): TextView {
        val gear = theme.iconKey(context, KeyIcon.SETTINGS, true, GAP_X_DP, GAP_Y_DP, 8, "Keyboard settings", actionSlot = 3)
        gear.setOnClickListener {
            settings.feedback(it)
            listener.onQwertySettings()
        }
        return gear
    }

    private fun makeEnterKey(): TextView {
        val enter = theme.iconKey(context, KeyIcon.ENTER, true, GAP_X_DP, GAP_Y_DP, 8, "Enter")
        enter.setOnClickListener {
            settings.feedback(it)
            listener.onQwertyEnter()
        }
        return enter
    }

    // ---- helpers ----

    private fun density(): Float = resources.displayMetrics.density

    private fun dp(v: Int): Int = (v * density()).toInt()

    private fun newRow(): LinearLayout {
        val r = LinearLayout(context)
        r.orientation = HORIZONTAL
        r.gravity = Gravity.CENTER_VERTICAL
        return r
    }

    private fun keyParams(weight: Float = 1f): LinearLayout.LayoutParams =
        // The cell includes the gap, so neighbouring keys touch and every pixel hits a key.
        LinearLayout.LayoutParams(0, dp(settings.keyHeightDp + 2 * GAP_Y_DP)).apply {
            this.weight = weight
        }

    /**
     * [leftFrac]/[rightFrac] shift the drawn shape inwards for the wide end keys of indented rows;
     * [action] uses the theme's action-key colours (shift, DEL, ENTER).
     */
    private fun makeKey(
        label: CharSequence,
        size: Float = 20f,
        leftFrac: Float = 0f,
        rightFrac: Float = 0f,
        action: Boolean = false,
        keyColour: Int? = null,
        actionSlot: Int = 0,
        hint: String? = null,
    ): TextView {
        val tv = KeyTextView(context, leftFrac, rightFrac, hint)
        tv.text = label
        tv.textSize = size
        tv.typeface = theme.typeface
        tv.gravity = Gravity.CENTER
        tv.setTextColor(if (action) theme.actionLabel(actionSlot) else theme.keyText)
        val pressedColour = keyColour?.let { colour ->
            android.graphics.Color.rgb(
                (android.graphics.Color.red(colour) * 0.78f).toInt(),
                (android.graphics.Color.green(colour) * 0.78f).toInt(),
                (android.graphics.Color.blue(colour) * 0.78f).toInt(),
            )
        }
        tv.background = theme.keyBackground(
            density(), action, GAP_X_DP, GAP_Y_DP, 8, leftFrac, rightFrac,
            keyColor = keyColour, pressedKeyColor = pressedColour, actionSlot = actionSlot,
        )
        return tv
    }
}

/**
 * A key label that stays centred inside a key shape that is pulled in from one or both sides
 * (the wide end keys of an indented row), instead of centred in the whole touch cell.
 */
private class KeyTextView(
    context: Context,
    private val leftFrac: Float,
    private val rightFrac: Float,
    private val hint: String? = null, // the small character shown in the top right corner (what holding the key types)
) : TextView(context) {

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.RIGHT }

    override fun onDraw(canvas: Canvas) {
        val shift = (leftFrac - rightFrac) * width / 2f
        if (shift == 0f) {
            super.onDraw(canvas)
        } else {
            canvas.save()
            canvas.translate(shift, 0f)
            super.onDraw(canvas)
            canvas.restore()
        }
        val small = hint ?: return
        val d = resources.displayMetrics.density
        hintPaint.typeface = typeface
        hintPaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
        hintPaint.color = Color.argb(150, Color.red(currentTextColor), Color.green(currentTextColor), Color.blue(currentTextColor))
        canvas.drawText(small, width * (1f - rightFrac) - 7f * d, (GAP_Y_DP + 3) * d - hintPaint.ascent(), hintPaint)
    }
}
