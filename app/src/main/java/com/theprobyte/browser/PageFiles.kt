package com.theprobyte.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.WebView
import org.json.JSONObject
import org.json.JSONTokener
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * A download made inside the page (a picture or video a site builds itself, offered at a `blob:` or `data:` address,
 * as the picture and video makers do): Android's downloader can't fetch those, so Kite saves that one file to
 * Downloads itself. A `data:` address is the file already; a `blob:` one is read by a small script in the page, only
 * once the page has offered it as a download, and handed over in pieces. Nothing else of the page comes with it.
 */
object PageFiles {
    /** Base64 a piece at a time: a multiple of 4, so each piece decodes alone. */
    private const val PIECE = 786_432
    private val writer = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun handles(url: String) = url.startsWith("blob:") || url.startsWith("data:")

    /**
     * Put into every page: a file the page makes itself is held for 2 minutes by Kite's line (`__kiteBlobs`), and let
     * go a minute after the page says so, not at once. Sites (Gemini's pictures among them) offer one as a download and
     * let it go in the same moment, sometimes in a way nothing can slow down, and may not let their own page read it back
     * by its address; held, the download is still there to save. The name the page gives a download (its link's
     * `download`) is noted beside it, since Android doesn't pass that on. Nothing is read: the page's files just last a
     * little longer.
     */
    const val KEEP = "(function(){if(URL.__kiteKeeps)return;URL.__kiteKeeps=1;var r=URL.revokeObjectURL,mk=URL.createObjectURL," +
        "b=URL.__kiteBlobs={};URL.createObjectURL=function(o){var u=mk.apply(URL,arguments);try{if(o instanceof Blob){b[u]=o;" +
        "setTimeout(function(){delete b[u]},120000)}}catch(e){}return u};" +
        "URL.revokeObjectURL=function(u){setTimeout(function(){r.call(URL,u)},60000)};var n=URL.__kiteNames={};" +
        "function note(a){if(a&&a.download&&a.href&&a.href.indexOf('blob:')==0)n[a.href]=String(a.download).slice(0,200)}" +
        "var c=HTMLAnchorElement.prototype.click;HTMLAnchorElement.prototype.click=function(){note(this);return c.apply(this,arguments)};" +
        "document.addEventListener('click',function(e){note(e.target&&e.target.closest?e.target.closest('a[download]'):null)},true)})()"

