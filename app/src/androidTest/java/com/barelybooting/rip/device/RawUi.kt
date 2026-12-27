package com.barelybooting.rip.device

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Reads the screen and injects input without Compose's test helpers. Those wait for the UI to be idle before and
 * after they act, and a BBS that never stops drawing keeps Compose busy, so anything timed through them includes the
 * wait. Everything here either runs on the main thread at once or goes through the system's own input path.
 */
internal object RawUi {
    private val instr get() = InstrumentationRegistry.getInstrumentation()

    fun <T> onMain(block: () -> T): T {
        var r: Result<T>? = null
        instr.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun composeRoots(v: View, out: MutableList<ViewRootForTest>) {
        if (v is ViewRootForTest) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) composeRoots(v.getChildAt(i), out)
    }

    /** Every composition in every window of this process, dialogs included. Main thread only. */
    fun roots(): List<ViewRootForTest> =
        ArrayList<ViewRootForTest>().also { l -> WindowInspector.getGlobalWindowViews().forEach { composeRoots(it, l) } }

    /** The first node that matches, with the composition that holds it. Main thread only. */
    fun find(match: (SemanticsNode) -> Boolean): Pair<ViewRootForTest, SemanticsNode>? {
        for (r in roots()) {
            if (!r.view.isAttachedToWindow) continue
            r.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).firstOrNull(match)?.let { return r to it }
        }
        return null
    }

    fun tag(t: String): (SemanticsNode) -> Boolean = { it.config.getOrNull(SemanticsProperties.TestTag) == t }

    fun tagWithState(t: String, state: String): (SemanticsNode) -> Boolean =
        { tag(t)(it) && it.config.getOrNull(SemanticsProperties.StateDescription) == state }

    /** Screen position of the middle of a node, or null when it is not showing. Any thread but the main one. */
    fun centre(match: (SemanticsNode) -> Boolean): Offset? = onMain {
        find(match)?.let { (root, node) ->
            // The window's place is asked of the view: the node's own positionOnScreen can be stale after a dialog's
            // window has moved without a new layout.
            val at = IntArray(2).also(root.view::getLocationOnScreen)
            node.boundsInRoot.center + Offset(at[0].toFloat(), at[1].toFloat())
        }
    }

    /**
     * Like [centre], once it has kept its place for a second. A dialog that opens over the soft keyboard sits above
     * it and moves down when the keyboard goes, up to about a second later (measured: 377 px, after 150 ms at rest).
     */
    fun steadyCentre(match: (SemanticsNode) -> Boolean): Offset {
        val end = SystemClock.uptimeMillis() + 5_000
        var last = centre(match)
        var same = 0
        while (SystemClock.uptimeMillis() < end) {
            Thread.sleep(150)
            val now = centre(match)
            same = if (now != null && now == last) same + 1 else 0
            if (now != null && same >= 7) return now
            last = now
        }
        throw AssertionError("no steady position for the node in 5000 ms, last $last")
    }

    fun await(timeoutMs: Long, what: String, cond: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + timeoutMs
        while (!cond()) {
            if (SystemClock.uptimeMillis() > end) throw AssertionError("timed out after $timeoutMs ms: $what")
            Thread.sleep(20)
        }
    }

    /** One tap through the system input path. Returns the uptime (ms) at which the finger went down. */
    fun tap(p: Offset, source: Int = InputDevice.SOURCE_TOUCHSCREEN, holdMs: Long = 60): Long {
        val t0 = SystemClock.uptimeMillis()
        fun send(action: Int, at: Long) {
            val e = if (source == InputDevice.SOURCE_MOUSE) mouse(action, t0, at, p) else MotionEvent.obtain(t0, at, action, p.x, p.y, 0)
            e.source = source
            // Not synchronous: waiting for the app to finish the event would put a late app's delay into the hold.
            check(instr.uiAutomation.injectInputEvent(e, false)) { "motion event not injected" }
            e.recycle()
        }
        send(MotionEvent.ACTION_DOWN, t0)
        Thread.sleep(holdMs)
        send(MotionEvent.ACTION_UP, SystemClock.uptimeMillis())
        return t0
    }

    private fun mouse(action: Int, down: Long, at: Long, p: Offset): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val xy = MotionEvent.PointerCoords().apply { x = p.x; y = p.y; pressure = 1f; size = 1f }
        val buttons = if (action == MotionEvent.ACTION_DOWN) MotionEvent.BUTTON_PRIMARY else 0
        return MotionEvent.obtain(down, at, action, 1, arrayOf(props), arrayOf(xy), 0, buttons, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
    }

    private val keyMap by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }

    /** The key events for one character, as a hardware keyboard sends them, stamped with the time they are sent. */
    fun key(c: Char) {
        val events = if (c == '\r') {
            arrayOf(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER), KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        } else {
            checkNotNull(keyMap.getEvents(charArrayOf(c))) { "no key for $c" }
        }
        events.forEach { e ->
            val now = SystemClock.uptimeMillis()
            val stamped = KeyEvent(now, now, e.action, e.keyCode, 0, e.metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
            check(instr.uiAutomation.injectInputEvent(stamped, true)) { "key event for '$c' not injected" }
        }
    }

    /**
     * Time from [since] (uptime, ms) to the first frame handed to the display that shows a node matching [match], in
     * whatever window it is. Null if none did within [timeoutMs]. The check runs on the main thread at every frame, so
     * a stalled or late app is measured as late. The frame timed is the one drawn right after the node is first seen,
     * so the answer is never early, and late by at most about one frame.
     */
    fun presentedAfter(since: Long, timeoutMs: Long, match: (SemanticsNode) -> Boolean): Long? {
        val shown = AtomicLong(-1)
        val done = CountDownLatch(1)
        val stopped = AtomicBoolean(false)
        val look = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (stopped.get()) return
                val root = find(match)?.first?.view
                if (root == null) {
                    Choreographer.getInstance().postFrameCallback(this)
                    return
                }
                root.viewTreeObserver.registerFrameCommitCallback {
                    if (shown.compareAndSet(-1, SystemClock.uptimeMillis())) done.countDown()
                }
                root.invalidate()
            }
        }
        // Posted, not run synchronously: on a stalled main thread that would wait before the clock below starts.
        Handler(Looper.getMainLooper()).post { Choreographer.getInstance().postFrameCallback(look) }
        val left = since + timeoutMs - SystemClock.uptimeMillis()
        val ok = done.await(left.coerceAtLeast(0), TimeUnit.MILLISECONDS)
        stopped.set(true)
        return if (ok) shown.get() - since else null
    }
}
