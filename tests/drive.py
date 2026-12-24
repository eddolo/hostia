"""Run after cargo build from the hub directory. Uses only a disposable local hub."""
import os, tempfile, subprocess, json, http.client
from pathlib import Path

def api(path, token='', body=None, expected=200):
    c=http.client.HTTPConnection('127.0.0.1',47831,timeout=15)
    data=json.dumps(body) if isinstance(body,dict) else body
    c.request('POST' if body is not None else 'GET','/api/'+path,data,{'Content-Type':'application/json','Origin':'http://127.0.0.1:47831','Authorization':'Bearer '+token})
    r=c.getresponse()
    b=r.read()
    c.close()
    assert r.status==expected,(path,r.status,b[:80])
    if expected==200:
        return b if path.startswith('drive/') else json.loads(b)

with tempfile.TemporaryDirectory() as tmp:
    env={**os.environ,'LOCALAPPDATA':tmp,'XDG_DATA_HOME':tmp}
    env.pop('HOSTIA_DATA_DIR',None)
    exe=Path('target/debug/hostia-hub'+('.exe' if os.name=='nt' else ''))
    p=subprocess.Popen([exe],env=env,stdout=subprocess.PIPE,creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
    try:
        assert b'Hostia running' in p.stdout.readline()
        password='temporary example only'
        owner=api('setup',body=dict(user='owner',password=password,name='Disposable'))['token']
        for u in ['alex','jo']:
            api('accounts',owner,dict(user=u,role='member',enabled=True,password=password),204)
        alex,jo=[api('login',body=dict(user=u,password=password))['token'] for u in ['alex','jo']]
        f=api('drive',alex,dict(action='create',name='Private'))['id']
        def change(action,token=alex,expected=200,**kw):
            return api('drive',token,dict(action=action,folder=f,**kw),expected)
        assert not api('drive',owner)['folders']
        change('limit',size=1)
        change('upload',size=1048577,name='test',expected=409)
        child=change('create',name='Child')['id']
        change('read',user='jo')
        assert [d['id'] for d in api('drive',jo)['folders']]==[f]
        change('create',jo,403,name='Not mine')
        change('remove',expected=409)
        api('drive',alex,dict(action='read',folder=child,user='owner'))
        assert api('drive',owner)['folders'][0]['parent'] is None
        change('photo-backup',expected=403,name='image.png',size=10)
        api('drive',alex,dict(action='remove',folder=child))
        change('upload',jo,403,size=1,name='test')
        change('contribute',user='jo')
        item=change('upload',jo,name='note',size=7)['id']
        path='drive/'+str(item)+'/0'
        api(path,jo,b'wrong',409)
        api(path,jo,b'example',204)
        assert api(path,alex)==b'example'
        api(path,owner,expected=404)
        change('trash',jo,403,id=item)
        change('trash',id=item)
        api(path,jo,expected=404)
        change('restore',id=item)
        assert api(path,jo)==b'example'
        change('revoke',user='jo')
        api(path,jo,expected=404)
        change('trash',id=item)
        change('purge',id=item)
        change('remove')
        assert api('drive',owner)['used']==0
        print('Private folder, grants, cap, membership, restore, revoke and quota release passed')
    finally:
        p.terminate()
        p.wait()
