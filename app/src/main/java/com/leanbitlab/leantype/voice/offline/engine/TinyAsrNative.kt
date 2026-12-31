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
