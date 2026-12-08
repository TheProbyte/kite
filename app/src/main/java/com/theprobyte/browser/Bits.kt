package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout

/** Children in rows that wrap, like words: chips under a note's title, swatches, label pills. */
class Flow(ctx: Context, private val gapX: Int, private val gapY: Int) : ViewGroup(ctx) {
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val maxW = MeasureSpec.getSize(wSpec) - paddingLeft - paddingRight
        var x = 0
        var y = 0
        var rowH = 0
        var widest = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += rowH + gapY; rowH = 0 }
            x += c.measuredWidth + gapX
            widest = maxOf(widest, x - gapX)
            rowH = maxOf(rowH, c.measuredHeight)
        }
        val h = if (childCount == 0) 0 else y + rowH
        setMeasuredDimension(if (MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(wSpec) else widest + paddingLeft + paddingRight,
            h + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += rowH + gapY; rowH = 0 }
            c.layout(paddingLeft + x, paddingTop + y, paddingLeft + x + c.measuredWidth, paddingTop + y + c.measuredHeight)
            x += c.measuredWidth + gapX
            rowH = maxOf(rowH, c.measuredHeight)
        }
    }
}

/** A small glass chip: a line drawing and a few words ("Sat, 10:00 am", a label). Tappable when given [onTap]. */
@SuppressLint("ViewConstructor")
class Chip(ctx: Context, words: String, private val glyph: Glyphs.G?, private val dot: Int = 0, onTap: ((View) -> Unit)? = null) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val lens = Lens(d)
    override val touch get() = lens.touch
    private val text = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.body; textSize = 13.5f * d; color = Retro.withAlpha(Retro.INK, 0.86f) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    var words: String = words
        set(v) { field = v; requestLayout(); invalidate() }
    /** A time gone by (an overdue reminder): words and drawing in brick ([Retro.BRICK]). */
    var past = false
        set(v) { field = v; text.color = if (v) Retro.BRICK else Retro.withAlpha(Retro.INK, 0.86f); invalidate() }

    init {
        if (onTap != null) {
            Ui.pressable(this, 0.94f)
            setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onTap(it) }
        }
    }

    private fun lead() = if (glyph != null || dot != 0) 22 * d else 0f

    override fun onMeasure(w: Int, h: Int) =
        setMeasuredDimension((12 * d + lead() + text.measureText(words) + 13 * d).toInt(), (32 * d).toInt())

    override fun onDraw(c: Canvas) {
        lens.setBounds(0, 0, width, height)
        lens.draw(c)
        val cy = height / 2f
        if (glyph != null) {
            ink.color = if (dot != 0) dot else if (past) Retro.BRICK else Retro.withAlpha(Retro.INK, 0.8f)
            ink.strokeWidth = 1.7f * d
            Glyphs.draw(c, glyph, 12 * d + 8 * d, cy, 15 * d, ink)
        } else if (dot != 0) {
            ink.style = Paint.Style.FILL
            ink.color = dot
            c.drawCircle(12 * d + 5 * d, cy, 4 * d, ink)
        }
        c.drawText(words, 12 * d + lead(), cy + text.textSize * 0.35f, text)
    }
}

