package com.barelybooting.rip.session

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.barelybooting.rip.audio.AudioTrackSink
import com.barelybooting.rip.audio.DialSound
import com.barelybooting.rip.audio.SoundPlayer
import com.barelybooting.rip.data.AppSettings
import com.barelybooting.rip.data.AppSettingsStore
import com.barelybooting.rip.data.ProfileStore
import com.barelybooting.rip.data.QuickText
import com.barelybooting.rip.data.QuickTexts
import com.barelybooting.rip.data.RipIcons
import com.barelybooting.rip.NativeRip
import com.barelybooting.rip.protocol.Ansi
import com.barelybooting.rip.protocol.ManualProtocol
import com.barelybooting.rip.protocol.RipMux
import com.barelybooting.rip.protocol.ScrollbackCopy
import com.barelybooting.rip.protocol.SixelLayer
import com.barelybooting.rip.protocol.SoundStream
import com.barelybooting.rip.protocol.TransferFault
import com.barelybooting.rip.protocol.encodeText
import com.barelybooting.rip.rip2.Rip2Engine
import com.barelybooting.rip.rip2.Rip2Order
import com.barelybooting.rip.rip2.Rip2TextWindow
import com.barelybooting.rip.sshkey.SshKeyVault
import com.barelybooting.rip.transport.Connection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Which top-level screen is showing. */
enum class Screen { CONNECT, TERMINAL }

/** One rendered terminal state, copied from the engine under its lock. */
class TerminalFrame(
    val chars: CharArray,
    val fg: IntArray,
    val bg: IntArray,
    val bitmap: Bitmap?,
    val rip: Boolean,
    /** Text cursor row, or -1 when unknown. Used by the viewport and the password-prompt hint (UI only). */
    val cursorRow: Int = -1,
    /**
     * The RIP picture has something drawn on it. False before any RIP line, and after a RIP_RESET_WINDOWS or an erase
     * that left the screen blank: the board is showing plain text, so the text gets the whole view (RC5: a blank
     * picture above the text was the "large black area", owner screenshots 04-06 and 08).
     */
    val ripScene: Boolean = rip,
    /** RIP text window (640x350 EGA pixels), or null for the full screen. See [RipTextWindow]. */
    val textWindow: RipTextWindow.Window? = null,
    /** The text grid. [chars], [fg] and [bg] have one entry per cell; [ext] is as in protocol.Cells. */
    val cols: Int = Ansi.W,
    val rows: Int = Ansi.H,
    val ext: Array<String?>? = null,
    val cursorCol: Int = 0,
    val cursorVisible: Boolean = true,
    /** Sixel pictures on the grid, or null for none. */
    val pictures: SixelLayer? = null,
)

/**
 * Owns the one active session. Native and parser state is guarded by [engine], as in the alpha.
 * UI state is exposed as StateFlow; the UI never touches the engine directly.
 *
 * Host-key questions block the reader thread on a [HostKeyDecision]. Each question is its own attempt: it is decided
 * once, by an answer, the 60 s timeout, a dismissal, or a session stop, and the first decision wins. Process death
 * ends every pending question, since its state exists only in this process.
 */
class SessionViewModel(application: Application) : AndroidViewModel(application) {

    private val profileStore = ProfileStore(application)
    private val sshKeys = SshKeyVault(application)

