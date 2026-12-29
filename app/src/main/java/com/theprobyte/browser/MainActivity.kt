package com.theprobyte.browser

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher

/** How a screen comes in: from the right, up from the bottom over the frosted screen below, or fading in place. */
enum class Way { SLIDE, RISE, FADE }

/** A full-screen page in Kite's stack (the browser, tabs, settings…). */
abstract class Screen(val host: MainActivity) : FrameLayout(host) {
    init {
        // Solid, so a screen never shows the one under it through itself (while sliding, or mid back-swipe).
        background = Backdrop()
    }

    /**
     * On its way out (popped, [isEnabled] off), touches go straight through to the screen it's leaving to, so the
     * moment it looks gone the one under answers, though its last fade is still settling.
     */
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean = if (!isEnabled) false else super.dispatchTouchEvent(e)

    /** Rounded corners while it's being swiped back, like the system's own back gesture. */
    var corner = 0f
        set(v) {
            field = v
            if (v > 0f && !clipToOutline) {
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, corner)
                }
                clipToOutline = true
            }
            if (v <= 0f) clipToOutline = false else invalidateOutline()
        }

    private companion object {
        /** The blurs are made this many times smaller than the screen. */
        const val SMALL = 4
    }

    // ---- Frosted, while a glass screen is open over it ----
    // The blur is made once at two strengths and kept; frosting fades from the sharp screen through
    // the soft blur to the deep one, so no frame of an opening has to blur the whole screen afresh.
    private var frostK = 0f
    private var sharpNode: android.graphics.RenderNode? = null
    private var plainNode: android.graphics.RenderNode? = null
    private var softNode: android.graphics.RenderNode? = null
    private var deepNode: android.graphics.RenderNode? = null
    private var dimNode: android.graphics.RenderNode? = null
    private val dimPaint = android.graphics.Paint()
    /** Frosted glass's grain over the blur, so it reads as glass you could touch, not a smear. */
    private var grainNode: android.graphics.RenderNode? = null
    private val grainPaint = android.graphics.Paint().apply {
        shader = Glass.noise()
        alpha = 78
        blendMode = android.graphics.BlendMode.OVERLAY
    }

    /** How frosted it is, 0 (sharp) to 1, dimmed with it. The step back that goes with it is [Motion.frost]'s. */
    var frost: Float
        get() = frostK
        set(v) {
            val k = v.coerceIn(0f, 1f)
            if (k == frostK) return
            val was = frostK
            frostK = k
            if ((was == 0f) != (k == 0f)) {
                if (k == 0f) for (n in listOfNotNull(plainNode, softNode, deepNode, dimNode, grainNode, sharpNode)) n.discardDisplayList()
                invalidate()
            } else {
                mixFrost()
                // Only the fade changed: the frame is put together again, nothing redrawn or blurred.
                (parent as? View)?.invalidate()
            }
        }

    /**
     * The screen as it is now, sharp, while it's frosted (its blurs are made from this): a tab growing into its page
     * draws the page itself from it, live and whole. Null while it isn't frosted.
     */
    fun sharpPicture(): android.graphics.RenderNode? = if (frostK > 0f) sharpNode?.takeIf { it.hasDisplayList() } else null

    /** How dark it goes when all the way frosted (a sheet brings its own shade, so it frosts with none). */
    var frostDim = 0.42f
        set(v) { field = v; mixFrost() }

    /** While the sharp picture is being recorded: sheets and menus open on it are left out, and drawn over the frost. */
    private var recording = false
    /** True while the sharp picture the frost is made from is being recorded (what's drawn now goes behind the glass). */
    protected val sharpRecording: Boolean get() = recording

    private fun overlay(v: View) = v is Sheet || v is MenuPop

    override fun drawChild(c: android.graphics.Canvas, child: View, time: Long): Boolean =
        if (recording && overlay(child)) false else super.drawChild(c, child, time)

    private fun mixFrost() {
        val k = frostK
        plainNode?.alpha = if (k <= 0.5f) 1f else 0f
        softNode?.alpha = if (k >= 1f) 0f else (k * 2f).coerceAtMost(1f)
        deepNode?.alpha = ((k - 0.5f) * 2f).coerceIn(0f, 1f)
        // Dimmed toward the background, as if seen through smoked glass.
        dimNode?.alpha = frostDim * k
        // The grain comes with the frost (none on the sharp screen).
        grainNode?.alpha = k
    }

    /** A blur, made at a quarter of the screen's size (16 times fewer pixels to blur) and drawn back at full size. */
    private fun blurNode(name: String, r: Float) = android.graphics.RenderNode(name).apply {
        if (r > 0f) {
            setRenderEffect(android.graphics.RenderEffect.createBlurEffect(r / SMALL, r / SMALL, android.graphics.Shader.TileMode.CLAMP))
            pivotX = 0f; pivotY = 0f
            scaleX = SMALL.toFloat(); scaleY = SMALL.toFloat()
        }
    }

    override fun draw(c: android.graphics.Canvas) {
        if (frostK == 0f || !c.isHardwareAccelerated || width == 0 || height == 0) { super.draw(c); return }
        val d = resources.displayMetrics.density
        val sharp = sharpNode ?: android.graphics.RenderNode("sharp").also { sharpNode = it }
        sharp.setPosition(0, 0, width, height)
        val rc = sharp.beginRecording()
        recording = true
        try { super.draw(rc) } finally { recording = false }
        sharp.endRecording()
        val plain = plainNode ?: blurNode("plain", 0f).also { plainNode = it }
        // Frosted, not fogged: shapes and colours still read through it, softly.
        val soft = softNode ?: blurNode("soft", 6 * d).also { softNode = it }
        val deep = deepNode ?: blurNode("deep", 15 * d).also { deepNode = it }
        plain.setPosition(0, 0, width, height)
        plain.beginRecording().drawRenderNode(sharp)
        plain.endRecording()
        c.drawRenderNode(plain)
        val sw = (width + SMALL - 1) / SMALL
        val sh = (height + SMALL - 1) / SMALL
        for (n in arrayOf(soft, deep)) {
            n.setPosition(0, 0, sw, sh)
            val bc = n.beginRecording()
            bc.scale(1f / SMALL, 1f / SMALL)
            bc.drawRenderNode(sharp)
            n.endRecording()
            c.drawRenderNode(n)
        }
        val dim = dimNode ?: android.graphics.RenderNode("dim").also { dimNode = it; it.setHasOverlappingRendering(false) }
        dim.setPosition(0, 0, width, height)
        dimPaint.color = Retro.BG
        dim.beginRecording().drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
        dim.endRecording()
        c.drawRenderNode(dim)
        val grain = grainNode ?: android.graphics.RenderNode("grain").also { grainNode = it; it.setHasOverlappingRendering(false) }
        grain.setPosition(0, 0, width, height)
        grain.beginRecording().drawRect(0f, 0f, width.toFloat(), height.toFloat(), grainPaint)
        grain.endRecording()
        c.drawRenderNode(grain)
        mixFrost()
        // A sheet or menu open on this screen sits sharp over its frost.
        val at = drawingTime
        for (i in 0 until childCount) getChildAt(i).let { if (overlay(it) && it.visibility == View.VISIBLE) super.drawChild(c, it, at) }
    }

    /** True if the screen handled back itself (closing a sheet, say). */
    open fun onBack(): Boolean = false

    /** Its page, pulled down to sit lower (nearer the thumb), if it is. */
    fun lowered(): SpringScroll? {
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { p -> return p.scroll.takeIf { it.rest > 0f } }
        return null
    }

    /** Back raises a lowered page first. True if it was lowered. */
    fun raise(): Boolean = lowered()?.let { it.unrest(); true } ?: false

    /** Back closes a sheet or menu open over this screen first. True if there was one. */
    fun closeOverlay(): Boolean {
        for (i in childCount - 1 downTo 0) {
            when (val v = getChildAt(i)) {
                is MenuPop -> if (!v.closing) { v.close(); return true }
                is Sheet -> if (!v.closing) { v.close(); return true }
            }
        }
        return false
    }
    /** How tall this screen's dock is (its [Page]'s), so the undo pill floats above it. */
    open fun dockHeight(): Int {
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { return if (it.dock.isShown) it.dock.height - it.barBottom else 0 }
        return 0
    }

    /**
     * The system bars (and the keyboard, in [b]). A screen with a [Page] reaches under them, so its colour
     * and light run to the screen's edges; any other keeps clear of them.
     */
    open fun bars(l: Int, t: Int, r: Int, b: Int) {
        var page: Page? = null
        for (i in 0 until childCount) (getChildAt(i) as? Page)?.let { page = it }
        val p = page
        if (p == null) { setPadding(l, t, r, b); return }
        if (paddingLeft != 0 || paddingTop != 0 || paddingRight != 0 || paddingBottom != 0) setPadding(0, 0, 0, 0)
        p.bars(l, t, r, b)
        for (i in 0 until childCount) (getChildAt(i) as? Sheet)?.bars(b)
    }

    /** The screen is on top again, maybe after something changed underneath. */
    open fun onShown() {}
    /** The screen is leaving the stack (back, Cancel, or a jump back to the list). */
    open fun onLeaving() {}

    /** How it comes in when nothing else says: from the side, or (the editor) up from the bottom. */
    open val way: Way get() = Way.SLIDE
    /** How it actually came in, so it goes back out the same way. */
    var cameIn = Way.SLIDE

    /** Opens as glass over the screen below (the item page, from its row): that one blurs and stays in view. */
    open val glass: Boolean get() = false
    /** The screen a glass screen opened over. */
    var under: Screen? = null
    /** A glass screen's way out, back to where it came from; [done] once it has gone. */
    open fun leave(done: () -> Unit) = done()
    /** A back gesture pulling a glass screen ([p] 0 to 1), from the left edge or the right. */
    open fun backPull(p: Float, fromLeft: Boolean) {}
    /** The back gesture let go without going back: a glass screen settles into place again. */
    open fun backSettle() {}
}

