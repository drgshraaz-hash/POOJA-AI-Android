package com.pooja.ai.data.attachment

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.pooja.ai.data.repository.AiAttachment
import com.pooja.ai.data.settings.AiProvider
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Locale

/** Pure, JVM-testable attachment rules shared by the picker, ViewModel and request validation. */
object AttachmentRules {
    const val MAX_ATTACHMENTS = 4
    const val MAX_IMAGE_DIMENSION = 1600
    const val JPEG_QUALITY = 86
    const val MAX_PDF_BYTES = 8 * 1024 * 1024
    const val MAX_PROCESSED_IMAGE_BYTES = 4 * 1024 * 1024

    const val DEFAULT_IMAGE_PROMPT =
        "कृपया संलग्न image को ध्यान से देखकर बताइए कि इसमें क्या है।"
    const val DEFAULT_PDF_PROMPT =
        "कृपया संलग्न PDF को ध्यान से पढ़कर बताइए कि इसमें क्या लिखा है।"

    const val ATTACHMENT_MARKER_PREFIX = "[संलग्न:"

    /** Only Gemini (directly, or through Auto which routes attachments to Gemini) supports inline files. */
    fun supportsAttachments(provider: AiProvider): Boolean =
        provider == AiProvider.GEMINI || provider == AiProvider.AUTO

    fun providerAttachmentError(provider: AiProvider): String? {
        if (supportsAttachments(provider)) return null
        return "Image/PDF attachment केवल Gemini (या Auto Mode) के साथ उपलब्ध हैं। " +
            "${provider.label} इस input को support नहीं करता — Settings में Gemini चुनें या attachment हटाएँ।"
    }

    fun countError(existing: Int, adding: Int): String? {
        if (adding <= 0) return null
        if (existing + adding <= MAX_ATTACHMENTS) return null
        val remaining = (MAX_ATTACHMENTS - existing).coerceAtLeast(0)
        return "एक संदेश में अधिकतम $MAX_ATTACHMENTS attachments भेजे जा सकते हैं। " +
            "अभी $remaining और जोड़ सकते हैं।"
    }

    fun normalizeMime(raw: String?): String? {
        val value = raw?.trim()?.substringBefore(';')?.lowercase(Locale.US).orEmpty()
        if (value.isBlank()) return null
        return when (value) {
            "image/jpg", "image/pjpeg" -> "image/jpeg"
            "image/x-png" -> "image/png"
            "application/x-pdf", "application/acrobat" -> "application/pdf"
            else -> value
        }
    }

