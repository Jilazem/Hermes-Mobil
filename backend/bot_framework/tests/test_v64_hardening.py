import json
import tempfile
import threading
import unittest
import urllib.error
import urllib.request
from pathlib import Path
from types import SimpleNamespace

from bot_framework.api import Api
from bot_framework.chat import ChatError
from bot_framework.dashboard_hub import DashboardEngine, make_hub
from bot_framework.models import Bot, BotValidationError
from bot_framework.store import BotStore


class _FakeRPC:
    fail = False

    def __init__(self, url, token):
        self.socket = SimpleNamespace(settimeout=lambda _: None)
        self.events = []

    def call(self, method, params):
        if method.startswith("session."):
            return {"session_id": "rt-1", "session_key": "st-1"}
        return {}

    def answer(self, runtime):
        if self.fail:
            raise TimeoutError("simulated timeout")
        return "Tamamlandı"

    def close(self):
        pass


class V64BackendHardeningTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.token = Path(self.tmp.name) / "env"
        self.token.write_text('HERMES_DASHBOARD_SESSION_TOKEN="test-token"\n')
        self.store = BotStore(":memory:")
        _FakeRPC.fail = False

    def tearDown(self):
        self.store.close()
        self.tmp.cleanup()

    def test_execution_target_supported_and_validated(self):
        api = Api(self.store)
        created = api.create_bot({"name": "Mobil Bot", "persona": "Yardım et.", "execution_target": "hybrid"})
        self.assertEqual("hybrid", created.execution_target)
        patched = api.patch_bot(created.id, {"execution_target": "phone"})
        self.assertEqual("phone", patched.execution_target)
        with self.assertRaises(BotValidationError) as ctx:
            api.create_bot({"name": "Hatalı", "persona": "Test.", "execution_target": "cloud"})
        self.assertEqual("execution_target_invalid", ctx.exception.code)

    def test_template_overrides_cannot_overwrite_id_or_bypass_grok_policy(self):
        from bot_framework.templates import list_templates
        api = Api(self.store)
        existing = api.create_bot({"name": "Var Olan", "persona": "Korunan bot."})
        builtin_key = list_templates()[0]["key"]
        with self.assertRaises(BotValidationError) as ctx:
            api.create_from_template(builtin_key, {"id": existing.id})
        self.assertEqual("readonly_field", ctx.exception.code)
        self.assertEqual("Var Olan", self.store.get_bot(existing.id).name)

        from bot_framework.studio_catalog import catalog

        first_grok_key = catalog()["templates"][0]["key"]
        for forbidden in (
            {"id": existing.id},
            {"template_source_id": ""},
            {"tools": ["terminal"]},
            {"approval_never": []},
            {"approval_ask": []},
        ):
            with self.assertRaises(BotValidationError):
                api.create_from_template(first_grok_key, forbidden)

    def test_patch_model_binding_inherit_clears_legacy_model_override(self):
        api = Api(self.store)
        bot = api.create_bot({"name": "Eski", "persona": "Test.", "model": "gpt-4o"})
        self.assertEqual("override", bot.model_binding)
        reset = api.patch_bot(bot.id, {"model_binding": "inherit"})
        self.assertEqual("inherit", reset.model_binding)
        self.assertEqual("", reset.model)
        self.assertIsNone(reset.model_override)

    def test_session_ack_unbricks_inflight_session_and_query_string_capabilities(self):
        server = make_hub(self.store, self.token, "ws://unused", 0, _FakeRPC)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        base = "http://127.0.0.1:" + str(server.server_port)
        headers = {"X-Hermes-Session-Token": "test-token", "Content-Type": "application/json"}
        try:
            # Query strings on /mobile-api/capabilities must still return 200.
            with urllib.request.urlopen(urllib.request.Request(base + "/mobile-api/capabilities?probe=1", headers=headers)) as resp:
                self.assertEqual(200, resp.status)

            # Non-dict JSON body must return 400 (never 500).
            req_bad = urllib.request.Request(base + "/mobile-api/bot/api/bots/from-template", data=b"[]", headers=headers, method="POST")
            with self.assertRaises(urllib.error.HTTPError) as err:
                urllib.request.urlopen(req_bad)
            self.assertEqual(400, err.exception.code)

            # Unbrick inflight session via POST /api/sessions/{id}/ack.
            bot = self.store.save_bot(Bot(name="Test", persona="Kısa yanıtla."))
            engine = server.RequestHandlerClass.api.engine
            sid = engine.open_session(bot)["id"]
            _FakeRPC.fail = True
            with self.assertRaises(TimeoutError):
                engine.send(sid, "ilk")
            with self.assertRaises(ChatError):
                engine.send(sid, "tekrar")

            ack_req = urllib.request.Request(base + f"/mobile-api/bot/api/sessions/{sid}/ack", data=b"{}", headers=headers, method="POST")
            with urllib.request.urlopen(ack_req) as resp:
                self.assertEqual(200, resp.status)
                self.assertTrue(json.load(resp)["acknowledged"])

            _FakeRPC.fail = False
            reply = engine.send(sid, "devam")
            self.assertEqual("Tamamlandı", reply["reply"])
        finally:
            server.shutdown()
            thread.join(3)
            server.server_close()


if __name__ == "__main__":
    unittest.main()