/**
 * One activity owns everything, as in Bloom, Vault and Notes: screens stacked in a FrameLayout, moving
 * on the house springs. It also takes what other apps hand the phone's browser: a link, words to search.
 */
class MainActivity : Activity() {

    companion object {
        /** The Settings page to show again once Kite has redrawn itself in new colours. */
        private var reopenSettings: SettingsPage? = null
    }

    private lateinit var root: FrameLayout
    private lateinit var stage: FrameLayout
    lateinit var undo: UndoPill
        private set
    private val stack = ArrayList<Screen>()
    private val pickers = HashMap<Int, (Uri?) -> Unit>()
    private val asks = HashMap<Int, (Boolean) -> Unit>()
    private var nextRequest = 100

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Colours are set again on every start (a redraw after picking new ones included).
        val prefs = KiteApp.prefs(this)
        Retro.pureBlack(prefs.pureBlack)
        Retro.applyRing(if (prefs.wallColors) WallPalette.read(this) else null)
        Fonts.init(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Retro.BG))
        window.setDecorFitsSystemWindows(false)
        // No dark band of Android's own behind the status bar or the navigation buttons: the screen shows through.
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
        root = FrameLayout(this)
        root.background = Backdrop()
        stage = FrameLayout(this)
        root.addView(stage, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        undo = UndoPill(this)
        undo.lift = { stack.lastOrNull()?.dockHeight() ?: 0 }
        root.addView(undo, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        Smoothness.attach(this, root)
        root.setOnApplyWindowInsetsListener { _, insets ->
            // While the keyboard slides, the frames below move everything with it instead.
            if (!imeMoving) applyInsets(insets)
            insets
        }
        // The dock rides up and down with the keyboard, frame by frame, instead of jumping ahead of it.
        root.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
            override fun onPrepare(a: android.view.WindowInsetsAnimation) {
                if (a.typeMask and WindowInsets.Type.ime() != 0) imeMoving = true
            }
            override fun onProgress(insets: WindowInsets, running: MutableList<android.view.WindowInsetsAnimation>): WindowInsets {
                if (imeMoving) applyInsets(insets)
                return insets
            }
            override fun onEnd(a: android.view.WindowInsetsAnimation) {
                if (a.typeMask and WindowInsets.Type.ime() != 0) {
                    imeMoving = false
                    root.rootWindowInsets?.let { applyInsets(it) }
                }
            }
        })
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback)
        replaceAll(BrowserScreen(this))
        reopenSettings?.let { p ->
            reopenSettings = null
            push(SettingsScreen(this), slide = false)
            push(SettingsPageScreen(this, p), slide = false)
        }
        takeIntent(intent)
        DebugHooks.handle(this, intent)
    }

    private var imeMoving = false
    /** The system bars and keyboard as they are now (bottom: whichever is taller). */
    val barsNow = android.graphics.Rect()

    private fun fit(s: Screen) = s.bars(barsNow.left, barsNow.top, barsNow.right, barsNow.bottom)

    private fun applyInsets(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val ime = insets.getInsets(WindowInsets.Type.ime())
        val bottom = maxOf(bars.bottom, ime.bottom)
        barsNow.set(bars.left, bars.top, bars.right, bottom)
        // While the keyboard slides, only the screen on top moves with it, frame by frame; the ones under it (the
        // browser's page among them) are fitted once, when it has landed, so nothing under is laid out each frame.
        if (imeMoving) top()?.let { fit(it) }
        else for (i in 0 until stage.childCount) (stage.getChildAt(i) as? Screen)?.let { fit(it) }
        undo.bottomInset = bottom
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        takeIntent(intent)
        DebugHooks.handle(this, intent)
    }

    override fun onPause() {
        super.onPause()
        Room.stopAll()
        home()?.paused()
    }

    override fun onResume() {
        super.onResume()
        home()?.resumed()
        // Every few hours, a quiet look for a newer version: if there is one, the pill offers it.
        Updater.check(this, force = false, onFound = { f ->
            undo.show("Version 0.1.${f.build} is ready", "Update", forMs = 9000L) { push(SettingsPageScreen(this, SettingsPage.UPDATES)) }
        })
    }

    /**
     * What another app or Android handed over: a link opens in a new tab (or the new tab you're on), words
     * (shared, selected and "Search in Kite", or a web search) are searched for, or opened if they're an address.
     */
    private fun takeIntent(i: Intent?) {
        i ?: return
        val b = home() ?: return
        val words: String? = when (i.action) {
            Intent.ACTION_VIEW -> i.dataString
            Intent.ACTION_WEB_SEARCH -> i.getStringExtra(android.app.SearchManager.QUERY)
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
            else -> null
        }
        val app = i.getBooleanExtra(WebApps.EXTRA, false)
        // Taken once: a later return to Kite (or a rotation) doesn't do it again.
        i.action = Intent.ACTION_MAIN
        val text = words?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val url = if (i.dataString == text && (text.startsWith("http://") || text.startsWith("https://"))) text
            else Address.resolve(text, Engines.at(KiteApp.prefs(this).engine)) ?: return
        // An icon added before sites opened as apps of their own: its own window now (and the icon is pointed there).
        if (app) { launchOutside(WebApps.opens(this, url, Address.host(url))); WebApps.repoint(this); return }
        popTo { it is BrowserScreen }
        b.openOutside(url)
    }

    fun home(): BrowserScreen? = stack.firstOrNull() as? BrowserScreen

    // ---- The stack ----

    fun replaceAll(s: Screen) {
        stage.removeAllViews()
        stack.clear()
        stack.add(s)
        stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
        s.alpha = 0f
        s.animate().alpha(1f).setDuration(220).setStartDelay(0).withLayer().start()
        s.onShown()
    }

    private val w get() = resources.displayMetrics.widthPixels.toFloat()

    // ---- Screens moving: every one on a house spring, from wherever it is now ----

    /** Where a screen sits and how it looks: moved between two of these on a spring. [f] is how frosted it is. */
    private class Pose(val x: Float = 0f, val y: Float = 0f, val a: Float = 1f, val s: Float = 1f,
                       val r: Float = 0f, val f: Float = 0f, val py: Float = 0.5f)

    private val moving = java.util.WeakHashMap<Screen, Motion.Runner>()
    /** Each screen's move as it goes: its spring and the two poses, so a move that replaces it carries on its speed. */
    private class Move(val spring: Spring, val from: Pose, val to: Pose)
    private val moves = java.util.WeakHashMap<Screen, Move>()

    private fun poseOf(v: Screen): Pose {
        val f = Motion.frostOf(v)
        return Pose(v.translationX, v.translationY, v.alpha, v.scaleX / (1f - 0.04f * f), v.corner, f,
            if (v.height > 0) v.pivotY / v.height else 0.5f)
    }

    private fun put(v: Screen, p: Pose) {
        v.translationX = p.x
        v.translationY = p.y
        v.corner = p.r
        if (v.height > 0) { v.pivotX = v.width / 2f; v.pivotY = v.height * p.py }
        Motion.frost(v, p.f)
        v.alpha = p.a.coerceIn(0f, 1f)
        v.scaleX *= p.s
        v.scaleY *= p.s
    }

    /** Stops whatever is moving [v], leaving it where it is. */
    private fun still(v: Screen) {
        moving.remove(v)?.cancel()
        moves.remove(v)
        v.animate().cancel()
    }

    /** Moves [v] from where it is now to [to] on [spring], then [done]. */
    private fun glide(v: Screen, spring: Spring, to: Pose, speedPx: Float = Float.NaN, done: () -> Unit = {}) {
        // A move it was in the middle of: how fast it was going, on whichever way it moves most now, so the new move
        // carries on from it rather than starting from rest (a quick back during a push, say).
        val was = moves.remove(v)
        still(v)
        val from = poseOf(v)
        fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k
        val dx = to.x - from.x
        val dy = to.y - from.y
        val da = (to.a - from.a) * w
        var speed = 0f
        if (!speedPx.isNaN()) {
            // Let go from a finger: its speed along the way out.
            val far = kotlin.math.hypot(dx, dy)
            if (far > 1f) speed = (speedPx / far).coerceIn(0f, 12f)
        } else if (was != null) {
            val v0 = was.spring.speed
            val ox = (was.to.x - was.from.x) * v0
            val oy = (was.to.y - was.from.y) * v0
            val oa = (was.to.a - was.from.a) * w * v0
            speed = when {
                kotlin.math.abs(dx) >= kotlin.math.abs(dy) && kotlin.math.abs(dx) >= kotlin.math.abs(da) && kotlin.math.abs(dx) > 1f -> ox / dx
                kotlin.math.abs(dy) >= kotlin.math.abs(da) && kotlin.math.abs(dy) > 1f -> oy / dy
                kotlin.math.abs(da) > 1f -> oa / da
                else -> 0f
            }.coerceIn(-12f, 12f)
        }
        spring.snap(0f, speed)
        spring.to(1f)
        moves[v] = Move(spring, from, to)
        moving[v] = Motion.run(v, spring, { k ->
            put(v, Pose(mix(from.x, to.x, k), mix(from.y, to.y, k), mix(from.a, to.a, k).coerceIn(0f, 1f),
                mix(from.s, to.s, k), mix(from.r, to.r, k).coerceAtLeast(0f), mix(from.f, to.f, k).coerceIn(0f, 1f), mix(from.py, to.py, k)))
        }, { moving.remove(v); moves.remove(v); done() })
    }

    /** Where a screen waits before it comes in [way]. */
    private fun offstage(way: Way): Pose {
        val d = resources.displayMetrics.density
        return when (way) {
            Way.SLIDE -> Pose(x = w * 0.22f, a = 0f)
            // Up from the bottom, a little smaller, its corners rounded like a sheet: it fades in as it rises.
            Way.RISE -> Pose(y = resources.displayMetrics.heightPixels * 0.14f, a = 0f, s = 0.94f, r = 28f * d, py = 1f)
            Way.FADE -> Pose(a = 0f)
        }
    }

    /** Where the screen underneath goes while one comes in [way]. */
    private fun behind(way: Way): Pose = when (way) {
        // Like glass: the screen behind frosts and steps back a little while the new one fades in over it.
        Way.SLIDE -> Pose(x = -w * 0.05f, f = 1f)
        Way.FADE -> Pose(a = 0f)
        // It stays in view, frosted, until the new one has risen over it.
        Way.RISE -> Pose(f = 1f)
    }

    /**
     * A new screen comes in its own [Screen.way] (from the side, or the editor up from the bottom).
     * [slide] false: it fades in where it is (something on it is already moving into place).
     */
    fun push(s: Screen, slide: Boolean = true) {
        val below = stack.lastOrNull()
        if (s.glass && below != null) {
            // Glass: the new screen plays its own way in, and the one below stays in view behind it.
            s.under = below
            stack.add(s)
            stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
            hideKeyboard()
            s.onShown()
            return
        }
        val way = if (slide) s.way else Way.FADE
        s.cameIn = way
        stack.add(s)
        stage.addView(s, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH)); fit(s)
        put(s, offstage(way))
        // Quick and firm: in place in about a quarter of a second, landing without going past.
        glide(s, Motion.land(), Pose())
        below?.let { b ->
            glide(b, Motion.land(), behind(way)) {
                // Once covered, it stops being drawn.
                if (stack.contains(b) && stack.lastOrNull() !== b) b.visibility = View.INVISIBLE
            }
        }
        hideKeyboard()
        s.onShown()
    }

    /**
     * Back one screen: it goes out the way it came in, and the one below comes back from wherever it
     * is (mid back-swipe, say). It's taken out of the stack straight away and removed once it's gone,
     * or after a moment regardless, so it can never be left stuck on top.
     */
    fun pop() {
        if (stack.size <= 1) { moveTaskToBack(true); return }
        val top = stack.removeAt(stack.size - 1)
        val below = stack.last()
        hideKeyboard()
        top.isEnabled = false
        if (top.glass) {
            // It flows back to where it came from as the screen behind sharpens; taken away once it's
            // there (or after a moment regardless, so it can never be left stuck on top).
            still(below)
            below.visibility = View.VISIBLE
            var gone = false
            // The screen behind is told it's on top again once this one has gone, so whatever it does then (laying
            // itself out again, building a list) never lands on a frame of the going.
            val remove = { if (!gone) { gone = true; stage.removeView(top); Motion.frost(below, 0f); if (stack.lastOrNull() === below) below.onShown() } }
            top.leave(remove)
            stage.postDelayed(remove, 900)
            top.onLeaving()
            return
        }
        var gone = false
        val remove = { if (!gone) { gone = true; still(top); stage.removeView(top); if (stack.lastOrNull() === below) below.onShown() } }
        val out = if (top.corner > 0f) {
            // Let go of a back swipe: it keeps the shape the swipe gave it (smaller, rounded) and carries on the way
            // the thumb pushed it, fading as it goes, rather than swelling back first.
            val p = poseOf(top)
            Pose(x = (if (top.translationX >= 0f) 1f else -1f) * w * 0.22f, a = 0f, s = p.s * 0.96f, r = p.r, py = 0.5f)
        } else offstage(top.cameIn).let { if (top.cameIn == Way.RISE) Pose(y = it.y * 0.7f, a = 0f, s = 0.96f, r = it.r, py = 1f) else it }
        glide(top, Motion.leave(), out, done = remove)
        stage.postDelayed(remove, 600)
        still(below)
        below.visibility = View.VISIBLE
        glide(below, Motion.land(), Pose())
        top.onLeaving()
    }

    /** Back to the list (after saving a new login, say). */
    fun popTo(test: (Screen) -> Boolean) {
        while (stack.size > 1 && !test(stack.last())) {
            val top = stack.removeAt(stack.size - 1)
            still(top)
            stage.removeView(top)
            top.onLeaving()
        }
        stack.last().let { still(it); it.visibility = View.VISIBLE; put(it, Pose()); it.onShown() }
    }

    fun top(): Screen? = stack.lastOrNull()

    // Back that follows your finger: the top screen slides with the gesture, and lets go or settles back.
    private val backCallback = object : OnBackAnimationCallback {
        override fun onBackStarted(e: BackEvent) {}
        override fun onBackProgressed(e: BackEvent) {
            if (stack.size <= 1) return
            val top = stack.last()
            // Lowered: back only raises it, so the screen doesn't pull away.
            if (top.lowered() != null) return
            val p = e.progress
            if (top.glass) { top.backPull(p, e.swipeEdge == BackEvent.EDGE_LEFT); return }
            val d = resources.displayMetrics.density
            still(top)
            // Like Android's own back: the screen shrinks a little, rounds its corners and leans away from your thumb.
            top.pivotX = w / 2f; top.pivotY = top.height / 2f
            top.scaleX = 1f - 0.1f * p; top.scaleY = 1f - 0.1f * p
            top.translationX = (if (e.swipeEdge == BackEvent.EDGE_LEFT) 1f else -1f) * p * w * 0.06f
            top.corner = 30f * d * p
            stack[stack.size - 2].let {
                still(it)
                it.visibility = View.VISIBLE
                it.alpha = 1f
                it.translationX = 0f
                // It clears as you pull: frosted glass sharpening behind the screen you're pushing away.
                it.scaleX = 1f; it.scaleY = 1f
                Motion.frost(it, 1f - p)
            }
        }
        override fun onBackCancelled() {
            if (stack.size <= 1) return
            settleTop()
        }
        override fun onBackInvoked() {
            if (undo.showing && stack.size <= 1) undo.dismiss()
            val top = stack.lastOrNull() ?: return
            // The screen dealt with back itself (closed a sheet or a ring): it stays, so it settles back.
            if (top.closeOverlay() || top.raise() || top.onBack()) {
                if (stack.lastOrNull() === top) settleTop()
                return
            }
            if (stack.lastOrNull() === top) pop()
        }
    }

    /** The top screen slides back into place and the one below fades away again. */
    private fun settleTop() {
        val top = stack.lastOrNull() ?: return
        if (top.glass) { top.backSettle(); return }
        glide(top, Motion.settle(), Pose())
        if (stack.size >= 2) {
            val b = stack[stack.size - 2]
            glide(b, Motion.leave(), behind(top.cameIn)) {
                if (stack.contains(b) && stack.lastOrNull() !== b) b.visibility = View.INVISIBLE
            }
        }
    }

    fun hideKeyboard() {
        currentFocus?.let { v ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
        }
    }

    fun showKeyboard(v: View) {
        v.requestFocus()
        v.post { getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(v, 0) }
    }

    /** Redraws everything in new colours (a new font or palette), coming back to Settings. */
    fun recreateToSettings(page: SettingsPage) {
        reopenSettings = page
        root.postDelayed({ recreate() }, 220)
    }

    /** A short note in the undo pill's spot. */
    fun note(msg: String) = undo.note(msg)

    // ---- Files, photos and the camera, through the system's own pickers: no storage permission needed ----

    fun openFile(type: String = "*/*", onPicked: (Uri?) -> Unit) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type)
        launch(i, onPicked)
    }

    /** One photo, from Android's photo picker (Settings › Look › Colours from a photo). */
    fun pickPhoto(onPicked: (Uri?) -> Unit) = launch(Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*"), onPicked)

    fun openFolder(onPicked: (Uri?) -> Unit) {
        launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION), onPicked)
    }

    fun createFile(name: String, mime: String, onPicked: (Uri?) -> Unit) {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name)
        launch(i, onPicked)
    }

    fun launchOutside(i: Intent) {
        try { startActivity(i) } catch (e: Exception) { note("Couldn't open that") }
    }

    /** For an answer that comes back as an intent (Android's ringtone picker). */
    fun launchForData(i: Intent, cb: (Intent?) -> Unit) {
        val code = nextRequest++
        datas[code] = cb
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) {
            datas.remove(code)
            note("Couldn't open that")
        }
    }
    private val datas = HashMap<Int, (Intent?) -> Unit>()

    /** For things that need a result back (a permission page). */
    fun launchForResult(i: Intent, cb: (Boolean) -> Unit) {
        val code = nextRequest++
        pickers[code] = { cb(it != null) }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) {
            pickers.remove(code)
            cb(false)
        }
    }

    private fun launch(i: Intent, cb: (Uri?) -> Unit) {
        val code = nextRequest++
        pickers[code] = cb
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) {
            pickers.remove(code)
            note("Couldn't open the file picker")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        datas.remove(requestCode)?.let { cb -> cb(if (resultCode == RESULT_OK) data else null); return }
        val cb = pickers.remove(requestCode) ?: return
        cb(if (resultCode == RESULT_OK) (data?.data ?: Uri.EMPTY) else null)
    }

    /** Asks Android for a permission (the microphone, notifications); [cb] hears whether it's allowed. */
    fun ask(permission: String, cb: (Boolean) -> Unit) {
        if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) { cb(true); return }
        val code = nextRequest++
        asks[code] = cb
        requestPermissions(arrayOf(permission), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        asks.remove(requestCode)?.invoke(grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
}
