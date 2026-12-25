package com.pooja.ai.assistant

import android.speech.SpeechRecognizer

/**
 * Pure recovery policy for the continuous finite-session voice loop.
 * Kept free of Android service state so the restart/recovery decisions can be
 * verified deterministically in JVM unit tests.
 */
object VoiceRuntimePolicy {

    enum class ProblemAction {
        FINALIZE_PARTIAL,
        RESTART_LISTEN,
        RESTART_WAKE,
        STANDBY,
        APOLOGIZE_WAKE
    }

    fun isSilenceError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

    fun isNetworkError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_NETWORK ||
            error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
            error == SpeechRecognizer.ERROR_SERVER ||
            error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED ||
            error == SpeechRecognizer.ERROR_TOO_MANY_REQUESTS

    fun isAudioOrClientError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT

    fun isPermissionError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS

    fun isLanguageError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
            error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE

    fun isBusyError(error: Int): Boolean =
        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY

    /** On-device recognizers are abandoned for the standard engine on these errors. */
    fun shouldFallbackFromOnDevice(error: Int): Boolean =
        isLanguageError(error) || isNetworkError(error) || isAudioOrClientError(error)

    /** Repeated busy/audio/client failures require a fresh SpeechRecognizer instance. */
    fun shouldRecreateRecognizer(error: Int, consecutiveFailures: Int): Boolean =
        (isBusyError(error) || isAudioOrClientError(error)) && consecutiveFailures >= 2

    /** Retry backoff for recoverable recognizer errors; never returns a stop. */
    fun errorRetryDelayMs(error: Int, online: Boolean): Long = when {
        isSilenceError(error) -> if (online) 450L else 1500L
        isBusyError(error) -> 900L
        isNetworkError(error) -> if (online) 900L else 4000L
        isAudioOrClientError(error) -> if (error == SpeechRecognizer.ERROR_AUDIO) 900L else 450L
        else -> 800L
    }

    /**
     * Decides what a finite recognition session should do after a normal
     * no-match/silence/timeout. Continuous conversation or an in-progress
     * confirmation/choice keeps a fresh session alive instead of ending with
     * a spoken apology.
     */
    fun problemAction(
        targetWakeWord: Boolean,
        hasPartial: Boolean,
        hasPendingConfirmation: Boolean,
        hasPendingChoice: Boolean,
        continuousConversation: Boolean,
        followUp: Boolean,
        wakeWordEnabled: Boolean
    ): ProblemAction = when {
        targetWakeWord -> if (wakeWordEnabled) ProblemAction.RESTART_WAKE else ProblemAction.STANDBY
        hasPartial -> ProblemAction.FINALIZE_PARTIAL
        hasPendingConfirmation || hasPendingChoice -> ProblemAction.RESTART_LISTEN
        continuousConversation -> ProblemAction.RESTART_LISTEN
        followUp -> if (wakeWordEnabled) ProblemAction.RESTART_WAKE else ProblemAction.STANDBY
        else -> ProblemAction.APOLOGIZE_WAKE
    }
}
