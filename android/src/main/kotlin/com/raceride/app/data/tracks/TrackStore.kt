package com.raceride.app.data.tracks

import android.content.Context
import com.raceride.shared.analysis.timing.SavedTrack
import com.raceride.shared.analysis.timing.TrackMatcher
import com.raceride.shared.format.Timing
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Saved tracks (timing lines by place), in a small JSON file. A recording near a saved track
 * reuses its lines; setting lines again near it updates that track instead of adding another.
 */
class TrackStore(context: Context) {
    private val file = File(context.filesDir, "tracks.json")
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val lock = Any()

    fun all(): List<SavedTrack> = synchronized(lock) {
        if (!file.isFile) emptyList()
        else runCatching { json.decodeFromString(ListSerializer(SavedTrack.serializer()), file.readText()) }.getOrDefault(emptyList())
    }

    fun nearest(lat: Double, lon: Double): SavedTrack? = TrackMatcher.nearest(all(), lat, lon)

    /** Saves [timing] for the track at its start/finish line: updates a track already there, else adds one. */
    fun save(name: String?, timing: Timing): SavedTrack? = synchronized(lock) {
        val sf = timing.startFinish ?: return null
        val c = com.raceride.shared.analysis.timing.TimingLines.center(sf)
        val tracks = all().toMutableList()
        val existing = TrackMatcher.nearest(tracks, c.lat, c.lon, radiusM = SAME_TRACK_M)
        val label = name?.takeIf { it.isNotBlank() } ?: existing?.name ?: "Track ${tracks.size + 1}"
        val t = SavedTrack(existing?.id ?: UUID.randomUUID().toString(), label, timing, System.currentTimeMillis())
        if (existing != null) tracks[tracks.indexOf(existing)] = t else tracks += t
        val tmp = File(file.parentFile, "tracks.json.tmp")
        tmp.writeText(json.encodeToString(ListSerializer(SavedTrack.serializer()), tracks))
        tmp.renameTo(file) || run { file.delete(); tmp.renameTo(file) }
        t
    }

    companion object {
        /** Lines placed within this distance of a saved track's start/finish belong to that track. */
        const val SAME_TRACK_M = 400.0
    }
}
