package com.theprobyte.browser

import android.content.Context
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** Words for times and counts, the way Kite says them. The pure parts are tested on the computer. */
object Words {
    /** Lower case, no accents, single spaces: for matching what's typed. */
    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    /** A count with thousands marked: "1,204". */
    fun count(n: Long): String = String.format(Locale.US, "%,d", n)

    /** A time of day: "6:30 AM", or "18:05" in 24-hour. */
    fun hm(hour: Int, minute: Int, h24: Boolean): String {
        if (h24) return "$hour:${minute.toString().padStart(2, '0')}"
        val h = if (hour % 12 == 0) 12 else hour % 12
        return "$h:${minute.toString().padStart(2, '0')}" + if (hour < 12) " AM" else " PM"
    }

    fun clock(ctx: Context, ms: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val t = Instant.ofEpochMilli(ms).atZone(zone)
        return hm(t.hour, t.minute, android.text.format.DateFormat.is24HourFormat(ctx))
    }
}

/** Settings › Help › Gestures: what's done by holding, swiping or dragging, which nothing on the screen shows. Add new ones here. */
object Help {
    val GESTURES = listOf(
        "Slide the address" to "Left or right along the address in the dock: the next tab or the one before",
        "Hold the address" to "Copy or share the page's link, change it, or go to what's copied",
        "Hold a link or a picture" to "Peek at it over this page, open it in a new tab or behind this one, copy or share it, save a picture",
        "Rest a finger on a desktop page" to "With Desktop site, a finger resting a moment is a mouse over that spot: what the page shows on hover (a picture's buttons, a menu) appears, and lifting doesn't tap. A quick tap is still a tap",
        "Pull past the top of a page" to "Reloads it: let go once the circle lights (Settings › Pages)",
        "Swipe up on the dock" to "The page shrinks into its card, following your finger, as the dock sinks away; let go early and it grows back. From the thin line too",
        "Hold the menu button" to "The menu opens under your thumb: slide onto what you want and let go",
        "Hold the line" to "The site's name at the foot of the page reloads it: its lock turns until the page is back",
        "Slide the line" to "Left or right along the site's name at the foot of the page: the next tab or the one before",
        "Flick the dock down" to "It melts into a soft fade with the site's name at the bottom; it also melts by itself after a few seconds (Settings › Pages)",
        "Tap the line" to "The site's name at the foot of the page brings the dock back up; it stays down otherwise, scrolling included",
        "Slide the tabs" to "On the tabs page, sideways through them; flick the big one up to close it, pull it down (or tap it) to open it",
        "Pull down in a group" to "Inside a group of tabs, at its top, pull down (or tap where there's no card) to go back to every tab",
        "Pinch the tabs" to "On the tabs page, pinch in to see every tab at once (or more › See them all at once); spread two fingers on a card to zoom back in on it, or Back. Swipe a card sideways to close it",
        "Tap behind the tabs" to "The soft page above the tabs: back to it",
        "Swipe the sound away" to "The row for a tab making sound, under the tabs, goes with a sideways swipe",
        "Hold +" to "On the tabs page: a new tab or a private one",
        "Swipe a tab to tidy" to "In Tidy tabs, right keeps it, left closes it; Undo brings it back",
        "Hold a favorite" to "Open it in a new tab, copy its link, or take it out",
        "Hold a page in history" to "Open it in a new tab, copy or share its link",
        "Pull a page down" to "Settings and lists stay lower, the top in reach. Push up, or Back, to put it back",
        "Back" to "Goes back on the page; a tab a link opened closes and you're back where you were",
    )
}
