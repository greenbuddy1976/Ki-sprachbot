package com.example.data.local

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

sealed class ModelImportResult {
    data class Success(val model: LocalModelEntity) : ModelImportResult()
    data class Error(val message: String) : ModelImportResult()
}

class StimmKiRepository(
    private val context: Context,
    private val chatDao: ChatDao,
    private val modelDao: LocalModelDao
) {
    private val modelsDir: File
        get() = File(context.filesDir, "models").apply { if (!exists()) mkdirs() }

    val sessions: Flow<List<ChatSessionEntity>> = chatDao.observeSessions()
    val localModels: Flow<List<LocalModelEntity>> = modelDao.observeModels()

    fun observeMessages(sessionId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeMessages(sessionId)

    suspend fun getMessagesOnce(sessionId: Long): List<ChatMessageEntity> =
        chatDao.getMessagesOnce(sessionId)

    suspend fun createSession(title: String, personaId: String): Long =
        chatDao.insertSession(
            ChatSessionEntity(
                title = title,
                personaId = personaId,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
        )

    suspend fun updateSessionTitle(sessionId: Long, title: String) {
        chatDao.updateSessionMeta(sessionId, title.take(64), System.currentTimeMillis())
    }

    suspend fun updateSessionPersona(sessionId: Long, personaId: String) {
        chatDao.updateSessionPersona(sessionId, personaId, System.currentTimeMillis())
    }

    suspend fun addMessage(
        sessionId: Long,
        role: String,
        content: String,
        source: String,
        sourceDetail: String? = null
    ): Long {
        val now = System.currentTimeMillis()
        val id = chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                source = source,
                sourceDetail = sourceDetail,
                createdAt = now
            )
        )
        chatDao.touchSession(sessionId, now)
        return id
    }

    suspend fun deleteSession(sessionId: Long) = chatDao.deleteSession(sessionId)

    suspend fun clearAllSessions() = chatDao.deleteAllSessions()

    suspend fun getModelById(id: Long): LocalModelEntity? = modelDao.getModelById(id)

    suspend fun importModelFromUri(uri: Uri): ModelImportResult = withContext(Dispatchers.IO) {
        val rawName = resolveDisplayName(uri) ?: "lokales_modell.task"
        val lower = rawName.lowercase()
        val validExt = ALLOWED_EXTENSIONS.any { lower.endsWith(it) }
        if (!validExt) {
            return@withContext ModelImportResult.Error(
                "Bitte wähle eine kompatible Modelldatei (.task, .bin oder .litertlm)."
            )
        }

        val sanitizedFileName = "${System.currentTimeMillis()}_${
            rawName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        }"
        val targetFile = File(modelsDir, sanitizedFileName)

        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return@withContext ModelImportResult.Error("Die ausgewählte Datei konnte nicht geöffnet werden.")

            input.use { inStream ->
                FileOutputStream(targetFile).use { outStream ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (inStream.read(buffer).also { read = it } != -1) {
                        outStream.write(buffer, 0, read)
                    }
                    outStream.flush()
                }
            }

            val sizeBytes = targetFile.length()
            if (sizeBytes <= 0L) {
                targetFile.delete()
                return@withContext ModelImportResult.Error("Die ausgewählte Datei ist leer.")
            }

            val displayName = rawName
                .substringBeforeLast('.')
                .replace('_', ' ')
                .replace('-', ' ')
                .trim()
                .ifBlank { rawName }

            val entity = LocalModelEntity(
                displayName = displayName,
                fileName = rawName,
                filePath = targetFile.absolutePath,
                sizeBytes = sizeBytes,
                importedAt = System.currentTimeMillis()
            )
            val id = modelDao.insertModel(entity)
            ModelImportResult.Success(entity.copy(id = id))
        } catch (e: Exception) {
            if (targetFile.exists()) targetFile.delete()
            ModelImportResult.Error(
                e.localizedMessage ?: "Import fehlgeschlagen. Prüfe den freien Speicherplatz."
            )
        }
    }

    fun downloadTarget(fileName: String): File = File(modelsDir, fileName)

    /** Adds a model that was downloaded to [downloadTarget], unless it is already listed. */
    suspend fun registerDownloadedModel(file: File, displayName: String): LocalModelEntity =
        modelDao.getModelByFileName(file.name) ?: LocalModelEntity(
            displayName = displayName,
            fileName = file.name,
            filePath = file.absolutePath,
            sizeBytes = file.length()
        ).let { it.copy(id = modelDao.insertModel(it)) }

    suspend fun deleteModel(model: LocalModelEntity) = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(model.filePath)
            if (f.exists()) f.delete()
        }
        modelDao.deleteModelById(model.id)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()
    }

    companion object {
        private val ALLOWED_EXTENSIONS = listOf(".task", ".bin", ".litertlm")
    }
}
