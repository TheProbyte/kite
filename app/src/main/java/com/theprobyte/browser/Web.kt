package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.MotionEvent
import android.view.View
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream

/** What a tab's WebView tells the browser screen. */
interface WebHost {
    fun progressed(t: Tab)
    fun started(t: Tab)
    fun finished(t: Tab)
    /** The page has drawn its first picture of itself. */
    fun painted(t: Tab) {}
    fun titled(t: Tab)
    fun iconed(t: Tab)
    fun blockedMore(t: Tab)
    fun opensTab(from: Tab, msg: Message): Boolean
    fun closes(t: Tab)
    fun pickFiles(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun fullScreen(v: View, cb: WebChromeClient.CustomViewCallback)
    fun fullScreenEnds()
    fun asks(t: Tab, what: String, allow: () -> Unit, deny: () -> Unit)
    fun handOut(t: Tab, i: Intent): Boolean
    fun download(t: Tab, url: String, agent: String, disposition: String?, mime: String?)
}

/**
 * A tab's WebView that notices a pull past the top of a page: only once the page itself has nothing left to
 * scroll there (Chromium hands Kite the overscroll only when the page didn't take the touch), it follows the
 * finger down ([onPull], in pixels) and says how far it went when let go ([onLetGo]).
 */
class KiteWeb(ctx: Context) : WebView(ctx) {
    companion object {
        /**
         * How much of the page's foot Kite's line covers (the navigation bar with it), told to the page as the screen's
         * safe area. A site that keeps its own bar pinned to the bottom clear of a phone's home bar (`env(safe-area-inset-bottom)`)
         * then sits it above the line; every other page still runs right to the bottom, with no gap.
         */
        var foot = 0
        private const val QUOTE = 0x4b17f
        /** How long a finger rests before it's a mouse over the spot (well short of a hold). */
        private const val HOVER_MS = 260L
    }

    override fun dispatchApplyWindowInsets(insets: android.view.WindowInsets): android.view.WindowInsets {
        // A page sits below the status bar (never under it): nothing for it to keep clear at its top.
        val nav = insets.getInsets(android.view.WindowInsets.Type.navigationBars())
        val b = maxOf(nav.bottom, foot)
        val cut = insets.displayCutout
        val safe = android.graphics.Insets.of(cut?.safeInsetLeft ?: 0, 0, cut?.safeInsetRight ?: 0, maxOf(cut?.safeInsetBottom ?: 0, b))
        val bars = insets.getInsets(android.view.WindowInsets.Type.statusBars())
        val out = android.view.WindowInsets.Builder(insets)
            .setInsets(android.view.WindowInsets.Type.statusBars(), android.graphics.Insets.of(bars.left, 0, bars.right, bars.bottom))
            .setInsets(android.view.WindowInsets.Type.navigationBars(), android.graphics.Insets.of(nav.left, nav.top, nav.right, b))
            .setDisplayCutout(android.view.DisplayCutout(safe, cut?.boundingRectLeft, cut?.boundingRectTop, cut?.boundingRectRight, cut?.boundingRectBottom))
            .build()
        return super.dispatchApplyWindowInsets(out)
    }

    /**
     * The page's top melting up into the black status bar above it (the browser's own pages): drawn with the page itself,
     * held at the top of what shows as it scrolls, so it goes wherever the page goes and is in every picture of it.
     */
    var fadesTop = false
        set(v) { if (field != v) { field = v; invalidate() } }
    private val fadePaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply { color = android.graphics.Color.BLACK }
    private val fadeAt = android.graphics.RectF()

    override fun onDrawForeground(c: android.graphics.Canvas) {
        super.onDrawForeground(c)
        if (!fadesTop || width == 0) return
        // Drawn where the page's content is scrolled to: held at the top of what shows.
        val x = scrollX.toFloat()
        val y = scrollY.toFloat()
        fadeAt.set(x, y, x + width, y + TopFade.SOFT_DP * resources.displayMetrics.density)
        c.drawBitmap(TopFade.fade, null, fadeAt, fadePaint)
    }

    /** Kite's end of the line to Blockout studio's page ([Room]), while that's the page. */
    var room: android.webkit.WebMessagePort? = null
    override fun onPause() { Room.stop(this); super.onPause() }
    override fun onDetachedFromWindow() { Room.stop(this); super.onDetachedFromWindow() }
    override fun destroy() { Room.stop(this); super.destroy() }

    var pullable = false
    var onPull: ((Float) -> Unit)? = null
    var onLetGo: ((Float) -> Unit)? = null
    private var pulled = 0f
    private var lastY = 0f
    private var touching = false
    /** Set while Notes is on the phone: words picked on the page get Send to Notes in their menu. */
    var onQuote: ((String) -> Unit)? = null

