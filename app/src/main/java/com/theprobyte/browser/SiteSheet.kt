package com.theprobyte.browser

import android.content.Intent
import android.net.Uri
import android.os.Message
import android.view.Gravity
import android.view.View
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import android.widget.LinearLayout

/**
 * This site (the menu, on a page): what Kite remembers for the site you're on, changed in place. Its text
 * size, always the desktop site, other sites' cookies on it, what it may use without asking again, things you
 * hid on it, and, held, forgetting it altogether (signed out, its storage and its history gone).
 */
class SiteSheet(private val browser: BrowserScreen, private val t: Tab) : Sheet(browser.context, {}) {
    private val prefs = KiteApp.prefs(context)
    private val host = Address.host(t.url)
    private val site = Sites.of(context, host)
    private val name = Address.site(host).ifEmpty { host }
    /** Something changed that the page only shows once it loads again. */
    private var reloadOnClose = false

    init {
        val head = Ui.hbox(context)
        head.gravity = Gravity.CENTER_VERTICAL
        val tile = SiteTile(context, 44f)
        tile.set(t.url, t.icon, t.title)
        head.addView(tile)
        val words = Ui.vbox(context)
        words.addView(Ui.text(context, name, 19f, Fonts.display, Retro.INK).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        val secure = Address.secure(t.url)
        words.addView(Ui.text(context, if (secure) "Secure connection" else "Not secure: what you send can be read on the way", 13f, Fonts.body,
            if (secure) Retro.TEAL else Retro.BRICK))
        head.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        body.addView(head, Ui.lp(bottom = (6 * d).toInt()))

        val zooms = listOf(-15, 0, 15, 30)
        body.addView(Ui.pillsRow(context, "Text size here", listOf("Smaller", "As set", "Bigger", "Biggest"), zooms.indexOf(site.zoom).let { if (it < 0) 1 else it }) { i ->
            site.zoom = zooms[i]
            keep()
        })
        // How wide the computer's version is laid out: changed live, so you can see which suits the site.
        val widths = Web.WIDTHS.toList()
        val widthRow = Ui.pillsRow(context, "Page width with Desktop site", widths.map { "$it" },
            widths.indexOf(Web.width(context, t.url)).coerceAtLeast(0)) { i ->
            site.width = if (widths[i] == Web.USUAL) 0 else widths[i]
            keep()
            if (Web.desktop(context, t)) t.web?.evaluateJavascript(Web.wide(widths[i]), null)
        }
        widthRow.visibility = if (site.desktop || t.desktop) View.VISIBLE else View.GONE
        body.addView(Ui.row(context, "Desktop site", "Always ask $name for the computer's version",
            Toggle(context, site.desktop) { v -> site.desktop = v; keep(); reloadOnClose = true; widthRow.visibility = if (v || t.desktop) View.VISIBLE else View.GONE }))
        body.addView(widthRow)
        if (prefs.hideDock) body.addView(Ui.row(context, "Room for its bar", "For a bar at the foot of $name that sits under the line: its page ends just above it",
            Toggle(context, site.room) { v -> site.room = v; keep(); browser.fitStage() }))
        body.addView(Ui.row(context, "Other sites' cookies", "Some sign-ins need them. ${if (prefs.thirdPartyCookies) "On" else "Off"} everywhere else",
            Toggle(context, site.cookies ?: prefs.thirdPartyCookies) { v -> site.cookies = if (v == prefs.thirdPartyCookies) null else v; keep(); reloadOnClose = true }))
        if (site.allowed.isNotEmpty()) {
            val what = site.allowed.joinToString(" and ") { if (it == "location") "where you are" else "your $it" }
            body.addView(Ui.row(context, "May use $what", "Without asking. Tap to be asked again") {
                val was = site.allowed.toSet()
                site.allowed.clear(); keep()
                browser.host.undo.show("$name will ask again") { site.allowed.addAll(was); keep() }
                close()
            })
        }
        body.addView(Ui.row(context, "Hide something", "Tap what's in the way (a sign-up bar, a chat bubble) and it stays hidden here") {
            close()
            browser.startPick()
        })
        if (site.hidden.isNotEmpty()) {
            val n = site.hidden.size
            body.addView(Ui.row(context, "$n thing${if (n == 1) "" else "s"} hidden here", "Tap to show ${if (n == 1) "it" else "them"} again") {
                val was = ArrayList(site.hidden)
                site.hidden.clear(); keep()
                browser.tidy(t)
                t.web?.evaluateJavascript(PageTidy.unhide(was), null)
                browser.host.undo.show("Shown again on $name") { site.hidden.addAll(was); keep(); browser.tidy(t) }
                close()
            })
        }
        if (site.prompts.isNotEmpty()) {
            val n = site.prompts.size
            body.addView(Ui.row(context, "$n recent prompt${if (n == 1) "" else "s"} kept here", "From Write it here. Tap to forget ${if (n == 1) "it" else "them"}") {
                val was = ArrayList(site.prompts)
                site.prompts.clear(); keep()
                browser.host.undo.show("Prompts forgotten") { site.prompts.addAll(was); keep() }
                close()
            })
        }
        body.addView(HoldPill(context, "Hold to forget $name", Retro.BRICK, 900L, { browser.host.note(it) }) {
            Buzz.buzz(this, Buzz.Kind.CONFIRM)
            Sites.forget(context, host)
            Forget.site(context, host) { t.web?.reload() }
            browser.host.note("$name forgotten: signed out, its storage and history gone")
            close()
        }, Ui.lp(top = (14 * d).toInt(), h = (52 * d).toInt()))
        body.addView(Ui.text(context, "Kept on this phone only, for every page of $name.", 12.5f, Fonts.body, Retro.DIM), Ui.lp(top = (10 * d).toInt()))
    }

    private fun keep() {
        Sites.keep(context, host, site)
        t.web?.let { Web.apply(it, t, prefs) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        if (reloadOnClose) t.web?.reload()
    }
}

/**
 * Peek (hold a link): the page in a sheet over the one you're on, to look without leaving it. Nothing it
 * visits goes into history; Open as a tab carries on in a tab of its own.
 */
class PeekSheet(private val browser: BrowserScreen, url: String, private val from: Tab) : Sheet(browser.context, {}) {
    private val tab = Tabs.make(url).apply { peek = true }
    private val title = Ui.text(context, Address.shown(url), 15f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val loading = Ui.text(context, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" }
    private val web: KiteWeb

    init {
        val headRow = Ui.hbox(context)
        headRow.gravity = Gravity.CENTER_VERTICAL
        headRow.addView(title, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        headRow.addView(loading, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        body.addView(headRow, Ui.lp(bottom = (10 * d).toInt()))
        web = Web.make(context, tab, Quiet())
        tab.web = web
        val frame = FrameLayout(context)
        frame.clipToOutline = true
        frame.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, 18 * d) }
        }
        frame.addView(web, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        body.addView(frame, Ui.lp(h = (resources.displayMetrics.heightPixels * 0.62f).toInt()))
        val buttons = Ui.hbox(context)
        buttons.addView(Ui.button(context, "Close", glyph = Glyphs.G.CLOSE) { close() }, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { rightMargin = (10 * d).toInt() })
        buttons.addView(Ui.button(context, "Open as a tab", filled = true, glyph = Glyphs.G.OPEN) {
            val now = tab.url.ifEmpty { url }
            close()
            browser.newTab(now, opener = from.id)
        }, LinearLayout.LayoutParams(0, (52 * d).toInt(), 1.4f))
        body.addView(buttons, Ui.lp(top = (12 * d).toInt()))
        val demo = DemoPages.html(url)
        if (demo != null) web.loadDataWithBaseURL(url, demo, "text/html", "utf-8", url) else web.loadUrl(url)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        web.stopLoading()
        web.destroy()
        tab.web = null
    }

    /** A peeked page can't open tabs, windows, pickers or full screen; links to apps still go out on a tap. */
    private inner class Quiet : WebHost {
        override fun progressed(t: Tab) { loading.text = if (t.progress < 100) "${t.progress}%" else "" }
        override fun started(t: Tab) { title.text = Address.shown(t.url) }
        override fun finished(t: Tab) { title.text = t.title.ifEmpty { Address.shown(t.url) }; loading.text = "" }
        override fun titled(t: Tab) { title.text = t.title }
        override fun iconed(t: Tab) {}
        override fun blockedMore(t: Tab) { browser.blockedMore(t) }
        override fun opensTab(from: Tab, msg: Message) = false
        override fun closes(t: Tab) { close() }
        override fun pickFiles(cb: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean { cb.onReceiveValue(null); return true }
        override fun fullScreen(v: View, cb: WebChromeClient.CustomViewCallback) { cb.onCustomViewHidden() }
        override fun fullScreenEnds() {}
        override fun asks(t: Tab, what: String, allow: () -> Unit, deny: () -> Unit) = deny()
        override fun handOut(t: Tab, i: Intent) = browser.handOut(t, i)
        override fun download(t: Tab, url: String, agent: String, disposition: String?, mime: String?) = browser.download(t, url, agent, disposition, mime)
    }
}
