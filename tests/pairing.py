"""Only connects to the in-memory test fixture, using its pinned certificate."""
import socket, hashlib, http.client, json, ssl, sys
from urllib.parse import urlsplit
url, pin, local = sys.argv[1:]
assert urlsplit(url).hostname == '127.0.0.1' and local.startswith('127.0.0.1:')
def call(path,data=None,token=None,status=200,remote=False,cookie=None,audio=False,controls=None):
    if remote:
        c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=10)
        c.connect()
        assert hashlib.sha256(c.sock.getpeercert(True)).hexdigest().upper()==pin.replace(':','')
        headers={'Origin':url}
    else:
        c=http.client.HTTPConnection(local,timeout=10)
        headers={'Host':'127.0.0.1:47831','Origin':'http://127.0.0.1:47831'}
    headers['Content-Type']='application/json'
    if audio:headers['X-Hostia-Audio']='1'
    if token: headers['Authorization']='Bearer '+token
    if cookie:headers['Cookie']=cookie
    c.request('GET' if data is None else 'POST','/api/'+path,None if data is None else data if isinstance(data,bytes) else json.dumps(data),headers)
    r=c.getresponse()
    b=r.read()
    if controls:assert r.getheader("X-Hostia-Remote")==controls
    assert r.status==status,(path,r.status,b[:120])
    c.close()
    return (b if r.getheader('Content-Type') in ('image/jpeg','application/octet-stream') else json.loads(b) if b and status==200 else None,r.getheader('Set-Cookie'))
def login(user,code=None,cookie=None,expected=200,password='dummy-test-pass'):
    return call('login',dict(user=user,password=password,code=code),remote=True,cookie=cookie,status=expected)
admin=call('login',dict(user='owner',password='dummy-test-pass'))[0]['token']
def check_activity(status,recent,remembered=0):
    activity=status['guestActivity']
    assert activity==dict(rememberedDevices=remembered,recentSessions=recent),activity
    assert all(type(count) is int for count in activity.values())
empty=call('status',token=admin)[0]
assert empty['sharing'] and not empty['paused']
check_activity(empty,0)
assert 'guestActivity' not in call('status',remote=True)[0]
assert call("discovery",token=admin)[0]["seconds"]==0
call("discovery",status=403)
call("discovery",status=404,remote=True)
call("discovery",dict(name=" "),admin,400)
with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as receiver:
    receiver.bind(("127.0.0.1",47833))
    receiver.settimeout(3)
    assert call("discovery",dict(name="Studio"),admin)[0]["seconds"]>590
    assert receiver.recv(512)==b"Hostia/1 Studio"
    assert receiver.recv(512)==b"Hostia/1 Studio"
    assert call("discovery",dict(name=None),admin)[0]["seconds"]==0
    receiver.settimeout(1.7)
    try:
        receiver.recv(512)
        raise AssertionError("announcement after hiding")
    except socket.timeout:
        pass
def issue(user='writer',expected=200):
    return call('devices',dict(user=user,label='Phone'),admin,expected)[0]
# QR approval is delivered only to the polling TV. Do not borrow a phone's cookies.
call('tv/start',{},status=404)
def tv_request(cookie=None):
    request=call('tv/start',{},remote=True,cookie=cookie)[0]
    return {k:request[k] for k in ('id','secret')},request['digits']
