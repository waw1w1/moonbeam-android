package com.limelight.ui.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.limelight.ui.theme.Palette

/** Line icons from the prototype: 24-unit grid, 1.8 stroke, round caps. */
enum class Icon { Search, Sliders, ChevronDown, ChevronRight, ChevronLeft, Check, Plus, Power, More, Close }

@Composable
fun LineIcon(icon: Icon, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Palette.Ink) {
    Canvas(modifier.size(size)) { drawIcon(icon, color) }
}

fun DrawScope.drawIcon(icon: Icon, color: Color) {
    val u = size.minDimension / 24f
    val stroke = Stroke(width = 1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun p(vararg pts: Float, close: Boolean = false) = Path().apply {
        moveTo(pts[0] * u, pts[1] * u)
        var i = 2
        while (i < pts.size) { lineTo(pts[i] * u, pts[i + 1] * u); i += 2 }
        if (close) close()
    }
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
        drawLine(color, Offset(x1 * u, y1 * u), Offset(x2 * u, y2 * u), stroke.width, StrokeCap.Round)
    when (icon) {
        Icon.Search -> {
            drawCircle(color, 6.5f * u, Offset(11f * u, 11f * u), style = stroke)
            line(16f, 16f, 20.5f, 20.5f)
        }
        Icon.Sliders -> {
            line(4f, 7f, 13f, 7f); line(17f, 7f, 20f, 7f); line(4f, 17f, 7f, 17f); line(11f, 17f, 20f, 17f)
            drawCircle(color, 2f * u, Offset(15f * u, 7f * u), style = stroke)
            drawCircle(color, 2f * u, Offset(9f * u, 17f * u), style = stroke)
        }
        Icon.ChevronDown -> drawPath(p(7f, 10f, 12f, 15f, 17f, 10f), color, style = stroke)
        Icon.ChevronRight -> drawPath(p(9f, 5f, 16f, 12f, 9f, 19f), color, style = stroke)
        Icon.ChevronLeft -> drawPath(p(15f, 5f, 8f, 12f, 15f, 19f), color, style = stroke)
        Icon.Check -> drawPath(p(5f, 12.5f, 9.5f, 17f, 19f, 7.5f), color, style = stroke)
        Icon.Plus -> { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) }
        Icon.Power -> {
            line(12f, 4f, 12f, 12f)
            // M7.5 7.2 a7 7 0 1 0 9 0: an open ring around the stem
            drawArc(color, -52f, 284f, false, Offset(5f * u, 6f * u), androidx.compose.ui.geometry.Size(14f * u, 14f * u), style = stroke)
        }
        Icon.More -> {
            for (x in listOf(6f, 12f, 18f)) drawCircle(color, 1.6f * u, Offset(x * u, 12f * u))
        }
        Icon.Close -> { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) }
    }
}
