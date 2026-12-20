"""Main control panel window for Screen Subtitle Translator."""

from __future__ import annotations

import queue
import time
import tkinter as tk
from tkinter import messagebox, scrolledtext, ttk
from typing import Any, Optional

from src.config import AppConfig, Region
from src.pipeline import SubtitlePipeline, SubtitleResult
from src.ui.region_selector import RegionSelector
from src.ui.subtitle_overlay import SubtitleOverlay

OCR_LANG_CHOICES = [
    "en",
    "ja",
    "ko",
    "zh",
    "zh-tw",
    "fr",
    "de",
    "es",
    "ru",
    "th",
    "vi",
    "id",
    "pt",
    "it",
]

LANGUAGE_LABELS: dict[str, str] = {
    "auto": "Tự động nhận diện",
    "vi": "Tiếng Việt",
    "en": "Tiếng Anh",
    "ja": "Tiếng Nhật",
    "ko": "Tiếng Hàn",
    "zh-CN": "Tiếng Trung (Giản thể)",
    "zh-TW": "Tiếng Trung (Phồn thể)",
    "fr": "Tiếng Pháp",
    "de": "Tiếng Đức",
    "es": "Tiếng Tây Ban Nha",
    "ru": "Tiếng Nga",
    "th": "Tiếng Thái",
    "id": "Tiếng Indonesia",
    "pt": "Tiếng Bồ Đào Nha",
    "it": "Tiếng Ý",
    "ar": "Tiếng Ả Rập",
    "hi": "Tiếng Hindi",
}


def format_lang_option(code: str) -> str:
    """Format an ISO language code as 'Tên ngôn ngữ (code)' for display."""
    label = LANGUAGE_LABELS.get(code)
    return f"{label} ({code})" if label else code


def extract_lang_code(value: str) -> str:
    """Extract the language code from 'Tên ngôn ngữ (code)' or raw input."""
    text = value.strip()
    if text.endswith(")") and "(" in text:
        return text.rsplit("(", 1)[-1][:-1].strip()
    return text


SOURCE_LANG_CHOICES = [format_lang_option(code) for code in LANGUAGE_LABELS]
TARGET_LANG_CHOICES = [
    format_lang_option(code) for code in LANGUAGE_LABELS if code != "auto"
]


