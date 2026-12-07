package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TidyPlanTest {
    private fun p(url: String, title: String, old: Boolean = false, here: Boolean = false, label: String? = null) =
        TidyPlan.Page(url, title, label, old, here)

    @Test fun copiesKeepTheOneYoureOn() {
        val plan = TidyPlan.plan(listOf(
            p("https://trailbook.example/ridge-loop", "Cedar Ridge loop · Trailbook"),
            p("https://www.trailbook.example/ridge-loop/", "Cedar Ridge loop · Trailbook", here = true),
            p("https://trailbook.example/ridge-loop#map", "Cedar Ridge loop · Trailbook"),
        ))
        assertEquals(listOf(0, 2), plan.copies)
    }

    @Test fun copiesKeepTheNewest() {
        val plan = TidyPlan.plan(listOf(p("https://a.example/x", "X"), p("https://a.example/x", "X")))
        assertEquals(listOf(0), plan.copies)
    }

    @Test fun shorterNames() {
        val plan = TidyPlan.plan(listOf(
            p("https://kettleandcrumb.example/sourdough", "Slow sourdough, start to finish · Kettle & Crumb"),
            p("https://dailyhum.example/", "Daily Hum"),
            p("https://quietbank.example/", "Quiet Bank", label = "Bank"),
        ))
        assertEquals(mapOf(0 to "Slow sourdough"), plan.names)
    }

    @Test fun aSitesTabsGoTogether() {
        val plan = TidyPlan.plan(listOf(
            p("https://inkwell.example/notebooks", "Notebooks that lie flat · Inkwell"),
            p("https://inkwell.example/pens", "Fountain pens · Inkwell"),
            p("https://shop.inkwell.example/gifts", "Gifts · Inkwell"),
            p("https://inkwell.example/ink", "Inks · Inkwell", here = true),
            p("https://tidepool.example/tides", "Tides this week · Tidepool", old = true),
        ))
        assertEquals(1, plan.groups.size)
        assertEquals("Inkwell", plan.groups[0].first)
        assertEquals(listOf(0, 1, 2), plan.groups[0].second)
        assertEquals(listOf(4), plan.old)
    }

    @Test fun nothingToDo() {
        assertTrue(TidyPlan.plan(listOf(p("", ""), p("https://dailyhum.example/", "Daily Hum"))).empty)
    }
}
