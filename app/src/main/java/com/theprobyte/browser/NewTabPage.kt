package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalTime

/**
 * A tab with no page: the hour's sky ([Sky]), a greeting to read at the top, then (nearest the thumb) your
 * favorites four across, just over the dock (its address is the search). Tap a favorite to open it here; hold it to open it in a new
 * tab or take it out.
 */
@SuppressLint("ViewConstructor")
class NewTabPage(ctx: Context, private val browser: BrowserScreen) : FrameLayout(ctx) {
    private val d = resources.displayMetrics.density
    private val sky = Sky(ctx, browser) { visibility == View.VISIBLE }
    private val scroll = ScrollView(ctx)
    private val col = Ui.vbox(ctx)
    private val hello = Ui.title(ctx, "", 34f)
    private val sub = Ui.text(ctx, "", 14f, Fonts.body, Retro.DIM)
    private val grid = Ui.vbox(ctx)
    /** Carry on: the tab you were reading part way down, a tap away. */
    private val carry = Ui.hbox(ctx)
    private val carryTile = SiteTile(ctx, 40f)
    private val carryTitle = Ui.text(ctx, "", 15f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val carrySub = Ui.text(ctx, "", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum"; isSingleLine = true }
    private var carryTab: Tab? = null
    private var shownFor = ""
    /** Favorites' tiles and lines, kept: a change moves what's there rather than building it all again. */
    private val tiles = HashMap<String, View>()
    private val lines = ArrayList<LinearLayout>()
    private val favLabel by lazy { Ui.label(context, "Favorites") }
    private val emptyWords by lazy { Ui.text(context, "Pages you add to favorites from the menu wait here, a tap away.", 13.5f, Fonts.body, Retro.DIM) }

    init {
        addView(sky, LayoutParams(Ui.MATCH, Ui.MATCH))
        scroll.isFillViewport = true
        scroll.isVerticalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        col.gravity = Gravity.BOTTOM
        col.setPadding((18 * d).toInt(), (24 * d).toInt(), (18 * d).toInt(), 0)
        col.addView(hello, Ui.lp())
        col.addView(sub, Ui.lp(top = (2 * d).toInt(), bottom = (26 * d).toInt()))
        carry.background = Glass(22 * d, d, null, Glass.Depth.PANEL)
        carry.gravity = Gravity.CENTER_VERTICAL
        carry.setPadding((12 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        carry.addView(carryTile)
        val cw = Ui.vbox(ctx)
        cw.addView(Ui.label(ctx, "Carry on reading"))
        cw.addView(carryTitle, Ui.lp(top = (3 * d).toInt()))
        cw.addView(carrySub)
        carry.addView(cw, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (12 * d).toInt() })
        Ui.pressable(carry, 0.97f)
        carry.setOnClickListener {
            val t = carryTab ?: return@setOnClickListener
            val i = Tabs.all.indexOf(t)
            if (i >= 0) { Buzz.buzz(it, Buzz.Kind.TICK); browser.select(i, from = 1) }
        }
        carry.visibility = View.GONE
        col.addView(carry, Ui.lp(bottom = (18 * d).toInt()))
        col.addView(grid, Ui.lp())

        // No search of its own: the dock's address is right under it (one search, not two).
        col.addView(View(ctx), Ui.lp(h = (14 * d).toInt()))
        scroll.addView(col, LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(scroll, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    /** How much at its foot the dock and the navigation bar cover (left out of its picture). */
    val covered get() = scroll.paddingBottom

    /** Room at the top for the status bar (the sky goes on under it) and under it for the dock. */
    fun inset(top: Int, bottom: Int) {
        if (scroll.paddingBottom != bottom || scroll.paddingTop != top) scroll.setPadding(0, top, 0, bottom)
    }

    fun refresh() {
        Outside.ask(context) { sky.invalidate() }
        val h = LocalTime.now().hour
        val greet = when (h) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            in 18..22 -> "Good evening"
            else -> "Still up"
        }
        val prefs = KiteApp.prefs(context)
        val n = prefs.blockedAll
        val line = if (Tabs.now?.isPrivate == true) "Private: kept out of history, and its sites forgotten once it closes" else if (n > 0) "${"%,d".format(n)} tracker${if (n == 1L) "" else "s"} kept away so far" else "Trackers are kept away as you go"
        // Changing while it's in front of you (a new hour, the count going up), the words change in place.
        if (hello.text.toString() != greet) Motion.retell(listOf(hello)) { hello.text = greet }
        if (sub.text.toString() != line) Motion.retell(listOf(sub)) { sub.text = line }
        sayCarry()
        val favs = Store.favorites ?: emptyList()
        val key = favs.joinToString("|") { it.url + it.title + (it.icon != null) }
        if (key == shownFor && grid.childCount > 0) { sky.go(); return }
        val first = grid.childCount == 0
        shownFor = key
        favorites(favs.take(8), animate = !first && isShown)
        sky.go()
    }

    /**
     * The favorites four across, kept between changes: one taken out fades where it was and the rest glide into
     * its place; one added fades in.
     */
    private fun favorites(favs: List<Favorite>, animate: Boolean) {
        val keys = favs.map { it.url + "\u0000" + it.title + (it.icon != null) }
        val moving = ArrayList<View>()
        moving.addAll(tiles.values); moving.add(favLabel); moving.add(emptyWords)
        val fresh = ArrayList<View>()
        val change = {
            for ((k, v) in tiles.entries.toList()) if (k !in keys) {
                tiles.remove(k)
                val p = v.parent as? android.view.ViewGroup
                if (p != null && animate) Motion.fadeAway(p, v) else p?.removeView(v)
            }
            for (l in lines) l.removeAllViews()
            grid.removeAllViews()
            if (favs.isEmpty()) {
                grid.addView(emptyWords, Ui.lp(bottom = (4 * d).toInt()))
            } else {
                grid.addView(favLabel, Ui.lp(bottom = (10 * d).toInt()))
                for ((r, row) in favs.chunked(4).withIndex()) {
                    val l = lines.getOrNull(r) ?: Ui.hbox(context).also { lines.add(it) }
                    for ((i, f) in row.withIndex()) {
                        val k = keys[r * 4 + i]
                        val t = tiles[k] ?: tile(f).also { tiles[k] = it; fresh.add(it) }
                        (t.parent as? android.view.ViewGroup)?.removeView(t)
                        l.addView(t, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                    }
                    for (i in row.size until 4) l.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                    grid.addView(l, Ui.lp(bottom = (12 * d).toInt()))
                }
            }
            if (animate) for (v in fresh) { v.visibility = View.INVISIBLE; Motion.show(v, true, lift = 8f, grow = 0.06f) }
        }
        if (animate) Motion.flip(moving, change) else change()
    }

    /** The tab read part way down most lately (in the last 3 days), other than this one. */
    private fun sayCarry() {
        val now = System.currentTimeMillis()
        val t = Tabs.all.filter { it !== Tabs.now && !it.blank && it.read in 0.05f..0.95f && now - it.seenAt < 3 * 86_400_000L }
            .maxByOrNull { it.seenAt }
        carryTab = t
        // Coming or going while it's in front of you, it fades rather than pops.
        val soft = isShown
        if (t == null) { if (carry.visibility == View.VISIBLE) { if (soft) Motion.show(carry, false) else carry.visibility = View.GONE }; return }
        carryTile.set(t.url, t.icon, t.title)
        carryTitle.text = t.name
        carrySub.text = "${(t.read * 100).toInt()}% read · ${Address.site(Address.host(t.url))}"
        carry.contentDescription = "Carry on reading ${t.name}"
        if (carry.visibility != View.VISIBLE && soft) Motion.show(carry, true, lift = 8f) else carry.visibility = View.VISIBLE
    }

    private fun tile(f: Favorite): View {
        val v = Ui.vbox(context)
        v.gravity = Gravity.CENTER_HORIZONTAL
        val t = SiteTile(context, 58f)
        t.set(f.url, f.icon, f.title)
        v.addView(t)
        v.addView(Ui.text(context, f.title.ifEmpty { Address.host(f.url) }, 12.5f, Fonts.body, Retro.INK).apply {
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }, Ui.lp(top = (6 * d).toInt()).apply { leftMargin = (4 * d).toInt(); rightMargin = (4 * d).toInt() })
        v.contentDescription = f.title
        Ui.pressable(v, 0.94f)
        v.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); browser.go(f.url) }
        Hold.attach(v) { _, _ ->
            MenuPop(context, t, listOf(
                MenuPop.Row("Open in a new tab", Glyphs.G.PLUS) { browser.newTab(f.url) },
                MenuPop.Row("Copy link", Glyphs.G.COPY) { browser.copy(f.url, "Link copied") },
                MenuPop.Row("Take out of favorites", Glyphs.G.TRASH, color = Retro.BRICK, gap = true) {
                    val back = Store.removeFavorite(context, f.url) ?: return@Row
                    browser.host.undo.show("${f.title.ifEmpty { "It" }} taken out of favorites") { back() }
                },
            ), { browser.host.note(it) }, header = Facts.view(context, f.title, Address.host(f.url), emptyList(), Retro.DIM)).also { it.open(browser) }
        }
        return v
    }
}