    /** Detects common image/PDF formats from their first bytes, independent of provider metadata. */
    fun sniffMime(header: ByteArray): String? {
        fun startsWith(vararg bytes: Int): Boolean {
            if (header.size < bytes.size) return false
            for (i in bytes.indices) {
                if ((header[i].toInt() and 0xFF) != bytes[i]) return false
            }
            return true
        }
        if (startsWith(0xFF, 0xD8, 0xFF)) return "image/jpeg"
        if (startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)) return "image/png"
        if (startsWith(0x47, 0x49, 0x46, 0x38)) return "image/gif" // GIF8
        if (startsWith(0x42, 0x4D)) return "image/bmp"
        if (header.size >= 12 &&
            startsWith(0x52, 0x49, 0x46, 0x46) &&
            header[8].toInt() == 0x57 && header[9].toInt() == 0x45 &&
            header[10].toInt() == 0x42 && header[11].toInt() == 0x50
        ) return "image/webp"
        if (startsWith(0x25, 0x50, 0x44, 0x46, 0x2D)) return "application/pdf" // %PDF-
        if (header.size >= 12 && header[4].toInt() == 0x66 && header[5].toInt() == 0x74 &&
            header[6].toInt() == 0x79 && header[7].toInt() == 0x70
        ) {
            val brand = String(header, 8, 4, Charsets.US_ASCII).lowercase(Locale.US)
            if (brand == "heic" || brand == "heix" || brand == "hevc" || brand == "hevx" ||
                brand == "mif1" || brand == "msf1"
            ) return "image/heic"
        }
        return null
    }

    fun mimeFromExtension(fileName: String?): String? {
        val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic", "heif" -> "image/heic"
            "pdf" -> "application/pdf"
            else -> null
        }
    }

    /**
     * Resolves the real MIME type using content sniffing first, then the
     * ContentResolver value and extension fallback. Returns null if unsupported.
     */
    fun resolveMime(declared: String?, fileName: String?, header: ByteArray): String? {
        val sniffed = sniffMime(header)
        if (sniffed != null) return sniffed
        val normalized = normalizeMime(declared)
        val fromExtension = mimeFromExtension(fileName)
        // Resolver values like application/octet-stream or a wrong generic image type
        // are less trustworthy than the filename extension.
        if (normalized != null && normalized != "application/octet-stream" &&
            isSupportedMime(normalized)
        ) return normalized
        if (fromExtension != null) return fromExtension
        return normalized?.takeIf { isSupportedMime(it) }
    }

    fun isSupportedMime(mime: String): Boolean =
        mime.startsWith("image/") || mime == "application/pdf"

    fun isImage(mime: String): Boolean = mime.startsWith("image/")

    fun extensionForMime(mime: String): String = when (mime) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/heic" -> "heic"
        "application/pdf" -> "pdf"
        else -> "bin"
    }

    fun sanitizeAndMatchExtension(originalName: String?, mime: String): String {
        val raw = originalName?.trim()?.takeIf { it.isNotBlank() } ?: "attachment"
        val sanitized = raw
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .take(80)
            .trim()
            .ifBlank { "attachment" }
        val dot = sanitized.lastIndexOf('.')
        val stem = if (dot > 0) sanitized.substring(0, dot) else sanitized
        val ext = if (dot > 0) sanitized.substring(dot + 1).lowercase(Locale.US) else ""
        val matching = when (mime) {
            "image/jpeg" -> setOf("jpg", "jpeg")
            "image/png" -> setOf("png")
            "image/webp" -> setOf("webp")
            "image/gif" -> setOf("gif")
            "image/bmp" -> setOf("bmp")
            "image/heic" -> setOf("heic", "heif")
            "application/pdf" -> setOf("pdf")
            else -> emptySet()
        }
        return if (ext in matching) "$stem.$ext" else "$stem.${extensionForMime(mime)}"
    }

    fun computeInSampleSize(width: Int, height: Int, maxDimension: Int = MAX_IMAGE_DIMENSION): Int {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
        var sample = 1
        while (width / sample > maxDimension || height / sample > maxDimension) {
            sample *= 2
        }
        return sample
    }

    fun validateProcessedBytes(mime: String, size: Int): String? {
        if (size <= 0) return "फ़ाइल खाली है।"
        if (mime == "application/pdf" && size > MAX_PDF_BYTES) {
            return "PDF बहुत बड़ी है (अधिकतम 8 MB)। छोटी PDF चुनें।"
        }
        if (isImage(mime) && size > MAX_PROCESSED_IMAGE_BYTES) {
            return "Image compress करने के बाद भी बहुत बड़ी है (अधिकतम 4 MB)। दूसरी image चुनें।"
        }
        return null
    }

    fun defaultPromptForAttachments(attachments: List<AiAttachment>): String {
        val hasImage = attachments.any { isImage(it.mimeType) }
        return if (hasImage) DEFAULT_IMAGE_PROMPT else DEFAULT_PDF_PROMPT
    }

    /** Formats the transcript text stored in Room, e.g. "सवाल\n\n[संलग्न: photo.jpg]". */
    fun buildStoredUserText(prompt: String, attachments: List<AiAttachment>): String {
        val cleaned = prompt.trim()
        if (attachments.isEmpty()) return cleaned
        val markers = attachments.joinToString("\n") { "$ATTACHMENT_MARKER_PREFIX ${it.name}]" }
        return when {
            cleaned.isBlank() -> markers
            else -> "$cleaned\n\n$markers"
        }
    }

    fun hasAttachmentMarkers(text: String): Boolean = text.contains(ATTACHMENT_MARKER_PREFIX)

    /** Recovers the typed question from stored text, ignoring attachment markers. */
    fun userPromptFromStored(text: String): String {
        val idx = text.indexOf(ATTACHMENT_MARKER_PREFIX)
        val before = if (idx >= 0) text.substring(0, idx) else text
        return before.trim()
    }
}

/** Reads, validates, compresses and base64-encodes gallery/camera attachments safely. */
object AttachmentProcessor {

    private const val HEADER_LIMIT = 16

