package com.example.data

import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

sealed class CurriculumSyncResult {
    data class Updated(val version: Int, val downloadedPacks: Int, val totalCachedStages: Int) : CurriculumSyncResult()
    data class UpToDate(val version: Int, val cachedPacks: Int) : CurriculumSyncResult()
    data object NoRemoteCatalog : CurriculumSyncResult()
    data class OfflineOrError(val message: String) : CurriculumSyncResult()
}

private data class RemoteMetaPackSummary(
    val packId: String,
    val title: String,
    val jlptLevels: List<JlptLevel>,
    val questionCount: Int,
    val updatedAtMillis: Long
)

class CurriculumSyncRepository(
    private val curriculumDao: CurriculumDao,
    private val db: FirebaseFirestore?
) {

    constructor(context: Context) : this(
        curriculumDao = KagiDatabase.getInstance(context).curriculumDao(),
        db = FirestoreProvider.getDatabase(context)
    )

    fun observeSyncMeta(): Flow<CurriculumSyncMeta> =
        curriculumDao.observeMeta().map { entity ->
            if (entity == null) {
                CurriculumSyncMeta()
            } else {
                CurriculumSyncMeta(
                    syncedVersion = entity.syncedVersion,
                    lastCheckedAtMillis = entity.lastCheckedAtMillis,
                    lastSyncedAtMillis = entity.lastSyncedAtMillis
                )
            }
        }

    fun observeAllPacks(): Flow<List<CurriculumPack>> =
        curriculumDao.observePacks().map { cached ->
            buildList {
                add(GrammarCurriculum.builtinPack)
                addAll(cached.map { it.toDomain() })
            }
        }

    fun observeAllStages(): Flow<List<GrammarStage>> =
        curriculumDao.observeAllStages().map { cached ->
            buildList {
                addAll(GrammarCurriculum.stages)
                addAll(cached.mapNotNull { it.toDomainOrNull() })
            }
        }

    suspend fun checkAndSyncCurriculum(forceRefresh: Boolean = false): CurriculumSyncResult {
        val firestore = db ?: return CurriculumSyncResult.OfflineOrError("目前為純離線模式，使用本機題庫與快取。")
        val metaPath = "curriculumMeta/current"
        val nowMillis = System.currentTimeMillis()

        return try {
            val metaSnapshot = firestore.collection("curriculumMeta").document("current").get().await()
            val localMeta = curriculumDao.getMetaOnce() ?: CurriculumMetaEntity()
            val localPacksById = curriculumDao.getPacksOnce().associateBy { it.packId }

            if (!metaSnapshot.exists()) {
                curriculumDao.upsertMeta(localMeta.copy(lastCheckedAtMillis = nowMillis))
                return CurriculumSyncResult.NoRemoteCatalog
            }

            val metaData = metaSnapshot.data.orEmpty()
            val remoteVersion = (metaData["version"] as? Number)?.toInt() ?: 0
            val remotePackSummaries = parseMetaPacks(metaData["packs"])
            val remotePackIds = remotePackSummaries.map { it.packId }

            val packsNeedingDownload = remotePackSummaries.filter { summary ->
                val local = localPacksById[summary.packId]
                forceRefresh ||
                    local == null ||
                    remoteVersion > localMeta.syncedVersion ||
                    (summary.updatedAtMillis > 0L && summary.updatedAtMillis > local.updatedAtMillis)
            }

            if (!forceRefresh &&
                remoteVersion <= localMeta.syncedVersion &&
                packsNeedingDownload.isEmpty() &&
                localPacksById.keys == remotePackIds.toSet()
            ) {
                curriculumDao.upsertMeta(localMeta.copy(lastCheckedAtMillis = nowMillis))
                return CurriculumSyncResult.UpToDate(
                    version = localMeta.syncedVersion,
                    cachedPacks = localPacksById.size
                )
            }

            var downloadedCount = 0
            var totalDownloadedStages = 0

            for (summary in packsNeedingDownload) {
                val packPath = "curriculumPacks/${summary.packId}"
                try {
                    val packSnap = firestore.collection("curriculumPacks").document(summary.packId).get().await()
                    if (!packSnap.exists()) continue

                    val parsed = parsePackDocument(packSnap, summary) ?: continue
                    curriculumDao.replacePackWithStages(parsed.first, parsed.second)
                    downloadedCount++
                    totalDownloadedStages += parsed.second.size
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is FirebaseFirestoreException) {
                        handleFirestoreError(e, OperationType.GET, packPath)
                    } else {
                        Log.w("CurriculumSync", "Failed to fetch pack ${summary.packId}: ${e.message}")
                    }
                }
            }

            // Prune packs no longer published in curriculumMeta/current
            curriculumDao.pruneRemovedPacks(remotePackIds)

            val updatedMeta = CurriculumMetaEntity(
                id = 1,
                syncedVersion = maxOf(remoteVersion, localMeta.syncedVersion),
                lastCheckedAtMillis = nowMillis,
                lastSyncedAtMillis = if (downloadedCount > 0 || remoteVersion > localMeta.syncedVersion) {
                    nowMillis
                } else {
                    localMeta.lastSyncedAtMillis
                }
            )
            curriculumDao.upsertMeta(updatedMeta)

            val finalPacks = curriculumDao.getPacksOnce()
            if (downloadedCount > 0) {
                CurriculumSyncResult.Updated(
                    version = updatedMeta.syncedVersion,
                    downloadedPacks = downloadedCount,
                    totalCachedStages = totalDownloadedStages
                )
            } else {
                CurriculumSyncResult.UpToDate(
                    version = updatedMeta.syncedVersion,
                    cachedPacks = finalPacks.size
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.GET, metaPath)
            } else {
                Log.w("CurriculumSync", "Offline or failed checking curriculumMeta: ${e.message}")
            }
            CurriculumSyncResult.OfflineOrError("無法連線至雲端題庫，已自動使用本機離線快取。")
        }
    }

    private fun parseMetaPacks(rawPacks: Any?): List<RemoteMetaPackSummary> {
        val list = rawPacks as? List<*> ?: return emptyList()
        return list.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val packId = (map["packId"] as? String)?.trim().orEmpty()
            if (packId.isBlank() || packId == GrammarCurriculum.BUILTIN_PACK_ID) return@mapNotNull null
            val title = (map["title"] as? String)?.trim().orEmpty().ifBlank { packId }
            val levels = (map["jlptLevels"] as? List<*>)
                ?.mapNotNull { (it as? String)?.let { raw -> JlptLevel.fromRaw(raw) } }
                ?.distinct()
                .orEmpty()
            val questionCount = (map["questionCount"] as? Number)?.toInt()?.coerceAtLeast(0) ?: 0
            val updatedAtMillis = extractTimestampMillis(map["updatedAt"])
            RemoteMetaPackSummary(
                packId = packId,
                title = title,
                jlptLevels = levels,
                questionCount = questionCount,
                updatedAtMillis = updatedAtMillis
            )
        }
    }

    private fun parsePackDocument(
        doc: DocumentSnapshot,
        summary: RemoteMetaPackSummary
    ): Pair<CachedPackEntity, List<CachedStageEntity>>? {
        val data = doc.data ?: return null
        val packId = (data["packId"] as? String)?.trim().orEmpty().ifBlank { doc.id }
        if (packId.isBlank() || packId == GrammarCurriculum.BUILTIN_PACK_ID) return null

        val title = (data["title"] as? String)?.trim().orEmpty().ifBlank { summary.title }
        val version = (data["version"] as? Number)?.toInt() ?: 1
        val sourceName = (data["sourceName"] as? String)?.trim().orEmpty()
        val publishedAtMillis = extractTimestampMillis(data["publishedAt"])
        val rawStages = data["stages"] as? List<*> ?: emptyList<Any>()

        val parsedStages = rawStages.mapIndexedNotNull { index, item ->
            val map = item as? Map<*, *> ?: return@mapIndexedNotNull null
            parseStageMap(map = map, packId = packId, fallbackOrder = index + 1)
        }

        val derivedLevels = if (summary.jlptLevels.isNotEmpty()) {
            summary.jlptLevels
        } else {
            parsedStages.map { JlptLevel.fromRaw(it.jlptLevel) }.distinct()
        }

        val packEntity = CachedPackEntity(
            packId = packId,
            title = title,
            version = version,
            sourceName = sourceName,
            jlptLevelsCsv = derivedLevels.joinToString(",") { it.name },
            questionCount = if (parsedStages.isNotEmpty()) parsedStages.size else summary.questionCount,
            publishedAtMillis = publishedAtMillis,
            updatedAtMillis = maxOf(summary.updatedAtMillis, publishedAtMillis)
        )
        return packEntity to parsedStages
    }

    private fun parseStageMap(
        map: Map<*, *>,
        packId: String,
        fallbackOrder: Int
    ): CachedStageEntity? {
        val rawId = (map["id"] as? String)?.trim().orEmpty()
        val safeId = rawId.ifBlank { "${packId}_q$fallbackOrder" }
        val stageNumber = (map["stageNumber"] as? Number)?.toInt()?.coerceIn(1, 1_000_000) ?: fallbackOrder
        val jlptLevel = JlptLevel.fromRaw(map["jlptLevel"] as? String).name
        val questionType = QuestionType.fromRaw(map["questionType"] as? String).name
        val category = (map["category"] as? String)?.trim().orEmpty().ifBlank {
            if (questionType == QuestionType.VOCAB.name) "新聞詞彙" else "新聞語法"
        }
        val grammarPoint = (map["grammarPoint"] as? String)?.trim().orEmpty().ifBlank { category }
        val sentenceBefore = (map["sentenceBefore"] as? String).orEmpty()
        val sentenceAfter = (map["sentenceAfter"] as? String).orEmpty()
        val furiganaHint = (map["furiganaHint"] as? String).orEmpty()
        val translationZh = (map["translationZh"] as? String).orEmpty()
        val explanationZh = (map["explanationZh"] as? String).orEmpty()
        val sourceTitle = (map["sourceTitle"] as? String)?.trim().orEmpty()
        val sourceUrl = (map["sourceUrl"] as? String)?.trim().orEmpty()

        val rawOptions = map["options"] as? List<*> ?: return null
        val options = rawOptions.mapIndexedNotNull { idx, rawOpt ->
            val optMap = rawOpt as? Map<*, *> ?: return@mapIndexedNotNull null
            val text = (optMap["text"] as? String)?.trim().orEmpty()
            if (text.isBlank()) return@mapIndexedNotNull null
            val optId = (optMap["id"] as? String)?.trim().orEmpty().ifBlank { ('a' + idx).toString() }
            val reading = (optMap["reading"] as? String)?.trim().orEmpty()
            GrammarOption(id = optId, text = text, reading = reading)
        }
        if (options.size < 2) return null

        val paddedOptions = if (options.size >= 4) {
            options.take(4)
        } else {
            options
        }
        val correctIndex = (map["correctOptionIndex"] as? Number)?.toInt()
            ?.coerceIn(0, paddedOptions.lastIndex) ?: 0

        return CachedStageEntity(
            id = safeId,
            packId = packId,
            stageNumber = stageNumber,
            jlptLevel = jlptLevel,
            questionType = questionType,
            category = category,
            grammarPoint = grammarPoint,
            sentenceBefore = sentenceBefore,
            sentenceAfter = sentenceAfter,
            furiganaHint = furiganaHint,
            translationZh = translationZh,
            optionsJson = encodeOptionsJson(paddedOptions),
            correctOptionIndex = correctIndex,
            explanationZh = explanationZh,
            sourceTitle = sourceTitle,
            sourceUrl = sourceUrl,
            sortOrder = fallbackOrder
        )
    }

    private fun extractTimestampMillis(raw: Any?): Long = when (raw) {
        is Timestamp -> raw.toDate().time
        is Number -> raw.toLong()
        else -> 0L
    }

    private fun encodeOptionsJson(options: List<GrammarOption>): String {
        val array = JSONArray()
        options.forEach { opt ->
            array.put(
                JSONObject().apply {
                    put("id", opt.id)
                    put("text", opt.text)
                    put("reading", opt.reading)
                }
            )
        }
        return array.toString()
    }

    private fun decodeOptionsJson(json: String): List<GrammarOption> {
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val text = obj.optString("text", "")
                    if (text.isNotBlank()) {
                        add(
                            GrammarOption(
                                id = obj.optString("id", ('a' + i).toString()),
                                text = text,
                                reading = obj.optString("reading", "")
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun CachedPackEntity.toDomain(): CurriculumPack = CurriculumPack(
        packId = packId,
        title = title,
        version = version,
        sourceName = sourceName,
        jlptLevels = jlptLevelsCsv.split(",")
            .filter { it.isNotBlank() }
            .map { JlptLevel.fromRaw(it) },
        questionCount = questionCount,
        publishedAtMillis = publishedAtMillis,
        updatedAtMillis = updatedAtMillis,
        isBuiltin = false
    )

    private fun CachedStageEntity.toDomainOrNull(): GrammarStage? {
        val decodedOptions = decodeOptionsJson(optionsJson)
        if (decodedOptions.isEmpty()) return null
        return GrammarStage(
            id = id,
            stageNumber = stageNumber,
            jlptLevel = JlptLevel.fromRaw(jlptLevel),
            category = category,
            grammarPoint = grammarPoint,
            sentenceBefore = sentenceBefore,
            sentenceAfter = sentenceAfter,
            furiganaHint = furiganaHint,
            translationZh = translationZh,
            options = decodedOptions,
            correctOptionIndex = correctOptionIndex.coerceIn(0, decodedOptions.lastIndex),
            explanationZh = explanationZh,
            questionType = QuestionType.fromRaw(questionType),
            packId = packId,
            sourceTitle = sourceTitle,
            sourceUrl = sourceUrl
        )
    }
}
