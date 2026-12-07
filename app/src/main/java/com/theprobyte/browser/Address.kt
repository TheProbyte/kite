package com.theprobyte.browser

import java.net.URI
import java.net.URLEncoder

/** A search engine: what it's called and where a search goes. */
class Engine(val name: String, private val searchUrl: String, val host: String) {
    fun search(words: String): String = searchUrl + URLEncoder.encode(words.trim(), "UTF-8")
}

/** The search engines Kite knows (Settings › Search). Bing first, as Edge has it. */
object Engines {
    val ALL = listOf(
        Engine("Bing", "https://www.bing.com/search?q=", "bing.com"),
        Engine("Google", "https://www.google.com/search?q=", "google.com"),
        Engine("DuckDuckGo", "https://duckduckgo.com/?q=", "duckduckgo.com"),
        Engine("Brave", "https://search.brave.com/search?q=", "search.brave.com"),
        Engine("Ecosia", "https://www.ecosia.org/search?q=", "ecosia.org"),
        Engine("Startpage", "https://www.startpage.com/do/search?q=", "startpage.com"),
    )

    fun at(i: Int): Engine = ALL[i.coerceIn(0, ALL.size - 1)]
}

/**
 * What's typed into the address pill, and addresses as Kite shows them. Plain JVM (no Android), tested in
 * `AddressTest`: a typed address goes to that site (https unless it says otherwise), anything else is searched.
 */
object Address {
    private val SCHEMES = setOf("http", "https", "about", "data", "file", "view-source")
    private val IP = Regex("^\\d{1,3}(\\.\\d{1,3}){3}(:\\d+)?(/.*)?$")
    // A host name: labels of letters, digits and hyphens; the last one (the top level) letters only, 2 or more.
    private val HOST = Regex("^([a-z0-9]([a-z0-9-]*[a-z0-9])?\\.)+[a-z]{2,}(:\\d+)?([/?#].*)?$", RegexOption.IGNORE_CASE)

    /** Where typed words go: the address they name, or [engine]'s search for them. Null for nothing typed. */
    fun resolve(typed: String, engine: Engine): String? {
        val t = typed.trim()
        if (t.isEmpty()) return null
        if (t.contains(' ')) return engine.search(t)
        val scheme = t.substringBefore(':', "").lowercase()
        if (scheme in SCHEMES && t.length > scheme.length + 1) return t
        if (t.equals("localhost", true) || t.startsWith("localhost:", true) || t.startsWith("localhost/", true)) return "http://$t"
        if (IP.matches(t)) return "http://$t"
        if (HOST.matches(t)) return "https://$t"
        return engine.search(t)
    }

    /** The host of [url], lower case, without "www."; "" if it has none. */
    fun host(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        val h = try { URI(url).host } catch (e: Exception) { null } ?: return ""
        return h.lowercase().removePrefix("www.")
    }

    /** Whether [url] is a secure page (https). */
    fun secure(url: String?): Boolean = url?.startsWith("https://", ignoreCase = true) == true

    /**
     * The address pill's words: the site's host for a page, or what was searched for a search results page
     * ("cats" for Bing's search for cats).
     */
    fun shown(url: String?): String {
        if (url.isNullOrEmpty()) return ""
        searchedFor(url)?.let { return it }
        val h = host(url)
        return h.ifEmpty { url }
    }

    /** The words of a search, if [url] is one of the engines' result pages. */
    fun searchedFor(url: String): String? {
        val u = try { URI(url) } catch (e: Exception) { return null }
        val h = (u.host ?: return null).lowercase().removePrefix("www.")
        val known = Engines.ALL.any { h == it.host || h.endsWith("." + it.host) } || h == "google.co.uk"
        if (!known) return null
        val path = u.rawPath ?: ""
        if (!(path.startsWith("/search") || path == "/" || path.startsWith("/do/search"))) return null
        val q = (u.rawQuery ?: return null).split('&').firstOrNull { it.startsWith("q=") || it.startsWith("query=") } ?: return null
        val words = try { java.net.URLDecoder.decode(q.substringAfter('='), "UTF-8") } catch (e: Exception) { return null }
        return words.trim().ifEmpty { null }
    }

    /**
     * The site a host belongs to, near enough for telling first parties from third (no public suffix list):
     * the last two labels, or three under a short second-level one ("bbc.co.uk", "abc.net.au").
     */
    fun site(host: String): String {
        val parts = host.lowercase().removePrefix("www.").split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return parts.joinToString(".")
        val second = parts[parts.size - 2]
        val short = second.length <= 3 && second in setOf("co", "com", "net", "org", "gov", "edu", "ac", "or", "ne", "go")
        return parts.takeLast(if (short) 3 else 2).joinToString(".")
    }

