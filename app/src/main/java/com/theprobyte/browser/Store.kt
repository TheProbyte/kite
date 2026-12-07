package com.theprobyte.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/** A favorite: a page kept on the new tab page, with its icon once it's been seen. */
class Favorite(val url: String, var title: String, var icon: Bitmap?, val added: Long)

/** A visit: a page in history, when it was last opened and how often. */
class Visit(val url: String, val title: String, val at: Long, val visits: Int)

/**
 * Favorites and history, in SQLite (kite.db). Every change is written by one background writer, in order;
 * reading goes through another thread and answers on the main one. Favorites are kept in memory too, so the
 * new tab page never waits for the disk. Nothing here leaves the phone.
 */
object Store {
    private val main = Handler(Looper.getMainLooper())
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "kite-store").apply { isDaemon = true } }
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "kite-read").apply { isDaemon = true } }
    private var helper: Helper? = null
    private val listeners = ArrayList<() -> Unit>()

    /** In memory, newest first; null until read. */
    var favorites: List<Favorite>? = null
        private set

    /** The demo's favorites and history (screenshots): nothing is read or written. */
    private var demo = false

    private fun db(ctx: Context): SQLiteDatabase = (helper ?: Helper(ctx.applicationContext).also { helper = it }).writableDatabase

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "kite.db", null, 1) {
        override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE history (url TEXT PRIMARY KEY, title TEXT, at INTEGER, visits INTEGER)")
            db.execSQL("CREATE INDEX history_at ON history(at)")
            db.execSQL("CREATE TABLE favorites (url TEXT PRIMARY KEY, title TEXT, icon BLOB, added INTEGER)")
        }
        override fun onUpgrade(db: SQLiteDatabase, from: Int, to: Int) {}
    }

    fun listen(l: () -> Unit) { listeners.add(l) }
    fun unlisten(l: () -> Unit) { listeners.remove(l) }
    private fun changed() = main.post { for (l in listeners.toList()) l() }

    /** Reads the favorites (once), and forgets history older than Settings keeps. */
    fun start(ctx: Context) {
        if (favorites != null || demo) return
        val days = KiteApp.prefs(ctx).historyDays
        reader.execute {
            val list = ArrayList<Favorite>()
            try {
                db(ctx).rawQuery("SELECT url, title, icon, added FROM favorites ORDER BY added DESC", null).use { c ->
                    while (c.moveToNext()) list.add(Favorite(c.getString(0), c.getString(1) ?: "", c.getBlob(2)?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size) }, c.getLong(3)))
                }
            } catch (e: Exception) { }
            main.post { if (!demo) { favorites = list; changed() } }
        }
        // Off keeps what's there (History clears it); a length forgets what's older, from the next start.
        if (days > 0) writer.execute {
            try { db(ctx).delete("history", "at < ?", arrayOf((System.currentTimeMillis() - days * 86_400_000L).toString())) } catch (e: Exception) { }
        }
    }

    // ---- History ----

    /** A page opened: kept in history (unless Settings keeps none, or it's not a web page). */
    fun visit(ctx: Context, url: String, title: String?) {
        if (demo || !url.startsWith("http") || KiteApp.prefs(ctx).historyDays == 0) return
        val now = System.currentTimeMillis()
        writer.execute {
            try {
                val db = db(ctx)
                val v = ContentValues().apply { put("at", now); if (!title.isNullOrBlank()) put("title", title) }
                if (db.update("history", v, "url = ?", arrayOf(url)) > 0) db.execSQL("UPDATE history SET visits = visits + 1 WHERE url = ?", arrayOf(url))
                else db.insert("history", null, v.apply { put("url", url); put("visits", 1); if (!containsKey("title")) put("title", "") })
            } catch (e: Exception) { }
        }
    }

    /** A page's title arrived after it was kept. */
    fun titled(ctx: Context, url: String, title: String) {
        if (demo || !url.startsWith("http") || title.isBlank()) return
        writer.execute {
            try { db(ctx).update("history", ContentValues().apply { put("title", title) }, "url = ?", arrayOf(url)) } catch (e: Exception) { }
        }
    }

    /** History, newest first; [q] narrows it to pages whose address or title has those words. */
    fun history(ctx: Context, q: String, limit: Int, done: (List<Visit>) -> Unit) {
        if (demo) { done(DemoPages.history().filter { matches(it.url, it.title, q) }.take(limit)); return }
        reader.execute {
            val out = ArrayList<Visit>()
            try {
                val words = Words.fold(q).split(' ').filter { it.isNotEmpty() }
                val where = words.joinToString(" AND ") { "(url LIKE ? OR title LIKE ?)" }
                val args = words.flatMap { listOf("%$it%", "%$it%") }.toTypedArray()
                db(ctx).rawQuery("SELECT url, title, at, visits FROM history" + (if (words.isEmpty()) "" else " WHERE $where") +
                    " ORDER BY at DESC LIMIT $limit", args).use { c ->
                    while (c.moveToNext()) out.add(Visit(c.getString(0), c.getString(1) ?: "", c.getLong(2), c.getInt(3)))
                }
            } catch (e: Exception) { }
            main.post { done(out) }
        }
    }

    /** What to offer while an address is typed: pages you've been to, most visited and newest first. */
    fun suggest(ctx: Context, q: String, done: (List<Visit>) -> Unit) {
        if (demo) { done(DemoPages.history().filter { matches(it.url, it.title, q) }.sortedByDescending { it.visits }.take(6)); return }
        reader.execute {
            val out = ArrayList<Visit>()
            try {
                val w = q.trim().lowercase()
                if (w.isNotEmpty()) {
                    // Addresses that start with what's typed first, then any with it in the address or title.
                    db(ctx).rawQuery("SELECT url, title, at, visits FROM history WHERE url LIKE ? OR url LIKE ? OR url LIKE ? OR title LIKE ? " +
                        "ORDER BY (url LIKE ? OR url LIKE ?) DESC, visits DESC, at DESC LIMIT 6",
                        arrayOf("https://$w%", "https://www.$w%", "%$w%", "%$w%", "https://$w%", "https://www.$w%")).use { c ->
                        while (c.moveToNext()) out.add(Visit(c.getString(0), c.getString(1) ?: "", c.getLong(2), c.getInt(3)))
                    }
                }
            } catch (e: Exception) { }
            main.post { done(out) }
        }
    }

    private fun matches(url: String, title: String, q: String): Boolean {
        val words = Words.fold(q).split(' ').filter { it.isNotEmpty() }
        val hay = Words.fold("$url $title")
        return words.all { hay.contains(it) }
    }

    /** One page out of history; [back] puts it back as it was (undo). */
    fun forget(ctx: Context, v: Visit) {
        if (demo) return
        writer.execute { try { db(ctx).delete("history", "url = ?", arrayOf(v.url)) } catch (e: Exception) { } }
    }

    fun remember(ctx: Context, v: Visit) {
        if (demo) return
        writer.execute {
            try {
                db(ctx).insertWithOnConflict("history", null, ContentValues().apply {
                    put("url", v.url); put("title", v.title); put("at", v.at); put("visits", v.visits)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (e: Exception) { }
        }
    }

    /** Every page of [sites] goes from history (This site › Hold to forget this site). */
    fun forgetSite(ctx: Context, sites: Set<String>) {
        if (demo || sites.isEmpty()) return
        writer.execute {
            try {
                val db = db(ctx)
                val urls = ArrayList<String>()
                for (site in sites) db.rawQuery("SELECT url FROM history WHERE url LIKE ?", arrayOf("%$site%")).use { c ->
                    while (c.moveToNext()) c.getString(0)?.let { if (Address.site(Address.host(it)) == site) urls.add(it) }
                }
                for (u in urls) db.delete("history", "url = ?", arrayOf(u))
            } catch (e: Exception) { }
        }
    }

    /** Which of [sites] are in history or favorites (so they weren't only visited privately). */
    fun sitesKnown(ctx: Context, sites: Set<String>, done: (Set<String>) -> Unit) {
        val favs = favorites.orEmpty().map { Address.site(Address.host(it.url)) }.toSet()
        if (demo) { done(sites.intersect(favs)); return }
        reader.execute {
            val out = HashSet<String>(sites.intersect(favs))
            try {
                val db = db(ctx)
                for (site in sites) if (site !in out) db.rawQuery("SELECT url FROM history WHERE url LIKE ?", arrayOf("%$site%")).use { c ->
                    while (c.moveToNext()) if (Address.site(Address.host(c.getString(0) ?: "")) == site) { out.add(site); break }
                }
            } catch (e: Exception) { }
            main.post { done(out) }
        }
    }

    /** History since [since] goes (0: all of it). [done] hears how many pages went. */
    fun clearHistory(ctx: Context, since: Long, done: (Int) -> Unit) {
        if (demo) { done(0); return }
        writer.execute {
            val n = try { db(ctx).delete("history", "at >= ?", arrayOf(since.toString())) } catch (e: Exception) { 0 }
            main.post { done(n) }
        }
    }

    // ---- Favorites ----

    fun isFavorite(url: String?): Boolean = url != null && favorites?.any { it.url == url } == true

    fun addFavorite(ctx: Context, url: String, title: String, icon: Bitmap?) {
        val list = favorites ?: emptyList()
        if (list.any { it.url == url }) return
        val f = Favorite(url, title, icon, System.currentTimeMillis())
        favorites = listOf(f) + list
        changed()
        if (demo) return
        val bytes = icon?.let { png(it) }
        writer.execute {
            try {
                db(ctx).insertWithOnConflict("favorites", null, ContentValues().apply {
                    put("url", url); put("title", title); put("added", f.added); if (bytes != null) put("icon", bytes)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            } catch (e: Exception) { }
        }
    }

    /** Takes a favorite away; the answer puts it back where it was (undo). */
    fun removeFavorite(ctx: Context, url: String): (() -> Unit)? {
        val list = favorites ?: return null
        val f = list.firstOrNull { it.url == url } ?: return null
        favorites = list - f
        changed()
        if (!demo) writer.execute { try { db(ctx).delete("favorites", "url = ?", arrayOf(url)) } catch (e: Exception) { } }
        return {
            favorites = (favorites ?: emptyList()).filter { it.url != url }.plus(f).sortedByDescending { it.added }
            changed()
            if (!demo) {
                val bytes = f.icon?.let { png(it) }
                writer.execute {
                    try {
                        db(ctx).insertWithOnConflict("favorites", null, ContentValues().apply {
                            put("url", f.url); put("title", f.title); put("added", f.added); if (bytes != null) put("icon", bytes)
                        }, SQLiteDatabase.CONFLICT_REPLACE)
                    } catch (e: Exception) { }
                }
            }
        }
    }

    fun renameFavorite(ctx: Context, url: String, title: String) {
        val f = favorites?.firstOrNull { it.url == url } ?: return
        f.title = title
        changed()
        if (!demo) writer.execute { try { db(ctx).update("favorites", ContentValues().apply { put("title", title) }, "url = ?", arrayOf(url)) } catch (e: Exception) { } }
    }

    /** A page's icon arrived: a favorite of that page keeps it (small). */
    fun iconFor(ctx: Context, url: String, icon: Bitmap) {
        val f = favorites?.firstOrNull { it.url == url } ?: return
        if (f.icon != null && f.icon!!.width >= icon.width) return
        f.icon = icon
        changed()
        if (demo) return
        val bytes = png(icon)
        writer.execute { try { db(ctx).update("favorites", ContentValues().apply { put("icon", bytes) }, "url = ?", arrayOf(url)) } catch (e: Exception) { } }
    }

    private fun png(b: Bitmap): ByteArray {
        val s = if (b.width > 96) Bitmap.createScaledBitmap(b, 96, 96 * b.height / b.width.coerceAtLeast(1), true) else b
        return ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Screenshots: made-up favorites and history, in memory only. */
    fun useDemo() {
        demo = true
        favorites = DemoPages.favorites()
        changed()
    }
}
