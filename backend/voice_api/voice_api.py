#!/usr/bin/env python3
"""Hermes Mobile voice endpoint (:8174) — contract docs/ses-api-sozlesmesi.md v1.

  GET  /health      -> {"ok":true,"stt":"acik|kapali","engines":{...}}
  POST /transcribe  multipart field `audio` (<= 60 s) -> {"text":"...","lang":"tr"}
  POST /synthesize  JSON {"text":"...","engine":"kahya|..."} -> audio/ogg (Opus)

Auth: header X-Hermes-Session-Token (or Authorization: Bearer) must equal the Hermes
dashboard session token in ~/.hermes/.env; anything else is 403 (fail-closed, constant time).
STT: whisper.cpp (whisper-cli) with a local ggml model. TTS: the local Hermes voice-center
(OpenAI-compatible /v1/audio/speech, Turkish "okur" voice), converted to Opus with ffmpeg.
Standard library only; nothing is sent off this machine.
"""
from __future__ import annotations

import hmac
import json
import os
import shutil
import subprocess
import tempfile
import threading
import urllib.request
from email.parser import BytesParser
from email.policy import default as email_policy
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HOME = Path.home()
ENV_FILE = Path(os.environ.get("VOICE_API_ENV", HOME / ".hermes/.env"))
PORT = int(os.environ.get("VOICE_API_PORT", "8174"))
BIND = os.environ.get("VOICE_API_BIND", "0.0.0.0")
BIN = "/opt/homebrew/bin"
FFMPEG = shutil.which("ffmpeg") or f"{BIN}/ffmpeg"
WHISPER = shutil.which("whisper-cli") or f"{BIN}/whisper-cli"
WHISPER_MODELS = [
    Path(p) for p in os.environ.get("VOICE_API_WHISPER_MODELS", ":".join([
        "/Volumes/EX/FVTR-SES/modeller/whisper/ggml-large-v3-turbo-q8_0.bin",
        "/Volumes/EX/SYSTEM_CACHES/user-cache/whisper/ggml-large-v3-turbo.bin",
        "/Volumes/EX/007-HERMES-M4-LIVE/20-HERMES/models/whisper/ggml-small.bin",
    ])).split(":") if p
]
VC_URL = os.environ.get("VOICE_CENTER_URL", "http://127.0.0.1:8792")
VC_TOKEN_FILE = Path(os.environ.get(
    "VOICE_CENTER_TOKEN_FILE", HOME / "Library/Application Support/HermesVoice/auth_token"))
VC_VOICE = os.environ.get("VOICE_CENTER_VOICE", "okur-default")
ENGINES = ("kahya", "chatterbox", "kadin", "pocket-kadin", "pocket-erkek", "ema")
MAX_UPLOAD = 25 * 1024 * 1024
MAX_TEXT = 4000
STT_LOCK = threading.Semaphore(1)  # one whisper run at a time: bounded CPU/RAM


def _env_token() -> str:
    try:
        for line in ENV_FILE.read_text(encoding="utf-8").splitlines():
            key, sep, value = line.strip().removeprefix("export ").partition("=")
            if sep and key.strip() == "HERMES_DASHBOARD_SESSION_TOKEN":
                return value.strip().strip("\"'")
    except OSError:
        pass
    return ""


def _whisper_model() -> Path | None:
    return next((m for m in WHISPER_MODELS if m.is_file()), None)


def _vc_token() -> str:
    try:
        return VC_TOKEN_FILE.read_text(encoding="utf-8").strip()
    except OSError:
        return ""


def _vc_ok() -> bool:
    try:
        with urllib.request.urlopen(VC_URL + "/v1/speech/health", timeout=3) as r:
            return json.loads(r.read(65536)).get("status") == "ok"
    except Exception:
        return False


def _run(cmd: list[str], timeout: int) -> subprocess.CompletedProcess:
    return subprocess.run(cmd, capture_output=True, timeout=timeout, check=False)


def transcribe(audio: bytes, name: str) -> str:
    model = _whisper_model()
    if model is None:
        raise RuntimeError("Konuşma tanıma modeli bulunamadı (harici disk takılı mı?)")
    with tempfile.TemporaryDirectory(prefix="voice-api-") as tmp:
        src = Path(tmp) / ("in" + (Path(name).suffix[:8] or ".bin"))
        wav = Path(tmp) / "in16.wav"
        src.write_bytes(audio)
        conv = _run([FFMPEG, "-v", "error", "-y", "-i", str(src), "-t", "65", "-ar", "16000", "-ac", "1", str(wav)], 60)
        if conv.returncode != 0 or not wav.is_file():
            raise ValueError("Ses dosyası çözülemedi")
        with STT_LOCK:
            out = _run([WHISPER, "-m", str(model), "-l", "tr", "-nt", "-np", "-f", str(wav)], 180)
        if out.returncode != 0:
            raise RuntimeError("Konuşma tanıma başarısız")
        return " ".join(out.stdout.decode("utf-8", "replace").split()).strip()


