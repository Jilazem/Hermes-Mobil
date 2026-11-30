"""Read-only offline catalog. Imported text is data, never execution authority."""
from functools import lru_cache
from pathlib import Path
import copy, json
from .models import Bot, BotValidationError

@lru_cache(maxsize=1)
def _catalog():
    return json.loads(Path(__file__).with_name('studio-catalog.json').read_text(encoding='utf-8'))

def catalog(): return copy.deepcopy(_catalog())

def create_from_catalog(key, now=None):
    item=next((row for row in _catalog()['templates'] if row['key']==key),None)
    if item is None: raise BotValidationError('template_unknown','Şablon bulunamadı.')
    # The original contract is retained separately. Requested tools are never enabled by import.
    return Bot.from_dict(dict(name=item['name'],emoji='🍬',persona=item['persona'],tools=[],model='',
        model_binding='inherit',provider_override=None,model_override=None,reasoning_override=None,
        template_source_id=item['template_source_id'],template_version=item['template_version'],
        approval_never=item['approval_never'],approval_ask=item['approval_ask']),now=now)
