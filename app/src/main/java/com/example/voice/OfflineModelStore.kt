package com.example.voice

import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

private const val TAG = "OfflineModelStore"
private const val MAX_ATTEMPTS = 4

data class DownloadProgress(
    val doneBytes: Long,
    val totalBytes: Long,
    val isUnpacking: Boolean = false
) {
    val fraction: Float
        get() = if (totalBytes <= 0) 0f else (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
}

data class OfflineModelsState(
    /** Ids of completely installed voices and Whisper models. */
    val installed: Set<String> = emptySet(),
    val downloads: Map<String, DownloadProgress> = emptyMap(),
    val error: String? = null
)

/** Message is shown to the user as is. */
private class ModelStoreException(message: String) : Exception(message)

/** Downloads, unpacks and deletes the offline speech models below [filesDir]. */
class OfflineModelStore(
    private val filesDir: File,
    private val scope: CoroutineScope,
    private val openAsset: (String) -> InputStream,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val voicesDir get() = File(filesDir, "voices")
    private val whisperRoot get() = File(filesDir, "whisper")
    private val jobs = mutableMapOf<String, Job>()

    private val _state = MutableStateFlow(OfflineModelsState(installed = findInstalled()))
    val state: StateFlow<OfflineModelsState> = _state.asStateFlow()

    fun voiceDir(voice: PiperVoice) = File(voicesDir, voice.folderName)

    fun whisperDir(model: WhisperModel) = File(whisperRoot, model.id)

    // sherpa-onnx aborts the whole process on missing files, so always check this before loading.
    fun isInstalled(voice: PiperVoice): Boolean = voice.isBuiltIn || isCompleteVoice(voiceDir(voice), voice)

    /** Returns the folder of an installed voice. A built-in voice is copied there first, as sherpa-onnx needs files. */
    @Synchronized
    fun prepare(voice: PiperVoice): File {
        val target = voiceDir(voice)
        if (!voice.isBuiltIn || isCompleteVoice(target, voice)) return target
        val temp = File(voicesDir, "${voice.folderName}.copying")
        temp.deleteRecursively()
        for (name in OfflineSpeechCatalog.builtInFiles) {
            val out = File(temp, name)
            out.parentFile?.mkdirs()
            openAsset("voices/${voice.folderName}/$name").use { input -> out.outputStream().use { input.copyTo(it) } }
        }
        target.deleteRecursively()
        if (!temp.renameTo(target)) throw IOException("Cannot move $temp to $target")
        return target
    }

    fun isInstalled(model: WhisperModel): Boolean =
        model.files.all { File(whisperDir(model), it.name).length() == it.sizeBytes }

    fun download(voice: PiperVoice, onInstalled: () -> Unit) =
        startDownload(voice.id, voice.downloadBytes, { isInstalled(voice) }, onInstalled) { installVoice(voice) }

    fun download(model: WhisperModel, onInstalled: () -> Unit) =
        startDownload(model.id, model.downloadBytes, { isInstalled(model) }, onInstalled) {
            installFiles(model.id, whisperDir(model), model.files)
        }

    /** Downloads one chat model to [target]; an interrupted download is continued. */
    fun download(id: String, file: ModelFile, target: File, onInstalled: () -> Unit) {
        val local = file.copy(name = target.name)
        startDownload(id, file.sizeBytes, { target.length() == file.sizeBytes }, onInstalled) {
            installFiles(id, checkNotNull(target.parentFile), listOf(local))
        }
    }

    fun cancelDownload(id: String) {
        jobs[id]?.cancel()
    }

    fun delete(voice: PiperVoice) = deleteDir(voiceDir(voice))

    fun delete(model: WhisperModel) = deleteDir(whisperDir(model))

    fun clearError() = _state.update { it.copy(error = null) }

    private fun deleteDir(dir: File) {
        scope.launch(Dispatchers.IO) {
            dir.deleteRecursively()
            refreshInstalled()
        }
    }

    private fun startDownload(
        id: String,
        totalBytes: Long,
        isComplete: () -> Boolean,
        onInstalled: () -> Unit,
        install: suspend () -> Unit
    ) {
        if (jobs[id]?.isActive == true) return
        _state.update {
            it.copy(downloads = it.downloads + (id to DownloadProgress(0, totalBytes)), error = null)
        }
        jobs[id] = scope.launch {
            try {
                launch(Dispatchers.IO) { install() }.join()
                coroutineContext.ensureActive()
                refreshInstalled()
                if (isComplete()) onInstalled()
            } finally {
                _state.update { it.copy(downloads = it.downloads - id) }
            }
        }
    }

    private suspend fun reportingErrors(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) { // Also linkage and memory errors: a download must never fail silently.
            coroutineContext.ensureActive()
            Log.e(TAG, "Installing offline model failed", e)
            val message = (e as? ModelStoreException)?.message
                ?: "Der Download hat nicht geklappt. Bitte prüfe dein Internet und tippe noch einmal auf den Knopf."
            _state.update { it.copy(error = message) }
        }
    }

    private suspend fun installVoice(voice: PiperVoice) = reportingErrors {
        // commons-compress needs java.nio.file, which Android has since version 8.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            throw ModelStoreException("Diese Stimmen brauchen mindestens Android 8.")
        }
        voicesDir.mkdirs()
        val archive = File(voicesDir, "${voice.folderName}.tar.bz2.part")
        val unpackDir = File(voicesDir, "${voice.folderName}.unpacking")
        try {
            requireFreeSpace(voice.downloadBytes + voice.installedBytes)
            retrying {
                // No checksum is known for the archive, so never append to an older partial file.
                archive.delete()
                downloadTo(voice.url, archive) { done, total ->
                    setProgress(voice.id, DownloadProgress(done, total ?: voice.downloadBytes))
                }
            }
            setProgress(voice.id, DownloadProgress(1, 1, isUnpacking = true))
            unpackDir.deleteRecursively()
            unpackTarBz2(archive, unpackDir)
            val unpacked = File(unpackDir, voice.folderName)
            if (!isCompleteVoice(unpacked, voice)) {
                throw ModelStoreException("Die heruntergeladene Stimme ist unvollständig. Bitte lade sie noch einmal.")
            }
            val target = voiceDir(voice)
            target.deleteRecursively()
            if (!unpacked.renameTo(target)) throw IOException("Cannot move $unpacked to $target")
        } finally {
            archive.delete()
            unpackDir.deleteRecursively()
        }
    }

    private suspend fun installFiles(id: String, dir: File, files: List<ModelFile>) = reportingErrors {
        dir.mkdirs()
        val totalBytes = files.sumOf { it.sizeBytes }
        val alreadyThere = files.sumOf { f ->
            maxOf(File(dir, f.name).length(), File(dir, "${f.name}.part").length())
        }
        requireFreeSpace(totalBytes - alreadyThere)
        var finished = 0L
        for (file in files) {
            val target = File(dir, file.name)
            if (target.length() != file.sizeBytes) {
                val part = File(dir, "${file.name}.part")
                retrying {
                    downloadTo(file.url, part, expectedSize = file.sizeBytes) { done, _ ->
                        setProgress(id, DownloadProgress(finished + done, totalBytes))
                    }
                    if (sha256(part) != file.sha256) {
                        part.delete()
                        throw IOException("Checksum mismatch for ${file.name}")
                    }
                }
                if (!part.renameTo(target)) throw IOException("Cannot move $part to $target")
            }
            finished += file.sizeBytes
        }
    }

    private suspend fun retrying(block: suspend () -> Unit) {
        repeat(MAX_ATTEMPTS - 1) { attempt ->
            try {
                return block()
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                Log.w(TAG, "Download attempt ${attempt + 1} failed", e)
                delay(2_000L * (attempt + 1))
            }
        }
        block()
    }

    /** Continues an existing [target] when [expectedSize] is given and the server supports it. */
    private suspend fun downloadTo(
        url: String,
        target: File,
        expectedSize: Long? = null,
        onProgress: (done: Long, total: Long?) -> Unit
    ) {
        if (expectedSize != null && target.length() == expectedSize) return
        if (expectedSize != null && target.length() > expectedSize) target.delete()
        val existing = if (expectedSize != null) target.length() else 0L
        val request = Request.Builder().url(url)
            .apply { if (existing > 0) header("Range", "bytes=$existing-") }
            .build()
        val call = client.newCall(request)
        coroutineScope {
            // A blocked read does not notice cancellation, so close the connection from outside.
            val watcher = launch {
                try {
                    awaitCancellation()
                } finally {
                    call.cancel()
                }
            }
            call.execute().use { response ->
                if (!response.isSuccessful) throw IOException("HTTP ${response.code} for $url")
                val resumed = response.code == 206
                val start = if (resumed) existing else 0L
                val body = response.body ?: throw IOException("Empty response")
                val total = body.contentLength().takeIf { it >= 0 }?.let { it + start }
                val done = FileOutputStream(target, resumed).use { out ->
                    copy(body.byteStream(), out, start) { onProgress(it, total) }
                }
                val expected = expectedSize ?: total
                if (expected != null && done != expected) throw IOException("Got $done of $expected bytes")
            }
            watcher.cancel()
        }
    }

    private suspend fun copy(
        input: InputStream,
        out: FileOutputStream,
        start: Long,
        onProgress: (Long) -> Unit
    ): Long {
        val buffer = ByteArray(128 * 1024)
        var done = start
        var reported = start
        onProgress(done)
        while (true) {
            coroutineContext.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            done += n
            if (done - reported >= 1_000_000) {
                reported = done
                onProgress(done)
            }
        }
        return done
    }

    private fun requireFreeSpace(bytes: Long) {
        val needed = bytes + 100_000_000L
        if (filesDir.usableSpace < needed) {
            throw ModelStoreException(
                "Zu wenig Speicherplatz. Bitte mach etwa ${needed / 1_000_000} MB auf deinem Gerät frei."
            )
        }
    }

    private fun setProgress(id: String, progress: DownloadProgress) = _state.update {
        if (id in it.downloads) it.copy(downloads = it.downloads + (id to progress)) else it
    }

    private fun refreshInstalled() = _state.update { it.copy(installed = findInstalled()) }

    private fun findInstalled(): Set<String> =
        (OfflineSpeechCatalog.builtInVoices + OfflineSpeechCatalog.piperVoices).filter(::isInstalled).map { it.id }.toSet() +
            OfflineSpeechCatalog.whisperModels.filter(::isInstalled).map { it.id }

    companion object {
        fun isCompleteVoice(dir: File, voice: PiperVoice): Boolean =
            File(dir, voice.onnxFileName).length() > 0 &&
                File(dir, "tokens.txt").length() > 0 &&
                File(dir, "espeak-ng-data/phontab").length() > 0 &&
                File(dir, "espeak-ng-data/de_dict").length() > 0

        @RequiresApi(Build.VERSION_CODES.O)
        suspend fun unpackTarBz2(archive: File, targetDir: File) {
            val root = targetDir.canonicalFile
            TarArchiveInputStream(BZip2CompressorInputStream(archive.inputStream().buffered(), true)).use { tar ->
                while (true) {
                    coroutineContext.ensureActive()
                    // Android can bring its own older commons-compress, where getNextEntry() has another
                    // signature. This deprecated method is the same in both.
                    @Suppress("DEPRECATION")
                    val entry = tar.nextTarEntry ?: break
                    val out = File(root, entry.name).canonicalFile
                    if (!out.path.startsWith(root.path + File.separator)) {
                        throw IOException("Entry outside of target folder: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        out.mkdirs()
                    } else if (entry.isFile) {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { tar.copyTo(it) }
                    }
                }
            }
        }

        private fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
