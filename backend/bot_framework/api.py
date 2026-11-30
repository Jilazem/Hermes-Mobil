"""V5-5 — yerel HTTP API (stdlib only, dış bağımlılık yok).

Varsayılan olarak YALNIZ 127.0.0.1'e bağlanır (genel paylaşım yok). LAN'a
açılacaksa `--host 0.0.0.0 --token <değer>` verilir; token ortamdan/CLI'dan
gelir, bot tanımına ASLA yazılmaz.

Yollar:
  GET    /health
  GET    /api/templates
  GET    /api/tools                       yetenek kataloğu
  GET    /api/bots
  POST   /api/bots                       {name, persona, emoji?, tools?, model?,
                                          think_mode?, welcome_message?, profile?}
  POST   /api/bots/from-template         {key, overrides?}
  POST   /api/bots/import                {format:"hermes-bot", version, bot:{...}}
  GET    /api/bots/{id}
  PATCH  /api/bots/{id}                  kısmi güncelleme
  DELETE /api/bots/{id}
  GET    /api/bots/{id}/export           taşınabilir JSON paketi
  POST   /api/bots/{id}/chat             {message, session_id?}
  GET    /api/sessions/{id}
  GET    /api/sessions?bot_id={id}
(14 uç; yöntem+yol çifti sayısı)
"""
from __future__ import annotations

import hmac
import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, Optional, Tuple
from urllib.parse import parse_qs, urlparse

from .chat import ChatEngine, ChatError
from .models import Bot, BotValidationError, TOOL_CATALOG
from .store import BotStore, import_payload
from .templates import bot_from_template, list_templates

MAX_BODY = 1_000_000  # 1 MB — bot tanımı ve sohbet turu için fazlasıyla yeterli
MAX_DRAIN = 8_000_000  # sınır aşımında istemciye 400'ü ulaştırmak için okunacak üst sınır