/** A round tick box: a ring, or filled teal with a check that draws itself in when ticked. */
class CheckCircle(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spring = Motion.press(0f)
    private var run: Motion.Runner? = null
    var checked = false
        private set
    /** In a numbered list: "3." in place of the circle (dimmed once ticked). */
    var number: String? = null
        set(v) { if (field != v) { field = v; invalidate() } }

    fun set(on: Boolean, animate: Boolean) {
        if (on == checked && animate && spring.value == (if (on) 1f else 0f)) return
        checked = on
        run?.cancel()
        if (!animate || !Motion.on) { spring.snap(if (on) 1f else 0f); invalidate(); return }
        spring.to(if (on) 1f else 0f)
        run = Motion.run(this, spring, { invalidate() })
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((40 * d).toInt(), (40 * d).toInt())

    override fun onDraw(c: Canvas) {
        val k = spring.value.coerceIn(0f, 1.2f)
        val cx = width / 2f
        val cy = height / 2f
        number?.let { n ->
            p.style = Paint.Style.FILL
            p.typeface = Fonts.mono
            p.textSize = 15 * d
            p.textAlign = Paint.Align.CENTER
            p.color = Retro.blend(Retro.withAlpha(Retro.INK, 0.75f), Retro.withAlpha(Retro.TEAL, 0.9f), k.coerceIn(0f, 1f))
            c.drawText(n, cx, cy + 5 * d, p)
            return
        }
        val r = 10.5f * d
        p.style = Paint.Style.STROKE
        p.strokeWidth = 1.6f * d
        p.color = Retro.withAlpha(Retro.INK, 0.45f * (1f - k.coerceAtMost(1f)))
        c.drawCircle(cx, cy, r, p)
        if (k > 0.01f) {
            p.style = Paint.Style.FILL
            p.color = Retro.TEAL
            c.drawCircle(cx, cy, r * (0.6f + 0.4f * k), p)
            p.color = Retro.BG
            p.strokeWidth = 2.4f * d
            Glyphs.drawCheck(c, cx, cy, 15 * d, p, k.coerceIn(0f, 1f))
        }
    }
}

/**
 * A round glass button that's held, not tapped (moving a note to the trash): a ring fills around it
 * while you hold; let go early and it drains, with a word on how to use it.
 */
@SuppressLint("ViewConstructor")
class HoldRound(ctx: Context, private val glyph: Glyphs.G, private val accent: Int, private val ms: Long, private val hint: () -> Unit,
                private val onArmed: () -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val lens = Lens(d)
    override val touch get() = lens.touch
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    private var k = 0f
    private var start = 0L
    private var holding = false
    var size = 52
    private val tick = object : Runnable {
        override fun run() {
            if (!holding) return
            k = ((System.currentTimeMillis() - start - 120L).toFloat() / ms).coerceIn(0f, 1f)
            invalidate()
            if (k >= 1f) {
                holding = false
                Buzz.buzz(this@HoldRound, Buzz.Kind.LONG)
                onArmed()
                drainLater()
            } else postOnAnimation(this)
        }
    }

    init { post { if (contentDescription == null) contentDescription = Glyphs.said(glyph) } }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((size * d).toInt(), (size * d).toInt())

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drainRun?.cancel(); drainRun = null
                holding = true; start = System.currentTimeMillis()
                Motion.squeeze(this, 0.9f); Press.light(this, e.x, e.y, true)
                Buzz.buzz(this, Buzz.Kind.SOFT)
                postOnAnimation(tick)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                Motion.squeeze(this, 1f); Press.light(this, e.x, e.y, false)
                if (holding) {
                    holding = false
                    if (e.actionMasked == MotionEvent.ACTION_UP && k < 0.3f) hint()
                    drainLater()
                }
            }
        }
        return true
    }

    private var drainRun: Motion.Runner? = null

    /** Let go early: what was filled drains back on a spring, from where it got to. */
    private fun drainLater() {
        drainRun?.cancel()
        val s = Motion.settle(k)
        s.to(0f)
        drainRun = Motion.run(this, s, { v -> k = v.coerceAtLeast(0f); invalidate() }) { drainRun = null }
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val rad = minOf(cx, cy)
        lens.setBounds((cx - rad).toInt(), (cy - rad).toInt(), (cx + rad).toInt(), (cy + rad).toInt())
        lens.lit = k
        lens.draw(c)
        ink.color = Retro.blend(Retro.INK, Lens.on(accent), k)
        ink.strokeWidth = 2.1f * d
        Glyphs.draw(c, glyph, cx, cy, 22 * d, ink)
        if (k > 0.01f) {
            ring.strokeWidth = 2.5f * d
            ring.color = accent
            r.set(cx - rad + 2 * d, cy - rad + 2 * d, cx + rad - 2 * d, cy + rad - 2 * d)
            c.drawArc(r, -90f, 360f * k, false, ring)
        }
    }
}

