package com.barelybooting.rip.rip2

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Pixels of the screen or of an off-screen port: palette numbers. */
internal class Rip2Surface(val w: Int, val h: Int) {
    val px = ByteArray(w * h)

    /** Something may have been drawn since it was last cleared. */
    var dirty = false
}

/** What an area is painted with: [fg] where [pattern] has a bit, [bg] elsewhere, or nothing if [bg] is -1. No pattern is solid. */
internal class Rip2Ink(val fg: Int, val bg: Int = 0, val pattern: IntArray? = null)

/** What a line is drawn with. [off] is the colour of the gaps of a dashed line, or -1 to leave them alone. */
internal class Rip2Pen(val color: Int, val thick: Int = 1, val pattern: Int = SOLID, val off: Int = -1) {
    companion object {
        const val SOLID = 0xFFFF
    }
}

/** A growing list of points. */
internal class Rip2Points {
    var xs = IntArray(64)
    var ys = IntArray(64)
    var n = 0

    fun add(x: Int, y: Int) {
        if (n == xs.size) {
            xs = xs.copyOf(n * 2)
            ys = ys.copyOf(n * 2)
        }
        xs[n] = x
        ys[n++] = y
    }
}

/**
 * Draws on one surface inside a clip rectangle. All coordinates are pixels of the surface and may lie far outside it
 * (up to about +-[FAR]); nothing is written outside the clip. Every loop is bounded by the clip, by [FAR] or by the size
 * of the command, and pays into [work]; once [work] is below zero nothing more is painted for that command.
 */
internal class Rip2Painter {
    private var s = Rip2Surface(1, 1)
    private var x0 = 0
    private var y0 = 0
    private var x1 = 0
    private var y1 = 0
    var mode = COPY
    var work = 0L

    // Pixels already touched by the current object, for the mode where touching twice shows (XOR) and for fills.
    private var seen = IntArray(0)
    private var turn = 0

    fun target(surface: Rip2Surface, clipX0: Int, clipY0: Int, clipX1: Int, clipY1: Int) {
        s = surface
        s.dirty = true
        x0 = max(0, clipX0)
        y0 = max(0, clipY0)
        x1 = min(surface.w - 1, clipX1)
        y1 = min(surface.h - 1, clipY1)
    }

    private val empty: Boolean get() = x1 < x0 || y1 < y0

    /** Starts a new object: its pixels are combined with the picture once each. */
    private fun begin(always: Boolean = false) {
        if (!always && mode != XOR) return
        if (seen.size < s.px.size) {
            seen = IntArray(s.px.size)
            turn = 0
        }
        if (++turn == Int.MAX_VALUE) {
            seen.fill(0)
            turn = 1
        }
    }

    private fun span(y: Int, from: Int, to: Int, color: Int) = span(y, from, to, color, 0, null)

    private fun span(y: Int, from: Int, to: Int, fg: Int, bg: Int, pattern: IntArray?) {
        work -= 4
        if (y < y0 || y > y1) return
        val a = max(from, x0)
        val b = min(to, x1)
        if (b < a || work < 0) return
        work -= b - a + 1
        val row = y * s.w
        val px = s.px
        if (mode == COPY && pattern == null) {
            px.fill(fg.toByte(), row + a, row + b + 1)
            return
        }
        val bits = pattern?.get(y and 7) ?: 0xFF
        for (i in row + a..row + b) {
            val src = if (bits and (0x80 ushr ((i - row) and 7)) != 0) fg else bg
            if (src >= 0) plot(px, i, src)
        }
    }

    private fun plot(px: ByteArray, i: Int, src: Int) {
        when (mode) {
            COPY -> px[i] = src.toByte()
            OR -> px[i] = (px[i].toInt() or src).toByte()
            AND -> px[i] = (px[i].toInt() and src).toByte()
            NOT -> px[i] = src.inv().toByte()
            else -> if (seen[i] != turn) {
                seen[i] = turn
                px[i] = (px[i].toInt() xor src).toByte()
            }
        }
    }

    private fun span(y: Int, from: Int, to: Int, ink: Rip2Ink) = span(y, from, to, ink.fg, ink.bg, ink.pattern)

    fun pixel(x: Int, y: Int, color: Int) {
        begin()
        span(y, x, x, color)
    }

