package com.theprobyte.browser

import android.Manifest
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs

/**
 * The browser: the tab's page fills the screen under the status bar, and everything you press is in the dock
 * at the bottom: back, the address pill (tap to type, slide for the next tab, hold for the link), the tabs and
 * the menu. Reading down a page the dock slips away; going up brings it back. A tab with no page shows the
 * new tab page ([NewTabPage]): its sky, your favorites, and search near the thumb.
 */
class BrowserScreen(host: MainActivity) : Screen(host), WebHost {
    companion object {
        /** How long the dock stays up before it melts (screenshots hold it up longer). */
        var meltAfterMs = 3500L
        /** The dock's "Show tabs" for TalkBack, in place of the swipe up. */
        private const val SHOW_TABS = 0x4b17e
        /** Notes' extra for words sent as a quote (the rest of the text is the link). */
        private const val QUOTE = "com.theprobyte.notes.extra.QUOTE"
        /** Below this far in, the tabs page draws nothing of its own: the browser, dock and all, is simply itself. */
        const val SHOWN = 0.001f
    }

    private val d = resources.displayMetrics.density
    private val prefs = KiteApp.prefs(context)
    private val main = Handler(Looper.getMainLooper())

    /** Over the status bar: the page's own colour (its theme-color) while the page sits below it, a soft fade once it's under it. */
    private val topFade = TopFade(context)
    private val stage = FrameLayout(context)
    /** A tab's picture from last time, over its page while the page is made and draws itself. */
    private val cover = Cover(context)
    /** The tab beside the page while a finger slides the address or the line sideways (its picture), going with it. */
    private val side = SidePage(context)
    private var dragging = false
    /** Where the page was as the finger took it (a slide still landing, or easing back, carries on from there). */
    private var dragBase = 0f
    private var dragX = 0f
    /** Which tab is beside it: 1 the next (on the right, the finger going left), -1 the one before, 0 none. */
    private var dragDir = 0
    private var dragBack: Motion.Runner? = null
    /** A slide to another tab let go part way: how far it still has to go (1 all of it) and how fast, for [slide]. */
    private var slideStart = 1f
    private var slideSpeed = 0f
    val newTab = NewTabPage(context, this)
    private val dock = DockBox()
    /** The thin line the dock melts into while you read. */
    private val line = ReadLine(context)
    private val bar = Ui.hbox(context)
    private val backButton = RoundButton(context, Glyphs.G.BACK) { goBack() }
    val pill = AddressPill(context, onOpen = { openAddress() }, onReload = { reloadOrStop() }, onSwipe = { step(it) }, onHold = { linkMenu() })
    private val menuButton = RoundButton(context, Glyphs.G.MORE) {}
    // Find on the page: the dock's row turns into this while it's open.
    private val findRow = Ui.hbox(context)
    /** Hiding something on the page: the dock's row while you pick it. */
    private val pickRow = Ui.hbox(context)
    private val pullDot = PullDot(context)
    private var pullRun: Motion.Runner? = null
    private val findField = Ui.input(context, "Find on this page")
    private val findCount = Ui.text(context, "", 13f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    /** A video playing full screen, over everything. */
    private val full = FrameLayout(context)
    private var fullCb: WebChromeClient.CustomViewCallback? = null
    /** Where a held link or picture was, for its menu to open from. */
    private val spot = View(context)
    private var touchX = 0f
    private var touchY = 0f

    private var top = 0
    private var bottom = 0
    private var shownWeb: WebView? = null

    // The dock melting into the line while you read (above init: show() moves it).
    private var dockShown = true
    private var dockRun: Motion.Runner? = null
    private val dockSpring = Motion.land(0f)
    /** 0: the dock up; 1: melted into the line. */
    private var meltK = 0f
    private var scrolled = 0
    /** The line's own strip above the navigation bar. */
    private val lineRoom = (34 * d).toInt()
    /** The line's fade reaches this far above its words, so it starts softly over the page. */
    private val fadeRoom = (34 * d).toInt()
    private val meltLater = Runnable { if (canMelt()) hideDock() }
    private val snapLater = Runnable { if (host.top() === this && Tabs.now?.blank == false) thumbNow() }
    /** The new tab page's picture, once it has settled on screen (so a new tab made from the tabs page has it too). */
    private val snapNewTabLater = Runnable { if (host.top() === this && Tabs.now?.blank == true) thumbNow() }
    /** The dock stepped aside for typing into the page: it comes back when the keyboard goes. */
    private var hidForTyping = false
    /** How far the page sits below the top of the screen: the status bar's height, or 0 once it's under the bar (above init: show() moves it). */
    /** This site › Room for its bar is on for the page shown: it sits between the status bar and the line, still. */
    private var roomNow = false
    /** Room for its bar: the room under the page, in the colour along the page's own foot, so page and line are one. */
    private val roomPaint = Paint()
    /** The room's colour easing to a new one (never jumping) as the page's foot changes. */
    private val roomK = Motion.text(1f)
    private var roomFrom = 0
    private var roomTo = 0
    private var roomRun: Motion.Runner? = null
    /** The page's foot, read again a moment after anything that may change it (one row of the screen, 64 across). */
    private val footRow: Bitmap = Bitmap.createBitmap(64, 1, Bitmap.Config.ARGB_8888)
    private var footReading = false
    private val footLater = Runnable { readFoot() }

    init {
        Trackers.load(context)
        Store.start(context)
        Tabs.restore(context)
        // Folders of pages kept for later are gone (groups took their place): their file goes too.
        Tabs.later { java.io.File(context.filesDir, "folders.json").delete() }
        // Kite closed while private tabs were open: what only they went to is forgotten now.
        if (prefs.privateSites.isNotEmpty()) Private.forgetAll(context)
        background = Backdrop()
        addView(stage, LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.addView(cover, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.addView(side, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(spot, LayoutParams(1, 1))

        // The dock: glass from edge to edge, its row above the navigation bar.
        dock.background = Glass(26 * d, d, Retro.withAlpha(Retro.SHEET, 0.96f), Glass.Depth.PANEL)
        dock.setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        dock.isClickable = true
        backButton.size = 48
        menuButton.size = 48
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(backButton)
        bar.addView(pill, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        bar.addView(menuButton)
        // Tap for the menu, or hold and slide onto a choice and let go there.
        Hold.attach(menuButton, tap = true) { _, _ -> menu() }
        // The dock's rows share one place, so one fades through to the next rather than the dock jumping between them.
        val rows = FrameLayout(context)
        rows.addView(bar, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        buildFind()
        rows.addView(findRow, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        findRow.visibility = View.GONE
        buildPick()
        rows.addView(pickRow, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM))
        pickRow.visibility = View.GONE
        dock.addView(rows, Ui.lp())
        line.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); showDock() }
        // A swipe up from the line brings the tabs up, as from the dock.
        line.setOnTouchListener { v, e -> riser.onLine(v, e) }
        // Holding the line reloads the page: its lock turns into an arrow that spins until the page is back.
        line.setOnLongClickListener {
            val w = shownWeb ?: return@setOnLongClickListener false
            Buzz.buzz(it, Buzz.Kind.LONG)
            line.reloading()
            removeCallbacks(lineGiveUp)
            postDelayed(lineGiveUp, 10_000L)
            w.reload()
            true
        }
        pullDot.alpha = 0f
        addView(pullDot, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        addView(topFade, LayoutParams(Ui.MATCH, 0))
        addView(line, LayoutParams(Ui.MATCH, lineRoom, Gravity.BOTTOM))
        addView(dock, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        dock.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) fitStage() }

        full.setBackgroundColor(Color.BLACK)
        full.visibility = View.GONE
        addView(full, LayoutParams(Ui.MATCH, Ui.MATCH))

        Store.listen { if (Tabs.now?.blank == true) newTab.refresh() }
        show(Tabs.now, animate = false)
    }

    override val way: Way get() = Way.FADE

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { touchX = e.x; touchY = e.y }
        // A tap can change the page's foot (a bar of its own opening or closing): the room under it follows.
        if (e.actionMasked == MotionEvent.ACTION_UP) footSoon(450)
        return super.dispatchTouchEvent(e)
    }

    // ---- Bars and the keyboard ----

    override fun bars(l: Int, t: Int, r: Int, b: Int) {
        top = t
        pullDot.translationY = t - 56 * d
        val ime = rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        val typingInPage = ime && shownWeb?.hasFocus() == true
        bottom = b
        // The keyboard coming or going moves the page's foot: read it again once it has.
        footSoon(450)
        (topFade.layoutParams as LayoutParams).let { if (it.height != t) { it.height = t; topFade.layoutParams = it } }
        (stage.layoutParams as LayoutParams).let {
            if (it.leftMargin != l || it.rightMargin != r) { it.leftMargin = l; it.rightMargin = r; stage.layoutParams = it }
        }
        fitTop(Tabs.now?.blank == true)
        fitStage()
        (dock.layoutParams as LayoutParams).let { if (it.bottomMargin != b + (6 * d).toInt()) { it.bottomMargin = b + (6 * d).toInt(); dock.layoutParams = it } }
        // Typing into the page: the dock steps aside so the field shows over the keyboard.
        if (typingInPage) { if (dockShown) { hideDock(); hidForTyping = !dockShown }; offerComposer() }
        else if (!ime && hidForTyping) { hidForTyping = false; showDock() }
        for (i in 0 until childCount) (getChildAt(i) as? Sheet)?.bars(b)
    }

    private fun dockRoom() = (80 * d).toInt()

    /** The page last offered Write it here (once a page, the first time you type in it). */
    private var composerFor: String? = null

    /** Typing into a desktop page (a picture maker's prompt, small and under the keyboard): the pill offers more room. */
    private fun offerComposer() {
        val t = Tabs.now ?: return
        if (t.blank || t.web == null || !Web.desktop(context, t) || composerFor == t.url || host.top() !== this) return
        composerFor = t.url
        host.undo.show("More room to write?", "Write it here", forMs = 6000L) { ComposerSheet.open(this, t) }
    }

    /**
     * A page starts below the status bar; the new tab page reaches right up under it (and the camera), so its sky
     * runs to the top of the screen with no edge, its words still starting below the bar.
     */
    private fun fitTop(blank: Boolean) {
        newTab.inset(if (blank) top else 0, dockRoom() + bottom)
        edge()
    }

    private fun stageTop(v: Int) {
        (stage.layoutParams as LayoutParams).let { if (it.topMargin != v) { it.topMargin = v; stage.layoutParams = it } }
    }

    /**
     * Where the page starts. A tab with no page runs to the top of the screen. A page always starts below the status bar,
     * never under it (the person asked): the bar above it is the page's own colour, melting softly down into it
     * ([TopFade]), and it stays as the page is read down.
     */
    private fun edge() {
        val t = Tabs.now
        val blank = t == null || t.blank
        stageTop(if (blank) 0 else top)
        shownWeb?.translationY = 0f
        topFade.gap = top.toFloat()
        lightBars()
    }

    override fun dockHeight(): Int = if (dockShown) dock.height + (6 * d).toInt() else if (line.visibility == View.VISIBLE) lineRoom else 0

    /** Whether the page shown has the line (a page, with Settings › Pages › Melt the dock on). */
    private fun melts(): Boolean = Tabs.now?.blank == false && prefs.hideDock

    /**
     * Where the page ends: above the line's strip, so nothing is ever under the line (the dock covers a sliver
     * only while it's up); above the whole dock when it never melts; the new tab page runs under the dock.
     */
    fun fitStage() {
        val t = Tabs.now
        // This site › Room for its bar: this one site's page ends just above the line.
        val room = t != null && !t.blank && prefs.hideDock && Sites.of(context, Address.host(t.url)).room
        // Not slid down a status bar's height near its top, so its foot (and the site's bar) ends right above the line.
        if (roomNow != room) { roomNow = room; edge(); pageColor() }
        val reserve = when {
            t == null || t.blank -> 0
            room -> lineRoom + fadeRoom / 3
            // The page runs on under the line, which is a soft fade with the site's name, not a strip of its own.
            prefs.hideDock -> 0
            else -> (if (dock.height > 0) dock.height else (72 * d).toInt()) + (12 * d).toInt()
        }
        // A page that melts and the new tab page run on under the navigation bar too (the line's fade is over it).
        val foot = if (t == null || t.blank || prefs.hideDock && !room) 0 else bottom + reserve
        (stage.layoutParams as LayoutParams).let { if (it.bottomMargin != foot) { it.bottomMargin = foot; stage.layoutParams = it } }
        val show = melts()
        // Running on under the line, the page is told the line is there (its safe area), for sites with a bar at the foot.
        val safe = if (foot == 0 && show && t != null && !t.blank) bottom + lineRoom else 0
        if (KiteWeb.foot != safe) { KiteWeb.foot = safe; shownWeb?.requestApplyInsets() }
        line.visibility = if (show) View.VISIBLE else View.GONE
        line.inset = bottom
        (line.layoutParams as LayoutParams).let { if (it.height != fadeRoom + lineRoom + bottom) { it.height = fadeRoom + lineRoom + bottom; line.layoutParams = it } }
        if (!show && !dockShown) { dockShown = true; meltK = 0f; dockRun?.cancel(); applyMelt(0f); dock.visibility = View.VISIBLE }
    }

    // ---- The dock melting into the line while you read ----

    private fun canMelt(): Boolean {
        val t = Tabs.now ?: return false
        // Never while something's over the browser (the tabs page carrying its dock): it'd come back melted.
        return dockShown && melts() && t.progress >= 100 && !finding && !picking && full.visibility != View.VISIBLE && host.top() === this
    }

    /** A few seconds after the dock comes up (and nothing's touched it), it melts. */
    private fun meltSoon() {
        main.removeCallbacks(meltLater)
        if (melts()) main.postDelayed(meltLater, meltAfterMs)
    }

    private fun hideDock(speed: Float = 0f) {
        main.removeCallbacks(meltLater)
        val typing = rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        if (!dockShown || !(melts() || typing && Tabs.now?.blank == false)) return
        if (finding || picking) return
        dockShown = false
        moveDock(1f, speed)
    }

    private fun showDock() {
        meltSoon()
        if (dockShown) return
        dockShown = true
        dock.visibility = View.VISIBLE
        moveDock(0f)
    }

    /** The dock to [to] (1 melted), carrying on at [speed] (of the way, per second) from a finger let go. */
    private fun moveDock(to: Float, speed: Float = 0f) {
        dockRun?.cancel()
        dockSpring.snap(meltK, speed)
        dockSpring.to(to)
        // The pill floating over it glides with it.
        host.undo.follow()
        dockRun = Motion.run(dock, dockSpring, { k ->
            meltK = k; applyMelt(k)
            // Once it has faded away it takes no more touches, though the last of its melting is still settling.
            if (to >= 1f && !dockShown && k > 0.72f) dock.visibility = View.INVISIBLE
        }) {
            // Melted, it takes no touches: the page and the line are under it.
            if (to >= 1f && !dockShown) dock.visibility = View.INVISIBLE
        }
    }

    /** The dock at [k] of the way into the line: narrowing and sinking from its foot, its buttons fading first. */
    private fun applyMelt(k: Float) {
        dock.pivotX = dock.width / 2f
        dock.pivotY = dock.height.toFloat()
        dock.scaleX = 1f - 0.45f * k
        dock.scaleY = 1f - 0.55f * k
        dock.translationY = k * 10 * d
        // Handed to the tabs page, the dock is drawn by it (sinking away where it is as the page shrinks out of it), so it
        // isn't here too, nor in the picture of the page that shrinks; back at the start, it's the dock itself again.
        val here = if (handed) (if (liftK <= SHOWN) 1f else 0f) else (1f - liftK * 4f).coerceIn(0f, 1f)
        dock.alpha = (1f - k * 1.4f).coerceIn(0f, 1f) * here
        // The line comes in from nothing as the dock melts: under a dock that's up, nothing of it is drawn.
        line.lit = k.coerceIn(0f, 1f)
        // Once the page is shrinking into its card, the card carries the line (and its fade) at its foot, so it shrinks
        // and fades with the page rather than being covered by it; back at the start it's the line itself again.
        line.alpha = if (handed) (if (liftK <= SHOWN) 1f else 0f) else (1f - liftK * 1.6f).coerceIn(0f, 1f)
    }

    private fun scrolledBy(y: Int, dy: Int) {
        footSoon()
        readLine()
        // Once melted it stays so (scrolling back up included) until the line is tapped.
        if (y <= 0) { scrolled = 0; return }
        if ((dy > 0) != (scrolled > 0)) scrolled = 0
        scrolled += dy
        if (scrolled > 28 * d && y > 60 * d) hideDock()
    }

    /** The line's mark: how far down it's read (nothing while it loads). */
    @Suppress("DEPRECATION")
    private fun readLine() {
        val t = Tabs.now ?: return
        val w = shownWeb
        if (t.progress < 100 || w == null) { line.progress(-1f); return }
        // Until the page knows its height it reads as not started; a page that fits the screen is all read.
        val range = w.contentHeight * w.scale - w.height
        val k = if (w.contentHeight == 0) 0f else if (range <= 1f) 1f else (w.scrollY / range).coerceIn(0f, 1f)
        // The line shows it only if Settings › Pages says so; Carry on reading always keeps it.
        line.progress(if (prefs.readMark) k else -1f)
        if (w.contentHeight > 0 && !t.resume) t.read = if (range <= 1f) 0f else k
    }

    /**
     * The dock, which a flick down melts into the line. Sideways belongs to the address (tabs), so only a drag
     * that's mostly down is taken; the dock follows the finger, and let go it melts or comes back up.
     */
    private inner class DockBox : LinearLayout(context) {
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        private var x0 = 0f
        private var y0 = 0f
        private var dragging = false
        private var vt: android.view.VelocityTracker? = null

        init { orientation = VERTICAL }

        // With nothing to see for it, the swipe up is offered to TalkBack as an action of the dock's.
        override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(SHOW_TABS, "Show tabs"))
        }

        override fun performAccessibilityAction(action: Int, args: android.os.Bundle?): Boolean {
            if (action == SHOW_TABS) { openTabs(); return true }
            return super.performAccessibilityAction(action, args)
        }

        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> main.removeCallbacks(meltLater)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dockShown && !dragging && !riser.active) meltSoon()
            }
            return super.dispatchTouchEvent(e)
        }

        private fun start(e: MotionEvent) {
            x0 = e.rawX; y0 = e.rawY; dragging = false
            vt?.recycle()
            vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
        }

        private fun wantsDrag(e: MotionEvent): Boolean {
            val dy = e.rawY - y0
            return melts() && !finding && dy > slop && dy > abs(e.rawX - x0) * 1.2f
        }

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start(e); riser.down(e) }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    // The address held for its menu keeps the touch: taken for the tabs, the menu flashed and went.
                    if (pill.holding) return false
                    if (wantsDrag(e)) { dragging = true; dockRun?.cancel(); return true }
                    if (riser.wants(e)) { riser.begin(); return true }
                }
            }
            return false
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (riser.active) { riser.touch(e); return true }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { start(e); riser.down(e) }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    if (!dragging && riser.wants(e)) { riser.begin(); return true }
                    if (!dragging && wantsDrag(e)) { dragging = true; dockRun?.cancel() }
                    if (dragging) {
                        meltK = ((e.rawY - y0 - slop) / (height * 1.1f)).coerceIn(0f, 1f)
                        applyMelt(meltK)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                    dragging = false
                    val v = vt?.let { it.computeCurrentVelocity(1000); it.yVelocity } ?: 0f
                    if (e.actionMasked == MotionEvent.ACTION_UP && (meltK > 0.3f || v > 700 * d)) { Buzz.buzz(this, Buzz.Kind.SOFT); hideDock((v / (height * 1.1f)).coerceIn(0f, 6f)) }
                    else moveDock(0f, (v / (height * 1.1f)).coerceIn(-6f, 0f))
                }
            }
            return true
        }
    }

    /**
     * A swipe up from the dock (or the line) brings the tabs up under the finger: the tabs page is put over the
     * browser at once and drawn in as far as the finger has gone ([TabsScreen.reveal]), the dock lifting and
     * fading into it. Let go past a third, or flicked up, it lands; otherwise it sinks back and is gone.
     */
    private inner class Riser {
        private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        var active = false
            private set
        private var x0 = 0f
        private var y0 = 0f
        private var k = 0f
        private var vt: android.view.VelocityTracker? = null
        private var screen: TabsScreen? = null
        /** Let go before the tabs page was ready: whether it should land, and how fast it was going. */
        private var endedEarly: Pair<Boolean, Float>? = null
        /**
         * The finger moves on while the tabs page is made (a frame or two): it then glides up to the finger rather
         * than jumping there, and follows it exactly from then on.
         */
        private var shown = 0f
        private var catching = false
        private val clock = Motion.Clock()
        private val chase = object : Runnable {
            override fun run() {
                val s = screen ?: run { catching = false; return }
                if (!catching) return
                val dt = clock.dt()
                shown += (k - shown) * (1f - kotlin.math.exp(-26f * dt))
                if (abs(k - shown) < 0.004f) { shown = k; catching = false; clock.rest() }
                s.reveal(shown)
                if (catching) postOnAnimation(this)
            }
        }

        /** How far up the finger goes for the tabs to be all the way in. */
        private val reach get() = height * 0.42f

        fun down(e: MotionEvent) {
            x0 = e.rawX; y0 = e.rawY
            vt?.recycle()
            vt = android.view.VelocityTracker.obtain().also { it.addMovement(e) }
        }

        fun wants(e: MotionEvent): Boolean {
            if (active || host.top() !== this@BrowserScreen) return false
            if (finding || picking || full.visibility == View.VISIBLE) return false
            val up = y0 - e.rawY
            return up > slop && up > abs(e.rawX - x0) * 1.2f
        }

        fun begin() {
            active = true
            k = 0f
            screen = null
            endedEarly = null
            main.removeCallbacks(meltLater)
            dockRun?.cancel()
            // The picture of the page is taken first (a frame or so), then the tabs page goes on top.
            thumbNow {
                val s = TabsScreen(host, this@BrowserScreen)
                s.reveal(0f)
                host.push(s)
                screen = s
                val early = endedEarly
                if (early != null) { finish(early.first, early.second); return@thumbNow }
                shown = 0f
                catching = Motion.on && k > 0.01f
                if (catching) { clock.rest(); postOnAnimation(chase) } else s.reveal(k)
            }
        }

        fun touch(e: MotionEvent) {
            vt?.addMovement(e)
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    // Never past all the way in: what's already there is what stays there when let go.
                    k = ((y0 - e.rawY - slop) / reach).coerceIn(0f, 1f)
                    // Until the tabs page is on (a frame or so), the dock stays as it is; then the page carries it up.
                    if (!catching) screen?.reveal(k)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val vy = vt?.let { it.computeCurrentVelocity(1000); it.yVelocity } ?: 0f
                    vt?.recycle(); vt = null
                    val land = e.actionMasked == MotionEvent.ACTION_UP && vy < 500 * d && (k > 0.3f || vy < -700 * d)
                    val speed = -vy / reach
                    active = false
                    if (screen == null) endedEarly = land to speed else finish(land, speed)
                }
            }
        }

        private fun finish(land: Boolean, speed: Float) {
            val s = screen ?: return
            screen = null
            catching = false
            removeCallbacks(chase)
            if (land) {
                // Felt once, as the tabs page lands all the way in (never as the swipe starts or is let go).
                s.settle(1f, speed) { Buzz.buzz(this@BrowserScreen, Buzz.Kind.TICK) }
            } else {
                // Back down: the tabs page shrinks back into the dock at the finger's speed and is gone.
                s.leaveSpeed = speed
                if (host.top() === s) host.pop()
            }
        }

        /** Sliding the line sideways, for the next tab (as the address pill does), the pages following live. */
        private var sideways = false
        /** Where the finger was as the slide was taken (the pages start from there, not a slop's jump). */
        private var sideFrom = 0f

        /**
         * The line's own touches: a swipe up is taken from it (the tabs), a slide sideways goes to the next or the
         * previous tab; anything else is left for its tap and hold.
         */
        fun onLine(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { down(e); sideways = false; return false }
                MotionEvent.ACTION_MOVE -> {
                    if (active) { touch(e); return true }
                    val dx = e.rawX - x0
                    if (sideways) { vt?.addMovement(e); line.slide = dx; tabSlide.move(dx - sideFrom); return true }
                    vt?.addMovement(e)
                    if (wants(e)) {
                        v.cancelLongPress()
                        v.isPressed = false
                        begin()
                        return true
                    }
                    if (abs(dx) > slop && abs(dx) > abs(e.rawY - y0) * 1.2f) {
                        v.cancelLongPress()
                        v.isPressed = false
                        sideways = true
                        sideFrom = dx
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        line.slide = dx
                        tabSlide.move(0f)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (active) { touch(e); return true }
                    if (sideways) {
                        sideways = false
                        val dx = e.rawX - x0
                        vt?.addMovement(e)
                        vt?.let { it.computeCurrentVelocity(1000) }
                        val vx = vt?.xVelocity ?: 0f
                        vt?.recycle(); vt = null
                        // The pages followed the finger: let go, they say whether it went to the next tab.
                        val go = tabSlide.letGo(dx - sideFrom, vx, e.actionMasked != MotionEvent.ACTION_UP) != 0
                        // Let go, the words ease back to the middle (the next tab's name, when it went).
                        val from = if (go) -dx.coerceIn(-width * 0.3f, width * 0.3f) * 0.8f else dx
                        // The words carry on at the finger's speed, the way it went.
                        slideBack(from, vx)
                        return true
                    }
                }
            }
            return false
        }

        private val slideSpring = Motion.land(0f)
        private var slideRun: Motion.Runner? = null

        private fun slideBack(from: Float, speed: Float = 0f) {
            slideRun?.cancel()
            slideSpring.snap(from, speed.coerceIn(-4000 * d, 4000 * d))
            slideSpring.to(0f)
            line.slide = from
            slideRun = Motion.run(line, slideSpring, { v -> line.slide = v }) { line.slide = 0f }
        }
    }

    private val riser = Riser()

    /** How far the dock has gone into the tabs: its glass is the tabs page's now ([TabsScreen]'s morph), so it fades. */
    private var liftK = 0f

    /** The dock (or the line) on its way up into the tabs, [k] of the way: its buttons fade as the glass leaves it. */
    fun lift(k: Float) {
        setLift(k)
    }

    private fun step(x: Float): Float { val u = x.coerceIn(0f, 1f); return u * u * (3f - 2f * u) }

    private fun setLift(k: Float) {
        liftK = k.coerceIn(0f, 1f)
        // The black bar over the page eases away as the tabs come in over it (moving with the card, it's the card's
        // to draw: [cardHasBar]).
        topFade.alpha = if (stage.top > 0) 1f - step(liftK / 0.35f) else 1f
        applyMelt(meltK)
    }


    /** The dock is the tabs page's to draw (its [TabsScreen.Morph] carries it up into the middle card). */
    var handed = false
        set(v) {
            if (field == v) return
            field = v; applyMelt(meltK)
            // Back from the tabs: a thumb's light held while they rose fades now.
            if (!v) for (b in arrayOf<View>(backButton, pill, menuButton)) Press.light(b, 0f, 0f, false)
        }

    /** The dock (its glass and buttons), kept as a drawing for the tabs page while its own dock isn't laid out yet. */
    private var dockNode: android.graphics.RenderNode? = null

    /** Records the dock as it is now, at its own size; null while it's melted into the line. */
    fun dockPicture(): android.graphics.RenderNode? {
        if (!dockUp || dock.width == 0 || dock.height == 0) return null
        val n = dockNode ?: android.graphics.RenderNode("dock").also { dockNode = it }
        n.setPosition(0, 0, dock.width, dock.height)
        val c = n.beginRecording()
        dock.background?.let { it.setBounds(0, 0, dock.width, dock.height); it.draw(c) }
        for (i in 0 until dock.childCount) {
            val v = dock.getChildAt(i)
            if (v.visibility != View.VISIBLE) continue
            c.save()
            c.translate(v.left.toFloat(), v.top.toFloat())
            v.draw(c)
            c.restore()
        }
        n.endRecording()
        return n
    }

    private var footNode: android.graphics.RenderNode? = null

    /**
     * What sits at the foot of the page under the dock: the line (its fade alone under a dock that's up), drawn as it
     * is now in the browser's own place, for the card to carry at its foot as the page shrinks into it or grows out of
     * it. The dock itself isn't in it: the tabs page's dock morphs into it and out of it.
     */
    fun footPicture(): android.graphics.RenderNode? {
        if (width == 0 || height == 0) return null
        val n = footNode ?: android.graphics.RenderNode("foot").also { footNode = it }
        n.setPosition(0, 0, width, height)
        val c = n.beginRecording()
        // With room for its bar, the strip under the page in its colour goes with the page too: left behind, it dropped
        // out the moment the page began to shrink.
        if (roomNow && roomPaint.color != 0) c.drawRect(0f, stage.bottom + stage.translationY, width.toFloat(), height.toFloat(), roomPaint)
        // The fade at the foot of the page, under a dock that's up too, so it's there as the page lands (never popping in).
        if (dockShown && line.visibility == View.VISIBLE && line.width > 0) {
            c.save()
            c.translate(line.left.toFloat(), line.top.toFloat())
            line.drawWhole(c, lit = 0f)
            c.restore()
        }
        if (!dockShown && line.width > 0) {
            // As it will be once the page is back: a name it was changing (while hidden under the tabs) already changed.
            c.save()
            c.translate(line.left.toFloat(), line.top.toFloat())
            line.drawWhole(c)
            c.restore()
        }
        n.endRecording()
        return n
    }

    /** Where the dock's glass is (while melted, a pill round the line's name), for the tabs to grow out of and go back into. */
    fun dockRect(out: RectF) {
        if (dockShown && dock.visibility == View.VISIBLE) out.set(dock.left.toFloat(), dock.top.toFloat(), dock.right.toFloat(), dock.bottom.toFloat())
        else { line.namePill(out); out.offset(line.left.toFloat(), line.top.toFloat()) }
    }
    private val spotAt = IntArray(2)

    /** Where the dock's back, address and menu are on the screen (the window), for the tabs page's dock to start from. */
    fun dockButtons(back: RectF, pillOut: RectF, menu: RectF) {
        fun place(v: View, out: RectF) {
            v.getLocationInWindow(spotAt)
            out.set(spotAt[0].toFloat(), spotAt[1].toFloat(), spotAt[0] + v.width * v.scaleX, spotAt[1] + v.height * v.scaleY)
        }
        place(backButton, back); place(pill, pillOut); place(menuButton, menu)
    }

    /** How lit the dock's back is (dim with nowhere to go back to), for the tabs page's back to start as. */
    val backAlpha get() = backButton.alpha

    /** How lit the dock's back is on [t]: dim with nowhere to go back to. */
    fun backAlphaFor(t: Tab?) = if (t != null && (t.web?.canGoBack() == true || t.opener != 0L)) 1f else 0.45f

    /**
     * The light under a thumb on the dock's back, address or menu, held and handed to the tabs page's that stand in
     * for them; [out] gets how lit each was.
     */
    fun handLights(back: View, address: View, menu: View, out: FloatArray) {
        out[0] = Press.hand(backButton, back); out[1] = Press.hand(pill, address); out[2] = Press.hand(menuButton, menu)
    }

    /** The dock's glass colour (the page's own with Settings › Look › Page's colour), for the tabs page's dock to ease from and into. */
    fun dockFill(): Int = (dock.background as? Glass)?.fill ?: Retro.withAlpha(Retro.SHEET, 0.96f)

    /** Whether the dock is up (else the line). */
    val dockUp get() = dockShown && dock.visibility == View.VISIBLE

    /** A tab opened from the tabs page lands with the dock up (it melts again a few seconds later), whatever it was. */
    fun dockBack() {
        if (dockUp && meltK == 0f) return
        dockRun?.cancel()
        dockShown = true; meltK = 0f
        dock.visibility = View.VISIBLE
        applyMelt(0f)
    }

    /**
     * Whether [t]'s page is what's on the screen now, drawn and whole (not its picture over a page still being made):
     * then its card can be the page itself, live, from the sharp picture.
     */
    fun liveFor(t: Tab): Boolean =
        t === Tabs.now && !t.blank && shownWeb != null && shownWeb === t.web &&
            t.web?.let { it.isLaidOut && it.contentHeight > 0 } == true && cover.visibility != View.VISIBLE

    /** Where the page is, for a tab to grow into. */
    fun pageRect(out: RectF) = out.set(stage.left.toFloat(), stage.top.toFloat(), stage.right.toFloat(), stage.bottom.toFloat())

    /** The page with the black bar over it (up to the top of the screen): what a card shrinks from and grows into. */
    fun barredRect(out: RectF) = out.set(stage.left.toFloat(), 0f, stage.right.toFloat(), stage.bottom.toFloat())

    /** How tall the black bar over [t]'s page is (the status bar's height; none over the new tab page). */
    fun barFor(t: Tab): Float = topFor(t).toFloat()

    // ---- Under the tabs page ----
    // A page draws in one place a frame. While the tabs page's moving card is the page (shrinking into it, growing out
    // of it, live), it's drawn there alone; the tabs sit on their own light ([Ambient]), never a picture of the page.

    /** Whether a screen is still over this one (one on its way off lets touches through to here). */
    private fun covered(): Boolean {
        val p = parent as? android.view.ViewGroup ?: return false
        for (i in p.indexOfChild(this) + 1 until p.childCount) if (p.getChildAt(i) is Screen) return true
        return false
    }

    /** The tabs page is over the browser (set by it as it comes and goes). */
    var underTabs = false

    /** Whether the page itself is drawn in the moving card, and its picture in the frost. */
    private fun pictureBehind(): Boolean = underTabs && shownWeb != null && Tabs.now?.blank == false

    /** Set by the tabs page: whether its moving card is drawing the page itself right now (then it isn't drawn here). */
    var cardHasPage: (() -> Boolean)? = null

    /** Set by the tabs page: whether its moving card carries the black bar over its top (then it isn't drawn here). */
    var cardHasBar: (() -> Boolean)? = null


    override fun drawChild(c: android.graphics.Canvas, child: View, time: Long): Boolean {
        // A page draws in one place a frame: while the tabs' moving card is it, it's left out here.
        if (child === stage && pictureBehind() && cardHasPage?.invoke() == true) return false
        // The bar goes with the card, shrinking with it: never left behind at the top of the screen.
        if (child === topFade && underTabs && cardHasBar?.invoke() == true) return false
        val drew = super.drawChild(c, child, time)
        if (child === stage && roomNow && roomPaint.color != 0) {
            c.drawRect(stage.left.toFloat(), stage.bottom + stage.translationY, stage.right.toFloat(), height.toFloat(), roomPaint)
        }
        return drew
    }

    private var liveNode: android.graphics.RenderNode? = null
    private var liveAt = -1L

    /**
     * The page itself, live, as it shows (the stage alone, where it sits on the screen): what the tabs page's moving card
     * draws. Recorded once a frame; null when the page isn't what's shown.
     */
    fun livePicture(): android.graphics.RenderNode? {
        if (!pictureBehind() || stage.width == 0 || width == 0) return null
        val n = liveNode ?: android.graphics.RenderNode("live-page").also { liveNode = it }
        val now = android.view.animation.AnimationUtils.currentAnimationTimeMillis()
        if (now != liveAt || !n.hasDisplayList()) {
            liveAt = now
            n.setPosition(0, 0, width, height)
            val c = n.beginRecording()
            // What shows round the page here (the screen's own background, tinted by the wallpaper, above a page that
            // sits a status bar down) goes with it too: left out, that band turned black as the card left.
            c.save()
            c.clipRect(stage.left + stage.translationX, stage.top + stage.translationY, stage.right + stage.translationX, stage.bottom + stage.translationY)
            background?.draw(c)
            c.restore()
            c.save()
            c.translate(stage.left + stage.translationX, stage.top + stage.translationY)
            stage.draw(c)
            c.restore()
            n.endRecording()
        }
        return n
    }

    // ---- Tabs ----

    /** Shows [t]: its page (made the first time), or the new tab page. */
    /**
     * Shows [t]. With [later], a tab whose page isn't made yet shows as its picture and its page is made only once
     * asked ([wake]: a card has finished growing into it), so building it never costs a frame of the growing.
     */
    fun show(t: Tab?, animate: Boolean = true, from: Int = 0, later: Boolean = false) {
        t ?: return
        val now = System.currentTimeMillis()
        shownWeb?.let { w -> Tabs.all.firstOrNull { it.web === w && it !== t }?.seenAt = now }
        t.seenAt = now
        val old = shownWeb
        // A slide still going finishes at once: its leaving page is put away before this one starts.
        slideEnd?.invoke()
        ntpFade?.cancel(); ntpFade = null
        // What was showing (a page, or the new tab page), to slide out the way the finger went.
        val sliding = animate && from != 0 && Motion.on && stage.width > 0
        val leaving: View? = if (!sliding) null else old ?: newTab.takeIf { it.parent != null && it.visibility == View.VISIBLE }
        // Not sliding (animations off, or another way here): anything a finger moved aside is back in place.
        if (!sliding) { old?.translationX = 0f; newTab.translationX = 0f; cover.translationX = 0f; side.gone(); dragDir = 0; dragX = 0f }
        val fresh = !t.blank && t.web == null
        if (waiting !== t) waiting = null
        if (fresh && later) waiting = t
        // A page made afresh shows its picture from last time until it has drawn itself.
        if (fresh) cover.show(t) else if (cover.tab !== t) cover.gone()
        val web = if (t.blank || (fresh && later)) null else (t.web ?: makeWeb(t))
        if (old !== web) {
            // Only the page on screen draws ahead of where you are (smoother quick scrolling); the rest keep no extra.
            old?.let { o ->
                o.settings.offscreenPreRaster = false
                // A page kept running carries on out of sight.
                if (Tabs.all.none { it.web === o && it.keepRunning }) o.onPause()
                if (o !== leaving) stage.removeView(o)
            }
            if (web != null) {
                web.settings.offscreenPreRaster = true
                (web.parent as? android.view.ViewGroup)?.removeView(web)
                stage.addView(web, 0, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                web.onResume()
                Web.apply(web, t, prefs)
            }
            shownWeb = web
        }
        if (t.blank) {
            if (newTab.parent == null) stage.addView(newTab, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            newTab.visibility = View.VISIBLE
            newTab.alpha = 1f
            newTab.refresh()
            main.removeCallbacks(snapNewTabLater)
            main.postDelayed(snapNewTabLater, 900)
        } else if (newTab.parent != null && newTab !== leaving) {
            // Going somewhere from a new tab: its sky fades away over the page coming in (never just gone).
            if (animate && !sliding && Motion.on && isShown && newTab.visibility == View.VISIBLE && newTab.alpha > 0.02f) fadeNewTab()
            else { newTab.alpha = 1f; stage.removeView(newTab) }
        }
        fitTop(t.blank)
        val coming: View? = if (t.blank) newTab else web
        if (sliding && coming != null && coming !== leaving) slide(leaving, coming, from)
        else side.gone()
        slideStart = 1f; slideSpeed = 0f
        // A page slowed under the tabs before (left for another tab there): going again, at full speed.
        if (host.top() === this) { calmWant = 1f; sendCalm() }
        topFade.on = !t.blank
        lightBars()
        pageColor(t)
        fitStage()
        // Its colours along its top and foot, as it shows (a page not read since it was made in the background).
        if (!t.blank && !sliding) footSoon(300)
        sayTab()
        // Hidden, the dock stays hidden on another tab too (until the line is tapped); up, it melts in a while.
        if (dockShown) meltSoon()
        readLine()
        Tabs.save(context)
    }

    private var ntpFade: Motion.Runner? = null

    /** The new tab page fading out over the page it became, then put away (unless a new tab is showing again). */
    private fun fadeNewTab() {
        newTab.bringToFront()
        val s = Motion.leave(newTab.alpha)
        s.to(0f)
        ntpFade = Motion.run(stage, s, { k -> newTab.alpha = k.coerceIn(0f, 1f) }) {
            ntpFade = null
            if (Tabs.now?.blank != true) { stage.removeView(newTab); newTab.alpha = 1f }
        }
    }

    private var slideRun: Motion.Runner? = null
    /** Puts away what a slide between tabs left (the page that went), at its end or when another starts. */
    private var slideEnd: (() -> Unit)? = null

    /**
     * Going to the next tab from the address or the line: the page you were on slides out the way your finger went and
     * the next comes in behind it, side by side as one strip, both live (never a fade over a page).
     */
    private fun slide(leaving: View?, coming: View, from: Int) {
        val w = stage.width.toFloat()
        val gap = 12 * d
        // Let go part way through a finger's slide, it carries on from there at the finger's speed.
        val k0 = slideStart
        val s = Motion.land(k0)
        s.snap(k0, slideSpeed)
        s.to(0f)
        // The tab's picture that came in beside the page stays over its page as it lands (a page put back on the screen
        // can take a frame to draw, and it's already in view), then fades into it; its own cover does that for a page
        // being made, and the new tab page draws at once.
        val carry = k0 < 1f && side.visibility == View.VISIBLE && side.tab === Tabs.now && coming !== newTab && cover.visibility != View.VISIBLE
        if (!carry) side.gone()
        fun at(k: Float) {
            coming.translationX = from * (w + gap) * k
            cover.translationX = coming.translationX
            if (carry) side.translationX = coming.translationX
            leaving?.translationX = -from * (w + gap) * (1f - k)
        }
        at(k0)
        leaving?.bringToFront()
        coming.bringToFront()
        cover.bringToFront()
        if (carry) side.bringToFront()
        if (leaving === newTab) newTab.bringToFront()
        val end = {
            slideRun?.cancel(); slideRun = null
            slideEnd = null
            coming.translationX = 0f
            cover.translationX = 0f
            if (carry) { side.translationX = 0f; side.fade() }
            // Landed: the colours along its top and foot as it shows now.
            footSoon(60)
            leaving?.let { v ->
                v.translationX = 0f
                // Put away, unless it's the one showing again (a quick slide back).
                val still = v === shownWeb || (v === newTab && Tabs.now?.blank == true)
                if (!still) stage.removeView(v)
            }
            Unit
        }
        slideEnd = end
        slideRun = Motion.run(stage, s, { k -> at(k) }) { end() }
    }

    /** A tab shown as its picture, its page still to be made ([show] with later). */
    private var waiting: Tab? = null

    /** The page of the tab shown as its picture is made now (a frame after the card landed). */
    fun wake() {
        val t = waiting ?: return
        waiting = null
        if (t === Tabs.now && t.web == null) show(t, animate = false)
    }

    private fun makeWeb(t: Tab, loadNow: Boolean = true): WebView {
        val w = Web.make(context, t, this)
        w.pullable = prefs.pullReload
        w.onPull = { px -> if (w === shownWeb) pulling(px) }
        w.onLetGo = { px -> if (w === shownWeb) letGo(px, w) }
        if (hasNotes()) w.onQuote = { words -> quoteToNotes(t, words) }
        w.fadesTop = true
        w.setOnScrollChangeListener { _, _, y, _, oy -> if (w === shownWeb) scrolledBy(y, y - oy) }
        w.setOnLongClickListener { held(w) }
        t.web = w
        if (loadNow && t.url.isNotEmpty()) load(t, t.url)
        return w
    }

    /** The pill, back and the count say how the tab is now. */
    private fun sayTab() {
        val t = Tabs.now
        pill.set(t)
        if (t != null && !t.blank) line.set(Address.shown(t.url), t.url.startsWith("http:"))
        sayLoading(t)
        backButton.alpha = backAlphaFor(t)
    }

    /** Opens [url] in the tab showing (or [t]). */
    fun load(t: Tab, url: String) {
        if (t.blank && t.web == null) {
            // Its card was the new tab page: from here it's the page's.
            t.thumb = null
            t.url = url
            show(t)
            return
        }
        t.url = url
        t.progress = 5
        val w = t.web ?: return show(t)
        Web.apply(w, t, prefs, url)
        val demo = DemoPages.html(url)
        if (demo != null) w.loadDataWithBaseURL(url, demo, "text/html", "utf-8", url) else w.loadUrl(url)
        if (t === Tabs.now) sayTab()
    }

    fun go(url: String) { Tabs.now?.let { load(it, url) } }

    /** A link or search from another app: in the new tab you're on, or a new tab after it. */
    fun openOutside(url: String) {
        val t = Tabs.now
        if (t != null && t.blank) load(t, url) else newTab(url)
    }

    /** A site's icon on the home screen: its tab if one's open (else a new one), straight to the line, as an app. */
    /** Kite going to the background: the page rests, and what changed is kept. */
    fun paused() {
        if (Tabs.now?.keepRunning != true) shownWeb?.onPause()
        KeepRunning.away(context)
        Tabs.saveNow(context)
        prefs.keepBlocked()
        CookieManager.getInstance().flush()
    }

    /** Cookies and site data were cleared: what pages kept in memory goes too. */
    fun clearCaches() {
        for (t in Tabs.all) t.web?.clearCache(true)
        shownWeb?.reload()
    }

    fun resumed() {
        shownWeb?.onResume()
        KeepRunning.back(context)
    }

    /** A new tab, after the one showing; [url] empty for the new tab page. */
    fun newTab(url: String = "", opener: Long = 0L, select: Boolean = true, isPrivate: Boolean = Tabs.byId(opener)?.isPrivate == true,
               group: Group? = null): Tab {
        val t = Tabs.make(url)
        t.opener = opener
        t.isPrivate = isPrivate
        // A link opened from a tab in a group joins it; any other new tab goes after the group, never into its middle.
        t.group = group ?: Tabs.byId(opener)?.group?.takeIf { Tabs.byId(opener)?.isPrivate == isPrivate }
        val at = if (group != null) Tabs.all.indexOfLast { it.group === group }.let { if (it >= 0) it + 1 else afterGroup(t) } else afterGroup(t)
        Tabs.all.add(at, t)
        if (select) { Tabs.current = at; show(t, from = 1) } else { sayTab(); Tabs.save(context) }
        return t
    }

    /** Where a new tab [t] goes: after the one showing, or after the whole of its group if [t] isn't in it. */
    private fun afterGroup(t: Tab): Int {
        val at = (Tabs.current + 1).coerceAtMost(Tabs.all.size)
        val g = Tabs.now?.group ?: return at
        if (t.group === g) return at
        val last = Tabs.all.indexOfLast { it.group === g }
        return if (last >= 0) last + 1 else at
    }

    fun select(i: Int, from: Int = 0, later: Boolean = false, snap: Boolean = true) {
        if (i !in Tabs.all.indices) return
        // (A live slide took the page's picture as the finger took it: now it's moved aside.)
        if (snap) thumbNow()
        Tabs.current = i
        show(Tabs.all[i], from = from, later = later)
    }

    /**
     * Closes [t]; the pill brings it back (at the same place, with the same address). With [pill] false no pill
     * shows: the returned function puts it back (without going to it), for a screen with its own Undo.
     */
    fun close(t: Tab, quietly: Boolean = false, pill: Boolean = true): (() -> Unit)? {
        val i = Tabs.all.indexOf(t)
        if (i < 0) return null
        Tabs.all.removeAt(i)
        val wasCurrent = i == Tabs.current
        t.web?.let { if (it === shownWeb) { stage.removeView(it); shownWeb = null }; it.stopLoading(); it.onPause() }
        if (Tabs.all.isEmpty()) Tabs.all.add(Tabs.make())
        if (wasCurrent) {
            val opener = Tabs.indexOf(t.opener)
            Tabs.current = if (opener >= 0) opener else i.coerceAtMost(Tabs.all.size - 1)
            // Closed from the tabs page, the next tab's page is made once the browser is back on top, not as the
            // cards slide over.
            show(Tabs.now, from = -1, later = host.top() !== this)
        } else {
            if (i < Tabs.current) Tabs.current--
            sayTab()
            Tabs.save(context)
        }
        val keep = t.web
        if (t.isPrivate) privateGone()
        if (quietly) { keep?.destroy(); t.web = null; return null }
        val back: (Boolean) -> Unit = { go ->
            if (t !in Tabs.all) {
                val at = i.coerceAtMost(Tabs.all.size)
                // The new tab page left in its place goes again, if nothing was done with it.
                val only = Tabs.all.size == 1 && Tabs.all[0].blank && Tabs.all[0].web == null
                if (only) Tabs.all.clear()
                val now = Tabs.now
                Tabs.all.add(at.coerceAtMost(Tabs.all.size), t)
                if (go || only) { Tabs.current = Tabs.all.indexOf(t); show(t, from = 1); onTop() }
                else { Tabs.current = Tabs.all.indexOf(now).coerceAtLeast(0); sayTab(); Tabs.save(context) }
            }
        }
        if (pill) host.undo.show("${t.name} closed") { back(true) }
        main.postDelayed({ if (t !in Tabs.all) { t.web?.destroy(); t.web = null } }, UndoPill.HIDE_MS + 2000L)
        return { back(false) }
    }

    /** Every tab closed but a fresh one; the pill brings them all back. */
    fun closeAll() {
        thumbNow()
        val before = ArrayList(Tabs.all)
        val was = Tabs.current
        shownWeb?.let { stage.removeView(it); it.onPause() }
        shownWeb = null
        Tabs.all.clear()
        Tabs.all.add(Tabs.make())
        Tabs.current = 0
        show(Tabs.now)
        host.undo.show("${before.size} tabs closed") {
            Tabs.all.clear(); Tabs.all.addAll(before); Tabs.current = was
            show(Tabs.now)
            onTop()
        }
        main.postDelayed({ for (t in before) if (t !in Tabs.all) { t.web?.destroy(); t.web = null } }, UndoPill.HIDE_MS + 2000L)
        if (before.any { it.isPrivate }) privateGone()
    }

    /** The last private tab closed: once the pill can't bring it back, the sites only private tabs went to are forgotten. */
    private fun privateGone() {
        if (Tabs.all.any { it.isPrivate }) return
        main.postDelayed({
            if (Tabs.all.none { it.isPrivate }) Private.forgetAll(context) { n -> if (n > 0) host.note("Private tabs closed: $n site${if (n == 1) "" else "s"} forgotten") }
        }, UndoPill.HIDE_MS + 2500L)
    }

    // ---- The page's own motion slowing as the tabs come up over it ----

    /** What each page was last told to run at (1 as made): one slowed under the tabs is set going again once it's back. */
    private val calmed = java.util.WeakHashMap<WebView, Float>()
    private var calmWant = 1f
    private var calmAt = 0L
    private val calmLater = Runnable { sendCalm() }

    /**
     * The tabs [k] of the way in over the page (0 none, 1 all): its own motion (its animations, and videos playing
     * without sound) runs slower and slower as they come, and is still once they're nearly in, so it never stops all at
     * once as the card lands; it picks up again as the page comes back. Sound plays on (music, a talk), as does a tab
     * kept running. Nothing is read from the page ([Calm]).
     */
    fun calm(k: Float) {
        // Down to a crawl while the page still shows, never stopped there (a video stopped while it was drawn in the card
        // went black for a moment); stopped only once the card has become its picture, nearly all the way in.
        val u = (k / 0.8f).coerceIn(0f, 1f)
        calmWant = if (k >= 0.92f) 0f else maxOf(0.08f, 1f - u * u * (3f - 2f * u))
        sendCalm()
    }

    private fun sendCalm() {
        val w = shownWeb ?: return
        val r = if (Tabs.now?.keepRunning == true) 1f else calmWant
        val was = calmed[w] ?: 1f
        if (r == was || (r != 0f && r != 1f && abs(r - was) < 0.03f)) return
        val now = android.os.SystemClock.uptimeMillis()
        // Each is a message to the page: at most one every 50 ms, but always the last, and still or full at once.
        main.removeCallbacks(calmLater)
        if (r != 0f && r != 1f && now - calmAt < 50) { main.postDelayed(calmLater, 50 - (now - calmAt)); return }
        calmAt = now
        if (r >= 1f) calmed.remove(w) else calmed[w] = r
        w.evaluateJavascript(Calm.script(r), null)
    }

    // ---- Sliding to the next tab, live ----


    /**
     * The pages follow a finger sliding the address or the line sideways: the page you're on goes with it and the next
     * tab (or the one before) comes in beside it, as its picture; let go past a quarter of the way, or flicked, it carries
     * on at the finger's speed into that tab (its page taking over from its picture), else both ease back.
     */
    val tabSlide = object : TabSlider {
        override fun move(dx: Float) {
            if (host.top() !== this@BrowserScreen || stage.width == 0) return
            if (!dragging) startDrag()
            val n = Tabs.all.size
            val w = stage.width + 12 * d
            // With one tab, it gives a little and comes back: there's nowhere to go.
            val x = (if (n < 2) dx * 0.2f else dragBase + dx).coerceIn(-w, w)
            val dir = if (n < 2) 0 else if (x < 0f) 1 else if (x > 0f) -1 else dragDir
            if (dir != dragDir || (dir != 0 && side.tab == null)) {
                dragDir = dir
                if (dir == 0) side.gone() else Tabs.all[(Tabs.current + dir + n) % n].let { nb ->
                    side.show(nb, (topFor(nb) - (stage.layoutParams as LayoutParams).topMargin).toFloat())
                    // A tab not seen since a restart: its kept picture, read in the background (its page in print until then).
                    if (nb.thumb == null && nb.shot == null) Shots.load(context, listOf(nb)) { side.invalidate() }
                }
            }
            dragX = x
            placeDrag(x)
        }

        override fun letGo(dx: Float, vx: Float, cancelled: Boolean): Int {
            if (!dragging) return 0
            dragging = false
            val n = Tabs.all.size
            val x = dragX
            val w = stage.width + 12 * d
            val quick = abs(vx) > 700 * d
            val flung = quick && abs(x) > 12 * d && (vx < 0f) == (x < 0f)
            // Past a quarter of the way it goes, unless flicked back the other way.
            val far = abs(x) > stage.width * 0.25f && !(quick && (vx < 0f) != (x < 0f))
            if (!cancelled && n >= 2 && dragDir != 0 && (far || flung) && host.top() === this@BrowserScreen) {
                val dir = dragDir
                Buzz.buzz(this@BrowserScreen, Buzz.Kind.TICK)
                // The slide carries on from here, at the finger's speed (in parts of the way a second).
                slideStart = (1f + dir * x / w).coerceIn(0f, 1f)
                slideSpeed = dir * vx / w
                dragDir = 0; dragX = 0f
                select((Tabs.current + dir + n) % n, from = dir, snap = false)
                return dir
            }
            if (n < 2 && !cancelled && abs(dx) > 56 * d) Buzz.buzz(this@BrowserScreen, Buzz.Kind.REJECT)
            easeBack(vx)
            return 0
        }
    }

    init { pill.slider = tabSlide }

    /** Where a tab's page starts in the stage's place: under the status bar, or a bar's height down. */
    private fun topFor(t: Tab): Int = if (t.blank) 0 else top

    private fun startDrag() {
        dragging = true
        // Caught while a slide lands or the pages ease back: carried on from where the page is, never a jump.
        val now = dragShown()?.translationX ?: 0f
        val base = if (dragBack != null) dragX else if (slideRun != null) now else 0f
        dragBack?.cancel(); dragBack = null
        slideEnd?.invoke()
        dragBase = base
        if (side.visibility != View.VISIBLE) side.gone()
        // The page as it is now, for its picture beside the next one if the finger comes back to it.
        if (base == 0f) thumbNow()
        placeDrag(base)
    }

    /** What shows of the tab you're on: its page, or the new tab page. */
    private fun dragShown(): View? = shownWeb ?: newTab.takeIf { it.parent != null && Tabs.now?.blank == true }

    private fun placeDrag(x: Float) {
        dragShown()?.translationX = x
        cover.translationX = x
        side.translationX = x + dragDir * (stage.width + 12 * d)
    }

    /** Let go short: the page eases back into place at the finger's speed and the tab beside it goes back out. */
    private fun easeBack(vx: Float) {
        val w = stage.width + 12 * d
        if (!Motion.on || w <= 0f) { endDrag(); return }
        val s = Motion.land(dragX / w)
        s.snap(dragX / w, vx / w)
        s.to(0f)
        var run: Motion.Runner? = null
        run = Motion.run(stage, s, { u -> dragX = u * w; placeDrag(dragX) }) { if (dragBack === run) { dragBack = null; endDrag() } }
        dragBack = run
    }

    private fun endDrag() {
        dragX = 0f
        dragDir = 0
        placeDrag(0f)
        side.gone()
    }

    private fun step(dir: Int) {
        val n = Tabs.all.size
        if (n < 2) { Buzz.buzz(this, Buzz.Kind.REJECT); return }
        Buzz.buzz(this, Buzz.Kind.TICK)
        select((Tabs.current + dir + n) % n, from = dir)
    }

    /** A small picture of the tab showing, for the tabs screen (in memory only). */
    fun thumbNow(done: () -> Unit = {}) {
        val t = Tabs.now ?: return done()
        // Only while nothing's over the page: the picture is taken from the screen as it is.
        if (host.top() !== this) { done(); return }
        if (t.blank) { snapNewTab(t, done); return }
        val w = shownWeb
        // Not while a finger has it moved aside (the picture would be of the page half off the screen).
        if (w == null || !w.isLaidOut || w.width == 0 || w.translationX != 0f) { done(); return }
        val at = IntArray(2)
        w.getLocationInWindow(at)
        // The page's top as it shows (a card shows no more; a loaded tab grows as the page itself), sharp enough for a
        // big card. Taller, the emulator the screenshots are taken on stopped answering.
        val stageAt = IntArray(2)
        stage.getLocationInWindow(stageAt)
        // From the top of the page's place, not the page's own top: near its top a page sits a status bar lower, and a
        // picture from its own top, drawn where the page's place starts (its cover, its card growing), put it that much
        // too high, so the page seemed to drop as it took over.
        val from = maxOf(stageAt[1], 0)
        // The whole page as it shows, so a tab not loaded since grows into all of it, not a top cut off half way (the
        // screenshots' emulator stopped answering for pictures that tall: there, the top alone).
        val tall = if (DemoPages.on) from + (w.width * 1.5f).toInt() else Int.MAX_VALUE
        val bottomEdge = minOf(at[1] + w.height, stageAt[1] + stage.height, height, tall)
        val src = Rect(at[0], from, at[0] + w.width, bottomEdge)
        if (src.height() < 8) { done(); return }
        val bmp = Bitmap.createBitmap((src.width() / Shots.SCALE).toInt().coerceAtLeast(1), (src.height() / Shots.SCALE).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(host.window, src, bmp, { ok ->
                if (ok == PixelCopy.SUCCESS) {
                    // Kept as the phone keeps pictures read back (a page has no see-through parts): half the memory.
                    val kept = bmp.copy(Bitmap.Config.RGB_565, false) ?: bmp
                    if (kept !== bmp) bmp.recycle()
                    t.thumb = kept
                    // The picture reaches the page's foot (not the screenshots' top alone): its colour there, for the room under it.
                    // Its colour along the foot is read from the screen just above the line's fade (that's over the picture's foot).
                    if (t === Tabs.now && roomNow) footSoon(0)
                    
                    Shots.keep(context, t, kept)
                }
                done()
            }, main)
        } catch (e: Exception) { done() }
    }

    /**
     * The new tab page as it shows, down to the dock (its sky, greeting and favorites): the picture on its card, and on
     * every new tab's card until it's shown itself. Never kept on the phone.
     */
    private fun snapNewTab(t: Tab, done: () -> Unit) {
        val v = newTab
        if (v.parent == null || v.visibility != View.VISIBLE || !v.isLaidOut || v.width == 0 || v.translationX != 0f) { done(); return }
        val at = IntArray(2)
        v.getLocationInWindow(at)
        val top = maxOf(at[1], 0)
        val src = Rect(at[0], top, at[0] + v.width, minOf(at[1] + v.height - v.covered, height))
        if (src.height() < 8) { done(); return }
        val bmp = Bitmap.createBitmap((src.width() / Shots.SCALE).toInt().coerceAtLeast(1), (src.height() / Shots.SCALE).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(host.window, src, bmp, { ok ->
                if (ok == PixelCopy.SUCCESS && t.blank) {
                    t.thumb = bmp
                    if (t.isPrivate) Shots.newTabPrivate = bmp else Shots.newTab = bmp
                }
                done()
            }, main)
        } catch (e: Exception) { done() }
    }

    /** The tabs, coming up out of the dock by themselves (not following a finger). */
    private fun openTabs() {
        thumbNow {
            val s = TabsScreen(host, this)
            host.push(s)
            s.settle(1f)
        }
    }

    fun openAddress(text: String? = null) = host.push(AddressScreen(host, this, text))

    // ---- Back, reload ----

    private fun goBack() {
        if (!onBack()) Buzz.buzz(this, Buzz.Kind.REJECT)
    }

    override fun onBack(): Boolean {
        if (full.visibility == View.VISIBLE) { fullScreenEnds(); return true }
        if (finding) { endFind(); return true }
        if (picking) { endPick(); return true }
        val t = Tabs.now ?: return false
        val w = t.web
        if (!t.blank && w != null && w.canGoBack()) { w.goBack(); return true }
        if (t.opener != 0L && Tabs.indexOf(t.opener) >= 0) { close(t, quietly = true); return true }
        return false
    }

    private fun reloadOrStop() {
        val t = Tabs.now ?: return
        val w = t.web ?: return openAddress()
        if (t.progress < 100) { w.stopLoading(); t.progress = 100; sayTab() } else w.reload()
    }

    override fun onShown() {
        onTop()
    }

    /** Back on top (a screen over it closed): the tab as it is now. */
    fun onTop() {
        wake()
        // Whatever slowed it (the tabs over it), the page runs as made again.
        calmWant = 1f; sendCalm()
        val t = Tabs.now ?: return
        if (t.blank) newTab.refresh()
        t.web?.let { Web.apply(it, t, prefs) }
        fitStage()
        sayTab()
        // Back from the tabs, the dock is as it was: the tabs page hands it back as it shrinks into it.
        if (dockShown) meltSoon()
    }

    // ---- What a page tells us ----

    override fun progressed(t: Tab) {
        if (t !== Tabs.now) return
        pill.set(t); sayLoading(t); readLine()
        // The tabs page's address follows the page loading under it too (and stops once it's in).
        (host.top() as? TabsScreen)?.loading(t)
    }

    /** The line's light while the page loads. */
    private fun sayLoading(t: Tab?) {
        line.loading(if (t != null && !t.blank && t.progress < 100) (t.progress / 100f).coerceAtLeast(0.08f) else -1f)
    }
    override fun started(t: Tab) {
        t.web?.let { Web.apply(it, t, prefs) }
        if (picking && t === Tabs.now) endPick()
        if (t !== Tabs.now) return
        sayTab()
        fitStage()
        // Going to a page always brings the dock up (melted or not); it melts again as usual, or is flicked down.
        if (host.top() === this) showDock()
    }
    override fun painted(t: Tab) {
        if (t === Tabs.now) { pullDone(); footSoon(200) }
        // Its picture goes once the page has drawn (a page going back down to where it was read, once it's there).
        if (cover.tab === t && !t.resume) cover.fade()
    }

    override fun finished(t: Tab) {
        if (t === Tabs.now) { pullDone(); (host.top() as? TabsScreen)?.loading(t); footSoon(1200) }
        tidy(t)
        // Back after a restart: down to where it was read to, once, under its picture; the picture fades only once the
        // page is there (and slid up under the bar as it'll be), so it never jumps in view.
        if (t.resume) {
            t.resume = false
            val k = t.read
            val w = t.web
            if (k > 0.02f && w != null) {
                w.evaluateJavascript("(function(){var h=document.documentElement.scrollHeight-innerHeight;if(h>0)scrollTo(0,h*$k);})()") {
                    if (w === shownWeb) edge()
                    w.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                        override fun onComplete(requestId: Long) { if (cover.tab === t) cover.fade() }
                    })
                }
            } else if (cover.tab === t) cover.fade()
        } else if (cover.tab === t) cover.fade()
        if (t !== Tabs.now) { Tabs.save(context); return }
        sayTab()
        readLine()
        // A picture of it for its card, once it has settled (and while it's what's on screen).
        main.removeCallbacks(snapLater)
        main.postDelayed(snapLater, 900)
        if (dockShown) meltSoon()
        Tabs.save(context)
        // The page's own colour (its theme-color) under the status bar.
        t.web?.evaluateJavascript("(function(){var m=document.querySelector('meta[name=\"theme-color\"]');return m?m.content:'';})()") { v ->
            val read = try { Color.parseColor(v.trim('"').trim()) } catch (e: Exception) { 0 }
            // A light colour over a page drawn dark (Settings › Pages › Dark pages) would be a pale band: none then.
            val c = if (read != 0 && prefs.darkPages && Color.luminance(read) > 0.5f) 0 else read
            t.tint = c
            if (t === Tabs.now) pageColor(t)
        }
    }
    override fun titled(t: Tab) { if (t === Tabs.now) sayTab() }
    override fun iconed(t: Tab) {}
    override fun blockedMore(t: Tab) {
        prefs.blockedOne()
    }

    /** With Settings › Look › Page's colour: the dock's glass and the line's fade in the page's own colour. */
    fun pageColor(t: Tab? = Tabs.now) {
        val tone = if (prefs.pageColor && t != null && !t.blank) Retro.pageTone(t.tint) else 0
        (dock.background as? Glass)?.fill = Retro.withAlpha(if (tone != 0) tone else Retro.SHEET, 0.96f)
        // Under a page that ends above the line (Room for its bar), the line fades in the colour along the page's foot,
        // over the room filled with it: no edge between the page and the line.
        val foot = if (roomNow && t != null && !t.blank) (if (t.footTone != 0) t.footTone else t.tint) else 0
        val room = if (foot != 0) foot or (0xff shl 24) else Retro.BG
        roomTone(room)
        line.tone = if (roomNow) room else tone
        invalidate()
    }

    /** The room under the page to [c], easing over from what it was (at once when it isn't showing). */
    private fun roomTone(c: Int) {
        if (c == roomTo && roomPaint.color != 0) return
        roomRun?.cancel(); roomRun = null
        roomTo = c
        if (!Motion.on || !isShown || !roomNow || roomPaint.color == 0) { roomPaint.color = c; invalidate(); return }
        roomFrom = roomPaint.color
        roomK.snap(0f); roomK.to(1f)
        var run: Motion.Runner? = null
        run = Motion.run(this, roomK, { k -> roomPaint.color = Retro.blend(roomFrom, roomTo, k.coerceIn(0f, 1f)); invalidate() }) {
            if (roomRun === run) roomRun = null
        }
        roomRun = run
    }

    /** Read the page's foot again in a moment (after a scroll, a touch, the page drawing on): the room follows it. */
    private fun footSoon(ms: Long = 300) {
        if (!roomNow) return
        main.removeCallbacks(footLater)
        main.postDelayed(footLater, ms)
    }

    /**
     * The colour along the page's own foot as it shows now, at its two edges (a bar of the site's sits mid-way, and the
     * dock never reaches the edges): read once from a picture as the page loaded, a page that changed after kept a band
     * of the wrong colour under it until it was opened again.
     */
    private fun readFoot() {
        val t = Tabs.now ?: return
        val w = shownWeb ?: return
        if (!roomNow || t.blank || t.web !== w || footReading || host.top() !== this || !w.isLaidOut || w.width == 0 || w.translationX != 0f) return
        val at = IntArray(2)
        w.getLocationInWindow(at)
        val sa = IntArray(2)
        stage.getLocationInWindow(sa)
        var b = minOf(at[1] + w.height, sa[1] + stage.height)
        // Just above the line's fade, which reaches up over the page's foot in this very colour: read through it, the
        // colour only ever found itself again, and a wrong one stayed.
        if (line.visibility == View.VISIBLE && line.height > 0) {
            val la = IntArray(2)
            line.getLocationInWindow(la)
            b = minOf(b, la[1])
        }
        if (b < 2) return
        footReading = true
        try {
            PixelCopy.request(host.window, Rect(at[0], b - 2, at[0] + w.width, b), footRow, { ok ->
                footReading = false
                if (ok == PixelCopy.SUCCESS && t === Tabs.now && roomNow) {
                    var r = 0; var g = 0; var bl = 0
                    for (x in intArrayOf(0, 1, 62, 63)) { val p = footRow.getPixel(x, 0); r += Color.red(p); g += Color.green(p); bl += Color.blue(p) }
                    val c = Color.rgb(r / 4, g / 4, bl / 4)
                    if (c != t.footTone) { t.footTone = c; pageColor(t) }
                }
            }, main)
        } catch (e: Exception) { footReading = false }
    }

    private var barsLight: Boolean? = null

    /** Light icons on the status bar: it's black over a page, and the new tab page's sky is dark. */
    private fun lightBars() {
        if (barsLight == false) return
        barsLight = false
        host.window.insetsController?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
    }

    override fun opensTab(from: Tab, msg: Message): Boolean {
        val t = Tabs.make()
        t.opener = from.id
        t.isPrivate = from.isPrivate
        t.url = "about:blank"
        t.group = from.group
        // A window a page opens must not have been anywhere yet: the page sends it where it goes.
        val w = makeWeb(t, loadNow = false)
        val at = (Tabs.indexOf(from.id) + 1).coerceIn(0, Tabs.all.size)
        Tabs.all.add(at, t)
        Tabs.current = at
        show(t, from = 1)
        (msg.obj as? WebView.WebViewTransport)?.webView = w
        msg.sendToTarget()
        return true
    }

    override fun closes(t: Tab) { close(t, quietly = true) }

    override fun handOut(t: Tab, i: Intent): Boolean = try {
        host.startActivity(i)
        true
    } catch (e: Exception) {
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme?.startsWith("http") != true) host.note("No app here opens that link")
        false
    }

    override fun pickFiles(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        val i = try { params.createIntent() } catch (e: Exception) { null }
        if (i == null) { cb.onReceiveValue(null); return true }
        host.launchForData(i) { data ->
            cb.onReceiveValue(if (data == null) null else WebChromeClient.FileChooserParams.parseResult(android.app.Activity.RESULT_OK, data))
        }
        return true
    }

    override fun fullScreen(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (full.visibility == View.VISIBLE) { cb.onCustomViewHidden(); return }
        fullCb = cb
        full.addView(v, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        full.visibility = View.VISIBLE
        host.window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun fullScreenEnds() {
        if (full.visibility != View.VISIBLE) return
        full.removeAllViews()
        full.visibility = View.GONE
        host.window.insetsController?.show(WindowInsets.Type.systemBars())
        fullCb?.onCustomViewHidden()
        fullCb = null
    }

    /** A page asks for something (where you are, the camera): the pill asks you, and Android after if it must. */
    override fun asks(t: Tab, what: String, allow: () -> Unit, deny: () -> Unit) {
        var answered = false
        val pageHost = Address.host(t.url)
        val site = pageHost.ifEmpty { "This page" }
        val perms = Asking.perms(what)
        val keys = Asking.keys(what)
        // Allowed here before (and still by Android): it may, without the pill asking. Never in a private tab.
        val remembered = Sites.of(context, pageHost)
        if (!t.isPrivate && pageHost.isNotEmpty() && remembered.allowed.containsAll(keys) &&
            perms.all { context.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) { allow(); return }
        host.undo.show("$site wants $what", "Allow", Retro.TEAL, forMs = 12_000L) {
            answered = true
            askAll(perms) { ok ->
                if (ok) {
                    allow()
                    if (!t.isPrivate && pageHost.isNotEmpty()) {
                        val s = Sites.of(context, pageHost)
                        s.allowed.addAll(keys)
                        Sites.keep(context, pageHost, s)
                    }
                } else { deny(); host.note("Android didn't allow it, so the page can't have it") }
            }
        }
        main.postDelayed({ if (!answered) { answered = true; deny() } }, 12_500L)
    }

    private fun askAll(perms: List<String>, done: (Boolean) -> Unit) {
        if (perms.isEmpty()) { done(true); return }
        host.ask(perms[0]) { ok -> if (!ok) done(false) else askAll(perms.drop(1), done) }
    }

    override fun download(t: Tab, url: String, agent: String, disposition: String?, mime: String?) {
        if (PageFiles.handles(url)) {
            // Made inside the page (a picture or video it built): Kite saves it itself.
            val w = t.web ?: run { host.note("That download couldn't start"); return }
            host.note("Saving it to Downloads")
            PageFiles.save(context, w, url, disposition, mime) { name, why ->
                if (name == null) host.note(why ?: "That download couldn't be saved")
                else host.undo.show("Saved ${PageFiles.short(name)} to Downloads", "Show", forMs = 6000L) { downloads() }
            }
            return
        }
        if (!url.startsWith("http")) { host.note("Kite can't save that kind of download yet"); return }
        val name = PageFiles.fetch(context, url, agent, disposition, mime, t.url)
        if (name != null) host.undo.show("Saving ${PageFiles.short(name)} to Downloads", "Show", forMs = 6000L) { downloads() }
        else host.note("That download couldn't start")
        // A page that was only the download (a new tab for it) goes again.
        if (t.web?.canGoBack() == false && t.opener != 0L && t.progress >= 100 && t.title.isEmpty()) close(t, quietly = true)
    }

    /** Downloads: in Crate, Kite's sibling, when it's on the phone; else Android's own list. */
    fun downloads() {
        val crate = Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).setPackage("com.theprobyte.files").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (crate.resolveActivity(context.packageManager) != null) try { host.startActivity(crate); return } catch (e: Exception) { }
        host.launchOutside(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- Holding a link or a picture ----

    private fun held(w: WebView): Boolean {
        val r = w.hitTestResult
        val extra = r.extra
        val link: String?
        val image: String?
        when (r.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE -> { link = extra; image = null }
            WebView.HitTestResult.IMAGE_TYPE -> { link = null; image = extra }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                image = extra
                val m = main.obtainMessage()
                w.requestFocusNodeHref(m)
                link = m.data?.getString("url")?.takeIf { it.isNotEmpty() }
            }
            else -> return false
        }
        if (link == null && image == null) return false
        // A picture Kite can take: from the web, or made by the page (a lazy one's placeholder too: the page says
        // which picture it really shows, below).
        val pic = image?.takeIf { it.startsWith("http") || it.startsWith("blob:") || it.startsWith("data:image") }
        if (link == null && pic == null) return false
        Buzz.buzz(w, Buzz.Kind.LONG)
        spot.translationX = touchX
        spot.translationY = touchY
        val rows = ArrayList<MenuPop.Row>()
        val t = Tabs.now ?: return true
        if (link != null && link.startsWith("http")) {
            rows.add(MenuPop.Row("Peek", Glyphs.G.EYE) { peek(link, t) })
            rows.add(MenuPop.Row("Open in a new tab", Glyphs.G.PLUS) { newTab(link, opener = t.id) })
            rows.add(MenuPop.Row("Open in the background", Glyphs.G.TABS) { newTab(link, opener = t.id, select = false); host.note("Opened behind this one") })
            rows.add(MenuPop.Row("Copy link", Glyphs.G.COPY) { copy(link, "Link copied") })
            rows.add(MenuPop.Row("Share link", Glyphs.G.SHARE) { share(link, null) })
        }
        if (pic != null) {
            val hp = HeldPicture(pic)
            // Which picture is really under the finger (its sharp one, or the real one behind a placeholder).
            w.getLocationInWindow(heldAt); getLocationInWindow(heldMe)
            val x = touchX - (heldAt[0] - heldMe[0]); val y = touchY - (heldAt[1] - heldMe[1])
            w.evaluateJavascript(Picture.under(x, y)) { raw -> hp.answer(try { org.json.JSONTokener(raw).nextValue() as? String } catch (_: Exception) { null }) }
            rows.add(MenuPop.Row("Save picture", Glyphs.G.DOWNLOAD, gap = link != null) { savePicture(t, w, hp) })
            rows.add(MenuPop.Row("Copy picture", Glyphs.G.COPY) {
                takePicture(t, w, hp) { got -> Picture.copy(context, got) { ok -> host.note(if (ok) "Picture copied" else "That picture couldn't be copied") } }
            })
            rows.add(MenuPop.Row("Share picture", Glyphs.G.SHARE) {
                takePicture(t, w, hp) { got -> Picture.share(context, got) { i -> if (i != null) host.launchOutside(i) else host.note("That picture couldn't be shared") } }
            })
            if (pic.startsWith("http")) {
                rows.add(MenuPop.Row("Open picture", Glyphs.G.IMAGE) { hp.then { u -> newTab(if (u.startsWith("http")) u else pic, opener = t.id) } })
                rows.add(MenuPop.Row("Copy picture's link", Glyphs.G.COPY) { hp.then { u -> copy(if (u.startsWith("http")) u else pic, "Link copied") } })
            }
        }
        if (rows.isEmpty()) return false
        val shown = link ?: pic?.takeIf { it.startsWith("http") }
        val head = Facts.view(context, Address.host(shown).ifEmpty { "This page" }, shown?.take(90), emptyList(), Retro.DIM)
        MenuPop(context, spot, rows, { host.note(it) }, header = head).open(this)
        return true
    }

    private val heldAt = IntArray(2)
    private val heldMe = IntArray(2)

    /**
     * A held picture: the address the hold found ([hit]) and, once the page answers, the one it really shows there
     * ([Picture.under]). What you pick waits for that answer (never long), then uses the better one.
     */
    private inner class HeldPicture(val hit: String) {
        private var best: String? = null
        private var answered = false
        private val waiting = ArrayList<(String) -> Unit>()

        fun answer(u: String?) {
            if (answered) return
            answered = true
            // The page's own answer, unless it's only a placeholder where the hold found a real one.
            best = u?.takeIf { it.startsWith("http") || it.startsWith("blob:") || (it.startsWith("data:image") && !hit.startsWith("http")) }
            val w = ArrayList(waiting); waiting.clear()
            for (f in w) f(best ?: hit)
        }

        fun then(f: (String) -> Unit) {
            if (answered) { f(best ?: hit); return }
            waiting.add(f)
            main.postDelayed({ answer(null) }, 700)
        }
    }

    /** The held picture, fetched and checked (`Picture.get`); said on the pill when it can't be had. */
    private fun takePicture(t: Tab, w: WebView, hp: HeldPicture, tooBig: ((String) -> Unit)? = null, then: (Picture.Got) -> Unit) {
        hp.then { u ->
            // Only said when it's slow (a big picture, a slow site), so a quick one just happens.
            val slow = Runnable { host.note("Getting the picture") }
            main.postDelayed(slow, 700)
            Picture.get(context, w, u, t.url, t.title, w.settings.userAgentString) { got, why ->
                main.removeCallbacks(slow)
                when {
                    got != null -> then(got)
                    why == Picture.TOO_BIG && tooBig != null && u.startsWith("http") -> tooBig(u)
                    else -> host.note(why ?: Picture.REFUSED)
                }
            }
        }
    }

    private fun savePicture(t: Tab, w: WebView, hp: HeldPicture) {
        // One too big to hold in memory goes to Android's downloader, as any big file does.
        takePicture(t, w, hp, tooBig = { u -> download(t, u, w.settings.userAgentString, null, null) }) { got ->
            Picture.save(context, got) { name ->
                if (name != null) host.undo.show("Saved ${PageFiles.short(name)} to Downloads", "Show", forMs = 6000L) { downloads() }
                else host.note(Picture.NO_ROOM)
            }
        }
    }

    fun copy(text: String, said: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Link", text))
        host.note(said)
    }

    fun share(url: String, title: String?) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        if (!title.isNullOrEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title)
        host.launchOutside(Intent.createChooser(i, null))
    }

    /** Holding the pill: the page's link, to copy or share, or what's copied, to go to. */
    private fun linkMenu() {
        // Held while the tabs page is still going off over the page (it lets touches through as it goes): opened once
        // it's gone, so it springs open in sight rather than appearing whole from behind it.
        if (covered()) { postOnAnimation { linkMenu() }; return }
        val t = Tabs.now ?: return
        val rows = ArrayList<MenuPop.Row>()
        if (!t.blank) {
            rows.add(MenuPop.Row("Copy link", Glyphs.G.COPY) { copy(t.url, "Link copied") })
            rows.add(MenuPop.Row("Share", Glyphs.G.SHARE) { share(t.url, t.title) })
            rows.add(MenuPop.Row("Change the address", Glyphs.G.EDIT) { openAddress(t.url) })
            rows.add(MenuPop.Row("Rename the tab", Glyphs.G.TYPE) {
                NameSheet.ask(this, "Rename the tab", t.name, "Rename") { name ->
                    t.label = if (name == Address.name(t.title, t.url)) null else name
                    Tabs.save(context)
                    sayTab()
                    null
                }
            })
            if (t.web != null) {
                rows.add(MenuPop.Row("Open in an app", Glyphs.G.OPEN, gap = true) { openInApp(t) })
                if (Web.desktop(context, t)) rows.add(MenuPop.Row("Write it here", Glyphs.G.TYPE) { ComposerSheet.open(this, t) })
                if (!t.isPrivate && WebApps.can(context)) rows.add(MenuPop.Row("Add to home screen", Glyphs.G.GRID) {
                    if (!WebApps.add(context, t)) host.note("Your home screen can't take it")
                })
                rows.add(MenuPop.Row(if (t.keepRunning) "Let it rest" else "Keep it running", Glyphs.G.CLOCK) {
                    val on = !t.keepRunning
                    KeepRunning.set(t, on, shownWeb)
                    if (on) {
                        // The notification that keeps Kite going while you're in another app needs Android's yes.
                        host.ask(android.Manifest.permission.POST_NOTIFICATIONS) { }
                        host.undo.show("${t.name} keeps running on another tab or app", "Undo") { KeepRunning.set(t, false, shownWeb) }
                    } else host.note("${t.name} rests when you're away")
                })
                if (hasNotes()) rows.add(MenuPop.Row("Send to Notes", Glyphs.G.NOTE) { sendToNotes(t) })
                rows.add(MenuPop.Row("Save as PDF", Glyphs.G.DOWNLOAD) { savePdf(t) })
            }
        }
        val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
        if (!clip.isNullOrEmpty() && clip.length < 2000) {
            val url = Address.resolve(clip, Engines.at(prefs.engine))
            val looksLink = url != null && !url.startsWith(Engines.at(prefs.engine).search(""))
            rows.add(MenuPop.Row(if (looksLink) "Go to the copied link" else "Search for what's copied", if (looksLink) Glyphs.G.OPEN else Glyphs.G.SEARCH, gap = rows.isNotEmpty()) {
                url?.let { go(it) }
            })
        }
        if (rows.isEmpty()) { openAddress(); return }
        MenuPop(context, pill, rows, { host.note(it) }).open(this)
    }

    /** For screenshots: the menu and the address's menu, as if pressed. */
    fun demoMenu() = menu()
    fun demoLinkMenu() = linkMenu()
    fun demoTabs() = openTabs()
    /** The tabs page, then [then] on it (screenshots of the grid, a card being pulled). */
    fun demoTabs(then: (TabsScreen) -> Unit) {
        thumbNow {
            val s = TabsScreen(host, this)
            host.push(s)
            s.settle(1f)
            then(s)
        }
    }
    /** The tabs caught half way up, as a swipe from the dock would hold them. */
    fun demoRising(k: Float) {
        thumbNow {
            val s = TabsScreen(host, this)
            s.reveal(k)
            host.push(s)
            // Again once it's laid out, as a finger moving on would.
            s.post { s.post { s.reveal(k) } }
        }
    }
    /** A swipe taken all the way up and back down again without letting go, held at [k]. */
    fun demoRisingBack(k: Float) {
        thumbNow {
            val s = TabsScreen(host, this)
            s.reveal(0.2f)
            host.push(s)
            s.postDelayed({ s.reveal(1f) }, 300)
            s.postDelayed({ s.reveal(0f) }, 600)
            s.postDelayed({ s.reveal(k) }, 900)
        }
    }
    /** A thumb resting on the address, then the swipe up starting from there. */
    fun demoHeldRising(k: Float) {
        Press.light(pill, pill.width * 0.55f, pill.height / 2f, true)
        postDelayed({ Press.up(pill, pill.width * 0.55f, pill.height / 2f, false); demoRising(k) }, 700)
    }
    fun demoMelt() = hideDock()

    /** Screenshots: a finger [k] of the width across the address to the left, held there (the next tab beside the page). */
    fun demoSliding(k: Float) = tabSlide.move(-k * width)
    fun demoReader() { Tabs.now?.let { reader(it) } }
    fun demoSite() { Tabs.now?.let { siteSheet(it) } }
    fun demoPeek() { Tabs.now?.let { peek("https://trailbook.example/ridge-loop", it) } }
    fun demoPick() = startPick()
    fun demoPull() { pulling(150 * d) }

    // ---- The menu ----

    /**
     * The menu, short: the five things used most as tiles, then where to go (two across), This site and Forget
     * all. What's about the page itself (open in an app, send to Notes, save as PDF) is in the address's hold;
     * what's about the site (desktop, hiding something) in This site.
     */
    private fun menu(): MenuPop? {
        val t = Tabs.now ?: return null
        val w = t.web
        val page = !t.blank && w != null
        val fav = page && Store.isFavorite(t.url)
        val tiles = ArrayList<MenuPop.Row>()
        if (page) {
            tiles.add(MenuPop.Row("Forward", Glyphs.G.FORWARD, color = if (w!!.canGoForward()) Retro.INK else Retro.FAINT) { if (w.canGoForward()) w.goForward() else host.note("Nothing to go forward to") })
            tiles.add(MenuPop.Row("Favorite", if (fav) Glyphs.G.STAR_FILLED else Glyphs.G.STAR, color = if (fav) Retro.MUSTARD else Retro.INK) { favorite(t) })
            tiles.add(MenuPop.Row("Reader", Glyphs.G.TEXT) { reader(t) })
            tiles.add(MenuPop.Row("Share", Glyphs.G.SHARE) { share(t.url, t.title) })
            tiles.add(MenuPop.Row("Find", Glyphs.G.FIND) { startFind() })
        }
        val rows = ArrayList<MenuPop.Row>()
        rows.add(MenuPop.Row("New tab", Glyphs.G.PLUS) { newTab() })
        // The computer's version of the page, or the phone's again (a private tab is on the tabs page's + and more).
        if (page) {
            val wide = Web.desktop(context, t)
            rows.add(MenuPop.Row(if (wide) "Mobile site" else "Desktop site", if (wide) Glyphs.G.PHONE else Glyphs.G.DESKTOP, on = wide) { desktopSite(t, !wide) })
        } else rows.add(MenuPop.Row("Private", Glyphs.G.EYE, color = Retro.TEAL) { newTab(isPrivate = true); host.note("Private: kept out of history, and its sites forgotten when it closes") })
        rows.add(MenuPop.Row("Favorites", Glyphs.G.STAR) { host.push(ListsScreen(host, this, ListsScreen.Kind.FAVORITES)) })
        rows.add(MenuPop.Row("History", Glyphs.G.HISTORY) { host.push(ListsScreen(host, this, ListsScreen.Kind.HISTORY)) })
        rows.add(MenuPop.Row("Downloads", Glyphs.G.DOWNLOAD) { downloads() })
        rows.add(MenuPop.Row("Settings", Glyphs.G.GEAR) { host.push(SettingsScreen(host)) })
        if (page) rows.add(MenuPop.Row("This site", Glyphs.G.SHIELD, gap = true) { siteSheet(t) })
        rows.add(MenuPop.Row("Forget all", Glyphs.G.TRASH, color = Retro.BRICK, holdMs = 1200L, gap = !page) { forgetEverything() })
        val head = if (page) {
            val secure = Address.secure(t.url)
            Facts.view(context, Address.host(t.url).ifEmpty { t.name },
                (if (t.isPrivate) "Private · " else "") + (if (secure) "Secure" else "Not secure") +
                    if (t.blocked > 0) " · ${t.blocked} tracker${if (t.blocked == 1) "" else "s"} kept away" else "",
                emptyList(), if (secure) Retro.TEAL else Retro.BRICK)
        } else null
        return MenuPop(context, menuButton, rows, { host.note(it) }, tiles = tiles, header = head, grid = true).also { it.open(this) }
    }

    /** This tab's page as a computer gets it ([on]), or as a phone does again: asked for afresh. */
    private fun desktopSite(t: Tab, on: Boolean) {
        val w = t.web ?: return
        t.desktop = on
        // Off: This site's always is turned off too, or the switch would do nothing.
        if (!on) Sites.of(context, Address.host(t.url)).let { s -> if (s.desktop) { s.desktop = false; Sites.keep(context, Address.host(t.url), s) } }
        Web.apply(w, t, prefs)
        Buzz.buzz(this, Buzz.Kind.TICK)
        host.note(if (on) "Desktop site: the computer's version" else "Mobile site again")
        // A phone-only address (m.example.com) goes to the site's main one for the computer's version.
        val url = t.url
        val wide = if (on) Address.desktopUrl(url) else url
        if (wide != url) w.loadUrl(wide) else w.reload()
        Tabs.save(context)
    }

    private fun favorite(t: Tab) {
        if (Store.isFavorite(t.url)) {
            val back = Store.removeFavorite(context, t.url) ?: return
            host.undo.show("Taken out of favorites") { back() }
        } else {
            Store.addFavorite(context, t.url, t.name, t.icon)
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            host.note("Added to favorites")
        }
    }

    /** The page in the app it belongs to (YouTube, Maps), if there is one other than a browser. */
    private fun openInApp(t: Tab) {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(t.url)).addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER or Intent.FLAG_ACTIVITY_NEW_TASK)
        try { host.startActivity(i) } catch (e: Exception) { host.note("No app here opens this page") }
    }

    // ---- Reader view ----

    private var readerJs: String? = null

    /** The page's article in Kite's own look ([ReaderScreen]), or a word that there isn't one. */
    private fun reader(t: Tab) {
        val w = t.web ?: return
        val js = readerJs ?: try { context.assets.open("reader.js").bufferedReader().use { it.readText() } } catch (e: Exception) { null }.also { readerJs = it } ?: return
        w.evaluateJavascript(js) { raw ->
            val a = Reader.parse(raw)
            if (a == null) host.note("Too few words on this page to read")
            else host.push(ReaderScreen(host, a, t.url))
        }
    }

    // ---- Tidying pages: cookie banners, ad leftovers, what you hid ----

    /** Kite's small script for a loaded page ([PageTidy]): banners answered, empty ad boxes and your hidden things gone. */
    fun tidy(t: Tab) {
        val w = t.web ?: return
        val site = Sites.of(context, Address.host(t.url))
        val js = PageTidy.script(prefs.cookieBanners, prefs.blockTrackers, site.hidden) ?: return
        w.evaluateJavascript(js, null)
    }

    private fun buildPick() {
        pickRow.gravity = Gravity.CENTER_VERTICAL
        pickRow.addView(RoundButton(context, Glyphs.G.CLOSE) { endPick() }.apply { size = 48; contentDescription = "Stop hiding" })
        pickRow.addView(Ui.text(context, "Tap what to hide", 14f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END },
            LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt(); rightMargin = (8 * d).toInt() })
        pickRow.addView(Ui.button(context, "Bigger") {
            shownWeb?.evaluateJavascript("window.__kitePick?window.__kitePick.up():false") { v -> if (v != "true") host.note("Tap something first, then Bigger takes what's around it") }
        }, LinearLayout.LayoutParams(Ui.WRAP, (48 * d).toInt()).apply { rightMargin = (8 * d).toInt() })
        pickRow.addView(Ui.button(context, "Hide", filled = true) { hidePicked() }, LinearLayout.LayoutParams(Ui.WRAP, (48 * d).toInt()))
    }

    /** Hide something: taps on the page light what's under them (and don't follow links) until Hide or the cross. */
    fun startPick() {
        val w = shownWeb ?: return
        if (finding) endFind()
        w.evaluateJavascript(PageTidy.PICK, null)
        showDock()
        main.removeCallbacks(meltLater)
        picking = true
        rowTo(pickRow)
    }

    private fun endPick() {
        shownWeb?.evaluateJavascript("window.__kitePick&&window.__kitePick.end()", null)
        picking = false
        rowTo(bar)
        meltSoon()
    }

    /** What's lit goes, on every page of the site, for good (the pill brings it back). */
    private fun hidePicked() {
        val t = Tabs.now ?: return
        val w = t.web ?: return
        w.evaluateJavascript("window.__kitePick?window.__kitePick.take():''") { raw ->
            val sel = try { org.json.JSONTokener(raw).nextValue() as? String } catch (e: Exception) { null }.orEmpty()
            if (sel.isEmpty()) { host.note("Tap something on the page first"); return@evaluateJavascript }
            if (!Sites.safeSelector(sel)) { host.note("That one can't be hidden for good"); return@evaluateJavascript }
            val pageHost = Address.host(t.url)
            val site = Sites.of(context, pageHost)
            if (sel !in site.hidden) site.hidden.add(sel)
            Sites.keep(context, pageHost, site)
            tidy(t)
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            val name = Address.site(pageHost)
            host.undo.show("Hidden on $name") {
                val s2 = Sites.of(context, pageHost)
                s2.hidden.remove(sel)
                Sites.keep(context, pageHost, s2)
                w.evaluateJavascript(PageTidy.unhide(listOf(sel)), null)
                tidy(t)
            }
        }
    }

    // ---- Pull to reload ----

    private val pullLine get() = 84 * d

    /** The finger [px] past the top of the page: the dot comes down with it, slower the further it goes. */
    private fun pulling(px: Float) {
        pullRun?.cancel()
        // Caught again mid-spin or mid-leave: it starts afresh under the finger, never left turned part way.
        spinning = false
        pullDot.rotation = 0f
        val shown = pullLine * (1f - 1f / (1f + px / pullLine / 1.6f)) * 1.6f
        val k = shown / pullLine
        if (k >= 1f && pullDot.k < 1f) Buzz.buzz(this, Buzz.Kind.TICK)
        pullDot.k = k
        pullDot.alpha = (k * 2.2f).coerceIn(0f, 1f)
        pullDot.translationY = top - 56 * d + shown + 12 * d
    }

    /** The reload's dot turning while the page comes back; it leaves once the page has drawn ([pullDone]). */
    private var spinning = false
    private val spinClock = Motion.Clock()
    private val spin = object : Runnable {
        override fun run() {
            if (!spinning) { spinClock.rest(); return }
            pullDot.rotation = (pullDot.rotation + 300f * spinClock.dt()) % 360f
            pullDot.postOnAnimation(this)
        }
    }
    private val pullGiveUp = Runnable { pullDone() }

    private fun letGo(px: Float, w: WebView) {
        val go = pullDot.k >= 1f && px > 0f
        pullRun?.cancel()
        val from = pullDot.translationY
        if (go) {
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            w.reload()
            // It settles where it was let go (a little lower than it rests) and turns until the page is back.
            val rest = top - 56 * d + pullLine * 0.8f + 12 * d
            val s = Motion.land(0f)
            s.to(1f)
            pullRun = Motion.run(pullDot, s, { v -> pullDot.translationY = from + (rest - from) * v; pullDot.alpha = 1f })
            spinning = true
            spinClock.rest()
            pullDot.postOnAnimation(spin)
            removeCallbacks(pullGiveUp)
            postDelayed(pullGiveUp, 10_000L)
            return
        }
        leaveDot(from, 0.8f)
    }

    /** A reload from the line that never says it's done (an error, no connection) still stops turning. */
    private val lineGiveUp = Runnable { line.reloaded() }

    /** The page reloaded by a pull (or a hold on the line) has drawn: its dot leaves, the line's arrow settles. */
    private fun pullDone() {
        removeCallbacks(lineGiveUp)
        line.reloaded()
        removeCallbacks(pullGiveUp)
        if (!spinning) return
        spinning = false
        pullRun?.cancel()
        leaveDot(pullDot.translationY, 1f)
    }

    private fun leaveDot(from: Float, a: Float) {
        val to = top - 56 * d
        val turned = pullDot.rotation
        val s = Motion.leave(0f)
        s.to(1f)
        pullRun = Motion.run(pullDot, s, { v ->
            pullDot.translationY = from + (to - from) * v
            pullDot.alpha = (1f - v).coerceIn(0f, 1f) * a
            // It finishes its turn as it goes, rather than stopping where it was.
            if (turned != 0f) pullDot.rotation = turned + (360f - turned) * v
        }) { pullDot.k = 0f; pullDot.rotation = 0f; pullDot.alpha = 0f }
    }

    /** Settings › Pages › Pull down to reload, changed: every open tab follows. */
    fun pullChanged() { for (t in Tabs.all) (t.web as? KiteWeb)?.pullable = prefs.pullReload }

    // ---- This site, peeking, sending, saving ----

    private fun siteSheet(t: Tab) {
        val sh = SiteSheet(this, t)
        addView(sh, LayoutParams(Ui.MATCH, Ui.MATCH))
        sh.bars(bottom)
        sh.open()
    }

    private fun peek(url: String, from: Tab) {
        val sh = PeekSheet(this, url, from)
        addView(sh, LayoutParams(Ui.MATCH, Ui.MATCH))
        sh.bars(bottom)
        sh.open()
    }

    private fun hasNotes() = try { context.packageManager.getPackageInfo("com.theprobyte.notes", 0); true } catch (e: Exception) { false }

    /** The page into a new note in Notes: its title and link. */
    private fun sendToNotes(t: Tab) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.theprobyte.notes")
            .putExtra(Intent.EXTRA_SUBJECT, t.name)
            .putExtra(Intent.EXTRA_TEXT, t.url)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { host.startActivity(i) } catch (e: Exception) { host.note("Notes couldn't take it") }
    }

    /**
     * Words picked on the page into a new note: a quote, with the page's link under it (titled as the page). Notes
     * reads [QUOTE] to make it a quote; an older Notes still gets the words and the link.
     */
    private fun quoteToNotes(t: Tab, words: String) {
        if (words.isEmpty()) { host.note("Couldn't read those words"); return }
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage("com.theprobyte.notes")
            .putExtra(Intent.EXTRA_SUBJECT, t.name)
            .putExtra(Intent.EXTRA_TEXT, "$words\n\n${t.url}")
            .putExtra(QUOTE, words)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { host.startActivity(i) } catch (e: Exception) { host.note("Notes couldn't take it") }
    }

    /** The page as a PDF, through Android's own print page (Save as PDF there). */
    private fun savePdf(t: Tab) {
        val w = t.web ?: return
        val pm = context.getSystemService(android.print.PrintManager::class.java) ?: return
        val name = t.name.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(80).ifEmpty { "Page" }
        try { pm.print(name, w.createPrintDocumentAdapter(name), android.print.PrintAttributes.Builder().build()) }
        catch (e: Exception) { host.note("This page can't be saved as a PDF") }
    }

    /** Held in the menu: every cookie, every site's storage, the cache, history, and every tab. */
    private fun forgetEverything() {
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        Shots.forgetAll(context)
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        android.webkit.WebStorage.getInstance().deleteAllData()
        Store.clearHistory(context, 0L) { }
        prefs.privateSites = emptySet()
        shownWeb?.let { stage.removeView(it) }
        shownWeb = null
        for (t in Tabs.all) { t.web?.clearCache(true); t.web?.clearHistory(); t.web?.destroy(); t.web = null }
        Tabs.all.clear()
        Tabs.all.add(Tabs.make())
        Tabs.current = 0
        show(Tabs.now)
        host.note("Everything forgotten: signed out of every site, history and tabs gone")
    }

    // ---- Find on the page ----

    private fun buildFind() {
        findRow.gravity = Gravity.CENTER_VERTICAL
        findField.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        val box = Ui.pill(context, null, findField, findCount)
        box.minimumHeight = (52 * d).toInt()
        findRow.addView(RoundButton(context, Glyphs.G.CLOSE) { endFind() }.apply { size = 48 })
        findRow.addView(box, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        findRow.addView(RoundButton(context, Glyphs.G.BACK) { shownWeb?.findNext(false) }.apply { size = 48; rotation = 90f; contentDescription = "Earlier on the page" })
        findRow.addView(RoundButton(context, Glyphs.G.BACK) { shownWeb?.findNext(true) }.apply { size = 48; rotation = -90f; contentDescription = "Further down" },
            LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (6 * d).toInt() })
        findField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                if (q.isEmpty()) { shownWeb?.clearMatches(); findCount.text = "" } else shownWeb?.findAllAsync(q)
            }
        })
        findField.setOnEditorActionListener { _, _, _ -> shownWeb?.findNext(true); true }
    }

    private fun startFind() {
        val w = shownWeb ?: return
        w.setFindListener { at, count, done -> if (done) findCount.text = if (count == 0) "None" else "${at + 1} of $count" }
        showDock()
        finding = true
        rowTo(findRow)
        host.showKeyboard(findField)
    }

    private fun endFind() {
        shownWeb?.clearMatches()
        findField.setText("")
        host.hideKeyboard()
        finding = false
        rowTo(bar)
    }

    /** Finding on the page, or picking something on it to hide: the dock shows that row (and doesn't melt). */
    private var finding = false
    private var picking = false

    /** The dock's row [to] fades in a beat after the one showing goes quickly, in the same place. */
    private fun rowTo(to: View) {
        for (r in arrayOf(bar, findRow, pickRow)) if (r !== to && r.visibility == View.VISIBLE) Motion.show(r, false, quick = true)
        Motion.show(to, true, lift = 8f, after = 90L, grow = 0.04f)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        Tabs.save(context)
    }
}

