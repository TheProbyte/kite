package com.theprobyte.browser

import android.view.Gravity
import android.view.inputmethod.EditorInfo
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Write it here: a roomy field low in a sheet for the page's own text box (a picture or video maker's prompt, small
 * on a desktop page and under the keyboard). It starts with what's in the box, the site's recent prompts are a tap
 * away, and Put it in writes it into the box the page had focused. Only what you typed here goes in; the box's
 * words are read only as it opens. Recent prompts are kept per site on this phone (This site forgets them), never
 * a private tab's.
 */
class ComposerSheet(private val browser: BrowserScreen, private val t: Tab, start: String) : Sheet(browser.host) {
    private val field = Ui.input(browser.host, "What to make", multiline = true)

    init {
        val name = Address.site(Address.host(t.url))
        body.addView(Ui.text(context, "Write it here", 22f, Fonts.display), Ui.lp())
        body.addView(Ui.text(context, "Put into $name's box when you're ready", 13f, Fonts.body, Retro.DIM), Ui.lp(top = (2 * d).toInt(), bottom = (14 * d).toInt()))
        field.setText(start)
        field.minLines = 4
        field.maxLines = 9
        field.gravity = Gravity.TOP or Gravity.START
        field.setLineSpacing(0f, 1.15f)
        field.imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
        body.addView(Ui.pill(context, null, field), Ui.lp())
        val recent = Sites.of(context, Address.host(t.url)).prompts.filter { it != start.trim() }.take(5)
        if (recent.isNotEmpty()) {
            body.addView(Ui.label(context, "Recent here"), Ui.lp(top = (14 * d).toInt(), bottom = (2 * d).toInt()))
            for (p in recent) {
                val row = Ui.text(context, p, 14.5f, Fonts.body, Retro.INK).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, (9 * d).toInt(), 0, (9 * d).toInt())
                    isClickable = true
                    setOnClickListener {
                        Buzz.buzz(it, Buzz.Kind.TICK)
                        field.setText(p)
                        field.setSelection(field.text.length)
                    }
                }
                Ui.pressable(row, 0.98f)
                body.addView(row, Ui.lp())
            }
        }
        val go = Ui.button(context, "Put it in", filled = true, glyph = Glyphs.G.CHECK) { putIn() }
        body.addView(go, Ui.lp(top = (16 * d).toInt()).apply { height = (52 * d).toInt() })
        post {
            field.requestFocus()
            field.setSelection(field.text.length)
            browser.host.showKeyboard(field)
        }
    }

    private fun putIn() {
        val words = field.text.toString()
        val w = t.web ?: run { close(); return }
        w.evaluateJavascript(write(words)) { r ->
            if ((try { JSONTokener(r).nextValue() as? String } catch (_: Exception) { null }) != "ok") {
                browser.host.note("Tap the page's box first, then Write it here")
                return@evaluateJavascript
            }
            if (!t.isPrivate && words.isNotBlank()) {
                val host = Address.host(t.url)
                val site = Sites.of(context, host)
                site.prompts.remove(words.trim())
                site.prompts.add(0, words.trim())
                while (site.prompts.size > MAX) site.prompts.removeAt(site.prompts.size - 1)
                Sites.keep(context, host, site)
            }
            browser.host.hideKeyboard()
            close()
            w.requestFocus()
        }
    }

    companion object {
        /** Recent prompts kept per site. */
        const val MAX = 12

        /** What's in the box the page has focused (its words only), or null when none is. */
        const val READ = "(function(){var e=document.activeElement;if(!e)return null;if(e.isContentEditable)return e.innerText.slice(0,8000);" +
            "if(e instanceof HTMLTextAreaElement||(e instanceof HTMLInputElement&&/^(text|search|)$/.test(e.type)))return e.value.slice(0,8000);return null})()"

        /** Writes [words] into the box the page has focused, as typing would (the page hears it changed). */
        fun write(words: String) = "(function(t){var e=document.activeElement;if(!e)return 'no';" +
            "if(e.isContentEditable){e.focus();document.execCommand('selectAll',false,null);document.execCommand('insertText',false,t);return 'ok'}" +
            "var p=e instanceof HTMLTextAreaElement?HTMLTextAreaElement.prototype:e instanceof HTMLInputElement?HTMLInputElement.prototype:null;" +
            "if(!p)return 'no';Object.getOwnPropertyDescriptor(p,'value').set.call(e,t);" +
            "e.dispatchEvent(new Event('input',{bubbles:true}));e.dispatchEvent(new Event('change',{bubbles:true}));e.focus();return 'ok'})(" +
            JSONObject.quote(words) + ")"

        /** Opens it over [browser] for [t], with what's in the page's focused box. */
        fun open(browser: BrowserScreen, t: Tab) {
            val w = t.web ?: return
            w.evaluateJavascript(READ) { r ->
                val v = try { JSONTokener(r).nextValue() } catch (_: Exception) { null }
                if (v !is String) { browser.host.note("Tap the page's box first, then Write it here"); return@evaluateJavascript }
                val s = ComposerSheet(browser, t, v)
                browser.addView(s, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
                s.open()
            }
        }
    }
}
