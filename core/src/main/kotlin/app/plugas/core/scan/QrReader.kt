// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.scan

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Finds a QR code in a picture, at any angle and seen at a slant, and reads it. */
internal object QrReader {
    private class Point(val x: Double, val y: Double)

    /** The middle of one of the three large squares, seen [hits] times. */
    private class Corner(var x: Double, var y: Double, var module: Double, var hits: Int)

    private const val MAX_CORNERS = 14
    private const val MAX_TRIES = 12

    fun read(dots: Dots): Scanned? {
        val corners = findCorners(dots)
        var tries = 0
        for ((a, b, c) in triples(corners)) {
            if (tries++ >= MAX_TRIES) break
            readBetween(dots, a, b, c)?.let { return Scanned(CodeType.QR, it) }
        }
        return null
    }

    /** Squares show as dark-light-dark-light-dark in the widths 1:1:3:1:1, along a line at any angle. */
    private fun findCorners(dots: Dots): List<Corner> {
        val found = ArrayList<Corner>()
        val runs = IntArray(5)
        for (y in 0 until dots.height) {
            runs.fill(0)
            var state = 0
            for (x in 0..dots.width) {
                val black = x < dots.width && dots.isBlack(x, y)
                if (black == (state % 2 == 0)) {
                    if (x < dots.width) runs[state]++
                    if (x < dots.width || state != 4) continue
                }
                if (state == 0 && runs[0] == 0) continue
                if (state < 4) {
                    state++
                    if (x < dots.width) runs[state] = 1
                    continue
                }
                if (isCorner(runs)) {
                    val middle = x - runs[4] - runs[3] - runs[2] / 2.0
                    confirm(dots, middle, y + 0.5, runs.sum(), found)
                }
                runs[0] = runs[2]
                runs[1] = runs[3]
                runs[2] = runs[4]
                runs[3] = 1
                runs[4] = 0
                state = 3
            }
        }
        return found.sortedByDescending { it.hits }.take(MAX_CORNERS).onEach { settle(dots, it) }
    }

    /**
     * Lines only cross the inner square roughly in the middle. Its centre of mass is exact at any
     * angle, and its area gives the size of a module.
     */
    private fun settle(dots: Dots, c: Corner) {
        val reach = (c.module * 3.5 + 2).toInt()
        val left = c.x.toInt() - reach
        val top = c.y.toInt() - reach
        val side = reach * 2 + 1
        val seen = BooleanArray(side * side)
        val waiting = IntArray(side * side)
        var end = 0
        fun visit(x: Int, y: Int): Boolean {
            // Touching the edge of the window means that the square runs into something else.
            if (x < 0 || y < 0 || x >= side || y >= side) return false
            if (seen[y * side + x] || !dots.inside(left + x, top + y) || !dots.isBlack(left + x, top + y)) return true
            seen[y * side + x] = true
            waiting[end++] = y * side + x
            return true
        }
        visit(reach, reach)
        var at = 0
        var sumX = 0L
        var sumY = 0L
        while (at < end) {
            val x = waiting[at] % side
            val y = waiting[at++] / side
            sumX += x
            sumY += y
            if (!visit(x + 1, y) || !visit(x - 1, y) || !visit(x, y + 1) || !visit(x, y - 1)) return
        }
        val module = sqrt(end.toDouble()) / 3
        if (module < c.module * 0.5 || module > c.module * 1.3) return
        c.x = left + 0.5 + sumX.toDouble() / end
        c.y = top + 0.5 + sumY.toDouble() / end
        c.module = module
    }

    private fun isCorner(r: IntArray): Boolean {
        val total = r.sum()
        if (total < 7 || r.any { it == 0 }) return false
        val m = total / 7.0
        val slack = m * 0.6 + 0.4
        return abs(r[0] - m) < slack && abs(r[1] - m) < slack && abs(r[2] - 3 * m) < 2.2 * slack &&
            abs(r[3] - m) < slack && abs(r[4] - m) < slack
    }

