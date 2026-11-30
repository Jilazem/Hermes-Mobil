"""Loopback-only Bot API adapter for the existing Hermes Dashboard.

The Dashboard token stays in its existing env file. No provider configuration,
Hermes runtime installation or model selection is changed by this service.
"""
from __future__ import annotations
import argparse
import hmac
import json
import os
from pathlib import Path
import sqlite3
import threading
import time
import urllib.parse
from .mobile_assets import read_configured_models, serve_ema
import urllib.request
import urllib.error
import uuid
from http.server import ThreadingHTTPServer
from .api import Api, Handler
from .chat import ChatEngine, ChatError
from .store import BotStore


def dashboard_token(path: Path) -> str:
    for line in path.read_text().splitlines():
        key, separator, value = line.strip().removeprefix('export ').partition('=')
        if separator and key.strip() == 'HERMES_DASHBOARD_SESSION_TOKEN':
            return value.strip().strip('\"\'')
    raise RuntimeError('Dashboard session token is not configured')


class GenerationFailed(RuntimeError):
    """The model turn failed. ``retryable`` is True only when the turn produced no tool
    activity and no visible text, so another model can take it without repeating work."""
    def __init__(self, message: str, retryable: bool = False):
        super().__init__(message)
        self.retryable = retryable


class DashboardRPC:
    def __init__(self, url: str, token: str):
        import websocket
        # The deployed Dashboard accepts WebSocket auth in its token query parameter.
        # This connection stays on loopback; this adapter never logs the URL or headers.
        url = url + ('&' if '?' in url else '?') + urllib.parse.urlencode({'token':token})
        self.socket = websocket.create_connection(url, timeout=12, suppress_origin=True,
            header=['X-Hermes-Session-Token: ' + token], enable_multithread=True,
            http_no_proxy=['127.0.0.1','localhost','::1'])
        self.events = []
        self.stored_id: str | None = None

    def call(self, method, params):
        request_id = uuid.uuid4().hex
        self.socket.send(json.dumps(dict(jsonrpc='2.0', id=request_id, method=method, params=params)))
        deadline = time.monotonic() + 60
        while time.monotonic() < deadline:
            remaining = max(1.0, deadline - time.monotonic())
            if hasattr(self.socket, 'settimeout'):
                self.socket.settimeout(remaining)
            raw = self.socket.recv()
            if not raw:
                raise RuntimeError('Dashboard connection closed during ' + method)
            frame = json.loads(raw)
            if frame.get('id') == request_id:
                if frame.get('error'):
                    raise RuntimeError('Dashboard rejected ' + method)
                return frame.get('result') or {}
            if frame.get('method') == 'event':
                self.events.append(frame.get('params') or {})
        raise TimeoutError('Dashboard request timeout')

    def answer(self, runtime):
        deadline = time.monotonic() + 120
        text = []
        progressed = False  # any tool activity or visible text: the turn did real work
        accepted_ids = {x for x in (runtime, self.stored_id) if x}
        while time.monotonic() < deadline:
            if self.events:
                event = self.events.pop(0) or {}
            else:
                remaining = max(1.0, deadline - time.monotonic())
                if hasattr(self.socket, 'settimeout'):
                    self.socket.settimeout(remaining)
                raw = self.socket.recv()
                if not raw:
                    raise RuntimeError('Dashboard connection closed while waiting for answer')
                event = (json.loads(raw).get('params') or {})
            if event.get('session_id') not in accepted_ids:
                continue
            payload = event.get('payload') or {}
            kind = str(event.get('type') or '')
            if kind.startswith('tool.') or kind in ('approval.request', 'sudo.request'):
                progressed = True
            if kind == 'message.delta':
                piece = payload.get('text') or payload.get('delta') or ''
                if isinstance(piece, str) and piece.strip():
                    progressed = True
                text.append(piece)
            if kind == 'message.complete':
                result = payload.get('text') or payload.get('content') or ''.join(text)
                if not isinstance(result, str) or not result.strip():
                    raise GenerationFailed('Empty Dashboard answer', retryable=not progressed)
                return result
            if kind in ('error', 'turn.error'):
                raise GenerationFailed('Dashboard generation failed', retryable=not progressed)
        raise TimeoutError('Dashboard answer timeout; the original task may still run')

    def close(self): self.socket.close()


