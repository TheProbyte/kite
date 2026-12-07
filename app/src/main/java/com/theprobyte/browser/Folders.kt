package com.theprobyte.browser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A page kept in a folder: only its address and names. Nothing loads until it's opened. */
class Kept(val url: String, val title: String, val label: String? = null) {
    val name get() = label ?: Address.name(title, url)
}

/** A folder of pages kept for later, named by you (or by Tidy up after a site). */
class Folder(var name: String, val pages: ArrayList<Kept> = ArrayList()) {
    fun copy() = Folder(name, ArrayList(pages))
}

/**
 * Folders of pages kept for later, offline: tabs put away without their pages loaded, to open again when wanted.
 * Kept on the phone in `folders.json` (temp file then renamed, by the tabs' writer), never a private tab's, gone with
 * Forget all.
 */
object Folders {
    val all = ArrayList<Folder>()
    private var loaded = false
    private var demo = false

    private fun file(ctx: Context) = File(ctx.filesDir, "folders.json")

    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = file(ctx)
            if (!f.exists()) return
            val a = JSONObject(f.readText()).getJSONArray("folders")
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val pages = ArrayList<Kept>()
                val p = o.optJSONArray("pages") ?: JSONArray()
                for (j in 0 until p.length()) {
                    val q = p.getJSONObject(j)
                    val url = q.optString("url")
                    if (url.isNotEmpty()) pages.add(Kept(url, q.optString("title"), q.optString("label").takeIf { it.isNotBlank() }))
                }
                all.add(Folder(o.optString("name").ifBlank { "Folder" }, pages))
            }
        } catch (e: Exception) { all.clear() }
    }

    fun save(ctx: Context) {
        if (demo) return
        val a = JSONArray()
        for (f in all) a.put(JSONObject().put("name", f.name).put("pages", JSONArray().apply {
            for (k in f.pages) put(JSONObject().put("url", k.url).put("title", k.title).apply { k.label?.let { put("label", it) } })
        }))
        val text = JSONObject().put("folders", a).toString()
        val f = file(ctx)
        Tabs.later {
            val tmp = File(f.parentFile, "folders.json.tmp")
            tmp.writeText(text)
            tmp.renameTo(f)
        }
    }

    fun named(name: String): Folder? = all.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }

    /** The folder called [name], made at the end if there's none. */
    fun called(name: String): Folder = named(name) ?: Folder(name.trim()).also { all.add(it) }

    /** Puts [tabs] into [f] as pages kept for later (private tabs and new tab pages never). */
    fun keep(ctx: Context, f: Folder, tabs: List<Tab>) {
        for (t in tabs) if (!t.isPrivate && !t.blank) f.pages.add(Kept(t.url, t.title, t.label))
        save(ctx)
    }

    /** Every folder as it is now, for the pill to bring back. */
    fun snapshot(): List<Folder> = all.map { it.copy() }

    fun restore(ctx: Context, snap: List<Folder>) {
        all.clear()
        all.addAll(snap.map { it.copy() })
        save(ctx)
    }

    /** Forget all: every folder goes. */
    fun forget(ctx: Context) {
        all.clear()
        if (!demo) Tabs.later { file(ctx).delete() }
    }

    /** Screenshots: made-up folders, in memory only. */
    fun useDemo(list: List<Folder>) {
        demo = true
        loaded = true
        all.clear()
        all.addAll(list)
    }
}

/**
 * Tidy up's plan for the tabs, made on the phone from their addresses and titles alone: copies of a page open twice
 * (the one you're on, else the newest, stays), shorter, clearer names ([Address.shortName]), 3 or more tabs from
 * one site to keep in a folder named after it, and tabs untouched a week to keep for later. The tab you're on and
 * new tab pages are never put away. Plain JVM, tested in `TidyPlanTest`.
 */
object TidyPlan {
    class Page(val url: String, val title: String, val label: String? = null, val old: Boolean = false, val here: Boolean = false)

    class Plan(
        /** Copies to close. */
        val copies: List<Int>,
        /** New names, by tab. */
        val names: Map<Int, String>,
        /** A site's name and its tabs, to keep in a folder of that name. */
        val groups: List<Pair<String, List<Int>>>,
        /** Tabs untouched a week, to keep for later. */
        val old: List<Int>,
    ) {
        val empty get() = copies.isEmpty() && names.isEmpty() && groups.isEmpty() && old.isEmpty()
    }

    /** The same page: its address without what's after a #, a trailing slash or www. */
    fun same(url: String): String = url.substringBefore('#').removeSuffix("/").replaceFirst("://www.", "://")

    fun plan(pages: List<Page>): Plan {
        val copies = ArrayList<Int>()
        val byUrl = pages.indices.filter { pages[it].url.isNotEmpty() }.groupBy { same(pages[it].url) }
        for ((_, ix) in byUrl) {
            if (ix.size < 2) continue
            val stays = ix.firstOrNull { pages[it].here } ?: ix.last()
            copies.addAll(ix.filter { it != stays && !pages[it].here })
        }
        val left = pages.indices.filter { it !in copies && pages[it].url.isNotEmpty() }
        val names = LinkedHashMap<Int, String>()
        for (i in left) {
            val p = pages[i]
            if (p.label != null) continue
            val short = Address.shortName(p.title, p.url)
            if (short.isNotBlank() && short != Address.name(p.title, p.url)) names[i] = short
        }
        val groups = ArrayList<Pair<String, List<Int>>>()
        val bySite = left.filter { !pages[it].here }.groupBy { Address.site(Address.host(pages[it].url)) }
        for ((site, ix) in bySite) {
            if (site.isEmpty() || ix.size < 3) continue
            val p = pages[ix.first()]
            groups.add(Address.siteTitle(p.title, p.url) to ix)
        }
        val grouped = groups.flatMap { it.second }.toSet()
        val old = left.filter { pages[it].old && !pages[it].here && it !in grouped }
        return Plan(copies.sorted(), names, groups, old)
    }
}
