"""Windows and Linux upgrade rehearsal with two extracted hub executables.

Requires pywinpty on Windows or ptyprocess on Linux and an unused loopback port. Run twice, with and without
--plain. Both executables must use the same port. Use --port only when
testing builds compiled for an isolated port. Never run against a live hub.
"""
from pathlib import Path
from contextlib import contextmanager
import argparse, hashlib, http.client, json, os, queue, shutil, socket
import subprocess, tempfile, threading, time
if os.name == "nt":
    from winpty import PtyProcess
else:
    from ptyprocess import PtyProcessUnicode as PtyProcess
flags_no_window = getattr(subprocess, "CREATE_NO_WINDOW", 0)

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("baseline", type=Path)
parser.add_argument("candidate", type=Path)
parser.add_argument("--plain", action="store_true", help="upgrade before enabling encryption")
parser.add_argument("--port", type=int, default=47831)
parser.add_argument("--version", default="2.0.7")
parser.add_argument("--from-version", choices=["1.0.0","1.1.0","2.0.0","2.0.1","2.0.2","2.0.3","2.0.4"], default="1.1.0")
args = parser.parse_args()
if not __debug__:
    parser.error("Run with Python assertions enabled")
old = str(args.baseline.resolve(strict=True))
new = str(args.candidate.resolve(strict=True))
assert old != new
with socket.socket() as probe:
    if os.name == "nt":
        probe.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
    probe.bind(("127.0.0.1", args.port))
