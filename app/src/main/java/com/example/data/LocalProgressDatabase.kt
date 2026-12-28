package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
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

@Entity(tableName = "curriculum_meta")
data class CurriculumMetaEntity(
    @PrimaryKey val id: Int = 1,
    val syncedVersion: Int = 0,
    val lastCheckedAtMillis: Long = 0L,
    val lastSyncedAtMillis: Long = 0L
)

@Entity(tableName = "cached_packs")
data class CachedPackEntity(
    @PrimaryKey val packId: String,
    val title: String,
    val version: Int,
    val sourceName: String,
    val jlptLevelsCsv: String,
    val questionCount: Int,
    val publishedAtMillis: Long,
    val updatedAtMillis: Long,
    val origin: String = CurriculumPackOrigin.PUBLIC_CLOUD.name
)

@Entity(
    tableName = "cached_stages",
    indices = [Index(value = ["packId"])]
)
data class CachedStageEntity(
    @PrimaryKey val id: String,
    val packId: String,
    val stageNumber: Int,
    val jlptLevel: String,
    val questionType: String,
    val category: String,
    val grammarPoint: String,
    val sentenceBefore: String,
    val sentenceAfter: String,
    val furiganaHint: String,
    val translationZh: String,
    val optionsJson: String,
    val correctOptionIndex: Int,
    val explanationZh: String,
    val sourceTitle: String,
    val sourceUrl: String,
    val sortOrder: Int
)

@Dao
interface ProgressDao {
    @Query("SELECT * FROM user_progress WHERE id = 1 LIMIT 1")
    fun observeUserProgress(): Flow<UserProgressEntity?>

    @Query("SELECT * FROM user_progress WHERE id = 1 LIMIT 1")
    suspend fun getUserProgressOnce(): UserProgressEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUserProgress(entity: UserProgressEntity)

    @Query("SELECT * FROM stage_records ORDER BY stageNumber ASC, stageId ASC")
    fun observeStageRecords(): Flow<List<StageRecordEntity>>

    @Query("SELECT * FROM stage_records ORDER BY stageNumber ASC, stageId ASC")
    suspend fun getAllStageRecordsOnce(): List<StageRecordEntity>

    @Query("SELECT * FROM stage_records WHERE stageId = :stageId LIMIT 1")
    suspend fun getStageRecordOnce(stageId: String): StageRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStageRecord(record: StageRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStageRecords(records: List<StageRecordEntity>)

    @Query("DELETE FROM stage_records")
    suspend fun clearStageRecords()
}

@Dao
interface CurriculumDao {
    @Query("SELECT * FROM curriculum_meta WHERE id = 1 LIMIT 1")
    fun observeMeta(): Flow<CurriculumMetaEntity?>

    @Query("SELECT * FROM curriculum_meta WHERE id = 1 LIMIT 1")
    suspend fun getMetaOnce(): CurriculumMetaEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMeta(meta: CurriculumMetaEntity)

    @Query("SELECT * FROM cached_packs ORDER BY publishedAtMillis DESC, updatedAtMillis DESC, packId ASC")
    fun observePacks(): Flow<List<CachedPackEntity>>

    @Query("SELECT * FROM cached_packs ORDER BY publishedAtMillis DESC, updatedAtMillis DESC, packId ASC")
    suspend fun getPacksOnce(): List<CachedPackEntity>

    @Query("SELECT * FROM cached_packs WHERE origin = :origin ORDER BY publishedAtMillis DESC, updatedAtMillis DESC, packId ASC")
    suspend fun getPacksByOriginOnce(origin: String): List<CachedPackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPack(pack: CachedPackEntity)

    @Query("DELETE FROM cached_packs WHERE packId = :packId")
    suspend fun deletePackById(packId: String)

    @Query("DELETE FROM cached_packs WHERE origin = :origin AND packId NOT IN (:validPackIds)")
    suspend fun deletePacksByOriginNotIn(origin: String, validPackIds: List<String>)

    @Query("DELETE FROM cached_packs WHERE origin = :origin")
    suspend fun deleteAllPacksByOrigin(origin: String)

    @Query("DELETE FROM cached_packs WHERE packId NOT IN (:validPackIds)")
    suspend fun deletePacksNotIn(validPackIds: List<String>)

    @Query("DELETE FROM cached_packs")
    suspend fun clearPacks()

