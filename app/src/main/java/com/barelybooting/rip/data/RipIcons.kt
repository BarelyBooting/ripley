package com.barelybooting.rip.data

/** The icon files both renderers draw from: the user's own, and RIPley's stand-ins for names the user has no file for. */
object RipIcons {
    /** For the RIP 2.0 renderer. The RIPlib side gets the same files through NativeRip.setUserFiles. */
    @Volatile
    var current: Map<String, ByteArray> = emptyMap()

    /**
     * Our own world map (tools/world-map/make_world_map.py), in the three pieces that MajorBBS and Worldgroup boards put
     * below each other at rows 0, 110 and 223 of a 640x350 picture. Not the original drawing: only names and sizes are.
     */
    val standIns: Map<String, ByteArray> by lazy {
        val runs = checkNotNull(RipIcons::class.java.getResourceAsStream("world-map.bin")) { "world-map.bin is missing" }.use { it.readBytes() }
        val pixels = ByteArray(WIDTH * ROWS.last())
        var n = 0
        for (b in runs) {
            val end = n + (b.toInt() and 63) + 1
            pixels.fill(COLOURS[(b.toInt() and 255) shr 6], n, end)
            n = end
        }
        check(n == pixels.size) { "world-map.bin is damaged" }
        (0..2).associate { "WORLD-${it + 1}.ICN" to icon(pixels, ROWS[it], ROWS[it + 1]) }
    }

    /** [files] with the stand-ins behind them, so that the user's files come first when there is a limit. */
    fun withStandIns(files: Map<String, ByteArray>): Map<String, ByteArray> = files + standIns.filterKeys { it !in files }

    /** Rows [from] until [to] in the .ICN layout: width and height less one, then four planes a row, highest first. */
    private fun icon(pixels: ByteArray, from: Int, to: Int): ByteArray {
        val stride = WIDTH / 8
        val h = to - from
        val out = ByteArray(4 + h * 4 * stride)
        out[0] = (WIDTH - 1).toByte()
        out[1] = ((WIDTH - 1) shr 8).toByte()
        out[2] = (h - 1).toByte()
        for (y in 0 until h) for (x in 0 until WIDTH) for (plane in 0..3) {
            if ((pixels[(from + y) * WIDTH + x].toInt() shr (3 - plane)) and 1 != 0) {
                val i = 4 + (y * 4 + plane) * stride + x / 8
                out[i] = (out[i].toInt() or (0x80 ushr (x and 7))).toByte()
            }
        }
        return out
    }

    private const val WIDTH = 640
    private val ROWS = intArrayOf(0, 110, 223, 350)
    private val COLOURS = byteArrayOf(0, 9, 15, 0)
}
