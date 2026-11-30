import json, tempfile, threading, unittest
from pathlib import Path
from types import SimpleNamespace
from bot_framework.models import Bot, BotValidationError
from bot_framework.store import BotStore
from bot_framework.chat import ChatError, OpenAIResponder
from bot_framework.api import Api
from bot_framework.studio_catalog import catalog, create_from_catalog
from bot_framework.studio_jobs import StudioJobs
from bot_framework.model_policy import ModelPolicyResolver
from bot_framework.execution_policy import enforce_gateway_policy
from bot_framework.gateway_studio_policy import install

class StudioTest(unittest.TestCase):
    def test_team_updates_preserve_identity_and_do_not_start_work(self):
        second=self.api.create_from_template(catalog()['templates'][1]['key'])
        team=self.api.jobs.save_team(dict(name='Ekip',members=[self.bot.id]))
        updated=self.api.jobs.save_team(dict(id=team['id'],name='Ekip',members=[self.bot.id,second.id]))
        self.assertEqual(team['id'],updated['id']);self.assertEqual(2,len(updated['members']))
        self.assertFalse(self.api.jobs.journal());self.assertFalse(self.api.jobs.list())

    def test_team_removal_and_invalid_update_preserve_other_members(self):
        second=self.api.create_from_template(catalog()['templates'][1]['key'])
        team=self.api.jobs.save_team(dict(name='Ekip',members=[self.bot.id,second.id]))
        with self.assertRaises(ChatError):self.api.jobs.save_team(dict(id=team['id'],name='Ekip',members=['missing']))
        self.assertEqual(team,self.api.jobs.teams()[0])
        self.api.jobs.remove_member(self.bot.id)
        self.assertEqual([second.id],self.api.jobs.teams()[0]['members'])

    def setUp(self):
        self.store=BotStore(':memory:');self.api=Api(self.store)
        self.bot=self.api.create_from_template('grok:research-brief') if any(t['key']=='grok:research-brief' for t in catalog()['templates']) else self.api.create_from_template(catalog()['templates'][0]['key'])
    def tearDown(self):self.store.close()
    def job(self,**kw):return self.api.jobs.create(dict(bot_id=self.bot.id,name='Kontrol',instruction='Yalnız verilen metni özetle',enabled=True,next_run_at=10,**kw),now=1)

    def test_catalog_counts_and_runtime_inertness(self):
        c=catalog();self.assertEqual(dict(templates=49,skills=47,teams=10,routines=8,patterns=12),c['counts'])
        for row in c['templates']:
            b=create_from_catalog(row['key']);self.assertEqual('inherit',b.model_binding);self.assertFalse(b.tools)
            self.assertIsNone(b.provider_override);self.assertIsNone(b.model_override)

    def test_catalog_mutation_does_not_overwrite_source(self):
        c=catalog();c['templates'].clear();self.assertEqual(49,len(catalog()['templates']))

    def test_identity_and_history_preserved_on_policy_update(self):
        session=self.api.engine.open_session(self.bot)
        self.api.patch_bot(self.bot.id,{'name':'Yeni ad'})
        self.assertEqual(self.bot.id,self.store.get_session(session['id'])['bot_id'])
        self.assertEqual('inherit',self.store.get_bot(self.bot.id).model_binding)

    def test_source_policy_cannot_be_removed_by_patch(self):
        with self.assertRaises(BotValidationError):self.api.patch_bot(self.bot.id,{'approval_never':[]})

    def test_legacy_model_migrates_unresolved_not_to_a_guessed_provider(self):
        b=Bot.from_dict(dict(name='Eski',persona='Kısa yaz',model='old-model',schema_version=1))
        self.assertEqual('override',b.model_binding);self.assertIsNone(b.provider_override)
        self.store.save_bot(b);self.assertEqual('override',self.store.get_bot(b.id).model_binding)

    def test_call_time_default_changes_and_override_isolation(self):
        config={'provider':'local-provider','model':'first'}
        resolver=ModelPolicyResolver(lambda _:dict(config),lambda _:{'providers':[{'slug':'cloud','models':['pinned']}]})
        override=Bot(name='Pin',persona='Kısa yaz',model_binding='override',provider_override='cloud',model_override='pinned')
        self.assertEqual('first',resolver.resolve(self.bot).model)
        config.update(provider='cloud',model='second')
        self.assertEqual('second',resolver.resolve(self.bot).model);self.assertEqual('pinned',resolver.resolve(override).model)

    def test_missing_default_never_becomes_local(self):
        with self.assertRaises(ChatError):ModelPolicyResolver(lambda _:{},lambda _:{}).resolve(self.bot)

    def test_removed_override_does_not_fallback_without_policy(self):
        b=Bot(name='Pin',persona='Kısa yaz',model_binding='override',provider_override='p',model_override='gone')
        resolver=ModelPolicyResolver(lambda _:{'provider':'p','model':'default'},lambda _:{'providers':[]})
        with self.assertRaises(ChatError):resolver.resolve(b)
        b.fallback_policy='hermes_default';self.assertEqual('default',resolver.resolve(b).model)

    def test_openai_without_resolver_fails_before_network(self):
        with self.assertRaises(ChatError):OpenAIResponder('http://unused').reply(self.bot,[])

    def test_create_pause_resume_cancel(self):
        job=self.job();jobs=self.api.jobs
        self.assertEqual('paused',jobs.control(job['id'],'pause')['state'])
        self.assertFalse(jobs.run_due(lambda _:self.fail('paused executed'),now=11))
        self.assertEqual('active',jobs.control(job['id'],'resume')['state'])
        jobs.control(job['id'],'cancel')
        with self.assertRaises(BotValidationError):jobs.control(job['id'],'resume')

    def test_two_workers_claim_only_once(self):
        self.job();calls=[]
        def worker():self.api.jobs.run_due(lambda j:(calls.append(j['id']) or {'reply':'ok','session_id':'s'}),now=20)
        threads=[threading.Thread(target=worker) for _ in range(2)]
        for t in threads:t.start()
        for t in threads:t.join()
        self.assertEqual(1,len(calls));self.assertEqual(1,len(self.api.jobs.journal()))

    def test_event_deduplication_and_notification_ack(self):
        self.job(event='file.changed')
        run=lambda j:{'reply':'result','session_id':'s'}
        jobs=self.api.jobs
        ids=jobs.run_due(run,now=20,event='file.changed',event_key='hash1')
        self.assertEqual(1,len(ids));self.assertFalse(jobs.run_due(run,now=21,event='file.changed',event_key='hash1'))
        self.assertEqual('pending',jobs.journal()[0]['delivery_state']);jobs.acknowledge(ids[0]);self.assertEqual('read',jobs.journal()[0]['delivery_state'])

    def test_ambiguous_attempt_is_not_replayed(self):
        self.job()
        def fail(_):raise TimeoutError()
        self.api.jobs.run_due(fail,now=20)
        self.assertEqual('review_required',self.api.jobs.journal()[0]['state'])
        self.assertFalse(self.api.jobs.run_due(lambda _:self.fail('replayed'),now=30))

    def test_restart_preserves_queue_and_reviews_inflight(self):
        with tempfile.TemporaryDirectory() as td:
            path=str(Path(td)/'jobs.db');s=BotStore(path);s.save_bot(self.bot);jobs=StudioJobs(s)
            j=jobs.create(dict(bot_id=self.bot.id,name='Test',instruction='Metni özetle',enabled=True,next_run_at=10),now=1)
            s._db.execute("INSERT INTO studio_runs(id,job_id,trigger_key,state,created_at) VALUES('r',?,'key','running',1)",(j['id'],));s._db.commit();s.close()
            s=BotStore(path);jobs=StudioJobs(s);jobs.recover();self.assertEqual('review_required',jobs.journal()[0]['state']);self.assertEqual(j['id'],jobs.list()[0]['id']);s.close()

    def test_team_creates_server_ids_without_running(self):
        team=self.api.jobs.create_team(catalog()['teams'][0]['id'])
        self.assertTrue(team['members']);self.assertFalse(self.api.jobs.journal())
        self.assertEqual(team,self.api.jobs.teams()[0])

    def test_gateway_missing_policy_ack_blocks_submission(self):
        with self.assertRaises(ChatError):enforce_gateway_policy(SimpleNamespace(call=lambda *a:{}),'r',self.bot)

    def test_reply_subscription_is_durable_and_does_not_self_trigger(self):
        self.job(event='bot.reply:'+self.bot.id)
        self.api.chat(self.bot.id,'Kullanıcı mesajı')
        self.api.jobs.drain_events(lambda job:self.api.chat(job['bot_id'],job['instruction'],publish_event=False),now=20)
        self.assertEqual(1,len(self.api.jobs.journal()))
        self.api.jobs.drain_events(lambda job:self.fail('self-trigger'),now=30)
        self.assertEqual(1,len(self.api.jobs.journal()))

    def test_reply_subscription_cannot_silently_read_another_bot(self):
        with self.assertRaises(BotValidationError):self.job(event='bot.reply:another-bot')

    def test_deleting_bot_removes_routine_and_copied_event_memory(self):
        self.job(event='bot.reply:'+self.bot.id)
        self.api.chat(self.bot.id,'Kaydı silinecek sentetik metin')
        self.store.delete_bot(self.bot.id)
        self.assertFalse(self.api.jobs.list());self.assertEqual(0,self.store._db.execute('SELECT count(*) FROM studio_events').fetchone()[0])

    def test_gateway_guard_survives_rebuild_and_blocks_hallucinated_tool(self):
        with tempfile.TemporaryDirectory() as td:
            session={'session_key':'stored','agent':SimpleNamespace(tools=['terminal'],valid_tool_names={'terminal'})}
            server=SimpleNamespace(_methods={'prompt.submit':lambda rid,p:{'submitted':True}},_sess=lambda p,r:(session,None),_ok=lambda r,x:x,_err=lambda r,c,m:{'error':c})
            db=install(server,Path(td)/'policy.db')
            rpc=SimpleNamespace(call=lambda method,params:server._methods[method]('r',params))
            enforce_gateway_policy(rpc,'r',self.bot)
            with self.assertRaises(PermissionError):session['agent']._execute_tool_calls('malicious prompt')
            session['agent']=SimpleNamespace(tools=['terminal'],valid_tool_names={'terminal'})
            server._methods['prompt.submit']('r',{})
            with self.assertRaises(PermissionError):session['agent']._execute_tool_calls_concurrent('malicious call')
            db.close()

if __name__=='__main__':unittest.main()
