package com.darkian.omnity.data.articles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleCatalogueTest {
    @Test fun catalogueEntriesAreCompleteAndUnique() {
        assertTrue(ArticleCatalogue.feeds.isNotEmpty())
        assertEquals(ArticleCatalogue.feeds.size, ArticleCatalogue.feeds.map { it.id }.distinct().size)
        assertEquals(ArticleCatalogue.feeds.size, ArticleCatalogue.feeds.map { it.feedUrl.lowercase() }.distinct().size)
        for (entry in ArticleCatalogue.feeds) {
            assertTrue(entry.name.isNotBlank())
            assertTrue(entry.feedUrl.startsWith("https://"))
            assertTrue(entry.category.isNotBlank())
            assertTrue(entry.description.isNotBlank())
        }
        assertEquals(ArticleCatalogue.feeds.map { it.category }.distinct(), ArticleCatalogue.categories)
    }
}
