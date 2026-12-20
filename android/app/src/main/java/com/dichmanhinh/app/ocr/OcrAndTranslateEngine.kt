package com.dichmanhinh.app.ocr

import android.graphics.Bitmap
import android.util.LruCache
import com.dichmanhinh.app.model.LanguageOption
import com.dichmanhinh.app.model.OcrScript
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.tasks.await
import kotlin.math.abs

class OcrAndTranslateEngine(
    private val sourceLang: LanguageOption,
    private val targetLang: LanguageOption
) {
    private val recognizer: TextRecognizer = when (sourceLang.ocrScript) {
        OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    private val translator: Translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(sourceLang.translateCode)
            .setTargetLanguage(targetLang.translateCode)
            .build()
    )

    private val cache = LruCache<String, String>(512)
    private var prevSample: IntArray? = null
    private var lastRecognizedText: String = ""

    suspend fun ensureModelReady() {
        if (sourceLang == targetLang) return
        val conditions = DownloadConditions.Builder().build()
        translator.downloadModelIfNeeded(conditions).await()
    }

    /**
     * Checks a 24x12 downsampled luma grid so unchanged frames skip OCR completely.
     */
    fun hasFrameChanged(bitmap: Bitmap, threshold: Float = 0.025f): Boolean {
        val gridW = 24
        val gridH = 12
        val current = IntArray(gridW * gridH)
        val stepX = (bitmap.width / gridW).coerceAtLeast(1)
        val stepY = (bitmap.height / gridH).coerceAtLeast(1)

        var idx = 0
        for (gy in 0 until gridH) {
            val py = (gy * stepY).coerceAtMost(bitmap.height - 1)
            for (gx in 0 until gridW) {
                val px = (gx * stepX).coerceAtMost(bitmap.width - 1)
                val pixel = bitmap.getPixel(px, py)
                val r = (pixel shr 16) and 0xFF
                val g = (pixel shr 8) and 0xFF
                val b = pixel and 0xFF
                current[idx++] = (r * 30 + g * 59 + b * 11) / 100
            }
        }

        val prev = prevSample
        prevSample = current
        if (prev == null) return true

        var totalDiff = 0L
        for (i in current.indices) {
            totalDiff += abs(current[i] - prev[i])
        }
        val normalizedDiff = totalDiff.toFloat() / (current.size * 255f)
        return normalizedDiff >= threshold
    }

    suspend fun recognizeAndTranslate(bitmap: Bitmap): Pair<String, String>? {
        val image = InputImage.fromBitmap(bitmap, 0)
        val visionText = recognizer.process(image).await()
        val rawText = visionText.text
            .lines()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .joinToString(" ")

        if (rawText.isBlank()) {
            if (lastRecognizedText.isNotEmpty()) {
                lastRecognizedText = ""
                return "" to ""
            }
            return null
        }

        if (rawText.equals(lastRecognizedText, ignoreCase = true)) {
            return null
        }

        if (sourceLang == targetLang) {
            lastRecognizedText = rawText
            return rawText to rawText
        }

        val cached = cache.get(rawText)
        val translated = if (cached != null) {
            cached
        } else {
            val out = translator.translate(rawText).await().trim()
            if (out.isNotEmpty()) cache.put(rawText, out)
            out
        }
        lastRecognizedText = rawText
        return rawText to translated
    }

    fun close() {
        recognizer.close()
        translator.close()
    }
}
