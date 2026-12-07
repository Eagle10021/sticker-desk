package io.github.eagle10021.stickerlauncher.capsule

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/** Draws a Code 128 barcode, the kind most loyalty and library cards use. */
object Code128 {
    private val patterns = ("212222 222122 222221 121223 121322 131222 122213 122312 132212 221213 221312 231212 112232 122132 122231 113222 " +
        "123122 123221 223211 221132 221231 213212 223112 312131 311222 321122 321221 312212 322112 322211 212123 212321 232121 111323 " +
        "131123 131321 112313 132113 132311 211313 231113 231311 112133 112331 132131 113123 113321 133121 313121 211331 231131 213113 " +
        "213311 213131 311123 311321 331121 312113 312311 332111 314111 221411 431111 111224 111422 121124 121421 141122 141221 112214 " +
        "112412 122114 122411 142112 142211 241211 221114 413111 241112 134111 111242 121142 121241 114212 124112 124211 411212 421112 " +
        "421211 212141 214121 412121 111143 111341 131141 114113 114311 411113 411311 113141 114131 311141 411131 211412 211214 211232 " +
        "2331112").split(' ')

    fun accepts(text: String) = text.isNotEmpty() && text.length <= 40 && text.all { it.code in 32..126 }

    /** Black bars on white with the quiet margins a scanner needs, or null for text it cannot hold. */
    fun bitmap(text: String, width: Int, height: Int): Bitmap? {
        if (!accepts(text)) return null
        // An even run of digits packs two to a symbol.
        val digits = text.length >= 4 && text.length % 2 == 0 && text.all { it.isDigit() }
        val start = if (digits) 105 else 104
        val values = if (digits) text.chunked(2).map { it.toInt() } else text.map { it.code - 32 }
        val check = (start + values.withIndex().sumOf { (i, v) -> (i + 1) * v }) % 103
        val bars = (listOf(start) + values + check + 106).joinToString("") { patterns[it] }
        val modules = bars.sumOf { it - '0' } + 20
        val unit = (width / modules).coerceAtLeast(1)
        val picture = Bitmap.createBitmap(maxOf(width, modules * unit), height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply { color = Color.BLACK }
        var x = (picture.width - (modules - 20) * unit) / 2
        bars.forEachIndexed { index, digit ->
            val wide = (digit - '0') * unit
            if (index % 2 == 0) canvas.drawRect(x.toFloat(), 0f, (x + wide).toFloat(), height.toFloat(), paint)
            x += wide
        }
        return picture
    }
}