    // The page's own menu for picked words (Copy, Share, Select all…), with Send to Notes added.
    override fun startActionMode(callback: android.view.ActionMode.Callback?, type: Int): android.view.ActionMode? {
        val inner = callback as? android.view.ActionMode.Callback2
        if (inner == null || type != android.view.ActionMode.TYPE_FLOATING || onQuote == null) return super.startActionMode(callback, type)
        return super.startActionMode(Quoting(inner), type)
    }

    private inner class Quoting(private val inner: android.view.ActionMode.Callback2) : android.view.ActionMode.Callback2() {
        override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
            val ok = inner.onCreateActionMode(mode, menu)
            if (onQuote != null && menu.findItem(QUOTE) == null) menu.add(android.view.Menu.NONE, QUOTE, 2, "Send to Notes")
            return ok
        }
        override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = inner.onPrepareActionMode(mode, menu)
        override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
            if (item.itemId != QUOTE) return inner.onActionItemClicked(mode, item)
            evaluateJavascript("(function(){var s=window.getSelection();return s?s.toString():''})()") { r ->
                val words = try { org.json.JSONArray("[$r]").optString(0) } catch (e: Exception) { "" }
                onQuote?.invoke(words.trim())
            }
            mode.finish()
            return true
        }
        override fun onDestroyActionMode(mode: android.view.ActionMode) = inner.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: android.view.ActionMode, view: View, out: android.graphics.Rect) = inner.onGetContentRect(mode, view, out)
    }


    // ---- Hover, without a mouse (Desktop site) ----
    // A computer's page keeps things hidden until a mouse is over them (a picture's buttons, a menu). Here a finger resting
    // a moment is that mouse: the page is told the pointer is there, through Android's own mouse events (no script), and
    // let go then it doesn't count as a tap, so what showed stays to be tapped. A quick tap is a tap; held on, a hold.

    /** Set for a page shown as the computer's version. */
    var hovers = false
    private val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop
    private val holdMs = android.view.ViewConfiguration.getLongPressTimeout().toLong()
    private var downX = 0f
    private var downY = 0f
    private var still = true
    private var hovered = false
    private val hoverNow = Runnable {
        if (touching && still && pulled == 0f) { hovered = true; hover(downX, downY); Buzz.buzz(this, Buzz.Kind.SOFT) }
    }

    /** The page told a mouse is over ([x], [y]). */
    private fun hover(x: Float, y: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
        val at = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y })
        for (a in intArrayOf(MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE)) {
            val ev = MotionEvent.obtain(now, now, a, 1, props, at, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_MOUSE, 0)
            dispatchGenericMotionEvent(ev)
            ev.recycle()
        }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (hovers) when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; still = true; hovered = false
                removeCallbacks(hoverNow); postDelayed(hoverNow, HOVER_MS)
            }
            MotionEvent.ACTION_MOVE -> if (still && (kotlin.math.abs(e.x - downX) > slop || kotlin.math.abs(e.y - downY) > slop)) {
                still = false; removeCallbacks(hoverNow)
            }
            MotionEvent.ACTION_POINTER_DOWN -> { still = false; removeCallbacks(hoverNow) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hoverNow)
                if (e.actionMasked == MotionEvent.ACTION_UP && hovered && still && e.eventTime - e.downTime < holdMs) {
                    // Rested, not held: the touch is called off (no tap), and the mouse stays where the finger was.
                    touching = false
                    val c = MotionEvent.obtain(e); c.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(c); c.recycle()
                    hover(e.x, e.y)
                    hovered = false
                    return true
                }
                hovered = false
            }
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touching = true; pulled = 0f; lastY = e.y }
            MotionEvent.ACTION_MOVE -> {
                if (pulled > 0f) {
                    pulled = (pulled + e.y - lastY).coerceAtLeast(0f)
                    onPull?.invoke(pulled)
                }
                lastY = e.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (pulled > 0f) { pulled = 0f; onPull?.invoke(0f) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                if (pulled > 0f) {
                    val p = if (e.actionMasked == MotionEvent.ACTION_UP) pulled else 0f
                    pulled = 0f
                    onLetGo?.invoke(p)
                }
            }
        }
        return super.dispatchTouchEvent(e)
    }

    override fun overScrollBy(dx: Int, dy: Int, sx: Int, sy: Int, rx: Int, ry: Int, mx: Int, my: Int, isTouch: Boolean): Boolean {
        if (pullable && isTouch && touching && pulled == 0f && dy < 0 && sy <= 0) {
            pulled = -dy.toFloat()
            onPull?.invoke(pulled)
        }
        return super.overScrollBy(dx, dy, sx, sy, rx, ry, mx, my, isTouch)
    }
}

