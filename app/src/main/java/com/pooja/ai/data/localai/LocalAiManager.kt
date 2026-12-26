package com.pooja.ai.data.localai

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.pooja.ai.data.repository.AiTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** A GGUF model installed in app-private storage. */
data class LocalModelInfo(
    val id: String,
    val displayName: String,
    val path: String,
    val sizeBytes: Long,
    val sha256: String,
    val installedAt: Long,
    val valid: Boolean,
    val validationError: String?,
    val active: Boolean
)

/** A curated, manually-triggered GGUF download suggestion (never auto-downloaded). */
data class RecommendedLocalModel(
    val id: String,
    val displayName: String,
    val url: String,
    val sha256: String,
    val sizeBytes: Long,
    val quant: String,
    val note: String
)

data class LocalAiStatus(
    val engineAvailable: Boolean,
    val engineDetail: String,
    val modelPresent: Boolean,
    val modelValid: Boolean,
    val modelDisplayName: String,
    val modelPath: String,
    val modelSizeBytes: Long,
    val modelError: String?,
    val device: DeviceResourceSnapshot,
    val resourceCheck: LocalAiResourceCheck?,
    val ready: Boolean,
    val statusText: String,
    val blockingReason: String?,
    val models: List<LocalModelInfo> = emptyList(),
    val activeModelId: String = ""
)

/**
 * Owns the DREAM Personal AI model lifecycle: availability/resource checks,
 * GGUF import from Android storage, cancellable URL download, SHA-256
 * verification, model selection/switch/delete and generation hand-off.
 * It never fabricates a local AI answer: without the native engine/model it
 * returns an explicit blocking reason.
 */