    /** The same pattern has to show from top to bottom, and then once more from left to right. */
    private fun confirm(dots: Dots, x: Double, y: Double, width: Int, found: MutableList<Corner>) {
        val up = across(dots, x, y, 0, 1, width) ?: return
        val side = across(dots, x, up.first, 1, 0, width) ?: return
        val module = (up.second + side.second) / 14.0
        val cx = side.first
        val cy = up.first
        for (c in found) {
            if (abs(c.x - cx) < 2 * c.module + 1 && abs(c.y - cy) < 2 * c.module + 1) {
                c.x = (c.x * c.hits + cx) / (c.hits + 1)
                c.y = (c.y * c.hits + cy) / (c.hits + 1)
                c.module = (c.module * c.hits + module) / (c.hits + 1)
                c.hits++
                return
            }
        }
        found.add(Corner(cx, cy, module, 1))
    }

    /** Middle and total length of the pattern through a point, upright or level. */
    private fun across(dots: Dots, x: Double, y: Double, dx: Int, dy: Int, expected: Int): Pair<Double, Int>? {
        val sx = x.toInt()
        val sy = y.toInt()
        if (!dots.inside(sx, sy) || !dots.isBlack(sx, sy)) return null
        val runs = IntArray(5)
        fun walk(sign: Int): Int {
            var i = if (sign > 0) 0 else 1
            var state = 2
            while (true) {
                val px = sx + dx * i * sign
                val py = sy + dy * i * sign
                val black = dots.inside(px, py) && dots.isBlack(px, py)
                if (black != (state % 2 == 0)) {
                    if (state == 0 || state == 4) return i
                    state += sign
                }
                if (!dots.inside(px, py)) return i
                runs[state]++
                if (runs[state] > expected) return i
                i++
            }
        }
        val after = walk(1)
        walk(-1)
        val total = runs.sum()
        if (!isCorner(runs) || total > expected * 2 || total * 2 < expected) return null
        val base = (if (dx != 0) sx else sy) + after
        return base - runs[4] - runs[3] - runs[2] / 2.0 to total
    }

    /** Sets of three squares in the order top left, top right, bottom left; the likeliest first. */
    private fun triples(corners: List<Corner>): List<Triple<Corner, Corner, Corner>> {
        val scored = ArrayList<Pair<Double, Triple<Corner, Corner, Corner>>>()
        for (i in corners.indices) for (j in i + 1 until corners.size) for (k in j + 1 until corners.size) {
            val three = listOf(corners[i], corners[j], corners[k])
            val modules = three.map { it.module }
            val uneven = modules.maxOrNull()!! / modules.minOrNull()!!
            if (uneven > 1.9) continue
            // The top left one lies opposite the longest side.
            val a = three.maxByOrNull { p -> three.filter { it !== p }.let { distance(it[0], it[1]) } }!!
            val rest = three.filter { it !== a }
            val turn = (rest[0].x - a.x) * (rest[1].y - a.y) - (rest[0].y - a.y) * (rest[1].x - a.x)
            val (b, c) = if (turn > 0) rest else rest.reversed()
            val ab = distance(a, b)
            val ac = distance(a, c)
            val square = distance(b, c) / hypot(ab, ac)
            if (minOf(ab, ac) < 10 * modules.average() || abs(square - 1) > 0.35 || maxOf(ab, ac) > 2 * minOf(ab, ac)) continue
            val score = abs(square - 1) + abs(ab / ac - 1) * 0.5 + (uneven - 1) * 0.5 - minOf(three.minOf { it.hits }, 6) * 0.05
            scored.add(score to Triple(a, b, c))
        }
        return scored.sortedBy { it.first }.map { it.second }
    }

    private fun distance(p: Corner, q: Corner) = hypot(p.x - q.x, p.y - q.y)

