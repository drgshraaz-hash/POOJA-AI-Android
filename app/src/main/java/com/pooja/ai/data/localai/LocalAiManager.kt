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
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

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
    val blockingReason: String?
)

/**
 * Owns the DREAM Personal AI model lifecycle: availability/resource checks,
 * GGUF import, cancellable download, validation and generation hand-off.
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

    val modelFile: File
        get() = File(modelDir, MODEL_FILE)

    private val tempFile: File
        get() = File(modelDir, "$MODEL_FILE.part")

    val modelDisplayName: String
        get() = prefs.getString(KEY_DISPLAY_NAME, null)?.takeIf { it.isNotBlank() } ?: modelFile.name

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

    fun status(): LocalAiStatus {
        val engineAvailable = try { engine.isAvailable() } catch (e: Exception) { false }
        val engineDetail = try { engine.availabilityDetail() } catch (e: Exception) { "Engine status पढ़ी नहीं जा सकी: ${e.localizedMessage}" }
        val file = modelFile
        val present = file.exists() && file.isFile
        val modelError = if (present) LocalAiPolicy.validateModelFile(file) else null
        val modelValid = present && modelError == null
        val device = deviceResources()
        val size = if (present) file.length() else 0L
        val resourceCheck = if (modelValid) LocalAiPolicy.checkResources(size, device) else null
        val reasons = mutableListOf<String>()
        if (!modelValid) {
            reasons += modelError ?: "DREAM Personal AI model इंस्टॉल नहीं है। Settings में GGUF model import या download करें।"
        }
        if (!engineAvailable) {
            reasons += "Native inference engine उपलब्ध नहीं है (libdream_llama.so bundled नहीं है)।"
        }
        if (resourceCheck != null && !resourceCheck.ok) {
            reasons += resourceCheck.message
        }
        val ready = engineAvailable && modelValid && resourceCheck?.ok == true
        val blocking = if (ready) null else reasons.joinToString("\n")
        val statusText = when {
            ready -> "तैयार • ${modelDisplayName} (${LocalAiPolicy.formatBytes(size)}) — पूरी तरह फोन पर, बिना internet।"
            modelValid && engineAvailable && resourceCheck?.ok == false -> "Model मिला पर इस फोन के resources कम हैं: ${resourceCheck.message}"
            modelValid && !engineAvailable -> "Model मिला (${LocalAiPolicy.formatBytes(size)}), लेकिन native llama.cpp engine bundled नहीं है।"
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
            blockingReason = blocking
        )
    }

    /** Cancels any in-flight generation or download. */
    fun cancel() {
        try { engine.cancel() } catch (ignored: Exception) {}
    }

    suspend fun generate(
        prompt: String,
        history: List<AiTurn>,
        memoryContext: String,
        systemPrompt: String,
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
            memoryContext = memoryContext
        )
        return engine.generate(request, onDelta)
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
            finalizeModel(temp, "dream-personal.gguf", sha256(temp))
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

    private fun finalizeModel(temp: File, displayName: String, sha256: String): Result<String> {
        val target = modelFile
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) {
            // Fallback copy if rename fails on the same filesystem unexpectedly.
            try {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            } catch (e: Exception) {
                temp.delete()
                return Result.failure(Exception("Model फ़ाइल सेव नहीं हो सकी: ${e.localizedMessage}"))
            }
        }
        prefs.edit()
            .putString(KEY_DISPLAY_NAME, displayName.take(120))
            .putString(KEY_SHA256, sha256)
            .putLong(KEY_SIZE, target.length())
            .putLong(KEY_INSTALLED_AT, System.currentTimeMillis())
            .apply()
        return Result.success(
            "Model import हो गया: ${displayName.take(120)} (${LocalAiPolicy.formatBytes(target.length())})।"
        )
    }

    fun deleteModel(): Boolean {
        val removed = modelFile.delete()
        tempFile.delete()
        prefs.edit().clear().apply()
        return removed
    }

    fun modelSha256(): String = prefs.getString(KEY_SHA256, null).orEmpty()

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
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_SHA256 = "sha256"
        private const val KEY_SIZE = "size"
        private const val KEY_INSTALLED_AT = "installed_at"
    }
}
