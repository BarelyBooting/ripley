package com.barelybooting.rip.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager

/** Tag of the immediate-mode input view, for the device tests (View.findViewWithTag). */
const val IMMEDIATE_INPUT_VIEW_TAG = "immediate-input-view"

/**
 * The invisible input connection for immediate mode. Each key the soft keyboard (or a hardware keyboard) produces
 * is sent to the BBS at once and nothing is kept: there is no local text, no history and no suggestion strip.
 *
 * The editor reports itself as a visible-password field with no suggestions and no personalised learning, which is
 * the combination that stops Gboard and Samsung Keyboard from composing words or learning what is typed (a BBS
 * password typed at a prompt in this mode is therefore not learned by the keyboard either).
 */
@SuppressLint("ViewConstructor")
class TerminalInputView(
    context: Context,
    /** Called with the bytes (as text) to send. Set from Compose on every recomposition. */
    var onSend: (String) -> Unit,
    /** Whether the on-screen Ctrl is armed, and how to disarm it after use. */
    var ctrlArmed: () -> Boolean = { false },
    var setCtrlArmed: (Boolean) -> Unit = {},
) : View(context) {

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        tag = IMMEDIATE_INPUT_VIEW_TAG
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or
            EditorInfo.IME_FLAG_NO_FULLSCREEN or
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            EditorInfo.IME_FLAG_NO_ENTER_ACTION or
            EditorInfo.IME_ACTION_NONE
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return Connection()
    }

    /** Text committed by the keyboard (or a test) in immediate mode. */
    fun commit(text: CharSequence) {
        val step = TerminalKeys.immediate(text.toString(), ctrlArmed())
        if (step.armed != ctrlArmed()) setCtrlArmed(step.armed)
        step.send?.takeIf { it.isNotEmpty() }?.let(onSend)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) return super.onKeyDown(keyCode, event)
        val armed = ctrlArmed()
        val data = TerminalKeys.forKeyCode(
            keyCode, event.unicodeChar, event.isCtrlPressed || armed, event.getUnicodeChar(0),
        ) ?: return super.onKeyDown(keyCode, event)
        if (armed && event.unicodeChar != 0) setCtrlArmed(false)
        onSend(data)
        return true
    }

    /** Raises the soft keyboard for this view. Focus first; the caller confirms through the IME inset. */
    fun showKeyboard() {
        requestFocus()
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        // rc6: showSoftInput is dropped when the IME has not yet bound to this view (just focused, or the window
        // regained focus a moment ago); seen on API 36 and 37 emulators. The insets controller waits for the
        // binding, and a posted retry covers the window that was not focused yet.
        if (android.os.Build.VERSION.SDK_INT >= 30) windowInsetsController?.show(android.view.WindowInsets.Type.ime())
        post { if (hasFocus()) imm?.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT) }
    }

    /** Lowers the soft keyboard. Focus stays here, so hardware keys still reach the BBS. */
    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
    }

    private inner class Connection : BaseInputConnection(this@TerminalInputView, false) {
        private var composing: CharSequence = ""

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            composing = ""
            commit(text)
            return true
        }

        // A keyboard that composes anyway (some do, whatever the flags say) gets its word sent when it finishes.
        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            composing = text
            return true
        }

        override fun finishComposingText(): Boolean {
            val c = composing
            composing = ""
            if (c.isNotEmpty()) commit(c)
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            if (composing.isNotEmpty()) {
                composing = composing.dropLast(beforeLength.coerceAtMost(composing.length))
                return true
            }
            repeat(beforeLength.coerceIn(0, 64)) { onSend("\b") }
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            if (event.action == KeyEvent.ACTION_DOWN) onKeyDown(event.keyCode, event)
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            onSend("\r")
            return true
        }

        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = ""
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""
    }
}
