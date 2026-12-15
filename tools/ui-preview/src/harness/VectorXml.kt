package harness

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Android vector drawable из XML прямо на стенде: path (pathData, fillColor/strokeColor,
 * градиенты aapt:attr, fillType, strokeWidth, strokeLineCap). Хватает, чтобы посмотреть значок
 * приложения, ярлыка и уведомления без сборки APK.
 */
class VectorXml(val width: Float, val height: Float, val paths: List<VPath>) {
    class VPath(val path: Path, val fill: ((Float) -> Brush)?, val stroke: Brush?, val strokeWidth: Float, val round: Boolean)

    companion object {
        private fun color(s: String?): Color? {
            if (s == null || !s.startsWith("#")) return null
            val hex = s.removePrefix("#")
            val argb = when (hex.length) {
                6 -> "FF$hex"
                8 -> hex
                else -> return null
            }.toLong(16)
            return Color(argb.toInt())
        }

        fun load(file: File): VectorXml {
            val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }.newDocumentBuilder().parse(file)
            val root = doc.documentElement
            val w = root.getAttribute("android:viewportWidth").toFloat()
            val h = root.getAttribute("android:viewportHeight").toFloat()
            val nodes = root.getElementsByTagName("path")
            val out = ArrayList<VPath>()
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as Element
                val path = PathParser().parsePathString(e.getAttribute("android:pathData")).toPath()
                if (e.getAttribute("android:fillType") == "evenOdd") path.fillType = PathFillType.EvenOdd
                var fill: ((Float) -> Brush)? = color(e.getAttribute("android:fillColor").ifEmpty { null })?.let { c -> { _: Float -> SolidColor(c) } }
                val gradients = e.getElementsByTagName("gradient")
                if (gradients.length > 0) {
                    val g = gradients.item(0) as Element
                    val a = color(g.getAttribute("android:startColor"))!!
                    val b = color(g.getAttribute("android:endColor"))!!
                    fun f(name: String) = g.getAttribute(name).toFloatOrNull() ?: 0f
                    val radial = g.getAttribute("android:type") == "radial"
                    val c = Offset(f("android:centerX"), f("android:centerY"))
                    val r = f("android:gradientRadius")
                    val p0 = Offset(f("android:startX"), f("android:startY"))
                    val p1 = Offset(f("android:endX"), f("android:endY"))
                    val brush: (Float) -> Brush = if (radial) {
                        { s -> Brush.radialGradient(listOf(a, b), Offset(c.x * s, c.y * s), r * s) }
                    } else {
                        { s -> Brush.linearGradient(listOf(a, b), Offset(p0.x * s, p0.y * s), Offset(p1.x * s, p1.y * s)) }
                    }
                    fill = brush
                }
                val stroke = color(e.getAttribute("android:strokeColor").ifEmpty { null })?.let { SolidColor(it) }
                out += VPath(path, fill, stroke, e.getAttribute("android:strokeWidth").toFloatOrNull() ?: 0f, e.getAttribute("android:strokeLineCap") == "round")
            }
            return VectorXml(w, h, out)
        }
    }
}

/** Рисует [file] на всю площадь; [tint] — как система красит монохромные значки. */
@Composable
fun VectorXmlImage(file: File, modifier: Modifier, tint: Color? = null) {
    val v = remember(file) { VectorXml.load(file) }
    Canvas(modifier) {
        val s = size.width / v.width
        val filter = tint?.let { ColorFilter.tint(it) }
        scale(s, s, pivot = Offset.Zero) {
            for (p in v.paths) {
                p.fill?.let { drawPath(p.path, if (tint != null) SolidColor(tint) else it(1f), colorFilter = null) }
                p.stroke?.let { drawPath(p.path, if (tint != null) SolidColor(tint) else it, style = Stroke(p.strokeWidth, cap = if (p.round) StrokeCap.Round else StrokeCap.Butt)) }
            }
        }
        if (filter == null) Unit
    }
}
