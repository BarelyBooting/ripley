package com.barelybooting.rip.device

import android.os.Handler
import android.os.Looper
import android.os.Trace
import android.view.MotionEvent
import android.view.Window
import androidx.compose.ui.semantics.SemanticsNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.barelybooting.rip.MainActivity
import com.barelybooting.rip.data.BbsProfileStore
import com.barelybooting.rip.data.SavedBbs
import com.barelybooting.rip.session.GraphicsMode
import com.barelybooting.rip.session.Profile
import com.barelybooting.rip.session.SafetyViewModel
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.ui.DISCONNECT_CONFIRM_TAG
import com.barelybooting.rip.ui.DISCONNECT_TAG
import com.barelybooting.rip.ui.HOME_TAG
import com.barelybooting.rip.ui.INPUT_MODE_TAG
import com.barelybooting.rip.ui.MODE_COMPOSE_STATE
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Security gate (owner, rc4; issue 13): the app stays responsive during a hostile RIP stream and Disconnect returns
 * promptly. Raw touches go in through the system, and each is timed from the finger going down to the first presented
 * frame that shows the result. There is no Compose test rule here: under one the app draws only while the test waits,
 * on the test's clock, and the numbers are the framework's. The two mutant tests drive the same measurement against an
 * app that answers late and one that stalls, and must see the gate fail.
 */
@RunWith(AndroidJUnit4::class)
class HostileStreamFramesDeviceTest {
    @get:Rule
    val scenario = ActivityScenarioRule(MainActivity::class.java)

    private val board = HostileBoard()
    private lateinit var activity: MainActivity
    private lateinit var vm: SessionViewModel

    /**
     * How many saved boards the BBS list shows after Disconnect: `-e boards N`, default 5. Set here because the list is
     * composed whole: its first frame takes longer with every saved board, and other tests leave boards behind, so
     * without this the last step measured the emulator's history. The list found is put back afterwards.
     */
    private val boards = InstrumentationRegistry.getArguments().getString("boards")?.toInt() ?: 5
    private val saved = BbsProfileStore(appContext)
    private var found: List<SavedBbs>? = null

    @Before
    fun start() {
        runBlocking {
            found = saved.profiles.first()
            saved.update {
                List(boards) { i -> SavedBbs("frames-$i", "Board $i", "bbs$i.invalid", 23, ssh = false, graphics = GraphicsMode.RIP_154) }
            }
        }
        board.start()
        scenario.scenario.onActivity { activity = it }
        RawUi.onMain {
            vm = ViewModelProvider(activity)[SessionViewModel::class.java]
            // The terms screen of a fresh install would stand in for the BBS list after Disconnect.
            ViewModelProvider(activity)[SafetyViewModel::class.java].acceptTerms()
        }
    }

    @After
    fun stop() {
        board.stop()
        found?.let { list -> runBlocking { saved.update { list } } }
    }

    /** One run's numbers, in ms. Null: nothing was shown within [GIVE_UP_MS]. */
    private data class Timings(val stall: Long, val input: Long?, val question: Long?, val home: Long?) {
        /** The gate: which limits this run breaks. */
        fun broken(): List<String> = buildList {
            if (stall >= 2000) add("main thread stalled $stall ms (ANR threshold 5000)")
            if (input == null || input >= 3000) add("input took $input ms")
            if (question == null || question >= 3000) add("the Disconnect question took $question ms")
            if (home == null || home >= 3000) add("Disconnect took $home ms after confirming")
        }
    }

    /** Connects, lets the stream run flat out, then times the three steps. [mutate] runs just before the first tap. */
    private fun measure(name: String, mutate: () -> Unit = {}): Timings {
        val p = Profile("127.0.0.1", board.port.toString(), "", ssh = false, graphics = GraphicsMode.RIP_154)
        RawUi.onMain { vm.connect(p, "") }
        RawUi.await(20_000, "connected") { vm.status.value.startsWith("Connected ·") }
        val watch = StallWatch()
        Thread.sleep(12_000)   // the stream runs flat out meanwhile
        mutate()

        fun step(tapTag: String, result: (SemanticsNode) -> Boolean): Long? {
            val p = checkNotNull(RawUi.centre(RawUi.tag(tapTag))) { "$tapTag is not on screen" }
            val before = watch.worst.get()
            // Seen in a Perfetto trace as a slice over the whole step; tools/trace/find_app.py looks for the prefix (issue 14).
            Trace.beginAsyncSection("ripley-step:$tapTag", 1)
            val shown = try { RawUi.presentedAfter(RawUi.tap(p), GIVE_UP_MS, result) } finally { Trace.endAsyncSection("ripley-step:$tapTag", 1) }
            return shown
                .also { log("HOSTILE-FRAME $name $tapTag shown after $it ms; worst stall $before ms before the tap, ${watch.worst.get()} ms after") }
        }
        check(step(com.barelybooting.rip.ui.TOOLS_BUTTON_TAG, RawUi.tag(INPUT_MODE_TAG)) != null) { "the controls panel did not open" }
        val input = step(INPUT_MODE_TAG, RawUi.tagWithState(INPUT_MODE_TAG, MODE_COMPOSE_STATE))
        // rc7: a live session asks first. Two numbers (owner requirement 2026-12-13), no decision time in either: the
        // Disconnect tap to the question's own window, and the confirming tap to the BBS list.
        val question = step(DISCONNECT_TAG, RawUi.tag(DISCONNECT_CONFIRM_TAG))
        val home = if (question == null) null else step(DISCONNECT_CONFIRM_TAG, RawUi.tag(HOME_TAG))
        watch.stop()
        return Timings(watch.worst.get(), input, question, home).also { log("HOSTILE-FRAME $name boards=$boards $it broken=${it.broken()}") }
    }

    @Test
    fun tapsAreAnsweredPromptly_duringHostileStream() {
        val t = measure("gate")
        assertTrue("$t: ${t.broken()}", t.broken().isEmpty())
    }

    /** The gate must fail an app that answers a tap 3.5 s late, however busily it goes on drawing. */
    @Test
    fun gateFails_whenTheAppAnswersATapLate() {
        val t = measure("delay-mutant") {
            RawUi.onMain {
                val w = activity.window
                val inner = w.callback
                val handler = Handler(Looper.getMainLooper())
                w.callback = object : Window.Callback by inner {
                    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                        val copy = MotionEvent.obtain(event)
                        handler.postDelayed({ inner.dispatchTouchEvent(copy); copy.recycle() }, 3500)
                        return true
                    }
                }
            }
        }
        val broken = t.broken()
        assertTrue("late input passed: $t", broken.any { it.startsWith("input took") })
        assertTrue("late question passed: $t", broken.any { it.startsWith("the Disconnect question") })
        assertTrue("a late answer is not a stall: $t", broken.none { it.startsWith("main thread") })
    }

    /** The gate must fail an app whose main thread stops for 2.5 s, even though each answer comes within 3 s. */
    @Test
    fun gateFails_whenTheMainThreadStalls() {
        val t = measure("stall-mutant") { Handler(Looper.getMainLooper()).post { Thread.sleep(2500) } }
        assertTrue("stall passed: $t", t.broken().any { it.startsWith("main thread stalled") })
    }

    private companion object {
        /** Long enough to put a number on a late answer. Not a limit: the limits are in [Timings.broken]. */
        const val GIVE_UP_MS = 10_000L
    }
}
