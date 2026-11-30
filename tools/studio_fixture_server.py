"""Explicitly synthetic phone integration fixture; no real model or private data.
Run locally; adb reverse tcp:28765 tcp:28765. Never use as production service.
"""
import argparse, json, os, sys, threading, uuid
from pathlib import Path
from types import SimpleNamespace
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'backend'))
from bot_framework.store import BotStore
from bot_framework.dashboard_hub import make_hub

class FixtureRPC:
    def __init__(self,*args):self.socket=SimpleNamespace(settimeout=lambda _:None)
    def call(self,method,params):
        if method=='session.create':
            key='synthetic-'+uuid.uuid4().hex;return dict(session_id=key,session_key=key)
        if method=='session.resume':return dict(session_id=params['session_id'],session_key=params['session_id'])
        if method=='session.policy.apply':return dict(enforced=True,bot_id=params['policy']['bot_id'])
        return {}
    def answer(self,runtime):return 'SENTETİK TEST YANITI — Bu, telefon/API entegrasyon testidir; canlı model veya araç çalıştırılmadı.'
    def close(self):pass

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--db',required=True);parser.add_argument('--seconds',type=int,default=900);args=parser.parse_args()
    store=BotStore(args.db)
    server=make_hub(store,Path('fixture-no-token-file'),'ws://fixture',28765,FixtureRPC,auth_check=lambda token:token=='local-review-only')
    timer=threading.Timer(args.seconds,server.shutdown);timer.daemon=True;timer.start()
    print(json.dumps(dict(pid=os.getpid(),port=28765,controlled_fixture=True)),flush=True)
    try:server.serve_forever()
    finally:timer.cancel();server.server_close();store.close()
