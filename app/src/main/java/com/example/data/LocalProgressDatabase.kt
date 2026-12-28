package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "user_progress")
data class UserProgressEntity(
    @PrimaryKey val id: Int = 1,
    val highestUnlockedStage: Int = 1,
    val completedStageIdsCsv: String = "",
    val unlockedBadgeIdsCsv: String = "",
    val currentStreak: Int = 0,
    val bestStreak: Int = 0,
    val totalUnlocks: Int = 0,
    val totalAttempts: Int = 0,
    val hapticEnabled: Boolean = true,
    val continuousVibrationEnabled: Boolean = false,
    val hapticHintMode: String = HapticHintMode.FREQUENCY_GUIDE.name,
    val furiganaEnabled: Boolean = true,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "stage_records")
data class StageRecordEntity(
    @PrimaryKey val stageId: String,
    val stageNumber: Int,
    val grammarPoint: String,
    val attempts: Int,
    val perfectUnlock: Boolean,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

@Dao
interface ProgressDao {
    @Query("SELECT * FROM user_progress WHERE id = 1 LIMIT 1")
    fun observeUserProgress(): Flow<UserProgressEntity?>

    @Query("SELECT * FROM user_progress WHERE id = 1 LIMIT 1")
    suspend fun getUserProgressOnce(): UserProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserProgress(entity: UserProgressEntity)

    @Query("SELECT * FROM stage_records ORDER BY stageNumber ASC")
    fun observeStageRecords(): Flow<List<StageRecordEntity>>

    @Query("SELECT * FROM stage_records WHERE stageId = :stageId LIMIT 1")
    suspend fun getStageRecordOnce(stageId: String): StageRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStageRecord(record: StageRecordEntity)

    @Query("DELETE FROM stage_records")
    suspend fun clearStageRecords()
}

@Database(
    entities = [UserProgressEntity::class, StageRecordEntity::class],
    version = 2,
    exportSchema = false
)
abstract class KagiDatabase : RoomDatabase() {
    abstract fun progressDao(): ProgressDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE user_progress ADD COLUMN continuousVibrationEnabled INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        @Volatile
        private var INSTANCE: KagiDatabase? = null

        fun getInstance(context: Context): KagiDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    KagiDatabase::class.java,
                    "kagi_grammar_offline.db"
                ).addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
