package com.theprobyte.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.max


/** A finger sliding the address (or the line) sideways, followed live by the pages: the browser's. */
interface TabSlider {
    /** The finger [dx] across since the slide was taken. */
    fun move(dx: Float)
    /** Let go at [dx], moving [vx] (px a second): the way it went to another tab (1 the next, -1 the one before), or 0. */
    fun letGo(dx: Float, vx: Float, cancelled: Boolean): Int
}

/**
 * The address pill in the dock: a lock for a secure page, the site (or what was searched), and reload (stop
 * while loading) at its end. While the page loads, light fills its glass ([LoadGlow]). Tap to type an
 * address; slide it left or right for the next or previous tab; hold for the page's link.
 */
class AddressPill(ctx: Context, private val onOpen: () -> Unit, private val onReload: () -> Unit,
                  private val onSwipe: (Int) -> Unit, private val onHold: () -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val lens = Lens(d)
    override val touch get() = lens.touch
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 15f * d; color = Retro.INK }
    private val glow = LoadGlow(d)
    private val r = RectF()

    private var text = ""
    private var lead = Glyphs.G.SEARCH
    private var leadColor = Retro.DIM
    private var loading = false
    /** The loading line, eased: it follows the page's progress, fading in gently as a page starts and out once it's whole. */
    private val shown = Motion.text(0f)
    private val fade = Motion.gentle(0f)
    private val clock = Motion.Clock()
    /** How far a slide to the next tab has gone, and the words easing back after one that didn't go. */
    private var slide = 0f
    private val back = Motion.follow(0f)
    /** Reload (or stop) at its end; off where the pill only opens typing (the tabs page). */
    var endButton = true
    /** Stop crossfading with reload as a page starts and finishes loading. */
    private val stopA = Motion.text(0f)
    /** The words dipping out and back as they change to another page's (never on a slide to the next tab). */
    private val sayA = Motion.leave(1f)
    private var next: String? = null
    private var nextLead = Glyphs.G.SEARCH
    private var nextLeadColor = 0
    private var nextColor = 0
    private var cut: CharSequence = ""
    private var cutFor = ""
    private var cutRoom = -1f

    /**
     * Morphing between the browser's dock and the tabs page's: the glass drawn [extend] wider (or narrower) than the
     * pill is, and a reload at its end shown [ghostEnd] (the browser's pill has one, the tabs page's doesn't).
     */
    var extend = 0f
        set(v) { if (v != field) { field = v; invalidate() } }
    var ghostEnd = 0f
        set(v) { if (v != field) { field = v; invalidate() } }

    init {
        // Its glass is drawn here, not as the background, so it can be wider or narrower than the pill for a moment.
        lens.callback = this
        contentDescription = "Address"
        isHapticFeedbackEnabled = false
    }

    fun set(t: Tab?) {
        val url = t?.url.orEmpty()
        val newText = when {
            t == null || t.blank -> if (t?.isPrivate == true) "Private: search or type an address" else "Search or type an address"
            else -> Address.shown(url)
        }
        val newLead = when {
            t != null && t.isPrivate -> Glyphs.G.EYE
            t == null || t.blank -> Glyphs.G.SEARCH
            Address.searchedFor(url) != null -> Glyphs.G.SEARCH
            Address.secure(url) -> Glyphs.G.LOCK
            else -> Glyphs.G.GLOBE
        }
        val newLeadColor = if (t != null && !t.blank && !Address.secure(url) && url.startsWith("http:")) Retro.BRICK else if (t?.isPrivate == true) Retro.TEAL else Retro.DIM
        val newColor = if (t == null || t.blank) Retro.DIM else Retro.INK
        // A new page's words: the old ones dip out and these come back in their place. A slide to the next tab
        // already carries its words in from the side, so that changes at once.
        if (newText != (next ?: text) && text.isNotEmpty() && isShown && Motion.on && !sliding && abs(back.value) < 1f) {
            next = newText; nextLead = newLead; nextLeadColor = newLeadColor; nextColor = newColor
            sayA.to(0f)
        } else if (next != null && newText == next) {
            nextLead = newLead; nextLeadColor = newLeadColor; nextColor = newColor
        } else {
            text = newText; lead = newLead; leadColor = newLeadColor; words.color = newColor
            next = null; sayA.snap(1f)
        }
        val p = t?.progress ?: 100
        val nowLoading = t != null && !t.blank && p < 100
        // A page starting (a tab slid to that's loaded afresh): its light comes up softly from where it is, never all at once.
        if (nowLoading && !loading && fade.value < 0.05f) shown.snap(0.06f)
        loading = nowLoading
        shown.to(if (loading) (p / 100f).coerceAtLeast(0.08f) else 1f)
        fade.to(if (loading) 1f else 0f)
        stopA.to(if (loading) 1f else 0f)
        contentDescription = newText
        go()
    }

    private fun go() { clock.rest(); postInvalidateOnAnimation() }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (52 * d).toInt())

    override fun verifyDrawable(who: android.graphics.drawable.Drawable) = who === lens || super.verifyDrawable(who)

    override fun onDraw(c: Canvas) {
        val dt = clock.dt()
        val w = width + extend
        lens.setBounds(0, 0, w.toInt(), height)
        lens.draw(c)
        var moving = shown.step(dt, clock.nowMs) or fade.step(dt, clock.nowMs) or back.step(dt, clock.nowMs) or
            stopA.step(dt, clock.nowMs) or sayA.step(dt, clock.nowMs)
        next?.let { n -> if (sayA.value <= 0.04f) {
            text = n; lead = nextLead; leadColor = nextLeadColor; words.color = nextColor
            next = null; sayA.to(1f); moving = true
        } }
        val off = slide + back.value
        val h = height.toFloat()
        // Loading: light filling the glass as far as the page has come, a sheen gliding over it (under the words).
        val f = fade.value.coerceIn(0f, 1f)
        if (f > 0.01f) {
            r.set(0f, 0f, w, h)
            r.inset(d / 2f, d / 2f)
            glow.draw(c, r, r.height() / 2f, shown.value.coerceIn(0f, 1f), f, clock.nowMs)
        }
        val endW = if (endButton) 44 * d else 14 * d + 30 * d * ghostEnd
        // The words slide with a finger going to the next tab, fading as they go.
        c.save()
        c.clipRect(14 * d, 0f, w - endW, h)
        c.translate(off * 0.6f, 0f)
        val a = (1f - abs(off) / (width * 0.5f)).coerceIn(0f, 1f) * sayA.value.coerceIn(0f, 1f)
        ink.color = Retro.withAlpha(leadColor, a)
        ink.strokeWidth = 0f
        Glyphs.draw(c, lead, 30 * d, h / 2, 17 * d, ink)
        val room = w - endW - 48 * d
        // Cut to fit once per text and width, not every frame.
        if (cutFor != text || cutRoom != room) { cutFor = text; cutRoom = room; cut = TextUtils.ellipsize(text, words, room, TextUtils.TruncateAt.END) }
        val shownText = cut
        words.alpha = (255 * a).toInt()
        c.drawText(shownText, 0, shownText.length, 46 * d, h / 2 + words.textSize * 0.34f, words)
        c.restore()
        // Reload, or stop while it loads (morphing from the browser's pill, its reload fading as it goes).
        if (!endButton && ghostEnd > 0.01f) {
            ink.color = Retro.withAlpha(Retro.INK, 0.7f * ghostEnd); ink.strokeWidth = 0f
            Glyphs.draw(c, Glyphs.G.RELOAD, w - 22 * d - 4 * d, h / 2, 17 * d, ink)
        }
        if (endButton) {
            val sk = stopA.value.coerceIn(0f, 1f)
            ink.strokeWidth = 0f
            val ex = width - endW / 2 - 4 * d
            if (sk < 0.99f) { ink.color = Retro.withAlpha(Retro.INK, 0.7f * (1f - sk)); Glyphs.draw(c, Glyphs.G.RELOAD, ex, h / 2, 17 * d * (0.8f + 0.2f * (1f - sk)), ink) }
            if (sk > 0.01f) { ink.color = Retro.withAlpha(Retro.INK, 0.7f * sk); Glyphs.draw(c, Glyphs.G.CLOSE, ex, h / 2, 15 * d * (0.8f + 0.2f * sk), ink) }
        }
        // The sheen keeps gliding while it loads (and while the light fades out after).
        if (moving || (f > 0.01f && Motion.on)) postInvalidateOnAnimation() else clock.rest()
    }

    // ---- Touch: tap, slide for tabs, hold ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var sliding = false
    /** The words' offset as the slide was taken (caught easing back), so the pages start from where they are. */
    private var slideFrom = 0f
    /** Who follows the slide live (the browser's pages); without one, only a finished slide goes to the next tab. */
    var slider: TabSlider? = null
    private var held = false
    /** Held long enough for its menu: the rest of this touch is the menu's, never the dock's swipe. */
    val holding get() = held
    private var vt: android.view.VelocityTracker? = null
    private val hold = Runnable { held = true; Buzz.buzz(this, Buzz.Kind.LONG); Press.up(this, downX, downY, false); onHold() }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; sliding = false; held = false
                // Caught while easing back: the words stay where they are and the finger carries on from there.
                val was = back.value
                back.snap(0f); slide = was
                vt?.recycle(); vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
                // Lit under the thumb but never pressed in: it's where a swipe up for the tabs starts.
                Press.down(this, e.x, e.y, 1f)
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (held) return true
                vt?.addMovement(e)
                Press.follow(this, e.x, e.y)
                val dx = e.x - downX
                if (!sliding && abs(dx) > slop && abs(dx) > abs(e.y - downY)) {
                    sliding = true
                    // Measured from here on, so the words don't jump by the slop as the slide is taken.
                    downX = e.x - slide
                    slideFrom = slide
                    // Sideways is for tabs; down is left to the dock (a flick down melts it).
                    parent?.requestDisallowInterceptTouchEvent(true)
                    removeCallbacks(hold)
                    Press.up(this, e.x, e.y, false)
                }
                if (sliding) { slide = e.x - downX; invalidate(); slider?.move(slide - slideFrom) }
                else if (abs(e.y - downY) > slop) removeCallbacks(hold)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                if (held) { if (slide != 0f) { back.snap(slide); slide = 0f; back.to(0f); go() }; return true }
                if (sliding) {
                    val dx = e.x - downX
                    vt?.addMovement(e); vt?.computeCurrentVelocity(1000)
                    val vx = vt?.xVelocity ?: 0f
                    vt?.recycle(); vt = null
                    // The pages followed the finger: they say whether it went. Else far enough, or flicked that way.
                    val went = slider?.letGo(dx - slideFrom, vx, false)
                        ?: if (abs(dx) > 56 * d || (abs(vx) > 900 * d && abs(dx) > 16 * d && (vx < 0) == (dx < 0))) {
                            onSwipe(if (dx < 0) 1 else -1); if (dx < 0) 1 else -1
                        } else 0
                    if (went != 0) {
                        // The new tab's words come in from the side the finger went to.
                        back.snap(-dx.coerceIn(-width * 0.4f, width * 0.4f) * 0.8f)
                    } else back.snap(dx)
                    slide = 0f
                    back.to(0f)
                    go()
                    return true
                }
                vt?.recycle(); vt = null
                // A tap while the words were still easing back: they carry on easing.
                if (slide != 0f) { back.snap(slide); slide = 0f; back.to(0f); go() }
                Press.up(this, e.x, e.y, true)
                Buzz.buzz(this, Buzz.Kind.TICK)
                if (endButton && e.x > width - 52 * d) onReload() else onOpen()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                Press.up(this, e.x, e.y, false)
                vt?.recycle(); vt = null
                if (sliding) { slider?.letGo(slide - slideFrom, 0f, true); back.snap(slide); slide = 0f; back.to(0f); go() }
            }
        }
        return true
    }
}

