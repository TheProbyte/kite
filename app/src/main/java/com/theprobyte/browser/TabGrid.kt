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
import kotlin.math.sin
import kotlin.math.PI

/**
 * Every tab at once, two across, big enough to know each by its page, on one canvas. It comes out of the carousel
 * as if zooming out from the middle card ([g]: 0, still the carousel's card where it was; 1, the grid), the newest
 * nearest the thumb. Scroll it, tap a card to go to it, swipe one sideways to close it (the pill brings it back);
 * the cards after it slide up into its place. Hold a card and it lifts: drag it to put it somewhere else (the rest
 * make room as it goes, and the page scrolls at the ends), or let go where it is for its menu. Drop a tab onto the
 * middle of another, as in Edge, and they become a group ([Group]): one card, its tabs in a square of four; a tab
 * dropped onto a group's card joins it. Tap a group to open it: its tabs alone ([grouped] off), the same way.
 */
@SuppressLint("ViewConstructor")
class TabGrid(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    var onOpen: (Tab, RectF) -> Unit = { _, _ -> }
    var onClose: (Tab) -> Unit = {}
    var onPile: () -> Unit = {}
    /** The tabs in the order they were dragged into. */
    var onReorder: (List<Tab>) -> Unit = {}
    /** A card held and let go without moving: its menu, by the card at the rect given. */
    var onHold: (Tab, RectF) -> Unit = { _, _ -> }
    /** A group's card tapped (it's at the rect given). */
    var onGroup: (Group, RectF) -> Unit = { _, _ -> }
    /** A tab dropped onto another (or onto a group's card). */
    var onJoin: (Tab, Tab) -> Unit = { _, _ -> }
    /** The title tapped (inside a group: to rename it), or null when the title is only words. */
    var onTitle: (() -> Unit)? = null
    /** Inside a group, a tap on no card (and not the title): back to every tab. */
    var onOff: () -> Unit = {}
    /** Tabs in a group show as their group's card (the grid of everything); off inside a group. */
    var grouped = true
    /** The title's colour (a group's, inside it), or 0 for the usual. */
    var titleTone = 0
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

    private var items: MutableList<Tab?> = ArrayList()
    /** Each group's tabs, for its card (worked out once per list, never per frame). */
    private val groupTabs = IdentityHashMap<Group, List<Tab>>()
    /** Cards new to the list, fading in as the rest glide. */
    private val appearing = IdentityHashMap<Any, Boolean>()

    /** A card no longer in the list, drawn on as it goes: faded where it was, or shrinking into a group's card. */
    private class Ghost(val t: Tab, val from: RectF, val group: Group?, val tabs: List<Tab>?)
    private val ghosts = ArrayList<Ghost>()
    /** The group whose card the ghosts shrink into (a group closing), or null: they fade where they are. */
    private var ghostInto: Group? = null

    /** Whether item [t] is drawn as its group's card. */
    private fun asGroup(t: Tab?) = grouped && t?.group != null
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

    /**
     * The cards to show. With [from] (a group's card opening, in this view), every new card grows out of there;
     * otherwise cards already shown glide to their new places and new ones fade in.
     */
    fun set(list: List<Tab?>, at: Int, pile: Int, first: Boolean, from: RectF? = null, fresh: Boolean = false, scrollAt: Float = -1f,
            grouped: Boolean = this.grouped, into: Group? = null) {
        appearing.clear()
        ghosts.clear()
        ghostInto = into
        // A group opening or closing: what's leaving is drawn on, going (as it was: a group's card stays one).
        if ((from != null || into != null) && width > 0 && !dirty && Motion.on) {
            for (i in items.indices) {
                val t = items[i] ?: continue
                val r = RectF(); rectOf(i, r)
                val g = if (asGroup(t)) t.group else null
                ghosts.add(Ghost(t, r, g, g?.let { groupTabs[it] }))
            }
        }
        this.grouped = grouped
        if (width == 0) dirty = true else if (!dirty && !first && Motion.on) {
            // Where each card is now, so after a close the rest glide to their new places.
            val was = IdentityHashMap<Any, RectF>()
            for (i in items.indices) { val r = RectF(); rectOf(i, r); r.offset(0f, scroll); was[items[i] ?: PILE] = r }
            glideFrom.clear()
            for (t in list) {
                val k: Any = t ?: PILE
                val r = was[k]
                if (r != null && !fresh) glideFrom[k] = r
                else appearing[k] = true
            }
            glide.snap(0f); glide.to(1f)
        }
        items = ArrayList(list)
        center = at.coerceIn(0, max(0, list.size - 1))
        pileCount = pile
        groupTabs.clear()
        if (grouped) for (t in list) t?.group?.let { g -> if (g !in groupTabs) groupTabs[g] = g.members() }
        nameItems()
        swipeTab = null; swipe.snap(0f)
        if (width > 0) {
            layout()
            if (from != null) {
                // A group opening: its tabs, the newest nearest the thumb, grow out of its card.
                scroll = maxScroll
                if (Motion.on) for (t in list) glideFrom[t ?: PILE] = RectF(from).apply { offset(0f, scroll) }
            }
            if (first) {
                val r = RectF(); slot(center, r)
                scroll = (r.bottom + nameH - (topInset + room)).coerceIn(0f, maxScroll)
            } else scroll = (if (scrollAt >= 0f) scrollAt else scroll).coerceIn(0f, maxScroll)
        }
        contentDescription = if (grouped) "Every tab. Tap one to go to it, swipe one sideways to close it, drop one onto another to group them"
            else "The group's tabs. Tap one to go to it, swipe one sideways to close it"
        postInvalidateOnAnimation()
    }

    private fun nameItems() {
        names.clear()
        for (t in items) names.add(when {
            t == null -> "Last week's tabs"
            asGroup(t) -> t.group!!.let { g -> g.title(groupTabs[g]?.size ?: 1) }
            else -> t.name
        })
        namesFor = -1f
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { dirty = true }

    // ---- Drawing ----

    private val art = CardArt(d)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = Retro.withAlpha(Retro.INK, 0.12f) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Retro.MUSTARD }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private val joinRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d; color = Retro.INK }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 13.5f * d; color = Retro.INK }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textSize = 28f * d; color = Retro.INK }
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER; color = Retro.INK }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textAlign = Paint.Align.CENTER; color = Retro.DIM; textSize = 12f * d }
    private val r = RectF()
    private val fc = RectF()
    private val cellR = RectF()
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
        var moving = glide.step(dt, clock.nowMs) or swipe.step(dt, clock.nowMs) or back.step(dt, clock.nowMs) or lift.step(dt, clock.nowMs) or
            joinK.step(dt, clock.nowMs) or sink.step(dt, clock.nowMs)
        if (sinkTab != null && sink.value >= 0.999f) sinkTab = null
        if (dragTab != null && edgeV != 0f) {
            // Held near the top or the foot: the page scrolls on under the card.
            val was = scroll
            scroll = (scroll + edgeV * dt).coerceIn(0f, maxScroll)
            if (scroll != was) { dragOver(); moving = true }
        }
        if (backing) { scroll = back.value; if (!moving) backing = false }
        if (flingV != 0f) {
            scroll += flingV * dt
            flingV *= exp(-3.4f * dt)
            if (scroll < 0f || scroll > maxScroll) {
                // Flung into an end: it gives a little with what speed is left, as the pages' scrolls do, then comes back.
                val end = scroll.coerceIn(0f, maxScroll)
                back.snap(end, flingV.coerceIn(-1200 * d, 1200 * d)); back.to(end); backing = true
                flingV = 0f
                moving = true
                scroll = end
            } else if (abs(flingV) < 30 * d) flingV = 0f
            moving = moving || flingV != 0f
        }
        swipeTab?.let { t -> if (abs(swipe.value) >= width * 0.75f) { swipeTab = null; swipe.snap(0f); onClose(t) } }
        if (items.isEmpty() || g <= 0f) { if (moving) postInvalidateOnAnimation() else clock.rest(); return }
        if (namesFor != cw) {
            namesFor = cw
            cut.clear()
            for ((i, n) in names.withIndex()) cut.add(TextUtils.ellipsize(n, label, cw - (if (asGroup(items.getOrNull(i))) 18 else 4) * d, TextUtils.TruncateAt.END))
        }
        val faded = maxScroll > 0f
        if (!faded) content(c)
        else {
            // The cards fade under the top and the dock: only those two thin bands go through a layer (the fade
            // takes away what's under it), never the whole screen every frame.
            val topB = topInset + 6 * d
            val f = if (foot > 0f) foot else height.toFloat()
            val footB = f - 34 * d
            c.save(); c.clipRect(0f, topB, width.toFloat(), footB); content(c); c.restore()
            val s1 = c.saveLayer(0f, 0f, width.toFloat(), topB, null)
            c.clipRect(0f, 0f, width.toFloat(), topB); content(c)
            c.drawRect(0f, 0f, width.toFloat(), topB, topFade)
            c.restoreToCount(s1)
            val s2 = c.saveLayer(0f, footB, width.toFloat(), height.toFloat(), null)
            c.clipRect(0f, footB, width.toFloat(), height.toFloat()); content(c)
            c.drawRect(0f, footB, width.toFloat(), height.toFloat(), footFade)
            c.restoreToCount(s2)
        }
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    /** Every card where it is now (drawn once, or once per band while the grid fades at its ends). */
    private fun content(c: Canvas) {
        // Zooming out: every card starts where it would be if the grid were as big as the carousel's middle card.
        rectOf(center, fc)
        val s = if (cw > 0f) anchorR.width() / cw else 1f
        val gk = g
        val others = step(0.1f, 0.75f, gk)
        if (others > 0f && title.isNotEmpty()) {
            head.color = if (titleTone != 0) titleTone else Retro.INK
            head.alpha = (255 * others).toInt()
            c.drawText(title, side + 6 * d, top0 + 36 * d - scroll, head)
        }
        if (ghostInto == null) drawGhosts(c)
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
            if (t != null && (t === hidden || t === dragTab)) continue
            if (t != null && t === swipeTab) {
                r.offset(swipe.value, 0f)
                a *= (1f - abs(swipe.value) / (width * 0.75f)).coerceIn(0f, 1f)
            }
            // New to the list: it fades in (growing a little) as the rest glide.
            if (appearing.containsKey(t ?: PILE) && glide.value < 1f) {
                // The card a group's tabs are going back into is there from the start, where it rests, empty: each tab
                // lands in its own place in it.
                val into = t != null && ghostInto != null && t.group === ghostInto
                val k = if (into) step(0f, 0.35f, glide.value) else glide.value.coerceIn(0f, 1f)
                a *= k
                val sc = if (into) 1f else 0.94f + 0.06f * k
                val cx = r.centerX(); val cy = r.centerY()
                r.set(cx - r.width() / 2 * sc, cy - r.height() / 2 * sc, cx + r.width() / 2 * sc, cy + r.height() / 2 * sc)
            }
            // The card a held tab is over, ready to take it: it swells a little.
            if (t != null && t === joinOn && joinK.value > 0f) {
                val sc = 1f + 0.05f * joinK.value
                val cx = r.centerX(); val cy = r.centerY()
                r.set(cx - r.width() / 2 * sc, cy - r.height() / 2 * sc, cx + r.width() / 2 * sc, cy + r.height() / 2 * sc)
            }
            if (a <= 0.01f) continue
            card(c, t, r, a, hollow = t != null && ghostInto != null && t.group === ghostInto && glide.value < 1f)
            if (t != null && t === joinOn && joinK.value > 0.01f) {
                joinRing.alpha = (255 * joinK.value.coerceIn(0f, 1f) * a).toInt()
                c.drawRoundRect(r, 16 * d, 16 * d, joinRing)
            }
            // Its name under it, one line (a group's after a dot of its colour).
            if (gk > 0.5f) {
                val la = a * step(0.5f, 1f, gk)
                val n = cut.getOrNull(i) ?: continue
                var x = r.left + 4 * d
                if (asGroup(t)) {
                    dot.color = Retro.withAlpha(t!!.group!!.tone, la)
                    c.drawCircle(x + 5 * d, r.bottom + 14.5f * d, 5 * d, dot)
                    x += 16 * d
                }
                label.alpha = (255 * la).toInt()
                c.drawText(n, 0, n.length, x, r.bottom + 19 * d, label)
            }
        }
        if (ghostInto != null) drawGhosts(c)
        sinkTab?.let { t ->
            // Dropped onto another: it shrinks into that card and is gone into the group.
            val k = sink.value.coerceIn(0f, 1f)
            val target = items.indexOf(sinkInto)
            if (target >= 0) { rectOf(target, fc) } else fc.set(sinkFrom)
            val sc = 1f - 0.65f * k
            val cx = sinkFrom.centerX() + (fc.centerX() - sinkFrom.centerX()) * k
            val cy = sinkFrom.centerY() - scroll + (fc.centerY() - (sinkFrom.centerY() - scroll)) * k
            r.set(cx - cw / 2 * sc, cy - ch / 2 * sc, cx + cw / 2 * sc, cy + ch / 2 * sc)
            card(c, t, r, (1f - k * k).coerceIn(0f, 1f), plain = true)
        }
        dragTab?.let { t ->
            // The lifted card, over the rest, under the finger.
            // Over a card that would take it, it draws in a little, as if about to drop in.
            val k = 1f + 0.06f * lift.value - 0.12f * joinK.value
            val l = dragX - grabX; val tp = dragY - grabY
            r.set(l, tp, l + cw, tp + ch)
            c.save()
            c.scale(k, k, r.centerX(), r.centerY())
            card(c, t, r, 1f - 0.12f * joinK.value)
            c.restore()
        }
    }

    /**
     * What left the grid as a group opened or closed, as the rest glide: a group opening, every other card fades
     * where it was; closing, its tabs shrink back into its card as it comes, the open reversed.
     */
    private fun drawGhosts(c: Canvas) {
        if (ghosts.isEmpty()) return
        val k = glide.value.coerceIn(0f, 1f)
        if (k >= 1f) { ghosts.clear(); ghostInto = null; return }
        val into = ghostInto
        val target = if (into != null) items.indexOfFirst { it?.group === into } else -1
        if (target >= 0) rectOf(target, fc)
        val order = into?.let { groupTabs[it] }
        val radius = 16 * d
        for ((n, gh) in ghosts.withIndex()) {
            val f = gh.from
            val a: Float
            val rad: Float
            if (target >= 0) {
                // Each tab to its own place in its group's card (the first 3, or 4, each a quarter of it; the rest into
                // the corner that counts them), a beat after the one before, easing in as it lands.
                val at = order?.indexOf(gh.t) ?: -1
                val more = (order?.size ?: 0) > 4
                val cellN = when { at < 0 -> 3; more && at >= 3 -> 3; else -> at.coerceAtMost(3) }
                CardArt.cell(fc, cellN, radius, cellR)
                val q = step(0.04f * min(n, 5), 0.7f + 0.04f * min(n, 5), k)
                // A little arc on the way, so they read as gathered up rather than slid.
                val lift = sin(q * PI.toFloat()) * 18 * d
                r.set(f.left + (cellR.left - f.left) * q, f.top + (cellR.top - f.top) * q - lift,
                    f.right + (cellR.right - f.right) * q, f.bottom + (cellR.bottom - f.bottom) * q - lift)
                rad = radius + (radius * 0.55f - radius) * q
                // Those that land where the card shows them stay whole (the card is drawn empty under them till the end);
                // the rest go into the count's corner and fade as they reach it.
                val shown = at in 0..3 && !(more && at == 3)
                a = if (shown) 1f else 1f - step(0.5f, 0.95f, q)
            } else {
                val sc = 1f - 0.05f * k
                r.set(f.centerX() - f.width() / 2 * sc, f.centerY() - f.height() / 2 * sc, f.centerX() + f.width() / 2 * sc, f.centerY() + f.height() / 2 * sc)
                rad = radius
                a = 1f - step(0f, 0.6f, k)
            }
            if (a <= 0.01f) continue
            val g = gh.group
            if (g != null) art.group(c, g, gh.tabs ?: listOf(gh.t), r, rad, a)
            else { art.draw(c, gh.t, r, rad, 0f, a); if (target < 0) art.rim(c, gh.t, r, rad, a) }
        }
    }

    private fun card(c: Canvas, t: Tab?, r: RectF, a: Float, plain: Boolean = false, hollow: Boolean = false) {
        val radius = 16 * d
        // Only the pile fades through a layer (its parts overlap); a card fades as it's drawn.
        val save = if (a < 1f && t == null) c.saveLayerAlpha(r.left - 3 * d, r.top - 3 * d, r.right + 3 * d, r.bottom + 3 * d, (255 * a).toInt()) else -1
        val g = t?.group
        if (t != null && g != null && !plain && grouped) {
            art.group(c, g, groupTabs[g] ?: listOf(t), r, radius, a, cells = !hollow)
            if (Tabs.now?.group === g) { ring.alpha = (255 * a).toInt(); c.drawRoundRect(r, radius, radius, ring) }
        } else if (t == null) {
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
            art.draw(c, t, r, radius, 0f, a)
            art.rim(c, t, r, radius, a)
            if (t === Tabs.now) { ring.alpha = (255 * a).toInt(); c.drawRoundRect(r, radius, radius, ring) }
            if (t.isPrivate) {
                ink.color = Retro.withAlpha(Retro.TEAL, a)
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
    /** Inside a group: this touch began with the page at its top, so pulling down past it goes back out. */
    private var fromTop = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var lastY = 0f
    private var mode = 0 // 0 undecided, 1 scrolling, 2 swiping a card aside
    private var downOn = -1
    private var vt: VelocityTracker? = null
    // ---- Holding a card to move it ----
    private var dragTab: Tab? = null
    private var dragX = 0f
    private var dragY = 0f
    private var grabX = 0f
    private var grabY = 0f
    private var dragged = false
    private var edgeV = 0f
    private val lift = Motion.settle(0f)
    private val holdRun = Runnable { startDrag() }
    /** The card the held tab is over the middle of, ready to take it into a group, and how lit it is. */
    private var joinOn: Tab? = null
    private val joinK = Motion.settle(0f)
    /** A tab dropped onto another, shrinking into it. */
    private var sinkTab: Tab? = null
    private var sinkInto: Tab? = null
    private val sinkFrom = RectF()
    private val sink = Motion.leave(1f)
    /** A place the held card rests over for a moment before the others make room there. */
    private var restTo = -1
    private var restX = 0f
    private var restY = 0f
    private val restRun = Runnable { moveTo(restTo) }

    private fun startDrag() {
        val t = items.getOrNull(downOn) ?: return
        if (mode != 0 || g < 1f) return
        mode = 3
        rectOf(downOn, r)
        dragTab = t
        dragged = false
        grabX = dragX - r.left; grabY = dragY - r.top
        lift.snap(0f); lift.to(1f)
        Buzz.buzz(this, Buzz.Kind.LONG)
        parent?.requestDisallowInterceptTouchEvent(true)
        postInvalidateOnAnimation()
    }

    /** Where each card is on the grid now (before scrolling), gliding or not: what a change glides from. */
    private fun keepWhereTheyAre() {
        val now = IdentityHashMap<Any, RectF>()
        for (i in items.indices) { val q = RectF(); rectOf(i, q); q.offset(0f, scroll); now[items[i] ?: PILE] = q }
        glideFrom.clear(); glideFrom.putAll(now)
        glide.snap(0f); glide.to(1f)
    }

    /** Whether the held tab may go into a group by being dropped on [onto]. */
    private fun canJoin(t: Tab, onto: Tab?): Boolean =
        grouped && onto != null && onto !== t && t.group == null && !onto.blank && !t.blank && onto.isPrivate == t.isPrivate

    /**
     * The held card moved: over the middle of another, that one lights to take it into a group; over the rest of
     * a card (or one it can't join), once it rests there a moment, that card's place is its and the cards between
     * move over.
     */
    private fun dragOver() {
        val t = dragTab ?: return
        var over: Tab? = null
        var overAt = -1
        for (i in items.indices) {
            val x = items[i] ?: continue
            if (x === t) continue
            rectOf(i, r)
            if (!r.contains(dragX, dragY)) continue
            overAt = i
            // Most of it: all but a thin band round its edge, so a tab is easy to drop in.
            val inX = r.width() * 0.13f; val inY = r.height() * 0.1f
            if (dragX > r.left + inX && dragX < r.right - inX && dragY > r.top + inY && dragY < r.bottom - inY) over = x
            break
        }
        val joins = over?.takeIf { canJoin(t, it) }
        if (joins !== joinOn) {
            joinOn = joins
            joinK.to(if (joins != null) 1f else 0f)
            if (joins != null) Buzz.buzz(this, Buzz.Kind.SOFT)
            postInvalidateOnAnimation()
        }
        if (joins != null) { removeCallbacks(restRun); restTo = -1; return }
        // The place under the finger.
        val y = dragY + scroll - top0 - headH
        if (y < 0f) return
        val row = (y / (ch + nameH + rowGap)).toInt()
        val col = if (dragX < side + cw + across / 2) 0 else 1
        val to = (row * 2 + col).coerceIn(0, items.size - 1)
        val from = items.indexOf(t)
        if (to == from || items[to] == null) { removeCallbacks(restRun); restTo = -1; return }
        if (!grouped) { removeCallbacks(restRun); restTo = -1; moveTo(to); return }
        // Cards make room only once the finger rests near one place a moment: passing over a card, or on the way to
        // its middle, moves nothing.
        if (restTo != to || abs(dragX - restX) > 20 * d || abs(dragY - restY) > 20 * d) {
            restTo = to; restX = dragX; restY = dragY
            removeCallbacks(restRun); postDelayed(restRun, REST_MS)
        }
    }

    /** The held card takes place [to], and the cards between move over. */
    private fun moveTo(to: Int) {
        val t = dragTab ?: return
        val from = items.indexOf(t)
        restTo = -1
        if (to !in items.indices || to == from || items[to] == null) return
        keepWhereTheyAre()
        items.removeAt(from)
        items.add(to, t)
        nameItems()
        dragged = true
        Buzz.buzz(this, Buzz.Kind.SOFT)
    }

    private fun drop(up: Boolean) {
        val t = dragTab ?: return
        removeCallbacks(holdRun)
        removeCallbacks(restRun); restTo = -1
        val into = joinOn
        if (up && into != null) {
            // Into a group: it shrinks into the card it was dropped on.
            joinOn = null
            joinK.to(0f)
            dragTab = null
            edgeV = 0f
            lift.snap(0f)
            sinkTab = t; sinkInto = into
            sinkFrom.set(dragX - grabX, dragY - grabY + scroll, dragX - grabX + cw, dragY - grabY + ch + scroll)
            sink.snap(0f); sink.to(1f)
            postInvalidateOnAnimation()
            onJoin(t, into)
            return
        }
        joinOn = null
        joinK.to(0f)
        keepWhereTheyAre()
        // It settles into its place from under the finger.
        glideFrom[t] = RectF(dragX - grabX, dragY - grabY + scroll, dragX - grabX + cw, dragY - grabY + ch + scroll)
        dragTab = null
        edgeV = 0f
        lift.to(0f)
        postInvalidateOnAnimation()
        if (dragged) onReorder(items.filterNotNull())
        else if (up) { val i = items.indexOf(t); if (i >= 0) { slot(i, r); r.offset(0f, -scroll); onHold(t, RectF(r)) } }
    }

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
                fromTop = scroll <= 1f
                downOn = hit(e.x, e.y)
                dragX = e.x; dragY = e.y
                if (downOn >= 0 && items[downOn] != null) postDelayed(holdRun, Motion.HOLD_MS)
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - x0; val dy = e.y - y0
                if (mode == 3) {
                    dragX = e.x; dragY = e.y
                    val bottom = (if (foot > 0f) foot else height.toFloat())
                    edgeV = when {
                        e.y < topInset + 70 * d -> -900 * d * ((topInset + 70 * d - e.y) / (70 * d)).coerceIn(0f, 1f)
                        e.y > bottom - 70 * d -> 900 * d * ((e.y - bottom + 70 * d) / (70 * d)).coerceIn(0f, 1f)
                        else -> 0f
                    }
                    dragOver()
                    invalidate()
                    return true
                }
                if (mode == 0 && (abs(dx) > slop || abs(dy) > slop)) removeCallbacks(holdRun)
                if (mode == 0) {
                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.2f && downOn >= 0 && items[downOn] != null && swipeTab == null) {
                        mode = 2; swipeTab = items[downOn]; swipe.snap(0f)
                        // Measured from here, so the card doesn't jump by the slop as the swipe is taken.
                        x0 = e.x
                    } else if (abs(dx) > slop || abs(dy) > slop) {
                        // Any other move is a scroll, never a tap: a slanted swipe from between the cards once left
                        // a group when let go (read as a tap on nothing).
                        mode = 1; lastY = e.y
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
                    swipe.snap(e.x - x0)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(holdRun)
                if (mode == 3) { drop(e.actionMasked == MotionEvent.ACTION_UP); mode = 0; vt?.recycle(); vt = null; return true }
                vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    1 -> {
                        if (up && !grouped && fromTop && (scroll < -LEAVE * d || (scroll <= 0f && vy > 900 * d))) {
                            // In a group, pulled down from its top: back out to every tab.
                            Buzz.buzz(this, Buzz.Kind.TICK)
                            back.snap(scroll); back.to(0f); backing = true
                            onOff()
                        } else if (scroll < 0f || scroll > maxScroll) {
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
                    else -> if (!up || abs(e.x - x0) > slop || abs(e.y - y0) > slop || (downOn < 0 && e.eventTime - e.downTime > Motion.HOLD_MS)) {
                        // Moved (a quick flick can end before a move is seen), or rested on nothing: not a tap.
                    } else if (downOn >= 0 && hit(e.x, e.y) == downOn) {
                        Buzz.buzz(this, Buzz.Kind.TICK)
                        val t = items[downOn]
                        rectOf(downOn, r)
                        val g = t?.group
                        when {
                            t == null -> onPile()
                            g != null && grouped -> onGroup(g, RectF(r))
                            else -> onOpen(t, RectF(r))
                        }
                    } else if (downOn < 0 && onTitle != null && e.y > top0 - scroll && e.y < top0 + headH - scroll) {
                        Buzz.buzz(this, Buzz.Kind.TICK)
                        onTitle?.invoke()
                    } else if (downOn < 0 && !grouped) {
                        // Inside a group, a tap on nothing goes back out.
                        Buzz.buzz(this, Buzz.Kind.TICK)
                        onOff()
                    }
                }
                mode = 0
            }
        }
        return true
    }

    /** How far it's scrolled, to come back to. */
    val scrolled get() = scroll

    /** Where group card [g] is now (in this view), for its tabs to grow out of. */
    fun rectOfGroup(g: Group, out: RectF): Boolean {
        val i = items.indexOfFirst { it?.group === g }
        if (i < 0) return false
        rectOf(i, out)
        return true
    }

    private companion object {
        /** The pile's place among the cards, for gliding. */
        val PILE = Any()
        /** How long the held card rests over another's edge before that place is its. */
        const val REST_MS = 420L
        /** How far (dp, as the page gives) a group is pulled down past its top to go back out. */
        const val LEAVE = 34f
    }
}
