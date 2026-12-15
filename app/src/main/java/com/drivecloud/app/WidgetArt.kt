package com.drivecloud.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.core.graphics.ColorUtils
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The widget's look: the same dark or light card, edge and accent color as the app, drawn
 * to the exact size of the widget so nothing is stretched.
 */
object WidgetArt {

    /** What the app's Look settings say, read straight from the settings file. */
    class Look(
        val light: Boolean,
        val accent: Int,
        val top: Int,
        val deep: Int,
        val text: Int,
        val muted: Int
    ) {
        /** The accent, brighter. */
        val bright: Int get() = ColorUtils.blendARGB(accent, 0xFFFFFFFF.toInt(), if (light) 0.15f else 0.4f)

        /** The accent, sunk towards the card color. */
        val dim: Int get() = ColorUtils.blendARGB(accent, deep, 0.55f)
    }

    private val accents = mapOf(
        "SKY" to (0xFF8FD3EA to 0xFF1B6F99), "VIOLET" to (0xFFC0AEFF to 0xFF5B46C9),
        "MINT" to (0xFF7FE7C4 to 0xFF10745A), "CORAL" to (0xFFFF9E8A to 0xFFB93F27),
        "GOLD" to (0xFFFFD173 to 0xFF8A5E00), "ROSE" to (0xFFFF9BC4 to 0xFFB02E6B),
        "RED" to (0xFFFF8A8A to 0xFFB3261E), "ORANGE" to (0xFFFFB067 to 0xFF9C4F00),
        "LIME" to (0xFFC6F26B to 0xFF4C6B00), "TEAL" to (0xFF5FE0D6 to 0xFF00696B),
        "BLUE" to (0xFF8AB4FF to 0xFF1F55C7), "SILVER" to (0xFFD7DEE5 to 0xFF3C4752)
    )

    fun look(context: Context): Look {
        val sp = context.getSharedPreferences("drivecloud_look", Context.MODE_PRIVATE)
        val light = sp.getString("theme", "DARK") == "LIGHT"
        val pair = accents[sp.getString("accent", "SKY")] ?: accents.getValue("SKY")
        val accent = (if (light) pair.second else pair.first).toInt()
        return if (light) {
            Look(true, accent, 0xFFF9FAFF.toInt(), 0xFFDDE3FB.toInt(), 0xFF171925.toInt(), 0xFF565C73.toInt())
        } else {
            Look(false, accent, 0xFF183641.toInt(), 0xFF06100F.toInt(), 0xFFE9F1F3.toInt(), 0xFF9FB4BA.toInt())
        }
    }

