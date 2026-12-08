package com.theprobyte.browser

import android.annotation.SuppressLint
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.LinearLayout

/** The pages of Settings. */
enum class SettingsPage(val title: String) {
    SEARCH("Search"),
    PRIVACY("Privacy"),
    PAGES("Pages"),
    LOOK("Look"),
    FEEL("Feel"),
    UPDATES("Updates"),
    HELP("Help"),
}

/** Every setting, and the words it can be found by. */
object SettingsIndex {
    class Entry(val page: SettingsPage, val key: String, val title: String, val words: String)

    val all = listOf(
        Entry(SettingsPage.SEARCH, "engine", "Search with", "search engine bing google duckduckgo brave ecosia startpage default"),
        Entry(SettingsPage.SEARCH, "browser", "Kite as your browser", "default browser links open role app"),
        Entry(SettingsPage.PRIVACY, "trackers", "Keep trackers away", "trackers block ads analytics privacy tracking"),
        Entry(SettingsPage.PRIVACY, "cookies", "Other sites' cookies", "cookies third party cross site tracking"),
        Entry(SettingsPage.PRIVACY, "banners", "Answer cookie banners", "cookie banners consent reject popup gdpr accept annoyances"),
        Entry(SettingsPage.PRIVACY, "history", "Keep history for", "history days keep forget remember"),
        Entry(SettingsPage.PRIVACY, "clear", "Clear cookies and site data", "clear cookies site data storage sign out cache delete"),
        Entry(SettingsPage.PAGES, "text", "Text size", "text size zoom font bigger smaller reading"),
        Entry(SettingsPage.PAGES, "dark", "Dark pages", "dark mode pages night theme websites"),
        Entry(SettingsPage.PAGES, "dock", "Melt the dock while reading", "dock hide melt line scroll bottom bar reading full covered blocked"),
        Entry(SettingsPage.PAGES, "mark", "How far you've read", "read progress scroll position line dot how far down"),
        Entry(SettingsPage.PAGES, "pull", "Pull down to reload", "pull down reload refresh swipe top"),
        Entry(SettingsPage.PAGES, "sky", "Sky on the new tab page", "sky stars sun moon background new tab animation"),
        Entry(SettingsPage.LOOK, "wall", "Colours", "colour color wallpaper theme palette photo accent bloom"),
        Entry(SettingsPage.LOOK, "font", "Title font", "font typeface serif retro grotesk mono thin titles"),
        Entry(SettingsPage.LOOK, "tabsize", "Tab cards", "tabs size bigger larger cards carousel big small"),
        Entry(SettingsPage.LOOK, "cardstyle", "Card style", "tabs cards frosted sharp tinted colour color edge glass"),
        Entry(SettingsPage.LOOK, "pagecolor", "Page's colour", "dock colour color theme tint page site bar"),
        Entry(SettingsPage.LOOK, "black", "Pure black", "black dark amoled oled background"),
        Entry(SettingsPage.LOOK, "frost", "Frosted dock", "frosted glass blur dock bottom bar"),
        Entry(SettingsPage.FEEL, "buzz", "Vibration", "haptics vibration buzz"),
        Entry(SettingsPage.UPDATES, "update", "Updates", "update check new version release download install latest"),
        Entry(SettingsPage.HELP, "gestures", "Gestures", "gestures hold swipe drag pull lower reach hidden tips how"),
        Entry(SettingsPage.HELP, "crash", "Crash log", "crash log error bug claude"),
        Entry(SettingsPage.HELP, "smooth", "Show smoothness", "smoothness smooth frames fps jank slow lag meter performance"),
    )

    fun search(q: String): List<Entry> {
        val words = Words.fold(q).split(' ').filter { it.isNotBlank() }
        return all.filter { e ->
            val hay = Words.fold(e.title + " " + e.words + " " + e.page.title)
            words.all { hay.contains(it) }
        }
    }
}

