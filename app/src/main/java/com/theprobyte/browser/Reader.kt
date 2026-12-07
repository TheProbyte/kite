package com.theprobyte.browser

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.util.Locale

/** An article as plain words and pictures, read from a page by `assets/reader.js` (never the page's own HTML). */
class Article(val title: String, val site: String, val by: String, val blocks: List<Block>) {
    /** [kind]: p, h2…h4, q (a quote), li, pre, cap (a caption) or img (with [src]). */
    class Block(val kind: String, val text: String, val src: String = "")

    /** The blocks read aloud, in order: every one with words. */
    val spoken: List<Int> get() = blocks.indices.filter { blocks[it].kind != "img" && blocks[it].text.isNotBlank() }

    /** About how long it takes to read, at 230 words a minute. */
    val minutes: Int get() = maxOf(1, blocks.sumOf { b -> b.text.split(' ').count { it.isNotEmpty() } } / 230)
}

/** Reader view: the page's article, found on the page, then written out again in Kite's own look. */
object Reader {
    /** What [evaluateJavascript][android.webkit.WebView.evaluateJavascript] hands back from reader.js, as an article (or null). */
    fun parse(raw: String?): Article? {
        if (raw.isNullOrEmpty() || raw == "null") return null
        return try {
            val text = JSONTokener(raw).nextValue() as? String ?: return null
            val o = JSONObject(text)
            if (!o.optBoolean("ok")) return null
            val a = o.optJSONArray("blocks") ?: return null
            val blocks = ArrayList<Article.Block>()
            for (i in 0 until a.length()) {
                val b = a.optJSONObject(i) ?: continue
                val kind = b.optString("t")
                when {
                    kind == "img" -> {
                        val src = b.optString("src")
                        if (src.startsWith("https://") || src.startsWith("http://")) blocks.add(Article.Block("img", b.optString("alt"), src))
                    }
                    kind in KINDS -> b.optString("x").takeIf { it.isNotBlank() }?.let { blocks.add(Article.Block(kind, it)) }
                }
            }
            if (blocks.none { it.kind != "img" }) null
            else Article(o.optString("title").trim(), o.optString("site").trim(), o.optString("by").trim(), blocks)
        } catch (e: Exception) { null }
    }

    private val KINDS = setOf("p", "h1", "h2", "h3", "h4", "q", "li", "pre", "cap")

    fun esc(s: String): String {
        val b = StringBuilder(s.length + 16)
        for (c in s) when (c) {
            '&' -> b.append("&amp;"); '<' -> b.append("&lt;"); '>' -> b.append("&gt;")
            '"' -> b.append("&quot;"); '\'' -> b.append("&#39;")
            else -> b.append(c)
        }
        return b.toString()
    }

    /** The colours the reader draws in, as CSS (Kite's own, from [Retro]). */
    class Look(val bg: String, val ink: String, val dim: String, val accent: String, val lit: String)

