"""Fullscreen drag-to-select overlay for choosing the subtitle capture region."""

from __future__ import annotations

import tkinter as tk
from typing import Callable, Optional

from src.config import Region


class RegionSelector:
    """Modal fullscreen overlay that lets the user drag a bounding box."""

    def __init__(
        self,
        parent: tk.Misc,
        on_selected: Callable[[Region], None],
        on_cancel: Optional[Callable[[], None]] = None,
    ) -> None:
        self.parent = parent
        self.on_selected = on_selected
        self.on_cancel = on_cancel

        self._start_x = 0
        self._start_y = 0
        self._rect_id: Optional[int] = None
        self._label_id: Optional[int] = None

        self._win = tk.Toplevel(parent)
        self._win.overrideredirect(True)
        self._win.attributes("-topmost", True)
        self._win.attributes("-alpha", 0.30)
        self._win.configure(bg="#000000", cursor="crosshair")

        screen_w = self._win.winfo_screenwidth()
        screen_h = self._win.winfo_screenheight()
        self._win.geometry(f"{screen_w}x{screen_h}+0+0")

        self._canvas = tk.Canvas(
            self._win,
            bg="#000000",
            highlightthickness=0,
            cursor="crosshair",
        )
        self._canvas.pack(fill=tk.BOTH, expand=True)

        self._canvas.create_text(
            screen_w // 2,
            40,
            text="Kéo chuột để chọn vùng phụ đề  •  Nhấn ESC để hủy",
            fill="#FACC15",
            font=("Segoe UI", 16, "bold"),
        )

        self._canvas.bind("<ButtonPress-1>", self._on_press)
        self._canvas.bind("<B1-Motion>", self._on_drag)
        self._canvas.bind("<ButtonRelease-1>", self._on_release)
        self._win.bind("<Escape>", self._cancel)
        self._win.focus_force()

    def _on_press(self, event: tk.Event) -> None:
        self._start_x = event.x
        self._start_y = event.y
        if self._rect_id is not None:
            self._canvas.delete(self._rect_id)
        if self._label_id is not None:
            self._canvas.delete(self._label_id)
        self._rect_id = self._canvas.create_rectangle(
            self._start_x,
            self._start_y,
            self._start_x,
            self._start_y,
            outline="#22D3EE",
            width=3,
            fill="#0EA5E9",
            stipple="gray25",
        )
        self._label_id = self._canvas.create_text(
            self._start_x,
            max(16, self._start_y - 16),
            text="0 x 0",
            fill="#FFFFFF",
            font=("Segoe UI", 11, "bold"),
            anchor="sw",
        )

    def _on_drag(self, event: tk.Event) -> None:
        if self._rect_id is None:
            return
        x1, y1 = min(self._start_x, event.x), min(self._start_y, event.y)
        x2, y2 = max(self._start_x, event.x), max(self._start_y, event.y)
        self._canvas.coords(self._rect_id, x1, y1, x2, y2)
        if self._label_id is not None:
            self._canvas.coords(self._label_id, x1, max(20, y1 - 8))
            self._canvas.itemconfigure(self._label_id, text=f"{x2 - x1} x {y2 - y1}")

    def _on_release(self, event: tk.Event) -> None:
        x1, y1 = min(self._start_x, event.x), min(self._start_y, event.y)
        x2, y2 = max(self._start_x, event.x), max(self._start_y, event.y)
        region = Region(x=int(x1), y=int(y1), width=int(x2 - x1), height=int(y2 - y1))
        self._win.destroy()
        if region.is_valid():
            self.on_selected(region)
        elif self.on_cancel:
            self.on_cancel()

    def _cancel(self, _event: Optional[tk.Event] = None) -> None:
        self._win.destroy()
        if self.on_cancel:
            self.on_cancel()
