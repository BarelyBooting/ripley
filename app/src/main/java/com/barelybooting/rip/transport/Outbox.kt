package com.barelybooting.rip.transport

/**
 * The bounded, ordered queue between the app and the connection's writer thread (owner ruling D-037, 0.9.0).
 *
 * Two kinds of write share one first-in, first-out order:
 *  - user writes (typed keys, the key bar, the composer, hidden entry, RIP taps): never merged or dropped. When
 *    [userLimit] of them are waiting the offer is refused, and the caller ends the session with a status that
 *    says why (visible backpressure; nothing is buffered without limit and nothing is lost silently);
 *  - automatic replies to the BBS's terminal queries (RIP version query ESC[!, ANSI DSR/DA, RIP $...$ queries):
 *    a reply byte-for-byte identical to one still waiting is merged into it, because an identical query asked again
 *    before the first answer left is answered by that answer. At most [replyLimit] different replies wait; a
 *    different reply past that is refused and the caller ends the session visibly.
 *
 * Memory is bounded by the two limits. Before D-037 every reply was its own write in a 128-entry queue, so a burst
 * of about 1,000 identical queries (lab case h9) ended the session with "Send queue full; disconnected".
 */
class Outbox(private val userLimit: Int = 128, private val replyLimit: Int = 32) {
    enum class Reply { QUEUED, MERGED, REFUSED }

    private class Item(val bytes: ByteArray, val replyKey: String?)

    private val lock = Object()
    private val items = ArrayDeque<Item>()
    private val waitingReplies = HashSet<String>()
    private var waitingUser = 0
    private var closed = false

    /** Counts for the qualification record and the tests. */
    @Volatile var merged = 0L
        private set

    /** Queues a user write. False when [userLimit] user writes are already waiting, or after [close]. */
    fun offerUser(bytes: ByteArray): Boolean = synchronized(lock) {
        if (closed || waitingUser >= userLimit) return false
        items.addLast(Item(bytes.copyOf(), null))
        waitingUser++
        lock.notifyAll()
        true
    }

    /** Queues an automatic reply, merges it into an identical waiting one, or refuses it (see the class comment). */
    fun offerReply(bytes: ByteArray): Reply = synchronized(lock) {
        if (closed) return Reply.REFUSED
        val key = String(bytes, Charsets.ISO_8859_1)
        if (key in waitingReplies) {
            merged++
            return Reply.MERGED
        }
        if (waitingReplies.size >= replyLimit) return Reply.REFUSED
        items.addLast(Item(bytes.copyOf(), key))
        waitingReplies.add(key)
        lock.notifyAll()
        Reply.QUEUED
    }

    /** The next write in order, waiting up to [timeoutMs]; null on timeout or after [close]. */
    fun take(timeoutMs: Long): ByteArray? = synchronized(lock) {
        val end = System.currentTimeMillis() + timeoutMs
        while (items.isEmpty() && !closed) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return null
            lock.wait(left)
        }
        if (closed) return null
        val it = items.removeFirst()
        if (it.replyKey == null) waitingUser-- else waitingReplies.remove(it.replyKey)
        it.bytes
    }

    /** Waiting writes (for the tests). */
    fun size(): Int = synchronized(lock) { items.size }

    fun close() = synchronized(lock) {
        closed = true
        items.clear()
        waitingReplies.clear()
        waitingUser = 0
        lock.notifyAll()
    }
}
