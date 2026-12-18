package com.darkian.omnity.ui.articles

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkian.omnity.data.articles.Article
import com.darkian.omnity.data.articles.ArticleCache
import com.darkian.omnity.data.articles.ArticleContent
import com.darkian.omnity.data.articles.ArticleCatalogue
import com.darkian.omnity.data.articles.ArticleStore
import com.darkian.omnity.data.articles.CatalogueFeed
import com.darkian.omnity.data.articles.ArticleSync
import com.darkian.omnity.i18n.Tr
import com.darkian.omnity.ui.components.MessageState
import com.darkian.omnity.ui.components.glass
import com.darkian.omnity.ui.library.FaceSwitch
import com.darkian.omnity.ui.library.FaceTab
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Icon
import com.darkian.omnity.ui.theme.Text
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class Shelf { ALL, UNREAD, SAVED }

private val ARTICLE_COVER_RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 8_000L)

/** The native articles tab: subscriptions, a chronological list, and the reader's own bookmarks. */
@Composable
fun ArticlesScreen(contentPadding: PaddingValues, onOpenArticle: (String) -> Unit, onOpenSettings: () -> Unit) {
    val feeds by ArticleStore.feeds.collectAsState()
    val articles by ArticleStore.articles.collectAsState()
    var shelfName by rememberSaveable { mutableStateOf(Shelf.ALL.name) }
    val shelf = Shelf.valueOf(shelfName)
    var showSources by rememberSaveable { mutableStateOf(false) }
    var address by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var addingUrl by remember { mutableStateOf<String?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    var filterOpen by remember { mutableStateOf(false) }
    var selectedCategories by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var problem by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val feedCategories = remember(feeds) {
        val known = ArticleCatalogue.feeds.associate { it.feedUrl.lowercase() to it.category }
        feeds.associate { it.id to (known[it.url.lowercase()] ?: Tr.t("Other")) }
    }
    val visible = remember(articles, shelf, selectedCategories, feedCategories) {
        val shelfArticles = when (shelf) {
            Shelf.ALL -> articles
            Shelf.UNREAD -> articles.filter { !it.read }
            Shelf.SAVED -> articles.filter { it.bookmarked }
        }
        shelfArticles.filter { selectedCategories.isEmpty() || feedCategories[it.feedId] in selectedCategories }
    }
    val feedTitles = remember(feeds) { feeds.associate { it.id to it.title } }

    /** The one subscription path, for a typed address and a catalogue entry alike. */
    fun subscribe(url: String, onAdded: () -> Unit = {}) {
        if (busy) return
        busy = true
        addingUrl = url
        problem = null
        scope.launch {
            runCatching { ArticleSync.validate(url) }
                .onSuccess { feed ->
                    ArticleStore.addFeed(feed)
                    onAdded()
                    ArticleSync.refresh(feed)
                }
                .onFailure { problem = it.message?.take(160) ?: Tr.t("That feed couldn't be read") }
            busy = false
            addingUrl = null
        }
    }

    fun add() {
        val url = address.trim()
        if (url.isEmpty()) return
        subscribe(url) { address = "" }
    }

    fun refreshAll() {
        if (refreshing) return
        refreshing = true
        scope.launch {
            ArticleSync.refreshAll()
            refreshing = false
        }
    }

    val pill = com.darkian.omnity.ui.components.rememberTabPill {
        Box {
            IconButton(onClick = { filterOpen = true }) {
                Icon(ImageVector.vectorResource(AppIcons.FilterAlt), Tr.t("Filter articles"))
            }
            DropdownMenu(expanded = filterOpen, onDismissRequest = { filterOpen = false }) {
                (ArticleCatalogue.categories + Tr.t("Other")).forEach { category ->
                    FilterChip(
                        selected = category in selectedCategories,
                        onClick = {
                            selectedCategories = if (category in selectedCategories) selectedCategories - category else selectedCategories + category
                        },
                        label = { Text(category) },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp),
                    )
                }
                if (selectedCategories.isNotEmpty()) androidx.compose.material3.TextButton(
                    onClick = { selectedCategories = emptySet(); filterOpen = false },
                ) { Text(Tr.t("Clear filters")) }
            }
        }
        IconButton(onClick = { showSources = !showSources }) {
            Icon(ImageVector.vectorResource(AppIcons.Add), "Sources")
        }
    }

    // A feed that has never been fetched (a first launch's seed sites): bring it in now
    // rather than waiting for the periodic refresh, so the shelves open on articles.
    LaunchedEffect(Unit) {
        if (feeds.any { it.lastSyncMs == 0L }) refreshAll()
    }

    // The shelves' pills where the title was, as Library's faces: a glass capsule on the
    // left of the floating header row, the actions in their tab pill on the right.
    val shelfSwitchState = rememberLazyListState()
    val header: @Composable () -> Unit = {
        Row(
            Modifier.windowInsetsPadding(WindowInsets.statusBars).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).height(48.dp).glass(CircleShape),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FaceSwitch(
                    Shelf.entries.indexOf(shelf),
                    Shelf.entries.map { FaceTab(Tr.t(it.label)) },
                    shelfSwitchState,
                    { shelfName = Shelf.entries[it].name },
                )
            }
            Spacer(Modifier.width(10.dp))
            com.darkian.omnity.ui.components.TabPillSlot(pill, onOpenSettings, buttons = 2)
        }
    }
    // The list runs under the floating header: clear of the status bar plus the header
    // row (8.dp over a 48.dp capsule), with a breath below it before the first row.
    val listPadding = PaddingValues(
        start = contentPadding.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        end = contentPadding.calculateEndPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        top = contentPadding.calculateTopPadding() +
            with(LocalDensity.current) { WindowInsets.statusBars.getTop(this).toDp() } + 64.dp,
        bottom = contentPadding.calculateBottomPadding(),
    )

    com.darkian.omnity.ui.components.MarkRefreshBox(
        isRefreshing = refreshing,
        onRefresh = { refreshAll() },
        modifier = Modifier.fillMaxSize(),
    ) {
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
    LazyColumn(contentPadding = listPadding, modifier = Modifier.fillMaxSize()) {
        if (refreshing) item(key = "refreshing") { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) }

        if (showSources) {
            item(key = "add") { AddFeed(address, busy, problem, onAddress = { address = it; problem = null }, onAdd = ::add) }
            item(key = "catalogue") {
                CatalogueSection(
                    subscribedUrls = feeds.map { it.url.lowercase() }.toSet(),
                    addingUrl = addingUrl,
                    onAdd = { entry -> subscribe(entry.feedUrl) },
                )
            }
            items(feeds, key = { "feed:${it.id}" }) { feed ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(feed.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(feed.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!feed.lastError.isNullOrBlank()) {
                            Text(feed.lastError!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
                        }
                    }
                    IconButton(onClick = {
                        scope.launch { ArticleSync.refresh(feed) }
                    }) { Icon(ImageVector.vectorResource(AppIcons.Refresh), "Refresh feed") }
                    IconButton(onClick = { ArticleStore.removeFeed(feed.id) }) {
                        Icon(ImageVector.vectorResource(AppIcons.DeleteOutline), "Remove feed")
                    }
                }
            }
        }

        when {
            feeds.isEmpty() -> item(key = "empty-sources") {
                MessageState(
                    ImageVector.vectorResource(AppIcons.Article), Tr.t("No feeds yet"),
                    message = Tr.t("Add a website's RSS address from the button above the sources."),
                )
            }
            visible.isEmpty() && refreshing -> items(4) { ArticlePlaceholder() }
            visible.isEmpty() -> item(key = "empty-articles") {
                MessageState(
                    ImageVector.vectorResource(AppIcons.Article),
                    if (shelf == Shelf.SAVED) Tr.t("No saved articles") else Tr.t("No articles yet"),
                    message = if (shelf == Shelf.SAVED) Tr.t("Bookmark an article to find it here.") else Tr.t("Refresh your feeds to bring in articles."),
                )
            }
            else -> items(visible, key = { it.id }) { article ->
                ArticleRow(article, feedTitles[article.feedId].orEmpty(), onOpenArticle, onBookmark = { on ->
                    ArticleStore.setBookmarked(article.id, on)
                    // Bookmarking is also the download action (there is no other):
                    // fetch the full text if the feed sent a teaser, then cache it whole.
                    if (on) scope.launch {
                        if ((article.contentHtml?.length ?: 0) < 400) ArticleContent.ensureContent(article)
                        ArticleCache.cacheArticle(ArticleStore.article(article.id) ?: article)
                    }
                })
            }
        }
    }
    // The header floats over the list, transparent: the articles scroll under its glass.
    header()
    }
    }
}

