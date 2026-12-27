package harness

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.glass
import java.io.File

/** В документацию попадают только выбранные сцены с демонстрационными данными. */
fun renderReadme(scenarios: Map<String, Scenario>) {
    val destination = File(System.getProperty("project", "."), "docs/images").apply { mkdirs() }
    val names = listOf(
        "cover", "cover-light", "split", "grid-light", "analytics", "tv",
        "access-tv", "search", "editor-light", "editor-html", "editor-structure", "editor-replace-light",
        "sheet-ops", "review", "review-files-light", "duplicates",
        "favorites", "favorites-grid-light",
    )
    for (name in names) {
        val original = scenarios.getValue(name.removeSuffix("-light"))
        val scene = Scenario(original.w, original.h, minOf(original.density, 1.5f), original.fontScale, original.content)
        render(File(destination, "$name.png"), scene, light = name.endsWith("-light"))
        println("docs/images/$name.png")
    }
}

/** Обложка README использует палитру, векторные значки и исходный логотип приложения. */
@Composable
fun RepositoryCover() {
    val palette = GlassColors.palette
    Canvas(Modifier.fillMaxSize()) {
        val center = Offset(1060.dp.toPx(), size.height / 2)
        if (palette.isDark) drawRect(
            Brush.linearGradient(
                listOf(palette.inkDeep.copy(alpha = .72f), Color.Transparent),
                Offset(0f, size.height), Offset(size.width * .53f, 0f),
            ),
        )
        drawRect(Brush.radialGradient(listOf(palette.folderBottom.copy(alpha = .36f), palette.folderBottom.copy(alpha = 0f)), center, 460.dp.toPx()))
        for (radius in listOf(210, 282, 360)) {
            drawCircle(palette.edgeHi.copy(alpha = if (palette.isDark) .16f else .7f), radius.dp.toPx(), center, style = Stroke(1.6.dp.toPx()))
        }
        rotate(-18f, center) {
            val span = Size(754.dp.toPx(), 308.dp.toPx())
            drawOval(
                palette.aqua.copy(alpha = .42f),
                Offset(center.x - span.width / 2, center.y - span.height / 2), span,
                style = Stroke(2.dp.toPx()),
            )
        }
        for ((radius, angle) in listOf(210 to -110f, 282 to 181f, 360 to -13f)) {
            rotate(angle, center) {
                val point = Offset(center.x + radius.dp.toPx(), center.y)
                drawCircle(palette.aqua.copy(alpha = .16f), 14.dp.toPx(), point)
                drawCircle(palette.aqua, 6.dp.toPx(), point)
            }
        }
    }
    Column(Modifier.offset(x = 95.dp, y = 119.dp)) {
        Text(
            buildAnnotatedString {
                append("Glass ")
                withStyle(SpanStyle(color = palette.aqua)) { append("FM") }
            },
            fontSize = 152.sp, fontWeight = FontWeight.Bold, color = palette.textHigh,
            letterSpacing = (-7).sp, lineHeight = 176.sp,
        )
        Text(
            buildAnnotatedString {
                append("Android")
                withStyle(SpanStyle(color = palette.aqua)) { append("   ·   ") }
                append("Android TV")
            },
            Modifier.offset(x = 9.dp, y = 13.dp), color = palette.textHigh, fontSize = 44.sp,
            fontWeight = FontWeight.Medium, letterSpacing = .4.sp,
        )
    }
    val folder = File(System.getProperty("project", "."), "app/src/main/res/drawable/ic_launcher_foreground.xml")
    Box(Modifier.offset(860.dp, 50.dp).size(400.dp), contentAlignment = Alignment.Center) {
        VectorXmlImage(folder, Modifier.requiredSize(730.dp).rotate(-6f))
    }
    CoverIcon(GlassIcons.Image, 760, 86, -12f)
    CoverIcon(GlassIcons.Music, 1270, 58, 12f)
    CoverIcon(GlassIcons.Archive, 780, 353, 8f)
    CoverIcon(GlassIcons.Document, 1254, 337, -10f)
}

@Composable
private fun CoverIcon(icon: ImageVector, x: Int, y: Int, tilt: Float) {
    Box(
        Modifier.offset(x.dp, y.dp).size(92.dp).rotate(tilt)
            .glass(RoundedCornerShape(28.dp), fill = .16f, border = .65f, scrim = .18f, glow = true),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(53.dp), tint = GlassColors.TextHigh)
    }
}
