package com.theprobyte.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * What the tabs sit on: always there, never a picture of a page. Four soft pools of light drift over the dark: the
 * biggest in the colour of the tab in the middle of the carousel (easing to the next as you slide), one in the colour
 * of the tab you're on, and two quiet house lights (teal and mustard), each a little richer than its colour (`vivid`), so
 * it reads through the frosted cards, under a fine grain, a little darker at the foot
 * where the dock sits. It moves for a while after something changes, then eases to still ([nudge] wakes it); its own
 * time slows with it, so waking never jumps. Nothing is made per frame: one round light, kept, drawn in each colour.
 */
class Ambient(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val light: Bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ALPHA_8).also { b ->
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = android.graphics.RadialGradient(SIZE / 2f, SIZE / 2f, SIZE / 2f,
            intArrayOf(Color.argb(255, 0, 0, 0), Color.argb(175, 0, 0, 0), Color.argb(70, 0, 0, 0), 0),
            floatArrayOf(0f, 0.3f, 0.62f, 1f), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, SIZE.toFloat(), SIZE.toFloat(), p)
    }
    private val pool = Paint(Paint.FILTER_BITMAP_FLAG)
    private val grain = Paint().apply { shader = Glass.noise(); alpha = 20 }
    private val foot = Paint()
    private var footFor = -1
    private val at = RectF()

    /** Each pool's colour now and where it's heading (eased, so a slide to another tab shifts the light softly). */
    private val now = intArrayOf(Retro.TEAL, Retro.MUSTARD, Retro.TEAL, Retro.MUSTARD)
    private val want = IntArray(4)
    private val strength = floatArrayOf(0.52f, 0.38f, 0.21f, 0.16f)
    private var first = true

    private val clock = Motion.Clock()
    /** Its own time, which runs only as fast as it's lively. */
    private var time = 0f
    private var lively = 0f
    private var wakeUntil = 0L

    /** The colours from the tab in the middle ([middle]) and the tab you're on ([current]). */
    fun tones(middle: Tab?, current: Tab?) {
        want[0] = vivid(middle?.let { tone(it) } ?: Retro.TEAL)
        want[1] = current?.let { vivid(tone(it)) } ?: want[0]
        want[2] = vivid(Retro.TEAL)
        want[3] = vivid(Retro.MUSTARD)
        if (first) { first = false; for (i in 0 until 4) now[i] = want[i] }
        nudge()
    }

    /** Something changed: it drifts again for a while. */
    fun nudge() {
        wakeUntil = android.os.SystemClock.uptimeMillis() + AWAKE_MS
        clock.rest()
        postInvalidateOnAnimation()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); nudge() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val dt = clock.dt().coerceAtMost(0.05f)
        val on = Motion.on && android.os.SystemClock.uptimeMillis() < wakeUntil
        // Eases up to its pace and back down to still, never stopping or starting at once.
        lively += ((if (on) 1f else 0f) - lively) * (1f - exp(-dt * 1.6f))
        if (!Motion.on) lively = 0f
        time += dt * lively
        var moving = lively > 0.004f
        // The colours ease toward the tabs' (about half a second).
        val ease = if (Motion.on) 1f - exp(-dt * 5f) else 1f
        for (i in 0 until 4) {
            if (now[i] != want[i]) {
                now[i] = mix(now[i], want[i], ease)
                if (closeTo(now[i], want[i])) now[i] = want[i]
                moving = true
            }
        }
        c.drawColor(Retro.BG)
        val t = time * 0.07f
        // Big, slow and off to the sides, so the middle (where the cards are) sits on a soft wash, not a spot.
        drawPool(c, 0, w * (0.30f + 0.16f * sin(t * 1.1f)), h * (0.28f + 0.07f * cos(t * 0.8f)), w * 1.25f)
        drawPool(c, 1, w * (0.78f + 0.12f * cos(t * 0.9f + 1f)), h * (0.52f + 0.09f * sin(t * 0.7f + 2f)), w * 1.0f)
        drawPool(c, 2, w * (0.12f + 0.10f * sin(t * 0.6f + 3f)), h * (0.70f + 0.06f * cos(t * 1.2f)), w * 0.9f)
        drawPool(c, 3, w * (0.88f + 0.08f * cos(t * 0.5f + 4f)), h * (0.12f + 0.05f * sin(t * 1.3f + 1f)), w * 0.8f)
        // Darker toward the foot, where the dock is, so its buttons sit on calm glass.
        if (footFor != height) {
            footFor = height
            foot.shader = android.graphics.LinearGradient(0f, h * 0.62f, 0f, h, 0, Retro.withAlpha(Retro.BG, 0.6f),
                android.graphics.Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, h * 0.62f, w, h, foot)
        c.drawRect(0f, 0f, w, h, grain)
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    private fun drawPool(c: Canvas, i: Int, x: Float, y: Float, size: Float) {
        pool.color = Retro.withAlpha(now[i], strength[i])
        at.set(x - size / 2f, y - size / 2f, x + size / 2f, y + size / 2f)
        c.drawBitmap(light, null, at, pool)
    }

    private fun mix(a: Int, b: Int, k: Float): Int {
        fun ch(s: Int) = ((a shr s and 0xff) + ((b shr s and 0xff) - (a shr s and 0xff)) * k).toInt().coerceIn(0, 255) shl s
        return (0xff shl 24) or ch(16) or ch(8) or ch(0)
    }

    private fun closeTo(a: Int, b: Int) =
        kotlin.math.abs((a shr 16 and 0xff) - (b shr 16 and 0xff)) <= 2 && kotlin.math.abs((a shr 8 and 0xff) - (b shr 8 and 0xff)) <= 2 &&
            kotlin.math.abs((a and 0xff) - (b and 0xff)) <= 2

    private val hsv = FloatArray(3)

    /** A tab's colour: its page's own (its theme-color) when that has colour to it, else its site's from the ring. */
    private fun tone(t: Tab): Int {
        val c = t.tint
        if (c != 0) {
            Color.colorToHSV(c, hsv)
            if (hsv[1] > 0.25f && hsv[2] > 0.3f) return c or (0xff shl 24)
        }
        if (t.blank) return Retro.TEAL
        return Retro.RING[(Address.site(Address.host(t.url)).hashCode() and 0x7fffffff) % Retro.RING.size]
    }

    /** [c] a little richer and brighter, so the light reads through the cards' frosted glass. */
    private fun vivid(c: Int): Int {
        Color.colorToHSV(c, hsv)
        hsv[1] = (hsv[1] * 1.2f).coerceAtMost(1f)
        hsv[2] = maxOf(hsv[2], 0.78f)
        return Color.HSVToColor(hsv)
    }

    private companion object {
        const val SIZE = 96
        /** How long it drifts after a change before easing to still. */
        const val AWAKE_MS = 14_000L
    }
}
