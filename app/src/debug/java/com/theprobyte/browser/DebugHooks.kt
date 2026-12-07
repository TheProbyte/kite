package com.theprobyte.browser

import android.content.Intent

/**
 * Debug builds only (never in what's installed from Releases): CI opens each screen over made-up tabs,
 * favorites and history with `am start ... --es shot <name>` and takes a screenshot, so every build can be
 * looked at before it reaches the phone. The made-up things live in memory only, and their pages are drawn
 * from words in [DemoPages], so no shot fetches anything.
 */
object DebugHooks {
    fun handle(a: MainActivity, i: Intent?) {
        val shot = i?.getStringExtra("shot") ?: return
        i.removeExtra("shot")
        // The CI emulator's software graphics stop dead on the eased many-step fade: a plain one for screenshots.
        Ease.simple = true
        KiteApp.prefs(a).autoCheckUpdates = false
        DemoPages.on = true
        // Shots catch the dock up; page_reading melts it on purpose.
        BrowserScreen.meltAfterMs = 600_000L
        if (shot == "first") { Tabs.useDemo(listOf(Tabs.make()), 0); browser(a); return }
        Store.useDemo()
        KiteApp.prefs(a).blockedAll = 1284L
        go(a, shot)
    }

    private fun tabs(at: Int) {
        Tabs.useDemo(listOf(
            Tabs.make("https://kettleandcrumb.example/sourdough", "Slow sourdough, start to finish · Kettle & Crumb"),
            Tabs.make("https://trailbook.example/ridge-loop", "Cedar Ridge loop · Trailbook"),
            Tabs.make("https://dailyhum.example/", "Small news, kindly told · Daily Hum"),
            Tabs.make(),
        ), at)
    }

    private fun browser(a: MainActivity): BrowserScreen {
        a.hideKeyboard()
        a.undo.dismiss()
        val b = BrowserScreen(a)
        a.replaceAll(b)
        return b
    }

    private fun go(a: MainActivity, shot: String) {
        when (shot) {
            "newtab" -> { tabs(3); browser(a) }
            "page" -> { tabs(0); browser(a) }
            "page_dark" -> { tabs(2); browser(a) }
            "page_reading" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoMelt() }, 2500) }
            "menu" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoMenu() }, 2500) }
            "link_menu" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoLinkMenu() }, 2500) }
            "address" -> { tabs(0); val b = browser(a); b.postDelayed({ b.openAddress() }, 1500) }
            "address_typed" -> {
                tabs(3)
                val b = browser(a)
                b.postDelayed({ b.openAddress("trail") }, 800)
            }
            "tabs" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoTabs() }, 2500) }
            "favorites" -> { tabs(3); val b = browser(a); a.push(ListsScreen(a, b, ListsScreen.Kind.FAVORITES), slide = false) }
            "history" -> { tabs(3); val b = browser(a); a.push(ListsScreen(a, b, ListsScreen.Kind.HISTORY), slide = false) }
            "settings" -> { tabs(3); browser(a); a.push(SettingsScreen(a), slide = false) }
            "settings_find" -> {
                tabs(3)
                browser(a)
                val s = SettingsScreen(a)
                a.push(s, slide = false)
                s.postDelayed({ s.demoSearch("cookies") }, 400)
            }
            else -> {
                tabs(3)
                browser(a)
                val page = SettingsPage.values().firstOrNull { "settings_" + it.name.lowercase() == shot }
                if (page != null) { a.push(SettingsScreen(a), slide = false); a.push(SettingsPageScreen(a, page), slide = false) }
            }
        }
    }
}
