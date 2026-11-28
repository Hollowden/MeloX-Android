package com.lladlam.melox.core.provider.kuwo

import android.content.Context
import com.lladlam.melox.core.audio.MediaStreamDurationProbe
import com.lladlam.melox.core.lyrics.LyricsDocument
import com.lladlam.melox.core.music.model.AudioQualityTier
import com.lladlam.melox.core.music.model.MusicPage
import com.lladlam.melox.core.music.model.MusicAccountSummary
import com.lladlam.melox.core.music.model.MusicPlaylistDetail
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.PlaybackResolution
import com.lladlam.melox.core.music.provider.LyricsCapability
import com.lladlam.melox.core.music.provider.MusicCapability
import com.lladlam.melox.core.music.provider.MusicProvider
import com.lladlam.melox.core.music.provider.PlaybackCapability
import com.lladlam.melox.core.music.provider.PlaylistCapability
import com.lladlam.melox.core.music.provider.PersonalDailyPlaylistCapability
import com.lladlam.melox.core.music.provider.SearchCapability
import com.lladlam.melox.core.music.provider.UserLibraryCapability
import okhttp3.OkHttpClient

class KuwoProvider(
    context: Context,
    private val sessionProvider: () -> KuwoSession = { KuwoSession("", "", "") },
    httpClient: OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
) : MusicProvider,
    SearchCapability,
    PlaybackCapability,
    LyricsCapability,
    UserLibraryCapability,
    PersonalDailyPlaylistCapability,
    PlaylistCapability {
    override val source: MusicSource = MusicSource.Kuwo
    override val displayName: String = source.displayName
    override val capabilities: Set<MusicCapability> = setOf(
        MusicCapability.Search,
        MusicCapability.Playback,
        MusicCapability.Lyrics,
        MusicCapability.Library,
        MusicCapability.Playlists,
        MusicCapability.DailyRecommendations,
    )

    private val api = KuwoApiClient(httpClient, MediaStreamDurationProbe(context, httpClient)::durationMs)
    private val playlists = KuwoPlaylistClient(sessionProvider, httpClient)
    private val lyricsClient = KuwoLyricsClient(httpClient)

    override suspend fun searchSongs(
        query: String,
        page: Int,
        pageSize: Int,
    ): MusicPage<MusicTrack> = api.searchSongs(query, page, pageSize)

    override suspend fun resolvePlayback(
        track: MusicTrack,
        quality: AudioQualityTier,
    ): PlaybackResolution = api.resolvePlayback(track, quality)

    override suspend fun lyrics(track: MusicTrack): LyricsDocument = lyricsClient.lyrics(track)

    override suspend fun accountSummary(): MusicAccountSummary? = sessionProvider().takeIf(KuwoSession::isLoggedIn)?.let {
        MusicAccountSummary(source, it.userId, it.nickname.ifBlank { "酷我用户" }, subtitle = "手机号登录")
    }

    override suspend fun userPlaylists(page: Int, pageSize: Int): MusicPage<MusicPlaylistSummary> =
        playlists.userPlaylists(page, pageSize)

    override suspend fun personalDailyPlaylist(): MusicPlaylistSummary? =
        sessionProvider().takeIf(KuwoSession::isLoggedIn)?.let {
            MusicPlaylistSummary(
                id = MusicResourceId(source, "daily:${com.lladlam.melox.core.dailyhistory.MeloXDailyClock.todayKey()}"),
                title = "每日推荐",
                creatorName = displayName,
                isEditable = false,
            )
        }

    override suspend fun playlistDetail(
        playlist: MusicPlaylistSummary,
        page: Int,
        pageSize: Int,
    ): MusicPlaylistDetail = if (playlist.id.source == source && playlist.id.value.startsWith("daily:")) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            playlists.dailyPlaylistDetail(playlist)
        }
    } else {
        playlists.detail(playlist, page, pageSize)
    }
}
