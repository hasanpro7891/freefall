#!/usr/bin/env python3
"""Android (Termux + Wireless ADB / Shizuku rish) bridge & Chat/Control Server for Freefall.

- Works with 0 mandatory pip packages (pure Python 3.11+ stdlib fallbacks for PNG frames,
  .env, and HTTPS LLM calls) and uses `Pillow` + `httpx` automatically when available.
- Keeps Freefall's `Brain` planner loop and `SafetyGate` active.
- Guarantees visible assistant replies in chat (`say`, `answer`, `done`, or plain prose).
"""

from __future__ import annotations

import argparse
import asyncio
import importlib.util
import io
import json
import os
import re
import shlex
import shutil
import ssl
import struct
import subprocess
import sys
import threading
import time
import types
import unicodedata
import urllib.error
import urllib.request
import zlib
from pathlib import Path
from typing import Any, AsyncIterator, Sequence
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

ENV_FILE = ROOT / ".env"
HOME_ENV_FILE = Path.home() / ".freefall.env"


def _load_env_file() -> None:
    for ef in (ENV_FILE, HOME_ENV_FILE):
        if not ef.is_file():
            continue
        for line in ef.read_text(encoding="utf-8", errors="ignore").splitlines():
            s = line.strip()
            if s and not s.startswith("#") and "=" in s:
                k, _, v = s.partition("=")
                os.environ.setdefault(k.strip(), v.strip().strip("\"'"))


_load_env_file()

try:
    from PIL import Image as _PILImage
except Exception:
    _PILImage = None

try:
    import httpx as _httpx  # noqa: F401

    _HAS_HTTPX = True
except Exception:
    _HAS_HTTPX = False

from freefall import __version__  # noqa: E402
from freefall.act import keys as _ff_keys  # noqa: E402
from freefall.act.events import HeldState, OSEvent  # noqa: E402
from freefall.act.executor import ExecResult  # noqa: E402
from freefall.act.mapping import Mapping  # noqa: E402
from freefall.brain import Brain, BrainConfig  # noqa: E402
from freefall.clock import SessionClock  # noqa: E402
from freefall.commands import ELEMENT_VERBS, Command, LineParser, describe_command, quote  # noqa: E402
from freefall.config import Config, load_config, split_spec  # noqa: E402
from freefall.decide.local import LocalDecider  # noqa: E402
from freefall.providers.base import ProviderError, StreamTiming  # noqa: E402
from freefall.safety import KillSwitch, SafetyGate, Verdict  # noqa: E402
from freefall.tasks import TaskStore  # noqa: E402
from freefall.telemetry import Telemetry  # noqa: E402
from freefall.typed_text import scrub as scrub_typed  # noqa: E402
from freefall.types import DisplayGeometry, Frame, Message, ToolSpec  # noqa: E402


def _gemini_thinking(model: str) -> dict[str, Any] | None:
    m = re.search(r"gemini-(\d+)(?:\.(\d+))?", model)
    if not m:
        return None
    major, minor = int(m.group(1)), int(m.group(2) or 0)
    if major >= 4:
        return {"thinkingLevel": "low"}
    if "flash" not in model:
        return None
    if major < 3:
        return {"thinkingBudget": 0}
    return {"thinkingLevel": "low" if (major == 3 and minor >= 8) else "minimal"}

# Allow `press back` in Freefall's parser without modifying repo files on disk.
_ff_keys.ALIASES.setdefault("back", "escape")
_ff_keys.ALIASES.setdefault("geri", "escape")

if _PILImage is not None:
    from freefall.capture.gate import ChangeGate, downscale, encode_jpeg
    from freefall.capture.ring import FrameRing
else:
    _cap_pkg = types.ModuleType("freefall.capture")
    _cap_pkg.__path__ = [str(SRC / "freefall" / "capture")]
    sys.modules.setdefault("freefall.capture", _cap_pkg)
    _ring_spec = importlib.util.spec_from_file_location(
        "freefall.capture.ring", SRC / "freefall" / "capture" / "ring.py"
    )
    assert _ring_spec and _ring_spec.loader
    _ring_mod = importlib.util.module_from_spec(_ring_spec)
    sys.modules["freefall.capture.ring"] = _ring_mod
    _ring_spec.loader.exec_module(_ring_mod)
    FrameRing = _ring_mod.FrameRing

ANDROID_KEYS: dict[str, int] = {
    "return": 66,
    "enter": 66,
    "keypadenter": 160,
    "escape": 4,  # Android Back
    "back": 4,
    "home": 3,
    "cmd": 3,  # Super/Win -> Android Home
    "rightcmd": 3,
    "delete": 67,
    "backspace": 67,
    "forwarddelete": 112,
    "tab": 61,
    "space": 62,
    "up": 19,
    "down": 20,
    "left": 21,
    "right": 22,
    "pageup": 92,
    "pagedown": 93,
    "end": 123,
    "volumeup": 24,
    "volumedown": 25,
    "mute": 164,
    **{chr(ord("a") + i): 29 + i for i in range(26)},
    **{str(i): 7 + i for i in range(10)},
}

ANDROID_KNOWN_APPS: dict[str, str] = {
    "ayarlar": "intent:android.settings.SETTINGS",
    "settings": "intent:android.settings.SETTINGS",
    "wifi": "intent:android.settings.WIFI_SETTINGS",
    "wi-fi": "intent:android.settings.WIFI_SETTINGS",
    "bluetooth": "intent:android.settings.BLUETOOTH_SETTINGS",
    "kamera": "intent:android.media.action.STILL_IMAGE_CAMERA",
    "camera": "intent:android.media.action.STILL_IMAGE_CAMERA",
    "telefon": "intent:android.intent.action.DIAL",
    "phone": "intent:android.intent.action.DIAL",
    "saat": "intent:android.intent.action.SHOW_ALARMS",
    "clock": "intent:android.intent.action.SHOW_ALARMS",
    "youtube": "pkg:com.google.android.youtube",
    "whatsapp": "pkg:com.whatsapp",
    "instagram": "pkg:com.instagram.android",
    "telegram": "pkg:org.telegram.messenger",
    "chrome": "pkg:com.android.chrome",
    "spotify": "pkg:com.spotify.music",
    "gmail": "pkg:com.google.android.gm",
    "haritalar": "pkg:com.google.android.apps.maps",
    "maps": "pkg:com.google.android.apps.maps",
    "play store": "pkg:com.android.vending",
    "google play": "pkg:com.android.vending",
    "mesajlar": "pkg:com.google.android.apps.messaging",
    "messages": "pkg:com.google.android.apps.messaging",
    "tiktok": "pkg:com.zhiliaoapp.musically",
    "x": "pkg:com.twitter.android",
    "twitter": "pkg:com.twitter.android",
}

FALLBACK_PROVIDERS = (
    ("gemini", "GEMINI_API_KEY", "gemini:gemini-helium"),
    ("openrouter", "OPENROUTER_API_KEY", "openrouter:anthropic/claude-haiku-5.5"),
    ("openai", "OPENAI_API_KEY", "openai:gpt-6-luna"),
    ("anthropic", "ANTHROPIC_API_KEY", "anthropic:claude-haiku-5-5"),
    ("deepseek", "DEEPSEEK_API_KEY", "deepseek:deepseek-chat"),
)

GEMINI_FALLBACK_ORDER = (
    "gemini-helium",
    "gemini-3.5-flash-lite",
    "gemini-3.1-flash-lite",
    "gemini-4-neon",
    "gemini-4-hydrogen",
    "gemini-2.5-flash",
    "gemini-2.0-flash",
)

OPENAI_FALLBACK_ORDER = ("gpt-6-luna", "gpt-4.1-mini", "gpt-4o", "gpt-4o-mini")
ANTHROPIC_FALLBACK_ORDER = ("claude-haiku-5-5", "claude-haiku-4-5", "claude-3-5-haiku-latest", "claude-sonnet-4-5")

