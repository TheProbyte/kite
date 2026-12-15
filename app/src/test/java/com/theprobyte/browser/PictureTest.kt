package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PictureTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun words(s: String) = s.toByteArray(Charsets.UTF_8)

    @Test fun sniffsWhatItReallyIs() {
        assertEquals("image/jpeg", PictureKinds.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0)))
        assertEquals("image/png", PictureKinds.sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertEquals("image/gif", PictureKinds.sniff(words("GIF89a....")))
        assertEquals("image/webp", PictureKinds.sniff(words("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ")))
        assertEquals("image/avif", PictureKinds.sniff(words("\u0000\u0000\u0000\u001cftypavif0000")))
        assertEquals("image/heic", PictureKinds.sniff(words("\u0000\u0000\u0000\u0018ftypheic0000")))
        assertEquals("image/svg+xml", PictureKinds.sniff(words("<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\">")))
    }

    @Test fun aPageInsteadIsNoPicture() {
        assertNull(PictureKinds.sniff(words("<!DOCTYPE html><html><head><title>Forbidden</title>")))
        assertNull(PictureKinds.sniff(words("<html><body><svg></svg></body></html>")))
        assertNull(PictureKinds.sniff(words("{\"error\":\"denied\"}")))
        assertNull(PictureKinds.sniff(ByteArray(0)))
    }

    @Test fun namesFromTheAddressWithTheRealEnding() {
        assertEquals("sunset-at-the-pier.webp", PictureKinds.name("https://cdn.example.com/p/sunset-at-the-pier.jpg?w=800", "image/webp", null, "Blog", "1"))
        assertEquals("Lake Tahoe.jpg", PictureKinds.name("https://x.example/photos/Lake%20Tahoe.jpeg", "image/jpeg", null, null, "1"))
        assertEquals("cat.png", PictureKinds.name("https://x.example/a/cat.php?id=3", "image/png", null, null, "1"))
    }

    @Test fun theSitesOwnNameComesFirst() {
        assertEquals("Holiday 2024.png", PictureKinds.name("https://x.example/get?id=9", "image/png", "Holiday 2024.jpg", "Page", "1"))
    }

    @Test fun anAddressThatSaysNothingUsesThePageTitle() {
        assertEquals("Small news, kindly told.jpg", PictureKinds.name("https://x.example/image?id=12", "image/jpeg", null, "Small news, kindly told", "1"))
        assertEquals("Recipe.avif", PictureKinds.name("https://x.example/i/9f86d081884c7d659a2feaa0c55ad015a3bf4f1b.avif", "image/avif", null, "Recipe", "1"))
        assertEquals("Kite picture 3.06 PM.gif", PictureKinds.name("data:image/gif;base64,R0lG", "image/gif", null, null, "3.06 PM"))
    }

    @Test fun noCharactersAFileCantHold() {
        assertEquals("a b c.jpg", PictureKinds.name("https://x.example/p", "image/jpeg", null, "a/b:c", "1"))
    }
}
