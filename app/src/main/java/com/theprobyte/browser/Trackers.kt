package com.theprobyte.browser

import android.content.Context

/**
 * Tracking prevention: requests to the hosts in `assets/trackers.txt` (and anything under them) are never
 * loaded, unless the page itself is on that site. Read once, in the background, the first time it's needed.
 * The matching is plain JVM ([Rules]), tested in `TrackersTest`.
 */
object Trackers {
    @Volatile private var rules: Rules? = null

    fun load(ctx: Context) {
        if (rules != null) return
        val app = ctx.applicationContext
        Thread {
            val hosts = try {
                app.assets.open("trackers.txt").bufferedReader().readLines()
            } catch (e: Exception) { emptyList() }
            rules = Rules(hosts)
        }.start()
    }

    /** Whether a request to [host] from a page on [pageHost] is kept away (on WebView's own thread). */
    fun blocks(host: String, pageHost: String): Boolean = rules?.blocks(host, pageHost) ?: false

    /** How many addresses the list has (0 until it's read). */
    val size: Int get() = rules?.size ?: 0

    class Rules(lines: List<String>) {
        private val hosts: Set<String> = lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toHashSet()

        val size get() = hosts.size

        /** [host] or a host it's under is on the list, and the page isn't on that same site. */
        fun blocks(host: String, pageHost: String): Boolean {
            val h = host.lowercase().trimEnd('.')
            if (h.isEmpty()) return false
            val listed = listedAs(h) ?: return false
            val page = pageHost.lowercase()
            // On the tracker's own site (its sign-in, its settings): it's the page itself, so it loads.
            if (page.isNotEmpty() && (page == listed || page.endsWith(".$listed") || Address.site(page) == Address.site(listed))) return false
            return true
        }

        /** The listed host that [h] is, or is under. */
        private fun listedAs(h: String): String? {
            var at = h
            while (true) {
                if (at in hosts) return at
                val dot = at.indexOf('.')
                if (dot < 0 || dot == at.length - 1) return null
                at = at.substring(dot + 1)
                if (!at.contains('.')) return null
            }
        }
    }
}
