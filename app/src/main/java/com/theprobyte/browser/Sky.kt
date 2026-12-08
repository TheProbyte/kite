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
 * night), clouds drifting by day, the sun or a crescent moon in the corner. With Chime on the phone, the weather outside
 * too ([Outside]): grey and heavier clouds, drizzle, rain, a storm's darker rain, snow or fog. It drifts a few seconds after it shows
 * ([go], then easing to still and drawing nothing more), only while its screen is on
 * top and the phone allows animation; everything in it is worked out from the time, so nothing is made as it draws.
 * It's drawn once into a node, and that node again small and blurred for the frosted glass over it ([Frost]).
 */
@SuppressLint("ViewConstructor")
class Sky(ctx: Context, private val screen: Screen, private val live: () -> Boolean = { true }) : View(ctx) {
    private val d = resources.displayMetrics.density
    /** The whole sky, fading in the first time it shows. */
    private val shown = Motion.bloom(0f)
    private val clock = Motion.Clock()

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

    /** Its own time, which runs only while it's lively and slows to a stop with it, so waking never jumps. */
    private var time = (SystemClock.uptimeMillis() % 100_000L) / 1000f
    /** How lively it is (1 drifting, 0 still), easing toward [awake]. */
    private var pace = 1f
    /** Until when it drifts: a few seconds after it shows, then it eases to still and draws nothing more. */
    private var awakeUntil = SystemClock.uptimeMillis() + AWAKE_MS