proof,digits=tv_request()
assert len(digits)==6 and digits.isdigit()
call('tv/poll',dict(proof,secret='0'*64),status=410,remote=True)
assert call('tv/poll',proof,remote=True)==(None,None)
cred=dict(user='reader',password='dummy-test-pass',code=issue('reader')['code'])
approval=dict(id=proof['id'],digits=digits,credentials=cred)
call('tv/approve',dict(approval,digits='wrong'),status=400,remote=True)
assert call('tv/approve',approval,status=204,remote=True)==(None,None)
call('tv/approve',approval,status=410,remote=True)
# Approval creates a session before the TV collects its credentials.
check_activity(call('status',token=admin)[0],0)
grant,tv_cookie=call('tv/poll',proof,remote=True)
assert grant['user']=='reader' and tv_cookie.startswith('__Host-hostia-')
viewer=grant['token']
def pause_home():
    endpoint='network/pause'
    pause=dict(paused=True,fingerprint=pin)
    resume=dict(pause,paused=False)
    stale=('0' if pin[0]!='0' else '1')+pin[1:]
    status=call('status',token=admin)[0]
    assert status['sharing'] and status['paused'] is False and status['sharingId']==pin
    anonymous=call('status')[0]
    assert anonymous['sharingId'] is None and 'guestActivity' not in anonymous
    guest=call('status',token=viewer,remote=True)[0]
    assert guest['profile']['role']=='viewer' and guest['sharingId'] is None
    assert 'guestActivity' not in guest
    check_activity(call('status',token=admin)[0],1)
    call(endpoint,pause,viewer,404,remote=True)
    call(endpoint,pause,status=403)
    member=call('login',dict(user='writer',password='dummy-test-pass'))[0]['token']
    local_member=call('status',token=member)[0]
    assert local_member['sharingId'] is None and 'guestActivity' not in local_member
    call(endpoint,pause,member,403)
    call('logout',{},member,204)
    call(endpoint,dict(pause,fingerprint=stale),admin,409)
    # Leave a QR request and a live authenticated HTTP/1.1 connection open.
    pending,_=tv_request()
    assert call('tv/poll',pending,remote=True)==(None,None)
    assert call('discovery',dict(name='Studio'),admin)[0]['seconds']>0
    idle=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=5)
    closed=(ConnectionResetError,ConnectionAbortedError,ssl.SSLEOFError,BrokenPipeError)
    try:
        idle.connect()
        assert hashlib.sha256(idle.sock.getpeercert(True)).digest().hex(':').upper()==pin
        idle.request('GET','/api/status',headers={'Origin':url,'Authorization':'Bearer '+viewer})
        response=idle.getresponse()
        assert response.status==200 and json.loads(response.read())['profile']['user']=='reader'
        assert idle.sock is not None and not response.will_close
        call(endpoint,pause,admin,204)
        # Read the original socket. Another request could silently reconnect.
        try:assert idle.sock.recv(1)==b''
        except closed:pass
    finally:idle.close()
    call(endpoint,dict(resume,fingerprint=stale),admin,409)
    paused=call('status',token=admin)[0]
    assert paused['paused'] is True and paused['sharing'] and paused['sharingId']==pin
    check_activity(paused,0)
    assert call('library',token=admin)[0]['network']['fingerprint']==pin
    blocked=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=5)
    try:blocked.connect()
    except closed:pass
    else:raise AssertionError('paused home sharing negotiated TLS')
    finally:blocked.close()
    call(endpoint,resume,admin,204)
    active=call('status',token=admin)[0]
    assert active['paused'] is False and active['sharing'] and active['sharingId']==pin
    assert call('discovery',token=admin)[0]['seconds']==0
    call('tv/poll',pending,status=410,remote=True)
    assert call('status',token=viewer,remote=True)[0]['profile']['user']=='reader'
    check_activity(call('status',token=admin)[0],1)
    print('Home pause closed idle TLS, cleared discovery and QR, retained the viewer on resume')
pause_home()
# Automatic timers belong to the local owner. Guests can only signal their own activity.
limits=call("timeouts",token=admin)[0]
assert limits["owner"]["mode"]==limits["sharing"]["mode"]=="never"
call("timeouts",status=403)
call("local-login",{},viewer,404,remote=True)
call("forget-local",{},viewer,404,remote=True)
call("owner-profiles",{},viewer,404,remote=True)
call("timeouts",token=viewer,status=404,remote=True)
call("timeouts",limits,viewer,404,remote=True)
call("activity",{},status=403,remote=True)
call("activity",{},viewer,204,remote=True)
call("timeouts",dict(limits,sharing=dict(mode="fixed",minutes=0)),admin,400)
updated=dict(limits,owner=dict(mode="idle",minutes=10))
call("timeouts",updated,admin,204)
assert call("timeouts",token=admin)[0]==updated
call("timeouts",limits,admin,204)
approval_id=next(d["id"] for d in call("devices",token=admin)[0] if d["user"]=="reader" and d["sessions"]==1)
call("trust-viewer",dict(id=approval_id),viewer,404,remote=True)
call("trust-viewer",dict(id=approval_id),admin,204)
assert any(d["trusted"] for d in call("devices",token=admin)[0])
call("cast/open",{},status=403,remote=True)
code=call("cast/open",{},viewer,remote=True)[0]
view="cast/view/"+code
send="cast/send/"+code
call(view,token=viewer,status=204,remote=True)
call(send,b"test",viewer,404,remote=True)
call(send,b"test",None,403)
call(send,b"test",admin,400)
for suffix in [b"a",b"b"]:
    frame=bytes([255,216,255])+suffix*10240
    call(send,frame,admin,204)
