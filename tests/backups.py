"""Exercise backup and recovery with an isolated data folder and no LAN exposure."""
from pathlib import Path
import os,subprocess,time,http.client,json,shutil,tempfile,sqlite3
from contextlib import contextmanager,closing
exe=("target/release/hostia-hub" if os.environ.get("HOSTIA_TEST_RELEASE")=="1" else "target/debug/hostia-hub")+(".exe" if os.name=="nt" else "")
def isolated(profile):
    return dict({k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")},
                LOCALAPPDATA=str(profile), XDG_DATA_HOME=str(profile))

@contextmanager
def hub(profile):
    p=subprocess.Popen([exe],env=isolated(profile),
                       creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0),stdout=subprocess.PIPE)
    try:
        if not p.stdout.readline():raise RuntimeError("Test hub did not start. Check port 47831.")
        yield
    finally:
        p.terminate()
        p.wait()
def request(path,data=None,token='',expected=200):
    c=http.client.HTTPConnection('127.0.0.1',47831,timeout=12)
    payload=data if isinstance(data,bytes) else None if data is None else json.dumps(data)
    c.request('GET' if data is None else 'POST','/api/'+path,payload,
      {'Origin':'http://127.0.0.1:47831','Authorization':'Bearer '+token,'Content-Type':'application/json'})
    r=c.getresponse()
    body=r.read()
    c.close()
    assert r.status==expected,(r.status,body)
    if expected>=400:return
    if path.startswith("files/") or path.endswith(("/live","/draft")):return body
    return json.loads(body or b'null')
def wait(t):
    for i in range(100):
        data=request("backups",token=t)
        if not data['running']:
            assert not data['error']
            return data
        time.sleep(.1)
    raise TimeoutError
