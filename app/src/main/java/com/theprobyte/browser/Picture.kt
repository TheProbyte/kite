package com.theprobyte.browser

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * A picture held on a page: saved to Downloads, copied (the picture itself, not its link) or shared. Kite asks for
 * it as the page did (the page as where it came from, the site's own cookies, a browser's Accept), and if the site
 * still won't hand it over, the page reads it back itself (`PageFiles.read`). Whatever comes is checked to really be
 * a picture (`PictureKinds.sniff`: a site may send a page saying no in its place) and named with the ending it really
 * has. Only the one picture you held, only when you pick what to do with it.
 */
object Picture {
    /** The biggest picture Kite will take (bigger ones are saved as downloads by Android). */
    private const val MAX = 40 * 1024 * 1024
    private val net = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    class Got(val bytes: ByteArray, val type: String, val name: String)
    private class TooBig : Exception()

    const val REFUSED = "The site wouldn't hand that picture over"
    const val NOT_PICTURE = "The site sent something that isn't a picture"
    const val TOO_BIG = "That picture is too big to take"
    const val NO_ROOM = "Downloads wouldn't take that picture"

    /**
     * Asks the page for the picture under the finger at ([x], [y]), the WebView's own pixels: the one it really shows
     * (`currentSrc`: the sharp one from a srcset, the real one once a lazy picture has loaded, not its placeholder),
     * even under a see-through layer a site lays over it. Reads nothing else. Answers "" when there's none.
     */
    fun under(x: Float, y: Float): String =
        "(function(X,Y){var v=window.visualViewport,s=v?v.scale:1,d=window.devicePixelRatio||1," +
            "x=(v?v.offsetLeft:0)+X/(d*s),y=(v?v.offsetTop:0)+Y/(d*s);" +
            "var a=document.elementsFromPoint?document.elementsFromPoint(x,y):[];" +
            "for(var i=0;i<a.length&&i<12;i++){var e=a[i];if(e.tagName!='IMG')continue;" +
            "var u=e.currentSrc||e.src||'';" +
            "if(u.indexOf('data:')==0&&u.length<400){var l=e.getAttribute('data-src')||e.getAttribute('data-original')||e.getAttribute('data-lazy-src');" +
            "if(l)try{u=new URL(l,location.href).href}catch(_){}}" +
            "return u}return ''})($x,$y)"

