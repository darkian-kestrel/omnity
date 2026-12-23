package com.darkian.omnity.ui.settings

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import com.darkian.omnity.BuildConfig
import com.darkian.omnity.data.history.History
import com.darkian.omnity.data.library.LibraryStore
import com.darkian.omnity.data.managed.ManagedEntry
import com.darkian.omnity.data.managed.ManagedMusic
import com.darkian.omnity.data.managed.ManagedState
import com.darkian.omnity.data.settings.AppSettings
import com.darkian.omnity.ui.components.GroupCard
import com.darkian.omnity.ui.components.GroupLabel
import com.darkian.omnity.ui.components.NavRow
import com.darkian.omnity.ui.components.PageHeader
import com.darkian.omnity.ui.components.SettingRow
import com.darkian.omnity.ui.components.ToggleRow
import com.darkian.omnity.ui.theme.AppIcons
import com.darkian.omnity.ui.theme.Text
import kotlinx.coroutines.delay

/**
 * Settings → Cache Management (§12): the managed music store's summary, contents
 * and controls. Logical usage is derived from the visible rows (§4), so the bar,
 * the count and the list always agree. Managed metadata is never exported.
 */
@Composable
internal fun CacheManagementScreen(contentPadding: androidx.compose.foundation.layout.PaddingValues, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val lib by AppSettings.library.collectAsState()
    val ui by ManagedMusic.uiState.collectAsState()
    val records by History.records.collectAsState()
    val liked by LibraryStore.liked.collectAsState()

    // Expiry labels refresh every minute while visible (§12).
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            tick++
            ManagedMusic.refreshUi()
            delay(60_000L)
        }
    }

    val titles = remember(records, liked) {
        val fromHistory = records.associate { it.videoId to (it.title to it.artist) }
        val fromLiked = liked.associate { it.videoId to (it.title to it.artist) }
        fromLiked + fromHistory
    }

    var sort by remember { mutableIntStateOf(0) } // 0 expires, 1 size, 2 recent
    val retentionMs = lib.musicCacheRetentionDays.toLong() * 24 * 60 * 60 * 1000
    val now = remember(tick) { System.currentTimeMillis() }
    val entries = remember(ui.entries, sort) {
        when (sort) {
            1 -> ui.entries.sortedByDescending { it.sizeBytes }
            2 -> ui.entries.sortedByDescending { it.lastPlayedAt }
            else -> ui.entries.sortedBy { it.lastPlayedAt + retentionMs }
        }
    }

    var confirmClear by remember { mutableStateOf(false) }
    var capacityDraft by remember(lib.songCacheMb) { mutableFloatStateOf(lib.songCacheMb.toFloat()) }

    val capacity = ui.capacityBytes.coerceAtLeast(1L)
    val fraction = (ui.logicalBytes.toFloat() / capacity.toFloat()).coerceIn(0f, 1f)
    val paused = ui.pausedUntilMs > now

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear the music cache?") },
            text = {
                Text(
                    "Remove ${entries.size} songs using " +
                        "${Formatter.formatShortFileSize(context, ui.logicalBytes)}? " +
                        "Songs in Downloads are not touched.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    ManagedMusic.clearAll()
                }) { Text("Clear cache") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            },
        )
    }

    Column(Modifier.fillMaxSize().padding(contentPadding)) {
        PageHeader("Cache management", onBack = onBack)
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                GroupLabel("Space used")
                GroupCard {
                    SettingRow(
                        "Music cache",
                        summary = "${Formatter.formatShortFileSize(context, ui.logicalBytes)} of " +
                            "${Formatter.formatShortFileSize(context, capacity)} · ${entries.size} songs",
                        icon = ImageVector.vectorResource(AppIcons.Storage),
                        below = {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            )
                        },
                    )
                    if (paused) {
                        SettingRow(
                            "Caching paused: low storage",
                            summary = "Songs you play will cache again when space frees up",
                            icon = ImageVector.vectorResource(AppIcons.Storage),
                        )
                    }
                    SettingRow(
                        "Cache size limit",
                        summary = "Most space kept songs may use",
                        icon = ImageVector.vectorResource(AppIcons.Storage),
                        trailing = {
                            Text(
                                Formatter.formatShortFileSize(context, (capacityDraft.toLong() * 1024 * 1024)),
                            )
                        },
                        below = {
                            Slider(
                                value = capacityDraft,
                                onValueChange = { capacityDraft = (it / 128).toInt().coerceAtLeast(1) * 128f },
                                onValueChangeFinished = {
                                    AppSettings.updateLibrary { it.copy(songCacheMb = capacityDraft.toInt()) }
                                },
                                valueRange = 128f..4096f,
                            )
                        },
                    )
                }
            }
            item {
                GroupLabel("Keeping songs")
                GroupCard {
                    ToggleRow(
                        "Automatic caching",
                        lib.autoCacheMusic,
                        { v -> AppSettings.updateLibrary { it.copy(autoCacheMusic = v) } },
                        summary = "Songs you listen to are kept offline automatically",
                        icon = ImageVector.vectorResource(AppIcons.Storage),
                    )
                    SettingRow(
                        "Keep songs for",
                        summary = "After the last listen; changing this applies to songs already kept",
                        icon = ImageVector.vectorResource(AppIcons.Storage),
                        below = {
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                for (days in RETENTION_OPTIONS) {
                                    FilterChip(
                                        selected = lib.musicCacheRetentionDays == days,
                                        onClick = {
                                            AppSettings.updateLibrary { it.copy(musicCacheRetentionDays = days) }
                                        },
                                        label = { Text(if (days == 1) "1 day" else "$days days") },
                                        modifier = Modifier.padding(end = 8.dp),
                                    )
                                }
                            }
                        },
                    )
                    ToggleRow(
                        "Cache on mobile data",
                        lib.cacheOnMobileData,
                        { v -> AppSettings.updateLibrary { it.copy(cacheOnMobileData = v) } },
                        summary = "Off keeps caching for unmetered connections only",
                        icon = ImageVector.vectorResource(AppIcons.Storage),
                    )
                }
            }
            item {
                GroupLabel("Kept songs")
                Row(Modifier.padding(horizontal = 16.dp)) {
                    listOf("Expires soonest", "Size", "Recently played").forEachIndexed { index, label ->
                        FilterChip(
                            selected = sort == index,
                            onClick = { sort = index },
                            label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                }
            }
            if (entries.isEmpty()) {
                item {
                    Text(
                        "Nothing cached yet. Songs you listen to are kept here for " +
                            "${lib.musicCacheRetentionDays} days.",
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                items(entries, key = { it.songId }) { entry ->
                    CacheEntryRow(entry, titles[entry.songId], retentionMs, now, context)
                }
                item {
                    NavRow(
                        "Clear all cache",
                        { confirmClear = true },
                        summary = "Remove ${entries.size} songs using " +
                            Formatter.formatShortFileSize(context, ui.logicalBytes),
                        icon = ImageVector.vectorResource(AppIcons.DeleteSweep),
                    )
                }
            }
            if (BuildConfig.DEBUG) {
                item {
                    ui.counters?.let { counters ->
                        GroupLabel("Debug counters")
                        GroupCard {
                            Text(
                                "Hits ${counters.lookupsHit} · misses ${counters.lookupsMiss} · " +
                                    "expired ${counters.lookupsExpired} · stale ${counters.lookupsStale}\n" +
                                    "Acquisitions ${counters.acquisitionsCommitted}/${counters.acquisitionsStarted} " +
                                    "aborted ${counters.acquisitionsAborted}\n" +
                                    "Evictions ${counters.evictions} · expirations ${counters.expirations} · " +
                                    "stale rows ${counters.staleEntries} · orphans ${counters.orphanFiles}\n" +
                                    "Deferred deletes ${counters.deferredDeletions} " +
                                    "(oldest ${counters.deferredOldestAgeMs / 60_000} min) · " +
                                    "lease high-water ${counters.leaseHighWater}\n" +
                                    "Promotions ${counters.promotionsSuccess} ok, ${counters.promotionsFailure} failed " +
                                    "(${counters.promotionsNetworkFallback} network fallback) · " +
                                    "corrupt ${counters.corruptQuarantined} quarantined, " +
                                    "${counters.corruptRevalidatedOk} revalidated ok\n" +
                                    "Caching paused ${counters.cachingPausedEvents} times · drift ${counters.driftBytes} B",
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CacheEntryRow(
    entry: ManagedEntry,
    titleArtist: Pair<String, String>?,
    retentionMs: Long,
    now: Long,
    context: android.content.Context,
) {
    val title = titleArtist?.first?.takeIf { it.isNotBlank() } ?: entry.songId
    val artist = titleArtist?.second.orEmpty()
    val promoting = entry.state == ManagedState.PROMOTING
    val size = Formatter.formatShortFileSize(context, entry.sizeBytes)
    val summary = buildString {
        if (artist.isNotBlank()) append("$artist · ")
        append(size)
        append(" · ")
        append(if (promoting) "Saving to Downloads" else "Expires in ${expiresLabel(entry, retentionMs, now)}")
    }
    SettingRow(
        title,
        summary = summary,
        icon = ImageVector.vectorResource(AppIcons.Album),
        trailing = {
            if (promoting) {
                Text("Saving…")
            } else {
                TextButton(onClick = { ManagedMusic.userDelete(entry.songId) }) { Text("Remove") }
            }
        },
    )
}

/** "3d 4h" at a day or more, "5h 12m" under a day, "<1 min" inside a minute (§12). */
internal fun expiresLabel(entry: ManagedEntry, retentionMs: Long, now: Long): String {
    val remaining = entry.lastPlayedAt + retentionMs - now
    if (remaining <= 0L) return "<1 min"
    val minutesTotal = remaining / 60_000L
    return when {
        minutesTotal >= 24 * 60 -> "${minutesTotal / (24 * 60)}d ${(minutesTotal % (24 * 60)) / 60}h"
        minutesTotal >= 60 -> "${minutesTotal / 60}h ${minutesTotal % 60}m"
        minutesTotal >= 1 -> "${minutesTotal}m"
        else -> "<1 min"
    }
}

private val RETENTION_OPTIONS = intArrayOf(1, 3, 7, 14, 30)