/** Makes each tab's WebView, set up the same way every time. */
object Web {
    /** Whether [t] asks for the computer's version of its page (the tab's switch, or This site's always). */
    fun desktop(ctx: Context, t: Tab, url: String = t.url): Boolean = t.desktop || Sites.of(ctx, Address.host(url)).desktop

    /** The widths Desktop site can lay a page out at (This site's Page width), and the usual one. */
    val WIDTHS = intArrayOf(980, 1100, 1280, 1440)
    const val USUAL = 1100

    /** The width [url]'s site is laid out at with Desktop site. */
    fun width(ctx: Context, url: String): Int = Sites.of(ctx, Address.host(url)).width.takeIf { it in WIDTHS } ?: USUAL

    /**
     * Desktop site, beyond the computer's name for itself: a page laid out for any width gets a computer's ([width] px,
     * shown whole and zoomed out, as a computer would), and it isn't told the screen is touched. Kept up as the page
     * changes its own viewport; run again with another width, the page is laid out again at that one, in place.
     */
    fun wide(width: Int): String = "(function(){window.__kiteWideC='width=$width';if(window.__kiteWide){window.__kiteWide();return}" +
        "function fix(){var c=window.__kiteWideC;var h=document.head||document.documentElement;if(!h)return;var m=document.querySelector('meta[name=viewport]');" +
        "if(!m){m=document.createElement('meta');m.name='viewport';h.appendChild(m);}if(m.content!==c)m.content=c;}" +
        "window.__kiteWide=fix;fix();try{new MutationObserver(fix).observe(document.head||document.documentElement,{childList:true,subtree:true,attributes:true,attributeFilter:['content']});}catch(e){}" +
        "try{Object.defineProperty(navigator,'maxTouchPoints',{get:function(){return 0}});}catch(e){}" +
        "try{Object.defineProperty(navigator,'userAgentData',{get:function(){return undefined}});}catch(e){}})()"

