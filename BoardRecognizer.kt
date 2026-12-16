package com.friends.chessassistant

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.RectF
import java.io.*
import kotlin.math.abs

class Tpl(val sil: FloatArray, val gray: FloatArray, val meanGray: Float)

class Templates(val map: Map<Char, Tpl>, val threshold: Float) {
    fun save(f: File) {
        DataOutputStream(BufferedOutputStream(FileOutputStream(f))).use { o ->
            o.writeFloat(threshold)
            o.writeInt(map.size)
            for ((ch, t) in map) {
                o.writeChar(ch.code)
                o.writeFloat(t.meanGray)
                for (v in t.sil) o.writeFloat(v)
                for (v in t.gray) o.writeFloat(v)
            }
        }
    }

    companion object {
        fun load(f: File): Templates? {
            if (!f.exists()) return null
            return try {
                DataInputStream(BufferedInputStream(FileInputStream(f))).use { i ->
                    val th = i.readFloat()
                    val n = i.readInt()
                    val m = HashMap<Char, Tpl>()
                    for (k in 0 until n) {
                        val ch = i.readChar()
                        val mg = i.readFloat()
                        val s = FloatArray(BoardRecognizer.N2) { i.readFloat() }
                        val g = FloatArray(BoardRecognizer.N2) { i.readFloat() }
                        m[ch] = Tpl(s, g, mg)
                    }
                    Templates(m, th)
                }
            } catch (e: Exception) {
                null
            }
        }
    }
}

class Cell(val sil: BooleanArray, val gray: FloatArray, val coverage: Float, val meanGray: Float)

object BoardRecognizer {
    const val N = 32
    const val N2 = N * N
    private const val EMPTY_COVERAGE = 0.16f
    private const val DIFF_THRESHOLD = 50

    /** Board as displayed on screen: [row from top][col from left]; '.' = empty. */
    fun startLayout(flipped: Boolean): Array<CharArray> {
        val std = arrayOf(
            "rnbqkbnr".toCharArray(),
            "pppppppp".toCharArray(),
            "........".toCharArray(),
            "........".toCharArray(),
            "........".toCharArray(),
            "........".toCharArray(),
            "PPPPPPPP".toCharArray(),
            "RNBQKBNR".toCharArray()
        )
        return Array(8) { r -> CharArray(8) { c -> if (!flipped) std[r][c] else std[7 - r][7 - c] } }
    }

    private fun px(b: Bitmap, x: Float, y: Float): Int =
        b.getPixel(x.toInt().coerceIn(0, b.width - 1), y.toInt().coerceIn(0, b.height - 1))

    private fun avg3(b: Bitmap, x: Float, y: Float): IntArray {
        var r = 0; var g = 0; var bl = 0
        for (dy in -1..1) for (dx in -1..1) {
            val c = px(b, x + dx, y + dy)
            r += Color.red(c); g += Color.green(c); bl += Color.blue(c)
        }
        return intArrayOf(r / 9, g / 9, bl / 9)
    }

    private fun median4(a: IntArray): Int {
        a.sort()
        return (a[1] + a[2]) / 2
    }

    fun analyzeCell(b: Bitmap, rect: RectF, col: Int, row: Int): Cell {
        val cw = rect.width() / 8f
        val ch = rect.height() / 8f
        val x0 = rect.left + col * cw
        val y0 = rect.top + row * ch

        // Background colour of this cell: median of the 4 corners (robust to labels / highlights).
        val fx = floatArrayOf(0.06f, 0.94f, 0.06f, 0.94f)
        val fy = floatArrayOf(0.06f, 0.06f, 0.94f, 0.94f)
        val rs = IntArray(4); val gs = IntArray(4); val bs = IntArray(4)
        for (k in 0..3) {
            val c = avg3(b, x0 + cw * fx[k], y0 + ch * fy[k])
            rs[k] = c[0]; gs[k] = c[1]; bs[k] = c[2]
        }
        val bgR = median4(rs); val bgG = median4(gs); val bgB = median4(bs)

        val mask = BooleanArray(N2)
        val gray = FloatArray(N2)
        for (j in 0 until N) for (i in 0 until N) {
            val c = px(
                b,
                x0 + cw * (0.06f + 0.88f * (i + 0.5f) / N),
                y0 + ch * (0.06f + 0.88f * (j + 0.5f) / N)
            )
            val r = Color.red(c); val g = Color.green(c); val bl = Color.blue(c)
            val d = abs(r - bgR) + abs(g - bgG) + abs(bl - bgB)
            mask[j * N + i] = d > DIFF_THRESHOLD
            gray[j * N + i] = (0.299f * r + 0.587f * g + 0.114f * bl) / 255f
        }

        // Fill holes: everything not reachable from the border through background is part of the piece.
        val outside = BooleanArray(N2)
        val q = IntArray(N2)
        var head = 0
        var tail = 0
        fun seed(idx: Int) {
            if (!mask[idx] && !outside[idx]) {
                outside[idx] = true
                q[tail++] = idx
            }
        }
        for (k in 0 until N) {
            seed(k); seed((N - 1) * N + k); seed(k * N); seed(k * N + N - 1)
        }
        while (head < tail) {
            val p = q[head++]
            val x = p % N
            val y = p / N
            if (x > 0) seed(p - 1)
            if (x < N - 1) seed(p + 1)
            if (y > 0) seed(p - N)
            if (y < N - 1) seed(p + N)
        }
        val sil = BooleanArray(N2) { !outside[it] }
        var count = 0
        var sum = 0f
        for (k in 0 until N2) if (sil[k]) { count++; sum += gray[k] }
        val coverage = count.toFloat() / N2
        val mean = if (count > 0) sum / count else 0f
        return Cell(sil, gray, coverage, mean)
    }

