package com.theprobyte.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/**
 * Every tab as a card, two across: a picture of its page (or the new tab page's sky glyph), its icon and
 * name, and a cross to close it (the pill brings it back). The tab you're on is lit. The dock: back, New tab,
 * and the menu (close all, with the pill to bring them back).
 */
@SuppressLint("ViewConstructor")
class TabsScreen(host: MainActivity, private val browser: BrowserScreen) : Screen(host) {
    private val d = resources.displayMetrics.density
    private val page = Page(context, bottomAlign = true)
    private val list = Ui.vbox(context)
    private val title = Ui.title(context, "", 30f)

    override val way: Way get() = Way.RISE

    init {
        val head = Ui.vbox(context)
        head.setPadding((4 * d).toInt(), (28 * d).toInt(), 0, (16 * d).toInt())
        head.addView(title)
        page.content.setPadding((14 * d).toInt(), 0, (14 * d).toInt(), (10 * d).toInt())
        page.content.addView(head, Ui.lp())
        page.content.addView(list, Ui.lp())
        val bar = Ui.hbox(context)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.addView(RoundButton(context, Glyphs.G.BACK) { host.pop() })
        bar.addView(Ui.button(context, "New tab", filled = true, glyph = Glyphs.G.PLUS) { host.pop(); browser.newTab() },
            LinearLayout.LayoutParams(0, (52 * d).toInt(), 1f).apply { leftMargin = (10 * d).toInt(); rightMargin = (10 * d).toInt() })
        val more = RoundButton(context, Glyphs.G.MORE) {}
        more.setOnClickListener { v ->
            Buzz.buzz(v, Buzz.Kind.TICK)
            MenuPop(context, v, listOf(
                MenuPop.Row("Close every tab", Glyphs.G.CLOSE, color = Retro.BRICK) { host.pop(); browser.closeAll() },
            ), { host.note(it) }).open(this)
        }
        bar.addView(more)
        page.dock.addView(bar, Ui.lp())
        addView(page, LayoutParams(Ui.MATCH, Ui.MATCH))
        build(true)
    }

    override fun onLeaving() { browser.onTop() }

    private fun build(animate: Boolean) {
        list.removeAllViews()
        val n = Tabs.all.size
        title.text = if (n == 1) "1 tab" else "$n tabs"
        val cards = ArrayList<View>()
        for (pair in Tabs.all.chunked(2)) {
            val row = Ui.hbox(context)
            for ((k, t) in pair.withIndex()) {
                val c = TabCard(context, t, Tabs.all.indexOf(t) == Tabs.current,
                    onOpen = { host.pop(); browser.select(Tabs.all.indexOf(t)) },
                    onClose = { close(t) })
                row.addView(c, LinearLayout.LayoutParams(0, Ui.WRAP, 1f).apply { if (k == 0) rightMargin = (10 * d).toInt() })
                cards.add(c)
            }
            if (pair.size == 1) row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
            list.addView(row, Ui.lp(bottom = (10 * d).toInt()))
        }
        if (animate) Motion.enter(cards, step = 30L)
        // The tab you're on in view.
        val at = Tabs.current / 2
        page.scroll.post {
            val row = list.getChildAt(at) ?: return@post
            page.scroll.scrollTo(0, (row.top + list.top - page.scroll.height / 3).coerceAtLeast(0))
        }
    }

    private fun close(t: Tab) {
        Buzz.buzz(this, Buzz.Kind.TICK)
        browser.close(t)
        build(false)
    }
}

/** A tab on the tabs screen: its page's picture, its name, and a cross. Drawn on one canvas. */
@SuppressLint("ViewConstructor")
class TabCard(ctx: Context, private val t: Tab, private val current: Boolean, onOpen: () -> Unit, private val onClose: () -> Unit) : View(ctx), Lit {
    private val d = resources.displayMetrics.density
    private val glass = Glass(20 * d, d, null, Glass.Depth.FLOAT).also { if (current) it.glow = Retro.MUSTARD }
    override val touch get() = glass.touch
    private val pic = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Retro.MUSTARD }
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Fonts.bodyMedium; textSize = 13.5f * d; color = Retro.INK }
    private val clip = Path()
    private val r = RectF()

    init {
        background = glass
        contentDescription = t.name + if (current) ", showing now" else ""
        Ui.pressable(this, 0.96f)
        setOnClickListener {
            Buzz.buzz(it, Buzz.Kind.TICK)
            if (lastX > width - 44 * d && lastY < 44 * d) onClose() else onOpen()
        }
    }

    private var lastX = 0f
    private var lastY = 0f

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN || e.actionMasked == android.view.MotionEvent.ACTION_UP) { lastX = e.x; lastY = e.y }
        return super.onTouchEvent(e)
    }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, (width * 1.32f).toInt())
    }

    override fun onDraw(c: Canvas) {
        val head = 40 * d
        val pad = 6 * d
        // The name along the top, with the page's icon and the cross.
        val icon = t.icon
        var x = 12 * d
        if (icon != null) {
            r.set(x, head / 2 - 8 * d, x + 16 * d, head / 2 + 8 * d)
            c.drawBitmap(icon, null, r, pic)
            x += 22 * d
        }
        val name = TextUtils.ellipsize(t.name, words, width - x - 44 * d, TextUtils.TruncateAt.END)
        c.drawText(name, 0, name.length, x, head / 2 + words.textSize * 0.35f, words)
        ink.color = Retro.withAlpha(Retro.INK, 0.6f)
        ink.strokeWidth = 0f
        Glyphs.draw(c, Glyphs.G.CLOSE, width - 22 * d, head / 2, 14 * d, ink)
        // The page, cut to the card's shape.
        r.set(pad, head, width - pad, height - pad)
        clip.reset()
        clip.addRoundRect(r, 15 * d, 15 * d, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val b = t.thumb
        if (b != null) {
            val scale = r.width() / b.width
            val src = android.graphics.Rect(0, 0, b.width, (r.height() / scale).toInt().coerceAtMost(b.height))
            c.drawBitmap(b, src, RectF(r.left, r.top, r.right, r.top + src.height() * scale), pic)
        } else {
            ink.color = Retro.withAlpha(Retro.BG, 0.6f)
            c.drawRect(r, ink)
            ink.color = Retro.withAlpha(Retro.INK, 0.35f)
            Glyphs.draw(c, if (t.blank) Glyphs.G.SEARCH else Glyphs.G.GLOBE, r.centerX(), r.centerY(), 30 * d, ink)
        }
        c.restore()
        if (current) c.drawRoundRect(r, 15 * d, 15 * d, ring)
    }
}
