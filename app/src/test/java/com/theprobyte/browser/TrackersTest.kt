package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrackersTest {
    private val rules = Trackers.Rules(listOf("# a comment", "tracker.example", "ads.network.example", "", "  Pixel.Example  "))

    @Test fun listedHostsAndUnderThem() {
        assertEquals(3, rules.size)
        assertTrue(rules.blocks("tracker.example", "news.example"))
        assertTrue(rules.blocks("cdn.tracker.example", "news.example"))
        assertTrue(rules.blocks("pixel.example", "news.example"))
        assertTrue(rules.blocks("x.ads.network.example", "news.example"))
    }

    @Test fun othersLoad() {
        assertFalse(rules.blocks("network.example", "news.example"))
        assertFalse(rules.blocks("nottracker.example", "news.example"))
        assertFalse(rules.blocks("", "news.example"))
    }

    @Test fun theTrackersOwnSiteLoads() {
        assertFalse(rules.blocks("tracker.example", "tracker.example"))
        assertFalse(rules.blocks("cdn.tracker.example", "www.tracker.example"))
    }

    @Test fun theListThatShips() {
        val lines = File("src/main/assets/trackers.txt").readLines()
        val r = Trackers.Rules(lines)
        assertTrue(r.size > 50)
        assertTrue(r.blocks("www.google-analytics.com", "example.com"))
        assertFalse(r.blocks("example.com", "example.com"))
        for (l in lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }) {
            assertFalse("not a host: $l", l.contains('/') || l.contains(' '))
        }
    }
}