    /** Both corners included. */
    fun bar(ax: Int, ay: Int, bx: Int, by: Int, ink: Rip2Ink) {
        begin()
        for (y in max(ay, y0)..min(by, y1)) span(y, ax, bx, ink)
    }

    /**
     * Extras: a box of [w] x [h] in the 256 steps of [colors]. [how] is 0 across, 1 down, 2 from the centre to the corners
     * by the squared distance.
     */
    fun gradient(ax: Int, ay: Int, w: Int, h: Int, colors: IntArray, how: Int) {
        begin()
        val a = max(ax, x0)
        val b = min(ax + w - 1, x1)
        if (b < a) return
        val far = max(1L, (w.toLong() * w + h.toLong() * h) / 4)
        fun step(i: Int, n: Int) = if (n < 2) 0 else ((i * 255L + (n - 1) / 2) / (n - 1)).toInt()
        for (y in max(ay, y0)..min(ay + h - 1, y1)) {
            work -= 3L * (b - a + 1) + 4
            if (work < 0) return
            val down = if (how == 1) step(y - ay, h) else 0
            val dy = (y - ay - h / 2).toLong()
            for (x in a..b) {
                val dx = (x - ax - w / 2).toLong()
                val k = when (how) {
                    0 -> step(x - ax, w)
                    1 -> down
                    else -> min(255L, (dx * dx + dy * dy) * 255 / far).toInt()
                }
                plot(s.px, y * s.w + x, colors[k])
            }
        }
    }

    // ---- lines ----

    private val lo = IntArray(MAX_SIDE + 2 * MAX_THICK + 4)
    private val hi = IntArray(MAX_SIDE + 2 * MAX_THICK + 4)
    private var runTop = 0
    private var runEnd = -1

    fun lines(p: Rip2Points, pen: Rip2Pen, closed: Boolean) {
        begin()
        if (p.n == 1) stroke(p.xs[0], p.ys[0], p.xs[0], p.ys[0], pen)
        var step = 0
        for (i in 1 until p.n) {
            if (work < 0) return
            step = stroke(p.xs[i - 1], p.ys[i - 1], p.xs[i], p.ys[i], pen, step)
        }
        if (closed && p.n > 2) stroke(p.xs[p.n - 1], p.ys[p.n - 1], p.xs[0], p.ys[0], pen, step)
    }

    fun line(ax: Int, ay: Int, bx: Int, by: Int, pen: Rip2Pen) {
        begin()
        stroke(ax, ay, bx, by, pen)
    }

    fun rectangle(ax: Int, ay: Int, bx: Int, by: Int, pen: Rip2Pen) {
        begin()
        // A line pattern runs on around the corners.
        var step = stroke(ax, ay, bx, ay, pen)
        step = stroke(bx, ay, bx, by, pen, step)
        step = stroke(bx, by, ax, by, pen, step)
        stroke(ax, by, ax, ay, pen, step)
    }

    /** Returns where in the line pattern the next line goes on. */
    private fun stroke(ax: Int, ay: Int, bx: Int, by: Int, pen: Rip2Pen, step: Int = 0): Int {
        val t = pen.thick
        val next = (step + max(abs(bx - ax), abs(by - ay))) and 15
        work -= 8
        if (empty || max(ax, bx) + t < x0 || min(ax, bx) - t > x1 || max(ay, by) + t < y0 || min(ay, by) - t > y1) return next
        if (pen.pattern == Rip2Pen.SOLID) {
            walk(ax, ay, bx, by, pen, Rip2Pen.SOLID, pen.color, 0)
        } else {
            if (pen.off >= 0) walk(ax, ay, bx, by, pen, pen.pattern.inv() and 0xFFFF, pen.off, step)
            walk(ax, ay, bx, by, pen, pen.pattern, pen.color, step)
        }
        return next
    }

