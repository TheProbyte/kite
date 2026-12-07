package com.theprobyte.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * A site's own big icon (the one it offers for a phone's home screen), so its favorite and its card show a sharp
 * logo rather than a 16 px favicon blown up. It's part of the page you opened: asked for only from that same site,
 * over https, with no cookies, small (256 kB at most), and never for a private tab or a peek.
 */
object TouchIcons {
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    /** Asked for already this run (each address once). */
    private val asked = HashSet<String>()

    fun fetch(iconUrl: String, pageUrl: String, done: (Bitmap) -> Unit) {
        // Screenshots' made-up sites are drawn from words: nothing is ever fetched for them.
        if (!iconUrl.startsWith("https://") || DemoPages.on) return
        val site = Address.site(Address.host(pageUrl))
        if (site.isEmpty() || Address.site(Address.host(iconUrl)) != site) return
        synchronized(asked) { if (!asked.add(iconUrl)) return }
        work.execute {
            val b = read(iconUrl) ?: return@execute
            main.post { done(b) }
        }
    }

    private fun read(url: String): Bitmap? {
        var c: HttpURLConnection? = null
        return try {
            c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.instanceFollowRedirects = false
            c.useCaches = true
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val n = s.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > 256 * 1024) return null
                }
                out.toByteArray()
            }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            if (o.outWidth < 48 || o.outWidth > 1024 || o.outHeight > 1024) return null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (e: Exception) {
            null
        } finally {
            c?.disconnect()
        }
    }
}
