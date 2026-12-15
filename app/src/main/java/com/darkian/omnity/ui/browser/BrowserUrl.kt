package com.darkian.omnity.ui.browser

import java.net.URLEncoder

/**
 * Turning what is typed in the address bar into a page to load: a web address
 * stays one (with https added when it has no scheme), and anything else is a
 * search on Brave Search, which needs no account or API key.
 */
object BrowserUrl {
    const val SEARCH_HOME = "https://search.brave.com/"
    private const val SEARCH = "https://search.brave.com/search?q="

    fun normalize(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return SEARCH_HOME
        if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) return text
        val host = text.substringBefore('/').substringBefore('?').substringBefore('#')
        val looksLikeHost = !text.contains(' ') && (host.contains('.') || host.startsWith("localhost"))
        if (looksLikeHost) return "https://$text"
        return SEARCH + URLEncoder.encode(text, "UTF-8")
    }

    /** What the address bar shows for a loaded page: the address without its scheme. */
    fun display(url: String): String = url.removePrefix("https://").removePrefix("http://")
}
