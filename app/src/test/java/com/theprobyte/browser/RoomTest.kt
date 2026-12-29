package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class RoomTest {
    @Test fun onlyBlockoutStudio() {
        for (u in listOf("https://theprobyte.github.io/world-builder/", "https://theprobyte.github.io/world-builder/#w=abc",
            "https://theprobyte.github.io/world-builder/?a=1", "https://theprobyte.github.io/world-builder/index.html")) assertTrue(u, Room.meant(u))
        for (u in listOf("", "http://theprobyte.github.io/world-builder/", "https://theprobyte.github.io/", "https://theprobyte.github.io/other/",
            "https://theprobyte.github.io/world-builder/../other/", "https://theprobyte.github.io.evil.example/world-builder/",
            "https://evil.example/https://theprobyte.github.io/world-builder/", "https://theprobyte.github.io/world-builder/backups/x.html")) assertFalse(u, Room.meant(u))
    }

    @Test fun placesReadTheSameInEveryLanguage() {
        val was = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            val o = org.json.JSONObject(Room.line(floatArrayOf(1.5f, -0.25f, 1200f), floatArrayOf(0f, 0.5f, 0f, 1f), true))
            assertEquals("p", o.getString("k"))
            assertTrue(o.getBoolean("ok"))
            assertEquals(-0.25, o.getJSONArray("p").getDouble(1), 1e-6)
            assertEquals(1200.0, o.getJSONArray("p").getDouble(2), 1e-6)
            assertEquals(4, o.getJSONArray("q").length())
        } finally { Locale.setDefault(was) }
    }
}
