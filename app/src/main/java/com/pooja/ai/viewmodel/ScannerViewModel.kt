package com.pooja.ai.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.pooja.ai.data.local.PoojaDatabase
import com.pooja.ai.data.local.ScannedDocumentEntity
import com.pooja.ai.scanner.DocumentEnhancer
import com.pooja.ai.scanner.ScanFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class ScannerViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = PoojaDatabase.getDatabase(application).scannerDao()

    /** Unfiltered straightened pages; filter is applied on top to produce [pages]. */
    private var originalPages: List<Bitmap> = emptyList()

    var pages by mutableStateOf<List<Bitmap>>(emptyList())
        private set

    var filter by mutableStateOf(ScanFilter.ORIGINAL)
        private set

    var processing by mutableStateOf(false)
        private set

    var message by mutableStateOf("")
        private set

    var history by mutableStateOf<List<ScannedDocumentEntity>>(emptyList())
        private set

    init {
        viewModelScope.launch {
            dao.getAllDocuments().collectLatest { list ->
                history = list
            }
        }
    }

    private fun applyFilterTo(list: List<Bitmap>, target: ScanFilter): List<Bitmap> =
        list.map { DocumentEnhancer.applyFilter(it, target) }

    fun addImage(uri: Uri) {
        if (processing) return
        processing = true
        message = "Document scan हो रहा है..."
        val currentFilter = filter
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val result = withContext(Dispatchers.IO) {
                    val decoded = DocumentEnhancer.decodeBitmap(app, uri) ?: return@withContext null
                    val straightened = DocumentEnhancer.cropAndStraighten(decoded)
                    Pair(straightened, DocumentEnhancer.applyFilter(straightened, currentFilter))
                }
                if (result == null) {
                    message = "Image पढ़ी नहीं जा सकी। कृपया दूसरी Image चुनें।"
                } else {
                    originalPages = originalPages + result.first
                    pages = pages + result.second
                    message = "Page जोड़ दिया गया (कुल ${pages.size} pages)।"
                }
            } catch (e: Exception) {
                message = "Scan करने में समस्या आई: ${e.localizedMessage ?: "अज्ञात त्रुटि"}"
            } finally {
                processing = false
            }
        }
    }

    fun updateFilter(newFilter: ScanFilter) {
        if (filter == newFilter) return
        filter = newFilter
        if (originalPages.isEmpty()) return
        if (processing) return
        processing = true
        viewModelScope.launch {
            try {
                val refreshed = withContext(Dispatchers.IO) {
                    applyFilterTo(originalPages, newFilter)
                }
                pages = refreshed
                message = "Filter लागू हो गया: ${newFilter.label}"
            } catch (e: Exception) {
                message = "Filter लागू नहीं हो सका।"
            } finally {
                processing = false
            }
        }
    }

    fun removePage(index: Int) {
        if (index !in originalPages.indices) return
        val updated = originalPages.toMutableList().also { it.removeAt(index) }
        originalPages = updated
        pages = if (filter == ScanFilter.ORIGINAL) updated else applyFilterTo(updated, filter)
        message = if (updated.isEmpty()) "सभी pages हट गए।" else "Page हटा दिया गया।"
    }

    fun clearPages() {
        originalPages = emptyList()
        pages = emptyList()
        message = ""
    }

    fun clearMessage() {
        message = ""
    }

    fun savePdf(title: String) {
        if (pages.isEmpty()) {
            message = "पहले Camera से Scan करें या Gallery से Image Import करें।"
            return
        }
        if (processing) return
        processing = true
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val snapshot = pages
                val finalTitle = title.trim().ifBlank {
                    "Scan " + java.text.SimpleDateFormat("dd-MM-yyyy HH-mm", java.util.Locale.US).format(java.util.Date())
                }
                val file = withContext(Dispatchers.IO) {
                    DocumentEnhancer.createPdf(app, snapshot, finalTitle)
                }
                if (file == null) {
                    message = "PDF बनाने में समस्या आई।"
                } else {
                    withContext(Dispatchers.IO) {
                        dao.insertDocument(
                            ScannedDocumentEntity(
                                title = finalTitle,
                                pdfPath = file.absolutePath,
                                pageCount = snapshot.size
                            )
                        )
                    }
                    message = "PDF सेव हो गई: ${file.name} (${snapshot.size} pages)"
                    originalPages = emptyList()
                    pages = emptyList()
                }
            } catch (e: Exception) {
                message = "PDF सेव नहीं हो सकी: ${e.localizedMessage ?: "अज्ञात त्रुटि"}"
            } finally {
                processing = false
            }
        }
    }

    fun shareDocument(doc: ScannedDocumentEntity) {
        val app = getApplication<Application>()
        val file = File(doc.pdfPath)
        if (!file.exists()) {
            message = "PDF file अब मौजूद नहीं है।"
            return
        }
        DocumentEnhancer.sharePdf(app, file)
    }

    fun openDocument(doc: ScannedDocumentEntity) {
        val app = getApplication<Application>()
        val file = File(doc.pdfPath)
        if (!file.exists()) {
            message = "PDF file अब मौजूद नहीं है।"
            return
        }
        DocumentEnhancer.openPdf(app, file)
    }

    fun deleteDocument(doc: ScannedDocumentEntity) {
        viewModelScope.launch {
            try {
                val file = File(doc.pdfPath)
                if (file.exists()) file.delete()
                withContext(Dispatchers.IO) { dao.deleteDocument(doc) }
                message = "Document हटा दिया गया।"
            } catch (e: Exception) {
                message = "Document हटाया नहीं जा सका।"
            }
        }
    }
}
