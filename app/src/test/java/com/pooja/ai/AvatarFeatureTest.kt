package com.pooja.ai

import com.pooja.ai.assistant.AssistantMode
import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.data.settings.AvatarQuality
import com.pooja.ai.data.settings.SettingsRepository
import com.pooja.ai.ui.components.AvatarRuntimeState
import com.pooja.ai.ui.components.AvatarWebConfig
import com.pooja.ai.ui.components.AVATAR_ASSET_BASE
import com.pooja.ai.ui.components.AVATAR_ASSET_HOST
import com.pooja.ai.ui.components.avatarVisualState
import com.pooja.ai.ui.components.buildAvatarIndexUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvatarQualityTest {

    @Test
    fun defaultsToMediumForMissingOrUnknownPreference() {
        assertEquals(AvatarQuality.MEDIUM, AvatarQuality.fromPref(null))
        assertEquals(AvatarQuality.MEDIUM, AvatarQuality.fromPref(""))
        assertEquals(AvatarQuality.MEDIUM, AvatarQuality.fromPref("ultra"))
    }

    @Test
    fun mapsStoredPreferenceValuesIgnoringCase() {
        assertEquals(AvatarQuality.LOW, AvatarQuality.fromPref("low"))
        assertEquals(AvatarQuality.MEDIUM, AvatarQuality.fromPref("MEDIUM"))
        assertEquals(AvatarQuality.HIGH, AvatarQuality.fromPref("High"))
    }

    @Test
    fun eachQualityHasDistinctStablePreferenceValueAndLabels() {
        val values = AvatarQuality.values()
        assertEquals(3, values.size)
        assertEquals(setOf("low", "medium", "high"), values.map { it.prefValue }.toSet())
        assertEquals(3, values.map { it.label }.toSet().size)
        values.forEach {
            assertTrue(it.detail.isNotBlank())
            assertEquals(it, AvatarQuality.fromPref(it.prefValue))
        }
    }

    @Test
    fun animationIntensityBoundsAreSaneDefaults() {
        assertTrue(SettingsRepository.MIN_AVATAR_INTENSITY <= 1.0f)
        assertTrue(SettingsRepository.MAX_AVATAR_INTENSITY >= 1.0f)
        assertEquals(0.4, SettingsRepository.MIN_AVATAR_INTENSITY.toDouble(), 0.0001)
        assertEquals(1.6, SettingsRepository.MAX_AVATAR_INTENSITY.toDouble(), 0.0001)
    }
}

class AvatarVisualStateTest {

    @Test
    fun everyAssistantModeMapsToOneOfFiveAvatarStates() {
        val allowed = setOf("idle", "listening", "thinking", "speaking", "error")
        AssistantMode.values().forEach { mode ->
            assertTrue("Unmapped mode $mode", avatarVisualState(mode) in allowed)
        }
    }

    @Test
    fun assistantModesMapToExpectedAvatarStates() {
        assertEquals("idle", avatarVisualState(AssistantMode.OFF))
        assertEquals("idle", avatarVisualState(AssistantMode.WAKE_WORD))
        assertEquals("listening", avatarVisualState(AssistantMode.LISTENING))
        assertEquals("thinking", avatarVisualState(AssistantMode.UNDERSTANDING))
        assertEquals("thinking", avatarVisualState(AssistantMode.THINKING))
        assertEquals("speaking", avatarVisualState(AssistantMode.SPEAKING))
        assertEquals("error", avatarVisualState(AssistantMode.ERROR))
    }
}

class AvatarWebUrlTest {

    @Test
    fun urlUsesLocalAssetLoaderDomainOnly() {
        val url = buildAvatarIndexUrl(
            AvatarWebConfig(
                quality = AvatarQuality.HIGH,
                intensity = 1.0f,
                voiceSync = true,
                backgroundFx = true
            )
        )
        assertTrue(url.startsWith(AVATAR_ASSET_BASE + "?"))
        assertTrue(url.startsWith("https://$AVATAR_ASSET_HOST/"))
        assertTrue(url.contains("quality=high"))
        assertTrue(url.contains("intensity=1.00"))
        assertTrue(url.contains("sync=1"))
        assertTrue(url.contains("fx=1"))
        assertFalse(url.contains("http://"))
    }