def synthesize(text: str) -> bytes:
    body = json.dumps({"model": "okur", "input": text, "voice": VC_VOICE}).encode()
    req = urllib.request.Request(VC_URL + "/v1/audio/speech", data=body, method="POST",
                                 headers={"Content-Type": "application/json", "Authorization": "Bearer " + _vc_token()})
    with urllib.request.urlopen(req, timeout=240) as r:
        wav = r.read(64 * 1024 * 1024)
    with tempfile.TemporaryDirectory(prefix="voice-api-") as tmp:
        src, dst = Path(tmp) / "out.wav", Path(tmp) / "out.ogg"
        src.write_bytes(wav)
        conv = _run([FFMPEG, "-v", "error", "-y", "-i", str(src), "-c:a", "libopus", "-b:a", "32k", str(dst)], 120)
        if conv.returncode != 0 or not dst.is_file():
            raise RuntimeError("Ses dönüştürülemedi")
        return dst.read_bytes()


def _multipart_audio(content_type: str, body: bytes) -> tuple[bytes, str] | None:
    msg = BytesParser(policy=email_policy).parsebytes(
        b"Content-Type: " + content_type.encode("latin-1") + b"\r\nMIME-Version: 1.0\r\n\r\n" + body)
    if not msg.is_multipart():
        return None
    for part in msg.iter_parts():
        if part.get_param("name", header="content-disposition") == "audio":
            return part.get_payload(decode=True) or b"", part.get_filename() or "audio.ogg"
    return None


class Handler(BaseHTTPRequestHandler):
    server_version = "HermesVoiceAPI/1"

    def log_message(self, fmt, *args):  # no request lines with tokens/paths in the log
        pass

    def _json(self, code: int, payload: dict) -> None:
        data = json.dumps(payload, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _authorized(self) -> bool:
        expected = _env_token()
        given = self.headers.get("X-Hermes-Session-Token", "")
        auth = self.headers.get("Authorization", "")
        if not given and auth.lower().startswith("bearer "):
            given = auth[7:].strip()
        return bool(expected) and hmac.compare_digest(given.encode(), expected.encode())

    def _body(self) -> bytes | None:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0 or length > MAX_UPLOAD:
            return None
        return self.rfile.read(length)

    def do_GET(self):
        if not self._authorized():
            return self._json(403, {"error": "yetkisiz"})
        if self.path.split("?")[0] != "/health":
            return self._json(404, {"error": "bulunamadi"})
        tts = "hazir" if _vc_ok() else "kapali"
        return self._json(200, {"ok": True, "stt": "acik" if _whisper_model() else "kapali",
                                "engines": {e: tts for e in ENGINES}})

    def do_POST(self):
        if not self._authorized():
            return self._json(403, {"error": "yetkisiz"})
        path = self.path.split("?")[0]
        body = self._body()
        if body is None:
            return self._json(413 if int(self.headers.get("Content-Length") or 0) > MAX_UPLOAD else 400,
                              {"error": "gövde boş ya da çok büyük"})
        try:
            if path == "/transcribe":
                found = _multipart_audio(self.headers.get("Content-Type", ""), body)
                if not found or not found[0]:
                    return self._json(400, {"error": "audio alanı yok"})
                return self._json(200, {"text": transcribe(*found), "lang": "tr"})
            if path == "/synthesize":
                data = json.loads(body.decode("utf-8"))
                text = str(data.get("text", "")).strip()
                if not text:
                    return self._json(400, {"error": "metin boş"})
                if len(text) > MAX_TEXT:
                    return self._json(413, {"error": "metin çok uzun"})
                audio = synthesize(text)
                self.send_response(200)
                self.send_header("Content-Type", "audio/ogg")
                self.send_header("Content-Length", str(len(audio)))
                self.end_headers()
                self.wfile.write(audio)
                return
            return self._json(404, {"error": "bulunamadi"})
        except ValueError as e:
            return self._json(400, {"error": str(e)})
        except subprocess.TimeoutExpired:
            return self._json(504, {"error": "zaman aşımı"})
        except Exception as e:  # never echo internals
            return self._json(502, {"error": str(e)[:200] if isinstance(e, RuntimeError) else "ses servisi hatası"})


def _warm_model_cache() -> None:
    """Read the whisper model once so the first recording after boot is not ~70 s slow."""
    model = _whisper_model()
    if model is None:
        return
    try:
        with model.open("rb") as f:
            while f.read(8 * 1024 * 1024):
                pass
    except OSError:
        pass


def main() -> None:
    threading.Thread(target=_warm_model_cache, daemon=True).start()
    ThreadingHTTPServer.daemon_threads = True
    ThreadingHTTPServer((BIND, PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
