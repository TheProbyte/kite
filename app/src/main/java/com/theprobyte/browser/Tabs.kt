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
 * tab page. [thumb] is a small picture of it for the tabs screen, made in memory; [shot] is a much smaller,
 * soft copy of it kept on the phone ([Shots]), so a tab not loaded since a restart still shows what it was.
 */
class Tab(val id: Long, var url: String, var title: String) {
    var web: WebView? = null
    var thumb: Bitmap? = null
    /** Its soft picture from last time (a few dozen pixels across, drawn frosted), until [thumb] is made. */
    var shot: Bitmap? = null
    /** When the kept picture came back from the phone (uptime), so a card fades it in over its paper. */
    var shotAt = 0L
    /** Names its kept picture across restarts ([id] is new each time Kite starts). */
    var key: String = Shots.newKey()
    var icon: Bitmap? = null
    /** Keep running: its page carries on out of sight and with Kite in the background ([KeepRunning]). */
    var keepRunning = false
    /** The colour along the foot of its page as last seen (memory only): what fills the room under a page with a bar. */
    var footTone = 0
    /** The colour along the top of its page as last seen (memory only): the status bar's above a page that sits below it. */
    var headTone = 0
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
    /** A name of your own (renamed, or shortened by Tidy up), shown in place of its page's title. */
    var label: String? = null
    /** The group it's in ([Groups]), or none. */
    var group: Group? = null

    /** Whether what it visits goes into history. */
    val remembers get() = !isPrivate && !peek

    val blank get() = url.isEmpty()
    val name get() = if (blank) "New tab" else label ?: Address.name(title, url)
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

    /** [order] (some of the tabs, as you arranged them) put into the places those tabs had, the rest left where they are. */
    fun reorder(order: List<Tab>) {
        val now = this.now
        val places = order.map { all.indexOf(it) }.filter { it >= 0 }.sorted()
        if (places.size != order.size) return
        for ((k, at) in places.withIndex()) all[at] = order[k]
        current = all.indexOf(now).coerceAtLeast(0)
    }
    fun byId(id: Long) = all.firstOrNull { it.id == id }

    /** A week untouched: the tabs page folds it into the pile, and Tidy offers it one by one. */
    const val OLD_MS = 7 * 86_400_000L

    fun old(t: Tab, now: Long = System.currentTimeMillis()) = !t.isPrivate && t.group == null && t !== Tabs.now && t.seenAt > 0L && now - t.seenAt > OLD_MS

    private fun file(ctx: Context) = File(ctx.filesDir, "tabs.json")

    /** Reads the tabs kept from last time (or one new tab). */
    fun restore(ctx: Context) {
        if (all.isNotEmpty()) return
        try {
            val f = file(ctx)
            if (f.exists()) {
                val o = JSONObject(f.readText())
                val a = o.getJSONArray("tabs")
                val gs = o.optJSONArray("groups") ?: JSONArray()
                val groups = (0 until gs.length()).map { val g = gs.getJSONObject(it); Group(g.optString("name"), g.optInt("color")) }
                for (i in 0 until a.length()) {
                    val t = a.getJSONObject(i)
                    val tab = make(t.optString("url"), t.optString("title"))
                    // Tabs kept before Kite noted when they were seen count from now, so none fold away at once.
                    tab.seenAt = t.optLong("seen", 0L).takeIf { it > 0L } ?: System.currentTimeMillis()
                    tab.read = t.optDouble("read", 0.0).toFloat().coerceIn(0f, 1f)
                    tab.resume = tab.read > 0.02f
                    t.optString("shot").takeIf { Shots.okKey(it) }?.let { tab.key = it }
                    tab.desktop = t.optBoolean("desktop", false)
                    tab.label = t.optString("label").takeIf { it.isNotBlank() }
                    tab.group = groups.getOrNull(t.optInt("group", -1))
                    all.add(tab)
                }
                current = o.optInt("current", 0)
            }
        } catch (e: Exception) { all.clear() }
        if (all.isEmpty()) all.add(make())
        current = current.coerceIn(0, all.size - 1)
    }

    /** Writes the tabs down, in the background (temp file, then renamed). */
    private val mainThread = android.os.Handler(android.os.Looper.getMainLooper())
    private var saveCtx: Context? = null
    private val saving = Runnable { saveCtx?.let { saveNow(it) } }

    /**
     * Keeps the tabs, a moment after the last change: a run of changes (a page loading, sliding through tabs) is
     * written once, not once per change. [saveNow] when Kite goes to the background.
     */
    fun save(ctx: Context) {
        if (demo) return
        saveCtx = ctx.applicationContext
        mainThread.removeCallbacks(saving)
        mainThread.postDelayed(saving, 400L)
    }

