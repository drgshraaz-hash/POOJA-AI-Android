package com.pooja.ai

import com.pooja.ai.assistant.PoojaAssistantState
import com.pooja.ai.data.voice.WavPcm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavPcmTest {

    private fun wav(
        pcm: ByteArray,
        sampleRate: Int = 8000,
        channels: Int = 1,
        bits: Int = 16,
        format: Int = 1,
        dataOverride: Long? = null
    ): ByteArray {
        val blockAlign = channels * bits / 8
        val buf = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray(Charsets.US_ASCII))
        buf.putInt(36 + pcm.size)
        buf.put("WAVE".toByteArray(Charsets.US_ASCII))
        buf.put("fmt ".toByteArray(Charsets.US_ASCII))
        buf.putInt(16)
        buf.putShort(format.toShort())
        buf.putShort(channels.toShort())
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * blockAlign)
        buf.putShort(blockAlign.toShort())
        buf.putShort(bits.toShort())
        buf.put("data".toByteArray(Charsets.US_ASCII))
        buf.putInt((dataOverride ?: pcm.size.toLong()).toInt())
        buf.put(pcm)
        return buf.array()
    }

    private fun pcm16(vararg samples: Int): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buf.putShort(it.toShort()) }
        return buf.array()
    }

    private fun sampleAt(pcm: ByteArray, frame: Int): Int {
        val lo = pcm[frame * 2].toInt() and 0xFF
        val hi = pcm[frame * 2 + 1].toInt()
        return (hi shl 8) or lo
    }

    @Test
    fun parsesMono16BitWav() {
        val decoded = WavPcm.parse(wav(pcm16(0, 16384, -16384, 32767)))
        assertNotNull(decoded)
        decoded!!
        assertEquals(8000, decoded.sampleRate)
        assertEquals(4, decoded.frameCount)
        assertEquals(0, sampleAt(decoded.pcm16, 0))
        assertEquals(16384, sampleAt(decoded.pcm16, 1))
        assertEquals(-16384, sampleAt(decoded.pcm16, 2))
        assertEquals(32767, sampleAt(decoded.pcm16, 3))
        assertEquals(0, decoded.durationMs)
        val longer = WavPcm.parse(wav(ByteArray(16000), sampleRate = 8000))!!
        assertEquals(1000, longer.durationMs)
    }

    @Test
    fun downmixesStereoToMono() {
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(1000); buf.putShort(-1000)
        buf.putShort(3000); buf.putShort(1000)
        val decoded = WavPcm.parse(wav(buf.array(), channels = 2))!!
        assertEquals(2, decoded.frameCount)
        assertEquals(0, sampleAt(decoded.pcm16, 0))
        assertEquals(2000, sampleAt(decoded.pcm16, 1))
    }

    @Test
    fun decodes8Bit24BitAndFloatPcm() {
        val decoded8 = WavPcm.parse(wav(byteArrayOf(128.toByte(), 255.toByte()), bits = 8))!!
        assertEquals(0, sampleAt(decoded8.pcm16, 0))
        assertEquals(32512, sampleAt(decoded8.pcm16, 1))

        val pcm24 = byteArrayOf(
            0x00, 0x00, 0x40, // +0x400000 -> 0x4000
            0x00, 0x00, 0xC0.toByte() // -0x400000 -> -0x4000
        )
        val decoded24 = WavPcm.parse(wav(pcm24, bits = 24))!!
        assertEquals(16384, sampleAt(decoded24.pcm16, 0))
        assertEquals(-16384, sampleAt(decoded24.pcm16, 1))

        val floats = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.5f).putFloat(-0.5f).array()
        val decodedFloat = WavPcm.parse(wav(floats, bits = 32, format = 3))!!
        assertEquals(16383, sampleAt(decodedFloat.pcm16, 0))
        assertEquals(-16383, sampleAt(decodedFloat.pcm16, 1))
    }

    @Test
    fun computesRmsEnvelopeFromActualSamples() {
        // 8000 Hz * 40 ms = 320 frames per window. Half silence, half 0.5 amplitude.
        val pcm = ByteBuffer.allocate(320 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(320) { i -> pcm.putShort(if (i < 160) 0 else 16384) }
        val decoded = WavPcm.parse(wav(pcm.array(), sampleRate = 8000))!!
        val env = WavPcm.rmsEnvelope(decoded, windowMs = 40)
        assertEquals(1, env.size)
        // 160 of 320 samples are 0.5: RMS = 0.5 * sqrt(0.5) ~= 0.35355
        assertEquals(0.35355f, env[0], 0.0005f)

        // Two full windows: silence then full-scale-ish 0.5 -> RMS 0.5.
        val pcm2 = ByteBuffer.allocate(640 * 2).order(ByteOrder.LITTLE_ENDIAN)
        repeat(320) { pcm2.putShort(0) }
        repeat(320) { pcm2.putShort(16384) }
        val decoded2 = WavPcm.parse(wav(pcm2.array(), sampleRate = 8000))!!
        val env2 = WavPcm.rmsEnvelope(decoded2, windowMs = 40)
        assertEquals(2, env2.size)
        assertEquals(0f, env2[0], 0.0001f)
        assertEquals(0.5f, env2[1], 0.0005f)
        assertTrue(env2[1] > env2[0])
    }

    @Test
    fun rejectsMalformedOrUnsupportedAudio() {
        assertNull(WavPcm.parse(ByteArray(0)))
        assertNull(WavPcm.parse("not a wave file".toByteArray()))
        assertNull(WavPcm.parse(wav(pcm16(1, 2), format = 2))) // ADPCM unsupported
        assertNull(WavPcm.parse(wav(pcm16(1, 2), bits = 12)))
        assertNull(WavPcm.parse(wav(pcm16(1, 2), channels = 0)))
        assertNull(WavPcm.parse(wav(ByteArray(0)))) // zero frames
        val truncated = wav(pcm16(1, 2, 3)).copyOf(48) // declares 6 bytes data but only 4 present
        val decoded = WavPcm.parse(truncated)
        assertEquals(2, decoded?.frameCount)
    }

    @Test
    fun acceptsStreamingDataSizeMarkerAndRejectsBareExtensibleTag() {
        val streamed = WavPcm.parse(wav(pcm16(1, -1), dataOverride = 0xFFFFFFFFL))!!
        assertEquals(2, streamed.frameCount)
        // A 16-byte fmt chunk with format tag 0xFFFE but no extensible fields
        // is malformed and must be rejected rather than guessed as PCM.
        val base = wav(pcm16(16384), format = 0xFFFE).copyOf()
        assertNull(WavPcm.parse(base))
    }
}

