package com.darkian.omnity.ui.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class BrowserUrlTest {
    @Test fun emptyIsTheSearchHome() {
        assertEquals("https://search.brave.com/", BrowserUrl.normalize(""))
        assertEquals("https://search.brave.com/", BrowserUrl.normalize("   "))
    }

    @Test fun addressesWithASchemeStayWhole() {
        assertEquals("https://example.com/a?b=1", BrowserUrl.normalize("https://example.com/a?b=1"))
        assertEquals("http://example.com", BrowserUrl.normalize("  http://example.com  "))
    }

    @Test fun bareHostsGainHttps() {
        assertEquals("https://example.com", BrowserUrl.normalize("example.com"))
        assertEquals("https://example.com/path?q=1", BrowserUrl.normalize("example.com/path?q=1"))
        assertEquals("https://localhost:5173/app", BrowserUrl.normalize("localhost:5173/app"))
    }

    @Test fun anythingElseIsABraveSearch() {
        assertEquals("https://search.brave.com/search?q=hello+world", BrowserUrl.normalize("hello world"))
        assertEquals("https://search.brave.com/search?q=podcasts", BrowserUrl.normalize("podcasts"))
    }

    @Test fun displayDropsTheScheme() {
        assertEquals("example.com/a/", BrowserUrl.display("https://example.com/a/"))
        assertEquals("example.com", BrowserUrl.display("http://example.com"))
    }
}
