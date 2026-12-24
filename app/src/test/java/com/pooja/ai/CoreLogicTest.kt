package com.pooja.ai

import com.pooja.ai.assistant.OfflineResponder
import com.pooja.ai.assistant.PhoneCommandProcessor
import com.pooja.ai.data.settings.AiProvider
import com.pooja.ai.data.settings.Personality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PersonalityTest {

    @Test
    fun fourPersonalitiesExistWithDistinctPrompts() {
        val values = Personality.values()
        assertEquals(4, values.size)
        assertEquals(4, values.map { it.systemPrompt }.toSet().size)
        assertEquals(4, values.map { it.title }.toSet().size)
        assertEquals(4, values.map { it.shortDescription }.toSet().size)
        values.forEach { personality ->
            assertTrue(personality.title.isNotBlank())
            assertTrue(personality.shortDescription.isNotBlank())
            assertTrue(personality.systemPrompt.isNotBlank())
            assertTrue(personality.systemPrompt.contains("DREAM AI"))
            assertTrue(personality.systemPrompt.contains("AI"))
        }
    }

    @Test
    fun defaultAndUnknownPersonalityFallBackToSweetCaring() {
        assertEquals(Personality.SWEET_CARING, Personality.fromName(null))
        assertEquals(Personality.SWEET_CARING, Personality.fromName("UNKNOWN"))
        assertEquals(Personality.SWEET_CARING, Personality.fromName("SWEET_CARING"))
        assertEquals(Personality.PROFESSIONAL, Personality.fromName("PROFESSIONAL"))
        assertEquals(Personality.FUNNY, Personality.fromName("FUNNY"))
        assertEquals(Personality.MENTOR, Personality.fromName("MENTOR"))
    }

    @Test
    fun providerFallbackIsGemini() {
        assertEquals(AiProvider.GEMINI, AiProvider.fromName(null))
        assertEquals(AiProvider.GEMINI, AiProvider.fromName("NOPE"))
        assertEquals(AiProvider.DEEPSEEK, AiProvider.fromName("DEEPSEEK"))
        assertEquals(AiProvider.CUSTOM, AiProvider.fromName("CUSTOM"))
    }
}

class OfflineResponderTest {

    @Test
    fun greetingDoesNotPretendToBeFullAi() {
        val reply = OfflineResponder.respond("नमस्ते")
        assertTrue(reply.contains("नमस्ते"))
        assertTrue(reply.contains("इंटरनेट"))
    }

    @Test
    fun capabilityListMentionsRealDeviceActions() {
        val list = OfflineResponder.OFFLINE_CAPABILITY_LIST
        assertTrue(list.contains("टॉर्च"))
        assertTrue(list.contains("आवाज़"))
        assertTrue(list.contains("Brightness"))
        assertTrue(list.contains("Alarm"))
    }

    @Test
    fun offlineCapabilityQuestionReturnsHonestOfflineReply() {
        val reply = OfflineResponder.respond("ऑफलाइन में कौन कौन से काम कर सकती हो")
        assertTrue(reply.contains("इंटरनेट उपलब्ध नहीं"))
        assertTrue(reply.contains("टॉर्च"))
    }

    @Test
    fun arbitraryQuestionIsNotAnsweredWithFakeAiClaim() {
        val reply = OfflineResponder.respond("मेरा भविष्य कैसा है")
        assertFalse(reply.contains("निश्चित रूप से"))
        assertTrue(reply.contains("AI"))
    }
}

class MathExpressionEvaluatorTest {

    private fun eval(expr: String): Double? =
        PhoneCommandProcessor.MathExpressionEvaluator(expr).evaluate()

    @Test
    fun respectsOperatorPrecedenceAndParentheses() {
        assertEquals(14.0, eval("2+3*4")!!, 1e-9)
        assertEquals(20.0, eval("(2+3)*4")!!, 1e-9)
        assertEquals(2.5, eval("10/4")!!, 1e-9)
        assertEquals(1.0, eval("10%3")!!, 1e-9)
        assertEquals(-3.0, eval("3*-1")!!, 1e-9)
        assertEquals(512.0, eval("2^3^2")!!, 1e-9)
    }

    @Test
    fun rejectsInvalidOrUnsafeExpressions() {
        assertNull(eval(""))
        assertNull(eval("2+"))
        assertNull(eval("2/0"))
        assertNull(eval("(2+3"))
        assertNull(eval("2+abc"))
        assertNull(eval("1..2"))
        assertNotNull(eval("7"))
    }
}
