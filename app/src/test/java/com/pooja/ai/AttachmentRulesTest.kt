package com.pooja.ai

import com.pooja.ai.assistant.AssistantGreeting
import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.data.attachment.AttachmentRules
import com.pooja.ai.data.repository.AiAttachment
import com.pooja.ai.data.repository.AiPayloadBuilder
import com.pooja.ai.data.repository.AiTurn
import com.pooja.ai.data.settings.AiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentRulesTest {

    @Test
    fun sniffsRealImagePdfHeaders() {
        assertEquals("image/jpeg", AttachmentRules.sniffMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())))
        assertEquals(
            "image/png",
            AttachmentRules.sniffMime(
                byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00)
            )
        )
        assertEquals(
            "image/webp",
            AttachmentRules.sniffMime("RIFF".toByteArray() + ByteArray(4) + "WEBP".toByteArray())
        )
        assertEquals("application/pdf", AttachmentRules.sniffMime("%PDF-1.7".toByteArray()))
        assertEquals(
            "image/heic",
            AttachmentRules.sniffMime(byteArrayOf(0, 0, 0, 0x18, 0x66, 0x74, 0x79, 0x70, 0x68, 0x65, 0x69, 0x63))
        )
        assertNull(AttachmentRules.sniffMime("not an attachment".toByteArray()))
    }

    @Test
    fun resolvesMimeFromHeaderBeforeDeclaredOrExtension() {
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        assertEquals(
            "image/jpeg",
            AttachmentRules.resolveMime("application/octet-stream", "photo.png", jpegHeader)
        )
        assertEquals(
            "application/pdf",
            AttachmentRules.resolveMime("application/octet-stream", "report.pdf", ByteArray(0))
        )
        assertEquals(
            "image/png",
            AttachmentRules.resolveMime("image/x-png", "weird.bin", ByteArray(0))
        )
        assertNull(AttachmentRules.resolveMime("text/plain", "notes.txt", "hello".toByteArray()))
    }

    @Test
    fun sanitizesFileNamesToMatchMime() {
        assertEquals("photo.jpg", AttachmentRules.sanitizeAndMatchExtension("photo.png", "image/jpeg"))
        assertEquals("photo.jpg", AttachmentRules.sanitizeAndMatchExtension("photo.JPG", "image/jpeg"))
        assertEquals("report.pdf", AttachmentRules.sanitizeAndMatchExtension("report.pdf", "application/pdf"))
        assertEquals("scan.pdf", AttachmentRules.sanitizeAndMatchExtension("scan", "application/pdf"))
        assertEquals("a_b_.jpg", AttachmentRules.sanitizeAndMatchExtension("a/b?.jpg", "image/jpeg"))
        assertEquals("attachment.pdf", AttachmentRules.sanitizeAndMatchExtension("   ", "application/pdf"))
    }

    @Test
    fun providerPolicyAllowsOnlyGeminiAndAuto() {
        assertTrue(AttachmentRules.supportsAttachments(AiProvider.GEMINI))
        assertTrue(AttachmentRules.supportsAttachments(AiProvider.AUTO))
        assertFalse(AttachmentRules.supportsAttachments(AiProvider.DEEPSEEK))
        assertFalse(AttachmentRules.supportsAttachments(AiProvider.CUSTOM))
        assertNull(AttachmentRules.providerAttachmentError(AiProvider.GEMINI))
        assertNull(AttachmentRules.providerAttachmentError(AiProvider.AUTO))
        assertNotNull(AttachmentRules.providerAttachmentError(AiProvider.DEEPSEEK))
        assertNotNull(AttachmentRules.providerAttachmentError(AiProvider.CUSTOM))
    }

    @Test
    fun enforcesMaximumAttachmentCount() {
        assertNull(AttachmentRules.countError(0, 4))
        assertNull(AttachmentRules.countError(3, 1))
        assertNotNull(AttachmentRules.countError(3, 2))
        assertNotNull(AttachmentRules.countError(4, 1))
        assertNull(AttachmentRules.countError(0, 0))
    }

    @Test
    fun storedUserTextKeepsPromptAndAttachmentMarkers() {
        val attachments = listOf(
            AiAttachment("photo.jpg", "image/jpeg", "QUJD"),
            AiAttachment("report.pdf", "application/pdf", "REVG")
        )
        val stored = AttachmentRules.buildStoredUserText("इसमें क्या है?", attachments)
        assertTrue(stored.contains("इसमें क्या है?"))
        assertTrue(AttachmentRules.hasAttachmentMarkers(stored))
        assertEquals("इसमें क्या है?", AttachmentRules.userPromptFromStored(stored))
        assertEquals(2, stored.lines().count { it.startsWith("[संलग्न:") })

        val imageOnly = AttachmentRules.buildStoredUserText("", listOf(attachments[0]))
        assertTrue(AttachmentRules.hasAttachmentMarkers(imageOnly))
        assertEquals("", AttachmentRules.userPromptFromStored(imageOnly))
        assertEquals(AttachmentRules.DEFAULT_IMAGE_PROMPT, AttachmentRules.defaultPromptForAttachments(listOf(attachments[0])))
        assertEquals(AttachmentRules.DEFAULT_PDF_PROMPT, AttachmentRules.defaultPromptForAttachments(listOf(attachments[1])))
    }

    @Test
    fun inSampleSizeCapsBothDimensions() {
        assertEquals(1, AttachmentRules.computeInSampleSize(1600, 1200))
        assertEquals(2, AttachmentRules.computeInSampleSize(3200, 1200))
        assertEquals(4, AttachmentRules.computeInSampleSize(6400, 4800))
        assertEquals(1, AttachmentRules.computeInSampleSize(0, 100))
    }

    @Test
    fun validatesProcessedAttachmentSizesAndData() {
        assertNotNull(AttachmentRules.validateProcessedBytes("image/jpeg", 0))
        assertNull(AttachmentRules.validateProcessedBytes("image/jpeg", 1024))
        assertNotNull(AttachmentRules.validateProcessedBytes("image/jpeg", 4 * 1024 * 1024 + 1))
        assertNull(AttachmentRules.validateProcessedBytes("application/pdf", 1024))
        assertNotNull(AttachmentRules.validateProcessedBytes("application/pdf", 8 * 1024 * 1024 + 1))

        val valid = AiAttachment("photo.jpg", "image/jpeg", "QUJD")
        assertNull(AiPayloadBuilder.validateAttachments(listOf(valid)))
        assertNotNull(AiPayloadBuilder.validateAttachments(listOf(valid.copy(base64 = " "))))
        assertNotNull(AiPayloadBuilder.validateAttachments(listOf(valid.copy(mimeType = "text/plain"))))
        assertNotNull(AiPayloadBuilder.validateAttachments(List(5) { valid }))
    }

    @Test
    fun geminiPayloadContainsInlineDataPartsAndPrompt() {
        val history = listOf(
            AiTurn("user", "नमस्ते"),
            AiTurn("assistant", "नमस्ते! बताइए।")
        )
        val attachments = listOf(
            AiAttachment("photo.jpg", "image/jpeg", "QUJD"),
            AiAttachment("report.pdf", "application/pdf", "REVG")
        )
        val contents = AiPayloadBuilder.buildGeminiContents(history, attachments, "इसमें क्या है?")
        assertEquals(3, contents.size())

        val userTurn = contents[2].asJsonObject
        assertEquals("user", userTurn.get("role").asString)
        val parts = userTurn.getAsJsonArray("parts")
        assertEquals(3, parts.size())

        val firstInline = parts[0].asJsonObject.getAsJsonObject("inlineData")
        assertEquals("image/jpeg", firstInline.get("mimeType").asString)
        assertEquals("QUJD", firstInline.get("data").asString)

        val secondInline = parts[1].asJsonObject.getAsJsonObject("inlineData")
        assertEquals("application/pdf", secondInline.get("mimeType").asString)
        assertEquals("REVG", secondInline.get("data").asString)

        assertEquals("इसमें क्या है?", parts[2].asJsonObject.get("text").asString)
        assertEquals("model", contents[1].asJsonObject.get("role").asString)
    }
}

