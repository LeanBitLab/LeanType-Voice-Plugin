// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.engine

import org.json.JSONArray
import java.io.File

/** TinyASR, in the same native library as Whisper: use it only if [WhisperNative.isNativeLoaded] */
internal object TinyAsrNative {
    /** The speech detection model, written next to the recognition model on import */
    const val VAD_FILE = "silero_vad.onnx"

    private val traditionalChinese = Regex("-(Hant|TW|HK|MO)\\b", RegexOption.IGNORE_CASE)

    private val openingQuote = Regex("(^|\\s)'")
    private val strayQuote = Regex("(?<=[.?!])'(?=\\s|$)")

    external fun init(modelPath: String, vadPath: String): Long
    external fun free(modelPtr: Long)
    private external fun languages(modelPtr: Long): ByteArray
    private external fun transcribe(modelPtr: Long, pcmData: FloatArray, language: String, threads: Int, context: ByteArray?): ByteArray?

    private external fun liveStart(modelPtr: Long, language: String, threads: Int, context: ByteArray?): Long
    private external fun livePush(livePtr: Long, pcmData: FloatArray?): ByteArray
    private external fun liveFree(livePtr: Long)

    /** Makes a running [recognize] return early; it then returns partial text, which the caller must drop */
    external fun abortTranscribe()

    /** Whether the file is a TinyASR model, by its first bytes */
    fun isModel(file: File): Boolean {
        val header = ByteArray(3)
        return file.isFile && file.inputStream().use { it.read(header) } == 3 && String(header, Charsets.US_ASCII) == "TZF"
    }

    fun languagesOf(modelPtr: Long): List<String> = String(languages(modelPtr)).split(',').filter { it.isNotEmpty() }

    /** [language] is one of [languagesOf], [prompt] has words that are likely in the recording */
    fun recognize(modelPtr: Long, pcmData: FloatArray, language: String, threads: Int, prompt: String?): String {
        val pieces = transcribe(modelPtr, pcmData, language, threads, prompt?.toByteArray()) ?: error("TinyASR could not start")
        val words = String(pieces).lineSequence().filter { it.isNotBlank() }.flatMap { line ->
            val array = JSONArray(line)
            (0 until array.length()).asSequence().map { array.getJSONObject(it) }
        }
        return cleanEnds(joinWords(words.map { it.getString("text") to it.optBoolean("join") }))
    }

    /**
     * Recognizes audio while it is recorded: [nextSamples] waits for more and returns null at the end. [onText] gets the
     * whole text so far when it has changed; later words can still correct it. Returns the final text.
     */
    fun recognizeLive(
        modelPtr: Long, language: String, threads: Int, prompt: String?, nextSamples: () -> FloatArray?, onText: (String) -> Unit
    ): String {
        val live = liveStart(modelPtr, language, threads, prompt?.toByteArray())
        if (live == 0L) error("TinyASR could not start")
        try {
            val text = LiveText()
            var shown = ""
            while (true) {
                val samples = nextSamples()
                val events = JSONArray(String(livePush(live, samples)))
                for (i in 0 until events.length()) {
                    val event = events.getJSONObject(i)
                    when (event.getString("type")) {
                        "commit" -> text.commit(wordsOf(event.getJSONArray("words")))
                        "partial" -> text.show(wordsOf(event.getJSONArray("open")) + wordsOf(event.getJSONArray("tail")), samples == null)
                    }
                }
                val current = text.toString()
                if (samples == null) return current
                if (current != shown) {
                    shown = current
                    onText(current)
                }
            }
        } finally {
            liveFree(live)
        }
    }

    private fun wordsOf(array: JSONArray) =
        (0 until array.length()).map { array.getJSONObject(it).run { getString("text") to optBoolean("join") } }

    /** The words of a live recognition: the final ones, then the open ones that can still change */
    class LiveText {
        private val committed = ArrayList<Pair<String, Boolean>>()
        private var open: List<Pair<String, Boolean>> = emptyList()

        /**
         * [words] replace the open ones, but not [atEnd]: what is open then was not made final, because the last pass over
         * quiet speech can find nothing. The engine clears its display, the words the user saw have to stay.
         */
        fun show(words: List<Pair<String, Boolean>>, atEnd: Boolean) {
            if (!atEnd) open = words
        }

        fun commit(words: List<Pair<String, Boolean>>) {
            committed += words
            open = emptyList()
        }

        override fun toString() = cleanEnds(joinWords(committed.asSequence() + open.asSequence()))
    }

    /** Drops marks that belong to nothing said: dots for an unfinished sentence, a second full stop, a quote that was never opened */
    fun cleanEnds(text: String): String {
        val clean = text.removeSuffix("...").replace("。.", "。")
        return if (openingQuote.containsMatchIn(clean)) clean else clean.replace(strayQuote, "")
    }

    /** The words with spaces between them, except before a word marked to join the previous one */
    fun joinWords(words: Sequence<Pair<String, Boolean>>): String = buildString {
        for ((text, join) in words) {
            if (isNotEmpty() && !join) append(' ')
            append(text)
        }
    }

    /**
     * The model's own code for a language tag, null if the model does not have the language. TinyASR can't detect the
     * language, so a request to detect it only works with a model of one language.
     */
    fun matchLanguage(tag: String?, available: List<String>): String? {
        val wanted = tag.orEmpty().trim()
        if (wanted.isEmpty() || wanted.equals("auto", true)) return available.singleOrNull()
        val code = wanted.substringBefore('-').lowercase()
        // where the model's code differs from the keyboard's, or its first code is another script
        val name = when {
            code == "nn" -> "no-Nynorsk"
            code == "nb" -> "no"
            code == "ckb" -> "ku-Sorani"
            code == "zh" && traditionalChinese.containsMatchIn(wanted) -> "zh-Hant"
            else -> wanted
        }
        return listOf(name, name.substringBefore('-')).firstNotNullOfOrNull { n ->
            available.firstOrNull { it.replace('_', '-').equals(n, true) }
        } ?: available.firstOrNull { it.substringBefore('-').equals(name.substringBefore('-'), true) }
    }
}