class MainWindow:
    """Primary application window managing settings, pipeline lifecycle, and history."""

    def __init__(self, root: tk.Tk, config: AppConfig) -> None:
        self.root = root
        self.config = config
        self._events: queue.Queue[tuple[str, Any]] = queue.Queue()
        self._pipeline: Optional[SubtitlePipeline] = None

        self.root.title("Dịch Phụ Đề Màn Hình (Screen Subtitle Translator)")
        self.root.geometry("840x680")
        self.root.minsize(780, 600)

        self._overlay = SubtitleOverlay(
            self.root,
            self.config,
            on_geometry_change=self._on_overlay_geometry_change,
        )

        self._build_vars()
        self._build_ui()
        self._update_provider_fields()

        self.root.protocol("WM_DELETE_WINDOW", self._on_close)
        self.root.after(50, self._poll_events)

    def _build_vars(self) -> None:
        self.var_region = tk.StringVar(value=self._format_region(self.config.region))
        self.var_ocr_lang = tk.StringVar(
            value=self.config.ocr_languages[0] if self.config.ocr_languages else "en"
        )
        self.var_source_lang = tk.StringVar(value=format_lang_option(self.config.source_lang))
        self.var_target_lang = tk.StringVar(value=format_lang_option(self.config.target_lang))
        self.var_ocr_engine = tk.StringVar(value=self.config.ocr_engine)
        self.var_ocr_gpu = tk.BooleanVar(value=self.config.ocr_gpu)
        self.var_ocr_preprocess = tk.BooleanVar(value=self.config.ocr_preprocess)
        self.var_provider = tk.StringVar(value=self.config.translator_provider)

        self.var_openai_key = tk.StringVar(value=self.config.openai_api_key)
        self.var_openai_url = tk.StringVar(value=self.config.openai_base_url)
        self.var_openai_model = tk.StringVar(value=self.config.openai_model)
        self.var_libre_url = tk.StringVar(value=self.config.libretranslate_url)

        self.var_interval = tk.IntVar(value=self.config.capture_interval_ms)
        self.var_font_size = tk.IntVar(value=self.config.overlay_font_size)
        self.var_opacity = tk.DoubleVar(value=self.config.overlay_opacity)
        self.var_show_orig = tk.BooleanVar(value=self.config.show_original_text)
        self.var_status = tk.StringVar(value="Trạng thái: Sẵn sàng")

    def _build_ui(self) -> None:
        pad = {"padx": 10, "pady": 6}
        container = ttk.Frame(self.root, padding=10)
        container.pack(fill=tk.BOTH, expand=True)

        # 1. Region Section
        reg_frame = ttk.LabelFrame(container, text="1. Vùng quét phụ đề trên màn hình", padding=8)
        reg_frame.pack(fill=tk.X, **pad)

        ttk.Label(reg_frame, textvariable=self.var_region, font=("Consolas", 10)).pack(
            side=tk.LEFT, padx=(0, 12)
        )
        ttk.Button(reg_frame, text="Chọn vùng phụ đề", command=self._select_region).pack(
            side=tk.RIGHT
        )

        # 2. OCR & Translation Section
        cfg_frame = ttk.LabelFrame(container, text="2. Cấu hình OCR & Dịch thuật", padding=8)
        cfg_frame.pack(fill=tk.X, **pad)

        row1 = ttk.Frame(cfg_frame)
        row1.pack(fill=tk.X, pady=3)
        ttk.Label(row1, text="Ngôn ngữ OCR:").pack(side=tk.LEFT)
        ttk.Combobox(
            row1, textvariable=self.var_ocr_lang, values=OCR_LANG_CHOICES, width=7, state="readonly"
        ).pack(side=tk.LEFT, padx=(6, 12))

        ttk.Label(row1, text="Ngôn ngữ nguồn:").pack(side=tk.LEFT)
        ttk.Combobox(
            row1,
            textvariable=self.var_source_lang,
            values=SOURCE_LANG_CHOICES,
            width=22,
        ).pack(side=tk.LEFT, padx=(6, 12))

        ttk.Label(row1, text="Dịch sang:").pack(side=tk.LEFT)
        ttk.Combobox(
            row1,
            textvariable=self.var_target_lang,
            values=TARGET_LANG_CHOICES,
            width=22,
        ).pack(side=tk.LEFT, padx=(6, 0))

        row2 = ttk.Frame(cfg_frame)
        row2.pack(fill=tk.X, pady=3)
        ttk.Label(row2, text="Bộ OCR:").pack(side=tk.LEFT)
        ttk.Combobox(
            row2,
            textvariable=self.var_ocr_engine,
            values=["easyocr", "tesseract"],
            width=10,
            state="readonly",
        ).pack(side=tk.LEFT, padx=(6, 14))

        ttk.Label(row2, text="Dịch bằng:").pack(side=tk.LEFT)
        provider_cb = ttk.Combobox(
            row2,
            textvariable=self.var_provider,
            values=["google", "openai", "libretranslate"],
            width=14,
            state="readonly",
        )
        provider_cb.pack(side=tk.LEFT, padx=(6, 16))
        provider_cb.bind("<<ComboboxSelected>>", lambda _e: self._update_provider_fields())

        ttk.Checkbutton(row2, text="Dùng GPU (EasyOCR)", variable=self.var_ocr_gpu).pack(
            side=tk.LEFT, padx=(0, 12)
        )
        ttk.Checkbutton(row2, text="Tiền xử lý ảnh", variable=self.var_ocr_preprocess).pack(
            side=tk.LEFT
        )

        # Conditional Provider Settings Frame
        self._provider_frame = ttk.Frame(cfg_frame)
        self._provider_frame.pack(fill=tk.X, pady=(4, 0))

        # 3. Overlay & Performance Section
        ui_frame = ttk.LabelFrame(container, text="3. Hiển thị & Hiệu năng", padding=8)
        ui_frame.pack(fill=tk.X, **pad)

        ttk.Label(ui_frame, text="Chu kỳ quét (ms):").grid(row=0, column=0, sticky="w")
        ttk.Spinbox(ui_frame, from_=200, to=3000, increment=100, textvariable=self.var_interval, width=7).grid(
            row=0, column=1, padx=(6, 16), sticky="w"
        )

        ttk.Label(ui_frame, text="Cỡ chữ:").grid(row=0, column=2, sticky="w")
        ttk.Spinbox(
            ui_frame,
            from_=12,
            to=42,
            increment=1,
            textvariable=self.var_font_size,
            width=5,
            command=self._apply_overlay_style,
        ).grid(row=0, column=3, padx=(6, 16), sticky="w")

        ttk.Label(ui_frame, text="Độ mờ nền:").grid(row=0, column=4, sticky="w")
        ttk.Scale(
            ui_frame,
            from_=0.3,
            to=1.0,
            variable=self.var_opacity,
            command=lambda _v: self._apply_overlay_style(),
            length=110,
        ).grid(row=0, column=5, padx=(6, 16), sticky="w")

        ttk.Checkbutton(
            ui_frame,
            text="Hiện chữ gốc",
            variable=self.var_show_orig,
            command=self._apply_overlay_style,
        ).grid(row=0, column=6, sticky="w")

        # 4. Action Buttons
        btn_frame = ttk.Frame(container)
        btn_frame.pack(fill=tk.X, **pad)

        self.btn_start = ttk.Button(btn_frame, text="▶ Bắt đầu dịch", command=self._toggle_start)
        self.btn_start.pack(side=tk.LEFT, padx=(0, 8))

        self.btn_pause = ttk.Button(
            btn_frame, text="⏸ Tạm dừng", command=self._toggle_pause, state=tk.DISABLED
        )
        self.btn_pause.pack(side=tk.LEFT, padx=(0, 8))

        ttk.Button(btn_frame, text="Hiện/Ẩn phụ đề nổi", command=self._overlay.toggle_visibility).pack(
            side=tk.LEFT, padx=(0, 8)
        )
        ttk.Button(btn_frame, text="Lưu cấu hình", command=self._save_config).pack(side=tk.LEFT)

        status_frame = ttk.Frame(container)
        status_frame.pack(fill=tk.X, padx=10, pady=(0, 4))
        ttk.Label(
            status_frame,
            textvariable=self.var_status,
            foreground="#2563EB",
            wraplength=780,
            justify=tk.LEFT,
        ).pack(anchor="w")

        # 5. History Log
        hist_frame = ttk.LabelFrame(container, text="4. Lịch sử phụ đề đã dịch", padding=8)
        hist_frame.pack(fill=tk.BOTH, expand=True, **pad)

        self.history_text = scrolledtext.ScrolledText(
            hist_frame, wrap=tk.WORD, height=12, font=("Segoe UI", 10), state=tk.DISABLED
        )
        self.history_text.pack(fill=tk.BOTH, expand=True)

        ttk.Button(hist_frame, text="Xóa lịch sử", command=self._clear_history).pack(
            anchor="e", pady=(6, 0)
        )

    def _update_provider_fields(self) -> None:
        for child in self._provider_frame.winfo_children():
            child.destroy()

        provider = self.var_provider.get()
        if provider == "openai":
            ttk.Label(self._provider_frame, text="API Key:").grid(row=0, column=0, sticky="w")
            ttk.Entry(self._provider_frame, textvariable=self.var_openai_key, show="*", width=26).grid(
                row=0, column=1, padx=(4, 12), sticky="w"
            )
            ttk.Label(self._provider_frame, text="Model:").grid(row=0, column=2, sticky="w")
            ttk.Entry(self._provider_frame, textvariable=self.var_openai_model, width=16).grid(
                row=0, column=3, padx=(4, 12), sticky="w"
            )
            ttk.Label(self._provider_frame, text="Base URL:").grid(row=1, column=0, sticky="w", pady=(4, 0))
            ttk.Entry(self._provider_frame, textvariable=self.var_openai_url, width=48).grid(
                row=1, column=1, columnspan=3, padx=(4, 0), pady=(4, 0), sticky="w"
            )
        elif provider == "libretranslate":
            ttk.Label(self._provider_frame, text="LibreTranslate URL:").pack(side=tk.LEFT)
            ttk.Entry(self._provider_frame, textvariable=self.var_libre_url, width=48).pack(
                side=tk.LEFT, padx=6
            )

    @staticmethod
    def _format_region(region: Region) -> str:
        return f"X={region.x}, Y={region.y}, Rộng={region.width}, Cao={region.height}"

    def _select_region(self) -> None:
        self.root.iconify()

        def on_selected(region: Region) -> None:
            self.config.region = region
            self.var_region.set(self._format_region(region))
            self.root.deiconify()

        def on_cancel() -> None:
            self.root.deiconify()

        self.root.after(150, lambda: RegionSelector(self.root, on_selected, on_cancel))

    def _sync_vars_to_config(self) -> None:
        self.config.ocr_languages = [self.var_ocr_lang.get()]
        self.config.source_lang = extract_lang_code(self.var_source_lang.get()) or "auto"
        self.config.target_lang = extract_lang_code(self.var_target_lang.get()) or "vi"
        self.config.ocr_engine = self.var_ocr_engine.get()
        self.config.ocr_gpu = self.var_ocr_gpu.get()
        self.config.ocr_preprocess = self.var_ocr_preprocess.get()
        self.config.translator_provider = self.var_provider.get()
        self.config.openai_api_key = self.var_openai_key.get()
        self.config.openai_base_url = self.var_openai_url.get()
        self.config.openai_model = self.var_openai_model.get()
        self.config.libretranslate_url = self.var_libre_url.get()
        self.config.capture_interval_ms = max(200, int(self.var_interval.get()))
        self.config.overlay_font_size = int(self.var_font_size.get())
        self.config.overlay_opacity = round(float(self.var_opacity.get()), 2)
        self.config.show_original_text = bool(self.var_show_orig.get())

    def _apply_overlay_style(self) -> None:
        self._sync_vars_to_config()
        self._overlay.apply_style(self.config)

    def _on_overlay_geometry_change(self, x: int, y: int, width: int) -> None:
        self.config.overlay_x = x
        self.config.overlay_y = y
        self.config.overlay_width = width

    def _save_config(self) -> None:
        self._sync_vars_to_config()
        self.config.save()
        self.var_status.set("Trạng thái: Đã lưu cấu hình")

    def _toggle_start(self) -> None:
        if self._pipeline is not None and self._pipeline.is_running:
            self._pipeline.stop()
            self._pipeline = None
            self.btn_start.configure(text="▶ Bắt đầu dịch")
            self.btn_pause.configure(text="⏸ Tạm dừng", state=tk.DISABLED)
            return

        self._sync_vars_to_config()
        if not self.config.region.is_valid():
            messagebox.showwarning("Vùng chưa hợp lệ", "Vui lòng chọn vùng phụ đề hợp lệ trước.")
            return

        self._pipeline = SubtitlePipeline(
            config=self.config,
            on_result=lambda res: self._events.put(("result", res)),
            on_status=lambda msg: self._events.put(("status", msg)),
            on_error=lambda err: self._events.put(("error", err)),
        )
        self._pipeline.start()
        self.btn_start.configure(text="⏹ Dừng")
        self.btn_pause.configure(text="⏸ Tạm dừng", state=tk.NORMAL)

    def _toggle_pause(self) -> None:
        if self._pipeline is None:
            return
        paused = self._pipeline.toggle_pause()
        self.btn_pause.configure(text="▶ Tiếp tục" if paused else "⏸ Tạm dừng")

    def _append_history(self, res: SubtitleResult) -> None:
        if not res.original_text:
            return
        ts = time.strftime("%H:%M:%S", time.localtime(res.timestamp))
        entry = (
            f"[{ts}] ({res.ocr_ms:.0f}ms OCR | {res.translate_ms:.0f}ms Dịch)\n"
            f"  Gốc:  {res.original_text}\n"
            f"  Dịch: {res.translated_text}\n\n"
        )
        self.history_text.configure(state=tk.NORMAL)
        self.history_text.insert(tk.END, entry)
        self.history_text.see(tk.END)
        self.history_text.configure(state=tk.DISABLED)

    def _clear_history(self) -> None:
        self.history_text.configure(state=tk.NORMAL)
        self.history_text.delete("1.0", tk.END)
        self.history_text.configure(state=tk.DISABLED)

    def _poll_events(self) -> None:
        try:
            while True:
                kind, payload = self._events.get_nowait()
                if kind == "result":
                    res: SubtitleResult = payload
                    self._overlay.update_subtitle(res.original_text, res.translated_text)
                    self._append_history(res)
                elif kind == "status":
                    self.var_status.set(f"Trạng thái: {payload}")
                elif kind == "error":
                    self.var_status.set(f"Lỗi: {payload}")
        except queue.Empty:
            pass
        self.root.after(50, self._poll_events)

    def _on_close(self) -> None:
        if self._pipeline is not None:
            self._pipeline.stop()
        self._sync_vars_to_config()
        self.config.save()
        self._overlay.destroy()
        self.root.destroy()
