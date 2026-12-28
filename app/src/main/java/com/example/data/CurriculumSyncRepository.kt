package com.example.data

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject

private val VALID_PACK_ID_REGEX = Regex("^[a-zA-Z0-9_\\-]{1,128}$")
private const val MAX_CUSTOM_PACK_STAGES = 50

sealed class CurriculumSyncResult {
    data class Updated(
        val version: Int,
        val downloadedPacks: Int,
        val totalCachedStages: Int,
        val personalPacksSynced: Int = 0
    ) : CurriculumSyncResult()

    data class UpToDate(
        val version: Int,
        val cachedPacks: Int,
        val personalPacksSynced: Int = 0
    ) : CurriculumSyncResult()

    data object NoRemoteCatalog : CurriculumSyncResult()
    data class OfflineOrError(val message: String) : CurriculumSyncResult()
}

sealed class LocalPackImportResult {
    data class Imported(
        val packId: String,
        val packTitle: String,
        val stageCount: Int,
        val syncedToPersonalCloud: Boolean,
        val note: String? = null
    ) : LocalPackImportResult()

    data class Failed(val message: String) : LocalPackImportResult()
}

private data class RemoteMetaPackSummary(
    val packId: String,
    val title: String,
    val jlptLevels: List<JlptLevel>,
    val questionCount: Int,
    val updatedAtMillis: Long
)

private data class PersonalSyncStats(
    val packCount: Int,
    val stageCount: Int,
    val succeeded: Boolean
)