class AssistantGreetingStatusTest {

    @Test
    fun greetingIsIdleUnlessListeningRecognitionIsActuallyActive() {
        assertEquals("Hello Durgesh", AssistantGreeting.IDLE)
        assertEquals("Hey Durgesh", AssistantGreeting.LISTENING)

        assertEquals("Hello Durgesh", AssistantGreeting.statusText(AssistantMode.OFF, false, false, "x"))
        assertEquals("Hello Durgesh", AssistantGreeting.statusText(AssistantMode.WAKE_WORD, false, true, "x"))
        assertEquals("Hello Durgesh", AssistantGreeting.statusText(AssistantMode.LISTENING, false, false, "सुन रही हूँ..."))
        assertEquals("Hey Durgesh", AssistantGreeting.statusText(AssistantMode.LISTENING, false, true, "सुन रही हूँ..."))
        assertEquals("Hello Durgesh", AssistantGreeting.statusText(AssistantMode.LISTENING, true, true, "x"))
        assertEquals("सोच रही हूँ...", AssistantGreeting.statusText(AssistantMode.THINKING, false, false, "सोच रही हूँ..."))
        assertEquals("सोच रही हूँ...", AssistantGreeting.statusText(AssistantMode.THINKING, false, true, "सोच रही हूँ..."))
        assertEquals("Hello Durgesh", AssistantGreeting.statusText(AssistantMode.ERROR, false, false, " "))
    }

    @Test
    fun stateOnlyReportsListeningWhenFlagSetAndNotPaused() {
        PoojaAssistantState.resetToOff()
        assertEquals("Hello Durgesh", PoojaAssistantState.statusForUi())
        assertFalse(PoojaAssistantState.isListeningNow)

        PoojaAssistantState.serviceActive = true
        PoojaAssistantState.mode = AssistantMode.LISTENING
        PoojaAssistantState.statusText = "सुन रही हूँ..."
        PoojaAssistantState.recognitionActive = false

        // Mode switched to LISTENING but startListening() has not succeeded yet.
        assertEquals("Hello Durgesh", PoojaAssistantState.statusForUi())
        assertEquals("Hello Durgesh", PoojaAssistantState.modeLabel())
        assertFalse(PoojaAssistantState.isListeningNow)

        PoojaAssistantState.recognitionActive = true
        assertEquals("Hey Durgesh", PoojaAssistantState.statusForUi())
        assertEquals("Hey Durgesh", PoojaAssistantState.modeLabel())
        assertTrue(PoojaAssistantState.isListeningNow)

        PoojaAssistantState.isPaused = true
        assertEquals("Hello Durgesh", PoojaAssistantState.statusForUi())
        assertFalse(PoojaAssistantState.isListeningNow)

        PoojaAssistantState.isPaused = false
        PoojaAssistantState.mode = AssistantMode.THINKING
        PoojaAssistantState.statusText = "सोच रही हूँ..."
        PoojaAssistantState.recognitionActive = true
        // Outside LISTENING, recognitionActive must not force the greeting.
        assertEquals("सोच रही हूँ...", PoojaAssistantState.statusForUi())

        PoojaAssistantState.resetToOff()
        assertEquals("Hello Durgesh", PoojaAssistantState.statusForUi())
        assertFalse(PoojaAssistantState.recognitionActive)
    }
}
