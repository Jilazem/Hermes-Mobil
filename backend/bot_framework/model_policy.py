"""Resolve a model at call time; never cache a default in a bot definition."""
from dataclasses import dataclass
import json, urllib.parse, urllib.request
from .chat import ChatError

@dataclass(frozen=True)
class EffectiveModel:
    provider: str
    model: str
    reasoning: str | None = None
    source: str = 'hermes_default'

class ModelPolicyResolver:
    def __init__(self, default_loader, inventory_loader):
        self.default_loader=default_loader
        self.inventory_loader=inventory_loader

    def resolve(self, bot):
        if bot.model_binding=='inherit':
            value=self.default_loader(bot.profile)
            if not isinstance(value,dict) or not value.get('provider') or not value.get('model'):
                raise ChatError('model_unavailable','Hermes varsayılan modeli doğrulanamadı.')
            return EffectiveModel(value['provider'],value['model'],value.get('reasoning_effort'))
        provider,model=bot.provider_override,bot.model_override or bot.model
        if not provider or not model:
            raise ChatError('model_override_unresolved','Eski modelin sağlayıcısını seçin veya Hermes varsayılanına sıfırlayın.')
        inventory=self.inventory_loader(bot.profile)
        for row in inventory.get('providers',[]):
            if row.get('slug')==provider and model in row.get('models',[]) and model not in row.get('unavailable_models',[]):
                return EffectiveModel(provider,model,bot.reasoning_override,'override')
        if bot.fallback_policy=='hermes_default':
            from dataclasses import replace
            return self.resolve(replace(bot,model='',model_binding='inherit',provider_override=None,model_override=None,reasoning_override=None))
        raise ChatError('model_unavailable','Seçili sağlayıcı/model kullanılamıyor; başka modele geçilmedi.')

class DashboardModelPolicy(ModelPolicyResolver):
    def __init__(self, ws_url, token_loader):
        origin=urllib.parse.urlsplit(ws_url)
        if origin.hostname not in ('127.0.0.1','localhost','::1'):
            raise ValueError('Model resolution must use the local Dashboard')
        self.base=urllib.parse.urlunsplit(('https' if origin.scheme=='wss' else 'http',origin.netloc,'','',''))
        self.token_loader=token_loader
        super().__init__(lambda p:self.read('/api/model/info',p),lambda p:self.read('/api/model/options',p))

    def read(self,path,profile):
        if profile:path+='?'+urllib.parse.urlencode({'profile':profile})
        class NoRedirect(urllib.request.HTTPRedirectHandler):
            def redirect_request(self,*args,**kwargs):return None
        req=urllib.request.Request(self.base+path,headers={'X-Hermes-Session-Token':self.token_loader()})
        try:
            with urllib.request.build_opener(NoRedirect).open(req,timeout=15) as response: raw=response.read(2097153)
            if len(raw)>2097152:raise ValueError('Model response too large')
            return json.loads(raw)
        except Exception as error:
            raise ChatError('model_unavailable','Hermes model servisine ulaşılamadı; ayarlar değiştirilmedi.') from error