    private fun readBetween(dots: Dots, a: Corner, b: Corner, c: Corner): String? {
        val across = (reach(dots, a, b) + reach(dots, b, a)) / 2
        val down = (reach(dots, a, c) + reach(dots, c, a)) / 2
        if (across <= 0 || down <= 0) return null
        val guess = (distance(a, b) / across + distance(a, c) / down) / 2 + 7
        val nearest = ((guess - 17) / 4).roundToInt()
        // A slanted view makes the size uncertain, the more so the larger the code is.
        val spread = if (nearest < 7) 1 else if (nearest < 20) 2 else 3
        val versions = (nearest - spread..nearest + spread).filter { it in 1..40 }.sortedBy { abs(it * 4 + 17 - guess) }
        for (version in versions) {
            val size = version * 4 + 17
            for (fourth in fourthPoints(dots, a, b, c, size)) {
                val map = Slant.of(
                    doubleArrayOf(3.5, size - 3.5, 3.5, fourth.first), doubleArrayOf(3.5, 3.5, size - 3.5, fourth.first),
                    doubleArrayOf(a.x, b.x, c.x, fourth.second.x), doubleArrayOf(a.y, b.y, c.y, fourth.second.y),
                ) ?: continue
                val modules = sample(dots, map, size) ?: continue
                QrData.decode(size) { x, y -> modules[y * size + x] }?.let { return it }
                // Some codes are printed on glass or shown by a mirroring camera.
                QrData.decode(size) { x, y -> modules[x * size + y] }?.let { return it }
            }
        }
        return null
    }

    /** The width of a module along the line from one square to another: half a square is 3.5 modules. */
    private fun reach(dots: Dots, from: Corner, to: Corner): Double {
        val length = distance(from, to)
        val ux = (to.x - from.x) / length
        val uy = (to.y - from.y) / length
        var sum = 0.0
        for (sign in intArrayOf(1, -1)) {
            var state = 0
            var at = 0.0
            while (state < 3) {
                at += 0.25
                if (at > from.module * 8 + 4) return from.module
                val x = (from.x + ux * at * sign).toInt()
                val y = (from.y + uy * at * sign).toInt()
                val black = dots.inside(x, y) && dots.isBlack(x, y)
                if (black != (state % 2 == 0)) state++
            }
            sum += at
        }
        return sum / 7
    }

    /**
     * The fourth corner has no large square. Where it is can be told from the other three: squares
     * look smaller the further away they are. Larger codes also have a small square near it.
     */
    private fun fourthPoints(dots: Dots, a: Corner, b: Corner, c: Corner, size: Int): List<Pair<Double, Point>> {
        // Size falls with the distance to the power of 1.5, taken over both directions.
        val wa = a.module.pow(-2 / 3.0)
        val wb = b.module.pow(-2 / 3.0)
        val wc = c.module.pow(-2 / 3.0)
        val wd = wb + wc - wa
        val flat = Point(b.x + c.x - a.x, b.y + c.y - a.y)
        val far = if (wd < wa * 0.4) flat else
            Point((wb * b.x + wc * c.x - wa * a.x) / wd, (wb * b.y + wc * c.y - wa * a.y) / wd)
        val out = ArrayList<Pair<Double, Point>>()
        if (size > 21) for (start in listOf(far, flat)) {
            smallSquare(dots, a, b, c, start, size)?.let { out.add(size - 6.5 to it) }
        }
        out.add(size - 3.5 to far)
        out.add(size - 3.5 to flat)
        return out
    }

    private fun smallSquare(dots: Dots, a: Corner, b: Corner, c: Corner, d: Point, size: Int): Point? {
        val far = size - 3.5
        val map = Slant.of(
            doubleArrayOf(3.5, far, 3.5, far), doubleArrayOf(3.5, 3.5, far, far),
            doubleArrayOf(a.x, b.x, c.x, d.x), doubleArrayOf(a.y, b.y, c.y, d.y),
        ) ?: return null
        val at = size - 6.5
        val ex = map.x(at, at)
        val ey = map.y(at, at)
        val ux = map.x(at + 1, at) - ex
        val uy = map.y(at + 1, at) - ey
        val vx = map.x(at, at + 1) - ex
        val vy = map.y(at, at + 1) - ey
        val module = (hypot(ux, uy) + hypot(vx, vy)) / 2
        val window = maxOf(4.0, size / 7.0) * module
        if (window > dots.width + dots.height) return null
        val stride = maxOf(0.5, module / 4)
        var best = 0.0
        val top = ArrayList<Point>()
        var dy = -window
        while (dy <= window) {
            var dx = -window
            while (dx <= window) {
                val x = ex + dx
                val y = ey + dy
                val score = small(dots, x, y, ux, uy, vx, vy) - hypot(dx, dy) / window * 1.5
                if (score > best + 0.75) {
                    best = score
                    top.clear()
                }
                if (score > best - 0.75) top.add(Point(x, y))
                dx += stride
            }
            dy += stride
        }
        if (best < 19) return null
        // The middle of all equally good spots around the first one.
        val near = top.filter { hypot(it.x - top[0].x, it.y - top[0].y) < module * 1.5 }
        return Point(near.sumOf { it.x } / near.size, near.sumOf { it.y } / near.size)
    }

