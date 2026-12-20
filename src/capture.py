"""Screen capture and frame-change detection utilities."""

from __future__ import annotations

import ctypes
import sys
from typing import Optional

import cv2
import numpy as np
from PIL import ImageGrab

from src.config import Region

try:
    import mss  # type: ignore

    _HAS_MSS = True
except ImportError:
    _HAS_MSS = False


def enable_windows_dpi_awareness() -> None:
    """Enable per-monitor DPI awareness on Windows so screen coordinates align."""
    if sys.platform != "win32":
        return
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(2)  # PROCESS_PER_MONITOR_DPI_AWARE
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass


class ScreenCapturer:
    """Captures a rectangular region of the screen as a BGR numpy array."""

    def __init__(self) -> None:
        self._sct = mss.mss() if _HAS_MSS else None

    def capture(self, region: Region) -> np.ndarray:
        """Capture `region` and return an RGB/BGR OpenCV-compatible numpy array (BGR)."""
        if not region.is_valid():
            raise ValueError(f"Invalid capture region: {region}")

        if self._sct is not None:
            monitor = {
                "left": int(region.x),
                "top": int(region.y),
                "width": int(region.width),
                "height": int(region.height),
            }
            shot = self._sct.grab(monitor)
            # mss returns BGRA; drop alpha channel
            frame = np.asarray(shot, dtype=np.uint8)
            return frame[:, :, :3].copy()

        # Fallback: PIL ImageGrab (supports multi-monitor on Windows via all_screens=True)
        bbox = region.to_bbox()
        img = ImageGrab.grab(bbox=bbox, all_screens=True)
        rgb = np.asarray(img, dtype=np.uint8)
        return cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)

    def close(self) -> None:
        if self._sct is not None:
            try:
                self._sct.close()
            except Exception:
                pass
            self._sct = None


class FrameChangeDetector:
    """Detects whether a captured subtitle frame has changed significantly."""

    def __init__(self, diff_threshold: float = 0.025) -> None:
        self.diff_threshold = diff_threshold
        self._prev_gray: Optional[np.ndarray] = None

    def reset(self) -> None:
        self._prev_gray = None

    def compute_diff(self, frame_bgr: np.ndarray) -> float:
        """Return normalized mean absolute pixel difference in [0.0, 1.0]."""
        gray = cv2.cvtColor(frame_bgr, cv2.COLOR_BGR2GRAY)
        # Downscale slightly to reduce noise and speed up comparison
        h, w = gray.shape[:2]
        if w > 320:
            scale = 320.0 / w
            gray = cv2.resize(
                gray,
                (320, max(1, int(h * scale))),
                interpolation=cv2.INTER_AREA,
            )

        if self._prev_gray is None or self._prev_gray.shape != gray.shape:
            self._prev_gray = gray
            return 1.0

        diff = cv2.absdiff(self._prev_gray, gray)
        score = float(np.mean(diff)) / 255.0
        self._prev_gray = gray
        return score

    def has_changed(self, frame_bgr: np.ndarray) -> bool:
        """Return True if the frame changed enough to warrant OCR."""
        return self.compute_diff(frame_bgr) >= self.diff_threshold
