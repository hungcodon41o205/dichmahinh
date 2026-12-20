"""Translation providers and thread-safe LRU caching."""

from __future__ import annotations

import html
import re
import threading
import time
from abc import ABC, abstractmethod
from collections import OrderedDict
from difflib import SequenceMatcher
from typing import Optional

import httpx

from src.config import AppConfig


def text_similarity(a: str, b: str) -> float:
    """Return normalized similarity ratio in [0.0, 1.0] between two strings."""
    if not a and not b:
        return 1.0
    if not a or not b:
        return 0.0
    return SequenceMatcher(None, a.lower().strip(), b.lower().strip()).ratio()


class TranslationCache:
    """Thread-safe bounded LRU cache for translated subtitle lines."""

    def __init__(self, max_size: int = 512) -> None:
        self.max_size = max_size
        self._store: OrderedDict[tuple[str, str, str, str], str] = OrderedDict()
        self._lock = threading.Lock()

    def get(self, key: tuple[str, str, str, str]) -> Optional[str]:
        with self._lock:
            value = self._store.get(key)
            if value is not None:
                self._store.move_to_end(key)
            return value

    def put(self, key: tuple[str, str, str, str], value: str) -> None:
        with self._lock:
            self._store[key] = value
            self._store.move_to_end(key)
            while len(self._store) > self.max_size:
                self._store.popitem(last=False)

    def clear(self) -> None:
        with self._lock:
            self._store.clear()


class BaseTranslator(ABC):
    """Abstract interface for subtitle translation providers."""

    provider_name: str = "base"

    @abstractmethod
    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        """Translate `text` from `source_lang` to `target_lang`."""

    def close(self) -> None:
        """Release underlying HTTP resources if any."""


class GoogleWebTranslator(BaseTranslator):
    """Fast, zero-key translator with automatic fallback across free endpoints."""

    provider_name = "google"
    _GTX_ENDPOINT = "https://translate.googleapis.com/translate_a/single"
    _MOBILE_ENDPOINT = "https://translate.google.com/m"
    _MYMEMORY_ENDPOINT = "https://api.mymemory.translated.net/get"
    _MOBILE_RESULT_RE = re.compile(r'<div class="result-container">(.*?)</div>', re.DOTALL)

    def __init__(self, timeout: float = 8.0) -> None:
        self._gtx_cooldown_until: float = 0.0
        self._client = httpx.Client(
            timeout=timeout,
            headers={
                "User-Agent": (
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
                )
            },
            follow_redirects=True,
        )

    def _translate_gtx(self, text: str, sl: str, tl: str) -> str:
        resp = self._client.get(
            self._GTX_ENDPOINT,
            params={"client": "gtx", "sl": sl, "tl": tl, "dt": "t", "q": text},
        )
        resp.raise_for_status()
        payload = resp.json()
        if not isinstance(payload, list) or not payload or not isinstance(payload[0], list):
            return ""
        parts = [chunk[0] for chunk in payload[0] if isinstance(chunk, list) and chunk and chunk[0]]
        return "".join(parts).strip()

    def _translate_mobile(self, text: str, sl: str, tl: str) -> str:
        resp = self._client.get(
            self._MOBILE_ENDPOINT,
            params={"sl": sl, "tl": tl, "hl": tl, "q": text},
        )
        resp.raise_for_status()
        match = self._MOBILE_RESULT_RE.search(resp.text)
        if not match:
            return ""
        return html.unescape(match.group(1)).strip()

    def _translate_mymemory(self, text: str, sl: str, tl: str) -> str:
        src = "en" if sl == "auto" else sl
        resp = self._client.get(
            self._MYMEMORY_ENDPOINT,
            params={"q": text, "langpair": f"{src}|{tl}"},
        )
        resp.raise_for_status()
        data = resp.json()
        return str(data.get("responseData", {}).get("translatedText", "")).strip()

    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        if not text.strip():
            return ""
        sl = source_lang or "auto"
        tl = target_lang or "vi"
        if sl.lower() == tl.lower():
            return text

        endpoints = []
        if time.monotonic() >= self._gtx_cooldown_until:
            endpoints.append(("gtx", self._translate_gtx))
        endpoints.extend([("mobile", self._translate_mobile), ("mymemory", self._translate_mymemory)])

        last_exc: Optional[Exception] = None
        for name, fn in endpoints:
            try:
                result = fn(text, sl, tl)
                if result:
                    return result
            except httpx.HTTPStatusError as exc:
                if name == "gtx" and exc.response.status_code == 429:
                    self._gtx_cooldown_until = time.monotonic() + 60.0
                last_exc = exc
                continue
            except Exception as exc:
                last_exc = exc
                continue

        if last_exc is not None:
            raise last_exc
        return ""

    def close(self) -> None:
        self._client.close()


