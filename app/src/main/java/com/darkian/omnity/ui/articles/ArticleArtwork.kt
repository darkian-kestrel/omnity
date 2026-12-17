package com.darkian.omnity.ui.articles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Icon
import kotlinx.coroutines.delay

/** Retries after a failed load: a slow host must not strand an article thumbnail forever. */
private val RETRY_DELAYS_MS = listOf(800L, 2_000L, 5_000L)

/**
 * An article image with its three states kept apart: a spinner over the placeholder while
 * loading, the picture when it arrives (however late), and a quiet fallback icon only once
 * retries are exhausted. Loads are decode-bounded by the caller's pixel size, and each retry
 * uses a fresh memory-cache key so a timed-out first attempt can't stick.
 */
@Composable
fun ArticleArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = MaterialTheme.shapes.small,
    contentScale: ContentScale = ContentScale.Crop,
    contentDescription: String? = null,
    placeholder: ImageVector = ImageVector.vectorResource(AppIcons.Article),
    /** Decode bound in pixels; 0 leaves that dimension unbounded. */
    widthPx: Int = 0,
    heightPx: Int = 0,
    /** Size the box to the picture's own aspect (reader images) instead of the caller's size. */
    fitAspectToImage: Boolean = false,
    /** The offline copy cached beside remote loads; preferred when present. */
    localFile: java.io.File? = null,
) {
    var attempt by remember(url) { mutableIntStateOf(0) }
    var loading by remember(url) { mutableStateOf(true) }
    var errored by remember(url) { mutableStateOf(false) }
    var aspect by remember(url) { mutableStateOf(16f / 9f) }
    val exhausted = errored && attempt >= RETRY_DELAYS_MS.size

    // A failed attempt waits, then re-issues under a new key: delayed or briefly-down hosts
    // still land their image, while a genuinely broken URL ends at the fallback above.
    LaunchedEffect(url, errored, attempt) {
        if (errored && attempt < RETRY_DELAYS_MS.size) {
            delay(RETRY_DELAYS_MS[attempt])
            errored = false
            attempt += 1
        }
    }

    val context = LocalContext.current
    val model = remember(url, attempt, widthPx, heightPx, localFile) {
        if (url.isNullOrBlank() && localFile == null) null else ImageRequest.Builder(context)
            .data(localFile ?: url)
            .apply {
                // Decode-bounded like the rest of the app sizes requests. A bound given
                // for one dimension alone bounds both; Coil fits the picture inside.
                if (widthPx > 0 || heightPx > 0) {
                    size(if (widthPx > 0) widthPx else heightPx, if (heightPx > 0) heightPx else widthPx)
                }
            }
            .memoryCacheKey("$url#retry$attempt")
            .crossfade(200)
            .build()
    }

    Box(
        modifier
            .then(if (fitAspectToImage) Modifier.aspectRatio(aspect) else Modifier)
            .clip(shape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null && !exhausted) {
            AsyncImage(
                model = model,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.matchParentSize(),
                onState = { state ->
                    when (state) {
                        is AsyncImagePainter.State.Loading -> loading = true
                        is AsyncImagePainter.State.Success -> {
                            loading = false
                            errored = false
                            state.painter.intrinsicSize.takeIf { it.width > 0 && it.height > 0 }
                                ?.let { aspect = it.width / it.height }
                        }
                        is AsyncImagePainter.State.Error -> {
                            loading = false
                            errored = true
                        }
                        else -> Unit
                    }
                },
            )
        }
        if (exhausted || model == null) {
            Icon(
                placeholder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                modifier = Modifier.size(28.dp),
            )
        } else if (loading) {
            Icon(
                placeholder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                modifier = Modifier.size(28.dp),
            )
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}