class DashboardEngine(ChatEngine):
    """Keeps the canonical gateway conversation and never replays an uncertain turn."""
    def __init__(self, store, token_file, ws_url, rpc_factory=DashboardRPC, resolver=None):
        super().__init__(store, responder=self)
        self.token_file, self.ws_url, self.rpc_factory = token_file, ws_url, rpc_factory
        self.local = threading.local()
        self.resolver = resolver
        self.locks = {}
        self.lock = threading.Lock()
        with store._lock:
            store._db.execute('CREATE TABLE IF NOT EXISTS mobile_gateway_sessions (id TEXT PRIMARY KEY, stored TEXT NOT NULL, state TEXT NOT NULL)')
            store._db.commit()

    def send(self, session_id, text, now=None):
        with self.lock: lock = self.locks.setdefault(session_id, threading.Lock())
        with lock:
            self.local.session_id = session_id
            self.local.effective_model = None
            result=super().send(session_id, text, now)
            if getattr(self.local,'effective_model',None):result['effective_model']=self.local.effective_model
            return result

    def binding(self, session_id):
        with self.store._lock:
            return self.store._db.execute('SELECT stored,state FROM mobile_gateway_sessions WHERE id=?', (session_id,)).fetchone()

    def save_binding(self, session_id, stored, state):
        with self.store._lock:
            self.store._db.execute('INSERT OR REPLACE INTO mobile_gateway_sessions VALUES (?,?,?)', (session_id,stored,state))
            self.store._db.commit()

    def acknowledge_session(self, session_id):
        with self.lock: lock = self.locks.setdefault(session_id, threading.Lock())
        with lock:
            row = self.binding(session_id)
            if row and row['state'] != 'ready':
                self.save_binding(session_id, row['stored'], 'ready')
            return {'session_id': session_id, 'state': 'ready', 'acknowledged': True}

    def _inspect_session(self, rpc, runtime, stored):
        try:
            return rpc.call('session.activate', {'session_id': runtime, 'omit_messages': True})
        except RuntimeError:
            return rpc.call('session.resume', {'session_id': stored, 'omit_messages': True})

    def reply(self, bot, messages):
        """Try each candidate model in order. Only a ``nous_free`` bot has more than one.

        A failure is passed to the next model only when no work can be lost or repeated:
        either before ``prompt.submit``, or after it when the model failed with no tool
        activity and no visible text. A timeout or dropped connection after submit keeps
        the old ``outcome_unknown`` guard, because the task may still be running."""
        candidates = self.resolver.candidates(bot) if self.resolver else [None]
        session_id = self.local.session_id
        first_turn = self.binding(session_id) is None
        for index, effective in enumerate(candidates):
            self.local.submitted = False
            self.local.stored = None
            try:
                answer = self._reply_once(bot, messages, effective, first_turn)
            except Exception as error:
                if len(candidates) == 1 or isinstance(error, ChatError) and error.code == 'outcome_unknown':
                    raise
                submitted = getattr(self.local, 'submitted', False)
                if submitted:
                    retryable = isinstance(error, GenerationFailed) and error.retryable
                else:
                    # Only model-specific refusals; an unreachable Dashboard or bad token is
                    # not the model's fault and must surface as it is.
                    # session.resume / session.activate refusals are about the stored conversation,
                    # not the model, so they surface as before and open no circuit.
                    retryable = (isinstance(error, ChatError) and error.code == 'model_not_confirmed') or (
                        type(error) is RuntimeError and str(error) in (
                            'Dashboard rejected session.create', 'Dashboard rejected command.dispatch'))
                if not retryable:
                    raise
                if effective is not None:
                    self.resolver.health.failure(effective.provider, effective.model)
                if submitted and self.local.stored:
                    # Nothing ran on this turn; release the guard so the next model may take it.
                    self.save_binding(session_id, self.local.stored, 'ready')
                continue
            if effective is not None and self.resolver is not None:
                self.resolver.health.success(effective.provider, effective.model)
                if getattr(self.local, 'effective_model', None) and index:
                    self.local.effective_model['failover_from'] = [c.model for c in candidates[:index]]
            return answer
        raise ChatError('model_unavailable', 'Nous ücretsiz modellerinin hiçbiri şu an yanıt vermedi; biraz sonra yeniden deneyin.')

    def _reply_once(self, bot, messages, effective, first_turn):
        session_id = self.local.session_id
        binding = self.binding(session_id)
        if binding and binding['state'] != 'ready':
            raise ChatError('outcome_unknown', 'Önceki tur Dashboard üzerinde kontrol edilmeli; yeniden gönderilmedi.')
        rpc = self.rpc_factory(self.ws_url, getattr(self.local, 'auth_token', None) or dashboard_token(self.token_file))
        try:
            params = {'session_id': binding['stored'], 'omit_messages': True} if binding else {'title': 'Mobil · ' + bot.name}
            if bot.profile: params['profile'] = bot.profile
            if not binding and effective:
                params.update(model=effective.model,provider=effective.provider,follow_profile_config=bot.model_binding=='inherit')
                if effective.reasoning:params['reasoning_effort']=effective.reasoning
            result = rpc.call('session.resume' if binding else 'session.create', params)
            runtime = result.get('session_id') or result.get('id')
            stored = result.get('session_key') or result.get('stored_session_id') or result.get('resumed') or (binding['stored'] if binding else runtime)
            if not isinstance(runtime, str) or not runtime or not isinstance(stored, str) or not stored:
                raise RuntimeError('Dashboard session binding not confirmed')
            if isinstance(rpc, DashboardRPC):
                rpc.stored_id = stored
            if binding and effective:
                import shlex
                # Per-session switch only. Never use /api/model/set (global).
                rpc.call('command.dispatch',{'session_id':runtime,'name':'model',
                    'arg':shlex.join([effective.model,'--provider',effective.provider])})
                snapshot=self._inspect_session(rpc, runtime, stored)
                info=snapshot.get('info') or {}
                if info.get('model')!=effective.model or info.get('provider')!=effective.provider:
                    raise ChatError('model_not_confirmed','Oturumun sağlayıcı/model seçimi doğrulanamadı; mesaj gönderilmedi.')
            from .execution_policy import enforce_gateway_policy
            enforce_gateway_policy(rpc,runtime,bot)
            if effective:
                snapshot=self._inspect_session(rpc, runtime, stored)
                info=snapshot.get('info') or {}
                if info.get('model')!=effective.model or info.get('provider')!=effective.provider:
                    raise ChatError('model_not_confirmed','Hermes çalışma zamanının model/sağlayıcı bilgisi doğrulanamadı; görev gönderilmedi.')
                self.local.effective_model=dict(provider=info['provider'],model=info['model'],binding=bot.model_binding)
            prompt = messages[-1]['content']
            if first_turn:
                prompt = ('Bu görüşmedeki rol ve üslup talimatları:\n' + messages[0]['content'] +
                          '\nTelefon işlemlerinde mevcut cihaz izinlerine uy. Yapmadığın eylemi yapılmış gösterme.\n\nKullanıcının isteği:\n' + prompt)
            self.save_binding(session_id, stored, 'inflight')
            self.local.stored = stored
            if hasattr(rpc, 'events') and isinstance(rpc.events, list):
                rpc.events.clear()
            rpc.socket.settimeout(130)
            self.local.submitted = True
            rpc.call('prompt.submit', {'session_id': runtime, 'text': prompt, 'submission_id': uuid.uuid4().hex})
            answer = rpc.answer(runtime)
            self.save_binding(session_id, stored, 'ready')
            return answer
        finally: rpc.close()