VENDOR_KEY_ENV = {v: env for v, env, _ in FALLBACK_PROVIDERS}
VENDOR_DEFAULT_SPEC = {v: spec for v, _, spec in FALLBACK_PROVIDERS}
VENDOR_DEFAULT_SPEC["fake"] = "fake:demo"

TR_ASCII_MAP = str.maketrans("çğıöşüÇĞİÖŞÜ", "cgiosuCGIOSU")
PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
UI_PATH = Path(__file__).resolve().with_name("index.html")


def _detect_vendor_from_key(api_key: str, selected_vendor: str) -> str:
    k = api_key.strip()
    if k.startswith("AIza"):
        return "gemini"
    if k.startswith("sk-or-"):
        return "openrouter"
    if k.startswith("sk-ant-"):
        return "anthropic"
    if k.startswith("sk-") and selected_vendor not in ("deepseek", "openai", "openrouter", "anthropic"):
        return "openai"
    return selected_vendor


def _to_ascii_input(text: str) -> str:
    mapped = text.translate(TR_ASCII_MAP)
    norm = unicodedata.normalize("NFKD", mapped)
    return "".join(ch for ch in norm if ord(ch) < 128)


class PngFrame(Frame):
    """Frame carrying raw PNG bytes when Pillow is absent."""

    @property
    def mime(self) -> str:
        return "image/png"

    def data_url(self) -> str:
        return f"data:image/png;base64,{self.b64()}"


def _make_placeholder_png(width: int = 360, height: int = 800) -> bytes:
    def chunk(tag: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    row = b"\x00" + (b"\x12\x18\x26" * width)
    idat = zlib.compress(row * height, level=1)
    return PNG_MAGIC + chunk(b"IHDR", ihdr) + chunk(b"IDAT", idat) + chunk(b"IEND", b"")


def _png_dimensions(raw: bytes) -> tuple[int, int]:
    if len(raw) >= 24 and raw[:8] == PNG_MAGIC and raw[12:16] == b"IHDR":
        w, h = struct.unpack(">II", raw[16:24])
        if w > 0 and h > 0:
            return int(w), int(h)
    return 1080, 2400


def _save_env_var(key: str, value: str) -> None:
    os.environ[key] = value
    for target_file in (ENV_FILE, HOME_ENV_FILE):
        try:
            lines = (
                target_file.read_text(encoding="utf-8", errors="ignore").splitlines() if target_file.is_file() else []
            )
            out: list[str] = []
            replaced = False
            for line in lines:
                if line.strip().startswith(f"{key}="):
                    out.append(f"{key}={value}")
                    replaced = True
                else:
                    out.append(line)
            if not replaced:
                out.append(f"{key}={value}")
            target_file.write_text("\n".join(out) + "\n", encoding="utf-8")
            target_file.chmod(0o600)
        except OSError:
            pass


def _ssl_context() -> ssl.SSLContext:
    prefix = os.environ.get("PREFIX", "/data/data/com.termux/files/usr")
    for ca in (
        os.environ.get("SSL_CERT_FILE"),
        f"{prefix}/etc/tls/cert.pem",
        "/etc/ssl/certs/ca-certificates.crt",
    ):
        if ca and os.path.isfile(ca):
            try:
                return ssl.create_default_context(cafile=ca)
            except Exception:
                pass
    try:
        import certifi

        return ssl.create_default_context(cafile=certifi.where())
    except Exception:
        return ssl.create_default_context()


def _discover_gemini_model(api_key: str, base_url: str, exclude: set[str]) -> str | None:
    """Query /v1beta/models on HTTP 404 to find a live vision+text model on the user's key."""
    ctx = _ssl_context()
    url = f"{base_url.rstrip('/')}/models"
    req = urllib.request.Request(url, headers={"x-goog-api-key": api_key}, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=8, context=ctx) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except Exception:
        for cand in GEMINI_FALLBACK_ORDER:
            if cand not in exclude:
                return cand
        return None

    available: list[str] = []
    for item in data.get("models") or []:
        methods = item.get("supportedGenerationMethods") or []
        if "generateContent" not in methods:
            continue
        mname = str(item.get("name") or "").removeprefix("models/")
        if not mname or mname in exclude:
            continue
        if any(skip in mname for skip in ("tts", "image", "embedding", "transcribe", "live", "aqa", "veo", "lyria")):
            continue
        available.append(mname)

    for pref in GEMINI_FALLBACK_ORDER:
        if pref in available:
            return pref
    for mname in available:
        if "flash" in mname or "helium" in mname or "neon" in mname or "pro" in mname:
            return mname
    return available[0] if available else None


class StdlibProvider:
    """Pure Python stdlib HTTPS provider (works even when `httpx` is not installed)."""

    supports_images = True
    supports_audio_in = False

    def __init__(self, spec: str, cfg: Config):
        vendor, model = split_spec(spec)
        vendor = {"google": "gemini", "claude": "anthropic"}.get(vendor, vendor)
        self.vendor = vendor
        self.model = model
        self.name = f"{vendor}:{model}"
        self.cfg = cfg
        self.coordinate_space = "norm1000" if vendor == "gemini" else "pixels"
        self.timing = StreamTiming()

    def _post_json(self, url: str, headers: dict[str, str], body: dict[str, Any]) -> dict[str, Any]:
        ctx = _ssl_context()
        req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), headers=headers, method="POST")
        with urllib.request.urlopen(req, timeout=50, context=ctx) as resp:
            return json.loads(resp.read().decode("utf-8"))

    def _call_sync(self, messages: list[Message], images: Sequence[Frame], max_tokens: int) -> str:
        key = self.cfg.api_key(self.vendor)
        if not key:
            raise ProviderError(f"{self.vendor} API anahtarı eksik (Kurulum'dan girin)")
        base = self.cfg.base_url(self.vendor).rstrip("/")

        if self.vendor == "gemini":
            mname = self.model.removeprefix("models/")
            url = f"{base}/models/{mname}:generateContent"
            sys_txt = "\n\n".join(m.content for m in messages if m.role == "system")
            contents: list[dict] = []
            for m in messages:
                if m.role == "system":
                    continue
                role = "model" if m.role == "assistant" else "user"
                contents.append({"role": role, "parts": [{"text": m.content}]})
            if images:
                if not contents or contents[-1]["role"] != "user":
                    contents.append({"role": "user", "parts": []})
                parts = [{"inline_data": {"mime_type": f.mime, "data": f.b64()}} for f in images]
                contents[-1]["parts"] = parts + contents[-1]["parts"]
            thinking = _gemini_thinking(mname)
            gen_cfg: dict[str, Any] = {"maxOutputTokens": max(max_tokens + 2560, 4096), "temperature": 0.2}
            if thinking:
                gen_cfg["thinkingConfig"] = dict(thinking)
            body: dict[str, Any] = {"contents": contents, "generationConfig": gen_cfg}
            if sys_txt:
                body["systemInstruction"] = {"parts": [{"text": sys_txt}]}
            headers = {"x-goog-api-key": key, "Content-Type": "application/json"}
            try:
                data = self._post_json(url, headers, body)
            except urllib.error.HTTPError as exc:
                if exc.code == 400 and "thinkingConfig" in body["generationConfig"]:
                    body["generationConfig"].pop("thinkingConfig", None)
                    data = self._post_json(url, headers, body)
                else:
                    raise
            out_parts: list[str] = []
            for cand in data.get("candidates", []):
                for part in cand.get("content", {}).get("parts", []):
                    if part.get("text") and not part.get("thought"):
                        out_parts.append(part["text"])
            return "".join(out_parts)

        if self.vendor == "anthropic":
            url = f"{base}/messages"
            sys_txt = "\n\n".join(m.content for m in messages if m.role == "system")
            anth_msgs: list[dict] = []
            for m in messages:
                if m.role == "system":
                    continue
                anth_msgs.append({"role": m.role, "content": [{"type": "text", "text": m.content}]})
            if images and anth_msgs and anth_msgs[-1]["role"] == "user":
                img_blocks = [
                    {"type": "image", "source": {"type": "base64", "media_type": f.mime, "data": f.b64()}}
                    for f in images
                ]
                anth_msgs[-1]["content"] = img_blocks + anth_msgs[-1]["content"]
            body = {"model": self.model, "max_tokens": max(max_tokens, 1024), "messages": anth_msgs}
            if sys_txt:
                body["system"] = sys_txt
            headers = {"x-api-key": key, "anthropic-version": "2023-06-01", "Content-Type": "application/json"}
            data = self._post_json(url, headers, body)
            return "".join(b.get("text", "") for b in data.get("content", []) if b.get("type") == "text")

        # OpenAI / OpenRouter / DeepSeek chat completions
        url = f"{base}/chat/completions"
        oai_msgs: list[dict] = [{"role": m.role, "content": m.content} for m in messages]
        if images and oai_msgs:
            last_txt = oai_msgs[-1]["content"]
            content_list: list[dict] = [{"type": "image_url", "image_url": {"url": f.data_url()}} for f in images]
            content_list.append({"type": "text", "text": str(last_txt)})
            oai_msgs[-1] = {"role": "user", "content": content_list}
        headers = {"Authorization": f"Bearer {key}", "Content-Type": "application/json"}
        if self.vendor == "openai":
            body = {"model": self.model, "messages": oai_msgs, "max_completion_tokens": max(max_tokens + 1024, 2048)}
        else:
            body = {"model": self.model, "messages": oai_msgs, "max_tokens": max(max_tokens, 1024), "temperature": 0.2}
        data = self._post_json(url, headers, body)
        choices = data.get("choices") or []
        return str((choices[0].get("message") or {}).get("content") or "") if choices else ""

    async def stream(
        self,
        messages: list[Message],
        *,
        images: Sequence[Frame] = (),
        tools: Sequence[ToolSpec] = (),
        max_tokens: int = 800,
    ) -> AsyncIterator[str]:
        self.timing = StreamTiming()
        try:
            text = await asyncio.to_thread(self._call_sync, messages, images, max_tokens)
        except urllib.error.HTTPError as exc:
            detail = exc.read().decode("utf-8", "replace")[:240]
            raise ProviderError(f"HTTP {exc.code} from {self.vendor}: {detail}", status=exc.code) from None
        except ProviderError:
            raise
        except Exception as exc:
            raise ProviderError(f"{self.vendor} bağlantı hatası: {exc}") from None
        if text:
            self.timing.mark_token()
            yield text
        self.timing.mark_done()


