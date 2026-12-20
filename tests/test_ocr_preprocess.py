"""Tests for OCR image preprocessing and text normalization."""

import numpy as np

from src.ocr_engine import normalize_ocr_text, preprocess_subtitle_image


def test_preprocess_upscales_small_subtitle_region():
    small_img = np.zeros((40, 200, 3), dtype=np.uint8)
    processed = preprocess_subtitle_image(small_img)
    assert processed.shape[0] == 80
    assert processed.shape[1] == 400
    assert processed.shape[2] == 3


def test_normalize_ocr_text():
    raw = "  Hello   world \n\n   this   is   a test  \n  "
    assert normalize_ocr_text(raw) == "Hello world\nthis is a test"