def verify_with_dashboard(base, supplied):
    if not supplied or any(ord(c)<32 for c in supplied): return False
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self, *args, **kwargs): return None
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect)
    url=base.rstrip('/')+'/api/sessions'
    # HEAD crosses the same authentication gate without running the expensive
    # conversation-list handler. A 405 is expected after successful auth.
    def head(headers):
        try:
            with opener.open(urllib.request.Request(url,method='HEAD',headers=headers),timeout=5) as response:
                return response.status
        except urllib.error.HTTPError as error:return error.code
    if head({}) not in (401,403): raise RuntimeError('Dashboard authentication gate was not confirmed')
    return head({'X-Hermes-Session-Token':supplied}) in (200,204,405)


def read_phone_status(token, base='http://127.0.0.1:9181'):
    """Only the trusted loopback bridge receives the already verified account token."""
    origin=urllib.parse.urlsplit(base)
    if origin.hostname not in ('127.0.0.1','localhost','::1') or origin.username or origin.password:
        raise ValueError('Loopback phone bridge required')
    class NoRedirect(urllib.request.HTTPRedirectHandler):
        def redirect_request(self,*args,**kwargs):return None
    opener=urllib.request.build_opener(urllib.request.ProxyHandler({}),NoRedirect)
    request=urllib.request.Request(base.rstrip('/')+'/status',headers={'Authorization':'Bearer '+token})
    with opener.open(request,timeout=3) as response:state=json.load(response)
    if not isinstance(state,dict):raise ValueError('Invalid bridge status')
    return dict(state,connected=bool(state.get('online',False)))