    fun read(context: Context, uri: Uri): AiAttachment {
        val resolver = context.contentResolver
        try {
            resolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {
            // Most pickers grant a one-shot read; reading immediately is enough.
        }
        val declaredMime = try { resolver.getType(uri) } catch (_: Exception) { null }
        val displayName = queryDisplayName(resolver, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "attachment"
        val header = openStream(resolver, uri).use { stream ->
            val buffer = ByteArray(HEADER_LIMIT)
            val read = stream.read(buffer)
            if (read <= 0) ByteArray(0) else buffer.copyOf(read)
        }
        val mime = AttachmentRules.resolveMime(declaredMime, displayName, header)
            ?: throw IllegalArgumentException(
                "फ़ाइल का प्रकार पहचाना नहीं जा सका। सिर्फ Image या PDF attach करें।"
            )
        if (!AttachmentRules.isSupportedMime(mime)) {
            throw IllegalArgumentException("सिर्फ Image या PDF फ़ाइल attach की जा सकती है। (मिला: $mime)")
        }
        return if (AttachmentRules.isImage(mime)) {
            processImage(resolver, uri, displayName)
        } else {
            processPdf(resolver, uri, displayName)
        }
    }

    private fun processImage(resolver: ContentResolver, uri: Uri, displayName: String): AiAttachment {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openStream(resolver, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IllegalArgumentException("Image decode नहीं हो सकी। फ़ाइल खराब या unsupported हो सकती है।")
        }
        val sample = AttachmentRules.computeInSampleSize(bounds.outWidth, bounds.outHeight)
        val decodeOptions = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = openStream(resolver, uri).use {
            BitmapFactory.decodeStream(it, null, decodeOptions)
        } ?: throw IllegalArgumentException("Image decode नहीं हो सकी। दूसरी image चुनें।")

        var working = decoded
        try {
            val rotated = applyExifOrientation(working, readExifOrientation(resolver, uri))
            if (rotated !== working) {
                working.recycle()
                working = rotated
            }
            val maxDim = maxOf(working.width, working.height)
            if (maxDim > AttachmentRules.MAX_IMAGE_DIMENSION) {
                val scale = AttachmentRules.MAX_IMAGE_DIMENSION.toFloat() / maxDim.toFloat()
                val newW = (working.width * scale).toInt().coerceAtLeast(1)
                val newH = (working.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(working, newW, newH, true)
                if (scaled !== working) {
                    working.recycle()
                    working = scaled
                }
            }
            val bytes = compressJpeg(working)
            val name = AttachmentRules.sanitizeAndMatchExtension(displayName, "image/jpeg")
            return AiAttachment(
                name = name,
                mimeType = "image/jpeg",
                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
            )
        } finally {
            if (!working.isRecycled) working.recycle()
        }
    }

    private fun compressJpeg(bitmap: Bitmap): ByteArray {
        var quality = AttachmentRules.JPEG_QUALITY
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        while (out.size() > AttachmentRules.MAX_PROCESSED_IMAGE_BYTES && quality > 55) {
            out.reset()
            quality -= 8
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        val bytes = out.toByteArray()
        val error = AttachmentRules.validateProcessedBytes("image/jpeg", bytes.size)
        if (error != null) throw IllegalArgumentException(error)
        return bytes
    }

    private fun processPdf(resolver: ContentResolver, uri: Uri, displayName: String): AiAttachment {
        val bytes = openStream(resolver, uri).use { stream ->
            readBounded(stream, AttachmentRules.MAX_PDF_BYTES)
        }
        val isPdfHeader = bytes.size >= 5 &&
            bytes[0].toInt() == 0x25 && bytes[1].toInt() == 0x50 &&
            bytes[2].toInt() == 0x44 && bytes[3].toInt() == 0x46 &&
            bytes[4].toInt() == 0x2D
        if (!isPdfHeader) {
            throw IllegalArgumentException("PDF फ़ाइल मान्य नहीं है या खराब है। दूसरी PDF चुनें।")
        }
        val name = AttachmentRules.sanitizeAndMatchExtension(displayName, "application/pdf")
        return AiAttachment(
            name = name,
            mimeType = "application/pdf",
            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
        )
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException(
                    "PDF बहुत बड़ी है (अधिकतम ${maxBytes / (1024 * 1024)} MB)। छोटी PDF चुनें।"
                )
            }
            out.write(buffer, 0, read)
        }
        if (total <= 0) throw IllegalArgumentException("फ़ाइल खाली है।")
        return out.toByteArray()
    }

    private fun openStream(resolver: ContentResolver, uri: Uri): InputStream =
        resolver.openInputStream(uri)
            ?: throw IllegalArgumentException(
                "फ़ाइल पढ़ने की अनुमति नहीं मिली या फ़ाइल उपलब्ध नहीं है। दोबारा चुनें।"
            )

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readExifOrientation(resolver: ContentResolver, uri: Uri): Int {
        return try {
            openStream(resolver, uri).use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        return try {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } catch (_: Exception) {
            bitmap
        }
    }
}