/** Shared bits for Settings pages: rounded groups of rows with hairlines between, glass tiles and cards (as in Vault). */
object SettingsUi {
    fun group(ctx: Context, rows: List<View>): LinearLayout {
        val d = ctx.resources.displayMetrics.density
        val g = Ui.vbox(ctx)
        g.background = Glass(22 * d, d)
        g.setPadding((18 * d).toInt(), (2 * d).toInt(), (14 * d).toInt(), (2 * d).toInt())
        for ((i, r) in rows.withIndex()) {
            if (i > 0) g.addView(View(ctx).apply { setBackgroundColor(Retro.withAlpha(Retro.INK, 0.08f)) }, Ui.lp(h = d.toInt().coerceAtLeast(1)))
            if (r is LinearLayout && r.minimumHeight == 0) r.minimumHeight = (58 * d).toInt()
            g.addView(r, Ui.lp())
        }
        return g
    }

    /** A row that opens something: a "›" on the right. */
    fun link(ctx: Context, title: String, sub: String?, onClick: (View) -> Unit): LinearLayout =
        Ui.row(ctx, title, sub, Ui.text(ctx, "›", 22f, Fonts.body, Retro.DIM), onClick)

    /** A page of Settings as a glass tile, lit from inside in its icon's colour: the icon, the name, and how it's set. */
    fun tile(ctx: Context, glyph: Glyphs.G, color: Int, name: String, blurb: String, onClick: (View) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val t = Ui.vbox(ctx)
        t.background = Glass(24 * d, d).apply { glow = color; glowX = 31 * d; glowY = 31 * d }
        t.setPadding((16 * d).toInt(), (16 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
        t.minimumHeight = (132 * d).toInt()
        t.addView(GlyphView(ctx, glyph, color), LinearLayout.LayoutParams((30 * d).toInt(), (30 * d).toInt()))
        t.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f).apply { topMargin = (14 * d).toInt() })
        t.addView(Ui.text(ctx, name, 16f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.addView(Ui.text(ctx, blurb, 12.5f, Fonts.body, Retro.DIM).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (2 * d).toInt()))
        Ui.pressable(t, 0.96f)
        t.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onClick(it) }
        return t
    }

    /** A status card at the top of Settings: something big to read ([big]), then what it is and how it's going. */
    fun card(ctx: Context, big: View, name: String, blurb: String, glow: Int? = null, onClick: (View) -> Unit): View {
        val d = ctx.resources.displayMetrics.density
        val t = Ui.vbox(ctx)
        t.background = Glass(24 * d, d, null, Glass.Depth.FLOAT).apply { this.glow = glow; glowX = 38 * d; glowY = 36 * d }
        t.setPadding((16 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (14 * d).toInt())
        t.addView(big)
        t.addView(Ui.text(ctx, name, 14f, Fonts.bodyMedium, Retro.INK).apply { isSingleLine = true })
        t.addView(Ui.text(ctx, blurb, 12.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }, Ui.lp(top = (1 * d).toInt()))
        Ui.pressable(t, 0.96f)
        t.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); onClick(it) }
        return t
    }

    /** Brings a setting to your eye after a search: it glows mustard, then fades. */
    fun pulse(v: View) {
        val d = v.resources.displayMetrics.density
        val bg = android.graphics.drawable.GradientDrawable().apply { cornerRadius = 14 * d; setColor(Retro.withAlpha(Retro.MUSTARD, 0.28f)) }
        v.background = bg
        val a = android.animation.ValueAnimator.ofInt(255, 0)
        a.duration = 1500
        a.addUpdateListener { bg.alpha = it.animatedValue as Int }
        a.start()
        Buzz.buzz(v, Buzz.Kind.SOFT)
    }

    fun ago(t: Long): String = if (t <= 0L) "never" else android.text.format.DateUtils.getRelativeTimeSpanString(t).toString().lowercase()
}

/** A line drawing from [Glyphs], in one colour, for a Settings tile. */
class GlyphView(ctx: Context, g: Glyphs.G, color: Int) : View(ctx) {
    var g: Glyphs.G = g
        set(v) { if (field != v) { field = v; invalidate() } }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.8f * resources.displayMetrics.density
    }

    override fun onDraw(c: android.graphics.Canvas) {
        Glyphs.draw(c, g, width / 2f, height / 2f, width.toFloat(), paint)
    }
}

