package com.raceride.desktop.domain

import kotlinx.serialization.Serializable
import java.time.OffsetDateTime

/** One session as shown in the library table. Built from the file's metadata and cached in the library index. */
@Serializable
data class LibraryEntry(
    val path: String,
    val sessionId: String,
    val type: String,
    /** ISO-8601 with the offset of where it was recorded. */
    val startTime: String,
    val trackName: String? = null,
    val vehicleName: String? = null,
    val title: String? = null,
    val durationNs: Long = 0,
    val distanceM: Double? = null,
    val maxSpeedMps: Double? = null,
    val lapCount: Int? = null,
    val simulated: Boolean = false,
    val finalized: Boolean = true,
    val damaged: Boolean = false,
    val sizeBytes: Long = 0,
) {
    val start: OffsetDateTime? get() = runCatching { OffsetDateTime.parse(startTime) }.getOrNull()
    val isKarting: Boolean get() = type == "karting"

    /** Title if renamed, else the track name, else the vehicle type. */
    val displayName: String
        get() = title?.takeIf { it.isNotBlank() } ?: trackName?.takeIf { it.isNotBlank() }
            ?: if (isKarting) "Karting" else "Dirt bike"
}
