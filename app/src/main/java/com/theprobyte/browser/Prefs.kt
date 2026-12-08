package com.theprobyte.browser

import android.content.Context
import android.content.SharedPreferences

/** Kite's settings: how it searches, what it keeps away, how it looks and feels. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences = ctx.applicationContext.getSharedPreferences("kite_settings", Context.MODE_PRIVATE)

    private fun int(k: String, d: Int) = sp.getInt(k, d)
    private fun bool(k: String, d: Boolean) = sp.getBoolean(k, d)
    private fun long(k: String, d: Long) = sp.getLong(k, d)
    private fun put(k: String, v: Int) = sp.edit().putInt(k, v).apply()
    private fun put(k: String, v: Boolean) = sp.edit().putBoolean(k, v).apply()
    private fun put(k: String, v: Long) = sp.edit().putLong(k, v).apply()

    // ---- Browsing ----

    /** Where typed words are searched: an index into [Engines.ALL] (Bing first, as Edge does). */
    var engine: Int
        get() = int("engine", 0)
        set(v) = put("engine", v)

    /** Trackers and ads from known tracking hosts are never loaded ([Trackers]). */
    var blockTrackers: Boolean
        get() = bool("blockTrackers", true)
        set(v) = put("blockTrackers", v)

    /** Cookies from other sites than the one you're on (mostly trackers'); off unless turned on. */
    var thirdPartyCookies: Boolean
        get() = bool("thirdPartyCookies", false)
        set(v) = put("thirdPartyCookies", v)

    /** Pages that have a dark look of their own show it. */
    var darkPages: Boolean
        get() = bool("darkPages", true)
        set(v) = put("darkPages", v)

    /** The dock slips away while you read down a page and comes back as you go up. */
    var hideDock: Boolean
        get() = bool("hideDock", true)
        set(v) = put("hideDock", v)

    /** Words on pages, in percent (100 = as the page says). */
    var textZoom: Int
        get() = int("textZoom", 100)
        set(v) = put("textZoom", v)

    /** Days of history kept (0: none at all). */
    var historyDays: Int
        get() = int("historyDays", 90)
        set(v) = put("historyDays", v)

    /** Cookie banners are answered for you: Reject, or only what's needed ([PageTidy]). */
    var cookieBanners: Boolean
        get() = bool("cookieBanners", true)
        set(v) = put("cookieBanners", v)

    /** The thin line shows how far down the page is read (a dot sliding down beside the site). Off at first. */
    /** How big the tabs' cards are on the tabs page: 0 as they were, 1 big, 2 biggest (the side ones partly off the screen). */
    var tabSize: Int
        get() = int("tabSize", 0)
        set(v) = put("tabSize", v)

    var readMark: Boolean
        get() = bool("readMark", false)
        set(v) = put("readMark", v)

    /** Pulling a page down past its top reloads it. */
    var pullReload: Boolean
        get() = bool("pullReload", true)
        set(v) = put("pullReload", v)

    /** Reader view's text size, in CSS pixels ([Reader.SIZES]). */
    var readerSize: Int
        get() = int("readerSize", 19)
        set(v) = put("readerSize", v)

    /** Sites private tabs went to, until they're forgotten ([Private]). */
    var privateSites: Set<String>
        get() = (sp.getStringSet("privateSites", null) ?: emptySet()).toSet()
        set(v) = sp.edit().putStringSet("privateSites", v).apply()

    /** Trackers kept away, all time (the count on Settings' card). */
    var blockedAll: Long
        get() = long("blockedAll", 0L) + blockedNew
        set(v) { blockedNew = 0L; put("blockedAll", v) }

    /** Trackers kept away since the count was last written: counted in memory, written when Kite is put away. */
    private var blockedNew = 0L

    /** One more tracker kept away (in memory: a busy page can keep dozens away a second). */
    fun blockedOne() { blockedNew++ }

    /** The trackers count written down (Kite put away). */
    fun keepBlocked() { if (blockedNew > 0L) blockedAll = blockedAll }

    // ---- Look and feel (as in Notes) ----

    /** 0 = off, 1 = one buzz, 2 = stronger. */
    var haptics: Int
        get() = int("haptics", 1)
        set(v) = put("haptics", v)

    /** Pure black behind everything instead of Bloom's warm near-black. */
    var pureBlack: Boolean
        get() = bool("pureBlack", false)
        set(v) = put("pureBlack", v)

    /** The titles' font: one of [Fonts.NAMES]. */
    var appFont: Int
        get() = int("appFont", 0)
        set(v) = put("appFont", v)

    /** Colours from a photo you picked (Settings › Look), instead of Bloom's. */
    var wallColors: Boolean
        get() = bool("wallColors", false)
        set(v) = put("wallColors", v)

    var wallPhotoColors: IntArray?
        get() = sp.getString("wallPhoto", null)?.split(',')?.mapNotNull { it.toLongOrNull(16)?.toInt() }
            ?.takeIf { it.size >= 4 }?.toIntArray()
        set(v) = sp.edit().putString("wallPhoto", v?.joinToString(",") { Integer.toHexString(it) }).apply()

    /** Settings › Look › Card style: frosted, sharp or tinted by the site ([CardArt.style]). */
    var cardStyle: Int
        get() = int("cardStyle", 0)
        set(v) = put("cardStyle", v)
    /** The dock and the line at the foot take on the page's own colour (its theme-color). */
    var pageColor: Boolean
        get() = bool("pageColor", false)
        set(v) = put("pageColor", v)

    /** Things scroll under a frosted dock (on), or a plain one (off, a little lighter to draw). */
    var frostedDock: Boolean
        get() = bool("frostedDock", true)
        set(v) = put("frostedDock", v)

    /** The new tab page's moving sky (the hour's light). */
    var sky: Boolean
        get() = bool("sky", true)
        set(v) = put("sky", v)

    // ---- Updates and help ----

    /** Looks for a newer build on its own every few hours (only when Kite is open). */
    var autoCheckUpdates: Boolean
        get() = bool("autoUpdates", true)
        set(v) = put("autoUpdates", v)

    var lastUpdateCheck: Long
        get() = long("lastUpdateCheck", 0L)
        set(v) = put("lastUpdateCheck", v)

    /** A small meter at the top saying how smooth the last few seconds were (Settings › Help). */
    var showSmoothness: Boolean
        get() = bool("smoothness", false)
        set(v) = put("smoothness", v)
}
