package com.theprobyte.browser

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView

/** A name to type, low in a sheet: [done] says what's wrong with it, or null once it's taken. */
@SuppressLint("ViewConstructor")
class NameSheet(private val host: MainActivity, heading: String, start: String, button: String,
                private val done: (String) -> String?) : Sheet(host) {
    private val field = Ui.input(host, "Name")
    private val why = Ui.text(host, "", 13.5f, Fonts.body, Retro.BRICK)

    init {
        body.addView(Ui.text(context, heading, 22f, Fonts.display), Ui.lp(bottom = (14 * d).toInt()))
        field.setText(start)
        field.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
        body.addView(Ui.pill(context, null, field), Ui.lp())
        why.visibility = View.GONE
        body.addView(why, Ui.lp(top = (8 * d).toInt()))
        val go = Ui.button(context, button, filled = true, glyph = Glyphs.G.CHECK) { tryDone() }
        body.addView(go, Ui.lp(top = (16 * d).toInt()).apply { height = (52 * d).toInt() })
        // Listeners after the words are in: an EditText reports while it's still being built.
        field.setOnEditorActionListener { _, _, _ -> tryDone(); true }
        post {
            field.requestFocus()
            field.selectAll()
            host.showKeyboard(field)
        }
    }

    private fun tryDone() {
        val name = field.text.toString().trim()
        val wrong = if (name.isEmpty()) "It needs a name" else done(name)
        if (wrong == null) { host.hideKeyboard(); close(); return }
        why.text = wrong
        why.visibility = View.VISIBLE
        Ui.shake(field)
    }

    companion object {
        /** Opens one over [over]. */
        fun ask(over: Screen, heading: String, start: String, button: String, done: (String) -> String?) {
            val s = NameSheet(over.host, heading, start, button, done)
            over.addView(s, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            s.open()
        }
    }
}

/**
 * Folders of pages kept for later ([folder] null: every folder; else what's in that one). Nothing in them loads
 * until it's opened. A page opens as a new tab and stays kept; the cross takes it out (the pill brings it back).
 * A folder: tap to look in, hold to open everything in it, rename it or take it out.
 */
@SuppressLint("ViewConstructor")
class FoldersScreen(host: MainActivity, private val browser: BrowserScreen, private val folder: Folder? = null) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val title = Ui.title(context, folder?.name ?: "Folders", 30f)
    private val sub = Ui.text(context, "", 13f, Fonts.body, Retro.DIM)

    init {
        Folders.load(context)
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (16 * d).toInt())
        head.addView(title)
        head.addView(sub, Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())

        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        if (folder != null) {
            bar.addView(Ui.button(context, "Open them all", glyph = Glyphs.G.TABS) { openAll(folder) },
                LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (10 * d).toInt() })
        } else {
            bar.addView(Ui.button(context, "New folder", glyph = Glyphs.G.FOLDER) { newFolder() },
                LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (10 * d).toInt() })
        }
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        build()
    }

    override fun onShown() = build()
    override fun onLeaving() { if (folder == null) browser.onTop() }

    private fun build() {
        list.removeAllViews()
        if (folder != null) {
            title.text = folder.name
            val n = folder.pages.size
            sub.text = if (n == 0) "Empty: keep a tab here from its card's hold in the grid" else "${if (n == 1) "1 page" else "$n pages"} kept for later, not loaded until you open one"
            if (n == 0) return
            val rows = folder.pages.map { pageRow(folder, it) }
            list.addView(SettingsUi.group(context, rows), Ui.lp())
            return
        }
        val all = Folders.all
        sub.text = if (all.isEmpty()) "Keep tabs here for later: they close, and nothing loads until you open one" else "Pages kept for later, not loaded until you open one"
        if (all.isEmpty()) return
        list.addView(SettingsUi.group(context, all.map { folderRow(it) }), Ui.lp())
    }

    private fun folderRow(f: Folder): View {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, (10 * d).toInt(), 0, (10 * d).toInt())
        r.addView(GlyphTap(context, Glyphs.G.FOLDER, Retro.MUSTARD) { _ -> host.push(FoldersScreen(host, browser, f)) },
            LinearLayout.LayoutParams((40 * d).toInt(), (40 * d).toInt()).apply { rightMargin = (12 * d).toInt() })
        val col = Ui.vbox(context)
        col.addView(Ui.text(context, f.name, 16f, Fonts.bodyMedium).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        val n = f.pages.size
        col.addView(Ui.text(context, if (n == 1) "1 page" else "$n pages", 12.5f, Fonts.body, Retro.DIM).apply { fontFeatureSettings = "tnum" })
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        r.isClickable = true
        r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); host.push(FoldersScreen(host, browser, f)) }
        Hold.attach(r, tap = false) { _, _ ->
            val rows = ArrayList<MenuPop.Row>()
            if (f.pages.isNotEmpty()) rows.add(MenuPop.Row("Open them all", Glyphs.G.TABS) { openAll(f) })
            rows.add(MenuPop.Row("Rename", Glyphs.G.EDIT) { rename(f) })
            rows.add(MenuPop.Row("Take out the folder", Glyphs.G.TRASH, color = Retro.BRICK, gap = true) { takeOut(f) })
            MenuPop(context, r, rows, { host.note(it) }).also { it.open(this) }
        }
        r.contentDescription = "${f.name}, ${if (n == 1) "1 page" else "$n pages"}"
        return r
    }

    private fun pageRow(f: Folder, k: Kept): View {
        val r = Ui.hbox(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.setPadding(0, (8 * d).toInt(), 0, (8 * d).toInt())
        val tile = SiteTile(context, 38f)
        tile.set(k.url, null, k.title)
        r.addView(tile, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = (12 * d).toInt() })
        val col = Ui.vbox(context)
        col.addView(Ui.text(context, k.name, 15f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        col.addView(Ui.text(context, Address.host(k.url), 12.5f, Fonts.body, Retro.DIM).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        r.addView(col, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        r.addView(GlyphTap(context, Glyphs.G.CLOSE, Retro.DIM) { _ -> takeOut(f, k) }.apply { contentDescription = "Take out" })
        r.isClickable = true
        r.setOnClickListener { v -> Buzz.buzz(v, Buzz.Kind.TICK); open(k) }
        Hold.attach(r, tap = false) { _, _ ->
            MenuPop(context, r, listOf(
                MenuPop.Row("Open as a tab", Glyphs.G.PLUS) { open(k) },
                MenuPop.Row("Copy link", Glyphs.G.COPY) { browser.copy(k.url, "Link copied") },
                MenuPop.Row("Share", Glyphs.G.SHARE) { browser.share(k.url, k.title) },
                MenuPop.Row("Take out", Glyphs.G.TRASH, color = Retro.BRICK, gap = true) { takeOut(f, k) },
            ), { s -> host.note(s) }).also { it.open(this) }
        }
        r.contentDescription = k.name
        return r
    }

    /** A kept page as a new tab, its name kept with it; it stays in the folder too. */
    private fun open(k: Kept) {
        browser.newTab(k.url)
        Tabs.now?.label = k.label
        host.popTo { s -> s is BrowserScreen }
    }

    private fun openAll(f: Folder) {
        if (f.pages.isEmpty()) return
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        browser.openKept(f.pages)
        host.popTo { s -> s is BrowserScreen }
        host.note(if (f.pages.size == 1) "1 page opened" else "${f.pages.size} pages opened as tabs")
    }

    private fun newFolder() {
        NameSheet.ask(this, "New folder", "", "Make it") { name ->
            if (Folders.named(name) != null) "There's a folder called that" else {
                Folders.called(name)
                Folders.save(context)
                build()
                null
            }
        }
    }

    private fun rename(f: Folder) {
        NameSheet.ask(this, "Rename the folder", f.name, "Rename") { name ->
            val other = Folders.named(name)
            if (other != null && other !== f) "There's a folder called that" else {
                f.name = name
                Folders.save(context)
                build()
                null
            }
        }
    }

    private fun takeOut(f: Folder) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        val snap = Folders.snapshot()
        Folders.all.remove(f)
        Folders.save(context)
        build()
        host.undo.show("${f.name} taken out") { Folders.restore(context, snap); build() }
    }

    private fun takeOut(f: Folder, k: Kept) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        val at = f.pages.indexOf(k)
        if (at < 0) return
        f.pages.removeAt(at)
        Folders.save(context)
        build()
        host.undo.show("Taken out of ${f.name}") { f.pages.add(at.coerceAtMost(f.pages.size), k); Folders.save(context); build() }
    }
}

/**
 * Tidy up, all at once, as Crate's: what [TidyPlan] found, each to say yes or no to (copies closed, shorter names,
 * a site's tabs kept in a folder of its name, last week's tabs kept for later), then held to do it. The pill
 * brings everything back.
 */
@SuppressLint("ViewConstructor")
class TidyUpScreen(host: MainActivity, private val browser: BrowserScreen) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val tabs = Tabs.all.filter { !it.isPrivate }
    private val plan = TidyPlan.plan(tabs.map { t ->
        TidyPlan.Page(if (t.blank) "" else t.url, t.title, t.label, Tabs.old(t), t === Tabs.now)
    })
    private var copies = plan.copies.isNotEmpty()
    private var names = plan.names.isNotEmpty()
    private val groups = BooleanArray(plan.groups.size) { true }
    private var later = plan.old.isNotEmpty()

    init {
        Folders.load(context)
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (16 * d).toInt())
        head.addView(Ui.title(context, if (plan.empty) "All tidy" else "Tidy up", 30f))
        head.addView(Ui.text(context, if (plan.empty) "No copies, every name already short, nothing to put away"
            else "Worked out on the phone from your tabs. Pick what to do, then hold", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt()))
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        val rows = ArrayList<View>()
        if (plan.copies.isNotEmpty()) {
            val n = plan.copies.size
            rows.add(Ui.row(context, if (n == 1) "Close 1 copy" else "Close $n copies", "Pages open twice: ${names(plan.copies)}",
                Toggle(context, true) { v -> copies = v }))
        }
        if (plan.names.isNotEmpty()) {
            val n = plan.names.size
            val e = plan.names.entries.first()
            rows.add(Ui.row(context, if (n == 1) "A shorter name" else "Shorter names for $n tabs",
                "“${tabs[e.key].name}” becomes “${e.value}”" + if (n > 1) ", and so on" else "",
                Toggle(context, true) { v -> names = v }))
        }
        for ((i, g) in plan.groups.withIndex()) {
            rows.add(Ui.row(context, "Keep ${g.second.size} ${g.first} tabs in a folder", "Named ${g.first}: they close, and stay a tap away in Folders",
                Toggle(context, true) { v -> groups[i] = v }))
        }
        if (plan.old.isNotEmpty()) {
            val n = plan.old.size
            rows.add(Ui.row(context, if (n == 1) "Keep 1 tab from last week for later" else "Keep $n tabs from last week for later",
                "In a folder: $LATER. ${names(plan.old)}", Toggle(context, true) { v -> later = v }))
        }
        if (rows.isNotEmpty()) page.content.addView(SettingsUi.group(context, rows), Ui.lp())

        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        if (!plan.empty) {
            bar.addView(HoldPill(context, "Hold to tidy up", Retro.MUSTARD, 700L, { host.note(it) }) { apply() },
                LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (10 * d).toInt() })
        }
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    private fun names(ix: List<Int>): String {
        val s = ix.take(3).joinToString(", ") { tabs[it].name }
        return if (ix.size > 3) "$s and ${ix.size - 3} more" else s
    }

    private fun apply() {
        Buzz.buzz(this, Buzz.Kind.CONFIRM)
        val snap = Folders.snapshot()
        val labels = tabs.associateWith { it.label }
        val backs = ArrayList<() -> Unit>()
        var closed = 0
        var renamed = 0
        fun close(t: Tab) { browser.close(t, pill = false)?.let { backs.add(it); closed++ } }
        if (names) for ((i, n) in plan.names) { tabs[i].label = n; renamed++ }
        if (copies) for (i in plan.copies) close(tabs[i])
        for ((k, g) in plan.groups.withIndex()) {
            if (!groups[k]) continue
            val those = g.second.map { tabs[it] }
            Folders.keep(context, Folders.called(g.first), those)
            for (t in those) close(t)
        }
        if (later) {
            val those = plan.old.map { tabs[it] }
            Folders.keep(context, Folders.called(LATER), those)
            for (t in those) close(t)
        }
        Folders.save(context)
        Tabs.save(context)
        host.pop()
        val said = listOfNotNull(
            if (renamed > 0) (if (renamed == 1) "1 renamed" else "$renamed renamed") else null,
            if (closed > 0) "$closed put away" else null).joinToString(", ").ifEmpty { "Nothing changed" }
        host.undo.show("Tidied: $said") {
            for (b in backs.asReversed()) b()
            for ((t, l) in labels) t.label = l
            Folders.restore(context, snap)
            Tabs.save(context)
            (host.top() as? TabsScreen)?.onShown()
            browser.onTop()
        }
    }

    companion object {
        /** Where last week's tabs are kept. */
        const val LATER = "Last week"
    }
}
