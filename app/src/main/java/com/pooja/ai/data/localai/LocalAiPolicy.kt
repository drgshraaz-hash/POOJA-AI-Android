package com.pooja.ai.data.localai

import java.io.File

/** Snapshot of real device memory/storage used for local-model preflight checks. */
data class DeviceResourceSnapshot(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val availableStorageBytes: Long
)

data class LocalAiResourceCheck(
    val ok: Boolean,
    val message: String,
    val requiredRamBytes: Long,
    val requiredStorageBytes: Long
)

/**
 * Pure local-model policy shared by the runtime, UI and JVM tests.
 *
 * These are conservative guards, not performance guarantees: a GGUF file must
 * have the real `GGUF` magic, is capped at 8 GB, needs extra storage headroom
 * for temporary/cache writes and needs roughly model size + KV/context overhead
 * + 512 MB RAM headroom to avoid an OOM kill on phones.
 */
object LocalAiPolicy {

    const val MIN_MODEL_BYTES = 1L * 1024L * 1024L // 1 MB minimum sanity guard
    const val MAX_MODEL_BYTES = 8L * 1024L * 1024L * 1024L // 8 GB hard cap
    const val STORAGE_HEADROOM_BYTES = 256L * 1024L * 1024L
    const val RAM_HEADROOM_BYTES = 512L * 1024L * 1024L
    const val RAM_OVERHEAD_PERCENT = 33L // ~1/3 extra for context/KV/compute buffers

    fun requiredRamBytes(modelBytes: Long): Long {
        if (modelBytes <= 0L) return RAM_HEADROOM_BYTES
        return modelBytes + (modelBytes * RAM_OVERHEAD_PERCENT / 100L) + RAM_HEADROOM_BYTES
    }

    fun requiredStorageBytes(modelBytes: Long): Long {
        if (modelBytes <= 0L) return STORAGE_HEADROOM_BYTES
        return modelBytes + STORAGE_HEADROOM_BYTES
    }

    /** True only when the first four bytes are ASCII `GGUF`. */
    fun isGgufMagic(header: ByteArray): Boolean {
        if (header.size < 4) return false
        return header[0].toInt() == 0x47 && // G
            header[1].toInt() == 0x47 && // G
            header[2].toInt() == 0x55 && // U
            header[3].toInt() == 0x46 // F
    }

    fun validateModelFile(file: File): String? {
        if (!file.exists() || !file.isFile) return "Model फ़ाइल मौजूद नहीं है।"
        val length = file.length()
        if (length < MIN_MODEL_BYTES) return "Model फ़ाइल बहुत छोटी है (${formatBytes(length)}) — पूरा GGUF model import करें।"
        if (length > MAX_MODEL_BYTES) return "Model फ़ाइल ${formatBytes(MAX_MODEL_BYTES)} से बड़ी नहीं हो सकती।"
        val header = try {
            file.inputStream().use { input ->
                val buffer = ByteArray(4)
                val read = input.read(buffer)
                if (read < 4) ByteArray(0) else buffer
            }
        } catch (e: Exception) {
            return "Model फ़ाइल पढ़ी नहीं जा सकी: ${e.localizedMessage ?: "I/O error"}"
        }
        if (!isGgufMagic(header)) return "यह valid GGUF model नहीं है (GGUF magic नहीं मिला)। llama.cpp compatible .gguf फ़ाइल चुनें।"
        return null
    }

    fun validateModelSize(sizeBytes: Long): String? = when {
        sizeBytes < MIN_MODEL_BYTES -> "Model फ़ाइल बहुत छोटी है (${formatBytes(sizeBytes)})।"
        sizeBytes > MAX_MODEL_BYTES -> "Model फ़ाइल ${formatBytes(MAX_MODEL_BYTES)} से बड़ी नहीं हो सकती।"
        else -> null
    }

    fun checkResources(modelBytes: Long, device: DeviceResourceSnapshot): LocalAiResourceCheck {
        val requiredRam = requiredRamBytes(modelBytes)
        val requiredStorage = requiredStorageBytes(modelBytes)
        val sizeError = validateModelSize(modelBytes)
        if (sizeError != null) {
            return LocalAiResourceCheck(false, sizeError, requiredRam, requiredStorage)
        }
        if (device.availableRamBytes < requiredRam) {
            return LocalAiResourceCheck(
                ok = false,
                message = "इस model (${formatBytes(modelBytes)}) के लिए लगभग ${formatBytes(requiredRam)} खाली RAM चाहिए; " +
                    "अभी ${formatBytes(device.availableRamBytes)} उपलब्ध है (कुल ${formatBytes(device.totalRamBytes)})। " +
                    "छोटा model चुनें या बैकग्राउंड apps बंद करें।",
                requiredRamBytes = requiredRam,
                requiredStorageBytes = requiredStorage
            )
        }
        if (device.availableStorageBytes < requiredStorage) {
            return LocalAiResourceCheck(
                ok = false,
                message = "मॉडल के लिए कुल ${formatBytes(requiredStorage)} खाली storage चाहिए " +
                    "(model ${formatBytes(modelBytes)} + ${formatBytes(STORAGE_HEADROOM_BYTES)} headroom); " +
                    "अभी ${formatBytes(device.availableStorageBytes)} उपलब्ध है।",
                requiredRamBytes = requiredRam,
                requiredStorageBytes = requiredStorage
            )
        }
        return LocalAiResourceCheck(
            ok = true,
            message = "RAM और storage पर्याप्त हैं (अनुमानित ज़रूरत: ${formatBytes(requiredRam)} RAM, ${formatBytes(requiredStorage)} storage)।",
            requiredRamBytes = requiredRam,
            requiredStorageBytes = requiredStorage
        )
    }

    /** Returns an error message, or null when the URL is an acceptable http(s) model URL. */
    fun validateDownloadUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return "Model download URL खाली है।"
        if (!trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
            return "URL http:// या https:// से शुरू होना चाहिए।"
        }
        if (trimmed.length > 2048) return "URL बहुत लंबा है।"
        return null
    }

    fun isValidSha256(raw: String): Boolean =
        raw.isBlank() || raw.trim().matches(Regex("^[a-fA-F0-9]{64}$"))

    fun formatBytes(bytes: Long): String {
        if (bytes < 0) return "—"
        val kb = 1024.0
        val mb = kb * 1024
        val gb = mb * 1024
        return when {
            bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(java.util.Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(java.util.Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun progressPercent(downloadedBytes: Long, totalBytes: Long): Int {
        if (totalBytes <= 0L || downloadedBytes <= 0L) return 0
        return ((downloadedBytes.coerceAtMost(totalBytes) * 100L) / totalBytes).toInt().coerceIn(0, 100)
    }
}
