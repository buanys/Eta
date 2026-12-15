package io.github.mangi.eta.data.repository.backup

import android.content.Context
import android.util.Base64
import java.io.File
import androidx.room.withTransaction
import io.github.mangi.eta.data.db.ConversationContextCheckpointEntity
import io.github.mangi.eta.data.db.ConversationEntity
import io.github.mangi.eta.data.db.ConversationMessageEntity
import io.github.mangi.eta.data.db.ConversationStateEntity
import io.github.mangi.eta.data.db.EtaDatabase
import io.github.mangi.eta.data.db.ProjectEntity
import io.github.mangi.eta.data.db.ProviderEntity
import io.github.mangi.eta.data.db.ProviderModelEntity
import io.github.mangi.eta.data.db.ProviderWithModelsSeed
import io.github.mangi.eta.data.datastore.SettingsDataStore
import io.github.mangi.eta.data.model.ProviderAuthModes
import io.github.mangi.eta.R
import io.github.mangi.eta.core.AndroidAgentLogger
import io.github.mangi.eta.core.AppStrings
import io.github.mangi.eta.core.safeLogType
import io.github.mangi.eta.core.safeStackTrace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import java.io.InputStream
import java.io.OutputStream
import io.github.mangi.eta.data.repository.CharacterMemoryRepository
import io.github.mangi.eta.data.repository.CharacterRepository
import io.github.mangi.eta.data.repository.ProviderCredentialRepository
import io.github.mangi.eta.data.repository.ProviderRepository

/** Eta 用户数据备份；旧备份没有角色字段时保留设备上的角色库。 */
@Serializable
internal data class EtaBackupDocument(
    val format: String = FORMAT,
    val schemaVersion: Int = SCHEMA_VERSION,
    val exportedAt: Long,
    val providers: List<EtaBackupProvider> = emptyList(),
    val catalogRevision: Int = 0,
    val selectedProviderId: String? = null,
    val selectedModelId: String? = null,
    val conversations: List<ConversationEntity> = emptyList(),
    val messages: List<ConversationMessageEntity> = emptyList(),
    val contextCheckpoints: List<ConversationContextCheckpointEntity> = emptyList(),
    val conversationState: ConversationStateEntity? = null,
    val memoryMd: String = "",
    /**
     * memlocal 记忆库的原始字节（base64）。
     * 只带主文件不带 -wal/-shm：导出前会先关引擎，SQLite 会把内容落进主文件。
     */
    val memoryEngineDb: String = "",
    val roleplay: CharacterBackupData? = null,
    val projects: List<ProjectEntity> = emptyList(),
    /** 上下文温层归档、episode 与显式约束账本；旧备份没有这三项时默认为空。 */
    val contextEpisodes: List<io.github.mangi.eta.data.db.ContextEpisodeEntity> = emptyList(),
    val contextArchiveEntries: List<io.github.mangi.eta.data.db.ContextArchiveEntryEntity> = emptyList(),
    val contextConstraints: List<io.github.mangi.eta.data.db.ContextConstraintEntity> = emptyList(),
) {
    companion object {
        const val FORMAT = "eta-backup"
        // 旧版会把未知原生 Provider 当作 OpenAI-compatible，必须通过备份版本阻止错误恢复。
        const val SCHEMA_VERSION = 5
    }
}

@Serializable
internal data class EtaBackupProvider(
    val provider: ProviderEntity,
    val models: List<ProviderModelEntity> = emptyList(),
)

internal data class EtaBackupSummary(
    val providerCount: Int,
    val modelCount: Int,
    val conversationCount: Int,
    val messageCount: Int,
    val memoryBytes: Int,
    val characterCount: Int = 0,
    val projectCount: Int = 0,
)

internal class EtaBackupException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

internal object EtaBackupRepository {
    private const val EXPORT_PAGE_SIZE = 64

