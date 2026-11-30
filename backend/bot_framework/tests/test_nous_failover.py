"""Nous free-model pool: live inventory, default for new bots, safe automatic failover."""
import shlex
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from bot_framework.api import Api
from bot_framework.chat import ChatError
from bot_framework.dashboard_hub import DashboardEngine, GenerationFailed
from bot_framework.model_policy import ModelHealth, ModelPolicyResolver
from bot_framework.models import Bot, BotValidationError
from bot_framework.store import BotStore

FREE = ['upstage/solar-mini4:free', 'tencent/hy4-flash:free', 'stepfun/step-3.7-flash:free']
INVENTORY = {'providers': [
    {'slug': 'nous', 'models': ['hermes-4-405b', *FREE], 'unavailable_models': []},
    {'slug': 'openrouter', 'models': ['anthropic/claude-paid', 'other/x:free']},
]}


def resolver(inventory=INVENTORY, clock=None):
    return ModelPolicyResolver(lambda _p: {'provider': 'nous', 'model': 'hermes-4-405b'}, lambda _p: inventory,
                               ModelHealth(cooldown=300, clock=clock))


class ScriptedRPC:
    """Fake Dashboard. ``behaviour[model]``: ok | fail | tool_fail | empty | timeout | reject."""
    behaviour = {}
    calls = []

    def __init__(self, url, token):
        self.socket = SimpleNamespace(settimeout=lambda _: None)
        self.model = None

    def call(self, method, params):
        ScriptedRPC.calls.append((method, dict(params)))
        if method == 'session.create':
            self.model = params.get('model')
            if self.behaviour.get(self.model) == 'reject':
                raise RuntimeError('Dashboard rejected session.create')
            return {'session_id': 'live-1', 'session_key': 'stored-1'}
        if method == 'session.resume':
            return {'session_id': 'live-1', 'session_key': 'stored-1'}
        if method == 'command.dispatch':
            self.model = shlex.split(params['arg'])[0]
            return {}
        if method in ('session.activate',):
            return {'info': {'model': self.model, 'provider': 'nous'}}
        return {}

    def answer(self, runtime):
        mode = self.behaviour.get(self.model, 'ok')
        if mode == 'fail':
            raise GenerationFailed('Dashboard generation failed', retryable=True)
        if mode == 'empty':
            raise GenerationFailed('Empty Dashboard answer', retryable=True)
        if mode == 'tool_fail':
            raise GenerationFailed('Dashboard generation failed', retryable=False)
        if mode == 'timeout':
            raise TimeoutError('uncertain')
        return 'yanıt: ' + self.model

    def close(self):
        pass


class PoolTest(unittest.TestCase):
    def test_pool_is_live_free_nous_models_in_preferred_order(self):
        names = [m.model for m in resolver().free_pool(Bot(name='b', model_binding='nous_free'))]
        self.assertEqual(['stepfun/step-3.7-flash:free', 'tencent/hy4-flash:free', 'upstage/solar-mini4:free'], names)

    def test_retired_and_unavailable_models_leave_the_pool(self):
        inv = {'providers': [{'slug': 'nous', 'models': ['tencent/hy4-flash:free', 'new/model:free'],
                              'unavailable_models': ['tencent/hy4-flash:free']}]}
        self.assertEqual(['new/model:free'], [m.model for m in resolver(inv).free_pool(Bot(name='b', model_binding='nous_free'))])

    def test_empty_pool_is_a_clear_error(self):
        with self.assertRaises(ChatError) as e:
            resolver({'providers': []}).candidates(Bot(name='b', model_binding='nous_free'))
        self.assertEqual('model_unavailable', e.exception.code)

    def test_failed_model_is_skipped_until_cooldown_then_retried(self):
        now = [0.0]
        r = resolver(clock=lambda: now[0])
        bot = Bot(name='b', model_binding='nous_free')
        r.health.failure('nous', 'stepfun/step-3.7-flash:free')
        self.assertEqual('tencent/hy4-flash:free', r.candidates(bot)[0].model)
        self.assertEqual('stepfun/step-3.7-flash:free', r.candidates(bot)[-1].model)
        now[0] = 301
        self.assertEqual('stepfun/step-3.7-flash:free', r.candidates(bot)[0].model)

    def test_override_and_inherit_are_never_swapped(self):
        r = resolver()
        paid = Bot(name='p', model_binding='override', provider_override='openrouter', model_override='anthropic/claude-paid')
        self.assertEqual(['anthropic/claude-paid'], [m.model for m in r.candidates(paid)])
        self.assertEqual(['hermes-4-405b'], [m.model for m in r.candidates(Bot(name='i'))])

    def test_nous_free_rejects_explicit_model_fields(self):
        with self.assertRaises(BotValidationError):
            Bot(name='x', model_binding='nous_free', model_override='a:free').validate()


