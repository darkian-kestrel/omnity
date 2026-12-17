package com.darkian.omnity.data.articles

import android.util.Xml
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.serialization.SerialName
import org.jsoup.Jsoup
import org.xmlpull.v1.XmlPullParser

/** A feed and its entries before they are mapped to the persisted models. */
internal data class RawFeed(
    val title: String,
    val description: String,
    val imageUrl: String?,
    val link: String?,
    val articles: List<RawArticle>,
)

internal data class RawArticle(
    val guid: String,
    val title: String,
    val link: String?,
    val description: String,
    val contentHtml: String?,
    val author: String?,
    val publishedMs: Long,
    val imageUrl: String?,
    val categories: List<String>,
)

/**
 * RSS 2.0, Atom 1.0 and JSON Feed readers. Parsing is a pure string operation so it can be
 * tested without a network; fetching deliberately lives in [ArticleSync]. The entry names and
 * fallbacks follow Feeder's FeedParser/GoFeed mapping, adapted to XmlPullParser and
 * kotlinx.serialization (no gomobile library, no second JSON stack).
 */
object RssParser {
    private const val MAX_TEXT = 512_000

    private class MutableArticle {
        var guid: String = ""
        var title: String = ""
        var link: String? = null
        var description: String? = null
        var content: String? = null
        var author: String? = null
        var published: String? = null
        var image: String? = null
        val categories = mutableListOf<String>()
    }