/**
 * The colours in use now, as Bloom's stripe (the strongest deepened, then the strongest three), with
 * red after a gap: so they can be checked against Bloom's home screen.
 */
class InUse(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val clip = android.graphics.Path()
    private val rf = android.graphics.RectF()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((4 * 26 * d + 22 * d).toInt(), (24 * d).toInt())

    override fun onDraw(c: android.graphics.Canvas) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(Retro.MUSTARD, hsv)
        hsv[2] *= 0.61f
        val stripe = intArrayOf(android.graphics.Color.HSVToColor(hsv), Retro.MUSTARD, Retro.TEAL, Retro.ORANGE)
        val seg = 26 * d
        val cy = height / 2f
        rf.set(d, cy - 4 * d, d + 4 * seg, cy + 4 * d)
        clip.reset()
        clip.addRoundRect(rf, 4 * d, 4 * d, android.graphics.Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        for ((k, col) in stripe.withIndex()) {
            paint.color = col
            c.drawRect(d + k * seg, rf.top, d + (k + 1) * seg, rf.bottom, paint)
        }
        c.restore()
        paint.color = Retro.BRICK
        c.drawCircle(rf.right + 15 * d, cy, 5 * d, paint)
    }
}

/** Settings: two cards that say how things are, then every page as a glass tile, two by two. Search is in the dock. */
@SuppressLint("ViewConstructor")
class SettingsScreen(host: MainActivity) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val search = Ui.input(context, "Search settings")
    private var built = false

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (18 * d).toInt())
        head.addView(Ui.title(context, "Settings", 36f))
        head.addView(Ui.text(context, "Kite ${BuildInfo.version(context)} · trackers kept away, nothing sent about you", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())

        val bar = Ui.hbox(context)
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = build(false)
        })
        search.setOnEditorActionListener { _, _, _ -> host.hideKeyboard(); true }
        val lead = GlyphTap(context, Glyphs.G.SEARCH, Retro.DIM) { host.showKeyboard(search) }
        val pill = Ui.pill(context, null, search)
        pill.addView(lead, 0, LinearLayout.LayoutParams((26 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (6 * d).toInt() })
        pill.minimumHeight = (52 * d).toInt()
        bar.addView(pill, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { leftMargin = (10 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun onShown() {
        // Things can change while away (an update found, the notes role given): it always rebuilds.
        build(!built)
        built = true
    }

    override fun onBack(): Boolean {
        if (search.text.isNotEmpty()) { search.setText(""); host.hideKeyboard(); return true }
        return false
    }

    /** Types into search, as you would (for screenshots). */
    fun demoSearch(q: String) = search.setText(q)

    private fun open(p: SettingsPage, focus: String? = null) { host.hideKeyboard(); host.push(SettingsPageScreen(host, p, focus)) }

    private fun build(animate: Boolean) {
        list.removeAllViews()
        val q = search.text.toString().trim()
        if (q.isNotEmpty()) {
            val hits = SettingsIndex.search(q)
            if (hits.isEmpty()) {
                list.addView(Ui.text(context, "Nothing matches “$q”", 15f, Fonts.body, Retro.DIM), Ui.lp(bottom = (12 * d).toInt()))
                return
            }
            val rows = hits.map { e -> SettingsUi.link(context, e.title, e.page.title) { open(e.page, e.key) } }
            list.addView(SettingsUi.group(context, rows), Ui.lp(bottom = (10 * d).toInt()))
            Motion.enter(rows, step = 22L)
            return
        }
        val prefs = KiteApp.prefs(context)
        val parts = ArrayList<View>()

        // How things are: trackers kept away, and which version this is.
        val cards = Ui.hbox(context)
        cards.gravity = Gravity.TOP
        val n = prefs.blockedAll
        val big = Ui.text(context, Words.count(n), 30f, Fonts.display, Retro.INK).apply { fontFeatureSettings = "tnum" }
        cards.addView(SettingsUi.card(context, big, "Trackers kept away", if (prefs.blockTrackers) "Since Kite came" else "Turned off",
            if (prefs.blockTrackers) Retro.TEAL else Retro.BRICK) { open(SettingsPage.PRIVACY) },
            LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = (10 * d).toInt() })
        val ver = Ui.text(context, BuildInfo.version(context), 22f, Fonts.display, Retro.INK).apply { setPadding(0, (8 * d).toInt(), 0, (6 * d).toInt()) }
        val f = Updater.found
        cards.addView(SettingsUi.card(context, ver, "Updates", if (f != null) "0.1.${f.build} is ready" else "Checked " + SettingsUi.ago(prefs.lastUpdateCheck),
            if (f != null) Retro.MUSTARD else null) { open(SettingsPage.UPDATES) },
            LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        list.addView(cards, Ui.lp(bottom = (10 * d).toInt()))
        parts.add(cards)

        if (!Default.isBrowser(context)) {
            val g = SettingsUi.group(context, listOf(SettingsUi.link(context, "Make Kite your browser", "Links from other apps open here") { Default.ask(host) { build(false) } }))
            list.addView(g, Ui.lp(bottom = (10 * d).toInt()))
            parts.add(g)
        }

        val days = prefs.historyDays
        val tiles = listOf(
            SettingsUi.tile(context, Glyphs.G.SEARCH, Retro.MUSTARD, "Search", "With " + Engines.at(prefs.engine).name) { open(SettingsPage.SEARCH) },
            SettingsUi.tile(context, Glyphs.G.SHIELD, Retro.TEAL, "Privacy", (if (prefs.blockTrackers) "Trackers kept away" else "Trackers let through") +
                " · history " + (if (days == 0) "off" else if (days >= 3650) "kept" else "$days days")) { open(SettingsPage.PRIVACY) },
            SettingsUi.tile(context, Glyphs.G.GLOBE, Retro.AVOCADO, "Pages", "Text ${prefs.textZoom}%" + if (prefs.darkPages) " · dark" else "") { open(SettingsPage.PAGES) },
            SettingsUi.tile(context, Glyphs.G.EYE, Retro.ORANGE, "Look", if (prefs.wallColors) "Colours from your wallpaper" else "Colours, font, black") { open(SettingsPage.LOOK) },
            SettingsUi.tile(context, Glyphs.G.VIBRATE, Retro.AVOCADO, "Feel", listOf("No vibration", "One buzz", "Stronger buzzes")[prefs.haptics.coerceIn(0, 2)]) { open(SettingsPage.FEEL) },
            SettingsUi.tile(context, Glyphs.G.CODE, Retro.ORANGE, "Help", "Gestures, crash log") { open(SettingsPage.HELP) },
        )
        for (i in tiles.indices step 2) {
            val row = Ui.hbox(context)
            row.gravity = Gravity.TOP
            row.addView(tiles[i], LinearLayout.LayoutParams(0, Ui.MATCH, 1f).apply { rightMargin = (10 * d).toInt() })
            row.addView(tiles.getOrNull(i + 1) ?: View(context), LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
            list.addView(row, Ui.lp(bottom = (10 * d).toInt()))
            parts.add(row)
        }
        if (animate) Motion.enter(parts)
    }
}

/** One page of Settings. [focus] is a setting to scroll to and pulse (from search). */
@SuppressLint("ViewConstructor")
class SettingsPageScreen(host: MainActivity, private val which: SettingsPage, private val focus: String? = null) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val keyed = HashMap<String, View>()
    private val prefs = KiteApp.prefs(context)
    private val main = Handler(Looper.getMainLooper())
    private var built = false

    // Updates: what it says, and the button (Check, then Update, then its progress).
    private val updateWords = Ui.text(context, "", 13.5f, Fonts.body, Retro.DIM)
    private val updateRing = RingView(context)
    private val updateButton = Ui.button(context, "Check for updates", filled = true, glyph = Glyphs.G.DOWNLOAD) { updateTapped() }

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (18 * d).toInt())
        head.addView(Ui.title(context, which.title, 30f))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())
        val bar = Ui.hbox(context)
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        bar.addView(Ui.text(context, "Settings", 14f, Fonts.body, Retro.DIM), LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = (14 * d).toInt() })
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    override fun onShown() {
        build()
        if (!built) {
            built = true
            Motion.enter((0 until list.childCount).map { list.getChildAt(it) })
            focus?.let { k -> keyed[k]?.let { v -> postDelayed({
                var y = 0
                var p: View? = v
                while (p != null && p !== page.scroll) { y += p.top; p = p.parent as? View }
                page.scroll.smoothScrollTo(0, (y - 140 * d).toInt().coerceAtLeast(0))
                SettingsUi.pulse(v)
            }, 360) } }
            if (which == SettingsPage.UPDATES && Updater.found == null && !Updater.busy && focus == "check") updateTapped()
        }
    }

    private fun keep(key: String, v: View): View { keyed[key] = v; return v }

    /** A small glass pill at the end of a row, for something done to it (Turn off, Pick again). */
    private fun smallPill(word: String, color: Int = Retro.INK, run: () -> Unit): View {
        val t = Ui.text(context, word, 13.5f, Fonts.bodyMedium, color)
        t.gravity = Gravity.CENTER
        t.setPadding((14 * d).toInt(), (7 * d).toInt(), (14 * d).toInt(), (7 * d).toInt())
        t.background = Lens(d)
        Ui.pressable(t)
        t.setOnClickListener { Buzz.buzz(it, Buzz.Kind.TICK); run() }
        return t
    }

    private fun note(text: String): View = Ui.text(context, text, 13f, Fonts.body, Retro.DIM).apply {
        setPadding((6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt(), (14 * d).toInt())
    }

    private fun gap() = list.addView(View(context), Ui.lp(h = (12 * d).toInt()))
    private fun group(vararg rows: View) = list.addView(SettingsUi.group(context, rows.toList()), Ui.lp())
    private fun padded(v: View, bottom: Float = 14f) = v.apply { setPadding(0, (14 * d).toInt(), 0, (bottom * d).toInt()) }

    private fun build() {
        list.removeAllViews()
        keyed.clear()
        when (which) {
            SettingsPage.SEARCH -> searchPage()
            SettingsPage.PRIVACY -> privacy()
            SettingsPage.PAGES -> pages()
            SettingsPage.LOOK -> look()
            SettingsPage.FEEL -> feel()
            SettingsPage.UPDATES -> updates()
            SettingsPage.HELP -> help()
        }
    }

    // ---- Look ----

    private fun look() {
        group(keep("wall", padded(Ui.pillsRow(context, "Colours", listOf("Bloom's", "Wallpaper"), if (prefs.wallColors) 1 else 0) { v ->
            val on = v == 1
            if (on == prefs.wallColors) return@pillsRow
            val photo = prefs.wallPhotoColors
            when {
                !on -> { prefs.wallColors = false; Retro.applyRing(null); host.recreateToSettings(SettingsPage.LOOK) }
                photo != null -> { prefs.wallColors = true; Retro.applyRing(photo); host.recreateToSettings(SettingsPage.LOOK) }
                else -> pickWall()
            }
        }, 8f)),
            Ui.row(context, "In use now", null, InUse(context)),
            *(if (prefs.wallColors) arrayOf(keep("photo", SettingsUi.link(context, "Wallpaper photo", "Pick it again after changing your wallpaper") { pickWall() })) else emptyArray()))
        list.addView(note("Wallpaper asks for the photo on your home screen, then takes its colours the way Bloom does, background included. Only the colours are kept, never the photo. Red still means danger."), Ui.lp())
        group(keep("font", padded(Ui.pillsRow(context, "Title font", Fonts.NAMES, prefs.appFont.coerceIn(0, Fonts.NAMES.size - 1), { Fonts.face(it) }) { v ->
            if (v == prefs.appFont) return@pillsRow
            prefs.appFont = v
            host.recreateToSettings(SettingsPage.LOOK)
        })))
        list.addView(note("For titles and headings, as in Bloom. What you write stays in Outfit."), Ui.lp())
        group(keep("cardstyle", padded(Ui.pillsRow(context, "Card style", listOf("Frosted", "Sharp", "Tinted"), prefs.cardStyle.coerceIn(0, 2)) { i ->
            prefs.cardStyle = i; CardArt.style = i
        })))
        list.addView(note("How a tab's card is edged: frosted glass, a plain line, or the site's own colour."), Ui.lp())
        group(keep("pagecolor", Ui.row(context, "Page's colour", "The dock and the fade at the foot take on the colour a site gives itself",
            Toggle(context, prefs.pageColor) { v -> prefs.pageColor = v; host.home()?.pageColor() })))
        group(keep("tabsize", padded(Ui.pillsRow(context, "Tab cards", listOf("Small", "Big", "Biggest"), prefs.tabSize.coerceIn(0, 2)) { i -> prefs.tabSize = i })))
        list.addView(note("How big the tabs are when you swipe up for them. Bigger, the ones beside the middle one run off the screen's edges."), Ui.lp())
        group(
            keep("black", Ui.row(context, "Pure black", "The darkest look, kind at night. Kite redraws itself to switch",
                Toggle(context, prefs.pureBlack) { v -> prefs.pureBlack = v; Retro.pureBlack(v); host.recreateToSettings(SettingsPage.LOOK) })),
            keep("frost", Ui.row(context, "Frosted dock", "Things scroll under the bottom bar, softly blurred",
                Toggle(context, prefs.frostedDock) { v -> prefs.frostedDock = v; Page.frosted = v; Page.refreshAll(host.window.decorView) })),
        )
    }

    private fun pickWall() {
        host.pickPhoto { uri ->
            if (uri == null) { build(); return@pickPhoto }
            host.note("Reading its colours…")
            Thread {
                val colors = try { WallPalette.fromPhoto(context, uri) } catch (e: Exception) { null }
                main.post {
                    if (colors == null) {
                        host.note("That photo is mostly greys, so Kite keeps Bloom's colours")
                        build()
                        return@post
                    }
                    prefs.wallPhotoColors = colors
                    prefs.wallColors = true
                    Retro.applyRing(colors)
                    host.recreateToSettings(SettingsPage.LOOK)
                }
            }.start()
        }
    }

    // ---- Feel ----

    private fun feel() {
        group(
            keep("buzz", padded(Ui.pillsRow(context, "Vibration", listOf("Off", "One buzz", "Stronger"), prefs.haptics.coerceIn(0, 2)) { i ->
                prefs.haptics = i
                Buzz.buzz(list, Buzz.Kind.CONFIRM)
            })),
        )
        list.addView(note("For what you touch in Kite. Pages can't make the phone buzz."), Ui.lp())
    }

    // ---- Search ----

    private fun searchPage() {
        group(keep("engine", padded(Ui.pillsRow(context, "Search with", Engines.ALL.map { it.name }, prefs.engine.coerceIn(0, Engines.ALL.size - 1)) { i ->
            prefs.engine = i
            build()
        })))
        list.addView(note("What you type that isn't an address goes to ${Engines.at(prefs.engine).name}. Kite tells it nothing else, and makes no suggestions as you type, so nothing goes before you press Go."), Ui.lp())
        val yes = Default.isBrowser(context)
        group(keep("browser", if (yes) Ui.row(context, "Kite is your browser", "Links from other apps open here",
            GlyphView(context, Glyphs.G.CHECK, Retro.TEAL).apply { layoutParams = LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()) })
            else Ui.row(context, "Make Kite your browser", "Links from other apps open here", smallPill("Make it", Retro.MUSTARD) { Default.ask(host) { build() } })))
    }

    // ---- Privacy ----

    private fun privacy() {
        val keeps = listOf(0, 7, 30, 90, 3650)
        group(
            keep("trackers", Ui.row(context, "Keep trackers away", "Ads' and analytics' known addresses aren't asked for, so they can't follow you from site to site",
                Toggle(context, prefs.blockTrackers) { v -> prefs.blockTrackers = v })),
            keep("cookies", Ui.row(context, "Other sites' cookies", "Off: only the site you're on can keep a cookie. Some sign-ins need it on",
                Toggle(context, prefs.thirdPartyCookies) { v -> prefs.thirdPartyCookies = v })),
            keep("banners", Ui.row(context, "Answer cookie banners", "Kite presses a banner's Reject (or only what's needed) for you, where the page offers it",
                Toggle(context, prefs.cookieBanners) { v -> prefs.cookieBanners = v })),
        )
        list.addView(note("${Words.count(prefs.blockedAll)} kept away so far, from a list of ${Trackers.size} that came with Kite. Pages aren't changed; only the requests are."), Ui.lp())
        group(keep("history", padded(Ui.pillsRow(context, "Keep history for", listOf("Off", "7 days", "30 days", "90 days", "Always"),
            keeps.indexOf(prefs.historyDays).coerceAtLeast(0)) { i ->
            prefs.historyDays = keeps[i]
        })))
        list.addView(note("History stays on this phone. From the next time Kite starts, pages older than this are forgotten; Off stops keeping new ones."), Ui.lp())
        group(keep("clear", padded(HoldPill(context, "Hold to clear cookies and site data", Retro.BRICK, 900L, { host.note(it) }) { clearSiteData() }, 14f)))
        list.addView(note("Signs you out of every site and forgets what they kept here. History and favorites stay."), Ui.lp())
    }

    private fun clearSiteData() {
        Buzz.buzz(list, Buzz.Kind.CONFIRM)
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        WebStorage.getInstance().deleteAllData()
        host.home()?.clearCaches()
        host.note("Cookies and site data cleared")
    }

    // ---- Pages ----

    private fun pages() {
        val zooms = listOf(85, 100, 115, 130, 150)
        group(
            keep("text", padded(Ui.pillsRow(context, "Text size", zooms.map { "$it%" }, zooms.indexOf(prefs.textZoom).let { if (it < 0) 1 else it }) { i -> prefs.textZoom = zooms[i] })),
            keep("dark", Ui.row(context, "Dark pages", "Light sites drawn dark, as Kite is. Sites with their own dark look keep it",
                Toggle(context, prefs.darkPages) { v -> prefs.darkPages = v })),
            keep("dock", Ui.row(context, "Melt the dock while reading", "It melts into a thin line after a few seconds, a scroll down or a flick down, and stays so until you tap the line. Off: the dock stays, and pages end above it",
                Toggle(context, prefs.hideDock) { v -> prefs.hideDock = v })),
            keep("mark", Ui.row(context, "How far you've read", "On the thin line, a dot slides down beside the site as you go down the page",
                Toggle(context, prefs.readMark) { v -> prefs.readMark = v })),
            keep("pull", Ui.row(context, "Pull down to reload", "Past the top of a page, a circle comes down with your finger; let go once it lights",
                Toggle(context, prefs.pullReload) { v -> prefs.pullReload = v; host.home()?.pullChanged() })),
            keep("sky", Ui.row(context, "Sky on the new tab page", "The hour's sky, moving slowly: stars at night, clouds by day, and with Chime, the weather outside",
                Toggle(context, prefs.sky) { v -> prefs.sky = v })),
        )
    }

    // ---- Updates ----

    private fun updates() {
        Ui.detach(updateWords); Ui.detach(updateButton); Ui.detach(updateRing)
        val box = Ui.vbox(context)
        box.setPadding(0, (14 * d).toInt(), 0, (14 * d).toInt())
        val top = Ui.hbox(context)
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(Ui.text(context, "Version ${BuildInfo.version(context)}", 16f, Fonts.bodyMedium), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        updateRing.visibility = if (Updater.busy) View.VISIBLE else View.GONE
        top.addView(updateRing, LinearLayout.LayoutParams((22 * d).toInt(), (22 * d).toInt()))
        box.addView(top)
        box.addView(updateWords, Ui.lp(top = (2 * d).toInt(), bottom = (12 * d).toInt()))
        box.addView(updateButton, Ui.lp(h = (52 * d).toInt()))
        sayUpdate()
        group(keep("update", box),
            Ui.row(context, "Check by itself", "Every few hours, while Kite is open", Toggle(context, prefs.autoCheckUpdates) { prefs.autoCheckUpdates = it }),
            SettingsUi.link(context, "Every version", "On GitHub, with what changed") { host.launchOutside(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.PAGE))) },
        )
        list.addView(note("Updates come from Kite's own GitHub releases and must carry Kite's signature, so only your builds install. Your tabs, favorites and sign-ins stay as they are."), Ui.lp())
    }

    private fun sayUpdate() {
        val f = Updater.found
        when {
            Updater.busy -> {}
            f != null -> {
                updateWords.text = "Version 0.1.${f.build} is ready." + (whatsNew(f.notes)?.let { " $it" } ?: "")
                updateButton.swap("Update to 0.1.${f.build}", Glyphs.G.DOWNLOAD)
            }
            else -> updateWords.text = "Last checked " + SettingsUi.ago(prefs.lastUpdateCheck)
        }
    }

    private fun whatsNew(body: String): String? {
        val lines = body.lineSequence().map { it.trim().removePrefix("- ").removePrefix("* ") }
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("Tap ") }.take(3).toList()
        return if (lines.isEmpty()) null else "New: " + lines.joinToString("; ")
    }

    private fun busy(on: Boolean) {
        updateRing.visibility = if (on) View.VISIBLE else View.GONE
        updateRing.spinning = on
        updateRing.invalidate()
    }

    private fun updateTapped() {
        val f = Updater.found
        if (f == null) {
            busy(true)
            Updater.check(context, force = true, said = { s -> updateWords.text = s; if (s != "Checking…") busy(false) }) { busy(false); sayUpdate() }
            return
        }
        busy(true)
        Updater.update(context, f, said = { s -> updateWords.text = s }) { k ->
            updateRing.spinning = false
            updateRing.progress = k
            updateRing.invalidate()
            updateButton.text = if (k >= 1f) "Installing…" else "Downloading ${(k * 100).toInt()}%"
        }
    }

    // ---- Help ----

    private fun help() {
        group(Ui.row(context, "Kite ${BuildInfo.version(context)}", "Made for one phone, in Bloom's, Vault's, Notes', Crate's and Chime's family. Android's own WebView draws the pages; what you do stays on the phone"))
        gap()
        // What's done by holding, swiping or dragging, which nothing on the screen shows.
        list.addView(Ui.label(context, "Gestures"), Ui.lp(top = (6 * d).toInt(), bottom = (8 * d).toInt()))
        group(*Help.GESTURES.mapIndexed { i, (a, b) -> if (i == 0) keep("gestures", Ui.row(context, a, b)) else Ui.row(context, a, b) }.toTypedArray())
        gap()
        val crash = CrashLog.read(context)
        if (crash.isNotBlank()) {
            group(
                keep("crash", SettingsUi.link(context, "Copy the crash log", "What went wrong and where, nothing about your pages. Paste it to Claude") {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("Kite crash log", crash))
                    host.note("Copied")
                }),
                SettingsUi.link(context, "Clear it", null) { CrashLog.clear(context); build() },
            )
        } else group(keep("crash", Ui.row(context, "No crashes", "If Kite ever crashes, what went wrong shows here to copy")))
        gap()
        group(keep("smooth", Ui.row(context, "Show smoothness", "A small meter at the top: how many frames were slow in the last 5 seconds",
            Toggle(context, prefs.showSmoothness) { v -> Smoothness.set(host, v) })))
    }

}

/** Kite as the phone's browser (Android's browser role): asked for kindly, from Settings. */
object Default {
    fun isBrowser(ctx: Context): Boolean = try {
        ctx.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_BROWSER) == true
    } catch (e: Exception) { false }

    fun ask(host: MainActivity, done: () -> Unit) {
        val rm = host.getSystemService(RoleManager::class.java)
        if (rm == null || !rm.isRoleAvailable(RoleManager.ROLE_BROWSER)) {
            host.launchOutside(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
            return
        }
        host.launchForResult(rm.createRequestRoleIntent(RoleManager.ROLE_BROWSER)) { done() }
    }
}
