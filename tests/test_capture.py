"""Tests for FrameChangeDetector and Region."""

import numpy as np

from src.capture import FrameChangeDetector
from src.config import Region


def test_region_validation():
    assert Region(0, 0, 100, 50).is_valid()
    assert not Region(0, 0, 10, 50).is_valid()
    assert Region(10, 20, 100, 40).to_bbox() == (10, 20, 110, 60)


def test_frame_change_detector_skips_identical_frames():
    detector = FrameChangeDetector(diff_threshold=0.02)
    frame1 = np.zeros((100, 400, 3), dtype=np.uint8)
    frame2 = np.zeros((100, 400, 3), dtype=np.uint8)

    assert detector.has_changed(frame1) is True  # first frame always triggers
    assert detector.has_changed(frame2) is False  # identical frame skipped


def test_frame_change_detector_detects_new_subtitle():
    detector = FrameChangeDetector(diff_threshold=0.02)
    frame1 = np.zeros((100, 400, 3), dtype=np.uint8)
    frame2 = np.zeros((100, 400, 3), dtype=np.uint8)
    frame2[20:80, 50:350] = 255  # bright subtitle block

    assert detector.has_changed(frame1) is True
    assert detector.has_changed(frame2) is True