class TtsAmplitudeStateTest {

    @Test
    fun amplitudeUpdatesAreGatedByActiveTtsAndResetOnFinish() {
        PoojaAssistantState.onTtsFinished()
        val seq = PoojaAssistantState.ttsAmplitudeSeq
        PoojaAssistantState.onTtsAmplitude(0.7f) // inactive -> ignored
        assertEquals(0f, PoojaAssistantState.ttsAmplitude, 0.0001f)
        assertEquals(seq, PoojaAssistantState.ttsAmplitudeSeq)

        PoojaAssistantState.onTtsMode("pcm-amplitude")
        PoojaAssistantState.onTtsStart("नमस्ते", 1.0f)
        assertEquals("pcm-amplitude", PoojaAssistantState.ttsAudioMode)
        assertTrue(PoojaAssistantState.ttsActive)
        assertEquals(0f, PoojaAssistantState.ttsAmplitude, 0.0001f)
        val startSeq = PoojaAssistantState.ttsAmplitudeSeq

        PoojaAssistantState.onTtsAmplitude(0.25f)
        assertEquals(0.25f, PoojaAssistantState.ttsAmplitude, 0.0001f)
        assertEquals(startSeq + 1, PoojaAssistantState.ttsAmplitudeSeq)

        PoojaAssistantState.onTtsAmplitude(2.5f)
        assertEquals(1f, PoojaAssistantState.ttsAmplitude, 0.0001f)
        PoojaAssistantState.onTtsAmplitude(-1f)
        assertEquals(0f, PoojaAssistantState.ttsAmplitude, 0.0001f)

        PoojaAssistantState.onTtsFinished()
        assertEquals(0f, PoojaAssistantState.ttsAmplitude, 0.0001f)
        assertEquals("idle", PoojaAssistantState.ttsAudioMode)
        assertTrue(!PoojaAssistantState.ttsActive)
    }

    @Test
    fun textFallbackIsRecordedHonestly() {
        PoojaAssistantState.onTtsFinished()
        PoojaAssistantState.onTtsMode("tts-text-fallback")
        PoojaAssistantState.onTtsStart("जवाब", 1.0f)
        assertEquals("tts-text-fallback", PoojaAssistantState.ttsAudioMode)
        PoojaAssistantState.onTtsFinished()
    }
}
