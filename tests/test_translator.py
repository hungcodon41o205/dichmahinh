"""Tests for translation cache and similarity utilities."""

from src.translator import BaseTranslator, CachedTranslator, TranslationCache, text_similarity


class _CountingTranslator(BaseTranslator):
    provider_name = "dummy"

    def __init__(self) -> None:
        self.calls = 0

    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        self.calls += 1
        return f"[{target_lang}] {text}"


def test_cached_translator_avoids_duplicate_calls():
    inner = _CountingTranslator()
    cached = CachedTranslator(inner=inner, cache=TranslationCache(max_size=10))

    assert cached.translate("Hello world", "en", "vi") == "[vi] Hello world"
    assert cached.translate("Hello world", "en", "vi") == "[vi] Hello world"
    assert inner.calls == 1

    assert cached.translate("Goodbye", "en", "vi") == "[vi] Goodbye"
    assert inner.calls == 2


def test_text_similarity():
    assert text_similarity("Hello world.", "Hello world!") > 0.9
    assert text_similarity("Hello world", "Completely different") < 0.4


def test_language_option_formatting_and_extraction():
    from src.ui.main_window import extract_lang_code, format_lang_option

    assert format_lang_option("vi") == "Tiếng Việt (vi)"
    assert format_lang_option("auto") == "Tự động nhận diện (auto)"
    assert extract_lang_code("Tiếng Việt (vi)") == "vi"
    assert extract_lang_code("Tiếng Trung (Giản thể) (zh-CN)") == "zh-CN"
    assert extract_lang_code("nl") == "nl"
