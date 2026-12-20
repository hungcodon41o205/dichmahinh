"""OCR engines and image preprocessing for subtitle recognition."""

from __future__ import annotations

import re
from abc import ABC, abstractmethod
from typing import Sequence

import cv2
import numpy as np

# Mapping from common ISO 639-1 codes to Tesseract traineddata codes
_TESSERACT_LANG_MAP: dict[str, str] = {
    "en": "eng",
    "vi": "vie",
    "ja": "jpn",
    "ko": "kor",
    "zh": "chi_sim",
    "zh-cn": "chi_sim",
    "zh-tw": "chi_tra",
    "fr": "fra",
    "de": "deu",
    "es": "spa",
    "ru": "rus",
    "th": "tha",
}

# Mapping from common codes to EasyOCR codes
_EASYOCR_LANG_MAP: dict[str, str] = {
    "zh": "ch_sim",
    "zh-cn": "ch_sim",
    "zh-tw": "ch_tra",
}


def preprocess_subtitle_image(frame_bgr: np.ndarray) -> np.ndarray:
    """Enhance subtitle contrast and upscale only very small regions for fast, accurate OCR."""
    h, w = frame_bgr.shape[:2]
    img = frame_bgr
    if h < 50:
        scale = 2.0
        img = cv2.resize(
            img,
            (max(1, int(w * scale)), max(1, int(h * scale))),
            interpolation=cv2.INTER_CUBIC,
        )

    # Apply CLAHE on luminance channel to separate text from busy backgrounds
    lab = cv2.cvtColor(img, cv2.COLOR_BGR2LAB)
    l_ch, a_ch, b_ch = cv2.split(lab)
    clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
    l_enhanced = clahe.apply(l_ch)
    merged = cv2.merge((l_enhanced, a_ch, b_ch))
    return cv2.cvtColor(merged, cv2.COLOR_LAB2BGR)


def normalize_ocr_text(text: str) -> str:
    """Normalize whitespace and strip stray artifacts from OCR output."""
    lines = [re.sub(r"\s+", " ", line).strip() for line in text.splitlines()]
    return "\n".join(line for line in lines if line)


class BaseOCREngine(ABC):
    """Abstract interface for OCR backends."""

    def warmup(self) -> None:
        """Optional pre-initialization hook to avoid first-frame delay."""

    @abstractmethod
    def recognize(self, frame_bgr: np.ndarray) -> str:
        """Extract text from a BGR image."""


class EasyOCREngine(BaseOCREngine):
    """EasyOCR-based subtitle recognizer with lazy model initialization."""

    def __init__(
        self,
        languages: Sequence[str] = ("en",),
        gpu: bool = False,
        min_confidence: float = 0.35,
        preprocess: bool = True,
    ) -> None:
        self.languages = [_EASYOCR_LANG_MAP.get(lang.lower(), lang.lower()) for lang in languages]
        self.gpu = gpu
        self.min_confidence = min_confidence
        self.preprocess = preprocess
        self._reader = None

    def _get_reader(self):
        if self._reader is None:
            import easyocr  # lazy import so UI opens immediately

            self._reader = easyocr.Reader(self.languages, gpu=self.gpu, verbose=False)
        return self._reader

    def warmup(self) -> None:
        self._get_reader()

    def recognize(self, frame_bgr: np.ndarray) -> str:
        img = preprocess_subtitle_image(frame_bgr) if self.preprocess else frame_bgr
        rgb = cv2.cvtColor(img, cv2.COLOR_BGR2RGB)
        reader = self._get_reader()
        results = reader.readtext(
            rgb,
            detail=1,
            paragraph=False,
            canvas_size=960,
            mag_ratio=1.0,
        )

        # Sort detections top-to-bottom (bucketed by line height), then left-to-right
        filtered = [
            (bbox, text, conf)
            for bbox, text, conf in results
            if conf >= self.min_confidence and text.strip()
        ]
        if not filtered:
            return ""

        filtered.sort(key=lambda item: (round(item[0][0][1] / 18), item[0][0][0]))
        joined = " ".join(item[1].strip() for item in filtered)
        return normalize_ocr_text(joined)


class TesseractOCREngine(BaseOCREngine):
    """Tesseract OCR backend via pytesseract."""

    def __init__(
        self,
        languages: Sequence[str] = ("en",),
        preprocess: bool = True,
    ) -> None:
        mapped = [_TESSERACT_LANG_MAP.get(lang.lower(), lang.lower()) for lang in languages]
        self.lang_str = "+".join(mapped) if mapped else "eng"
        self.preprocess = preprocess

    def recognize(self, frame_bgr: np.ndarray) -> str:
        import pytesseract

        img = preprocess_subtitle_image(frame_bgr) if self.preprocess else frame_bgr
        gray = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY)
        text = pytesseract.image_to_string(gray, lang=self.lang_str, config="--psm 6")
        return normalize_ocr_text(text)


def create_ocr_engine(
    engine_name: str,
    languages: Sequence[str],
    gpu: bool = False,
    min_confidence: float = 0.35,
    preprocess: bool = True,
) -> BaseOCREngine:
    """Factory for creating the configured OCR engine."""
    name = engine_name.strip().lower()
    if name == "tesseract":
        return TesseractOCREngine(languages=languages, preprocess=preprocess)
    return EasyOCREngine(
        languages=languages,
        gpu=gpu,
        min_confidence=min_confidence,
        preprocess=preprocess,
    )
