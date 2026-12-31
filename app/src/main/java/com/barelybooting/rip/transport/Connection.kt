package com.barelybooting.rip.transport

import com.barelybooting.rip.protocol.Wire
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64

/**
 * One connection with a bounded, ordered writer. No network operations on the UI thread.
 * Port of the alpha's Connection.java. SSH uses JSch with StrictHostKeyChecking=ask. Every known_hosts
 * access goes through KnownHostsStore, which writes atomically and serialises access across sessions.
 */
class Connection(
    private val ssh: Boolean,
    private val host: String,
    private val port: Int,
    private val user: String,
    private val password: String,
    private val known: File,
    private val listener: Listener,
    /** #11: set when the board logs in with the SSH key; gives null when there is none. Never called for Telnet. */
    private val loginKey: (() -> LoginKey?)? = null,
    /** The text grid, told to the board (Telnet NAWS, SSH pty). Fixed for the life of the connection. */
    private val cols: Int = 80,
    private val rows: Int = 25,
    /** Telnet only: a small receive buffer, for the modem speed setting. */
    private val smallBuffer: Boolean = false,
) {
    interface Listener {
        fun status(s: String)
        fun data(b: ByteArray)
        fun trust(message: String): Boolean

        /**
         * The server presented a key that differs from the saved one for this host and key type.
         * Return true only for an explicit, confirmed replacement; the default refuses.
         */
        fun hostKeyChanged(host: String, newFingerprint: String, savedFingerprint: String): Boolean = false

        /**
         * SSH only, after the host key is accepted: the server wants a password and none was given with the connection,
         * or it refused the last one ([retry]). [question] is the server's own wording, when it sent one. Blocks the
         * reader thread. Null gives up, which is the default.
         */
        fun password(question: String?, retry: Boolean): String? = null

        /** The receive loop has ended (remote close, error or local close). No more [data] follows. */
        fun ended() {}
    }

    @Volatile var closed = false
    @Volatile private var socket: Socket? = null
    @Volatile private var session: Session? = null
    @Volatile private var channel: ChannelShell? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var wire: Wire? = null

    /** Bounded and ordered; user writes are never merged or dropped (D-037, Outbox). */
    private val outbox = Outbox()

    fun start() {
        Thread(::run, "bbs-reader").start()
        Thread(::writeLoop, "bbs-writer").apply { isDaemon = true }.start()
    }

    private fun writeLoop() {
        while (!closed) {
            val b = outbox.take(500) ?: continue
            try {
                if (closed) return
                if (ssh) {
                    val o = output ?: return
                    o.write(b)
                    o.flush()
                } else {
                    (wire ?: return).send(b)
                }
            } catch (e: IOException) {
                // After close() the socket is gone and a write in progress fails: keep the status that said why.
                if (!closed) listener.status("Send failed")
                close()
            }
        }
    }

    private fun run() {
        try {
            val input: InputStream
            if (ssh) {
                val j = JSch()
                if (!known.exists()) known.createNewFile()
                j.setKnownHosts(known.absolutePath)
                // Captured as a local: inside the UserInfo object, the name password would resolve to its own getPassword() and recurse.
                val pw = password
                val key = loginKey?.let { it() ?: throw IOException(NO_LOGIN_KEY) }
                val s = j.getSession(user, host, port)
                session = s
                // Without one, the server is first asked to let us in as we are; only then does JSch ask for a password.
                if (pw.isNotEmpty()) s.setPassword(pw)
                s.setConfig("StrictHostKeyChecking", "ask")
                s.setConfig("PreferredAuthentications", authMethods(key != null, pw))
                applyHostKeyAlgorithms(s)
                // Read timeout: a stalled handshake or authentication must not hang the reader forever.
                s.setTimeout(30_000)
                s.setServerAliveInterval(30000)
                s.setServerAliveCountMax(3)
                s.setUserInfo(object : UserInfo, UIKeyboardInteractive {
                    private var answer: String? = null
                    private var tried = pw.isNotEmpty()
                    private var gaveUp = false

                    /** Asks once per attempt. After Cancel nothing more is asked, whatever other method JSch tries. */
                    private fun ask(question: String?, retry: Boolean): String? {
                        if (gaveUp || closed) return null
                        return listener.password(question, retry).also { if (it == null) gaveUp = true }
                    }

                    override fun getPassphrase(): String? = null
                    override fun getPassword(): String? = answer.also { answer = null }
                    override fun promptPassword(message: String?): Boolean {
                        answer = ask(null, tried)
                        tried = true
                        return answer != null
                    }
                    override fun promptKeyboardInteractive(
                        destination: String?, name: String?, instruction: String?, prompt: Array<String>, echo: BooleanArray?,
                    ): Array<String>? {
                        // Returning null here would make JSch send empty answers, so Cancel ends the login instead.
                        val given = prompt.map { ask(sanitizeStatus(it.trim()), false) ?: throw IllegalStateException("Auth cancel") }
                        return given.toTypedArray()
                    }
                    override fun promptPassphrase(message: String?): Boolean = false
                    override fun promptYesNo(message: String?): Boolean = !closed && listener.trust(message.orEmpty())
                    override fun showMessage(message: String?) {}
                })
                // Host-key checks happen during key exchange, before any password is sent.
                val repo = j.hostKeyRepository
                // #11: JSch is given the login key only once the host key is accepted, so before that there is no
                // key for it to offer. Every path below that accepts one calls this last.
                var offered = false
                fun hostAccepted() {
                    if (key == null || offered) return
                    offered = true
                    j.addIdentity(JschLoginKey(key), null)
                }
                j.hostKeyRepository = object : HostKeyRepository {
                    override fun check(host: String, key: ByteArray): Int {
                        val r = KnownHostsStore.check(known, host, key)
                        if (r == HostKeyRepository.OK) hostAccepted()
                        if (r != HostKeyRepository.CHANGED) return r
                        // Refused unless the user explicitly replaces the saved key (second confirmation in the UI).
                        val type = sshKeyType(key)
                        val saved = KnownHostsStore.savedKeys(known, host, type).joinToString(", ") { sshFingerprint(it) }
                        val confirmed = !closed && listener.hostKeyChanged(host, sshFingerprint(key), saved)
                        if (!confirmed) throw SecurityException("SSH host key changed; saved key kept")
                        // Trust follows persistence: this throws if the new key was not written, and then nothing is trusted.
                        KnownHostsStore.replaceKey(known, host, type, key)
                        hostAccepted()
                        return HostKeyRepository.OK
                    }

                    override fun add(hostkey: HostKey, ui: UserInfo?) {
                        KnownHostsStore.add(known, hostkey)
                        hostAccepted()
                    }
                    override fun remove(host: String, type: String?) = KnownHostsStore.remove(known, host, type, null)
                    override fun remove(host: String, type: String?, key: ByteArray?) =
                        KnownHostsStore.remove(known, host, type, key?.let { Base64.getEncoder().encodeToString(it) })
                    override fun getKnownHostsRepositoryID(): String = repo.knownHostsRepositoryID
                    override fun getHostKey(): Array<HostKey> = KnownHostsStore.allHostKeys(known)
                    override fun getHostKey(host: String, type: String?): Array<HostKey> =
                        KnownHostsStore.allHostKeys(known).filter { it.host == host && (type == null || it.type == type) }.toTypedArray()
                }
                if (closed) return
                s.connect(12000)
                if (closed) return
                val ch = s.openChannel("shell") as ChannelShell
                channel = ch
                ch.setPtyType("ansi", cols, rows, cols * 8, rows * 16)
                input = ch.inputStream
                output = ch.outputStream
                ch.connect(12000)
            } else {
                val s = Socket()
                socket = s
                if (closed) return
                // Behind a slow "modem" little may pile up here, or a key pressed to stop a long text seems to do nothing.
                if (smallBuffer) s.receiveBufferSize = 8192
                s.connect(InetSocketAddress(host, port), 12000)
                s.tcpNoDelay = true
                s.keepAlive = true
                input = s.getInputStream()
                output = s.getOutputStream()
            }
            if (closed) return
            val buf = ByteArray(4096)
            val decoded = ByteArrayOutputStream()
            if (!ssh) wire = Wire(output!!, cols, rows) { decoded.write(it) }
            listener.status("Connected · $host:$port" + if (ssh) " · SSH" else " · Telnet (unencrypted)")
            while (!closed) {
                val n = input.read(buf)
                if (n == -1) break
                if (ssh) {
                    listener.data(buf.copyOf(n))
                } else {
                    val w = wire!!
                    for (i in 0 until n) w.accept(buf[i].toInt())
                    if (decoded.size() > 0) {
                        listener.data(decoded.toByteArray())
                        decoded.reset()
                    }
                }
            }
            if (!closed) listener.status("Remote disconnected")
        } catch (e: Exception) {
            // JSch says "Auth fail" whichever method was refused; name the key when one was in use.
            val refused = ssh && loginKey != null && e.message.orEmpty().contains("Auth fail")
            val reason = if (refused) "$LOGIN_KEY_REFUSED: ${endReason(e)}" else endReason(e)
            if (!closed) listener.status("Connection ended: " + sanitizeStatus(reason))
        } finally {
            try {
                listener.ended()
            } finally {
                close()
            }
        }
    }

    /** A file transfer has begun: the small receive buffer is only for screens. */
    fun fullSpeed() {
        if (smallBuffer) runCatching { socket?.receiveBufferSize = 256 * 1024 }
    }

    /** A user write: typed keys, the key bar, the composer, hidden entry, RIP taps. Never merged or dropped. */
    fun send(b: ByteArray) {
        if (closed || output == null || (!ssh && wire == null) || b.isEmpty()) return
        if (!outbox.offerUser(b) && !closed) {
            // The connection is not taking writes: say so and end the session rather than buffer input without limit.
            listener.status("Send queue full; disconnected")
            close()
        }
    }

    /**
     * An automatic reply to the BBS's terminal query (RIP version query, ANSI DSR/DA, RIP text-variable queries).
     * Identical waiting replies are merged; past the bound the session ends with a status that says why (D-037).
     */
    fun reply(b: ByteArray) {
        if (closed || output == null || (!ssh && wire == null) || b.isEmpty()) return
        if (outbox.offerReply(b) == Outbox.Reply.REFUSED && !closed) {
            listener.status("Too many terminal queries from the BBS; disconnected")
            close()
        }
    }

    /**
     * #9: true when every byte value arrives as the board sent it. SSH always does; Telnet only once the board agreed
     * to send binary. Before that a CR may have a NUL added or lost, so a download asks for escaped control characters.
     */
    val receivesBinary: Boolean get() = ssh || wire?.receivesBinary == true

    /** XMODEM and YMODEM: see [Wire.Framing]. SSH has no framing of its own to change. */
    fun frame(f: Wire.Framing) {
        wire?.framing = f
    }

    /** #9: see [Outbox.blockEpoch]. */
    val blockEpoch: Int get() = outbox.blockEpoch

    /** #9: queues one block of an upload and waits for room, so the line sets the pace. False when it is out of date. */
    fun sendBlock(b: ByteArray, epoch: Int): Boolean {
        while (!closed) {
            when (outbox.offerBlock(b, epoch, 500)) {
                Outbox.Block.QUEUED -> return true
                Outbox.Block.STALE -> return false
                Outbox.Block.FULL -> {}
            }
        }
        return false
    }

    fun dropBlocks() = outbox.dropBlocks()

    fun close() {
        closed = true
        outbox.close()
        runCatching { socket?.close() }
        runCatching { channel?.disconnect() }
        runCatching { session?.disconnect() }
    }
}

