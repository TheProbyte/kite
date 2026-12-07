package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitesTest {
    @Test fun onlyPlainSelectorsAreKept() {
        assertTrue(Sites.safeSelector("div.newsletter > aside:nth-of-type(2)"))
        assertTrue(Sites.safeSelector("#cookie-wall"))
        assertFalse(Sites.safeSelector(""))
        assertFalse(Sites.safeSelector("a{color:red}"))
        assertFalse(Sites.safeSelector("a}body{display:none"))
        assertFalse(Sites.safeSelector("a[href=\"x\"]"))
        assertFalse(Sites.safeSelector("</style><script>"))
        assertFalse(Sites.safeSelector("a/*x*/"))
        assertFalse(Sites.safeSelector("@import url(x)"))
        assertFalse(Sites.safeSelector("x".repeat(401)))
    }

    @Test fun aSiteIsKeptAndReadBack() {
        val s = Site(zoom = 15, desktop = true, cookies = false)
        s.allowed.add("camera")
        s.hidden.add("div.ad")
        val back = Site.from(s.json())
        assertEquals(15, back.zoom)
        assertTrue(back.desktop)
        assertEquals(false, back.cookies)
        assertEquals(setOf("camera"), back.allowed.toSet())
        assertEquals(listOf("div.ad"), back.hidden)
        assertTrue(Site().plain)
        assertNull(Site.from(Site().json()).cookies)
    }

    @Test fun whatsReadBackIsCheckedAgain() {
        val o = org.json.JSONObject().put("allowed", org.json.JSONArray().put("camera").put("contacts"))
            .put("hidden", org.json.JSONArray().put("p.ok").put("a{}"))
        val s = Site.from(o)
        assertEquals(setOf("camera"), s.allowed.toSet())
        assertEquals(listOf("p.ok"), s.hidden)
    }

    @Test fun theTidyScript() {
        assertNull(PageTidy.script(banners = false, ads = false, hidden = emptyList()))
        val js = PageTidy.script(banners = false, ads = false, hidden = listOf("div.x", "a{b}"))!!
        assertTrue(js.contains("div.x{display:none!important}"))
        assertFalse(js.contains("a{b}"))
        assertTrue(PageTidy.script(banners = true, ads = false, hidden = emptyList())!!.contains("onetrust-reject-all-handler"))
    }
}