@Composable
private fun AddFeed(
    address: String,
    busy: Boolean,
    problem: String?,
    onAddress: (String) -> Unit,
    onAdd: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(Tr.t("Add a feed by its address"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            Tr.t("Paste the RSS, Atom or JSON feed address from the website."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = address,
                onValueChange = onAddress,
                singleLine = true,
                placeholder = { Text("https://…/feed.xml") },
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onAdd() }),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onAdd, enabled = address.isNotBlank() && !busy, modifier = Modifier.padding(start = 8.dp)) {
                if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(Tr.t("Add"))
            }
        }
        problem?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp, start = 8.dp))
        }
    }
}

/** The bundled starter sources, below the address form: search, a category, then add. */
@Composable
private fun CatalogueSection(
    subscribedUrls: Set<String>,
    addingUrl: String?,
    onAdd: (CatalogueFeed) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    val shown = ArticleCatalogue.feeds.filter { entry ->
        (category.isEmpty() || entry.category == category) &&
            (query.isBlank() || entry.name.contains(query, true) ||
                entry.description.contains(query, true) || entry.category.contains(query, true))
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(Tr.t("Suggested feeds"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        TextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            placeholder = { Text(Tr.t("Search publications")) },
            leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Search), null) },
            shape = CircleShape,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(top = 10.dp),
        ) {
            item { FilterChip(selected = category.isEmpty(), onClick = { category = "" }, label = { Text(Tr.t("All")) }) }
            items(ArticleCatalogue.categories) { c ->
                FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
            }
        }
        if (shown.isEmpty()) {
            Text(
                Tr.t("No feeds match your search"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 12.dp),
            )
        }
        shown.forEach { entry ->
            CatalogueRow(
                entry,
                subscribed = entry.feedUrl.lowercase() in subscribedUrls,
                adding = addingUrl == entry.feedUrl,
                onAdd = { onAdd(entry) },
            )
        }
    }
}

