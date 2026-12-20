"""Background pipeline coordinating Capture -> FrameDiff -> OCR -> Translation."""

from __future__ import annotations

import threading
import time
from dataclasses import dataclass
from typing import Callable, Optional

from src.capture import FrameChangeDetector, ScreenCapturer
from src.config import AppConfig
from src.ocr_engine import BaseOCREngine, create_ocr_engine
from src.translator import BaseTranslator, TranslationCache, create_translator, text_similarity


@dataclass
class SubtitleResult:
    """Output emitted whenever a new or updated subtitle is recognized."""

    original_text: str
    translated_text: str
    ocr_ms: float
    translate_ms: float
    timestamp: float


class SubtitlePipeline:
    """Runs the screen subtitle translation loop in a background daemon thread."""

    def __init__(
        self,
        config: AppConfig,
        on_result: Callable[[SubtitleResult], None],
        on_status: Optional[Callable[[str], None]] = None,
        on_error: Optional[Callable[[str], None]] = None,
        capturer: Optional[ScreenCapturer] = None,
        ocr_engine: Optional[BaseOCREngine] = None,
        translator: Optional[BaseTranslator] = None,
    ) -> None:
        self.config = config
        self.on_result = on_result
        self.on_status = on_status
        self.on_error = on_error

        self._capturer = capturer
        self._ocr = ocr_engine
        self._translator = translator
        self._cache = TranslationCache()
        self._detector = FrameChangeDetector(diff_threshold=config.diff_threshold)

        self._stop_event = threading.Event()
        self._pause_event = threading.Event()
        self._thread: Optional[threading.Thread] = None
        self._last_ocr_text: str = ""

    @property
    def is_running(self) -> bool:
        return self._thread is not None and self._thread.is_alive()

    @property
    def is_paused(self) -> bool:
        return self._pause_event.is_set()

    def start(self) -> None:
        if self.is_running:
            return
        self._stop_event.clear()
        self._pause_event.clear()
        self._detector.reset()
        self._last_ocr_text = ""
        self._thread = threading.Thread(target=self._run_loop, name="SubtitlePipeline", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop_event.set()
        if self._thread is not None:
            self._thread.join(timeout=2.0)
            self._thread = None

    def toggle_pause(self) -> bool:
        if self._pause_event.is_set():
            self._pause_event.clear()
            self._emit_status("Đang chạy")
            return False
        self._pause_event.set()
        self._emit_status("Tạm dừng")
        return True

    def _emit_status(self, msg: str) -> None:
        if self.on_status:
            self.on_status(msg)

    def _emit_error(self, msg: str) -> None:
        if self.on_error:
            self.on_error(msg)

    def process_once(
        self,
        capturer: ScreenCapturer,
        ocr: BaseOCREngine,
        translator: BaseTranslator,
    ) -> Optional[SubtitleResult]:
        """Execute a single capture -> diff -> OCR -> translate step (testable)."""
        frame = capturer.capture(self.config.region)
        if not self._detector.has_changed(frame):
            return None

        t0 = time.perf_counter()
        raw_text = ocr.recognize(frame)
        ocr_ms = (time.perf_counter() - t0) * 1000.0

        if not raw_text:
            if self._last_ocr_text:
                self._last_ocr_text = ""
                res = SubtitleResult("", "", ocr_ms, 0.0, time.time())
                self.on_result(res)
                return res
            return None

        if text_similarity(raw_text, self._last_ocr_text) >= self.config.similarity_threshold:
            return None

        t1 = time.perf_counter()
        translated = translator.translate(
            raw_text,
            self.config.source_lang,
            self.config.target_lang,
        )
        translate_ms = (time.perf_counter() - t1) * 1000.0
        self._last_ocr_text = raw_text

        res = SubtitleResult(
            original_text=raw_text,
            translated_text=translated,
            ocr_ms=ocr_ms,
            translate_ms=translate_ms,
            timestamp=time.time(),
        )
        self.on_result(res)
        return res

    def _run_loop(self) -> None:
        own_capturer = self._capturer is None
        capturer = self._capturer or ScreenCapturer()
        ocr = self._ocr or create_ocr_engine(
            engine_name=self.config.ocr_engine,
            languages=self.config.ocr_languages,
            gpu=self.config.ocr_gpu,
            min_confidence=self.config.ocr_min_confidence,
            preprocess=self.config.ocr_preprocess,
        )
        own_translator = self._translator is None
        translator = self._translator or create_translator(self.config, cache=self._cache)

        self._emit_status("Đang khởi tạo OCR...")
        ocr.warmup()
        self._emit_status("Đang theo dõi phụ đề...")
        try:
            while not self._stop_event.is_set():
                if self._pause_event.is_set():
                    time.sleep(0.1)
                    continue

                loop_start = time.perf_counter()
                had_error = False
                try:
                    self.process_once(capturer, ocr, translator)
                except Exception as exc:
                    had_error = True
                    self._emit_error(f"Lỗi xử lý: {exc}")

                elapsed_ms = (time.perf_counter() - loop_start) * 1000.0
                if had_error:
                    sleep_s = 2.0
                else:
                    sleep_s = max(0.05, (self.config.capture_interval_ms - elapsed_ms) / 1000.0)
                self._stop_event.wait(timeout=sleep_s)
        finally:
            if own_capturer:
                capturer.close()
            if own_translator:
                translator.close()
            self._emit_status("Đã dừng")
