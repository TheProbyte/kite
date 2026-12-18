package com.theprobyte.browser

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri

/**
 * A site as an app on the home screen (hold the address: Add to home screen). Its icon is the site's mark as Kite
 * draws it (its touch icon when it has one); tapped, it opens as an app of its own ([AppActivity]): its own window and
 * place in Recents with its name and mark, the page alone, no address or tabs. Nothing leaves the phone: the launcher
 * keeps the address and the picture.
 */
object WebApps {
    const val EXTRA = "com.theprobyte.browser.APP"
    const val NAME = "com.theprobyte.browser.APP_NAME"
    private const val SIZE = 192

    fun can(ctx: Context) = ctx.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported == true

    /** Asks the launcher to pin [t]'s site; false if it can't. The launcher shows its own confirm. */
    fun add(ctx: Context, t: Tab): Boolean {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        if (!sm.isRequestPinShortcutSupported || t.blank || t.isPrivate) return false
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        MarkArt(SIZE / 48f).draw(Canvas(bmp), RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), SIZE * 0.24f, t.icon, t.url, t.title)
        val short = t.label ?: Address.shortName(t.title, t.url).ifEmpty { Address.host(t.url) }
        val info = ShortcutInfo.Builder(ctx, "site:" + Address.host(t.url))
            .setShortLabel(short)
            .setLongLabel(t.name)
            .setIcon(Icon.createWithBitmap(bmp))
            .setIntent(opens(ctx, t.url, short))
            .build()
        return try { sm.requestPinShortcut(info, null) } catch (_: Exception) { false }
    }

    /** What a site's icon on the home screen opens: [AppActivity], one window per address. */
    fun opens(ctx: Context, url: String, name: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url), ctx, AppActivity::class.java)
            .putExtra(EXTRA, true)
            .putExtra(NAME, name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Icons added before sites opened as apps of their own opened in Kite: they're pointed at their own window now. */
    fun repoint(ctx: Context) {
        val sm = ctx.getSystemService(ShortcutManager::class.java) ?: return
        try {
            val old = sm.pinnedShortcuts.filter { it.id.startsWith("site:") && it.intent?.component?.className == MainActivity::class.java.name }
            if (old.isEmpty()) return
            sm.updateShortcuts(old.mapNotNull { s ->
                val url = s.intent?.dataString ?: return@mapNotNull null
                ShortcutInfo.Builder(ctx, s.id).setIntent(opens(ctx, url, s.shortLabel?.toString() ?: Address.host(url))).build()
            })
        } catch (_: Exception) { }
    }
}

/**
 * A site from the home screen, as an app: its page fills the window between the phone's bars (coloured as the page's
 * own theme-color), with no dock, line or tabs. Back goes back through its pages, then out to the home screen, as an
 * app does. A link that opens a new window goes to Kite (the same site's stays here); asking for the camera, the
 * microphone or where you are goes through the pill as in Kite; downloads go to Downloads. Each address is its own
 * task (`documentLaunchMode="intoExisting"`), named and marked as the site in Recents.
 */
class AppActivity : android.app.Activity(), WebHost {
    private lateinit var root: android.widget.FrameLayout
    private lateinit var full: android.widget.FrameLayout
    private lateinit var undo: UndoPill
    private var tab: Tab? = null
    private var fullCb: android.webkit.WebChromeClient.CustomViewCallback? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var nextRequest = 1
    private val datas = HashMap<Int, (Intent?) -> Unit>()
    private val asks = HashMap<Int, (Boolean) -> Unit>()
    private var name = ""
    private var tone = 0