@Composable
private fun CatalogueRow(
    entry: CatalogueFeed,
    subscribed: Boolean,
    adding: Boolean,
    onAdd: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(entry.category, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
        }
        if (subscribed) {
            Button(onClick = {}, enabled = false) {
                Icon(ImageVector.vectorResource(AppIcons.Check), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(Tr.t("Added"))
            }
        } else {
            Button(onClick = onAdd, enabled = !adding) {
                if (adding) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(Tr.t("Add"))
            }
        }
    }
}

@Composable
private fun ArticleRow(
    article: Article,
    source: String,
    onOpen: (String) -> Unit,
    onBookmark: (Boolean) -> Unit,
) {
    // Read articles sit on a gray wash with gray text; unread keep the plain surface.
    val readTitleColor = if (article.read) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    val readBodyColor = if (article.read) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f) else Color.Unspecified
    val currentBookmarked by rememberUpdatedState(article.bookmarked)
    val bookmarkAction by rememberUpdatedState(onBookmark)
    // One action either way: swiping the row toggles its bookmark, then settles back.
    val swipeState = androidx.compose.material3.rememberSwipeToDismissBoxState()
    val dismissCallback = remember(article.id) {
        { _: androidx.compose.material3.SwipeToDismissBoxValue -> Unit }
    }
    var handledDismiss by rememberSaveable(article.id) { mutableStateOf(false) }
    LaunchedEffect(article.id, swipeState.settledValue) {
        if (swipeState.settledValue == androidx.compose.material3.SwipeToDismissBoxValue.Settled) {
            handledDismiss = false
        } else {
            if (!handledDismiss) {
                handledDismiss = true
                bookmarkAction(!currentBookmarked)
            }
            swipeState.reset()
        }
    }

    // Feeds often omit a thumbnail. Try their cached body first, then the article page in
    // the background; retry transient failures so a slow publisher does not leave a blank row.
    LaunchedEffect(article.id, article.imageUrl, article.url) {
        if (article.imageUrl.isNullOrBlank() && !article.url.isNullOrBlank()) {
            val embedded = ArticleContent.firstImage(article.contentHtml, article.url)
            if (embedded != null) {
                ArticleStore.setImageUrl(article.id, embedded)
            } else {
                for ((index, waitMs) in ARTICLE_COVER_RETRY_DELAYS_MS.withIndex()) {
                    val current = ArticleStore.article(article.id) ?: break
                    if (!current.imageUrl.isNullOrBlank()) break
                    ArticleContent.ensureContent(current)
                    if (!ArticleStore.article(article.id)?.imageUrl.isNullOrBlank()) break
                    if (index < ARTICLE_COVER_RETRY_DELAYS_MS.lastIndex) delay(waitMs)
                }
            }
        }
    }

    androidx.compose.material3.SwipeToDismissBox(
        state = swipeState,
        backgroundContent = {
            val direction = swipeState.targetValue
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 20.dp),
                contentAlignment = if (direction == androidx.compose.material3.SwipeToDismissBoxValue.EndToStart) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Icon(
                    ImageVector.vectorResource(if (article.bookmarked) AppIcons.BookmarkRemove else AppIcons.BookmarkAdd),
                    if (article.bookmarked) "Remove bookmark" else "Bookmark article",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
        onDismiss = dismissCallback,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (article.read) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.background)
                .clickable { onOpen(article.id) }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val thumbUrl = article.imageUrl?.takeIf(String::isNotBlank)
            val thumbPx = with(LocalDensity.current) { 240.dp.roundToPx() }
            val cacheTick by ArticleCache.revision.collectAsState()
            val localThumb = remember(cacheTick, thumbUrl) { thumbUrl?.let(ArticleCache::imageFile) }
            ArticleArtwork(
                thumbUrl,
                Modifier.size(width = 120.dp, height = 96.dp),
                shape = RoundedCornerShape(12.dp),
                placeholder = ImageVector.vectorResource(AppIcons.Image),
                widthPx = thumbPx,
                heightPx = thumbPx,
                localFile = localThumb,
            )
            Column(Modifier.weight(1f)) {
                Text(article.title, style = MaterialTheme.typography.titleMedium, color = readTitleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val whenText = if (article.publishedMs > 0) {
                    runCatching { SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(article.publishedMs)) }.getOrNull().orEmpty()
                } else ""
                Text(
                    listOf(source, whenText).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (article.summary.isNotBlank()) {
                    Text(article.summary, style = MaterialTheme.typography.bodySmall, color = readBodyColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun ArticlePlaceholder() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(width = 120.dp, height = 96.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainer).size(18.dp))
            Box(Modifier.fillMaxWidth(0.6f).padding(vertical = 4.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceContainer).size(12.dp))
        }
    }
}

private val Shelf.label get() = when (this) {
    Shelf.ALL -> "All"
    Shelf.UNREAD -> "Unread"
    Shelf.SAVED -> "Saved"
}
