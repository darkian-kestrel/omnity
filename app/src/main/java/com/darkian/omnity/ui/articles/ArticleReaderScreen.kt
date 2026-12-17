package com.darkian.omnity.ui.articles

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.darkian.omnity.data.articles.ArticleBlock
import com.darkian.omnity.data.articles.ArticleCache
import com.darkian.omnity.data.articles.ArticleContent
import com.darkian.omnity.data.articles.ArticleRun
import com.darkian.omnity.data.articles.ArticleStore
import com.darkian.omnity.i18n.Tr
import com.darkian.omnity.ui.components.MessageState
import com.darkian.omnity.ui.components.PageHeader
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Icon
import com.darkian.omnity.ui.theme.Text
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

/** Reads one article, using the same page chrome and type as the rest of Omnity. */
@Composable
fun ArticleReaderScreen(
    id: String,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onOpenInBrowser: ((String) -> Unit)? = null,
    onOpenArticle: ((String) -> Unit)? = null,
) {
    val articles by ArticleStore.articles.collectAsState()
    val article = remember(articles, id) { articles.firstOrNull { it.id == id } }
    var body by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val readerScope = androidx.compose.runtime.rememberCoroutineScope()
    // Links open in Omnity's own browser when the shell gives one, else the system browser.
    val openExternal: (String) -> Unit = onOpenInBrowser ?: uriHandler::openUri
    // A link to an article already kept here opens in the reader; any other web link
    // uses the browser above, and mailto:/tel: go to the handlers that own them.
    val openLink: (String) -> Unit = { link ->
        when {
            link.startsWith("http://") || link.startsWith("https://") -> {
                val internal = ArticleStore.articleByUrl(link)
                if (internal != null && internal.id != id && onOpenArticle != null) onOpenArticle(internal.id)
                else openExternal(link)
            }
            else -> runCatching { uriHandler.openUri(link) }
        }
    }

    LaunchedEffect(id) {
        val current = article ?: return@LaunchedEffect
        ArticleStore.setRead(id, true)
        body = current.contentHtml
        // A feed that sent no picture: borrow the body's first one as the thumbnail.
        if (current.imageUrl.isNullOrBlank()) {
            ArticleContent.firstImage(current.contentHtml, current.url)
                ?.let { ArticleStore.setImageUrl(id, it) }
        }
        // Feeder's reading mode: try the full page when the feed carries only a teaser.
        if ((current.contentHtml?.length ?: 0) < 400 && current.url != null) {
            loading = true
            val full = ArticleContent.ensureContent(current)
            if (full != null) body = full
            loading = false
        }
        // Keep this article (and its pictures) for offline reading. Opening renewed its
        // retention at once; the download itself runs beside reading, never blocking it,
        // and this article is shielded from eviction while it is on screen.
        ArticleCache.renew(id)
        launch { ArticleCache.cacheArticle(ArticleStore.article(id) ?: current) }
    }

    if (article == null) {
        LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            item {
                PageHeader(Tr.t("Article"), onBack = onBack)
                MessageState(
                    ImageVector.vectorResource(AppIcons.Article),
                    Tr.t("Article not found"),
                    message = Tr.t("It may have been removed from its feed."),
                )
            }
        }
        return
    }

    val blocks = remember(body, article.url) { ArticleContent.linearize(body, article.url) }
    val usingSummary = blocks.isEmpty() && article.summary.isNotBlank()

    LazyColumn(contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
        item(key = "header") {
            PageHeader(
                article.title,
                onBack = onBack,
                actions = {
                    IconButton(onClick = {
                        val on = !article.bookmarked
                        ArticleStore.setBookmarked(id, on)
                        // Bookmarking downloads the article for offline reading.
                        if (on) readerScope.launch { ArticleCache.cacheArticle(ArticleStore.article(id) ?: article) }
                    }) {
                        Icon(
                            ImageVector.vectorResource(if (article.bookmarked) AppIcons.BookmarkFilled else AppIcons.BookmarkOutline),
                            if (article.bookmarked) "Remove bookmark" else "Bookmark article",
                        )
                    }
                    IconButton(onClick = {
                        val link = article.url ?: return@IconButton
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, "$link\n\n${article.title}")
                            }.let { android.content.Intent.createChooser(it, Tr.t("Share article")) })
                        }
                    }) { Icon(ImageVector.vectorResource(AppIcons.Share), Tr.t("Share article")) }
                    if (article.url != null) {
                        IconButton(onClick = {
                            runCatching { openExternal(article.url!!) }
                        }) {
                            Icon(ImageVector.vectorResource(AppIcons.OpenInNew), Tr.t("Open in browser"))
                        }
                    }
                },
            )
        }
        item(key = "meta") {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                val source = ArticleStore.feed(article.feedId)?.title.orEmpty()
                val whenText = if (article.publishedMs > 0) {
                    runCatching { SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()).format(Date(article.publishedMs)) }.getOrNull().orEmpty()
                } else ""
                Text(
                    listOfNotNull(source.takeIf { it.isNotBlank() }, article.author?.takeIf { it.isNotBlank() }, whenText.takeIf { it.isNotBlank() }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!article.imageUrl.isNullOrBlank() && !usingSummary) {
                    Spacer(Modifier.height(12.dp))
                    val heroPx = with(LocalDensity.current) { 1200.dp.roundToPx() }
                    val cacheTick by ArticleCache.revision.collectAsState()
                    val heroFile = remember(cacheTick, article.imageUrl) { ArticleCache.imageFile(article.imageUrl) }
                    ArticleArtwork(
                        article.imageUrl,
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                        widthPx = heroPx,
                        fitAspectToImage = true,
                        localFile = heroFile,
                    )
                }
            }
        }
        if (loading) item(key = "loading") {
            Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(Tr.t("Fetching the full article…"), modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (usingSummary) item(key = "summary") {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                Text(article.summary, style = MaterialTheme.typography.bodyLarge)
                Text(
                    Tr.t("Showing the feed's summary. Open the article in a browser to read the rest."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
        items(blocks.size, key = { index -> "block:$index" }) { index ->
            ArticleBlockView(blocks[index], openLink)
        }
        item(key = "end") { Spacer(Modifier.height(32.dp)) }
    }
}

@Composable
private fun ArticleBlockView(block: ArticleBlock, openLink: (String) -> Unit) {
    val cacheTick by ArticleCache.revision.collectAsState()
    when (block) {
        is ArticleBlock.Heading -> Text(
            block.runs.styled(openLink),
            style = when (block.level) {
                1 -> MaterialTheme.typography.headlineMedium
                2 -> MaterialTheme.typography.headlineSmall
                else -> MaterialTheme.typography.titleLarge
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
        )
        is ArticleBlock.Paragraph -> Text(
            block.runs.styled(openLink),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        )
        is ArticleBlock.Quote -> Text(
            block.runs.styled(openLink),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp),
        )
        is ArticleBlock.Image -> Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            val bodyPx = with(LocalDensity.current) { 1200.dp.roundToPx() }
            val localFile = remember(cacheTick, block.url) { ArticleCache.imageFile(block.url) }
            ArticleArtwork(
                block.url,
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                contentScale = androidx.compose.ui.layout.ContentScale.FillWidth,
                contentDescription = block.caption.ifBlank { null },
                widthPx = bodyPx,
                fitAspectToImage = true,
                localFile = localFile,
            )
            if (block.caption.isNotBlank()) Text(block.caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        is ArticleBlock.Items -> Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
            block.entries.forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(if (block.ordered) "•  " else "•  ", style = MaterialTheme.typography.bodyLarge)
                    Text(entry.styled(openLink), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun List<ArticleRun>.styled(openLink: (String) -> Unit): AnnotatedString {
    // A genuine link must look like one before it is tapped: accent colour and an
    // underline, with a wash while pressed. Applied through the click annotation
    // so the run's own bold/italic/code styling still merges over it.
    val linkColor = MaterialTheme.colorScheme.primary
    val linkStyles = androidx.compose.ui.text.TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline),
        pressedStyle = SpanStyle(
            color = linkColor,
            textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline,
            background = linkColor.copy(alpha = 0.15f),
        ),
    )
    return buildAnnotatedString {
        forEach { run ->
            withStyle(
                SpanStyle(
                    fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal,
                    fontFamily = if (run.code) FontFamily.Monospace else null,
                ),
            ) {
                val link = run.link
                if (link != null) withLink(LinkAnnotation.Clickable(link, linkStyles) { openLink(link) }) { append(run.text) }
                else append(run.text)
            }
        }
    }
}