class OpenAICompatibleTranslator(BaseTranslator):
    """Translator using any OpenAI-compatible Chat Completions API (OpenAI, Ollama, etc.)."""

    provider_name = "openai"

    def __init__(
        self,
        api_key: str,
        base_url: str = "https://api.openai.com/v1",
        model: str = "gpt-4o-mini",
        timeout: float = 15.0,
    ) -> None:
        self.api_key = api_key.strip()
        self.base_url = base_url.rstrip("/")
        self.model = model.strip() or "gpt-4o-mini"
        self._client = httpx.Client(timeout=timeout)

    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        if not text.strip():
            return ""
        src_desc = "the detected language" if source_lang == "auto" else source_lang
        headers = {"Content-Type": "application/json"}
        if self.api_key:
            headers["Authorization"] = f"Bearer {self.api_key}"

        body = {
            "model": self.model,
            "temperature": 0.1,
            "messages": [
                {
                    "role": "system",
                    "content": (
                        f"You are a concise subtitle translator. Translate the user's subtitle "
                        f"from {src_desc} into {target_lang}. Output ONLY the translated text, "
                        f"preserving natural spoken tone and line breaks."
                    ),
                },
                {"role": "user", "content": text},
            ],
        }
        resp = self._client.post(f"{self.base_url}/chat/completions", headers=headers, json=body)
        resp.raise_for_status()
        data = resp.json()
        choices = data.get("choices", [])
        if not choices:
            return ""
        return str(choices[0]["message"]["content"]).strip()

    def close(self) -> None:
        self._client.close()


class LibreTranslateTranslator(BaseTranslator):
    """Translator for self-hosted or public LibreTranslate instances."""

    provider_name = "libretranslate"

    def __init__(
        self,
        url: str = "https://libretranslate.com/translate",
        api_key: str = "",
        timeout: float = 10.0,
    ) -> None:
        self.url = url.strip() or "https://libretranslate.com/translate"
        self.api_key = api_key.strip()
        self._client = httpx.Client(timeout=timeout)

    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        if not text.strip():
            return ""
        payload: dict[str, str] = {
            "q": text,
            "source": source_lang or "auto",
            "target": target_lang or "vi",
            "format": "text",
        }
        if self.api_key:
            payload["api_key"] = self.api_key
        resp = self._client.post(self.url, json=payload)
        resp.raise_for_status()
        return str(resp.json().get("translatedText", "")).strip()

    def close(self) -> None:
        self._client.close()


class CachedTranslator(BaseTranslator):
    """Wraps a BaseTranslator with an LRU cache."""

    def __init__(self, inner: BaseTranslator, cache: Optional[TranslationCache] = None) -> None:
        self.inner = inner
        self.provider_name = inner.provider_name
        self.cache = cache or TranslationCache()

    def translate(self, text: str, source_lang: str, target_lang: str) -> str:
        normalized = text.strip()
        if not normalized:
            return ""
        key = (self.inner.provider_name, source_lang, target_lang, normalized)
        cached = self.cache.get(key)
        if cached is not None:
            return cached
        translated = self.inner.translate(normalized, source_lang, target_lang)
        if translated:
            self.cache.put(key, translated)
        return translated

    def close(self) -> None:
        self.inner.close()


def create_translator(config: AppConfig, cache: Optional[TranslationCache] = None) -> CachedTranslator:
    """Create a cached translator from AppConfig."""
    provider = config.translator_provider.strip().lower()
    if provider == "openai":
        inner: BaseTranslator = OpenAICompatibleTranslator(
            api_key=config.openai_api_key,
            base_url=config.openai_base_url,
            model=config.openai_model,
        )
    elif provider == "libretranslate":
        inner = LibreTranslateTranslator(
            url=config.libretranslate_url,
            api_key=config.libretranslate_api_key,
        )
    else:
        inner = GoogleWebTranslator()
    return CachedTranslator(inner=inner, cache=cache)
