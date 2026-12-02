package com.lladlam.melox.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NeteasePlaylistWriteSpecTest {
    @Test
    fun createSpecNormalizesNameAndPrivacy() {
        assertEquals(NeteasePlaylistCreateSpec("旅行", 0), neteasePlaylistCreateSpec("  旅行  ", false))
        assertEquals(NeteasePlaylistCreateSpec("私人", 10), neteasePlaylistCreateSpec("私人", true))
        assertThrows(IllegalArgumentException::class.java) { neteasePlaylistCreateSpec("   ", false) }
    }

    @Test
    fun mutationSpecAllowsOnlyValidAddOrDelete() {
        assertEquals(NeteasePlaylistMutationSpec(12L, 34L, "add"), neteasePlaylistMutationSpec(12L, 34L, "add"))
        assertEquals(NeteasePlaylistMutationSpec(12L, 34L, "del"), neteasePlaylistMutationSpec(12L, 34L, "del"))
        assertThrows(IllegalArgumentException::class.java) { neteasePlaylistMutationSpec(0L, 34L, "add") }
        assertThrows(IllegalArgumentException::class.java) { neteasePlaylistMutationSpec(12L, 34L, "replace") }
    }

    @Test
    fun playlistAddWritesOnceAndWaitsForTheSongToAppearInTheServerRead() = runBlocking {
        val requests = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val path = request.url.encodedPath
            requests += path
            val body = when (requests.size) {
                1 -> "{\"code\":200,\"body\":{\"code\":200}}"
                2 -> "{\"code\":200,\"playlist\":{\"id\":34,\"trackCount\":0,\"trackIds\":[]}}"
                else -> "{\"code\":200,\"playlist\":{\"id\":34,\"trackCount\":1,\"trackIds\":[{\"id\":12}]}}"
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()

        NeteaseMusicOperationsClient(cookieProvider = { "MUSIC_U=test-session" }, httpClient = client)
            .addSongToPlaylist(songId = 12L, playlistId = 34L)

        assertEquals(
            listOf("/weapi/playlist/manipulate/tracks", "/eapi/v6/playlist/detail", "/eapi/v6/playlist/detail"),
            requests,
        )
    }
}
