#!/usr/bin/env python3
"""Minimal Android (Termux + Wireless ADB / Shizuku rish) bridge for Freefall."""

from __future__ import annotations

import argparse
import asyncio
import io
import json
import os
import shlex
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlsplit

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "src"
if str(SRC) not in sys.path:
    sys.path.insert(0, str(SRC))

ENV_FILE = ROOT / ".env"
try:
    from dotenv import load_dotenv

    load_dotenv(ENV_FILE)
except ImportError:
    if ENV_FILE.is_file():
        for _line in ENV_FILE.read_text(encoding="utf-8", errors="ignore").splitlines():
            _s = _line.strip()
            if _s and not _s.startswith("#") and "=" in _s:
                _k, _, _v = _s.partition("=")
                os.environ.setdefault(_k.strip(), _v.strip().strip("\"'"))

from PIL import Image  # noqa: E402

from freefall import __version__  # noqa: E402
from freefall.act.events import HeldState, OSEvent  # noqa: E402
from freefall.act.executor import ExecResult  # noqa: E402
from freefall.act.mapping import Mapping  # noqa: E402
from freefall.brain import Brain, BrainConfig  # noqa: E402
from freefall.capture.capturer import Capturer  # noqa: E402
from freefall.capture.gate import ChangeGate, downscale  # noqa: E402
from freefall.capture.ring import FrameRing  # noqa: E402
from freefall.clock import SessionClock  # noqa: E402
from freefall.commands import ELEMENT_VERBS, Command, describe_command  # noqa: E402
from freefall.config import Config, load_config, split_spec  # noqa: E402
from freefall.decide import get_decider  # noqa: E402
from freefall.providers import get_provider  # noqa: E402
from freefall.providers._http import aclose_all  # noqa: E402
from freefall.safety import KillSwitch, SafetyGate, Verdict  # noqa: E402
from freefall.tasks import TaskStore  # noqa: E402
from freefall.telemetry import Telemetry  # noqa: E402
from freefall.typed_text import scrub as scrub_typed  # noqa: E402
from freefall.types import DisplayGeometry, Frame  # noqa: E402

