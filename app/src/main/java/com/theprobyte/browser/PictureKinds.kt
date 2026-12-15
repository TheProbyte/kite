package com.theprobyte.browser

/**
 * What a held picture really is, and what to call it: read from its first bytes (a site may say it's a JPEG and send
 * a WebP, or send a web page in its place), never from its address alone. Plain JVM, tested in `PictureTest`.
 */
object PictureKinds {
    /** The picture's type (`image/…`) from its first bytes; null when it isn't a picture. */
    fun sniff(b: ByteArray): String? {
        fun at(i: Int, vararg v: Int) = b.size >= i + v.size && v.indices.all { (b[i + it].toInt() and 0xFF) == v[it] }
        fun ascii(i: Int, s: String) = b.size >= i + s.length && s.indices.all { b[i + it].toInt() == s[it].code }
        return when {
            at(0, 0xFF, 0xD8, 0xFF) -> "image/jpeg"
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "image/png"
            ascii(0, "GIF8") -> "image/gif"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "image/webp"
            ascii(4, "ftyp") && (ascii(8, "avif") || ascii(8, "avis")) -> "image/avif"
            ascii(4, "ftyp") && (ascii(8, "heic") || ascii(8, "heix") || ascii(8, "hevc") || ascii(8, "heim") || ascii(8, "heis")) -> "image/heic"
            ascii(4, "ftyp") && (ascii(8, "mif1") || ascii(8, "msf1")) -> "image/heif"
            ascii(0, "BM") && b.size > 14 -> "image/bmp"
            at(0, 0x00, 0x00, 0x01, 0x00) -> "image/x-icon"
            at(0, 0x49, 0x49, 0x2A, 0x00) || at(0, 0x4D, 0x4D, 0x00, 0x2A) -> "image/tiff"
            isSvg(b) -> "image/svg+xml"
            else -> null
        }
    }

    /** An SVG: words, starting (after a byte order mark, spaces, an XML line or comments) with an `<svg` tag. */
    private fun isSvg(b: ByteArray): Boolean {
        val head = String(b, 0, minOf(b.size, 1024), Charsets.UTF_8).trimStart('﻿').trimStart()
        if (!head.startsWith("<")) return false
        return Regex("<svg[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(head) &&
            !Regex("<html[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(head)
    }

    /** The ending a picture of [type] has. */
    fun ending(type: String): String = when (type.substringBefore(';').trim().lowercase()) {
        "image/jpeg", "image/jpg", "image/pjpeg" -> "jpg"
        "image/png" -> "png"
        "image/gif" -> "gif"
        "image/webp" -> "webp"
        "image/avif" -> "avif"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/bmp" -> "bmp"
        "image/x-icon", "image/vnd.microsoft.icon" -> "ico"
        "image/tiff" -> "tiff"
        "image/svg+xml" -> "svg"
        else -> "jpg"
    }

    /** Words in an address that say nothing of the picture: the page's title names it instead. */
    private val PLAIN = setOf("image", "images", "img", "photo", "photos", "picture", "pic", "file", "download", "index",
        "media", "get", "fetch", "render", "thumb", "thumbnail", "original", "raw", "view", "show", "default", "large",
        "medium", "small", "full", "max", "source", "src", "content", "proxy", "resize", "crop", "scale", "blob", "data")

    /**
     * A name for a picture of [type] at [url]: the name its site gave it ([given], from its download header), else the
     * last part of its address (its own ending replaced by the real one), else the page's [title], else "Kite picture"
     * with [at] (the time, as words). Never a character Android's files can't hold.
     */
    fun name(url: String, type: String, given: String?, title: String?, at: String): String {
        val end = ending(type)
        val fromSite = given?.let { clean(it) }?.takeIf { it.isNotEmpty() }
        val fromAddress = if (url.startsWith("http")) lastPart(url) else null
        val base = (fromSite ?: fromAddress)?.let { stem(it) }?.takeIf { useful(it) }
            ?: title?.let { clean(it) }?.take(60)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Kite picture $at"
        return "$base.$end"
    }

    /** The last part of an address's path, decoded, without its query. */
    private fun lastPart(url: String): String? = try {
        val path = java.net.URI(url.substringBefore('#').replace(" ", "%20")).rawPath ?: ""
        val last = path.trimEnd('/').substringAfterLast('/')
        clean(java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8")).takeIf { it.isNotEmpty() }
    } catch (_: Exception) { null }

    /** A name without the ending it came with (when that's a picture's or a page's: `.jpg`, `.php`, `.webp`…). */
    private fun stem(name: String): String {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return name
        val ext = name.substring(dot + 1).lowercase()
        return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) name.substring(0, dot) else name
    }

    private fun useful(s: String): Boolean {
        val t = s.trim()
        if (t.length < 2 || t.lowercase() in PLAIN) return false
        // A long run of letters and digits with no words in it (a hash) says nothing either.
        if (t.length >= 24 && t.none { it == ' ' || it == '-' || it == '_' }) return false
        return t.any { it.isLetterOrDigit() }
    }

    /** No characters a file's name can't hold, and not too long. */
    private fun clean(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().trim('.').take(80).trim()
}