    @Test
    fun flagsAndIntensityAreEncodedAndClamped() {
        val low = buildAvatarIndexUrl(
            AvatarWebConfig(
                quality = AvatarQuality.LOW,
                intensity = 0.01f,
                voiceSync = false,
                backgroundFx = false
            )
        )
        assertTrue(low.contains("quality=low"))
        assertTrue(low.contains("intensity=0.40"))
        assertTrue(low.contains("sync=0"))
        assertTrue(low.contains("fx=0"))

        val high = buildAvatarIndexUrl(
            AvatarWebConfig(
                quality = AvatarQuality.MEDIUM,
                intensity = 9f,
                voiceSync = true,
                backgroundFx = false
            )
        )
        assertTrue(high.contains("intensity=1.60"))
        assertTrue(high.contains("quality=medium"))
        assertTrue(high.contains("sync=1"))
        assertTrue(high.contains("fx=0"))
    }
}

class TtsPlaybackStateTest {

    private fun runtimeSnapshot() = AvatarRuntimeState(
        mode = avatarVisualState(PoojaAssistantState.mode),
        ttsActive = PoojaAssistantState.ttsActive,
        ttsSession = PoojaAssistantState.ttsSession,
        ttsSeq = PoojaAssistantState.ttsSeq,
        ttsText = PoojaAssistantState.ttsText,
        ttsRate = PoojaAssistantState.ttsRate,
        ttsRangeStart = PoojaAssistantState.ttsRangeStart,
        ttsRangeEnd = PoojaAssistantState.ttsRangeEnd,
        expression = PoojaAssistantState.expression,
        ttsAmplitude = PoojaAssistantState.ttsAmplitude,
        ttsAmplitudeSeq = PoojaAssistantState.ttsAmplitudeSeq,
        ttsAudioMode = PoojaAssistantState.ttsAudioMode
    )

    @Test
    fun speechActivationIsDrivenOnlyByRealStartAndFinishEvents() {
        PoojaAssistantState.onTtsFinished()
        val baseSession = PoojaAssistantState.ttsSession
        val baseSeq = PoojaAssistantState.ttsSeq
        assertFalse(PoojaAssistantState.ttsActive)

        // A SPEAKING mode by itself must NOT activate lip-sync.
        PoojaAssistantState.mode = AssistantMode.SPEAKING
        assertFalse(runtimeSnapshot().ttsActive)
        assertFalse(PoojaAssistantState.ttsActive)

        PoojaAssistantState.onTtsStart("नमस्ते, मैं DREAM AI हूँ।", 1.0f)
        var snap = runtimeSnapshot()
        assertTrue(snap.ttsActive)
        assertEquals("speaking", snap.mode)
        assertEquals(baseSession + 1, snap.ttsSession)
        assertEquals(baseSeq + 1, snap.ttsSeq)
        assertEquals("नमस्ते, मैं DREAM AI हूँ।", snap.ttsText)
        assertEquals(0, snap.ttsRangeStart)

        PoojaAssistantState.onTtsRange(8, 13)
        snap = runtimeSnapshot()
        assertEquals(8, snap.ttsRangeStart)
        assertEquals(13, snap.ttsRangeEnd)
        assertEquals(baseSeq + 2, snap.ttsSeq)

        PoojaAssistantState.onTtsFinished()
        snap = runtimeSnapshot()
        assertFalse(snap.ttsActive)
        assertEquals(0, snap.ttsRangeStart)
        assertEquals(0, snap.ttsRangeEnd)
        assertEquals(baseSeq + 3, snap.ttsSeq)

        // A duplicate finish is harmless and must not bump seq again.
        PoojaAssistantState.onTtsFinished()
        assertEquals(baseSeq + 3, PoojaAssistantState.ttsSeq)
    }