class DefaultTest(unittest.TestCase):
    def setUp(self):
        self.store = BotStore(':memory:')
        self.api = Api(self.store)

    def tearDown(self):
        self.store.close()

    def test_new_bot_without_model_choice_defaults_to_nous_free(self):
        self.assertEqual('nous_free', self.api.create_bot({'name': 'Yeni', 'persona': 'p'}).model_binding)

    def test_explicit_choices_are_kept(self):
        self.assertEqual('inherit', self.api.create_bot({'name': 'A', 'persona': 'p', 'model_binding': 'inherit'}).model_binding)
        paid = self.api.create_bot({'name': 'B', 'persona': 'p', 'model_binding': 'override', 'provider_override': 'openrouter',
                                    'model_override': 'anthropic/claude-paid'})
        self.assertEqual(('override', 'anthropic/claude-paid'), (paid.model_binding, paid.model_override))

    def test_patch_to_nous_free_clears_old_override(self):
        bot = self.api.create_bot({'name': 'C', 'persona': 'p', 'model_binding': 'override', 'provider_override': 'openrouter',
                                   'model_override': 'anthropic/claude-paid'})
        moved = self.api.patch_bot(bot.id, {'model_binding': 'nous_free'})
        self.assertEqual(('nous_free', None, None), (moved.model_binding, moved.model_override, moved.provider_override))


class FailoverTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.token = Path(self.temp.name) / 'env'
        self.token.write_text('HERMES_DASHBOARD_SESSION_TOKEN="unit-token"\n')
        self.store = BotStore(':memory:')
        ScriptedRPC.calls = []
        ScriptedRPC.behaviour = {}
        self.resolver = resolver()
        self.engine = DashboardEngine(self.store, self.token, 'ws://unused', ScriptedRPC, self.resolver)
        self.bot = self.store.save_bot(Bot(name='Nous', persona='Kısa yaz.', model_binding='nous_free'))
        self.sid = self.engine.open_session(self.bot)['id']

    def tearDown(self):
        self.store.close()
        self.temp.cleanup()

    def submits(self):
        return sum(m == 'prompt.submit' for m, _ in ScriptedRPC.calls)

    def test_failed_primary_hands_over_to_next_free_model(self):
        ScriptedRPC.behaviour = {'stepfun/step-3.7-flash:free': 'fail'}
        result = self.engine.send(self.sid, 'merhaba')
        self.assertEqual('yanıt: tencent/hy4-flash:free', result['reply'])
        self.assertEqual(['stepfun/step-3.7-flash:free'], result['effective_model']['failover_from'])
        self.assertFalse(self.resolver.health.healthy('nous', 'stepfun/step-3.7-flash:free'))
        # Persona survives the retry on the resumed session.
        last = [p for m, p in ScriptedRPC.calls if m == 'prompt.submit'][-1]['text']
        self.assertIn('Kısa yaz.', last)

    def test_empty_answer_and_rejected_create_also_fail_over(self):
        ScriptedRPC.behaviour = {'stepfun/step-3.7-flash:free': 'reject', 'tencent/hy4-flash:free': 'empty'}
        self.assertEqual('yanıt: upstage/solar-mini4:free', self.engine.send(self.sid, 'x')['reply'])

    def test_next_turn_starts_on_the_healthy_model(self):
        ScriptedRPC.behaviour = {'stepfun/step-3.7-flash:free': 'fail'}
        self.engine.send(self.sid, 'bir')
        ScriptedRPC.calls = []
        self.engine.send(self.sid, 'iki')
        self.assertEqual(1, self.submits())

    def test_turn_that_already_ran_tools_is_never_repeated(self):
        ScriptedRPC.behaviour = {'stepfun/step-3.7-flash:free': 'tool_fail'}
        with self.assertRaises(GenerationFailed):
            self.engine.send(self.sid, 'dosyayı sil')
        self.assertEqual(1, self.submits())

    def test_timeout_after_submit_keeps_outcome_unknown_guard(self):
        ScriptedRPC.behaviour = {'stepfun/step-3.7-flash:free': 'timeout'}
        with self.assertRaises(TimeoutError):
            self.engine.send(self.sid, 'uzun iş')
        with self.assertRaises(ChatError) as e:
            self.engine.send(self.sid, 'tekrar')
        self.assertEqual('outcome_unknown', e.exception.code)
        self.assertEqual(1, self.submits())

    def test_all_models_failing_gives_one_clean_error(self):
        ScriptedRPC.behaviour = {m: 'fail' for m in FREE}
        with self.assertRaises(ChatError) as e:
            self.engine.send(self.sid, 'x')
        self.assertEqual('model_unavailable', e.exception.code)
        self.assertNotIn('Dashboard', e.exception.message)

    def test_lost_stored_conversation_is_not_blamed_on_models(self):
        self.engine.send(self.sid, 'ilk')
        class ResumeGone(ScriptedRPC):
            def call(self, method, params):
                if method == 'session.resume':
                    ScriptedRPC.calls.append((method, dict(params)))
                    raise RuntimeError('Dashboard rejected session.resume')
                return super().call(method, params)
        engine = DashboardEngine(self.store, self.token, 'ws://unused', ResumeGone, self.resolver)
        with self.assertRaises(RuntimeError):
            engine.send(self.sid, 'ikinci')
        self.assertTrue(all(self.resolver.health.healthy('nous', m) for m in FREE))
        self.assertEqual(1, sum(m == 'session.resume' for m, _ in ScriptedRPC.calls))

    def test_unreachable_dashboard_is_not_blamed_on_models(self):
        class Down(ScriptedRPC):
            def __init__(self, url, token):
                raise ConnectionRefusedError('down')
        engine = DashboardEngine(self.store, self.token, 'ws://unused', Down, self.resolver)
        sid = engine.open_session(self.bot)['id']
        with self.assertRaises(ConnectionRefusedError):
            engine.send(sid, 'x')
        self.assertTrue(all(self.resolver.health.healthy('nous', m) for m in FREE))


class AnswerClassificationTest(unittest.TestCase):
    def rpc(self, events):
        from bot_framework.dashboard_hub import DashboardRPC
        rpc = DashboardRPC.__new__(DashboardRPC)
        rpc.socket = SimpleNamespace(settimeout=lambda _: None)
        rpc.events = [dict(session_id='s', **e) for e in events]
        rpc.stored_id = None
        return rpc

    def test_error_without_any_work_is_retryable(self):
        with self.assertRaises(GenerationFailed) as e:
            self.rpc([{'type': 'error', 'payload': {}}]).answer('s')
        self.assertTrue(e.exception.retryable)

    def test_error_after_tool_or_text_is_not_retryable(self):
        for first in ({'type': 'tool.start', 'payload': {}}, {'type': 'message.delta', 'payload': {'text': 'Yarım'}}):
            with self.assertRaises(GenerationFailed) as e:
                self.rpc([first, {'type': 'turn.error', 'payload': {}}]).answer('s')
            self.assertFalse(e.exception.retryable)

    def test_generation_failed_is_still_a_runtime_error(self):
        self.assertTrue(issubclass(GenerationFailed, RuntimeError))


if __name__ == '__main__':
    unittest.main()