/** Key type named in an SSH host key blob: a length-prefixed string at its start, e.g. "ssh-rsa". */
internal fun sshKeyType(blob: ByteArray): String {
    val len = java.nio.ByteBuffer.wrap(blob, 0, 4).int
    return String(blob, 4, len, Charsets.US_ASCII)
}

/**
 * JSch's default ssh-ed25519 signature class (jce.SignatureEd25519) needs the JDK 15 Ed25519 provider and throws
 * UnsupportedOperationException on Android below API 33 or so, so JSch silently drops ssh-ed25519 and an Ed25519-only
 * server fails with "no acceptable host key". JSch's own bc.SignatureEd25519 uses BouncyCastle's lightweight API
 * (org.bouncycastle.crypto.signers.Ed25519Signer): no JCA provider is registered, and the setting is per session,
 * not a global default. Host-key verification only needs the signature check.
 */
internal const val ED25519_SIGNATURE_CLASS = "com.jcraft.jsch.bc.SignatureEd25519"

internal fun applyHostKeyAlgorithms(s: Session) {
    s.setConfig("ssh-ed25519", ED25519_SIGNATURE_CLASS)
}

/** SHA-256 fingerprint in the form the OpenSSH and JSch prompts print: "SHA256:" plus unpadded base64. */
internal fun sshFingerprint(blob: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(blob))