class Api:
    """Yönlendirme + iş kuralları. HTTP'den bağımsız (testte doğrudan çağrılabilir)."""

    def __init__(self, store: BotStore, engine: Optional[ChatEngine] = None):
        self.store = store
        self.engine = engine or ChatEngine(store)
        from .studio_jobs import StudioJobs
        self.jobs = StudioJobs(store)

    # ---- botlar --------------------------------------------------------
    def create_bot(self, payload: Dict[str, Any], now: Optional[int] = None) -> Bot:
        if not isinstance(payload, dict):
            raise BotValidationError("invalid_payload", "Gövde nesne olmalı")
        data = dict(payload)
        data.pop("id", None)
        # A new bot with no model choice runs on the live Nous free pool with automatic
        # failover. Any explicit binding or model (paid overrides included) is kept as sent.
        if not any(data.get(k) for k in ("model_binding", "model", "model_override", "provider_override")):
            data["model_binding"] = "nous_free"
        bot = Bot.from_dict(data, now=now)
        return self.store.save_bot(bot, now=now)

    def create_from_template(
        self, key: str, overrides: Optional[Dict[str, Any]] = None, now: Optional[int] = None
    ) -> Bot:
        if overrides is not None and not isinstance(overrides, dict):
            raise BotValidationError("invalid_payload", "overrides nesne (JSON object) olmalı")
        if key.startswith('grok:'):
            from .studio_catalog import create_from_catalog
            bot = create_from_catalog(key, now)
            if overrides:
                readonly_meta = ("id", "created_at", "updated_at", "schema_version")
                readonly_policy = ("template_source_id", "template_version", "approval_never", "approval_ask", "tools")
                for k in overrides:
                    if k in readonly_meta:
                        raise BotValidationError("readonly_field", "Salt okunur alan: %s" % k)
                    if k in readonly_policy:
                        raise BotValidationError("readonly_policy", "Kaynak şablonun güvenlik sözleşmesi değiştirilemez.")
                bot = Bot.from_dict({**bot.to_dict(), **overrides}, now=now)
            return self.store.save_bot(bot, now=now)
        bot = bot_from_template(key, overrides=overrides, now=now)
        return self.store.save_bot(bot, now=now)

    def patch_bot(self, bot_id: str, payload: Dict[str, Any], now: Optional[int] = None) -> Bot:
        current = self.store.get_bot(bot_id)
        if current is None:
            raise ChatError("bot_not_found", "Bot bulunamadı")
        if not isinstance(payload, dict):
            raise BotValidationError("invalid_payload", "Gövde nesne olmalı")
        merged = current.to_dict()
        if payload.get("model_binding") in ("inherit", "nous_free"):
            for clear_key, default_val in (("model", ""), ("model_override", None), ("provider_override", None), ("reasoning_override", None)):
                if clear_key not in payload:
                    merged[clear_key] = default_val
        for key, value in payload.items():
            if current.template_source_id and key in ('template_source_id','template_version','approval_never','approval_ask'):
                raise BotValidationError('readonly_policy','Kaynak şablonun güvenlik sözleşmesi değiştirilemez.')
            if key in ("id", "created_at", "updated_at", "schema_version"):
                raise BotValidationError("readonly_field", "Salt okunur alan: %s" % key)
            merged[key] = value
        updated = Bot.from_dict(merged, now=now)
        updated.id = bot_id
        return self.store.save_bot(updated, now=now)

    def ack_session(self, session_id: str) -> Dict[str, Any]:
        session = self.store.get_session(session_id)
        if session is None:
            raise ChatError("session_not_found", "Oturum bulunamadı")
        ack = getattr(self.engine, "acknowledge_session", None)
        if callable(ack):
            return ack(session_id)
        return {"session_id": session_id, "state": "ready", "acknowledged": True}

    def export_bot(self, bot_id: str) -> Dict[str, Any]:
        bot = self.store.get_bot(bot_id)
        if bot is None:
            raise ChatError("bot_not_found", "Bot bulunamadı")
        return bot.to_export()

    def import_bot(self, payload: Any, now: Optional[int] = None) -> Bot:
        bot = import_payload(payload)
        return self.store.save_bot(bot, now=now)

    # ---- sohbet --------------------------------------------------------
    def chat(
        self,
        bot_id: str,
        message: str,
        session_id: Optional[str] = None,
        now: Optional[int] = None,
        publish_event: bool = True,
    ) -> Dict[str, Any]:
        bot = self.store.get_bot(bot_id)
        if bot is None:
            raise ChatError("bot_not_found", "Bot bulunamadı")
        if session_id:
            session = self.store.get_session(session_id)
            if session is None:
                raise ChatError("session_not_found", "Oturum bulunamadı")
            if session["bot_id"] != bot_id:
                raise ChatError("session_mismatch", "Oturum başka bir bota ait")
        else:
            session = self.engine.open_session(bot, now=now)
        result = self.engine.send(session["id"], message, now=now)
        result["welcome_message"] = bot.welcome_message
        if publish_event:
            import uuid
            try:self.jobs.publish_event('bot.reply:'+bot.id,result['session_id']+':'+uuid.uuid4().hex,{'bot_id':bot.id,'session_id':result['session_id'],'reply':result['reply'][:6000]})
            except Exception:result['event_delivery']='unavailable'
        return result


