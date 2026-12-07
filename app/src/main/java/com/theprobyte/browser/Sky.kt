package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import java.time.LocalTime
import kotlin.math.sin

/**
 * The new tab page's sky, as Chime's alarms room has it: the light of the hour (dawn's rose, a clear day, dusk, stars at
 * night), clouds drifting by day, the sun or a crescent moon in the corner. It moves only while its screen is on
 * top and the phone allows animation; everything in it is worked out from the time, so nothing is made as it draws.
 * It's drawn once into a node, and that node again small and blurred for the frosted glass over it ([Frost]).
 */
@SuppressLint("ViewConstructor")
class Sky(ctx: Context, private val screen: Screen, private val live: () -> Boolean = { true }) : View(ctx) {
    private val d = resources.displayMetrics.density
    /** The whole sky, fading in the first time it shows. */
    private val shown = Motion.bloom(0f)
    private val clock = Motion.Clock()
    private val t0 = SystemClock.uptimeMillis()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val top = Paint()
    private var topFor = 0
    private val moonLit = Path()
    private val moonBite = Path()
    private var moonAt = Float.NaN
    private val clouds = arrayOfNulls<Path>(3)

    private var lookedAt = 0L
    private var hour = 12f

    private val skyNode = android.graphics.RenderNode("sky")
    private val frost = Frost(this)

    init {
        if (!Motion.on || !KiteApp.prefs(ctx).sky) shown.snap(1f) else { shown.snap(0f); shown.to(1f) }
    }

    fun go() { clock.rest(); postInvalidateOnAnimation() }

    private fun look(force: Boolean) {
        val ms = SystemClock.uptimeMillis()
        if (!force && ms - lookedAt < 1000L) return
        lookedAt = ms
        val lt = LocalTime.now()
        hour = lt.hour + lt.minute / 60f
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // Three clouds, each a few round puffs as one shape (made once per size).
        for (i in 0 until 3) {
            val p = Path()
            val s = (if (i == 0) 1f else if (i == 1) 0.75f else 0.55f) * 46 * d
            val puffs = arrayOf(floatArrayOf(0f, 0f, 1f), floatArrayOf(1.1f, -0.35f, 1.25f), floatArrayOf(2.2f, 0.05f, 0.95f), floatArrayOf(1.2f, 0.35f, 0.9f))
            for (q in puffs) {
                val c = Path()
                c.addCircle(q[0] * s, q[1] * s, q[2] * s, Path.Direction.CW)
                p.op(c, Path.Op.UNION)
            }
            p.op(Path().apply { addRect(-2f * s, 0.75f * s, 4f * s, 3f * s, Path.Direction.CW) }, Path.Op.DIFFERENCE)
            clouds[i] = p
        }
        topFor = 0
        moonAt = Float.NaN
        look(true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Frost.add(frost)
    }

    override fun onDetachedFromWindow() {
        Frost.remove(frost)
        super.onDetachedFromWindow()
    }

    override fun onDraw(c: Canvas) {
        if (width == 0) return
        val on = KiteApp.prefs(context).sky
        look(false)
        val dt = clock.dt()
        val b = shown.step(dt, clock.nowMs)
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        val a = if (on) shown.value.coerceIn(0f, 1f) else 0f
        if (c.isHardwareAccelerated) {
            skyNode.setPosition(0, 0, width, height)
            val sc = skyNode.beginRecording()
            sky(sc, t, a)
            skyNode.endRecording()
            c.drawRenderNode(skyNode)
            frost.update(skyNode)
        } else sky(c, t, a)
        val alive = on && Motion.on && isShown && screen.host.top() === screen && live()
        if (alive || b) postInvalidateOnAnimation() else clock.rest()
    }

    private fun sky(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f) return
        val h = hour
        val night = Color.parseColor("#2A2F6E")
        val dawn = Color.parseColor("#D9725C")
        val noon = Color.parseColor("#3C8DB5")
        val dusk = Color.parseColor("#B4558A")
        val tone = when {
            h < 4.5f -> night
            h < 6.5f -> Retro.blend(night, dawn, (h - 4.5f) / 2f)
            h < 9f -> Retro.blend(dawn, noon, (h - 6.5f) / 2.5f)
            h < 16.5f -> noon
            h < 19f -> Retro.blend(noon, dusk, (h - 16.5f) / 2.5f)
            h < 21.5f -> Retro.blend(dusk, night, (h - 19f) / 2.5f)
            else -> night
        }
        wash(c, tone, 0.34f * a)
        val dark = when { h < 5f || h > 21f -> 1f; h < 7f -> (7f - h) / 2f; h > 19f -> (h - 19f) / 2f; else -> 0f }
        if (dark > 0f) {
            stars(c, t, a * dark, 46, 0.5f)
            moon(c, a * dark, width * 0.82f, height * 0.09f)
        }
        if (dark < 1f) {
            val warm = Retro.blend(Color.parseColor("#F08A4B"), Color.parseColor("#F6C453"), if (h in 7f..17f) 1f else 0.4f)
            soft(c, width * 0.84f, height * 0.08f, 120 * d, warm, 0.14f * a * (1f - dark))
            dot.color = Retro.withAlpha(Retro.blend(warm, Color.WHITE, 0.3f), 0.8f * a * (1f - dark))
            c.drawCircle(width * 0.84f, height * 0.08f, 18 * d, dot)
            drift(c, t, a * (1f - dark), 3, Retro.INK, 0.045f, 0.2f)
        }
    }

