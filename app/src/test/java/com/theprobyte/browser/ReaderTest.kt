package com.theprobyte.browser

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTest {
    /** What evaluateJavascript hands back: reader.js's string, quoted again as JSON. */
    private fun raw(o: JSONObject) = JSONObject.quote(o.toString())

    @Test fun anArticleIsReadBack() {
        val o = JSONObject().put("ok", true).put("title", " Slow sourdough ").put("site", "Kettle & Crumb").put("by", "")
            .put("blocks", JSONArray()
                .put(JSONObject().put("t", "p").put("x", "Feed it the night before."))
                .put(JSONObject().put("t", "h2").put("x", "The dough"))
                .put(JSONObject().put("t", "img").put("src", "https://kettleandcrumb.example/loaf.jpg").put("alt", "A loaf"))
                .put(JSONObject().put("t", "img").put("src", "javascript:alert(1)"))
                .put(JSONObject().put("t", "script").put("x", "nothing"))
                .put(JSONObject().put("t", "p").put("x", "   ")))
        val a = Reader.parse(raw(o))
        assertNotNull(a)
        assertEquals("Slow sourdough", a!!.title)
        assertEquals(listOf("p", "h2", "img"), a.blocks.map { it.kind })
        assertEquals(listOf(0, 1), a.spoken)
        assertEquals(1, a.minutes)
    }

    @Test fun noArticleIsNull() {
        assertNull(Reader.parse(null))
        assertNull(Reader.parse("null"))
        assertNull(Reader.parse(raw(JSONObject().put("ok", false))))
        assertNull(Reader.parse("\"not json\""))
        // Pictures alone aren't an article.
        assertNull(Reader.parse(raw(JSONObject().put("ok", true).put("blocks", JSONArray().put(JSONObject().put("t", "img").put("src", "https://a.example/x.jpg"))))))
    }

    @Test fun wordsAreEscaped() {
        val e = Reader.esc("<script>\"a\" & 'b'</script>")
        assertFalse(e.contains("<"))
        assertFalse(e.contains("\""))
        assertTrue(e.contains("&amp;"))
    }
}
