package com.barelybooting.rip.rip2

/** Helpers for the engine tests: numbers as RIPscrip writes them, and an engine that is read pixel by pixel. */
internal fun mega(v: Int, width: Int = 2): String = v.toString(36).uppercase().padStart(width, '0')

internal fun megas(vararg v: Int): String = v.joinToString("") { mega(it) }

internal class Rip2Bench(extras: Boolean = false, icons: Map<String, ByteArray> = emptyMap()) {
    var now = 1000L
    val engine = Rip2Engine(extras = extras, icons = { icons }, clock = { now })
    private val px = IntArray(engine.width * engine.height)

    /** Commands with one screen pixel for one unit, so that a test can say where a pixel is. */
    fun flat(vararg commands: String): Rip2Bench = send("f" + megas(640, 480), *commands)

    fun send(vararg commands: String): Rip2Bench {
        engine.feed(("!|" + commands.joinToString("|") + "\r\n").toByteArray(Charsets.ISO_8859_1))
        engine.snapshot(px)
        return this
    }

    fun raw(bytes: ByteArray): Rip2Bench {
        engine.feed(bytes)
        engine.snapshot(px)
        return this
    }

    fun tick(): Rip2Bench {
        engine.tick(now)
        engine.snapshot(px)
        return this
    }

    fun at(x: Int, y: Int): Int = px[y * engine.width + x] and 0xFFFFFF

    /** Colours of the default palette. */
    fun entry(n: Int): Int = Rip2Palette.defaults()[n]

    fun picture(): Int = px.contentHashCode()

    /** The box around all pixels that are not black: x0, y0, x1, y1. */
    fun box(): List<Int>? {
        val on = px.indices.filter { px[it] and 0xFFFFFF != 0 }
        if (on.isEmpty()) return null
        return listOf(on.minOf { it % 640 }, on.first() / 640, on.maxOf { it % 640 }, on.last() / 640)
    }

    fun count(): Int = px.count { it and 0xFFFFFF != 0 }
}
