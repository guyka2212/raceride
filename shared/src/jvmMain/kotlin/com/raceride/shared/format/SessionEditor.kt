package com.raceride.shared.format

import com.raceride.shared.io.FileSink
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.io.File

/**
 * Edits a finished .rrdf file in place by appending a metadata patch (the recorded data is never
 * rewritten). Used by both apps when the user renames a session or sets timing lines afterwards.
 */
object SessionEditor {
    fun patch(file: File, patch: JsonObject) {
        FileSink(file).use { sink ->
            val w = RrdfWriter.resume(sink)
            w.patchMetadata(patch)
            w.finish()
        }
    }

    /** New timing lines plus the summary recomputed with them (laps, best lap). */
    fun timingPatch(timing: Timing, summary: SessionSummary): JsonObject = buildJsonObject {
        put("timing", RrdfJson.encodeToJsonElement(Timing.serializer(), timing))
        put("summary", RrdfJson.encodeToJsonElement(SessionSummary.serializer(), summary))
    }

    fun setTiming(file: File, timing: Timing, summary: SessionSummary) = patch(file, timingPatch(timing, summary))
}
