package com.pooja.ai.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri

data class MusicTrack(
    val title: String,
    val artist: String,
    val uri: Uri
)

/**
 * Plays local device music directly through [MediaPlayer] so "गाना बजाओ" really
 * produces sound even when no default music app handler is configured. Supports
 * pause/resume/next/previous over the currently loaded playlist.
 */
object LocalMusicPlayer {

    private var player: MediaPlayer? = null
    private var playlist: List<MusicTrack> = emptyList()
    private var index: Int = -1
    private var paused: Boolean = false

    var isPlaying: Boolean = false
        private set

    @Synchronized
    fun hasSession(): Boolean = player != null && playlist.isNotEmpty()

    @Synchronized
    fun currentTitle(): String? {
        val track = playlist.getOrNull(index) ?: return null
        return "${track.title} — ${track.artist}"
    }

    @Synchronized
    fun play(context: Context, tracks: List<MusicTrack>, startIndex: Int): String? {
        if (tracks.isEmpty()) return null
        releaseInternal()
        val idx = startIndex.coerceIn(0, tracks.size - 1)
        return try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            mp.setDataSource(context, tracks[idx].uri)
            mp.prepare()
            mp.start()
            mp.setOnCompletionListener {
                synchronized(this@LocalMusicPlayer) {
                    // Advance to the next track in the loaded playlist, if any.
                    val nextIdx = index + 1
                    if (nextIdx in playlist.indices) {
                        val nextTrack = playlist[nextIdx]
                        try {
                            val nextPlayer = MediaPlayer()
                            nextPlayer.setAudioAttributes(
                                AudioAttributes.Builder()
                                    .setUsage(AudioAttributes.USAGE_MEDIA)
                                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                    .build()
                            )
                            nextPlayer.setDataSource(context, nextTrack.uri)
                            nextPlayer.prepare()
                            nextPlayer.start()
                            nextPlayer.setOnCompletionListener {
                                synchronized(this@LocalMusicPlayer) { releaseInternal() }
                            }
                            try { player?.release() } catch (e: Exception) {}
                            player = nextPlayer
                            index = nextIdx
                            isPlaying = true
                            paused = false
                        } catch (e: Exception) {
                            releaseInternal()
                        }
                    } else {
                        releaseInternal()
                    }
                }
            }
            player = mp
            playlist = tracks
            index = idx
            isPlaying = true
            paused = false
            "${tracks[idx].title} — ${tracks[idx].artist}"
        } catch (e: Exception) {
            releaseInternal()
            null
        }
    }

    @Synchronized
    fun pause(): Boolean {
        val mp = player ?: return false
        return try {
            if (mp.isPlaying) {
                mp.pause()
                isPlaying = false
                paused = true
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun resume(): Boolean {
        val mp = player ?: return false
        return try {
            if (paused) {
                mp.start()
                isPlaying = true
                paused = false
                true
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    @Synchronized
    fun next(context: Context): String? {
        if (player == null || playlist.isEmpty()) return null
        val nextIdx = (index + 1) % playlist.size
        return play(context, playlist, nextIdx)
    }

    @Synchronized
    fun previous(context: Context): String? {
        if (player == null || playlist.isEmpty()) return null
        val prevIdx = if (index - 1 < 0) playlist.size - 1 else index - 1
        return play(context, playlist, prevIdx)
    }

    @Synchronized
    fun stop(): Boolean {
        val hadPlayer = player != null
        releaseInternal()
        return hadPlayer
    }

    private fun releaseInternal() {
        try {
            player?.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            player?.release()
        } catch (e: Exception) {
            // ignore
        }
        player = null
        playlist = emptyList()
        index = -1
        isPlaying = false
        paused = false
    }
}