    /** Desktop Chrome, for Desktop site. */
    private const val DESKTOP = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private var mobileAgent: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun make(ctx: Context, t: Tab, host: WebHost): KiteWeb {
        val w = KiteWeb(ctx)
        val prefs = KiteApp.prefs(ctx)
        w.setBackgroundColor(Retro.BG)
        // The tab on screen gets the phone's attention; one out of sight gives it up (Android may let it rest).
        w.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
        w.isVerticalScrollBarEnabled = false
        w.overScrollMode = View.OVER_SCROLL_NEVER
        val s = w.settings
        if (mobileAgent == null) mobileAgent = s.userAgentString
        s.javaScriptEnabled = true
        s.domStorageEnabled = true
        s.setSupportMultipleWindows(true)
        s.javaScriptCanOpenWindowsAutomatically = false
        s.mediaPlaybackRequiresUserGesture = true
        s.builtInZoomControls = true
        s.displayZoomControls = false
        s.loadWithOverviewMode = true
        s.useWideViewPort = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.setGeolocationEnabled(true)
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        // A private tab or a peek reads nothing kept from before.
        if (!t.remembers) s.cacheMode = WebSettings.LOAD_NO_CACHE
        apply(w, t, prefs)
        CookieManager.getInstance().setAcceptCookie(true)

        val told = java.util.concurrent.atomic.AtomicBoolean()
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                val url = r.url
                val scheme = url.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https") {
                    // Going to another site: what you set for it (desktop, text size, cookies) before it loads.
                    if (r.isForMainFrame) apply(view, t, KiteApp.prefs(view.context), url.toString())
                    return false
                }
                if (scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
                // Another kind of link (a map, a call, mail, an app's page): only after a tap, handed to its app.
                if (!r.hasGesture() && !r.isRedirect) return true
                if (scheme == "intent") {
                    val i = try { Intent.parseUri(url.toString(), Intent.URI_INTENT_SCHEME) } catch (e: Exception) { null } ?: return true
                    i.addCategory(Intent.CATEGORY_BROWSABLE)
                    i.component = null
                    i.selector = null
                    if (host.handOut(t, i)) return true
                    i.getStringExtra("browser_fallback_url")?.takeIf { it.startsWith("http") }?.let { view.loadUrl(it) }
                    return true
                }
                host.handOut(t, Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
                return true
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                // Another site: its icon is its own (the last site's big one doesn't stay).
                if (Address.site(Address.host(url)) != Address.site(t.pageHost)) t.icon = null
                t.url = url
                t.pageHost = Address.host(url)
                (view as? KiteWeb)?.let { Room.stop(it); it.room = null }
                t.blocked = 0
                t.tint = 0
                if (favicon != null) t.icon = favicon
                host.started(t)
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                // A file the page makes and offers as a download lasts long enough to be saved.
                if (url.startsWith("http")) view.evaluateJavascript(PageFiles.KEEP, null)
                // As early as the page can be reached: a computer's width for Desktop site.
                if (desktop(view.context, t, url)) view.evaluateJavascript(wide(width(view.context, url)), null)
                host.painted(t)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (url.startsWith("http")) view.evaluateJavascript(PageFiles.KEEP, null)
                if (desktop(view.context, t, url)) view.evaluateJavascript(wide(width(view.context, url)), null)
                t.url = url
                if (!view.title.isNullOrEmpty()) t.title = view.title!!
                (view as? KiteWeb)?.let { Room.offer(it, t, host, url) }
                host.finished(t)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (!isReload) {
                    t.url = url
                    t.pageHost = Address.host(url)
                    if (t.remembers) Store.visit(view.context, url, view.title)
                    else if (t.isPrivate) Private.went(view.context, url)
                }
            }

            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                // On WebView's own thread: only what's kept in fields is read here.
                if (r.isForMainFrame || !blocking) return null
                val h = r.url.host ?: return null
                if (!Trackers.blocks(h, t.pageHost)) return null
                t.blocked++
                // A page asking for a hundred trackers tells the main thread once a frame, not a hundred times.
                if (told.compareAndSet(false, true)) view.postOnAnimation { told.set(false); host.blockedMore(t) }
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) { t.progress = p; host.progressed(t) }
            override fun onReceivedTitle(view: WebView, title: String?) {
                if (title.isNullOrBlank()) return
                t.title = title
                if (t.remembers) view.url?.let { Store.titled(view.context, it, title) }
                host.titled(t)
            }
            override fun onReceivedTouchIconUrl(view: WebView, url: String?, precomposed: Boolean) {
                // The site's big icon, for a sharp logo on its tile (its own site only; never private).
                val page = view.url ?: return
                if (url == null || !t.remembers) return
                if ((t.icon?.width ?: 0) >= 96) return
                TouchIcons.fetch(url, page) { b ->
                    if ((t.icon?.width ?: 0) >= b.width) return@fetch
                    t.icon = b
                    Store.iconFor(view.context, page, b)
                    host.iconed(t)
                }
            }

            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                if (icon == null) return
                // A small favicon never replaces a big icon already got.
                if ((t.icon?.width ?: 0) > icon.width) return
                t.icon = icon
                if (t.remembers) view.url?.let { Store.iconFor(view.context, it, icon) }
                host.iconed(t)
            }
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, msg: Message): Boolean {
                // Only a link you tapped opens a new tab; a page can't open them by itself.
                if (!isUserGesture) return false
                return host.opensTab(t, msg)
            }
            override fun onCloseWindow(window: WebView) = host.closes(t)
            override fun onShowFileChooser(view: WebView, cb: ValueCallback<Array<Uri>>, params: FileChooserParams) = host.pickFiles(cb, params)
            override fun onShowCustomView(v: View, cb: CustomViewCallback) = host.fullScreen(v, cb)
            override fun onHideCustomView() = host.fullScreenEnds()
            override fun onPermissionRequest(r: PermissionRequest) {
                val wants = r.resources.filter { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE }
                if (wants.isEmpty()) { r.deny(); return }
                val what = when {
                    wants.size == 2 -> "your camera and microphone"
                    wants[0] == PermissionRequest.RESOURCE_VIDEO_CAPTURE -> "your camera"
                    else -> "your microphone"
                }
                host.asks(t, what, { r.grant(wants.toTypedArray()) }, { r.deny() })
            }
            override fun onGeolocationPermissionsShowPrompt(origin: String, cb: GeolocationPermissions.Callback) {
                host.asks(t, "where you are", { cb.invoke(origin, true, false) }, { cb.invoke(origin, false, false) })
            }
            override fun getDefaultVideoPoster(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        }

        w.setDownloadListener { url, agent, disposition, mime, _ -> host.download(t, url, agent, disposition, mime) }
        return w
    }

    /** Whether trackers are kept away now (read on WebView's thread). */
    @Volatile var blocking = true

    /**
     * Settings that can change while a tab is open: text size, dark pages, cookies, desktop; what you set for
     * the site of [url] (or the tab's own page) in This site goes over Settings'.
     */
    fun apply(w: WebView, t: Tab, prefs: Prefs, url: String = t.url) {
        val site = Sites.of(w.context, Address.host(url))
        val s = w.settings
        s.textZoom = (prefs.textZoom + site.zoom).coerceIn(50, 250)
        s.isAlgorithmicDarkeningAllowed = prefs.darkPages
        val agent = if (t.desktop || site.desktop) DESKTOP else mobileAgent
        (w as? KiteWeb)?.hovers = t.desktop || site.desktop
        if (s.userAgentString != agent) s.userAgentString = agent
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, site.cookies ?: prefs.thirdPartyCookies)
        blocking = prefs.blockTrackers
    }
}