def _build_raw_provider(spec: str, cfg: Config):
    vendor, _ = split_spec(spec)
    if vendor == "fake" or _HAS_HTTPX:
        from freefall.providers import get_provider

        return get_provider(spec, cfg)
    return StdlibProvider(spec, cfg)


def _clean_prose_for_say(raw_text: str) -> str:
    txt = re.sub(r"^```[a-zA-Z0-9_-]*\s*|\s*```$", "", raw_text.strip())
    txt = " ".join(line.strip() for line in txt.splitlines() if line.strip())
    return txt[:1200]


class SmartAndroidProvider:
    """Wraps a Freefall Provider to guarantee model availability & conversational `say` replies."""

    supports_images = True
    supports_audio_in = False

    def __init__(self, spec: str, cfg: Config, log_fn, on_model_switch=None):
        self.cfg = cfg
        self.log = log_fn
        self.on_model_switch = on_model_switch
        self._set_inner(spec)

    def _set_inner(self, spec: str) -> None:
        self.spec = spec
        vendor, model = split_spec(spec)
        self.vendor = {"google": "gemini", "claude": "anthropic"}.get(vendor, vendor)
        self.model = model
        self._inner = _build_raw_provider(spec, self.cfg)
        self.name = self._inner.name
        self.coordinate_space = getattr(self._inner, "coordinate_space", "pixels")

    @property
    def timing(self) -> StreamTiming:
        return getattr(self._inner, "timing", StreamTiming())

    def _is_not_found(self, exc: Exception) -> bool:
        status = getattr(exc, "status", None)
        msg = str(exc).lower()
        return status == 404 or "http 404" in msg or "not_found" in msg or "model_not_found" in msg or "not found" in msg

    async def _next_fallback_spec(self, tried: set[str]) -> str | None:
        if self.vendor == "gemini":
            key = self.cfg.api_key("gemini") or ""
            base = self.cfg.base_url("gemini")
            cand = await asyncio.to_thread(_discover_gemini_model, key, base, tried)
            return f"gemini:{cand}" if cand else None
        if self.vendor == "openai":
            for cand in OPENAI_FALLBACK_ORDER:
                if cand not in tried:
                    return f"openai:{cand}"
        if self.vendor == "anthropic":
            for cand in ANTHROPIC_FALLBACK_ORDER:
                if cand not in tried:
                    return f"anthropic:{cand}"
        return None

    async def stream(
        self,
        messages: list[Message],
        *,
        images: Sequence[Frame] = (),
        tools: Sequence[ToolSpec] = (),
        max_tokens: int = 800,
    ) -> AsyncIterator[str]:
        w = images[-1].width if images else 1080
        h = images[-1].height if images else 2400
        tried_models: set[str] = {self.model.removeprefix("models/")}

        while True:
            shadow = LineParser(width=w, height=h, space=self.coordinate_space)
            saw_cmd = False
            yielded_any = False
            chunks: list[str] = []
            try:
                async for chunk in self._inner.stream(messages, images=images, tools=tools, max_tokens=max_tokens):
                    yielded_any = True
                    chunks.append(chunk)
                    if "\n" in chunk:
                        for item in shadow.feed(chunk):
                            if isinstance(item, Command):
                                saw_cmd = True
                    else:
                        shadow.feed(chunk)
                    yield chunk
                break
            except Exception as exc:
                if not yielded_any and self._is_not_found(exc):
                    fb_spec = await self._next_fallback_spec(tried_models)
                    if fb_spec:
                        _, fb_m = split_spec(fb_spec)
                        tried_models.add(fb_m)
                        self.log(f"[model] '{self.spec}' bulunamadı -> '{fb_spec}' modeline otomatik geçildi.")
                        self._set_inner(fb_spec)
                        if self.on_model_switch:
                            self.on_model_switch(fb_spec)
                        continue
                raise

        for item in shadow.flush():
            if isinstance(item, Command):
                saw_cmd = True

        # If the LLM wrote plain conversational text without Freefall command verbs,
        # convert it into a `say "..."` command so Brain speaks it & completes in 1 turn!
        full_text = "".join(chunks).strip()
        if not saw_cmd and full_text:
            clean = _clean_prose_for_say(full_text)
            if clean:
                yield f"\nsay {quote(clean)}\n"