/**
 * A tab's picture from last time over its page while the page is made and draws itself, laid as the card that grew
 * into it last drew it (across the top, fitting the width), so nothing moves as the card hands over; it fades once
 * the page has drawn ([fade]), or goes at once for another tab ([gone]). Never the blank dark of a page not yet drawn.
 */
/**
 * Kite's one line for slowing a page's own motion while the tabs come up over it (`BrowserScreen.calm`): the page's
 * animations (Web Animations, which CSS animations and transitions are) and its videos playing without sound run at [r]
 * of their own speed, held still near 0 and set back as they were at 1. Nothing is read or sent; audible media is left
 * alone.
 */
private object Calm {
    fun script(r: Float): String {
        val rate = "%.3f".format(java.util.Locale.ROOT, r.coerceIn(0f, 1f))
        return "(function(r){try{var d=document;" +
            "if(d.getAnimations)d.getAnimations().forEach(function(a){" +
            "if(a.__kr===undefined){if(r>=1)return;a.__kr=a.playbackRate;}" +
            "if(r>=1){a.playbackRate=a.__kr;delete a.__kr;}else a.playbackRate=a.__kr*r;});" +
            "[].forEach.call(d.querySelectorAll('video'),function(v){" +
            "if(v.__kr===undefined){if(r>=1||v.paused||!(v.muted||!v.volume))return;v.__kr=v.playbackRate;}" +
            "if(r>=1){v.playbackRate=v.__kr;if(v.__kh)v.play();delete v.__kr;delete v.__kh;return;}" +
            "if(r<0.07){if(!v.paused){v.__kh=1;v.pause();}}" +
            "else{if(v.__kh){v.__kh=0;v.play();}v.playbackRate=Math.max(0.0625,v.__kr*r);}});" +
            "}catch(e){}})($rate)"
    }
}

