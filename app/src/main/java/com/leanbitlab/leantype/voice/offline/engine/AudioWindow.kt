package com.leanbitlab.leantype.voice.offline.engine

/**
 * How much audio Whisper computes at once. By default that is always 30 s (1500 frames, 50 per second), also for
 * 3 s of speech. A window that fits the recording is about twice as fast.
 */
internal object AudioWindow {
    /** the full 30 s window */
    const val FULL = 0
    private const val FULL_FRAMES = 1500
    private const val FRAMES_PER_SECOND = 50
    // Smaller windows are not faster: the models then often repeat the sentence until their output is full, and the
    // recording has to be recognized again (6 of 24 recordings of 4 s with 256 frames, 1 of 24 with 512)
    private const val MIN_FRAMES = 512
    private const val SPARE_FRAMES = 64

    // written without spaces: isRepeating() can't tell the words apart
    private val NO_SPACES = setOf("zh", "yue", "ja", "th", "lo", "my", "km", "bo")

    /** Frames for a recording, or [FULL]. An unknown language is also detected from the window, so it stays full. */
    fun framesFor(sampleCount: Int, sampleRate: Int, language: String?): Int {
        if (language == null || language == "auto" || language in NO_SPACES) return FULL
        val needed = sampleCount.toLong() * FRAMES_PER_SECOND / sampleRate + SPARE_FRAMES
        val frames = maxOf(MIN_FRAMES.toLong(), (needed + 63) / 64 * 64)
        return if (frames < FULL_FRAMES) frames.toInt() else FULL
    }

    /** Whether at least 3 words are directly repeated, or the same 5 words come twice anywhere */
    fun isRepeating(text: String): Boolean {
        val words = text.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}']+")).filter { it.isNotEmpty() }
        for (length in 3..words.size / 2) {
            for (start in 0..words.size - 2 * length) {
                if (words.subList(start, start + length) == words.subList(start + length, start + 2 * length)) return true
            }
        }
        val runs = words.windowed(5)
        return runs.toSet().size < runs.size
    }

    /** Calls [transcribe] with the fitting window, and once more with the full one if the text repeats itself */
    fun recognize(frames: Int, isCancelled: () -> Boolean, transcribe: (frames: Int) -> String): String {
        val text = transcribe(frames)
        if (frames == FULL || isCancelled() || !isRepeating(text)) return text
        return transcribe(FULL).ifBlank { text }
    }
}
