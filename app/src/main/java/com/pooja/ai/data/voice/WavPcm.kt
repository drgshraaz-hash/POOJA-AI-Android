package com.pooja.ai.data.voice

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure JVM-testable WAV/PCM decoding and RMS amplitude analysis.
 *
 * Android TextToSpeech.synthesizeToFile() writes the synthesized speech to a
 * WAV file on supported engines. The assistant decodes that real audio and
 * plays it through AudioTrack so that the avatar's lip-sync can be driven by
 * measured PCM amplitude instead of only a text-derived schedule.
 */
object WavPcm {

    /** Decoded mono 16-bit little-endian PCM ready for AudioTrack. */
    class DecodedPcm(
        val pcm16: ByteArray,
        val sampleRate: Int,
        val frameCount: Int
    ) {
        val durationMs: Long
            get() = if (sampleRate <= 0) 0L else frameCount * 1000L / sampleRate
    }

    private class Fmt(
        val audioFormat: Int,
        val channels: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
        val blockAlign: Int
    )

    private fun readU16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readU32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private fun tagEquals(b: ByteArray, off: Int, tag: String): Boolean {
        if (off < 0 || off + 4 > b.size) return false
        for (i in 0 until 4) {
            if (b[off + i].toInt() != tag[i].code) return false
        }
        return true
    }

    private fun parseFmt(bytes: ByteArray, start: Int, size: Int): Fmt? {
        if (size < 16 || start + size > bytes.size) return null
        var format = readU16(bytes, start)
        val channels = readU16(bytes, start + 2)
        val sampleRate = readU32(bytes, start + 4)
        val blockAlign = readU16(bytes, start + 12)
        val bits = readU16(bytes, start + 14)
        if (format == 0xFFFE && size >= 40) {
            // WAVE_FORMAT_EXTENSIBLE: the actual format is the first two bytes
            // of the SubFormat GUID at offset 24 in the fmt chunk.
            format = readU16(bytes, start + 24)
        }
        if (format != 1 && format != 3) return null
        if (channels !in 1..8) return null
        if (sampleRate !in 4000L..192000L) return null
        if (format == 1 && bits != 8 && bits != 16 && bits != 24 && bits != 32) return null
        if (format == 3 && bits != 32) return null
        if (blockAlign <= 0 || blockAlign < channels * (bits / 8)) return null
        return Fmt(format, channels, sampleRate.toInt(), bits, blockAlign)
    }

    /**
     * Parses a RIFF/WAVE file into mono 16-bit PCM. Returns null for non-WAV,
     * malformed or unsupported files so the caller can fall back honestly.
     */
    fun parse(bytes: ByteArray): DecodedPcm? {
        if (bytes.size < 44) return null
        if (!tagEquals(bytes, 0, "RIFF") || !tagEquals(bytes, 8, "WAVE")) return null

        var fmt: Fmt? = null
        var dataOffset = -1
        var dataLength = 0
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val rawSize = readU32(bytes, pos + 4)
            val body = pos + 8
            if (rawSize > Int.MAX_VALUE && !(id == "data" && rawSize == 0xFFFFFFFFL)) return null
            val size = if (rawSize == 0xFFFFFFFFL) bytes.size - body else rawSize.toInt()
            val available = bytes.size - body
            when (id) {
                "fmt " -> {
                    fmt = parseFmt(bytes, body, min(size, available)) ?: return null
                }
                "data" -> {
                    val usable = min(size, available)
                    if (usable <= 0) return null
                    dataOffset = body
                    dataLength = usable
                }
            }
            if (dataOffset >= 0 && fmt != null) break
            val padded = size + (size and 1)
            if (padded < 0 || body + padded > bytes.size) break
            pos = body + padded
        }

        val format = fmt ?: return null
        if (dataOffset < 0) return null

        val bytesPerSample = format.bitsPerSample / 8
        val frames = dataLength / format.blockAlign
        if (frames <= 0) return null
        val out = ByteArray(frames * 2)
        var frame = 0
        while (frame < frames) {
            var sum = 0
            val frameBase = dataOffset + frame * format.blockAlign
            for (c in 0 until format.channels) {
                val off = frameBase + c * bytesPerSample
                val sample: Int = if (format.audioFormat == 3) {
                    val f = java.lang.Float.intBitsToFloat(
                        (bytes[off].toInt() and 0xFF) or
                            ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                            ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                            ((bytes[off + 3].toInt() and 0xFF) shl 24)
                    )
                    if (f.isNaN() || f.isInfinite()) 0
                    else (f.coerceIn(-1f, 1f) * 32767f).toInt()
                } else {
                    when (format.bitsPerSample) {
                        8 -> ((bytes[off].toInt() and 0xFF) - 128) shl 8
                        16 -> readU16(bytes, off).toShort().toInt()
                        24 -> {
                            val raw = (bytes[off].toInt() and 0xFF) or
                                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                                ((bytes[off + 2].toInt() and 0xFF) shl 16)
                            val signed = if (raw and 0x800000 != 0) raw or -0x1000000 else raw
                            signed shr 8
                        }
                        32 -> {
                            val raw = ((bytes[off].toInt() and 0xFF) or
                                ((bytes[off + 1].toInt() and 0xFF) shl 8) or
                                ((bytes[off + 2].toInt() and 0xFF) shl 16) or
                                ((bytes[off + 3].toInt() and 0xFF) shl 24))
                            raw shr 16
                        }
                        else -> 0
                    }
                }
                sum += sample
            }
            val mono = (sum / format.channels).coerceIn(-32768, 32767)
            out[frame * 2] = (mono and 0xFF).toByte()
            out[frame * 2 + 1] = ((mono shr 8) and 0xFF).toByte()
            frame += 1
        }
        return DecodedPcm(out, format.sampleRate, frames)
    }

    /**
     * Computes normalized RMS (0..1) for consecutive windows of real PCM audio.
     * Each entry is derived from the decoded samples, not from text or timers.
     */
    fun rmsEnvelope(decoded: DecodedPcm, windowMs: Int = 40): FloatArray {
        val winFrames = maxOf(1, decoded.sampleRate * windowMs.coerceAtLeast(10) / 1000)
        val count = (decoded.frameCount + winFrames - 1) / winFrames
        if (count <= 0) return FloatArray(0)
        val values = FloatArray(count)
        var frame = 0
        var outIndex = 0
        while (frame < decoded.frameCount) {
            val end = min(decoded.frameCount, frame + winFrames)
            var sumSq = 0.0
            var i = frame
            while (i < end) {
                val lo = decoded.pcm16[i * 2].toInt() and 0xFF
                val hi = decoded.pcm16[i * 2 + 1].toInt()
                val sample = (hi shl 8) or lo
                val normalized = sample / 32768.0
                sumSq += normalized * normalized
                i += 1
            }
            val rms = sqrt(sumSq / (end - frame).coerceAtLeast(1))
            values[outIndex] = rms.coerceIn(0.0, 1.0).toFloat()
            outIndex += 1
            frame = end
        }
        return values
    }
}