    /** Bresenham. Each unbroken stretch is painted as one shape, the square pen swept along it. */
    private fun walk(ax: Int, ay: Int, bx: Int, by: Int, pen: Rip2Pen, bits: Int, color: Int, step: Int) {
        val dx = abs(bx - ax)
        val dy = abs(by - ay)
        val sx = if (bx < ax) -1 else 1
        val sy = if (by < ay) -1 else 1
        val steps = max(dx, dy)
        work -= steps
        var err = (steps - 1) / 2
        var x = ax
        var y = ay
        val rowMin = y0 - pen.thick
        val rowMax = y1 + pen.thick
        runEnd = Int.MIN_VALUE
        var lastX = ax
        for (i in 0..steps) {
            if (bits and (0x8000 ushr ((i + step) and 15)) != 0) {
                if (y in rowMin..rowMax) {
                    val r = y - rowMin
                    if (runEnd == Int.MIN_VALUE) {
                        runTop = y
                        runEnd = y
                        lo[r] = x
                        hi[r] = x
                    } else if (y in runTop..runEnd) {
                        if (x < lo[r]) lo[r] = x
                        if (x > hi[r]) hi[r] = x
                    } else {
                        runTop = min(runTop, y)
                        runEnd = max(runEnd, y)
                        lo[r] = x
                        hi[r] = x
                        // A thick line of 45 degrees goes down first and then across, which fills in its edge.
                        if (pen.thick > 1 && dx == dy) {
                            lo[r] = min(x, lastX)
                            hi[r] = max(x, lastX)
                        }
                    }
                }
            } else {
                sweep(pen, color, rowMin)
            }
            lastX = x
            if (dx >= dy) {
                x += sx
                err -= dy
                if (err < 0) {
                    err += dx
                    y += sy
                }
            } else {
                y += sy
                err -= dx
                if (err < 0) {
                    err += dy
                    x += sx
                }
            }
        }
        sweep(pen, color, rowMin)
    }

    private fun sweep(pen: Rip2Pen, color: Int, rowMin: Int) {
        if (runEnd == Int.MIN_VALUE) return
        val before = pen.thick / 2
        val after = pen.thick - 1 - before
        for (y in max(y0, runTop - before)..min(y1, runEnd + after)) {
            val a = max(runTop, y - after) - rowMin
            val b = min(runEnd, y + before) - rowMin
            span(y, min(lo[a], lo[b]) - before, max(hi[a], hi[b]) + after, color)
        }
        runEnd = Int.MIN_VALUE
    }

    // ---- round shapes: rows of left and right edges ----

    private val left = IntArray(MAX_SIDE + 4 * MAX_THICK + 8)
    private val right = IntArray(MAX_SIDE + 4 * MAX_THICK + 8)
    private val innerLeft = IntArray(left.size)
    private val innerRight = IntArray(left.size)
    private var firstRow = 0
    private var rows = 0

    private inline fun shape(top: Int, bottom: Int, margin: Int, edge: (Int, Int) -> Unit) {
        // One row more on each side than is painted: the outline looks at its neighbours.
        firstRow = max(top, y0 - margin - 1)
        rows = max(0, min(bottom, y1 + margin + 1) - firstRow + 1)
        work -= rows * 2
        for (i in 0 until rows) edge(i, firstRow + i)
    }

    /**
     * How far row [dy] of an ellipse reaches from its centre column. RIPterm 2.30 walks each quarter from the top: right
     * while ry^2 (x + 1/2)^2 + rx^2 (y - 1/2)^2 < rx^2 ry^2, else down. This is where that walk leaves the row.
     */
    private fun halfWidth(dy: Int, rx: Int, ry: Int): Int {
        val y = abs(dy)
        if (y > ry) return -1
        if (y == 0) return rx
        val k = (y - 0.5) / ry
        return ceil(rx * sqrt(max(0.0, 1 - k * k)) - 0.5 - 1e-9).toInt()
    }

    private fun ellipseRows(cx: Int, cy: Int, rx: Int, ry: Int) = shape(cy - ry, cy + ry, 1) { i, y ->
        val h = halfWidth(y - cy, rx, ry)
        left[i] = cx - h
        right[i] = cx + h
    }

    private fun roundRows(ax: Int, ay: Int, bx: Int, by: Int, rx: Int, ry: Int, margin: Int) = shape(ay, by, margin) { i, y ->
        val dy = if (y < ay + ry) ay + ry - y else if (y > by - ry) y - (by - ry) else 0
        val inset = if (dy == 0) 0 else rx - halfWidth(dy, rx, ry)
        left[i] = ax + inset
        right[i] = bx - inset
    }

