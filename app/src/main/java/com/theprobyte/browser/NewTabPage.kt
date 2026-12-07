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
 * favorites four across and a big search pill. Tap a favorite to open it here; hold it to open it in a new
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
    private val search = Ui.hbox(ctx)
    private var shownFor = ""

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

        // The big search pill: tapping it opens the address screen with the keyboard up.
        search.background = Glass(26 * d, d, null, Glass.Depth.WELL)
        search.gravity = Gravity.CENTER_VERTICAL
        search.setPadding((18 * d).toInt(), 0, (18 * d).toInt(), 0)
        search.minimumHeight = (56 * d).toInt()
        search.addView(GlyphView(ctx, Glyphs.G.SEARCH, Retro.DIM), LinearLayout.LayoutParams((20 * d).toInt(), (20 * d).toInt()).apply { rightMargin = (12 * d).toInt() })
        val words = Ui.text(ctx, "", 16f, Fonts.body, Retro.DIM)
        search.addView(words, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        search.tag = words
        Ui.pressable(search, 0.97f)
        search.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); browser.openAddress() }
        col.addView(search, Ui.lp(top = (18 * d).toInt(), bottom = (14 * d).toInt()))
        scroll.addView(col, LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(scroll, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    /** Room at the top for the status bar (the sky goes on under it) and under it for the dock. */
    fun inset(top: Int, bottom: Int) {
        if (scroll.paddingBottom != bottom || scroll.paddingTop != top) scroll.setPadding(0, top, 0, bottom)
    }

    fun refresh() {
        val h = LocalTime.now().hour
        hello.text = when (h) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            in 18..22 -> "Good evening"
            else -> "Still up"
        }
        val prefs = KiteApp.prefs(context)
        val n = prefs.blockedAll
        sub.text = if (Tabs.now?.isPrivate == true) "Private: kept out of history, and its sites forgotten once it closes" else if (n > 0) "${"%,d".format(n)} tracker${if (n == 1L) "" else "s"} kept away so far" else "Trackers are kept away as you go"
        (search.tag as? android.widget.TextView)?.text = "Search ${Engines.at(prefs.engine).name} or type an address"
        sayCarry()
        val favs = Store.favorites ?: emptyList()
        val key = favs.joinToString("|") { it.url + it.title + (it.icon != null) }
        if (key == shownFor && grid.childCount > 0) { sky.go(); return }
        shownFor = key
        grid.removeAllViews()
        if (favs.isEmpty()) {
            grid.addView(Ui.text(context, "Pages you add to favorites from the menu wait here, a tap away.", 13.5f, Fonts.body, Retro.DIM), Ui.lp(bottom = (4 * d).toInt()))
        } else {
            grid.addView(Ui.label(context, "Favorites"), Ui.lp(bottom = (10 * d).toInt()))
            for (row in favs.take(8).chunked(4)) {
                val line = Ui.hbox(context)
                for (f in row) line.addView(tile(f), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                for (i in row.size until 4) line.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
                grid.addView(line, Ui.lp(bottom = (12 * d).toInt()))
            }
        }
        sky.go()
    }

    /** The tab read part way down most lately (in the last 3 days), other than this one. */
    private fun sayCarry() {
        val now = System.currentTimeMillis()
        val t = Tabs.all.filter { it !== Tabs.now && !it.blank && it.read in 0.05f..0.95f && now - it.seenAt < 3 * 86_400_000L }
            .maxByOrNull { it.seenAt }
        carryTab = t
        if (t == null) { carry.visibility = View.GONE; return }
        carryTile.set(t.url, t.icon)
        carryTitle.text = t.name
        carrySub.text = "${(t.read * 100).toInt()}% read · ${Address.site(Address.host(t.url))}"
        carry.contentDescription = "Carry on reading ${t.name}"
        carry.visibility = View.VISIBLE
    }

    private fun tile(f: Favorite): View {
        val v = Ui.vbox(context)
        v.gravity = Gravity.CENTER_HORIZONTAL
        val t = SiteTile(context, 58f)
        t.set(f.url, f.icon)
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