    /** Reads a feed document. Returns null when the document is not an RSS or Atom feed. */
    internal fun parse(xml: String, feedUrl: String): RawFeed? {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var sawFeed = false
        var inChannelImage = false
        var inArticle = false
        var feedTitle = ""
        var feedDescription = ""
        var feedImage: String? = null
        var feedLink: String? = null
        var article = MutableArticle()
        val articles = mutableListOf<RawArticle>()

        runCatching {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val name = parser.name
                    val tag = local(name)
                    when {
                        tag == "rss" || name == "rdf:RDF" || tag == "feed" -> sawFeed = true
                        tag == "item" || tag == "entry" -> {
                            inArticle = true
                            article = MutableArticle()
                        }
                        inArticle -> readArticleTag(parser, tag, article)
                        else -> when (tag) {
                            "image" -> {
                                inChannelImage = true
                                parser.getAttributeValue(null, "href")?.takeIf { it.startsWith("http") }?.let { feedImage = it }
                            }
                            "url" -> if (inChannelImage && feedImage == null) feedImage = text(parser).takeIf { it.startsWith("http") }
                            "title" -> if (feedTitle.isBlank()) feedTitle = text(parser)
                            "description", "subtitle" -> if (feedDescription.isBlank()) feedDescription = plain(text(parser))
                            "link" -> if (feedLink == null) feedLink = linkHref(parser) ?: text(parser).ifBlank { null }
                            "icon", "logo" -> if (feedImage == null) feedImage = text(parser).takeIf { it.startsWith("http") }
                        }
                    }
                } else if (event == XmlPullParser.END_TAG) {
                    when (local(parser.name)) {
                        "item", "entry" -> {
                            if (inArticle && (article.guid.isNotBlank() || article.title.isNotBlank() ||
                                    article.link != null || article.description != null || article.content != null)
                            ) {
                                articles.add(article.toRaw(feedUrl))
                            }
                            inArticle = false
                        }
                        "image" -> inChannelImage = false
                    }
                }
                event = parser.next()
            }
        }

        if (!sawFeed || feedTitle.isBlank()) return null
        return RawFeed(
            title = feedTitle.trim(),
            description = feedDescription.trim(),
            imageUrl = feedImage,
            link = feedLink,
            articles = articles,
        )
    }

    private fun readArticleTag(parser: XmlPullParser, tag: String, article: MutableArticle) {
        when (tag) {
            "guid", "id" -> if (article.guid.isBlank()) article.guid = text(parser)
            "title" -> if (article.title.isBlank()) article.title = text(parser)
            "link" -> {
                val href = linkHref(parser)
                val rel = parser.getAttributeValue(null, "rel")
                val type = parser.getAttributeValue(null, "type").orEmpty()
                when {
                    href == null -> if (article.link == null) article.link = text(parser).ifBlank { null }
                    rel == "enclosure" && type.startsWith("image/") -> article.image = httpUrl(href)
                    rel == null || rel == "alternate" -> if (article.link == null) article.link = href
                }
            }
            "description", "summary" -> if (article.description == null) article.description = text(parser)
            // media:content carries its picture in a url attribute and collides by local
            // name with content:encoded below: an image one must not swallow the body.
            "content" -> {
                val mediaUrl = parser.getAttributeValue(null, "url")?.let(::httpUrl)
                val isImage = parser.getAttributeValue(null, "medium") == "image" ||
                    parser.getAttributeValue(null, "type").orEmpty().startsWith("image/")
                if (mediaUrl != null && isImage) {
                    if (article.image == null) article.image = mediaUrl
                } else if (article.content == null) article.content = text(parser)
            }
            "encoded" -> if (article.content == null) article.content = text(parser)
            "pubDate", "published" -> if (article.published == null) article.published = text(parser)
            "updated", "date" -> if (article.published == null) article.published = text(parser)
            "author", "creator" -> if (article.author == null) article.author = plain(text(parser)).ifBlank { null }
            "name" -> if (article.author == null) article.author = text(parser).ifBlank { null }
            "thumbnail" -> if (article.image == null) {
                article.image = parser.getAttributeValue(null, "url")?.let(::httpUrl) ?: text(parser).let(::httpUrl)
            }
            "enclosure" -> if (article.image == null && parser.getAttributeValue(null, "type").orEmpty().startsWith("image/")) {
                article.image = parser.getAttributeValue(null, "url")?.let(::httpUrl)
            }
            "image" -> if (article.image == null) {
                article.image = parser.getAttributeValue(null, "href")?.let(::httpUrl) ?: text(parser).let(::httpUrl)
            }
            "category" -> {
                val value = parser.getAttributeValue(null, "term") ?: text(parser)
                if (value.isNotBlank()) article.categories.add(value.trim())
            }
        }
    }

    private fun MutableArticle.toRaw(feedUrl: String): RawArticle {
        val html = content?.takeIf { it.isNotBlank() } ?: description
        val body = html?.take(MAX_TEXT)
        val guid = guid.ifBlank { link ?: "${title}|${published}|${body?.length}" }
        val base = link ?: feedUrl
        return RawArticle(
            guid = guid,
            title = title.ifBlank { "Untitled" }.trim(),
            link = link,
            description = plain(description) ,
            contentHtml = body,
            author = author?.take(200),
            publishedMs = dateOf(published) ?: 0L,
            imageUrl = image ?: findImage(body, base),
            categories = categories,
        )
    }

    private fun local(name: String): String = name.substringAfterLast(':')

    private fun linkHref(parser: XmlPullParser): String? =
        parser.getAttributeValue(null, "href")?.takeIf { it.startsWith("http") }

    /** Reads the text of the current element, including CDATA and simple nested markup. */
    private fun text(parser: XmlPullParser): String {
        val out = StringBuilder()
        var depth = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> if (out.length < MAX_TEXT) out.append(parser.text)
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> if (depth == 0) return out.toString().trim() else depth--
            }
        }
        return out.toString().trim()
    }

    private val DATE_FORMATS = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, d MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm Z",
        "dd MMM yyyy HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd HH:mm:ss",
    )

    internal fun dateOf(raw: String?): Long? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return DATE_FORMATS.firstNotNullOfOrNull { pattern ->
            runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { isLenient = true }.parse(value)?.time
            }.getOrNull()
        }
    }

    /** Jsoup handles the entities and stray markup that feed summaries are full of. */
    internal fun plain(html: String?): String {
        if (html.isNullOrBlank()) return ""
        return runCatching {
            Jsoup.parseBodyFragment(html).text().trim().take(MAX_TEXT)
        }.getOrDefault(html.take(MAX_TEXT))
    }

    /** An absolute http(s) address for [raw], protocol-relative ones on https; null otherwise. */
    internal fun httpUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        return when {
            value.startsWith("http://") || value.startsWith("https://") -> value
            value.startsWith("//") -> "https:$value"
            else -> null
        }
    }

    internal fun findImage(html: String?, baseUrl: String): String? {
        if (html.isNullOrBlank()) return null
        return runCatching {
            val doc = Jsoup.parseBodyFragment(html, baseUrl)
            // The first usable picture: lazy-loaded images keep theirs in data-src or
            // srcset, and 1x1 trackers are skipped rather than stored as the thumbnail.
            doc.select("img").firstNotNullOfOrNull { element ->
                if (element.attr("width") == "1" || element.attr("height") == "1") null
                else httpUrl(element.attr("abs:src")) ?: httpUrl(element.attr("abs:data-src"))
                    ?: srcsetUrl(element.attr("srcset"), baseUrl)
                    ?: httpUrl(element.attr("abs:src"))
            }
        }.getOrNull()
    }

    /** The first candidate of a srcset, resolved against [baseUrl]. */
    internal fun srcsetUrl(srcset: String?, baseUrl: String): String? {
        val first = srcset?.split(",")?.firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull().orEmpty()
        if (first.isEmpty()) return null
        httpUrl(first)?.let { return it }
        return runCatching { java.net.URI(baseUrl).resolve(first).toString() }
            .getOrNull()?.let(::httpUrl)
    }

    /** JSON Feed v1 (https://jsonfeed.org/version/1), mapped to the same intermediate model. */
    internal fun parseJsonFeed(json: String, feedUrl: String): RawFeed? {
        val feed = runCatching { kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString<JsonFeedDto>(json) }.getOrNull() ?: return null
        if (feed.items.isEmpty() && feed.title.isNullOrBlank()) return null
        val articles = feed.items.map { item ->
            val html = item.contentHtml ?: item.contentText
            val link = item.url?.takeIf { it.startsWith("http") }
            val base = link ?: feedUrl
            RawArticle(
                guid = item.id ?: link ?: "${item.title}|${item.datePublished}",
                title = item.title?.takeIf { it.isNotBlank() } ?: "Untitled",
                link = link,
                description = plain(item.summary ?: item.contentText),
                contentHtml = html?.take(MAX_TEXT),
                author = item.author?.name,
                publishedMs = dateOf(item.datePublished) ?: 0L,
                imageUrl = httpUrl(item.image) ?: findImage(html, base),
                categories = item.tags ?: emptyList(),
            )
        }
        return RawFeed(
            title = feed.title?.takeIf { it.isNotBlank() } ?: feedUrl,
            description = plain(feed.description),
            imageUrl = feed.icon?.takeIf { it.startsWith("http") },
            link = feed.homePageUrl ?: feed.feedUrl,
            articles = articles,
        )
    }

    @kotlinx.serialization.Serializable
    private data class JsonFeedDto(
        val title: String? = null,
        val description: String? = null,
        @SerialName("home_page_url") val homePageUrl: String? = null,
        @SerialName("feed_url") val feedUrl: String? = null,
        val icon: String? = null,
        val items: List<JsonItemDto> = emptyList(),
    )

    @kotlinx.serialization.Serializable
    private data class JsonItemDto(
        val id: String? = null,
        val url: String? = null,
        val title: String? = null,
        val summary: String? = null,
        @SerialName("content_html") val contentHtml: String? = null,
        @SerialName("content_text") val contentText: String? = null,
        @SerialName("date_published") val datePublished: String? = null,
        val author: JsonAuthorDto? = null,
        val image: String? = null,
        val tags: List<String>? = null,
    )

    @kotlinx.serialization.Serializable
    private data class JsonAuthorDto(val name: String? = null)
}