/**
 * The tab beside the page while a finger slides the address or the line sideways: its page as it was last on screen (the
 * picture its card shows), the new tab page, or its page in print, drawn where its own page will sit.
 */
private class SidePage(ctx: android.content.Context) : View(ctx) {
    var tab: Tab? = null
        private set
    /** How much lower than this place its own page starts (a page between the bars beside one that runs to the top). */
    private var lift = 0f
    private val art = CardArt(ctx.resources.displayMetrics.density)
    private val r = RectF()
    private var run: Motion.Runner? = null

    // Hidden, not gone: coming and going never lays the pages out again.
    init { visibility = INVISIBLE; isClickable = false; isFocusable = false }

    fun show(t: Tab, lift: Float) {
        run?.cancel(); run = null
        tab = t
        this.lift = lift
        alpha = 1f
        visibility = VISIBLE
        invalidate()
    }

    fun gone() {
        run?.cancel(); run = null
        tab = null
        visibility = INVISIBLE
        translationX = 0f
        alpha = 1f
    }

    /** Fades away over its page, there under it now. */
    fun fade() {
        if (visibility != VISIBLE || run != null) return
        if (!Motion.on) { gone(); return }
        val s = Motion.text(1f)
        s.to(0f)
        run = Motion.run(this, s, { a -> alpha = a.coerceIn(0f, 1f) }) { run = null; gone() }
    }

