package com.example.workouttracker.db

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sessions", indices = [Index(value = ["healthConnectRecordId"], unique = true)])
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) 
    val id: Long = 0,
    val timestampIso: String,
    val exercise: String,
    val reps: Int,
    val durationSeconds: Float,
    val totalXp: Float,
    val syncedToNotion: Boolean = false,
    val isManual: Boolean = false,
    val syncedToHealthConnect: Boolean = false,
    val distanceMeters: Double = 0.0,
    val caloriesBurned: Double = 0.0,
    val loadKg: Double? = null,
    val effort: Int? = null,
    @ColumnInfo(defaultValue = "''") val workoutMode: String = "",
    @ColumnInfo(defaultValue = "''") val tags: String = "",
    @ColumnInfo(defaultValue = "''") val routeJson: String = "",
    @ColumnInfo(defaultValue = "''") val intervalsJson: String = "",
    val walkingSteps: Int? = null,
    val runningMeters: Double? = null,
    val healthConnectRecordId: String? = null,
    @ColumnInfo(defaultValue = "0") val pendingHealthMetrics: Int = 0
)

@Entity(tableName = "daily_progress")
data class DailyProgressEntity(
    @PrimaryKey val date: String, // YYYY-MM-DD
    val pushups: Int = 0,
    val squats: Int = 0,
    val plankSeconds: Int = 0,
    val bicepLeft: Int = 0,
    val bicepRight: Int = 0,
    val goalsMet: Boolean = false,
    val lastUpdatedIso: String
)

@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val id: Int = 1,
    val totalXp: Float = 0f,
    val name: String = "",
    val useCustomGoals: Boolean = false,
    val customPushGoal: Int = 10,
    val customSquatGoal: Int = 10,
    val customBicepGoal: Int = 60,
    val notionApiKey: String = "",
    val notionDbId: String = "",
    val mapsApiKey: String = ""
)

@Entity(tableName = "training_goals", indices = [Index(value = ["date", "metric"], unique = true)])
data class TrainingGoalEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val metric: String,
    val target: Int
)

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Update
    suspend fun update(session: SessionEntity)

    @Query("SELECT * FROM sessions ORDER BY id DESC")
    suspend fun getAll(): List<SessionEntity>

    @Query("SELECT * FROM sessions ORDER BY id DESC")
    fun observeSessions(): Flow<List<SessionEntity>>

    @Query("SELECT * FROM training_goals ORDER BY date, id")
    fun observeTrainingGoals(): Flow<List<TrainingGoalEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTrainingGoal(goal: TrainingGoalEntity)

    @Query("DELETE FROM training_goals WHERE id = :id")
    suspend fun deleteTrainingGoal(id: Long)

    @Query("SELECT * FROM sessions WHERE syncedToNotion = 0")
    suspend fun getUnsyncedSessions(): List<SessionEntity>

    @Query("UPDATE sessions SET syncedToNotion = 1 WHERE id IN (:ids)")
    suspend fun markSessionsSynced(ids: List<Long>)

    @Query("SELECT * FROM sessions WHERE (syncedToHealthConnect = 0 OR pendingHealthMetrics != 0) AND LOWER(exercise) != 'steps' AND LOWER(exercise) NOT LIKE 'achievement:%'")
    suspend fun getUnsyncedToHealthConnect(): List<SessionEntity>

    @Query("UPDATE sessions SET syncedToHealthConnect = 1, pendingHealthMetrics = :pending WHERE id = :id")
    suspend fun markSessionSyncedToHealthConnect(id: Long, pending: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(sessions: List<SessionEntity>)

    @Query("SELECT id FROM sessions WHERE timestampIso = :timestamp AND exercise = :exercise AND isManual = 0 LIMIT 1")
    suspend fun getSavedCardioId(timestamp: String, exercise: String): Long?

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getById(id: Long): SessionEntity?

    @Query("SELECT * FROM sessions WHERE LOWER(exercise) = 'steps' AND substr(timestampIso, 1, 10) = :date ORDER BY id DESC LIMIT 1")
    suspend fun getStepSessionForDate(date: String): SessionEntity?

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM sessions")
    suspend fun deleteAllSessions()

    @Query("SELECT COUNT(*) FROM sessions")
    suspend fun getCount(): Int

    @Query("SELECT SUM(reps) FROM sessions WHERE exercise = :exercise")
    suspend fun getTotalRepsForExercise(exercise: String): Int?

    @Query("SELECT SUM(totalXp) FROM sessions")
    suspend fun getTotalXp(): Float?

    @Query("SELECT MAX(reps) FROM sessions WHERE exercise = :exercise COLLATE NOCASE")
    suspend fun getBestSetForExercise(exercise: String): Int?

    @Query("""
        SELECT MAX(CASE WHEN reps > 0 THEN reps ELSE durationSeconds END) FROM sessions
        WHERE REPLACE(LOWER(exercise), '_', ' ') = REPLACE(LOWER(:exercise), '_', ' ')
    """)
    suspend fun getBestHoldSeconds(exercise: String): Float?

    @Query("SELECT SUM(totalXp) FROM sessions WHERE timestampIso >= :startDate AND timestampIso <= :endDate")
    suspend fun getXpSumBetween(startDate: String, endDate: String): Float?

    // Daily progress
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertDaily(progress: List<DailyProgressEntity>)

    @Query("SELECT * FROM daily_progress WHERE date = :date")
    suspend fun getDaily(date: String): DailyProgressEntity?

    @Query("SELECT * FROM daily_progress ORDER BY date DESC LIMIT :limit")
    suspend fun getRecentDaily(limit: Int): List<DailyProgressEntity>

    @Query("DELETE FROM daily_progress")
    suspend fun deleteAllDailyProgress()

    // User profile
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: UserProfileEntity)

    @Query("SELECT * FROM user_profile WHERE id = 1")
    suspend fun getProfile(): UserProfileEntity?
}

