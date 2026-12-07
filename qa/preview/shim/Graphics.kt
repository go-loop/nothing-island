package android.graphics

import java.awt.AlphaComposite
import java.awt.BasicStroke
import java.awt.Color as AwtColor
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.TexturePaint
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.awt.geom.Arc2D
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage

// A Java2D-backed stand-in for the slice of android.graphics the island's drawing code uses.
// It exists only so the real drawing code can be run on a laptop and looked at. It is not shipped.

class RectF() {
    var left = 0f; var top = 0f; var right = 0f; var bottom = 0f
    constructor(l: Float, t: Float, r: Float, b: Float) : this() { set(l, t, r, b) }
    fun set(l: Float, t: Float, r: Float, b: Float) { left = l; top = t; right = r; bottom = b }
    fun setEmpty() { set(0f, 0f, 0f, 0f) }
    val isEmpty: Boolean get() = left >= right || top >= bottom
    fun width() = right - left
    fun height() = bottom - top
    fun centerX() = (left + right) / 2f
    fun centerY() = (top + bottom) / 2f
    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom
}

class Rect() {
    var left = 0; var top = 0; var right = 0; var bottom = 0
    constructor(l: Int, t: Int, r: Int, b: Int) : this() { set(l, t, r, b) }
    constructor(o: Rect) : this(o.left, o.top, o.right, o.bottom)
    fun set(l: Int, t: Int, r: Int, b: Int) { left = l; top = t; right = r; bottom = b }
    fun offset(dx: Int, dy: Int) { left += dx; right += dx; top += dy; bottom += dy }
}

class Bitmap(val image: BufferedImage) {
    enum class Config { ARGB_8888 }
    val width: Int get() = image.width
    val height: Int get() = image.height
    fun getPixels(p: IntArray, o: Int, stride: Int, x: Int, y: Int, w: Int, h: Int) {
        image.getRGB(x, y, w, h, p, o, stride)
    }
    companion object {
        @JvmStatic fun createBitmap(w: Int, h: Int, c: Config): Bitmap = Bitmap(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB))
    }
}

open class Shader { enum class TileMode { REPEAT, CLAMP, MIRROR } }
class BitmapShader(val bitmap: Bitmap, val tx: Shader.TileMode, val ty: Shader.TileMode) : Shader()

open class ColorFilter
class PorterDuffColorFilter(val color: Int, val mode: PorterDuff.Mode) : ColorFilter()
class PorterDuff { enum class Mode { SRC_IN } }

class Typeface(val family: String, val style: Int) {
    companion object {
        const val NORMAL = 0
        const val BOLD = 1
        @JvmField val MONOSPACE = Typeface("monospace", NORMAL)
        @JvmStatic fun create(family: String, style: Int) = Typeface(family, style)
        @JvmStatic fun create(base: Typeface, style: Int) = Typeface(base.family, style)
    }
}

class Path {
    internal val p = Path2D.Float()
    enum class Direction { CW, CCW }
    fun rewind() { p.reset() }
    fun moveTo(x: Float, y: Float) { p.moveTo(x.toDouble(), y.toDouble()) }
    fun lineTo(x: Float, y: Float) { p.lineTo(x.toDouble(), y.toDouble()) }
    fun quadTo(x1: Float, y1: Float, x2: Float, y2: Float) { p.quadTo(x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble()) }
    fun cubicTo(x1: Float, y1: Float, x2: Float, y2: Float, x3: Float, y3: Float) {
        p.curveTo(x1.toDouble(), y1.toDouble(), x2.toDouble(), y2.toDouble(), x3.toDouble(), y3.toDouble())
    }
    fun close() { p.closePath() }
    fun addRect(l: Float, t: Float, r: Float, b: Float, d: Direction) { p.append(Rectangle2D.Float(l, t, r - l, b - t), false) }
    fun addRoundRect(r: RectF, rx: Float, ry: Float, d: Direction) {
        p.append(RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), false)
    }
}

