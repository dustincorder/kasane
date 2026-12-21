package cord.kasane.studio.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** WCAG 2.x relative luminance and contrast ratio, used by tests and by accent derivation. */
object StudioContrast {
    fun luminance(c: Color): Double {
        fun lin(v: Float): Double { val d = v.toDouble(); return if (d <= 0.03928) d / 12.92 else ((d + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }

    fun ratio(a: Color, b: Color): Double {
        val la = luminance(a); val lb = luminance(b)
        val hi = maxOf(la, lb); val lo = minOf(la, lb)
        return (hi + 0.05) / (lo + 0.05)
    }
}
