package com.theprobyte.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * The address pill in the dock: a lock for a secure page, the site (or what was searched), and reload (stop
 * while loading) at its end. The page's loading runs along its foot as a thin mustard line. Tap to type an
 * address; slide it left or right for the next or previous tab; hold for the page's link.
 */
class AddressPill(ctx: Context, private val onOpen: () -> Unit, private val onReload: () -> Unit,
                  private val onSwipe: (Int) -> Unit, private val onHold: () -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val lens = Lens(d)
    override val touch get() = lens.touch
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 15f * d; color = Retro.INK }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeWidth = 2.5f * d; color = Retro.MUSTARD }
    private val r = RectF()

    private var text = ""
    private var lead = Glyphs.G.SEARCH
    private var leadColor = Retro.DIM
    private var loading = false
    /** The loading line, eased: it follows the page's progress and fades out once it's whole. */
    private val shown = Motion.text(0f)
    private val fade = Motion.text(0f)
    private val clock = Motion.Clock()
    /** How far a slide to the next tab has gone, and the words easing back after one that didn't go. */
    private var slide = 0f
    private val back = Motion.follow(0f)

    init {
        background = lens
        contentDescription = "Address"
        isHapticFeedbackEnabled = false
    }

    fun set(t: Tab?) {
        val url = t?.url.orEmpty()
        text = when {
            t == null || t.blank -> if (t?.isPrivate == true) "Private: search or type an address" else "Search or type an address"
            else -> Address.shown(url)
        }
        lead = when {
            t != null && t.isPrivate -> Glyphs.G.EYE
            t == null || t.blank -> Glyphs.G.SEARCH
            Address.searchedFor(url) != null -> Glyphs.G.SEARCH
            Address.secure(url) -> Glyphs.G.LOCK
            else -> Glyphs.G.GLOBE
        }
        leadColor = if (t != null && !t.blank && !Address.secure(url) && url.startsWith("http:")) Retro.BRICK else if (t?.isPrivate == true) Retro.TEAL else Retro.DIM
        words.color = if (t == null || t.blank) Retro.DIM else Retro.INK
        val p = t?.progress ?: 100
        val nowLoading = t != null && !t.blank && p < 100
        if (nowLoading && !loading) { shown.snap(0.06f); fade.snap(1f) }
        loading = nowLoading
        shown.to(if (loading) (p / 100f).coerceAtLeast(0.08f) else 1f)
        fade.to(if (loading) 1f else 0f)
        contentDescription = text
        go()
    }

    private fun go() { clock.rest(); postInvalidateOnAnimation() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (52 * d).toInt())

    override fun onDraw(c: Canvas) {
        val dt = clock.dt()
        val moving = shown.step(dt, clock.nowMs) or fade.step(dt, clock.nowMs) or back.step(dt, clock.nowMs)
        val off = slide + back.value
        val h = height.toFloat()
        val endW = 44 * d
        // The words slide with a finger going to the next tab, fading as they go.
        c.save()
        c.clipRect(14 * d, 0f, width - endW, h)
        c.translate(off * 0.6f, 0f)
        val a = (1f - abs(off) / (width * 0.5f)).coerceIn(0f, 1f)
        ink.color = Retro.withAlpha(leadColor, a)
        ink.strokeWidth = 0f
        Glyphs.draw(c, lead, 30 * d, h / 2, 17 * d, ink)
        val room = width - endW - 48 * d
        val shownText = TextUtils.ellipsize(text, words, room, TextUtils.TruncateAt.END)
        words.alpha = (255 * a).toInt()
        c.drawText(shownText, 0, shownText.length, 46 * d, h / 2 + words.textSize * 0.34f, words)
        c.restore()
        // Reload, or stop while it loads.
        ink.color = Retro.withAlpha(Retro.INK, 0.7f)
        ink.strokeWidth = 0f
        Glyphs.draw(c, if (loading) Glyphs.G.CLOSE else Glyphs.G.RELOAD, width - endW / 2 - 4 * d, h / 2, if (loading) 15 * d else 17 * d, ink)
        // The loading line along the foot of the pill.
        val f = fade.value.coerceIn(0f, 1f)
        if (f > 0.01f) {
            val l = 22 * d
            val right = width - 22 * d
            line.alpha = (255 * f).toInt()
            c.drawLine(l, h - 5 * d, l + (right - l) * shown.value.coerceIn(0f, 1f), h - 5 * d, line)
        }
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    // ---- Touch: tap, slide for tabs, hold ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var sliding = false
    private var held = false
    private val hold = Runnable { held = true; Buzz.buzz(this, Buzz.Kind.LONG); Press.up(this, downX, downY, false); onHold() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; sliding = false; held = false
                back.snap(0f); slide = 0f
                Press.down(this, e.x, e.y, 0.97f)
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (held) return true
                val dx = e.x - downX
                if (!sliding && abs(dx) > slop && abs(dx) > abs(e.y - downY)) {
                    sliding = true
                    // Sideways is for tabs; down is left to the dock (a flick down melts it).
                    parent?.requestDisallowInterceptTouchEvent(true)
                    removeCallbacks(hold)
                    Press.up(this, e.x, e.y, false)
                }
                if (sliding) { slide = dx; invalidate() }
                else if (abs(e.y - downY) > slop) removeCallbacks(hold)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                if (held) return true
                if (sliding) {
                    val dx = e.x - downX
                    if (abs(dx) > 56 * d) {
                        onSwipe(if (dx < 0) 1 else -1)
                        // The new tab's words come in from the side the finger went to.
                        back.snap(-dx.coerceIn(-width * 0.4f, width * 0.4f) * 0.8f)
                    } else back.snap(dx)
                    slide = 0f
                    back.to(0f)
                    go()
                    return true
                }
                Press.up(this, e.x, e.y, true)
                Buzz.buzz(this, Buzz.Kind.TICK)
                if (e.x > width - 52 * d) onReload() else onOpen()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                Press.up(this, e.x, e.y, false)
                if (sliding) { back.snap(slide); slide = 0f; back.to(0f); go() }
            }
        }
        return true
    }
}

