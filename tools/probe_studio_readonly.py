"""Read-only live compatibility probe. Run on the Dashboard host via stdin.
No tokens, URLs with credentials, config contents or conversations are printed.
"""
from pathlib import Path
import json, sys, urllib.request
runtime=Path.home()/'hermes-local/mobile-workspace/runtime'
sys.path[:0]=[str(runtime/'backend'),str(runtime/'vendor')]
from bot_framework.dashboard_hub import dashboard_token, DashboardRPC
token=dashboard_token(Path.home()/'.hermes/.env')
result={}
for name,path in [('model','/api/model/info'),('studio','/mobile-api/bot/api/studio/catalog')]:
    try:
        request=urllib.request.Request('http://127.0.0.1:9150'+path,headers={'X-Hermes-Session-Token':token})
        with urllib.request.urlopen(request,timeout=20) as response:
            value=json.load(response)
        result[name]={'available':True}
        if name=='model':result[name].update(provider=value.get('provider'),model=value.get('model'))
        else:result[name]['templates']=len(value.get('templates',[]))
    except Exception as error:result[name]={'available':False,'error_type':type(error).__name__}
try:
    rpc=DashboardRPC('ws://127.0.0.1:9150/api/ws',token)
    value=rpc.call('runtime.describe',{});rpc.close()
    result['gateway_policy_advertised']='session.policy.apply' in json.dumps(value)
except Exception as error:result['gateway_probe_error']=type(error).__name__
print(json.dumps(result,ensure_ascii=True))
