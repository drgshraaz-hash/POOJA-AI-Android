package com.pooja.ai.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/**
 * Best-effort barge-in detection while POOJA is speaking. Uses AudioRecord with
 * VOICE_COMMUNICATION (echo-cancellation friendly on supported devices) and an
 * adaptive energy threshold. Not every device has hardware AEC, so the caller
 * should treat this as best-effort and keep UI Stop/Pause controls available.
 */
class BargeInDetector(
    private val context: Context,
    private val onBargeIn: () -> Unit
) {
    private val running = AtomicBoolean(false)
    private var job: Job? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun start(scope: CoroutineScope) {
        if (!running.compareAndSet(false, true)) {
            Log.d(TAG, "barge-in already running — ignoring duplicate start")
            return
        }
        Log.d(TAG, "barge-in start")
        job = scope.launch(Dispatchers.IO) {
            runDetection()
        }
    }

    fun stop() {
        if (running.getAndSet(false)) {
            Log.d(TAG, "barge-in stop")
        }
        job?.cancel()
        job = null
    }

    @SuppressLint("MissingPermission")
    private suspend fun runDetection() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "barge-in skipped: RECORD_AUDIO not granted")
            running.set(false)
            return
        }
        var record: AudioRecord? = null
        var echoCanceler: AcousticEchoCanceler? = null
        try {
            val sampleRate = 16000
            val minBuffer = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuffer <= 0) {
                running.set(false)
                return
            }
            val bufferSize = minBuffer * 2
            val rec: AudioRecord = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .build()
            } catch (e: Exception) {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            }
            record = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                Log.w(TAG, "barge-in AudioRecord not initialized")
                running.set(false)
                return
            }
            try {
                if (AcousticEchoCanceler.isAvailable()) {
                    echoCanceler = AcousticEchoCanceler.create(rec.audioSessionId)
                    echoCanceler?.enabled = true
                }
            } catch (e: Exception) {
                echoCanceler = null
            }
            rec.startRecording()
            Log.d(TAG, "barge-in recording started (aec=${echoCanceler?.enabled == true})")
            val frames = ShortArray(1024)
            var baseline = 0.0
            var baselineSamples = 0
            var loudFrames = 0
            val startedAt = System.currentTimeMillis()
            while (running.get() && coroutineContext.isActive) {
                val read = rec.read(frames, 0, frames.size)
                if (read <= 0) continue
                var sum = 0.0
                for (i in 0 until read) {
                    val v = frames[i].toDouble()
                    sum += v * v
                }
                val rms = sqrt(sum / read)
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 650 || baselineSamples < 8) {
                    baseline = if (baselineSamples == 0) rms else (baseline * baselineSamples + rms) / (baselineSamples + 1)
                    baselineSamples++
                    continue
                }
                val threshold = maxOf(1400.0, baseline * 3.8)
                if (rms > threshold) {
                    loudFrames++
                    if (loudFrames >= 3) {
                        running.set(false)
                        Log.d(TAG, "barge-in speech detected (rms=$rms threshold=$threshold)")
                        mainHandler.post { onBargeIn() }
                        break
                    }
                } else {
                    loudFrames = 0
                }
            }
        } catch (e: Exception) {
            // Recording/echo-cancellation may be unavailable on some devices.
            Log.w(TAG, "barge-in detection failed: ${e.javaClass.simpleName}: ${e.localizedMessage}")
            running.set(false)
        } finally {
            try { echoCanceler?.release() } catch (e: Exception) {}
            try {
                record?.stop()
            } catch (e: Exception) {
                // ignore
            }
            try {
                record?.release()
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    companion object {
        private const val TAG = "PoojaBargeIn"
    }
}
