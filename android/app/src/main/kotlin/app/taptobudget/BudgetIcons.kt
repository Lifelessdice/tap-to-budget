package app.taptobudget

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.sin

internal fun budgetIcon(name: String, color: Int, pixels: Int): Drawable =
    BudgetIcon(name, color, pixels)

private class BudgetIcon(
    private val name: String,
    private val color: Int,
    private val pixels: Int,
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private var opacity = 255

    override fun getIntrinsicWidth() = pixels
    override fun getIntrinsicHeight() = pixels
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getAlpha() = opacity

    override fun setAlpha(alpha: Int) {
        opacity = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    private fun ink(tint: Int = color, style: Paint.Style = Paint.Style.STROKE) {
        paint.style = style
        paint.color = tint
        paint.alpha = (Color.alpha(tint) * opacity + 127) / 255
    }

    private inline fun Canvas.trace(outline: Path.() -> Unit) {
        path.rewind()
        path.outline()
        drawPath(path, paint)
    }

    override fun draw(canvas: Canvas) {
        val side = minOf(bounds.width(), bounds.height())
        if (side <= 0) return
        val checkpoint = canvas.save()
        canvas.translate(bounds.exactCenterX() - side / 2f, bounds.exactCenterY() - side / 2f)
        canvas.scale(side / 24f, side / 24f)
        ink()
        with(canvas) {
            when (name) {
                "wallet" -> wallet()
                "search" -> {
                    drawCircle(10f, 10f, 6.5f, paint)
                    drawLine(15f, 15f, 21f, 21f, paint)
                }
                "settings" -> gear()
                "back" -> trace {
                    moveTo(11f, 5f); lineTo(4f, 12f); lineTo(11f, 19f)
                    moveTo(4f, 12f); lineTo(20f, 12f)
                }
                "prev" -> trace { moveTo(15f, 5f); lineTo(8f, 12f); lineTo(15f, 19f) }
                "next" -> trace { moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f) }
                "edit" -> trace {
                    moveTo(4f, 16f); lineTo(16.8f, 3.2f)
                    quadTo(18f, 2f, 19.2f, 3.2f); lineTo(20.8f, 4.8f)
                    quadTo(22f, 6f, 20.8f, 7.2f); lineTo(8f, 20f); lineTo(3f, 21f); close()
                    moveTo(14.8f, 5.2f); lineTo(18.8f, 9.2f)
                }
                "budget" -> {
                    drawArc(2.4f, 2.4f, 21.6f, 21.6f, 20f, 240f, false, paint)
                    trace {
                        moveTo(12f, 2.4f)
                        cubicTo(17.3f, 2.4f, 21.6f, 6.7f, 21.6f, 12f)
                        quadTo(21.6f, 13.7f, 21f, 15.3f)
                        lineTo(12f, 12f); close()
                    }
                }
                "purchases", "fixed" -> trace {
                    moveTo(5f, 21f); lineTo(5f, 4.5f); quadTo(5f, 3f, 6.5f, 3f)
                    lineTo(17.5f, 3f); quadTo(19f, 3f, 19f, 4.5f); lineTo(19f, 21f)
                    lineTo(16.7f, 19f); lineTo(14.3f, 21f); lineTo(12f, 19f)
                    lineTo(9.7f, 21f); lineTo(7.3f, 19f); close()
                    moveTo(8.5f, 8f); lineTo(15.5f, 8f)
                    moveTo(8.5f, 12f); lineTo(if (name == "fixed") 15.5f else 13f, 12f)
                }
                "plus" -> trace {
                    moveTo(12f, 4.5f); lineTo(12f, 19.5f)
                    moveTo(4.5f, 12f); lineTo(19.5f, 12f)
                }
                "groceries" -> trace {
                    moveTo(9.5f, 3f); lineTo(6f, 9f)
                    moveTo(14.5f, 3f); lineTo(18f, 9f)
                    moveTo(2.5f, 9f); lineTo(21.5f, 9f); lineTo(19f, 18.5f)
                    quadTo(18.7f, 20f, 17.3f, 20f); lineTo(6.7f, 20f)
                    quadTo(5.3f, 20f, 5f, 18.5f); close()
                    moveTo(9f, 12.5f); lineTo(9.6f, 16.5f)
                    moveTo(15f, 12.5f); lineTo(14.4f, 16.5f)
                }
                "fun" -> {
                    rotate(-26f, 12f, 12f)
                    trace {
                        moveTo(3.5f, 6.5f); lineTo(20.5f, 6.5f)
                        quadTo(22f, 6.5f, 22f, 8f); lineTo(22f, 9.7f)
                        cubicTo(19f, 9.7f, 19f, 14.3f, 22f, 14.3f)
                        lineTo(22f, 16f); quadTo(22f, 17.5f, 20.5f, 17.5f)
                        lineTo(3.5f, 17.5f); quadTo(2f, 17.5f, 2f, 16f)
                        lineTo(2f, 14.3f); cubicTo(5f, 14.3f, 5f, 9.7f, 2f, 9.7f)
                        lineTo(2f, 8f); quadTo(2f, 6.5f, 3.5f, 6.5f); close()
                    }
                }
                "household" -> trace {
                    moveTo(2f, 11f); lineTo(12f, 3f); lineTo(22f, 11f)
                    moveTo(4.8f, 9f); lineTo(4.8f, 20f); lineTo(9.5f, 20f)
                    lineTo(9.5f, 14f); lineTo(14.5f, 14f); lineTo(14.5f, 20f)
                    lineTo(19.2f, 20f); lineTo(19.2f, 9f)
                }
                "miscellaneous" -> {
                    ink(style = Paint.Style.FILL)
                    drawCircle(4.7f, 12f, 1.7f, paint)
                    drawCircle(12f, 12f, 1.7f, paint)
                    drawCircle(19.3f, 12f, 1.7f, paint)
                }
                "buffer" -> trace {
                    moveTo(12f, 2.6f); quadTo(16f, 5.2f, 20f, 5.5f); lineTo(20f, 11f)
                    quadTo(20f, 17.5f, 12f, 21.4f); quadTo(4f, 17.5f, 4f, 11f)
                    lineTo(4f, 5.5f); quadTo(8f, 5.2f, 12f, 2.6f); close()
                    moveTo(8.5f, 12f); lineTo(11f, 14.5f); lineTo(15.5f, 10f)
                }
                "merchant" -> trace {
                    moveTo(4f, 12f); lineTo(4f, 19f); quadTo(4f, 20f, 5f, 20f)
                    lineTo(19f, 20f); quadTo(20f, 20f, 20f, 19f); lineTo(20f, 12f)
                    moveTo(5f, 4f); lineTo(19f, 4f); lineTo(21.5f, 9.8f)
                    cubicTo(21.5f, 13f, 18.3f, 13.2f, 17.2f, 10.7f)
                    cubicTo(16f, 13.5f, 13.3f, 13.5f, 12f, 10.7f)
                    cubicTo(10.7f, 13.5f, 8f, 13.5f, 6.8f, 10.7f)
                    cubicTo(5.7f, 13.2f, 2.5f, 13f, 2.5f, 9.8f); close()
                    moveTo(9f, 16f); lineTo(15f, 16f)
                }
                "bell" -> trace {
                    moveTo(12f, 2f); lineTo(12f, 4f)
                    moveTo(4f, 17.5f); quadTo(6f, 15.5f, 6f, 12f); lineTo(6f, 9.8f)
                    cubicTo(6f, 2f, 18f, 2f, 18f, 9.8f); lineTo(18f, 12f)
                    quadTo(18f, 15.5f, 20f, 17.5f); close()
                    moveTo(9.6f, 20f); cubicTo(10.6f, 22.2f, 13.4f, 22.2f, 14.4f, 20f)
                }
                "eye" -> {
                    trace {
                        moveTo(2f, 12f)
                        cubicTo(8f, 3f, 16f, 3f, 22f, 12f)
                        cubicTo(16f, 21f, 8f, 21f, 2f, 12f); close()
                    }
                    drawCircle(12f, 12f, 2.8f, paint)
                }
                "signal" -> {
                    drawArc(1f, 1f, 23f, 23f, -43f, 86f, false, paint)
                    drawArc(1f, 1f, 23f, 23f, 137f, 86f, false, paint)
                    drawArc(5.5f, 5.5f, 18.5f, 18.5f, -43f, 86f, false, paint)
                    drawArc(5.5f, 5.5f, 18.5f, 18.5f, 137f, 86f, false, paint)
                    ink(style = Paint.Style.FILL)
                    drawCircle(12f, 12f, 1.8f, paint)
                }
                "cloud" -> trace {
                    moveTo(6.5f, 19f); cubicTo(0.5f, 19f, 0.3f, 10f, 6.3f, 10f)
                    cubicTo(7.2f, 3f, 17.5f, 2.5f, 18.8f, 10.1f)
                    cubicTo(24.2f, 11.5f, 23f, 19f, 18f, 19f); close()
                }
                "sync" -> {
                    drawArc(3f, 3f, 21f, 21f, 190f, 146f, false, paint)
                    drawArc(3f, 3f, 21f, 21f, 10f, 146f, false, paint)
                    trace {
                        moveTo(20.4f, 3.5f); lineTo(20.4f, 8.4f); lineTo(15.5f, 8.4f)
                        moveTo(3.6f, 20.5f); lineTo(3.6f, 15.6f); lineTo(8.5f, 15.6f)
                    }
                }
                "check" -> trace { moveTo(5f, 12f); lineTo(9.5f, 16.5f); lineTo(19f, 7f) }
                "delete" -> trace {
                    moveTo(3f, 6f); lineTo(21f, 6f)
                    moveTo(8.5f, 6f); lineTo(8.5f, 3f); lineTo(15.5f, 3f); lineTo(15.5f, 6f)
                    moveTo(5.5f, 6f); lineTo(6.5f, 19.5f); quadTo(6.6f, 21f, 8f, 21f)
                    lineTo(16f, 21f); quadTo(17.4f, 21f, 17.5f, 19.5f); lineTo(18.5f, 6f)
                    moveTo(10f, 10f); lineTo(10f, 17f)
                    moveTo(14f, 10f); lineTo(14f, 17f)
                }
            }
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun Canvas.wallet() {
        ink(0xffa8efbe.toInt(), Paint.Style.FILL)
        trace {
            moveTo(2.9f, 9f); lineTo(16.3f, 2.7f); quadTo(17.4f, 2.2f, 18f, 3.4f)
            lineTo(21.1f, 10.2f); lineTo(3.4f, 11.2f); close()
        }
        ink(0xff0b412c.toInt())
        trace {
            moveTo(2.9f, 9f); lineTo(16.3f, 2.7f); quadTo(17.4f, 2.2f, 18f, 3.4f)
            lineTo(21.1f, 10.2f)
        }
        ink(0xff0b412c.toInt(), Paint.Style.FILL)
        drawRoundRect(1.4f, 8.5f, 22.6f, 23f, 3f, 3f, paint)
        ink(0xffdff9e8.toInt(), Paint.Style.FILL)
        drawCircle(18f, 15.7f, 1.3f, paint)
    }

    private fun Canvas.gear() {
        trace {
            for (tooth in 0 until 8) {
                val center = tooth * Math.PI / 4 - Math.PI / 2
                for (corner in 0 until 4) {
                    val angle = center + (corner - 1.5) * 0.16
                    val radius = if (corner == 1 || corner == 2) 10.3 else 8.2
                    val x = (12 + radius * cos(angle)).toFloat()
                    val y = (12 + radius * sin(angle)).toFloat()
                    if (tooth == 0 && corner == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            close()
        }
        drawCircle(12f, 12f, 3.5f, paint)
    }
}
