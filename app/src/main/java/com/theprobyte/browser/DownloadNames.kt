package com.theprobyte.browser

/**
 * What a download is called and what kind of file it is. Android's own guess (`URLUtil.guessFileName`) swaps a file's
 * ending for `.bin` whenever the site sends it as plain bytes (`application/octet-stream`, as GitHub does for an app's
 * APK), and then nothing opens it. Here the site's own name for it wins, its ending is kept, and a type that says
 * nothing gives way to the one its ending says. Plain JVM, tested in `DownloadNamesTest`.
 */
object DownloadNames {
    /** Types that only say "some bytes": the file's own ending knows better. */
    private val PLAIN = setOf("", "application/octet-stream", "binary/octet-stream", "application/force-download",
        "application/x-download", "application/download", "application/unknown", "application/binary",
        "application/x-unknown", "application/x-msdownload-unknown")

    /** Endings that belong to the page that sent the file, not the file (a PDF from `report.php`). */
    private val SCRIPT = setOf("php", "asp", "aspx", "jsp", "cgi", "pl", "py", "do", "action", "html", "htm")

    fun plain(type: String?) = type == null || type.substringBefore(';').trim().lowercase() in PLAIN

    /**
     * The name and the type for a download from [url], with the site's [disposition] header and [mime] type;
     * [typeOf] gives the type an ending means, [endingOf] the ending a type has (Android's MimeTypeMap).
     */
    fun of(url: String, disposition: String?, mime: String?, typeOf: (String) -> String?, endingOf: (String) -> String?): Pair<String, String> {
        val type = mime?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val raw = disposition?.let { fromDisposition(it) } ?: asked(url)?.let { fromDisposition(it) } ?: lastPart(url)
        var name = clean(raw ?: "").ifEmpty { "download" }
        val ext = ending(name)
        if (ext == null) {
            // No ending: the one its type has, when it says something.
            if (!plain(type)) endingOf(type)?.let { name = "$name.$it" }
        } else if (!plain(type) && ext in SCRIPT && typeOf(ext) != type) {
            endingOf(type)?.let { name = name.dropLast(ext.length) + it }
        }
        val kept = ending(name)
        val fromEnding = kept?.let { typeOf(it) }
        // The ending's own type when the site's says nothing, or the file is an app (a zip by its bytes, an app by name).
        val finalType = when {
            fromEnding != null && (plain(type) || kept == "apk") -> fromEnding
            !plain(type) -> type
            else -> fromEnding ?: "application/octet-stream"
        }
        return name to finalType
    }

    /** A file's ending (letters and digits, 1 to 8 of them), lowercase; null if it has none. */
    private fun ending(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return null
        val e = name.substring(dot + 1)
        return if (e.length <= 8 && e.all { it.isLetterOrDigit() }) e.lowercase() else null
    }

    /** The name in a Content-Disposition header: `filename*` (with its character set) first, else `filename`. */
    fun fromDisposition(d: String): String? {
        Regex("filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(d)?.let { m ->
            val charset = m.groupValues[1].ifBlank { "UTF-8" }
            val v = try { java.net.URLDecoder.decode(m.groupValues[2].trim().trim('"').replace("+", "%2B"), charset) } catch (_: Exception) { null }
            if (!v.isNullOrBlank()) return v
        }
        Regex("filename\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", RegexOption.IGNORE_CASE).find(d)?.let {
            val v = it.groupValues[1].replace(Regex("\\\\(.)"), "$1")
            if (v.isNotBlank()) return v
        }
        Regex("filename\\s*=\\s*([^;\\s]+)", RegexOption.IGNORE_CASE).find(d)?.let {
            val v = it.groupValues[1]
            if (v.isNotBlank()) return v
        }
        return null
    }

    /** The header a stored file's address asks its server to send (`response-content-disposition`, GitHub's downloads). */
    private fun asked(url: String): String? = try {
        java.net.URI(url.substringBefore('#').replace(" ", "%20").replace("|", "%7C")).rawQuery?.split('&')
            ?.firstOrNull { it.startsWith("response-content-disposition=", ignoreCase = true) }
            ?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") }
    } catch (_: Exception) { null }

    /** The last part of an address's path, decoded, without its query. */
    private fun lastPart(url: String): String? = try {
        val path = java.net.URI(url.substringBefore('#').replace(" ", "%20").replace("|", "%7C")).rawPath ?: ""
        val last = path.trimEnd('/').substringAfterLast('/')
        java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8").takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    /** No characters a file's name can't hold, no folders, not too long (its ending kept). */
    private fun clean(s: String): String {
        val n = s.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").replace(Regex("\\s+"), " ").trim().trim('.').trim()
        if (n.length <= 120) return n
        val e = ending(n)?.let { ".$it" } ?: ""
        return n.take(120 - e.length).trim() + e
    }
}
