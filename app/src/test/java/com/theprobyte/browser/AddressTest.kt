package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    private val bing = Engines.at(0)

    @Test fun wordsAreSearched() {
        assertEquals("https://www.bing.com/search?q=slow+sourdough", Address.resolve("slow sourdough", bing))
        assertEquals("https://www.bing.com/search?q=sourdough", Address.resolve("sourdough", bing))
        assertEquals("https://www.bing.com/search?q=what+is+example.com", Address.resolve("what is example.com", bing))
        assertEquals("https://duckduckgo.com/?q=a%26b", Address.resolve("a&b", Engines.at(2)))
    }

    @Test fun addressesGoThere() {
        assertEquals("https://example.com", Address.resolve("example.com", bing))
        assertEquals("https://news.example.co.uk/today?x=1", Address.resolve("news.example.co.uk/today?x=1", bing))
        assertEquals("http://example.com", Address.resolve("http://example.com", bing))
        assertEquals("https://example.com/a", Address.resolve("  https://example.com/a  ", bing))
        assertEquals("http://localhost:8080", Address.resolve("localhost:8080", bing))
        assertEquals("http://192.168.1.4/admin", Address.resolve("192.168.1.4/admin", bing))
        assertEquals("about:blank", Address.resolve("about:blank", bing))
    }

    @Test fun nothingOrOddSchemes() {
        assertNull(Address.resolve("   ", bing))
        // A script typed into the address is searched for, never run.
        assertTrue(Address.resolve("javascript:alert(1)", bing)!!.startsWith("https://www.bing.com/search?q="))
        assertTrue(Address.resolve("version1.0", bing)!!.startsWith("https://www.bing.com/"))
    }

    @Test fun hostsAndSites() {
        assertEquals("example.com", Address.host("https://www.example.com/a/b"))
        assertEquals("", Address.host("not a url"))
        assertEquals("example.co.uk", Address.site("news.example.co.uk"))
        assertEquals("example.com", Address.site("a.b.example.com"))
        assertTrue(Address.secure("https://example.com"))
        assertFalse(Address.secure("http://example.com"))
    }

    @Test fun whatThePillSays() {
        assertEquals("cats and dogs", Address.shown("https://www.bing.com/search?q=cats+and+dogs&form=x"))
        assertEquals("cats", Address.shown("https://duckduckgo.com/?q=cats"))
        assertEquals("example.com", Address.shown("https://example.com/page?q=cats"))
        assertEquals("Trailbook", Address.name("Trailbook", "https://trailbook.example/"))
        assertEquals("trailbook.example", Address.name("", "https://trailbook.example/"))
        assertEquals("T", Address.initials("https://www.trailbook.example/x"))
        assertEquals("NP", Address.initials("https://northpoint.org/", "Sermons · North Point Community Church"))
        assertEquals("KC", Address.initials("https://kettleandcrumb.example/", "Kettle & Crumb"))
        assertEquals("Y", Address.initials("https://www.youtube.com/", "YouTube"))
    }

    @Test fun shortClearNames() {
        assertEquals("Slow sourdough", Address.shortName("Slow sourdough, start to finish · Kettle & Crumb", "https://kettleandcrumb.example/sourdough"))
        assertEquals("Cedar Ridge loop", Address.shortName("Cedar Ridge loop · Trailbook", "https://trailbook.example/ridge-loop"))
        assertEquals("YouTube", Address.shortName("YouTube", "https://www.youtube.com/"))
        assertEquals("North Point Community Church", Address.shortName("Home | North Point Community Church", "https://northpoint.org/"))
        assertEquals("Trailbook", Address.shortName("", "https://trailbook.example/"))
        assertEquals("cats and dogs", Address.shortName("cats and dogs - Search", "https://www.bing.com/search?q=cats+and+dogs"))
        assertEquals("How to fold a paper kite", Address.shortName("How to fold a paper kite that flies far – Paper Things", "https://paperthings.example/kite"))
        assertEquals("Kettle & Crumb", Address.siteTitle("Slow sourdough · Kettle & Crumb", "https://kettleandcrumb.example/"))
    }

    @Test fun theComputersVersion() {
        assertEquals("https://www.example.com/a?b=1", Address.desktopUrl("https://m.example.com/a?b=1"))
        assertEquals("https://www.example.com/", Address.desktopUrl("https://mobile.example.com/"))
        assertEquals("https://en.wikipedia.org/wiki/Kite", Address.desktopUrl("https://en.m.wikipedia.org/wiki/Kite"))
        assertEquals("https://example.com/m.html", Address.desktopUrl("https://example.com/m.html"))
        assertEquals("https://m.com/", Address.desktopUrl("https://m.com/"))
    }
}
