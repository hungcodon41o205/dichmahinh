"""Entry point for Screen Subtitle Translator."""

from __future__ import annotations

import tkinter as tk

from src.capture import enable_windows_dpi_awareness
from src.config import AppConfig
from src.ui.main_window import MainWindow


def main() -> None:
    enable_windows_dpi_awareness()
    config = AppConfig.load()
    root = tk.Tk()
    MainWindow(root, config)
    root.mainloop()


if __name__ == "__main__":
    main()