/** The note's colour across its whole page, a little richer at the top (tinted glass, not a spot of light). */
class NoteGlow(private val d: Float) : android.graphics.drawable.Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var madeFor = 0
    private var madeW = 0
    private var madeH = 0
    var color = 0
        set(v) { if (v != field) { field = v; invalidateSelf() } }

    override fun draw(c: Canvas) {
        val w = bounds.width()
        if (color == 0 || w == 0) return
        if (madeFor != color || madeW != w || madeH != bounds.height()) {
            madeFor = color; madeW = w; madeH = bounds.height()
            // The whole page in the note's colour, a little richer at the top.
            val h = bounds.height().toFloat().coerceAtLeast(1f)
            p.shader = android.graphics.LinearGradient(0f, 0f, 0f, h,
                intArrayOf(Retro.withAlpha(color, 0.34f), Retro.withAlpha(color, 0.24f), Retro.withAlpha(color, BOTTOM), Retro.withAlpha(color, BOTTOM)),
                floatArrayOf(0f, 0.45f, 0.72f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(bounds, p)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    companion object {
        private const val BOTTOM = 0.2f
        /** What the bottom of the page looks like over the screen's colour: the dock sits on it. 0 with no colour. */
        fun ground(color: Int) = if (color == 0) 0 else Retro.blend(Retro.BG, color, BOTTOM)
    }
}

/** A path for a rounded rectangle, made once and reused. */
fun Path.round(r: RectF, rad: Float) { reset(); addRoundRect(r, rad, rad, Path.Direction.CW) }

/** An empty place's mark: its glyph in a soft round well, breathing in once when it appears. */
class EmptyMark(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val well = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grow = Motion.bloom(1f)
    private var run: Motion.Runner? = null
    var glyph = Glyphs.G.NOTE
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A mark that makes something (an empty room's): lit in the accent, a small + on it, pressed like a button. */
    var asks = false
        set(v) { field = v; if (v) Ui.pressable(this, 0.9f); invalidate() }

    /** Swells into place (on the bloom spring). */
    fun breathe() {
        run?.cancel()
        if (!Motion.on) { grow.snap(1f); invalidate(); return }
        grow.snap(0.82f)
        grow.to(1f)
        run = Motion.run(this, grow, { invalidate() })
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (96 * d).toInt())

    override fun onDraw(c: Canvas) {
        val k = grow.value
        val cx = width / 2f
        val cy = height / 2f
        c.save()
        c.scale(k, k, cx, cy)
        well.style = Paint.Style.FILL
        well.color = Retro.withAlpha(Retro.INK, 0.045f)
        c.drawCircle(cx, cy, 38 * d, well)
        well.style = Paint.Style.STROKE
        well.strokeWidth = 1f * d
        well.color = Retro.withAlpha(Retro.INK, 0.08f)
        c.drawCircle(cx, cy, 38 * d, well)
        if (asks) {
            well.style = Paint.Style.FILL
            well.color = Retro.withAlpha(Retro.MUSTARD, 0.13f)
            c.drawCircle(cx, cy, 38 * d, well)
            well.style = Paint.Style.STROKE
            well.color = Retro.withAlpha(Retro.MUSTARD, 0.45f)
            c.drawCircle(cx, cy, 38 * d, well)
        }
        line.color = if (asks) Retro.INK else Retro.withAlpha(Retro.DIM, 0.9f)
        line.strokeWidth = 1.8f * d
        Glyphs.draw(c, glyph, cx, cy, 34 * d, line)
        if (asks) {
            // The small + at its lower right says a tap makes one.
            val bx = cx + 27 * d; val by = cy + 27 * d
            well.style = Paint.Style.FILL
            well.color = Retro.MUSTARD
            c.drawCircle(bx, by, 12 * d, well)
            line.color = Lens.on(Retro.MUSTARD)
            line.strokeWidth = 2f * d
            Glyphs.draw(c, Glyphs.G.PLUS, bx, by, 14 * d, line)
        }
        c.restore()
    }
}

/**
 * Where something new is made, among what's there (a new alarm beside the cards, a city under the cities):
 * a dashed outline of a card with a mustard + and its words. As tall as the card beside it.
 */
@android.annotation.SuppressLint("ViewConstructor")
class AddTile(ctx: Context, private val words: String, onTap: (View) -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textAlign = Paint.Align.CENTER }
    private val r = RectF()
    private val dash = android.graphics.DashPathEffect(floatArrayOf(6f * d, 5f * d), 0f)
    /** Laid out across (a short line, + then the words) rather than + over the words. */
    var across = false
    var least = 0

    init {
        contentDescription = words
        Ui.pressable(this, 0.95f)
        setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onTap(it) }
    }

    override fun onMeasure(w: Int, h: Int) {
        val want = if (least > 0) least else ((if (across) 64 else 104) * d).toInt()
        val hh = if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY) MeasureSpec.getSize(h) else want
        setMeasuredDimension(MeasureSpec.getSize(w), hh)
    }

    override fun onDraw(c: Canvas) {
        val inset = 1f * d
        r.set(inset, inset, width - inset, height - inset)
        val rad = minOf(22 * d, height / 2f)
        fill.color = Retro.withAlpha(Retro.INK, 0.025f)
        c.drawRoundRect(r, rad, rad, fill)
        edge.strokeWidth = 1.3f * d
        edge.pathEffect = dash
        edge.color = Retro.withAlpha(Retro.INK, 0.22f)
        c.drawRoundRect(r, rad, rad, edge)
        text.textSize = 14.5f * d
        text.color = Retro.INK
        val tw = text.measureText(words)
        val (px, py) = if (across) (width / 2f - tw / 2f - 8 * d) to height / 2f else width / 2f to height / 2f - 12 * d
        fill.color = Retro.MUSTARD
        c.drawCircle(px, py, 15 * d, fill)
        ink.color = Lens.on(Retro.MUSTARD)
        ink.strokeWidth = 2.2f * d
        Glyphs.draw(c, Glyphs.G.PLUS, px, py, 17 * d, ink)
        if (across) c.drawText(words, px + 23 * d + tw / 2f, py + 5 * d, text)
        else c.drawText(words, width / 2f, py + 38 * d, text)
    }
}

/**
 * What there is to know about something, for the top of a menu opened by holding it (as Pane's widgets
 * do): a title, a line under it, and facts two across, each its value over a quiet word.
 */
object Facts {
    fun view(ctx: Context, title: String, sub: String?, facts: List<Pair<String, String>>, accent: Int = Retro.MUSTARD): View {
        val d = ctx.resources.displayMetrics.density
        val box = Ui.vbox(ctx)
        box.setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
        box.addView(Ui.text(ctx, title, 17f, Fonts.bodyMedium, Retro.INK).apply { fontFeatureSettings = "tnum"; maxLines = 2 })
        if (!sub.isNullOrEmpty()) box.addView(Ui.text(ctx, sub, 13f, Fonts.body, accent).apply { fontFeatureSettings = "tnum"; maxLines = 2 }, Ui.lp(top = (1 * d).toInt()))
        for (pair in facts.chunked(2)) {
            val line = Ui.hbox(ctx)
            for ((value, word) in pair) {
                val cell = Ui.vbox(ctx)
                cell.addView(Ui.text(ctx, value, 16f, Fonts.bodyMedium, Retro.INK).apply { fontFeatureSettings = "tnum"; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
                cell.addView(Ui.text(ctx, word, 11.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
                line.addView(cell, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            }
            if (pair.size == 1) line.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
            box.addView(line, Ui.lp(top = (10 * d).toInt()))
        }
        box.contentDescription = title + ". " + (sub?.let { "$it. " } ?: "") + facts.joinToString(". ") { "${it.second} ${it.first}" }
        return box
    }
}

/**
 * Numbers that change in place without moving: every digit drawn in a cell as wide as the widest digit
 * (Fraunces' figures aren't all one width, so tabular figures alone still let a ticking time shift about).
 * Measured once per size and face; nothing is made as it draws.
 */
/** Ticks drawing themselves in round a dial. */
object Ticks {
    private const val WIDE = 16f
    /** How far in tick [i] of 60 is when the dial's arrival is at [v] (0 → 1): a soft wave going round, each easing in. */
    fun arrive(v: Float, i: Int): Float {
        val x = ((v * (60f + WIDE) - i) / WIDE).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}

class Cells {
    private val widths = FloatArray(10)
    private val one = CharArray(1)
    private var forSize = -1f
    private var forFace: android.graphics.Typeface? = null
    private var cell = 0f

    private fun fit(p: android.graphics.Paint) {
        if (p.textSize == forSize && p.typeface === forFace) return
        forSize = p.textSize; forFace = p.typeface
        cell = 0f
        for (i in 0..9) { one[0] = '0' + i; widths[i] = p.measureText(one, 0, 1); cell = maxOf(cell, widths[i]) }
    }

    /** How wide [n] letters of [b] are, drawn in cells. */
    fun width(p: android.graphics.Paint, b: CharArray, n: Int): Float {
        fit(p)
        var w = 0f
        for (i in 0 until n) w += if (b[i] in '0'..'9') cell else p.measureText(b, i, 1)
        return w
    }

    /** Draws [n] letters of [b] from [x] (the paint left-aligned); returns where it ended. */
    fun draw(c: android.graphics.Canvas, p: android.graphics.Paint, b: CharArray, n: Int, x: Float, y: Float): Float {
        fit(p)
        var at = x
        for (i in 0 until n) {
            val ch = b[i]
            if (ch in '0'..'9') {
                c.drawText(b, i, 1, at + (cell - widths[ch - '0']) / 2f, y, p)
                at += cell
            } else {
                c.drawText(b, i, 1, at, y, p)
                at += p.measureText(b, i, 1)
            }
        }
        return at
    }
}