workspace = tempfile.TemporaryDirectory(prefix="hostia-upgrade-")
base = Path(workspace.name).resolve()
env = {k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
mirror = base / "Second"
mirror.mkdir()
env.update(LOCALAPPDATA=str(base), XDG_DATA_HOME=str(base), HOSTIA_BACKUP_DIR=str(mirror))
media=base/'Media'
media.mkdir()
movie=media/'Trip.mp4'
movie.write_bytes(os.urandom(1048577))
before_movie=hashlib.sha256(movie.read_bytes()).digest()
env.update(HOSTIA_MEDIA_DIR=str(media))
account={'name':'Migration hub','user':'testOwner','password':'testing-local-password'}
phrase="Test-only Hub secret & ' Sample"
db=base/("Hostia" if os.name=="nt" else "hostia")/"hub.sqlite3"
def call(path,body=None,token='',code=200):
    conn=http.client.HTTPConnection('127.0.0.1',args.port,timeout=8)
    payload=None if body is None else (body if isinstance(body,bytes) else json.dumps(body))
    conn.request("GET" if body is None else "POST","/api/"+path,payload,{'Origin':f'http://127.0.0.1:{args.port}','Content-Type':'application/json','Authorization':'Bearer '+token})
    r=conn.getresponse()
    b=r.read()
    assert r.status==code,(path,r.status,code)
    conn.close()
    if code>=400 or path.startswith('files/'):return b
    return json.loads(b or b'null')
def readall(p,q):
    try:
        while True:
            d=p.read()
            if not d:break
            q.put(d)
    except EOFError:pass
    finally:q.put(None)
@contextmanager
def console(*flags):
    p=PtyProcess.spawn([hub,*flags],env=env,dimensions=(45,160))
    q=queue.Queue()
    threading.Thread(target=readall,args=(p,q),daemon=True).start()
    def expect(word,answer=None):
        out=''
        while word not in out:
            try:d=q.get(timeout=20)
            except queue.Empty:raise RuntimeError('timeout',word,out)
            if d is None:raise RuntimeError('early exit',word,out)
            out+=d
            assert phrase not in out
        if answer is not None:
            time.sleep(.15)
            p.write(answer+'\r')
    try:yield expect
    finally:
        time.sleep(.3)
        if p.isalive():p.terminate(force=True)
        p.close(force=True)
        if os.name=="nt":
            # The pseudo-console can close before the hub has released Winsock.
            deadline=time.monotonic()+8
            while True:
                with socket.socket() as probe:
                    probe.setsockopt(socket.SOL_SOCKET,socket.SO_EXCLUSIVEADDRUSE,1)
                    try:
                        probe.bind(("127.0.0.1",args.port))
                        break
                    except OSError as e:
                        if e.winerror not in (10013,10048) or time.monotonic()>=deadline:
                            raise
                time.sleep(.05)
def check_library(setup=False):
    owner=call("login",account)["token"]
    def guest(name):
        body=dict(user=name,role="viewer",enabled=True,password="testing-viewer-only")
        if setup:call("accounts",body,owner,204)
        return call("login",body)["token"]
    viewer=guest("viewer")
    other=guest("other")
    if setup:
        call("cinema/folder",dict(action="share",guest="viewer",revision=0),owner,204)
        # Subsequent launches must recover the saved link without an environment override.
        del env["HOSTIA_MEDIA_DIR"]
    assert call("cinema/media",token=owner)["settings"]["path"]==str(media)
    for _ in range(100):
        catalog=call("cinema/media",token=viewer)
        if catalog["items"]:break
        time.sleep(.1)
    assert len(catalog["items"])==1,catalog
    item=catalog["items"][0]
    assert item["name"]=="Trip.mp4"
    info=dict(source="disk",id=item["id"])
    label="disk"+str(item["id"])
    assert not call("cinema/media",token=other)["configured"]
    call("cinema",info,other,404)
    call("backups",token=viewer,code=403)
    ticket=call("cinema",info,viewer)
    if setup:
        call("cinema/watchlist",dict(info,saved=True),viewer,204)
        call("cinema/progress",dict(key=ticket,seconds=45,length=120),viewer,204)
    assert call("cinema/watchlist",token=viewer)==[label]
    assert call("cinema/progress",token=viewer)==[dict(key=label,seconds=45,length=120)]
    assert not call("cinema/progress",token=other)
    assert hashlib.sha256(movie.read_bytes()).digest()==before_movie
    assert hashlib.sha256(call("files/1",token=owner)).digest()==hashlib.sha256(b"sample shared content").digest()
    print("Library ID, viewer grants, watchlist, playback position and file hashes verified")
hub=old
p=subprocess.Popen([old],env=env,creationflags=flags_no_window,stdout=subprocess.PIPE)
try:
    assert b'Hostia running' in p.stdout.readline()
    assert call('status')['version']==args.from_version
    t=call('setup',account)['token']
    call('files?name=test.txt',b'sample shared content',t,201)
    check_library(True)
finally:p.terminate();p.wait()
if args.plain:
    hub=new
    with console() as ask:
        ask('Hostia running')
        assert call('status')['version']==args.version
        t=call('login',account)['token']
        assert not call('account-password',token=t)['active']
        assert call('files/1',token=t)==b'sample shared content'
        check_library()
        print('Verified plain hub upgrade')
before=db.read_bytes()
with console('--protect') as ask:
    ask('owner account password:', 'wrong mock password')
    ask('Owner password incorrect')
assert db.read_bytes()==before
with console('--protect') as ask:
    ask('owner account password:',account['password'])
    ask('New hub passphrase:',phrase)
    ask('Repeat hub passphrase:',phrase)
    ask('Protection verified')
hub=new
assert not db.read_bytes().startswith(b'SQLite format')
assert next(db.parent.glob('before-protection-*')).read_bytes()==before
with console() as ask:
    ask('Unlock hub:', 'wrong mock passphrase')
    ask('Cannot open the hub')
with console() as ask:
    ask('Unlock hub:',phrase)
    ask('Hostia running')
    t=call('login',account)['token']
    assert not call('account-password',token=t)['active']
    assert call('files/1',token=t)==b'sample shared content'
    check_library()
    assert call('backups',token=t)['protected']
    call('chat',dict(room=1,body='retained after restore',nonce='e'*32),t)
    folder=call('drive',dict(action='create',name='Private'),t)['id']
    file=call('drive',dict(action='upload',name='Test.webm',size=5,folder=folder),t)['id']
    call(f'drive/{file}/0',b'proof',t,204)
    call('drive',dict(action='send',id=file,folder=folder,user='viewer',seconds=3600),t)
    assert len(call('drive',token=t)['transfers'])==1
    call('cinema/autoplay',True,t,204)
    call('cinema/description/drive/'+str(file),dict(description='Dunes'),t,204)
    key=call('cinema',dict(source='drive',id=file),t)
    call('cinema/progress',dict(key=key,seconds=17,length=100),t,204)
    call('backups',{},t,202)
    for i in range(100):
        data=call('backups',token=t)
        if not data['running']:break
        time.sleep(.2)
    assert not data['error'] and data['entries'][0]['protected'],data
    copy=Path(data['folder'])/data['entries'][0]['name']
    assert (mirror/copy.name).read_bytes()==copy.read_bytes()
    assert call('status')['version']==args.version
    def daily():
        call('schedule',dict(daily=True),t,204)
        for _ in range(120):
            result=call('backups',token=t)
            if not result['running']:return result
            time.sleep(.1)
        raise TimeoutError()
    report=daily()
    assert not report['error']
    dailyname=next(e['name'] for e in report['entries'] if e['automatic'])
    target=mirror/dailyname
    local=copy.parent/dailyname
    ok=local.read_bytes()
    assert target.read_bytes()==ok
    changed=ok[:-1]+bytes([ok[-1]^1])
    for second in [False, True]:
        result=call('backups/check',dict(name=dailyname,second=second),t)
        assert result==dict(encrypted=True,users=2,documents=1,files=1),result
        trial=call('backups/restore',dict(name=dailyname,second=second,keep=False),t)
        assert trial==dict(folder=None,inspection=result)
        assert not list(local.parent.glob('Recovered-*'))
    print('Encrypted local and second copy report passed')
    target.write_bytes(changed)
    call('backups/check',dict(name=dailyname,second=True),t,422)
    assert call('backups/check',dict(name=dailyname,second=False),t)['encrypted']
    assert 'differs' in daily()['error']
    assert target.read_bytes()==changed and local.read_bytes()==ok
    target.rename(mirror/'separate-copy')
    assert not daily()['error'] and target.read_bytes()==ok
    call('schedule',dict(daily=False),t,204)
    print('Second encrypted copy verified, damaged copy preserved, retry recovered')
    copy=mirror/copy.name
    call('remove/1',{},t,204)
with console('--check-backup') as ask:
    ask('press Enter.',str(copy))
    ask('typing is hidden):',phrase)
    ask('Integrity check passed')
db.parent.rename(base/'original-hub')
digest=hashlib.sha256(copy.read_bytes()).digest()
with console('--restore-backup',str(copy)) as ask:
    ask('typing is hidden):','wrong mock passphrase')
    ask('Cannot open the hub')
assert not db.exists()
with console('--restore-backup',str(copy)) as ask:
    ask('typing is hidden):',phrase)
    ask('Type RESTORE','RESTORE')
    ask('Restore complete')
assert hashlib.sha256(copy.read_bytes()).digest()==digest
assert db.exists() and not (db.parent/'restore-backup.part').exists()
print('Encrypted restore refused the wrong phrase and preserved the backup')
alt=base/'external'
alt.mkdir(mode=0o700)
env['HOSTIA_DATA_DIR']=str(alt)
assert subprocess.run([hub],env=env,creationflags=flags_no_window).returncode!=0
shutil.copyfile(db,alt/'hub.sqlite3')
with console() as ask:
    ask('Unlock hub:',phrase)
    ask('Hostia running')
    t=call('login',account)['token']
    assert call('files/1',token=t)==b'sample shared content'
    assert call('drive',token=t)['folders'][0]['files'][0]['received']==5
    assert not call('drive',token=t)['transfers']
    print('Restore preserved document and cleared active transfers')
    assert call('cinema/progress',token=t)[0]['seconds']==17
    assert call('cinema/autoplay',token=t)
    assert call('drive',token=t)['folders'][0]['files'][0]['description']=='Dunes'
    # A restored database on a different host must not grant access to local media.
    viewer=call("login",dict(user="viewer",password="testing-viewer-only"))["token"]
    for token in (viewer,t):
        catalog=call("cinema/media",token=token)
        assert not catalog["configured"] and not catalog["items"]
    assert hashlib.sha256(movie.read_bytes()).digest()==before_movie
    print("Restored profile did not reopen a linked folder")
    print('Cinema progress, autoplay and descriptions survived encrypted backup and restore')
    assert call('chat?room=1',token=t)['messages'][0]['body']=='retained after restore'
workspace.cleanup()
print(f"{args.from_version} to {args.version} upgrade and recovery passed")
