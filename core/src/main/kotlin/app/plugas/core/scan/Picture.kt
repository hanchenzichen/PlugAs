// SPDX-License-Identifier: GPL-3.0-only
package app.plugas.core.scan

enum class CodeType { QR, EAN_13, EAN_8, UPC_A, CODE_128 }

data class Scanned(val type: CodeType, val text: String)

/** Finds one code in a grey picture, the way a camera delivers it: one byte per dot, 0 is black. */
object CodeReader {
    fun read(luma: ByteArray, width: Int, height: Int, stride: Int = width): Scanned? {
        require(width > 0 && height > 0 && stride >= width && luma.size >= stride * (height - 1) + width)
        val dots = Dots.from(luma, width, height, stride)
        return QrReader.read(dots) ?: BarReader.read(luma, width, height, stride)
    }
}

/** A picture in pure black and white. */
class Dots(val width: Int, val height: Int, private val black: BooleanArray) {
    fun isBlack(x: Int, y: Int) = black[y * width + x]
    fun inside(x: Int, y: Int) = x in 0 until width && y in 0 until height

    companion object {
        /**
         * Compares every dot with the average around it, so that a shadow across the code does no
         * harm. The averages come from a running sum, which makes the window size cost nothing.
         */
        fun from(luma: ByteArray, width: Int, height: Int, stride: Int = width): Dots {
            val sums = IntArray((width + 1) * (height + 1))
            for (y in 0 until height) {
                var row = 0
                for (x in 0 until width) {
                    row += luma[y * stride + x].toInt() and 0xFF
                    sums[(y + 1) * (width + 1) + x + 1] = sums[y * (width + 1) + x + 1] + row
                }
            }
            val reach = maxOf(4, minOf(width, height) / 12)
            val black = BooleanArray(width * height)
            for (y in 0 until height) {
                val top = maxOf(0, y - reach)
                val bottom = minOf(height, y + reach + 1)
                for (x in 0 until width) {
                    val left = maxOf(0, x - reach)
                    val right = minOf(width, x + reach + 1)
                    val sum = sums[bottom * (width + 1) + right] - sums[top * (width + 1) + right] -
                        sums[bottom * (width + 1) + left] + sums[top * (width + 1) + left]
                    val area = (bottom - top) * (right - left)
                    // A little below the average, so that plain paper stays white.
                    black[y * width + x] = (luma[y * stride + x].toInt() and 0xFF) * 100L * area < sum * 92L
                }
            }
            return Dots(width, height, black)
        }
    }
}