    /** Null until the first saved profile is read from DataStore. */
    val savedProfile: StateFlow<Profile?> =
        profileStore.profile.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    private val engine = Any()
    private val actions = ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64))
    private val main = Handler(Looper.getMainLooper())
    private val pixels = IntArray(640 * 400)

    /** The RIPscrip 2.0 engine and its picture, only when [GraphicsMode.ripTwo]; RIPlib is not used then. Guarded by [engine]. */
    @Volatile private var rip2: Rip2Engine? = null
    private var rip2Pixels = IntArray(0)
    private val rip2Wake = Runnable { wakeRip2() }

    @Volatile private var conn: Connection? = null
    @Volatile private var generation = 0
    @Volatile private var ripRevision = 0L
    /** Region changes only (RipRegionWatch); a tap is dropped when one arrived since the touch. */
    @Volatile private var regionWatch = com.barelybooting.rip.protocol.RipRegionWatch()
    @Volatile private var destroyed = false
    /** Text encoding of the current session, for typed text. */
    @Volatile private var charset = Charset.CP437
    private val utf8 get() = charset == Charset.UTF_8
    /** The current session reads Sixel pictures. */
    @Volatile private var sixelSession = false
    private var ansi: Ansi? = null
    private var mux: RipMux? = null
    private var seenRip = false
    private var textWindow: RipTextWindow? = null
    private var sceneRevision = -1L
    private var sceneDrawn = false

    // Bell and ANSI music: all sound goes through [sound]; [soundStream] is guarded by [engine].
    private val sound = SoundPlayer(::AudioTrackSink, android.os.SystemClock::elapsedRealtime)
    private var soundStream: SoundStream? = null
    private var rip2Order: Rip2Order? = null // RIP 2.0 only; guarded by [engine]
    @Volatile private var heldGeneration = 0
    @Volatile private var settings = AppSettings()
    private val releaseHeld = Runnable { showHeldText() }

    init {
        // Silent until the setting has been read; an unreadable setting leaves it silent.
        viewModelScope.launch { AppSettingsStore(application).settings.catch { }.collect { sound.enabled = it.sound; settings = it } }
    }

    private companion object {
        /** How long a possible music string may wait for its next byte before it is shown as text. */
        const val HELD_TEXT_MS = 2000L

        /** How long the transfer thread rests when there is nothing to send. */
        const val PUMP_IDLE_MS = 5L // XMODEM and YMODEM wait for an answer to every block, so this is paid per block
    }

    private val _screen = MutableStateFlow(Screen.CONNECT)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    private val _frame = MutableStateFlow<TerminalFrame?>(null)
    val frame: StateFlow<TerminalFrame?> = _frame.asStateFlow()

    /** The user's RIP / ANSI choice: forced text is the ANSI-only view over the RIP bitmap. */
    private val _view = MutableStateFlow(ViewChoice())
    val view: StateFlow<ViewChoice> = _view.asStateFlow()

    private val _trust = MutableStateFlow<TrustRequest?>(null)
    val trust: StateFlow<TrustRequest?> = _trust.asStateFlow()

    /** The SSH password question, only when the server asks for one. */
    private val _passwordAsked = MutableStateFlow<PasswordRequest?>(null)
    val passwordAsked: StateFlow<PasswordRequest?> = _passwordAsked.asStateFlow()

    private val _changedKey = MutableStateFlow<HostKeyChange?>(null)
    val changedKey: StateFlow<HostKeyChange?> = _changedKey.asStateFlow()

    /** #22: host and port of the current BBS session, for "Report this board". Null for the offline demo. */
    private val _target = MutableStateFlow<Pair<String, Int>?>(null)
    val target: StateFlow<Pair<String, Int>?> = _target.asStateFlow()

    /** #9: the file transfer on offer or running, or null. Its rules are in [FileTransfer]; guarded by [engine]. */
    private val _transfer = MutableStateFlow<TransferState?>(null)
    val transfer: StateFlow<TransferState?> = _transfer.asStateFlow()
    private val transferFiles = TransferFiles(application)
    private var fileTransfer: FileTransfer? = null
    private var terminalFed = false
    private var pumpFor = -1
    private val partialFiles = PartialFiles(File(application.filesDir, PartialFiles.DIR))

    init {
        // Nothing is running yet: broken downloads that are too old, or that nobody decided about, go now.
        actions.execute { partialFiles.tidy() }
    }

    /** 1.0: the session file. Its rules are in [SessionTap], one for each connection. Null when none was asked for. */
    private val _saving = MutableStateFlow<LogState?>(null)
    val saving: StateFlow<LogState?> = _saving.asStateFlow()
    @Volatile private var stream = newStream()
    @Volatile private var fileTurn = 0

    private fun newStream() = SessionTap(android.os.SystemClock::elapsedRealtime)

    fun connect(profile: Profile, password: String) {
        viewModelScope.launch { profileStore.save(profile) }
        stop()
        _target.value = profile.host to (profile.port.toIntOrNull() ?: 0)
        val gen = ++generation
        _screen.value = Screen.TERMINAL
        _view.value = ViewChoice()
        _status.value = "Connecting…"
        charset = profile.charset
        sixelSession = profile.graphics == GraphicsMode.SIXEL
        val ver = profile.graphics.probe
        var files: FileTransfer? = null // this connection's own; set and read under [engine]
        val pace = ModemPace(settings.speed.bps, android.os.SystemClock::elapsedRealtime)
        val c = Connection(
            profile.ssh, profile.host, profile.port.toInt(), profile.user, password,
            File(getApplication<Application>().filesDir, "known_hosts"),
            object : Connection.Listener {
                override fun status(s: String) {
                    if (gen == generation) _status.value = s
                }

                override fun data(b: ByteArray) {
                    pace.feed(b, live = { gen == generation }, hurry = ::transferBusy) { part ->
                        synchronized(engine) {
                            if (gen != generation) return@feed
                            // The terminal gets the bytes unless a file transfer the user agreed to is running.
                            files?.receive(part)
                            publishIfFed()
                        }
                    }
                }

                override fun ended() {
                    // Deliver a trailing command or a held ESC that the stream ended on.
                    viewModelScope.launch { if (gen == generation) SessionService.stop(getApplication()) }
                    synchronized(engine) {
                        // Even after a disconnect: an incomplete download is removed here.
                        files?.connectionEnded()
                        if (gen != generation) {
                            files?.abandonPartial()
                            return
                        }
                        mux?.finish()
                        rip2Order?.finish()
                        soundStream?.release()
                        stream.settle(ansi)
                        stream.log?.stop()
                        publish()
                    }
                }

                override fun trust(message: String): Boolean = awaitTrust(gen, message)

                override fun password(question: String?, retry: Boolean): String? =
                    awaitPassword(gen, PasswordRequest(profile.host.trim(), profile.user, question, retry))

                override fun hostKeyChanged(host: String, newFingerprint: String, savedFingerprint: String): Boolean =
                    awaitChangedKey(gen, HostKeyChange(host, newFingerprint, savedFingerprint))
            },
            // Runs on the connection's reader thread, so waiting for the store blocks no UI.
            loginKey = if (profile.ssh && profile.appIdentity) ({ runBlocking { sshKeys.loginKey() } }) else null,
            cols = profile.grid.cols, rows = profile.grid.rows, smallBuffer = settings.speed.bps > 0,
        )
        conn = c
        SessionService.start(getApplication())
        actions.execute {
            try {
                init(gen, ver, profile.grid, profile.charset, profile.graphics.ripTwo, profile.graphics == GraphicsMode.SIXEL)
                synchronized(engine) { files = newTransfer(gen, c, "${if (profile.ssh) "ssh" else "telnet"}:${profile.host.trim()}:${profile.port}") }
                if (gen != generation) {
                    c.close()
                } else {
                    val pcm = if (settings.dialSound) DialSound.load(getApplication<Application>().assets, settings.speed) else null
                    val playing = pcm != null && sound.dial(pcm)
                    if (gen != generation) {
                        if (playing) sound.silence() // hung up while the sound was being read
                        c.close()
                    } else if (pcm != null && playing) {
                        _status.value = "Dialing… Enter skips"
                        val go = Runnable {
                            dialing = null
                            if (gen == generation) { _status.value = "Connecting…"; c.start() }
                        }
                        dialing = gen to go
                        main.postDelayed(go, DialSound.ms(pcm))
                    } else {
                        c.start()
                    }
                }
            } catch (e: Exception) {
                c.close()
                failRenderer(gen, e)
            } catch (e: LinkageError) {
                c.close()
                failRenderer(gen, e)
            }
        }
    }

    /** Offline demo: draws a fixed RIP screen with no network. */
    fun demo() {
        stop()
        _target.value = null
        val gen = ++generation
        _screen.value = Screen.TERMINAL
        _view.value = ViewChoice()
        _status.value = "Offline demo · no network"
        sixelSession = false
        actions.execute {
            try {
                init(gen, GraphicsMode.RIP_154.probe)
                synchronized(engine) {
                    if (gen != generation) return@execute
                    val s = DemoScene.all
                    val m = mux ?: return@execute
                    for (z in s.toByteArray(StandardCharsets.US_ASCII)) m.accept(z.toInt() and 255)
                    m.flush()
                    publish()
                }
            } catch (e: Exception) {
                failRenderer(gen, e)
            } catch (e: LinkageError) {
                failRenderer(gen, e)
            }
        }
    }

    fun disconnect() {
        stop()
        _screen.value = Screen.CONNECT
    }

    /**
     * A copy of the scrollback and the current screen, or null with no session. Waits for the engine lock, which a
     * busy RIP feed can hold, so call it off the main thread.
     */
    fun scrollback(): ScrollbackCopy? = synchronized(engine) { if (_frame.value == null) null else ansi?.history() }

    fun toggleForceText() {
        _view.value = _view.value.toggled()
    }

    /** Sends text typed by the user. [enter] appends a carriage return. */
    fun send(text: String, enter: Boolean = false) {
        if (skipDial() || transferBusy()) return
        stream.gate.userSends(masked = false)
        conn?.send(encodeText(if (enter) text + "\r" else text, utf8))
    }

    /** Like [sendRaw], for what must not be readable anywhere: the hidden entry, and a line typed at a password question. */
    fun sendMasked(text: String) {
        if (skipDial() || transferBusy()) return
        stream.gate.userSends(masked = true)
        conn?.send(encodeText(text, utf8))
    }

    /** The session whose dialing sound plays, and what connects it when the sound has ended. */
    @Volatile private var dialing: Pair<Int, Runnable>? = null

    /** A key during the dialing sound ends it and connects now. It goes nowhere else. */
    private fun skipDial(): Boolean {
        val go = dialing?.takeIf { it.first == generation }?.second ?: return false
        main.removeCallbacks(go)
        sound.silence()
        main.post(go)
        return true
    }

    /** The hidden entry opened or closed. */
    fun maskedEntry(open: Boolean) = stream.gate.maskedEntry(open)

    /**
     * Sends a quick text, unless the board is asking for a password. False when it was not sent; during the dialing
     * sound the tap only skips the sound.
     */
    fun sendQuick(q: QuickText): Boolean {
        val g = stream.gate
        if (conn?.closed != false || !QuickTexts.maySend(g.masked, g.atPrompt, transferBusy())) return false
        if (skipDial()) return false
        send(q.text, q.enter)
        return true
    }

    /** Starts writing what the board sends to [uri], a document the user just made in the system picker. */
    fun startSaving(uri: Uri, form: LogForm) {
        val sink = transferFiles.sink(uri)
        val c = conn
        val t = stream
        if (c == null || c.closed || _saving.value is LogState.Saving) {
            Thread({ sink.discard() }, "bbs-file-tidy").start()
            if (_saving.value !is LogState.Saving) _saving.value = LogState.Ended(0, LogFault.NO_SESSION)
            return
        }
        // Slow storage can finish an earlier file late; only the newest file is shown.
        val turn = ++fileTurn
        val log = SessionLog(sink, form, charset, t.gate, { if (turn == fileTurn) _saving.value = it }, sixel = sixelSession)
        log.start()
        t.log = log
        if (c.closed) log.stop()
    }

    fun stopSaving() {
        stream.log?.stop()
    }

    fun dismissSaving() {
        val s = _saving.value
        if (s is LogState.Ended) _saving.compareAndSet(s, null)
    }

    fun sendRaw(text: String) {
        if (skipDial() || transferBusy()) return
        stream.gate.userSends(masked = false)
        conn?.send(encodeText(text, utf8))
    }

    /** A tap in RIP pixel coordinates. Dispatched off the UI thread, as in the alpha. */
    fun tap(x: Int, y: Int) {
        if (transferBusy()) return
        stream.gate.userSends(masked = false)
        val gen = generation
        val watch = regionWatch
        val touched = watch.revision
        val two = rip2
        val touched2 = two?.regionRevision
        try {
            actions.execute {
                synchronized(engine) {
                    if (gen != generation || !seenRip || watch !== regionWatch || watch.revision != touched) return@execute
                    try {
                        if (two != null) {
                            if (two !== rip2 || two.regionRevision != touched2) return@execute
                            sendBytes(gen, two.tap(x, y))
                            ripRevision++ // a button may clear the screen
                            afterRip2(gen, two)
                            if (rip2Order?.waits == true) main.post(rip2Wake) // afterRip2 may have taken the waiting turn away
                            publish()
                            return@execute
                        }
                        NativeRip.tap(x, y)
                        sendBytes(gen, NativeRip.drain())
                        publish()
                    } catch (ex: RuntimeException) {
                        conn?.close()
                        if (gen == generation) _status.value = "RIP input error; disconnected"
                    }
                }
            }
        } catch (ignored: RejectedExecutionException) {
        }
    }

    // ---- file transfer (#9) ----

    /** While a transfer owns the stream a typed key would land in the middle of it. */
    private fun transferBusy(): Boolean = _transfer.value?.busy == true

    private fun newTransfer(gen: Int, c: Connection, board: String): FileTransfer? {
        if (gen != generation) return null
        val s = stream
        val t = FileTransfer(
            send = c::send,
            dropBlocks = c::dropBlocks,
            terminal = { b ->
                val m = mux
                if (gen == generation && m != null) {
                    for (z in b) {
                        s.board(z.toInt() and 255)
                        m.accept(z.toInt() and 255)
                    }
                    m.flush()
                    s.settle(ansi)
                    terminalFed = true
                }
            },
            clean = { c.receivesBinary },
            show = { if (gen == generation) _transfer.value = it },
            clock = android.os.SystemClock::elapsedRealtime,
            partials = partialFiles.forBoard(board),
            frame = c::frame,
        )
        fileTransfer = t
        return t
    }

    /** Call with [engine] held. Bytes that went to a transfer change nothing on the terminal, so no frame is drawn. */
    private fun publishIfFed() {
        if (!terminalFed) return
        terminalFed = false
        publish()
        main.removeCallbacks(releaseHeld)
        if (soundStream?.holding == true) {
            heldGeneration = generation
            main.postDelayed(releaseHeld, HELD_TEXT_MS)
        }
    }

    /** The board went quiet inside what might have been music: it was text after all. */
    private fun showHeldText() {
        val gen = heldGeneration
        try {
            actions.execute {
                synchronized(engine) {
                    if (gen != generation) return@execute
                    soundStream?.release()
                    stream.settle(ansi)
                    publish()
                }
            }
        } catch (ignored: RejectedExecutionException) {
        }
    }

    /** The app went to or came back from the background; it is silent while away. */
    fun onVisible(visible: Boolean) {
        sound.foreground = visible
    }

    /** Runs a choice from the transfer dialogs off the UI thread: it may open or remove a document. */
    private fun onTransfer(action: (FileTransfer) -> Unit) {
        val gen = generation
        val c = conn ?: return
        try {
            actions.execute {
                try {
                    synchronized(engine) {
                        val t = fileTransfer
                        if (gen != generation || t == null) return@execute
                        action(t)
                        publishIfFed()
                        if (t.active && pumpFor != gen) {
                            pumpFor = gen
                            c.fullSpeed()
                            Thread({ pumpTransfer(gen, t, c) }, "bbs-transfer").apply { isDaemon = true }.start()
                        }
                    }
                } catch (e: RuntimeException) {
                    failTransfer(gen, c)
                }
            }
        } catch (ignored: RejectedExecutionException) {
        }
    }

    /** Timers, and the file blocks of an upload, for as long as a transfer runs. Waits for the line outside [engine]. */
    private fun pumpTransfer(gen: Int, t: FileTransfer, c: Connection) {
        try {
            while (true) {
                var epoch = 0
                val block = synchronized(engine) {
                    if (gen != generation || !t.active) {
                        if (pumpFor == gen) pumpFor = -1
                        return
                    }
                    t.tick()
                    publishIfFed()
                    epoch = c.blockEpoch
                    t.nextBlock()
                }
                if (block == null) Thread.sleep(PUMP_IDLE_MS) else c.sendBlock(block, epoch)
            }
        } catch (e: RuntimeException) {
            failTransfer(gen, c)
        }
    }

    /** The renderer refused what followed a transfer, as it can for any received bytes: end the session visibly. */
    private fun failTransfer(gen: Int, c: Connection) {
        c.close()
        if (gen == generation) _status.value = "RIP input error; disconnected"
    }

    fun acceptDownload() = onTransfer { it.acceptDownload() }

    fun refuseTransfer() = onTransfer { it.refuse() }

    fun skipTransferFile() = onTransfer { it.skipFile() }

    fun cancelTransfer() = onTransfer { it.cancel() }

    /** [uri] is the document the user just made in the system picker for the file on offer; [resume]: go on from the kept part. */
    fun saveTransferTo(uri: Uri, resume: Boolean) {
        val sink = transferFiles.sink(uri)
        if (conn == null || _transfer.value !is TransferState.File) {
            Thread({ sink.discard() }, "bbs-transfer-tidy").start()
            return
        }
        onTransfer { if (!it.saveTo(sink, resume)) sink.discard() }
    }

    /** [tree] is the folder the user just chose for the file on offer and those after it. */
    fun saveTransfersIn(tree: Uri) = onTransfer { it.saveAllIn(PickedFolder(getApplication(), transferFiles, tree)) }

    /** [uris] are the documents the user just picked to send. */
    fun uploadFrom(uris: List<Uri>) = onTransfer {
        if (!it.upload(uris.map(transferFiles::source))) {
            // The board stopped waiting while the picker was open.
            _transfer.value = TransferState.Ended(true, null, 0, TransferFault.NO_ANSWER, TransferState.Partial.NONE)
        }
    }

    /** The Transfer button: for XMODEM and YMODEM, which do not announce themselves. A board's own offer goes first. */
    fun openTransferMenu() {
        if (conn != null) _transfer.compareAndSet(null, TransferState.Menu)
    }

    fun closeTransferMenu() {
        _transfer.compareAndSet(TransferState.Menu, null)
    }

    fun receiveYmodem() = onTransfer { if (!it.receiveYmodem()) notStarted(false) }

    /** [uri] is the document the user just made for the file. */
    fun receiveXmodem(uri: Uri) {
        val sink = transferFiles.sink(uri)
        if (conn == null) {
            Thread({ sink.discard() }, "bbs-transfer-tidy").start()
            return
        }
        onTransfer {
            if (!it.receiveXmodem(sink)) {
                sink.discard()
                notStarted(false)
            }
        }
    }

    fun uploadWith(protocol: ManualProtocol, uris: List<Uri>) = onTransfer {
        if (!it.uploadWith(protocol, uris.map(transferFiles::source))) notStarted(true)
    }

    /** The session ended while the menu or a picker was open. A board's own offer that came in between stays. */
    private fun notStarted(upload: Boolean) {
        _transfer.compareAndSet(
            TransferState.Menu,
            TransferState.Ended(upload, null, 0, TransferFault.CONNECTION_LOST, TransferState.Partial.NONE),
        )
    }

    fun keepPartialDownload() = onTransfer { it.keepPartial() }

    fun deletePartialDownload() = onTransfer { it.deletePartial() }

    fun dismissTransfer() {
        val s = _transfer.value
        // One that asks about a partial download goes only by its two buttons.
        if (s is TransferState.Ended && s.keep == null) _transfer.compareAndSet(s, null)
    }

    override fun onCleared() {
        destroyed = true
        stop()
        actions.shutdownNow()
    }

    private fun init(gen: Int, ver: String, grid: TermSize = TermSize.S80X25, charset: Charset = Charset.CP437, ripTwo: Boolean = false, sixel: Boolean = false) {
        synchronized(engine) {
            if (generation != gen) return
            NativeRip.reset()
            val two = if (ripTwo) Rip2Engine(extras = ver == GraphicsMode.RIP_20X.probe, icons = { RipIcons.current }, clock = android.os.SystemClock::elapsedRealtime) else null
            two?.drainText() // the clear of a new engine; the grid is new too
            rip2 = two
            rip2Pixels = if (two != null) IntArray(two.width * two.height) else IntArray(0)
            seenRip = false
            sceneRevision = -1L
            sceneDrawn = false
            // Every Ansi and RIP-feed output here answers a BBS query: an automatic reply (D-037), not user input.
            val a = Ansi(grid.cols, grid.rows, charset == Charset.UTF_8, sixel) { s -> sendReply(gen, s.toByteArray(StandardCharsets.US_ASCII)) }
            ansi = a
            val s = stream
            // RIP_RESET_WINDOWS and RIP_ERASE_WINDOW clear the text window (RIPscrip 1.54). The plain text lives in
            // the Ansi grid, so clear it there and home the cursor, in stream order (the mux hands the RIP line over
            // before any text that follows it). Fed as ANSI so the grid code itself is unchanged.
            val tw = RipTextWindow { CLEAR_TEXT.forEach { a.accept(it.code) } }
            // RipMux, then music, then the session file and its password gate, then the grid.
            val music = SoundStream(
                { s.text(it, a) },
                { if (gen == generation) sound.bell() },
                { if (gen == generation) sound.play(it) },
                sixel,
            )
            soundStream = music
            textWindow = tw
            val regions = com.barelybooting.rip.protocol.RipRegionWatch()
            regionWatch = regions
            val order = two?.let {
                Rip2Order(it, music::accept) { b ->
                    music.release() // as below
                    seenRip = true
                    ripRevision++
                    it.feed(b)
                    afterRip2(gen, it)
                }
            }
            rip2Order = order
            mux = RipMux(
                ver,
                { b ->
                    if (order == null) return@RipMux music.accept(b)
                    if (s.log != null) order.catchUp() // saving may have begun while text waited
                    order.plain(b)
                },
                { b ->
                    if (order != null) {
                        order.rip(b)
                        if (s.log != null) order.catchUp()
                        return@RipMux
                    }
                    music.release() // text held back came before this RIP line
                    seenRip = true
                    ripRevision++
                    regions.feed(b)
                    tw.feed(b)
                    a.fit(tw.window?.rows ?: 0)
                    NativeRip.feed(b)
                    sendReply(gen, NativeRip.drain())
                    if (NativeRip.unsupported()) throw IllegalStateException("Unsupported RIP coordinate mode")
                },
                { sendReply(gen, it) },
                stx = ripTwo,
            )
            publish()
        }
    }

    /** What the 2.0 engine has for the host, for the text grid and for later. Call with [engine] held. */
    private fun afterRip2(gen: Int, two: Rip2Engine) {
        sendReply(gen, two.drain())
        val a = ansi
        a?.fit(two.textWindow?.takeIf { it.active }?.rows ?: 0)
        if (a != null) two.drainText()?.forEach { a.accept(it.code) }
        main.removeCallbacks(rip2Wake)
        val at = two.nextWakeMillis()
        if (at >= 0) main.postDelayed(rip2Wake, (at - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(1))
    }

    /** A |3D delay has passed, or a heavy picture goes on after a pause for other work. */
    private fun wakeRip2() {
        val gen = generation
        try {
            actions.execute {
                synchronized(engine) {
                    val two = rip2
                    if (gen != generation || two == null) return@execute
                    two.tick(android.os.SystemClock.elapsedRealtime())
                    ripRevision++
                    afterRip2(gen, two)
                    if (rip2Order?.resume() == true) main.post(rip2Wake)
                    stream.settle(ansi)
                    publish()
                }
            }
        } catch (ignored: RejectedExecutionException) {
            // The queue of taps is full; the picture must still go on.
            if (!destroyed) main.postDelayed(rip2Wake, 100)
        }
    }

    /** Copies the engine state into a frame for the UI. Call with [engine] held. */
    private fun publish() {
        val a = ansi ?: return
        val two = rip2
        val bitmap = if (seenRip && two != null) {
            two.snapshot(rip2Pixels)
            if (sceneRevision != ripRevision) {
                sceneRevision = ripRevision
                sceneDrawn = SceneCheck.drawn(rip2Pixels)
            }
            Bitmap.createBitmap(rip2Pixels, two.width, two.height, Bitmap.Config.ARGB_8888)
        } else if (seenRip) {
            NativeRip.snapshot(pixels)
            if (sceneRevision != ripRevision) {
                sceneRevision = ripRevision
                sceneDrawn = SceneCheck.drawn(pixels)
            }
            Bitmap.createBitmap(pixels, 640, 400, Bitmap.Config.ARGB_8888)
        } else {
            null
        }
        val tw = textWindow
        _frame.value = TerminalFrame(
            a.chars.clone(), a.fg.clone(), a.bg.clone(), bitmap, seenRip, a.y,
            ripScene = seenRip && sceneDrawn,
            textWindow = if (two != null) two.textWindow?.takeIf { it.active }?.toEga(two.height) else tw?.window,
            cols = a.cols, rows = a.rows, ext = a.ext?.clone(), cursorCol = a.x, cursorVisible = a.cursorVisible,
            pictures = a.pictures?.snapshot(),
        )
    }

    /** The view places text windows in 640x350 lines, as RIPscrip 1.54 counts them. */
    private fun Rip2TextWindow.toEga(height: Int) =
        RipTextWindow.Window(x0, y0 * 350 / height, x1, ((y1 + 1) * 350 / height - 1).coerceAtLeast(y0 * 350 / height), cols, rows)

    private fun sendReply(gen: Int, b: ByteArray?) {
        val c = conn
        if (b != null && generation == gen && c != null) c.reply(b)
    }

    private fun sendBytes(gen: Int, b: ByteArray?) {
        val c = conn
        if (b != null && generation == gen && c != null) c.send(b)
    }

    private fun failRenderer(gen: Int, e: Throwable) {
        if (gen == generation) _status.value = "Renderer unavailable: " + e.javaClass.simpleName
    }

    /**
     * Blocks the reader thread until the user decides. Refused on timeout, dismissal, or a closed session.
     * The UI callback is a no-op once the attempt is decided, so a late callback cannot accept it.
     */
    private fun awaitTrust(gen: Int, message: String): Boolean {
        if (gen != generation || destroyed) return false
        val req = TrustRequest(message)
        main.post {
            if (gen == generation && !destroyed && !req.decision.isDecided()) {
                _trust.value = req
                // The 60 s countdown starts when the dialog is shown, so the user gets the full minute.
                main.postDelayed({ expireTrust(req) }, HOST_KEY_DECISION_MS)
            } else {
                req.decide(false)
            }
        }
        // Backstop only: if the UI never shows the dialog, the reader still gives up (refuses) after a bounded wait.
        val accepted = req.decision.await(HOST_KEY_DECISION_MS + SHOW_SLACK_MS)
        if (_trust.value === req) _trust.value = null
        return accepted && gen == generation
    }

    /**
     * Blocks the reader thread until the user decides. Refused on timeout, dismissal, or a closed session.
     * Accepting replacement only sets the decision; the connection then writes the new key before it trusts it.
     */
    private fun awaitChangedKey(gen: Int, req: HostKeyChange): Boolean {
        if (gen != generation || destroyed) return false
        main.post {
            if (gen == generation && !destroyed && !req.decision.isDecided()) {
                _changedKey.value = req
                main.postDelayed({ expireChangedKey(req) }, HOST_KEY_DECISION_MS)
            } else {
                req.answer(false)
            }
        }
        val replaced = req.decision.await(HOST_KEY_DECISION_MS + SHOW_SLACK_MS)
        if (_changedKey.value === req) _changedKey.value = null
        return replaced && gen == generation
    }

    /** The changed-key dialog's second step: from the refuse choice, offer replacement. Refusal stays the default. */
    fun offerReplaceChangedKey(req: HostKeyChange) {
        if (_changedKey.value === req) req.offerReplace()
    }

    /**
     * Called by the changed-key dialog. Replacement is only accepted at the confirm stage (see [HostKeyChange.answer]),
     * so a single tap on the first dialog can never replace a saved key.
     */
    fun answerChangedKey(req: HostKeyChange, replace: Boolean) {
        if (req.answer(replace) && _changedKey.value === req) _changedKey.value = null
    }

    /** Blocks the reader thread until the user types the SSH password. Null on Cancel, timeout or a closed session. */
    private fun awaitPassword(gen: Int, req: PasswordRequest): String? {
        if (gen != generation || destroyed) return null
        main.post {
            if (gen == generation && !destroyed && !req.isDecided()) {
                _passwordAsked.value = req
                main.postDelayed({ answerPassword(req, null) }, PASSWORD_MS)
            } else {
                req.answer(null)
            }
        }
        val given = req.await(PASSWORD_MS + SHOW_SLACK_MS)
        _passwordAsked.compareAndSet(req, null)
        return given.takeIf { gen == generation }
    }

    /** Called by the password dialog: what was typed, or null for Cancel. */
    fun answerPassword(req: PasswordRequest, password: String?) {
        req.answer(password)
        _passwordAsked.compareAndSet(req, null)
    }

    /** Called by the trust dialog. The first decision wins; a late answer after the timeout does nothing. */
    fun answerTrust(req: TrustRequest, accept: Boolean) {
        req.decide(accept)
        if (_trust.value === req) _trust.value = null
    }

    private fun expireTrust(req: TrustRequest) {
        req.decide(false)
        if (_trust.value === req) _trust.value = null
    }

    private fun expireChangedKey(req: HostKeyChange) {
        req.answer(false)
        if (_changedKey.value === req) _changedKey.value = null
    }

    private fun stop() {
        generation++
        main.removeCallbacks(releaseHeld)
        main.removeCallbacks(rip2Wake)
        dialing?.let { main.removeCallbacks(it.second) }
        dialing = null
        sound.silence()
        // Pending host-key questions belong to the session being stopped: refuse them and clear their dialogs.
        _trust.value?.decide(false)
        _trust.value = null
        _changedKey.value?.answer(false)
        _changedKey.value = null
        _passwordAsked.value?.answer(null)
        _passwordAsked.value = null
        // What came in so far is still written; a new session gets a stream and a gate of its own.
        stream.log?.stop()
        stream = newStream()
        val c = conn
        conn = null
        if (c != null) SessionService.stop(getApplication())
        _frame.value = null
        _transfer.value = null
        if (c != null) Thread(c::close, "bbs-close").start()
    }
}
