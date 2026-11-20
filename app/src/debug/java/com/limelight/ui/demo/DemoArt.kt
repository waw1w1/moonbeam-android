package com.limelight.ui.demo

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlin.math.max

/**
 * The prototype's sample cover art (index.html, MOTIF), redrawn in Compose so
 * the demo library looks like the approved screenshots. Debug builds only.
 */
enum class Motif { Sun, Peaks, Grid, Beacon, Kite, Rings, Well, Drift, Desk, Tiles }

class DemoArt(val title: String, val motif: Motif, hex: List<Long>) {
    val c: List<Color> = hex.map { Color(it) }

    /** Draws into the current size like SVG `preserveAspectRatio="xMidYMid slice"` on a 216 x 324 box. */
    fun draw(scope: DrawScope) = with(scope) {
        val s = max(size.width / 216f, size.height / 324f)
        val dx = (size.width - 216f * s) / 2
        val dy = (size.height - 324f * s) / 2
        withTransform({
            translate(dx, dy)
            scale(s, s, Offset.Zero)
        }) {
            drawRect(Brush.verticalGradient(listOf(c[0], c[1]), 0f, 324f), size = Size(216f, 324f))
            motif(this)
        }
    }

    private fun path(block: Path.() -> Unit) = Path().apply(block)

    private fun DrawScope.fill(p: Path, color: Color, alpha: Float = 1f) = drawPath(p, color, alpha)

    private fun motif(d: DrawScope) = with(d) {
        when (motif) {
            Motif.Sun -> {
                drawCircle(c[2], 64f, Offset(108f, 150f))
                fill(wave(204f, 182f), c[3], 0.92f)
                fill(wave(240f, 220f), c[0], 0.6f)
                fill(wave(276f, 260f), Color.Black, 0.35f)
            }
            Motif.Peaks -> {
                drawCircle(c[2], 19f, Offset(160f, 72f))
                fill(poly(-10f, 252f, 60f, 118f, 110f, 204f, 150f, 150f, 226f, 262f, 226f, 324f, -10f, 324f), c[3])
                fill(poly(-10f, 292f, 40f, 212f, 96f, 272f, 150f, 222f, 226f, 302f, 226f, 324f, -10f, 324f), Color.Black, 0.42f)
            }
            Motif.Grid -> {
                drawCircle(c[2], 46f, Offset(108f, 170f))
                drawRect(c[0], Offset(0f, 170f), Size(216f, 154f))
                for (i in -6..6) drawLine(c[3], Offset(108f, 170f), Offset(108f + i * 52f, 324f), 2f, alpha = 0.8f)
                for (i in 1 until 7) {
                    val y = 170f + i * i * 4.4f
                    drawLine(c[3], Offset(0f, y), Offset(216f, y), 2f, alpha = 0.8f)
                }
            }
            Motif.Beacon -> {
                fill(poly(108f, 150f, -20f, 62f, -20f, 124f), c[2], 0.55f)
                fill(poly(108f, 150f, 236f, 84f, 236f, 150f), c[2], 0.32f)
                fill(poly(96f, 300f, 104f, 150f, 112f, 150f, 120f, 300f), c[3])
                drawCircle(c[2], 7f, Offset(108f, 146f))
                drawCircle(Color.White, 2f, Offset(42f, 40f))
                drawCircle(Color.White, 1.5f, Offset(170f, 58f))
                drawCircle(Color.White, 1.5f, Offset(76f, 92f))
                fill(path { moveTo(0f, 296f); quadraticTo(108f, 280f, 216f, 296f); lineTo(216f, 324f); lineTo(0f, 324f); close() }, Color.Black, 0.5f)
            }
            Motif.Kite -> {
                fill(poly(120f, 60f, 160f, 112f, 120f, 192f, 80f, 112f), c[2])
                drawLine(c[0], Offset(120f, 60f), Offset(120f, 192f), 2.5f)
                drawLine(c[0], Offset(80f, 112f), Offset(160f, 112f), 2.5f)
                drawPath(path { moveTo(120f, 192f); quadraticTo(92f, 240f, 130f, 268f); quadraticTo(168f, 296f, 112f, 324f) }, c[3], style = Stroke(3f))
                fill(path { moveTo(0f, 284f); quadraticTo(70f, 246f, 130f, 282f); quadraticTo(190f, 318f, 216f, 272f); lineTo(216f, 324f); lineTo(0f, 324f); close() }, c[3], 0.7f)
            }
            Motif.Rings -> {
                drawCircle(c[2], 58f, Offset(108f, 140f))
                rotate(-18f, Offset(108f, 140f)) {
                    drawOval(c[3], Offset(8f, 118f), Size(200f, 44f), style = Stroke(7f))
                    drawArc(c[2], 180f, 180f, true, Offset(50f, 82f), Size(116f, 116f))
                }
            }
            Motif.Well -> {
                for (i in 0 until 6) {
                    val x = 24f + i * 14
                    val y = 50f + i * 16
                    val w = 168f - i * 28
                    val r = 22f - i * 3
                    val a = 0.35f + i * 0.13f
                    if (i == 5) drawRoundRect(c[2], Offset(x, y), Size(w, w), CornerRadius(r), alpha = a.coerceAtMost(1f))
                    drawRoundRect(c[3], Offset(x, y), Size(w, w), CornerRadius(r), style = Stroke(3f), alpha = a.coerceAtMost(1f))
                }
            }
            Motif.Drift -> {
                listOf(
                    floatArrayOf(60f, 90f, 44f, 2f, 0.9f), floatArrayOf(150f, 70f, 26f, 3f, 0.8f),
                    floatArrayOf(130f, 170f, 58f, 3f, 0.55f), floatArrayOf(50f, 200f, 22f, 2f, 0.7f),
                    floatArrayOf(176f, 236f, 30f, 2f, 0.85f),
                ).forEach { (x, y, r, k, o) -> drawCircle(c[k.toInt()], r, Offset(x, y), alpha = o) }
            }
            Motif.Desk -> {
                drawRoundRect(c[2], Offset(38f, 92f), Size(140f, 94f), CornerRadius(12f), style = Stroke(7f))
                drawLine(c[2], Offset(108f, 186f), Offset(108f, 214f), 7f, StrokeCap.Round)
                drawLine(c[2], Offset(76f, 216f), Offset(140f, 216f), 7f, StrokeCap.Round)
                drawRoundRect(c[3], Offset(54f, 108f), Size(62f, 38f), CornerRadius(5f), alpha = 0.8f)
            }
            Motif.Tiles -> {
                for (j in 0 until 3) for (i in 0 until 3) {
                    drawRoundRect(
                        if ((i + j) % 2 == 1) c[3] else c[2], Offset(26f + i * 58f, 54f + j * 58f), Size(48f, 48f),
                        CornerRadius(12f), alpha = (0.45f + ((i * 2 + j) % 4) * 0.16f).coerceAtMost(1f),
                    )
                }
            }
        }
    }

