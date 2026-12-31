package com.barelybooting.rip.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How long a host-key question waits for the user before it is refused. Shared by the UI and the reader thread. */
internal const val HOST_KEY_DECISION_MS = 60_000L
/** How long the SSH password question waits. OpenSSH servers hang up on an unfinished login after 120 s. */
internal const val PASSWORD_MS = 100_000L
/** Extra wait for the UI to show the dialog before the reader thread gives up and refuses (fail closed). */
internal const val SHOW_SLACK_MS = 10_000L

/**
 * One host-key decision, owned by one attempt. The first decision wins: an answer, a timeout, a dismissal, or a
 * session stop. Every later callback for the same attempt is a no-op, so a late or duplicate UI callback cannot
 * authorise an attempt that has already been refused. Refusal is the default: [await] returns false unless
 * [decide] was called with true before the deadline.
 */
class HostKeyDecision {
    private val lock = Any()
    private val latch = CountDownLatch(1)
    private var outcome: Boolean? = null

    /** Records the decision if none was made yet. Returns true only for the call that made it. */
    fun decide(accept: Boolean): Boolean {
        synchronized(lock) {
            if (outcome != null) return false
            outcome = accept
        }
        latch.countDown()
        return true
    }

    fun isDecided(): Boolean {
        synchronized(lock) {
            return outcome != null
        }
    }

    /** Blocks the reader thread until a decision, or refuses once [timeoutMs] has passed. True only for an accept. */
    fun await(timeoutMs: Long): Boolean {
        try {
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) decide(false)
        } catch (e: InterruptedException) {
            decide(false)
            Thread.currentThread().interrupt()
        }
        synchronized(lock) {
            return outcome == true
        }
    }
}

/** A "trust this unknown key?" question. Accepting it is an explicit act; anything else refuses. */
class TrustRequest(val message: String) {
    val decision = HostKeyDecision()

    /** The host, key type and fingerprint read from [message] for display, or null to show [message] as it is. */
    val prompt: HostKeyPrompt? = HostKeyPrompt.parse(message)

    fun decide(accept: Boolean): Boolean = decision.decide(accept)
}

/**
 * The SSH server wants a password and the reader thread is waiting for it. [question] is the server's own wording, if
 * any; [retry] says that it refused the last password. The answer is handed over once and not kept here.
 */
class PasswordRequest(val host: String, val user: String, val question: String?, val retry: Boolean) {
    private val decision = HostKeyDecision()
    private val lock = Any()
    private var text: String? = null

    fun isDecided(): Boolean = decision.isDecided()

    /** The user's answer, or null for Cancel. Only the first answer counts. */
    fun answer(password: String?) {
        synchronized(lock) {
            if (decision.isDecided()) return
            text = password
            decision.decide(password != null)
        }
    }

    /** Blocks the reader thread. Null after Cancel or once [timeoutMs] has passed. */
    fun await(timeoutMs: Long): String? {
        val given = decision.await(timeoutMs)
        synchronized(lock) {
            return text.also { text = null }.takeIf { given }
        }
    }
}

/**
 * The parts of JSch's unknown-host question (StrictHostKeyChecking=ask), for a clearer dialog (0.9.0): the host as
 * JSch names it ("[host]:port" for a port other than 22), the key type ("ED25519", "ECDSA", "RSA") and the
 * fingerprint exactly as JSch printed it ("SHA256:" plus unpadded base64). Parsing is display only: the decision is
 * still the user's explicit answer to this request, and an unparsed message is shown whole.
 */
data class HostKeyPrompt(val host: String, val keyType: String, val fingerprint: String) {
    companion object {
        private val HOST = Regex("""^The authenticity of host '(.+)' can't be established\.$""")
        private val KEY = Regex("""^(\S+) key fingerprint is (\S+)\.$""")

        fun parse(message: String): HostKeyPrompt? {
            val lines = message.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val host = lines.firstNotNullOfOrNull { HOST.matchEntire(it) }?.groupValues?.get(1) ?: return null
            val key = lines.firstNotNullOfOrNull { KEY.matchEntire(it) } ?: return null
            return HostKeyPrompt(host, key.groupValues[1], key.groupValues[2])
        }
    }
}

/**
 * A changed host key the reader thread is waiting on. The default answer is refuse. Replacing the saved key takes
 * two steps: [offerReplace] moves from [Stage.REFUSE_OR_REPLACE] to [Stage.CONFIRM_REPLACE], and only
 * [answer] at the confirm stage can accept a replacement.
 */
class HostKeyChange(val host: String, val newFingerprint: String, val savedFingerprint: String) {
    enum class Stage { REFUSE_OR_REPLACE, CONFIRM_REPLACE }

    val decision = HostKeyDecision()
    private val lock = Any()
    private val _stage = MutableStateFlow(Stage.REFUSE_OR_REPLACE)
    val stage: StateFlow<Stage> = _stage.asStateFlow()

    /** Moves to the confirmation stage. Only possible while undecided, and only from the first stage. */
    fun offerReplace(): Boolean {
        synchronized(lock) {
            if (decision.isDecided() || _stage.value != Stage.REFUSE_OR_REPLACE) return false
            _stage.value = Stage.CONFIRM_REPLACE
            return true
        }
    }

    /**
     * Records the user's answer. A replacement is ignored unless the stage is [Stage.CONFIRM_REPLACE], so a single
     * call from the first dialog can never replace a saved key. Refusal is always accepted. Returns true only for
     * the call that decided.
     */
    fun answer(replace: Boolean): Boolean {
        synchronized(lock) {
            if (replace && _stage.value != Stage.CONFIRM_REPLACE) return false
            return decision.decide(replace)
        }
    }
}