class LocalAiManager(
    context: Context,
    private val engine: LocalAiEngine = LlamaCppEngine()
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val modelDir: File
        get() = File(appContext.filesDir, MODEL_DIR).apply { if (!exists()) mkdirs() }

    private val tempFile: File
        get() = File(modelDir, "download.part")

    /** Currently selected model file; points to the legacy default path if none is installed. */
    val modelFile: File
        get() {
            val id = resolveActiveId()
            return if (id.isNotBlank()) File(modelDir, id) else File(modelDir, MODEL_FILE)
        }

    val modelDisplayName: String
        get() {
            val id = resolveActiveId()
            if (id.isBlank()) return MODEL_FILE
            return metaName(id)
        }

    fun recommendedModels(): List<RecommendedLocalModel> = RECOMMENDED_MODELS

    fun deviceResources(): DeviceResourceSnapshot {
        var totalRam = 0L
        var availRam = 0L
        try {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            totalRam = info.totalMem
            availRam = info.availMem
        } catch (ignored: Exception) {
        }
        var availStorage = 0L
        try {
            val target = if (modelDir.exists()) modelDir else appContext.filesDir
            val stat = StatFs(target.absolutePath)
            availStorage = stat.availableBytes
        } catch (ignored: Exception) {
        }
        return DeviceResourceSnapshot(
            totalRamBytes = totalRam,
            availableRamBytes = availRam,
            availableStorageBytes = availStorage
        )
    }

    fun listModels(): List<LocalModelInfo> {
        val active = resolveActiveId()
        val files = modelDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", ignoreCase = true) && !it.name.endsWith(".part") }
            ?.sortedWith(compareByDescending<File> { metaInstalledAt(it.name) }.thenBy { it.name.lowercase() })
            .orEmpty()
        return files.map { file ->
            val error = LocalAiPolicy.validateModelFile(file)
            LocalModelInfo(
                id = file.name,
                displayName = metaName(file.name),
                path = file.absolutePath,
                sizeBytes = file.length(),
                sha256 = metaSha(file.name),
                installedAt = metaInstalledAt(file.name),
                valid = error == null,
                validationError = error,
                active = file.name == active
            )
        }
    }

    fun status(): LocalAiStatus {
        val engineAvailable = try { engine.isAvailable() } catch (e: Exception) { false }
        val engineDetail = try {
            engine.availabilityDetail()
        } catch (e: Exception) {
            "Engine status पढ़ी नहीं जा सकी: ${e.localizedMessage}"
        }
        val models = listModels()
        val activeId = resolveActiveId()
        val file = modelFile
        val present = activeId.isNotBlank() && file.exists() && file.isFile
        val modelError = when {
            present -> LocalAiPolicy.validateModelFile(file)
            models.isEmpty() -> "DREAM Personal AI model इंस्टॉल नहीं है। Settings में GGUF model import या download करें।"
            else -> "चुना हुआ model नहीं मिला — दूसरा model switch करें या फिर से import करें।"
        }
        val modelValid = present && modelError == null
        val device = deviceResources()
        val size = if (present) file.length() else 0L
        val resourceCheck = if (modelValid) LocalAiPolicy.checkResources(size, device) else null
        val reasons = mutableListOf<String>()
        if (!modelValid) {
            reasons += modelError ?: "DREAM Personal AI model उपलब्ध नहीं है।"
        } else if (resourceCheck != null && !resourceCheck.ok) {
            reasons += resourceCheck.message
        }
        if (!engineAvailable) {
            reasons += "Native inference engine उपलब्ध नहीं है (libdream_llama.so load नहीं हुआ)।"
        }
        val ready = engineAvailable && modelValid && resourceCheck?.ok == true
        val blocking = if (ready) null else reasons.joinToString("\n")
        val statusText = when {
            ready -> "तैयार • $modelDisplayName (${LocalAiPolicy.formatBytes(size)}) — पूरी तरह फोन पर, बिना internet।"
            modelValid && engineAvailable && resourceCheck?.ok == false ->
                "Model मिला पर इस फोन के resources कम हैं: ${resourceCheck.message}"
            modelValid && !engineAvailable ->
                "Model मिला (${LocalAiPolicy.formatBytes(size)}), लेकिन native llama.cpp engine load नहीं हुआ।"
            else -> "तैयार नहीं — पहले compatible GGUF model import/download करें और native engine उपलब्ध होना चाहिए।"
        }
        return LocalAiStatus(
            engineAvailable = engineAvailable,
            engineDetail = engineDetail,
            modelPresent = present,
            modelValid = modelValid,
            modelDisplayName = modelDisplayName,
            modelPath = file.absolutePath,
            modelSizeBytes = size,
            modelError = modelError,
            device = device,
            resourceCheck = resourceCheck,
            ready = ready,
            statusText = statusText,
            blockingReason = blocking,
            models = models,
            activeModelId = activeId
        )
    }

    /** Cancels any in-flight generation or download. */
    fun cancel() {
        try { engine.cancel() } catch (ignored: Exception) {}
    }

    /** Releases engine resources (manager remains safe to query). */
    fun close() {
        cancel()
        try { engine.close() } catch (ignored: Exception) {}
    }

    suspend fun generate(
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        systemPrompt: String,
        temperature: Float = 0.7f,
        contextSize: Int = 2048,
        maxTokens: Int = 384,
        onDelta: (String) -> Unit
    ): Result<String> {
        val current = status()
        if (!current.ready) {
            return Result.failure(
                Exception(
                    "DREAM Personal AI अभी तैयार नहीं है:\n" +
                        (current.blockingReason ?: current.statusText)
                )
            )
        }
        val request = LocalAiRequest(
            modelPath = current.modelPath,
            systemPrompt = systemPrompt,
            prompt = prompt,
            history = history,
            memoryContext = memoryContext,
            maxTokens = maxTokens,
            temperature = temperature,
            contextSize = contextSize
        )
        return engine.generate(request, onDelta)
    }

    /** Switches the active model after validating the GGUF and device resources. */
    fun switchModel(id: String): Result<String> {
        val file = File(modelDir, id)
        if (!file.exists() || !file.isFile) {
            return Result.failure(Exception("चुना हुआ model नहीं मिला।"))
        }
        LocalAiPolicy.validateModelFile(file)?.let { return Result.failure(Exception(it)) }
        val check = LocalAiPolicy.checkResources(file.length(), deviceResources())
        if (!check.ok) return Result.failure(Exception(check.message))
        cancel()
        prefs.edit().putString(KEY_ACTIVE_ID, id).apply()
        syncLegacyMetadata(id)
        return Result.success("Active model: ${metaName(id)} (${LocalAiPolicy.formatBytes(file.length())})")
    }

    /** Imports a user-picked GGUF file into private app storage with validation and progress. */
    suspend fun importModel(
        uri: Uri,
        onProgress: (downloadedBytes: Long, totalBytes: Long?, label: String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val temp = tempFile
        try {
            temp.delete()
            val resolver = appContext.contentResolver
            var displayName = "dream-personal.gguf"
            var declaredSize: Long? = null
            try {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0) {
                            displayName = cursor.getString(nameIndex)?.takeIf { it.isNotBlank() } ?: displayName
                        }
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                            declaredSize = cursor.getLong(sizeIndex).takeIf { it > 0 }
                        }
                    }
                }
            } catch (ignored: Exception) {
            }
            declaredSize?.let { size ->
                LocalAiPolicy.validateModelSize(size)?.let { return@withContext Result.failure(Exception(it)) }
                val device = deviceResources()
                if (device.availableStorageBytes < LocalAiPolicy.requiredStorageBytes(size)) {
                    return@withContext Result.failure(
                        Exception(
                            "Storage कम है: import के लिए ${LocalAiPolicy.formatBytes(LocalAiPolicy.requiredStorageBytes(size))} चाहिए, " +
                                "अभी ${LocalAiPolicy.formatBytes(device.availableStorageBytes)} उपलब्ध है।"
                        )
                    )
                }
            }
            val input = resolver.openInputStream(uri)
                ?: return@withContext Result.failure(Exception("चुनी हुई model फ़ाइल नहीं खुल सकी।"))
            input.use { source ->
                FileOutputStream(temp).use { target ->
                    val buffer = ByteArray(256 * 1024)
                    val header = ByteArray(4)
                    var headerRead = 0
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = source.read(buffer)
                        if (read <= 0) break
                        if (headerRead < 4) {
                            val take = minOf(4 - headerRead, read)
                            System.arraycopy(buffer, 0, header, headerRead, take)
                            headerRead += take
                        }
                        total += read
                        if (total > LocalAiPolicy.MAX_MODEL_BYTES) {
                            throw IllegalArgumentException("Model फ़ाइल ${LocalAiPolicy.formatBytes(LocalAiPolicy.MAX_MODEL_BYTES)} से बड़ी है।")
                        }
                        target.write(buffer, 0, read)
                        onProgress(total, declaredSize, "Model import हो रहा है…")
                    }
                    if (headerRead < 4 || !LocalAiPolicy.isGgufMagic(header)) {
                        throw IllegalArgumentException("यह valid GGUF model नहीं है (GGUF magic नहीं मिला)।")
                    }
                    LocalAiPolicy.validateModelSize(total)?.let { throw IllegalArgumentException(it) }
                    val device = deviceResources()
                    val check = LocalAiPolicy.checkResources(total, device)
                    if (!check.ok) throw IllegalArgumentException(check.message)
                }
            }
            finalizeModel(temp, displayName, sha256(temp))
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            Result.failure(Exception(e.localizedMessage ?: "Model import विफल रहा।"))
        }
    }

    /**
     * Downloads a GGUF model from an http(s) URL into app storage with
     * progress, resource checks, optional SHA-256 verification and cancellation.
     * Cancelling the coroutine cancels the HTTP call and removes the partial file.
     */
    suspend fun downloadModel(
        url: String,
        expectedSha256: String?,
        onProgress: (downloadedBytes: Long, totalBytes: Long?, label: String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        LocalAiPolicy.validateDownloadUrl(url)?.let { return@withContext Result.failure(Exception(it)) }
        val expected = expectedSha256?.trim().orEmpty()
        if (!LocalAiPolicy.isValidSha256(expected)) {
            return@withContext Result.failure(Exception("SHA-256 64 hex characters का होना चाहिए (या खाली छोड़ें)।"))
        }
        val temp = tempFile
        val request = Request.Builder().url(url.trim()).get().build()
        val call = httpClient.newCall(request)
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            temp.delete()
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        Exception("Download विफल: HTTP ${response.code} ${response.message}")
                    )
                }
                val body = response.body ?: return@withContext Result.failure(Exception("Download response खाली है।"))
                val contentLength = body.contentLength().takeIf { it > 0 }
                contentLength?.let { size ->
                    LocalAiPolicy.validateModelSize(size)?.let { return@withContext Result.failure(Exception(it)) }
                    val device = deviceResources()
                    if (device.availableStorageBytes < LocalAiPolicy.requiredStorageBytes(size)) {
                        return@withContext Result.failure(
                            Exception(
                                "Storage कम है: download के लिए ${LocalAiPolicy.formatBytes(LocalAiPolicy.requiredStorageBytes(size))} चाहिए, " +
                                    "अभी ${LocalAiPolicy.formatBytes(device.availableStorageBytes)} उपलब्ध है।"
                            )
                        )
                    }
                }
                val digest = MessageDigest.getInstance("SHA-256")
                body.byteStream().use { source ->
                    FileOutputStream(temp).use { target ->
                        val buffer = ByteArray(256 * 1024)
                        val header = ByteArray(4)
                        var headerRead = 0
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = source.read(buffer)
                            if (read <= 0) break
                            if (headerRead < 4) {
                                val take = minOf(4 - headerRead, read)
                                System.arraycopy(buffer, 0, header, headerRead, take)
                                headerRead += take
                            }
                            total += read
                            if (total > LocalAiPolicy.MAX_MODEL_BYTES) {
                                throw IllegalArgumentException("Model ${LocalAiPolicy.formatBytes(LocalAiPolicy.MAX_MODEL_BYTES)} से बड़ा है।")
                            }
                            digest.update(buffer, 0, read)
                            target.write(buffer, 0, read)
                            onProgress(total, contentLength, "Model download हो रहा है…")
                        }
                        if (headerRead < 4 || !LocalAiPolicy.isGgufMagic(header)) {
                            throw IllegalArgumentException("Download की गई फ़ाइल valid GGUF model नहीं है (GGUF magic नहीं मिला)।")
                        }
                        LocalAiPolicy.validateModelSize(total)?.let { throw IllegalArgumentException(it) }
                        val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                        if (expected.isNotBlank() && !actualSha.equals(expected, ignoreCase = true)) {
                            throw IllegalArgumentException("SHA-256 match नहीं हुआ — download अधूरा/बदला हुआ हो सकता है। फ़ाइल delete कर दी गई।")
                        }
                        val check = LocalAiPolicy.checkResources(total, deviceResources())
                        if (!check.ok) throw IllegalArgumentException(check.message)
                        onProgress(total, total, "Model verify हो गया — तैयार किया जा रहा है…")
                    }
                }
            }
            val displayName = displayNameFromUrl(url)
            finalizeModel(temp, displayName, sha256(temp), preferredFileName = displayName)
        } catch (e: CancellationException) {
            temp.delete()
            throw e
        } catch (e: Exception) {
            temp.delete()
            val msg = if (e is java.io.IOException) "Download रद्द/विफल हुआ: ${e.localizedMessage ?: "network error"}" else (e.localizedMessage ?: "Download विफल रहा।")
            Result.failure(Exception(msg))
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun displayNameFromUrl(url: String): String {
        val pathName = url.toHttpUrlOrNull()?.pathSegments?.lastOrNull()?.takeIf { it.isNotBlank() }
            ?: "dream-personal.gguf"
        val cleaned = pathName.substringAfterLast('/').let { if (it.endsWith(".gguf", true)) it else "$it.gguf" }
        return cleaned.take(120)
    }

    private fun sanitizeModelId(displayName: String): String {
        val base = displayName
            .substringBeforeLast('.')
            .lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .trim('-', '_')
            .take(48)
            .ifBlank { "dream-model" }
        var candidate = "$base.gguf"
        var counter = 2
        while (File(modelDir, candidate).exists()) {
            candidate = "$base-$counter.gguf"
            counter++
        }
        return candidate
    }

    private fun finalizeModel(
        temp: File,
        displayName: String,
        sha256: String,
        preferredFileName: String? = null
    ): Result<String> {
        val id = when {
            !preferredFileName.isNullOrBlank() && sanitizeStoredName(preferredFileName) != null -> {
                val clean = sanitizeStoredName(preferredFileName)!!
                if (File(modelDir, clean).exists()) sanitizeModelId(clean) else clean
            }
            else -> sanitizeModelId(displayName)
        }
        val target = File(modelDir, id)
        if (!temp.renameTo(target)) {
            try {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            } catch (e: Exception) {
                temp.delete()
                return Result.failure(Exception("Model फ़ाइल सेव नहीं हो सकी: ${e.localizedMessage}"))
            }
        }
        val cleanDisplay = displayName.trim().take(120).ifBlank { id }
        val installedAt = System.currentTimeMillis()
        prefs.edit()
            .putString(metaNameKey(id), cleanDisplay)
            .putString(metaShaKey(id), sha256)
            .putLong(metaTimeKey(id), installedAt)
            .putString(KEY_ACTIVE_ID, id)
            .apply()
        syncLegacyMetadata(id)
        return Result.success(
            "Model तैयार हो गया: $cleanDisplay (${LocalAiPolicy.formatBytes(target.length())}) — अब active है।"
        )
    }

    private fun sanitizeStoredName(name: String): String? {
        val clean = name.substringAfterLast('/').trim()
        if (clean.isBlank() || clean.contains("..") || clean.contains('\\')) return null
        if (!clean.endsWith(".gguf", ignoreCase = true)) return null
        if (!clean.matches(Regex("[A-Za-z0-9._-]{1,120}"))) return null
        return clean
    }

    /** Deletes the active model (kept for existing callers). */
    fun deleteModel(): Boolean = deleteModel(resolveActiveId())

    fun deleteModel(id: String): Boolean {
        if (id.isBlank() || id.contains('/') || id.contains('\\') || id.contains("..")) return false
        if (!id.endsWith(".gguf", ignoreCase = true)) return false
        val target = File(modelDir, id)
        val removed = target.exists() && target.delete()
        tempFile.delete()
        val editor = prefs.edit()
        editor.remove(metaNameKey(id))
        editor.remove(metaShaKey(id))
        editor.remove(metaTimeKey(id))
        if (prefs.getString(KEY_ACTIVE_ID, null) == id) {
            editor.remove(KEY_ACTIVE_ID)
        }
        editor.apply()
        if (prefs.getString(KEY_ACTIVE_ID, null).isNullOrBlank()) {
            val next = modelDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".gguf", true) && !it.name.endsWith(".part") }
                ?.sortedByDescending { metaInstalledAt(it.name) }
                ?.firstOrNull()
            if (next != null) {
                prefs.edit().putString(KEY_ACTIVE_ID, next.name).apply()
                syncLegacyMetadata(next.name)
            } else {
                prefs.edit().remove(KEY_DISPLAY_NAME).remove(KEY_SHA256).remove(KEY_SIZE).remove(KEY_INSTALLED_AT).apply()
            }
        }
        return removed
    }

    fun modelSha256(): String = metaSha(resolveActiveId())

    private fun resolveActiveId(): String {
        val stored = prefs.getString(KEY_ACTIVE_ID, null)?.takeIf { it.isNotBlank() }
        if (stored != null && File(modelDir, stored).isFile) return stored
        val legacy = File(modelDir, MODEL_FILE)
        if (legacy.isFile) {
            prefs.edit().putString(KEY_ACTIVE_ID, MODEL_FILE).apply()
            syncLegacyMetadata(MODEL_FILE)
            return MODEL_FILE
        }
        val candidate = modelDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".gguf", true) && !it.name.endsWith(".part") }
            ?.sortedByDescending { metaInstalledAt(it.name) }
            ?.firstOrNull()
        if (candidate != null) {
            prefs.edit().putString(KEY_ACTIVE_ID, candidate.name).apply()
            syncLegacyMetadata(candidate.name)
            return candidate.name
        }
        return ""
    }

    private fun syncLegacyMetadata(id: String) {
        val file = File(modelDir, id)
        prefs.edit()
            .putString(KEY_DISPLAY_NAME, metaName(id))
            .putString(KEY_SHA256, metaSha(id))
            .putLong(KEY_SIZE, if (file.exists()) file.length() else 0L)
            .putLong(KEY_INSTALLED_AT, metaInstalledAt(id))
            .apply()
    }

    private fun metaName(id: String): String {
        if (id.isBlank()) return MODEL_FILE
        prefs.getString(metaNameKey(id), null)?.takeIf { it.isNotBlank() }?.let { return it }
        if (id == MODEL_FILE) {
            prefs.getString(KEY_DISPLAY_NAME, null)?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return id
    }

    private fun metaSha(id: String): String {
        if (id.isBlank()) return ""
        prefs.getString(metaShaKey(id), null)?.takeIf { it.isNotBlank() }?.let { return it }
        if (id == MODEL_FILE) return prefs.getString(KEY_SHA256, null).orEmpty()
        return ""
    }

    private fun metaInstalledAt(id: String): Long {
        val stored = prefs.getLong(metaTimeKey(id), 0L)
        if (stored > 0L) return stored
        if (id == MODEL_FILE) {
            val legacy = prefs.getLong(KEY_INSTALLED_AT, 0L)
            if (legacy > 0L) return legacy
        }
        return File(modelDir, id).lastModified()
    }

    private fun sha256(file: File): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            ""
        }
    }

    companion object {
        const val MODEL_DIR = "local_ai"
        const val MODEL_FILE = "dream-personal.gguf"
        private const val PREFS_NAME = "dream_local_ai"
        private const val KEY_ACTIVE_ID = "active_model_id"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_SHA256 = "sha256"
        private const val KEY_SIZE = "size"
        private const val KEY_INSTALLED_AT = "installed_at"

        private fun metaNameKey(id: String) = "meta_name_$id"
        private fun metaShaKey(id: String) = "meta_sha_$id"
        private fun metaTimeKey(id: String) = "meta_time_$id"

        /**
         * Curated GGUF suggestions shown in Settings. They are NEVER downloaded
         * automatically: the user taps a suggestion, reviews URL/SHA-256, then
         * explicitly starts the download.
         */
        val RECOMMENDED_MODELS: List<RecommendedLocalModel> = listOf(
            RecommendedLocalModel(
                id = "qwen2.5-1.5b-instruct-q4_k_m",
                displayName = "Qwen 2.5 1.5B Instruct (Q4_K_M)",
                url = "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
                sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e",
                sizeBytes = 1_117_320_736L,
                quant = "Q4_K_M • ~1.04 GB",
                note = "Recommended — अच्छा Hindi/Hinglish समझने वाला instruct model, 8 GB RAM फोन के लिए."
            ),
            RecommendedLocalModel(
                id = "qwen3-1.7b-q4_k_m",
                displayName = "Qwen 3 1.7B (Q4_K_M)",
                url = "https://huggingface.co/unsloth/Qwen3-1.7B-GGUF/resolve/main/Qwen3-1.7B-Q4_K_M.gguf",
                sha256 = "b139949c5bd74937ad8ed8c8cf3d9ffb1e99c866c823204dc42c0d91fa181897",
                sizeBytes = 1_107_409_472L,
                quant = "Q4_K_M • ~1.03 GB",
                note = "Qwen 3 1.7B — नया reasoning model; thinking output बंद/सीमित रखने के लिए system prompt में कहें."
            ),
            RecommendedLocalModel(
                id = "qwen2.5-0.5b-instruct-q4_k_m",
                displayName = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
                url = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
                sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
                sizeBytes = 491_400_032L,
                quant = "Q4_K_M • ~469 MB",
                note = "कम RAM/जल्दी जवाब — हल्का Hindi/Hinglish chat, कम सटीकता."
            )
        )
    }
}