other=login("reader",cookie=tv_cookie.split(";")[0])[0]["token"]
call(view,token=other,status=403,remote=True)
assert call(view,token=viewer,remote=True)[0]==frame
call(view,token=viewer,status=204,remote=True)
packet=b"HTA1"+(32).to_bytes(4,"big")+bytes(32)+frame
call(send,b"HTA1"+bytes([255])*4,admin,400)
call(send,packet,admin,204)
assert call(view,token=viewer,remote=True,audio=True)[0]==packet
call(send,packet,admin,204)
assert call(view,token=viewer,remote=True)[0]==frame
call(view,{},viewer,204,remote=True)
call(send,frame,admin,410)
call("cast/receivers",status=403)
call("cast/receivers",token=viewer,remote=True,status=404)
ready=call("cast/ready",{},viewer,remote=True)[0]
assert len(ready)==32 and call("cast/receivers",token=admin)[0]["devices"][0]["id"]==ready
call("cast/browser/"+ready,{},viewer,404,remote=True)
call("cast/input/"+ready,{"action":"click"},other,403,remote=True)
call("cast/input/"+ready,{"action":"script"},viewer,400,remote=True)
call("cast/send/"+ready,frame,admin,204)
assert call("cast/receivers",token=admin)[0]["devices"]==[]
assert call("cast/view/"+ready,token=viewer,remote=True)[0]==frame
call("cast/companion",status=403)
call("cast/companion",token=viewer,status=404,remote=True)
def companion(key,join=False,status=200,pointer=False):
    c=http.client.HTTPConnection(local,timeout=5)
    c.request("GET","/api/cast/companion",headers={"Host":"127.0.0.1:47831","X-Hostia-Companion":key,"X-Hostia-Pointer":str(int(pointer)),"X-Hostia-Join":str(int(join))})
    res=c.getresponse()
    data=res.read()
    c.close()
    assert res.status==status,(res.status,status)
    if status==200:return json.loads(data)
companion("a"*64,True,410)
def enabled_frame(state):
    c=http.client.HTTPConnection(local,timeout=5)
    c.request("POST","/api/cast/send/"+ready,frame,{"Host":"127.0.0.1:47831","Origin":"http://127.0.0.1:47831","Authorization":"Bearer "+admin,"Content-Type":"application/x-hostia-controls"})
    res=c.getresponse()
    assert res.status==204 and res.getheader("x-hostia-remote")==state
    c.close()
    assert call("cast/view/"+ready,token=viewer,remote=True,controls=state)[0]==frame
    call("cast/view/"+ready,token=viewer,remote=True,status=204,controls=state)