/** True when a known_hosts line is an unhashed entry for [host] with key type [type]. */
internal fun isEntryFor(line: String, host: String, type: String): Boolean {
    val f = line.trim().split(Regex("\\s+"))
    val i = if (f.firstOrNull()?.startsWith("@") == true) 1 else 0
    if (f.size < i + 3 || f[0].startsWith("#")) return false
    return f[i].split(',').contains(host) && f[i + 1] == type
}

/**
 * rc7: the reason shown after "Connection ended: ". A Telnet connect to an unknown host throws a bare
 * UnknownHostException whose message is only the host name, so the status read "Connection ended: <host>" and
 * StatusText could not explain it (JSch wraps the same failure with the class name, which it could). Name it.
 */
internal fun endReason(e: Exception): String {
    val msg = e.message ?: return e.javaClass.simpleName
    return if (e is java.net.UnknownHostException && !msg.contains("UnknownHost")) "UnknownHostException: $msg" else msg
}

/**
 * Makes text that may carry server-chosen content (an exception message built from an SSH disconnect
 * reason or a socket error) safe to show in the one-line status bar: control characters and anything
 * outside the BMP-safe printable range become '?', and the length is capped. The UI is Compose text, not
 * a terminal, so an escape sequence cannot move a cursor or retitle a window; this keeps a hostile
 * server from filling the status line with an unbounded or multi-line message.
 */
internal fun sanitizeStatus(s: String, max: Int = 120): String {
    val b = StringBuilder(minOf(s.length, max + 1))
    for (c in s) {
        if (b.length >= max) {
            b.append('\u2026')
            break
        }
        b.append(if (isUnsafeStatusChar(c)) '?' else c)
    }
    return b.toString()
}

/**
 * True for any char that must not reach the status line from server-controlled text: C0/C1 controls (incl. NEL),
 * DEL, line/paragraph separators, every Unicode format char (bidi marks/embeddings/overrides/isolates, ALM,
 * zero-width, soft hyphen, word joiner, BOM, interlinear annotation), surrogates, private-use and unassigned.
 */
internal fun isUnsafeStatusChar(c: Char): Boolean {
    if (c.isSurrogate()) return true
    return when (Character.getType(c).toByte()) {
        Character.CONTROL, Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
        Character.PRIVATE_USE, Character.UNASSIGNED -> true
        else -> c.code == 0x180E
    }
}