class AndroidShell:
    """Executes screen capture and `input` / `am` commands over `adb` or Shizuku `rish`."""

    def __init__(self, runner: str = "auto", serial: str | None = None, timeout_s: float = 8.0):
        self.prefer = runner
        self.serial = serial or os.environ.get("ANDROID_SERIAL") or os.environ.get("FREEFALL_ADB_SERIAL")
        self.timeout_s = timeout_s
        self._packages_cache: list[str] | None = None
        self.runner = self._pick_runner(runner)

    @staticmethod
    def _rish_bin() -> str | None:
        found = shutil.which("rish")
        if found:
            return found
        home_rish = Path.home() / "rish"
        return str(home_rish) if home_rish.is_file() else None

    def _active_adb_serial(self) -> str | None:
        if not shutil.which("adb"):
            return None
        try:
            out = subprocess.check_output(["adb", "devices"], stderr=subprocess.DEVNULL, timeout=2.0, text=True)
        except Exception:
            return None
        devices: list[str] = []
        for line in out.splitlines()[1:]:
            parts = line.strip().split()
            if len(parts) >= 2 and parts[1] == "device":
                devices.append(parts[0])
        if not devices:
            return None
        if self.serial and self.serial in devices:
            return self.serial
        self.serial = devices[0]
        return self.serial

    def _adb_base(self) -> list[str]:
        active = self._active_adb_serial() or self.serial
        return ["adb", "-s", active] if active else ["adb"]

    def is_connected(self) -> bool:
        if self.runner == "rish":
            return self._rish_bin() is not None
        return self._active_adb_serial() is not None

    def _pick_runner(self, prefer: str) -> str:
        if prefer in ("adb", "rish"):
            return prefer
        if self._active_adb_serial() is not None:
            return "adb"
        if self._rish_bin() is not None:
            return "rish"
        return "adb"

    def refresh(self) -> str:
        self.runner = self._pick_runner(self.prefer)
        return self.runner

    def run(self, shell_cmd: str) -> str:
        rish = self._rish_bin()
        argv = [rish or "rish", "-c", shell_cmd] if self.runner == "rish" else [*self._adb_base(), "shell", shell_cmd]
        proc = subprocess.run(argv, capture_output=True, timeout=self.timeout_s, text=True)
        if proc.returncode != 0:
            err = (proc.stderr or proc.stdout or f"exit {proc.returncode}").strip()
            raise RuntimeError(f"{self.runner} hatası: {err}")
        return proc.stdout

    def resolve_app_command(self, name: str) -> str:
        target = name.strip()
        low = target.lower()
        if re.match(r"^(https?|mailto|tel):", low):
            return f"am start -a android.intent.action.VIEW -d {shlex.quote(target)}"
        if low in ANDROID_KNOWN_APPS:
            kind, _, val = ANDROID_KNOWN_APPS[low].partition(":")
            if kind == "intent":
                return f"am start -a {val}"
            return f"monkey -p {val} -c android.intent.category.LAUNCHER 1"
        if "." in target and " " not in target:
            return f"monkey -p {shlex.quote(target)} -c android.intent.category.LAUNCHER 1"
        # Search installed packages by keyword
        if self._packages_cache is None:
            try:
                out = self.run("pm list packages")
                self._packages_cache = [ln.removeprefix("package:").strip() for ln in out.splitlines() if ln.strip()]
            except Exception:
                self._packages_cache = []
        needle = re.sub(r"[^a-z0-9]", "", _to_ascii_input(low))
        if needle:
            matches = [p for p in (self._packages_cache or []) if needle in re.sub(r"[^a-z0-9]", "", p.lower())]
            if matches:
                best = min(matches, key=len)
                return f"monkey -p {shlex.quote(best)} -c android.intent.category.LAUNCHER 1"
        raise ValueError(f"'{target}' uygulaması bulunamadı; ekrandaki simgesine dokunun veya press home kullanın")

    def screencap(self, allow_placeholder: bool = False) -> tuple[bytes, bool]:
        rish = self._rish_bin()
        can_try = (rish is not None) if self.runner == "rish" else (self._active_adb_serial() is not None)
        err = "Kablosuz ADB bağlı değil"
        if can_try:
            argv = (
                [rish or "rish", "-c", "screencap -p"]
                if self.runner == "rish"
                else [*self._adb_base(), "exec-out", "screencap", "-p"]
            )
            try:
                proc = subprocess.run(argv, capture_output=True, timeout=self.timeout_s)
                raw = proc.stdout
                if proc.returncode == 0 and raw:
                    if not raw.startswith(PNG_MAGIC) and raw.startswith(b"\x89PNG\r\r\n\x1a\r\n"):
                        raw = raw.replace(b"\r\n", b"\n")
                    idx = raw.find(PNG_MAGIC)
                    if idx >= 0:
                        return raw[idx:], False
                err = proc.stderr.decode("utf-8", "replace").strip() or f"exit {proc.returncode}"
            except Exception as exc:
                err = str(exc)

        if allow_placeholder:
            return _make_placeholder_png(360, 800), True
        raise RuntimeError(
            f"Canlı ekran kontrolü (Drive) için telefon ekranına erişilemedi ({err}). "
            "Ayarlar > Geliştirici Seçenekleri > Kablosuz Hata Ayıklama'yı açıp sağ üstteki ⚙️ Kurulum'dan bağlayın "
            "(veya sadece sohbet/test için üstten Dry-run moduna geçin)."
        )


