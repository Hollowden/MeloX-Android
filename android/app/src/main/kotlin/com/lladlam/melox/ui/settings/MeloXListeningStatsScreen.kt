package com.lladlam.melox.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lladlam.melox.R
import com.lladlam.melox.core.listening.ListeningRank
import com.lladlam.melox.core.listening.ListeningSummary
import com.lladlam.melox.core.listening.MeloXListeningArtwork
import com.lladlam.melox.core.listening.MeloXListeningStats
import com.lladlam.melox.ui.glass.MeloXPinnedListPage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException

private enum class ListeningCategory(val label: Int) {
    Songs(R.string.listening_stats_songs), Albums(R.string.listening_stats_albums), Artists(R.string.listening_stats_artists),
}

@Composable
internal fun MeloXListeningStatsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext
    val revision by MeloXListeningStats.changes.collectAsState()
    var data by remember { mutableStateOf<ListeningSummary?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(0) }
    var lastWeek by rememberSaveable { mutableStateOf(false) }
    var category by rememberSaveable { mutableStateOf(ListeningCategory.Songs) }
    var expanded by rememberSaveable(lastWeek, category) { mutableStateOf(false) }
    LaunchedEffect(app, revision, retry) {
        try {
            failed = false
            data = MeloXListeningStats.summary(app)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    MeloXPinnedListPage(
        title = stringResource(R.string.listening_stats_title),
        subtitle = data?.plays?.let { plays ->
            pluralStringResource(R.plurals.listening_stats_plays, plays.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), plays)
        },
        onNavigateBack = onBack,
        bottomPadding = 32.dp,
    ) {
        val summary = data
        if (failed) {
            item {
                TextButton(onClick = { retry++ }) { Text(stringResource(R.string.listening_stats_retry)) }
            }
        } else if (summary == null) {
            item {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }
        if (summary != null) {
            item {
                ListeningOverview(summary)
            }
            if (summary.imported) {
                item {
                    Text(stringResource(R.string.listening_stats_import_note), Modifier.padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { ListeningHeatmap(summary.days) }
            item { ListeningHours(summary.hours) }
            item {
                Column(Modifier.fillMaxWidth().padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.listening_stats_ranking), style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = lastWeek, onClick = { lastWeek = true },
                            label = { Text(stringResource(R.string.listening_stats_week)) })
                        FilterChip(selected = !lastWeek, onClick = { lastWeek = false },
                            label = { Text(stringResource(R.string.listening_stats_all)) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ListeningCategory.entries.forEach { choice ->
                            FilterChip(selected = category == choice, onClick = { category = choice },
                                label = { Text(stringResource(choice.label)) })
                        }
                    }
                }
            }
            val ranks = if (lastWeek) summary.weekly else summary.rankings
            val rows = when (category) {
                ListeningCategory.Songs -> ranks.songs
                ListeningCategory.Albums -> ranks.albums
                ListeningCategory.Artists -> ranks.artists
            }
            if (rows.isEmpty()) {
                item {
                    Text(stringResource(R.string.listening_stats_empty), Modifier.padding(vertical = 10.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                val top = rows.first().plays.coerceAtLeast(1)
                itemsIndexed(if (expanded) rows else rows.take(10)) { index, row ->
                    ListeningRankRow(index, row, top)
                }
                if (rows.size > 10) {
                    item {
                        TextButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(if (expanded) R.string.listening_stats_show_top else R.string.listening_stats_show_all))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ListeningOverview(summary: ListeningSummary) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ListeningMetric(Modifier.weight(1f), summary.rankings.songs.size.toString(), R.string.listening_stats_songs)
            ListeningMetric(Modifier.weight(1f), summary.rankings.albums.size.toString(), R.string.listening_stats_albums)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ListeningMetric(Modifier.weight(1f), summary.rankings.artists.size.toString(), R.string.listening_stats_artists)
            ListeningMetric(Modifier.weight(1f), listeningDuration(summary.durationMs), R.string.listening_stats_duration)
        }
    }
}

@Composable
private fun ListeningMetric(modifier: Modifier, value: String, label: Int) {
    Column(modifier.background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp)).padding(14.dp)) {
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ListeningHeatmap(days: Map<LocalDate, Long>) {
    val today = LocalDate.now()
    val start = today.minusDays(today.dayOfWeek.value - 1L).minusWeeks(12)
    val peak = (days.values.maxOrNull() ?: 0L).coerceAtLeast(1)
    val ink = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.onSurface.copy(alpha = .09f)
    val dateLabel = DateTimeFormatter.ofPattern("M/d")
    ListeningChart(R.string.listening_stats_heatmap) {
        val description = stringResource(R.string.listening_stats_heatmap_description, days.size)
        Canvas(Modifier.fillMaxWidth().height(116.dp).semantics { contentDescription = description }) {
            val gap = 4.dp.toPx()
            val height = (size.height - gap * 6) / 7
            val width = (size.width - gap * 12) / 13
            repeat(91) { columnDay ->
                val day = start.plusDays(columnDay.toLong())
                if (day <= today) {
                    val duration = days[day] ?: 0
                    val color = if (duration == 0L) quiet else ink.copy(alpha = .24f + .76f * (duration.toFloat() / peak))
                    drawRoundRect(color, Offset((columnDay / 7) * (width + gap), (columnDay % 7) * (height + gap)),
                        Size(width, height), CornerRadius(3.dp.toPx()))
                }
            }
        }
        ListeningAxis(listOf(start.format(dateLabel), today.format(dateLabel)))
    }
}

@Composable
private fun ListeningHours(hours: List<Long>) {
    val peakIndex = hours.indices.maxByOrNull { hours[it] } ?: 0
    val peak = hours.getOrElse(peakIndex) { 0L }
    val ink = MaterialTheme.colorScheme.primary
    val softInk = ink.copy(alpha = .52f)
    val label = if (peak > 0L) stringResource(R.string.listening_stats_peak, peakIndex) else
        stringResource(R.string.listening_stats_empty)
    ListeningChart(R.string.listening_stats_hours) {
        Canvas(Modifier.fillMaxWidth().height(83.dp).semantics { contentDescription = label }) {
            val gap = 3.dp.toPx()
            val width = (size.width - gap * 23) / 24
            if (width > 0) hours.forEachIndexed { hour, value ->
                val height = if (peak > 0) size.height * (value.toFloat() / peak) else 0f
                drawRoundRect(if (hour == peakIndex) ink else softInk, Offset(hour * (width + gap), size.height - height),
                    Size(width, height), CornerRadius(2.dp.toPx()))
            }
        }
        ListeningAxis(listOf("00", "06", "12", "18", "24"))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ListeningChart(label: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(18.dp))
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        content()
    }
}

@Composable
private fun ListeningAxis(labels: List<String>) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun ListeningRankRow(index: Int, row: ListeningRank, maximum: Long) {
    val shape = RoundedCornerShape(14.dp)
    val app = LocalContext.current.applicationContext
    var failedUrl by remember(row.track?.id, row.artwork) { mutableStateOf<String?>(null) }
    var recoveredCover by remember(row.track?.id, row.artwork) { mutableStateOf<String?>(null) }
    val cover = recoveredCover?.takeUnless { it == failedUrl } ?: row.artwork?.takeUnless { it == failedUrl }
    LaunchedEffect(row.track, cover, failedUrl) {
        if (cover == null && recoveredCover == null) {
            recoveredCover = row.track?.let { MeloXListeningArtwork.find(app, it, failedUrl) }
        }
    }
    Box(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .50f))) {
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((row.plays.toFloat() / maximum).coerceIn(0f, 1f))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = .15f), shape))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            Text((index + 1).toString().padStart(2, '0'), style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.size(38.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surface),
                contentAlignment = Alignment.Center) {
                Text("♪", color = MaterialTheme.colorScheme.primary)
                if (cover != null) AsyncImage(model = cover, contentDescription = null,
                    modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop,
                    onError = { failedUrl = cover })
            }
            Column(Modifier.weight(1f)) {
                Text(row.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                if (row.subtitle.isNotBlank()) Text(row.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(pluralStringResource(R.plurals.listening_stats_plays, row.plays.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                row.plays), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun listeningDuration(durationMs: Long): String {
    val minutes = durationMs / 60_000
    return when {
        minutes >= 60L -> stringResource(R.string.listening_stats_duration_hours, minutes / 60, minutes % 60)
        minutes > 0L -> stringResource(R.string.listening_stats_duration_minutes, minutes)
        durationMs > 0L -> stringResource(R.string.listening_stats_duration_under_minute)
        else -> stringResource(R.string.listening_stats_duration_minutes, 0)
    }
}