@Database(
    entities = [SessionEntity::class, DailyProgressEntity::class, UserProfileEntity::class, TrainingGoalEntity::class],
    version = 13,
    exportSchema = false
)
abstract class SessionDatabase : RoomDatabase() {
    abstract fun sessionDao(): SessionDao

    companion object {
        @Volatile
        private var INSTANCE: SessionDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1,2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS daily_progress (date TEXT NOT NULL PRIMARY KEY, pushups INTEGER NOT NULL DEFAULT 0, squats INTEGER NOT NULL DEFAULT 0, plankSeconds INTEGER NOT NULL DEFAULT 0, goalsMet INTEGER NOT NULL DEFAULT 0, lastUpdatedIso TEXT NOT NULL)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2,3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS user_profile (id INTEGER NOT NULL PRIMARY KEY, totalXp INTEGER NOT NULL DEFAULT 0)")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3,4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN name TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4,5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_progress ADD COLUMN bicepLeft INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE daily_progress ADD COLUMN bicepRight INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5,6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE sessions_new (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestampIso TEXT NOT NULL, exercise TEXT NOT NULL, reps INTEGER NOT NULL, durationSeconds REAL NOT NULL, totalXp REAL NOT NULL)")
                db.execSQL("INSERT INTO sessions_new (id, timestampIso, exercise, reps, durationSeconds, totalXp) SELECT id, timestampIso, exercise, reps, durationSeconds, CAST(totalXp AS REAL) FROM sessions")
                db.execSQL("DROP TABLE sessions")
                db.execSQL("ALTER TABLE sessions_new RENAME TO sessions")

                db.execSQL("CREATE TABLE user_profile_new (id INTEGER PRIMARY KEY NOT NULL, totalXp REAL NOT NULL DEFAULT 0.0, name TEXT NOT NULL DEFAULT '', useCustomGoals INTEGER NOT NULL DEFAULT 0, customPushGoal INTEGER NOT NULL DEFAULT 10, customSquatGoal INTEGER NOT NULL DEFAULT 10, customBicepGoal INTEGER NOT NULL DEFAULT 60)")
                db.execSQL("INSERT INTO user_profile_new (id, totalXp, name) SELECT id, CAST(totalXp AS REAL), name FROM user_profile")
                db.execSQL("DROP TABLE user_profile")
                db.execSQL("ALTER TABLE user_profile_new RENAME TO user_profile")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6,7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN syncedToNotion INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN notionApiKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE user_profile ADD COLUMN notionDbId TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7,8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN isManual INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8,9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN syncedToHealthConnect INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN distanceMeters REAL NOT NULL DEFAULT 0.0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN caloriesBurned REAL NOT NULL DEFAULT 0.0")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(user_profile)")
                var hasMapsApiKey = false
                while (cursor.moveToNext()) {
                    val nameIndex = cursor.getColumnIndex("name")
                    if (nameIndex != -1 && cursor.getString(nameIndex) == "mapsApiKey") {
                        hasMapsApiKey = true
                        break
                    }
                }
                cursor.close()
                if (!hasMapsApiKey) {
                    db.execSQL("ALTER TABLE user_profile ADD COLUMN mapsApiKey TEXT NOT NULL DEFAULT ''")
                }
            }
        }

        private val MIGRATION_9_11 = object : Migration(9, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_9_10.migrate(db)
                MIGRATION_10_11.migrate(db)
            }
        }

        internal val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN loadKg REAL")
                db.execSQL("ALTER TABLE sessions ADD COLUMN effort INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN workoutMode TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN routeJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN intervalsJson TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE sessions ADD COLUMN walkingSteps INTEGER")
                db.execSQL("ALTER TABLE sessions ADD COLUMN runningMeters REAL")
                db.execSQL("CREATE TABLE IF NOT EXISTS training_goals (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, date TEXT NOT NULL, metric TEXT NOT NULL, target INTEGER NOT NULL)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_training_goals_date_metric ON training_goals(date, metric)")
            }
        }

        internal val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN healthConnectRecordId TEXT")
                db.execSQL("ALTER TABLE sessions ADD COLUMN pendingHealthMetrics INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_sessions_healthConnectRecordId ON sessions(healthConnectRecordId)")
            }
        }

        fun getInstance(context: Context): SessionDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    SessionDatabase::class.java,
                    "session_database"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_9_11, MIGRATION_11_12, MIGRATION_12_13)
                 .fallbackToDestructiveMigration()
                 .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