    private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val under = android.graphics.Paint()

    override fun onDraw(c: android.graphics.Canvas) {
        val t = tab ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        c.drawColor(Retro.BG)
        val b = if (t.blank) null else art.pictureOf(t)
        if (b == null) {
            // The new tab page (its foot at the foot), or a page not seen since a restart, in print.
            r.set(0f, lift, w, h + maxOf(lift, 0f))
            art.draw(c, t, r, 0f, 1f)
            if (t.shotAt > 0L && android.os.SystemClock.uptimeMillis() - t.shotAt < CardArt.FADE_MS) postInvalidateOnAnimation()
            return
        }
        // The page as it was last on screen, at its own size, where its page will sit: all of it, to the foot (it was
        // cut short there and melted into the dark, so the foot popped in as the page took over).
        val s = w / b.width
        r.set(0f, lift, w, lift + b.height * s)
        if (r.bottom < h && h - r.bottom <= s * 1.5f) r.bottom = h
        // Under a page that ends above the line (room for its bar), the room in its colour.
        // Not read yet, its picture's own foot.
        if (r.bottom < h) { under.color = if (t.footTone != 0) t.footTone or (0xff shl 24) else footOf(b); c.drawRect(0f, r.bottom, w, h, under) }
        c.drawBitmap(b, null, r, paint)
    }

