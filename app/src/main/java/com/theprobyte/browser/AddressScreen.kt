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

    /** The rows, best nearest the field (the list sits low, so the last one added is closest to the thumb). */
    private fun fill(q: String, favs: List<Favorite>, visits: List<Visit>, showingPage: Boolean) {
        list.removeAllViews()
        val engine = Engines.at(prefs.engine)
        val rows = ArrayList<View>()
        val now = Tabs.now
        if (showingPage && now != null) {
            list.addView(Ui.label(context, "This page"), Ui.lp(bottom = (8 * d).toInt()))
            val card = Ui.vbox(context)
            card.background = Glass(22 * d, d)
            card.setPadding((16 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
            card.addView(Ui.text(context, now.name, 15f, Fonts.bodyMedium).apply { maxLines = 2 })
            card.addView(Ui.text(context, now.url, 12.5f, Fonts.body, Retro.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (2 * d).toInt(), bottom = (10 * d).toInt()))
            val acts = Ui.hbox(context)
            acts.addView(Ui.button(context, "Copy", glyph = Glyphs.G.COPY) { browser.copy(now.url, "Link copied"); host.pop() }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply { rightMargin = (8 * d).toInt() })
            acts.addView(Ui.button(context, "Share", glyph = Glyphs.G.SHARE) { host.pop(); browser.share(now.url, now.title) }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f).apply { rightMargin = (8 * d).toInt() })
            acts.addView(Ui.button(context, "Change", glyph = Glyphs.G.EDIT) { field.setText(now.url); field.setSelection(field.text.length); host.showKeyboard(field) }, LinearLayout.LayoutParams(0, (44 * d).toInt(), 1f))
            card.addView(acts, Ui.lp())
            list.addView(card, Ui.lp(bottom = (16 * d).toInt()))
            rows.add(card)
        }
        if (visits.isNotEmpty() || favs.isNotEmpty()) {
            if (q.isEmpty() || showingPage) list.addView(Ui.label(context, "Lately"), Ui.lp(bottom = (8 * d).toInt()))
            val g = ArrayList<View>()
            for (v in visits.reversed()) g.add(siteRow(v.url, Address.name(v.title, v.url), null))
            for (f in favs.reversed()) g.add(siteRow(f.url, f.title, f.icon, star = true))
            list.addView(SettingsUi.group(context, g), Ui.lp(bottom = (10 * d).toInt()))
            rows.addAll(g)
        }
        if (q.isNotEmpty() && !showingPage) {
            val url = Address.resolve(q, engine)
            val isSearch = url == null || url.startsWith(engine.search("").substringBefore("?"))
            val top = Ui.row(context, if (isSearch) "Search ${engine.name} for “$q”" else "Go to ${Address.host(url).ifEmpty { q }}",
                if (isSearch) null else url, GlyphView(context, if (isSearch) Glyphs.G.SEARCH else Glyphs.G.OPEN, Retro.MUSTARD).apply {
                    layoutParams = LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt())
                }) { go(q) }
            list.addView(SettingsUi.group(context, listOf(top)), Ui.lp())
            rows.add(top)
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