    /**
     * The article as a page of Kite's own: only words Kite wrote out (escaped), its pictures by address, and
     * a few lines of Kite's script (lighting the paragraph being read aloud, the text size).
     */
    fun html(a: Article, px: Int, look: Look, host: String): String = buildString {
        append("<!doctype html><html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
        append("<style>")
        append("@font-face{font-family:KF;src:url('/__kite_reader/Fraunces.ttf')}@font-face{font-family:KO;src:url('/__kite_reader/Outfit.ttf')}")
        append(":root{--s:${px}px}html{background:${look.bg}}")
        append("body{margin:0;padding:30px 22px 220px;color:${look.ink};font-family:KF,Georgia,serif;font-size:var(--s);line-height:1.66;-webkit-text-size-adjust:none;overflow-wrap:break-word}")
        append(".site{font:600 12px/1.2 KO,sans-serif;letter-spacing:.12em;text-transform:uppercase;color:${look.accent};margin:0 0 14px}")
        append("h1{font-family:KF,Georgia,serif;font-weight:600;font-size:calc(var(--s)*1.55);line-height:1.15;margin:0 0 12px}")
        append(".by{font:400 14px/1.4 KO,sans-serif;color:${look.dim};margin:0 0 30px}")
        append("h2,h3,h4{font-family:KO,sans-serif;font-weight:600;line-height:1.3;margin:1.5em -6px .5em;padding:2px 6px;border-radius:8px}")
        append("h2{font-size:calc(var(--s)*1.2)}h3{font-size:calc(var(--s)*1.08)}h4{font-size:var(--s)}")
        append("p,li,blockquote,pre,.cap{margin:0 -6px 1em;padding:2px 6px;border-radius:8px;transition:background .35s}")
        append("blockquote{font-style:italic;color:${look.dim}}")
        append("ul{margin:0;padding:0}li{list-style:none;position:relative;padding-left:24px}")
        append("li:before{content:'';position:absolute;left:9px;top:calc(var(--s)*.78);width:5px;height:5px;border-radius:3px;background:${look.accent}}")
        append("pre{font:14px/1.5 monospace;white-space:pre-wrap;background:rgba(255,255,255,.05);padding:12px}")
        append("img{display:block;max-width:100%;height:auto;border-radius:14px;margin:8px auto 1em}")
        append(".cap{font:400 13px/1.45 KO,sans-serif;color:${look.dim}}")
        append(".on{background:${look.lit}}")
        append("</style></head><body>")
        append("<p class=\"site\">").append(esc(a.site.ifEmpty { host })).append("</p>")
        if (a.title.isNotEmpty()) append("<h1>").append(esc(a.title)).append("</h1>")
        val by = listOfNotNull(a.by.takeIf { it.isNotEmpty() }, "${a.minutes} min read").joinToString(" · ")
        append("<p class=\"by\">").append(esc(by)).append("</p>")
        var inList = false
        for ((i, b) in a.blocks.withIndex()) {
            if (b.kind == "li" && !inList) { append("<ul>"); inList = true }
            if (b.kind != "li" && inList) { append("</ul>"); inList = false }
            val id = " id=\"b$i\""
            when (b.kind) {
                "img" -> append("<img$id src=\"").append(esc(b.src)).append("\" alt=\"").append(esc(b.text)).append("\" loading=\"lazy\">")
                "h1", "h2" -> append("<h2$id>").append(esc(b.text)).append("</h2>")
                "h3", "h4" -> append("<${b.kind}$id>").append(esc(b.text)).append("</${b.kind}>")
                "q" -> append("<blockquote$id>").append(esc(b.text)).append("</blockquote>")
                "li" -> append("<li$id>").append(esc(b.text)).append("</li>")
                "pre" -> append("<pre$id>").append(esc(b.text)).append("</pre>")
                "cap" -> append("<p class=\"cap\"$id>").append(esc(b.text)).append("</p>")
                else -> append("<p$id>").append(esc(b.text)).append("</p>")
            }
        }
        if (inList) append("</ul>")
        append("<script>")
        append("var lit=null;function on(i){if(lit)lit.classList.remove('on');lit=document.getElementById('b'+i);")
        append("if(lit){lit.classList.add('on');lit.scrollIntoView({behavior:'smooth',block:'center'});}}")
        append("function off(){if(lit)lit.classList.remove('on');lit=null;}")
        append("function size(p){document.documentElement.style.setProperty('--s',p+'px');}")
        append("function first(){var e=document.querySelectorAll('[id^=b]');for(var k=0;k<e.length;k++){var r=e[k].getBoundingClientRect();")
        append("if(r.bottom>40&&e[k].tagName!='IMG')return parseInt(e[k].id.slice(1));}return 0;}")
        append("</script></body></html>")
    }

    /** Reader text sizes, in CSS pixels. */
    val SIZES = listOf(17, 19, 21, 24)
}

/**
 * A page's article in Kite's own look ([Reader]): its words in Fraunces on Kite's dark, its pictures, nothing
 * else of the page. The dock: back, Read aloud (the phone's own voice, on the phone; the paragraph being read
 * is lit and kept in view; it starts from the one at the top of the screen), and the text size.
 */
@SuppressLint("ViewConstructor", "SetJavaScriptEnabled")
class ReaderScreen(host: MainActivity, private val article: Article, private val url: String) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val prefs = KiteApp.prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private val web = WebView(context)
    private val dock = Ui.hbox(context)
    private val aloud = Ui.button(context, "Read aloud", glyph = Glyphs.G.PLAY) { toggle() }
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speaking = false
    /** The block being read (or to carry on from). */
    private var at = -1

    override val way: Way get() = Way.RISE