    suspend fun export(context: Context, output: OutputStream): EtaBackupSummary = withContext(Dispatchers.IO) {
        var phase = "prepare_export"
        try {
            val appContext = context.applicationContext
            CharacterRepository.initialize(appContext)
            val database = EtaDatabase.get(appContext)
            val settings = SettingsDataStore.settings()
            val catalogRevision = SettingsDataStore.officialModelCatalogRevision()
            EtaBackupJsonStreams.export(appContext, output, onPhase = { phase = it }) { writer ->
                database.withTransaction {
                    val dao = database.conversationDao()
                    val providers = database.providerDao().providers().map {
                        EtaBackupProvider(it.provider.withoutOAuthSecrets(), it.models)
                    }
                    // MEMORY.md 已下线，现实记忆整个在 memlocal 的库里
                    val memoryEngineDb = readMemoryEngineDb(context)
                    val memory = ""
                    val projects = database.projectDao().projects()
                    writer.value("format", String.serializer(), EtaBackupDocument.FORMAT)
                    writer.value("schemaVersion", Int.serializer(), EtaBackupDocument.SCHEMA_VERSION)
                    writer.value("exportedAt", Long.serializer(), System.currentTimeMillis())
                    writer.value("providers", ListSerializer(EtaBackupProvider.serializer()), providers)
                    writer.value("catalogRevision", Int.serializer(), catalogRevision)
                    writer.value("selectedProviderId", String.serializer().nullable, settings.selectedProviderId)
                    writer.value("selectedModelId", String.serializer().nullable, settings.selectedModelId)
                    writer.value("conversationState", ConversationStateEntity.serializer().nullable, dao.state())
                    writer.value("memoryMd", String.serializer(), memory)
                    writer.value("memoryEngineDb", String.serializer(), memoryEngineDb)
                    writer.value("projects", ListSerializer(ProjectEntity.serializer()), projects)
                    val boundAvatars = linkedMapOf<String, String?>()
                    var conversationCount = 0
                    var messageCount = 0
                    phase = "export_conversations"
                    writer.beginArray(EtaBackupJsonStreams.CONVERSATIONS)
                    exportRows({ dao.conversationEntityRowsPage(EXPORT_PAGE_SIZE, it) }) { raw ->
                        val row = dao.restoreConversation(raw)
                        writer.record(ConversationEntity.serializer(), row)
                        CharacterBackupTransfer.avatarReference(row)?.let { (id, avatar) ->
                            if (id !in boundAvatars) boundAvatars[id] = avatar
                        }
                        conversationCount++
                    }
                    writer.endArray()
                    phase = "export_messages"
                    writer.beginArray(EtaBackupJsonStreams.MESSAGES)
                    exportRows({ dao.allMessageRowsPage(EXPORT_PAGE_SIZE, it) }) { raw ->
                        writer.record(ConversationMessageEntity.serializer(), dao.restoreMessage(raw))
                        messageCount++
                    }
                    writer.endArray()
                    phase = "export_checkpoints"
                    writer.beginArray(EtaBackupJsonStreams.CHECKPOINTS)
                    exportRows({ dao.contextCheckpointRowsPage(EXPORT_PAGE_SIZE, it) }) { raw ->
                        writer.record(ConversationContextCheckpointEntity.serializer(), dao.restoreCheckpoint(raw))
                    }
                    writer.endArray()
                    phase = "export_context_archive"
                    val archiveDao = database.contextArchiveDao()
                    val constraintDao = database.contextConstraintDao()
                    writer.value(
                        "contextEpisodes",
                        ListSerializer(io.github.mangi.eta.data.db.ContextEpisodeEntity.serializer()),
                        archiveDao.allEpisodes(),
                    )
                    writer.value(
                        "contextArchiveEntries",
                        ListSerializer(io.github.mangi.eta.data.db.ContextArchiveEntryEntity.serializer()),
                        archiveDao.allEntries(),
                    )
                    writer.value(
                        "contextConstraints",
                        ListSerializer(io.github.mangi.eta.data.db.ContextConstraintEntity.serializer()),
                        constraintDao.all(),
                    )
                    phase = "export_roleplay"
                    val roleplay = CharacterBackupTransfer.snapshot(appContext, boundAvatars)
                    writer.value("roleplay", CharacterBackupData.serializer().nullable, roleplay)
                    EtaBackupSummary(providers.size, providers.sumOf { it.models.size }, conversationCount,
                        messageCount, memory.toByteArray(Charsets.UTF_8).size, roleplay.characters.size, projects.size)
                }
            }
        } catch (failure: Throwable) {
            logFailure("export", phase, failure)
            throw failure
        }
    }

