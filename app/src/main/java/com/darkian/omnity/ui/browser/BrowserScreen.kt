package com.darkian.omnity.ui.browser

import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.darkian.omnity.data.Pills
import com.darkian.omnity.i18n.Tr
import com.darkian.omnity.ui.components.MessageState
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Icon
import com.darkian.omnity.ui.theme.Text

/**
 * The browser's WebView, held by the shell across tab switches: leaving the Browser
 * tab and coming back reattaches the same view (page, scroll and history intact)
 * instead of destroying it and starting again from a blank white page.
 */
class BrowserWebViewHolder {
    var view: WebView? = null
}

/**
 * A small browser for following links (articles) and the odd page the app
 * links to, without leaving it. It is the system WebView: Brave's engine
 * cannot be embedded in another app, so Brave is used where it can be — its
 * search engine answers typed queries, and "Open in Brave" hands the page to
 * the Brave app when it is installed.
 *
 * [url] is a page handed over from elsewhere (an article link); it is loaded
 * once and given back through [onUrlConsumed].
 */
@Composable
fun BrowserScreen(contentPadding: PaddingValues, url: String? = null, onUrlConsumed: () -> Unit = {}, onOpenSettings: () -> Unit = {}, holder: BrowserWebViewHolder) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var webView by remember { mutableStateOf<WebView?>(null) }
    var unavailable by remember { mutableStateOf(false) }
    var currentUrl by remember { mutableStateOf(BrowserUrl.normalize(url.orEmpty())) }
    var field by remember { mutableStateOf(BrowserUrl.display(BrowserUrl.normalize(url.orEmpty()))) }
    var editing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    var handled by remember { mutableStateOf(url) }
    val braveInstalled = remember {
        runCatching { context.packageManager.getLaunchIntentForPackage(BRAVE_PACKAGE) }.getOrNull() != null
    }
    // What a not-yet-painted page shows behind it: the theme's own background, not
    // the WebView's default white flash between documents.
    val backgroundArgb = MaterialTheme.colorScheme.background.toArgb()
    val pill = com.darkian.omnity.ui.components.rememberTabPill()

    fun load(target: String) {
        loadError = null
        progress = 0
        webView?.loadUrl(target)
    }

    LaunchedEffect(url) {
        if (!url.isNullOrBlank() && url != handled) {
            handled = url
            load(BrowserUrl.normalize(url))
            onUrlConsumed()
        }
    }

    // No onDispose destroying the view: the shell's [holder] keeps it across tab
    // switches, and the factory below reattaches it (with clients rewired to this
    // composition's state) instead of starting from a blank page.

    /** Wires a (possibly reused) WebView's clients to this composition's state. */
    fun WebView.wireClients() = installBrowserClients(
        setUrl = { currentUrl = it },
        displayUrl = BrowserUrl::display,
        isEditing = { editing },
        setField = { field = it },
        setError = { loadError = it },
        setBackForward = { back, forward -> canBack = back; canForward = forward },
        setProgress = { progress = it },
    )

    BackHandler(enabled = canBack) { webView?.goBack() }

    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)
            .padding(bottom = contentPadding.calculateBottomPadding()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { webView?.goBack() }, enabled = canBack) {
                Icon(ImageVector.vectorResource(AppIcons.ArrowBack), Tr.t("Back"))
            }
            TextField(
                value = field,
                onValueChange = { field = it },
                modifier = Modifier.weight(1f).onFocusChanged { state ->
                    editing = state.isFocused
                    if (state.isFocused) field = currentUrl
                },
                singleLine = true,
                shape = CircleShape,
                placeholder = { Text(Tr.t("Search or enter address")) },
                leadingIcon = {
                    Icon(
                        ImageVector.vectorResource(if (currentUrl.startsWith("https://")) AppIcons.Lock else AppIcons.Search),
                        Tr.t("Search"),
                    )
                },
                trailingIcon = {
                    if (editing && field.isNotEmpty()) {
                        IconButton(onClick = { field = "" }) {
                            Icon(ImageVector.vectorResource(AppIcons.Close), Tr.t("Clear"))
                        }
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    load(BrowserUrl.normalize(field))
                    focusManager.clearFocus()
                }),
            )
            IconButton(onClick = {
                if (progress in 1..99) webView?.stopLoading() else webView?.reload()
            }) {
                Icon(
                    ImageVector.vectorResource(if (progress in 1..99) AppIcons.Stop else AppIcons.Refresh),
                    Tr.t("Reload"),
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(ImageVector.vectorResource(AppIcons.MoreVert), Tr.t("More"))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(Tr.t("Forward")) },
                        leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.ArrowForward), Tr.t("Forward")) },
                        enabled = canForward,
                        onClick = {
                            menuOpen = false
                            webView?.goForward()
                        },
                    )
                    if (braveInstalled) {
                        DropdownMenuItem(
                            text = { Text(Tr.t("Open in Brave")) },
                            leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Public), Tr.t("Open in Brave")) },
                            onClick = {
                                menuOpen = false
                                val target = currentUrl.ifBlank { BrowserUrl.SEARCH_HOME }
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(target)).setPackage(BRAVE_PACKAGE),
                                    )
                                }
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(Tr.t("Copy link")) },
                        leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.ContentCopy), Tr.t("Copy link")) },
                        enabled = currentUrl.isNotBlank(),
                        onClick = {
                            menuOpen = false
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            clipboard?.setPrimaryClip(ClipData.newPlainText("url", currentUrl))
                            Pills.done(Tr.t("Link copied"))
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(Tr.t("Reload")) },
                        leadingIcon = { Icon(ImageVector.vectorResource(AppIcons.Refresh), Tr.t("Reload")) },
                        onClick = {
                            menuOpen = false
                            webView?.reload()
                        },
                    )
                }
            }
            com.darkian.omnity.ui.components.TabPillSlot(pill, onOpenSettings, buttons = 0)
        }
        // The strip's room is always kept: appearing and vanishing with a load resized
        // the WebView by its height twice around every navigation, and the page jumped.
        Box(Modifier.fillMaxWidth().height(3.dp)) {
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        if (loadError != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    loadError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    loadError = null
                    webView?.reload()
                }) { Text(Tr.t("Try again")) }
            }
        }
        if (unavailable) {
            MessageState(
                ImageVector.vectorResource(AppIcons.Public),
                Tr.t("Browser unavailable"),
                message = Tr.t("Android System WebView isn't working on this device. Update or turn it on in the Play Store."),
                modifier = Modifier.weight(1f),
            )
        } else {
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { ctx ->
                    holder.view?.let { reused ->
                        (reused.parent as? ViewGroup)?.removeView(reused)
                        reused.wireClients()
                        webView = reused
                        currentUrl = reused.url ?: BrowserUrl.SEARCH_HOME
                        if (!editing) field = BrowserUrl.display(currentUrl)
                        canBack = reused.canGoBack()
                        canForward = reused.canGoForward()
                        return@AndroidView reused
                    }
                    val view = runCatching {
                        CookieManager.getInstance().setAcceptCookie(true)
                        WebView(ctx)
                    }.onFailure {
                        unavailable = true
                    }.getOrNull() ?: return@AndroidView android.view.View(ctx)
                    view.apply {
                        setBackgroundColor(backgroundArgb)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
                        wireClients()
                        setDownloadListener(object : DownloadListener {
                            override fun onDownloadStart(url: String?, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {
                                if (url.isNullOrBlank()) return
                                val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
                                val request = DownloadManager.Request(Uri.parse(url)).apply {
                                    setTitle(name)
                                    setMimeType(mimeType)
                                    setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                }
                                val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                                if (manager?.enqueue(request) != null) {
                                    Pills.done(Tr.f("Downloading {0}", name))
                                } else {
                                    Pills.error(Tr.t("Download couldn't start"))
                                }
                            }
                        })
                        webView = this
                        holder.view = this
                        loadUrl(BrowserUrl.normalize(url.orEmpty()))
                    }
                },
            )
        }
    }
}