def make_hub(store, token_file, ws_url, port=19760, rpc_factory=DashboardRPC, auth_check=None, model_dir=None, models_loader=None, resolver=None):
    engine = DashboardEngine(store, token_file, ws_url, rpc_factory, resolver)
    class HubHandler(Handler):
        def _authorized(self):
            supplied = self.headers.get('X-Hermes-Session-Token', '')
            if auth_check is not None: return auth_check(supplied)
            try: expected = dashboard_token(token_file)
            except (OSError, RuntimeError): return False
            return bool(expected) and hmac.compare_digest(supplied.encode('utf-8'), expected.encode('utf-8'))

        def _route(self, method):
            try: authorized=self._authorized()
            except Exception:
                self._error(503, 'dashboard_unavailable', 'Dashboard erişimi doğrulanamadı.'); return
            if not authorized:
                self._error(401, 'unauthorized', 'Dashboard tokenı gerekli.'); return
            self.api.engine.local.auth_token = self.headers.get('X-Hermes-Session-Token', '')
            req_path = urllib.parse.urlsplit(self.path).path
            if method == 'GET' and req_path == '/mobile-api/models':
                try:
                    origin=urllib.parse.urlsplit(ws_url)
                    if models_loader is not None: result=models_loader()
                    else:
                        if origin.hostname not in ('127.0.0.1','localhost','::1'): raise ValueError('Local Dashboard required')
                        url=urllib.parse.urlunsplit(('https' if origin.scheme=='wss' else 'http',origin.netloc,'/api/config','',''))
                        result=read_configured_models(url,self.api.engine.local.auth_token)
                    self._send(200,result)
                except Exception:self._error(503,'inventory_unavailable','Kayıtlı model listesi okunamadı.')
                return
            prefix_ema='/mobile-api/ema/model/'
            if method == 'GET' and req_path.startswith(prefix_ema):
                serve_ema(self,model_dir,req_path[len(prefix_ema):]); return
            if method == 'GET' and req_path == '/mobile-api/capabilities':
                self._send(200, dict(api_version=1, bots=True, devices=True, phone='native', mola='local')); return
            if method == 'GET' and req_path in ('/mobile-api/devices', '/mobile-api/phone/status'):
                try:
                    state=read_phone_status(self.api.engine.local.auth_token)
                    self._send(200, dict(devices=[], phone=state)); return
                except Exception:
                    self._send(200, dict(devices=[], phone=dict(connected=False))); return
            prefix = '/mobile-api/bot'
            if req_path.startswith(prefix + '/api/'):
                self.path = self.path[len(prefix):]
                return super()._route(method)
            self._error(404, 'not_found', 'Mobil çalışma alanı yolu bulunamadı.')
    HubHandler.api = Api(store, engine)
    server = ThreadingHTTPServer(('127.0.0.1', port), HubHandler)
    server.daemon_threads = True
    return server


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--db', required=True)
    parser.add_argument('--token-file', type=Path, default=Path.home()/'.hermes/.env')
    parser.add_argument('--dashboard-ws', default='ws://127.0.0.1:9120/api/ws')
    parser.add_argument('--port', type=int, default=19760)
    parser.add_argument('--dashboard-http', default='')
    parser.add_argument('--ema-model-dir', type=Path, default=Path.home()/'hermes-local/mobile-workspace/ema-model')
    args = parser.parse_args()
    os.umask(0o077)
    if not args.dashboard_http: dashboard_token(args.token_file)
    store = BotStore(args.db)
    checker=(lambda supplied: verify_with_dashboard(args.dashboard_http,supplied)) if args.dashboard_http else None
    from .model_policy import DashboardModelPolicy
    engine_ref = [None]
    def resolve_token():
        eng = engine_ref[0]
        tok = getattr(getattr(eng, 'local', None), 'auth_token', None) if eng is not None else None
        return tok or dashboard_token(args.token_file)
    resolver=DashboardModelPolicy(args.dashboard_ws, resolve_token)
    server=make_hub(store, args.token_file, args.dashboard_ws, args.port, auth_check=checker, model_dir=args.ema_model_dir,resolver=resolver)
    engine_ref[0] = server.RequestHandlerClass.api.engine
    server.RequestHandlerClass.api.jobs.recover()
    stop=threading.Event()
    def worker():
        api=server.RequestHandlerClass.api
        while not stop.wait(5):
            try:
                execute=lambda job:api.chat(job['bot_id'],job['instruction'],publish_event=False)
                api.jobs.run_due(execute)
                api.jobs.drain_events(execute)
            except Exception:
                # Never allow a transient DB/JSON/RPC error to kill the scheduler thread permanently.
                pass
    thread=threading.Thread(target=worker,daemon=True);thread.start()
    try: server.serve_forever()
    finally: stop.set();server.server_close();thread.join(timeout=155);store.close()


if __name__ == '__main__': main()