    /**
     * The computer's version of a phone-only address: "m.example.com" or "mobile.example.com" to "www.example.com",
     * "en.m.wikipedia.org" to "en.wikipedia.org". Anything else comes back as it was.
     */
    fun desktopUrl(url: String): String {
        val u = try { URI(url) } catch (e: Exception) { return url }
        val h = u.host ?: return url
        val low = h.lowercase()
        val to = when {
            low.startsWith("m.") && low.count { it == '.' } >= 2 -> "www." + h.substring(2)
            low.startsWith("mobile.") && low.count { it == '.' } >= 2 -> "www." + h.substring(7)
            low.contains(".m.") -> h.replaceFirst(Regex("\\.m\\.", RegexOption.IGNORE_CASE), ".")
            else -> return url
        }
        val at = url.indexOf(h)
        return if (at < 0) url else url.substring(0, at) + to + url.substring(at + h.length)
    }

    /** A page's name for its tab and history: its title, else its host, else the address. */
    fun name(title: String?, url: String?): String {
        val t = title?.trim().orEmpty()
        if (t.isNotEmpty() && t != url && !t.startsWith("http://") && !t.startsWith("https://")) return t
        return host(url).ifEmpty { url.orEmpty() }
    }

    private val SEPARATORS = Regex("\\s+[·|•–—-]\\s+|:\\s+")
    private val BORING = setOf("home", "homepage", "home page", "welcome", "official site", "official website", "index", "untitled", "start")
    private val SMALL_WORDS = setOf("the", "a", "an", "of", "and")

    /** A title cut at its separators ("Cedar Ridge loop · Trailbook" → "Cedar Ridge loop", "Trailbook"). */
    fun titleParts(title: String?): List<String> = title.orEmpty().split(SEPARATORS).map { it.trim() }.filter { it.isNotEmpty() }

    private fun squash(s: String) = s.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    /** The part of a title that names its site ("Sermons · North Point Community Church" on northpoint.org), or null. */
    fun siteName(title: String?, url: String?): String? {
        val label = squash(site(host(url)).substringBefore('.'))
        if (label.isEmpty()) return null
        return titleParts(title).firstOrNull { p ->
            val q = squash(p)
            q.isNotEmpty() && (q == label || q.startsWith(label) || (q.length >= 4 && label.startsWith(q)))
        }
    }

    /** The site's own name, as well as it can be told: from the title, else its address ("trailbook.example" → "Trailbook"). */
    fun siteTitle(title: String?, url: String?): String {
        siteName(title, url)?.let { return it }
        val s = site(host(url)).substringBefore('.')
        return if (s.isEmpty()) host(url).ifEmpty { url.orEmpty() } else s.replaceFirstChar { it.uppercase() }
    }

    /**
     * A tab's name, short and clear: what was searched, or its title without the site's name, a home page's
     * boilerplate or a long tail ("Slow sourdough, start to finish · Kettle & Crumb" → "Slow sourdough"); a site's
     * front page is the site's name.
     */
    fun shortName(title: String?, url: String?): String {
        if (url != null) searchedFor(url)?.let { q -> return cap(q, 6) }
        val site = siteName(title, url)
        val parts = titleParts(title).filter { it != site && !it.startsWith("http") }
        val first = parts.firstOrNull { it.lowercase() !in BORING } ?: return siteTitle(title, url)
        // A long title's first clause, when it says enough on its own.
        val clause = first.substringBefore(", ").trim()
        val pick = if (clause != first && clause.split(' ').size >= 2 && first.split(' ').size > 4) clause else first
        return cap(pick, 6)
    }

    private fun cap(s: String, words: Int): String {
        val w = s.trim().split(Regex("\\s+"))
        return if (w.size <= words) s.trim() else w.take(words).joinToString(" ").trimEnd(',', ';', ':', '-', '–', '—')
    }

    /**
     * A site's monogram when it has no icon: the first letters of its name's first two words when its title names it
     * in words ("North Point Community Church" → "NP", "Kettle & Crumb" → "KC"), else its first letter alone ("Y").
     */
    fun initials(url: String?, title: String? = null): String {
        val words = siteName(title, url)?.split(' ', '-', '&', '.')?.filter { it.isNotEmpty() && it.first().isLetterOrDigit() && it.lowercase() !in SMALL_WORDS }
        if (words != null && words.size >= 2) return "${words[0].first().uppercaseChar()}${words[1].first().uppercaseChar()}"
        val s = site(host(url)).substringBefore('.')
        if (s.isEmpty()) return "?"
        return s.take(1).uppercase()
    }
}
