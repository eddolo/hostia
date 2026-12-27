"""Check interruption and storage errors on an isolated test build."""
import http.client,json,os,socket,sqlite3,subprocess,sys,tempfile
from pathlib import Path

exe=Path(sys.argv[1]).resolve(strict=True)
port=int(sys.argv[2])
assert port==49231 and __debug__
creds=dict(user='tester',password='sample test password')
def api(name,data=None,status=200):
    assert proc.poll() is None
    raw=isinstance(data,bytes)
    c=http.client.HTTPConnection('127.0.0.1',port,timeout=20)
    try:
        c.request('GET' if data is None else 'POST','/api/'+name,
                  data if raw or data is None else json.dumps(data),
                  {'Authorization':'Bearer '+token,'Origin':f'http://127.0.0.1:{port}',
                   'Content-Type':'application/octet-stream' if raw else 'application/json'})
        r=c.getresponse()
        b=r.read()
        assert r.status==status,(name,status,r.status)
        if status==200:return b if name.startswith('drive/') else json.loads(b)
    finally:c.close()

with tempfile.TemporaryDirectory() as temp:
    env={k:v for k,v in os.environ.items() if not k.upper().startswith('HOSTIA_')}
    env.update(LOCALAPPDATA=temp,XDG_DATA_HOME=temp,HOME=temp)
    first=b'x'*1048576
    for stage in range(3):
        with socket.socket() as sock:sock.bind(('127.0.0.1',port))
        proc=subprocess.Popen([exe],env=env,stdout=subprocess.PIPE,creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
        try:
            assert b'127.0.0.1:49231' in proc.stdout.readline()
            token=''
            if stage==0:
                token=api('setup',dict(**creds,name='Test'))['token']
                folder=api('drive',dict(action='create',name='Test'))['id']
                def change(action,expect=200,**kw):
                    return api('drive',dict(folder=folder,action=action,**kw),expect)
                change('limit',size=2)
                change('upload',409,name='beyond.bin',size=3*1048576)
                file=change('upload',name='sample.bin',size=len(first)+3)['id']
                part=f'drive/{file}/'
                api(part+'0',first,204)
            else:
                api('drive',status=403)
                token=api('login',creds)['token']
                assert api(part+'0')==first
                if stage==1:
                    db=sqlite3.connect(next(Path(temp).rglob('hub.sqlite3')))
                    try:
                        db.execute("CREATE TRIGGER full_test BEFORE INSERT ON parts BEGIN SELECT RAISE(ABORT,'simulated failed write');END")
                        api(part+'1',b'end',500)
                        assert api('drive')['folders'][0]['files'][0]['received']==len(first)
                        db.execute('DROP TRIGGER full_test')
                    finally:db.close()
                    api(part+'1',b'end',204)
                else:
                    assert api(part+'1')==b'end'
                    assert api('drive')['folders'][0]['files'][0]['received']==len(first)+3
        finally:
            proc.kill()
            proc.wait(timeout=10)
    print('Quota bound, interrupted upload, failed write, retry and two abrupt restarts passed')