    /**
     * Fills the area between the coordinate lines (reference 1.2): a pixel whose four corners lie in the outline. That is
     * one pixel less than the outline to the right and below.
     */
    private fun fillRows(bottom: Int, ink: Rip2Ink) {
        for (i in 0 until rows - 1) {
            val y = firstRow + i
            if (y >= bottom) return
            span(y, max(left[i], left[i + 1]), min(right[i], right[i + 1]) - 1, ink)
        }
    }

    /**
     * Arc from [start] over [sweep] degrees, counterclockwise from three o'clock; 360 is the whole ellipse. A thick one is
     * the band between two thin ones, as in RIPterm 2.30, not a pen moved along the curve.
     */
    fun ellipse(cx: Int, cy: Int, rx: Int, ry: Int, thick: Int, color: Int, start: Int = 0, sweep: Int = 360) {
        if (empty || sweep <= 0) return
        begin()
        val grow = thick / 2
        val shrink = (thick - 1) / 2
        val ox = rx + grow
        val oy = ry + grow
        val ix = rx - shrink
        val iy = ry - shrink
        for (y in max(y0, cy - oy)..min(y1, cy + oy)) {
            if (work < 0) return
            val dy = abs(y - cy)
            val outer = halfWidth(dy, ox, oy)
            val inner = if (ix < 0 || iy < 0 || dy >= iy) 0 else halfWidth(dy + 1, ix, iy)
            if (inner <= 0) {
                arcSpan(y, cx - outer, cx + outer, cx, cy, color, start, sweep, thick)
            } else {
                arcSpan(y, cx - outer, cx - inner, cx, cy, color, start, sweep, thick)
                arcSpan(y, cx + inner, cx + outer, cx, cy, color, start, sweep, thick)
            }
        }
    }

    private fun arcSpan(y: Int, a: Int, b: Int, cx: Int, cy: Int, color: Int, start: Int, sweep: Int, thick: Int) {
        if (sweep >= 360) {
            span(y, a, b, color)
            return
        }
        for (x in max(a, x0)..min(b, x1)) {
            work -= 8
            // The true angle, also on an oval. A pixel of a thin arc belongs to it when the half steps to both sides do; a
            // thick one takes its end pixels, so that two halves meet.
            val dx = (x - cx).toDouble()
            val dy = (cy - y).toDouble()
            val rel = Math.toDegrees(atan2(dy, dx)) - start
            val half = if (thick > 1) 0.0 else Math.toDegrees(0.5 * max(abs(dx), abs(dy)) / max(1.0, dx * dx + dy * dy))
            if (rel - Math.floor(rel / 360) * 360 in half..sweep - half + 1e-9) span(y, x, x, color)
        }
    }

    fun fillEllipse(cx: Int, cy: Int, rx: Int, ry: Int, ink: Rip2Ink) {
        if (empty) return
        begin()
        if (rx == 0 && ry == 0) span(cy, cx, cx, ink)
        ellipseRows(cx, cy, rx, ry)
        fillRows(cy + ry, ink)
    }

    fun roundRect(ax: Int, ay: Int, bx: Int, by: Int, rx: Int, ry: Int, thick: Int, color: Int) {
        if (empty) return
        begin()
        val g = thick / 2
        val k = (thick - 1) / 2
        // The outside of the inner ring first, then the band between it and the outer one. Both have the same corners.
        roundRows(ax + k, ay + k, bx - k, by - k, rx, ry, g + k + 1)
        val from = firstRow
        val n = rows
        for (i in 0 until n) {
            val edge = i == 0 || i == n - 1
            innerLeft[i] = if (edge) FAR * 4 else max(left[i], max(left[i - 1], left[i + 1]))
            innerRight[i] = if (edge) -FAR * 4 else min(right[i], min(right[i - 1], right[i + 1]))
        }
        roundRows(ax - g, ay - g, bx + g, by + g, rx, ry, 1)
        for (i in 0 until rows) {
            val y = firstRow + i
            if (work < 0) return
            val l = if (y - from in 0 until n) innerLeft[y - from] else FAR * 4
            val r = if (y - from in 0 until n) innerRight[y - from] else -FAR * 4
            if (l + 1 >= r) {
                span(y, left[i], right[i], color)
            } else {
                span(y, left[i], l, color)
                span(y, r, right[i], color)
            }
        }
    }

