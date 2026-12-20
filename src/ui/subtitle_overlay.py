"""Always-on-top translucent floating subtitle display window."""

from __future__ import annotations

import tkinter as tk
from typing import Callable, Optional

from src.config import AppConfig


class SubtitleOverlay:
    """Draggable, resizable always-on-top subtitle overlay."""

    def __init__(
        self,
        parent: tk.Misc,
        config: AppConfig,
        on_geometry_change: Optional[Callable[[int, int, int], None]] = None,
    ) -> None:
        self.config = config
        self.on_geometry_change = on_geometry_change
        self._drag_x = 0
        self._drag_y = 0
        self._resize_start_x = 0
        self._resize_start_w = config.overlay_width
        self._visible = True

        self._win = tk.Toplevel(parent)
        self._win.overrideredirect(True)
        self._win.attributes("-topmost", True)
        self._win.attributes("-alpha", config.overlay_opacity)
        self._win.configure(bg=config.overlay_bg_color)
        self._win.geometry(f"{config.overlay_width}x110+{config.overlay_x}+{config.overlay_y}")

        self._container = tk.Frame(
            self._win,
            bg=config.overlay_bg_color,
            padx=16,
            pady=10,
            highlightbackground="#374151",
            highlightthickness=1,
        )
        self._container.pack(fill=tk.BOTH, expand=True)

        self._orig_label = tk.Label(
            self._container,
            text="",
            fg="#9CA3AF",
            bg=config.overlay_bg_color,
            font=(config.overlay_font_family, max(10, config.overlay_font_size - 6)),
            wraplength=max(200, config.overlay_width - 40),
            justify=tk.CENTER,
        )
        if config.show_original_text:
            self._orig_label.pack(fill=tk.X, pady=(0, 4))

        self._trans_label = tk.Label(
            self._container,
            text="Sẵn sàng dịch phụ đề màn hình...",
            fg=config.overlay_text_color,
            bg=config.overlay_bg_color,
            font=(config.overlay_font_family, config.overlay_font_size, "bold"),
            wraplength=max(200, config.overlay_width - 40),
            justify=tk.CENTER,
        )
        self._trans_label.pack(fill=tk.BOTH, expand=True)

        # Subtle bottom-right width resize grip
        self._grip = tk.Label(
            self._win,
            text="◢",
            fg="#6B7280",
            bg=config.overlay_bg_color,
            cursor="size_we",
            font=("Segoe UI", 9),
        )
        self._grip.place(relx=1.0, rely=1.0, anchor="se")

        for widget in (self._win, self._container, self._orig_label, self._trans_label):
            widget.bind("<ButtonPress-1>", self._start_move)
            widget.bind("<B1-Motion>", self._on_move)
            widget.bind("<ButtonRelease-1>", self._end_move)

        self._grip.bind("<ButtonPress-1>", self._start_resize)
        self._grip.bind("<B1-Motion>", self._on_resize)
        self._grip.bind("<ButtonRelease-1>", self._end_move)

    def _start_move(self, event: tk.Event) -> None:
        self._drag_x = event.x_root - self._win.winfo_x()
        self._drag_y = event.y_root - self._win.winfo_y()

    def _on_move(self, event: tk.Event) -> None:
        new_x = event.x_root - self._drag_x
        new_y = event.y_root - self._drag_y
        self._win.geometry(f"+{new_x}+{new_y}")

    def _start_resize(self, event: tk.Event) -> None:
        self._resize_start_x = event.x_root
        self._resize_start_w = self._win.winfo_width()

    def _on_resize(self, event: tk.Event) -> None:
        delta = event.x_root - self._resize_start_x
        new_w = max(300, self._resize_start_w + delta)
        self._win.geometry(f"{new_w}x{self._win.winfo_height()}")
        wrap = max(200, new_w - 40)
        self._orig_label.configure(wraplength=wrap)
        self._trans_label.configure(wraplength=wrap)

    def _end_move(self, _event: tk.Event) -> None:
        if self.on_geometry_change:
            self.on_geometry_change(
                self._win.winfo_x(),
                self._win.winfo_y(),
                self._win.winfo_width(),
            )

    def update_subtitle(self, original: str, translated: str) -> None:
        """Update displayed original and translated subtitle text."""
        self._orig_label.configure(text=original)
        self._trans_label.configure(text=translated)
        self._win.update_idletasks()
        req_h = max(72, self._container.winfo_reqheight() + 4)
        self._win.geometry(f"{self._win.winfo_width()}x{req_h}")

    def apply_style(self, config: AppConfig) -> None:
        """Apply updated font size, opacity, and original-text visibility."""
        self.config = config
        self._win.attributes("-alpha", config.overlay_opacity)
        self._orig_label.configure(
            font=(config.overlay_font_family, max(10, config.overlay_font_size - 6)),
        )
        self._trans_label.configure(
            font=(config.overlay_font_family, config.overlay_font_size, "bold"),
        )
        if config.show_original_text:
            if not self._orig_label.winfo_ismapped():
                self._orig_label.pack(fill=tk.X, pady=(0, 4), before=self._trans_label)
        else:
            self._orig_label.pack_forget()

    def toggle_visibility(self) -> bool:
        if self._visible:
            self._win.withdraw()
            self._visible = False
        else:
            self._win.deiconify()
            self._win.attributes("-topmost", True)
            self._visible = True
        return self._visible

    def destroy(self) -> None:
        self._win.destroy()