owner=dict(name="Test",user="test",password="only-test-profile")
person=dict(user="guest",password="only-guest-profile",role="member",enabled=True)
with tempfile.TemporaryDirectory() as tmp:
    # macOS may return /var as a symlink to /private/var. Compare against the same physical directory.
    root=Path(tmp).resolve(strict=True)
    folder=root/("Hostia" if os.name=="nt" else "hostia")
    with hub(root):
        t=request("setup",owner)["token"]
        request("accounts",person,t,204)
        m=request("login",person)["token"]
        request("owner-profiles",token=m,expected=403)
        request("owner-profiles",dict(action="forget",reference="other"),m,403)
        request("backups",token=m,expected=403)
        request("backups",{},m,403)
        request("schedule",{"daily":True},m,403)
        assert not wait(t)["daily"]
        request("files?name=sample.txt",b"restore test",m,201)
        shared=dict(room=1,body="first post",nonce="1"*32)
        first=request("chat",shared,m)
        assert request("chat",shared,m)==first
        request("chat",dict(shared,body="conflict"),m,409)
        request("chat",dict(shared,peer="test"),m,400)
        request("chat",dict(shared,body=" "),m,400)
        request("chat",dict(shared,body="a"*1001),m,400)
        request("rooms",dict(name="Team"),m,403)
        second=request("rooms",dict(name="Team"),t)
        request("rooms",dict(name="team"),t,409)
        assert not request(f"chat?room={second}",token=m)["messages"]
        request("chat",dict(peer="test",body="retained",nonce="0"*32),m)
        other=dict(person,user="third")
        request("accounts",other,t,204)
        third=request("login",other)["token"]
        request("chat",dict(peer="third",body="member thread",nonce="2"*32),m)
        assert not request("chat?peer=test",token=third)["messages"]
        assert len(request("chat?peer=guest",token=t)["messages"])==1
        assert len(request("chat?peer=guest",token=third)["messages"])==1
        assert len(request("chat?room=1",token=t)["messages"])==1
        for who in (third,t,m):
            for n in range(17):
                request("chat",dict(room=1,body=str(n),nonce=f"{n+3:032x}"),who)
        newest=request("chat?room=1",token=t)
        assert len(newest["messages"])==50 and newest["more"]
        cursor=newest["messages"][0]["id"]
        older=request(f"chat?room=1&before={cursor}",token=t)
        assert len(older["messages"])==2 and not older["more"]
        assert request(f"chat?room=1&after={cursor}",token=t)["messages"]==newest["messages"][1:]
        page=b"<!doctype html><title>Test</title><h1>Hostia</h1>"
        request("sites",expected=403)
        request("sites/upload?title=Demo",page,m,403)
        request("sites/upload?title=Demo",b"\xff",t,400)
        request("sites/upload?title=Demo",page,t,201)
        request("sites/upload?title=demo",page,t,409)
        assert not request("sites",token=m)
        assert request("sites/1/draft",token=t)==page
        request("sites/1/draft",token=m,expected=404)
        publish=dict(id=1,revision=1,action="publish")
        request("sites/edit",publish,m,403)
        request("sites/edit",publish,t,204)
        request("sites/edit",publish,t,409)
        request("sites/upload?id=1&revision=2",b"new",t,201)
        assert request("sites/1/live",token=m)==page
        assert request("sites",token=m)[0]["draft"] is None
        request("sites/edit",dict(id=1,revision=3,action="hide"),t,204)
        request("sites/1/live",token=m,expected=404)
        request("sites/edit",dict(id=1,revision=4,action="restore"),t,204)
        request("backups",{},t,202)
        entry=wait(t)["entries"][0]
        assert not entry["automatic"]
        check=dict(name=entry["name"],second=False)
        original=folder/"Backups"/entry["name"]
        saved_bytes=original.read_bytes()
        request("backups/check",check,m,403)
        request("backups/check",dict(check,name="../hub.sqlite3"),t,404)
        request("backups/check",dict(check,second=True),t,404)
        report=request("backups/check",check,t)
        assert report==dict(encrypted=False,users=2,files=1,documents=0),report
        restore_request=dict(check,keep=False)
        request("backups/restore",restore_request,m,403)
        request("backups/restore",dict(restore_request,name="../hub.sqlite3"),t,404)
        request("backups/restore",dict(restore_request,second=True),t,404)
        request("backups/restore",dict(restore_request,folder="other"),t,422)
        rehearsal=request("backups/restore",restore_request,t)
        assert rehearsal==dict(inspection=report,folder=None)
        assert not list(original.parent.glob("Recovered-*"))
        kept=request("backups/restore",dict(restore_request,keep=True),t)
        recovered=Path(kept["folder"])
        assert recovered.parent==original.parent and kept["inspection"]==report
        assert [p.name for p in recovered.iterdir()]==["hub.sqlite3"]
        with closing(sqlite3.connect(recovered/"hub.sqlite3")) as db:
            for table in ("local_devices","owner_profiles","home_viewers","owner_recovery"):
                assert db.execute("SELECT count(*) FROM "+table).fetchone()==(0,)
            assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
        assert original.read_bytes()==saved_bytes
        broken=original.with_name("manual-1-0000000000000001.sqlite3")
        broken.write_bytes(saved_bytes[:128])
        request("backups/check",dict(check,name=broken.name),t,422)
        request("backups/restore",dict(restore_request,name=broken.name,keep=True),t,422)
        assert list(original.parent.glob("Recovered-*"))==[recovered]
        assert broken.read_bytes()==saved_bytes[:128]
        broken.write_bytes(saved_bytes)
        with closing(sqlite3.connect(broken)) as db:
            db.executescript("""
                INSERT INTO folders(name,creator) VALUES('Demo','test');
                INSERT INTO documents(folder,name,author,size,received)
                    VALUES(last_insert_rowid(),'missing.txt','test',7,7);
            """)
            assert db.execute("PRAGMA integrity_check").fetchone()==("ok",)
        damaged=broken.read_bytes()
        request("backups/check",dict(check,name=broken.name),t,422)
        assert broken.read_bytes()==damaged
        broken.unlink()
        assert request("files/1",token=m)==b"restore test"
        request("schedule",{"daily":True},t,204)
        initial=wait(t)
        assert len(initial["entries"])==2 and initial["hours"]==24 and initial["keep"]==3
        for hours,keep in ((0,3),(24,2),(6,31),(25,7)):
            request("schedule",dict(daily=True,hours=hours,keep=keep),t,400)
        request("schedule",dict(daily=True,hours=6,keep=7),t,204)
        assert len(wait(t)["entries"])==2
        request("remove/1",{},t,204)
        assert not request("library",token=t)["files"]
    with hub(root):
        t=request("login",owner)["token"]
        current=wait(t)
        assert current["daily"] and len(current["entries"])==2
        assert current["hours"]==6 and current["keep"]==7
        request("schedule",{"daily":False},t,204)
        assert not wait(t)["daily"] and wait(t)["keep"]==7
        request("schedule",{"daily":True},t,204)
        assert wait(t)["hours"]==6
        copies=folder/"Backups"
        auto=next(copies.glob("daily-*.sqlite3"))
        for i in range(1,6):
            shutil.copyfile(auto,copies/f"daily-{i}-000000000000000{i}.sqlite3")
        request("schedule",dict(daily=True,hours=6,keep=3),t,204)
        assert len(wait(t)["entries"])==7 # no pruning until a verified new copy
        auto.rename(copies/f"daily-{int(time.time())-7*3600}-0000000000000006.sqlite3")
        request("schedule",dict(daily=True,hours=6,keep=3),t,204)
        final=wait(t)["entries"]
        assert sum(e["automatic"] for e in final)==3
        assert any(e["name"]==entry["name"] for e in final)
        flag=copies/"daily.enabled"
        flag.write_bytes(b"1")
        legacy=wait(t)
        assert legacy["daily"] and legacy["hours"]==24 and legacy["keep"]==3
        flag.write_bytes(b'{"hours":0,"keep":0}')
        broken_plan=wait(t)
        assert broken_plan["schedule_error"] and len(broken_plan["entries"])==4
        request("schedule",dict(daily=True,hours=168,keep=30),t,204)
        repaired=wait(t)
        assert not repaired["schedule_error"] and repaired["hours"]==168 and repaired["keep"]==30
        request("schedule",{"daily":False},t,204)
        assert not wait(t)["daily"]
    saved=root/"Hostia-before-restore"
    folder.rename(saved)
    folder.mkdir(mode=0o700)
    source=saved/"Backups"/entry["name"]
    live=folder/"hub.sqlite3"
    stage=folder/"restore-backup.part"
    options=dict(env=isolated(root),creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
    def restore(path,answer=b"RESTORE\n",success=False,**kwargs):
        r=subprocess.run([exe,"--restore-backup",str(path)],input=answer,capture_output=True,
                         timeout=30,**options,**kwargs)
        assert (r.returncode==0)==success,(r.stdout,r.stderr)
        assert source.read_bytes()==saved_bytes
        return r.stderr
    broken=root/"incomplete.sqlite3"
    broken.write_bytes(saved_bytes[:128])
    restore(broken)
    broken.write_bytes(damaged)
    assert b"Drive records are incomplete" in restore(broken)
    assert broken.read_bytes()==damaged and not live.exists() and not stage.exists()
    restore(source,b"\n")
    assert not list(folder.iterdir())
    if os.name=="posix":
        import resource,signal
        # Bound just this child, never fill the machine's drive.
        def cap():
            signal.signal(signal.SIGXFSZ,signal.SIG_IGN)
            resource.setrlimit(resource.RLIMIT_FSIZE,(4096,4096))
        assert len(saved_bytes)>4096
        restore(source,preexec_fn=cap)
        assert not list(folder.iterdir())
    with subprocess.Popen([exe,"--restore-backup",str(source)],stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE,**options) as child:
        try:
            assert b"Type RESTORE" in child.stdout.readline()+child.stdout.readline()
            assert stage.is_file() and not live.exists()
        finally:
            child.kill()
            child.wait()
    assert b"Interrupted restore" in subprocess.run([exe],capture_output=True,timeout=10,**options).stderr
    assert b"Interrupted restore" in restore(source)
    assert not live.exists()
    folder.rename(root/"incomplete")
    # A previous installation or an older snapshot may still contain device grants.
    legacy=root/"older backup.sqlite3"
    shutil.copyfile(source,legacy)
    with closing(sqlite3.connect(legacy)) as old:
        old.executescript("""
            INSERT INTO owner_recovery VALUES(1,zeroblob(32));
            INSERT INTO local_devices VALUES('mock-pc','http://127.0.0.1:47831',x'12');
            INSERT INTO home_viewers VALUES('mock-tv','guest','TV',x'01',x'02',4102444800,'mock',x'03',x'04');
        """)
    old_bytes=legacy.read_bytes()
    restore(legacy,success=True)
    assert legacy.read_bytes()==old_bytes
    with closing(sqlite3.connect(live)) as recovered:
        assert recovered.execute("SELECT count(*) FROM local_devices").fetchone()==(0,)
        assert recovered.execute("SELECT count(*) FROM home_viewers").fetchone()==(0,)
        assert recovered.execute("SELECT count(*) FROM owner_recovery").fetchone()==(0,)
    print("Restore removed saved desktop, TV access and recovery kit from a legacy copy")
    before=live.read_bytes()
    assert b"empty data folder" in restore(source)
    assert live.read_bytes()==before and not stage.exists()
    print("Restore cancellation, interruption, retry and overwrite refusal passed")
    with hub(root):
        t=request("login",owner)["token"]
        assert not wait(t)["daily"]
        m=request("login",person)["token"]
        assert request("chat?peer=test",token=m)["messages"][0]["body"]=="retained"
        assert request("files/1",token=m)==b"restore test"
        assert request("sites/1/live",token=m)==page
        assert request("sites/1/draft",token=t)==b"new"
        request("sites/edit",dict(id=1,revision=5,action="publish"),t,204)
        assert request("sites/1/live",token=m)==b"new"
        request("sites/edit",dict(id=1,revision=6,action="delete"),t,204)
        assert not request("sites",token=t)
        request("security",token=m,expected=403)
        request("security",dict(locked=True),m,403)
        assert request("security",token=t)["local_guests"]==1
        previous=request("login",owner)["token"]
        request("security",dict(locked=True),t,204)
        request("library",token=m,expected=403)
        request("library",token=previous,expected=403)
        request("login",person,expected=403)
        assert request("library",token=t)["locked"]
    with hub(root):
        t=request("login",owner)["token"]
        assert request("security",token=t)["locked"]
        request("login",person,expected=403)
        request("security",dict(locked=False,password="incorrect test password"),t,401)
        assert request("security",token=t)["locked"]
        request("security",dict(locked=False,password=owner["password"]),t,204)
        assert not request("security",token=t)["locked"]
        assert request("login",person)["token"]
        print("Lockdown, stale session removal, restart and owner recovery passed")
print("Owner-only backups, schedule persistence and offline restore passed")
