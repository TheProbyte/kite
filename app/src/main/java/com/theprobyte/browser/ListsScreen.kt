package com.theprobyte.browser

import android.annotation.SuppressLint
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * Favorites, or history (by day, newest first). Tap a page to open it in the tab you're on; the cross at a
 * row's end takes it out (the pill brings it back). Search in the dock narrows the list as you type; in
 * history, the bin clears the last hour, today or everything (the pill brings that back too).
 */
@SuppressLint("ViewConstructor")
class ListsScreen(host: MainActivity, private val browser: BrowserScreen, private val kind: Kind) : Screen(host) {
    enum class Kind { FAVORITES, HISTORY }

    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val search = Ui.input(context, if (kind == Kind.HISTORY) "Search history" else "Search favorites")
    private var asked = 0
    private val listener = { if (kind == Kind.FAVORITES) { if (quiet) quiet = false else build() } }
    /** A favorite just taken out here: its row already went, so the list isn't built again for it. */
    private var quiet = false

    /** Older history still to be shown (newest first), added above as you scroll up to it. */
    private var rest: List<Item> = emptyList()
    /** The oldest day shown, and its group, so older rows of that day join it. */
    private var topDay: LocalDate? = null
    private var topGroup: LinearLayout? = null
    private val rows = HashMap<Item, View>()
    private val again = Runnable { build() }
    private var moreAsked = false
    private val nearTop = android.view.ViewTreeObserver.OnScrollChangedListener {
        if (!moreAsked && rest.isNotEmpty() && page.scroll.scrollY < height * 1.5f) { moreAsked = true; post { moreAsked = false; more() } }
    }

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (16 * d).toInt())
        head.addView(Ui.title(context, if (kind == Kind.HISTORY) "History" else "Favorites", 30f))
        val days = KiteApp.prefs(context).historyDays
        head.addView(Ui.text(context, if (kind == Kind.HISTORY) (if (days == 0) "Kite keeps no history now (Settings › Privacy)" else "Kept on this phone for ${daysWords(days)}")
            else "On the new tab page, a tap away", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())

        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        search.setOnEditorActionListener { _, _, _ -> host.hideKeyboard(); true }
        val lead = GlyphTap(context, Glyphs.G.SEARCH, Retro.DIM) { host.showKeyboard(search) }
        val pill = Ui.pill(context, null, search)
        pill.addView(lead, 0, LinearLayout.LayoutParams((26 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
        pill.minimumHeight = (52 * d).toInt()
        bar.addView(pill, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt() })
        if (kind == Kind.HISTORY) {
            val bin = RoundButton(context, Glyphs.G.TRASH) {}
            bin.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); clearMenu(v) }
            bin.contentDescription = "Clear history"
            bar.addView(bin, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (10 * d).toInt() })
        }
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            // Read again once typing pauses a moment, not for every letter.
            override fun afterTextChanged(s: Editable?) { removeCallbacks(again); postDelayed(again, 140L) }
        })
        Store.listen(listener)
        build(animate = true)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Older history is added above as you scroll up toward it, never all at once.
        page.scroll.viewTreeObserver.addOnScrollChangedListener(nearTop)
    }


    override fun onDetachedFromWindow() {
        page.scroll.viewTreeObserver.removeOnScrollChangedListener(nearTop)
        super.onDetachedFromWindow()
    }

    override fun onLeaving() { Store.unlisten(listener); browser.onTop() }

    override fun onBack(): Boolean {
        if (search.text.isNotEmpty()) { search.setText(""); host.hideKeyboard(); return true }
        return false
    }

    private fun daysWords(n: Int) = when { n >= 3650 -> "as long as you like"; n == 1 -> "a day"; else -> "$n days" }

    private fun build(animate: Boolean = false) {
        val q = search.text.toString().trim()
        val n = ++asked
        if (kind == Kind.FAVORITES) {
            val all = Store.favorites ?: emptyList()
            val w = Words.fold(q)
            show(all.filter { q.isEmpty() || Words.fold(it.title + " " + it.url).contains(w) }.map { Item(it.url, it.title, it.icon, it.added) }, q, animate)
            return
        }
        Store.history(context, q, 1000) { visits -> if (n == asked) show(visits.map { Item(it.url, Address.name(it.title, it.url), null, it.at, it) }, q, animate) }
    }

    private class Item(val url: String, val title: String, val icon: android.graphics.Bitmap?, val at: Long, val visit: Visit? = null)


    private fun show(items: List<Item>, q: String, animate: Boolean) {
        list.removeAllViews()
        rows.clear()
        topDay = null; topGroup = null; rest = emptyList()
        if (items.isEmpty()) {
            val mark = EmptyMark(context)
            list.addView(mark, Ui.lp(h = (150 * d).toInt()))
            list.addView(Ui.text(context, when {
                q.isNotEmpty() -> "Nothing matches “$q”"
                kind == Kind.HISTORY -> "Pages you open show here"
                else -> "Add a page from the menu's star and it waits here"
            }, 15f, Fonts.body, Retro.DIM).apply { gravity = Gravity.CENTER }, Ui.lp(bottom = (20 * d).toInt()))
            if (animate) Motion.enter(listOf(mark))
            return
        }
        val parts = ArrayList<View>()
        if (kind == Kind.FAVORITES) {
            val g = SettingsUi.group(context, items.map { row(it) })
            list.addView(g, Ui.lp())
            parts.add(g)
        } else {
            // The newest first, nearest the thumb; the rest wait until scrolled up to.
            parts.addAll(addDays(items.take(CHUNK)))
            rest = items.drop(CHUNK)
        }
        if (animate) Motion.enter(parts.takeLast(4), step = 30L)
        page.scroll.post { page.scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** The next older history above what's shown, the page staying where it is under the finger. */
    private fun more() {
        if (rest.isEmpty()) return
        val chunk = rest.take(CHUNK)
        rest = rest.drop(CHUNK)
        val inner = page.scroll.getChildAt(0) ?: return
        val fromFoot = inner.height - page.scroll.scrollY
        addDays(chunk)
        page.scroll.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                page.scroll.viewTreeObserver.removeOnPreDrawListener(this)
                page.scroll.scrollTo(0, inner.height - fromFoot)
                return true
            }
        })
    }

    /** History rows (newest first) added above what's there, by day (oldest day on top, today lowest); the new groups. */
    private fun addDays(items: List<Item>): List<View> {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val made = ArrayList<View>()
        for ((day, group) in items.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }) {
            val g = topGroup
            if (day == topDay && g != null) {
                // Older pages of the day at the top: they join its group, above what's there.
                for (it in group) {
                    g.addView(divider(), 0, Ui.lp(h = d.toInt().coerceAtLeast(1)))
                    g.addView(row(it).apply { minimumHeight = (58 * d).toInt() }, 0, Ui.lp())
                }
                continue
            }
            val label = when (day) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + day.dayOfMonth + " " +
                    day.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())
            }
            val ng = SettingsUi.group(context, group.reversed().map { row(it) })
            list.addView(ng, 0, Ui.lp())
            list.addView(Ui.label(context, label), 0, Ui.lp(top = (10 * d).toInt(), bottom = (8 * d).toInt()))
            topDay = day
            topGroup = ng
            made.add(0, ng)
        }
        return made
    }

    private fun divider() = View(context).apply { setBackgroundColor(Retro.withAlpha(Retro.INK, 0.08f)) }

    private fun row(it: Item): View {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        val t = SiteTile(context, 38f)
        t.set(it.url, it.icon, it.title)
        r.addView(t, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        val col = Ui.vbox(context)
        col.addView(Ui.text(context, it.title.ifEmpty { Address.host(it.url) }, 15f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        val sub = Address.host(it.url) + if (kind == Kind.HISTORY) " · " + Words.clock(context, it.at) else ""
        col.addView(Ui.text(context, sub, 12.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END; fontFeatureSettings = "tnum" })
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        r.addView(GlyphTap(context, Glyphs.G.CLOSE, Retro.DIM) { _ -> takeOut(it) }.apply { contentDescription = "Take out" })
        r.isClickable = true
        r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); browser.go(it.url); host.popTo { s -> s is BrowserScreen } }
        Hold.attach(r) { _, _ ->
            MenuPop(context, r, listOf(
                MenuPop.Row("Open in a new tab", Glyphs.G.PLUS) { browser.newTab(it.url); host.popTo { s -> s is BrowserScreen } },
                MenuPop.Row("Copy link", Glyphs.G.COPY) { browser.copy(it.url, "Link copied") },
                MenuPop.Row("Share", Glyphs.G.SHARE) { browser.share(it.url, it.title) },
            ), { s -> host.note(s) }).also { m -> m.open(this) }
        }
        r.contentDescription = it.title
        rows[it] = r
        return r
    }

    /**
     * [it]'s row fades where it was and what's around it glides into its place; the last row of a day takes its
     * day's name with it.
     */
    private fun unrow(it: Item) {
        val r = rows.remove(it) ?: return
        val g = r.parent as? LinearLayout ?: return
        val i = g.indexOfChild(r)
        val near = ArrayList<View>()
        for (k in 0 until list.childCount) near.add(list.getChildAt(k))
        for (k in 0 until g.childCount) near.add(g.getChildAt(k))
        Motion.flip(near) {
            // Its line goes with it: the one above it, or for the first row the one below.
            val line = if (i > 0) g.getChildAt(i - 1) else g.getChildAt(i + 1)
            if (line != null && line !is LinearLayout) g.removeView(line)
            if (g.childCount == 1) {
                // The day's last page: the day goes too.
                val at = list.indexOfChild(g)
                list.getChildAt(at - 1)?.let { l -> if (kind == Kind.HISTORY) Motion.fadeAway(list, l) }
                Motion.fadeAway(list, g)
                if (g === topGroup) { topGroup = null; topDay = null }
            } else Motion.fadeAway(g, r)
        }
        // The last one gone: the empty page says so.
        if (rows.isEmpty() && rest.isEmpty()) postDelayed({ if (rows.isEmpty()) build(animate = true) }, 260L)
    }

    private fun takeOut(it: Item) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        if (kind == Kind.FAVORITES) {
            quiet = true
            val back = Store.removeFavorite(context, it.url) ?: run { quiet = false; return }
            unrow(it)
            host.undo.show("Taken out of favorites") { back() }
        } else {
            val v = it.visit ?: return
            Store.forget(context, v)
            unrow(it)
            host.undo.show("Taken out of history") { Store.remember(context, v); build() }
        }
    }

    private fun clearMenu(anchor: View) {
        val now = System.currentTimeMillis()
        val midnight = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun clear(since: Long, words: String) {
            // What goes is read first, so the pill can bring it back.
            Store.history(context, "", 100_000) { all ->
                val going = all.filter { it.at >= since }
                Store.clearHistory(context, since) { n ->
                    build()
                    if (n == 0) { host.note("Nothing to clear"); return@clearHistory }
                    host.undo.show("$words cleared") { for (v in going) Store.remember(context, v); main.postDelayed({ build() }, 200) }
                }
            }
        }
        MenuPop(context, anchor, listOf(
            MenuPop.Row("The last hour", Glyphs.G.CLOCK) { clear(now - 3_600_000L, "The last hour") },
            MenuPop.Row("Today", Glyphs.G.CALENDAR) { clear(midnight, "Today") },
            MenuPop.Row("Everything", Glyphs.G.TRASH, color = Retro.BRICK) { clear(0L, "All history") },
        ), { host.note(it) }, header = Facts.view(context, "Clear history", "Cookies and sign-ins stay (Settings › Privacy clears them)", emptyList(), Retro.DIM)).open(this)
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private companion object {
        /** History rows built at a time. */
        const val CHUNK = 50
    }
}
