package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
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

/** Makes each tab's WebView, set up the same way every time. */
object Web {
    /** Desktop Chrome, for Desktop site. */
    private const val DESKTOP = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private var mobileAgent: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun make(ctx: Context, t: Tab, host: WebHost): WebView {
        val w = WebView(ctx)
        val prefs = KiteApp.prefs(ctx)
        w.setBackgroundColor(Retro.BG)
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
        apply(w, t, prefs)
        CookieManager.getInstance().setAcceptCookie(true)

        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest): Boolean {
                val url = r.url
                val scheme = url.scheme?.lowercase() ?: return false
                if (scheme == "http" || scheme == "https" || scheme == "about" || scheme == "data" || scheme == "blob" || scheme == "javascript") return false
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
                t.url = url
                t.pageHost = Address.host(url)
                t.blocked = 0
                t.tint = 0
                if (favicon != null) t.icon = favicon
                host.started(t)
            }

            override fun onPageFinished(view: WebView, url: String) {
                t.url = url
                if (!view.title.isNullOrEmpty()) t.title = view.title!!
                host.finished(t)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (!isReload) {
                    t.url = url
                    t.pageHost = Address.host(url)
                    Store.visit(view.context, url, view.title)
                }
            }

            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                // On WebView's own thread: only what's kept in fields is read here.
                if (r.isForMainFrame || !blocking) return null
                val h = r.url.host ?: return null
                if (!Trackers.blocks(h, t.pageHost)) return null
                t.blocked++
                view.post { host.blockedMore(t) }
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) { t.progress = p; host.progressed(t) }
            override fun onReceivedTitle(view: WebView, title: String?) {
                if (title.isNullOrBlank()) return
                t.title = title
                view.url?.let { Store.titled(view.context, it, title) }
                host.titled(t)
            }
            override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
                if (icon == null) return
                t.icon = icon
                view.url?.let { Store.iconFor(view.context, it, icon) }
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

    /** Settings that can change while a tab is open: text size, dark pages, cookies, desktop. */
    fun apply(w: WebView, t: Tab, prefs: Prefs) {
        val s = w.settings
        s.textZoom = prefs.textZoom
        s.isAlgorithmicDarkeningAllowed = prefs.darkPages
        s.userAgentString = if (t.desktop) DESKTOP else mobileAgent
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, prefs.thirdPartyCookies)
        blocking = prefs.blockTrackers
    }
}