enabled_frame("waiting")
assert companion("a"*64,True)==[]
enabled_frame("connected")
companion("b"*64,True,403)
call("cast/input/"+ready,{"action":"click"},viewer,403,remote=True)
call("cast/input/"+ready,{"action":"play"},other,403,remote=True)
call("cast/input/"+ready,{"action":"play"},viewer,204,remote=True)
assert companion("a"*64)==["play"]
assert companion("a"*64)==[]
call("cast/send/"+ready,frame,admin,204)
companion("a"*64,status=410)
enabled_frame("waiting")
assert companion("c"*64,True,pointer=True)==[]
enabled_frame("pointer")
call("cast/input/"+ready,{"action":"move","x":1280},viewer,400,remote=True)
call("cast/input/"+ready,{"action":"go","text":"invalid"},viewer,403,remote=True)
call("cast/input/"+ready,{"action":"click"},other,403,remote=True)
for x in [1,2]:call("cast/input/"+ready,{"action":"move","x":x,"y":3},viewer,204,remote=True)
call("cast/input/"+ready,{"action":"click","x":2,"y":3},viewer,204,remote=True)
assert companion("c"*64)==["move:2:3","click:2:3"]
call("cast/send/"+ready,frame,admin,204)
call("cast/view/"+ready,{},viewer,204,remote=True)
def party(t,action,status=200,**kwargs):
    return call("party",dict(action=action,**kwargs),t,status,remote=t!=admin)[0]
def play(t,i):
    return call("cinema",dict(source="files",id=i),t,remote=t!=admin)[0]
party(viewer,"create",400)
key=play(admin,1)
room=party(admin,"create",position=9200)["code"]
play(viewer,2)
party(viewer,"join",400,code=room)
play(viewer,1)
guest=party(viewer,"join",code=room)
assert guest["position"]==9200 and len(guest["people"])==2
party(viewer,"control",403,code=room)
party(admin,"share",code=room)
party(viewer,"control",code=room,position=3600)
assert party(admin,"sync",code=room,revision=1,position=0)["position"]==3600
ticket=party(viewer,"pair",code=room)["ticket"]
phone=party(None,"claim",code=room,phone=ticket)["phone"]
party(None,"claim",403,code=room,phone=ticket)
party(None,"chat",code=room,phone=phone,text="Hello")
assert party(admin,"poll",code=room)["messages"][0]["text"]=="Hello"
party(None,"poll",403,code=room)
party(viewer,"unpair",code=room)
party(None,"poll",403,code=room,phone=phone)
party(admin,"remove",code=room,to=guest["me"])
party(viewer,"join",400,code=room)
call("cinema/stop/"+key,{},admin,204)
party(admin,"poll",410,code=room)
print("Party access, clock, QR, chat, revocation and close passed")
print("Cast owner, receiver isolation, latest frame and stop passed")
call('tv/poll',proof,status=410,remote=True)
proof,digits=tv_request()
cred.pop('code')
approval=dict(id=proof['id'],digits=digits,credentials=cred)
call('tv/approve',approval,status=401,remote=True,cookie=tv_cookie.split(';')[0])
call('tv/cancel',proof,status=204,remote=True)
call('tv/approve',approval,status=410,remote=True)
proof,digits=tv_request(tv_cookie.split(';')[0])
call('tv/approve',dict(id=proof['id'],digits=digits,credentials=cred),status=204,remote=True)
device=next(d for d in call('devices',token=admin)[0] if d['user']=='reader')
call('revoke',dict(id=device['id']),admin,204)
call('tv/poll',proof,status=410,remote=True)
print('TV number, secret, single use, cookie isolation, cancel and revocation passed')
def approval_flow():
    def pending():
        t=call('tv/request',{},remote=True)[0]
        return dict(id=t['id'],secret=t['secret']),dict(id=t['id'],digits=t['digits'],user='reader',action='approve')
    proof,c=pending()
    call('tv/requests',remote=True,status=404)
    call('tv/requests',c,status=403)
    q=call('tv/requests',token=admin)[0]
    assert q['viewers']==['reader'] and q['rows'][0]['digits']==c['digits'] and 'secret' not in q['rows'][0]
    call('tv/requests',dict(c,user='owner'),admin,403)
    call('tv/requests',dict(c,user='writer'),admin,403)
    call('tv/requests',dict(c,digits='wrong'),admin,410)
    call('tv/requests',dict(c,action='deny'),admin)
    call('tv/poll',proof,remote=True,status=410)
    proof,c=pending()
    call('tv/requests',c,admin)
    call('tv/requests',c,admin,410)
    check_activity(call('status',token=admin)[0],0)
    g,cookie=call('tv/poll',proof,remote=True)
    assert cookie is None and g['user']=='reader'
    tv=call('status',token=g['token'],remote=True)[0]
    assert tv['profile']['role']=='viewer' and 'guestActivity' not in tv
    check_activity(call('status',token=admin)[0],1)
    row=next(r for r in call('devices',token=admin)[0] if r['label']=='TV '+c['digits'])
    assert row['trusted']
    for endpoint in ('chat','sites','factor','files/1'):
        call(endpoint,token=g['token'],status=403,remote=True)
    for path in ('library','drive','drive/1/0','transfers/1/0'):
        call(path,token=g['token'],remote=True,status=403)
    for source in ('files','drive'):
        call('cinema',dict(source=source,id=1),g['token'],403,remote=True)
    call('cinema/media',token=g['token'],remote=True)
    assert call('cinema/playlists',token=g['token'],remote=True)[0]==[]
    call('cinema/playlists',dict(action='create',name='TV mix',tracks=[]),g['token'],204,remote=True)
    mix,=call('cinema/playlists',token=g['token'],remote=True)[0]
    assert mix['name']=='TV mix' and call('cinema/playlists',token=admin)[0]==[]
    call('tv/delegate',dict(id=row['id'],allow=True),admin,403)
    call('trust-viewer',dict(id=row['id'],remember=True),admin,204)
    call('status',token=g['token'],remote=True)
    check_activity(call('status',token=admin)[0],1,remembered=1)
    call('revoke',dict(id=row['id']),admin,204)
    assert not call('status',token=g['token'],remote=True)[0]['profile']
    active=call('status',token=admin)[0]
    assert active['sharing'] and not active['paused']
    check_activity(active,0)
    call('cinema/playlists',token=g['token'],remote=True,status=403)
    t=issue('reader')
    auth,cookie=login('reader',t['code'])
    cookie=cookie.split(';')[0]
    proof,c=pending()
    call('tv/phone',c,cookie=cookie,remote=True,status=403)
    call('revoke',dict(id=t['id'],unused_only=True),admin,204)
    call('tv/delegate',dict(id=t['id'],allow=True),admin,204)
    call('tv/phone',c,remote=True,status=403)
    assert call('tv/phone',dict(c,action='review'),cookie=cookie,remote=True)[0]['digits']==c['digits']
    call('tv/phone',dict(c,user='owner'),cookie=cookie,remote=True,status=403)
    call('tv/phone',c,cookie=cookie,remote=True)
    g,_=call('tv/poll',proof,remote=True)
    assert g['user']=='reader'
    call('tv/poll',proof,remote=True,status=410)
    call('tv/delegate',dict(id=t['id'],allow=False),admin,204)
    proof,c=pending()
    call('tv/phone',c,cookie=cookie,remote=True,status=403)
    call('tv/cancel',proof,status=204,remote=True)
    for row in call('devices',token=admin)[0]:
        if row['id']==t['id'] or row['label'].startswith('TV '):call('revoke',dict(id=row['id']),admin,204)