    @Query("SELECT * FROM cached_stages ORDER BY packId ASC, sortOrder ASC, stageNumber ASC")
    fun observeAllStages(): Flow<List<CachedStageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStages(stages: List<CachedStageEntity>)

    @Query("DELETE FROM cached_stages WHERE packId = :packId")
    suspend fun deleteStagesForPack(packId: String)

    @Query("DELETE FROM cached_stages WHERE packId IN (SELECT packId FROM cached_packs WHERE origin = :origin) AND packId NOT IN (:validPackIds)")
    suspend fun deleteStagesByOriginNotIn(origin: String, validPackIds: List<String>)

    @Query("DELETE FROM cached_stages WHERE packId IN (SELECT packId FROM cached_packs WHERE origin = :origin)")
    suspend fun deleteStagesByOrigin(origin: String)

    @Query("DELETE FROM cached_stages WHERE packId NOT IN (:validPackIds)")
    suspend fun deleteStagesNotInPacks(validPackIds: List<String>)

    @Query("DELETE FROM cached_stages")
    suspend fun clearStages()

    @Transaction
    suspend fun replacePackWithStages(pack: CachedPackEntity, stages: List<CachedStageEntity>) {
        upsertPack(pack)
        deleteStagesForPack(pack.packId)
        if (stages.isNotEmpty()) {
            upsertStages(stages)
        }
    }

    @Transaction
    suspend fun deletePackWithStages(packId: String) {
        deleteStagesForPack(packId)
        deletePackById(packId)
    }

    @Transaction
    suspend fun pruneRemovedPacksByOrigin(origin: String, validPackIds: List<String>) {
        if (validPackIds.isEmpty()) {
            deleteStagesByOrigin(origin)
            deleteAllPacksByOrigin(origin)
        } else {
            deleteStagesByOriginNotIn(origin, validPackIds)
            deletePacksByOriginNotIn(origin, validPackIds)
        }
    }

    @Transaction
    suspend fun pruneRemovedPacks(validPackIds: List<String>) {
        if (validPackIds.isEmpty()) {
            clearStages()
            clearPacks()
        } else {
            deleteStagesNotInPacks(validPackIds)
            deletePacksNotIn(validPackIds)
        }
    }
}

@Database(
    entities = [
        UserProgressEntity::class,
        StageRecordEntity::class,
        CurriculumMetaEntity::class,
        CachedPackEntity::class,
        CachedStageEntity::class
    ],
    version = 4,
    exportSchema = false
)
abstract class KagiDatabase : RoomDatabase() {
    abstract fun progressDao(): ProgressDao
    abstract fun curriculumDao(): CurriculumDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE user_progress ADD COLUMN continuousVibrationEnabled INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `curriculum_meta` (
                        `id` INTEGER NOT NULL,
                        `syncedVersion` INTEGER NOT NULL,
                        `lastCheckedAtMillis` INTEGER NOT NULL,
                        `lastSyncedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_packs` (
                        `packId` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `version` INTEGER NOT NULL,
                        `sourceName` TEXT NOT NULL,
                        `jlptLevelsCsv` TEXT NOT NULL,
                        `questionCount` INTEGER NOT NULL,
                        `publishedAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`packId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cached_stages` (
                        `id` TEXT NOT NULL,
                        `packId` TEXT NOT NULL,
                        `stageNumber` INTEGER NOT NULL,
                        `jlptLevel` TEXT NOT NULL,
                        `questionType` TEXT NOT NULL,
                        `category` TEXT NOT NULL,
                        `grammarPoint` TEXT NOT NULL,
                        `sentenceBefore` TEXT NOT NULL,
                        `sentenceAfter` TEXT NOT NULL,
                        `furiganaHint` TEXT NOT NULL,
                        `translationZh` TEXT NOT NULL,
                        `optionsJson` TEXT NOT NULL,
                        `correctOptionIndex` INTEGER NOT NULL,
                        `explanationZh` TEXT NOT NULL,
                        `sourceTitle` TEXT NOT NULL,
                        `sourceUrl` TEXT NOT NULL,
                        `sortOrder` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cached_stages_packId` ON `cached_stages` (`packId`)"
                )
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE cached_packs ADD COLUMN origin TEXT NOT NULL DEFAULT 'PUBLIC_CLOUD'"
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
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