    suspend fun import(
        context: Context,
        input: InputStream,
        onCommitted: () -> Unit = {},
        forgetCredentials: (String) -> Unit = ProviderCredentialRepository::forget,
    ): EtaBackupSummary = withContext(Dispatchers.IO) {
        var phase = "stage_import"
        try {
            val appContext = context.applicationContext
            EtaBackupJsonStreams.stage(appContext, input) { phase = it }.use { staged ->
                phase = "validate_import"
                val summary = EtaBackupValidation.validate(staged)
                val document = staged.header
                val database = EtaDatabase.get(appContext)
                val previousMemory = ""
                val previousRoleMemories = document.roleplay?.assets.orEmpty().associate {
                    it.characterId to CharacterMemoryRepository.snapshot(appContext, it.characterId).content
                }
                phase = "restore_assets"
                val avatarPaths = document.roleplay?.let { CharacterBackupTransfer.restoreAssets(appContext, it) }.orEmpty()
                val cancellation = currentCoroutineContext()
                val oauthProviders = document.providers.map { it.provider }
                    .filter { ProviderAuthModes.isOAuth(it.authMode) }
                val credentialIds = document.providers.mapTo(linkedSetOf()) { it.provider.id }
                // 显式检查原任务取消，使 Room 提交到凭据清理之间不留下被取消打断的空隙。
                withContext(NonCancellable) {
                    var memoryWriteStarted = false
                    try {
                        database.withTransaction {
                            cancellation.ensureActive()
                            phase = "restore_providers"
                            credentialIds += database.providerDao().providers().map { it.provider.id }
                            database.providerDao().replaceAll(document.providers.map {
                                ProviderWithModelsSeed(it.provider.awaitingCredentialCleanup(), it.models)
                            })
                            val dao = database.conversationDao()
                            val projectDao = database.projectDao()
                            phase = "clear_conversations"
                            dao.deleteMessages()
                            dao.deleteContextCheckpoints()
                            dao.deleteConversations()
                            dao.deleteState()
                            projectDao.deleteAll()
                            if (document.projects.isNotEmpty()) {
                                phase = "restore_projects"
                                projectDao.insertAll(document.projects)
                            }
                            val validProjectIds = document.projects.mapTo(mutableSetOf()) { it.id }
                            phase = "restore_conversations"
                            staged.conversations { row ->
                                cancellation.ensureActive()
                                val normalized = if (row.projectId != null && row.projectId !in validProjectIds) {
                                    row.copy(projectId = null)
                                } else {
                                    row
                                }
                                dao.insertConversations(listOf(CharacterBackupTransfer.remapConversation(normalized, avatarPaths)))
                            }
                            phase = "restore_messages"
                            staged.messages {
                                cancellation.ensureActive()
                                dao.insertMessages(listOf(it))
                            }
                            phase = "restore_checkpoints"
                            staged.checkpoints {
                                cancellation.ensureActive()
                                dao.insertContextCheckpoints(listOf(it))
                            }
                            document.conversationState?.let { dao.insertState(it) }
                            phase = "restore_context_archive"
                            val archiveDao = database.contextArchiveDao()
                            val constraintDao = database.contextConstraintDao()
                            // 显式清空，防止旧库外键没启用时残留；再按存在性过滤后按 FK 顺序写回。
                            archiveDao.deleteAllEntries()
                            archiveDao.deleteAllEpisodes()
                            constraintDao.deleteAll()
                            val restoredConversationIds = document.conversations.mapTo(mutableSetOf()) { it.id }
                            val episodes = document.contextEpisodes.filter { it.conversationId in restoredConversationIds }
                            archiveDao.insertEpisodes(episodes)
                            val restoredEpisodeIds = episodes.mapTo(mutableSetOf()) { it.id }
                            archiveDao.insertEntries(
                                document.contextArchiveEntries.filter {
                                    it.conversationId in restoredConversationIds && it.episodeId in restoredEpisodeIds
                                },
                            )
                            constraintDao.insertAll(
                                document.contextConstraints.filter { it.conversationId in restoredConversationIds },
                            )
                            phase = "restore_roleplay"
                            document.roleplay?.let { roleplay ->
                                database.characterDao().replaceAll(
                                    roleplay.characters.map { it.copy(avatarPath = avatarPaths[it.id]) }, roleplay.persona,
                                )
                            }
                            phase = "restore_memory"
                            cancellation.ensureActive()
                            memoryWriteStarted = true
                            document.roleplay?.let { CharacterBackupTransfer.restoreMemories(appContext, it) }
                            cancellation.ensureActive()
                        }
                    } catch (failure: Throwable) {
                        if (memoryWriteStarted) {
                            previousRoleMemories.forEach { (id, content) ->
                                try { CharacterMemoryRepository.replaceAll(appContext, id, content) } catch (restoreFailure: Throwable) {
                                    failure.addSuppressed(restoreFailure)
                                }
                            }
                        }
                        CharacterBackupTransfer.discardAssets(avatarPaths, failure)
                        throw failure
                    }
                    onCommitted()
                    try {
                        phase = "clear_provider_credentials"
                        credentialIds.forEach(forgetCredentials)
                        phase = "activate_provider_connections"
                        database.withTransaction {
                            oauthProviders.forEach { provider ->
                                check(database.providerDao().activateRestoredOAuthProvider(
                                    provider.id, provider.authMode, provider.isEnabled,
                                ) == 1)
                            }
                        }
                    } catch (failure: Exception) {
                        throw IllegalStateException(
                            AppStrings.get(
                                R.string.backup_err_import_oauth_cleanup_incomplete,
                                "数据已导入，但订阅登录清理未完成。订阅连接保持停用，请重新选择登录方式并登录。",
                            ),
                            failure,
                        )
                    }
                    try {
                        phase = "restore_memory_engine"
                        if (document.memoryEngineDb.isNotEmpty()) {
                            writeMemoryEngineDb(appContext, document.memoryEngineDb)
                        }
                        phase = "restore_settings"
                        SettingsDataStore.setSelection(document.selectedProviderId, document.selectedModelId)
                        SettingsDataStore.setOfficialModelCatalogRevision(document.catalogRevision)
                        ProviderRepository.ensureBuiltInsMerged()
                        ProviderRepository.repairSelection()
                    } catch (failure: Exception) {
                        throw IllegalStateException(
                            AppStrings.get(
                                R.string.backup_err_import_default_model_incomplete,
                                "数据已导入，但默认模型设置未完全恢复，请重新选择服务商和模型。",
                            ),
                            failure,
                        )
                    }
                }
                summary
            }
        } catch (failure: Throwable) {
            logFailure("import", phase, failure)
            throw failure
        }
    }

