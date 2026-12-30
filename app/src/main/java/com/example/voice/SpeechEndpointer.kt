package com.example.voice

/**
 * Decides from per-window speech probabilities when the user has finished talking.
 * Tuned for quiet, mumbled speech: a low start threshold and generous pauses.
 */
class SpeechEndpointer(private val windowMs: Int) {
    enum class Decision { CONTINUE, END_OF_SPEECH, NO_SPEECH }

    /** Index of the first window that contains speech, or null as long as nobody spoke. */
    var firstSpeechWindow: Int? = null
        private set

    private var window = 0
    private var speechRun = 0
    private var silenceMs = 0

    fun accept(speechProbability: Float): Decision {
        val index = window++
        val elapsedMs = window * windowMs
        val start = firstSpeechWindow
        if (start == null) {
            speechRun = if (speechProbability >= START_PROBABILITY) speechRun + 1 else 0
            if (speechRun * windowMs >= MIN_SPEECH_MS) firstSpeechWindow = index - speechRun + 1
            return if (firstSpeechWindow == null && elapsedMs >= NO_SPEECH_TIMEOUT_MS) {
                Decision.NO_SPEECH
            } else {
                Decision.CONTINUE
            }
        }
        silenceMs = if (speechProbability >= CONTINUE_PROBABILITY) 0 else silenceMs + windowMs
        val spokenMs = (window - start) * windowMs
        return if (silenceMs >= END_SILENCE_MS || spokenMs >= MAX_SPEECH_MS) {
            Decision.END_OF_SPEECH
        } else {
            Decision.CONTINUE
        }
    }

    companion object {
        const val START_PROBABILITY = 0.35f
        const val CONTINUE_PROBABILITY = 0.2f
        const val MIN_SPEECH_MS = 96
        const val END_SILENCE_MS = 1_500
        const val NO_SPEECH_TIMEOUT_MS = 10_000

        /** Whisper handles at most 30 s; the rest is headroom for the lead-in. */
        const val MAX_SPEECH_MS = 28_000
    }
}