open class Paint(flags: Int = 0) {
    enum class Style { FILL, STROKE }
    enum class Cap { BUTT, ROUND }
    enum class Join { MITER, ROUND }
    enum class Align { LEFT, CENTER, RIGHT }
    var color: Int = 0xFF000000.toInt()
    var style = Style.FILL
    var strokeWidth = 1f
    var strokeCap = Cap.BUTT
    var strokeJoin = Join.MITER
    var textSize = 12f
    var typeface: Typeface? = null
    var textAlign = Align.LEFT
    var letterSpacing = 0f
    var fontFeatureSettings: String? = null
    var shader: Shader? = null
    var colorFilter: ColorFilter? = null
    var alpha: Int
        get() = (color ushr 24) and 0xFF
        set(v) { color = (color and 0x00FFFFFF) or ((v.coerceIn(0, 255)) shl 24) }
    fun ascent(): Float = -fm().ascent.toFloat()
    fun descent(): Float = fm().descent.toFloat()
    private fun fm() = FontMap.metrics(font())
    internal fun font(): Font = FontMap.font(typeface, textSize, letterSpacing)
    fun measureText(s: String): Float = FontMap.width(s, font())
    fun measureText(s: CharSequence, start: Int, end: Int): Float = FontMap.width(s.subSequence(start, end).toString(), font())
    companion object {
        const val ANTI_ALIAS_FLAG = 1
        const val FILTER_BITMAP_FLAG = 2
    }
}

class TextPaint(flags: Int = 0) : Paint(flags)

internal object FontMap {
    private val families: Set<String> = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet()
    private fun pick(vararg names: String): String = names.firstOrNull { it in families } ?: Font.SANS_SERIF
    // Closest installed equivalents of Android's system faces.
    val sans = pick("Inter", "Roboto", "DejaVu Sans")
    val sansMedium = pick("Inter Medium", "Roboto Medium", sans)
    val mono = pick(System.getProperty("preview.mono") ?: "", "Space Mono", "JetBrains Mono", "Roboto Mono", "DejaVu Sans Mono", Font.MONOSPACED)
    private val cache = HashMap<String, Font>()
    fun font(tf: Typeface?, size: Float, spacing: Float): Font {
        val family = when {
            tf == null -> sans
            tf.family == "monospace" -> mono
            tf.family == "sans-serif-medium" -> sansMedium
            else -> sans
        }
        val style = if (tf != null && tf.style == Typeface.BOLD) Font.BOLD else Font.PLAIN
        val key = "$family/$style/$size/$spacing"
        return cache.getOrPut(key) {
            Font(family, style, 1).deriveFont(mapOf(TextAttribute.SIZE to size, TextAttribute.TRACKING to spacing))
        }
    }
    private val frc = java.awt.font.FontRenderContext(null, true, true)
    fun metrics(f: Font): java.awt.FontMetrics {
        val g = BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics()
        return g.getFontMetrics(f)
    }
    fun width(s: String, f: Font): Float = if (s.isEmpty()) 0f else TextLayout(s, f, frc).advance
    fun layout(s: String, f: Font): TextLayout = TextLayout(s, f, frc)
}

class Canvas(private val bitmap: Bitmap) {
    private var g: Graphics2D = newGraphics(bitmap.image)
    private class Frame(val t: AffineTransform, val clip: Shape?, val layer: BufferedImage?, val parent: Graphics2D?, val alpha: Float)
    private val stack = ArrayList<Frame>()

    private fun newGraphics(img: BufferedImage): Graphics2D = img.createGraphics().also {
        it.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        it.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        it.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        it.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        it.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
    }