    /** How many of the 25 modules of a small square are right if its middle is here. */
    private fun small(dots: Dots, x: Double, y: Double, ux: Double, uy: Double, vx: Double, vy: Double): Int {
        var right = 0
        for (j in -2..2) for (i in -2..2) {
            val px = (x + ux * i + vx * j).toInt()
            val py = (y + uy * i + vy * j).toInt()
            if (!dots.inside(px, py)) return 0
            if (dots.isBlack(px, py) == (maxOf(abs(i), abs(j)) != 1)) right++
        }
        return right
    }

    private fun sample(dots: Dots, map: Slant, size: Int): BooleanArray? {
        val out = BooleanArray(size * size)
        val offsets = doubleArrayOf(0.0, 0.0, -0.22, 0.0, 0.22, 0.0, 0.0, -0.22, 0.0, 0.22)
        for (y in 0 until size) for (x in 0 until size) {
            var votes = 0
            for (i in offsets.indices step 2) {
                val mx = x + 0.5 + offsets[i]
                val my = y + 0.5 + offsets[i + 1]
                val px = map.x(mx, my).toInt()
                val py = map.y(mx, my).toInt()
                if (!dots.inside(px, py)) {
                    // Part of the code lies outside the picture; the repair bytes may still save it.
                    if (i == 0 && (px < -size || py < -size || px > dots.width + size || py > dots.height + size)) return null
                    continue
                }
                if (dots.isBlack(px, py)) votes++
            }
            out[y * size + x] = votes >= 3
        }
        return out
    }

    /** Maps the flat code to the slanted picture of it, from four pairs of points. */
    private class Slant(private val k: DoubleArray) {
        private fun depth(x: Double, y: Double) = k[6] * x + k[7] * y + 1
        fun x(x: Double, y: Double) = (k[0] * x + k[1] * y + k[2]) / depth(x, y)
        fun y(x: Double, y: Double) = (k[3] * x + k[4] * y + k[5]) / depth(x, y)

        companion object {
            fun of(fx: DoubleArray, fy: DoubleArray, tx: DoubleArray, ty: DoubleArray): Slant? {
                val m = Array(8) { DoubleArray(9) }
                for (i in 0 until 4) {
                    m[i * 2] = doubleArrayOf(fx[i], fy[i], 1.0, 0.0, 0.0, 0.0, -fx[i] * tx[i], -fy[i] * tx[i], tx[i])
                    m[i * 2 + 1] = doubleArrayOf(0.0, 0.0, 0.0, fx[i], fy[i], 1.0, -fx[i] * ty[i], -fy[i] * ty[i], ty[i])
                }
                for (col in 0 until 8) {
                    val pivot = (col until 8).maxByOrNull { abs(m[it][col]) }!!
                    if (abs(m[pivot][col]) < 1e-9) return null
                    val swap = m[col]
                    m[col] = m[pivot]
                    m[pivot] = swap
                    for (row in 0 until 8) {
                        if (row == col) continue
                        val f = m[row][col] / m[col][col]
                        for (i in col until 9) m[row][i] -= f * m[col][i]
                    }
                }
                return Slant(DoubleArray(8) { m[it][8] / m[it][it] })
            }
        }
    }
}