class Handler(BaseHTTPRequestHandler):
    server_version = "HermesBotFramework/1.0"
    api: Api
    token: Optional[str] = None

    # ---- yardımcılar ---------------------------------------------------
    def log_message(self, format: str, *args: Any) -> None:  # sessiz: journal'a yazılmaz
        return

    def _read_json_dict(self) -> Dict[str, Any]:
        body = self._read_json()
        if body is None:
            return {}
        if not isinstance(body, dict):
            raise BotValidationError("invalid_payload", "JSON gövdesi nesne (object) olmalı")
        return body

    def _send(self, status: int, payload: Optional[Any] = None, close: bool = False) -> None:
        body = b""
        if payload is not None:
            body = json.dumps(payload, ensure_ascii=False, indent=None).encode("utf-8")
        self.send_response(status)
        if payload is not None:
            self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        if close:
            self.send_header("Connection", "close")
            self.close_connection = True
        self.end_headers()
        if body:
            self.wfile.write(body)

    def _error(self, status: int, code: str, message: str) -> None:
        self._send(status, {"error": code, "message": message}, close=(code == "body_too_large"))

    def _read_json(self) -> Any:
        raw_length = self.headers.get("Content-Length") or 0
        try:
            length = int(raw_length)
        except (TypeError, ValueError):
            raise BotValidationError("invalid_content_length", "Content-Length sayı olmalı")
        if length <= 0:
            return None
        if length > MAX_BODY:
            # Gövdeyi (en çok MAX_DRAIN'e kadar) okuyup at ki istemci 400'ü alabilsin;
            # okunmamış gövde TCP RST üretir. MAX_DRAIN üstünde bağlantı kapatılır.
            drained = self.rfile.read(min(length, MAX_DRAIN))
            if len(drained) < length:
                self.close_connection = True
            raise BotValidationError("body_too_large", "Gövde 1 MB sınırını aşıyor")
        raw = self.rfile.read(length)
        try:
            return json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError):
            raise BotValidationError("invalid_json", "Gövde geçerli JSON değil")

    def _authorized(self) -> bool:
        if not self.token:
            return True
        header = self.headers.get("Authorization") or ""
        return hmac.compare_digest(header, "Bearer %s" % self.token)

    def _route(self, method: str) -> None:
        if not self._authorized():
            self._error(401, "unauthorized", "Yetkisiz")
            return
        parsed = urlparse(self.path)
        path = parsed.path.rstrip("/") or "/"
        query = parse_qs(parsed.query)
        parts = [p for p in path.split("/") if p]

        try:
            if method == 'GET' and path == '/api/studio/catalog':
                from .studio_catalog import catalog
                self._send(200,catalog()); return
            if path == '/api/studio/teams':
                if method == 'GET':self._send(200,{'teams':self.api.jobs.teams()});return
                if method == 'POST':
                    body=self._read_json_dict()
                    team=self.api.jobs.create_team(body['template_id']) if 'template_id' in body else self.api.jobs.save_team(body)
                    self._send(201,{'team':team});return
            if len(parts)==5 and parts[:4]==['api','studio','teams','member'] and method=='DELETE':
                self.api.jobs.remove_member(parts[4]);self._send(204);return
            if path == '/api/studio/jobs':
                if method == 'GET':self._send(200,{'jobs':self.api.jobs.list(),'runs':self.api.jobs.journal()});return
                if method == 'POST':self._send(201,{'job':self.api.jobs.create(self._read_json_dict())});return
            if path == '/api/studio/events' and method=='POST':
                event=self._read_json_dict()
                self.api.jobs.publish_event(event.get('name'),event.get('key'),event.get('payload'))
                self._send(202,{'accepted':True});return
            if len(parts)==5 and parts[:3]==['api','studio','jobs'] and method=='POST':
                self._send(200,{'job':self.api.jobs.control(parts[3],parts[4])});return
            if len(parts)==5 and parts[:3]==['api','studio','notifications'] and parts[4]=='ack' and method=='POST':
                self.api.jobs.acknowledge(parts[3]);self._send(200,{'acknowledged':True});return
            # GET /health
            if method == "GET" and path == "/health":
                self._send(200, {"ok": True, "bots": len(self.api.store.list_bots())})
                return

            # GET /api/templates
            if method == "GET" and path == "/api/templates":
                self._send(200, {"templates": list_templates()})
                return

            # GET /api/tools — yetenek kataloğu (UI çoklu seçim için)
            if method == "GET" and path == "/api/tools":
                tools = [
                    {"key": key, "label": label} for key, label in TOOL_CATALOG.items()
                ]
                self._send(200, {"tools": tools})
                return

            # GET/POST /api/bots
            if path == "/api/bots":
                if method == "GET":
                    self._send(
                        200,
                        {"bots": [b.public_view() for b in self.api.store.list_bots()]},
                    )
                    return
                if method == "POST":
                    bot = self.api.create_bot(self._read_json() or {})
                    self._send(201, {"bot": bot.public_view()})
                    return
                self._error(405, "method_not_allowed", "Yöntem desteklenmiyor")
                return

            # POST /api/bots/import
            if path == "/api/bots/import" and method == "POST":
                bot = self.api.import_bot(self._read_json())
                self._send(201, {"bot": bot.public_view()})
                return

            # POST /api/bots/from-template
            if path == "/api/bots/from-template" and method == "POST":
                body = self._read_json_dict()
                key = body.get("key")
                if not isinstance(key, str):
                    raise BotValidationError("template_unknown", "Şablon anahtarı gerekli")
                overrides = body.get("overrides")
                if overrides is None:
                    overrides = {}
                bot = self.api.create_from_template(key, overrides)
                self._send(201, {"bot": bot.public_view()})
                return

            # /api/bots/{id}[/export|/chat]
            if len(parts) >= 3 and parts[0] == "api" and parts[1] == "bots":
                bot_id = parts[2]
                if len(parts) == 3:
                    if method == "GET":
                        bot = self.api.store.get_bot(bot_id)
                        if bot is None:
                            self._error(404, "bot_not_found", "Bot bulunamadı")
                            return
                        self._send(200, {"bot": bot.public_view()})
                        return
                    if method == "PATCH":
                        bot = self.api.patch_bot(bot_id, self._read_json() or {})
                        self._send(200, {"bot": bot.public_view()})
                        return
                    if method == "DELETE":
                        if not self.api.store.delete_bot(bot_id):
                            self._error(404, "bot_not_found", "Bot bulunamadı")
                            return
                        self._send(204)
                        return
                if len(parts) == 4 and parts[3] == "export" and method == "GET":
                    self._send(200, self.api.export_bot(bot_id))
                    return
                if len(parts) == 4 and parts[3] == "chat" and method == "POST":
                    body = self._read_json_dict()
                    message = body.get("message")
                    session_id = body.get("session_id")
                    if not isinstance(message, str):
                        raise BotValidationError("invalid_type", "message metin olmalı")
                    if session_id is not None and not isinstance(session_id, str):
                        raise BotValidationError("invalid_type", "session_id metin olmalı")
                    result = self.api.chat(bot_id, message, session_id)
                    self._send(200, result)
                    return
                self._error(405, "method_not_allowed", "Yöntem desteklenmiyor")
                return

            # /api/sessions[/{id}[/ack]]
            if len(parts) >= 2 and parts[0] == "api" and parts[1] == "sessions":
                if len(parts) == 4 and parts[3] == "ack" and method == "POST":
                    self._send(200, self.api.ack_session(parts[2]))
                    return
                if len(parts) == 2 and method == "GET":
                    bot_id = (query.get("bot_id") or [None])[0]
                    self._send(200, {"sessions": self.api.store.list_sessions(bot_id)})
                    return
                if len(parts) == 3 and method == "GET":
                    session = self.api.store.get_session(parts[2])
                    if session is None:
                        self._error(404, "session_not_found", "Oturum bulunamadı")
                        return
                    self._send(200, {"session": session})
                    return
                self._error(405, "method_not_allowed", "Yöntem desteklenmiyor")
                return

            self._error(404, "not_found", "Yol bulunamadı: %s" % path)
        except BotValidationError as exc:
            self._error(400, exc.code, exc.message)
        except ChatError as exc:
            status = 404 if exc.code.endswith("_not_found") else 400
            self._error(status, exc.code, exc.message)
        except Exception:  # pragma: no cover - beklenmedik; istisna metni DIŞARI VERİLMEZ
            self._error(500, "internal_error", "Sunucu hatası")

    def do_GET(self) -> None:
        self._route("GET")

    def do_POST(self) -> None:
        self._route("POST")

    def do_PATCH(self) -> None:
        self._route("PATCH")

    def do_DELETE(self) -> None:
        self._route("DELETE")


def make_server(
    store: BotStore,
    host: str = "127.0.0.1",
    port: int = 8765,
    token: Optional[str] = None,
    engine: Optional[ChatEngine] = None,
) -> ThreadingHTTPServer:
    # Kütüphane düzeyinde de aynı kapı: yerel olmayan bağ + token yok → açma.
    if host not in ("127.0.0.1", "localhost", "::1") and not token:
        raise ValueError("LAN'a açarken token zorunlu (genel paylaşım yok)")
    handler = type(
        "BoundHandler",
        (Handler,),
        {"api": Api(store, engine=engine), "token": token},
    )
    httpd = ThreadingHTTPServer((host, port), handler)
    httpd.daemon_threads = True
    return httpd


def serve(
    db_path: str,
    host: str = "127.0.0.1",
    port: int = 8765,
    token: Optional[str] = None,
) -> None:
    store = BotStore(db_path)
    from .chat import UnavailableResponder
    httpd = make_server(store, host=host, port=port, token=token,engine=ChatEngine(store,UnavailableResponder()))
    print(
        "[bot-framework] %s:%d — db=%s — %d bot"
        % (host, httpd.server_address[1], db_path, len(store.list_bots()))
    )
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        httpd.shutdown()
        store.close()