/**
 * A page loading, as light in glass: a soft mustard wash filling the glass as far as the page has come, its front
 * glowing and breathing, and a band of light gliding across now and then, as a sheen moves over a tilted pane.
 * Gradients made once and moved with a matrix; nothing made per frame.
 */
class LoadGlow(private val d: Float) {
    private val wash = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val front = Paint(Paint.ANTI_ALIAS_FLAG)
    private val washShader = LinearGradient(0f, 0f, 1f, 0f,
        intArrayOf(Retro.withAlpha(Retro.MUSTARD, 0f), Retro.withAlpha(Retro.MUSTARD, 0.10f), Retro.withAlpha(Retro.MUSTARD, 0.26f)),
        floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val sheenShader = LinearGradient(0f, 0f, 1f, 0f,
        intArrayOf(Color.TRANSPARENT, Retro.withAlpha(Color.WHITE, 0.05f), Retro.withAlpha(Color.WHITE, 0.20f), Retro.withAlpha(Color.WHITE, 0.05f), Color.TRANSPARENT),
        floatArrayOf(0f, 0.3f, 0.5f, 0.7f, 1f), Shader.TileMode.CLAMP)
    private val frontShader = RadialGradient(0f, 0f, 1f,
        intArrayOf(Retro.withAlpha(Retro.MUSTARD, 0.55f), Retro.withAlpha(Retro.MUSTARD, 0.18f), Retro.withAlpha(Retro.MUSTARD, 0f)),
        floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
    private val m = Matrix()
    private val part = RectF()

    init {
        wash.shader = washShader
        sheen.shader = sheenShader
        front.shader = frontShader
    }

    /** Over [r] (rounded by [radius]): loaded [k] of the way (0 to 1), shown at [alpha], at [nowMs]. */
    fun draw(c: Canvas, r: RectF, radius: Float, k: Float, alpha: Float, nowMs: Long) {
        val a = alpha.coerceIn(0f, 1f)
        if (a <= 0f || r.width() <= 0f || r.height() <= 0f) return
        // Each light is the glass's own rounded shape filled with its gradient: nothing is cut to a path (a rounded
        // cut, redrawn while it loads, stopped the emulator the screenshots are taken on).
        val fx = r.left + r.width() * k.coerceIn(0f, 1f)
        if (fx > r.left + 1f) {
            m.setScale(fx - r.left, 1f)
            m.postTranslate(r.left, 0f)
            washShader.setLocalMatrix(m)
            wash.alpha = (255 * a).toInt()
            part.set(r.left, r.top, maxOf(fx, r.left + 2 * radius), r.bottom)
            c.drawRoundRect(part, radius, radius, wash)
        }
        // The sheen: across in 1.1 s, eased, then a rest of 0.5 s.
        val p = ((nowMs % 1600L) / 1100f).coerceAtMost(1f)
        val e = p * p * (3f - 2f * p)
        val bw = maxOf(r.height() * 2.2f, r.width() * 0.34f)
        m.setScale(bw, 1f)
        m.postSkew(-0.45f, 0f)
        m.postTranslate(r.left - bw * 1.2f + (r.width() + bw * 1.6f) * e, r.top)
        sheenShader.setLocalMatrix(m)
        sheen.alpha = (255 * a).toInt()
        c.drawRoundRect(r, radius, radius, sheen)
        // The front, breathing (its light fades out within the glass, so the glass's shape is enough).
        val breath = 0.8f + 0.2f * kotlin.math.sin(nowMs / 1000f * 2f * Math.PI.toFloat() / 1.3f)
        val fr = r.height() * 0.95f
        m.setScale(fr, fr)
        m.postTranslate(fx, r.centerY())
        frontShader.setLocalMatrix(m)
        front.alpha = (255 * a * breath).toInt()
        c.drawRoundRect(r, radius, radius, front)
    }
}

/**
 * A site's tile: its icon filling the whole squircle under a pane of glass (a light across its top, a lit rim), as
 * Vault draws an app's mark; a logo with see-through edges sits on glass tinted its own colour; with no icon, its
 * 2 letters in a colour of its own (the same site, the same colour).
 */
class SiteTile(ctx: Context, private val sizeDp: Float = 56f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val art = MarkArt(d)
    private val r = RectF()
    private var icon: Bitmap? = null
    private var url: String? = null
    private var title: String? = null

    /** The site at [url]; its [title] tells its name's words for the letters ("North Point Community Church": NP). */
    fun set(url: String?, icon: Bitmap?, title: String? = null) {
        this.icon = icon?.takeIf { it.width >= 16 }
        this.url = url
        this.title = title
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) { val s = (sizeDp * d).toInt(); setMeasuredDimension(s, s) }

    override fun onDraw(c: Canvas) {
        r.set(0f, 0f, width.toFloat(), height.toFloat())
        art.draw(c, r, width * 0.29f, icon, url, title)
    }
}

/** Draws a site's mark as glass ([SiteTile], a card with no picture). Paints and gradients made once. */
class MarkArt(private val d: Float) {
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER }
    // A gradient one pixel tall, stretched over each tile with a matrix (nothing made per frame).
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, intArrayOf(Retro.withAlpha(android.graphics.Color.WHITE, 0.26f),
            Retro.withAlpha(android.graphics.Color.WHITE, 0.06f), 0), floatArrayOf(0f, 0.42f, 0.62f), android.graphics.Shader.TileMode.CLAMP)
    }
    private val foot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, intArrayOf(0, Retro.withAlpha(android.graphics.Color.BLACK, 0.22f)),
            floatArrayOf(0.6f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(android.graphics.Color.WHITE, 0.42f),
            Retro.withAlpha(android.graphics.Color.WHITE, 0.07f), android.graphics.Shader.TileMode.CLAMP)
    }
    private val m = android.graphics.Matrix()
    private val clip = android.graphics.Path()
    private val inner = RectF()

    /** [a]: how much it shows (each part faded as it's drawn, never through a layer). */
    fun draw(c: Canvas, r: RectF, radius: Float, icon: Bitmap?, url: String?, title: String? = null, a: Float = 1f) {
        val ai = (255 * a.coerceIn(0f, 1f)).toInt()
        pic.alpha = ai
        clip.reset()
        clip.addRoundRect(r, radius, radius, android.graphics.Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val look = icon?.let { Looks.of(it) }
        if (icon != null && look != null) {
            if (look.solid) {
                // The icon's own square fills the tile.
                c.drawBitmap(icon, null, r, pic)
            } else {
                // A logo with clear edges: glass in its own colour behind it, the logo large on it.
                fill.color = Retro.blend(Retro.SHEET, look.color, 0.38f)
                fill.alpha = ai
                c.drawRect(r, fill)
                val s = r.width() * 0.66f
                inner.set(r.centerX() - s / 2, r.centerY() - s / 2, r.centerX() + s / 2, r.centerY() + s / 2)
                c.drawBitmap(icon, null, inner, pic)
            }
        } else {
            val site = Address.site(Address.host(url))
            val tone = Retro.RING[(site.hashCode() and 0x7fffffff) % Retro.RING.size]
            fill.color = Retro.blend(Retro.SHEET, tone, 0.22f)
            fill.alpha = ai
            c.drawRect(r, fill)
            val two = Address.initials(url, title)
            letters.textSize = r.width() * (if (two.length > 1) 0.34f else 0.42f)
            letters.color = Retro.blend(tone, Retro.INK, 0.25f)
            letters.alpha = ai
            c.drawText(two, r.centerX(), r.centerY() + letters.textSize * 0.35f, letters)
        }
        // The pane of glass over it: light across the top, a little shade at the foot.
        m.setScale(1f, r.height()); m.postTranslate(0f, r.top)
        shine.shader.setLocalMatrix(m)
        foot.shader.setLocalMatrix(m)
        shine.alpha = ai; foot.alpha = ai
        c.drawRect(r, shine)
        c.drawRect(r, foot)
        c.restore()
        rim.alpha = ai
        rim.strokeWidth = max(1f, d * r.width() / (56 * d))
        rim.shader.setLocalMatrix(m)
        val h = rim.strokeWidth / 2
        inner.set(r.left + h, r.top + h, r.right - h, r.bottom - h)
        c.drawRoundRect(inner, radius - h, radius - h, rim)
    }

    /** What an icon is like, worked out once per picture: square to its edges, or a logo with clear edges, and its colour. */
    private class Look(val solid: Boolean, val color: Int)

    private object Looks {
        private val seen = java.util.WeakHashMap<Bitmap, Look>()
        fun of(b: Bitmap): Look? {
            seen[b]?.let { return it }
            if (b.isRecycled) return null
            // A picture kept on the graphics chip can't be read here: it's shown whole.
            if (b.config == Bitmap.Config.HARDWARE || b.width < 4 || b.height < 4) return Look(true, Retro.MUSTARD).also { seen[b] = it }
            val w = b.width; val h = b.height
            // Clear at any corner: a logo on nothing. Otherwise the icon is a tile of its own.
            val corners = intArrayOf(b.getPixel(1, 1), b.getPixel(w - 2, 1), b.getPixel(1, h - 2), b.getPixel(w - 2, h - 2))
            val solid = corners.all { android.graphics.Color.alpha(it) > 200 }
            var rs = 0L; var gs = 0L; var bs = 0L; var n = 0L
            val step = max(1, w / 12)
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val p = b.getPixel(x, y)
                    if (android.graphics.Color.alpha(p) > 160) { rs += android.graphics.Color.red(p); gs += android.graphics.Color.green(p); bs += android.graphics.Color.blue(p); n++ }
                    x += step
                }
                y += step
            }
            val color = if (n == 0L) Retro.MUSTARD else android.graphics.Color.rgb((rs / n).toInt(), (gs / n).toInt(), (bs / n).toInt())
            return Look(solid, color).also { seen[b] = it }
        }
    }
}

