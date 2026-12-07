package com.limelight.ui.demo

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.min
import kotlin.math.sin

/** The prototype's animated sun, ridgelines and glider, drawn behind the real overlay. */
internal class DemoVideoView(context: Context, palette: List<Color>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val sun = palette[2].toArgb()
    private val sky = LinearGradient(
        0f, 0f, 0f, HEIGHT,
        intArrayOf(palette[0].toArgb(), palette[1].toArgb(), sun),
        floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP,
    )
    private var animationMs = 0L
    private var previousFrame = 0L

    var firstFrame: (() -> Unit)? = null
    var condition = DemoStreamScene.NORMAL
        set(value) { field = value; invalidate() }
    var playing = false
        set(value) { field = value; previousFrame = 0L; invalidate() }
    var dimmed = false
        set(value) { field = value; invalidate() }
    var stretched = false
        set(value) { field = value; invalidate() }
    var streamAspectRatio = WIDTH / HEIGHT
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!playing && animationMs == 0L && !dimmed) return
        val now = SystemClock.uptimeMillis()
        val frozen = condition == DemoStreamScene.NETWORK && now % 1_470L < 265L
        if (playing && previousFrame != 0L && !frozen) animationMs += (now - previousFrame).coerceAtMost(42L)
        if (playing) previousFrame = now
        val seconds = animationMs * 0.001f
        val fittedWidth = min(width.toFloat(), height * streamAspectRatio)
        val sx = (if (stretched) width.toFloat() else fittedWidth) / WIDTH
        val sy = (if (stretched) height.toFloat() else fittedWidth / streamAspectRatio) / HEIGHT

        canvas.save()
        canvas.translate((width - WIDTH * sx) / 2, (height - HEIGHT * sy) / 2)
        canvas.scale(sx, sy)
        canvas.clipRect(0f, 0f, WIDTH, HEIGHT)
        paint.shader = sky
        paint.alpha = 255
        canvas.drawRect(0f, 0f, WIDTH, HEIGHT, paint)
        paint.shader = null
        paint.color = sun
        paint.alpha = 235
        canvas.drawCircle(WIDTH * 0.7f, HEIGHT * 0.5f, 96f, paint)

        for (layer in 0..3) {
            paint.color = android.graphics.Color.rgb(7, 9, 15)
            paint.alpha = ((0.26f + layer * 0.2f) * 255).toInt()
            val speed = 24 + layer * layer * 46
            val base = HEIGHT * (0.55f + layer * 0.115f)
            val amplitude = 50 - layer * 7
            path.rewind()
            path.moveTo(0f, HEIGHT)
            for (x in 0..WIDTH.toInt() step 16) {
                val wave = (x + seconds * speed) / (230 - layer * 34)
                val y = base - amplitude * (sin(wave) + 0.5f * sin(wave * 2.3f + layer) + 0.25f * sin(wave * 5.1f))
                path.lineTo(x.toFloat(), y)
            }
            path.lineTo(WIDTH, HEIGHT)
            path.close()
            canvas.drawPath(path, paint)
        }

        val gliderX = WIDTH * 0.3f
        fun gliderY(phase: Float) = HEIGHT * 0.58f + sin(seconds * 1.7f - phase) * 22f
        paint.color = android.graphics.Color.WHITE
        for (dot in 1..15) {
            paint.alpha = (255 * 0.55f * (1 - dot / 16f)).toInt()
            val x = gliderX - 12 - dot * 17
            val y = gliderY(dot * 0.2f)
            canvas.drawRect(x, y - 1.5f, x + 11, y + 1.5f, paint)
        }
        val y = gliderY(0f)
        path.rewind()
        path.moveTo(gliderX + 28, y)
        path.lineTo(gliderX - 14, y - 10)
        path.lineTo(gliderX - 5, y)
        path.lineTo(gliderX - 14, y + 10)
        path.close()
        paint.alpha = 255
        canvas.drawPath(path, paint)

        if (dimmed) canvas.drawColor(0x99000000.toInt())
        canvas.restore()

        firstFrame?.let {
            firstFrame = null
            post { it() }
        }
        if (playing && windowVisibility == VISIBLE && isShown) {
            when (condition) {
                DemoStreamScene.DECODE -> postInvalidateDelayed(24L)
                DemoStreamScene.HOST -> postInvalidateDelayed(33L)
                else -> postInvalidateOnAnimation()
            }
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        previousFrame = 0L
        if (playing && visibility == VISIBLE) invalidate()
    }

    private companion object {
        private const val WIDTH = 1280f
        private const val HEIGHT = 720f
    }
}