    fun fillRoundRect(ax: Int, ay: Int, bx: Int, by: Int, rx: Int, ry: Int, ink: Rip2Ink) {
        if (empty) return
        begin()
        roundRows(ax, ay, bx, by, rx, ry, 1)
        fillRows(by, ink)
    }

    /** Extras: one point per degree of an arc that starts at [start] and is then turned by [turn] degrees. */
    fun turnedArc(p: Rip2Points, cx: Int, cy: Int, rx: Int, ry: Int, start: Int, sweep: Int, turn: Int) {
        val c = cos(Math.toRadians(turn.toDouble()))
        val s = sin(Math.toRadians(turn.toDouble()))
        for (i in 0..if (sweep == 360) 359 else sweep) {
            val angle = Math.toRadians((start + i).toDouble())
            val a = atan2(sin(angle) * max(1, rx), cos(angle) * max(1, ry))
            val x = cos(a) * rx
            val y = sin(a) * ry
            p.add(cx + Math.round(x * c - y * s).toInt(), cy - Math.round(x * s + y * c).toInt())
        }
        work -= 40L * sweep
    }

    /** Points on the arc, for a pie slice. */
    fun arcPoints(p: Rip2Points, cx: Int, cy: Int, rx: Int, ry: Int, start: Int, sweep: Int) {
        val n = (max(rx, ry) / 2).coerceIn(8, 720)
        for (i in 0..n) {
            val angle = Math.toRadians(start + sweep.toDouble() * i / n)
            val a = atan2(sin(angle) * max(1, rx), cos(angle) * max(1, ry))
            p.add(cx + Math.round(cos(a) * rx).toInt(), cy - Math.round(sin(a) * ry).toInt())
        }
    }

    // ---- polygons ----

    private var crossings = IntArray(0)

    /** Every row of the clip that an edge of the polygon crosses. */
    private inline fun edges(p: Rip2Points, use: (Int, Int, Int, Int, Int) -> Unit) {
        for (i in 0 until p.n) {
            val j = if (i + 1 == p.n) 0 else i + 1
            if (p.ys[i] == p.ys[j]) continue
            val a = if (p.ys[i] < p.ys[j]) i else j
            val b = if (a == i) j else i
            for (y in max(p.ys[a], y0)..min(p.ys[b] - 1, y1)) use(y, p.xs[a], p.ys[a], p.xs[b], p.ys[b])
        }
    }

    /** Even-odd fill; a pixel is in when its upper left corner is, as in RIPterm 2.30. */
    fun fillPolygon(p: Rip2Points, ink: Rip2Ink) = fillPolygon(p, ink, false)

    /** A slice of a filled ellipse. */
    fun fillPie(cx: Int, cy: Int, rx: Int, ry: Int, start: Int, sweep: Int, ink: Rip2Ink) {
        if (empty) return
        val p = Rip2Points()
        p.add(cx, cy)
        arcPoints(p, cx, cy, 2 * rx + 2, 2 * ry + 2, start, sweep)
        ellipseRows(cx, cy, rx, ry)
        rows = min(rows, max(0, cy + ry - firstRow + 1))
        fillPolygon(p, ink, true)
    }

    /** With [inRows] only what also lies in the shape of [left] and [right], by the rule of [fillRows]. */
    private fun fillPolygon(p: Rip2Points, ink: Rip2Ink, inRows: Boolean) {
        if (empty || p.n < 3) return
        begin()
        val rowCount = y1 - y0 + 1
        val start = IntArray(rowCount + 1)
        edges(p) { y, _, _, _, _ -> start[y - y0 + 1]++ }
        for (i in 1..rowCount) start[i] += start[i - 1]
        val total = start[rowCount]
        work -= total * 4L
        if (work < 0) return
        if (crossings.size < total) crossings = IntArray(total)
        val fill = start.copyOf()
        edges(p) { y, ax, ay, bx, by ->
            // The first column whose left edge is at or past the line.
            crossings[fill[y - y0]++] = ax - Math.floorDiv((y - ay).toLong() * (ax - bx), (by - ay).toLong()).toInt()
        }
        for (r in 0 until rowCount) {
            crossings.sort(start[r], start[r + 1])
            var i = start[r]
            while (i + 1 < start[r + 1]) {
                val k = y0 + r - firstRow
                if (!inRows) {
                    span(y0 + r, crossings[i], crossings[i + 1] - 1, ink)
                } else if (k in 0 until rows - 1) {
                    span(y0 + r, max(crossings[i], max(left[k], left[k + 1])), min(crossings[i + 1], min(right[k], right[k + 1])) - 1, ink)
                }
                i += 2
            }
        }
        if (total > 200_000) crossings = IntArray(0)
    }

