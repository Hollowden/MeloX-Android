package com.lladlam.melox.core.listening

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.lladlam.melox.core.download.MeloXDownloadStore
import com.lladlam.melox.core.download.MeloXProviderDownloadStore
import com.lladlam.melox.core.model.SearchSong
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.provider.MeloXMusicProviders
import com.lladlam.melox.core.music.provider.SearchCapability
import com.lladlam.melox.core.network.NeteaseSearchClient
import com.lladlam.melox.core.provider.local.LocalMediaScanner
import com.lladlam.melox.core.provider.local.LocalMusicRepository
import com.lladlam.melox.playback.PlaybackTrackIdentity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal object MeloXListeningArtwork {
    private val requests = Semaphore(2)
    private val recentlyMissing = HashMap<String, Long>()
    private const val RetryDelayMs = 5 * 60_000L

    suspend fun find(context: Context, track: ListeningTrack, failedUrl: String?): String? =
        withContext(Dispatchers.IO) {
            val id = PlaybackTrackIdentity.decode(track.id) ?: return@withContext null
            requests.withPermit {
                val now = SystemClock.elapsedRealtime()
                synchronized(recentlyMissing) {
                    recentlyMissing.entries.removeAll { it.value <= now }
                    if (track.id in recentlyMissing) return@withPermit null
                }
                val cover = try {
                    when (id.sourceId.builtIn) {
                        MusicSource.Local -> {
                            val local = LocalMusicRepository(context).track(id.value)
                            local?.let {
                                sequenceOf(it.recognizedArtworkUrl, it.artworkUri)
                                    .firstOrNull { url -> usable(url, failedUrl) }
                                    ?: LocalMediaScanner(context).readEmbeddedArtwork(Uri.parse(it.contentUri), it.fileKey)
                            }
                        }
                        MusicSource.Netease -> id.value.toLongOrNull()?.let { songId ->
                            MeloXDownloadStore.get(context).localArtworkUri(songId)?.toString()
                                ?.takeIf { usable(it, failedUrl) }
                                ?: NeteaseSearchClient().ensureArtwork(
                                    listOf(SearchSong(songId, track.title, track.artist, track.album, artworkUrl = null)),
                                    authenticated = false,
                                ).firstOrNull()?.artworkUrl
                        }
                        else -> {
                            val downloaded = MeloXProviderDownloadStore.get(context).recordFor(id)?.track?.artworkUrl
                            downloaded?.takeIf { usable(it, failedUrl) } ?: run {
                                val search = MeloXMusicProviders.create(context)[id.sourceId] as? SearchCapability
                                val song = search?.searchSongs(
                                    listOf(track.title, track.artist).filter(String::isNotBlank).joinToString(" "),
                                    page = 1,
                                    pageSize = 12,
                                )?.items?.firstOrNull { it.id == id }
                                song?.artworkUrl ?: song?.album?.artworkUrl
                            }
                        }
                    }.takeIf { usable(it, failedUrl) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
                if (cover == null) {
                    synchronized(recentlyMissing) { recentlyMissing[track.id] = now + RetryDelayMs }
                } else {
                    MeloXListeningStats.saveArtwork(context, track.id, cover, failedUrl)
                }
                cover
            }
        }

    private fun usable(url: String?, failedUrl: String?): Boolean =
        !url.isNullOrBlank() && url != failedUrl && url != "null"
}
