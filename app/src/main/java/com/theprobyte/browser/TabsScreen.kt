package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The tabs: the page you're on stays behind, dimmed, and your tabs ride along a carousel low on the screen, the
 * one in the middle big. Slide sideways through them, tap the middle one to go to it (a side one comes to the
 * middle), flick one up to close it (the pill brings it back). Tabs untouched for a week fold into a pile at
 * the start by themselves; tap it to tidy them one by one ([TidyScreen]). A tab making sound sits above, with
 * pause and mute. The dock: back, Tabs or Private (each its own carousel; private ones are closed and
 * forgotten together with a hold), + for a new one, and more.
 *
 * It comes up out of the dock: a swipe up on it ([BrowserScreen]) draws this in as far as the finger has gone
 * ([reveal]): the page blurs and dims behind, the carousel rises and its cards spread from the middle. Let go and
 * it lands ([settle]), or sinks away again. Back, or a tab picked, sends it down the same way.
 */
@SuppressLint("ViewConstructor")
class TabsScreen(host: MainActivity, private val browser: BrowserScreen) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val behind = Behind(context)
    private val page = Page(context, bottomAlign = true)
    private val title = Ui.title(context, "", 30f)
    private val sub = Ui.text(context, "", 14f, Fonts.body, Retro.DIM)
    private val playing = Ui.hbox(context)
    private val name = Ui.text(context, "", 21f, Fonts.display, Retro.INK).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val where = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; isSingleLine = true }
    private val ride = TabRide(context)
    private val foot = FrameLayout(context)
    private var privateSide = Tabs.now?.isPrivate == true
    private val sides = FrameLayout(context)

    override val way: Way get() = Way.FADE
    /** Over the browser, which stays in view under it while it comes and goes. */
    override val glass: Boolean get() = true

    /** How far it has come in: 0, the page as it was; 1, the tabs. */
    private var openK = 0f
    private var openRun: Motion.Runner? = null

    init {
        // Nothing of its own behind it: until it has come in, the page under it shows through.
        background = null
        addView(behind, LayoutParams(Ui.MATCH, Ui.MATCH))
        val head = Ui.vbox(context)
        head.setPadding((6 * d).toInt(), (28 * d).toInt(), 0, (10 * d).toInt())
        head.addView(title)
        head.addView(sub, Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (6 * d).toInt())
        page.content.addView(head, Ui.lp())
        playing.visibility = View.GONE
        page.content.addView(playing, Ui.lp(top = (10 * d).toInt(), bottom = (6 * d).toInt()))
        page.content.addView(name, Ui.lp(top = (18 * d).toInt()))
        page.content.addView(where, Ui.lp(top = (2 * d).toInt()))
        // The carousel runs edge to edge, out past the page's own margins.
        page.content.addView(ride, LinearLayout.LayoutParams(Ui.MATCH, (300 * d).toInt()).apply {
            leftMargin = (-14 * d).toInt(); rightMargin = (-14 * d).toInt(); topMargin = (8 * d).toInt()
        })
        page.content.addView(foot, Ui.lp(h = (52 * d).toInt(), top = (4 * d).toInt()))

        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() }.apply { size = 48 })
        bar.addView(sides, LinearLayout.LayoutParams(0, (48 * d).toInt(), 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        bar.addView(RoundButton(context, Glyphs.G.PLUS, filled = true) {
            host.pop()
            browser.newTab(isPrivate = privateSide)
        }.apply { size = 48; contentDescription = "New tab" })
        val more = RoundButton(context, Glyphs.G.MORE) {}.apply { size = 48 }
        more.setOnClickListener { v ->
            Buzz.buzz(v, Buzz.Kind.TICK)
            val rows = ArrayList<MenuPop.Row>()
            if (!privateSide) rows.add(MenuPop.Row("New private tab", Glyphs.G.EYE, color = Retro.TEAL) { host.pop(); browser.newTab(isPrivate = true) })
            if (Tabs.all.any { Tabs.old(it) }) rows.add(MenuPop.Row("Tidy last week's tabs", Glyphs.G.LAYERS) { tidy() })
            rows.add(MenuPop.Row("Close every tab", Glyphs.G.CLOSE, color = Retro.BRICK, gap = rows.isNotEmpty()) { host.pop(); browser.closeAll() })
            MenuPop(context, v, rows, { host.note(it) }).open(this)
        }
        bar.addView(more, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (6 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))

        ride.onCenter = { sayCenter() }
        ride.onOpen = { t -> host.pop(); browser.select(Tabs.all.indexOf(t)) }
        ride.onClose = { t -> closeOne(t) }
        ride.onPile = { tidy() }
        behind.set(Tabs.now?.thumb)
        build(true)
        // Its own coming in carries the carousel up, so the cards don't rise a second time.
        ride.landed()
        reveal(0f)
        listenForSound()
    }

    /** As far in as [k]: the page behind blurring and dimming, everything else rising from the dock. */
    fun reveal(k: Float) {
        openK = k
        // The page behind goes soft and dim first, so the tabs never come in over its words.
        behind.alpha = (k * 1.7f).coerceIn(0f, 1f)
        // The browser itself frosts too (the house's kept blurs, nothing blurred afresh), so it's soft all the way.
        browser.frost = (k * 1.7f).coerceIn(0f, 1f)
        page.alpha = ((k - 0.3f) / 0.6f).coerceIn(0f, 1f)
        page.translationY = (1f - k) * 200 * d
        ride.spread = (0.45f + 0.55f * k).coerceIn(0f, 1.06f)
    }

    /** Comes the rest of the way in (to 1) or goes back down (to 0), carrying on at [speed] (per second). */
    fun settle(to: Float, speed: Float = 0f, done: () -> Unit = {}) {
        openRun?.cancel()
        val s = if (to >= 1f) Motion.sheet(openK) else Motion.leave(openK)
        s.snap(openK, speed)
        s.to(to)
        openRun = Motion.run(this, s, { reveal(it) }, done)
    }

    override fun leave(done: () -> Unit) = settle(0f, done = done)

    override fun backPull(p: Float, fromLeft: Boolean) { openRun?.cancel(); reveal(1f - 0.3f * p) }

    override fun backSettle() = settle(1f)

    override fun onLeaving() { browser.onTop() }

    override fun onShown() { build(false) }

    /** What the carousel holds: this side's tabs (last week's folded into the pile, first), and where to start. */
    private fun build(first: Boolean) {
        val now = System.currentTimeMillis()
        val mine = Tabs.all.filter { it.isPrivate == privateSide }
        val old = if (privateSide) emptyList() else mine.filter { Tabs.old(it, now) }
        val fresh = mine - old.toSet()
        val items = ArrayList<Tab?>()
        if (old.isNotEmpty()) items.add(null)
        items.addAll(fresh)
        ride.pileCount = old.size
        val at = items.indexOf(Tabs.now).let { if (it >= 0) it else items.size - 1 }
        ride.set(items, at.coerceAtLeast(0), first)
        val n = mine.size
        title.text = if (privateSide) (if (n == 1) "1 private tab" else "$n private tabs") else if (n == 1) "1 tab" else "$n tabs"
        sub.text = when {
            privateSide -> "Gone, and their sites forgotten, once you close them"
            old.isNotEmpty() -> "${old.size} from last week folded away"
            else -> "The page you're on stays behind"
        }
        sayCenter()
        sayFoot()
        saySides()
    }

    private fun saySides() {
        sides.removeAllViews()
        val priv = Tabs.all.count { it.isPrivate }
        if (priv == 0 && !privateSide) {
            sides.addView(Ui.text(context, "Flick one up to close it", 13f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            return
        }
        val pub = Tabs.all.count { !it.isPrivate }
        val p = Ui.pills(context, listOf("Tabs $pub", "Private $priv"), if (privateSide) 1 else 0) { i ->
            privateSide = i == 1
            build(true)
        }
        sides.addView(p, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    /** Under the carousel: how to close one, or (private) the hold that closes them all. */
    private fun sayFoot() {
        foot.removeAllViews()
        if (privateSide && Tabs.all.any { it.isPrivate }) {
            foot.addView(HoldPill(context, "Hold to close them and forget their sites", Retro.TEAL, 900L, { host.note(it) }) { closePrivate() },
                FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        } else if (Tabs.all.count { it.isPrivate } > 0) {
            foot.addView(Ui.text(context, "Flick one up to close it", 13f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
    }

    private fun sayCenter() {
        val i = ride.center
        val items = ride.items
        val t = items.getOrNull(i)
        val tabsShown = items.count { it != null }
        when {
            items.isEmpty() -> { name.text = if (privateSide) "No private tabs" else "No tabs"; where.text = "+ makes one" }
            t == null -> { name.text = "Last week's tabs"; where.text = "${ride.pileCount} untouched for a week · tap to tidy" }
            else -> {
                name.text = t.name
                val pos = items.subList(0, i + 1).count { it != null }
                where.text = (if (t.blank) "" else Address.site(Address.host(t.url)) + " · ") + "$pos of $tabsShown"
            }
        }
    }

    private fun closeOne(t: Tab) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        browser.close(t)
        if (Tabs.all.none { it.isPrivate } && privateSide) privateSide = false
        build(false)
    }

    private fun closePrivate() {
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        val priv = Tabs.all.filter { it.isPrivate }
        for (t in priv) browser.close(t, quietly = true)
        privateSide = false
        host.note("Private tabs closed; their sites are forgotten")
        build(true)
    }

    private fun tidy() {
        host.push(TidyScreen(host, browser))
    }

    // ---- A tab making sound ----

    /** Each open tab's page is asked whether it's playing: the first that is gets the row over the carousel. */
    private fun listenForSound() {
        for (t in Tabs.all) {
            val w = t.web ?: continue
            if (t.blank) continue
            w.evaluateJavascript(SOUND) { v ->
                val state = v?.trim('"').orEmpty()
                if (state.isNotEmpty() && playing.visibility != View.VISIBLE && t in Tabs.all) showPlaying(t, state)
            }
        }
    }

    private fun showPlaying(t: Tab, state: String) {
        playing.removeAllViews()
        playing.background = Glass(22 * d, d, null, Glass.Depth.PANEL)
        playing.gravity = Gravity.CENTER_VERTICAL
        playing.setPadding((12 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        val tile = SiteTile(context, 40f)
        tile.set(t.url, t.icon)
        playing.addView(tile)
        val words = Ui.vbox(context)
        val label = Ui.label(context, "")
        words.addView(label)
        words.addView(Ui.text(context, t.name, 15f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }, Ui.lp(top = (2 * d).toInt()))
        playing.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt(); rightMargin = (8 * d).toInt() })
        var now = state
        val play = RoundButton(context, Glyphs.G.PAUSE) {}.apply { size = 44 }
        val mute = Ui.button(context, "") {}
        fun say() {
            label.text = when (now) { "on" -> "MAKING SOUND"; "muted" -> "PLAYING, MUTED"; else -> "PAUSED" }
            play.glyph = if (now == "paused") Glyphs.G.PLAY else Glyphs.G.PAUSE
            play.contentDescription = if (now == "paused") "Play" else "Pause"
            play.invalidate()
            mute.text = if (now == "muted") "Sound on" else "Mute"
            mute.visibility = if (now == "paused") View.GONE else View.VISIBLE
        }
        play.setOnClickListener {
            Buzz.buzz(it, Buzz.Kind.TICK)
            t.web?.evaluateJavascript(if (now == "paused") PLAY else PAUSE) { v -> now = v?.trim('"')?.ifEmpty { "paused" } ?: "paused"; say() }
        }
        mute.setOnClickListener {
            Buzz.buzz(it, Buzz.Kind.TICK)
            t.web?.evaluateJavascript(if (now == "muted") UNMUTE else MUTE) { v -> v?.trim('"')?.takeIf { it.isNotEmpty() }?.let { now = it }; say() }
        }
        playing.addView(mute, LinearLayout.LayoutParams(Ui.WRAP, (44 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
        playing.addView(play)
        playing.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); host.pop(); browser.select(Tabs.all.indexOf(t)) }
        Ui.pressable(playing, 0.98f)
        say()
        Motion.show(playing, true)
    }

    companion object {
        /** "on", "muted", "paused" (paused here by Kite) or "" (nothing playing). */
        private const val SOUND = "(function(){var m=[].slice.call(document.querySelectorAll('video,audio'));" +
            "var p=m.filter(function(e){return !e.paused&&!e.ended});" +
            "if(p.length)return p.some(function(e){return !e.muted&&e.volume>0})?'on':'muted';" +
            "return m.some(function(e){return e.__kitePaused})?'paused':'';})()"
        private const val PAUSE = "(function(){[].forEach.call(document.querySelectorAll('video,audio'),function(e){if(!e.paused){e.__kitePaused=1;e.pause();}});return 'paused';})()"
        private const val PLAY = "(function(){var s='';[].forEach.call(document.querySelectorAll('video,audio'),function(e){if(e.__kitePaused){e.__kitePaused=0;e.play();s=(e.muted||!e.volume)?'muted':'on';}});return s||'paused';})()"
        private const val MUTE = "(function(){[].forEach.call(document.querySelectorAll('video,audio'),function(e){e.muted=true;});return 'muted';})()"
        private const val UNMUTE = "(function(){[].forEach.call(document.querySelectorAll('video,audio'),function(e){e.muted=false;});return 'on';})()"
    }

    /** The page you were on, behind everything: soft, and dimmed so the carousel reads over it. */
    private class Behind(ctx: Context) : View(ctx) {
        private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val veil = Paint().apply { color = Retro.withAlpha(Retro.BG, 0.76f) }
        /** The foot of the picture fading into the background, so no edge shows where it ends. */
        private val foot = Paint()
        private var footFor = -1f
        private val r = RectF()
        private var b: Bitmap? = null

        fun set(bmp: Bitmap?) {
            b = bmp
            val d = resources.displayMetrics.density
            setRenderEffect(if (bmp == null) null else android.graphics.RenderEffect.createBlurEffect(10 * d, 10 * d, android.graphics.Shader.TileMode.CLAMP))
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            c.drawColor(Retro.BG)
            val bmp = b
            if (bmp != null) {
                val s = width / bmp.width.toFloat()
                r.set(0f, 0f, width.toFloat(), bmp.height * s)
                c.drawBitmap(bmp, null, r, pic)
                if (r.bottom < height) {
                    val top = r.bottom - r.height() * 0.22f
                    if (footFor != r.bottom) {
                        footFor = r.bottom
                        foot.shader = android.graphics.LinearGradient(0f, top, 0f, r.bottom, Retro.withAlpha(Retro.BG, 0f), Retro.BG, android.graphics.Shader.TileMode.CLAMP)
                    }
                    c.drawRect(0f, top, width.toFloat(), r.bottom + 1f, foot)
                }
            }
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), veil)
        }
    }
}

/**
 * The carousel of tabs, drawn on one canvas: the middle card big and lit if it's the tab you're on, the ones
 * beside it smaller and quieter, further ones fading out at the edges. [items]: a tab, or null for the pile of
 * last week's tabs.
 */
@SuppressLint("ViewConstructor")
class TabRide(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    var items: List<Tab?> = emptyList()
        private set
    var pileCount = 0
    var onCenter: () -> Unit = {}
    var onOpen: (Tab) -> Unit = {}
    var onClose: (Tab) -> Unit = {}
    var onPile: () -> Unit = {}

    /** Which item is in the middle (fractional while moving). */
    private val pos = Motion.follow(0f)
    /** The middle card flicked up: how far, in pixels (negative is up). */
    private val lift = Motion.follow(0f)
    private val rise = Motion.gentle(1f)
    private var runner: Motion.Runner? = null
    var center = 0
        private set
    /** How far the cards have spread out from the middle (less while the tabs are coming in). */
    var spread = 1f
        set(v) { if (field != v) { field = v; invalidate() } }

    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Retro.MUSTARD }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d; color = Retro.withAlpha(Retro.INK, 0.12f) }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textAlign = Paint.Align.CENTER; color = Retro.DIM }
    private val clip = Path()
    private val r = RectF()
    private val src = android.graphics.Rect()

    /** Card sizes: the middle one, those beside it, and the spacing between their middles. */
    private val bigW = 174 * d
    private val bigH = 272 * d
    private val sideW = 124 * d
    private val sideH = 218 * d
    private val step = 100 * d

    fun set(list: List<Tab?>, at: Int, first: Boolean) {
        items = list
        val keep = if (first) at else center.coerceIn(0, max(0, list.size - 1))
        pos.snap(keep.toFloat())
        center = keep
        lift.snap(0f)
        if (first && Motion.on) { rise.snap(0f); rise.to(1f) }
        contentDescription = "Tabs. Slide sideways to go through them"
        go()
    }

    /** Already in place: no rising in of its own. */
    fun landed() { rise.snap(1f) }

    private fun go() {
        runner?.cancel()
        runner = Motion.run(this, pos, { invalidate() })
        // The lift and the rise are stepped in onDraw too; a frame is asked for while any moves.
        postInvalidateOnAnimation()
    }

    private val clock = Motion.Clock()

    // ---- Drawing ----

    override fun onDraw(c: Canvas) {
        val dt = clock.dt()
        val moving = lift.step(dt, clock.nowMs) or rise.step(dt, clock.nowMs)
        if (items.isEmpty()) { if (moving) postInvalidateOnAnimation() else clock.rest(); return }
        val p = pos.value
        val newCenter = p.roundToInt().coerceIn(0, items.size - 1)
        if (newCenter != center) { center = newCenter; Buzz.buzz(this, Buzz.Kind.SOFT); onCenter() }
        // Furthest first, so the middle one is drawn on top.
        val order = items.indices.sortedByDescending { abs(it - p) }
        for (i in order) {
            val o = i - p
            val a = abs(o)
            if (a > 2.6f) continue
            card(c, i, o)
        }
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    /** Where item [o] from the middle sits: its rect into [r]; its alpha returned. */
    private fun place(o: Float): Float {
        val a = abs(o)
        val k = min(a, 1f)
        val w = bigW + (sideW - bigW) * k - if (a > 1f) (a - 1f) * 8 * d else 0f
        val h = bigH + (sideH - bigH) * k - if (a > 1f) (a - 1f) * 22 * d else 0f
        // Beyond the cards beside the middle, the rest close up, so the next one out peeks in at the edge.
        val dx = if (a <= 1f) step * a else step + 75 * d * (a - 1f)
        val cx = width / 2f + (if (o < 0) -dx else dx) * spread
        val bottom = height - 10 * d - 22 * d * k
        val up = (1f - rise.value) * (60 * d + 30 * d * a)
        r.set(cx - w / 2, bottom - h + up, cx + w / 2, bottom + up)
        val fade = if (a <= 1f) 1f - 0.18f * a else (0.82f - 0.45f * (a - 1f)).coerceAtLeast(0f)
        return fade * rise.value.coerceIn(0f, 1f)
    }

    private fun card(c: Canvas, i: Int, o: Float) {
        var alpha = place(o)
        val t = items[i]
        if (i == center && abs(o) < 0.5f && lift.value != 0f) {
            r.offset(0f, lift.value)
            alpha *= (1f + lift.value / (height * 0.9f)).coerceIn(0f, 1f)
        }
        if (alpha <= 0.01f) return
        val radius = 16 * d
        val save = c.saveLayerAlpha(r.left - 4 * d, r.top - 4 * d, r.right + 4 * d, r.bottom + 4 * d, (255 * alpha).toInt())
        if (t == null) { pile(c, radius); c.restoreToCount(save); return }
        clip.reset()
        clip.addRoundRect(r, radius, radius, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val b = t.thumb
        if (b != null) {
            // The top of its page, filling the card.
            val s = max(r.width() / b.width, r.height() / b.height)
            src.set(0, 0, min(b.width, (r.width() / s).toInt()), min(b.height, (r.height() / s).toInt()))
            src.offset((b.width - src.width()) / 2, 0)
            c.drawBitmap(b, src, r, pic)
        } else {
            fill.color = Retro.SHEET
            c.drawRect(r, fill)
            val tone = Retro.RING[(Address.site(Address.host(t.url)).hashCode() and 0x7fffffff) % Retro.RING.size]
            fill.color = Retro.withAlpha(tone, 0.14f)
            c.drawRect(r, fill)
            if (t.blank) {
                ink.color = Retro.withAlpha(Retro.INK, 0.4f)
                ink.strokeWidth = 0f
                Glyphs.draw(c, Glyphs.G.SEARCH, r.centerX(), r.centerY() - 8 * d, 30 * d, ink)
                small.textSize = 12.5f * d
                c.drawText("New tab", r.centerX(), r.centerY() + 30 * d, small)
            } else {
                big.textSize = r.width() * 0.28f
                big.color = tone
                c.drawText(Address.initials(t.url), r.centerX(), r.centerY() + big.textSize * 0.15f, big)
                small.textSize = 12f * d
                val site = TextUtils.ellipsize(Address.site(Address.host(t.url)), small, r.width() - 20 * d, TextUtils.TruncateAt.END)
                c.drawText(site, 0, site.length, r.centerX(), r.centerY() + big.textSize * 0.15f + 26 * d, small)
            }
        }
        c.restore()
        c.drawRoundRect(r, radius, radius, edge)
        if (t === Tabs.now) c.drawRoundRect(r, radius, radius, ring)
        if (t.isPrivate) {
            ink.color = Retro.TEAL
            ink.strokeWidth = 0f
            Glyphs.draw(c, Glyphs.G.EYE, r.right - 16 * d, r.top + 16 * d, 14 * d, ink)
        }
        c.restoreToCount(save)
    }

    /** Last week's tabs, folded: three cards fanned, the count on top. */
    private fun pile(c: Canvas, radius: Float) {
        val base = RectF(r)
        for (k in 2 downTo 0) {
            c.save()
            c.rotate((k - 1) * 5f, base.centerX(), base.bottom)
            val inset = k * 6 * d
            r.set(base.left + inset, base.top + inset * 1.5f, base.right - inset, base.bottom)
            fill.color = if (k == 0) Retro.SHEET else Retro.withAlpha(Retro.SHEET, 0.7f)
            c.drawRoundRect(r, radius, radius, fill)
            c.drawRoundRect(r, radius, radius, edge)
            c.restore()
        }
        r.set(base)
        ink.color = Retro.MUSTARD
        ink.strokeWidth = 0f
        Glyphs.draw(c, Glyphs.G.LAYERS, r.centerX(), r.centerY() - 34 * d, 26 * d, ink)
        big.textSize = r.width() * 0.26f
        big.color = Retro.INK
        c.drawText("$pileCount", r.centerX(), r.centerY() + 16 * d, big)
        small.textSize = 12f * d
        c.drawText("last week", r.centerX(), r.centerY() + 38 * d, small)
    }

    // ---- Touch ----

    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var startPos = 0f
    private var mode = 0 // 0 undecided, 1 sideways, 2 flicking up
    private var vt: VelocityTracker? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (items.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; mode = 0
                runner?.cancel()
                startPos = pos.value
                pos.snap(pos.value)
                vt?.recycle(); vt = VelocityTracker.obtain(); vt?.addMovement(e)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                val dx = e.x - downX
                val dy = e.y - downY
                if (mode == 0) {
                    if (abs(dx) > slop && abs(dx) > abs(dy)) mode = 1
                    else if (dy < -slop && abs(dy) > abs(dx) && onMiddle(downX, downY) && items.getOrNull(center) != null) mode = 2
                    else if (dy > slop) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                }
                if (mode == 1) {
                    val v = startPos - dx / step
                    // Past the ends it gives like rubber.
                    val lo = 0f; val hi = (items.size - 1).toFloat()
                    val held = when { v < lo -> lo - (lo - v) * 0.35f; v > hi -> hi + (v - hi) * 0.35f; else -> v }
                    pos.snap(held)
                    invalidate()
                } else if (mode == 2) {
                    lift.snap(min(0f, dy))
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(e)
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                val vy = vt?.yVelocity ?: 0f
                vt?.recycle(); vt = null
                val up = e.actionMasked == MotionEvent.ACTION_UP
                when (mode) {
                    1 -> {
                        val speed = -vx / step
                        val target = (pos.value + speed * 0.22f).roundToInt().coerceIn(0, items.size - 1)
                        pos.snap(pos.value, speed)
                        pos.to(target.toFloat())
                        go()
                    }
                    2 -> {
                        val t = items.getOrNull(center)
                        if (up && t != null && (lift.value < -110 * d || vy < -1400 * d / 2.6f)) {
                            lift.snap(lift.value, vy)
                            lift.to(-height.toFloat() * 1.2f)
                            postInvalidateOnAnimation()
                            postDelayed({ onClose(t) }, 160)
                        } else {
                            lift.snap(lift.value, vy)
                            lift.to(0f)
                            postInvalidateOnAnimation()
                        }
                    }
                    else -> if (up) tap(e.x, e.y)
                }
                mode = 0
            }
        }
        return true
    }

    private fun onMiddle(x: Float, y: Float): Boolean {
        place(center - pos.value)
        return r.contains(x, y)
    }

    private fun tap(x: Float, y: Float) {
        // The front-most card under the finger: the middle one first.
        val p = pos.value
        for (i in items.indices.sortedBy { abs(it - p) }) {
            place(i - p)
            if (!r.contains(x, y)) continue
            Buzz.buzz(this, Buzz.Kind.TICK)
            if (i == center) {
                val t = items[i]
                if (t == null) onPile() else onOpen(t)
            } else {
                pos.to(i.toFloat())
                go()
            }
            return
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        runner?.cancel()
    }
}

/**
 * Tidy tabs (16): the tabs untouched for a week, one card at a time. Keep (right, or the button) and it's
 * looked at again in a week; Close (left) and it goes. Undo brings back the last one, either way.
 */
@SuppressLint("ViewConstructor")
class TidyScreen(host: MainActivity, private val browser: BrowserScreen) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val queue = ArrayList(Tabs.all.filter { Tabs.old(it) }.sortedBy { it.seenAt })
    private val total = queue.size
    private var at = 0
    /** What was done, for Undo: the tab, and how to undo it. */
    private val done = ArrayList<Pair<Tab, () -> Unit>>()
    private val count = Ui.text(context, "", 14f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val stack = FrameLayout(context)
    private var card: TidyCard? = null
    private val undoButton = RoundButton(context, Glyphs.G.UNDO) { undo() }.apply { size = 48 }
    private val closeButton = Ui.button(context, "Close", glyph = Glyphs.G.CLOSE) { decide(false) }
    private val keepButton = Ui.button(context, "Keep", filled = true, accent = Retro.TEAL, glyph = Glyphs.G.CHECK) { decide(true) }

    override val way: Way get() = Way.RISE

    init {
        val head = Ui.vbox(context)
        head.setPadding((6 * d).toInt(), (28 * d).toInt(), 0, (14 * d).toInt())
        head.addView(Ui.title(context, "Tidy tabs", 30f))
        head.addView(count, Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(stack, Ui.lp(h = (430 * d).toInt()))
        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() }.apply { size = 48 })
        bar.addView(undoButton, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (6 * d).toInt() })
        bar.addView(closeButton, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (10 * d).toInt(); rightMargin = (8 * d).toInt() })
        bar.addView(keepButton, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f))
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        show(true)
    }

    override fun onLeaving() { browser.onTop() }

    private fun show(first: Boolean) {
        stack.removeAllViews()
        undoButton.alpha = if (done.isEmpty()) 0.4f else 1f
        val t = queue.getOrNull(at)
        if (t == null) {
            count.text = if (total == 0) "Nothing untouched for a week" else "All tidy"
            card = null
            val box = Ui.vbox(context)
            box.gravity = Gravity.CENTER
            box.addView(GlyphView(context, Glyphs.G.CHECK, Retro.TEAL), LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()))
            val kept = done.count { it.first in Tabs.all }
            box.addView(Ui.text(context, if (total == 0) "Every tab has been looked at this week." else "$kept kept, ${done.size - kept} closed.", 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER },
                Ui.lp(top = (12 * d).toInt()))
            stack.addView(box, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            closeButton.visibility = View.GONE
            keepButton.swap("Done", Glyphs.G.CHECK)
            keepButton.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); host.pop() }
            return
        }
        count.text = "${at + 1} of $total · untouched a week or more"
        closeButton.visibility = View.VISIBLE
        keepButton.swap("Keep", Glyphs.G.CHECK)
        keepButton.setOnClickListener { decide(true) }
        val c = TidyCard(context, t) { keep -> decide(keep, flung = true) }
        card = c
        stack.addView(c, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (!first && Motion.on) { c.alpha = 0f; c.scaleX = 0.94f; c.scaleY = 0.94f; c.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(220).start() }
    }

    private fun decide(keep: Boolean, flung: Boolean = false) {
        val t = queue.getOrNull(at) ?: return
        Buzz.buzz(this, if (keep) Buzz.Kind.CONFIRM else Buzz.Kind.TICK)
        if (keep) {
            val was = t.seenAt
            t.seenAt = System.currentTimeMillis()
            Tabs.save(context)
            done.add(t to { t.seenAt = was; Tabs.save(context) })
        } else {
            val back = browser.close(t, pill = false) ?: {}
            done.add(t to back)
        }
        at++
        val c = card
        if (c != null && !flung && Motion.on) c.flyOut(if (keep) 1 else -1) { show(false) } else show(false)
    }

    private fun undo() {
        if (done.isEmpty()) { Buzz.buzz(this, Buzz.Kind.REJECT); return }
        val (_, back) = done.removeAt(done.size - 1)
        back()
        at = (at - 1).coerceAtLeast(0)
        Buzz.buzz(this, Buzz.Kind.SOFT)
        show(false)
    }
}

