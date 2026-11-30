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

NOUS_PROVIDER='nous'
# Ordering hint only. The pool itself always comes from the live inventory, so a
# model Nous retires simply disappears and a new ``:free`` model joins at the end.
NOUS_FREE_PREFERRED=('stepfun/step-3.7-flash:free','tencent/hy4-flash:free','upstage/solar-mini4:free')

def is_free_model(name):
    return isinstance(name,str) and name.endswith(':free')

class ModelHealth:
    """In-process circuit breaker. A failed model is skipped for ``cooldown`` seconds;
    a success closes it again. Never persisted: a restart gives every model a fresh try."""
    def __init__(self, cooldown=300.0, clock=None):
        import threading, time
        self.cooldown=float(cooldown)
        self.clock=clock or time.monotonic
        self._open={}
        self._lock=threading.Lock()

    def healthy(self, provider, model):
        with self._lock:
            until=self._open.get((provider,model))
            if until is None:return True
            if self.clock()>=until:
                del self._open[(provider,model)]
                return True
            return False

    def failure(self, provider, model):
        with self._lock:self._open[(provider,model)]=self.clock()+self.cooldown

    def success(self, provider, model):
        with self._lock:self._open.pop((provider,model),None)

class ModelPolicyResolver:
    def __init__(self, default_loader, inventory_loader, health=None):
        self.default_loader=default_loader
        self.inventory_loader=inventory_loader
        self.health=health or ModelHealth()

    def free_pool(self, bot):
        """Live Nous ``:free`` models, preferred order first, unavailable ones removed."""
        inventory=self.inventory_loader(bot.profile)
        models=[]
        for row in inventory.get('providers',[]):
            if row.get('slug')!=NOUS_PROVIDER:continue
            blocked=set(row.get('unavailable_models',[]) or [])
            models=[m for m in row.get('models',[]) if is_free_model(m) and m not in blocked]
        rank={name:i for i,name in enumerate(NOUS_FREE_PREFERRED)}
        models=sorted(dict.fromkeys(models),key=lambda m:(rank.get(m,len(rank)),))
        return [EffectiveModel(NOUS_PROVIDER,m,None,'nous_free') for m in models]

    def candidates(self, bot):
        """Ordered models to try. Only ``nous_free`` bots get more than one: an explicit
        (possibly paid) override or the inherited Hermes default is never swapped."""
        if bot.model_binding!='nous_free':
            return [self.resolve(bot)]
        pool=self.free_pool(bot)
        if not pool:
            raise ChatError('model_unavailable','Nous ücretsiz modeli şu an listede yok; başka modele geçilmedi.')
        healthy=[m for m in pool if self.health.healthy(m.provider,m.model)]
        # Every circuit open: try them all anyway rather than refuse outright.
        return healthy+[m for m in pool if m not in healthy] if healthy else pool

    def resolve(self, bot):
        if bot.model_binding=='nous_free':
            return self.candidates(bot)[0]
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
    def __init__(self, ws_url, token_loader, health=None):
        origin=urllib.parse.urlsplit(ws_url)
        if origin.hostname not in ('127.0.0.1','localhost','::1'):
            raise ValueError('Model resolution must use the local Dashboard')
        self.base=urllib.parse.urlunsplit(('https' if origin.scheme=='wss' else 'http',origin.netloc,'','',''))
        self.token_loader=token_loader
        super().__init__(lambda p:self.read('/api/model/info',p),lambda p:self.read('/api/model/options',p),health)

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