    fun learn(b: Bitmap, rect: RectF, flipped: Boolean): Templates {
        val layout = startLayout(flipped)
        val sumS = HashMap<Char, FloatArray>()
        val sumG = HashMap<Char, FloatArray>()
        val cnt = HashMap<Char, Int>()
        val sumM = HashMap<Char, Float>()
        for (r in 0 until 8) for (c in 0 until 8) {
            val ch = layout[r][c]
            if (ch == '.') continue
            val cell = analyzeCell(b, rect, c, r)
            val s = sumS.getOrPut(ch) { FloatArray(N2) }
            val g = sumG.getOrPut(ch) { FloatArray(N2) }
            for (k in 0 until N2) if (cell.sil[k]) { s[k] += 1f; g[k] += cell.gray[k] }
            cnt[ch] = (cnt[ch] ?: 0) + 1
            sumM[ch] = (sumM[ch] ?: 0f) + cell.meanGray
        }
        val map = HashMap<Char, Tpl>()
        var wSum = 0f; var wN = 0
        var kSum = 0f; var kN = 0
        for ((ch, s) in sumS) {
            val n = cnt[ch]!!
            val g = sumG[ch]!!
            val sil = FloatArray(N2) { s[it] / n }
            val gr = FloatArray(N2) { if (s[it] > 0f) g[it] / s[it] else 0f }
            val mg = sumM[ch]!! / n
            map[ch] = Tpl(sil, gr, mg)
            if (ch.isUpperCase()) { wSum += mg; wN++ } else { kSum += mg; kN++ }
        }
        val threshold = if (wN > 0 && kN > 0) (wSum / wN + kSum / kN) / 2f else 0.5f
        return Templates(map, threshold)
    }

    private fun score(cell: Cell, t: Tpl): Float {
        var xor = 0f
        var g = 0f
        var n = 0
        for (k in 0 until N2) {
            val s = if (cell.sil[k]) 1f else 0f
            xor += abs(s - t.sil[k])
            if (cell.sil[k] && t.sil[k] > 0.5f) {
                val d = cell.gray[k] - t.gray[k]
                g += d * d
                n++
            }
        }
        val grayPart = if (n > 0) g / n else 1f
        return xor / N2 + 0.4f * grayPart
    }

    fun recognize(b: Bitmap, rect: RectF, t: Templates): Array<CharArray> {
        val out = Array(8) { CharArray(8) { '.' } }
        for (r in 0 until 8) for (c in 0 until 8) {
            val cell = analyzeCell(b, rect, c, r)
            if (cell.coverage < EMPTY_COVERAGE) continue
            val white = cell.meanGray > t.threshold
            var best = '.'
            var bestScore = Float.MAX_VALUE
            for ((ch, tp) in t.map) {
                if (ch.isUpperCase() != white) continue
                val s = score(cell, tp)
                if (s < bestScore) { bestScore = s; best = ch }
            }
            out[r][c] = best
        }
        return out
    }

    /** Number of cells that differ from the standard starting position. */
    fun mismatches(board: Array<CharArray>, flipped: Boolean): Int {
        val layout = startLayout(flipped)
        var bad = 0
        for (r in 0 until 8) for (c in 0 until 8) if (board[r][c] != layout[r][c]) bad++
        return bad
    }

    /** Builds a FEN assuming it's the user's turn. Returns null if the position looks invalid. */
    fun toFen(displayed: Array<CharArray>, flipped: Boolean, iPlayWhite: Boolean): String? {
        val std = Array(8) { r -> CharArray(8) { c -> if (!flipped) displayed[r][c] else displayed[7 - r][7 - c] } }
        var wk = 0; var bk = 0
        for (r in 0 until 8) for (c in 0 until 8) {
            if (std[r][c] == 'K') wk++
            if (std[r][c] == 'k') bk++
        }
        if (wk != 1 || bk != 1) return null
        val sb = StringBuilder()
        for (r in 0 until 8) {
            var empty = 0
            for (c in 0 until 8) {
                val ch = std[r][c]
                if (ch == '.') empty++
                else {
                    if (empty > 0) { sb.append(empty); empty = 0 }
                    sb.append(ch)
                }
            }
            if (empty > 0) sb.append(empty)
            if (r < 7) sb.append('/')
        }
        val castle = StringBuilder()
        if (std[7][4] == 'K' && std[7][7] == 'R') castle.append('K')
        if (std[7][4] == 'K' && std[7][0] == 'R') castle.append('Q')
        if (std[0][4] == 'k' && std[0][7] == 'r') castle.append('k')
        if (std[0][4] == 'k' && std[0][0] == 'r') castle.append('q')
        val c = if (castle.isEmpty()) "-" else castle.toString()
        return "$sb ${if (iPlayWhite) "w" else "b"} $c - 0 1"
    }
}
