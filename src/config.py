"""Configuration management for Screen Subtitle Translator."""

from __future__ import annotations

import json
from dataclasses import asdict, dataclass, field
from pathlib import Path
from typing import Any

DEFAULT_CONFIG_PATH = Path(__file__).resolve().parent.parent / "config.json"


@dataclass
class Region:
    """Screen capture bounding box in physical/screen pixels."""

    x: int = 200
    y: int = 750
    width: int = 1000
    height: int = 160

    def to_bbox(self) -> tuple[int, int, int, int]:
        """Return (left, top, right, bottom) tuple."""
        return (self.x, self.y, self.x + self.width, self.y + self.height)

    def is_valid(self) -> bool:
        return self.width >= 20 and self.height >= 20


@dataclass
class AppConfig:
    """Persistent application configuration."""

    # Capture & Pipeline
    region: Region = field(default_factory=Region)
    capture_interval_ms: int = 250
    diff_threshold: float = 0.025  # Mean normalized pixel diff (0..1) to trigger OCR
    similarity_threshold: float = 0.88  # Skip re-translation if OCR text is nearly identical

    # OCR
    ocr_engine: str = "easyocr"  # "easyocr" or "tesseract"
    ocr_languages: list[str] = field(default_factory=lambda: ["en"])
    ocr_gpu: bool = False
    ocr_preprocess: bool = True
    ocr_min_confidence: float = 0.35

    # Translation
    translator_provider: str = "google"  # "google", "openai", "libretranslate"
    source_lang: str = "auto"
    target_lang: str = "vi"
    openai_api_key: str = ""
    openai_base_url: str = "https://api.openai.com/v1"
    openai_model: str = "gpt-4o-mini"
    libretranslate_url: str = "https://libretranslate.com/translate"
    libretranslate_api_key: str = ""

    # Subtitle Overlay UI
    overlay_x: int = 200
    overlay_y: int = 860
    overlay_width: int = 1000
    overlay_font_family: str = "Segoe UI"
    overlay_font_size: int = 20
    overlay_text_color: str = "#FFFFFF"
    overlay_bg_color: str = "#111827"
    overlay_opacity: float = 0.82
    show_original_text: bool = True

    def save(self, path: Path = DEFAULT_CONFIG_PATH) -> None:
        """Persist configuration to JSON file."""
        data = asdict(self)
        path.write_text(json.dumps(data, indent=2, ensure_ascii=False), encoding="utf-8")

    @classmethod
    def load(cls, path: Path = DEFAULT_CONFIG_PATH) -> AppConfig:
        """Load configuration from JSON file, falling back to defaults."""
        if not path.exists():
            return cls()
        try:
            raw: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            return cls()

        region_raw = raw.pop("region", {})
        region = Region(
            x=int(region_raw.get("x", 200)),
            y=int(region_raw.get("y", 750)),
            width=int(region_raw.get("width", 1000)),
            height=int(region_raw.get("height", 160)),
        )
        valid_fields = {f.name for f in cls.__dataclass_fields__.values()} - {"region"}
        filtered = {k: v for k, v in raw.items() if k in valid_fields}
        return cls(region=region, **filtered)
