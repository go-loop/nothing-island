package android.text

import android.graphics.Paint
import android.graphics.TextPaint as TP

typealias TextPaint = TP

object TextUtils {
    enum class TruncateAt { END }
    @JvmStatic fun ellipsize(text: CharSequence, paint: TP, avail: Float, where: TruncateAt): CharSequence {
        val s = text.toString()
        if (paint.measureText(s) <= avail) return s
        var n = s.length
        while (n > 0 && paint.measureText(s.substring(0, n) + "\u2026") > avail) n--
        return if (n <= 0) "" else s.substring(0, n) + "\u2026"
    }
}