    suspend fun inspect(context: Context, input: InputStream): EtaBackupSummary = withContext(Dispatchers.IO) {
        EtaBackupJsonStreams.stage(context.applicationContext, input).use { EtaBackupValidation.validate(it) }
    }

    private suspend fun <T> exportRows(load: suspend (Int) -> List<T>, write: suspend (T) -> Unit) {
        var offset = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val page = load(offset)
            for (row in page) {
                currentCoroutineContext().ensureActive()
                write(row)
            }
            if (page.size < EXPORT_PAGE_SIZE) return
            offset += page.size
        }
    }

    private fun ProviderEntity.withoutOAuthSecrets(): ProviderEntity =
        if (authMode == ProviderAuthModes.API_KEY) this else copy(apiKey = "")

    private fun ProviderEntity.awaitingCredentialCleanup(): ProviderEntity =
        if (ProviderAuthModes.isOAuth(authMode)) {
            // 即使提交后进程中断，导入的相同 ID 也不能接上设备中尚未清除的旧授权。
            copy(authMode = ProviderAuthModes.API_KEY, apiKey = "", isEnabled = false)
        } else withoutOAuthSecrets()

    private fun logFailure(operation: String, phase: String, failure: Throwable) {
        if (failure is CancellationException) return
        AndroidAgentLogger.error("Agent backup failed: operation=$operation phase=$phase " +
            "type=${failure.safeLogType()}\n${failure.safeStackTrace()}")
    }
}

/**
 * 把 memlocal 的记忆库整个读成 base64。
 *
 * 导前先关引擎：SQLite 在引擎持有连接时可能还有未落盘的页，
 * 拷出来的主文件会缺尾巴。关掉之后文件是完整的，读完整份就行。
 * 引擎是懒加载的，下次用到会自己重新打开。
 */
private fun readMemoryEngineDb(context: Context): String = runCatching {
    io.github.mangi.eta.agent.memory.MemlocalEngine.close()
    val file = File(File(context.filesDir, "memlocal"), "memory.db")
    // 关引擎是为了让 SQLite 落盘，读完立刻开回来——否则接下来那一轮召回声东击西地落空
    try {
        if (!file.isFile) "" else Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    } finally {
        io.github.mangi.eta.agent.memory.MemlocalEngine.open(context)
    }
}.getOrDefault("")

/**
 * 把备份里的 memlocal 库写回去。
 *
 * 先关引擎再动文件；旧的 -wal/-shm 必须一起删，否则 SQLite 会把残留的 WAL
 * 合进新库，读出来的东西对不上。写失败时把旧文件还原回去。
 */
private fun writeMemoryEngineDb(context: Context, encoded: String): Boolean = runCatching {
    io.github.mangi.eta.agent.memory.MemlocalEngine.close()
    val dir = File(context.filesDir, "memlocal").apply { mkdirs() }
    val target = File(dir, "memory.db")
    val backup = File(dir, "memory.db.import-backup")
    if (target.isFile) target.copyTo(backup, overwrite = true)

    val bytes = Base64.decode(encoded, Base64.NO_WRAP)
    val staging = File(dir, "memory.db.import")
    staging.writeBytes(bytes)
    File(dir, "memory.db-wal").delete()
    File(dir, "memory.db-shm").delete()
    target.delete()
    val moved = staging.renameTo(target)
    if (moved) {
        backup.delete()
        true
    } else {
        staging.delete()
        if (backup.isFile) backup.copyTo(target, overwrite = true)
        false
    }
}.getOrElse { throwable ->
    android.util.Log.w("EtaBackup", "还原记忆库失败", throwable)
    false
}
