package com.lladlam.melox.core.listening

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.lladlam.melox.core.recommendation.LocalRecommendationStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal data class ListeningTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumArtist: String = "",
    val artwork: String? = null,
)

internal data class ListeningRank(
    val title: String,
    val subtitle: String,
    val artwork: String?,
    val plays: Long,
    val track: ListeningTrack? = null,
)

internal data class ListeningSummary(
    val plays: Long,
    val durationMs: Long,
    val imported: Boolean,
    val rankings: ListeningRankings,
    val weekly: ListeningRankings,
    val days: Map<LocalDate, Long>,
    val hours: List<Long>,
)

internal data class ListeningRankings(
    val songs: List<ListeningRank>,
    val albums: List<ListeningRank>,
    val artists: List<ListeningRank>,
)

private data class ListeningTotal(val track: ListeningTrack, val plays: Long, val durationMs: Long, val weeklyPlays: Long)

internal object MeloXListeningStats {
    private val writer = Executors.newSingleThreadExecutor()
    private val revisions = MutableStateFlow(0L)
    val changes = revisions.asStateFlow()

    @Volatile private var helper: ListeningDatabase? = null

    private fun database(context: Context): ListeningDatabase =
        helper ?: synchronized(this) {
            helper ?: ListeningDatabase(context.applicationContext).also { helper = it }
        }

    fun prepare(context: Context) {
        val app = context.applicationContext
        writer.execute {
            runCatching { database(app).openWithHistory() }
                .onFailure { Log.w("MeloXListeningStats", "Could not load listening history", it) }
        }
    }

    fun saveArtwork(context: Context, trackId: String, artwork: String, replace: String?) {
        val app = context.applicationContext
        writer.execute {
            runCatching {
                database(app).openWithHistory().execSQL(
                    "UPDATE tracks SET artwork = ? WHERE id = ? AND COALESCE(artwork, '') = ?",
                    arrayOf(artwork, trackId, replace.orEmpty()),
                )
            }.onFailure { Log.w("MeloXListeningStats", "Could not store cover artwork", it) }
        }
    }

