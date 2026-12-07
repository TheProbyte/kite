package com.theprobyte.browser

import android.content.Context
import android.graphics.Bitmap
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * One tab: its address and title, and (once it's been shown) its WebView. A tab with no address is the new
 * tab page. [thumb] is a small picture of it for the tabs screen, made in memory and never written anywhere.
 */
class Tab(val id: Long, var url: String, var title: String) {
    var web: WebView? = null
    var thumb: Bitmap? = null
    var icon: Bitmap? = null
    var progress = 100
    /** Trackers kept away on this page (since it last started loading). */
    @Volatile var blocked = 0
    /** The page's host, for telling its own requests from other sites' (read on WebView's thread). */
    @Volatile var pageHost = ""
    /** The tab that opened this one (a link opening in a new tab): Back from its first page goes there. */
    var opener: Long = 0
    var desktop = false
    /** The page's own colour for the strip under the status bar (its theme-color), or 0. */
    var tint = 0
    /** A private tab: kept out of history and tabs.json; the sites it went to are forgotten once the last one closes. */
    var isPrivate = false
    /** A link peeked at from a held link: kept out of history. */
    var peek = false
    /** When it was last on screen, and how far down it was read (0 to 1), for the new tab page's Carry on. */
    var seenAt = 0L
    var read = 0f
    /** Restored after a restart: once it loads, it goes back down to where it was read to. */
    var resume = false

    /** Whether what it visits goes into history. */
    val remembers get() = !isPrivate && !peek

    val blank get() = url.isEmpty()
    val name get() = if (blank) "New tab" else Address.name(title, url)
}

/** Every tab, in order, and which one is showing. Kept across restarts (addresses and titles only). */
object Tabs {
    val all = ArrayList<Tab>()
    var current = 0
    private var nextId = 1L
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "kite-tabs").apply { isDaemon = true } }
    private var demo = false

    val now: Tab? get() = all.getOrNull(current)

    fun make(url: String = "", title: String = ""): Tab = Tab(nextId++, url, title)

    fun indexOf(id: Long) = all.indexOfFirst { it.id == id }
    fun byId(id: Long) = all.firstOrNull { it.id == id }

    /** A week untouched: the tabs page folds it into the pile, and Tidy offers it one by one. */
    const val OLD_MS = 7 * 86_400_000L

    fun old(t: Tab, now: Long = System.currentTimeMillis()) = !t.isPrivate && t !== Tabs.now && t.seenAt > 0L && now - t.seenAt > OLD_MS

    private fun file(ctx: Context) = File(ctx.filesDir, "tabs.json")

    /** Reads the tabs kept from last time (or one new tab). */
    fun restore(ctx: Context) {
        if (all.isNotEmpty()) return
        try {
            val f = file(ctx)
            if (f.exists()) {
                val o = JSONObject(f.readText())
                val a = o.getJSONArray("tabs")
                for (i in 0 until a.length()) {
                    val t = a.getJSONObject(i)
                    val tab = make(t.optString("url"), t.optString("title"))
                    // Tabs kept before Kite noted when they were seen count from now, so none fold away at once.
                    tab.seenAt = t.optLong("seen", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
                    tab.read = t.optDouble("read", 0.0).toFloat().coerceIn(0f, 1f)
                    tab.resume = tab.read > 0.02f
                    all.add(tab)
                }
                current = o.optInt("current", 0)
            }
        } catch (e: Exception) { all.clear() }
        if (all.isEmpty()) all.add(make())
        current = current.coerceIn(0, all.size - 1)
    }

    /** Writes the tabs down, in the background (temp file, then renamed). */
    fun save(ctx: Context) {
        if (demo) return
        val a = JSONArray()
        // Private tabs are never written down; where you are counts among the tabs that are.
        val kept = all.filter { !it.isPrivate }
        for (t in kept) a.put(JSONObject().put("url", t.url).put("title", t.title).apply {
            if (t.seenAt > 0) put("seen", t.seenAt)
            if (t.read > 0.02f) put("read", (t.read * 1000).toInt() / 1000.0)
        })
        val at = kept.indexOf(now).let { if (it >= 0) it else kept.indexOfLast { all.indexOf(it) < current }.coerceAtLeast(0) }
        val text = JSONObject().put("tabs", a).put("current", at).toString()
        val f = file(ctx)
        writer.execute {
            try {
                val tmp = File(f.parentFile, "tabs.json.tmp")
                tmp.writeText(text)
                tmp.renameTo(f)
            } catch (e: Exception) { }
        }
    }

    /** Screenshots: made-up tabs, in memory only. */
    fun useDemo(tabs: List<Tab>, at: Int) {
        demo = true
        for (t in all) t.web?.destroy()
        all.clear()
        all.addAll(tabs)
        current = at
    }
}