    /** Shown again: it drifts a few seconds, then eases to still. */
    fun go() { awakeUntil = SystemClock.uptimeMillis() + AWAKE_MS; clock.rest(); postInvalidateOnAnimation() }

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
        val awake = SystemClock.uptimeMillis() < awakeUntil
        pace += ((if (awake) 1f else 0f) - pace) * (1f - kotlin.math.exp(-1.6f * dt))
        if (!awake && pace < 0.01f) pace = 0f
        time += dt * pace
        val t = time
        val a = if (on) shown.value.coerceIn(0f, 1f) else 0f
        if (c.isHardwareAccelerated) {
            skyNode.setPosition(0, 0, width, height)
            val sc = skyNode.beginRecording()
            sky(sc, t, a)
            skyNode.endRecording()
            c.drawRenderNode(skyNode)
            frost.update(skyNode)
        } else sky(c, t, a)
        val alive = on && Motion.on && isShown && screen.host.top() === screen && live() && pace > 0f
        if (alive || b) postInvalidateOnAnimation() else clock.rest()
    }

    private fun sky(c: Canvas, t: Float, a: Float) {
        if (a <= 0.004f) return
        val h = hour
        val w = Outside.now()
        // How grey it is, how much of the sun, moon and stars shows through, and how many clouds.
        val grey = when (w) { Outside.Kind.CLOUD -> 0.55f; Outside.Kind.FOG -> 0.6f; Outside.Kind.DRIZZLE -> 0.45f
            Outside.Kind.RAIN -> 0.6f; Outside.Kind.SNOW -> 0.4f; Outside.Kind.STORM -> 0.85f; else -> 0f }
        val through = when (w) { null, Outside.Kind.CLEAR, Outside.Kind.PARTLY -> 1f; Outside.Kind.CLOUD -> 0.3f
            Outside.Kind.DRIZZLE -> 0.3f; else -> 0.12f }
        val many = when (w) { Outside.Kind.CLEAR -> 1; null, Outside.Kind.PARTLY -> 3; Outside.Kind.FOG -> 2
            Outside.Kind.DRIZZLE, Outside.Kind.SNOW -> 4; Outside.Kind.CLOUD, Outside.Kind.RAIN -> 5; Outside.Kind.STORM -> 6 }
        val night = NIGHT
        val dawn = DAWN
        val noon = NOON
        val dusk = DUSK
        val tone = when {
            h < 4.5f -> night
            h < 6.5f -> Retro.blend(night, dawn, (h - 4.5f) / 2f)
            h < 9f -> Retro.blend(dawn, noon, (h - 6.5f) / 2.5f)
            h < 16.5f -> noon
            h < 19f -> Retro.blend(noon, dusk, (h - 16.5f) / 2.5f)
            h < 21.5f -> Retro.blend(dusk, night, (h - 19f) / 2.5f)
            else -> night
        }
        val dark = when { h < 5f || h > 21f -> 1f; h < 7f -> (7f - h) / 2f; h > 19f -> (h - 19f) / 2f; else -> 0f }
        val overcast = if (w == Outside.Kind.STORM) STORM_GREY else OVERCAST
        wash(c, Retro.blend(tone, Retro.blend(overcast, night, dark * 0.6f), grey), 0.34f * a)
        if (dark > 0f) {
            stars(c, t, a * dark * through, 46, 0.5f)
            moon(c, a * dark * through, width * 0.82f, height * 0.09f)
        }
        if (dark < 1f) {
            val warm = Retro.blend(SUNSET, SUN, if (h in 7f..17f) 1f else 0.4f)
            soft(c, width * 0.84f, height * 0.08f, 120 * d, warm, 0.14f * a * (1f - dark) * through)
            dot.color = Retro.withAlpha(Retro.blend(warm, Color.WHITE, 0.3f), 0.8f * a * (1f - dark) * through)
            c.drawCircle(width * 0.84f, height * 0.08f, 18 * d, dot)
        }
        // Clouds by day, and by night too once it's grey (dimmer then).
        val clouded = (1f - dark) + dark * grey * 0.7f
        if (clouded > 0f) drift(c, t, a * clouded, many, Retro.INK, 0.045f + 0.035f * grey, 0.2f + 0.12f * grey)
        when (w) {
            Outside.Kind.DRIZZLE -> rain(c, t, a, 40, 9 * d, 300 * d, 0.26f)
            Outside.Kind.RAIN -> rain(c, t, a, 70, 16 * d, 620 * d, 0.34f)
            Outside.Kind.STORM -> rain(c, t, a, 96, 21 * d, 780 * d, 0.4f)
            Outside.Kind.SNOW -> snow(c, t, a, 54)
            Outside.Kind.FOG -> fog(c, t, a)
            else -> {}
        }
    }

    private val drop = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val fogBand = Paint()
    private var fogFor = 0
    private val fogAt = android.graphics.Matrix()

    /** Rain falling a little aslant, each drop at its own speed, fading out down the screen. */
    private fun rain(c: Canvas, t: Float, a: Float, n: Int, len: Float, speed: Float, strength: Float) {
        val reach = height * 0.78f
        drop.strokeWidth = (if (len < 10 * d) 1f else 1.3f) * d
        for (i in 0 until n) {
            val sp = speed * (0.8f + 0.4f * hash(i, 22))
            val y = (t * sp + hash(i, 23) * reach) % reach
            val x = hash(i, 21) * (width + 80 * d) - y * 0.16f
            val fade = 1f - y / reach
            drop.color = Retro.withAlpha(Retro.INK, a * strength * fade * (0.55f + 0.45f * hash(i, 24)))
            c.drawLine(x, y, x - len * 0.16f, y + len, drop)
        }
    }

    /** Snow drifting down slowly, swaying, fading lower down. */
    private fun snow(c: Canvas, t: Float, a: Float, n: Int) {
        val reach = height * 0.8f
        for (i in 0 until n) {
            val sp = (22f + 26f * hash(i, 32)) * d
            val y = (t * sp + hash(i, 33) * reach) % reach
            val x = hash(i, 31) * width + 12 * d * sin(t * (0.5f + 0.5f * hash(i, 34)) + i)
            dot.color = Retro.withAlpha(Color.WHITE, a * 0.85f * (1f - 0.7f * y / reach) * (0.55f + 0.45f * hash(i, 35)))
            c.drawCircle(x, y, (1.6f + 1.8f * hash(i, 36)) * d, dot)
        }
    }

    /** Fog: soft pale bands across the sky, slowly rising and falling. */
    private fun fog(c: Canvas, t: Float, a: Float) {
        if (fogFor != height) {
            fogFor = height
            fogBand.shader = LinearGradient(0f, 0f, 0f, 1f, intArrayOf(Color.TRANSPARENT, Color.WHITE, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        }
        val band = 90 * d
        for (i in 0 until 3) {
            val y = height * (0.1f + 0.16f * i) + 10 * d * sin(t * 0.12f + i * 2f)
            fogAt.setScale(1f, band); fogAt.postTranslate(0f, y)
            fogBand.shader.setLocalMatrix(fogAt)
            fogBand.alpha = (255 * a * (0.07f + 0.025f * sin(t * 0.2f + i))).toInt().coerceIn(0, 255)
            c.drawRect(0f, y, width.toFloat(), y + band, fogBand)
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
        soft(c, x, y, 90 * d, MOONGLOW, 0.1f * a)
        // The dark side only just there (as earthshine), so the sky shows through it: never a hole.
        dot.color = Retro.withAlpha(MOONLIGHT, 0.06f * a)
        c.drawCircle(x, y, r, dot)
        val at = x * 31f + y * 7f + r
        if (at != moonAt) {
            moonAt = at
            moonLit.reset(); moonBite.reset()
            moonLit.addCircle(x, y, r, Path.Direction.CW)
            moonBite.addCircle(x + r * 0.47f, y - r * 0.3f, r * 0.86f, Path.Direction.CW)
            moonLit.op(moonBite, Path.Op.DIFFERENCE)
        }
        dot.color = Retro.withAlpha(MOONLIGHT, 0.9f * a)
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

    private companion object {
        val OVERCAST = Color.parseColor("#59636F")
        val STORM_GREY = Color.parseColor("#2F3540")
        val NIGHT = Color.parseColor("#2A2F6E")
        val DAWN = Color.parseColor("#D9725C")
        val NOON = Color.parseColor("#3C8DB5")
        val DUSK = Color.parseColor("#B4558A")
        val SUNSET = Color.parseColor("#F08A4B")
        val SUN = Color.parseColor("#F6C453")
        val MOONGLOW = Color.parseColor("#9FB4E8")
        val MOONLIGHT = Color.parseColor("#F4EBD8")
        /** How long it drifts after showing before it eases to still. */
        const val AWAKE_MS = 6000L
    }

    private fun hash(i: Int, salt: Int): Float {
        var x = i * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        return (x and 0xFFFFFF) / 16777216f
    }
}

/**
 * The weather outside, as Chime (the sibling clock) last heard it: read from Chime on the phone, only when it's there
 * (it answers only Kite signed with its key). Kite itself asks nothing of the internet for it.
 */
object Outside {
    enum class Kind { CLEAR, PARTLY, CLOUD, FOG, DRIZZLE, RAIN, SNOW, STORM }

    @Volatile private var kind: Kind? = null
    /** Screenshots: a made-up sky. */
    @Volatile var demo: Kind? = null
    private var askedAt = 0L
    private val URI = android.net.Uri.parse("content://com.theprobyte.clock.pane/weather")

    fun now(): Kind? = demo ?: kind

    /** Reads it from Chime again in the background (at most every 10 minutes); [changed] hears, on the main thread, if it did. */
    fun ask(ctx: Context, changed: () -> Unit) {
        if (demo != null) return
        val ms = SystemClock.elapsedRealtime()
        if (askedAt != 0L && ms - askedAt < 10 * 60_000L) return
        askedAt = ms
        val app = ctx.applicationContext
        Thread {
            var k: Kind? = null
            try {
                app.contentResolver.query(URI, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) k = try { Kind.valueOf(c.getString(0)) } catch (e: Exception) { null }
                }
            } catch (e: Exception) { }
            if (k != kind) {
                kind = k
                android.os.Handler(android.os.Looper.getMainLooper()).post(changed)
            }
        }.start()
    }
}