    fun record(context: Context, track: ListeningTrack, startMs: Long, durationMs: Long, newPlay: Boolean) {
        if (durationMs <= 0 && !newPlay) return
        val app = context.applicationContext
        val zone = ZoneId.systemDefault()
        writer.execute {
            runCatching {
                val db = database(app).openWithHistory()
                db.beginTransaction()
                try {
                    db.saveTrack(track)
                    var start = Instant.ofEpochMilli(startMs)
                    val end = start.plusMillis(durationMs)
                    var plays = if (newPlay) 1 else 0
                    do {
                        val local = start.atZone(zone)
                        val next = local.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant()
                        val until = if (next > start) minOf(end, next) else end
                        db.execSQL(
                            "INSERT INTO listening (track_id, day, hour, plays, duration) VALUES (?, ?, ?, ?, ?)",
                            arrayOf<Any>(track.id, local.toLocalDate().toString(), local.hour, plays,
                                until.toEpochMilli() - start.toEpochMilli()),
                        )
                        plays = 0
                        start = until
                    } while (start < end)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                revisions.value++
            }.onFailure { Log.w("MeloXListeningStats", "Could not record listening time", it) }
        }
    }

    suspend fun summary(context: Context): ListeningSummary = withContext(Dispatchers.IO) {
        val db = database(context).openWithHistory()
        val totals = mutableListOf<ListeningTotal>()
        val today = LocalDate.now()
        var imported = false
        db.rawQuery(
            """SELECT t.id, t.title, t.artist, t.album, t.album_artist, t.artwork,
                SUM(l.plays), SUM(l.duration), MAX(CASE WHEN l.hour = -1 THEN 1 ELSE 0 END),
                SUM(CASE WHEN l.day BETWEEN ? AND ? THEN l.plays ELSE 0 END)
                FROM tracks t JOIN listening l ON l.track_id = t.id GROUP BY t.id""",
            arrayOf(today.minusDays(6).toString(), today.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                totals += ListeningTotal(
                    ListeningTrack(cursor.getString(0), cursor.getString(1), cursor.getString(2),
                        cursor.getString(3), cursor.getString(4), cursor.getString(5)),
                    cursor.getLong(6), cursor.getLong(7), cursor.getLong(9),
                )
                imported = imported || cursor.getInt(8) == 1
            }
        }
        val days = linkedMapOf<LocalDate, Long>()
        db.rawQuery(
            "SELECT day, SUM(duration) FROM listening WHERE duration > 0 AND day BETWEEN ? AND ? GROUP BY day",
            arrayOf(today.minusDays(90).toString(), today.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) days[LocalDate.parse(cursor.getString(0))] = cursor.getLong(1)
        }
        val hours = MutableList(24) { 0L }
        db.rawQuery("SELECT hour, SUM(duration) FROM listening WHERE hour >= 0 GROUP BY hour", null).use { cursor ->
            while (cursor.moveToNext()) hours[cursor.getInt(0)] = cursor.getLong(1)
        }
        ListeningSummary(
            plays = totals.sumOf { it.plays },
            durationMs = totals.sumOf { it.durationMs },
            imported = imported,
            rankings = rank(totals),
            weekly = rank(totals.mapNotNull { item ->
                item.takeIf { it.weeklyPlays > 0 }?.copy(plays = item.weeklyPlays, durationMs = 0)
            }),
            days = days,
            hours = hours,
        )
    }

    private fun rank(totals: List<ListeningTotal>): ListeningRankings {
        val sorted = totals.sortedWith(compareByDescending<ListeningTotal> { it.plays }.thenByDescending { it.durationMs })
        val albums = linkedMapOf<Pair<String, String>, ListeningRank>()
        val artists = linkedMapOf<String, ListeningRank>()
        for ((track, plays) in sorted) {
            val artistNames = track.artist.split(" / ", "、").map(String::trim).filter(::knownName)
                .distinctBy { it.lowercase(Locale.ROOT) }
            for (artist in artistNames) {
                val key = artist.lowercase(Locale.ROOT)
                val old = artists[key]
                artists[key] = ListeningRank(old?.title ?: artist, "", old?.artwork ?: track.artwork, (old?.plays ?: 0) + plays)
            }
            if (knownName(track.album)) {
                val artist = track.albumArtist.takeIf(::knownName) ?: track.artist
                val key = track.album.lowercase(Locale.ROOT) to artist.lowercase(Locale.ROOT)
                val old = albums[key]
                albums[key] = ListeningRank(track.album, artist, old?.artwork ?: track.artwork, (old?.plays ?: 0) + plays)
            }
        }
        return ListeningRankings(
            songs = sorted.map { ListeningRank(it.track.title, it.track.artist, it.track.artwork, it.plays, it.track) },
            albums = albums.values.sortedByDescending { it.plays },
            artists = artists.values.sortedByDescending { it.plays },
        )
    }

    private fun knownName(value: String): Boolean =
        value.isNotBlank() && value !in setOf("未知", "未知歌手", "未知专辑", "—", "——", "-") &&
            !value.startsWith("unknown", ignoreCase = true)

    private class ListeningDatabase(private val context: Context) :
        SQLiteOpenHelper(context, "melox_listening_stats.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("""CREATE TABLE tracks (id TEXT PRIMARY KEY, title TEXT NOT NULL,
                artist TEXT NOT NULL, album TEXT NOT NULL, album_artist TEXT NOT NULL, artwork TEXT)""")
            db.execSQL("""CREATE TABLE listening (track_id TEXT NOT NULL, day TEXT NOT NULL,
                hour INTEGER NOT NULL, plays INTEGER NOT NULL, duration INTEGER NOT NULL)""")
            db.execSQL("CREATE INDEX listening_track ON listening(track_id)")
            db.execSQL("CREATE INDEX listening_day ON listening(day)")
            db.execSQL("CREATE TABLE migrated (history INTEGER PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

        @Synchronized fun openWithHistory(): SQLiteDatabase {
            val db = writableDatabase
            if (historyImported) return db
            if (db.rawQuery("SELECT 1 FROM migrated WHERE history = 1", null).use { it.moveToFirst() }) {
                historyImported = true
                return db
            }
            val history = LocalRecommendationStore.readFeatures(context)
            db.beginTransaction()
            try {
                for (track in history) {
                    if (track.trackKey.isBlank() || track.title.isBlank() || track.playCount <= 0 ||
                        track.trackKey.startsWith("podcast:", ignoreCase = true)) continue
                    db.saveTrack(ListeningTrack(track.trackKey, track.title, track.artist))
                    db.execSQL(
                        "INSERT INTO listening (track_id, day, hour, plays, duration) VALUES (?, '', -1, ?, 0)",
                        arrayOf<Any>(track.trackKey, track.playCount),
                    )
                }
                db.execSQL("INSERT INTO migrated (history) VALUES (1)")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            historyImported = true
            return db
        }

        private var historyImported = false
    }

    private fun SQLiteDatabase.saveTrack(track: ListeningTrack) {
        execSQL(
            "INSERT OR IGNORE INTO tracks (id, title, artist, album, album_artist, artwork) VALUES (?, ?, ?, ?, ?, ?)",
            arrayOf(track.id, track.title, track.artist, track.album, track.albumArtist, track.artwork),
        )
        execSQL(
            """UPDATE tracks SET title = ?, artist = COALESCE(NULLIF(?, ''), artist),
                album = COALESCE(NULLIF(?, ''), album), album_artist = COALESCE(NULLIF(?, ''), album_artist),
                artwork = COALESCE(?, artwork) WHERE id = ?""",
            arrayOf(track.title, track.artist, track.album, track.albumArtist, track.artwork, track.id),
        )
    }
}
