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
 * Tidy up, all at once, as Crate's: what [TidyPlan] found, each to say yes or no to (copies closed, shorter names,
 * a site's tabs put in a group of its name), then held to do it. The pill brings everything back.
 */
@SuppressLint("ViewConstructor")
class TidyUpScreen(host: MainActivity, private val browser: BrowserScreen) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val tabs = Tabs.all.filter { !it.isPrivate }
    private val plan = TidyPlan.plan(tabs.map { t ->
        TidyPlan.Page(if (t.blank) "" else t.url, t.title, t.label, t === Tabs.now, t.group != null)
    })
    private var copies = plan.copies.isNotEmpty()
    private var names = plan.names.isNotEmpty()
    private val groups = BooleanArray(plan.groups.size) { true }

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (16 * d).toInt())
        head.addView(Ui.title(context, if (plan.empty) "All tidy" else "Tidy up", 30f))
        head.addView(Ui.text(context, if (plan.empty) "No copies, every name already short, every site's tabs together"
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
            rows.add(Ui.row(context, "Group ${g.second.size} ${g.first} tabs", "Side by side, as one card in the grid, named ${g.first}",
                Toggle(context, true) { v -> groups[i] = v }))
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
        val snap = Groups.Snap()
        val backs = ArrayList<() -> Unit>()
        var closed = 0
        var renamed = 0
        var grouped = 0
        if (names) for ((i, n) in plan.names) { tabs[i].label = n; renamed++ }
        if (copies) for (i in plan.copies) browser.close(tabs[i], pill = false)?.let { backs.add(it); closed++ }
        for ((k, g) in plan.groups.withIndex()) {
            if (!groups[k]) continue
            val those = g.second.map { tabs[it] }.filter { it in Tabs.all }
            if (those.isEmpty()) continue
            val group = Groups.make(g.first)
            for (t in those) t.group = group
            Groups.gather(group)
            grouped++
        }
        Tabs.save(context)
        host.pop()
        val said = listOfNotNull(
            if (renamed > 0) (if (renamed == 1) "1 renamed" else "$renamed renamed") else null,
            if (closed > 0) "$closed closed" else null,
            if (grouped > 0) (if (grouped == 1) "1 group" else "$grouped groups") else null).joinToString(", ").ifEmpty { "Nothing changed" }
        host.undo.show("Tidied: $said") {
            for (b in backs.asReversed()) b()
            snap.restore()
            Tabs.save(context)
            (host.top() as? TabsScreen)?.onShown()
            browser.onTop()
        }
    }
}
