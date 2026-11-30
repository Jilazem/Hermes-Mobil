"""Build a pinned, inert Hermes catalog from the upstream YAML contracts.

Requires PyYAML and jsonschema only at build time. Never executes skills,
fetches links, installs plugins or starts bots/routines.
"""
from pathlib import Path
import argparse, hashlib, json, re, subprocess
import yaml
from jsonschema import Draft7Validator

ROOT = Path(__file__).resolve().parents[1]
PIN = '4f3f28b4e6578cd227ff7f4b78ec91d15fd091b5'
SOURCE = 'https://github.com/cobusgreyling/grok-bot-templates'

def build(upstream):
    upstream=Path(upstream)
    commit=subprocess.check_output(['git','-C',str(upstream),'rev-parse','HEAD'],text=True).strip()
    if commit != PIN: raise ValueError('Unreviewed upstream revision')
    schema=json.loads((upstream/'schema/template.schema.json').read_text(encoding='utf-8'))
    validator=Draft7Validator(schema)
    templates=[]
    for path in sorted((upstream/'templates').rglob('template.yaml')):
        raw=path.read_bytes(); data=yaml.safe_load(raw)
        validator.validate(data)
        parts={key:data.get(key) for key in ['job','soul','working_style','never','sources','deliverable','first_task','no_data']}
        prompt='\n\n'.join(f'{key}:\n'+(json.dumps(value,ensure_ascii=False) if not isinstance(value,str) else value) for key,value in parts.items() if value)
        templates.append(dict(key='grok:'+data['id'],name=data['name'],summary=data['tagline'],category=data['category'],
            persona=prompt,model_binding='inherit',provider_override=None,model_override=None,reasoning_override=None,
            template_source_id=data['id'],template_version=data['version'],source_path=path.relative_to(upstream).as_posix(),
            source_sha256=hashlib.sha256(raw).hexdigest(),source=SOURCE,commit=commit,
            desired_autonomy=data['autonomy'],approval_never=data['approval_never'],approval_ask=data.get('approval_ask',[]),
            requested_plugins=data['plugins'],requested_skills=data.get('skills',[]),tools=[],
            warnings=['External plugins/skills are reference contracts; no execution permission is granted.'],
            contract=data))
    def contracts(folder,pattern):
        result=[]
        for path in sorted((upstream/folder).rglob(pattern)):
            raw=path.read_bytes()
            result.append(dict(id=path.parent.name,source_path=path.relative_to(upstream).as_posix(),
                sha256=hashlib.sha256(raw).hexdigest(),content=raw.decode('utf-8'),
                **({'contract':yaml.safe_load(raw)} if path.suffix=='.yaml' else {})))
        return result
    result=dict(schema_version=1,source=SOURCE,commit=commit,license='MIT',templates=templates,
        skills=contracts('skills','SKILL.md'),teams=contracts('teams','team.yaml'),
        routines=contracts('routines','routine.yaml'),patterns=contracts('patterns','pattern.yaml'))
    result['counts']={key:len(result[key]) for key in ['templates','skills','teams','routines','patterns']}
    assert result['counts']['templates']==49 and result['counts']['skills']==47 and result['counts']['teams']==10
    return result

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('upstream');args=parser.parse_args()
    result=build(args.upstream);raw=(json.dumps(result,ensure_ascii=False,sort_keys=True,indent=2)+'\n').encode()
    for relative in ['app/src/main/assets/bots/studio-catalog.json','backend/bot_framework/studio-catalog.json']:
        target=ROOT/relative;target.parent.mkdir(parents=True,exist_ok=True);target.write_bytes(raw)
    license_dir=ROOT/'third_party/grok-bot-templates';license_dir.mkdir(parents=True,exist_ok=True)
    (license_dir/'LICENSE').write_bytes((Path(args.upstream)/'LICENSE').read_bytes())
    (license_dir/'UPSTREAM.md').write_text(f'# Grok Bot Templates\n\nSource: {SOURCE}\n\nPinned commit: `{PIN}`\n\nMIT license. YAML contracts are converted to inert offline JSON assets. No upstream code is executed, no plugins are installed, and no routines are activated. User bot versions are independent of catalog updates.\n',encoding='utf-8')
    print(json.dumps(dict(counts=result['counts'],sha256=hashlib.sha256(raw).hexdigest())))
