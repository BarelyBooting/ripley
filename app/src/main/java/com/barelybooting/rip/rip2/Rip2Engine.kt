package com.barelybooting.rip.rip2

import java.nio.charset.StandardCharsets
import kotlin.math.max
import kotlin.math.min

/**
 * RIPscrip 2.0 terminal graphics in plain Kotlin: a 640x480 picture of palette numbers, drawing ports, tables and mouse
 * fields. Made from the 2.00 language reference and from what RIPterm 2.30 draws; not RIPlib, which serves RIP 1.54.
 *
 * The bytes come from strangers. Every table, string, surface and wait has a limit; a command that asks for more is
 * dropped or cut short, and the session goes on. Not thread-safe: the caller holds one lock around all of it.
 */
class Rip2Engine(
    val width: Int = 640,
    val height: Int = 480,
    /** Also takes the unofficial and 3.0 commands of docs/RIP-COMPATIBILITY.md, "RIP 2.0 with extras". */
    val extras: Boolean = false,
    /** The .ICN files there are, by name in capitals. Asked each time, as the user may add some. */
    private val icons: () -> Map<String, ByteArray> = { emptyMap() },
    /** Milliseconds, for |3D delays. The same clock as the caller's [tick]. */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    init {
        require(width in 1..Rip2Painter.MAX_SIDE && height in 1..Rip2Painter.MAX_SIDE)
    }

    private val parser = Rip2Parser(extras)
    private val painter = Rip2Painter()
    private val text = Rip2Text(painter)
    private val screen = Rip2Surface(width, height)

    private val ports = arrayOfNulls<Rip2Port>(TABLE)
    private val styles = arrayOfNulls<Rip2Style>(TABLE)
    private val buttonStyles = arrayOfNulls<Rip2ButtonStyle>(TABLE)
    private val palettes = arrayOfNulls<IntArray>(TABLE)
    private val textWindows = arrayOfNulls<TextSlot>(TABLE)
    private val environments = arrayOfNulls<Rip2Environment>(TABLE)
    private val regions = ArrayList<Rip2Region>()
    private val saved = ArrayDeque<Rip2Saved>()
    private var env = Rip2Environment()
    private var envNumber = 0
    private var clipboard = -1
    private var region: TextRegion? = null

    private class TextSlot(val window: Rip2TextWindow?)

    private class TextRegion(val x0: Int, val y0: Int, val x1: Int, val y1: Int, var y: Int)

    // Input that waits for a delay to pass, or for the next turn after a heavy stretch.
    private var queue = ByteArray(0)
    private var queueAt = 0
    private var wake = -1L

    private val replies = StringBuilder()
    private val textOut = StringBuilder()

    /** Grows with every command that ran and every reset. */
    var revision = 0L
        private set

    /** Grows when a mouse field or button comes or goes: a tap aimed at an older picture can be told by it. */
    @Volatile
    var regionRevision = 0L
        private set

    /** Commands that ended in an internal error. Always 0 if the engine is right; the tests hold it to that. */
    var faults = 0
        private set

    /** The current text window, or null for the full screen. */
    val textWindow: Rip2TextWindow? get() = textWindows[env.textWindow]?.window

    private var style: Rip2Style
        get() = styles[env.style] ?: Rip2Style()
        set(v) {
            styles[env.style] = v
        }
    private val palette: IntArray get() = palettes[env.palette] ?: Rip2Palette.defaults().also { palettes[env.palette] = it }
    private val port: Rip2Port get() = ports[env.port] ?: ports[0]!!

    init {
        softReset()
    }

    /** Back to a new session: nothing drawn, defined, waiting or half read. */
    fun reset() {
        parser.reset()
        queue = ByteArray(0)
        queueAt = 0
        wake = -1L
        replies.setLength(0)
        ports.fill(null)
        softReset()
        textOut.setLength(0)
        revision++
    }

    // ---- input, time, output ----

    fun feed(bytes: ByteArray) {
        if (queueAt >= queue.size) {
            queue = bytes.copyOf()
            queueAt = 0
        } else {
            val rest = queue.size - queueAt
            val joined = ByteArray(rest + bytes.size)
            queue.copyInto(joined, 0, queueAt)
            bytes.copyInto(joined, rest)
            queue = joined
            queueAt = 0
        }
        run(clock())
    }

    /** When [tick] should be called next, or -1 when nothing waits. */
    fun nextWakeMillis(): Long = if (queueAt < queue.size) wake else -1L

    /** Input is held back by a delay or for the next turn. */
    val waiting: Boolean get() = queueAt < queue.size

    /** Runs all input that waits now, without its delays. */
    fun hurry() {
        if (waiting) run(clock(), true)
    }

    /** Goes on with input that a delay held back. */
    fun tick(now: Long) {
        if (queueAt < queue.size) run(now)
    }

    private fun run(now: Long, all: Boolean = false) {
        // Too much piled up behind delays: stop waiting for them. If it still piles up, stop drawing until it is gone.
        val waiting = queue.size - queueAt
        val hurry = all || waiting > MAX_QUEUE
        if (!hurry && wake > now) return
        wake = -1L
        var budget = WORK_PER_TURN
        while (queueAt < queue.size) {
            val c = parser.accept(queue[queueAt++].toInt()) ?: continue
            painter.work = if (budget > 0) WORK_PER_COMMAND else 0L
            val before = painter.work
            if (c.level == "3" && c.type == 'D') {
                val ticks = args(c).let { a -> a.num(4).takeUnless { a.bad } ?: 0 }
                if (!hurry && ticks > 0) {
                    wake = now + min(ticks * 1000L / 60, MAX_DELAY_MS)
                    break
                }
            } else {
                execute(c)
            }
            budget -= before - painter.work + 200
            if (budget <= 0 && !hurry) {
                wake = now
                break
            }
        }
        if (queueAt >= queue.size) {
            queue = ByteArray(0)
            queueAt = 0
        }
    }

    /** Bytes for the host: answers to queries. */
    fun drain(): ByteArray? {
        if (replies.isEmpty()) return null
        return replies.toString().toByteArray(StandardCharsets.ISO_8859_1).also { replies.setLength(0) }
    }

    /** ANSI for the text grid that stands for the text window: clears, cursor moves. Null when there is none. */
    fun drainText(): String? {
        if (textOut.isEmpty()) return null
        return textOut.toString().also { textOut.setLength(0) }
    }

    private fun textAnsi(s: String, clears: Boolean = false) {
        if (clears) textOut.setLength(0)
        if (textOut.length < MAX_TEXT) textOut.append(s)
    }

    /** The picture as ARGB, [width] * [height] entries. */
    fun snapshot(pixels: IntArray) {
        val p = palette
        for (i in 0 until min(pixels.size, screen.px.size)) pixels[i] = OPAQUE or p[screen.px[i].toInt() and 255]
    }

    /** A tap on the picture: what the newest field under it sends to the host, or null. */
    fun tap(x: Int, y: Int): ByteArray? {
        val r = regions.lastOrNull { x in it.x0..it.x1 && y in it.y0..it.y1 } ?: return null
        if (r.reset) {
            softReset()
            revision++
        }
        val s = hostText(r.host)
        return if (s.isEmpty()) null else s.toByteArray(StandardCharsets.ISO_8859_1)
    }

    /** ^M and `M are control characters, ^^ a caret; $NAME$ a text variable. Pick lists and templates are left out. */
    private fun hostText(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length && out.length < MAX_HOST) {
            val c = s[i++]
            when {
                (c == '^' || c == '`') && i < s.length -> {
                    val n = (s[i++].code and 255).toChar()
                    out.append(if (n == c) c else if (n in '@'..'_' || n in 'a'..'z') (n.code and 31).toChar() else n)
                }
                c == '$' -> {
                    val end = s.indexOf('$', i)
                    if (end < 0) {
                        out.append(c)
                    } else {
                        out.append(variable(s.substring(i, end)) ?: "")
                        i = end + 1
                    }
                }
                c == '(' && i < s.length && s[i] == '(' -> i = s.indexOf("))", i).let { if (it < 0) s.length else it + 2 }
                else -> out.append((c.code and 255).toChar())
            }
        }
        return out.toString()
    }

    private fun variable(name: String): String? = when (name.uppercase()) {
        "RIPVER" -> if (extras) "RIPSCRIP020091" else "RIPSCRIP020000"
        "BASEMATH" -> if (env.base64) "64" else "36"
        "COORDSIZE" -> env.coordSize.toString()
        "RESX", "SMX" -> width.toString()
        "RESY", "SMY" -> height.toString()
        "WORLDX" -> env.worldW.toString()
        "WORLDY" -> env.worldH.toString()
        "COLORS" -> "256"
        "ISPALETTE" -> "YES"
        "CURPORT" -> digitOf(env.port)
        "CURSTYLE" -> digitOf(env.style)
        "CURWIN" -> digitOf(env.textWindow)
        else -> if (name.startsWith("IFS(", ignoreCase = true) && name.endsWith(")")) feature(name.substring(4, name.length - 1)) else null
    }

    /**
     * "Is feature supported": 1 or 0 for a keyword, a sorted list for LIST. Boards wait for this answer (a 1995 weather
     * door sends nothing more without it). Only what RIPley really does is in [FEATURES].
     */
    private fun feature(arguments: String): String? {
        val a = arguments.uppercase().split(',').map { it.trim() }
        if (a.size > 2 || a[0].isEmpty()) return null
        if (a[0] != "LIST") return if (FEATURES.values.any { a[0] in it }) "1" else "0"
        return when (val category = a.getOrElse(1) { "" }) {
            "" -> FEATURES.keys.sorted()
            "ALL" -> FEATURES.values.flatten().sorted()
            else -> FEATURES[category].orEmpty().sorted()
        }.joinToString(",")
    }

    private fun digitOf(v: Int) = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ"[v].toString()

    // ---- coordinates ----

    private fun far(v: Long): Int = v.coerceIn(-FAR, FAR).toInt()

    private fun sx(v: Int): Int = far(v.toLong() * width / env.worldW)

    private fun sy(v: Int): Int = far(v.toLong() * height / env.worldH)

    // The viewport's corner on the surface.
    private fun ox() = port.x + port.vx0

    private fun oy() = port.y + port.vy0

    private fun px(v: Int) = ox() + sx(v)

    private fun py(v: Int) = oy() + sy(v)

    private fun aim(p: Rip2Port = port, mode: Int = style.mode): Boolean {
        if (!p.active) return false
        painter.target(p.surface, p.x + p.vx0, p.y + p.vy0, p.x + p.vx1, p.y + p.vy1)
        painter.mode = mode
        return true
    }

    private fun pen(patterned: Boolean = true): Rip2Pen {
        val s = style
        return Rip2Pen(s.color, s.thick, if (patterned) s.line else Rip2Pen.SOLID, if (s.offDraw) s.back else -1)
    }

    private fun ink(): Rip2Ink = style.let { s -> Rip2Ink(s.fill, s.back, s.pattern?.toIntArray()) }

    private fun args(c: Rip2Command) = Rip2Args(c.body, env.base64, env.coordSize)

    /** A :CM parameter: a palette number, or in direct mode the nearest entry to the colour sent. */
    private fun color(a: Rip2Args): Int {
        val bits = style.rgbBits
        if (bits == 0) return a.num(2) and 255
        return Rip2Palette.nearest(palette, Rip2Palette.direct(a.num((bits + 1) / 2, ultra = true)))
    }

    // ---- commands ----

    private fun execute(c: Rip2Command) {
        text.pictureH = height
        text.worldH = env.worldH
        try {
            when (c.level) {
                "" -> level0(c.type, args(c))
                "1" -> level1(c.type, args(c))
                "2" -> level2(c.type, args(c))
                // 3: baud rate emulation is for local playback. 9: block transfers, which the app offers itself.
            }
            revision++
        } catch (e: RuntimeException) {
            faults++
        }
    }

    private fun level0(type: Char, a: Rip2Args) {
        when (type) {
            '*' -> softReset()
            'h' -> header(a)
            'J' -> a.num(2, ultra = false).let { env = env.copy(base64 = !a.bad && it == 64) }
            'n' -> a.num(1).let { if (!a.bad) env = env.copy(coordSize = if (it in 2..5) it else 2) }
            'f' -> {
                val w = a.xy()
                val h = a.xy()
                if (!a.bad && w in 1..65535 && h in 1..65535) env = env.copy(worldW = w, worldH = h)
            }
            'v' -> viewport(a)
            'E' -> if (aim(mode = Rip2Painter.COPY)) eraseView(port)
            'w' -> textWindow(a)
            'b' -> extendedTextWindow(a)
            'e' -> textAnsi(CLEAR, clears = true)
            'g' -> {
                val x = a.num(2)
                val y = a.num(2)
                if (!a.bad) textAnsi("\u001b[${y + 1};${x + 1}H")
            }
            'H' -> textAnsi("\u001b[H")
            '>' -> textAnsi("\u001b[K")
            'c' -> if (a.left == 0) style = style.copy(color = 0) else color(a).let { if (!a.bad) style = style.copy(color = it) }
            'k' -> color(a).let { if (!a.bad) style = style.copy(back = it) }
            'Q' -> {
                val v = IntArray(16) { a.num(2) }
                if (!a.bad) for (i in v.indices) palette[i] = Rip2Palette.master(v[i])
            }
            'a' -> {
                val i = a.num(2)
                val v = a.num(2)
                if (!a.bad && i < Rip2Palette.SIZE) palette[i] = Rip2Palette.master(v)
            }
            'D' -> {
                val n = a.num(2, ultra = true)
                val start = a.num(2, ultra = true)
                // With the wrong number of colours the command is not carried out at all.
                if (a.num(1) != 8 || a.left <= 4 * (n - 1) || a.left > 4 * n) return
                for (i in 0 until min(n, Rip2Palette.SIZE - start)) {
                    val v = a.num(4, ultra = true)
                    if (a.bad) return
                    palette[start + i] = Rip2Palette.direct(v)
                }
            }
            'd' -> {
                val i = a.num(2, ultra = true)
                val bits = a.num(1)
                val v = a.num(4, ultra = true)
                if (!a.bad && i < Rip2Palette.SIZE && bits == 8) palette[i] = Rip2Palette.direct(v)
            }
            'M' -> {
                val mode = a.num(1)
                val bits = a.optional(1)
                if (!a.bad) style = style.copy(rgbBits = if (mode == 1) bits.coerceIn(1, 8) else 0)
            }
            'W' -> a.num(2).let { if (!a.bad) style = style.copy(mode = if (it <= Rip2Painter.NOT) it else Rip2Painter.COPY) }
            'S' -> {
                val n = a.num(2)
                // Pattern 0 is all background, so a missing colour does no harm.
                val col = if (a.left == 0) style.fill else color(a)
                if (a.bad) return
                // A number past the table keeps the pattern there is.
                style = style.copy(pattern = if (n == 1) null else Rip2Style.PATTERNS.getOrElse(n) { style.pattern }, fill = col)
            }
            's' -> {
                val rows = List(8) { a.num(2) and 255 }
                val col = color(a)
                if (!a.bad) style = style.copy(pattern = rows, fill = col)
            }
            'N' -> a.num(2).let { if (!a.bad) style = style.copy(borders = it != 0) }
            '=' -> {
                val off = a.num(1)
                val kind = a.num(1)
                val user = a.num(4)
                val thick = a.num(2)
                if (a.bad || kind > 5) return
                // RIPterm 2.30: a thick line in one of the three dashed styles comes out solid and 3 wide.
                val solid = kind == 0 || (kind in 1..3 && thick > 1)
                style = style.copy(
                    line = if (solid) Rip2Pen.SOLID else if (kind > 3) Integer.reverse(user) ushr 16 else LINE_PATTERNS[kind],
                    offDraw = off != 0,
                    thick = if (kind == 5) 1 else if (kind != 0 && solid) 3 else thick.coerceIn(1, Rip2Painter.MAX_THICK),
                )
            }
            'Y' -> {
                val font = a.num(2)
                val dir = a.num(2)
                val size = a.num(2)
                val flags = a.optional(2)
                if (a.bad || font > 10 || !Rip2Text.alignOk(flags)) return
                style = style.copy(font = font, vertical = dir == 1, size = if (size in 1..10) size else 1, align = flags)
            }
            'y' -> {
                a.skip(2)
                val flags = a.num(4)
                val size = a.num(2)
                a.skip(18)
                if (a.bad || size == 0) return
                // Our letters for the outline fonts: with serifs for the face named "marin", plain for the others.
                val serifs = a.rest().startsWith("marin", ignoreCase = true)
                // Partly known only: the scenes that came with RIPterm send 32 or 33 for text centred on its baseline, and
                // all others seen here stand on the baseline too.
                val align = (if (flags and 32 != 0 && flags and 64 == 0) Rip2Text.CENTER else 0) or Rip2Text.BASELINE
                style = style.copy(
                    font = if (serifs) Rip2Style.OUTLINE else Rip2Style.OUTLINE_PLAIN, vertical = false, size = size.coerceAtMost(MAX_POINTS), align = align,
                )
            }
            'm' -> {
                val x = a.xy()
                val y = a.xy()
                if (a.bad) return
                port.penX = sx(x)
                port.penY = sy(y)
            }
            'T' -> drawText(a.rest())
            '@' -> {
                val x = a.xy()
                val y = a.xy()
                if (a.bad) return
                port.penX = sx(x)
                port.penY = sy(y)
                drawText(a.rest())
            }
            else -> if (extras && type in EXTRAS) extra(type, a) else shape(type, a)
        }
    }

    private fun drawText(raw: String) {
        if (!aim()) return
        val s = labelText(raw)
        val st = style
        if (text.draw(st, s, ox() + port.penX, oy() + port.penY)) {
            port.penX = min(FAR.toInt(), port.penX + text.measure(st, s).width)
        }
    }

    /** Text for the picture: known text variables are filled in, everything else stays as it was sent. */
    private fun labelText(s: String): String {
        if (s.indexOf('$') < 0) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val end = if (s[i] == '$') s.indexOf('$', i + 1) else -1
            val v = if (end > 0) variable(s.substring(i + 1, end)) else null
            if (v == null) out.append(s[i++]) else {
                out.append(v)
                i = end + 1
            }
        }
        return out.toString()
    }

    /** The drawing commands: nothing happens while the viewport is off. */
    private fun shape(type: Char, a: Rip2Args) {
        val s = style
        when (type) {
            'X' -> {
                val x = a.xy()
                val y = a.xy()
                if (!a.bad && aim()) painter.pixel(px(x), py(y), s.color)
            }
            'L', 'R', 'B', 'K' -> {
                val q = IntArray(4) { a.xy() }
                if (a.bad || !aim()) return
                if (type == 'L') {
                    painter.line(px(q[0]), py(q[1]), px(q[2]), py(q[3]), pen())
                    return
                }
                val x0 = px(min(q[0], q[2]))
                val y0 = py(min(q[1], q[3]))
                val x1 = px(max(q[0], q[2]))
                val y1 = py(max(q[1], q[3]))
                when (type) {
                    'R' -> painter.rectangle(x0, y0, x1, y1, pen())
                    'B' -> painter.bar(x0, y0, x1, y1, ink())
                    else -> {
                        painter.bar(x0, y0, x1 - 1, y1 - 1, ink())
                        border { painter.rectangle(x0, y0, x1, y1, pen()) }
                    }
                }
            }
            'U', 'u' -> {
                val q = IntArray(4) { a.xy() }
                val rad = a.num(2)
                if (a.bad || !aim()) return
                val x0 = px(min(q[0], q[2]))
                val y0 = py(min(q[1], q[3]))
                val x1 = px(max(q[0], q[2]))
                val y1 = py(max(q[1], q[3]))
                val rx = min(sx(rad), (x1 - x0) / 2)
                val ry = min(sx(rad), (y1 - y0) / 2)
                if (type == 'U') {
                    painter.roundRect(x0, y0, x1, y1, rx, ry, s.thick, s.color)
                } else {
                    painter.fillRoundRect(x0, y0, x1, y1, rx, ry, ink())
                    border { painter.roundRect(x0, y0, x1, y1, rx, ry, s.thick, s.color) }
                }
            }
            'C', 'G' -> {
                val x = a.xy()
                val y = a.xy()
                val r = sx(a.xy())
                if (!a.bad && aim()) if (type == 'C') painter.ellipse(px(x), py(y), r, r, s.thick, s.color) else disc(px(x), py(y), r, r)
            }
            'o' -> {
                val q = IntArray(4) { a.xy() }
                if (!a.bad && aim()) disc(px(q[0]), py(q[1]), sx(q[2]), sy(q[3]))
            }
            'A', 'I', 'O', 'V', 'i' -> arc(type, a)
            'P', 'l', 'p' -> {
                val n = a.num(2)
                if (a.bad || n !in 1..MAX_POINTS_IN || !aim()) return
                val p = Rip2Points()
                for (i in 0 until n) {
                    val x = a.xy()
                    val y = a.xy()
                    if (a.bad) return
                    p.add(px(x), py(y))
                }
                if (type == 'p') painter.fillPolygon(p, ink())
                if (type != 'p') painter.lines(p, pen(), closed = type == 'P') else border { painter.lines(p, pen(), closed = true) }
            }
            'Z' -> {
                val q = IntArray(8) { a.xy() }
                val n = a.num(2)
                if (a.bad || n < 2 || !aim()) return
                val p = Rip2Points()
                p.add(px(q[0]), py(q[1]))
                curve(p, px(q[2]), py(q[3]), px(q[4]), py(q[5]), px(q[6]), py(q[7]), n.coerceAtMost(MAX_POINTS_IN))
                painter.lines(p, pen(), closed = false)
            }
            'z', 't', 'x' -> polyBezier(type, a)
            'F' -> {
                val x = a.xy()
                val y = a.xy()
                val edge = color(a)
                if (!a.bad && aim()) painter.flood(px(x), py(y), edge, ink())
            }
        }
    }

    // ---- extras (never reached in plain 2.0) ----

    /** Rotated ovals, holes and the point are RIPscrip 3.0, reconstructed; |^ and |~ are RIPlib's. */
    private fun extra(type: Char, a: Rip2Args) {
        when (type) {
            'j' -> shape('X', a)
            '^' -> if (saved.size < MAX_SAVED) {
                val p = port
                saved.addLast(Rip2Saved(style, p.key, intArrayOf(p.vx0, p.vy0, p.vx1, p.vy1), p.active, p.penX, p.penY))
            }
            '~' -> saved.removeLastOrNull()?.let { r ->
                style = r.style
                val p = port
                if (p.key !== r.key) return
                p.penX = r.penX
                p.penY = r.penY
                if (p.protected) return
                p.vx0 = r.view[0]
                p.vy0 = r.view[1]
                p.vx1 = r.view[2]
                p.vy1 = r.view[3]
                p.active = r.active
            }
            '<' -> holes(a)
            else -> turnedOval(type, a)
        }
    }

    /** Fields of two digits, whatever |n says: that is how the 3.0 scenes on record send them. */
    private fun turnedOval(type: Char, a: Rip2Args) {
        val v = IntArray(if (type == '&' || type == '-') 5 else if (type == '_') 6 else 7) { a.num(2) }
        if (a.bad || !aim()) return
        val whole = v.size == 5
        // The chord that is not turned has its angles before its radii.
        val angles = if (type == '_') 2 else 4
        val radii = if (type == '_') 4 else 2
        val start = if (whole) 0 else v[angles]
        val turned = if (whole) 360 else v[angles + 1] - start
        if (turned == 0) return
        val sweep = if (turned >= 360 || turned <= -360) 360 else Math.floorMod(turned, 360)
        val p = Rip2Points()
        val x = px(v[0])
        val y = py(v[1])
        if (type == '[' && sweep < 360) p.add(x, y)
        painter.turnedArc(p, x, y, sx(v[radii]), sy(v[radii + 1]), start % 360, sweep, if (type == '_') 0 else v.last() % 360)
        if (type == '&' || type == ']') {
            painter.lines(p, pen(), closed = sweep == 360)
            return
        }
        painter.fillPolygon(p, ink())
        border { painter.lines(p, pen(), closed = true) }
    }

    private fun holes(a: Rip2Args) {
        val count = a.num(2)
        if (a.bad || count !in 1..MAX_POINTS_IN || !aim()) return
        // For the fill all contours are one line that goes out to each hole and back the same way, which cancels out.
        val all = Rip2Points()
        val contours = ArrayList<Rip2Points>()
        var total = 0
        repeat(count) {
            val n = a.num(2)
            total += n
            if (a.bad || n !in 1..MAX_POINTS_IN || total > MAX_HOLE_POINTS) return
            val p = Rip2Points()
            repeat(n) {
                p.add(px(a.num(2)), py(a.num(2)))
                if (a.bad) return
                all.add(p.xs[p.n - 1], p.ys[p.n - 1])
            }
            all.add(p.xs[0], p.ys[0])
            if (contours.isNotEmpty()) all.add(all.xs[0], all.ys[0])
            contours.add(p)
        }
        painter.fillPolygon(all, ink())
        border { for (p in contours) painter.lines(p, pen(), closed = true) }
    }

    /** RIPlib's |28 gradient and |29 see-through fill. */
    private fun extraBox(type: Char, a: Rip2Args) {
        val v = IntArray(if (type == '8') 7 else 6) { a.num(2) }
        if (a.bad || !aim()) return
        val x = px(v[0])
        val y = py(v[1])
        val w = px(v[0] + v[2]) - x
        val h = py(v[1] + v[3]) - y
        if (w < 1 || h < 1 || painter.work <= 0) return
        if (type == '8') {
            if (v[6] > 2) return
            painter.work -= STEPS_WORK
            painter.gradient(x, y, w, h, Rip2Palette.steps(palette, v[4] and 255, v[5] and 255), v[6])
        } else if (v[5] <= SOLID_ALPHA) {
            val dots = (v[5] * 64 + SOLID_ALPHA / 2) / SOLID_ALPHA
            painter.bar(x, y, x + w - 1, y + h - 1, Rip2Ink(v[4] and 255, -1, IntArray(8) { r ->
                (0 until 8).sumOf { c -> if (dotOrder(c, r) < dots) 0x80 ushr c else 0 }
            }))
        }
    }

    /** Place 0 to 63 of a pixel in the usual 8x8 ordered dither: the bits of x xor y and of y, lowest first. */
    private fun dotOrder(x: Int, y: Int): Int = (0..2).sumOf { b ->
        ((((x xor y) shr b) and 1) * 2 + ((y shr b) and 1)) shl (2 * (2 - b))
    }

    /** Borders of filled shapes are always drawn in COPY mode. */
    private inline fun border(draw: () -> Unit) {
        if (!style.borders) return
        painter.mode = Rip2Painter.COPY
        draw()
    }

    private fun disc(cx: Int, cy: Int, rx: Int, ry: Int) {
        painter.fillEllipse(cx, cy, rx, ry, ink())
        border { painter.ellipse(cx, cy, rx, ry, style.thick, style.color) }
    }

    private fun arc(type: Char, a: Rip2Args) {
        val cx = a.xy()
        val cy = a.xy()
        val start = a.num(2)
        val end = a.num(2)
        val rx = sx(a.xy())
        val ry = if (type == 'A' || type == 'I') rx else sy(a.xy())
        if (a.bad || start == end || !aim()) return
        val sweep = if (end - start >= 360 || start - end >= 360) 360 else Math.floorMod(end - start, 360)
        val from = start % 360
        val x = px(cx)
        val y = py(cy)
        if (type != 'I' && type != 'i') {
            painter.ellipse(x, y, rx, ry, style.thick, style.color, from, sweep)
            return
        }
        if (sweep == 360) {
            disc(x, y, rx, ry)
            return
        }
        val p = Rip2Points()
        p.add(x, y)
        painter.arcPoints(p, x, y, rx, ry, from, sweep)
        painter.fillPie(x, y, rx, ry, from, sweep, ink())
        border {
            val pen = pen(false)
            painter.ellipse(x, y, rx, ry, pen.thick, pen.color, from, sweep)
            painter.line(x, y, p.xs[1], p.ys[1], pen)
            painter.line(x, y, p.xs[p.n - 1], p.ys[p.n - 1], pen)
        }
    }

    private fun curve(p: Rip2Points, x2: Int, y2: Int, x3: Int, y3: Int, x4: Int, y4: Int, n: Int) {
        val x1 = p.xs[p.n - 1]
        val y1 = p.ys[p.n - 1]
        // RIPterm 2.30 draws n points: the start, t = i/n for i up to n - 2, and the end.
        for (i in 1..n - 2) {
            val t = i.toDouble() / n
            val u = 1 - t
            val b1 = u * u * u
            val b2 = 3 * t * u * u
            val b3 = 3 * t * t * u
            val b4 = t * t * t
            p.add(
                Math.floor(x1 * b1 + x2 * b2 + x3 * b3 + x4 * b4 + 1e-6).toInt(),
                Math.floor(y1 * b1 + y2 * b2 + y3 * b3 + y4 * b4 + 1e-6).toInt(),
            )
        }
        p.add(x4, y4)
    }

    private fun polyBezier(type: Char, a: Rip2Args) {
        val blocks = a.num(2)
        val count = a.num(2).coerceIn(1, max(1, MAX_CURVE_POINTS / max(1, blocks)))
        val x = a.xy()
        val y = a.xy()
        if (a.bad || !aim()) return
        val p = Rip2Points()
        p.add(px(x), py(y))
        for (i in 0 until blocks) {
            if (a.num(1) == 0) {
                val lx = a.xy()
                val ly = a.xy()
                if (a.bad) return
                p.add(px(lx), py(ly))
            } else {
                val q = IntArray(6) { a.xy() }
                if (a.bad) return
                curve(p, px(q[0]), py(q[1]), px(q[2]), py(q[3]), px(q[4]), py(q[5]), count)
            }
        }
        if (type == 'x') {
            painter.fillPolygon(p, ink())
            border { painter.lines(p, pen(), closed = true) }
        } else {
            painter.lines(p, pen(), closed = type == 'z')
        }
    }

    // ---- resets, windows ----

    /** RIP_RESET_WINDOWS. Protected ports stay. */
    private fun softReset() {
        env = Rip2Environment()
        envNumber = 0
        environments.fill(null)
        styles.fill(null)
        buttonStyles.fill(null)
        palettes.fill(null)
        textWindows.fill(null)
        clearRegions()
        saved.clear()
        region = null
        clipboard = -1
        for (i in 1 until TABLE) if (ports[i]?.protected != true) ports[i] = null
        ports[0] = Rip2Port(screen, 0, 0, width, height, false)
        if (screen.dirty) screen.px.fill(0)
        screen.dirty = false
        painter.work -= RESET_WORK
        textAnsi(CLEAR, clears = true)
    }

    /** RIP_HEADER: always UltraNums. */
    private fun header(a: Rip2Args) {
        a.num(2, ultra = true)
        val f = a.num(4, ultra = true)
        if (a.bad) return
        if (f and 16 != 0) for (p in ports) p?.protected = false
        if (f and (16 or 32) != 0) softReset()
        if (f and 262144 != 0) for (p in ports) if (p != null && p.active) eraseView(p)
        if (f and 64 != 0) deletePorts()
        if (f and 256 != 0) clearRegions()
        if (f and 4096 != 0) {
            screen.px.fill(style.back.toByte())
            screen.dirty = true
            painter.work -= RESET_WORK
            textAnsi(CLEAR, clears = true)
        }
        if (f and 8192 != 0) for (p in ports) p?.fullView()
        if (f and 524288 != 0) textAnsi(CLEAR, clears = true)
        if (f and 16384 != 0) {
            textWindows.fill(null)
            env = env.copy(textWindow = 0)
        }
        if (f and 32768 != 0) {
            styles.fill(null)
            env = env.copy(style = 0)
        }
        if (f and 65536 != 0) {
            buttonStyles.fill(null)
            env = env.copy(button = 0)
        }
        if (f and 131072 != 0) {
            palettes.fill(null)
            env = env.copy(palette = 0)
        }
        if (f and 3 != 0) env = env.copy(base64 = f and 2 != 0, coordSize = 2)
        if (f and 8 != 0) env = env.copy(worldW = 640, worldH = 350)
        if (f and 4 != 0) env = if (f and 2 != 0) env.copy(worldW = 4096, worldH = 3072) else env.copy(worldW = 1280, worldH = 960)
    }

    /** To colour 0, whatever the background colour is: so does RIPterm 2.30. */
    private fun eraseView(p: Rip2Port) {
        painter.target(p.surface, p.x + p.vx0, p.y + p.vy0, p.x + p.vx1, p.y + p.vy1)
        painter.mode = Rip2Painter.COPY
        painter.bar(p.x + p.vx0, p.y + p.vy0, p.x + p.vx1, p.y + p.vy1, Rip2Ink(0))
    }

    private fun viewport(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        if (a.bad) return
        val p = port
        if (p.protected) return
        if (q.all { it == 0 }) {
            p.active = false
            return
        }
        val x0 = sx(min(q[0], q[2]))
        val y0 = sy(min(q[1], q[3]))
        val x1 = min(sx(max(q[0], q[2])), p.w - 1)
        val y1 = min(sy(max(q[1], q[3])), p.h - 1)
        if (x0 > x1 || y0 > y1) return
        p.vx0 = x0
        p.vy0 = y0
        p.vx1 = x1
        p.vy1 = y1
        p.active = true
    }

    private fun textWindow(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        a.num(1)
        val size = a.num(1)
        if (a.bad) return
        if (q.all { it == 0 }) {
            textWindows[env.textWindow] = TextSlot(Rip2TextWindow(0, 0, 0, 0, 1, 1, active = false))
            return
        }
        val font = if (size in 0..4) size else 2
        val cols = COLS[font]
        val rows = ROWS[font]
        if (q[0] == 0 && q[1] == 0 && q[2] >= cols - 1 && q[3] >= rows - 1) {
            fullText()
            return
        }
        val w = min(q[2], cols - 1) - q[0] + 1
        val h = min(q[3], rows - 1) - q[1] + 1
        if (w < 1 || h < 1) return
        // Placed where 640x350 would have it, in this picture's cells (reference 1.4).
        val cw = width / cols
        val ch = height / rows
        val x = q[0] * cw
        val y = q[1] * (350 / rows) * height / 350
        setTextWindow(Rip2TextWindow(x, y, min(width, x + w * cw) - 1, min(height, y + h * ch) - 1, w, h))
    }

    private fun fullText() {
        if (textWindow == null) return
        textWindows[env.textWindow] = null
        textAnsi("\u001b[H")
    }

    private fun setTextWindow(w: Rip2TextWindow) {
        if (textWindow == w) return
        textWindows[env.textWindow] = TextSlot(w)
        textAnsi("\u001b[H")
    }

    private fun extendedTextWindow(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        var cols = a.num(2)
        var rows = a.num(2)
        var font = a.num(1)
        val flags = a.optional(4)
        if (a.bad) return
        val x0 = max(0, sx(min(q[0], q[2])))
        val y0 = max(0, sy(min(q[1], q[3])))
        val w = min(width, sx(max(q[0], q[2]))) - x0
        val h = min(height, sy(max(q[1], q[3]))) - y0
        if (w < 1 || h < 1) return
        if (font > 4 || flags and 8 != 0) font = 4
        cols = cols.coerceIn(1, 132)
        rows = rows.coerceIn(1, 60)
        // Smaller fonts first, then fewer columns and rows.
        while (true) {
            val wide = cols * (width / COLS[font]) > w
            val tall = rows * (height / ROWS[font]) > h
            val next = if (wide && tall) SHRINK_BOTH[font] else if (wide) SHRINK_W[font] else if (tall) SHRINK_H[font] else -1
            if (next < 0) break
            font = next
        }
        val cw = width / COLS[font]
        val ch = height / ROWS[font]
        cols = min(cols, max(1, w / cw))
        rows = min(rows, max(1, h / ch))
        val x = x0 + max(0, w - cols * cw) / 2
        val y = y0 + max(0, h - rows * ch) / 2
        if (flags and 16 != 0) {
            painter.target(screen, x0, y0, x0 + w - 1, y0 + h - 1)
            painter.mode = Rip2Painter.COPY
            painter.bar(x0, y0, x0 + w - 1, y0 + h - 1, Rip2Ink(0))
            textAnsi(CLEAR, clears = true)
        }
        setTextWindow(Rip2TextWindow(x, y, min(width, x + cols * cw) - 1, min(height, y + rows * ch) - 1, cols, rows, flags and 4 == 0))
    }

    // ---- level 1 ----

    private fun level1(type: Char, a: Rip2Args) {
        when (type) {
            'T' -> {
                val q = IntArray(4) { a.xy() }
                if (!a.bad) region = TextRegion(sx(q[0]), sy(q[1]), sx(q[2]), sy(q[3]), sy(q[1]))
            }
            't' -> {
                val full = a.num(1) == 1
                if (!a.bad) regionText(full, a.rest())
            }
            'E' -> region = null
            'C' -> {
                val q = IntArray(4) { a.xy() }
                if (!a.bad) getImage(sx(min(q[0], q[2])), sy(min(q[1], q[3])), sx(max(q[0], q[2])), sy(max(q[1], q[3])))
            }
            'P' -> {
                val x = a.xy()
                val y = a.xy()
                val mode = a.num(2)
                val p = ports.getOrNull(clipboard) ?: return
                if (a.bad || painter.work <= 0 || p === port || !p.active || !aim(mode = Rip2Painter.COPY)) return
                val w = p.vx1 - p.vx0 + 1
                val h = p.vy1 - p.vy0 + 1
                painter.image(grab(p.surface, p.x + p.vx0, p.y + p.vy0, w, h), w, h, px(x), py(y), w, h, mode)
            }
            'g' -> copyBlit(a)
            'G' -> scroll(a)
            'I' -> {
                val x = a.xy()
                val y = a.xy()
                if (!a.bad) loadIcon(a, x, y)
            }
            'b' -> {
                val q = IntArray(4) { a.xy() }
                if (a.bad || loadBitmap(a, q)) return
                if (q[2] == 0 && q[3] == 0) {
                    placeholder(px(q[0]), py(q[1]), px(q[0]) + MISSING_W, py(q[1]) + MISSING_H)
                } else {
                    placeholder(px(min(q[0], q[2])), py(min(q[1], q[3])), px(max(q[0], q[2])), py(max(q[1], q[3])))
                }
            }
            'i' -> {
                val q = IntArray(4) { a.xy() }
                if (a.bad) return
                port.imageArea = if (q.all { it == 0 }) null
                else intArrayOf(sx(min(q[0], q[2])), sy(min(q[1], q[3])), sx(max(q[0], q[2])), sy(max(q[1], q[3])))
            }
            'p' -> {
                val q = port.imageArea ?: intArrayOf(0, 0, port.vx1 - port.vx0, port.vy1 - port.vy0)
                placeholder(ox() + q[0], oy() + q[1], ox() + q[2], oy() + q[3])
            }
            'M' -> {
                a.num(2)
                val q = IntArray(4) { a.xy() }
                a.num(1)
                val clear = a.num(1)
                a.skip(5)
                val p = ports[0]!!
                if (a.bad || !p.active) return
                val x = p.vx0
                val y = p.vy0
                addRegion(
                    x + sx(min(q[0], q[2])), y + sy(min(q[1], q[3])), x + sx(max(q[0], q[2])), y + sy(max(q[1], q[3])),
                    a.rest(), button = false, reset = clear == 1,
                )
            }
            'K' -> clearRegions()
            'k' -> killRegions(a)
            'B' -> buttonStyle(a)
            'U' -> button(a)
            'F' -> {
                // No file of any name is here. Mode 0 answers without a carriage return.
                val mode = a.num(2)
                if (!a.bad) reply(if (mode == 0) "0" else "0\r")
            }
            '\u001b' -> {
                val mode = a.num(1)
                a.skip(3)
                if (!a.bad && mode == 0) query(a.rest())
            }
            // W (write icon), w (audio), D (define), R (play a local scene), c (mouse pointer): nothing to do here.
        }
    }

    /**
     * Sends the values of the text variables asked for. Only values, control-M and plain separators go out: the text of a
     * query is the board's, or that of whoever got a RIP line past the board, and must not become typed input here.
     */
    private fun query(s: String) {
        val out = StringBuilder()
        var known = false
        var i = 0
        while (i < s.length && out.length < MAX_REPLY) {
            val c = s[i++]
            if (c == '$') {
                val end = s.indexOf('$', i)
                if (end < 0) break
                variable(s.substring(i, end))?.let {
                    out.append(it)
                    known = true
                }
                i = end + 1
            } else if ((c == '^' || c == '`') && i < s.length) {
                if (s[i++] in "Mm") out.append('\r')
            } else if (c in ",;:. ") {
                out.append(c)
            }
        }
        if (known) reply(out.toString())
    }

    private fun reply(s: String) {
        if (replies.length + s.length <= MAX_REPLY) replies.append(s)
    }

    private fun regionText(full: Boolean, raw: String) {
        val r = region ?: return
        val st = style.copy(vertical = false, align = style.align and Rip2Text.SHADOW)
        val m = text.measure(st, raw)
        val step = text.lineStep(st)
        if (r.y + step > r.y1 || !aim()) return
        val x = ox() + r.x0
        val y = oy() + r.y - m.cap
        val words = if (full) raw.split(' ').filter { it.isNotEmpty() } else emptyList()
        if (words.size > 1) {
            val widths = words.map { text.measure(st, it).width }
            val gap = r.x1 - r.x0 + 1 - widths.sum()
            var before = 0
            words.forEachIndexed { i, w ->
                text.draw(st, w, x + before + max(0L, gap.toLong() * i / (words.size - 1)).toInt(), y)
                before += widths[i]
            }
        } else {
            text.draw(st, raw, x, y)
        }
        r.y += step
    }

    /** A copy of an area of a surface. What lies outside the surface is colour 0. */
    private fun grab(s: Rip2Surface, x: Int, y: Int, w: Int, h: Int): ByteArray {
        val out = ByteArray(w * h)
        val a = max(0, x)
        val b = min(s.w, x + w)
        if (b > a) for (r in max(0, y) until min(s.h, y + h)) s.px.copyInto(out, (r - y) * w + a - x, r * s.w + a, r * s.w + b)
        painter.work -= out.size / 4
        return out
    }

    /** The icon a command names, or null: no such file, a damaged one, or no work left. */
    private fun icon(name: String): Rip2Icon? {
        val file = Rip2Icon.key(name)?.let { icons()[it] } ?: return null
        painter.work -= file.size * 2L
        return if (painter.work > 0) Rip2Icon.parse(file) else null
    }

    // The size an icon at x,y has when it is scaled as on a 640x350 screen. Counted from the edge of the screen, so that
    // icons beside or below each other join.
    private fun screenWidth(x: Int, w: Int): Int = far(x * 640L / env.worldW).let { (it + w) * width / 640 - it * width / 640 }

    private fun screenHeight(y: Int, h: Int): Int = far(y * 350L / env.worldH).let { (it + h) * height / 350 - it * height / 350 }

    /** RIP_LOAD_ICON after its position. */
    private fun loadIcon(a: Rip2Args, x: Int, y: Int) {
        val mode = a.optional(2)
        val keep = a.optional(1) == 1
        val scaled = a.optional(1) == 1
        a.skip(1)
        val i = if (a.bad) null else icon(a.rest())
        if (i == null) {
            placeholder(px(x), py(y), px(x) + MISSING_W, py(y) + MISSING_H)
            clipboard = -1
            return
        }
        val w = if (scaled) screenWidth(x, i.w) else i.w
        val h = if (scaled) screenHeight(y, i.h) else i.h
        paste(i, sx(x), sy(y), w, h, mode, -1)
        if (keep) keepImage(sx(x), sy(y), w, h, 0)
    }

    /** RIP_LOAD_BITMAP after its corners, for .ICN files only. False when there is none of that name. */
    private fun loadBitmap(a: Rip2Args, q: IntArray): Boolean {
        val dup = a.optional(1)
        val mode = a.optional(1)
        val flags = a.optional(2)
        val clear = a.optional(2)
        a.skip(4)
        val i = (if (a.bad) null else icon(a.rest())) ?: return false
        val own = q[2] == 0 && q[3] == 0
        val x = sx(if (own) q[0] else min(q[0], q[2]))
        val y = sy(if (own) q[1] else min(q[1], q[3]))
        val w = if (own) i.w else sx(max(q[0], q[2])) - x + 1
        val h = if (own) i.h else sy(max(q[1], q[3])) - y + 1
        paste(i, x, y, w, h, mode, if (flags and 8 != 0) clear and 255 else -1)
        if (flags and 1 != 0) keepImage(x, y, w, h, dup)
        return true
    }

    private fun paste(i: Rip2Icon, x: Int, y: Int, w: Int, h: Int, mode: Int, clear: Int) {
        if (aim(mode = Rip2Painter.COPY)) painter.image(i.px, i.w, i.h, ox() + x, oy() + y, w, h, mode, clear)
    }

    /** Copies what was just drawn, as far as it is in the viewport, to port [to], or for 0 to the clipboard. */
    private fun keepImage(x: Int, y: Int, w: Int, h: Int, to: Int) {
        if (x <= port.vx1 - port.vx0 && y <= port.vy1 - port.vy0) getImage(x, y, x + w - 1, y + h - 1, to)
    }

    /** Copies an area of the viewport to port [to], or for 0 to the clipboard port: the first off-screen port, or a new one. */
    private fun getImage(ax: Int, ay: Int, bx: Int, by: Int, to: Int = 0) {
        val p = port
        if (!p.active || painter.work <= 0) return
        val x0 = ax.coerceIn(0, p.vx1 - p.vx0)
        val y0 = ay.coerceIn(0, p.vy1 - p.vy0)
        val w = min(bx, p.vx1 - p.vx0) - x0 + 1
        val h = min(by, p.vy1 - p.vy0) - y0 + 1
        if (w < 1 || h < 1) return
        if (to != 0) {
            if (to >= TABLE || to == env.port || ports[to]?.protected == true) return
            val image = grab(p.surface, p.x + p.vx0 + x0, p.y + p.vy0 + y0, w, h)
            val s = newSurface(to, w, h) ?: return
            image.copyInto(s.px)
            ports[to] = Rip2Port(s, 0, 0, w, h, true)
            return
        }
        var n = (1 until TABLE).firstOrNull { ports[it]?.offscreen == true }
        if (n != null && ports[n] === p) return
        n = n ?: (1 until TABLE).firstOrNull { ports[it] == null }
        clipboard = -1
        if (n == null) return
        val image = grab(p.surface, p.x + p.vx0 + x0, p.y + p.vy0 + y0, w, h)
        val s = newSurface(n, w, h) ?: return
        image.copyInto(s.px)
        ports[n] = Rip2Port(s, 0, 0, w, h, true)
        clipboard = n
    }

    /** Off-screen memory is limited in total; [replacing] is the port whose surface goes. */
    private fun newSurface(replacing: Int, w: Int, h: Int): Rip2Surface? {
        if (w !in 1..Rip2Painter.MAX_SIDE || h !in 1..Rip2Painter.MAX_SIDE) return null
        var used = 0L
        for (i in 1 until TABLE) if (i != replacing) ports[i]?.let { if (it.offscreen) used += it.surface.px.size }
        if (used + w.toLong() * h > MAX_OFFSCREEN || painter.work <= 0) return null
        painter.work -= w * h / 4
        return Rip2Surface(w, h)
    }

    private fun copyBlit(a: Rip2Args) {
        // The reference gives this command two-digit coordinates; a longer one uses the current size.
        val n = if (a.left >= 6 * env.coordSize) env.coordSize else 2
        val q = IntArray(6) { a.num(n) }
        val mode = a.num(1)
        if (a.bad) return
        val x0 = sx(min(q[0], q[2]))
        val y0 = sy(min(q[1], q[3]))
        move(x0, y0, sx(max(q[0], q[2])) - 1, sy(max(q[1], q[3])) - 1, sx(q[4]), sy(q[5]), mode, scroll = false)
    }

    private fun scroll(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        val mode = a.num(1)
        a.num(1)
        val dest = a.num(2)
        if (a.bad) return
        val x0 = sx(min(q[0], q[2]))
        move(x0, sy(min(q[1], q[3])), sx(max(q[0], q[2])), sy(max(q[1], q[3])), x0, sy(dest), mode, scroll = true)
    }

    /** Moves an area of the port, viewport or not, and treats what it uncovered by [mode]. */
    private fun move(ax: Int, ay: Int, bx: Int, by: Int, dx: Int, dy: Int, mode: Int, scroll: Boolean) {
        val p = port
        val x1 = min(bx, p.w - 1)
        val y1 = min(by, p.h - 1)
        val w = x1 - ax + 1
        val h = y1 - ay + 1
        if (w < 1 || h < 1 || painter.work <= 0 || (dx == ax && dy == ay)) return
        painter.target(p.surface, p.x, p.y, p.x + p.w - 1, p.y + p.h - 1)
        painter.mode = Rip2Painter.COPY
        val corner = p.surface.px[if (dy < ay) (p.y + y1) * p.surface.w + p.x + x1 else (p.y + ay) * p.surface.w + p.x + ax].toInt() and 255
        painter.image(grab(p.surface, p.x + ax, p.y + ay, w, h), w, h, p.x + dx, p.y + dy, w, h, Rip2Painter.COPY)
        val ink = when (mode) {
            1 -> Rip2Ink(style.color)
            2 -> Rip2Ink(style.back)
            3 -> Rip2Ink(style.fill)
            4 -> ink()
            5 -> Rip2Ink(0)
            6 -> Rip2Ink(corner)
            else -> return
        }
        // The old area less the new one: up to four strips.
        fun strip(l: Int, t: Int, r: Int, b: Int) {
            if (l <= r && t <= b) painter.bar(p.x + l, p.y + t, p.x + r, p.y + b, ink)
        }
        val ix0 = max(ax, dx)
        val iy0 = max(ay, dy)
        val ix1 = min(x1, dx + w - 1)
        val iy1 = min(y1, dy + h - 1)
        if (scroll) {
            // Everything from the old place up to the new one, also when they are apart.
            if (dy > ay) strip(ax, ay, x1, dy - 1) else strip(ax, dy + h, x1, y1)
        } else if (ix0 > ix1 || iy0 > iy1) {
            strip(ax, ay, x1, y1)
        } else {
            strip(ax, ay, x1, iy0 - 1)
            strip(ax, iy1 + 1, x1, y1)
            strip(ax, iy0, ix0 - 1, iy1)
            strip(ix1 + 1, iy0, x1, iy1)
        }
    }

    /** Stands where a file's picture would be: a dashed red box, as in RIPterm 2.30. */
    private fun placeholder(x0: Int, y0: Int, x1: Int, y1: Int) {
        if (!aim(mode = Rip2Painter.COPY)) return
        painter.rectangle(x0, y0, x1, y1, Rip2Pen(12, pattern = 0xEEEE))
    }

    // ---- mouse fields and buttons ----

    private fun addRegion(ax: Int, ay: Int, bx: Int, by: Int, host: String, button: Boolean, reset: Boolean) {
        val p = ports[0]!!
        if (!p.active || regions.size >= MAX_REGIONS) return
        val x0 = max(ax, p.vx0)
        val y0 = max(ay, p.vy0)
        val x1 = min(bx, p.vx1)
        val y1 = min(by, p.vy1)
        if (x0 > x1 || y0 > y1) return
        regions.add(Rip2Region(x0, y0, x1, y1, host.take(MAX_HOST), button, reset))
        regionRevision++
    }

    /** For the tests of the limits: mouse fields and buttons that take taps, and pixels held off the screen. */
    internal val regionCount get() = regions.size
    internal val offscreenPixels get() = ports.filterNotNull().filter { it.offscreen }.sumOf { it.surface.px.size.toLong() }

    private fun clearRegions() {
        if (regions.isEmpty()) return
        regions.clear()
        regionRevision++
    }

    private fun killRegions(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        val f = a.num(4)
        if (a.bad) return
        val p = ports[0]!!
        val x0 = p.vx0 + sx(min(q[0], q[2]))
        val y0 = p.vy0 + sy(min(q[1], q[3]))
        val x1 = p.vx0 + sx(max(q[0], q[2]))
        val y1 = p.vy0 + sy(max(q[1], q[3]))
        val gone = regions.filter { r ->
            val inside = r.x0 >= x0 && r.x1 <= x1 && r.y0 >= y0 && r.y1 <= y1
            val outside = r.x0 > x1 || r.x1 < x0 || r.y0 > y1 || r.y1 < y0
            val chosen = if (inside) f and 1 != 0 else if (outside) f and 4 != 0 else f and 2 != 0
            chosen && f and (if (r.button) 16 else 8) == 0
        }
        if (regions.removeAll(gone.toSet())) regionRevision++
        val ink = if (f and 64 != 0) ink() else if (f and 32 != 0) Rip2Ink(0) else return
        if (!aim(p, Rip2Painter.COPY)) return
        if (f and 128 != 0) painter.bar(x0, y0, x1, y1, ink) else for (r in gone) painter.bar(r.x0, r.y0, r.x1, r.y1, ink)
    }

    private fun buttonStyle(a: Rip2Args) {
        val w = a.xy()
        val h = a.xy()
        val orient = a.num(2)
        val flags = a.num(4)
        val v = IntArray(7) { a.num(2) }
        val flags2 = a.optional(2)
        val underline = a.optional(2)
        val corner = a.optional(2)
        val other = a.optional(1)
        if (a.bad) return
        buttonStyles[env.button] = Rip2ButtonStyle(
            sx(w), sy(h), orient, flags, v[0].coerceAtMost(MAX_BEVEL), v[1] and 255, v[2] and 255, v[3] and 255, v[4] and 255, v[5] and 255,
            flags2, underline and 255, corner and 255, other,
        )
    }

    private fun button(a: Rip2Args) {
        val q = IntArray(4) { a.xy() }
        val hotkey = a.num(2)
        val chosen = a.num(1) and 1 != 0
        a.skip(1)
        if (a.bad) return
        val parts = a.rest().split("<>", limit = 3)
        val label = labelText(parts.getOrElse(1) { "" })
        val b = buttonStyles[env.button] ?: Rip2ButtonStyle()
        val mouse = b.flags and 1024 != 0
        var x0 = sx(q[0])
        var y0 = sy(q[1])
        val styled = b.w > 0 && b.h > 0
        var x1 = if (styled) x0 + b.w - 1 else sx(q[2]) - 1
        var y1 = if (styled) y0 + b.h - 1 else sy(q[3]) - 1
        val fromPort = b.flags and 1 != 0
        val fromFile = !fromPort && b.flags and 128 != 0
        val source = if (fromPort) ports.getOrNull(if (b.port in 1 until TABLE) b.port else clipboard) else null
        if (fromPort && (source == null || !source.active)) return
        val picture = if (fromFile) icon(parts[0]) else null
        if (fromPort || fromFile) {
            // A picture fills the size the style or x1,y1 gives, and has its own when neither does.
            if (!styled && q[2] == 0 && q[3] == 0) {
                x1 = x0 + if (source != null) source.vx1 - source.vx0 else if (picture != null) screenWidth(q[0], picture.w) - 1 else MISSING_W
                y1 = y0 + if (source != null) source.vy1 - source.vy0 else if (picture != null) screenHeight(q[1], picture.h) - 1 else MISSING_H
            } else if (!styled) {
                // RIPterm 2.30 takes these corners in any order, and draws an icon up to and including the second.
                x0 = sx(min(q[0], q[2]))
                y0 = sy(min(q[1], q[3]))
                x1 = sx(max(q[0], q[2])) - if (fromFile) 0 else 1
                y1 = sy(max(q[1], q[3])) - if (fromFile) 0 else 1
            }
        }
        if (x1 < x0 || y1 < y0) return
        val bevel = if (b.flags and 512 != 0 && b.bevel > 0) sx(b.bevel).coerceIn(1, MAX_BEVEL) else 0
        if (aim(mode = Rip2Painter.COPY)) {
            val l = ox() + x0
            val t = oy() + y0
            val r = ox() + x1
            val m = oy() + y1
            if (source != null && painter.work > 0) {
                val w = source.vx1 - source.vx0 + 1
                val h = source.vy1 - source.vy0 + 1
                painter.image(grab(source.surface, source.x + source.vx0, source.y + source.vy0, w, h), w, h, l, t, x1 - x0 + 1, y1 - y0 + 1, Rip2Painter.COPY)
            } else if (picture != null) {
                painter.image(picture.px, picture.w, picture.h, l, t, x1 - x0 + 1, y1 - y0 + 1, Rip2Painter.COPY)
            } else if (fromFile) {
                // RIPterm 2.30 draws its "not found" box here and no label. We keep the label: it says what to tap.
                placeholder(l, t, r, m)
            } else if (b.flags2 and 32 == 0) {
                painter.bar(l, t, r, m, if (b.flags2 and 64 != 0) ink() else Rip2Ink(b.surface))
            }
            for (i in 1..bevel) frame(l - i, t - i, r + i, m + i, b.bright, b.dark, b.corner)
            if (b.flags and 16 != 0) {
                val e = bevel + 1
                painter.rectangle(l - e, t - e, r + e, m + e, Rip2Pen(0))
                frame(l - e - 1, t - e - 1, r + e + 1, m + e + 1, b.dark, b.bright, b.corner)
            }
            if (b.flags and 32768 != 0) frame(l, t, r, m, b.dark, b.bright, b.corner)
            if (b.flags and 8 != 0) chisel(l, t, r, m, b)
            if (b.flags and 64 != 0 && env.port != clipboard) autoStamp(b, x0 - bevel, y0 - bevel, x1 + bevel, y1 + bevel)
            // Making the clipboard port moves nothing on the screen, but the painter must aim at this port again.
            aim(mode = Rip2Painter.COPY)
            if (chosen && mouse && b.flags and 2 != 0) painter.invert(l - bevel, t - bevel, r + bevel, m + bevel)
            if (label.isNotEmpty()) buttonLabel(b, label, hotkey, l, t, r, m, bevel)
        }
        if (!mouse || env.port != 0) return
        val p = ports[0]!!
        addRegion(
            p.vx0 + x0 - bevel, p.vy0 + y0 - bevel, p.vx0 + x1 + bevel, p.vy0 + y1 + bevel,
            parts.getOrElse(2) { "" }, button = true, reset = b.flags and 4 != 0,
        )
    }

    private fun autoStamp(b: Rip2ButtonStyle, x0: Int, y0: Int, x1: Int, y1: Int) {
        getImage(x0, y0, x1, y1)
        if (clipboard < 0) return
        // From here on the style is a clipboard button without the effects that are in the picture already.
        buttonStyles[env.button] = b.copy(flags = (b.flags and (128 or 256 or 8 or 512 or 64 or 32768).inv()) or 1, port = 0)
    }

    private fun frame(l: Int, t: Int, r: Int, b: Int, topLeft: Int, bottomRight: Int, corner: Int) {
        painter.line(l, t, r, t, Rip2Pen(topLeft))
        painter.line(l, t, l, b, Rip2Pen(topLeft))
        painter.line(l, b, r, b, Rip2Pen(bottomRight))
        painter.line(r, t, r, b, Rip2Pen(bottomRight))
        painter.pixel(l, t, corner)
        painter.pixel(r, t, corner)
        painter.pixel(l, b, corner)
        painter.pixel(r, b, corner)
    }

    private fun chisel(l: Int, t: Int, r: Int, b: Int, s: Rip2ButtonStyle) {
        val high = b - t + 1
        val row = CHISEL.last { high >= it[0] }
        val ix = row[1]
        val iy = ix // the draft has smaller numbers for this one; RIPterm 2.30 uses the same
        if (r - l < 2 * ix + 2 || b - t < 2 * iy + 2) return
        painter.rectangle(l + ix + 1, t + iy + 1, r - ix + 1, b - iy + 1, Rip2Pen(s.bright))
        painter.rectangle(l + ix, t + iy, r - ix, b - iy, Rip2Pen(s.dark))
    }

    private fun buttonLabel(b: Rip2ButtonStyle, label: String, hotkey: Int, l: Int, t: Int, r: Int, m: Int, bevel: Int) {
        val st = style.copy(vertical = false, align = 0)
        val size = text.measure(st, label)
        // The capitals are centred, or with flag 8192 the capitals and the descender, if the label has one. Measured in
        // RIPterm 2.30 (tests/rip2/scenes_i.py): one pixel left of and above the middle, higher in a stretched frame.
        val tail = b.flags and 8192 != 0 && label.any { it in DESCENDERS }
        val up = if (height == env.worldH) 0 else 2
        val inset = if (b.flags and 8 != 0) 20 else 10
        var x = when {
            b.flags2 and 8 != 0 -> l + inset
            b.flags2 and 16 != 0 -> r - inset - size.width + 1
            else -> l + (r - l - size.width) / 2
        }
        var y = t + (m - t - text.middle(st, size, tail)) / 2 - up
        when (b.orient) {
            0 -> y = t - bevel - size.base - LABEL_GAP + 1 - 2 * up
            1 -> x = l - bevel - size.width - LABEL_GAP - 1
            3 -> x = r + bevel + LABEL_GAP + 1
            4 -> y = m + bevel + LABEL_GAP - 2 - size.cap
        }
        if (b.flags and 32 != 0) text.run(st, label, x + 1, y + 1, size, size.width, b.shadow)
        text.run(st, label, x, y, size, size.width, b.labelColor)
        val at = if (hotkey in 1..254) label.indexOfFirst { (it.code and 255) == hotkey } else -1
        if (at < 0) return
        val before = text.measure(st, label.substring(0, at)).width
        val key = label.substring(at, at + 1)
        val w = text.measure(st, key).width
        if (b.flags2 and 2 != 0) text.run(st, key, x + before, y, size, w, b.underline)
        if (b.flags and 2048 != 0) {
            val line = y + if (key[0] in DESCENDERS) size.drop else size.base + 1
            painter.line(x + before, line, x + before + w - 1, line, Rip2Pen(b.underline))
        }
    }

    // ---- level 2: ports and tables ----

    private fun level2(type: Char, a: Rip2Args) {
        when (type) {
            'P' -> definePort(a)
            's' -> {
                val n = a.num(1)
                val f = a.optional(2)
                if (a.bad) return
                val from = env.port
                env = env.copy(port = if (n < TABLE && ports[n] != null) n else 0)
                if (f and 1 != 0) protect(env.port, true)
                if (f and 2 != 0) protect(env.port, false)
                if (f and 4 != 0) protect(from, true)
                if (f and 8 != 0) protect(from, false)
            }
            'p' -> {
                val n = a.num(1)
                val dest = a.optional(1)
                if (a.bad) return
                if (n == 0) {
                    for (i in 1 until TABLE) deletePort(i)
                } else {
                    deletePort(n)
                }
                env = env.copy(port = if (dest < TABLE && ports[dest] != null) dest else 0)
            }
            'C' -> portCopy(a)
            'A' -> a.num(2).let { if (!a.bad && it < TABLE) env = env.copy(palette = it) }
            'B' -> a.num(2).let { if (!a.bad && it < TABLE) env = env.copy(button = it) }
            'T' -> a.num(1).let {
                if (a.bad || it >= TABLE || it == env.textWindow) return
                if (textWindows[it] == null) textWindows[it] = TextSlot(textWindow)
                env = env.copy(textWindow = it)
            }
            'Y' -> a.num(1).let {
                if (a.bad || it >= TABLE) return
                // A style that was never used starts with the defaults: RIPterm 2.30 does not copy the current one.
                env = env.copy(style = it)
            }
            'E' -> a.num(2).let {
                if (a.bad || it >= TABLE || it == envNumber) return
                environments[envNumber] = env
                envNumber = it
                env = environments[it] ?: env
                if (ports[env.port] == null) env = env.copy(port = 0)
            }
            '8', '9' -> if (extras) extraBox(type, a)
            // R (refresh text) and W (write a port to a file): nothing to do here.
        }
    }

    private fun protect(n: Int, on: Boolean) {
        if (n > 0) ports[n]?.protected = on
    }

    private fun deletePort(n: Int) {
        if (n !in 1 until TABLE || ports[n]?.protected != false) return
        ports[n] = null
        if (clipboard == n) clipboard = -1
        if (env.port == n) env = env.copy(port = 0)
    }

    private fun deletePorts() {
        for (i in 1 until TABLE) deletePort(i)
    }

    private fun definePort(a: Rip2Args) {
        val n = a.num(1)
        val q = IntArray(4) { a.xy() }
        // 1: off screen. 2: make it current. RIPterm 2.30 does nothing with 4 (viewport off) and 8 (protect) here.
        val f = a.optional(4)
        if (a.bad || n !in 1 until TABLE) return
        if (ports[n]?.protected == true) {
            env = env.copy(port = 0)
            return
        }
        val off = f and 1 != 0
        val x0 = if (off) 0 else max(0, sx(min(q[0], q[2])))
        val y0 = if (off) 0 else max(0, sy(min(q[1], q[3])))
        // RIPterm 2.30 leaves the last column and row out of ports and of |2C areas, but not of viewports.
        val w = (if (off) sx(max(q[0], q[2])) else min(width, sx(max(q[0], q[2])))) - x0
        val h = (if (off) sy(max(q[1], q[3])) else min(height, sy(max(q[1], q[3])))) - y0
        if (w < 1 || h < 1) return
        deletePort(n)
        val s = if (off) newSurface(n, w, h) ?: return else screen
        val p = Rip2Port(s, x0, y0, w, h, off)
        ports[n] = p
        if (f and 2 != 0) env = env.copy(port = n)
    }

    private fun portCopy(a: Rip2Args) {
        val from = ports.getOrNull(a.num(1))
        val s = IntArray(4) { a.xy() }
        val to = ports.getOrNull(a.num(1))
        val d = IntArray(4) { a.xy() }
        val mode = a.num(1)
        if (a.bad || painter.work <= 0 || from == null || to == null || !from.active || !to.active) return
        val fw = from.vx1 - from.vx0 + 1
        val fh = from.vy1 - from.vy0 + 1
        val all = s.all { it == 0 }
        val x0 = if (all) 0 else sx(min(s[0], s[2]))
        val y0 = if (all) 0 else sy(min(s[1], s[3]))
        val w = (if (all) fw else min(fw, sx(max(s[0], s[2])))) - x0
        val h = (if (all) fh else min(fh, sy(max(s[1], s[3])))) - y0
        if (w < 1 || h < 1) return
        val image = grab(from.surface, from.x + from.vx0 + x0, from.y + from.vy0 + y0, w, h)
        aim(to, Rip2Painter.COPY)
        val left = to.x + to.vx0
        val top = to.y + to.vy0
        if (d.all { it == 0 }) {
            painter.image(image, w, h, left, top, to.vx1 - to.vx0 + 1, to.vy1 - to.vy0 + 1, mode)
        } else if (d[2] == 0 && d[3] == 0) {
            painter.image(image, w, h, left + sx(d[0]), top + sy(d[1]), w, h, mode)
        } else {
            val dx = sx(min(d[0], d[2]))
            val dy = sy(min(d[1], d[3]))
            // The same size in the board's own units is a plain copy, whatever the rounding makes of it.
            val same = !all && s[2] - s[0] == d[2] - d[0] && s[3] - s[1] == d[3] - d[1]
            val dw = if (same) w else sx(max(d[0], d[2])) - dx
            val dh = if (same) h else sy(max(d[1], d[3])) - dy
            painter.image(image, w, h, left + dx, top + dy, dw, dh, mode)
        }
    }

    private companion object {
        const val TABLE = 36
        const val OPAQUE = 0xFF shl 24
        const val FAR = Rip2Painter.FAR.toLong()

        const val CLEAR = "\u001b[r\u001b[2J\u001b[H"

        /** Pixel steps for one command, and for all commands of one [feed] or [tick]. A full-screen fill is 310 000. */
        const val WORK_PER_COMMAND = 12_000_000L
        const val WORK_PER_TURN = 40_000_000L

        /** Input held behind a delay. Beyond it the delays are skipped. */
        const val MAX_QUEUE = 512 * 1024
        const val MAX_DELAY_MS = 10_000L

        /** A cleared screen, in pixel steps. */
        const val RESET_WORK = 40_000L
        const val MAX_REGIONS = 128
        const val MAX_HOST = 1024

        /** What $IFS$ answers for, by category. No JPEG, BMP or WAV: RIPley shows and plays none of them. */
        val FEATURES = mapOf(
            "_EMULATIONS" to listOf("ANSI", "RIPSCRIP"),
            "_LANGUAGES" to listOf("ENG"),
            "_PROTOCOLS" to listOf("XMODEM", "XMODEM1K", "XMODEMCRC", "YMODEM", "ZMODEM", "ZMODEMCR"),
        )
        const val MAX_REPLY = 1024
        const val MAX_TEXT = 4096
        const val MAX_OFFSCREEN = 12_000_000L
        const val MAX_POINTS_IN = 1295
        const val MAX_CURVE_POINTS = 16_384

        /** Extras. */
        const val EXTRAS = "&-][+_<j^~"
        const val MAX_SAVED = 8
        const val MAX_HOLE_POINTS = 4096
        const val SOLID_ALPHA = 35
        const val STEPS_WORK = 65_536L
        const val MAX_BEVEL = 64
        const val MAX_POINTS = 400
        const val MISSING_W = 106
        const val MISSING_H = 45
        const val LABEL_GAP = 7
        const val DESCENDERS = "Qgjpqy"

        val LINE_PATTERNS = intArrayOf(0xFFFF, 0x3333, 0x1E3F, 0x1F1F)

        // Text window fonts 0 to 4 (reference 1.4).
        val COLS = intArrayOf(80, 91, 80, 91, 40)
        val ROWS = intArrayOf(43, 43, 25, 25, 25)
        val SHRINK_W = intArrayOf(1, -1, 3, -1, 2)
        val SHRINK_H = intArrayOf(-1, -1, 0, 1, 0)
        val SHRINK_BOTH = intArrayOf(-1, -1, 1, -1, 0)

        // Height of a button, then how far in the chisel sits (reference 4.3).
        val CHISEL = listOf(
            intArrayOf(0, 1), intArrayOf(12, 3), intArrayOf(25, 4), intArrayOf(40, 6), intArrayOf(75, 7),
            intArrayOf(150, 8), intArrayOf(200, 10), intArrayOf(250, 11), intArrayOf(300, 13),
        )
    }
}
