package com.drivecloud.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import kotlin.math.min

/**
 * The widget's look: the same dark or light card, edge and accent color as the app, drawn
 * to the exact size of the widget so nothing is stretched.
 */
object WidgetArt {

    /** What the app's Look settings say, read straight from the settings file. */
    class Style(
        val light: Boolean,
        val accent: Int,
        val top: Int,
        val deep: Int,
        val edge: Int,
        val text: Int,
        val muted: Int
    )

    private val accents = mapOf(
        "SKY" to (0xFF8FD3EA to 0xFF1B6F99), "VIOLET" to (0xFFC0AEFF to 0xFF5B46C9),
        "MINT" to (0xFF7FE7C4 to 0xFF10745A), "CORAL" to (0xFFFF9E8A to 0xFFB93F27),
        "GOLD" to (0xFFFFD173 to 0xFF8A5E00), "ROSE" to (0xFFFF9BC4 to 0xFFB02E6B),
        "RED" to (0xFFFF8A8A to 0xFFB3261E), "ORANGE" to (0xFFFFB067 to 0xFF9C4F00),
        "LIME" to (0xFFC6F26B to 0xFF4C6B00), "TEAL" to (0xFF5FE0D6 to 0xFF00696B),
        "BLUE" to (0xFF8AB4FF to 0xFF1F55C7), "SILVER" to (0xFFD7DEE5 to 0xFF3C4752)
    )

    fun style(context: Context): Style {
        val sp = context.getSharedPreferences("drivecloud_look", Context.MODE_PRIVATE)
        val light = sp.getString("theme", "DARK") == "LIGHT"
        val pair = accents[sp.getString("accent", "SKY")] ?: accents.getValue("SKY")
        val accent = (if (light) pair.second else pair.first).toInt()
        return if (light) {
            Style(true, accent, 0xFFF7F9FF.toInt(), 0xFFE3E8FF.toInt(), 0x24171925, 0xFF171925.toInt(), 0xFF565C73.toInt())
        } else {
            Style(false, accent, 0xFF16303A.toInt(), 0xFF071012.toInt(), 0x3DFFFFFF, 0xFFE6EEF0.toInt(), 0xFF9AAEB3.toInt())
        }
    }

    /** The card: a soft gradient, a faint bright edge and a glow of the accent color in one corner. */
    fun card(widthPx: Int, heightPx: Int, density: Float, style: Style): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = 26f * density
        val rect = RectF(0f, 0f, widthPx.toFloat(), heightPx.toFloat())
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, widthPx * 0.35f, heightPx.toFloat(), style.top, style.deep, Shader.TileMode.CLAMP)
        }
        canvas.drawRoundRect(rect, radius, radius, fill)

        // The glow keeps inside the card
        canvas.save()
        val clip = android.graphics.Path().apply { addRoundRect(rect, radius, radius, android.graphics.Path.Direction.CW) }
        canvas.clipPath(clip)
        val glowRadius = min(widthPx, heightPx) * 1.1f
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                widthPx * 0.9f, heightPx * 0.05f, glowRadius,
                ColorUtils.setAlphaComponent(style.accent, if (style.light) 60 else 70),
                ColorUtils.setAlphaComponent(style.accent, 0), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, glow)
        canvas.restore()

        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = 1.2f * density
            color = style.edge
        }
        val inset = edge.strokeWidth / 2
        canvas.drawRoundRect(RectF(inset, inset, widthPx - inset, heightPx - inset), radius, radius, edge)
        return bitmap
    }

    /** The ring: how full the drive is, as an accent-colored arc with the percentage in the middle. */
    fun ring(sizePx: Int, density: Float, used: Float?, style: Style): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val stroke = sizePx * 0.12f
        val box = RectF(stroke, stroke, sizePx - stroke, sizePx - stroke)

        val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            strokeWidth = stroke
            color = ColorUtils.setAlphaComponent(style.accent, if (style.light) 40 else 48)
        }
        canvas.drawArc(box, 0f, 360f, false, track)

        if (used != null) {
            val sweep = (used.coerceIn(0f, 1f) * 360f).coerceAtLeast(6f)
            val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                shader = SweepGradient(
                    sizePx / 2f, sizePx / 2f,
                    intArrayOf(ColorUtils.blendARGB(style.accent, style.deep, 0.35f), style.accent, style.accent),
                    floatArrayOf(0f, 0.8f, 1f)
                ).also { shader ->
                    val turn = android.graphics.Matrix().apply { setRotate(-90f, sizePx / 2f, sizePx / 2f) }
                    shader.setLocalMatrix(turn)
                }
            }
            canvas.drawArc(box, -90f, sweep, false, arc)
        }

        val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.text
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = sizePx * 0.27f
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.muted
            textAlign = Paint.Align.CENTER
            textSize = sizePx * 0.13f
        }
        val middle = sizePx / 2f
        if (used != null) {
            canvas.drawText("${(used * 100).toInt().coerceIn(0, 100)}%", middle, middle + sizePx * 0.05f, number)
            canvas.drawText("used", middle, middle + sizePx * 0.2f, label)
        } else {
            canvas.drawText("—", middle, middle + sizePx * 0.08f, number)
        }
        return bitmap
    }
}
