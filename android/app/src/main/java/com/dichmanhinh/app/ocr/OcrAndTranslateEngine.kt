package com.dichmanhinh.app.ocr

import android.graphics.Bitmap
import android.text.Html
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
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

class OcrAndTranslateEngine(
    private val sourceLang: LanguageOption,
    private val targetLang: LanguageOption,
    private val preferOnlineSmooth: Boolean = true
) {
    private val recognizer: TextRecognizer = when (sourceLang.ocrScript) {
        OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    private val offlineTranslator: Translator = Translation.getClient(
        TranslatorOptions.Builder()
            .setSourceLanguage(sourceLang.translateCode)
            .setTargetLanguage(targetLang.translateCode)
            .build()
    )

    private val cache = LruCache<String, String>(512)
    private var prevSample: IntArray? = null
    private var lastRecognizedText: String = ""
    private var offlineReady = false
    private var gtxCooldownUntilMs = 0L

    suspend fun ensureModelReady() {
        if (sourceLang == targetLang) {
            offlineReady = true
            return
        }
        try {
            val conditions = DownloadConditions.Builder().build()
            offlineTranslator.downloadModelIfNeeded(conditions).await()
            offlineReady = true
        } catch (_: Exception) {
            // Online translation can still work even if offline model download fails
            offlineReady = false
        }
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
        val ocrBitmap = if (bitmap.height < 140) {
            Bitmap.createScaledBitmap(bitmap, bitmap.width * 2, bitmap.height * 2, true)
        } else {
            bitmap
        }
        val image = InputImage.fromBitmap(ocrBitmap, 0)
        val visionText = recognizer.process(image).await()
        if (ocrBitmap !== bitmap) ocrBitmap.recycle()

        val lines = visionText.text
            .lines()
            .map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.length >= 2 || (it.length == 1 && !it[0].isLetterOrDigit().not()) }

        val joiner = if (sourceLang == LanguageOption.CHINESE || sourceLang == LanguageOption.JAPANESE) {
            ""
        } else {
            " "
        }
        val rawText = lines.joinToString(joiner).trim()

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
            val out = translateWithFallback(rawText)
            if (out.isNotEmpty()) cache.put(rawText, out)
            out
        }
        if (translated.isBlank()) return null

        lastRecognizedText = rawText
        return rawText to translated
    }

    private suspend fun translateWithFallback(text: String): String {
        if (preferOnlineSmooth) {
            val online = translateOnline(text)
            if (online.isNotBlank()) return online
        }
        if (offlineReady) {
            val off = runCatching { offlineTranslator.translate(text).await().trim() }.getOrNull()
            if (!off.isNullOrBlank()) return off
        }
        if (!preferOnlineSmooth) {
            val online = translateOnline(text)
            if (online.isNotBlank()) return online
        }
        return ""
    }

    private fun translateOnline(text: String): String {
        val sl = if (sourceLang == LanguageOption.CHINESE) "zh-CN" else sourceLang.translateCode
        val tl = if (targetLang == LanguageOption.CHINESE) "zh-CN" else targetLang.translateCode
        val encoded = URLEncoder.encode(text, "UTF-8")

        if (System.currentTimeMillis() >= gtxCooldownUntilMs) {
            val gtxResult = runCatching { fetchGtx(encoded, sl, tl) }.getOrNull()
            if (!gtxResult.isNullOrBlank()) return gtxResult
        }

        return runCatching { fetchMobileWeb(encoded, sl, tl) }.getOrDefault("")
    }

    private fun fetchGtx(encodedText: String, sl: String, tl: String): String {
        val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl&dt=t&q=$encodedText")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        return try {
            if (conn.responseCode == 429) {
                gtxCooldownUntilMs = System.currentTimeMillis() + 60_000L
                return ""
            }
            if (conn.responseCode !in 200..299) return ""
            val body = conn.inputStream.bufferedReader().readText()
            val root = JSONArray(body)
            val chunks = root.optJSONArray(0) ?: return ""
            val sb = StringBuilder()
            for (i in 0 until chunks.length()) {
                val item = chunks.optJSONArray(i) ?: continue
                val part = item.optString(0, "")
                sb.append(part)
            }
            sb.toString().trim()
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchMobileWeb(encodedText: String, sl: String, tl: String): String {
        val url = URL("https://translate.google.com/m?sl=$sl&tl=$tl&hl=$tl&q=$encodedText")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            )
        }
        return try {
            if (conn.responseCode !in 200..299) return ""
            val html = conn.inputStream.bufferedReader().readText()
            val match = Regex("""<div class="result-container">(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                .find(html) ?: return ""
            Html.fromHtml(match.groupValues[1], Html.FROM_HTML_MODE_LEGACY).toString().trim()
        } finally {
            conn.disconnect()
        }
    }

    fun close() {
        recognizer.close()
        offlineTranslator.close()
    }
}