    fun save(): Int { stack.add(Frame(g.transform, g.clip, null, null, 1f)); return stack.size }
    @Suppress("UNUSED_PARAMETER")
    fun saveLayerAlpha(bounds: RectF, alpha: Int): Int {
        val img = BufferedImage(bitmap.width, bitmap.height, BufferedImage.TYPE_INT_ARGB)
        val ng = newGraphics(img)
        ng.transform = g.transform
        ng.clip = g.clip
        stack.add(Frame(g.transform, g.clip, img, g, alpha / 255f))
        g = ng
        return stack.size
    }
    fun restore() {
        val f = stack.removeAt(stack.size - 1)
        if (f.layer != null && f.parent != null) {
            g.dispose()
            g = f.parent
            val keep = g.transform
            g.transform = AffineTransform()
            val oldClip = g.clip
            g.clip = null
            g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, f.alpha.coerceIn(0f, 1f))
            g.drawImage(f.layer, 0, 0, null)
            g.composite = AlphaComposite.SrcOver
            g.clip = oldClip
            g.transform = keep
        }
        g.transform = f.t
        g.clip = f.clip
    }
    fun restoreToCount(count: Int) { while (stack.size >= count && stack.isNotEmpty()) restore() }
    fun translate(dx: Float, dy: Float) { g.translate(dx.toDouble(), dy.toDouble()) }
    fun scale(sx: Float, sy: Float) { g.scale(sx.toDouble(), sy.toDouble()) }
    fun scale(sx: Float, sy: Float, px: Float, py: Float) { translate(px, py); scale(sx, sy); translate(-px, -py) }
    fun clipPath(path: Path): Boolean { g.clip(path.p); return true }
    fun clipRect(l: Float, t: Float, r: Float, b: Float): Boolean { g.clip(Rectangle2D.Float(l, t, r - l, b - t)); return true }

    private fun paintShape(s: Shape, paint: Paint) {
        if (paint.style == Paint.Style.FILL) {
            val sh = paint.shader
            if (sh is BitmapShader) {
                val img = sh.bitmap.image
                g.paint = TexturePaint(img, Rectangle2D.Float(0f, 0f, img.width.toFloat(), img.height.toFloat()))
            } else g.paint = awt(paint.color)
            g.fill(s)
        } else {
            g.paint = awt(paint.color)
            g.stroke = BasicStroke(
                paint.strokeWidth,
                if (paint.strokeCap == Paint.Cap.ROUND) BasicStroke.CAP_ROUND else BasicStroke.CAP_BUTT,
                if (paint.strokeJoin == Paint.Join.ROUND) BasicStroke.JOIN_ROUND else BasicStroke.JOIN_MITER
            )
            g.draw(s)
        }
    }
    private fun awt(c: Int) = AwtColor((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF, (c ushr 24) and 0xFF)

    fun drawPath(path: Path, paint: Paint) = paintShape(path.p, paint)
    fun drawCircle(cx: Float, cy: Float, r: Float, paint: Paint) = paintShape(Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2), paint)
    fun drawRect(l: Float, t: Float, r: Float, b: Float, paint: Paint) = paintShape(Rectangle2D.Float(l, t, r - l, b - t), paint)
    fun drawRoundRect(r: RectF, rx: Float, ry: Float, paint: Paint) = paintShape(RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), paint)
    fun drawRoundRect(l: Float, t: Float, r: Float, b: Float, rx: Float, ry: Float, paint: Paint) =
        paintShape(RoundRectangle2D.Float(l, t, r - l, b - t, rx * 2, ry * 2), paint)
    fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint) {
        val p = Paint().also { it.color = paint.color; it.style = Paint.Style.STROKE; it.strokeWidth = paint.strokeWidth; it.strokeCap = paint.strokeCap }
        paintShape(Line2D.Float(x1, y1, x2, y2), p)
    }
    fun drawArc(r: RectF, start: Float, sweep: Float, useCenter: Boolean, paint: Paint) {
        // Android measures angles clockwise from 3 o'clock; Java2D counter-clockwise.
        paintShape(Arc2D.Float(r.left, r.top, r.width(), r.height(), -start, -sweep, if (useCenter) Arc2D.PIE else Arc2D.OPEN), paint)
    }
    fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) = drawText(text.subSequence(start, end).toString(), x, y, paint)
    fun drawText(text: String, x: Float, y: Float, paint: Paint) {
        if (text.isEmpty()) return
        val layout = FontMap.layout(text, paint.font())
        val w = layout.advance
        val ox = when (paint.textAlign) { Paint.Align.LEFT -> x; Paint.Align.CENTER -> x - w / 2f; Paint.Align.RIGHT -> x - w }
        g.paint = awt(paint.color)
        layout.draw(g, ox, y)
    }
    fun drawBitmap(bmp: Bitmap, src: Rect?, dst: RectF, paint: Paint?) {
        var img = bmp.image
        val cf = paint?.colorFilter
        if (cf is PorterDuffColorFilter) {
            val t = BufferedImage(img.width, img.height, BufferedImage.TYPE_INT_ARGB)
            for (yy in 0 until img.height) for (xx in 0 until img.width) {
                val a = (img.getRGB(xx, yy) ushr 24) and 0xFF
                t.setRGB(xx, yy, (a shl 24) or (cf.color and 0xFFFFFF))
            }
            img = t
        }
        g.drawImage(img, dst.left.toInt(), dst.top.toInt(), dst.width().toInt(), dst.height().toInt(), null)
    }
}