/** The tabs button: two glass cards with how many tabs are open on the front one. */
class TabCount(ctx: Context, onTap: (View) -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val lens = Lens(d)
    override val touch get() = lens.touch
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.8f * d; color = Retro.withAlpha(Retro.INK, 0.85f) }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 12f * d; color = Retro.INK; textAlign = Paint.Align.CENTER; fontFeatureSettings = "tnum" }
    private val r = RectF()
    var count = 1
        set(v) { field = v; contentDescription = "$v tabs"; invalidate() }

    init {
        background = lens
        Ui.pressable(this, 0.9f)
        setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onTap(it) }
        contentDescription = "Tabs"
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((48 * d).toInt(), (48 * d).toInt())

    override fun onDraw(c: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val s = 17 * d
        r.set(cx - s / 2 - 1.5f * d, cy - s / 2 + 1.5f * d, cx + s / 2 - 1.5f * d, cy + s / 2 + 1.5f * d)
        c.drawRoundRect(r, 4 * d, 4 * d, ink)
        ink.alpha = 120
        c.drawLine(r.left + 3 * d, r.top - 3 * d, r.right + 3 * d - 4 * d, r.top - 3 * d, ink)
        c.drawLine(r.right + 3 * d, r.top - 3 * d + 4 * d, r.right + 3 * d, r.bottom - 3 * d, ink)
        ink.alpha = 217
        val n = if (count > 99) ":)" else count.toString()
        c.drawText(n, r.centerX(), r.centerY() + num.textSize * 0.36f, num)
    }
}

/**
 * A site's tile: its icon on glass, or its 2 letters in a colour of its own (the same site, the same colour),
 * as Vault draws an item without a picture.
 */
class SiteTile(ctx: Context, private val sizeDp: Float = 56f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val glass = Glass(16 * d * sizeDp / 56f, d, null, Glass.Depth.FLOAT)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER }
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val r = RectF()
    private var icon: Bitmap? = null
    private var initials = "?"
    private var tone = Retro.MUSTARD

    init { background = glass }

    fun set(url: String?, icon: Bitmap?) {
        this.icon = icon?.takeIf { it.width >= 16 }
        initials = Address.initials(url)
        val site = Address.site(Address.host(url))
        tone = Retro.RING[(site.hashCode() and 0x7fffffff) % Retro.RING.size]
        glass.glow = if (this.icon == null) tone else null
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) { val s = (sizeDp * d).toInt(); setMeasuredDimension(s, s) }

    override fun onDraw(c: Canvas) {
        val b = icon
        if (b != null) {
            val s = width * 0.5f
            r.set((width - s) / 2, (height - s) / 2, (width + s) / 2, (height + s) / 2)
            c.drawBitmap(b, null, r, pic)
        } else {
            letters.textSize = width * 0.36f
            letters.color = Retro.blend(tone, Retro.INK, 0.25f)
            c.drawText(initials, width / 2f, height / 2f + letters.textSize * 0.35f, letters)
        }
    }
}