    // ---- flood fill ----

    /** Fills outward from the seed up to pixels of colour [border], inside the clip. */
    fun flood(x: Int, y: Int, border: Int, ink: Rip2Ink) {
        if (x < x0 || x > x1 || y < y0 || y > y1) return
        val saved = mode
        mode = COPY
        begin(always = true)
        val px = s.px
        val b = border.toByte()
        fun open(i: Int) = px[i] != b && seen[i] != turn
        var stack = IntArray(256)
        var n = 0
        stack[n++] = y * s.w + x
        while (n > 0 && work >= 0) {
            val at = stack[--n]
            if (!open(at)) continue
            val row = at / s.w
            val base = row * s.w
            var a = at - base
            var z = a
            while (a > x0 && open(base + a - 1)) a--
            while (z < x1 && open(base + z + 1)) z++
            for (i in base + a..base + z) seen[i] = turn
            work -= 3L * (z - a + 1)
            for (next in intArrayOf(row - 1, row + 1)) {
                if (next < y0 || next > y1) continue
                val nb = next * s.w
                var i = a
                while (i <= z) {
                    if (open(nb + i)) {
                        if (n == stack.size) stack = stack.copyOf(n * 2)
                        stack[n++] = nb + i
                        while (i <= z && open(nb + i)) i++
                    }
                    i++
                }
            }
            span(row, a, z, ink)
        }
        mode = saved
    }

    // ---- images ----

    /** Pastes [w] x [h] pixels at (dx, dy), stretched to [dw] x [dh]. Pixels of colour [clear] are left out. */
    fun image(src: ByteArray, w: Int, h: Int, dx: Int, dy: Int, dw: Int, dh: Int, how: Int, clear: Int = -1) {
        if (w <= 0 || h <= 0 || dw <= 0 || dh <= 0) return
        for (y in max(dy, y0)..min(dy + dh - 1, y1)) {
            val from = ((2L * (y - dy) + 1) * h / (2L * dh)).toInt() * w
            val a = max(dx, x0)
            val b = min(dx + dw - 1, x1)
            work -= max(0, b - a + 1) + 4L
            if (work < 0) return
            val row = y * s.w
            for (x in a..b) {
                val v = src[from + if (dw == w) x - dx else ((2L * (x - dx) + 1) * w / (2L * dw)).toInt()].toInt()
                if (v and 255 == clear) continue
                val i = row + x
                s.px[i] = when (how) {
                    XOR -> s.px[i].toInt() xor v
                    OR -> s.px[i].toInt() or v
                    AND -> s.px[i].toInt() and v
                    NOT -> v.inv()
                    else -> v
                }.toByte()
            }
        }
    }

    /** Inverts an area, as a pressed or selected button shows. */
    fun invert(ax: Int, ay: Int, bx: Int, by: Int) {
        val saved = mode
        mode = XOR
        bar(ax, ay, bx, by, Rip2Ink(255))
        mode = saved
    }

    // ---- text ----

    /** Several shapes that count as one object, such as the letters of a text. */
    fun beginText() = begin()

    fun cell(y: Int, from: Int, to: Int, color: Int) = span(y, from, to, color)

    fun textStroke(ax: Int, ay: Int, bx: Int, by: Int, pen: Rip2Pen) {
        stroke(ax, ay, bx, by, pen)
    }

    companion object {
        const val COPY = 0
        const val XOR = 1
        const val OR = 2
        const val AND = 3
        const val NOT = 4

        /** The largest side of a surface, and the widest pen. */
        const val MAX_SIDE = 1280
        const val MAX_THICK = 128

        /** Coordinates are held inside this before they get here, so sums of them cannot overflow. */
        const val FAR = 16_000
    }
}
