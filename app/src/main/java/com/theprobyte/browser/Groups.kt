package com.theprobyte.browser

import java.util.IdentityHashMap

/**
 * A group of tabs, as Edge has them: made by dragging one tab onto another in the grid, shown there as one card
 * (its tabs in a little square of four), named by you (or by Tidy up after a site) and in a colour of its own,
 * which its tabs' cards wear everywhere. A group is only its tabs: once the last one closes, it's gone. Kept with
 * the tabs in tabs.json.
 */
class Group(var name: String, var color: Int) {
    /** Its tabs, in order. */
    fun members(): List<Tab> = Tabs.all.filter { it.group === this }

    /** Its name, or how many tabs it holds while it has none. */
    fun title(n: Int = members().size): String = name.ifBlank { if (n == 1) "1 tab" else "$n tabs" }

    /** Its colour to draw with. */
    val tone get() = Groups.COLORS[Math.floorMod(color, Groups.COLORS.size)]
}

object Groups {
    /** A group's colours: never mustard (the tab you're on is ringed in it) nor brick (it means danger). */
    val COLORS = intArrayOf(0xFF3E9E94.toInt(), 0xFFE2702F.toInt(), 0xFF9AA04A.toInt(), 0xFF5B8FC9.toInt(), 0xFFA587C9.toInt(), 0xFFD57A93.toInt())
    val NAMES = arrayOf("Teal", "Orange", "Green", "Blue", "Lilac", "Rose")

    /** Every group, in the order of its first tab. */
    fun all(): List<Group> = Tabs.all.mapNotNull { it.group }.distinct()

    /** The colour used least by the groups there are. */
    fun nextColor(): Int {
        val used = IntArray(COLORS.size)
        for (g in all()) used[Math.floorMod(g.color, COLORS.size)]++
        return used.indices.minByOrNull { used[it] } ?: 0
    }

    /** A new group, in the next colour. */
    fun make(name: String = ""): Group = Group(name, nextColor())

    /** [t] dropped onto [onto]: into its group (a new one if it has none), placed after that group's last tab. */
    fun join(t: Tab, onto: Tab): Group {
        val g = onto.group ?: make().also { onto.group = it }
        t.group = g
        gather(g, after = onto)
        return g
    }

    /** [g]'s tabs side by side, where the first of them is (or after [after]), in the order they were. */
    fun gather(g: Group, after: Tab? = null) {
        val now = Tabs.now
        val them = Tabs.all.filter { it.group === g }
        if (them.size < 2) return
        val anchor = after?.takeIf { it.group === g } ?: them.first()
        val rest = them.filter { it !== anchor }
        Tabs.all.removeAll(rest.toSet())
        val at = Tabs.all.indexOf(anchor)
        // Those that were before the anchor go before it; the rest after, in their order.
        val before = rest.filter { them.indexOf(it) < them.indexOf(anchor) }
        val after2 = rest.filter { them.indexOf(it) > them.indexOf(anchor) }
        Tabs.all.addAll(at + 1, after2)
        Tabs.all.addAll(at, before)
        Tabs.current = Tabs.all.indexOf(now).coerceAtLeast(0)
    }

    /** [g] undone: its tabs stay where they are, in no group. */
    fun ungroup(g: Group) { for (t in Tabs.all) if (t.group === g) t.group = null }

    /** The tabs as they are now (their order, groups and names), for the pill to bring back. */
    class Snap {
        private val order = ArrayList(Tabs.all)
        private val groups = IdentityHashMap<Tab, Group?>().apply { for (t in Tabs.all) put(t, t.group) }
        private val names = IdentityHashMap<Group, Pair<String, Int>>().apply { for (g in all()) put(g, g.name to g.color) }
        private val labels = IdentityHashMap<Tab, String?>().apply { for (t in Tabs.all) put(t, t.label) }

        /** Puts back what changed, on the tabs still open (a tab closed since stays closed). */
        fun restore() {
            val now = Tabs.now
            val open = Tabs.all.toHashSet()
            val back = order.filter { it in open }
            val others = Tabs.all.filter { it !in groups }
            Tabs.all.clear()
            Tabs.all.addAll(back)
            Tabs.all.addAll(others)
            for (t in Tabs.all) {
                if (groups.containsKey(t)) t.group = groups[t]
                if (labels.containsKey(t)) t.label = labels[t]
            }
            for ((g, nc) in names) { g.name = nc.first; g.color = nc.second }
            Tabs.current = Tabs.all.indexOf(now).coerceAtLeast(0)
        }
    }
}

/**
 * Tidy up's plan for the tabs, made on the phone from their addresses and titles alone: copies of a page open twice
 * (the one you're on, else the newest, stays), shorter, clearer names ([Address.shortName]), and 3 or more tabs from
 * one site, in no group yet, to put in a group named after it. New tab pages are left alone. Plain JVM, tested in
 * `TidyPlanTest`.
 */
object TidyPlan {
    class Page(val url: String, val title: String, val label: String? = null, val here: Boolean = false, val grouped: Boolean = false)

    class Plan(
        /** Copies to close. */
        val copies: List<Int>,
        /** New names, by tab. */
        val names: Map<Int, String>,
        /** A site's name and its tabs, to put in a group of that name. */
        val groups: List<Pair<String, List<Int>>>,
    ) {
        val empty get() = copies.isEmpty() && names.isEmpty() && groups.isEmpty()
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
        val bySite = left.filter { !pages[it].grouped }.groupBy { Address.site(Address.host(pages[it].url)) }
        for ((site, ix) in bySite) {
            if (site.isEmpty() || ix.size < 3) continue
            val p = pages[ix.first()]
            groups.add(Address.siteTitle(p.title, p.url) to ix)
        }
        return Plan(copies.sorted(), names, groups)
    }
}
