package com.darkian.omnity.data.articles

import java.util.Base64
import kotlinx.serialization.Serializable

/** Stable, URL-safe ids, in the same style as the podcast feed ids. */
object ArticleIds {
    fun feed(url: String): String = "artf:" + encode(url)
    fun article(feedId: String, guid: String): String = "arta:" + encode("$feedId\u0000$guid")

    private fun encode(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))
}

/** A source the reader subscribed to. [lastError] is shown on the sources shelf when a refresh fails. */
@Serializable
data class ArticleFeed(
    val id: String,
    val url: String,
    val title: String,
    val imageUrl: String? = null,
    val lastSyncMs: Long = 0L,
    val lastError: String? = null,
)

/** One article kept from a feed. The body is kept as HTML so the reader can render its formatting. */
@Serializable
data class Article(
    val id: String,
    val feedId: String,
    val guid: String,
    val title: String,
    val summary: String = "",
    val contentHtml: String? = null,
    val author: String? = null,
    val url: String? = null,
    val publishedMs: Long = 0L,
    val imageUrl: String? = null,
    val bookmarked: Boolean = false,
    val read: Boolean = false,
    val updatedMs: Long = 0L,
)

/** A styled piece of text. Kept free of Compose so it can live in :core. */
data class ArticleRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val link: String? = null,
    val code: Boolean = false,
)

/** The pieces an article body is rendered from, in document order. */
sealed interface ArticleBlock {
    data class Heading(val level: Int, val runs: List<ArticleRun>) : ArticleBlock
    data class Paragraph(val runs: List<ArticleRun>) : ArticleBlock
    data class Quote(val runs: List<ArticleRun>) : ArticleBlock
    data class Image(val url: String, val caption: String) : ArticleBlock
    data class Items(val ordered: Boolean, val entries: List<List<ArticleRun>>) : ArticleBlock
}