    init {
        web.setBackgroundColor(Retro.BG)
        web.isVerticalScrollBarEnabled = false
        val s = web.settings
        // Only Kite's own few lines run here: the article is words Kite wrote out, never the page's HTML.
        s.javaScriptEnabled = true
        s.allowFileAccess = false
        s.allowContentAccess = false
        s.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        s.textZoom = 100
        s.isAlgorithmicDarkeningAllowed = false
        s.setSupportMultipleWindows(false)
        val pageHost = Address.host(url)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) = true
            override fun shouldInterceptRequest(view: WebView, r: WebResourceRequest): WebResourceResponse? {
                val path = r.url.path ?: ""
                if (path.startsWith("/__kite_reader/")) {
                    val name = path.removePrefix("/__kite_reader/")
                    if (name != "Fraunces.ttf" && name != "Outfit.ttf") return empty()
                    return try { WebResourceResponse("font/ttf", null, context.assets.open("fonts/$name")) } catch (e: Exception) { empty() }
                }
                val h = r.url.host ?: return null
                return if (Web.blocking && Trackers.blocks(h, pageHost)) empty() else null
            }
        }
        val look = Reader.Look(css(Retro.BG), css(Retro.INK), css(Retro.DIM), css(Retro.MUSTARD), "rgba(232,181,58,0.16)")
        web.loadDataWithBaseURL(url, Reader.html(article, prefs.readerSize, look, pageHost), "text/html", "utf-8", null)
        addView(web, LayoutParams(Ui.MATCH, Ui.MATCH))

        dock.background = Glass(26 * d, d, Retro.withAlpha(Retro.SHEET, 0.96f), Glass.Depth.PANEL)
        dock.setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
        dock.gravity = Gravity.CENTER_VERTICAL
        dock.isClickable = true
        dock.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() }.apply { size = 48 })
        dock.addView(aloud, LinearLayout.LayoutParams(0, (48 * d).toInt(), 1f).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
        dock.addView(RoundButton(context, Glyphs.G.TEXT) { bigger() }.apply { size = 48; contentDescription = "Text size" })
        addView(dock, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).apply { leftMargin = (8 * d).toInt(); rightMargin = (8 * d).toInt() })
    }

    private fun css(c: Int) = String.format("#%06X", c and 0xFFFFFF)
    private fun empty() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    override fun bars(l: Int, t: Int, r: Int, b: Int) {
        (web.layoutParams as LayoutParams).let { if (it.topMargin != t) { it.topMargin = t; web.layoutParams = it } }
        (dock.layoutParams as LayoutParams).let { if (it.bottomMargin != b + (6 * d).toInt()) { it.bottomMargin = b + (6 * d).toInt(); dock.layoutParams = it } }
    }

    override fun dockHeight(): Int = dock.height + (6 * d).toInt()

    private fun bigger() {
        val i = (Reader.SIZES.indexOf(prefs.readerSize) + 1) % Reader.SIZES.size
        prefs.readerSize = Reader.SIZES[i]
        web.evaluateJavascript("size(${prefs.readerSize})", null)
    }

    // ---- Read aloud: the phone's own voice ----

    private fun toggle() {
        if (speaking) { pause(); return }
        val t = tts
        if (t == null) {
            aloud.swap("Getting a voice…", Glyphs.G.PLAY)
            tts = TextToSpeech(context) { status -> main.post { voiced(status == TextToSpeech.SUCCESS) } }
            return
        }
        if (!ttsReady) return
        // From where you are: the paragraph at the top of the screen, or where it stopped.
        if (at >= 0) speakFrom(at) else web.evaluateJavascript("first()") { v -> speakFrom(v.trim('"').toIntOrNull() ?: 0) }
    }

    private fun voiced(ok: Boolean) {
        val t = tts ?: return
        if (!ok || !isAttachedToWindow) { aloud.swap("Read aloud", Glyphs.G.PLAY); host.note("The phone has no voice to read with"); return }
        // A voice on the phone, never one that needs the internet: the words stay here.
        val lang = Locale.getDefault().language
        val voice = try {
            t.voices?.filter { !it.isNetworkConnectionRequired && it.locale.language == lang }?.maxByOrNull { it.quality }
                ?: t.voices?.filter { !it.isNetworkConnectionRequired }?.maxByOrNull { it.quality }
        } catch (e: Exception) { null }
        if (voice == null) { aloud.swap("Read aloud", Glyphs.G.PLAY); host.note("There's no voice on the phone to read with"); return }
        t.voice = voice
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { main.post { lit(id) } }
            override fun onDone(id: String) { main.post { if (id == "b${article.spoken.lastOrNull()}") finished() } }
            @Deprecated("Deprecated in Java") override fun onError(id: String) { main.post { finished() } }
        })
        ttsReady = true
        toggle()
    }

    private fun speakFrom(i: Int) {
        val t = tts ?: return
        val order = article.spoken.filter { it >= i }
        if (order.isEmpty()) { at = -1; host.note("That's the end"); return }
        t.stop()
        for (b in order) t.speak(article.blocks[b].text, TextToSpeech.QUEUE_ADD, null, "b$b")
        speaking = true
        Buzz.buzz(this, Buzz.Kind.TICK)
        aloud.swap("Pause", Glyphs.G.PAUSE)
    }

    private fun lit(id: String) {
        if (!speaking) return
        val i = id.removePrefix("b").toIntOrNull() ?: return
        at = i
        web.evaluateJavascript("on($i)", null)
    }

    private fun pause() {
        tts?.stop()
        speaking = false
        aloud.swap("Carry on", Glyphs.G.PLAY)
    }

    private fun finished() {
        speaking = false
        at = -1
        web.evaluateJavascript("off()", null)
        aloud.swap("Read aloud", Glyphs.G.PLAY)
    }

    override fun onLeaving() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        host.home()?.onTop()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        tts?.shutdown()
        tts = null
        web.destroy()
    }
}
