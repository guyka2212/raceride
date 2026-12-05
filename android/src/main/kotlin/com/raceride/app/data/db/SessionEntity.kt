package com.raceride.app.data.db

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.raceride.app.domain.SessionInfo
import com.raceride.app.domain.VehicleType
import kotlinx.coroutines.flow.Flow

/** Index row. Rebuilt from the .rrdf files whenever they change, so it can always be thrown away. */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey val id: String,
    val path: String,
    val type: String,
    val startEpochMs: Long,
    val timeZone: String?,
    val title: String?,
    val trackName: String?,
    val vehicleName: String?,
    val durationNs: Long,
    val distanceM: Double?,
    val maxSpeedMps: Double?,
    val lapCount: Int?,
    val bestLapNs: Long?,
    val jumpCount: Int?,
    val finalized: Boolean,
    val damaged: Boolean,
    val simulated: Boolean,
    val fileSize: Long,
    val fileModified: Long,
) {
    fun toDomain() = SessionInfo(
        id, path, VehicleType.fromRrdf(type), startEpochMs, timeZone, title, trackName, vehicleName, durationNs,
        distanceM, maxSpeedMps, lapCount, bestLapNs, jumpCount, finalized, damaged, simulated, fileSize,
    )
}

@Dao
interface SessionDao {
    @Query("SELECT * FROM sessions ORDER BY startEpochMs DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM sessions")
    suspend fun all(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun byId(id: String): SessionEntity?

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observe(id: String): Flow<SessionEntity?>

    @Upsert
    suspend fun upsert(entity: SessionEntity)

    @Query("DELETE FROM sessions WHERE path = :path")
    suspend fun deleteByPath(path: String)
}

@Database(entities = [SessionEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
}