/** One tab to keep or close: its page (or its initials), its name and site, how long it's been. Swipe it. */
@SuppressLint("ViewConstructor")
class TidyCard(ctx: Context, private val t: Tab, private val onFlung: (Boolean) -> Unit) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private var downX = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val stamp: TextView

    init {
        val box = Ui.vbox(ctx)
        box.background = Glass(26 * d, d, null, Glass.Depth.FLOAT)
        box.setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (16 * d).toInt())
        val pic = object : View(ctx) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            private val clip = Path()
            private val r = RectF()
            private val big = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER }
            override fun onDraw(c: Canvas) {
                r.set(0f, 0f, width.toFloat(), height.toFloat())
                clip.reset(); clip.addRoundRect(r, 16 * d, 16 * d, Path.Direction.CW)
                c.save(); c.clipPath(clip)
                val b = t.thumb
                val tone = Retro.RING[(Address.site(Address.host(t.url)).hashCode() and 0x7fffffff) % Retro.RING.size]
                if (b != null) {
                    val s = max(width / b.width.toFloat(), height / b.height.toFloat())
                    val src = android.graphics.Rect(0, 0, min(b.width, (width / s).toInt()), min(b.height, (height / s).toInt()))
                    c.drawBitmap(b, src, r, p)
                } else {
                    p.color = Retro.withAlpha(tone, 0.16f)
                    c.drawRect(r, p)
                    big.textSize = width * 0.22f
                    big.color = tone
                    c.drawText(Address.initials(t.url), r.centerX(), r.centerY() + big.textSize * 0.32f, big)
                }
                c.restore()
            }
        }
        box.addView(pic, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        box.addView(Ui.text(ctx, t.name, 18f, Fonts.display, Retro.INK).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }, Ui.lp(top = (12 * d).toInt()))
        val days = ((System.currentTimeMillis() - t.seenAt) / 86_400_000L).coerceAtLeast(7)
        box.addView(Ui.text(ctx, "${Address.site(Address.host(t.url))} · last looked at $days days ago", 13f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END },
            Ui.lp(top = (2 * d).toInt()))
        addView(box, LayoutParams(Ui.MATCH, Ui.MATCH).apply { leftMargin = (14 * d).toInt(); rightMargin = (14 * d).toInt() })
        stamp = Ui.text(ctx, "", 22f, Fonts.display, Retro.TEAL).apply { alpha = 0f; setPadding((14 * d).toInt(), (6 * d).toInt(), (14 * d).toInt(), (6 * d).toInt()) }
        addView(stamp, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = (26 * d).toInt() })
        contentDescription = "${t.name}. Swipe right to keep, left to close"
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; dragging = false }
        if (e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.x - downX) > slop) { dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; return true }
            MotionEvent.ACTION_MOVE -> {
                val dx = e.x - downX
                translationX = dx
                rotation = dx / width * 10f
                val k = (abs(dx) / (width * 0.35f)).coerceIn(0f, 1f)
                stamp.text = if (dx > 0) "Keep" else "Close"
                stamp.setTextColor(if (dx > 0) Retro.TEAL else Retro.BRICK)
                stamp.alpha = k
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val dx = translationX
                if (e.actionMasked == MotionEvent.ACTION_UP && abs(dx) > width * 0.3f) {
                    flyOut(if (dx > 0) 1 else -1) { onFlung(dx > 0) }
                } else {
                    animate().translationX(0f).rotation(0f).setStartDelay(0).setDuration(200).start()
                    stamp.animate().alpha(0f).setStartDelay(0).setDuration(150).start()
                }
            }
        }
        return true
    }

    /** Off to the right (kept) or left (closed), then [after]. */
    fun flyOut(dir: Int, after: () -> Unit) {
        stamp.text = if (dir > 0) "Keep" else "Close"
        stamp.setTextColor(if (dir > 0) Retro.TEAL else Retro.BRICK)
        stamp.alpha = 1f
        animate().translationX(dir * width * 1.3f).rotation(dir * 14f).alpha(0f).setStartDelay(0).setDuration(240)
            .withEndAction(after).start()
    }
}