/**
 * The top of the screen over a page: while the page sits below the status bar, the bar is the colour along the page's
 * own top ([head], read from the screen; its theme-color until then), melting into the page over a few dp; once the
 * page has slid up under the bar, a soft dark fade over it instead, deepest at the very top, so the clock and the
 * battery read over whatever the page shows. Never a hard edge.
 */
class TopFade(ctx: Context) : View(ctx) {
    private val solid = Paint()
    private val fade = Paint()
    private var fadeFor = -1
    private var fadeTone = 1
    /** The fade in the colour before, fading out under a new page's. */
    private val was = Paint()
    private val toneK = Motion.text(1f)
    private val clock = Motion.Clock()
    /** The page's own colour, or 0 for the screen's: a new one crossfades in. */
    var tone = 0
        set(v) {
            if (field == v) return
            if (fadeFor > 0 && isShown && Motion.on) { was.shader = fade.shader; toneK.snap(0f); toneK.to(1f) }
            clock.rest()
            field = v
            invalidate()
        }
    /**
     * The colour along the top of the page itself, as it shows (0 until it's been read): the bar above a page that sits
     * below it is this, so the two meet with no edge (a site's theme-color can be another colour than its page).
     */
    var head = 0
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The bar's colour above the page: easing from one to the next, never switched. */
    private var bandTo = 0
    private var bandFrom = 0
    private val bandK = Motion.text(1f)
    private val soft = Paint()
    /** How far the bar's colour reaches down over the page's top, melting into it (the page's top is read just below). */
    val softDp = 26f
    /** How far the page sits below the top of the screen now (0: right under the bar). */
    var gap = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** The status bar's height. */
    var bar = 0
        set(v) { if (field != v) { field = v; invalidate() } }

