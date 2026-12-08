package com.theprobyte.browser

import android.annotation.SuppressLint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout

/**
 * Typing an address or a search, low in the dock with the keyboard up. Above it, nearest the thumb first:
 * searching for what's typed (or going to the address it names), your favorites and pages you've been to that
 * match. With nothing typed, the page you're on (copy, share, change its address) and the latest from history.
 */
@SuppressLint("ViewConstructor")
class AddressScreen(host: MainActivity, private val browser: BrowserScreen, start: String?) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val prefs = KiteApp.prefs(context)
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val field = Ui.input(context, "Search or type an address")
    private var asked = 0
    // Above init: init already fills the list (the page you're on), and what's declared below it isn't made yet.
    // What fill keeps between keystrokes, so rows stay where they are as you type and only what changed moves.
    private var pageLabel: View? = null
    private var pageCard: View? = null
    private val latelyLabel by lazy { Ui.label(context, "Lately") }
    private var group: LinearLayout? = null
    private val rowsBy = HashMap<String, View>()
    private var shownKeys = emptyList<String>()
    private var goGroup: LinearLayout? = null
    private val goTitle by lazy { Ui.text(context, "", 16f) }
    private val goSub by lazy { Ui.text(context, "", 13f, Fonts.body, Retro.DIM) }
    private val goGlyph by lazy { GlyphView(context, Glyphs.G.SEARCH, Retro.MUSTARD) }
    private var goQ = ""

    override val way: Way get() = Way.RISE

    init {
        page.content.setPadding((14 * d).toInt(), (20 * d).toInt(), (14 * d).toInt(), (8 * d).toInt())
        page.content.addView(list, Ui.lp())
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        field.setSelectAllOnFocus(true)
        val now = Tabs.now
        field.setText(start ?: if (now != null && !now.blank) (Address.searchedFor(now.url) ?: now.url) else "")
        field.setOnEditorActionListener { _, a, e ->
            if (a == EditorInfo.IME_ACTION_GO || e?.keyCode == KeyEvent.KEYCODE_ENTER) { go(field.text.toString()); true } else false
        }
        val clear = GlyphTap(context, Glyphs.G.CLOSE, Retro.DIM) { field.setText(""); host.showKeyboard(field) }
        val pill = Ui.pill(context, null, field, clear)
        pill.minimumHeight = (54 * d).toInt()
        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() }.apply { size = 48 })
        bar.addView(pill, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        // Listeners after the words are in: an EditText reports while it's still being built.
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = suggest(s?.toString().orEmpty(), typed = true)
        })
        suggest(field.text.toString(), typed = false)
    }

    override fun onShown() {
        host.showKeyboard(field)
        field.selectAll()
    }

    override fun onLeaving() { browser.onTop() }

    /** Typed words, made into the page to open. */
    private fun go(text: String) {
        val url = Address.resolve(text, Engines.at(prefs.engine)) ?: return
        host.hideKeyboard()
        browser.go(url)
        host.pop()
    }

    private fun suggest(text: String, typed: Boolean) {
        val n = ++asked
        val q = text.trim()
        val now = Tabs.now
        val showingPage = !typed && now != null && !now.blank
        // The page you're on is there as the screen rises; what's lately comes in under it when it's read.
        if (showingPage && pageCard == null) fill(q, emptyList(), emptyList(), true)
        if (q.isEmpty() || showingPage) {
            Store.history(context, "", 5) { recent -> if (n == asked) fill(q, emptyList(), recent, showingPage) }
            return
        }
        val favs = (Store.favorites ?: emptyList()).filter { f ->
            val w = Words.fold(q)
            Words.fold(f.title).contains(w) || f.url.lowercase().contains(q.lowercase())
        }.take(3)
        Store.suggest(context, q) { hits -> if (n == asked) fill(q, favs, hits.filter { h -> favs.none { it.url == h.url } }.take(5), false) }
    }


    /** The page you're on, made once (and before the screen rises, so it's there as it comes up). */
    private fun pageCard(now: Tab): View = pageCard ?: Ui.vbox(context).also { card ->
        card.background = Glass(22 * d, d)
        card.setPadding((16 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
        card.addView(Ui.text(context, now.name, 15f, Fonts.bodyMedium).apply { maxLines = 2 })
        card.addView(Ui.text(context, now.url, 12.5f, Fonts.body, Retro.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (2 * d).toInt(), bottom = (10 * d).toInt()))
        val acts = Ui.hbox(context)
        acts.addView(Ui.button(context, "Copy", glyph = Glyphs.G.COPY) { browser.copy(now.url, "Link copied"); host.pop() }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply { rightMargin = (8 * d).toInt() })
        acts.addView(Ui.button(context, "Share", glyph = Glyphs.G.SHARE) { host.pop(); browser.share(now.url, now.title) }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply { rightMargin = (8 * d).toInt() })
        acts.addView(Ui.button(context, "Change", glyph = Glyphs.G.EDIT) { field.setText(now.url); field.setSelection(field.text.length); host.showKeyboard(field) }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f))
        card.addView(acts, Ui.lp())
        pageCard = card
    }

    /** The row that searches for what's typed or goes to it, kept and told the new words as you type. */
    private fun goRow(): LinearLayout = goGroup ?: run {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, (12 * d).toInt(), 0, (12 * d).toInt())
        val col = Ui.vbox(context)
        col.addView(goTitle)
        col.addView(goSub, Ui.lp(top = (2 * d).toInt()))
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { rightMargin = (16 * d).toInt() })
        r.addView(goGlyph, LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()))
        r.isClickable = true
        r.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); go(goQ) }
        SettingsUi.group(context, listOf(r)).also { goGroup = it }
    }

    /**
     * The rows, best nearest the field (the list sits low, so the last one added is closest to the thumb). Kept
     * between keystrokes: a row still matching stays and glides to its new place, a new one fades in, one no
     * longer matching fades out where it was, and the search row's words change in place.
     */
    private fun fill(q: String, favs: List<Favorite>, visits: List<Visit>, showingPage: Boolean) {
        val now = Tabs.now
        val engine = Engines.at(prefs.engine)
        // Rows wanted, top to bottom.
        val want = ArrayList<Pair<String, () -> View>>()
        for (v in visits.reversed()) want.add("v ${v.url}" to { siteRow(v.url, Address.name(v.title, v.url), null) })
        for (f in favs.reversed()) want.add("f ${f.url}" to { siteRow(f.url, f.title, f.icon, star = true) })
        val keys = want.map { it.first }
        val moving = ArrayList<View>()
        for (i in 0 until list.childCount) moving.add(list.getChildAt(i))
        group?.let { g -> for (i in 0 until g.childCount) moving.add(g.getChildAt(i)) }
        Motion.flip(moving) {
            val g = group
            // Rows that no longer match fade out where they were.
            if (g != null) for (k in shownKeys) if (k !in keys) rowsBy.remove(k)?.let { r -> Motion.fadeAway(g, r) }
            val fresh = ArrayList<View>()
            val parts = ArrayList<View>()
            if (showingPage && now != null) {
                parts.add(pageLabel ?: Ui.label(context, "This page").also { pageLabel = it })
                parts.add(pageCard(now))
            }
            if (want.isNotEmpty()) {
                if (q.isEmpty() || showingPage) parts.add(latelyLabel)
                val grp = g ?: Ui.vbox(context).also {
                    it.background = Glass(22 * d, d)
                    it.setPadding((18 * d).toInt(), (2 * d).toInt(), (14 * d).toInt(), (2 * d).toInt())
                    group = it
                }
                grp.removeAllViews()
                for ((i, w) in want.withIndex()) {
                    if (i > 0) grp.addView(View(context).apply { setBackgroundColor(Retro.withAlpha(Retro.INK, 0.08f)) }, Ui.lp(h = d.toInt().coerceAtLeast(1)))
                    val r = rowsBy[w.first] ?: w.second().also { rowsBy[w.first] = it; fresh.add(it) }
                    (r.parent as? android.view.ViewGroup)?.removeView(r)
                    if (r is LinearLayout && r.minimumHeight == 0) r.minimumHeight = (58 * d).toInt()
                    grp.addView(r, Ui.lp())
                }
                parts.add(grp)
            }
            if (q.isNotEmpty() && !showingPage) {
                val url = Address.resolve(q, engine)
                val isSearch = url == null || url.startsWith(engine.search("").substringBefore("?"))
                goQ = q
                goTitle.text = if (isSearch) "Search ${engine.name} for “$q”" else "Go to ${Address.host(url).ifEmpty { q }}"
                goSub.text = if (isSearch) "" else url
                goSub.visibility = if (isSearch) View.GONE else View.VISIBLE
                goGlyph.g = if (isSearch) Glyphs.G.SEARCH else Glyphs.G.OPEN
                parts.add(goRow())
            }
            // The list put together again from kept parts (only what's new is made).
            val was = HashSet<View>()
            for (i in 0 until list.childCount) was.add(list.getChildAt(i))
            list.removeAllViews()
            for ((i, p) in parts.withIndex()) {
                (p.parent as? android.view.ViewGroup)?.removeView(p)
                val gap = when {
                    p === pageLabel || p === latelyLabel -> 8
                    p === pageCard -> 16
                    p === group -> if (i < parts.size - 1) 10 else 0
                    else -> 0
                }
                list.addView(p, Ui.lp(bottom = (gap * d).toInt()))
                if (p !in was) fresh.add(p)
            }
            for (v in fresh) if (isShown) { v.visibility = View.INVISIBLE; Motion.show(v, true, lift = 6f) }
            shownKeys = keys
        }
        page.scroll.post { page.scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun siteRow(url: String, title: String, icon: android.graphics.Bitmap?, star: Boolean = false): View {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        val t = SiteTile(context, 38f)
        t.set(url, icon, title)
        r.addView(t, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        val col = Ui.vbox(context)
        col.addView(Ui.text(context, title, 15f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        col.addView(Ui.text(context, (if (star) "Favorite · " else "") + Address.host(url), 12.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        // The arrow puts its address in the field, to change before going.
        r.addView(GlyphTap(context, Glyphs.G.EDIT, Retro.DIM) { field.setText(url); field.setSelection(url.length) }.apply { contentDescription = "Change this address" })
        r.isClickable = true
        r.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); host.hideKeyboard(); browser.go(url); host.pop() }
        r.contentDescription = title
        return r
    }
}
