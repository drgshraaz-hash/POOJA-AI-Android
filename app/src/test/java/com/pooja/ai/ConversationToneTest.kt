package com.pooja.ai

import com.pooja.ai.assistant.AvatarExpressions
import com.pooja.ai.assistant.ConversationScene
import com.pooja.ai.assistant.ConversationToneAnalyzer
import com.pooja.ai.assistant.EffectivePersona
import com.pooja.ai.data.settings.PersonaMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationToneTest {

    @Test
    fun detectsHindiHinglishEnglishScenes() {
        assertEquals(ConversationScene.EMPATHETIC, ConversationToneAnalyzer.analyzeTone("मैं बहुत उदास हूँ और रो रही हूँ").scene)
        assertEquals(ConversationScene.CELEBRATION, ConversationToneAnalyzer.analyzeTone("आज exam पास हो गया, बहुत खुशी है!").scene)
        assertEquals(ConversationScene.SERIOUS, ConversationToneAnalyzer.analyzeTone("मुझे नौकरी के interview की तैयारी करनी है").scene)
        assertEquals(ConversationScene.PROFESSIONAL, ConversationToneAnalyzer.analyzeTone("Please write a formal report for the client").scene)
        assertEquals(ConversationScene.ROMANTIC, ConversationToneAnalyzer.analyzeTone("मेरी जान, तुम्हारी बहुत याद आ रही है").scene)
        assertEquals(ConversationScene.PLAYFUL, ConversationToneAnalyzer.analyzeTone("कोई मज़ाकिया जोक सुनाओ").scene)
        assertEquals(ConversationScene.NORMAL, ConversationToneAnalyzer.analyzeTone("कल का मौसम कैसा रहेगा?").scene)
    }

    @Test
    fun autoAdaptsPersonaAndSeriousOverridesRomance() {
        assertEquals(
            EffectivePersona.ROMANTIC,
            ConversationToneAnalyzer.resolve(PersonaMode.AUTO, "रोमांटिक बात करो, मेरी जान").effective
        )
        assertEquals(
            EffectivePersona.PLAYFUL,
            ConversationToneAnalyzer.resolve(PersonaMode.AUTO, "मज़ाकिया जोक सुनाओ").effective
        )
        // Even with manual Romance/Playful, a serious/professional/empathetic
        // turn must never use romantic/flirty guidance.
        val serious = ConversationToneAnalyzer.resolve(PersonaMode.ROMANTIC, "मेरा exam बहुत ज़रूरी है, पढ़ाई में मदद करो")
        assertEquals(EffectivePersona.SERIOUS, serious.effective)
        assertFalse(serious.promptGuidance.contains("रोमांटिक टोन"))
        assertTrue(serious.promptGuidance.contains("रोमांस"))
        assertTrue(serious.promptGuidance.contains("न करें"))

        val professional = ConversationToneAnalyzer.resolve(PersonaMode.PLAYFUL, "Write a professional project report")
        assertEquals(EffectivePersona.PROFESSIONAL, professional.effective)

        val empathetic = ConversationToneAnalyzer.resolve(PersonaMode.ROMANTIC, "मैं बहुत परेशान और अकेली हूँ")
        assertEquals(EffectivePersona.EMPATHETIC, empathetic.effective)
        assertTrue(empathetic.promptGuidance.contains("सहानुभूतिपूर्ण"))
    }

    @Test
    fun manualPersonaModesAreRespectedForNeutralTurns() {
        assertEquals(EffectivePersona.NORMAL, ConversationToneAnalyzer.resolve(PersonaMode.NORMAL, "नमस्ते").effective)
        assertEquals(EffectivePersona.ROMANTIC, ConversationToneAnalyzer.resolve(PersonaMode.ROMANTIC, "नमस्ते").effective)
        assertEquals(EffectivePersona.PLAYFUL, ConversationToneAnalyzer.resolve(PersonaMode.PLAYFUL, "नमस्ते").effective)
        assertEquals(EffectivePersona.PROFESSIONAL, ConversationToneAnalyzer.resolve(PersonaMode.PROFESSIONAL, "नमस्ते").effective)
        assertEquals(EffectivePersona.NORMAL, ConversationToneAnalyzer.resolve(PersonaMode.AUTO, "नमस्ते").effective)
    }

    @Test
    fun expressionMappingFollowsContextAndNeverRomancesSerious() {
        assertEquals(AvatarExpressions.HAPPY, ConversationToneAnalyzer.expressionFor("आज बहुत खुशी है", "बहुत बढ़िया!"))
        assertEquals(AvatarExpressions.SHY, ConversationToneAnalyzer.expressionFor("तुम बहुत प्यारी हो", "अरे, शुक्रिया!"))
        assertEquals(AvatarExpressions.ROMANTIC, ConversationToneAnalyzer.expressionFor("मेरी जान, तुम्हारी याद आ रही है", "मुझे भी तुम्हारी याद आती है"))
        assertEquals(AvatarExpressions.LAUGH, ConversationToneAnalyzer.expressionFor("हाहाहा बहुत फनी था", "हाहा!"))
        assertEquals(AvatarExpressions.PLAYFUL, ConversationToneAnalyzer.expressionFor("कोई मज़ाकिया बात करो", "ठीक है सुनिए"))
        assertEquals(AvatarExpressions.LAUGH, ConversationToneAnalyzer.expressionFor("funny जोक सुनाओ", "एक जोक सुनिए"))
        assertEquals(AvatarExpressions.LAUGH, ConversationToneAnalyzer.expressionFor("मुझे हंसाओ", "हाहा"))
        assertEquals(AvatarExpressions.ATTENTIVE, ConversationToneAnalyzer.expressionFor("मेरा exam कल है, पढ़ाई में मदद करो", "चलिए टॉपिक समझते हैं"))
        assertEquals(AvatarExpressions.ATTENTIVE, ConversationToneAnalyzer.expressionFor("Please write a formal report", "Here is the report"))
        assertEquals(AvatarExpressions.EMPATHETIC, ConversationToneAnalyzer.expressionFor("मैं बहुत उदास हूँ", "मैं समझ सकती हूँ"))
        // Serious question mentioning 'love' must not map to romantic/shy.
        val expr = ConversationToneAnalyzer.expressionFor("love के बारे में एक गंभीर सलाह दो", "यह एक गंभीर विषय है")
        assertTrue(expr == AvatarExpressions.ATTENTIVE || expr == AvatarExpressions.EMPATHETIC)
        assertFalse(expr == AvatarExpressions.ROMANTIC || expr == AvatarExpressions.SHY)
    }

    @Test
    fun expressionKeysAreAllSupportedAndSanitized() {
        assertEquals(9, AvatarExpressions.ALL.size)
        assertEquals(AvatarExpressions.NEUTRAL, AvatarExpressions.sanitize(null))
        assertEquals(AvatarExpressions.NEUTRAL, AvatarExpressions.sanitize("SILLY"))
        assertEquals(AvatarExpressions.LAUGH, AvatarExpressions.sanitize(" LAUGH "))
        assertTrue(AvatarExpressions.ALL.containsAll(
            listOf("neutral", "happy", "shy", "romantic", "playful", "laugh", "serious", "attentive", "empathetic")
        ))
    }
}