    init { isClickable = false; isFocusable = false }

    /** The bar's colour as it shows now (0: none, the screen's own shows). */
    private fun bandNow(): Int {
        val k = bandK.value.coerceIn(0f, 1f)
        if (k >= 1f) return bandTo
        return when {
            bandFrom != 0 && bandTo != 0 -> Retro.blend(bandFrom, bandTo, k)
            bandTo != 0 -> Retro.withAlpha(bandTo, k)
            else -> Retro.withAlpha(bandFrom, 1f - k)
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val dt = clock.dt()
        // The bar's colour: the page's own top once read, its theme-color until then; a new one eases in from the last.
        val want = if (head != 0) head else tone
        if (want != bandTo) {
            val from = bandNow()
            if (isShown && Motion.on && gap > 0.5f && (from != 0 || want != 0)) { bandFrom = from; bandK.snap(0f); bandK.to(1f) }
            else bandK.snap(1f)
            bandTo = want
        }
        val moving = toneK.step(dt, clock.nowMs) or bandK.step(dt, clock.nowMs)
        if (moving) postInvalidateOnAnimation() else clock.rest()
        val tk = toneK.value.coerceIn(0f, 1f)
        if (tk >= 1f) was.shader = null
        val band = bandNow()
        if (gap > 0.5f && band != 0) {
            solid.color = band
            c.drawRect(0f, 0f, w, gap, solid)
            // Melting into the page (what scrolls up under it fades away into the bar rather than meeting an edge), in
            // 1 dp steps of the same colour, eased out: nothing made per frame as it eases. Less of it as the page slides under.
            val d = resources.displayMetrics.density
            val reach = softDp * d
            val steps = softDp.toInt()
            val under = if (bar > 0) (gap / bar).coerceIn(0f, 1f) else 1f
            for (i in 0 until steps) {
                val x = (i + 0.5f) / steps
                val f = 1f - x * x * (3f - 2f * x)
                soft.color = Retro.withAlpha(band, Color.alpha(band) / 255f * f * 0.92f * under)
                c.drawRect(0f, gap + reach * i / steps, w, gap + reach * (i + 1) / steps, soft)
            }
        }
        val k = if (bar > 0) (1f - gap / bar).coerceIn(0f, 1f) else 1f
        if (k <= 0.01f || height <= 0) return
        if (was.shader != null) { was.alpha = (255 * k).toInt(); c.drawRect(0f, 0f, w, height.toFloat(), was) }
        val c0 = if (tone != 0) tone else Retro.BG
        if (fadeFor != height || fadeTone != c0) {
            fadeFor = height; fadeTone = c0
            val s = (bar.toFloat() / height).coerceIn(0.1f, 1f)
            fade.shader = LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(Retro.withAlpha(c0, 0.86f), Retro.withAlpha(c0, 0.66f), Retro.withAlpha(c0, 0.3f), Retro.withAlpha(c0, 0f)),
                floatArrayOf(0f, s * 0.75f, s, 1f), Shader.TileMode.CLAMP)
        }
        fade.alpha = (255 * k * (if (was.shader != null) tk else 1f)).toInt()
        c.drawRect(0f, 0f, w, height.toFloat(), fade)
    }
}

