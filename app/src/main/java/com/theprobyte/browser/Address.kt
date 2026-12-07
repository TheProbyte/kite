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

    /** Two letters for a site's tile when it has no icon: "github.com" → "Gi", "news.ycombinator.com" → "Yc". */
    fun initials(url: String?): String {
        val s = site(host(url)).substringBefore('.')
        if (s.isEmpty()) return "?"
        return s.take(1).uppercase() + s.drop(1).take(1)
    }
}