    /**
     * An ordinary download (http or https) handed to Android's DownloadManager, into Downloads; its name, or null if it
     * couldn't start. Named by `DownloadNames` (never `.bin` for a file the site sent as plain bytes) and given the type
     * its ending has, so an app or a PDF opens; [page] is sent as the Referer, as the page itself would.
     */
    fun fetch(ctx: Context, url: String, agent: String, disposition: String?, mime: String?, page: String? = null): String? {
        val (name, type) = named(url, disposition, mime)
        return try {
            val r = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                .setMimeType(type)
                .setTitle(name)
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name)
            android.webkit.CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            r.addRequestHeader("User-Agent", agent)
            referer(page, url)?.let { r.addRequestHeader("Referer", it) }
            ctx.getSystemService(android.app.DownloadManager::class.java).enqueue(r)
            name
        } catch (e: Exception) { null }
    }

    /** A download's name and type, with Android's own list of endings. */
    fun named(url: String, disposition: String?, mime: String?): Pair<String, String> {
        val map = MimeTypeMap.getSingleton()
        return DownloadNames.of(url, disposition, mime,
            { e -> if (e == "apk") "application/vnd.android.package-archive" else map.getMimeTypeFromExtension(e) },
            { t -> map.getExtensionFromMimeType(t) })
    }

    /** The page as a Referer: whole on the same site, only its origin elsewhere, never from https down to http. */
    private fun referer(page: String?, url: String): String? {
        val p = page?.let { Uri.parse(it) } ?: return null
        val u = Uri.parse(url)
        if (p.scheme != "https" && p.scheme != "http") return null
        if (p.scheme == "https" && u.scheme != "https") return null
        return if (p.host == u.host) page else "${p.scheme}://${p.host}/"
    }

    /** What went wrong, in words, for the pill. */
    const val GONE = "The page let go of that file before Kite could save it"
    const val REFUSED = "Downloads wouldn't take that file"
    const val BROKEN = "That file couldn't be read from the page"
    const val ELSEWHERE = "That file was made in a part of the page Kite can't reach"

    /**
     * Saves [url]'s file from [web]; [done] gets its name, or null and what went wrong ([GONE], [REFUSED], [BROKEN],
     * [ELSEWHERE]). The file is taken from what KEEP holds, or else read back by its address.
     * On the main thread.
     */
    fun save(ctx: Context, web: WebView, url: String, disposition: String?, mime: String?, done: (String?, String?) -> Unit) {
        if (url.startsWith("data:")) { fromData(ctx, url, disposition, done); return }
        var uri: Uri? = null
        var name: String? = null
        pull(web, url, begin = { type0, given ->
            val type = type0.ifEmpty { mime ?: "" }
            val n = if (given.isNotEmpty()) withEnding(given, type) else nameFor(url, disposition, type)
            create(ctx, n, type)?.let { uri = it.first; name = n; it.second }
        }) { ok, why ->
            val u = uri
            val fine = ok && u != null && try { finish(ctx, u) } catch (_: Exception) { false }
            if (!fine && u != null) try { ctx.contentResolver.delete(u, null, null) } catch (_: Exception) {}
            main.post { done(if (fine) name else null, if (fine) null else why ?: REFUSED) }
        }
    }

    /**
     * [url]'s file read back by the page itself (a held picture the site wouldn't hand to Kite directly: it comes with
     * the page's own standing), whole, with its type; null and what went wrong. Only when you ask for that one file.
     * On the main thread.
     */
    fun read(web: WebView, url: String, done: (ByteArray?, String, String?) -> Unit) {
        val buf = java.io.ByteArrayOutputStream()
        var type = ""
        pull(web, url, begin = { t, _ -> type = t; buf }) { ok, why ->
            val b = if (ok) buf.toByteArray() else null
            main.post { done(b, type, if (ok) null else why ?: BROKEN) }
        }
    }

    /**
     * Reads [url]'s file in the page a piece at a time: [begin] is told its type and the name the page gave it and
     * gives where it goes (null: [REFUSED]); [end] runs on the writer, once that's closed: whole, or not and why.
     */
    private fun pull(web: WebView, url: String, begin: (String, String) -> OutputStream?, end: (Boolean, String?) -> Unit) {
        val key = "__kiteFile" + java.lang.Long.toHexString(java.security.SecureRandom().nextLong())
        // Read into the page's own memory under a name only Kite knows, then taken a piece at a time.
        val q = JSONObject.quote(url)
        val start = "(function(){var k='$key',u=$q,h=(URL.__kiteBlobs||{})[u];var w=h?Promise.resolve(h):fetch(u).then(function(r){if(!r.ok)throw 0;return r.blob()});" +
            "w.then(function(b){" +
            "var f=new FileReader();f.onload=function(){var s=String(f.result);var m=(URL.__kiteNames||{})[u]||'';" +
            "window[k]={d:s.substring(s.indexOf(',')+1),t:(b.type||'')+'\\n'+m,o:0,s:0}};" +
            "f.onerror=function(){window[k]={e:1}};f.readAsDataURL(b)}).catch(function(){var o='';try{o=new URL(u.substring(5)).origin}catch(e){}" +
            "window[k]={e:o&&o!=location.origin?2:1}})})()"
        val poll = "(function(){var v=window['$key'];if(!v)return '';if(v.e){delete window['$key'];return v.e==2?'X':'E'}" +
            "if(!v.s){v.s=1;return 'T'+v.t}var p=v.d.substr(v.o,$PIECE);v.o+=p.length;if(!p){delete window['$key'];return 'Z'}return 'C'+p})()"
        web.evaluateJavascript(start, null)
        var out: OutputStream? = null
        var tries = 0
        fun fail(why: String) {
            val o = out
            writer.execute { try { o?.close() } catch (_: Exception) {}; end(false, why) }
        }
        fun next() {
            web.evaluateJavascript(poll) { raw ->
                val r = (try { JSONTokener(raw).nextValue() as? String } catch (_: Exception) { null }) ?: ""
                when {
                    r.isEmpty() -> if (++tries > 600) fail(BROKEN) else main.postDelayed({ next() }, 100)
                    r == "E" -> fail(GONE)
                    r == "X" -> fail(ELSEWHERE)
                    r.startsWith("T") -> {
                        val type = r.substring(1).substringBefore('\n')
                        val given = r.substringAfter('\n', "").replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(120)
                        out = begin(type, given) ?: run { fail(REFUSED); return@evaluateJavascript }
                        next()
                    }
                    r.startsWith("C") -> {
                        val o = out ?: run { fail(BROKEN); return@evaluateJavascript }
                        val piece = r.substring(1)
                        writer.execute { try { o.write(Base64.decode(piece, Base64.DEFAULT)) } catch (_: Exception) {} }
                        next()
                    }
                    r == "Z" -> {
                        val o = out
                        writer.execute { val ok = try { o?.close(); o != null } catch (_: Exception) { false }; end(ok, if (ok) null else REFUSED) }
                    }
                    else -> fail(BROKEN)
                }
            }
        }
        next()
    }

    private fun fromData(ctx: Context, url: String, disposition: String?, done: (String?, String?) -> Unit) {
        val comma = url.indexOf(',')
        if (comma < 0) { done(null, BROKEN); return }
        val head = url.substring(5, comma)
        val type = head.substringBefore(';').ifEmpty { "text/plain" }
        val body = url.substring(comma + 1)
        writer.execute {
            val n = nameFor(url, disposition, type)
            val ok = try {
                val bytes = if (head.endsWith(";base64")) Base64.decode(body, Base64.DEFAULT) else Uri.decode(body).toByteArray()
                val made = create(ctx, n, type)
                if (made == null) false else { made.second.use { it.write(bytes) }; finish(ctx, made.first) }
            } catch (_: Exception) { false }
            main.post { done(if (ok) n else null, if (ok) null else REFUSED) }
        }
    }

    /** [name] with the ending its kind has, if it has none of its own. */
    private fun withEnding(name: String, type: String): String {
        if (name.substringAfterLast('.', "").length in 1..5) return name
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: return name
        return "$name.$ext"
    }

    /** A file's name short enough for the pill: its middle let go, its ending kept. */
    fun short(name: String): String {
        if (name.length <= 26) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 6 } ?: name.length
        val end = name.substring(dot)
        return name.substring(0, 22 - end.length).trimEnd() + "…" + end
    }

    /** The name the site gave it, else "Kite" and the time, with the ending its kind has. */
    private fun nameFor(url: String, disposition: String?, type: String): String {
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
        if (disposition != null && disposition.contains("filename", ignoreCase = true)) {
            val n = named(url, disposition, type).first
            if (n.isNotBlank() && n != "download") return n
        }
        val at = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        return "Kite $at" + (if (ext != null) ".$ext" else "")
    }

    /** A new file in Downloads, hidden until it's whole. */
    fun create(ctx: Context, name: String, type: String): Pair<Uri, OutputStream>? = try {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            if (type.isNotEmpty()) put(MediaStore.Downloads.MIME_TYPE, type)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val u = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
        val o = u?.let { ctx.contentResolver.openOutputStream(it) }
        if (u != null && o != null) u to o else null
    } catch (_: Exception) { null }

    fun finish(ctx: Context, u: Uri): Boolean {
        val v = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        return ctx.contentResolver.update(u, v, null, null) > 0
    }
}
