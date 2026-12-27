"""Run with an isolated binary and its compiled loopback port. No existing profiles."""
import argparse,base64,concurrent.futures,hashlib,hmac,http.client,json,os,socket,sqlite3,subprocess,tempfile,time
from pathlib import Path

parser=argparse.ArgumentParser()
parser.add_argument("exe",type=Path)
parser.add_argument("port",type=int)
args=parser.parse_args()
with socket.socket() as probe:
    probe.bind(("127.0.0.1",args.port))
def api(path,token="",body=None,expected=200):
    assert proc.poll() is None
    c=http.client.HTTPConnection("127.0.0.1",args.port,timeout=20)
    try:
        c.request("POST" if body is not None else "GET","/api/"+path,json.dumps(body) if body is not None else None,
                  {"Origin":f"http://127.0.0.1:{args.port}","Authorization":"Bearer "+token,"Content-Type":"application/json"})
        r=c.getresponse()
        raw=r.read()
        if expected is None:return r.status
        assert r.status==expected,(path,r.status,expected)
        if r.status==200:return json.loads(raw)
    finally:c.close()

original="Only for this test"
replacement="New local account phrase!"
guest="New viewer password"
def login(user,password,expected=200,factor=""):
    res=api("login","",dict(user=user,password=password,factor=factor),expected)
    if res:return res["token"]
def change(token,action,expected=200,**kw):
    return api("account-password",token,dict(action=action,**kw),expected)
def one_time(secret):
    b=base64.b32decode(secret)
    msg=(int(time.time())//30).to_bytes(8,"big")
    d=hmac.digest(b,msg,"sha1")
    i=d[-1]&15
    return "%06d"%((int.from_bytes(d[i:i+4],"big")&0x7fffffff)%1000000)
secrets=[original,replacement,guest]
with tempfile.TemporaryDirectory() as tmp:
    env={k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(LOCALAPPDATA=tmp,XDG_DATA_HOME=tmp,HOME=tmp)
    for run in range(2):
        proc=subprocess.Popen([args.exe.resolve(strict=True)],env=env,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,
                              creationflags=getattr(subprocess,"CREATE_NO_WINDOW",0))
        try:
            while True:
                msg=proc.stdout.readline()
                assert msg,"Hub did not start"
                if b"Hostia running" in msg:break
            if run:
                login("owner",original,401)
                login("owner",replacement,401)
                owner=login("owner",replacement,factor=codes[1])
                assert not api("account-password",owner)["active"]
                api("local-login","",request,403)
                check_tv()
                login("guest",guest)
                print("Restart preserved new passwords and enforced second factor")
                continue
            owner=api("setup","",dict(user="owner",password=original,name="Recovery test"))["token"]
            api("accounts",owner,dict(user="guest",role="viewer",enabled=True,password=original),204)
            viewer=login("guest",original)
            change(viewer,"create",403,password=original)
            change(viewer,"reset",403,password=original,target="owner",next=guest)
            db=next(Path(tmp).rglob("hub.sqlite3"))
            def check_tv():
                con=sqlite3.connect(db)
                try:assert con.execute("SELECT count(*) FROM home_viewers WHERE user='guest'").fetchone()==(0,)
                finally:con.close()
            fixture=sqlite3.connect(db)
            try:
                fixture.execute("INSERT INTO home_viewers VALUES('mock-tv','guest','TV',x'01',x'02',4102444800,'mock',x'03',x'04')")
                fixture.commit()
            finally:fixture.close()
            change(owner,"reset",password=original,target="guest",next=guest)
            check_tv()
            assert not api("status",viewer)["profile"]
            assert api("status",owner)["profile"]["role"]=="owner"
            login("guest",original,401)
            viewer=login("guest",guest)
            assert api("status",viewer)["profile"]["role"]=="viewer"
            assert not api("account-password",owner)["active"]
            change(owner,"create",401,password="invalid")
            change(viewer,"retire",403,password=guest)
            retired=change(owner,"create",password=original)["key"]
            secrets.append(retired)
            change(owner,"retire",401,password="invalid")
            assert api("account-password",owner)["active"]
            change(owner,"retire",password=original)
            assert not api("account-password",owner)["active"]
            change("","recover",401,key=retired,next=replacement)
            print("Kit retirement passed")
            key1=change(owner,"create",password=original)["key"]
            key2=change(owner,"create",password=original)["key"]
            secrets.extend([key1,key2])
            assert key1!=key2 and api("account-password",owner)==dict(active=True,key=None)
            change("","recover",401,key=key1,next=replacement)
            change("","recover",401,key="bad key",next=replacement)
            assert api("status",owner)["profile"]
            print("Permissions, viewer reset, session isolation and replacement passed")
            saved=api("login","",dict(user="owner",password=original,remember="04"+"11"*64))
            owner2=saved["token"]
            request=dict(id=saved["device"])
            assert api("local-login","",request)["nonce"]
            # Simulate a storage write failure after updating the password inside the transaction.
            db=next(Path(tmp).rglob("hub.sqlite3"))
            with sqlite3.connect(db) as fixture:
                assert fixture.execute("SELECT digest FROM owner_recovery").fetchone()[0]==hashlib.sha256(key2.encode()).digest()
                fixture.execute("CREATE TRIGGER interrupt BEFORE DELETE ON owner_recovery BEGIN SELECT RAISE(ABORT,'test'); END")
            change("","recover",500,key=key2,next=replacement)
            fixture.execute("DROP TRIGGER interrupt")
            fixture.close()
            assert api("account-password",owner)["active"]
            login("owner",original)
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                results=list(pool.map(lambda _:change("","recover",None,key=key2,next=replacement),range(2)))
            assert results.count(200)==1 and set(results)<={200,401,429},results
            api("local-login","",request,403)
            for t in owner,owner2:assert not api("status",t)["profile"]
            assert api("status",viewer)["profile"]
            change("","recover",401,key=key2,next=original)
            owner=login("owner",replacement)
            print("Failed write rollback, single redemption and owner revocation passed")
            change(owner,"change",password=replacement,next=original)
            assert not api("status",owner)["profile"]
            owner=login("owner",original)
            kit=change(owner,"create",password=original)["key"]
            setup=api("factor",owner,dict(action="begin",password=original))
            codes=setup["codes"]
            secrets.extend([kit,*codes])
            api("factor",owner,dict(action="enable",password=original,code=one_time(setup["secret"])))
            change("","recover",401,key=kit,next=replacement)
            fixture=sqlite3.connect(db)
            try:
                fixture.execute("CREATE TRIGGER interrupt BEFORE DELETE ON owner_recovery BEGIN SELECT RAISE(ABORT,'test'); END")
                change("","recover",500,key=kit,next=replacement,factor=codes[0])
                fixture.execute("DROP TRIGGER interrupt")
            finally:fixture.close()
            change("","recover",key=kit,next=replacement,factor=codes[0])
            login("owner",replacement,401,factor=codes[0])
            print("Recovery required second factor and consumed exactly one code")
        finally:
            proc.terminate()
            proc.wait(timeout=10)
            log=proc.stdout.read()
            for secret in secrets:
                assert secret.encode() not in log,"Unexpected secret in output"