class SimplePngCapturer:
    """Change-gated background frame poller (works with or without Pillow)."""

    def __init__(
        self,
        shell: AndroidShell,
        display: DisplayGeometry,
        clock: SessionClock,
        ring: FrameRing,
        max_edge: int,
        jpeg_quality: int,
        allow_placeholder: bool,
        on_lost,
    ):
        self.shell = shell
        self.display = display
        self.clock = clock
        self.ring = ring
        self.max_edge = max_edge
        self.jpeg_quality = jpeg_quality
        self.allow_placeholder = allow_placeholder
        self.on_lost = on_lost
        self._stop = threading.Event()
        self._thread: threading.Thread | None = None
        self._gate = ChangeGate(1.5, 2.0) if _PILImage is not None else None
        self._last_crc: int | None = None
        self._last_kept_t: float = -10.0
        self.used_placeholder = False

    def capture_once(self, force: bool = False) -> Frame | None:
        t = self.clock.now()
        raw, is_ph = self.shell.screencap(allow_placeholder=self.allow_placeholder)
        self.used_placeholder = is_ph
        if _PILImage is not None and self._gate is not None:
            with _PILImage.open(io.BytesIO(raw)) as im:
                img = im.convert("RGB")
            self.display.width_pt = float(img.width)
            self.display.height_pt = float(img.height)
            self.display.scale = 1.0
            scaled = downscale(img, self.max_edge)
            keep, changed, score = self._gate.check(scaled, t)
            if not keep and not force:
                newest = self.ring.newest()
                if newest is not None:
                    newest.meta["verified_t"] = t
                    self.ring.notify()
                return None
            jpg = encode_jpeg(scaled, self.jpeg_quality)
            frame: Frame = Frame(
                jpeg=jpg,
                width=scaled.width,
                height=scaled.height,
                t=t,
                display=self.display,
                changed=changed or force,
                diff=score,
            )
        else:
            w, h = _png_dimensions(raw)
            self.display.width_pt = float(w)
            self.display.height_pt = float(h)
            self.display.scale = 1.0
            crc = zlib.crc32(raw)
            changed = self._last_crc is None or crc != self._last_crc
            if not changed and not force and (t - self._last_kept_t) < 2.0:
                newest = self.ring.newest()
                if newest is not None:
                    newest.meta["verified_t"] = t
                    self.ring.notify()
                return None
            self._last_crc = crc
            self._last_kept_t = t
            frame = PngFrame(jpeg=raw, width=w, height=h, t=t, display=self.display, changed=changed)
        return self.ring.push(frame)

    def start(self) -> None:
        def loop() -> None:
            failures = 0
            while not self._stop.is_set():
                try:
                    self.capture_once()
                    failures = 0
                except Exception:
                    failures += 1
                    if failures >= 4 and self.on_lost:
                        self.on_lost()
                        return
                self._stop.wait(0.65)

        self._thread = threading.Thread(target=loop, name="android-capturer", daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread:
            self._thread.join(timeout=2.0)


class AndroidCommandSink:
    """Implements Freefall's CommandSink protocol via Android `input` & `am` commands."""

    def __init__(
        self,
        shell: AndroidShell,
        clock: SessionClock,
        killswitch: KillSwitch,
        display: DisplayGeometry,
        live: bool,
        action_fn,
    ):
        self.shell = shell
        self.clock = clock
        self.killswitch = killswitch
        self.display = display
        self.live = live
        self.on_action = action_fn
        self.held = HeldState()
        self.pointer: tuple[int, int] = (int(display.width_pt // 2), int(display.height_pt // 2))

    def _clamp(self, x: float, y: float) -> tuple[int, int]:
        w = max(1, int(self.display.width_pt))
        h = max(1, int(self.display.height_pt))
        return min(max(int(round(x)), 0), w - 1), min(max(int(round(y)), 0), h - 1)

    def _map_xy(self, frame: Frame | None, x: float, y: float) -> tuple[int, int]:
        mapping = Mapping.for_frame(frame) if frame is not None else None
        gx, gy = mapping.to_global(x, y) if mapping else (x, y)
        pt = self._clamp(gx, gy)
        self.pointer = pt
        return pt

    def _plan_shell(self, cmd: Command, frame: Frame | None) -> list[str]:
        v, a = cmd.verb, cmd.args
        if v == "open":
            target = str(a.get("text", "")).strip()
            if not self.live:
                return [f"open {target!r}"]
            return [self.shell.resolve_app_command(target)]
        if v == "move":
            prev_pt = self.pointer
            x, y = self._map_xy(frame, a["x"], a["y"])
            if self.held.button:
                return [f"input swipe {prev_pt[0]} {prev_pt[1]} {x} {y} 120"]
            return []
        if v in ("click", "double"):
            x, y = self._map_xy(frame, a["x"], a["y"])
            if a.get("button", "left") == "right":
                return [f"input swipe {x} {y} {x} {y} 600"]
            count = 2 if v == "double" else int(a.get("count", 1))
            return [f"input tap {x} {y}" for _ in range(max(1, count))]
        if v == "drag":
            x1, y1 = self._map_xy(frame, a["x1"], a["y1"])
            x2, y2 = self._map_xy(frame, a["x2"], a["y2"])
            return [f"input swipe {x1} {y1} {x2} {y2} 350"]
        if v == "scroll":
            x, y = self._map_xy(frame, a["x"], a["y"])
            mapping = Mapping.for_frame(frame) if frame is not None else None
            sdx, sdy = mapping.scale_delta(a["dx"], a["dy"]) if mapping else (float(a["dx"]), float(a["dy"]))
            x2, y2 = self._clamp(x - sdx, y - sdy)
            return [f"input swipe {x} {y} {x2} {y2} 280"]
        if v == "type":
            text = _to_ascii_input(str(a.get("text", "")))
            cmds: list[str] = []
            parts = text.split("\n")
            for idx, seg in enumerate(parts):
                if seg:
                    escaped = seg.replace("%", "%25").replace(" ", "%s")
                    cmds.append(f"input text {shlex.quote(escaped)}")
                if idx < len(parts) - 1:
                    cmds.append("input keyevent 66")
            return cmds
        if v == "press":
            keys = [k.lower() for k in a["keys"]]
            keyset = set(keys)
            if keyset in ({"cmd", "h"}, {"cmd", "space"}, {"cmd"}):
                return ["input keyevent 3"]
            if keyset in ({"cmd", "tab"}, {"option", "tab"}):
                return ["input keyevent 187"]
            if keyset in ({"cmd", "left"}, {"option", "left"}, {"cmd", "["}):
                return ["input keyevent 4"]
            if keyset & {"cmd", "control"}:
                if "c" in keyset:
                    return ["input keyevent 278"]
                if "v" in keyset:
                    return ["input keyevent 279"]
                if "x" in keyset:
                    return ["input keyevent 277"]
                if "a" in keyset:
                    return ["input keyevent 29 --meta 4096"]
            codes = [ANDROID_KEYS[k] for k in keys if k in ANDROID_KEYS]
            if not codes:
                return ["input keyevent 4"] if "escape" in keyset else []
            if len(codes) == 1:
                return [f"input keyevent {codes[0]}"]
            return [f"input keycombination {' '.join(str(c) for c in codes)}"]
        if v == "hold":
            k = a["key"]
            if k == "mouse":
                self.held.button = a.get("button", "left")
            elif k not in self.held.keys:
                self.held.keys.append(k)
            return []
        if v == "release":
            k = a["key"]
            if k == "all":
                self.held.keys.clear()
                self.held.button = None
            elif k == "mouse":
                self.held.button = None
            elif k in self.held.keys:
                self.held.keys.remove(k)
            return []
        return []

    async def execute(self, cmd: Command, frame: Frame | None) -> ExecResult:
        res = ExecResult(cmd)
        if self.killswitch.stopped:
            res.error = "stopped by kill switch"
            return res
        if cmd.verb in ELEMENT_VERBS:
            res.error = "element commands unavailable on Android; use coordinates"
            return res
        if cmd.verb == "copy" and self.live:
            res.error = "copy unavailable on Android"
            return res
        if cmd.verb == "wait":
            await asyncio.sleep(float(cmd.args.get("ms", 0)) / 1000.0)
            res.posted_t = self.clock.now()
            res.injected = self.live
            return res
        try:
            shell_cmds = self._plan_shell(cmd, frame)
        except Exception as exc:
            res.error = str(exc)
            return res

        for index, scmd in enumerate(shell_cmds):
            if self.killswitch.stopped:
                res.error = "stopped by kill switch"
                break
            shown = "input text <metin>" if scmd.startswith("input text ") else scmd
            if not self.live:
                self.on_action(f"[dry-run] {shown}")
            else:
                try:
                    await asyncio.to_thread(self.shell.run, scmd)
                    self.on_action(f"[drive] {shown}")
                except Exception as exc:
                    res.error = str(exc)
                    break
                if index + 1 < len(shell_cmds):
                    await asyncio.sleep(0.05)

        if cmd.verb == "open" and res.error is None:
            res.opened_app = str(cmd.args.get("text", ""))
            res.opened_kind = "url" if re.match(r"^(https?|mailto|tel):", res.opened_app, re.I) else "app"
        res.posted_t = self.clock.now()
        res.injected = self.live and res.error is None
        return res

    def release_all(self) -> list[OSEvent]:
        self.held.keys.clear()
        self.held.button = None
        return []


def _resolve_config(provider_override: str | None = None) -> Config:
    env_provider = provider_override or os.environ.get("FREEFALL_PROVIDER")
    cfg = load_config(None, {"provider": env_provider} if env_provider else {})
    vendor, _ = split_spec(cfg.provider)
    mapped = {"google": "gemini", "claude": "anthropic", "gemini-computer-use": "gemini"}.get(vendor, vendor)
    if vendor != "fake" and cfg.api_key(mapped) is None:
        for cand_vendor, _, cand_spec in FALLBACK_PROVIDERS:
            if cfg.api_key(cand_vendor):
                cfg.provider = cand_spec
                break
    return cfg


def _has_provider_key(cfg: Config) -> bool:
    vendor, _ = split_spec(cfg.provider)
    if vendor in {"local", "fake", "ollama", "lmstudio", "vllm", "openai-compatible"}:
        return True
    mapped = {"google": "gemini", "claude": "anthropic", "gemini-computer-use": "gemini"}.get(vendor, vendor)
    return cfg.api_key(mapped) is not None


ANDROID_PLANNER_HINT = (
    "Android Phone Mode: You are operating an Android smartphone touchscreen AND chatting with the user. "
    "1) ALWAYS respond to the user in their own language (e.g. Turkish if they write in Turkish) via `say \"...\"`! "
    "2) If the user is greeting you, chatting, or asking a question (e.g. 'merhaba', 'selam', 'nasılsın', "
    "'ekranda ne var?'), answer directly with `say \"cevabınız\"` alone (do NOT click or press keys when just chatting). "
    "3) For phone tasks, tell the user briefly what you are doing with `say \"...\"`, then act using: "
    "`open \"Ayarlar\"` / `open \"YouTube\"` / `open \"WhatsApp\"` / `open \"https://...\"`, "
    "`click X Y`, `drag X1 Y1 X2 Y2` (swipe), `scroll X Y 0 500`, `type \"text\"`, `press home`, `press back`, `press return`, "
    "and finish with `done \"kısa özet\"`. Never use desktop shortcuts like ctrl+l or alt+tab."
)


class BridgeService:
    """Manages Freefall sessions, chat messages, and live step logs for the mobile PWA."""

    def __init__(self, runner: str = "auto", serial: str | None = None, provider: str | None = None):
        self.shell = AndroidShell(runner=runner, serial=serial)
        self.provider_override = provider
        self.mode: str = "dry-run"
        self.running: bool = False
        self.status: str = "idle"
        self.logs: list[str] = []
        self.messages: list[dict[str, Any]] = [
            {
                "id": 1,
                "role": "assistant",
                "text": (
                    "Merhaba! Ben Freefall Android asistanıyım. Sağ üstteki ⚙️ Kurulum'dan API anahtarınızı "
                    "kaydedip bana istediğiniz soruyu sorabilir veya telefon görevi verebilirsiniz."
                ),
                "actions": [],
                "kind": "info",
            }
        ]
        self._msg_id = 1
        self._history: list[str] = []
        self.killswitch: KillSwitch | None = None
        self._task: asyncio.Task | None = None
        self._confirm_future: asyncio.Future[bool] | None = None
        self._confirm_info: dict[str, str] | None = None

    def _add_message(self, role: str, text: str, kind: str = "normal") -> dict[str, Any]:
        self._msg_id += 1
        msg: dict[str, Any] = {"id": self._msg_id, "role": role, "text": text, "actions": [], "kind": kind}
        self.messages.append(msg)
        if len(self.messages) > 100:
            del self.messages[: len(self.messages) - 100]
        return msg

    def log(self, line: str) -> None:
        clean = scrub_typed(str(line)).rstrip()
        if not clean:
            return
        self.logs.append(clean)
        if len(self.logs) > 600:
            del self.logs[: len(self.logs) - 600]
        print(clean, flush=True)

    def snapshot(self, since: int = 0) -> dict[str, Any]:
        cfg = _resolve_config(self.provider_override)
        since = max(0, min(since, len(self.logs)))
        return {
            "version": __version__,
            "running": self.running,
            "mode": self.mode,
            "runner": self.shell.runner,
            "adb_ok": self.shell.is_connected(),
            "has_key": _has_provider_key(cfg),
            "provider": cfg.provider,
            "status": self.status,
            "messages": self.messages[-40:],
            "logs": self.logs[since:],
            "next_seq": len(self.logs),
            "confirm": self._confirm_info,
        }

    async def _web_confirm(self, cmd: Command, verdict: Verdict) -> bool:
        loop = asyncio.get_running_loop()
        fut: asyncio.Future[bool] = loop.create_future()
        desc = scrub_typed(describe_command(cmd))
        self._confirm_future = fut
        self._confirm_info = {"command": desc, "reason": verdict.reason}
        self.log(f"[safety] Onay bekleniyor: {desc} ({verdict.reason})")
        try:
            async with asyncio.timeout(60.0):
                return await fut
        except Exception:
            self.log("[safety] Onay süresi doldu -> reddedildi")
            return False
        finally:
            self._confirm_future = None
            self._confirm_info = None

    def answer_confirm(self, approve: bool) -> bool:
        if self._confirm_future and not self._confirm_future.done():
            self._confirm_future.set_result(bool(approve))
            return True
        return False

    def stop(self) -> None:
        if self.killswitch and not self.killswitch.stopped:
            self.killswitch.trigger("kullanıcı durdurdu")
            self.log("[stop] Durduruldu")
        if self._confirm_future and not self._confirm_future.done():
            self._confirm_future.set_result(False)

    def start_run(self, prompt: str, mode: str | None = None) -> None:
        if self.running:
            raise RuntimeError("Şu an çalışan bir görev var; önce Durdur'a basın.")
        if mode in ("dry-run", "drive"):
            self.mode = mode
        self._add_message("user", prompt)
        self._history.append(f"Kullanıcı: {prompt}")
        del self._history[:-8]
        self.running = True
        self.status = "düşünüyor..."
        self._task = asyncio.create_task(self._execute_run(prompt))

    def _switch_saved_model(self, new_spec: str) -> None:
        _save_env_var("FREEFALL_PROVIDER", new_spec)
        self.provider_override = new_spec

    async def _execute_run(self, prompt: str) -> None:
        live = self.mode == "drive"
        clock = SessionClock()
        cfg = _resolve_config(self.provider_override)
        cfg.dry_run = not live
        killswitch = KillSwitch()
        self.killswitch = killswitch
        tele: Telemetry | None = None
        tasks: TaskStore | None = None
        capturer: SimplePngCapturer | None = None
        sink: AndroidCommandSink | None = None
        reply_msg = self._add_message("assistant", "Yanıt hazırlanıyor...", kind="pending")
        spoken_parts: list[str] = []
        seen_said = 0

        try:
            self.shell.refresh()
            if not _has_provider_key(cfg):
                raise RuntimeError(
                    "Henüz API anahtarı girmediniz! Sağ üstteki ⚙️ Kurulum kutusuna API anahtarınızı "
                    "(Gemini AIza..., OpenRouter sk-or-..., OpenAI sk-... veya Anthropic sk-ant-...) "
                    "yapıştırıp tekrar mesaj gönderin."
                )

            provider = SmartAndroidProvider(cfg.provider, cfg, log_fn=self.log, on_model_switch=self._switch_saved_model)
            decider = LocalDecider()
            tele = Telemetry(cfg.runs_dir, clock)
            display = DisplayGeometry(0, 0.0, 0.0, 1080.0, 2400.0, 1.0, True)
            ring = FrameRing(cfg.ring_size)
            loop = asyncio.get_running_loop()

            def on_action(act_str: str) -> None:
                self.log(act_str)
                reply_msg["actions"].append(act_str)

            sink = AndroidCommandSink(self.shell, clock, killswitch, display, live=live, action_fn=on_action)

            def on_lost() -> None:
                killswitch.trigger("android screencap lost")
                loop.call_soon_threadsafe(sink.release_all)

            capturer = SimplePngCapturer(
                self.shell,
                display,
                clock,
                ring,
                max_edge=cfg.max_edge,
                jpeg_quality=cfg.jpeg_quality,
                allow_placeholder=not live,
                on_lost=on_lost,
            )
            await asyncio.to_thread(capturer.capture_once, True)
            capturer.start()

            gate = SafetyGate(
                decider,
                threshold=cfg.risk_threshold,
                timeout_s=cfg.risk_timeout_s,
                mode=cfg.risk_check,
                confirm=self._web_confirm,
                live=live,
                confirmations=cfg.confirmations,
                fast_path=cfg.risk_fast_path,
                platform="linux",
            )
            data_dir = Path(cfg.data_dir)
            data_dir.mkdir(parents=True, exist_ok=True)
            tasks = TaskStore(data_dir / "tasks.sqlite", session=tele.session_id)
            req = tasks.add(prompt, activate=True)

            brain_ref: list[Brain] = []

            def on_brain_print(msg: str) -> None:
                self.log(f"[{clock.now():6.2f}s] {msg}")
                nonlocal seen_said
                if brain_ref:
                    b = brain_ref[0]
                    while seen_said < len(b.said):
                        piece = b.said[seen_said].strip()
                        seen_said += 1
                        if piece and (not spoken_parts or spoken_parts[-1] != piece):
                            spoken_parts.append(piece)
                            reply_msg["text"] = "\n\n".join(spoken_parts)
                            reply_msg["kind"] = "normal"

            brain = Brain(
                provider=provider,
                decider=decider,
                ring=ring,
                executor=sink,
                gate=gate,
                clock=clock,
                telemetry=tele,
                tasks=tasks,
                killswitch=killswitch,
                printer=on_brain_print,
                cursor=lambda: (float(sink.pointer[0]), float(sink.pointer[1])),
                ax_chain=None,
                front_app=None,
                config=BrainConfig(
                    max_turns=cfg.turns_for("drive" if live else "dry-run"),
                    max_seconds=cfg.max_seconds,
                    max_tokens=max(cfg.max_tokens, 800),
                    frames_per_turn=cfg.frames_per_turn,
                    app_response_timeout_s=cfg.app_response_timeout_s,
                    coordinate_space=cfg.coordinate_space,
                    language="",
                    dry_run=not live,
                    platform="linux",
                    draw=True,
                ),
            )
            brain_ref.append(brain)
            brain.note_task_id = req.id
            brain.hints.append(ANDROID_PLANNER_HINT)
            if capturer.used_placeholder:
                brain.hints.append(
                    "Screen Note: Wireless ADB is not connected yet, so the screenshot is a blank placeholder "
                    "in Dry-run mode. Answer the user's message directly with `say \"...\"`; if they requested a "
                    "real phone action, emit the dry-run commands or mention connecting Wireless ADB in Setup."
                )
            for prev in self._history[:-1]:
                brain.transcript.append(prev)

            self.status = "çalışıyor"
            self.log(
                f"=== Başladı ({self.mode.upper()}) | {self.shell.runner} "
                f"[{int(display.width_pt)}x{int(display.height_pt)}] | model={provider.name} ==="
            )
            result = await brain.run(prompt)
            on_brain_print("tur tamamlandı")

            if result.status == "done" and (rec := tasks.get(req.id)) and rec.status != "done":
                tasks.done(req.id)

            self.status = "hazır" if result.status in ("done", "asked", "unverified") else result.status

            if result.status == "error":
                reply_msg["kind"] = "error"
                err_txt = result.error or "Model yanıt veremedi."
                reply_msg["text"] = ("\n\n".join(spoken_parts) + f"\n\n⚠️ Hata: {err_txt}").strip()
            else:
                reply_msg["kind"] = "normal"
                summary = (result.summary or "").strip()
                if summary and summary != "done" and summary not in spoken_parts:
                    if spoken_parts:
                        reply_msg["text"] = "\n\n".join(spoken_parts) + f"\n\n✓ {summary}"
                    else:
                        reply_msg["text"] = summary
                elif spoken_parts:
                    reply_msg["text"] = "\n\n".join(spoken_parts)
                elif reply_msg["actions"]:
                    reply_msg["text"] = f"İşlem tamamlandı ({len(reply_msg['actions'])} adım çalıştırıldı)."
                else:
                    reply_msg["text"] = "Tamamlandı."

            self._history.append(f"Asistan: {reply_msg['text'][:300]}")
            self.log(f"=== Sonuç: {result.status} ({result.turns} tur, {result.commands} komut) ===")
        except Exception as exc:
            self.status = "hata"
            reply_msg["kind"] = "error"
            reply_msg["text"] = f"⚠️ {exc}"
            self.log(f"[error] {exc}")
        finally:
            if sink:
                sink.release_all()
            if capturer:
                capturer.stop()
            if tasks:
                tasks.close()
            if tele:
                tele.close()
            if _HAS_HTTPX:
                from freefall.providers._http import aclose_all

                await aclose_all()
            self.running = False
            self._confirm_info = None
            if self.status in ("düşünüyor...", "çalışıyor"):
                self.status = "durduruldu"


MANIFEST_JSON = json.dumps(
    {
        "name": "Freefall Android",
        "short_name": "Freefall",
        "start_url": "/",
        "display": "standalone",
        "background_color": "#0b0f17",
        "theme_color": "#0b0f17",
    }
).encode("utf-8")


async def _send_http(writer: asyncio.StreamWriter, status: int, content_type: str, body: bytes) -> None:
    reasons = {200: "OK", 400: "Bad Request", 404: "Not Found", 409: "Conflict", 500: "Error"}
    head = (
        f"HTTP/1.1 {status} {reasons.get(status, 'OK')}\r\n"
        f"Content-Type: {content_type}\r\n"
        f"Content-Length: {len(body)}\r\n"
        "Cache-Control: no-store\r\n"
        "Connection: close\r\n\r\n"
    ).encode("ascii")
    writer.write(head + body)
    await writer.drain()


async def _handle_client(svc: BridgeService, reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
    try:
        req_line = await asyncio.wait_for(reader.readline(), timeout=5.0)
        if not req_line:
            return
        parts = req_line.decode("latin-1").strip().split(" ")
        if len(parts) < 2:
            return
        method, target = parts[0].upper(), parts[1]
        content_len = 0
        while True:
            hline = await asyncio.wait_for(reader.readline(), timeout=5.0)
            if not hline or hline in (b"\r\n", b"\n"):
                break
            k, _, v = hline.decode("latin-1").partition(":")
            if k.strip().lower() == "content-length":
                content_len = min(int(v.strip() or 0), 262_144)
        raw_body = await asyncio.wait_for(reader.readexactly(content_len), timeout=5.0) if content_len > 0 else b""

        parsed = urlsplit(target)
        path = parsed.path

        if method in ("GET", "HEAD") and path in ("/", "/index.html"):
            html = UI_PATH.read_bytes() if UI_PATH.is_file() else b"<h1>Missing android/index.html</h1>"
            await _send_http(writer, 200, "text/html; charset=utf-8", b"" if method == "HEAD" else html)
            return
        if method in ("GET", "HEAD") and path == "/manifest.json":
            await _send_http(writer, 200, "application/manifest+json", b"" if method == "HEAD" else MANIFEST_JSON)
            return
        if method == "GET" and path == "/api/state":
            qs = parse_qs(parsed.query)
            since = int(qs.get("since", ["0"])[0] or 0)
            payload = json.dumps(svc.snapshot(since)).encode("utf-8")
            await _send_http(writer, 200, "application/json", payload)
            return

        if method != "POST":
            await _send_http(writer, 404, "application/json", b'{"error":"not found"}')
            return

        data = json.loads(raw_body.decode("utf-8") or "{}") if raw_body else {}

        if path == "/api/config":
            raw_vendor = str(data.get("vendor", "")).strip().lower()
            api_key = str(data.get("api_key", "")).strip()
            provider_spec = str(data.get("provider", "")).strip()
            vendor = _detect_vendor_from_key(api_key, raw_vendor) if api_key else raw_vendor

            if api_key and vendor in VENDOR_KEY_ENV:
                _save_env_var(VENDOR_KEY_ENV[vendor], api_key)
                if not provider_spec or split_spec(provider_spec)[0] != vendor:
                    provider_spec = VENDOR_DEFAULT_SPEC[vendor]
                svc.log(f"[kurulum] {VENDOR_KEY_ENV[vendor]} kaydedildi.")
            elif vendor == "fake" and not provider_spec:
                provider_spec = "fake:demo"

            if provider_spec:
                _save_env_var("FREEFALL_PROVIDER", provider_spec)
                svc.provider_override = provider_spec
                svc.log(f"[kurulum] Model: {provider_spec}")

            adb_pair = str(data.get("adb_pair", "")).strip()
            pair_code = str(data.get("pair_code", "")).strip()
            if adb_pair and pair_code:
                if shutil.which("adb"):
                    proc = await asyncio.to_thread(
                        subprocess.run,
                        ["adb", "pair", adb_pair, pair_code],
                        capture_output=True,
                        text=True,
                        timeout=12.0,
                    )
                    svc.log(f"[adb pair] {(proc.stdout or proc.stderr).strip()}")
                else:
                    svc.log("[error] adb kurulu değil! Termux: pkg install android-tools")

            adb_connect = str(data.get("adb_connect", "")).strip()
            if adb_connect:
                if shutil.which("adb"):
                    proc = await asyncio.to_thread(
                        subprocess.run,
                        ["adb", "connect", adb_connect],
                        capture_output=True,
                        text=True,
                        timeout=12.0,
                    )
                    svc.shell.serial = adb_connect
                    svc.shell.refresh()
                    svc.log(f"[adb connect] {(proc.stdout or proc.stderr).strip()}")
                else:
                    svc.log("[error] adb kurulu değil! Termux: pkg install android-tools")

            await _send_http(writer, 200, "application/json", json.dumps(svc.snapshot()).encode())
            return

        if path == "/api/mode":
            mode = str(data.get("mode", "")).lower()
            if mode not in ("dry-run", "drive"):
                await _send_http(writer, 400, "application/json", b'{"error":"mode must be dry-run or drive"}')
                return
            if svc.running:
                await _send_http(writer, 409, "application/json", b'{"error":"cannot switch mode while running"}')
                return
            svc.mode = mode
            svc.log(f"[mod] {mode.upper()} seçildi")
            await _send_http(writer, 200, "application/json", json.dumps({"ok": True, "mode": svc.mode}).encode())
            return

        if path == "/api/run":
            prompt = str(data.get("prompt", "")).strip()
            if not prompt:
                await _send_http(writer, 400, "application/json", b'{"error":"prompt is required"}')
                return
            if svc.running:
                await _send_http(writer, 409, "application/json", b'{"error":"already running"}')
                return
            svc.start_run(prompt, mode=data.get("mode"))
            await _send_http(writer, 200, "application/json", b'{"ok":true}')
            return

        if path == "/api/stop":
            svc.stop()
            await _send_http(writer, 200, "application/json", b'{"ok":true}')
            return

        if path == "/api/confirm":
            ok = svc.answer_confirm(bool(data.get("approve")))
            await _send_http(writer, 200, "application/json", json.dumps({"ok": ok}).encode())
            return

        if path == "/api/clear":
            svc.logs.clear()
            svc.messages.clear()
            svc._history.clear()
            svc._add_message("assistant", "Sohbet temizlendi. Ne yapmamı istersiniz?", kind="info")
            await _send_http(writer, 200, "application/json", b'{"ok":true}')
            return

        await _send_http(writer, 404, "application/json", b'{"error":"not found"}')
    except Exception as exc:
        try:
            err = json.dumps({"error": str(exc)}).encode("utf-8")
            await _send_http(writer, 500, "application/json", err)
        except Exception:
            pass
    finally:
        writer.close()
        try:
            await writer.wait_closed()
        except Exception:
            pass


def _open_android_browser(url: str) -> None:
    if shutil.which("termux-open-url"):
        subprocess.run(["termux-open-url", url], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    elif shutil.which("am"):
        subprocess.run(
            ["am", "start", "-a", "android.intent.action.VIEW", "-d", url],
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )


def _looks_like_api_key(text: str) -> str | None:
    s = text.strip()
    if " " in s or len(s) < 20:
        return None
    if s.startswith("AIza"):
        return "gemini"
    if s.startswith("sk-or-"):
        return "openrouter"
    if s.startswith("sk-ant-"):
        return "anthropic"
    if s.startswith("sk-"):
        return "openai"
    return None


async def _terminal_repl(svc: BridgeService) -> None:
    if not sys.stdin or not sys.stdin.isatty():
        return
    cfg = _resolve_config(svc.provider_override)
    if not _has_provider_key(cfg):
        print("👉 İPUCU: API anahtarınızı (AIza... / sk-or-... / sk-...) direkt buraya yapıştırıp Enter'a basabilirsiniz!\n", flush=True)
    while True:
        try:
            line = await asyncio.to_thread(sys.stdin.readline)
        except Exception:
            return
        if not line:
            return
        text = line.strip()
        if not text:
            continue
        if svc._confirm_future and not svc._confirm_future.done():
            low = text.lower()
            if low in ("e", "evet", "y", "yes", "onayla"):
                svc.answer_confirm(True)
                print("✓ Onaylandı.", flush=True)
                continue
            if low in ("h", "hayir", "hayır", "n", "no", "reddet"):
                svc.answer_confirm(False)
                print("✗ Reddedildi.", flush=True)
                continue
        key_vendor = _looks_like_api_key(text)
        if key_vendor:
            _save_env_var(VENDOR_KEY_ENV[key_vendor], text)
            spec = VENDOR_DEFAULT_SPEC[key_vendor]
            _save_env_var("FREEFALL_PROVIDER", spec)
            svc.provider_override = spec
            print(f"\n✓ {VENDOR_KEY_ENV[key_vendor]} kaydedildi (Model: {spec})! Şimdi mesaj veya görev yazın:\n", flush=True)
            continue
        low = text.lower()
        if low in ("/drive", "drive"):
            svc.mode = "drive"
            print("✓ Mod: DRIVE (Canlı Telefon Kontrolü)", flush=True)
            continue
        if low in ("/dry", "dry", "dry-run"):
            svc.mode = "dry-run"
            print("✓ Mod: DRY-RUN (Test)", flush=True)
            continue
        if low in ("/stop", "stop", "dur"):
            svc.stop()
            continue
        if svc.running:
            print("⏳ Görev çalışıyor ('dur' yazarak durdurabilirsiniz).", flush=True)
            continue
        svc.start_run(text)
        if svc._task:
            await svc._task
            print(f"\n🤖 Asistan: {svc.messages[-1]['text']}\n", flush=True)


async def serve(host: str, port: int, svc: BridgeService, open_browser: bool = False) -> None:
    bind_host: Any = None if host in ("0.0.0.0", "") else host
    server = None
    chosen_port = port
    for candidate in (port, port + 1, port + 2):
        try:
            server = await asyncio.start_server(
                lambda r, w: _handle_client(svc, r, w), bind_host, candidate, reuse_address=True
            )
            chosen_port = candidate
            break
        except OSError:
            try:
                server = await asyncio.start_server(
                    lambda r, w: _handle_client(svc, r, w), "0.0.0.0", candidate, reuse_address=True
                )
                chosen_port = candidate
                break
            except OSError:
                continue
    if server is None:
        raise RuntimeError(f"Port {port}-{port+2} açılamadı!")

    url = f"http://127.0.0.1:{chosen_port}"
    print("\n========================================================", flush=True)
    print(f" ✓ WEB ARAYÜZÜ HAZIR : {url}", flush=True)
    print(f" ✓ TERMUX SOHBET     : Direkt buraya da yazabilirsiniz!", flush=True)
    print(" ÖNEMLİ: Tarayıcıdayken Termux arka planda açık kalsın.", flush=True)
    print("========================================================\n", flush=True)
    pil_tag = "pillow" if _PILImage is not None else "stdlib-png"
    http_tag = "httpx" if _HAS_HTTPX else "stdlib-https"
    svc.log(f"Sunucu hazır -> {url} ({svc.shell.runner}, {pil_tag}, {http_tag})")

    if open_browser:
        asyncio.get_running_loop().run_in_executor(None, _open_android_browser, url)
    repl_task = asyncio.create_task(_terminal_repl(svc))
    try:
        async with server:
            await server.serve_forever()
    finally:
        repl_task.cancel()


def main() -> int:
    ap = argparse.ArgumentParser(description="Freefall Android bridge (ADB / Shizuku rish)")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--runner", choices=["auto", "adb", "rish"], default=os.environ.get("FREEFALL_RUNNER", "auto"))
    ap.add_argument("--serial", help="ADB device serial (e.g. 127.0.0.1:37891)")
    ap.add_argument("--provider", help="Override Freefall provider spec (vendor:model)")
    ap.add_argument("--open-browser", action="store_true", help="Open Android browser once HTTP server is listening")
    args = ap.parse_args()

    svc = BridgeService(runner=args.runner, serial=args.serial, provider=args.provider)
    try:
        asyncio.run(serve(args.host, args.port, svc, open_browser=args.open_browser))
    except KeyboardInterrupt:
        svc.stop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
