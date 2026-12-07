package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import java.util.IdentityHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Every tab at once, two across, big enough to know each by its page, on one canvas. It comes out of the carousel
 * as if zooming out from the middle card ([g]: 0, still the carousel's card where it was; 1, the grid), the newest
 * nearest the thumb. Scroll it, tap a card to go to it, swipe one sideways to close it (the pill brings it back);
 * the cards after it slide up into its place.
 */
@SuppressLint("ViewConstructor")
class TabGrid(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    var onOpen: (Tab, RectF) -> Unit = { _, _ -> }
    var onClose: (Tab) -> Unit = {}
    var onPile: () -> Unit = {}
    /** How far out it has zoomed: 0, the carousel's middle card; 1, the grid. */
    var g = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A card drawn elsewhere (growing into its page). */
    var hidden: Tab? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    /** Where the dock's top edge is, in this view: cards fade out going under it. */
    var foot = 0f
        set(v) { if (field != v) { field = v; dirty = true; invalidate() } }
    /** "12 tabs", over the cards. */
    var title = ""

    private var items: List<Tab?> = emptyList()
    private var names = ArrayList<CharSequence>()
    private var pileCount = 0
    private var center = 0
    /** The carousel's middle card, in this view: where the zoom out starts. */
    private val anchorR = RectF()

    // ---- Layout ----

    private val side = 14 * d
    private val across = 12 * d
    private val nameH = 28 * d
    private val rowGap = 10 * d
    private val headH = 58 * d
    private var cw = 0f
    private var ch = 0f
    private var top0 = 0f
    private var topInset = 0f
    private var room = 0f
    private var maxScroll = 0f
    private var dirty = true
    private var scroll = 0f

    private fun layout() {
        dirty = false
        topInset = (rootWindowInsets?.getInsets(WindowInsets.Type.statusBars())?.top ?: 0) + 8 * d
        cw = (width - 2 * side - across) / 2f
        ch = cw * 1.22f
        val rows = (items.size + 1) / 2
        val contentH = headH + rows * (ch + nameH) + max(0, rows - 1) * rowGap
        val bottom = (if (foot > 0f) foot else height.toFloat()) - 6 * d
        room = bottom - topInset
        // A few tabs sit low, by the thumb; many scroll, the newest at the bottom.
        top0 = topInset + max(0f, room - contentH)
        maxScroll = max(0f, contentH - room)
        fades()
    }

    /** Where item [i] sits in the grid, before scrolling (its card, not its name). */
    private fun slot(i: Int, out: RectF) {
        val row = i / 2
        val col = i % 2
        val x = side + col * (cw + across)
        val y = top0 + headH + row * (ch + nameH + rowGap)
        out.set(x, y, x + cw, y + ch)
    }

    /** Where item [i] is on the screen now: gliding from where it was after a card was closed, scrolled, zoomed. */
    private fun rectOf(i: Int, out: RectF) {
        slot(i, out)
        val was = glideFrom[items[i] ?: PILE]
        if (was != null && glide.value < 1f) {
            val k = glide.value
            out.offset((was.left - out.left) * (1f - k), (was.top - out.top) * (1f - k))
        }
        out.offset(0f, -scroll)
    }

    /** The carousel's middle card is at [r] (this view's own coordinates): the zoom out starts from it. */
    fun anchor(r: RectF) { anchorR.set(r) }

    /** The card at ([x], [y]), or -1. */
    fun indexAt(x: Float, y: Float): Int = if (g < 0.5f) -1 else hit(x, y)

    /** Zooming in on [i] instead (it's the carousel's middle card now, at [r]). */
    fun refocus(i: Int, r: RectF) {
        if (i !in items.indices) return
        center = i
        anchorR.set(r)
        invalidate()
    }

    fun set(list: List<Tab?>, at: Int, pile: Int, first: Boolean) {
        if (width == 0) dirty = true else if (!dirty && !first && Motion.on) {
            // Where each card is now, so after a close the rest glide to their new places.
            glideFrom.clear()
            for (i in items.indices) { val r = RectF(); slot(i, r); glideFrom[items[i] ?: PILE] = r }
            glide.snap(0f); glide.to(1f)
        }
        items = list
        center = at.coerceIn(0, max(0, list.size - 1))
        pileCount = pile
        names.clear()
        for (t in list) names.add(t?.name ?: "Last week's tabs")
        namesFor = -1f
        swipeTab = null; swipe.snap(0f)
        if (width > 0) {
            layout()
            if (first) {
                val r = RectF(); slot(center, r)
                scroll = (r.bottom + nameH - (topInset + room)).coerceIn(0f, maxScroll)
            } else scroll = scroll.coerceIn(0f, maxScroll)
        }
        contentDescription = "Every tab. Tap one to go to it, swipe one sideways to close it"
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { dirty = true }

    // ---- Drawing ----

    private val art = CardArt(d)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = Retro.withAlpha(Retro.INK, 0.12f) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Retro.MUSTARD }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 13.5f * d; color = Retro.INK }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textSize = 28f * d; color = Retro.INK }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER; color = Retro.INK }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textAlign = Paint.Align.CENTER; color = Retro.DIM; textSize = 12f * d }
    private val r = RectF()
    private val fc = RectF()
    private val start = RectF()
    private val clock = Motion.Clock()
    /** The names cut to a card's width, once per width (not per frame). */
    private var namesFor = -1f
    private val cut = ArrayList<CharSequence>()

    // The top and the foot fade what scrolls past them (made once per size, never per frame).
    private val topFade = Paint().apply { blendMode = BlendMode.DST_OUT }
    private val footFade = Paint().apply { blendMode = BlendMode.DST_OUT }
    private fun fades() {
        val t0 = topInset - 28 * d
        topFade.shader = LinearGradient(0f, t0, 0f, topInset + 6 * d, Retro.withAlpha(0xff000000.toInt(), 1f), 0, Shader.TileMode.CLAMP)
        val f = if (foot > 0f) foot else height.toFloat()
        footFade.shader = LinearGradient(0f, f - 34 * d, 0f, f + 6 * d, 0, Retro.withAlpha(0xff000000.toInt(), 1f), Shader.TileMode.CLAMP)
    }

    private fun step(a: Float, b: Float, x: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    override fun onDraw(c: Canvas) {
        if (dirty) {
            layout()
            scroll = scroll.coerceIn(0f, maxScroll)
        }
        val dt = clock.dt()
        var moving = glide.step(dt, clock.nowMs) or swipe.step(dt, clock.nowMs) or back.step(dt, clock.nowMs)
        if (backing) { scroll = back.value; if (!moving) backing = false }
        if (flingV != 0f) {
            scroll += flingV * dt
            flingV *= exp(-3.4f * dt)
            if (abs(flingV) < 30 * d || scroll < 0f || scroll > maxScroll) flingV = 0f
            scroll = scroll.coerceIn(0f, maxScroll)
            moving = moving || flingV != 0f
        }
        swipeTab?.let { t -> if (abs(swipe.value) >= width * 0.98f) { swipeTab = null; swipe.snap(0f); onClose(t) } }
        if (items.isEmpty() || g <= 0f) { if (moving) postInvalidateOnAnimation() else clock.rest(); return }
        if (namesFor != cw) {
            namesFor = cw
            cut.clear()
            for (n in names) cut.add(TextUtils.ellipsize(n, label, cw - 4 * d, TextUtils.TruncateAt.END))
        }
        val faded = maxScroll > 0f
        val save = if (faded) c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null) else -1
        // Zooming out: every card starts where it would be if the grid were as big as the carousel's middle card.
        rectOf(center, fc)
        val s = if (cw > 0f) anchorR.width() / cw else 1f
        val gk = g
        val others = step(0.1f, 0.75f, gk)
        if (others > 0f && title.isNotEmpty()) {
            head.alpha = (255 * others).toInt()
            c.drawText(title, side + 6 * d, top0 + 36 * d - scroll, head)
        }
        for (i in items.indices) {
            rectOf(i, r)
            val mine = i == center
            if (mine) start.set(anchorR) else {
                val cx = anchorR.centerX() + (r.centerX() - fc.centerX()) * s
                val cy = anchorR.centerY() + (r.centerY() - fc.centerY()) * s
                start.set(cx - r.width() * s / 2, cy - r.height() * s / 2, cx + r.width() * s / 2, cy + r.height() * s / 2)
            }
            r.set(start.left + (r.left - start.left) * gk, start.top + (r.top - start.top) * gk,
                start.right + (r.right - start.right) * gk, start.bottom + (r.bottom - start.bottom) * gk)
            if (r.bottom < -40 * d || r.top > height) continue
            var a = if (mine) 1f else others
            val t = items[i]
            if (t != null && t === hidden) continue
            if (t != null && t === swipeTab) {
                r.offset(swipe.value, 0f)
                a *= (1f - abs(swipe.value) / (width * 0.75f)).coerceIn(0f, 1f)
            }
            if (a <= 0.01f) continue
            card(c, t, r, a)
            // Its name under it, one line.
            if (gk > 0.5f) {
                label.alpha = (255 * a * step(0.5f, 1f, gk)).toInt()
                val n = cut.getOrNull(i) ?: continue
                c.drawText(n, 0, n.length, r.left + 4 * d, r.bottom + 19 * d, label)
            }
        }
        if (faded) {
            c.drawRect(0f, 0f, width.toFloat(), topInset + 6 * d, topFade)
            val f = if (foot > 0f) foot else height.toFloat()
            c.drawRect(0f, f - 34 * d, width.toFloat(), height.toFloat(), footFade)
            c.restoreToCount(save)
        }
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    private fun card(c: Canvas, t: Tab?, r: RectF, a: Float) {
        val radius = 16 * d
        val save = if (a < 1f) c.saveLayerAlpha(r.left - 3 * d, r.top - 3 * d, r.right + 3 * d, r.bottom + 3 * d, (255 * a).toInt()) else -1
        if (t == null) {
            // Last week's tabs, folded: their count on glass.
            fill.color = Retro.SHEET
            c.drawRoundRect(r, radius, radius, fill)
            c.drawRoundRect(r, radius, radius, edge)
            ink.color = Retro.MUSTARD
            Glyphs.draw(c, Glyphs.G.LAYERS, r.centerX(), r.centerY() - 30 * d, 24 * d, ink)
            big.textSize = r.width() * 0.22f
            c.drawText("$pileCount", r.centerX(), r.centerY() + 14 * d, big)
            c.drawText("last week", r.centerX(), r.centerY() + 34 * d, small)
        } else {
            art.draw(c, t, r, radius, 0f)
            c.drawRoundRect(r, radius, radius, edge)
            if (t === Tabs.now) c.drawRoundRect(r, radius, radius, ring)
            if (t.isPrivate) {
                ink.color = Retro.TEAL
                Glyphs.draw(c, Glyphs.G.EYE, r.right - 16 * d, r.top + 16 * d, 14 * d, ink)
            }
        }
        if (save >= 0) c.restoreToCount(save)
    }

    // ---- Touch ----

    private val glideFrom = IdentityHashMap<Any, RectF>()
    private val glide = Motion.settle(1f)
    private val swipe = Motion.settle(0f)
    private var swipeTab: Tab? = null
    private val back = Motion.settle(0f)
    private var backing = false
    private var flingV = 0f
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var lastY = 0f
    private var mode = 0 // 0 undecided, 1 scrolling, 2 swiping a card aside
    private var downOn = -1
    private var vt: VelocityTracker? = null

    private fun hit(x: Float, y: Float): Int {
        for (i in items.indices) { rectOf(i, r); if (r.contains(x, y)) return i }
        return -1
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (g < 1f || items.isEmpty()) return g > 0f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (foot > 0f && e.y > foot) return false
                x0 = e.x; y0 = e.y; lastY = e.y; mode = 0
                flingV = 0f; backing = false
                downOn = hit(e.x, e.y)
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - x0; val dy = e.y - y0
                if (mode == 0) {
                    if (abs(dy) > slop && abs(dy) > abs(dx)) { mode = 1; lastY = e.y }
                    else if (abs(dx) > slop && abs(dx) > abs(dy) * 1.2f && downOn >= 0 && items[downOn] != null && swipeTab == null) {
                        mode = 2; swipeTab = items[downOn]; swipe.snap(0f)
                    }
                }
                if (mode == 1) {
                    val step = lastY - e.y
                    lastY = e.y
                    // Past an end it gives like rubber.
                    val out = scroll < 0f || scroll > maxScroll
                    scroll += if (out) step * 0.4f else step
                    invalidate()
                } else if (mode == 2) {
                    swipe.snap(dx)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    1 -> {
                        if (scroll < 0f || scroll > maxScroll) {
                            back.snap(scroll); back.to(scroll.coerceIn(0f, maxScroll)); backing = true
                        } else if (up) flingV = -vy
                        postInvalidateOnAnimation()
                    }
                    2 -> {
                        val dx = swipe.value
                        val away = up && (abs(dx) > cw * 0.5f || (abs(vx) > 900 * d && (vx > 0) == (dx > 0)))
                        swipe.snap(dx, if (away) vx else 0f)
                        if (away) { Buzz.buzz(this, Buzz.Kind.TICK); swipe.to(if (dx > 0) width.toFloat() else -width.toFloat()) }
                        else { swipe.to(0f); swipeTab.let { t -> postDelayed({ if (swipeTab === t && abs(swipe.value) < 1f) swipeTab = null }, 400) } }
                        postInvalidateOnAnimation()
                    }
                    else -> if (up && downOn >= 0 && hit(e.x, e.y) == downOn) {
                        Buzz.buzz(this, Buzz.Kind.TICK)
                        val t = items[downOn]
                        if (t == null) onPile() else { rectOf(downOn, r); onOpen(t, RectF(r)) }
                    }
                }
                mode = 0
            }
        }
        return true
    }

    private companion object {
        /** The pile's place among the cards, for gliding. */
        val PILE = Any()
    }
}