/**
 * What the dock melts into while you read: no strip, a soft fade at the foot of the screen (the page runs on under
 * it) with a lock (or a warning for a plain http page) and the site in Space Mono, and, with Settings › Pages ›
 * How far you've read, a dot sliding down a short upright track beside it. While the page loads, light glides
 * under the name ([LoadGlow]). It answers only around the name: the rest of the fade lets touches through to the
 * page (a site's own bottom bar). Tap it for the dock, slide it sideways for the next tab, swipe up for the tabs.
 */
class ReadLine(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val fadePaint = Paint()
    private var fadeFor = -1
    private var fadeTone = 0
    /** The fade in the page's colour before it changed, fading out under the new one. */
    private val wasPaint = Paint()
    private val toneK = Motion.text(1f)
    /** The loading bar's light: fading in gently as a page starts and out once it's loaded (never just there or gone). */
    private val loadA = Motion.gentle(0f)
    /** The read dot beside the name, easing in (and the name making room for it) rather than appearing. */
    private val markA = Motion.text(0f)
    /** The name dipping out and back as it changes to another site's. */
    private val sayA = Motion.leave(1f)
    /** Held for a reload: the lock turning into a reload arrow that spins until the page is back (0 lock, 1 arrow). */
    private val spinA = Motion.pop(0f)
    private var spinning = false
    private var turn = 0f
    private var spunAt = 0L
    private val settleSpin = Runnable { spunAt = 0L; reloaded() }
    private var saying: String? = null
    private var sayingWarn = false
    private var cut: CharSequence = ""
    private var cutFor = ""
    private var cutW = -1
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.withAlpha(Retro.INK, 0.16f) }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Retro.MUSTARD }
    private val mark = RectF()
    private val glowBox = RectF()
    private val glow = LoadGlow(d)
    private val clock = Motion.Clock()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.6f * resources.displayMetrics.density }
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.mono; textSize = 12.5f * resources.displayMetrics.density }
    /** The navigation bar under it (the fade is deepest there, and its words stay above). */
    var inset = 0
        set(v) { if (field != v) { field = v; fadeFor = -1; invalidate() } }
    /** The page's colour to fade into (Settings › Look › Page's colour), or 0 for the house background: a new one crossfades in. */
    var tone = 0
        set(v) {
            if (field == v) return
            if (fadeFor > 0 && isShown && Motion.on) { wasPaint.shader = fadePaint.shader; toneK.snap(0f); toneK.to(1f) }
            field = v
            invalidate()
        }
    /** How clearly it shows: nothing while the dock is up over it, all of it once the dock has melted. */
    var lit = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    /** A finger sliding it sideways for the next tab: the words go with it, fading. */
    var slide = 0f
        set(v) { if (field != v) { field = v; invalidate() } }
    private var host = ""
    private var warn = false
    /** How far down it's read, 0 to 1; below 0 while it loads (no mark then). */
    private var read = -1f
    /** Loading, how far (0 to 1), or below 0 once loaded. */
    private var loadK = -1f
    /** Where it answers touches: around the name. */
    private var bandL = 0f
    private var bandR = 0f

    init {
        contentDescription = "Bring the bar up"
        isClickable = true
    }

    fun set(host: String, warn: Boolean) {
        if (host == (saying ?: this.host) && warn == (if (saying != null) sayingWarn else this.warn)) return
        contentDescription = "$host. Bring the bar up"
        // Showing, the old name dips out and the new one comes back in its place; else it's simply the new one.
        // (Never while it's hidden, under the tabs: it only moves as it's drawn, so it'd be left half gone.)
        if (lit > 0.01f && alpha > 0f && isShown && Motion.on && this.host.isNotEmpty()) {
            saying = host; sayingWarn = warn
            sayA.to(0f)
        } else { this.host = host; this.warn = warn; saying = null; sayA.snap(1f) }
        go()
    }

    /** Reloading from a hold: the lock becomes a turning arrow, spinning until [reloaded]. */
    fun reloading() {
        removeCallbacks(settleSpin)
        spunAt = android.os.SystemClock.uptimeMillis()
        spinning = true
        if (spinA.value < 0.05f) turn = 0f
        spinA.to(1f)
        if (!Motion.on) spinA.snap(1f)
        invalidate()
    }

    /** The page is back: the arrow finishes its turn and settles back into the lock. */
    fun reloaded() {
        if (!spinning) return
        // At least a turn, even for a page back at once, so the hold always shows it did something.
        val left = 520L - (android.os.SystemClock.uptimeMillis() - spunAt)
        if (left > 0L && Motion.on) { removeCallbacks(settleSpin); postDelayed(settleSpin, left); return }
        spinning = false
        spinA.to(0f)
        if (!Motion.on) spinA.snap(0f)
        invalidate()
    }

    /** Every change it's in the middle of, landed now: drawn for a picture of it, it's as it will be, never half faded. */
    fun settle() {
        saying?.let { n -> host = n; warn = sayingWarn; saying = null }
        sayA.snap(1f)
        spinning = false; spinA.snap(0f)
        toneK.snap(1f); wasPaint.shader = null
        loadA.snap(loadA.target)
        markA.snap(markA.target)
        clock.rest()
    }

    /** Drawn whole and still, as it is under a page that's back (lit, in the middle, every change landed): a picture of it. */
    fun drawWhole(c: Canvas, lit: Float = 1f) {
        settle()
        val l = this.lit; val sl = slide
        this.lit = lit; slide = 0f
        try { draw(c) } finally { this.lit = l; slide = sl }
    }

    /** Something here is moving: drawn again next frame. */
    private fun go() { invalidate() }

    /** Where its name sits, as a pill of glass would hold it (in its own place): what the tabs grow out of. */
    fun namePill(out: RectF) {
        val cy = height - inset - 16 * d
        var l = bandL + 14 * d
        var r = bandR - 14 * d
        if (r - l < 120 * d) { val m = if (r > l) (l + r) / 2 else width / 2f; l = m - 60 * d; r = m + 60 * d }
        out.set(l, cy - 17 * d, r, cy + 17 * d)
    }

    /** How far down the page is read, 0 to 1; -1 while it loads, when nothing's shown for it. */
    fun progress(k: Float) {
        val v = if (k < 0f) -1f else k.coerceIn(0f, 1f)
        if (abs(v - read) < 0.002f) return
        read = v
        markA.to(if (v >= 0f) 1f else 0f)
        invalidate()
    }

    /** The page loading [k] of the way (0 to 1), or -1 once it's loaded. */
    fun loading(k: Float) {
        if (k == loadK) return
        if (loadK < 0f && k >= 0f) clock.rest()
        loadK = k
        loadA.to(if (k >= 0f) 1f else 0f)
        invalidate()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        // Only around the name (and low enough): elsewhere the fade is just a look, and the page gets the touch.
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val low = e.y > height - inset - 40 * d
            if (!low || e.x < bandL || e.x > bandR) return false
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val foot = h - inset
        val dt = clock.dt()
        val now = clock.nowMs
        var moving = toneK.step(dt, now) or loadA.step(dt, now) or markA.step(dt, now) or sayA.step(dt, now) or spinA.step(dt, now)
        // The arrow turns quickly while the page reloads, slowing as it settles back into the lock.
        val sp = spinA.value.coerceIn(0f, 1.2f)
        if (spinning || sp > 0.01f) { turn = (turn + dt * 520f * sp.coerceAtMost(1f)) % 360f; moving = true }
        // The name gone out: the new one in its place, coming back.
        saying?.let { n -> if (sayA.value <= 0.04f) { host = n; warn = sayingWarn; saying = null; sayA.to(1f); moving = true } }
        // The fade: clear at the top, deepening to the house background by the words and over the navigation bar,
        // where the page still shows faintly through it (no edge anywhere). It's there under a dock that's up too.
        val want = if (tone != 0) tone else Retro.BG
        if (fadeFor != height || fadeTone != want) {
            fadeFor = height; fadeTone = want
            val bg = want
            val s = (foot / h).coerceIn(0.05f, 1f)
            fadePaint.shader = LinearGradient(0f, 0f, 0f, h,
                intArrayOf(Retro.withAlpha(bg, 0f), Retro.withAlpha(bg, 0.22f), Retro.withAlpha(bg, 0.6f), Retro.withAlpha(bg, 0.8f), Retro.withAlpha(bg, 0.86f)),
                floatArrayOf(0f, s * 0.35f, s * 0.7f, s, 1f), Shader.TileMode.CLAMP)
        }
        val tk = toneK.value.coerceIn(0f, 1f)
        if (tk < 1f && wasPaint.shader != null) {
            wasPaint.alpha = 255
            c.drawRect(0f, 0f, width.toFloat(), h, wasPaint)
            fadePaint.alpha = (255 * tk).toInt()
        } else { fadePaint.alpha = 255; wasPaint.shader = null }
        c.drawRect(0f, 0f, width.toFloat(), h, fadePaint)
        // Its words, mark and loading light only once the dock has melted into it.
        if (lit <= 0.01f) { if (moving) postInvalidateOnAnimation() else clock.rest(); return }
        val cy = foot - 16 * d
        val color = if (warn) Retro.BRICK else Retro.INK
        val off = slide * 0.6f
        val a = lit.coerceIn(0f, 1f) * (1f - abs(slide) / (width * 0.5f)).coerceIn(0f, 1f)
        val say = sayA.value.coerceIn(0f, 1f)
        words.color = Retro.withAlpha(color, a * 0.86f * say)
        ink.color = Retro.withAlpha(if (warn) Retro.BRICK else Retro.DIM, a * say)
        // Cut to fit once per name and width, not every frame.
        if (cutFor != host || cutW != width) { cutFor = host; cutW = width; cut = TextUtils.ellipsize(host, words, width - 96 * d, TextUtils.TruncateAt.END) }
        val text = cut
        val tw = words.measureText(text, 0, text.length)
        val mk = markA.value.coerceIn(0f, 1f)
        val markW = 14 * d * mk
        val x = (width - tw - 18 * d - markW) / 2f
        bandL = x - 28 * d
        bandR = x + tw + 18 * d + markW + 28 * d
        // Loading: light gliding along a slim glass bar under the name, fading away once the page is in.
        val la = loadA.value.coerceIn(0f, 1f)
        val loadingNow = loadK >= 0f && Motion.on
        if (la > 0.01f) {
            glowBox.set(x - 6 * d, cy + 9 * d, x + tw + 24 * d + markW, cy + 12 * d)
            glowBox.offset(off, 0f)
            track.alpha = (41 * a * la).toInt()
            c.drawRoundRect(glowBox, glowBox.height() / 2, glowBox.height() / 2, track)
            glowBox.inset(0f, -2.5f * d)
            glow.draw(c, glowBox, glowBox.height() / 2, if (loadK >= 0f) loadK else 1f, a * 1.4f * la, now)
        }
        c.save()
        c.translate(off, 0f)
        if (sp <= 0.01f) Glyphs.draw(c, if (warn) Glyphs.G.GLOBE else Glyphs.G.LOCK, x + 6 * d, cy, 13 * d, ink)
        else {
            // The lock shrinks away as the arrow grows in its place, turning (a pop: a little bigger as it arrives).
            val inkA = ink.alpha
            val k = sp.coerceIn(0f, 1f)
            if (k < 1f) {
                ink.alpha = (inkA * (1f - k)).toInt()
                c.save(); c.scale(1f - 0.5f * k, 1f - 0.5f * k, x + 6 * d, cy)
                Glyphs.draw(c, if (warn) Glyphs.G.GLOBE else Glyphs.G.LOCK, x + 6 * d, cy, 13 * d, ink)
                c.restore()
            }
            ink.color = Retro.withAlpha(Retro.MUSTARD, a * say * k)
            c.save()
            c.rotate(turn, x + 6 * d, cy)
            Glyphs.draw(c, Glyphs.G.RELOAD, x + 6 * d, cy, 14 * d * sp.coerceAtLeast(0.5f), ink)
            c.restore()
            ink.color = Retro.withAlpha(if (warn) Retro.BRICK else Retro.DIM, a * say)
        }
        c.drawText(text, 0, text.length, x + 18 * d, cy + words.textSize * 0.35f, words)
        // Where you are on the page, as a scroll bar says it: a dot sliding down a short upright track beside
        // the site (never a line filling across, which reads as still loading).
        val m = ((lit - 0.25f) / 0.75f).coerceIn(0f, 1f) * a * mk
        if (m > 0f) {
            val mx = x + 18 * d + tw + 11 * d
            val half = 7 * d
            track.alpha = (41 * m).toInt()
            mark.set(mx - 1.25f * d, cy - half, mx + 1.25f * d, cy + half)
            c.drawRoundRect(mark, 1.25f * d, 1.25f * d, track)
            fill.alpha = (255 * m).toInt()
            val r = 2.75f * d
            c.drawCircle(mx, cy - half + r * 0.6f + (2 * half - r * 1.2f) * read.coerceAtLeast(0f), r, fill)
        }
        c.restore()
        if (loadingNow || moving || la > 0.01f && loadK < 0f) postInvalidateOnAnimation() else clock.rest()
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
