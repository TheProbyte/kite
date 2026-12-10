package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.StaticLayout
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
    /** What the tabs sit on: soft light in the tabs' colours, always there (never a picture of a page). */
    private val behind = Ambient(context)
    private val page = Page(context, bottomAlign = true)
    private val title = Ui.title(context, "", 30f)
    private val sub = Ui.text(context, "", 14f, Fonts.body, Retro.DIM)
    /** A tab making sound; swiped sideways, it's put away until the tabs are opened again. */
    private val playing = SwipeAway(context) { soundPut = true; hidePlaying(faded = true) }
    private var soundPut = false
    /** The tab the sound row is for. */
    private var playingTab: Tab? = null
    private var playingRun: Motion.Runner? = null
    private val head = Ui.vbox(context)
    // One line, always: a long name is cut short rather than pushing everything above it up as you slide.
    private val name = Ui.text(context, "", 21f, Fonts.display, Retro.INK).apply { gravity = Gravity.CENTER; isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }
    private val where = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER; fontFeatureSettings = "tnum"; isSingleLine = true }
    private val ride = TabRide(context)
    private val foot = FrameLayout(context)
    private var privateSide = Tabs.now?.isPrivate == true
    private val sides = FrameLayout(context)
    /** The dock's address: the tab you're on; tap to type an address or a search. */
    private val address = AddressPill(context, onOpen = { typeAddress() }, onReload = { typeAddress() },
        onSwipe = { dir -> ride.nudge(dir) }, onHold = { typeAddress() }).apply { endButton = false }
    /** Every tab at once, two across (a pinch in on the carousel, or more's See them all at once). */
    private val grid = TabGrid(context)
    /** How far the carousel has zoomed out into the grid: 0, the carousel; 1, the grid. */
    private var gridK = 0f
    private var gridRun: Motion.Runner? = null

    override val way: Way get() = Way.FADE
    /** Over the browser, which stays in view under it while it comes and goes. */
    override val glass: Boolean get() = true

    /** How far it has come in: 0, the page as it was; 1, the tabs. */
    private var openK = 0f
    private var openRun: Motion.Runner? = null
    /** The dock's glass on its way to being the middle card (and back), or a card growing into its page. */
    private val morph = Morph()
    /** A tab picked: the tabs page leaves by growing its card into the page. */
    private var opening: Tab? = null
    private val at = IntArray(2)
    private val me = IntArray(2)

    /** Where a card's menu opens from (laid over the card held in the grid). */
    private val menuAt = View(context)
    private val spotGrid = IntArray(2)
    private val spotMe = IntArray(2)
    /** The group open in the grid (its tabs alone), or none; and how far the grid of everything was scrolled. */
    private var inGroup: Group? = null
    private var outerScroll = 0f

    /**
     * The dock's row and its buttons. Coming up from the browser's dock, they start exactly where the browser's back,
     * address and menu were and glide into their places, the address's glass narrowing as the + grows into the room it
     * leaves, while the browser dock's glass spreads out and melts away ([applyDock]); from the line, the dock comes
     * up from under the page as it shrinks.
     */
    private lateinit var dockBar: LinearLayout
    private lateinit var backBtn: RoundButton
    private lateinit var plusBtn: RoundButton
    private lateinit var moreBtn: RoundButton
    /** Where the browser's back, address and menu were, on this page, as the tabs came up (with its dock up). */
    private val fromBack = RectF()
    // Above init: the tabs start rising while this page is still being made.
    /** How lit the browser's back was (dim with nowhere to go back to): the tabs page's back eases from it. */
    private var backFrom = 1f
    /** How lit the thumb's light was on the browser's back, address and menu as the swipe began: it fades as the tabs come in. */
    private val held = FloatArray(3)
    private val fromPill = RectF()
    private val fromMenu = RectF()
    /** The tabs came up out of the browser's dock (else its line, or not from the browser at all). */
    private var fromDock = false
    private val spot = IntArray(2)

    /** The tab you're on, as its card: the page itself, live, drawn by the card alone (the frost behind is its picture). */
    private val liveNode: (Tab) -> android.graphics.RenderNode? = { t ->
        if (browser.liveFor(t)) browser.livePicture()?.also { browser.pageRect(CardArt.Live.page) } else null
    }

    init {
        CardArt.Live.node = liveNode
        browser.underTabs = true
        // The page is drawn in its moving card alone while the card is it: never under the tabs as well.
        browser.cardHasPage = { pageInCard() }
        browser.cardHasBar = { barInCard() }
        // Nothing of its own behind it: until it has come in, the page under it shows through.
        background = null
        addView(behind, LayoutParams(Ui.MATCH, Ui.MATCH))
        head.setPadding((6 * d).toInt(), (28 * d).toInt(), 0, (10 * d).toInt())
        head.addView(title)
        head.addView(sub, Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (6 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(name, Ui.lp(top = (18 * d).toInt()))
        page.content.addView(where, Ui.lp(top = (2 * d).toInt()))
        // The carousel runs edge to edge, out past the page's own margins.
        ride.size(KiteApp.prefs(context).tabSize)
        page.content.addView(ride, LinearLayout.LayoutParams(Ui.MATCH, ride.tall).apply {
            leftMargin = (-14 * d).toInt(); rightMargin = (-14 * d).toInt(); topMargin = (8 * d).toInt()
        })
        // A tab making sound: under the tabs, nearest the thumb.
        playing.visibility = View.GONE
        page.content.addView(playing, Ui.lp(top = (8 * d).toInt()))
        // Tabs or Private, when there are private ones; then how to close one (or, private, the hold for them all).
        page.content.addView(sides, Ui.lp(h = (48 * d).toInt(), top = (6 * d).toInt()))
        page.content.addView(foot, Ui.lp(h = (52 * d).toInt(), top = (4 * d).toInt()))

        val bar = Ui.hbox(context)
        dockBar = bar
        bar.gravity = Gravity.CENTER_VERTICAL
        backBtn = RoundButton(context, Glyphs.G.BACK) { if (inGroup != null && gridK > 0f) closeGroup() else if (gridK > 0f) toGrid(0f) else host.pop() }.apply { size = 48 }
        bar.addView(backBtn)
        bar.addView(address, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        val plus = RoundButton(context, Glyphs.G.PLUS, filled = true) {
            // Inside a group, the new tab is the group's.
            val g = inGroup?.takeIf { gridK > 0f }
            host.pop()
            browser.newTab(isPrivate = privateSide, group = g)
        }.apply { size = 48; contentDescription = "New tab. Hold for a private one" }
        plusBtn = plus
        // Held: a new tab or a private one.
        Hold.attach(plus) { _, _ ->
            val rows = listOf(
                MenuPop.Row("New tab", Glyphs.G.PLUS) { host.pop(); browser.newTab() },
                MenuPop.Row("New private tab", Glyphs.G.EYE, color = Retro.TEAL) { host.pop(); browser.newTab(isPrivate = true) })
            MenuPop(context, plus, rows, { host.note(it) }).also { it.open(this) }
        }
        bar.addView(plus)
        val more = RoundButton(context, Glyphs.G.MORE) {}.apply { size = 48 }
        moreBtn = more
        more.setOnClickListener { v ->
            Buzz.buzz(v, Buzz.Kind.TICK)
            val rows = ArrayList<MenuPop.Row>()
            if (!privateSide) rows.add(MenuPop.Row("New private tab", Glyphs.G.EYE, color = Retro.TEAL) { host.pop(); browser.newTab(isPrivate = true) })
            if (!privateSide) rows.add(MenuPop.Row("Tidy up", Glyphs.G.SPARKLE) { host.push(TidyUpScreen(host, browser)) })
            if (Tabs.all.any { Tabs.old(it) }) rows.add(MenuPop.Row("Tidy last week's tabs", Glyphs.G.LAYERS) { tidy() })
            if (gridK < 0.5f) rows.add(MenuPop.Row("See them all at once", Glyphs.G.TABS) { toGrid(1f) })
            // The browser's own places, as from its menu (Settings comes back here).
            rows.add(MenuPop.Row("Favorites", Glyphs.G.STAR, gap = rows.isNotEmpty()) { host.push(ListsScreen(host, browser, ListsScreen.Kind.FAVORITES)) })
            rows.add(MenuPop.Row("History", Glyphs.G.HISTORY) { host.push(ListsScreen(host, browser, ListsScreen.Kind.HISTORY)) })
            rows.add(MenuPop.Row("Downloads", Glyphs.G.DOWNLOAD) { browser.downloads() })
            rows.add(MenuPop.Row("Settings", Glyphs.G.GEAR) { host.push(SettingsScreen(host)) })
            rows.add(MenuPop.Row("Close every tab", Glyphs.G.CLOSE, color = Retro.BRICK, gap = true) { host.pop(); browser.closeAll() })
            MenuPop(context, v, rows, { host.note(it) }).open(this)
        }
        bar.addView(more, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (6 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        // While it morphs out of the browser's dock, its buttons are drawn a little outside their places.
        bar.clipChildren = false; bar.clipToPadding = false
        page.dock.clipChildren = false; page.dock.clipToPadding = false
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        // Every tab at once: over the page's words, under its dock (which fades the cards going under it).
        grid.visibility = View.INVISIBLE
        page.addView(grid, 1, LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(morph, LayoutParams(Ui.MATCH, Ui.MATCH))
        // A card flicked up to close leaves through the page's top, fading, never cut off at an edge.
        var up = ride.parent
        while (up is android.view.ViewGroup && up !== this) { up.clipChildren = false; up.clipToPadding = false; up = up.parent }

        ride.onCenter = { sayCenter() }
        ride.onOpen = { t, r -> open(t, r) }
        ride.onClose = { t -> closeOne(t) }
        ride.onPile = { tidy() }
        ride.onPullStart = { t, r -> pullStart(t, r) }
        ride.onPull = { k -> zoomAt(k) }
        ride.onPullEnd = { go, speed -> pullEnd(go, speed) }
        grid.onOpen = { t, r -> open(t, r, grid) }
        grid.onClose = { t -> closeOne(t) }
        grid.onPile = { tidy() }
        grid.onReorder = { order ->
            // A group's card moved carries all its tabs with it.
            val all = if (inGroup != null) order else order.flatMap { t -> t.group?.members()?.filter { it.isPrivate == t.isPrivate } ?: listOf(t) }
            Tabs.reorder(all); Tabs.save(context); build(false, regrid = false)
        }
        grid.onHold = { t, r -> val g = t.group; if (g != null && inGroup == null) groupMenu(g, r) else cardMenu(t, r) }
        grid.onGroup = { g, r -> openGroup(g, r) }
        grid.onOff = { if (inGroup != null) closeGroup() }
        grid.onJoin = { t, onto -> join(t, onto) }
        addView(menuAt, LayoutParams(1, 1))
        build(true)
        // Tabs not loaded since a restart show their soft pictures from last time.
        // Each fades in over its card's paper as it arrives (CardArt.FADE_MS), drawn every frame while it does.
        Shots.load(context, Tabs.all) {
            val until = android.os.SystemClock.uptimeMillis() + CardArt.FADE_MS
            val again = object : Runnable {
                override fun run() {
                    ride.invalidate(); morph.invalidate(); grid.invalidate()
                    if (android.os.SystemClock.uptimeMillis() < until && isAttachedToWindow) postOnAnimation(this)
                }
            }
            again.run()
        }
        // Its own coming in carries the carousel up, so the cards don't rise a second time.
        ride.landed()
        reveal(0f)
        listenForSound()
    }

    /** As far in as [k]: the page behind blurring and dimming, the dock's glass becoming the middle card, the rest rising. */
    fun reveal(k0: Float) {
        // Never past all the way in, so letting go there has nothing left to do.
        val k = k0.coerceIn(0f, 1f)
        openK = k
        browser.lift(k)
        // The page's own motion slows as the tabs come in over it, still by the time they're all the way in.
        browser.calm(k)
        browser.handed = true
        val t = ride.items.getOrNull(ride.center) ?: Tabs.now
        if (morph.tab !== t || !morph.on) {
            morph.dock = browser.dockPicture(); browser.dockRect(morph.dockAt)
            fromDock = morph.dock != null
            if (fromDock) dockFrom()
            // The line (or the fade under the dock) goes with the page, at its foot, as it shrinks.
            morph.foot = browser.footPicture()
        }
        morph.tab = t
        morph.zoom = false
        morph.k = k
        morph.on = k < 1f
        ride.hidden = if (morph.on) t else null
        morph.invalidate()
        // The tabs' own light comes in round the page as it shrinks away from the edges.
        behind.alpha = step(0f, 0.35f, k)
        // The cards rise into place, and the dock comes in (out of the browser's, or up from under the page).
        page.alpha = 1f
        page.scroll.alpha = ((k - 0.3f) / 0.6f).coerceIn(0f, 1f)
        page.scroll.translationY = (1f - k) * 200 * d
        applyDock(k)
        ride.spread = 0.45f + 0.55f * k
        syncCard()
    }

    /** Where the browser's dock and its buttons are, on this page, and its glass's colour: what the tabs' dock morphs from and into. */
    private fun dockFrom() {
        browser.dockButtons(fromBack, fromPill, fromMenu)
        getLocationInWindow(spot)
        for (q in arrayOf(fromBack, fromPill, fromMenu)) q.offset(-spot[0].toFloat(), -spot[1].toFloat())
        browser.dockRect(morph.dockAt)
        morph.fill = browser.dockFill()
        backFrom = browser.backAlpha
        browser.handLights(backBtn, address, moreBtn, held)
    }

    /** Whether the moving card is drawing the page itself, live (then the browser leaves it out under the tabs). */
    private fun pageInCard(): Boolean {
        if (!morph.on) return false
        val t = morph.tab ?: return false
        if (t !== Tabs.now || !browser.liveFor(t)) return false
        return if (morph.zoom) morph.live else morph.k > BrowserScreen.SHOWN
    }
    /** Whether the moving card carries the black bar over the page (then the browser leaves its own out). */
    private fun barInCard(): Boolean = morph.on && morph.k < 1f && (morph.zoom || morph.k > BrowserScreen.SHOWN)
    private var cardHad = false
    private var barHad = false
    private fun syncCard() {
        val v = pageInCard()
        val b = barInCard()
        if (v != cardHad || b != barHad) { cardHad = v; barHad = b; browser.invalidate() }
    }

    private fun step(a: Float, b: Float, x: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Where [v] sits on this page once at rest (its glide taken out). */
    private fun restOf(v: View, out: RectF) {
        v.getLocationInWindow(at); getLocationInWindow(me)
        val x = at[0] - me[0] - v.translationX
        val y = at[1] - me[1] - v.translationY
        out.set(x, y, x + v.width, y + v.height)
    }
    private val toBack = RectF()
    private val toPill = RectF()
    private val toMenu = RectF()

    /** Whether the dock's row is being drawn by [morph] (on its way out of the browser's dock) rather than in place. */
    private var dockMorphing = false

    /**
     * The tabs page's dock at [k] of the way in. Out of the browser's dock: the row is drawn over the shrinking page
     * by [morph], each button from where the browser's was to its own place, the address's glass narrowing as the +
     * grows in beside it; the fade under the dock comes in under the page. From the line: the whole dock comes up from
     * below the screen, under the page, as the page shrinks.
     */
    private fun applyDock(k: Float) {
        val dk = page.dock
        dk.alpha = 1f
        val ready = dk.height > 0 && dockBar.width > 0
        if (!fromDock || !ready) {
            dockMorphing = false
            dockBar.alpha = if (fromDock && k < 1f) 0f else 1f
            resetDock()
            val up = if (fromDock) step(0f, 0.6f, k) else step(0f, 0.85f, k)
            dk.translationY = if (fromDock) 0f else (1f - up) * (dk.height + 8 * d).coerceAtLeast(120 * d)
            dk.background?.alpha = (255 * up).toInt()
            page.frostAlpha(up)
            dk.invalidate()
            return
        }
        dk.translationY = 0f
        val fade = step(0.1f, 0.7f, k)
        dk.background?.alpha = (255 * fade).toInt()
        page.frostAlpha(fade)
        dk.invalidate()
        if (k >= 1f) {
            dockMorphing = false; dockBar.alpha = 1f; resetDock()
            // All the way in: a thumb's light handed over is gone.
            if (held.any { it > 0f }) { held.fill(0f); for (v in arrayOf<View>(backBtn, address, moreBtn)) Press.set(v, 0f) }
            return
        }
        dockMorphing = true
        dockBar.alpha = 0f
        restOf(backBtn, toBack); restOf(address, toPill); restOf(moreBtn, toMenu)
        // Quick to leave the dock, gentle into place, so the buttons are home as the card lands.
        val left = 1f - step(0f, 0.92f, k)
        backBtn.translationX = (fromBack.centerX() - toBack.centerX()) * left
        backBtn.translationY = (fromBack.centerY() - toBack.centerY()) * left
        moreBtn.translationX = (fromMenu.centerX() - toMenu.centerX()) * left
        moreBtn.translationY = (fromMenu.centerY() - toMenu.centerY()) * left
        address.translationX = (fromPill.left - toPill.left) * left
        address.translationY = (fromPill.centerY() - toPill.centerY()) * left
        address.extend = (fromPill.width() - toPill.width()) * left
        address.ghostEnd = 1f - step(0f, 0.45f, k)
        backBtn.alpha = backFrom + (1f - backFrom) * step(0.1f, 0.7f, k)
        val glow = 1f - step(0f, 0.5f, k)
        Press.set(backBtn, held[0] * glow); Press.set(address, held[1] * glow); Press.set(moreBtn, held[2] * glow)
        val grow = step(0.18f, 0.8f, k)
        plusBtn.scaleX = 0.4f + 0.6f * grow; plusBtn.scaleY = 0.4f + 0.6f * grow
        plusBtn.alpha = grow
        morph.invalidate()
    }

    private fun resetDock() {
        for (v in arrayOf<View>(backBtn, moreBtn, address)) { v.translationX = 0f; v.translationY = 0f }
        address.extend = 0f; address.ghostEnd = 0f; backBtn.alpha = 1f
        plusBtn.scaleX = 1f; plusBtn.scaleY = 1f; plusBtn.alpha = 1f
    }

    /** Comes the rest of the way in (to 1) or goes back down (to 0), carrying on at [speed] (per second). */
    fun settle(to: Float, speed: Float = 0f, done: () -> Unit = {}) {
        openRun?.cancel(); openRun = null
        if (to >= 1f && openK >= 0.999f) { reveal(1f); done(); return }
        // Landing never overshoots: no spring back from past the end, so nothing pops once you let go.
        val s = if (to >= 1f) Motion.settle(openK) else Motion.leave(openK)
        s.snap(openK, if (to >= 1f) speed.coerceIn(0f, 18f * (1f - openK)) else speed.coerceAtMost(0f))
        s.to(to)
        var run: Motion.Runner? = null
        run = Motion.run(this, s, { reveal(it) }) {
            if (openRun === run) openRun = null
            if (to >= 1f) reveal(1f) else browser.handed = false
            done()
        }
        openRun = run
    }

    override fun leave(done: () -> Unit) {
        gridRun?.cancel()
        val t = opening
        when {
            t != null -> grow(done)
            // From the grid, the page simply fades away (the carousel's card isn't where the dock can take it).
            gridK > 0f -> {
                browser.handed = false
                val s = Motion.leave(1f)
                s.to(0f)
                Motion.run(this, s, { a -> alpha = a.coerceIn(0f, 1f); browser.lift(a); browser.calm(a) }, done)
            }
            else -> settle(0f, leaveSpeed, done = done)
        }
    }

    /** Let go short of the tabs coming in, the finger's speed going back down (per second, negative). */
    var leaveSpeed = 0f

    /** Where [r], in [v]'s own place, is on this page. */
    private fun toMine(v: View, r: RectF, out: RectF) {
        v.getLocationInWindow(at); getLocationInWindow(me)
        out.set(r)
        out.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
    }

    /** [t] picked, its card at [r] (in [v]): its page goes under, and the card grows into it. */
    private fun open(t: Tab, r: RectF, v: View = ride) {
        if (opening != null) return
        openRun?.cancel(); openRun = null
        zoomFrom(t, r, v)
        opening = t
        openSpeed = 0f
        // A page not made yet is made once the card has landed, never in the middle of its growing.
        browser.select(Tabs.all.indexOf(t), later = !morph.live)
        host.pop()
    }

    /** The card for [t] at [r] (in [v]) starts growing toward the page; nothing chosen yet. */
    private fun zoomFrom(t: Tab, r: RectF, v: View) {
        toMine(v, r, morph.from)
        // Into the page and the black bar over it, the whole screen down to the page's foot.
        browser.barredRect(morph.to)
        morph.tab = t
        // A page that's already drawn grows as itself, live and whole; one not loaded since a restart, as its picture.
        morph.live = !t.blank && (t.web?.let { it.isLaidOut && it.contentHeight > 0 } == true)
        morph.zoom = true
        morph.dock = null
        morph.foot = null
        // The page's dock is what the tabs page's dock becomes as the card grows (with it melted, the tabs' dock sinks away).
        // Opening a tab always lands with its dock up, so the tabs page's dock morphs into it.
        browser.dockBack()
        fromDock = browser.dockUp
        if (fromDock) { dockFrom(); backFrom = browser.backAlphaFor(t) }
        address.set(t)
        morph.k = 0f
        morph.on = true
        morph.alpha = 1f
        ride.hidden = t
        grid.hidden = t
        // The dock comes back with the page: the card carries it at its foot as it grows ([Morph.foot]), and once the
        // page lands it's the browser's own again, in the same place, so it's simply there.
        browser.handed = false
        browser.lift(1f)
    }

    /**
     * The picked card [z] of the way to filling the page: the tabs page fading from round it. Behind it everything
     * stays soft (the page doesn't sharpen under the card, so it's never there twice); it's swapped for the real
     * page only once the card fills the screen ([landed]).
     */
    private fun zoomAt(z: Float) {
        val k = z.coerceIn(0f, 1f)
        morph.k = k
        morph.invalidate()
        // And picks up again as the card grows into its page.
        browser.calm(1f - k)
        page.alpha = (1f - k * 2.5f).coerceIn(0f, 1f)
        // The tabs' dock runs its coming in backwards: morphing into the page's dock, or sinking under the screen.
        applyDock(1f - k)
        // The light stays round the growing card until it has nearly filled the screen, then gives way to the page's.
        behind.alpha = 1f - step(0.6f, 1f, k)
        syncCard()
    }

    /**
     * The card fills the screen: the blur goes and the browser shows through, the same page at the same size, with its
     * dock where the card carried it, in one frame (a live card simply goes; a picture fades into the page).
     */
    private fun landed(done: () -> Unit) {
        if (buzzLanding) { buzzLanding = false; Buzz.buzz(browser, Buzz.Kind.TICK) }
        zoomAt(1f)
        behind.alpha = 0f
        browser.lift(0f)
        // The page of a tab that wasn't loaded is made a frame later, under its picture.
        browser.post { browser.wake() }
        if (morph.live) {
            morph.on = false
            morph.invalidate()
            syncCard()
            done()
            return
        }
        val f = Motion.leave(1f)
        f.to(0f)
        Motion.run(this, f, { a -> morph.alpha = a.coerceIn(0f, 1f) }, done)
    }

    /** How fast the card was moving when it was let go (into its page), so the growing carries on from the finger. */
    private var openSpeed = 0f
    /** Pulled into its page: felt once, as it lands. */
    private var buzzLanding = false
    /** Pulling the middle card down: the tab that was on before, for if it's let go back. */
    private var pullWas: Tab? = null
    private var pullRun: Motion.Runner? = null

    /** The middle card pulled down: it grows toward its page under the finger, its page already under it. */
    private fun pullStart(t: Tab, r: RectF): Boolean {
        if (opening != null || openRun != null || gridK > 0f) return false
        pullRun?.cancel(); pullRun = null
        zoomFrom(t, r, ride)
        pullWas = Tabs.now
        if (t !== Tabs.now) browser.select(Tabs.all.indexOf(t), later = !morph.live)
        return true
    }

    /** Let go: on into the page (carrying the finger's speed) or back into the carousel. */
    private fun pullEnd(go: Boolean, speed: Float) {
        val t = morph.tab ?: return
        if (go) {
            // Felt as the page lands, not as the finger lets go.
            buzzLanding = true
            opening = t
            openSpeed = speed
            host.pop()
            return
        }
        val s = Motion.settle(morph.k)
        s.snap(morph.k, speed.coerceAtMost(0f))
        s.to(0f)
        pullRun = Motion.run(this, s, { zoomAt(it) }) {
            pullRun = null
            morph.on = false
            ride.hidden = null
            grid.hidden = null
            pullWas?.let { w -> if (w !== Tabs.now && w in Tabs.all) browser.select(Tabs.all.indexOf(w)) }
            pullWas = null
            reveal(1f)
        }
    }

    /** The picked card growing into the page, from wherever it is: the tabs page fades from round it, then the picture into the page. */
    private fun grow(done: () -> Unit) {
        pullRun?.cancel(); pullRun = null
        val from = morph.k
        val s = Motion.settle(from)
        // Eased all the way in: never past the page and back.
        s.snap(from, openSpeed.coerceIn(0f, 18f * (1f - from)))
        s.to(1f)
        // Landed as soon as it looks it (the spring's last thousandth is still settling), so the page answers at once.
        var down = false
        var run: Motion.Runner? = null
        val land = { if (!down) { down = true; run?.cancel(); landed(done) } }
        run = Motion.run(this, s, { z -> if (z >= 0.996f) land() else zoomAt(z) }) { land() }
    }

    override fun backPull(p: Float, fromLeft: Boolean) { if (gridK == 0f && opening == null) { openRun?.cancel(); reveal(1f - 0.3f * p) } }

    override fun backSettle() { if (gridK == 0f && opening == null) settle(1f) }

    /** Back from a group goes to every tab, and from the grid to the carousel. */
    override fun onBack(): Boolean {
        if (inGroup != null && gridK > 0f && opening == null) { closeGroup(); return true }
        if (gridK > 0f && opening == null) { toGrid(0f); return true }
        return false
    }

    // The browser is told it's on top again once, by the screen stack ([Screen.onShown]).
    // Shrinking back into the dock, the dock is the tabs page's to draw until it's there (handing it back at once
    // showed it twice, the real one over the one still shrinking); otherwise it's the browser's again now.
    override fun onLeaving() { if (openRun == null) browser.handed = false }

    // Taken away before its shrinking finished (the stack's safety removal): the dock is the browser's again.
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (CardArt.Live.node === liveNode) { CardArt.Live.node = { null }; browser.underTabs = false; browser.cardHasPage = null; browser.cardHasBar = null; browser.invalidate() }
        if (browser.handed && host.top() === browser) browser.handed = false
    }

    override fun onShown() { build(false) }

    /** Screenshots: the grid, [g] of the way out of the carousel. */
    fun demoGrid(g: Float) { postDelayed({ if (g >= 1f) toGrid(1f) else { gridBegin(); gridAt(g) } }, 900) }

    /** Screenshots: every tab at once with its groups, and with [open] the first group opened. */
    fun demoGroups(open: Boolean) {
        postDelayed({
            toGrid(1f)
            if (open) postDelayed({
                val g = Groups.all().firstOrNull() ?: return@postDelayed
                val r = RectF()
                if (grid.rectOfGroup(g, r)) openGroup(g, r)
            }, 1200)
        }, 900)
    }

    /** Screenshots: the middle card pulled [k] of the way into its page. */
    fun demoPull(k: Float) {
        postDelayed({
            val t = ride.items.getOrNull(ride.center) ?: return@postDelayed
            val r = RectF()
            ride.restRect(r)
            if (pullStart(t, r)) zoomAt(k)
        }, 900)
    }

    // ---- Every tab at once ----

    /** Zooms out to the grid (1) or back into the carousel (0), carrying on at [speed]. */
    private fun toGrid(to: Float, speed: Float = 0f) {
        gridRun?.cancel()
        if (gridK == 0f && to > 0f) gridBegin()
        val s = Motion.settle(gridK)
        s.snap(gridK, if (to > gridK) speed.coerceIn(0f, 18f * (1f - gridK)) else speed.coerceIn(-18f * gridK, 0f))
        s.to(to)
        var run: Motion.Runner? = null
        run = Motion.run(this, s, { gridAt(it) }) { if (gridRun === run) gridRun = null; gridAt(to) }
        gridRun = run
    }

    /** The grid made ready: its cards laid out round the middle card, which it zooms out from. */
    private fun gridBegin() {
        val r = RectF()
        ride.restRect(r)
        ride.getLocationInWindow(at); grid.getLocationInWindow(me)
        r.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
        grid.foot = (page.dock.top + page.dock.translationY - grid.top)
        inGroup = null
        grid.grouped = true
        grid.onTitle = null
        grid.titleTone = 0
        val list = gridList()
        grid.set(list, gridCenter(list), ride.pileCount, true)
        grid.anchor(r)
        grid.title = title.text.toString()
    }

    /**
     * A spread on the grid zooms back in on the card between the fingers: it becomes the carousel's middle card,
     * and it's that one the grid closes in on.
     */
    private fun focus(e: MotionEvent) {
        val fx = (e.getX(0) + e.getX(1)) / 2f
        val fy = (e.getY(0) + e.getY(1)) / 2f
        grid.getLocationInWindow(at); getLocationInWindow(me)
        val gi = grid.indexAt(fx - (at[0] - me[0]), fy - (at[1] - me[1]))
        if (gi < 0) return
        val i = ride.items.indexOf(gridList().getOrNull(gi))
        if (i < 0 || i == ride.center) return
        ride.jump(i)
        val r = RectF()
        ride.restRect(r)
        ride.getLocationInWindow(at); grid.getLocationInWindow(me)
        r.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
        grid.refocus(gi, r)
        if (ride.hidden != null) ride.hidden = ride.items.getOrNull(i)
    }

    /** [g] of the way from the carousel to the grid: the carousel fades, the grid's cards come in round the middle one. */
    private fun gridAt(g0: Float) {
        val g = g0.coerceIn(0f, 1f)
        gridK = g
        grid.g = g
        grid.visibility = if (g > 0f) View.VISIBLE else View.INVISIBLE
        page.content.alpha = (1f - g * 2.2f).coerceIn(0f, 1f)
        page.content.visibility = if (g >= 1f) View.INVISIBLE else View.VISIBLE
        // While it fades the carousel stays still: drawn once into a layer, not again every frame of the zoom.
        val layer = if (g > 0f && g < 1f && Motion.on) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE
        if (page.content.layerType != layer) page.content.setLayerType(layer, null)
        ride.hidden = if (g > 0f) ride.items.getOrNull(ride.center) else null
        if (g == 0f) grid.hidden = null
    }

    // A pinch on the carousel zooms out to every tab; a spread on the grid zooms back in.
    private var pinching = false
    private var span0 = 0f
    private var pinchFrom = 0f
    private var pinchLast = 0f
    private var pinchT = 0L
    private var pinchV = 0f

    private fun span(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        val dx = e.getX(0) - e.getX(1); val dy = e.getY(0) - e.getY(1)
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    // A tap on the soft page behind (above the tabs) goes back to it.
    private var offX = 0f
    private var offY = 0f
    private var offT = 0L
    private var offOn = false
    private val tapSlop = ViewConfiguration.get(context).scaledTouchSlop

    /** Whether ([x], [y]) is on the page behind: above the middle card's name, with nothing of the tabs there. */
    private fun onBehind(x: Float, y: Float): Boolean {
        if (gridK > 0f || openK < 1f || opening != null || morph.on || lowered() != null) return false
        name.getLocationInWindow(at); getLocationInWindow(me)
        return y < at[1] - me[1] - 8 * d && x >= 0f
    }

    private fun tapOff(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { offOn = onBehind(e.x, e.y); offX = e.x; offY = e.y; offT = e.eventTime }
            MotionEvent.ACTION_MOVE -> if (offOn && (abs(e.x - offX) > tapSlop || abs(e.y - offY) > tapSlop)) offOn = false
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> offOn = false
            MotionEvent.ACTION_UP -> {
                if (offOn && e.eventTime - offT < ViewConfiguration.getLongPressTimeout()) {
                    offOn = false
                    Buzz.buzz(this, Buzz.Kind.TICK)
                    host.pop()
                }
                offOn = false
            }
        }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        tapOff(e)
        if (!pinching && e.actionMasked == MotionEvent.ACTION_POINTER_DOWN && e.pointerCount == 2 &&
            openK >= 1f && opening == null && morph.on.not() && ride.items.isNotEmpty() && page.alpha > 0.9f) {
            pinching = true
            gridRun?.cancel(); gridRun = null
            // What the first finger had started (a slide, a pull) is called off.
            val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(c); c.recycle()
            if (gridK == 0f) gridBegin()
            else if (gridK > 0.5f) focus(e)
            span0 = span(e).coerceAtLeast(1f)
            pinchFrom = gridK
            pinchLast = gridK; pinchT = e.eventTime; pinchV = 0f
            return true
        }
        if (!pinching) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (e.pointerCount >= 2) {
                val raw = pinchFrom + (1f - span(e) / span0) * 2.4f
                // Past either end it gives a little, like rubber.
                val g = when { raw < 0f -> raw * 0.15f; raw > 1f -> 1f + (raw - 1f) * 0.15f; else -> raw }.coerceIn(0f, 1f)
                val dt = (e.eventTime - pinchT).coerceAtLeast(1L) / 1000f
                pinchV = pinchV * 0.5f + (g - pinchLast) / dt * 0.5f
                pinchLast = g; pinchT = e.eventTime
                gridAt(g)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (e.actionMasked == MotionEvent.ACTION_POINTER_UP && e.pointerCount > 2) return true
                val land = if (abs(pinchV) > 1.2f) pinchV > 0f else gridK > 0.4f
                if (land != (pinchFrom > 0.5f)) Buzz.buzz(this, Buzz.Kind.SOFT)
                toGrid(if (land) 1f else 0f, pinchV)
                pinching = e.actionMasked == MotionEvent.ACTION_POINTER_UP
                if (pinching) pinchV = 0f
            }
            else -> {}
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false
        // Once a pinch has begun the rest of it is the pinch's (a finger left behind does nothing).
        if (e.actionMasked == MotionEvent.ACTION_MOVE && e.pointerCount < 2) return true
        return true
    }

    /** What the carousel holds: this side's tabs (last week's folded into the pile, first), and where to start. */
    private fun build(first: Boolean, regrid: Boolean = true) {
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
        val said = if (privateSide) (if (n == 1) "1 private tab" else "$n private tabs") else if (n == 1) "1 tab" else "$n tabs"
        val under = when {
            privateSide -> "Gone, and their sites forgotten, once you close them"
            old.isNotEmpty() -> "${old.size} from last week folded away"
            else -> ""
        }
        // A count changing (a tab closed, say) changes at once, as the card goes.
        title.text = said; sub.text = under
        // A group whose tabs have all gone closes.
        if (inGroup?.let { g -> items.none { it?.group === g } } == true) {
            inGroup = null; grid.grouped = true; grid.onTitle = null; grid.titleTone = 0
        }
        if (gridK > 0f && regrid) { val list = gridList(); grid.set(list, gridCenter(list), old.size, false) }
        if (gridK > 0f) grid.title = inGroup?.title() ?: title.text.toString()
        sayCenter()
        sayFoot()
        saySides()
    }

    /** The tab you're on loading under the tabs page: its address here follows it, and stops once it's in. */
    fun loading(t: Tab) { if (t === Tabs.now) address.set(t) }

    /** What the sides and the foot last showed: made again only when that changes, never on every close. */
    private var sidesFor = ""
    private var footFor = ""

    private fun saySides() {
        address.set(Tabs.now)
        val priv = Tabs.all.count { it.isPrivate }
        val pub = Tabs.all.count { !it.isPrivate }
        val key = "${priv == 0} $privateSide"
        if (key == sidesFor) {
            // Only the counts changed: said in place on the same pills.
            val row = ((sides.getChildAt(0) as? android.view.ViewGroup)?.getChildAt(0) as? android.view.ViewGroup) ?: return
            val words = arrayOf("Tabs $pub", "Private $priv")
            for (k in 0 until minOf(2, row.childCount)) (row.getChildAt(k) as? TextView)?.let { tv ->
                if (tv.text.toString() != words[k]) tv.text = words[k]
            }
            return
        }
        sidesFor = key
        sides.removeAllViews()
        sides.visibility = if (priv == 0 && !privateSide) View.GONE else View.VISIBLE
        if (priv == 0 && !privateSide) return
        val p = Ui.pills(context, listOf("Tabs $pub", "Private $priv"), if (privateSide) 1 else 0) { i ->
            privateSide = i == 1
            build(true)
        }
        sides.addView(p, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    /** Under the carousel: how to close one, or (private) the hold that closes them all. */
    private fun sayFoot() {
        val held = privateSide && Tabs.all.any { it.isPrivate }
        val key = held.toString()
        if (key == footFor) return
        footFor = key
        foot.removeAllViews()
        if (held) {
            foot.addView(HoldPill(context, "Hold to close them and forget their sites", Retro.TEAL, 900L, { host.note(it) }) { closePrivate() },
                FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        } else {
            foot.addView(Ui.text(context, "Flick one up to close it", 13f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
    }

    private fun sayCenter() {
        val i = ride.center
        val items = ride.items
        val t = items.getOrNull(i)
        // The light behind takes the middle tab's colour (and the one you're on).
        behind.tones(t, Tabs.now)
        val tabsShown = items.count { it != null }
        val a: String
        val b: String
        when {
            items.isEmpty() -> { a = if (privateSide) "No private tabs" else "No tabs"; b = "+ makes one" }
            t == null -> { a = "Last week's tabs"; b = "${ride.pileCount} untouched for a week · tap to tidy" }
            else -> {
                a = t.name
                val pos = items.subList(0, i + 1).count { it != null }
                b = (t.group?.let { it.title() + " · " } ?: "") + (if (t.blank) "" else Address.site(Address.host(t.url)) + " · ") + "$pos of $tabsShown"
            }
        }
        if (name.text.toString() == a && where.text.toString() == b) return
        // The middle card's name changes at once as another comes to the middle (it's one line: nothing jumps).
        name.text = a; where.text = b
    }

    /** The grid's cards: inside a group its tabs; otherwise every tab, a group's as one card (its first tab stands for it). */
    private fun gridList(): List<Tab?> {
        val items = ride.items
        inGroup?.let { g -> return items.filter { it != null && it.group === g } }
        val out = ArrayList<Tab?>()
        val seen = java.util.IdentityHashMap<Group, Boolean>()
        for (t in items) {
            val g = t?.group
            if (g == null) out.add(t) else if (seen.put(g, true) == null) out.add(t)
        }
        return out
    }

    /** Which of [list] the carousel's middle card is (its group's card, if it's in one). */
    private fun gridCenter(list: List<Tab?>): Int {
        val t = ride.items.getOrNull(ride.center)
        val i = list.indexOf(t)
        if (i >= 0) return i
        val g = t?.group
        if (g != null) list.indexOfFirst { it?.group === g }.takeIf { it >= 0 }?.let { return it }
        return (list.size - 1).coerceAtLeast(0)
    }

    /** A group's card tapped: its tabs grow out of it, alone in the grid; Back goes back to every tab. */
    private fun openGroup(g: Group, r: RectF) {
        if (inGroup != null) return
        outerScroll = grid.scrolled
        inGroup = g
        grid.onTitle = { renameGroup(g) }
        grid.titleTone = g.tone
        grid.title = g.title()
        val list = gridList()
        grid.set(list, gridCenter(list), 0, false, from = r, grouped = false)
    }

    /** Back from a group to every tab, the open reversed: its tabs shrink back into its card as the rest fade in. */
    private fun closeGroup() {
        val g = inGroup ?: return
        inGroup = null
        grid.onTitle = null
        grid.titleTone = 0
        grid.title = title.text.toString()
        val list = gridList()
        grid.set(list, gridCenter(list), ride.pileCount, false, fresh = true, scrollAt = outerScroll, grouped = true, into = g)
    }

    /** [t] dropped onto [onto] in the grid: a group of the two, or [t] into [onto]'s group. The pill undoes it. */
    private fun join(t: Tab, onto: Tab) {
        val snap = Groups.Snap()
        val had = onto.group
        val g = Groups.join(t, onto)
        Tabs.save(context)
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        build(false)
        host.undo.show(if (had == null) "Grouped" else "Added to ${g.title()}") { snap.restore(); Tabs.save(context); build(false) }
    }

    /** Where [r], in the grid, is on this page: what a menu opens beside. */
    private fun menuOver(r: RectF) {
        grid.getLocationInWindow(spotGrid); getLocationInWindow(spotMe)
        menuAt.layoutParams = LayoutParams(r.width().toInt(), r.height().toInt())
        menuAt.translationX = r.left + spotGrid[0] - spotMe[0]
        menuAt.translationY = r.top + spotGrid[1] - spotMe[1]
        menuAt.requestLayout()
    }

    /** A card held in the grid and let go: rename it, put it in a group or take it out of one, or close it. */
    private fun cardMenu(t: Tab, r: RectF) {
        menuOver(r)
        post {
            val rows = ArrayList<MenuPop.Row>()
            if (!t.blank) rows.add(MenuPop.Row("Rename", Glyphs.G.EDIT) { rename(t) })
            if (t.group != null) rows.add(MenuPop.Row("Take out of the group", Glyphs.G.LABEL) { takeOut(t) })
            else if (!t.blank) rows.add(MenuPop.Row("Add to a group", Glyphs.G.LABEL) { groupPick(t) })
            rows.add(MenuPop.Row("Close", Glyphs.G.CLOSE, color = Retro.BRICK, gap = rows.isNotEmpty()) { closeOne(t) })
            val head = Facts.view(context, t.name, if (t.blank) null else Address.site(Address.host(t.url)), emptyList(), t.group?.tone ?: Retro.MUSTARD)
            MenuPop(context, menuAt, rows, { host.note(it) }, beside = true, header = head).open(this)
        }
    }

    /** A group's card held: open it, name it, its colour, ungroup, or close its tabs. */
    private fun groupMenu(g: Group, r: RectF) {
        menuOver(r)
        post {
            val n = g.members().size
            val rows = ArrayList<MenuPop.Row>()
            rows.add(MenuPop.Row("Open", Glyphs.G.TABS) { val q = RectF(); if (grid.rectOfGroup(g, q)) openGroup(g, q) })
            rows.add(MenuPop.Row(if (g.name.isBlank()) "Name it" else "Rename", Glyphs.G.EDIT) { renameGroup(g) })
            rows.add(MenuPop.Row("Colour", Glyphs.G.PALETTE, color = g.tone) { colourMenu(g) })
            rows.add(MenuPop.Row("Ungroup", Glyphs.G.LAYERS, gap = true) { ungroup(g) })
            rows.add(MenuPop.Row(if (n == 1) "Close its tab" else "Close its $n tabs", Glyphs.G.CLOSE, color = Retro.BRICK) { closeGroupTabs(g) })
            val head = Facts.view(context, g.title(n), if (n == 1) "1 tab" else "$n tabs", emptyList(), g.tone)
            MenuPop(context, menuAt, rows, { host.note(it) }, beside = true, header = head).open(this)
        }
    }

    private fun colourMenu(g: Group) {
        val rows = Groups.NAMES.indices.map { i ->
            MenuPop.Row(Groups.NAMES[i], Glyphs.G.LABEL, color = Groups.COLORS[i]) { g.color = i; Tabs.save(context); build(false); grid.invalidate() }
        }
        post { MenuPop(context, menuAt, rows, { host.note(it) }, beside = true).open(this) }
    }

    private fun renameGroup(g: Group) {
        NameSheet.ask(this, if (g.name.isBlank()) "Name the group" else "Rename the group", g.name, "Save") { name ->
            g.name = name
            Tabs.save(context)
            build(false)
            if (inGroup === g) grid.title = g.title()
            grid.invalidate()
            null
        }
    }

    /** Which group [t] goes into: one there is (on this side), or a new one, named. */
    private fun groupPick(t: Tab) {
        val rows = ArrayList<MenuPop.Row>()
        for (g in Groups.all()) {
            val them = g.members()
            if (them.firstOrNull()?.isPrivate != t.isPrivate) continue
            rows.add(MenuPop.Row(g.title(them.size), Glyphs.G.LABEL, color = g.tone, detail = them.size.toString()) { join(t, them.last()) })
        }
        rows.add(MenuPop.Row("New group", Glyphs.G.PLUS, color = Retro.MUSTARD, gap = rows.isNotEmpty()) {
            NameSheet.ask(this, "Name the group", Address.siteTitle(t.title, t.url), "Make it") { name ->
                val snap = Groups.Snap()
                t.group = Groups.make(name)
                Tabs.save(context)
                build(false)
                host.undo.show("Grouped") { snap.restore(); Tabs.save(context); build(false) }
                null
            }
        })
        post { MenuPop(context, menuAt, rows, { host.note(it) }, beside = true).open(this) }
    }

    /** [t] out of its group, just after it, so the group's tabs stay side by side. */
    private fun takeOut(t: Tab) {
        val g = t.group ?: return
        val snap = Groups.Snap()
        val now = Tabs.now
        t.group = null
        val last = Tabs.all.indexOfLast { it.group === g }
        if (last >= 0 && Tabs.all.indexOf(t) < last) {
            Tabs.all.remove(t)
            Tabs.all.add(Tabs.all.indexOfLast { it.group === g } + 1, t)
        }
        Tabs.current = Tabs.all.indexOf(now).coerceAtLeast(0)
        Tabs.save(context)
        Buzz.buzz(this, Buzz.Kind.TICK)
        build(false)
        host.undo.show("Taken out of ${g.title()}") { snap.restore(); Tabs.save(context); build(false) }
    }

    private fun ungroup(g: Group) {
        val snap = Groups.Snap()
        Groups.ungroup(g)
        if (inGroup === g) closeGroup()
        Tabs.save(context)
        Buzz.buzz(this, Buzz.Kind.TICK)
        build(false)
        host.undo.show("Ungrouped") { snap.restore(); Tabs.save(context); build(false) }
    }

    /** Every tab of [g] closed together; the pill brings them all back, still a group. */
    private fun closeGroupTabs(g: Group) {
        val them = g.members()
        Buzz.buzz(this, Buzz.Kind.TICK)
        val backs = them.mapNotNull { browser.close(it, pill = false) }
        if (playingTab in them) hidePlaying()
        build(false)
        host.undo.show(if (them.size == 1) "${g.title(1)} closed" else "${them.size} tabs closed") {
            for (b in backs.asReversed()) b()
            build(false)
        }
    }

    private fun rename(t: Tab) {
        NameSheet.ask(this, "Rename the tab", t.name, "Rename") { name ->
            t.label = if (name == Address.name(t.title, t.url)) null else name
            Tabs.save(context)
            build(false)
            null
        }
    }

    private fun closeOne(t: Tab) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        val wasNow = t === Tabs.now
        val back = browser.close(t, pill = false)
        if (back != null) host.undo.show("${t.name} closed") {
            back()
            if (host.top() === this) {
                // Still here: it drops back into the carousel where it was, live.
                if (wasNow) { Tabs.current = Tabs.all.indexOf(t); browser.show(t, animate = false, later = true) }
                if (t.isPrivate != privateSide) privateSide = t.isPrivate
                build(false)
            } else {
                Tabs.current = Tabs.all.indexOf(t)
                browser.show(t, from = 1)
                browser.onTop()
            }
        }
        // Its sound goes with it.
        if (playingTab === t) hidePlaying()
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

    /** The dock's address tapped: back to the page, and straight into typing an address or a search. */
    private fun typeAddress() {
        if (opening != null) return
        host.pop()
        browser.openAddress()
    }

    // ---- A tab making sound ----

    /** Each open tab's page is asked whether it's playing: the first that is gets the row over the carousel. */
    private fun listenForSound() {
        for (t in Tabs.all) {
            val w = t.web ?: continue
            if (t.blank) continue
            w.evaluateJavascript(SOUND) { v ->
                val state = v?.trim('"').orEmpty()
                if (state.isNotEmpty() && !soundPut && playing.visibility != View.VISIBLE && t in Tabs.all) showPlaying(t, state)
            }
        }
    }

    /**
     * The sound row going: it fades (unless a swipe already took it away), then the tabs above it slide down into
     * its room together, never jumping.
     */
    private fun hidePlaying(faded: Boolean = false) {
        playingTab = null
        playingRun?.cancel(); playingRun = null
        if (playing.visibility != View.VISIBLE) return
        val gone = {
            Motion.flip(listOf(head, name, where, ride, sides, foot)) {
                playing.visibility = View.GONE
                playing.translationX = 0f
                playing.alpha = 1f
            }
        }
        if (faded || !Motion.on) { gone(); return }
        val s = Motion.text(playing.alpha)
        s.to(0f)
        playingRun = Motion.run(playing, s, { a -> playing.alpha = a.coerceIn(0f, 1f) }) { playingRun = null; gone() }
    }

    private fun showPlaying(t: Tab, state: String) {
        playingTab = t
        playing.removeAllViews()
        playing.background = Glass(22 * d, d, null, Glass.Depth.PANEL)
        playing.gravity = Gravity.CENTER_VERTICAL
        playing.setPadding((12 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        val tile = SiteTile(context, 40f)
        tile.set(t.url, t.icon, t.title)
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
        Motion.flip(listOf(head, name, where, ride, sides, foot)) { Motion.show(playing, true) }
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

    /**
     * One card on the move, drawn over everything. Coming in, it is the page itself shrinking into the middle card
     * ([k] 0 the whole page, 1 the card), from the dock or the line alike, while the dock sinks away where it is and
     * the tabs page's own comes up in its place. Picked ([zoom]), the card grows into the page, fitting its width as
     * it goes, so the page itself takes over where it lands.
     */
    private inner class Morph : View(context) {
        var on = false
        var zoom = false
        var k = 0f
        var tab: Tab? = null
        /** Growing into its page: drawn as the page itself (the browser's own picture of it), not a picture of it. */
        var live = false
        /** The dock as it was when it was handed over (null: it was melted into the line), and where it was. */
        var dock: android.graphics.RenderNode? = null
        val dockAt = RectF()
        /** The page's line (or the fade under its dock), carried at the card's foot as it shrinks and grows. */
        var foot: android.graphics.RenderNode? = null
        /** The browser dock's glass colour (the page's own, with Page's colour): the slab eases from it and back into it. */
        var fill = 0
        val from = RectF()
        val to = RectF()
        private val now = RectF()
        /** Where the page itself is (under the black bar), and where it is in the card now. */
        private val pageAt = RectF()
        private val inCard = RectF()
        private val art = CardArt(d)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = d }
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Retro.MUSTARD }
        private val clip = Path()
        /** The black bar over a page (the status bar's), carried at the card's top. */
        private val black = Paint().apply { color = android.graphics.Color.BLACK }

        private fun step(a: Float, b: Float, x: Float) = ((x - a) / (b - a)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

        /** The browser dock's own glass, spreading out and melting away as its buttons become the tabs page's. */
        private val slab = Glass(26 * d, d, Retro.withAlpha(Retro.SHEET, 0.96f), Glass.Depth.PANEL)
        private val slabAt = RectF()
        private val sheet = Retro.withAlpha(Retro.SHEET, 0.96f)

        /** Whether the foot was drawn in the last frame (else its drawing may be gone). */
        private var footDrawn = false
        private var footHad = false

        override fun onDraw(c: Canvas) {
            footHad = footDrawn; footDrawn = false
            if (!on) return
            card(c)
            val kk = k.coerceIn(0f, 1f)
            // Back at the very start the browser's own dock is showing; nothing of it is drawn here then.
            if (!fromDock || (!zoom && kk <= BrowserScreen.SHOWN)) return
            // How far the dock is the tabs page's: coming in, as far as the page has shrunk; growing into a page, the rest.
            val dk = if (zoom) 1f - kk else kk
            if (dockMorphing && dockBar.width > 0) {
                // The glass: from the browser's dock out to the whole foot of the screen, fading as it spreads, its
                // colour easing from the page's dock's to the tabs page's (and back, growing into a page).
                val m = step(0f, 0.85f, dk)
                restOf(dockBar, slabAt)
                val tt = slabAt.top - 12 * d
                slabAt.set(dockAt.left * (1f - m), dockAt.top + (tt - dockAt.top) * m,
                    dockAt.right + (width - dockAt.right) * m, dockAt.bottom + (height - dockAt.bottom) * m)
                // Growing into a page, it comes in over the tabs' dock as that fades with the tabs page.
                val ga = if (zoom) step(0f, 0.3f, kk) else 1f - step(0.15f, 0.8f, kk)
                if (ga > 0f) {
                    slab.setBounds(slabAt.left.toInt(), slabAt.top.toInt(), slabAt.right.toInt(), slabAt.bottom.toInt())
                    val want = if (fill != 0) Retro.blend(fill, sheet, m) else sheet
                    if (slab.fill != want) slab.fill = want
                    // Faded whole (its rim and light with it), only while it melts.
                    val layer = if (ga < 1f) c.saveLayerAlpha(slabAt, (255 * ga).toInt()) else -1
                    slab.draw(c)
                    if (layer >= 0) c.restoreToCount(layer)
                }
                // The buttons, each gliding from the browser's to its own place (their glide is on the views).
                restOf(dockBar, slabAt)
                c.save()
                c.translate(slabAt.left, slabAt.top)
                dockBar.draw(c)
                c.restore()
            } else if (!zoom && !dockMorphing && kk < 1f) {
                // Not laid out yet (the first frame or two): the browser's dock as it was, so nothing blinks.
                val n = dock ?: return
                c.save(); c.translate(dockAt.left, dockAt.top); n.alpha = 1f; c.drawRenderNode(n); c.restore()
            }
        }

        private fun card(c: Canvas) {
            val t = tab ?: return
            val radius: Float
            val kk = k.coerceIn(0f, 1f)
            // Coming in, it's the page itself that shrinks into its card under the finger (from the dock or the line).
            val shrinking = !zoom
            if (shrinking && kk <= BrowserScreen.SHOWN) return
            // The shape moves on an eased path: quick to leave the dock, gentle into the card.
            val m: Float
            if (zoom) {
                radius = 16 * d * (1f - kk)
                m = kk
            } else {
                if (ride.width == 0) return
                // From the whole page and the black bar over it, square-cornered, rounding as it becomes the card where
                // it rests once all the way up.
                browser.barredRect(from)
                ride.restRect(to)
                ride.getLocationInWindow(at); getLocationInWindow(me)
                to.offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat() - page.scroll.translationY)
                radius = 16 * d * kk
                m = kk
            }
            now.set(from.left + (to.left - from.left) * m, from.top + (to.top - from.top) * m,
                from.right + (to.right - from.right) * m, from.bottom + (to.bottom - from.bottom) * m)
            // The page's own place, under its black bar: what the pictures of it are drawn from.
            val whole = if (zoom) to else from
            val bar = browser.barFor(t)
            pageAt.set(whole.left, whole.top + bar, whole.right, whole.bottom)
            if (pageAt.width() <= 0f) return
            // The bar is the card's own top: it shrinks and moves with it (the page's fade under it, drawn by the page,
            // comes along too), folding into the card's top as it lands. Growing, it opens out of the card's top the
            // same way, so it's there, whole, as the page fills the screen.
            val s = now.width() / pageAt.width()
            val open = if (zoom) step(0f, 0.75f, kk) else 1f - step(0.25f, 1f, kk)
            val barH = bar * s * open
            inCard.set(now.left, now.top + barH, now.right, now.bottom)
            // One rounded card: its corners cut once, round the bar and the page alike (the page drawn square inside).
            clip.reset(); clip.addRoundRect(now, radius, radius, Path.Direction.CW)
            c.save()
            c.clipPath(clip)
            // Growing into its page: the page itself, live, fitted to the card's width (its foot cut off by the card
            // until it fills the screen); the picture under it only shows where the page hasn't drawn.
            // The card draws the tab you're on as its live page itself, so growing and shrinking are one picture changing
            // size (cropped to the card, easing into the page's width), never a crossfade; else the browser's picture here.
            val liveCard = (shrinking || zoom && live) && CardArt.Live.node(t) != null
            val node = if (!liveCard && ((zoom && live) || shrinking)) browser.sharpPicture() else null
            if (node != null) {
                c.save()
                c.clipRect(inCard)
                c.drawColor(Retro.BG)
                c.translate(inCard.left, inCard.top)
                c.scale(s, s)
                c.translate(-pageAt.left, -pageAt.top)
                c.clipRect(pageAt)
                c.drawRenderNode(node)
                c.restore()
            }
            // Shrinking, a picture of the page (not the live page) gives way to its card's picture as it lands.
            val seen = if (liveCard) 1f else if (shrinking) (if (node == null) 1f else step(0.55f, 1f, kk)) else if (node != null) 0f else 1f
            // Coming in, the live page gives way to its picture between half and most of the way, while it still moves
            // slowly (BrowserScreen.calm stops it only once the picture is all there: a video stopped in the card went
            // black first); growing, the picture gives way to the live page once it has started moving again. One straight
            // crossfade: the page itself under, whole, and its picture fading over it (the page is never the one faded:
            // drawn see-through it came out darker, so the card dimmed in the middle of the crossfade).
            val still = when {
                liveCard && shrinking -> step(0.5f, 0.85f, kk)
                liveCard && zoom -> 1f - step(0.12f, 0.4f, kk)
                else -> 0f
            }
            val fit = if (zoom) kk else 0f
            if (liveCard) {
                if (still < 1f) art.draw(c, t, inCard, 0f, fit, 1f, live = true)
                if (still > 0f) art.draw(c, t, inCard, 0f, fit, still, live = false, whole = true)
            } else if (seen > 0f) art.draw(c, t, inCard, 0f, fit, seen, live = false)
            // Over the page's top 2 px too (black there already, its fade): the page drawn small leaves its first row
            // part covered, and that showed as a thin light line under the bar.
            if (bar > 0f) c.drawRect(now.left, now.top, now.right, inCard.top + 2f, black)
            c.restore()
            // The page's line (or the fade under its dock) goes with it, at its foot and its width: shrinking, it fades
            // as the page becomes its card; growing, it comes in so it's there as the page lands.
            val f = if (zoom) step(0.15f, 0.7f, kk) else 1f - step(0.1f, 0.6f, kk)
            // Growing, recorded each time it starts to come in (after the tab is chosen, so it says the right site; and
            // again if it's pulled back out of sight and in again), then only faded.
            if (zoom) { if (f <= 0f) foot = null else if (foot == null) foot = browser.footPicture() }
            // A drawing left out of a frame is let go by Android: swiped up past where it fades, or back down to the
            // start, and in again, it's made again (kept, it drew nothing, and the page's foot dropped out).
            if (f > 0f && (!footHad || foot?.hasDisplayList() != true)) this.foot = browser.footPicture()
            footDrawn = f > 0f
            val foot = if (f > 0f) foot else null
            if (foot != null) {
                // Under a page that ends above the dock, the line sits under the card, as it does under the page.
                val under = (browser.height - pageAt.bottom).coerceAtLeast(0f)
                c.save()
                if (under == 0f) { clip.reset(); clip.addRoundRect(now, radius, radius, Path.Direction.CW); c.clipPath(clip) }
                c.translate(now.left, now.bottom + under * s)
                c.scale(s, s)
                c.translate(-pageAt.left, -browser.height.toFloat())
                foot.alpha = f
                c.drawRenderNode(foot)
                c.restore()
            }
            if (!zoom) edge.color = Retro.withAlpha(Retro.INK, 0.12f * step(0f, 0.3f, kk))
            else edge.color = Retro.withAlpha(Retro.INK, 0.12f * (1f - kk))
            c.drawRoundRect(now, radius, radius, edge)
            val styled = if (zoom) 1f - step(0f, 0.4f, kk) else step(0.5f, 1f, kk)
            if (styled > 0.01f) art.rim(c, t, now, radius, styled)
            if (t === Tabs.now) {
                val lit = if (zoom) 1f - step(0f, 0.4f, kk) else step(0.6f, 1f, kk)
                if (lit > 0f) { ring.alpha = (255 * lit).toInt(); c.drawRoundRect(now, radius, radius, ring) }
            }
        }
    }

}

/**
 * A row that can be swiped sideways off the screen (the tab making sound): it follows the finger, fading, and let
 * go far enough (or flicked) it carries on out and [onGone] takes it away; else it springs back. Taps still reach it
 * and its buttons.
 */
class SwipeAway(ctx: Context, private val onGone: () -> Unit) : LinearLayout(ctx) {
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val d = resources.displayMetrics.density
    private var x0 = 0f
    private var y0 = 0f
    private var dragging = false
    private var vt: VelocityTracker? = null
    private var run: Motion.Runner? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun sideways(e: MotionEvent): Boolean {
        val dx = e.rawX - x0
        return abs(dx) > slop && abs(dx) > abs(e.rawY - y0) * 1.3f
    }

    private fun begin(e: MotionEvent) {
        x0 = e.rawX; y0 = e.rawY; dragging = false
        run?.cancel(); run = null
        vt?.recycle(); vt = VelocityTracker.obtain().also { it.addMovement(e) }
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (sideways(e)) { dragging = true; parent?.requestDisallowInterceptTouchEvent(true); return true }
            }
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { begin(e); super.onTouchEvent(e); return true }
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(e)
                if (!dragging && sideways(e)) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; super.onTouchEvent(c); c.recycle()
                }
                if (!dragging) return super.onTouchEvent(e)
                follow(e.rawX - x0)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return super.onTouchEvent(e)
                dragging = false
                val dx = e.rawX - x0
                val vx = vt?.let { it.computeCurrentVelocity(1000); it.xVelocity } ?: 0f
                vt?.recycle(); vt = null
                val go = e.actionMasked == MotionEvent.ACTION_UP &&
                    (abs(dx) > width * 0.35f || abs(vx) > 800 * d && (vx > 0) == (dx > 0) && abs(dx) > 12 * d)
                settle(if (go) (if (dx > 0) 1f else -1f) * width * 1.1f else 0f, go)
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    private fun follow(x: Float) {
        translationX = x
        alpha = (1f - abs(x) / (width.coerceAtLeast(1) * 0.9f)).coerceIn(0f, 1f)
    }

    private fun settle(to: Float, gone: Boolean) {
        if (gone) Buzz.buzz(this, Buzz.Kind.TICK)
        val s = if (gone) Motion.leave(translationX) else Motion.settle(translationX)
        s.to(to)
        run = Motion.run(this, s, { follow(it) }) {
            run = null
            // Gone: the owner takes the row out (and lets what's around it close the gap smoothly).
            if (gone) onGone()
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
    /** A tab opened, from where its card is (in this view). */
    var onOpen: (Tab, RectF) -> Unit = { _, _ -> }
    /** A card not drawn here (the tabs page draws it while it moves between the dock, the carousel and its page). */
    var hidden: Tab? = null
        set(v) { if (field !== v) { field = v; invalidate() } }
    private val art = CardArt(resources.displayMetrics.density)
    private val opened = RectF()
    var onClose: (Tab) -> Unit = {}
    var onPile: () -> Unit = {}
    /** The middle card pulled down: the tabs page takes it from here (true), growing it toward its page. */
    var onPullStart: (Tab, RectF) -> Boolean = { _, _ -> false }
    /** How far it's pulled, 0 to 1 (its page). */
    var onPull: (Float) -> Unit = {}
    /** Let go: on into its page or not, and how fast (per second). */
    var onPullEnd: (Boolean, Float) -> Unit = { _, _ -> }
    private var pulling = false
    /** The middle card flicked away: closed once it has gone. */
    private var closing: Tab? = null
    /**
     * A card taken out: those after it close the gap from where they were (1 to 0, from [gapAt] on), with a little
     * bounce as they land. A card put back (undo): those after it make room (-1 to 0).
     */
    private val gap = Motion.pop(0f)
    private var gapAt = Int.MAX_VALUE
    /** The flicked card drifting sideways with the finger and spinning as it flies off (degrees at the top). */
    private val drift = Motion.follow(0f)
    private var spin = 0f
    /** Where a closed card vanished: a little burst of light there, in its colour. */
    private var burstAt = 0L
    private var burstX = 0f
    private var burstY = 0f
    private var burstTone = 0
    private val burstP = Paint(Paint.ANTI_ALIAS_FLAG)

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

    /** Card sizes: the middle one, those beside it, and the spacing between their middles (Settings › Look › Tab cards). */
    private var bigW = 174 * d
    private var bigH = 272 * d
    private var sideW = 124 * d
    private var sideH = 218 * d
    private var step = 100 * d
    /** How tall it is for its cards. */
    val tall get() = (bigH + 28 * d).toInt()

    /** 0 small (as it always was), 1 big, 2 biggest: bigger, the cards beside the middle one run off the screen. */
    fun size(s: Int) {
        when (s) {
            1 -> { bigW = 236 * d; bigH = 368 * d; sideW = 168 * d; sideH = 296 * d; step = 160 * d }
            2 -> { bigW = 290 * d; bigH = 452 * d; sideW = 206 * d; sideH = 362 * d; step = 216 * d }
            else -> { bigW = 174 * d; bigH = 272 * d; sideW = 124 * d; sideH = 218 * d; step = 100 * d }
        }
        invalidate()
    }

    fun set(list: List<Tab?>, at: Int, first: Boolean) {
        val was = items
        items = list
        val keep = if (first) at else center.coerceIn(0, max(0, list.size - 1))
        // One taken out (closed): the cards after it slide over into its place, and the rest stay where they are.
        var gone = -1
        if (!first && was.size == list.size + 1 && Motion.on) {
            gone = list.size
            for (i in list.indices) if (list[i] !== was[i]) { gone = i; break }
        }
        // One put back (undo): the others make room from where they are, and it drops back in from where it flew.
        var added = -1
        if (!first && gone < 0 && list.size == was.size + 1 && Motion.on) {
            added = was.size
            for (i in was.indices) if (list[i] !== was[i]) { added = i; break }
        }
        if (gone >= 0) {
            val p = pos.value
            gapAt = gone
            gap.snap(1f); gap.to(0f)
            val c = if (gone < center) center - 1 else center.coerceAtMost(list.size - 1)
            pos.snap(if (gone < center) p - 1f else p)
            pos.to(c.toFloat())
            center = c.coerceAtLeast(0)
        } else if (added >= 0) {
            val p = pos.value
            gapAt = added + 1
            gap.snap(-1f); gap.to(0f)
            // Before the middle, the cards it pushed along stay put: the view moves along with them.
            pos.snap(if (added < center) p + 1f else p)
            val c = at.coerceIn(0, list.size - 1)
            pos.to(c.toFloat())
            center = c
            if (c == added) {
                lift.snap(-this.gone); lift.to(0f)
                drift.snap(drift.value); drift.to(0f)
                closing = null
                go()
                contentDescription = "Tabs. Slide sideways to go through them"
                return
            }
        } else {
            gapAt = Int.MAX_VALUE
            gap.snap(0f)
            pos.snap(keep.toFloat())
            center = keep
        }
        closing = null
        lift.snap(0f)
        drift.snap(0f)
        if (first && Motion.on) { rise.snap(0f); rise.to(1f) }
        contentDescription = "Tabs. Slide sideways to go through them"
        go()
    }

    /** Already in place: no rising in of its own. */
    fun landed() { rise.snap(1f) }

    /** The next card ([dir] 1) or the one before (-1) slides into the middle (the dock's address slid). */
    fun nudge(dir: Int) {
        val i = (pos.target.roundToInt() + dir)
        if (i !in items.indices) { Buzz.buzz(this, Buzz.Kind.REJECT); return }
        pos.to(i.toFloat())
        go()
    }

    /** [i] in the middle at once (a spread on one card of the grid zooms back in on it). */
    fun jump(i: Int) {
        if (i !in items.indices) return
        gapAt = Int.MAX_VALUE
        gap.snap(0f)
        pos.snap(i.toFloat())
        if (center != i) { center = i; onCenter() }
        go()
    }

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
        var moving = lift.step(dt, clock.nowMs) or rise.step(dt, clock.nowMs) or gap.step(dt, clock.nowMs) or drift.step(dt, clock.nowMs)
        // Flicked away: once it has faded out of sight, it's closed, with a little burst where it went.
        closing?.let { t ->
            if (lift.value <= -gone * 0.97f) {
                closing = null
                nowRect(opened)
                burstX = opened.centerX(); burstY = opened.centerY()
                burstTone = art.toneOf(t)
                burstAt = clock.nowMs
                onClose(t)
            }
        }
        if (items.isEmpty()) { moving = burst(c) or moving; if (moving) postInvalidateOnAnimation() else clock.rest(); return }
        val p = pos.value
        val newCenter = p.roundToInt().coerceIn(0, items.size - 1)
        if (newCenter != center) { center = newCenter; Buzz.buzz(this, Buzz.Kind.SOFT); onCenter() }
        // Furthest first, so the middle one is drawn on top.
        val n = items.size
        if (orderBuf.size < n) orderBuf = IntArray(n * 2)
        for (i in 0 until n) orderBuf[i] = i
        // A small insertion sort on a kept array: nothing made per frame.
        for (i in 1 until n) {
            val v = orderBuf[i]; val dv = abs(off(v, p)); var j = i - 1
            while (j >= 0 && abs(off(orderBuf[j], p)) < dv) { orderBuf[j + 1] = orderBuf[j]; j-- }
            orderBuf[j + 1] = v
        }
        for (k in 0 until n) {
            val i = orderBuf[k]
            val o = off(i, p)
            if (abs(o) > 2.6f) continue
            card(c, i, o)
        }
        moving = burst(c) or moving
        if (moving) postInvalidateOnAnimation() else clock.rest()
    }

    /** A closed card's burst: a ring of small lights flying out and fading where it went (half a second). */
    private fun burst(c: Canvas): Boolean {
        if (burstAt == 0L || !Motion.on) return false
        val k = ((clock.nowMs - burstAt) / 520f)
        if (k >= 1f) { burstAt = 0L; return false }
        val out = 1f - (1f - k) * (1f - k) * (1f - k)
        for (j in 0 until 12) {
            val ang = j * (Math.PI.toFloat() / 6f) + (if (j % 2 == 0) 0.12f else -0.1f)
            val reach = (if (j % 3 == 0) 74f else if (j % 3 == 1) 56f else 42f) * d * out
            val x = burstX + kotlin.math.cos(ang) * reach
            val y = burstY + kotlin.math.sin(ang) * reach * 0.8f
            burstP.color = if (j % 2 == 0) burstTone else Retro.MUSTARD
            burstP.alpha = (230 * (1f - k)).toInt()
            c.drawCircle(x, y, (if (j % 3 == 0) 4.2f else 3f) * d * (1f - 0.6f * k), burstP)
        }
        return true
    }

    private var orderBuf = IntArray(16)

    /** How far item [i] is from the middle, with [p] in the middle (a closed card's gap closing included). */
    private fun off(i: Int, p: Float) = i - p + if (i >= gapAt) gap.value else 0f

    /** How far up a flicked card goes: by then it has shrunk and faded away. */
    private val gone get() = bigH * 0.85f

    /** Where item [o] from the middle sits: its rect into [r]; its alpha returned. */
    private fun place(o: Float): Float {
        val a = abs(o)
        val k = min(a, 1f)
        val w = bigW + (sideW - bigW) * k - if (a > 1f) (a - 1f) * 8 * d else 0f
        val h = bigH + (sideH - bigH) * k - if (a > 1f) (a - 1f) * 22 * d else 0f
        // Beyond the cards beside the middle, the rest close up, so the next one out peeks in at the edge.
        // Halfway between, the two cards stand apart a little more, so neither shows in front of the other as they swap.
        val dx = if (a <= 1f) step * a + 30 * d * kotlin.math.sin(Math.PI.toFloat() * a) else step + 75 * d * (a - 1f)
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
        // The card the dock's glass is turning into (or growing into its page) is drawn by the tabs page.
        if (t != null && t === hidden) return
        var turn = 0f
        if (i == center && abs(o) < 0.5f && (lift.value != 0f || drift.value != 0f)) {
            lifted(r)
            // Flicked up, it shrinks, turns and fades as it goes, gone well before any edge.
            if (lift.value < 0f) {
                val f = (-lift.value / gone).coerceIn(0f, 1f)
                alpha *= (1f - f) * (1f - f * 0.3f)
                turn = spin * f + drift.value / width * 14f
            }
        }
        if (alpha <= 0.01f) return
        if (turn != 0f) { c.save(); c.rotate(turn, r.centerX(), r.bottom) }
        try { drawCard(c, t, alpha) } finally { if (turn != 0f) c.restore() }
    }

    private fun drawCard(c: Canvas, t: Tab?, alpha: Float) {
        val radius = 16 * d
        if (t == null) {
            // The pile alone fades through a layer (its fanned cards overlap); a card fades as it's drawn.
            val save = c.saveLayerAlpha(r.left - 4 * d, r.top - 4 * d, r.right + 4 * d, r.bottom + 4 * d, (255 * alpha).toInt())
            pile(c, radius); c.restoreToCount(save); return
        }
        art.draw(c, t, r, radius, 0f, alpha)
        art.rim(c, t, r, radius, alpha)
        if (t === Tabs.now) { ring.alpha = (255 * alpha).toInt(); c.drawRoundRect(r, radius, radius, ring) }
        if (t.isPrivate) {
            ink.color = Retro.withAlpha(Retro.TEAL, alpha)
            ink.strokeWidth = 0f
            Glyphs.draw(c, Glyphs.G.EYE, r.right - 16 * d, r.top + 16 * d, 14 * d, ink)
        }
    }

    /** The middle card moved by the finger: up to close it, down (growing a little) to open it. */
    private fun lifted(r: RectF) {
        val l = lift.value
        val g = if (l > 0f) 1f + l / height * 0.35f else 1f - 0.22f * (-l / gone).coerceIn(0f, 1f)
        val cx = r.centerX(); val cy = r.centerY()
        r.set(cx - r.width() / 2 * g, cy - r.height() / 2 * g, cx + r.width() / 2 * g, cy + r.height() / 2 * g)
        r.offset(drift.value, l)
    }

    /** Where the middle card sits once still (in this view). */
    fun restRect(out: RectF) { place(0f); out.set(r) }

    /** Where the middle card is drawn now, moved by the finger too. */
    private fun nowRect(out: RectF) { place(off(center, pos.value)); if (lift.value != 0f) lifted(r); out.set(r) }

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
    private var mode = 0 // 0 undecided, 1 sideways, 2 flicking up, 3 pulling down to open
    private var vt: VelocityTracker? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (items.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; mode = 0
                if (closing != null) return false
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
                    // Measured from where the slide is taken, so nothing jumps by the slop as it starts.
                    if (abs(dx) > slop && abs(dx) > abs(dy)) { mode = 1; downX = e.x }
                    else if (dy < -slop && abs(dy) > abs(dx) && onMiddle(downX, downY) && items.getOrNull(center) != null) { mode = 2; downY = e.y }
                    else if (dy > slop && abs(dy) > abs(dx) && onMiddle(downX, downY) && items.getOrNull(center) != null) mode = 3
                    else if (dy > slop) { parent?.requestDisallowInterceptTouchEvent(false); return false }
                }
                if (mode == 1) {
                    val v = startPos - (e.x - downX) / step
                    // Past the ends it gives like rubber.
                    val lo = 0f; val hi = (items.size - 1).toFloat()
                    val held = when { v < lo -> lo - (lo - v) * 0.35f; v > hi -> hi + (v - hi) * 0.35f; else -> v }
                    pos.snap(held)
                    invalidate()
                } else if (mode == 2) {
                    lift.snap(min(0f, e.y - downY))
                    // A little sideways with the finger too, leaning as it goes.
                    drift.snap(dx * 0.45f)
                    invalidate()
                } else if (mode == 3) {
                    // Down, the card grows toward its page under the finger (the tabs page draws it from here).
                    if (!pulling) {
                        val t = items.getOrNull(center)
                        nowRect(opened)
                        pulling = t != null && onPullStart(t, opened)
                    }
                    if (pulling) onPull((max(0f, dy - slop) / pullReach).coerceIn(0f, 1f))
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
                        if (up && t != null && (lift.value < -90 * d || vy < -540 * d)) {
                            // On up and away at the finger's speed, spinning the way it was thrown, then closed once
                            // it's out of sight.
                            lift.snap(lift.value, min(vy, -900 * d))
                            lift.to(-gone)
                            val lean = (vx / (1000 * d)) * 16f + drift.value / (40 * d)
                            spin = (if (abs(lean) < 8f) (if (lean < 0f) -8f else 8f) else lean).coerceIn(-34f, 34f)
                            drift.snap(drift.value, vx * 0.5f)
                            drift.to(drift.value + (vx * 0.12f).coerceIn(-90 * d, 90 * d))
                            closing = t
                            postInvalidateOnAnimation()
                        } else {
                            lift.snap(lift.value, vy)
                            lift.to(0f)
                            drift.snap(drift.value, vx * 0.3f); drift.to(0f)
                            postInvalidateOnAnimation()
                        }
                    }
                    3 -> if (pulling) {
                        pulling = false
                        val k = (max(0f, e.y - downY - slop) / pullReach)
                        // Past a quarter, or let go moving down, it goes on into its page; pushed back up, it doesn't.
                        val go = up && vy > -300 * d && (k > 0.25f || vy > 700 * d)
                        onPullEnd(go, vy / pullReach)
                    }
                    else -> if (up) tap(e.x, e.y)
                }
                mode = 0
            }
        }
        return true
    }

    /** How far down a pull goes for the card to fill the page. */
    private val pullReach get() = 260 * d * (bigH / (272 * d))

    private fun onMiddle(x: Float, y: Float): Boolean {
        place(off(center, pos.value))
        return r.contains(x, y)
    }

    private fun tap(x: Float, y: Float) {
        // The front-most card under the finger: the middle one first.
        val p = pos.value
        for (i in items.indices.sortedBy { abs(off(it, p)) }) {
            place(off(i, p))
            if (!r.contains(x, y)) continue
            Buzz.buzz(this, Buzz.Kind.TICK)
            if (i == center) {
                val t = items[i]
                if (t == null) onPile() else { nowRect(opened); onOpen(t, opened) }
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
        if (!first && Motion.on) {
            // The next card rises from under the one that went, on the house spring.
            c.alpha = 0f; c.scaleX = 0.94f; c.scaleY = 0.94f
            val s = Motion.arrive(0f)
            s.to(1f)
            Motion.run(c, s, { k -> c.alpha = (k * 1.6f).coerceIn(0f, 1f); c.scaleX = 0.94f + 0.06f * k; c.scaleY = c.scaleX })
        }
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

/** One tab to keep or close: its page (or its name in print), its name and site, how long it's been. Swipe it. */
@SuppressLint("ViewConstructor")
class TidyCard(ctx: Context, private val t: Tab, private val onFlung: (Boolean) -> Unit) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private var downX = 0f
    private var dragging = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private val stamp: TextView
    private var vt: android.view.VelocityTracker? = null
    /** Where the card is across (-1 off to the left, 1 to the right, as parts of its width), on the house springs. */
    private val across = Motion.settle(0f)
    private var acrossRun: Motion.Runner? = null

    init {
        val box = Ui.vbox(ctx)
        box.background = Glass(26 * d, d, null, Glass.Depth.FLOAT)
        box.setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (16 * d).toInt())
        val pic = object : View(ctx) {
            private val art = CardArt(d)
            private val r = RectF()
            override fun onDraw(c: Canvas) {
                r.set(0f, 0f, width.toFloat(), height.toFloat())
                art.draw(c, t, r, 16 * d, 0f)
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
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = e.x; dragging = false
            vt?.recycle(); vt = android.view.VelocityTracker.obtain()
        }
        vt?.addMovement(e)
        if (e.actionMasked == MotionEvent.ACTION_MOVE && !dragging && abs(e.x - downX) > slop) {
            dragging = true
            parent?.requestDisallowInterceptTouchEvent(true)
            // From here on, and from wherever it was (caught easing back), so it never jumps.
            acrossRun?.cancel(); acrossRun = null
            downX = e.x - translationX
        }
        return dragging
    }

    /** The card [x] (pixels) across: turning as it goes, Keep or Close stamped plainer the further it is. */
    private fun at(x: Float) {
        translationX = x
        rotation = x / width * 10f
        val k = (abs(x) / (width * 0.35f)).coerceIn(0f, 1f)
        if (x != 0f) {
            stamp.text = if (x > 0) "Keep" else "Close"
            stamp.setTextColor(if (x > 0) Retro.TEAL else Retro.BRICK)
        }
        stamp.alpha = k
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x - translationX; acrossRun?.cancel(); acrossRun = null; return true }
            MotionEvent.ACTION_MOVE -> at(e.x - downX)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.computeCurrentVelocity(1000)
                val vx = vt?.xVelocity ?: 0f
                vt?.recycle(); vt = null
                dragging = false
                val dx = translationX
                // Far enough, or flicked that way.
                val go = e.actionMasked == MotionEvent.ACTION_UP && (abs(dx) > width * 0.3f || (abs(vx) > 900 * d && abs(dx) > 24 * d && (vx > 0) == (dx > 0)))
                if (go) flyOut(if (dx > 0) 1 else -1, vx) { onFlung(dx > 0) }
                else spring(0f, vx) {}
            }
        }
        return true
    }

    /** Across to [to] (pixels) from where it is, at [speed] (pixels a second), then [after]. */
    private fun spring(to: Float, speed: Float, leave: Boolean = false, after: () -> Unit) {
        acrossRun?.cancel()
        val from = translationX
        val far = to - from
        val s = if (leave) Motion.leave(0f) else Motion.settle(0f)
        s.snap(0f, if (abs(far) > 1f) (speed / far).coerceIn(-12f, 12f) else 0f)
        s.to(1f)
        acrossRun = Motion.run(this, s, { k ->
            at(from + far * k)
            if (leave) alpha = (1f - k).coerceIn(0f, 1f)
        }) { acrossRun = null; after() }
    }

    /** Off to the right (kept) or left (closed), at [speed] if flicked, then [after]. */
    fun flyOut(dir: Int, speed: Float = 0f, after: () -> Unit) {
        stamp.text = if (dir > 0) "Keep" else "Close"
        stamp.setTextColor(if (dir > 0) Retro.TEAL else Retro.BRICK)
        spring(dir * width * 1.3f, abs(speed) * dir, leave = true, after = after)
    }
}

/**
 * A tab's picture on its card, the same in the carousel, the grid and while it moves: its page (the top, across),
 * its sharp picture from last time, or, with neither, its site's mark as glass on a wash of its colour, its name
 * under it. [fit] 0 crops the page to fill the card; 1 fits its width (as on the screen).
 */
class CardArt(private val d: Float) {

    /** The tab you're on as its live page: the tabs page says where the browser's sharp picture is, while it's over it. */
    object Live {
        /** The page's own place in the browser (what's drawn of the picture). */
        val page = RectF()
        var node: (Tab) -> android.graphics.RenderNode? = { null }
    }

    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textAlign = Paint.Align.CENTER; color = Retro.DIM }
    private val mark = MarkArt(d)
    private val clip = Path()
    private val dst = RectF()
    private val tile = RectF()
    private var liveWrap: android.graphics.RenderNode? = null
    private val footFade = Paint().apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(Retro.SHEET, 0f), Retro.SHEET, android.graphics.Shader.TileMode.CLAMP)
    }
    private val footMatrix = android.graphics.Matrix()

    /** The last stretch of a picture at [p] fading into the card's paper. */
    private fun softFoot(c: Canvas, p: RectF, a: Float) {
        val h = p.height() * 0.14f
        footMatrix.setScale(1f, h)
        footMatrix.postTranslate(0f, p.bottom - h)
        footFade.shader.setLocalMatrix(footMatrix)
        footFade.alpha = (255 * a).toInt()
        c.drawRect(p.left, p.bottom - h, p.right, p.bottom + 0.5f, footFade)
    }

    /** The picture a card shows: the page as it was last on screen, or kept from before (an old blurry one doesn't count). */
    fun pictureOf(t: Tab): Bitmap? =
        if (t.blank) t.thumb ?: (if (t.isPrivate) Shots.newTabPrivate else Shots.newTab)
        else t.thumb ?: t.shot?.takeIf { it.width >= 150 }

    /**
     * [t]'s card at [r], [a0] seen through (drawn faded itself, never through a layer of its own; only with [whole],
     * the moving card's picture fading over its live page, and only when the picture doesn't cover the card). The live
     * page ([live]) is always drawn whole by the moving card: faded, it came out darker.
     */
    fun draw(c: Canvas, t: Tab, r: RectF, radius: Float, fit: Float, a0: Float = 1f, live: Boolean = false, whole: Boolean = false) {
        var a = a0
        clip.reset()
        clip.addRoundRect(r, radius, radius, Path.Direction.CW)
        val saved = c.save()
        c.clipPath(clip)
        // A card on the move (shrinking from the page, growing into it), with [live]: the tab you're on as its page
        // itself, live. Only there: a page is drawn in one place a frame, and in a card at rest it'd be taken from the
        // frosted page behind the tabs (the frost went). At rest the card is its picture, taken as the tabs came up.
        val ln = if (live && a > 0.004f) Live.node(t) else null
        if (ln != null) {
            val live = ln
            val p = Live.page
            val crop = max(r.width() / p.width(), r.height() / p.height())
            val s = crop + (r.width() / p.width() - crop) * fit
            // Held in a node of its own, which fades it (the page drawn into a layer of the canvas came out blank).
            val wrap = liveWrap ?: android.graphics.RenderNode("card-live").also { liveWrap = it }
            wrap.setPosition(0, 0, p.width().toInt().coerceAtLeast(1), p.height().toInt().coerceAtLeast(1))
            val rc = wrap.beginRecording()
            rc.drawColor(Retro.BG)
            rc.translate(-p.left, -p.top)
            rc.drawRenderNode(live)
            wrap.endRecording()
            wrap.alpha = a.coerceIn(0f, 1f)
            c.translate(r.centerX() - p.width() * s / 2, r.top)
            c.scale(s, s)
            c.drawRenderNode(wrap)
            c.restore()
            return
        }
        val b = pictureOf(t)
        var covered = false
        if (b != null && t.blank) {
            // The new tab page: its width across the card, its foot (the favorites) at the card's foot, its sky above.
            val s = max(r.width() / b.width, r.height() / b.height * (1f - fit))
            val w = b.width * s
            dst.set(r.centerX() - w / 2, r.bottom - b.height * s, r.centerX() + w / 2, r.bottom)
            covered = dst.top <= r.top + 0.5f && dst.left <= r.left + 0.5f && dst.right >= r.right - 0.5f
        } else if (b != null) {
            // Across the top, crop to fill (a card) easing into fitting the width (the page itself).
            val crop = max(r.width() / b.width, r.height() / b.height)
            val s = crop + (r.width() / b.width - crop) * fit
            val w = b.width * s
            dst.set(r.centerX() - w / 2, r.top, r.centerX() + w / 2, r.top + b.height * s)
            // A picture of the whole page comes back a pixel short of it (its size rounded as it was kept smaller): it
            // reaches the foot all the same, never melting away there as a shorter one does.
            if (dst.bottom < r.bottom && r.bottom - dst.bottom <= s * 1.5f) dst.bottom = r.bottom
            covered = dst.left <= r.left + 0.5f && dst.right >= r.right - 0.5f && dst.bottom >= r.bottom - 0.5f
        }
        // A kept picture just back from the phone fades in over the card's paper (never a jump from one to the other).
        val since = android.os.SystemClock.uptimeMillis() - t.shotAt
        val arriving = b != null && b === t.shot && t.shotAt > 0L && since < FADE_MS && Motion.on
        val k = if (arriving) (since / FADE_MS.toFloat()).let { it * it * (3 - 2 * it) } else 1f
        if (arriving) covered = false
        // Fading over something ([whole]: the page itself, in the moving card), a picture with the card's paper under
        // it fades as one thing: each faded alone, the paper showed through the picture and dimmed it.
        if (whole && !covered && a < 0.996f) { c.saveLayerAlpha(r, (255 * a).toInt()); a = 1f }
        // Under a picture that covers it all, nothing (faded, it would show through).
        if (!covered) { fill.color = Retro.withAlpha(Retro.SHEET, a); c.drawRect(r, fill) }
        if (arriving && k < 1f) {
            val tone = siteTone(t)
            fill.color = Retro.withAlpha(tone, 0.14f * a * (1f - k))
            c.drawRect(r, fill)
            paper(c, t, r, tone, a * (1f - k))
        }
        if (b != null) {
            pic.alpha = (255 * a * k).toInt()
            c.drawBitmap(b, null, dst, pic)
            // A picture that stops short of the card's foot (a page as tall as it was kept) melts into the card there,
            // never a hard edge across it.
            if (!t.blank && dst.bottom < r.bottom - 0.5f) softFoot(c, dst, a * k)
        } else {
            val tone = siteTone(t)
            fill.color = Retro.withAlpha(tone, (if (t.blank) 0.06f else 0.14f) * a)
            c.drawRect(r, fill)
            val cy = r.centerY() - 12 * d
            if (t.blank) {
                ink.color = Retro.withAlpha(Retro.INK, 0.4f * a)
                ink.strokeWidth = 0f
                Glyphs.draw(c, Glyphs.G.SEARCH, r.centerX(), cy, min(30 * d, r.width() * 0.2f), ink)
                small.textSize = 12.5f * d
                small.color = Retro.withAlpha(Retro.DIM, a)
                if (r.width() > 90 * d) c.drawText("New tab", r.centerX(), cy + 38 * d, small)
            } else {
                paper(c, t, r, tone, a)
            }
        }
        c.restoreToCount(saved)
    }

    private val count = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.display; textAlign = Paint.Align.CENTER }
    private val cell = RectF()

    /**
     * A group as one card, as in Edge: its first tabs in a square of four (a fourth with more than 4 says how many
     * more), on a wash of its colour, ringed in it.
     */
    fun group(c: Canvas, g: Group, tabs: List<Tab>, r: RectF, radius: Float, a: Float = 1f, cells: Boolean = true) {
        val tone = g.tone
        fill.color = Retro.withAlpha(Retro.SHEET, a)
        c.drawRoundRect(r, radius, radius, fill)
        fill.color = Retro.withAlpha(tone, 0.13f * a)
        c.drawRoundRect(r, radius, radius, fill)
        val pad = r.width() * 0.055f
        val gap = r.width() * 0.04f
        val w = (r.width() - 2 * pad - gap) / 2
        val h = (r.height() - 2 * pad - gap) / 2
        val cr = radius * 0.55f
        val more = tabs.size > 4
        for (k in 0 until 4) {
            val x = r.left + pad + (k % 2) * (w + gap)
            val y = r.top + pad + (k / 2) * (h + gap)
            cell.set(x, y, x + w, y + h)
            when {
                // Empty, with its tabs landing in it (a group closing): only its places, for them to land in.
                !cells && k < tabs.size && !(k == 3 && more) -> {
                    fill.color = Retro.withAlpha(Retro.INK, 0.04f * a)
                    c.drawRoundRect(cell, cr, cr, fill)
                }
                k == 3 && more -> {
                    fill.color = Retro.withAlpha(Retro.CHIP, a)
                    c.drawRoundRect(cell, cr, cr, fill)
                    count.textSize = w * 0.3f
                    count.color = Retro.withAlpha(Retro.INK, a)
                    c.drawText("+${tabs.size - 3}", cell.centerX(), cell.centerY() + count.textSize * 0.36f, count)
                }
                k < tabs.size -> {
                    draw(c, tabs[k], cell, cr, 0f, a)
                    rimP.color = Retro.withAlpha(Retro.INK, 0.1f * a); rimP.strokeWidth = d
                    c.drawRoundRect(cell, cr, cr, rimP)
                }
                else -> {
                    fill.color = Retro.withAlpha(Retro.INK, 0.04f * a)
                    c.drawRoundRect(cell, cr, cr, fill)
                }
            }
        }
        ringOf(c, tone, r, radius, a)
    }

    /** A ring in a group's colour round a card. */
    private fun ringOf(c: Canvas, tone: Int, r: RectF, radius: Float, a: Float) {
        rimP.color = Retro.withAlpha(tone, 0.3f * a); rimP.strokeWidth = 4.5f * d
        c.drawRoundRect(r, radius, radius, rimP)
        rimP.color = Retro.withAlpha(tone, a); rimP.strokeWidth = 2.2f * d
        bar.set(r); bar.inset(1.1f * d, 1.1f * d)
        c.drawRoundRect(bar, radius - d, radius - d, rimP)
    }

    // A tab not loaded since a restart, with no picture kept: a page printed in words, never letters that read
    // as an app's icon. Its site small in mono capitals (its own icon beside it only if it has a real one), its
    // short name big in the serif, and a few soft lines for the page under it. Laid out once at [REF] across and
    // scaled to the card, so a card growing or shrinking never lays words out again.
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { letterSpacing = 0.14f }
    private val head = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val lineP = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(android.graphics.Color.WHITE, 0.07f), 0,
            android.graphics.Shader.TileMode.CLAMP)
    }
    private val m = android.graphics.Matrix()
    private val bar = RectF()
    private val laid = java.util.WeakHashMap<Tab, Laid>()
    private class Laid(val title0: String, val url: String, val icon: Boolean, val font: Any, val label: CharSequence, val title: StaticLayout)
    private val ref = 180 * d

    private fun laidOut(t: Tab, icon: Boolean): Laid {
        // Compared as they are: nothing made per frame to find it's the same.
        laid[t]?.takeIf { it.title0 == t.title && it.url == t.url && it.icon == icon && it.font === Fonts.display }?.let { return it }
        val pad = 16 * d
        label.typeface = Fonts.mono
        label.textSize = 10.5f * d
        val room = ref - 2 * pad - (if (icon) 26 * d else 0f)
        val site = TextUtils.ellipsize(Address.site(Address.host(t.url)).uppercase(), label, room, TextUtils.TruncateAt.END)
        head.typeface = Fonts.display
        head.textSize = 21f * d
        val name = Address.shortName(t.title, t.url)
        val title = StaticLayout.Builder.obtain(name, 0, name.length, head, (ref - 2 * pad).toInt())
            .setMaxLines(4).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0f, 1.04f).setIncludePad(false).build()
        return Laid(t.title, t.url, icon, Fonts.display, site, title).also { laid[t] = it }
    }

    private fun paper(c: Canvas, t: Tab, r: RectF, tone: Int, a: Float) {
        m.setScale(1f, r.height() * 0.45f); m.postTranslate(0f, r.top)
        shine.shader.setLocalMatrix(m)
        shine.alpha = (255 * a).toInt()
        c.drawRect(r, shine)
        val icon = t.icon?.takeIf { it.width >= 16 }
        val l = laidOut(t, icon != null)
        val k = r.width() / ref
        val pad = 16 * d
        c.save()
        c.translate(r.left, r.top)
        c.scale(k, k)
        var x = pad
        if (icon != null) {
            tile.set(pad, pad, pad + 18 * d, pad + 18 * d)
            mark.draw(c, tile, 5 * d, icon, t.url, t.title, a)
            x += 26 * d
        }
        label.color = Retro.withAlpha(Retro.blend(tone, Retro.INK, 0.35f), a)
        c.drawText(l.label, 0, l.label.length, x, pad + 13 * d, label)
        val top = pad + 18 * d + 14 * d
        c.save()
        c.translate(pad, top)
        head.color = Retro.withAlpha(Retro.INK, a)
        l.title.draw(c)
        c.restore()
        // The page's words, as soft bars, as far down as the card goes.
        lineP.color = Retro.withAlpha(Retro.INK, 0.075f * a)
        val end = r.height() / k - pad
        var y = top + l.title.height + 18 * d
        var i = 0
        while (y + 6 * d <= end && i < 7) {
            val w = (ref - 2 * pad) * WIDTHS[i % WIDTHS.size]
            bar.set(pad, y, pad + w, y + 6 * d)
            c.drawRoundRect(bar, 3 * d, 3 * d, lineP)
            y += if (i % 4 == 3) 24 * d else 14 * d
            i++
        }
        c.restore()
    }

    // The card's own edge, as Settings › Look › Card style has it.
    private val rimP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, intArrayOf(Retro.withAlpha(android.graphics.Color.WHITE, 0.13f),
            Retro.withAlpha(android.graphics.Color.WHITE, 0.03f), 0), floatArrayOf(0f, 0.4f, 1f), android.graphics.Shader.TileMode.CLAMP)
    }
    private val glint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.3f * d
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(android.graphics.Color.WHITE, 0.42f), 0,
            android.graphics.Shader.TileMode.CLAMP)
    }
    private val mm = android.graphics.Matrix()

    private val hsv = FloatArray(3)
    private class SiteTone(val url: String, val tone: Int)
    private val siteTones = java.util.WeakHashMap<Tab, SiteTone>()

    /** Its site's colour from the ring, worked out once per address (not every frame). */
    fun siteTone(t: Tab): Int {
        siteTones[t]?.takeIf { it.url == t.url }?.let { return it.tone }
        val tone = Retro.RING[(Address.site(Address.host(t.url)).hashCode() and 0x7fffffff) % Retro.RING.size]
        siteTones[t] = SiteTone(t.url, tone)
        return tone
    }

    /** Its colour, for a tinted card: the page's own (its theme-color) when it has a colour to it, else its site's. */
    fun toneOf(t: Tab): Int {
        val c = t.tint
        if (c != 0) {
            android.graphics.Color.colorToHSV(c, hsv)
            if (hsv[1] > 0.25f && hsv[2] > 0.3f) return c or (0xff shl 24)
        }
        return siteTone(t)
    }

    /** A card's edge: frosted glass (a sheen over the top, light caught along its edge), a plain line, or its site's colour. */
    fun rim(c: Canvas, t: Tab, r: RectF, radius: Float, a: Float = 1f) {
        // Kept running: a small teal light in its corner.
        if (t.keepRunning) {
            fill.color = Retro.withAlpha(Retro.BG, 0.7f * a)
            c.drawCircle(r.right - 12 * d, r.top + 12 * d, 6.5f * d, fill)
            fill.color = Retro.withAlpha(Retro.TEAL, a)
            c.drawCircle(r.right - 12 * d, r.top + 12 * d, 4 * d, fill)
        }
        // A tab in a group wears its colour, whatever the style.
        t.group?.let { ringOf(c, it.tone, r, radius, a); return }
        when (style) {
            SHARP -> {
                rimP.color = Retro.withAlpha(Retro.INK, 0.12f * a); rimP.strokeWidth = d
                c.drawRoundRect(r, radius, radius, rimP)
            }
            TINTED -> {
                val tone = toneOf(t)
                rimP.color = Retro.withAlpha(tone, 0.28f * a); rimP.strokeWidth = 4 * d
                c.drawRoundRect(r, radius, radius, rimP)
                rimP.color = Retro.withAlpha(tone, 0.95f * a); rimP.strokeWidth = 2 * d
                bar.set(r); bar.inset(d, d)
                c.drawRoundRect(bar, radius - d, radius - d, rimP)
            }
            else -> {
                mm.setScale(1f, r.height() * 0.42f); mm.postTranslate(0f, r.top)
                sheen.shader.setLocalMatrix(mm)
                sheen.alpha = (255 * a).toInt()
                c.drawRoundRect(r, radius, radius, sheen)
                rimP.color = Retro.withAlpha(Retro.INK, 0.08f * a); rimP.strokeWidth = d
                c.drawRoundRect(r, radius, radius, rimP)
                mm.setScale(1f, r.height() * 0.5f); mm.postTranslate(0f, r.top)
                glint.shader.setLocalMatrix(mm)
                glint.alpha = (255 * a).toInt()
                bar.set(r); bar.inset(0.65f * d, 0.65f * d)
                c.drawRoundRect(bar, radius, radius, glint)
            }
        }
    }

    companion object {
        /** How long a kept picture takes to fade in over a card's paper. */
        const val FADE_MS = 320L
        private val WIDTHS = floatArrayOf(1f, 0.93f, 0.97f, 0.58f)
        const val FROSTED = 0
        const val SHARP = 1
        const val TINTED = 2
        /** Settings › Look › Card style. */
        var style = FROSTED

        /** Where the [k]th of a group's 4 places sits in its card [r] (as [group] draws them), into [out]. */
        fun cell(r: RectF, k: Int, radius: Float, out: RectF) {
            val pad = r.width() * 0.055f
            val gap = r.width() * 0.04f
            val w = (r.width() - 2 * pad - gap) / 2
            val h = (r.height() - 2 * pad - gap) / 2
            val x = r.left + pad + (k % 2) * (w + gap)
            val y = r.top + pad + (k / 2) * (h + gap)
            out.set(x, y, x + w, y + h)
        }
    }
}