    private val back = android.window.OnBackInvokedCallback {
        val w = tab?.web
        when {
            full.visibility == android.view.View.VISIBLE -> fullScreenEnds()
            w != null && w.canGoBack() -> w.goBack()
            else -> moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = KiteApp.prefs(this)
        Retro.pureBlack(prefs.pureBlack)
        Retro.applyRing(if (prefs.wallColors) WallPalette.read(this) else null)
        Fonts.init(this)
        Trackers.load(this)
        val url = intent.dataString?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        if (url == null) { finish(); return }
        name = intent.getStringExtra(WebApps.NAME)?.takeIf { it.isNotBlank() } ?: Address.host(url)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Retro.BG))
        window.setDecorFitsSystemWindows(false)
        window.isNavigationBarContrastEnforced = false
        window.isStatusBarContrastEnforced = false
        root = android.widget.FrameLayout(this)
        root.setBackgroundColor(Retro.BG)
        val t = Tabs.make(url, name)
        tab = t
        val w = Web.make(this, t, this)
        t.web = w
        root.addView(w, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        full = android.widget.FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK); visibility = android.view.View.GONE }
        root.addView(full, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        undo = UndoPill(this)
        root.addView(undo, android.widget.FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL))
        // The page sits between the phone's bars (and above the keyboard); the bars show the page's colour.
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            android.view.WindowInsets.CONSUMED
        }
        setContentView(root)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, back)
        mark()
        // Screenshots only: a made-up site drawn from words, never fetched.
        val demo = DemoPages.html(url)
        if (demo != null) w.loadDataWithBaseURL(url, demo, "text/html", "utf-8", url) else w.loadUrl(url)
    }

    override fun onResume() { super.onResume(); tab?.web?.onResume() }
    override fun onPause() {
        super.onPause()
        tab?.web?.onPause()
        android.webkit.CookieManager.getInstance().flush()
    }
    override fun onDestroy() {
        tab?.web?.let { root.removeView(it); it.destroy() }
        tab?.web = null
        super.onDestroy()
    }

    /** Its name, mark and colour in Recents. */
    private fun mark() {
        val t = tab ?: return
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        MarkArt(size / 48f).draw(android.graphics.Canvas(bmp), RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.24f, t.icon, t.url, t.title)
        // The Builder takes only an icon from Kite's resources; the drawn mark goes through the older form.
        @Suppress("DEPRECATION")
        setTaskDescription(android.app.ActivityManager.TaskDescription(name, bmp, (if (tone != 0) tone else Retro.BG) or (0xff shl 24)))
    }

    /** The page's own colour behind the phone's bars, icons dark over a light one. */
    private fun colour(c: Int) {
        tone = c
        root.setBackgroundColor(if (c != 0) c else Retro.BG)
        val light = c != 0 && android.graphics.Color.luminance(c) > 0.55f
        window.insetsController?.setSystemBarsAppearance(
            if (light) android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        mark()
    }

    override fun progressed(t: Tab) {}
    override fun started(t: Tab) { t.web?.let { Web.apply(it, t, KiteApp.prefs(this)) } }
    override fun finished(t: Tab) {
        val dark = KiteApp.prefs(this).darkPages
        t.web?.evaluateJavascript("(function(){var m=document.querySelector('meta[name=\"theme-color\"]');return m?m.content:'';})()") { v ->
            val read = try { android.graphics.Color.parseColor(v.trim('"').trim()) } catch (e: Exception) { 0 }
            val c = if (read != 0 && dark && android.graphics.Color.luminance(read) > 0.5f) 0 else read
            if (c != tone) colour(c)
        }
    }
    override fun titled(t: Tab) {}
    override fun iconed(t: Tab) { mark() }
    override fun blockedMore(t: Tab) { KiteApp.prefs(this).blockedOne() }

    /** A new window: the same site's opens here, anything else in Kite. */
    override fun opensTab(from: Tab, msg: android.os.Message): Boolean {
        val catcher = android.webkit.WebView(this)
        var done = false
        fun went(u: Uri) {
            if (done) return
            done = true
            main.post { catcher.destroy() }
            val s = u.scheme?.lowercase()
            if (s != "http" && s != "https") return
            if (Address.site(Address.host(u.toString())) == Address.site(Address.host(from.url))) from.web?.loadUrl(u.toString())
            else handOut(from, Intent(Intent.ACTION_VIEW, u, this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        catcher.webViewClient = object : android.webkit.WebViewClient() {
            override fun shouldOverrideUrlLoading(v: android.webkit.WebView, r: android.webkit.WebResourceRequest): Boolean { went(r.url); return true }
            override fun onPageStarted(v: android.webkit.WebView, url: String, favicon: android.graphics.Bitmap?) {
                if (url != "about:blank") { v.stopLoading(); went(Uri.parse(url)) }
            }
        }
        (msg.obj as? android.webkit.WebView.WebViewTransport)?.webView = catcher
        msg.sendToTarget()
        return true
    }

    override fun closes(t: Tab) { moveTaskToBack(true) }

    override fun handOut(t: Tab, i: Intent): Boolean = try {
        startActivity(i)
        true
    } catch (e: Exception) {
        if (i.action == Intent.ACTION_VIEW && i.data?.scheme?.startsWith("http") != true) undo.note("No app here opens that link")
        false
    }

    override fun pickFiles(cb: android.webkit.ValueCallback<Array<Uri>>, params: android.webkit.WebChromeClient.FileChooserParams): Boolean {
        val i = try { params.createIntent() } catch (e: Exception) { null }
        if (i == null) { cb.onReceiveValue(null); return true }
        val code = nextRequest++
        datas[code] = { data -> cb.onReceiveValue(if (data == null) null else android.webkit.WebChromeClient.FileChooserParams.parseResult(RESULT_OK, data)) }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, code)
        } catch (e: Exception) { datas.remove(code)?.invoke(null); undo.note("Couldn't open the file picker") }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        datas.remove(requestCode)?.invoke(if (resultCode == RESULT_OK) data else null)
    }

    override fun fullScreen(v: android.view.View, cb: android.webkit.WebChromeClient.CustomViewCallback) {
        if (full.visibility == android.view.View.VISIBLE) { cb.onCustomViewHidden(); return }
        fullCb = cb
        full.addView(v, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        full.visibility = android.view.View.VISIBLE
        window.insetsController?.let {
            it.hide(android.view.WindowInsets.Type.systemBars())
            it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun fullScreenEnds() {
        if (full.visibility != android.view.View.VISIBLE) return
        full.removeAllViews()
        full.visibility = android.view.View.GONE
        window.insetsController?.show(android.view.WindowInsets.Type.systemBars())
        fullCb?.onCustomViewHidden()
        fullCb = null
    }

    /** As in Kite: allowed here before (and still by Android), it may; else the pill asks, then Android. Unanswered is no. */
    override fun asks(t: Tab, what: String, allow: () -> Unit, deny: () -> Unit) {
        val pageHost = Address.host(t.url)
        val perms = Asking.perms(what)
        val keys = Asking.keys(what)
        val granted = { perms.all { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED } }
        if (pageHost.isNotEmpty() && Sites.of(this, pageHost).allowed.containsAll(keys) && granted()) { allow(); return }
        var answered = false
        undo.show("${pageHost.ifEmpty { "This page" }} wants $what", "Allow", Retro.TEAL, forMs = 12_000L) {
            answered = true
            askAll(perms) { ok ->
                if (ok) {
                    allow()
                    if (pageHost.isNotEmpty()) {
                        val s = Sites.of(this, pageHost)
                        s.allowed.addAll(keys)
                        Sites.keep(this, pageHost, s)
                    }
                } else { deny(); undo.note("Android didn't allow it, so the page can't have it") }
            }
        }
        main.postDelayed({ if (!answered) { answered = true; deny() } }, 12_500L)
    }

    private fun askAll(perms: List<String>, done: (Boolean) -> Unit) {
        if (perms.isEmpty()) { done(true); return }
        val p = perms[0]
        if (checkSelfPermission(p) == android.content.pm.PackageManager.PERMISSION_GRANTED) { askAll(perms.drop(1), done); return }
        val code = nextRequest++
        asks[code] = { ok -> if (!ok) done(false) else askAll(perms.drop(1), done) }
        requestPermissions(arrayOf(p), code)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        asks.remove(requestCode)?.invoke(grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun download(t: Tab, url: String, agent: String, disposition: String?, mime: String?) {
        if (PageFiles.handles(url)) {
            val w = t.web ?: return
            undo.note("Saving it to Downloads")
            PageFiles.save(this, w, url, disposition, mime) { n, why -> undo.note(if (n == null) why ?: "That download couldn't be saved" else "Saved ${PageFiles.short(n)} to Downloads") }
            return
        }
        if (!url.startsWith("http")) { undo.note("Kite can't save that kind of download yet"); return }
        val n = PageFiles.fetch(this, url, agent, disposition, mime, t.url)
        undo.note(if (n != null) "Saving ${PageFiles.short(n)} to Downloads" else "That download couldn't start")
    }
}