    /** `M0 y Q54 cy 108 y T216 y V324 H0 Z` */
    private fun wave(y: Float, cy: Float) = path {
        moveTo(0f, y)
        quadraticTo(54f, cy, 108f, y)
        quadraticTo(162f, y + (y - cy), 216f, y)
        lineTo(216f, 324f)
        lineTo(0f, 324f)
        close()
    }

    private fun poly(vararg p: Float) = path {
        moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
        close()
    }

    companion object {
        /** Same ids, titles, motifs and colours as the prototype. */
        val ALL: Map<String, DemoArt> = linkedMapOf(
            "tide" to DemoArt("潮汐纪元", Motif.Sun, listOf(0xFF0D3B4F, 0xFF136A72, 0xFFFF9A52, 0xFF0B5560)),
            "ashen" to DemoArt("Ashen Vale", Motif.Peaks, listOf(0xFF2A2440, 0xFF57497A, 0xFFF1E3C4, 0xFF3A3158)),
            "zero" to DemoArt("零界赛道", Motif.Grid, listOf(0xFF1B0F3A, 0xFF5A1D7A, 0xFFFF5FA2, 0xFF39D5FF)),
            "beacon" to DemoArt("孤星信标", Motif.Beacon, listOf(0xFF0A1630, 0xFF17366B, 0xFFFFE08A, 0xFF0F2247)),
            "kite" to DemoArt("纸鸢物语", Motif.Kite, listOf(0xFFF0A35E, 0xFFF6C98B, 0xFFD94A3A, 0xFF7A4A2A)),
            "iron" to DemoArt("Iron Meridian", Motif.Rings, listOf(0xFF1C1210, 0xFF5A2416, 0xFFE2713A, 0xFFF3C9A0)),
            "well" to DemoArt("深井", Motif.Well, listOf(0xFF06140F, 0xFF0F3A2A, 0xFFB6F36B, 0xFF3FA36F)),
            "halcyon" to DemoArt("Halcyon Drift", Motif.Drift, listOf(0xFFBFE6EA, 0xFF7FC6D6, 0xFFFF8672, 0xFF1F6F86)),
            "desk" to DemoArt("桌面", Motif.Desk, listOf(0xFF232831, 0xFF3B4454, 0xFFDFE6F2, 0xFF7C8AA3)),
            "steam" to DemoArt("Steam 大屏幕", Motif.Tiles, listOf(0xFF0E1A2C, 0xFF1D3D66, 0xFF9CC9FF, 0xFF4B7FC0)),
            "ferry" to DemoArt("霓虹渡口", Motif.Grid, listOf(0xFF04181A, 0xFF0B4A4F, 0xFFFFD166, 0xFFFF6B9A)),
            "snow" to DemoArt("雪线之上", Motif.Peaks, listOf(0xFF1F3A5C, 0xFF6FA3D0, 0xFFFFFFFF, 0xFFE8F1FA)),
            "ember" to DemoArt("余烬厨房", Motif.Rings, listOf(0xFF2A0F0A, 0xFF7A2A12, 0xFFFFB347, 0xFFFFE3B0)),
            "isles" to DemoArt("群岛", Motif.Drift, listOf(0xFF0C2F2A, 0xFF1C6A55, 0xFFF5E6A8, 0xFF7FD6B0)),
            "cad" to DemoArt("图纸工坊", Motif.Well, listOf(0xFF101726, 0xFF243A6A, 0xFFFFD27A, 0xFF7FA0FF)),
            "echo" to DemoArt("回声档案", Motif.Tiles, listOf(0xFF1A1026, 0xFF3B1F5C, 0xFFF0B3FF, 0xFF8A5CD6)),
            "polar" to DemoArt("Polar Loop", Motif.Rings, listOf(0xFF0B1F2E, 0xFF14506B, 0xFFE8FBFF, 0xFF7FD4F0)),
            "courier" to DemoArt("荒原快递", Motif.Sun, listOf(0xFF3A1A10, 0xFF8A3B1C, 0xFFFFD38A, 0xFF5A2414)),
            "night" to DemoArt("夜航", Motif.Beacon, listOf(0xFF12091F, 0xFF2E1A52, 0xFFFF9AD1, 0xFF1D1038)),
        )

        val IDS: Map<String, Int> = ALL.keys.withIndex().associate { (i, k) -> k to 1000 + i }
    }
}
