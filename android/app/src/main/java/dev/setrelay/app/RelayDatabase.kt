package dev.setrelay.app

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update

@Entity(tableName = "bootstrap")
internal data class CacheRow(@PrimaryKey val id: Int = 1, val raw: String)

@Entity(tableName = "sessions", indices = [Index("state")])
internal data class SessionRow(
    @PrimaryKey val uuid: String,
    val date: String,
    val workoutId: String,
    val snapshot: String,
    val state: String = DRAFT,
    val completedAt: String? = null,
    val payload: String? = null,
    val setTarget: Int? = null,
)

@Entity(
    tableName = "exercise_entries",
    foreignKeys = [ForeignKey(
        entity = SessionRow::class,
        parentColumns = ["uuid"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["sessionId", "position"], unique = true)],
)
internal data class ExerciseRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val position: Int,
    val exerciseId: String,
    val name: String,
    val loadType: String,
    val plannedExerciseId: String?,
    val plannedSlot: Int?,
    val skipped: Boolean = false,
)

@Entity(
    tableName = "working_sets",
    primaryKeys = ["exerciseId", "position"],
    foreignKeys = [ForeignKey(
        entity = ExerciseRow::class,
        parentColumns = ["id"],
        childColumns = ["exerciseId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
internal data class SetRow(
    val exerciseId: Long,
    val position: Int,
    val reps: Int,
    val loadType: String,
    val kg: String?,
) {
    fun value() = WorkingSet(reps, loadType, kg)
}

@Dao
internal interface RelayDao {
    @Query("SELECT * FROM bootstrap WHERE id = 1")
    suspend fun cache(): CacheRow?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putCache(row: CacheRow)

    @Query("DELETE FROM bootstrap WHERE id = 1")
    suspend fun clearCache()

    @Insert
    suspend fun insertSession(row: SessionRow)

    @Update
    suspend fun updateSession(row: SessionRow)

    @Query("SELECT * FROM sessions WHERE uuid = :id")
    suspend fun session(id: String): SessionRow?

    @Query("SELECT * FROM sessions WHERE state = 'draft' LIMIT 1")
    suspend fun draft(): SessionRow?

    @Query("SELECT * FROM sessions WHERE state <> 'draft' ORDER BY date DESC, completedAt DESC, uuid DESC")
    suspend fun history(): List<SessionRow>

    @Query("SELECT * FROM sessions WHERE state IN ('pending', 'frozen') ORDER BY date, completedAt, uuid")
    suspend fun queue(): List<SessionRow>

    @Insert
    suspend fun insertExercises(rows: List<ExerciseRow>)

    @Update
    suspend fun updateExercise(row: ExerciseRow)

    @Query("SELECT * FROM exercise_entries WHERE id = :id")
    suspend fun exercise(id: Long): ExerciseRow?

    @Query("SELECT * FROM exercise_entries WHERE sessionId = :id ORDER BY position")
    suspend fun exercises(id: String): List<ExerciseRow>

    @Query("SELECT * FROM working_sets WHERE exerciseId = :id ORDER BY position")
    suspend fun sets(id: Long): List<SetRow>

    @Insert
    suspend fun insertSet(row: SetRow)

    @Update
    suspend fun updateSet(row: SetRow)

    @Query("DELETE FROM working_sets WHERE exerciseId = :id AND position = :position")
    suspend fun deleteSet(id: Long, position: Int)

    @Query("DELETE FROM sessions WHERE uuid = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM sessions")
    suspend fun deleteSessions()
}

@Database(
    entities = [CacheRow::class, SessionRow::class, ExerciseRow::class, SetRow::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
internal abstract class RelayDatabase : RoomDatabase() {
    abstract fun dao(): RelayDao

    companion object {
        fun open(context: Context): RelayDatabase =
            Room.databaseBuilder(context.applicationContext, RelayDatabase::class.java, "setrelay.db").build()
    }
}