    fun saveNow(ctx: Context) {
        mainThread.removeCallbacks(saving)
        if (demo) return
        val a = JSONArray()
        // Private tabs are never written down; where you are counts among the tabs that are.
        val kept = all.filter { !it.isPrivate }
        val groups = kept.mapNotNull { it.group }.distinct()
        for (t in kept) a.put(JSONObject().put("url", t.url).put("title", t.title).apply {
            if (t.seenAt > 0) put("seen", t.seenAt)
            if (t.read > 0.02f) put("read", (t.read * 1000).toInt() / 1000.0)
            if (!t.blank) put("shot", t.key)
            if (t.desktop) put("desktop", true)
            t.label?.let { put("label", it) }
            t.group?.let { put("group", groups.indexOf(it)) }
        })
        val at = kept.indexOf(now).let { if (it >= 0) it else kept.indexOfLast { all.indexOf(it) < current }.coerceAtLeast(0) }
        val text = JSONObject().put("tabs", a).put("current", at).apply {
            if (groups.isNotEmpty()) put("groups", JSONArray().apply { for (g in groups) put(JSONObject().put("name", g.name).put("color", g.color)) })
        }.toString()
        val f = file(ctx)
        writer.execute {
            try {
                val tmp = File(f.parentFile, "tabs.json.tmp")
                tmp.writeText(text)
                tmp.renameTo(f)
            } catch (e: Exception) { }
        }
        // Pictures of tabs no longer open go with them.
        val keys = kept.filter { !it.blank }.map { it.key }.toHashSet()
        later { Shots.prune(ctx, keys) }
    }

    /** Runs [job] on the tabs' own writer, after what's already waiting (pictures written in order with the tabs). */
    fun later(job: () -> Unit) { if (!demo) writer.execute { try { job() } catch (e: Exception) { } } }

    /** Screenshots: made-up tabs, in memory only. */
    fun useDemo(tabs: List<Tab>, at: Int) {
        demo = true
        for (t in all) t.web?.destroy()
        all.clear()
        all.addAll(tabs)
        current = at
    }
}

/**
 * A tab's soft picture kept on the phone (in Kite's own files, never a private tab's or a peek's): its page
 * shrunk to [W] pixels across, so little shows but its colours and shapes. Drawn frosted on its card until the
 * tab is opened again. Gone when the tab closes ([prune], as the tabs are written) and with Forget all.
 */
object Shots {
    /** A tab's picture is the page at this fraction of the screen's pixels: sharp on a big card, small to keep. */
    const val SCALE = 2.5f
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val random = java.security.SecureRandom()

    /**
     * The new tab page as it last showed (its sky, greeting and favorites), one for ordinary tabs and one for
     * private ones: a new tab's card shows it. Memory only.
     */
    var newTab: Bitmap? = null
    var newTabPrivate: Bitmap? = null

    fun newKey(): String = java.lang.Long.toHexString(random.nextLong() and Long.MAX_VALUE)
    fun okKey(k: String) = k.isNotEmpty() && k.length <= 16 && k.all { it in '0'..'9' || it in 'a'..'f' }

    private fun dir(ctx: Context) = File(ctx.filesDir, "shots")

    /** Keeps [bmp] as [t]'s picture for after a restart (as it is: no longer made small and soft). */
    fun keep(ctx: Context, t: Tab, bmp: Bitmap) {
        if (t.isPrivate || t.peek || t.blank || bmp.width < 2) return
        t.shot = bmp
        val key = t.key
        Tabs.later {
            val d = dir(ctx).apply { mkdirs() }
            val tmp = File(d, "$key.tmp")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 82, it) }
            tmp.renameTo(File(d, "$key.webp"))
            File(d, "$key.png").delete()
        }
    }

    /** Reads the soft pictures of the tabs that have none in memory, then [done] (on the main thread). */
    fun load(ctx: Context, tabs: List<Tab>, done: () -> Unit) {
        val want = tabs.filter { it.thumb == null && it.shot == null && !it.isPrivate && !it.blank }
        if (want.isEmpty()) return
        val keys = want.map { it to it.key }
        Tabs.later {
            val got = keys.mapNotNull { (t, k) ->
                // Read at half the memory (no see-through parts to keep); an older, small one still shows until replaced.
                val f = File(dir(ctx), "$k.webp").takeIf { it.exists() } ?: File(dir(ctx), "$k.png")
                val o = android.graphics.BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
                if (!f.exists()) null else android.graphics.BitmapFactory.decodeFile(f.path, o)?.let { t to it }
            }
            if (got.isNotEmpty()) main.post {
                val at = android.os.SystemClock.uptimeMillis()
                for ((t, b) in got) if (t.shot == null) { t.shot = b; t.shotAt = at }
                done()
            }
        }
    }

    /** Takes away the pictures of tabs that aren't open any more. */
    fun prune(ctx: Context, keep: Set<String>) {
        dir(ctx).listFiles()?.forEach { f -> if (f.name.substringBefore('.') !in keep) f.delete() }
    }

    fun forgetAll(ctx: Context) { Tabs.later { dir(ctx).listFiles()?.forEach { it.delete() } } }
}