    @Test
    fun rangeEventsAreIgnoredWhenSpeechIsNotActive() {
        PoojaAssistantState.onTtsFinished()
        val seq = PoojaAssistantState.ttsSeq
        PoojaAssistantState.onTtsRange(3, 7)
        assertFalse(PoojaAssistantState.ttsActive)
        assertEquals(0, PoojaAssistantState.ttsRangeStart)
        assertEquals(seq, PoojaAssistantState.ttsSeq)
    }

    @Test
    fun rateIsClampedAndSessionIncrementsOnEveryStart() {
        PoojaAssistantState.onTtsFinished()
        PoojaAssistantState.onTtsStart("पहला जवाब", 5.0f)
        assertEquals(2.0, PoojaAssistantState.ttsRate.toDouble(), 0.0001)
        val firstSession = PoojaAssistantState.ttsSession
        PoojaAssistantState.onTtsFinished()

        PoojaAssistantState.onTtsStart("दूसरा जवाब", 0.1f)
        assertEquals(0.5, PoojaAssistantState.ttsRate.toDouble(), 0.0001)
        assertEquals(firstSession + 1, PoojaAssistantState.ttsSession)
        assertTrue(PoojaAssistantState.ttsActive)

        PoojaAssistantState.onTtsFinished()
    }

    @Test
    fun resetToOffClearsTtsStateAndMode() {
        PoojaAssistantState.serviceActive = true
        PoojaAssistantState.mode = AssistantMode.SPEAKING
        PoojaAssistantState.onTtsStart("अलविदा", 1.0f)
        assertTrue(PoojaAssistantState.ttsActive)

        PoojaAssistantState.expression = "laugh"
        PoojaAssistantState.resetToOff()
        assertFalse(PoojaAssistantState.serviceActive)
        assertEquals(AssistantMode.OFF, PoojaAssistantState.mode)
        assertFalse(PoojaAssistantState.ttsActive)
        assertEquals(0, PoojaAssistantState.ttsRangeStart)
        assertEquals(0, PoojaAssistantState.ttsRangeEnd)
        assertEquals("neutral", PoojaAssistantState.expression)
    }

    @Test
    fun pcmAmplitudeFlowsThroughRuntimeSnapshotAndResetsOnFinish() {
        PoojaAssistantState.onTtsFinished()
        PoojaAssistantState.onTtsMode("pcm-amplitude")
        PoojaAssistantState.onTtsStart("नमस्ते", 1.0f)
        PoojaAssistantState.onTtsAmplitude(0.3f)
        var snap = runtimeSnapshot()
        assertEquals("pcm-amplitude", snap.ttsAudioMode)
        assertEquals(0.3f, snap.ttsAmplitude, 0.0001f)
        val ampSeq = snap.ttsAmplitudeSeq
        PoojaAssistantState.onTtsAmplitude(0.6f)
        snap = runtimeSnapshot()
        assertEquals(0.6f, snap.ttsAmplitude, 0.0001f)
        assertTrue(snap.ttsAmplitudeSeq > ampSeq)

        PoojaAssistantState.onTtsFinished()
        snap = runtimeSnapshot()
        assertEquals(0f, snap.ttsAmplitude, 0.0001f)
        assertEquals("idle", snap.ttsAudioMode)
        assertFalse(snap.ttsActive)
    }

    @Test
    fun runtimeStateCarriesExpressionAndDefaultsToNeutral() {
        PoojaAssistantState.expression = "romantic"
        val runtime = AvatarRuntimeState(
            mode = "speaking",
            ttsActive = true,
            ttsSession = 1,
            ttsSeq = 2,
            ttsText = "नमस्ते",
            ttsRate = 1.0f,
            ttsRangeStart = 0,
            ttsRangeEnd = 4
        )
        assertEquals("neutral", runtime.expression)
        assertEquals("romantic", PoojaAssistantState.expression)
    }
}