    /**
     * The card: a deep gradient, a glow of the accent color in one corner and a softer one in the
     * other, a sheen along the top and a thin edge that is brighter where the light falls.
     */
    fun card(widthPx: Int, heightPx: Int, density: Float, look: Look): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val radius = 28f * density
        val w = widthPx.toFloat()
        val h = heightPx.toFloat()
        val rect = RectF(0f, 0f, w, h)

        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w * 0.45f, h, look.top, look.deep, Shader.TileMode.CLAMP)
        })

        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })

        fun glow(x: Float, y: Float, reach: Float, color: Int, alpha: Int) {
            canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    x, y, reach, ColorUtils.setAlphaComponent(color, alpha),
                    ColorUtils.setAlphaComponent(color, 0), Shader.TileMode.CLAMP
                )
            })
        }
        val reach = min(w, h) * 1.25f
        glow(w * 0.9f, h * 0.0f, reach, look.accent, if (look.light) 80 else 110)
        glow(w * 0.0f, h * 1.0f, reach * 0.95f, look.bright, if (look.light) 50 else 62)
        // A pool of light behind the ring, so the middle of the card feels lit from within
        glow(w * 0.5f, h * 0.38f, min(w, h) * 0.55f, look.accent, if (look.light) 36 else 46)

        // A faint sheen along the top, like light on glass
        canvas.drawRect(0f, 0f, w, h * 0.5f, Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h * 0.5f,
                ColorUtils.setAlphaComponent(0xFFFFFFFF.toInt(), if (look.light) 120 else 26), 0x00FFFFFF, Shader.TileMode.CLAMP
            )
        })
        canvas.restore()

        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.3f * density
            shader = LinearGradient(
                0f, 0f, w, h,
                if (look.light) 0x66FFFFFF else 0x55FFFFFF, if (look.light) 0x24171925 else 0x14FFFFFF, Shader.TileMode.CLAMP
            )
        }
        val inset = edge.strokeWidth / 2
        canvas.drawRoundRect(RectF(inset, inset, w - inset, h - inset), radius, radius, edge)
        return bitmap
    }

    /** The ring: how full the drive is, as a glowing accent arc with the percentage in the middle. */
    fun ring(sizePx: Int, used: Float?, look: Look): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val middle = sizePx / 2f
        val stroke = sizePx * 0.115f
        val box = RectF(stroke * 1.4f, stroke * 1.4f, sizePx - stroke * 1.4f, sizePx - stroke * 1.4f)

        // A dish under the ring so it reads as an instrument, not a drawing on the wallpaper
        canvas.drawCircle(middle, middle, sizePx / 2f - stroke * 0.55f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(if (look.light) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), if (look.light) 120 else 60)
        })

        canvas.drawArc(box, 0f, 360f, false, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = stroke
            color = ColorUtils.setAlphaComponent(look.accent, if (look.light) 44 else 46)
        })

        if (used != null) {
            val sweep = (used.coerceIn(0f, 1f) * 360f).coerceAtLeast(10f)
            val turn = Matrix().apply { setRotate(-90f, middle, middle) }
            val colors = intArrayOf(look.dim, look.accent, look.bright)
            val positions = floatArrayOf(0f, (sweep / 360f) * 0.8f, sweep / 360f)
            fun arc(blur: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                shader = SweepGradient(middle, middle, colors, positions).also { it.setLocalMatrix(turn) }
                if (blur > 0f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
            // The glow first, then the arc itself on top
            canvas.drawArc(box, -90f, sweep, false, arc(stroke * 0.7f).apply { alpha = 150 })
            canvas.drawArc(box, -90f, sweep, false, arc(0f))

            // A bright dot at the leading end
            val angle = Math.toRadians((sweep - 90f).toDouble())
            val radius = box.width() / 2f
            canvas.drawCircle(
                middle + (radius * cos(angle)).toFloat(), middle + (radius * sin(angle)).toFloat(),
                stroke * 0.22f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); alpha = 220 }
            )
        }

        val number = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = look.text
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = sizePx * 0.25f
        }
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = look.muted
            textAlign = Paint.Align.CENTER
            textSize = sizePx * 0.115f
            letterSpacing = 0.08f
        }
        if (used != null) {
            canvas.drawText("${(used * 100).toInt().coerceIn(0, 100)}%", middle, middle + sizePx * 0.045f, number)
            canvas.drawText("USED", middle, middle + sizePx * 0.18f, label)
        } else {
            canvas.drawText("—", middle, middle + sizePx * 0.08f, number)
        }
        return bitmap
    }

    /**
     * What fills the drive, as one rounded bar: each part [segments] (share of the whole drive, color)
     * in turn, with small gaps, and the free space as a faint track after them.
     */
    fun bar(widthPx: Int, heightPx: Int, segments: List<Pair<Float, Int>>, look: Look): Bitmap {
        val bitmap = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val h = heightPx.toFloat()
        val radius = h / 2f
        val rect = RectF(0f, 0f, widthPx.toFloat(), h)
        canvas.drawRoundRect(rect, radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ColorUtils.setAlphaComponent(look.accent, if (look.light) 40 else 44)
        })

        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) })
        val gap = h * 0.28f
        var x = 0f
        for ((share, color) in segments) {
            val length = (share.coerceIn(0f, 1f) * widthPx).coerceAtLeast(0f)
            if (length < 1f) continue
            // Each part is a pill, so the joins between them look like clean breaks
            canvas.drawRoundRect(
                RectF(x, 0f, (x + length - gap).coerceAtLeast(x + 1f), h), radius, radius,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            )
            x += length
        }
        canvas.restore()
        return bitmap
    }
}