class CurriculumSyncRepository(
    private val curriculumDao: CurriculumDao,
    private val db: FirebaseFirestore?
) {

    constructor(context: Context) : this(
        curriculumDao = KagiDatabase.getInstance(context).curriculumDao(),
        db = FirestoreProvider.getDatabase(context)
    )

    private fun currentSignedInUid(): String? = try {
        Firebase.auth.currentUser?.uid?.takeIf {
            it.isNotBlank() && VALID_PACK_ID_REGEX.matches(it)
        }
    } catch (_: Exception) {
        null
    }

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

        // 1. Always sync owner-only personal custom packs first when signed in
        val personalStats = syncPersonalCustomPacks(firestore)

        return try {
            val metaSnapshot = firestore.collection("curriculumMeta").document("current").get().await()
            val localMeta = curriculumDao.getMetaOnce() ?: CurriculumMetaEntity()
            val localPublicPacksById = curriculumDao
                .getPacksByOriginOnce(CurriculumPackOrigin.PUBLIC_CLOUD.name)
                .associateBy { it.packId }

            if (!metaSnapshot.exists()) {
                curriculumDao.upsertMeta(localMeta.copy(lastCheckedAtMillis = nowMillis))
                return if (personalStats.succeeded && personalStats.packCount > 0) {
                    CurriculumSyncResult.Updated(
                        version = localMeta.syncedVersion,
                        downloadedPacks = personalStats.packCount,
                        totalCachedStages = personalStats.stageCount,
                        personalPacksSynced = personalStats.packCount
                    )
                } else if (personalStats.succeeded) {
                    val allCached = curriculumDao.getPacksOnce()
                    if (allCached.isNotEmpty()) {
                        CurriculumSyncResult.UpToDate(
                            version = localMeta.syncedVersion,
                            cachedPacks = allCached.size,
                            personalPacksSynced = personalStats.packCount
                        )
                    } else {
                        CurriculumSyncResult.NoRemoteCatalog
                    }
                } else {
                    CurriculumSyncResult.NoRemoteCatalog
                }
            }

            val metaData = metaSnapshot.data.orEmpty()
            val remoteVersion = (metaData["version"] as? Number)?.toInt() ?: 0
            val remotePackSummaries = parseMetaPacks(metaData["packs"])
            val remotePackIds = remotePackSummaries.map { it.packId }

            val packsNeedingDownload = remotePackSummaries.filter { summary ->
                val local = localPublicPacksById[summary.packId]
                forceRefresh ||
                    local == null ||
                    remoteVersion > localMeta.syncedVersion ||
                    (summary.updatedAtMillis > 0L && summary.updatedAtMillis > local.updatedAtMillis)
            }

            if (!forceRefresh &&
                remoteVersion <= localMeta.syncedVersion &&
                packsNeedingDownload.isEmpty() &&
                localPublicPacksById.keys == remotePackIds.toSet()
            ) {
                curriculumDao.upsertMeta(localMeta.copy(lastCheckedAtMillis = nowMillis))
                val totalCached = curriculumDao.getPacksOnce().size
                return CurriculumSyncResult.UpToDate(
                    version = localMeta.syncedVersion,
                    cachedPacks = totalCached,
                    personalPacksSynced = personalStats.packCount
                )
            }

            var downloadedCount = 0
            var totalDownloadedStages = 0

            for (summary in packsNeedingDownload) {
                val packPath = "curriculumPacks/${summary.packId}"
                try {
                    val packSnap = firestore.collection("curriculumPacks").document(summary.packId).get().await()
                    if (!packSnap.exists()) continue

                    val parsed = parsePackDocument(
                        doc = packSnap,
                        summary = summary,
                        origin = CurriculumPackOrigin.PUBLIC_CLOUD
                    ) ?: continue
                    curriculumDao.replacePackWithStages(parsed.first, parsed.second)
                    downloadedCount++
                    totalDownloadedStages += parsed.second.size
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is FirebaseFirestoreException) {
                        handleFirestoreError(e, OperationType.GET, packPath)
                    } else {
                        Log.w("CurriculumSync", "Failed to fetch public pack ${summary.packId}: ${e.message}")
                    }
                }
            }

            // Prune ONLY removed public packs (never touches PERSONAL_CLOUD or LOCAL_IMPORT)
            curriculumDao.pruneRemovedPacksByOrigin(
                origin = CurriculumPackOrigin.PUBLIC_CLOUD.name,
                validPackIds = remotePackIds
            )

            val updatedMeta = CurriculumMetaEntity(
                id = 1,
                syncedVersion = maxOf(remoteVersion, localMeta.syncedVersion),
                lastCheckedAtMillis = nowMillis,
                lastSyncedAtMillis = if (downloadedCount > 0 || remoteVersion > localMeta.syncedVersion || personalStats.packCount > 0) {
                    nowMillis
                } else {
                    localMeta.lastSyncedAtMillis
                }
            )
            curriculumDao.upsertMeta(updatedMeta)

            val finalPacks = curriculumDao.getPacksOnce()
            if (downloadedCount > 0 || personalStats.packCount > 0) {
                CurriculumSyncResult.Updated(
                    version = updatedMeta.syncedVersion,
                    downloadedPacks = downloadedCount + personalStats.packCount,
                    totalCachedStages = totalDownloadedStages + personalStats.stageCount,
                    personalPacksSynced = personalStats.packCount
                )
            } else {
                CurriculumSyncResult.UpToDate(
                    version = updatedMeta.syncedVersion,
                    cachedPacks = finalPacks.size,
                    personalPacksSynced = personalStats.packCount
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
            if (personalStats.succeeded && personalStats.packCount > 0) {
                CurriculumSyncResult.Updated(
                    version = curriculumDao.getMetaOnce()?.syncedVersion ?: 0,
                    downloadedPacks = personalStats.packCount,
                    totalCachedStages = personalStats.stageCount,
                    personalPacksSynced = personalStats.packCount
                )
            } else {
                CurriculumSyncResult.OfflineOrError("無法連線至雲端題庫，已自動使用本機離線快取。")
            }
        }
    }

    private suspend fun syncPersonalCustomPacks(firestore: FirebaseFirestore): PersonalSyncStats {
        val uid = currentSignedInUid() ?: return PersonalSyncStats(0, 0, false)
        val collectionPath = "users/$uid/customPacks"
        return try {
            val snapshot = firestore
                .collection("users")
                .document(uid)
                .collection("customPacks")
                .get()
                .await()

            val syncedPackIds = mutableListOf<String>()
            var totalStages = 0

            for (doc in snapshot.documents) {
                val parsed = parsePackDocument(
                    doc = doc,
                    summary = null,
                    origin = CurriculumPackOrigin.PERSONAL_CLOUD
                ) ?: continue
                curriculumDao.replacePackWithStages(parsed.first, parsed.second)
                syncedPackIds.add(parsed.first.packId)
                totalStages += parsed.second.size
            }

            curriculumDao.pruneRemovedPacksByOrigin(
                origin = CurriculumPackOrigin.PERSONAL_CLOUD.name,
                validPackIds = syncedPackIds
            )

            PersonalSyncStats(
                packCount = syncedPackIds.size,
                stageCount = totalStages,
                succeeded = true
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.LIST, collectionPath)
            } else {
                Log.w("CurriculumSync", "Failed syncing personal custom packs: ${e.message}")
            }
            PersonalSyncStats(0, 0, false)
        }
    }

    suspend fun importPackFromJson(
        rawJson: String,
        syncToPersonalCloudIfSignedIn: Boolean = true
    ): LocalPackImportResult {
        val trimmed = rawJson.trim().removePrefix("\uFEFF")
        if (trimmed.isBlank()) {
            return LocalPackImportResult.Failed("匯入的檔案內容為空。")
        }

        val root = try {
            JSONObject(trimmed)
        } catch (e: Exception) {
            return LocalPackImportResult.Failed("JSON 格式無效：${e.localizedMessage ?: "請確認為 Kagi 題庫檔"}")
        }

        val nowMillis = System.currentTimeMillis()
        val rawPackId = root.optString("packId", "").trim()
        val sanitizedPackId = sanitizePackId(rawPackId, fallback = "local_$nowMillis")
        val title = root.optString("title", "").trim().take(120)
            .ifBlank { "自訂題庫包 ($sanitizedPackId)" }
        val version = root.optInt("version", 1).coerceIn(1, 100_000)
        val sourceName = root.optString("sourceName", "本機匯入題庫").trim().take(120)
        val publishedAtMillis = root.optLong("publishedAtMillis", 0L).takeIf { it > 0L } ?: nowMillis

        val stagesArray = root.optJSONArray("stages")
            ?: return LocalPackImportResult.Failed("JSON 缺少 stages 題目陣列。")
        if (stagesArray.length() == 0) {
            return LocalPackImportResult.Failed("題庫包內沒有任何題目。")
        }
        if (stagesArray.length() > MAX_CUSTOM_PACK_STAGES) {
            return LocalPackImportResult.Failed("單一題庫包最多支援 $MAX_CUSTOM_PACK_STAGES 題（目前 ${stagesArray.length()} 題），請分包後再匯入。")
        }

        val parsedStages = mutableListOf<CachedStageEntity>()
        val usedStageIds = mutableSetOf<String>()

        for (i in 0 until stagesArray.length()) {
            val stageObj = stagesArray.optJSONObject(i) ?: continue
            val entity = parseStageJson(
                obj = stageObj,
                packId = sanitizedPackId,
                fallbackOrder = i + 1,
                usedStageIds = usedStageIds
            ) ?: continue
            parsedStages.add(entity)
        }

        if (parsedStages.isEmpty()) {
            return LocalPackImportResult.Failed("無法解析任何有效題目（請確認每題至少有 2 個選項）。")
        }

        val levels = parsedStages
            .map { JlptLevel.fromRaw(it.jlptLevel) }
            .distinct()
            .ifEmpty { listOf(JlptLevel.N3) }

        var finalOrigin = CurriculumPackOrigin.LOCAL_IMPORT
        var syncedCloud = false
        var note: String? = null

        val uid = currentSignedInUid()
        val firestore = db
        if (syncToPersonalCloudIfSignedIn && uid != null && firestore != null) {
            val cloudPush = pushCustomPackToCloud(
                firestore = firestore,
                uid = uid,
                packId = sanitizedPackId,
                title = title,
                version = version,
                sourceName = sourceName,
                levels = levels,
                publishedAtMillis = publishedAtMillis,
                stages = parsedStages
            )
            if (cloudPush.isSuccess) {
                finalOrigin = CurriculumPackOrigin.PERSONAL_CLOUD
                syncedCloud = true
            } else {
                note = "已存入本機離線題庫（目前無法連線同步至個人雲端）。"
            }
        }

        val packEntity = CachedPackEntity(
            packId = sanitizedPackId,
            title = title,
            version = version,
            sourceName = sourceName,
            jlptLevelsCsv = levels.joinToString(",") { it.name },
            questionCount = parsedStages.size,
            publishedAtMillis = publishedAtMillis,
            updatedAtMillis = nowMillis,
            origin = finalOrigin.name
        )

        curriculumDao.replacePackWithStages(packEntity, parsedStages)

        return LocalPackImportResult.Imported(
            packId = sanitizedPackId,
            packTitle = title,
            stageCount = parsedStages.size,
            syncedToPersonalCloud = syncedCloud,
            note = note
        )
    }

    suspend fun deleteCustomOrLocalPack(pack: CurriculumPack): Result<Unit> {
        if (!pack.isDeletable) {
            return Result.failure(IllegalArgumentException("無法刪除內建或公開系統題庫包"))
        }
        curriculumDao.deletePackWithStages(pack.packId)

        if (pack.origin == CurriculumPackOrigin.PERSONAL_CLOUD) {
            val uid = currentSignedInUid()
            val firestore = db
            if (uid != null && firestore != null && VALID_PACK_ID_REGEX.matches(pack.packId)) {
                val docPath = "users/$uid/customPacks/${pack.packId}"
                try {
                    firestore
                        .collection("users")
                        .document(uid)
                        .collection("customPacks")
                        .document(pack.packId)
                        .delete()
                        .await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is FirebaseFirestoreException) {
                        handleFirestoreError(e, OperationType.DELETE, docPath)
                    }
                    return Result.failure(e)
                }
            }
        }
        return Result.success(Unit)
    }

    private suspend fun pushCustomPackToCloud(
        firestore: FirebaseFirestore,
        uid: String,
        packId: String,
        title: String,
        version: Int,
        sourceName: String,
        levels: List<JlptLevel>,
        publishedAtMillis: Long,
        stages: List<CachedStageEntity>
    ): Result<Unit> {
        val docPath = "users/$uid/customPacks/$packId"
        return try {
            val docRef = firestore
                .collection("users")
                .document(uid)
                .collection("customPacks")
                .document(packId)

            val existingSnap = docRef.get().await()
            val existingCreatedAt = if (existingSnap.exists()) {
                existingSnap.getTimestamp("createdAt")
            } else {
                null
            }

            val stageMaps = stages.map { st ->
                val opts = decodeOptionsJson(st.optionsJson).map { opt ->
                    mapOf(
                        "id" to opt.id,
                        "text" to opt.text,
                        "reading" to opt.reading
                    )
                }
                mapOf(
                    "id" to st.id,
                    "stageNumber" to st.stageNumber,
                    "jlptLevel" to st.jlptLevel,
                    "questionType" to st.questionType,
                    "category" to st.category,
                    "grammarPoint" to st.grammarPoint,
                    "sentenceBefore" to st.sentenceBefore,
                    "sentenceAfter" to st.sentenceAfter,
                    "furiganaHint" to st.furiganaHint,
                    "translationZh" to st.translationZh,
                    "options" to opts,
                    "correctOptionIndex" to st.correctOptionIndex,
                    "explanationZh" to st.explanationZh,
                    "packId" to st.packId,
                    "sourceTitle" to st.sourceTitle,
                    "sourceUrl" to st.sourceUrl
                )
            }

            val payload = hashMapOf<String, Any>(
                "packId" to packId,
                "title" to title,
                "version" to version,
                "sourceName" to sourceName,
                "jlptLevels" to levels.map { it.name },
                "questionCount" to stages.size,
                "stages" to stageMaps,
                "publishedAt" to Timestamp(Date(publishedAtMillis)),
                "createdAt" to (existingCreatedAt ?: FieldValue.serverTimestamp()),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is FirebaseFirestoreException) {
                handleFirestoreError(e, OperationType.WRITE, docPath)
            } else {
                Log.w("CurriculumSync", "Failed pushing custom pack $packId: ${e.message}")
            }
            Result.failure(e)
        }
    }

    private fun sanitizePackId(raw: String, fallback: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
        val nonEmpty = cleaned.ifBlank { fallback }.take(128)
        return if (nonEmpty == GrammarCurriculum.BUILTIN_PACK_ID) {
            "custom_${nonEmpty}"
        } else {
            nonEmpty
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
        summary: RemoteMetaPackSummary?,
        origin: CurriculumPackOrigin
    ): Pair<CachedPackEntity, List<CachedStageEntity>>? {
        val data = doc.data ?: return null
        val packId = (data["packId"] as? String)?.trim().orEmpty().ifBlank { doc.id }
        if (packId.isBlank() || packId == GrammarCurriculum.BUILTIN_PACK_ID) return null

        val title = (data["title"] as? String)?.trim().orEmpty()
            .ifBlank { summary?.title ?: packId }
        val version = (data["version"] as? Number)?.toInt() ?: 1
        val sourceName = (data["sourceName"] as? String)?.trim().orEmpty()
        val publishedAtMillis = extractTimestampMillis(data["publishedAt"])
        val docUpdatedAtMillis = extractTimestampMillis(data["updatedAt"])
        val rawStages = data["stages"] as? List<*> ?: emptyList<Any>()

        val parsedStages = rawStages.mapIndexedNotNull { index, item ->
            val map = item as? Map<*, *> ?: return@mapIndexedNotNull null
            parseStageMap(map = map, packId = packId, fallbackOrder = index + 1)
        }

        val docLevels = (data["jlptLevels"] as? List<*>)
            ?.mapNotNull { (it as? String)?.let { raw -> JlptLevel.fromRaw(raw) } }
            ?.distinct()
            .orEmpty()

        val derivedLevels = when {
            summary != null && summary.jlptLevels.isNotEmpty() -> summary.jlptLevels
            docLevels.isNotEmpty() -> docLevels
            else -> parsedStages.map { JlptLevel.fromRaw(it.jlptLevel) }.distinct()
        }

        val packEntity = CachedPackEntity(
            packId = packId,
            title = title,
            version = version,
            sourceName = sourceName,
            jlptLevelsCsv = derivedLevels.joinToString(",") { it.name },
            questionCount = if (parsedStages.isNotEmpty()) {
                parsedStages.size
            } else {
                summary?.questionCount ?: (data["questionCount"] as? Number)?.toInt() ?: 0
            },
            publishedAtMillis = publishedAtMillis,
            updatedAtMillis = maxOf(
                summary?.updatedAtMillis ?: 0L,
                docUpdatedAtMillis,
                publishedAtMillis
            ),
            origin = origin.name
        )
        return packEntity to parsedStages
    }

    private fun parseStageJson(
        obj: JSONObject,
        packId: String,
        fallbackOrder: Int,
        usedStageIds: MutableSet<String>
    ): CachedStageEntity? {
        val rawOptions = obj.optJSONArray("options") ?: return null
        val options = mutableListOf<GrammarOption>()
        for (idx in 0 until rawOptions.length()) {
            val optObj = rawOptions.optJSONObject(idx) ?: continue
            val text = optObj.optString("text", "").trim()
            if (text.isBlank()) continue
            val optId = optObj.optString("id", "").trim().ifBlank { ('a' + idx).toString() }
            val reading = optObj.optString("reading", "").trim()
            options.add(GrammarOption(id = optId, text = text, reading = reading))
        }
        if (options.size < 2) return null

        val paddedOptions = options.take(4)
        val rawId = obj.optString("id", "").trim()
        val sanitizedBase = rawId.replace(Regex("[^a-zA-Z0-9_\\-]"), "_").take(128)
        var safeId = when {
            sanitizedBase.isBlank() -> "${packId}_q$fallbackOrder"
            sanitizedBase in GrammarCurriculum.builtinStageIds -> "${packId}_$sanitizedBase"
            else -> sanitizedBase
        }.take(128)
        if (!usedStageIds.add(safeId)) {
            safeId = "${packId}_q${fallbackOrder}_${usedStageIds.size}".take(128)
            usedStageIds.add(safeId)
        }

        val stageNumber = obj.optInt("stageNumber", fallbackOrder).coerceIn(1, 1_000_000)
        val jlptLevel = JlptLevel.fromRaw(obj.optString("jlptLevel", "N3")).name
        val questionType = QuestionType.fromRaw(obj.optString("questionType", "GRAMMAR")).name
        val category = obj.optString("category", "").trim().ifBlank {
            if (questionType == QuestionType.VOCAB.name) "新聞詞彙" else "新聞語法"
        }
        val grammarPoint = obj.optString("grammarPoint", "").trim().take(120).ifBlank { category }
        val sentenceBefore = obj.optString("sentenceBefore", "")
        val sentenceAfter = obj.optString("sentenceAfter", "")
        val furiganaHint = obj.optString("furiganaHint", "")
        val translationZh = obj.optString("translationZh", "")
        val explanationZh = obj.optString("explanationZh", "")
        val sourceTitle = obj.optString("sourceTitle", "").trim()
        val sourceUrl = obj.optString("sourceUrl", "").trim()
        val correctIndex = obj.optInt("correctOptionIndex", 0).coerceIn(0, paddedOptions.lastIndex)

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

    private fun CachedPackEntity.toDomain(): CurriculumPack {
        val parsedOrigin = CurriculumPackOrigin.fromRaw(origin)
        return CurriculumPack(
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
            isBuiltin = parsedOrigin == CurriculumPackOrigin.BUILTIN,
            origin = parsedOrigin
        )
    }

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
