package com.theprobyte.browser

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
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
     * Put into every page: a file the page made itself is let go a minute after the page says so, not at once. Sites
     * (Gemini's pictures among them) offer one as a download and let it go in the same moment, before Kite can read it;
     * held a minute, the download is still there to save. Nothing is read: the page's files just last a little longer.
     */
    const val KEEP = "(function(){if(URL.__kiteKeeps)return;URL.__kiteKeeps=1;var r=URL.revokeObjectURL;" +
        "URL.revokeObjectURL=function(u){setTimeout(function(){r.call(URL,u)},60000)}})()"

    /** An ordinary download (http or https) handed to Android's DownloadManager, into Downloads; its name, or null if it couldn't start. */
    fun fetch(ctx: Context, url: String, agent: String, disposition: String?, mime: String?): String? {
        val name = android.webkit.URLUtil.guessFileName(url, disposition, mime)
        return try {
            val r = android.app.DownloadManager.Request(android.net.Uri.parse(url))
                .setMimeType(mime)
                .setTitle(name)
                .setNotificationVisibility(android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(android.os.Environment.DIRECTORY_DOWNLOADS, name)
            android.webkit.CookieManager.getInstance().getCookie(url)?.let { r.addRequestHeader("Cookie", it) }
            r.addRequestHeader("User-Agent", agent)
            ctx.getSystemService(android.app.DownloadManager::class.java).enqueue(r)
            name
        } catch (e: Exception) { null }
    }

    /** What went wrong, in words, for the pill. */
    const val GONE = "The page let go of that file before Kite could save it"
    const val REFUSED = "Downloads wouldn't take that file"
    const val BROKEN = "That file couldn't be read from the page"

    /**
     * Saves [url]'s file from [web]; [done] gets its name, or null and what went wrong ([GONE], [REFUSED], [BROKEN]).
     * On the main thread.
     */
    fun save(ctx: Context, web: WebView, url: String, disposition: String?, mime: String?, done: (String?, String?) -> Unit) {
        if (url.startsWith("data:")) { fromData(ctx, url, disposition, done); return }
        val key = "__kiteFile" + java.lang.Long.toHexString(java.security.SecureRandom().nextLong())
        // Read into the page's own memory under a name only Kite knows, then taken a piece at a time.
        val start = "(function(){var k='$key';fetch(${JSONObject.quote(url)}).then(function(r){return r.blob()}).then(function(b){" +
            "var f=new FileReader();f.onload=function(){var s=String(f.result);window[k]={d:s.substring(s.indexOf(',')+1),t:b.type||'',o:0,s:0}};" +
            "f.onerror=function(){window[k]={e:1}};f.readAsDataURL(b)}).catch(function(){window[k]={e:1}})})()"
        val poll = "(function(){var v=window['$key'];if(!v)return '';if(v.e){delete window['$key'];return 'E'}" +
            "if(!v.s){v.s=1;return 'T'+v.t}var p=v.d.substr(v.o,$PIECE);v.o+=p.length;if(!p){delete window['$key'];return 'Z'}return 'C'+p})()"
        web.evaluateJavascript(start, null)
        var out: OutputStream? = null
        var uri: Uri? = null
        var name: String? = null
        var tries = 0
        fun fail(why: String) {
            val o = out; val u = uri
            writer.execute { try { o?.close() } catch (_: Exception) {}; if (u != null) try { ctx.contentResolver.delete(u, null, null) } catch (_: Exception) {} }
            main.post { done(null, why) }
        }
        fun next() {
            web.evaluateJavascript(poll) { raw ->
                val r = (try { JSONTokener(raw).nextValue() as? String } catch (_: Exception) { null }) ?: ""
                when {
                    r.isEmpty() -> if (++tries > 600) fail(BROKEN) else main.postDelayed({ next() }, 100)
                    r == "E" -> fail(GONE)
                    r.startsWith("T") -> {
                        val type = r.substring(1).ifEmpty { mime ?: "" }
                        val n = nameFor(url, disposition, type)
                        val made = create(ctx, n, type)
                        if (made == null) { fail(REFUSED); return@evaluateJavascript }
                        uri = made.first; out = made.second; name = n
                        next()
                    }
                    r.startsWith("C") -> {
                        val o = out ?: run { fail(BROKEN); return@evaluateJavascript }
                        val piece = r.substring(1)
                        writer.execute { try { o.write(Base64.decode(piece, Base64.DEFAULT)) } catch (_: Exception) {} }
                        next()
                    }
                    r == "Z" -> {
                        val o = out; val u = uri; val n = name
                        writer.execute {
                            val ok = try { o?.close(); u != null && finish(ctx, u) } catch (_: Exception) { false }
                            main.post { done(if (ok) n else null, if (ok) null else REFUSED) }
                        }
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

    /** The name the site gave it, else "Kite" and the time, with the ending its kind has. */
    private fun nameFor(url: String, disposition: String?, type: String): String {
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
        if (disposition != null && disposition.contains("filename", ignoreCase = true)) {
            val n = URLUtil.guessFileName(url, disposition, type).replace(Regex("[\\\\/:*?\"<>|]"), "_")
            if (n.isNotBlank()) return n
        }
        val at = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        return "Kite $at" + (if (ext != null) ".$ext" else "")
    }

    /** A new file in Downloads, hidden until it's whole. */
    private fun create(ctx: Context, name: String, type: String): Pair<Uri, OutputStream>? = try {
        val v = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            if (type.isNotEmpty()) put(MediaStore.Downloads.MIME_TYPE, type)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val u = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
        val o = u?.let { ctx.contentResolver.openOutputStream(it) }
        if (u != null && o != null) u to o else null
    } catch (_: Exception) { null }

    private fun finish(ctx: Context, u: Uri): Boolean {
        val v = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        return ctx.contentResolver.update(u, v, null, null) > 0
    }
}