approval_flow()
def instant_flow():
    def create(user='reader',status=200):
        return call('devices',dict(user=user,label='QR',instant=True),admin,status)[0]
    create('writer',400)
    create('owner',400)
    path='invitation/redeem'
    normal=issue('reader')
    call(path,normal,remote=True,status=410)
    call('revoke',dict(id=normal['id']),admin,204)
    t=create()
    assert 0<t['seconds']<=300
    call(path,t,status=404)
    call(path,dict(t,code='0'*64),remote=True,status=410)
    call('invitation',dict(id=t['id']),remote=True,status=410)
    call('revoke',dict(id=t['id']),admin,204)
    call(path,t,remote=True,status=410)
    t=create()
    auth,cookie=call(path,t,remote=True)
    assert 'HttpOnly' in cookie and 'SameSite=Strict' in cookie
    # Remembered viewers include paired browsers as well as TV-only sessions.
    call('trust-viewer',dict(id=t['id'],remember=True),admin,204)
    profile=call('status',token=auth['token'],remote=True)[0]['profile']
    assert profile['user']=='reader' and profile['role']=='viewer'
    check_activity(call('status',token=admin)[0],1,remembered=1)
    call(path,t,remote=True,status=410)
    call('revoke',dict(id=t['id']),admin,204)
    assert not call('status',token=auth['token'],remote=True)[0]['profile']