    /** The picture at [url] (on [web]'s page, [page] its address), checked and named; on the main thread. */
    fun get(ctx: Context, web: WebView?, url: String, page: String?, title: String?, agent: String, done: (Got?, String?) -> Unit) {
        val at = java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())
        // The type is the bytes' own, whatever the site said it was.
        fun named(bytes: ByteArray, given: String?): Got? {
            val type = PictureKinds.sniff(bytes) ?: return null
            return Got(bytes, type, PictureKinds.name(url, type, given, title, at))
        }
        // Read back by the page itself: a blob: picture, or one the site wouldn't hand to Kite.
        fun fromPage(first: String?) {
            if (web == null) { done(null, first ?: REFUSED); return }
            PageFiles.read(web, url) { bytes, _, why ->
                when {
                    bytes == null -> done(null, first ?: why ?: REFUSED)
                    bytes.size > MAX -> done(null, TOO_BIG)
                    else -> named(bytes, null)?.let { done(it, null) } ?: done(null, first ?: NOT_PICTURE)
                }
            }
        }
        when {
            url.startsWith("data:") -> net.execute {
                val got = try {
                    val comma = url.indexOf(',')
                    val head = url.substring(5, comma)
                    val body = url.substring(comma + 1)
                    val bytes = if (head.endsWith(";base64")) Base64.decode(body, Base64.DEFAULT) else Uri.decode(body).toByteArray()
                    named(bytes, null)
                } catch (_: Exception) { null }
                main.post { if (got != null) done(got, null) else done(null, NOT_PICTURE) }
            }
            url.startsWith("blob:") -> fromPage(null)
            url.startsWith("http") -> net.execute {
                var why: String? = null
                val got = try {
                    val r = fetch(url, page, agent)
                    when {
                        r == null -> { why = REFUSED; null }
                        r.first.size > MAX -> { why = TOO_BIG; null }
                        else -> named(r.first, r.second).also { if (it == null) why = NOT_PICTURE }
                    }
                } catch (_: TooBig) { why = TOO_BIG; null } catch (_: Exception) { why = REFUSED; null }
                main.post { if (got != null) done(got, null) else if (why == TOO_BIG) done(null, TOO_BIG) else fromPage(why) }
            }
            else -> done(null, NOT_PICTURE)
        }
    }

    /**
     * Asks the site for [url] as the page did: where it was shown (the page's origin, or the whole address on the same
     * site, as browsers send it), the site's own cookies, Kite's name and a browser's Accept. Follows up to 5 moves,
     * never from https down to http. The bytes and the name its header gave; null if refused.
     */
    private fun fetch(url: String, page: String?, agent: String): Pair<ByteArray, String?>? {
        var at = URL(url)
        repeat(6) {
            val c = at.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", agent)
                c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8")
                referer(at, page)?.let { c.setRequestProperty("Referer", it) }
                CookieManager.getInstance().getCookie(at.toString())?.let { c.setRequestProperty("Cookie", it) }
                val code = c.responseCode
                if (code in 300..399) {
                    val next = c.getHeaderField("Location") ?: return null
                    val to = URL(at, next)
                    if (to.protocol != "https" && !(to.protocol == "http" && at.protocol == "http")) return null
                    at = to
                    return@repeat
                }
                if (code !in 200..299) return null
                if (c.contentLengthLong > MAX) throw TooBig()
                val out = java.io.ByteArrayOutputStream()
                c.inputStream.use { inp ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX) break
                    }
                }
                val given = c.getHeaderField("Content-Disposition")?.let { fileName(it) }
                return out.toByteArray() to given
            } finally { c.disconnect() }
        }
        return null
    }

    /** What a browser says the picture was shown on: the whole page on the same site, else only its origin; never to http from https. */
    private fun referer(to: URL, page: String?): String? {
        val p = try { URL(page ?: return null) } catch (_: Exception) { return null }
        if (p.protocol != "http" && p.protocol != "https") return null
        if (p.protocol == "https" && to.protocol == "http") return null
        val origin = "${p.protocol}://${p.authority}/"
        return if (p.protocol == to.protocol && p.authority == to.authority) p.toString().substringBefore('#') else origin
    }

    private fun fileName(d: String): String? {
        Regex("filename\\*=(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE).find(d)?.let {
            return try { java.net.URLDecoder.decode(it.groupValues[1].trim().trim('"'), "UTF-8") } catch (_: Exception) { null }
        }
        return Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()
    }

    /** Into Downloads (pending until whole); the name it was saved as, or null. On the main thread, [done] too. */
    fun save(ctx: Context, got: Got, done: (String?) -> Unit) {
        net.execute {
            val ok = try {
                val made = PageFiles.create(ctx, got.name, got.type)
                if (made == null) false else {
                    made.second.use { it.write(got.bytes) }
                    PageFiles.finish(ctx, made.first).also { if (!it) ctx.contentResolver.delete(made.first, null, null) }
                }
            } catch (_: Exception) { false }
            main.post { done(if (ok) got.name else null) }
        }
    }

    /** Kept a moment in Kite's cache for another app to read through [Shared]: copied, or shared. */
    private fun keep(ctx: Context, got: Got, done: (Uri?) -> Unit) {
        net.execute {
            val u = try {
                val dir = File(ctx.cacheDir, Shared.DIR).apply { mkdirs() }
                // Only the last hour's: a picture copied a while ago is let go.
                val old = System.currentTimeMillis() - 60 * 60 * 1000L
                dir.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
                // Each its own folder, so two pictures of the same name never meet.
                val box = File(dir, java.lang.Long.toHexString(java.security.SecureRandom().nextLong())).apply { mkdirs() }
                File(box, got.name).writeBytes(got.bytes)
                Uri.Builder().scheme("content").authority(Shared.authority(ctx)).appendPath(box.name).appendPath(got.name).build()
            } catch (_: Exception) { null }
            main.post { done(u) }
        }
    }

    /** The picture itself onto the clipboard (Android shows it, and pastes it where pictures go). */
    fun copy(ctx: Context, got: Got, done: (Boolean) -> Unit) {
        keep(ctx, got) { u ->
            if (u == null) { done(false); return@keep }
            val clip = ClipData(ClipDescription(got.name, arrayOf(got.type)), ClipData.Item(u))
            val ok = try { ctx.getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(clip); true } catch (_: Exception) { false }
            done(ok)
        }
    }

    /** The picture itself, to send with another app (Android's share sheet). */
    fun share(ctx: Context, got: Got, done: (Intent?) -> Unit) {
        keep(ctx, got) { u ->
            if (u == null) { done(null); return@keep }
            val i = Intent(Intent.ACTION_SEND).setType(got.type).putExtra(Intent.EXTRA_STREAM, u)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            i.clipData = ClipData(ClipDescription(got.name, arrayOf(got.type)), ClipData.Item(u))
            done(Intent.createChooser(i, null))
        }
    }

    /** At start: pictures copied or shared more than an hour ago are let go. */
    fun tidy(ctx: Context) {
        net.execute {
            val old = System.currentTimeMillis() - 60 * 60 * 1000L
            File(ctx.cacheDir, Shared.DIR).listFiles()?.forEach { if (it.lastModified() < old) it.deleteRecursively() }
        }
    }
}

/**
 * Where another app reads a picture you copied or shared from Kite: only those, only to read, and only an app Android
 * has let in for that one (the clipboard, or the share you picked). Nothing else of Kite's is reachable through it.
 */
class Shared : ContentProvider() {
    companion object {
        const val DIR = "held"
        fun authority(ctx: Context) = ctx.packageName + ".pictures"
    }

    private fun file(uri: Uri): File? {
        val ctx = context ?: return null
        val parts = uri.pathSegments
        if (parts.size != 2 || parts.any { it.isEmpty() || it == "." || it == ".." || it.contains('/') }) return null
        val dir = File(ctx.cacheDir, DIR).canonicalFile
        val f = File(File(dir, parts[0]), parts[1]).canonicalFile
        return if (f.path.startsWith(dir.path + File.separator) && f.isFile) f else null
    }

    override fun onCreate() = true

    override fun getType(uri: Uri): String? {
        val name = uri.lastPathSegment ?: return null
        return when (name.substringAfterLast('.', "").lowercase()) {
            "jpg", "jpeg" -> "image/jpeg"; "png" -> "image/png"; "gif" -> "image/gif"; "webp" -> "image/webp"
            "avif" -> "image/avif"; "heic" -> "image/heic"; "heif" -> "image/heif"; "bmp" -> "image/bmp"
            "ico" -> "image/x-icon"; "tiff" -> "image/tiff"; "svg" -> "image/svg+xml"
            else -> "application/octet-stream"
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") throw SecurityException("Read only")
        val f = file(uri) ?: throw java.io.FileNotFoundException()
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor? {
        val f = file(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }
        return MatrixCursor(cols, 1).apply { addRow(row.toTypedArray()) }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
}
