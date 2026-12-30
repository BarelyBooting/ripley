package com.barelybooting.rip.rip2

import java.io.ByteArrayOutputStream

/**
 * Keeps text and RIP lines in the order the board sent them. The engine puts a heavy picture or a |3D delay off to a
 * later turn; what came behind it waits here, or the picture's own "clear the window" would wipe newer text.
 */
class Rip2Order(
    private val engine: Rip2Engine,
    /** Shows one byte of text. */
    private val text: (Int) -> Unit,
    /** Feeds the engine and passes on what it has for the host and the grid. */
    private val rip: (ByteArray) -> Unit,
) {
    private class Part(val rip: Boolean) {
        val bytes = ByteArrayOutputStream()
    }

    private val parts = ArrayDeque<Part>()
    private var size = 0
    /** Text or RIP lines are still held back. */
    val waits: Boolean get() = engine.waiting || parts.isNotEmpty()

    fun plain(b: Int) {
        if (waits) later(false) { it.write(b) } else text.invoke(b)
    }

    fun rip(b: ByteArray) {
        if (waits) later(true) { it.write(b, 0, b.size) } else rip.invoke(b)
    }

    private fun later(isRip: Boolean, add: (ByteArrayOutputStream) -> Unit) {
        val last = parts.lastOrNull()
        // A RIP part stays small, so that one turn of the engine stays short.
        val part = if (last != null && last.rip == isRip && !(isRip && last.bytes.size() >= PART)) last else Part(isRip).also(parts::addLast)
        val before = part.bytes.size()
        add(part.bytes)
        size += part.bytes.size() - before
        if (size > MAX_WAITING) finish()
    }

    /** Goes on after the engine's turn, up to the next wait. True when more is ready for another turn. */
    fun resume(): Boolean {
        while (!engine.waiting) {
            val p = parts.removeFirstOrNull() ?: return false
            size -= p.bytes.size()
            if (p.rip) {
                rip.invoke(p.bytes.toByteArray())
                return !engine.waiting && parts.isNotEmpty()
            }
            for (b in p.bytes.toByteArray()) text.invoke(b.toInt() and 255)
        }
        return false
    }

    /**
     * For a session that is being saved: nothing may wait. A password question held back here would reach the
     * SecretGate too late, and the echo behind it could get into the file.
     */
    fun catchUp() {
        if (waits) finish()
    }

    /** Waits for nothing any more: the call ended, or too much has piled up. */
    fun finish() {
        do {
            engine.hurry()
            rip.invoke(ByteArray(0))
            val more = parts.isNotEmpty()
            resume()
        } while (more || engine.waiting)
    }

    private companion object {
        const val PART = 4096
        const val MAX_WAITING = 512 * 1024
    }
}