    private var footFrom: android.graphics.Bitmap? = null
    private var footSeen = 0

    /** The colour along [b]'s last row (two of three places agreeing; else the page's dark), read once a picture. */
    private fun footOf(b: android.graphics.Bitmap): Int {
        if (footFrom === b) return footSeen
        val y = b.height - 1
        val l = b.getPixel(minOf(2, b.width - 1), y)
        val m = b.getPixel(b.width / 2, y)
        val r = b.getPixel(maxOf(b.width - 3, 0), y)
        footSeen = (if (l == m || l == r) l else if (m == r) m else Retro.BG) or (0xff shl 24)
        footFrom = b
        return footSeen
    }
}

private class Cover(ctx: android.content.Context) : View(ctx) {
    var tab: Tab? = null
        private set
    private var pic: android.graphics.Bitmap? = null
    private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val under = android.graphics.Paint().apply { color = Retro.SHEET }
    private val dst = RectF()
    private var run: Motion.Runner? = null
    private val giveUp = Runnable { fade() }

    init { visibility = GONE; isClickable = false }

    /** Over [t]'s page as it's made, if there's a picture of it (else the page shows as it comes). */
    fun show(t: Tab) {
        run?.cancel(); run = null
        removeCallbacks(giveUp)
        val b = t.thumb ?: t.shot
        if (b == null || t.blank) { gone(); return }
        tab = t
        pic = b
        alpha = 1f
        visibility = VISIBLE
        invalidate()
        // A page that never says it has drawn (an error, no connection) still shows after a while.
        postDelayed(giveUp, 8000L)
    }