/**
 * The thin line the dock melts into while you read: a lock (or a warning for a plain http page) and the site,
 * in Space Mono, with how far down the page you are as a mustard line along its top. It has its own strip at
 * the bottom of the screen, and the page ends above it, so nothing is ever under it. Tap it for the dock.
 */
class ReadLine(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val bg = Paint().apply { color = Retro.SHEET }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.16f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.MUSTARD }
    private val mark = RectF()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f * resources.displayMetrics.density }
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.mono; textSize = 12.5f * resources.displayMetrics.density }
    /** The navigation bar under it (it draws there too, but keeps its words above). */
    var inset = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    /** How clearly the words show: dim while the dock is up over it, full once it has melted. */
    var lit = 1f
        set(v) { if (field != v) { field = v; invalidate() } }
    private var host = ""
    private var warn = false
    /** How far down it's read, 0 to 1; below 0 while it loads (no mark then). */
    private var read = -1f

    init {
        contentDescription = "Bring the bar up"
        isClickable = true
    }

    fun set(host: String, warn: Boolean) {
        if (host == this.host && warn == this.warn) return
        this.host = host; this.warn = warn
        contentDescription = "$host. Bring the bar up"
        invalidate()
    }

    /** How far down the page is read, 0 to 1; -1 while it loads, when nothing's shown for it. */
    fun progress(k: Float) {
        val v = if (k < 0f) -1f else k.coerceIn(0f, 1f)
        if (abs(v - read) < 0.002f) return
        read = v
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bg)
        val cy = (height - inset) / 2f + 1 * d
        val color = if (warn) Retro.BRICK else Retro.DIM
        val a = lit.coerceIn(0f, 1f)
        words.color = Retro.withAlpha(color, a)
        ink.color = Retro.withAlpha(color, a)
        val text = TextUtils.ellipsize(host, words, width - 96 * d, TextUtils.TruncateAt.END)
        val tw = words.measureText(text, 0, text.length)
        // Where you are on the page, as a scroll bar says it: a dot sliding down a short upright track beside
        // the site (never a line filling across, which reads as still loading).
        val markW = if (read >= 0f) 14 * d else 0f
        val x = (width - tw - 18 * d - markW) / 2f
        Glyphs.draw(c, if (warn) Glyphs.G.GLOBE else Glyphs.G.LOCK, x + 6 * d, cy, 13 * d, ink)
        c.drawText(text, 0, text.length, x + 18 * d, cy + words.textSize * 0.35f, words)
        val m = ((lit - 0.25f) / 0.75f).coerceIn(0f, 1f)
        if (read >= 0f && m > 0f) {
            val mx = x + 18 * d + tw + 11 * d
            val half = 7 * d
            track.alpha = (41 * m).toInt()
            mark.set(mx - 1.25f * d, cy - half, mx + 1.25f * d, cy + half)
            c.drawRoundRect(mark, 1.25f * d, 1.25f * d, track)
            fill.alpha = (255 * m).toInt()
            val r = 2.75f * d
            c.drawCircle(mx, cy - half + r * 0.6f + (2 * half - r * 1.2f) * read, r, fill)
        }
    }
}

/**
 * Pull to reload: a small glass circle that comes down from the top of the page with the finger, its arrow
 * turning as it goes; past the line it lights mustard, and let go there the page reloads.
 */
class PullDot(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.SHEET, 0.96f) }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = Retro.withAlpha(Retro.INK, 0.14f) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    /** How far to the line, 0 to 1 (more is past it). */
    var k = 0f
        set(v) { field = v; invalidate() }

    override fun onMeasure(w: Int, h: Int) { val s = (44 * d).toInt(); setMeasuredDimension(s, s) }

    override fun onDraw(c: Canvas) {
        val r = width / 2f - d
        c.drawCircle(width / 2f, height / 2f, r, fill)
        c.drawCircle(width / 2f, height / 2f, r, edge)
        ink.color = if (k >= 1f) Retro.MUSTARD else Retro.withAlpha(Retro.INK, 0.45f + 0.4f * k.coerceIn(0f, 1f))
        ink.strokeWidth = 0f
        c.save()
        c.rotate(-200f + 200f * k.coerceIn(0f, 1.2f), width / 2f, height / 2f)
        Glyphs.draw(c, Glyphs.G.RELOAD, width / 2f, height / 2f, 18 * d, ink)
        c.restore()
    }
}
