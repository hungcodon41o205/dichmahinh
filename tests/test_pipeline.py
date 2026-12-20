"""Tests for SubtitlePipeline using mocked capturer, OCR, and translator."""

import numpy as np

from src.config import AppConfig, Region
from src.ocr_engine import BaseOCREngine
from src.pipeline import SubtitlePipeline, SubtitleResult
from src.translator import BaseTranslator


class _FakeCapturer:
    def __init__(self, frames):
        self._frames = iter(frames)

    def capture(self, _region: Region) -> np.ndarray:
        return next(self._frames)

    def close(self) -> None:
        pass


class _FakeOCR(BaseOCREngine):
    def __init__(self, texts):
        self._texts = iter(texts)
        self.calls = 0

    def recognize(self, _frame_bgr: np.ndarray) -> str:
        self.calls += 1
        return next(self._texts)


class _FakeTranslator(BaseTranslator):
    provider_name = "fake"

    def __init__(self) -> None:
        self.calls = 0

    def translate(self, text: str, _source_lang: str, target_lang: str) -> str:
        self.calls += 1
        return f"{target_lang}:{text}"


def test_pipeline_skips_unchanged_frames_and_near_duplicate_text():
    f1 = np.zeros((80, 300, 3), dtype=np.uint8)
    f1[10:40, 20:100] = 255
    f2 = f1.copy()  # identical frame -> should skip OCR
    f3 = np.zeros((80, 300, 3), dtype=np.uint8)
    f3[10:40, 20:200] = 255  # changed frame, nearly identical OCR text -> skip translate
    f4 = np.zeros((80, 300, 3), dtype=np.uint8)
    f4[20:70, 40:260] = 180  # changed frame, new text -> translate

    capturer = _FakeCapturer([f1, f2, f3, f4])
    ocr = _FakeOCR(["Hello world.", "Hello world!", "New subtitle line"])
    translator = _FakeTranslator()
    results: list[SubtitleResult] = []

    cfg = AppConfig(region=Region(0, 0, 300, 80), target_lang="vi", similarity_threshold=0.88)
    pipeline = SubtitlePipeline(config=cfg, on_result=results.append)

    assert pipeline.process_once(capturer, ocr, translator) is not None  # f1
    assert pipeline.process_once(capturer, ocr, translator) is None  # f2 skipped by diff
    assert pipeline.process_once(capturer, ocr, translator) is None  # f3 skipped by similarity
    assert pipeline.process_once(capturer, ocr, translator) is not None  # f4 translated

    assert ocr.calls == 3
    assert translator.calls == 2
    assert len(results) == 2
    assert results[0].translated_text == "vi:Hello world."
    assert results[1].translated_text == "vi:New subtitle line"