    /** Fades away over the page now drawn under it. */
    fun fade() {
        if (visibility != VISIBLE || run != null) return
        removeCallbacks(giveUp)
        val s = Motion.text(1f)
        s.to(0f)
        run = Motion.run(this, s, { a -> alpha = a.coerceIn(0f, 1f) }) { run = null; gone() }
    }

    /** Gone at once (another tab is shown). */
    fun gone() {
        run?.cancel(); run = null
        removeCallbacks(giveUp)
        tab = null
        pic = null
        visibility = GONE
    }

    private val footFade = android.graphics.Paint().apply {
        shader = android.graphics.LinearGradient(0f, 0f, 0f, 1f, Retro.withAlpha(Retro.SHEET, 0f), Retro.SHEET, android.graphics.Shader.TileMode.CLAMP)
    }
    private val footMatrix = android.graphics.Matrix()

    override fun onDraw(c: android.graphics.Canvas) {
        val b = pic ?: return
        val s = width.toFloat() / b.width
        dst.set(0f, 0f, width.toFloat(), b.height * s)
        // The whole page kept a pixel short (its size rounded): it still reaches the foot.
        if (dst.bottom < height && height - dst.bottom <= s * 1.5f) dst.bottom = height.toFloat()
        if (dst.bottom < height) c.drawRect(0f, dst.bottom, width.toFloat(), height.toFloat(), under)
        c.drawBitmap(b, null, dst, paint)
        // A picture kept shorter than the screen (from before whole pages were kept) melts away at its foot.
        if (dst.bottom < height - 0.5f) {
            val h = dst.height() * 0.14f
            footMatrix.setScale(1f, h)
            footMatrix.postTranslate(0f, dst.bottom - h)
            footFade.shader.setLocalMatrix(footMatrix)
            c.drawRect(0f, dst.bottom - h, width.toFloat(), dst.bottom + 0.5f, footFade)
        }
    }
}
