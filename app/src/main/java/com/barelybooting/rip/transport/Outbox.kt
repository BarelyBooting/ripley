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
 *
 * A file upload (#9) is a third kind, file blocks, in the same order. It has its own small limit, and a full queue is
 * normal there: the uploader waits for the line instead of the session ending. Blocks belong to an epoch, so blocks
 * made out of date by [dropBlocks] (a cancel, or the board asking for another position) can never be written later,
 * not even one whose offer was already waiting for room.
 */
class Outbox(private val userLimit: Int = 128, private val replyLimit: Int = 32, private val blockLimit: Int = 4) {
    enum class Reply { QUEUED, MERGED, REFUSED }
    enum class Block { QUEUED, FULL, STALE }

    private class Item(val bytes: ByteArray, val replyKey: String?, val block: Boolean = false)

    private val lock = Object()
    private val items = ArrayDeque<Item>()
    private val waitingReplies = HashSet<String>()
    private var waitingUser = 0
    private var waitingBlocks = 0
    private var closed = false

    /** The epoch a new file block belongs to. */
    @Volatile var blockEpoch = 0
        private set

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

    /** Queues a file block, waiting up to [timeoutMs] for room. */
    fun offerBlock(bytes: ByteArray, epoch: Int, timeoutMs: Long): Block = synchronized(lock) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!closed && epoch == blockEpoch && waitingBlocks >= blockLimit) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) return Block.FULL
            lock.wait(left)
        }
        if (closed || epoch != blockEpoch) return Block.STALE
        items.addLast(Item(bytes, null, block = true))
        waitingBlocks++
        lock.notifyAll()
        Block.QUEUED
    }

    /** Forgets every waiting file block and turns away those still being offered. Other writes keep their place. */
    fun dropBlocks() = synchronized(lock) {
        blockEpoch++
        items.removeAll { it.block }
        waitingBlocks = 0
        lock.notifyAll()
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
        when {
            it.block -> {
                waitingBlocks--
                lock.notifyAll()
            }
            it.replyKey == null -> waitingUser--
            else -> waitingReplies.remove(it.replyKey)
        }
        it.bytes
    }

    /** Waiting writes (for the tests). */
    fun size(): Int = synchronized(lock) { items.size }

    fun close() = synchronized(lock) {
        closed = true
        items.clear()
        waitingReplies.clear()
        waitingUser = 0
        waitingBlocks = 0
        lock.notifyAll()
    }
}
