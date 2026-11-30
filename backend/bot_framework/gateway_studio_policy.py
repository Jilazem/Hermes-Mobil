"""Opt-in adapter for an ISOLATED Hermes gateway, not an auto-installed plugin.

Call install(tui_gateway.server, database_path) after gateway registration.
Version one intentionally supports zero tool capabilities. Natural-language
exceptions cannot widen that boundary. Existing non-Studio sessions are intact.
"""
import json, sqlite3, threading

def install(server, database_path):
    db=sqlite3.connect(str(database_path),check_same_thread=False)
    db.execute('CREATE TABLE IF NOT EXISTS studio_policy(session_key TEXT PRIMARY KEY,bot_id TEXT NOT NULL,policy TEXT NOT NULL)')
    db.commit();lock=threading.RLock()
    original=server._methods['prompt.submit']

    def apply_to_agent(session):
        agent=session.get('agent')
        if agent is None:raise RuntimeError('Studio policy requires a built agent')
        # Hide schemas AND guard execution: an empty schema list alone does not
        # stop hallucinated tool calls or discovery in an agent implementation.
        agent.tools=[]
        agent.valid_tool_names=set()
        def reject(*args,**kwargs):raise PermissionError('Studio policy denies all tool execution')
        agent._execute_tool_calls=reject
        agent._execute_tool_calls_sequential=reject
        agent._execute_tool_calls_concurrent=reject

    def set_policy(rid,params):
        policy=params.get('policy')
        if not isinstance(policy,dict) or policy.get('version')!=1 or policy.get('allowed_tools')!=[] or policy.get('default_action')!='deny':
            return server._err(rid,4037,'Studio v1 accepts no executable tool capabilities')
        bot_id=policy.get('bot_id')
        if not isinstance(bot_id,str) or not 1<=len(bot_id)<=120:return server._err(rid,4037,'Invalid bot identity')
        session,error=server._sess(params,rid)
        if error:return error
        if session.get('running'):return server._err(rid,4009,'Session is running')
        key=session.get('session_key')
        if not key:return server._err(rid,4037,'Stored identity required')
        with lock:
            row=db.execute('SELECT bot_id FROM studio_policy WHERE session_key=?',(key,)).fetchone()
            if row and row[0]!=bot_id:return server._err(rid,4037,'Session belongs to another bot')
            apply_to_agent(session)
            db.execute('INSERT OR REPLACE INTO studio_policy VALUES(?,?,?)',(key,bot_id,json.dumps(policy)));db.commit()
        return server._ok(rid,dict(enforced=True,bot_id=bot_id,allowed_tools=[],policy_version=1))

    def submit(rid,params):
        session,error=server._sess(params,rid)
        if error:return error
        with lock:row=db.execute('SELECT policy FROM studio_policy WHERE session_key=?',(session.get('session_key'),)).fetchone()
        if row:
            if session.get('running'):return server._err(rid,4009,'Session is running')
            apply_to_agent(session)
        return original(rid,params)

    server._methods['session.policy.apply']=set_policy
    server._methods['prompt.submit']=submit
    return db
