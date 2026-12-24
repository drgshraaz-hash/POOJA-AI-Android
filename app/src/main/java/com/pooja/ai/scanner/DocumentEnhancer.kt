package com.pooja.ai.scanner

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class ScanFilter(val label: String) {
    ORIGINAL("Original"),
    GRAYSCALE("Grayscale"),
    BLACK_WHITE("Black & White")
}

/**
 * Real on-device document scanning helpers:
 *  - image decode from camera/gallery
 *  - contrast-based document edge detection + perspective straightening
 *  - Grayscale and Black & White enhancement filters
 *  - multi-page PDF generation (android.graphics.pdf.PdfDocument)
 */
object DocumentEnhancer {

    private const val MAX_DIMENSION = 2000

    fun decodeBitmap(context: Context, uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= 28) {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val maxSide = max(w, h)
                    if (maxSide > MAX_DIMENSION) {
                        val scale = MAX_DIMENSION.toFloat() / maxSide
                        decoder.setTargetSize(max(1, (w * scale).toInt()), max(1, (h * scale).toInt()))
                    }
                }
            } else {
                var sample = 1
                context.contentResolver.openInputStream(uri)?.use { input ->
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeStream(input, null, bounds)
                    var side = max(bounds.outWidth, bounds.outHeight)
                    while (side / sample > MAX_DIMENSION) sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, opts)
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    /** Detects the document quad and straightens it; falls back to original if unsure. */
    fun cropAndStraighten(source: Bitmap): Bitmap {
        val corners = detectCorners(source) ?: return source
        return try {
            val topWidth = distance(corners[0], corners[1], corners[2], corners[3])
            val bottomWidth = distance(corners[6], corners[7], corners[4], corners[5])
            val leftHeight = distance(corners[0], corners[1], corners[6], corners[7])
            val rightHeight = distance(corners[2], corners[3], corners[4], corners[5])
            val outW = max(topWidth, bottomWidth).toInt().coerceIn(64, 4000)
            val outH = max(leftHeight, rightHeight).toInt().coerceIn(64, 4000)
            val dst = floatArrayOf(
                0f, 0f,
                outW.toFloat(), 0f,
                outW.toFloat(), outH.toFloat(),
                0f, outH.toFloat()
            )
            val matrix = Matrix()
            if (!matrix.setPolyToPoly(corners, 0, dst, 0, 4)) return source
            val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            out
        } catch (e: Exception) {
            source
        }
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return sqrt(dx * dx + dy * dy)
    }

    private fun luminance(pixel: Int): Int =
        (Color.red(pixel) * 77 + Color.green(pixel) * 150 + Color.blue(pixel) * 29) shr 8

    /**
     * Heuristic document edge detection: separates a bright document from a darker
     * background and finds the four corner transitions along the image diagonals.
     * Returns 8 floats (TL, TR, BR, BL) in source bitmap coordinates, or null.
     */
    private fun detectCorners(source: Bitmap): FloatArray? {
        return try {
            val maxSide = max(source.width, source.height)
            val scale = if (maxSide > 360) 360f / maxSide else 1f
            val w = max(1, (source.width * scale).toInt())
            val h = max(1, (source.height * scale).toInt())
            val small = Bitmap.createScaledBitmap(source, w, h, true)
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            val luma = IntArray(w * h) { luminance(pixels[it]) }

            // Average brightness of the border (background) and the center (document).
            var borderSum = 0L
            var borderCount = 0
            val band = max(1, min(w, h) * 3 / 100)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    if (x < band || x >= w - band || y < band || y >= h - band) {
                        borderSum += luma[y * w + x]
                        borderCount++
                    }
                }
            }
            var centerSum = 0L
            var centerCount = 0
            for (y in h * 45 / 100 until max(h * 45 / 100 + 1, h * 55 / 100)) {
                for (x in w * 45 / 100 until max(w * 45 / 100 + 1, w * 55 / 100)) {
                    centerSum += luma[y * w + x]
                    centerCount++
                }
            }
            if (borderCount == 0 || centerCount == 0) return null
            val borderAvg = borderSum.toDouble() / borderCount
            val centerAvg = centerSum.toDouble() / centerCount
            if (centerAvg - borderAvg < 26.0) return null
            val threshold = ((borderAvg + centerAvg) / 2.0).toInt()
            val maxStep = min(w, h) * 46 / 100

            fun search(startX: Int, startY: Int, dx: Int, dy: Int): Pair<Int, Int>? {
                for (step in 2..maxStep step 1) {
                    val x = startX + dx * step
                    val y = startY + dy * step
                    if (x !in 0 until w || y !in 0 until h) break
                    if (luma[y * w + x] > threshold) return Pair(x, y)
                }
                return null
            }

            val tl = search(0, 0, 1, 1) ?: return null
            val tr = search(w - 1, 0, -1, 1) ?: return null
            val br = search(w - 1, h - 1, -1, -1) ?: return null
            val bl = search(0, h - 1, 1, -1) ?: return null

            // Validate ordering and minimum size.
            if (!(tl.first < tr.first && bl.first < br.first)) return null
            if (!(tl.second < bl.second && tr.second < br.second)) return null
            val minSide = min(w, h) * 0.25
            if (distance(tl.first.toFloat(), tl.second.toFloat(), tr.first.toFloat(), tr.second.toFloat()).toDouble() < minSide) return null
            if (distance(bl.first.toFloat(), bl.second.toFloat(), br.first.toFloat(), br.second.toFloat()).toDouble() < minSide) return null
            if (distance(tl.first.toFloat(), tl.second.toFloat(), bl.first.toFloat(), bl.second.toFloat()).toDouble() < minSide) return null
            if (distance(tr.first.toFloat(), tr.second.toFloat(), br.first.toFloat(), br.second.toFloat()).toDouble() < minSide) return null

            // Shoelace area of the quad must cover a reasonable part of the image.
            val pts = listOf(tl, tr, br, bl)
            var area2 = 0.0
            for (i in 0 until 4) {
                val p = pts[i]
                val q = pts[(i + 1) % 4]
                area2 += p.first.toDouble() * q.second - q.first.toDouble() * p.second
            }
            val area = kotlin.math.abs(area2) / 2.0
            if (area < w * h * 0.25) return null

            val sx = source.width.toFloat() / w
            val sy = source.height.toFloat() / h
            floatArrayOf(
                tl.first * sx, tl.second * sy,
                tr.first * sx, tr.second * sy,
                br.first * sx, br.second * sy,
                bl.first * sx, bl.second * sy
            )
        } catch (e: Exception) {
            null
        }
    }

    fun applyFilter(source: Bitmap, filter: ScanFilter): Bitmap {
        if (filter == ScanFilter.ORIGINAL) return source
        return try {
            val bmp = source.copy(Bitmap.Config.ARGB_8888, true) ?: source
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            if (pixels.isEmpty()) return bmp
            var sum = 0L
            for (p in pixels) sum += luminance(p)
            val avg = (sum / pixels.size).toInt()
            val threshold = avg.coerceIn(95, 195)
            for (i in pixels.indices) {
                val lum = luminance(pixels[i])
                val value = when (filter) {
                    ScanFilter.GRAYSCALE -> lum
                    ScanFilter.BLACK_WHITE -> if (lum >= threshold) 255 else 25
                    else -> lum
                }
                pixels[i] = Color.rgb(value, value, value)
            }
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
            bmp
        } catch (e: Exception) {
            source
        }
    }

    /** Builds a real multi-page A4 PDF in app-private storage. */
    fun createPdf(context: Context, pages: List<Bitmap>, title: String): File? {
        if (pages.isEmpty()) return null
        return try {
            val dir = File(context.filesDir, "scans").apply { mkdirs() }
            val safeTitle = title.trim()
                .replace(Regex("[^A-Za-z0-9\\u0900-\\u097F_-]+"), "_")
                .take(30)
                .ifBlank { "document" }
            val file = File(dir, "DREAM_${safeTitle}_${System.currentTimeMillis()}.pdf")
            val document = PdfDocument()
            val pageWidth = 595
            val pageHeight = 842
            val margin = 24f
            try {
                pages.forEachIndexed { index, bitmap ->
                    val pageInfo = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                    val page = document.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val availW = pageWidth - margin * 2
                    val availH = pageHeight - margin * 2
                    val scale = min(availW / bitmap.width, availH / bitmap.height)
                    val drawW = bitmap.width * scale
                    val drawH = bitmap.height * scale
                    val left = (pageWidth - drawW) / 2f
                    val top = (pageHeight - drawH) / 2f
                    val dest = RectF(left, top, left + drawW, top + drawH)
                    canvas.drawBitmap(bitmap, null, dest, Paint(Paint.FILTER_BITMAP_FLAG))
                    document.finishPage(page)
                }
                FileOutputStream(file).use { out -> document.writeTo(out) }
            } finally {
                document.close()
            }
            file
        } catch (e: Exception) {
            null
        }
    }

    fun fileUri(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    fun sharePdf(context: Context, file: File) {
        try {
            val uri = fileUri(context, file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(Intent.createChooser(intent, "PDF Share करें").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            // Ignore share failure.
        }
    }

    fun openPdf(context: Context, file: File) {
        try {
            val uri = fileUri(context, file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/pdf")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            // Ignore open failure.
        }
    }
}