instant_flow()
print("Instant invitation, scope, one use and revocation passed")
print("Owner and delegated phone approval, denial, replay and revocation passed")
issue('owner',400)
call('devices',status=403)
call('devices',status=404,remote=True)
login('writer',expected=401)
ticket=issue()
login('reader',ticket['code'],expected=401)
login('writer',ticket['code'],password='other-password',expected=401)
first,cookie=login('writer',ticket['code'])
assert all(s in cookie for s in ('Secure','HttpOnly','SameSite=Strict','__Host-'))
cookie=cookie.split(';')[0]
login('writer',ticket['code'],expected=401)
login('reader',cookie=cookie,expected=401)
rows=call('devices',token=admin)[0]
assert rows[0]['paired'] and 'code' not in rows[0] and 'secret' not in rows[0]
second=login('writer',cookie=cookie)[0]
rows=call('devices',token=admin)[0]
assert rows[0]['sessions']==2 and rows[0]['seen']<20
# Refresh both timestamps together. Count sessions, even on one paired device.
for device in (first,second):
    call('status',token=device['token'],remote=True)
check_activity(call('status',token=admin)[0],2)
other,other_cookie=login('writer',issue()['code'])
action=dict(id=ticket['id'])
call('end-sessions',action,status=403)
call('end-sessions',action,remote=True,status=404)
call('end-sessions',action,admin,204)
row=next(r for r in call('devices',token=admin)[0] if r['id']==ticket['id'])
assert row['paired'] and not row['sessions'] and row['seen'] is None
for device in (first,second):
    call('library',token=device['token'],status=403,remote=True)
call('library',token=other['token'],remote=True)
check_activity(call('status',token=admin)[0],1)
first=login('writer',cookie=cookie)[0]
call('revoke',dict(id=ticket['id']),admin,204)
for device in (first,second):
    call('library',token=device['token'],status=403,remote=True)
call('library',token=other['token'],remote=True)
login('writer',cookie=cookie,expected=401)
cancelled=issue()
call('end-sessions',dict(id=cancelled['id']),admin,409)
call('revoke',dict(id=cancelled['id']),admin,204)
login('writer',cancelled['code'],expected=401)
call('invitation',dict(id=cancelled['id']),status=410,remote=True)
issue()
call('accounts',dict(user='writer',role='viewer',enabled=True),admin,204)
assert not call('devices',token=admin)[0]
login('writer',cookie=other_cookie.split(';')[0],expected=401)
call('library',token=other['token'],status=403,remote=True)
reader,remember=login('reader',issue('reader')['code'])
pending=issue('reader')
for action in ['create','recover','retire','reset']:
    call('account-password',dict(action=action),reader['token'],403,remote=True)
call('account-password',dict(action='reset',target='reader',password='dummy-test-pass',next='new-reader-secret'),admin)
call('library',token=reader['token'],status=403,remote=True)
login('reader',cookie=remember.split(';')[0],password='new-reader-secret',expected=401)
login('reader',pending['code'],password='new-reader-secret',expected=401)
assert not call('devices',token=admin)[0]
reader,_=login('reader',issue('reader')['code'],password='new-reader-secret')
call('account-password',dict(action='change',password='new-reader-secret',next='changed-viewer-pass'),reader['token'],remote=True)
call('library',token=reader['token'],status=403,remote=True)
login('reader',issue('reader')['code'],password='changed-viewer-pass')
print('Password reset, remote password change, invitation and pairing revocation passed')
call('network',dict(ip=None),admin,204)
call('devices',token=admin,status=409)
call('discovery',dict(name='Studio'),admin,409)
off=call('status',token=admin)[0]
assert not off['sharing'] and off['paused'] is False and off['sharingId'] is None
check_activity(off,0)
for value in (True,False):
    call('network/pause',dict(paused=value,fingerprint=pin),admin,409)
print('Single use, cancellation, password, cookie scope, role change, revoke and sharing shutdown passed')
