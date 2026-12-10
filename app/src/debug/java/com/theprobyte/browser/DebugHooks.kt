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
        Sites.demo = true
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
        // The biggest tab cards only for their own shot (the setting is kept between shots).
        KiteApp.prefs(a).tabSize = if (shot == "tabs_big") 2 else 0
        // Settings › Look's card style and page's colour, and the weather from Chime, only for their own shots.
        CardArt.style = if (shot == "tabs_tinted") CardArt.TINTED else CardArt.FROSTED
        KiteApp.prefs(a).pageColor = shot == "page_color"
        Outside.demo = when (shot) { "newtab_rain" -> Outside.Kind.RAIN; "newtab_snow" -> Outside.Kind.SNOW; else -> null }
        when (shot) {
            "newtab", "newtab_rain", "newtab_snow" -> { tabs(3); browser(a) }
            "page_color" -> { tabs(0); browser(a) }
            "page" -> { tabs(0); browser(a) }
            "page_dark" -> { tabs(2); browser(a) }
            "tab_sliding" -> {
                // The address slid part way to the left and held: the next tab's page (seen a moment ago) beside this one.
                tabs(1); val b = browser(a)
                b.postDelayed({ b.select(0) }, 1800)
                b.postDelayed({ b.demoSliding(0.4f) }, 3800)
            }
            "page_reading" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoMelt() }, 2500) }
            "download" -> {
                // A picture the page makes and lets go of at once, saved all the same: the pill says where it went.
                Tabs.useDemo(listOf(Tabs.make("https://lumen.example/explore", "Explore · Lumen")), 0)
                val b = browser(a)
                b.postDelayed({ Tabs.now?.web?.evaluateJavascript("kiteDemoSave()", null) }, 2500)
            }
            "page_bar", "page_bar_room" -> {
                // With Room for its bar, the page ends above the line whatever the WebView knows of safe areas.
                Sites.keep(a, "lumen.example", Site(room = shot == "page_bar_room"))
                Tabs.useDemo(listOf(Tabs.make("https://lumen.example/explore", "Explore · Lumen")), 0)
                val b = browser(a); b.postDelayed({ b.demoMelt() }, 2500)
            }
            "web_app" -> {
                // A site from the home screen, as its own app (its own window over Kite's).
                tabs(0); browser(a)
                a.window.decorView.postDelayed({ a.startActivity(WebApps.opens(a, "https://lumen.example/explore", "Lumen")) }, 1200)
            }
            "reader" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoReader() }, 3000) }
            "this_site" -> {
                tabs(0)
                val site = Site(zoom = 15, allowed = sortedSetOf("location"))
                site.hidden.add("div.newsletter")
                Sites.keep(a, "kettleandcrumb.example", site)
                val b = browser(a); b.postDelayed({ b.demoSite() }, 2500)
            }
            "tabs_pulling" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoTabs { it.demoPull(0.45f) } }, 2500) }
            "tabs_rising" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoRising(0.5f) }, 2500) }
            "tabs_rising_early" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoRising(0.22f) }, 2500) }
            // Half way through the page giving way to its picture in the card.
            "tabs_rising_mid" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoRising(0.68f) }, 2500) }
            "tabs_rising_held" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoHeldRising(0.15f) }, 2000) }
            "tabs_rising_room", "tabs_rising_room_low", "tabs_rising_room_back", "tabs_rising_line_low" -> {
                Sites.keep(a, "lumen.example", Site(room = shot != "tabs_rising_line_low"))
                Tabs.useDemo(listOf(Tabs.make("https://lumen.example/explore", "Explore · Lumen")), 0)
                val b = browser(a)
                b.postDelayed({ b.demoMelt() }, 2000)
                b.postDelayed({
                    when (shot) {
                        "tabs_rising_room" -> b.demoRising(0.3f)
                        "tabs_rising_room_back" -> b.demoRisingBack(0.06f)
                        else -> b.demoRising(0.06f)
                    }
                }, 3500)
            }
            "tabs_rising_line" -> {
                tabs(0); val b = browser(a)
                b.postDelayed({ b.demoMelt() }, 2000)
                b.postDelayed({ b.demoRising(0.45f) }, 3500)
            }
            "peek" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoPeek() }, 2500) }
            "hide_pick" -> { tabs(2); val b = browser(a); b.postDelayed({ b.demoPick() }, 2500) }
            "pull" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoPull() }, 2500) }
            "private_tab" -> {
                tabs(3)
                Tabs.all[3].isPrivate = true
                browser(a)
            }
            "carry_on" -> {
                tabs(3)
                Tabs.all[1].read = 0.42f
                Tabs.all[1].seenAt = System.currentTimeMillis() - 20 * 60_000L
                browser(a)
            }
            "tabs_pile", "tidy", "tabs_grid", "tabs_zooming" -> {
                tabs(1)
                val old = System.currentTimeMillis() - 9 * 86_400_000L
                val extra = listOf(
                    Tabs.make("https://tidepool.example/tides", "Tides this week · Tidepool"),
                    Tabs.make("https://inkwell.example/notebooks", "Notebooks that lie flat · Inkwell"),
                    Tabs.make("https://mapleradio.example/live", "Maple Radio, live"),
                    Tabs.make("https://quietbank.example/", "Quiet Bank"),
                )
                for ((i, t) in extra.withIndex()) t.seenAt = old - i * 86_400_000L
                Tabs.all.addAll(0, extra)
                Tabs.current += extra.size
                val b = browser(a)
                b.postDelayed({
                    when (shot) {
                        "tidy" -> a.push(TidyScreen(a, b), slide = false)
                        "tabs_grid" -> b.demoTabs { it.demoGrid(1f) }
                        "tabs_zooming" -> b.demoTabs { it.demoGrid(0.5f) }
                        else -> b.demoTabs()
                    }
                }, 2500)
            }
            "tabs_private" -> {
                tabs(1)
                val p1 = Tabs.make("https://quietbank.example/", "Quiet Bank").apply { isPrivate = true }
                val p2 = Tabs.make("https://inkwell.example/gifts", "Gifts for her · Inkwell").apply { isPrivate = true }
                Tabs.all.addAll(listOf(p1, p2))
                Tabs.current = Tabs.all.indexOf(p2)
                val b = browser(a)
                b.postDelayed({ b.demoTabs() }, 2500)
            }
            "groups", "group" -> {
                tabs(1)
                val trip = Group("Trip to the coast", 0)
                val gifts = Group("", 4)
                val more = listOf(
                    Tabs.make("https://tidepool.example/tides", "Tides this week · Tidepool").apply { group = trip },
                    Tabs.make("https://trailbook.example/cliff-walk", "Cliff walk · Trailbook").apply { group = trip },
                    Tabs.make("https://kettleandcrumb.example/picnic", "A picnic loaf · Kettle & Crumb").apply { group = trip },
                    Tabs.make("https://mapleradio.example/live", "Maple Radio, live").apply { group = trip },
                    Tabs.make("https://quietbank.example/", "Quiet Bank").apply { group = trip },
                    Tabs.make("https://inkwell.example/notebooks", "Notebooks that lie flat · Inkwell").apply { group = gifts },
                    Tabs.make("https://inkwell.example/pens", "Fountain pens · Inkwell").apply { group = gifts },
                )
                Tabs.all.addAll(0, more)
                Tabs.current += more.size
                val b = browser(a)
                b.postDelayed({ b.demoTabs { it.demoGroups(open = shot == "group") } }, 2500)
            }
            "tidy_up" -> {
                tabs(1)
                Tabs.all.addAll(0, listOf(
                    Tabs.make("https://inkwell.example/notebooks", "Notebooks that lie flat · Inkwell"),
                    Tabs.make("https://inkwell.example/pens", "Fountain pens for everyday writing · Inkwell"),
                    Tabs.make("https://inkwell.example/ink", "Inks · Inkwell"),
                    Tabs.make("https://trailbook.example/ridge-loop", "Cedar Ridge loop · Trailbook"),
                ))
                Tabs.current += 4
                val b = browser(a)
                a.push(TidyUpScreen(a, b), slide = false)
            }
            "menu" -> { tabs(0); val b = browser(a); b.postDelayed({ b.demoMenu() }, 2500) }
            "link_menu" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoLinkMenu() }, 2500) }
            "address" -> { tabs(0); val b = browser(a); b.postDelayed({ b.openAddress() }, 1500) }
            "address_typed" -> {
                tabs(3)
                val b = browser(a)
                b.postDelayed({ b.openAddress("trail") }, 800)
            }
            "tabs", "tabs_big", "tabs_tinted" -> { tabs(1); val b = browser(a); b.postDelayed({ b.demoTabs() }, 2500) }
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