/**
 * The browser's page and progress clients, reporting to [BrowserScreen]'s state
 * through the given setters. Installed when the WebView is created and again when
 * the shell's holder hands it to a fresh composition, so a reattached view never
 * keeps reporting to the state of the composition that created it.
 */
private fun WebView.installBrowserClients(
    setUrl: (String) -> Unit,
    displayUrl: (String) -> String,
    isEditing: () -> Boolean,
    setField: (String) -> Unit,
    setError: (String?) -> Unit,
    setBackForward: (Boolean, Boolean) -> Unit,
    setProgress: (Int) -> Unit,
) {
    webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme
            if (scheme == "http" || scheme == "https") return false
            runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
            return true
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (url != null) {
                setUrl(url)
                if (!isEditing()) setField(displayUrl(url))
            }
            setError(null)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            setBackForward(view.canGoBack(), view.canGoForward())
            if (url != null && !isEditing()) setField(displayUrl(url))
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) {
                setError(
                    error.description?.toString()?.takeIf { it.isNotBlank() }
                        ?: Tr.t("This page couldn't be loaded"),
                )
            }
        }
    }
    webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            setProgress(newProgress)
        }
    }
}

/** The Brave app's package, for "Open in Brave" when it is installed. */
private const val BRAVE_PACKAGE = "com.brave.browser"
