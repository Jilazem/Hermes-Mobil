"""A capability boundary, independent of prompts and template claims.

Free-form natural-language prohibitions cannot safely be interpreted as tool
ACLs. Imported templates therefore start with zero executable capabilities.
An upgraded gateway must attest enforcement before an agent turn is submitted.
"""
from .chat import ChatError

def enforce_gateway_policy(rpc, runtime, bot):
    if not bot.template_source_id:return
    policy=dict(version=1,allowed_tools=list(bot.tools),deny_rules=bot.approval_never,
                approval_rules=bot.approval_ask,default_action='deny',bot_id=bot.id)
    try: ack=rpc.call('session.policy.apply',{'session_id':runtime,'policy':policy})
    except Exception as error:
        raise ChatError('policy_upgrade_required','Bu şablonu çalıştırmak için Hermes sunucusunda Bot Studio izin katmanı gerekli. Yetkisiz görev gönderilmedi.') from error
    if ack.get('enforced') is not True or ack.get('bot_id')!=bot.id:
        raise ChatError('policy_not_enforced','Sunucu bot izinlerini doğrulamadı; görev gönderilmedi.')