ANDROID_KEYS: dict[str, int] = {
    "return": 66,
    "enter": 66,
    "keypadenter": 160,
    "escape": 111,
    "back": 4,
    "home": 3,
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

FALLBACK_PROVIDERS = (
    ("gemini", "GEMINI_API_KEY", "gemini:gemini-2.5-flash"),
    ("openrouter", "OPENROUTER_API_KEY", "openrouter:anthropic/claude-haiku-5.5"),
    ("anthropic", "ANTHROPIC_API_KEY", "anthropic:claude-haiku-5-5"),
    ("openai", "OPENAI_API_KEY", "openai:gpt-6-luna"),
    ("deepseek", "DEEPSEEK_API_KEY", "deepseek:deepseek-chat"),
)

VENDOR_KEY_ENV = {v: env for v, env, _ in FALLBACK_PROVIDERS}
VENDOR_DEFAULT_SPEC = {v: spec for v, _, spec in FALLBACK_PROVIDERS}

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
UI_PATH = Path(__file__).resolve().with_name("index.html")


def _save_env_var(key: str, value: str) -> None:
    os.environ[key] = value
    lines = ENV_FILE.read_text(encoding="utf-8", errors="ignore").splitlines() if ENV_FILE.is_file() else []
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
    ENV_FILE.write_text("\n".join(out) + "\n", encoding="utf-8")
    try:
        ENV_FILE.chmod(0o600)
    except OSError:
        pass


class AndroidShell:
    """Executes screen capture and `input` commands over `adb` or Shizuku `rish`."""

    def __init__(self, runner: str = "auto", serial: str | None = None, timeout_s: float = 8.0):
        self.prefer = runner
        self.serial = serial or os.environ.get("ANDROID_SERIAL") or os.environ.get("FREEFALL_ADB_SERIAL")
        self.timeout_s = timeout_s
        self.runner = self._pick_runner(runner)

    def _adb_base(self) -> list[str]:
        return ["adb", "-s", self.serial] if self.serial else ["adb"]

    def is_connected(self) -> bool:
        if self.runner == "rish":
            return shutil.which("rish") is not None
        if not shutil.which("adb"):
            return False
        try:
            out = subprocess.check_output(
                [*self._adb_base(), "get-state"], stderr=subprocess.DEVNULL, timeout=1.5, text=True
            )
            return "device" in out
        except Exception:
            return False

    def _pick_runner(self, prefer: str) -> str:
        if prefer in ("adb", "rish"):
            return prefer
        if shutil.which("adb"):
            try:
                out = subprocess.check_output(
                    [*self._adb_base(), "get-state"], stderr=subprocess.DEVNULL, timeout=1.5, text=True
                )
                if "device" in out:
                    return "adb"
            except Exception:
                pass
        if shutil.which("rish"):
            return "rish"
        return "adb"

    def refresh(self) -> str:
        self.runner = self._pick_runner(self.prefer)
        return self.runner

    def run(self, shell_cmd: str) -> str:
        argv = ["rish", "-c", shell_cmd] if self.runner == "rish" else [*self._adb_base(), "shell", shell_cmd]
        proc = subprocess.run(argv, capture_output=True, timeout=self.timeout_s, text=True)
        if proc.returncode != 0:
            err = (proc.stderr or proc.stdout or f"exit {proc.returncode}").strip()
            raise RuntimeError(f"{self.runner} failed: {err}")
        return proc.stdout

    def screencap(self) -> bytes:
        argv = (
            ["rish", "-c", "screencap -p"]
            if self.runner == "rish"
            else [*self._adb_base(), "exec-out", "screencap", "-p"]
        )
        proc = subprocess.run(argv, capture_output=True, timeout=self.timeout_s)
        raw = proc.stdout
        if proc.returncode != 0 or not raw:
            err = proc.stderr.decode("utf-8", "replace").strip() or f"exit {proc.returncode}"
            raise RuntimeError(
                f"{self.runner} screencap failed ({err}). Connect Wireless ADB or Shizuku first."
            )
        if not raw.startswith(PNG_MAGIC) and raw.startswith(b"\x89PNG\r\r\n\x1a\r\n"):
            raw = raw.replace(b"\r\n", b"\n")
        idx = raw.find(PNG_MAGIC)
        if idx > 0:
            raw = raw[idx:]
        return raw


class AndroidCaptureBackend:
    name = "android-screencap"

    def __init__(self, shell: AndroidShell):
        self.shell = shell

    def grab(self, display: DisplayGeometry, max_edge: int) -> Image.Image:
        raw = self.shell.screencap()
        with Image.open(io.BytesIO(raw)) as im:
            img = im.convert("RGB")
        display.width_pt = float(img.width)
        display.height_pt = float(img.height)
        display.scale = 1.0
        return downscale(img, max_edge)


class AndroidCommandSink:
    """Implements Freefall's CommandSink protocol via Android `input` commands."""

    def __init__(
        self,
        shell: AndroidShell,
        clock: SessionClock,
        killswitch: KillSwitch,
        display: DisplayGeometry,
        live: bool,
        log_fn,
    ):
        self.shell = shell
        self.clock = clock
        self.killswitch = killswitch
        self.display = display
        self.live = live
        self.log = log_fn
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
        v, a = cmd.args and cmd.verb or cmd.verb, cmd.args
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
            text = str(a.get("text", ""))
            if not text.isascii():
                raise ValueError("Android `input text` supports ASCII only; tap on-screen keys for non-ASCII")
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
            if keyset in ({"cmd", "h"}, {"cmd", "space"}):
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
            codes = [ANDROID_KEYS[k] for k in keys if k in ANDROID_KEYS]
            if not codes:
                raise ValueError(f"unsupported Android key combo: {'+'.join(keys)}")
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
            res.error = "element commands unavailable on Android; use pixel coordinates"
            return res
        if cmd.verb in ("open", "copy") and self.live:
            res.error = f"{cmd.verb} is unavailable on Android; use touch/key gestures"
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
            shown = "input text <redacted>" if scmd.startswith("input text ") else scmd
            if not self.live:
                self.log(f"[dry-run] {shown}")
            else:
                try:
                    await asyncio.to_thread(self.shell.run, scmd)
                    self.log(f"[drive] {shown}")
                except Exception as exc:
                    res.error = str(exc)
                    break
                if index + 1 < len(shell_cmds):
                    await asyncio.sleep(0.05)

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
    if not env_provider and cfg.api_key(vendor) is None:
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


def _decider_has_key(cfg: Config, spec: str) -> bool:
    vendor, rest = split_spec(spec)
    if vendor in {"local", "heuristic", "none", "fake", "ollama", "lmstudio", "vllm", "openai-compatible"}:
        return True
    if vendor == "structured":
        return _decider_has_key(cfg, rest)
    mapped = {"openai-decisions": "openai", "decisions": "openai", "gemini-decision": "gemini"}.get(vendor, vendor)
    return cfg.api_key(mapped) is not None


class BridgeService:
    """Manages Freefall sessions and exposes state to the mobile HTTP PWA."""

    def __init__(self, runner: str = "auto", serial: str | None = None, provider: str | None = None):
        self.shell = AndroidShell(runner=runner, serial=serial)
        self.provider_override = provider
        self.mode: str = "dry-run"
        self.running: bool = False
        self.status: str = "idle"
        self.logs: list[str] = []
        self.killswitch: KillSwitch | None = None
        self._task: asyncio.Task | None = None
        self._confirm_future: asyncio.Future[bool] | None = None
        self._confirm_info: dict[str, str] | None = None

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
        self.log(f"[safety] Confirm needed: {desc} ({verdict.reason})")
        try:
            async with asyncio.timeout(60.0):
                return await fut
        except Exception:
            self.log("[safety] Confirmation timed out -> denied")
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
            self.killswitch.trigger("user pressed stop")
            self.log("[stop] Kill switch triggered")
        if self._confirm_future and not self._confirm_future.done():
            self._confirm_future.set_result(False)

    def start_run(self, prompt: str, mode: str | None = None) -> None:
        if self.running:
            raise RuntimeError("A task is already running; stop it first.")
        if mode in ("dry-run", "drive"):
            self.mode = mode
        self.running = True
        self.status = "starting"
        self._task = asyncio.create_task(self._execute_run(prompt))

    async def _execute_run(self, prompt: str) -> None:
        live = self.mode == "drive"
        clock = SessionClock()
        cfg = _resolve_config(self.provider_override)
        cfg.dry_run = not live
        killswitch = KillSwitch()
        self.killswitch = killswitch
        tele: Telemetry | None = None
        tasks: TaskStore | None = None
        capturer: Capturer | None = None
        sink: AndroidCommandSink | None = None
        try:
            self.shell.refresh()
            if not _has_provider_key(cfg):
                raise RuntimeError("Missing API key! Tap 'Setup' at top-right to paste your API key.")
            provider = get_provider(cfg.provider, cfg)
            decider_spec = cfg.decider if _decider_has_key(cfg, cfg.decider) else "local"
            decider = get_decider(decider_spec, cfg)
            tele = Telemetry(cfg.runs_dir, clock)
            display = DisplayGeometry(0, 0.0, 0.0, 1080.0, 2400.0, 1.0, True)
            backend = AndroidCaptureBackend(self.shell)
            await asyncio.to_thread(backend.grab, display, cfg.max_edge)

            ring = FrameRing(cfg.ring_size)
            loop = asyncio.get_running_loop()
            sink = AndroidCommandSink(self.shell, clock, killswitch, display, live=live, log_fn=self.log)

            def on_lost() -> None:
                killswitch.trigger("android screencap lost")
                loop.call_soon_threadsafe(sink.release_all)

            capturer = Capturer(
                backend,
                display,
                clock,
                ring,
                fps=min(cfg.fps, 2.0),
                max_edge=cfg.max_edge,
                jpeg_quality=cfg.jpeg_quality,
                gate=ChangeGate(cfg.change_threshold, cfg.heartbeat_s),
                on_capture_lost=on_lost,
            )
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
                printer=lambda msg: self.log(f"[{clock.now():6.2f}s] {msg}"),
                cursor=lambda: (float(sink.pointer[0]), float(sink.pointer[1])),
                ax_chain=None,
                front_app=None,
                config=BrainConfig(
                    max_turns=cfg.turns_for("drive" if live else "dry-run"),
                    max_seconds=cfg.max_seconds,
                    max_tokens=cfg.max_tokens,
                    frames_per_turn=cfg.frames_per_turn,
                    app_response_timeout_s=cfg.app_response_timeout_s,
                    coordinate_space=cfg.coordinate_space,
                    language=cfg.stt_language,
                    dry_run=not live,
                    platform="linux",
                    draw=False,
                ),
            )
            brain.note_task_id = req.id
            self.status = "running"
            self.log(
                f"=== Run ({self.mode.upper()}) via {self.shell.runner} "
                f"[{int(display.width_pt)}x{int(display.height_pt)}] model={provider.name} ==="
            )
            self.log(f"Task: {prompt}")
            result = await brain.run(prompt)
            if result.status == "done" and (rec := tasks.get(req.id)) and rec.status != "done":
                tasks.done(req.id)
            self.status = result.status
            summary = f": {result.summary}" if result.summary else ""
            err = f" [{result.error}]" if result.error else ""
            self.log(f"=== Result: {result.status} ({result.turns} turns, {result.commands} cmds){summary}{err} ===")
        except Exception as exc:
            self.status = "error"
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
            await aclose_all()
            self.running = False
            self._confirm_info = None
            if self.status in ("starting", "running"):
                self.status = "stopped"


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
            vendor = str(data.get("vendor", "")).strip().lower()
            api_key = str(data.get("api_key", "")).strip()
            provider_spec = str(data.get("provider", "")).strip()
            if api_key and vendor in VENDOR_KEY_ENV:
                _save_env_var(VENDOR_KEY_ENV[vendor], api_key)
                if not provider_spec:
                    provider_spec = VENDOR_DEFAULT_SPEC[vendor]
                svc.log(f"[setup] Saved {VENDOR_KEY_ENV[vendor]} to .env")
            if provider_spec:
                _save_env_var("FREEFALL_PROVIDER", provider_spec)
                svc.provider_override = provider_spec
                svc.log(f"[setup] Provider set to {provider_spec}")

            adb_pair = str(data.get("adb_pair", "")).strip()
            pair_code = str(data.get("pair_code", "")).strip()
            if adb_pair and pair_code and shutil.which("adb"):
                proc = await asyncio.to_thread(
                    subprocess.run, ["adb", "pair", adb_pair, pair_code], capture_output=True, text=True, timeout=10.0
                )
                svc.log(f"[adb pair] {(proc.stdout or proc.stderr).strip()}")

            adb_connect = str(data.get("adb_connect", "")).strip()
            if adb_connect and shutil.which("adb"):
                proc = await asyncio.to_thread(
                    subprocess.run, ["adb", "connect", adb_connect], capture_output=True, text=True, timeout=10.0
                )
                svc.shell.serial = adb_connect
                svc.shell.refresh()
                svc.log(f"[adb connect] {(proc.stdout or proc.stderr).strip()}")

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
            svc.log(f"[mode] Switched to {mode.upper()}")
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


