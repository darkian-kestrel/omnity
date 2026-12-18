package com.darkian.omnity.data.articles

import com.darkian.omnity.data.DebugLog
import com.darkian.omnity.data.Http
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Turns a feed body into pieces the reader can compose natively, and fetches the full article
 * when a feed only carries a short summary. The extraction is a Jsoup implementation of the same
 * idea as Feeder's readability-based FullTextParser, without adding a second parsing library.
 */
object ArticleContent {
    private const val TAG = "Articles"
    private const val MAX_PAGE_BYTES = 3L * 1024 * 1024
    private const val MIN_FULL_TEXT = 400
    private const val MAX_BLOCKS = 500
    private const val MAX_HTML = 240_000

    private val CANDIDATES = listOf(
        "article", "[itemprop=articleBody]", ".entry-content", ".post-content",
        ".article-body", ".article-content", "#article-body", "main", ".story", ".content",
    )
    private val REMOVE = "script, style, noscript, nav, header, footer, aside, form, iframe, button, .comments, .related, .share, .advertisement"
    private val HEADINGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    /**
     * If the feed body is only a teaser, fetches the article page and extracts its main text.
     * Returns the HTML to show, or null when there is nothing better than the feed body.
     */
    suspend fun ensureContent(article: Article): String? {
        val current = article.contentHtml
        val address = article.url?.takeIf { it.startsWith("http") }
        if (article.imageUrl.isNullOrBlank()) {
            firstImage(current, address.orEmpty())?.let { ArticleStore.setImageUrl(article.id, it) }
        }
        val hasText = current != null && plainLength(current) >= MIN_FULL_TEXT
        val hasImage = !article.imageUrl.isNullOrBlank() || firstImage(current, address.orEmpty()) != null
        if (hasText && hasImage) return null
        if (address == null) return null
        return runCatching {
            withContext(Dispatchers.IO) {
                val request = Request.Builder().url(address).header("User-Agent", "Omnity/1.0 (Android; RSS reader)").build()
                Http.client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("The article answered ${response.code}")
                    val source = response.body?.source() ?: throw IOException("The article was empty")
                    source.request(MAX_PAGE_BYTES + 1)
                    if (source.buffer.size > MAX_PAGE_BYTES) throw IOException("The article is too large")
                    val document = Jsoup.parse(source.inputStream(), null, address)
                    if (article.imageUrl.isNullOrBlank()) {
                        RssParser.findImage(document.html(), address)?.let { ArticleStore.setImageUrl(article.id, it) }
                    }
                    val html = extract(document)
                    if (plainLength(html) > plainLength(current.orEmpty())) {
                        ArticleStore.setContent(article.id, html)
                        html
                    } else null
                }
            }
        }.onFailure { error ->
            DebugLog.w(TAG, "Couldn't fetch the full article at $address: ${error.message}")
        }.getOrNull()
    }

    /** Picks the container with the most article text, then strips the page's chrome. */
    internal fun extract(document: org.jsoup.nodes.Document): String {
        document.select(REMOVE).remove()
        val base = document.baseUri()
        val best = CANDIDATES.asSequence()
            .mapNotNull { document.select(it).firstOrNull() }
            .maxByOrNull { it.text().length }
            ?.takeIf { it.text().length >= 200 }
            ?: document.body()
        best.select("a[href]").forEach { it.attr("href", it.attr("abs:href")) }
        best.select("img[src]").forEach { it.attr("src", it.attr("abs:src")) }
        best.select("img[data-src]").forEach { if (!it.hasAttr("src")) it.attr("src", it.attr("abs:data-src")) }
        best.select("[srcset]").removeAttr("srcset")
        return best.outerHtml().take(MAX_HTML)
    }

    private fun plainLength(html: String): Int = runCatching {
        Jsoup.parseBodyFragment(html).text().length
    }.getOrDefault(html.length)

    /** Composes the reader's blocks from HTML. Relative addresses are resolved against [baseUrl]. */
    fun linearize(html: String?, baseUrl: String? = null): List<ArticleBlock> {
        if (html.isNullOrBlank()) return emptyList()
        val body = runCatching { Jsoup.parseBodyFragment(html, baseUrl.orEmpty()).body() }.getOrNull() ?: return emptyList()
        val blocks = mutableListOf<ArticleBlock>()
        body.children().forEach { walk(it, blocks, 0) }
        return blocks
    }

    private fun walk(element: Element, blocks: MutableList<ArticleBlock>, depth: Int) {
        if (blocks.size >= MAX_BLOCKS || depth > 12) return
        val tag = element.tagName()
        if (tag == "script" || tag == "style" || tag == "noscript" || tag == "svg" || tag == "iframe") return
        when {
            tag in HEADINGS -> blocks.add(ArticleBlock.Heading(tag[1] - '0', runsOf(element)))
            tag == "p" -> addParagraph(runsOf(element), blocks)
            tag == "blockquote" -> {
                val runs = runsOf(element)
                if (runs.isNotEmpty()) blocks.add(ArticleBlock.Quote(runs))
            }
            tag == "ul" || tag == "ol" -> {
                val entries = element.children().filter { it.tagName() == "li" }.map(::runsOf).filter { it.isNotEmpty() }
                if (entries.isNotEmpty()) blocks.add(ArticleBlock.Items(tag == "ol", entries))
            }
            tag == "img" -> {
                val url = imgUrl(element)
                if (url != null) blocks.add(ArticleBlock.Image(url, element.attr("alt").take(160)))
            }
            tag == "figure" -> {
                val image = element.select("img").firstOrNull()
                val url = image?.let(::imgUrl)
                if (url != null) blocks.add(ArticleBlock.Image(url, element.select("figcaption").firstOrNull()?.text().orEmpty().take(160)))
            }
            tag == "pre" -> blocks.add(ArticleBlock.Paragraph(listOf(ArticleRun(element.text(), code = true))))
            tag == "div" || tag == "section" || tag == "article" || tag == "main" -> {
                if (element.children().any { isBlock(it.tagName()) }) element.children().forEach { walk(it, blocks, depth + 1) }
                else addParagraph(runsOf(element), blocks)
            }
            else -> addParagraph(runsOf(element), blocks)
        }
    }

    /** An image's address as written: src, then lazy data-src, then the first srcset entry. */
    internal fun imgUrl(element: Element): String? =
        RssParser.httpUrl(element.attr("abs:src")) ?: RssParser.httpUrl(element.attr("abs:data-src"))
            ?: RssParser.srcsetUrl(element.attr("srcset"), element.baseUri())

    /** The first picture in [html], for healing a thumbnail the feed never supplied. */
    fun firstImage(html: String?, baseUrl: String? = null): String? = RssParser.findImage(html, baseUrl.orEmpty())

    private fun isBlock(tag: String): Boolean =
        tag == "p" || tag == "div" || tag == "section" || tag == "article" || tag == "main" ||
            tag == "blockquote" || tag == "ul" || tag == "ol" || tag == "img" || tag == "pre" ||
            tag == "figure" || tag in HEADINGS

    private fun addParagraph(runs: List<ArticleRun>, blocks: MutableList<ArticleBlock>) {
        if (runs.isNotEmpty() && runs.any { it.text.isNotBlank() }) blocks.add(ArticleBlock.Paragraph(runs))
    }

    private fun runsOf(element: Element): List<ArticleRun> {
        val runs = mutableListOf<ArticleRun>()
        collect(element, false, false, null, false, runs)
        return runs.fold(mutableListOf<ArticleRun>()) { out, run ->
            val last = out.lastOrNull()
            if (last != null && last.bold == run.bold && last.italic == run.italic && last.link == run.link && last.code == run.code) {
                out[out.lastIndex] = last.copy(text = last.text + run.text)
            } else out.add(run)
            out
        }
    }

    private fun collect(node: Node, bold: Boolean, italic: Boolean, link: String?, code: Boolean, out: MutableList<ArticleRun>) {
        when (node) {
            is TextNode -> {
                val text = node.text().replace(Regex("\\s+"), " ")
                if (text.isNotBlank()) out.add(ArticleRun(text, bold, italic, link, code))
            }
            is Element -> {
                val tag = node.tagName()
                if (tag == "script" || tag == "style" || tag == "noscript" || tag == "svg" || tag == "img") return
                if (tag == "br") {
                    out.add(ArticleRun("\n"))
                    return
                }
                val b = bold || tag == "b" || tag == "strong"
                val i = italic || tag == "i" || tag == "em"
                val c = code || tag == "code" || tag == "kbd" || tag == "samp"
                // Genuine links only: web addresses resolved against the page, plus the
                // mailto:/tel: schemes a reader can hand to the dialer/mail app. Bare
                // fragments (#section) have nowhere to go in the native reader.
                val href = if (tag == "a") {
                    val raw = node.attr("href")
                    when {
                        raw.startsWith("mailto:") || raw.startsWith("tel:") -> raw
                        else -> node.attr("abs:href").takeIf { it.startsWith("http") }
                    }
                } else null
                val l = link ?: href
                node.childNodes().forEach { collect(it, b, i, l, c, out) }
            }
        }
    }
}
