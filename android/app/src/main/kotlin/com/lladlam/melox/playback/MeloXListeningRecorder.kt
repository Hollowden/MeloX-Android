package com.lladlam.melox.playback

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.lladlam.melox.core.listening.ListeningTrack
import com.lladlam.melox.core.listening.MeloXListeningStats

/** Observes the active deck on its application thread, independently of the player screens. */
internal class MeloXListeningRecorder(private val context: Context) {
    private var entry: String? = null
    private var track: ListeningTrack? = null
    private var intervalStartedAt: Long? = null
    private var intervalWallTime = 0L
    private var counted = false

    fun update(player: Player, repeat: Boolean = false) {
        val clock = SystemClock.elapsedRealtime()
        val item = player.currentMediaItem
        val key = item?.let {
            it.mediaMetadata.extras?.getString(PlaybackCommands.QUEUE_ENTRY_ID_KEY)
                ?: "${player.currentMediaItemIndex}:${it.mediaId}"
        }
        if (key != entry || repeat) {
            flush(clock)
            intervalStartedAt = null
            entry = key
            track = null
            counted = false
        }
        if (item != null && track?.artwork == null) {
            item.listeningTrack(player.mediaMetadata)?.let { track = it }
        }
        if (!player.isPlaying) {
            flush(clock)
            intervalStartedAt = null
            return
        }
        val currentTrack = track ?: return
        if (intervalStartedAt == null) {
            intervalStartedAt = clock
            intervalWallTime = System.currentTimeMillis()
        }
        if (!counted) {
            MeloXListeningStats.record(context, currentTrack, intervalWallTime, 0L, newPlay = true)
            counted = true
        }
    }

    fun checkpoint() {
        flush(SystemClock.elapsedRealtime())
    }

    private fun flush(clock: Long) {
        val startedAt = intervalStartedAt ?: return
        val currentTrack = track ?: return
        val duration = clock - startedAt
        if (duration <= 0L) return
        MeloXListeningStats.record(context, currentTrack, intervalWallTime, duration, newPlay = false)
        intervalStartedAt = clock
        intervalWallTime += duration
    }

    private fun MediaItem.listeningTrack(currentMetadata: MediaMetadata): ListeningTrack? {
        val metadata = mediaMetadata
        if (mediaId.isBlank() || mediaId.startsWith("podcast:", ignoreCase = true) ||
            metadata.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE ||
            metadata.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST) return null
        val title = metadata.title?.toString()?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return ListeningTrack(mediaId, title, metadata.artist?.toString()?.trim().orEmpty(),
            metadata.albumTitle?.toString()?.trim().orEmpty(), metadata.albumArtist?.toString()?.trim().orEmpty(),
            metadata.artworkUri?.toString()
                ?: metadata.extras?.getString(PlaybackTrackIdentity.ArtworkExtra)?.takeIf(String::isNotBlank)
                ?: currentMetadata.artworkUri?.toString())
    }
}