async def serve(host: str, port: int, svc: BridgeService) -> None:
    server = await asyncio.start_server(lambda r, w: _handle_client(svc, r, w), host, port, reuse_address=True)
    print(f"\n==========================================", flush=True)
    print(f" SERVER RUNNING: http://127.0.0.1:{port}", flush=True)
    print(f"==========================================\n", flush=True)
    svc.log(f"Server ready on http://127.0.0.1:{port} (runner={svc.shell.runner}, mode={svc.mode})")
    async with server:
        await server.serve_forever()


def main() -> int:
    ap = argparse.ArgumentParser(description="Freefall Android bridge (ADB / Shizuku rish)")
    ap.add_argument("--host", default="0.0.0.0")
    ap.add_argument("--port", type=int, default=8765)
    ap.add_argument("--runner", choices=["auto", "adb", "rish"], default=os.environ.get("FREEFALL_RUNNER", "auto"))
    ap.add_argument("--serial", help="ADB device serial (e.g. 127.0.0.1:37891)")
    ap.add_argument("--provider", help="Override Freefall provider spec (vendor:model)")
    args = ap.parse_args()

    svc = BridgeService(runner=args.runner, serial=args.serial, provider=args.provider)
    try:
        asyncio.run(serve(args.host, args.port, svc))
    except KeyboardInterrupt:
        svc.stop()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