    /** A wash of [color] from the top, gone by just over half the way down. */
    private fun wash(c: Canvas, color: Int, a: Float) {
        if (topFor != color) {
            topFor = color
            top.shader = LinearGradient(0f, 0f, 0f, height * 0.62f, color, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        }
        top.alpha = (255 * a).toInt()
        c.drawRect(0f, 0f, width.toFloat(), height * 0.62f, top)
    }

    private val softGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val softShaders = HashMap<Int, RadialGradient>()
    private val softAt = android.graphics.Matrix()

    /** A glow fading smoothly out from [x], [y] to nothing at [r] (a gradient per colour, made once and placed). */
    private fun soft(c: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        if (a <= 0.003f || r <= 0f) return
        val solid = color or 0xFF000000.toInt()
        if (softShaders.size > 12 && solid !in softShaders) softShaders.clear()
        val sh = softShaders.getOrPut(solid) {
            RadialGradient(0f, 0f, 1f, intArrayOf(solid, Retro.withAlpha(solid, 0.45f), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
        }
        softAt.setScale(r, r)
        softAt.postTranslate(x, y)
        sh.setLocalMatrix(softAt)
        softGlow.shader = sh
        softGlow.alpha = (255 * (a * 1.3f).coerceIn(0f, 1f)).toInt()
        c.drawCircle(x, y, r, softGlow)
    }

    private fun stars(c: Canvas, t: Float, a: Float, n: Int, reach: Float) {
        for (i in 0 until n) {
            val x = hash(i, 1) * width
            val y = hash(i, 2) * height * reach
            val tw = 0.5f + 0.5f * sin(t * (0.6f + 1.8f * hash(i, 3)) + hash(i, 4) * 6.28f)
            val far = 1f - y / (height * reach) * 0.6f
            dot.color = Retro.withAlpha(Retro.INK, a * far * (0.18f + 0.62f * tw))
            c.drawCircle(x, y, (0.7f + 1.1f * hash(i, 5)) * d, dot)
        }
    }

    private fun moon(c: Canvas, a: Float, x: Float, y: Float) {
        val r = 17 * d
        soft(c, x, y, 90 * d, Color.parseColor("#9FB4E8"), 0.1f * a)
        // The dark side only just there (as earthshine), so the sky shows through it: never a hole.
        dot.color = Retro.withAlpha(Color.parseColor("#F4EBD8"), 0.06f * a)
        c.drawCircle(x, y, r, dot)
        val at = x * 31f + y * 7f + r
        if (at != moonAt) {
            moonAt = at
            moonLit.reset(); moonBite.reset()
            moonLit.addCircle(x, y, r, Path.Direction.CW)
            moonBite.addCircle(x + r * 0.47f, y - r * 0.3f, r * 0.86f, Path.Direction.CW)
            moonLit.op(moonBite, Path.Op.DIFFERENCE)
        }
        dot.color = Retro.withAlpha(Color.parseColor("#F4EBD8"), 0.9f * a)
        c.drawPath(moonLit, dot)
    }

    private fun drift(c: Canvas, t: Float, a: Float, n: Int, tone: Int, strength: Float, reach: Float) {
        for (i in 0 until n) {
            val shape = clouds[i % 3] ?: continue
            val sp = (6f + 10f * hash(i, 11)) * d
            val span = width + 220 * d
            val x = ((t * sp + hash(i, 12) * span) % span) - 160 * d
            val y = height * (0.04f + reach * hash(i, 13)) + 6 * d * sin(t * 0.3f + i)
            fill.color = Retro.withAlpha(tone, a * strength * (0.6f + 0.4f * hash(i, 14)))
            c.save()
            c.translate(x, y)
            c.drawPath(shape, fill)
            c.restore()
        }
    }

    private fun hash(i: Int, salt: Int): Float {
        var x = i * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFFFF) / 16777216f
    }
}
