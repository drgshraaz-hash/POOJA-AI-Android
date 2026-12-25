package com.pooja.ai

import com.pooja.ai.data.local.MemoryEntity
import com.pooja.ai.data.repository.MemoryBackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBackupCodecTest {

    private fun sampleMemories() = listOf(
        MemoryEntity(1L, "Personal", "पसंदीदा चाय", "अदरक चाय", 1000L),
        MemoryEntity(2L, "Dates", "मम्मी का जन्मदिन", "12 मार्च", 2000L)
    )

    @Test
    fun encodeDecodeRoundTripPreservesMemories() {
        val json = MemoryBackupCodec.encode(sampleMemories(), exportedAt = 12345L)
        val decoded = MemoryBackupCodec.decode(json)
        assertTrue(decoded.isSuccess)
        val items = decoded.getOrThrow()
        assertEquals(2, items.size)
        assertEquals("पसंदीदा चाय", items[0].title)
        assertEquals("अदरक चाय", items[0].content)
        assertEquals("Personal", items[0].category)
        assertEquals(1000L, items[0].timestamp)
        assertEquals("मम्मी का जन्मदिन", items[1].title)
        assertTrue(json.contains("\"version\":1"))
    }

    @Test
    fun rejectInvalidFormatVersionAndEmptyFiles() {
        assertTrue(MemoryBackupCodec.decode("").isFailure)
        assertTrue(MemoryBackupCodec.decode("not json").isFailure)
        assertTrue(MemoryBackupCodec.decode("[]").isFailure)
        assertTrue(MemoryBackupCodec.decode("""{"format":"other","version":1,"memories":[]}""").isFailure)
        assertTrue(MemoryBackupCodec.decode("""{"format":"dream-ai-memories","version":2,"memories":[]}""").isFailure)
        assertTrue(MemoryBackupCodec.decode("""{"format":"dream-ai-memories","version":1}""").isFailure)
    }

    @Test
    fun skipsMalformedItemsButKeepsValidOnes() {
        val json = """
            {"format":"dream-ai-memories","version":1,"memories":[
              {"category":"Personal","title":"","content":"missing title","timestamp":1},
              {"category":"Work","title":"Project","content":"Finish docs","timestamp":5000},
              {"category":"Personal","title":"No content"}
            ]}
        """.trimIndent()
        val items = MemoryBackupCodec.decode(json).getOrThrow()
        assertEquals(1, items.size)
        assertEquals("Project", items[0].title)
        assertEquals("Work", items[0].category)
    }

    @Test
    fun rejectsBackupWithoutValidMemories() {
        val json = """{"format":"dream-ai-memories","version":1,"memories":[{"title":"","content":""}]}"""
        assertTrue(MemoryBackupCodec.decode(json).isFailure)
    }

    @Test
    fun mergeSkipsDuplicatesAndKeepsNewItems() {
        val existing = sampleMemories()
        val incoming = listOf(
            com.pooja.ai.data.repository.MemoryBackupItem("Personal", "पसंदीदा चाय", "अदरक चाय", 9999L),
            com.pooja.ai.data.repository.MemoryBackupItem("Tasks", "नया काम", "कल करना है", 3000L)
        )
        val toAdd = MemoryBackupCodec.merge(existing, incoming)
        assertEquals(1, toAdd.size)
        assertEquals("नया काम", toAdd[0].title)
        assertEquals(1, MemoryBackupCodec.countSkippedDuplicates(existing, incoming))
    }

    @Test
    fun rejectsOversizedBackupPayload() {
        val huge = "x".repeat(MemoryBackupCodec.MAX_BYTES + 10)
        assertTrue(MemoryBackupCodec.decode(huge).isFailure)
    }
}
