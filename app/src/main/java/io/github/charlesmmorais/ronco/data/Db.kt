package io.github.charlesmmorais.ronco.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "trips")
data class TripEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long,
    val distanceKm: Double,
    val fuelLiters: Double,
    val kmPerLiter: Double?,
    val avgSpeed: Double,
    val maxSpeed: Double,
    val idleSeconds: Double,
    val maxCoolant: Double,
    val ethanolShare: Double,
    val simulated: Boolean,
)

/** Histórico de códigos: quando apareceu pela primeira vez, última leitura e quando foi apagado. */
@Entity(tableName = "dtc_events", indices = [Index(value = ["code", "kind", "clearedAt"])])
data class DtcEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val code: String,
    val kind: String,
    val firstSeen: Long,
    val lastSeen: Long,
    val clearedAt: Long? = null,
)

@Entity(tableName = "baselines", primaryKeys = ["profileId", "key"])
data class BaselineEntity(val profileId: String, val key: String, val n: Long, val mean: Double, val m2: Double)

@Entity(tableName = "custom_pids")
data class CustomPidEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val key: String,
    val name: String,
    val unit: String,
    val header: String?,
    val command: String,
    val formula: String,
    val min: Double,
    val max: Double,
)

@Dao
interface TripDao {
    @Insert suspend fun insert(t: TripEntity): Long
    @Query("SELECT * FROM trips ORDER BY startedAt DESC") fun all(): Flow<List<TripEntity>>
    @Query("SELECT * FROM trips ORDER BY startedAt DESC LIMIT :n") suspend fun recent(n: Int): List<TripEntity>
    @Query("DELETE FROM trips WHERE id = :id") suspend fun delete(id: Long)
}

@Dao
interface DtcEventDao {
    @Query("SELECT * FROM dtc_events WHERE code = :code AND kind = :kind AND clearedAt IS NULL LIMIT 1")
    suspend fun open(code: String, kind: String): DtcEventEntity?
    @Insert suspend fun insert(e: DtcEventEntity): Long
    @Update suspend fun update(e: DtcEventEntity)
    @Query("UPDATE dtc_events SET clearedAt = :t WHERE clearedAt IS NULL") suspend fun clearAll(t: Long)
    @Query("SELECT * FROM dtc_events ORDER BY lastSeen DESC LIMIT 100") fun all(): Flow<List<DtcEventEntity>>
    @Query("SELECT * FROM dtc_events ORDER BY lastSeen DESC LIMIT 100") suspend fun recent(): List<DtcEventEntity>
}

@Dao
interface BaselineDao {
    @Query("SELECT * FROM baselines WHERE profileId = :p") suspend fun forProfile(p: String): List<BaselineEntity>
    @Upsert suspend fun upsert(list: List<BaselineEntity>)
    @Query("DELETE FROM baselines WHERE profileId = :p") suspend fun reset(p: String)
}

@Dao
interface CustomPidDao {
    @Query("SELECT * FROM custom_pids ORDER BY name") fun all(): Flow<List<CustomPidEntity>>
    @Query("SELECT * FROM custom_pids") suspend fun list(): List<CustomPidEntity>
    @Upsert suspend fun upsert(p: CustomPidEntity)
    @Delete suspend fun delete(p: CustomPidEntity)
}

@Database(
    entities = [TripEntity::class, DtcEventEntity::class, BaselineEntity::class, CustomPidEntity::class],
    version = 1, exportSchema = true
)
abstract class RoncoDb : RoomDatabase() {
    abstract fun trips(): TripDao
    abstract fun dtcEvents(): DtcEventDao
    abstract fun baselines(): BaselineDao
    abstract fun customPids(): CustomPidDao

    companion object {
        fun create(ctx: Context) = Room.databaseBuilder(ctx, RoncoDb::class.java, "ronco.db").build()
    }
}
