package com.dichmanhinh.app.model

import com.google.mlkit.nl.translate.TranslateLanguage

enum class OcrScript {
    LATIN,
    CHINESE,
    JAPANESE,
    KOREAN
}

enum class LanguageOption(
    val displayName: String,
    val translateCode: String,
    val ocrScript: OcrScript
) {
    ENGLISH(
        displayName = "Tiếng Anh",
        translateCode = TranslateLanguage.ENGLISH,
        ocrScript = OcrScript.LATIN
    ),
    CHINESE(
        displayName = "Tiếng Trung",
        translateCode = TranslateLanguage.CHINESE,
        ocrScript = OcrScript.CHINESE
    ),
    JAPANESE(
        displayName = "Tiếng Nhật",
        translateCode = TranslateLanguage.JAPANESE,
        ocrScript = OcrScript.JAPANESE
    ),
    KOREAN(
        displayName = "Tiếng Hàn",
        translateCode = TranslateLanguage.KOREAN,
        ocrScript = OcrScript.KOREAN
    ),
    VIETNAMESE(
        displayName = "Tiếng Việt",
        translateCode = TranslateLanguage.VIETNAMESE,
        ocrScript = OcrScript.LATIN
    );

    companion object {
        fun fromNameOrDefault(name: String?, default: LanguageOption): LanguageOption {
            return entries.firstOrNull { it.name == name } ?: default
        }
    }
}
