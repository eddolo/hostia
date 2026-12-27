"""Only connects to the in-memory test fixture, using its pinned certificate."""
import socket, hashlib, http.client, json, ssl, sys
from urllib.parse import urlsplit
url, pin, local = sys.argv[1:]
assert urlsplit(url).hostname == '127.0.0.1' and local.startswith('127.0.0.1:')
def call(path,data=None,token=None,status=200,remote=False,cookie=None,source=None):
    if remote:
        c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=10,source_address=(source,0) if source else None)
        c.connect()
        assert hashlib.sha256(c.sock.getpeercert(True)).hexdigest().upper()==pin.replace(':','')
        headers={'Origin':url}
    else:
        c=http.client.HTTPConnection(local,timeout=10)
        headers={'Host':'127.0.0.1:47831','Origin':'http://127.0.0.1:47831'}
    headers['Content-Type']='application/json'
    if token: headers['Authorization']='Bearer '+token
    if source:headers["x-hostia-source"]="127.0.0.1"
    if cookie:headers['Cookie']=cookie
    c.request('GET' if data is None else 'POST','/api/'+path,None if data is None else json.dumps(data),headers)
    r=c.getresponse()
    b=r.read()
    assert r.status==status,(path,r.status,b[:120])
    c.close()
    return (json.loads(b) if b and status==200 else None,r.getheader('Set-Cookie'))
def login(user,code=None,cookie=None,expected=200,password='dummy-test-pass'):
    return call('login',dict(user=user,password=password,code=code),remote=True,cookie=cookie,status=expected)
admin=call('login',dict(user='owner',password='dummy-test-pass'))[0]['token']
import os
call("tv/start",{},remote=True,status=403)
ticket=call("tv/request",{},remote=True)[0]
call("tv/requests",dict(id=ticket["id"],digits=ticket["digits"],user="reader",action="approve"),admin)
grant,_=call("tv/poll",ticket,remote=True)
assert call("status",token=grant["token"],remote=True)[0]["profile"]["role"]=="viewer"
row=next(d for d in call("devices",token=admin)[0] if d["label"]=="TV "+ticket["digits"])
assert not row["trusted"] and row["ip"]=="127.0.0.1"
call("revoke",dict(id=row["id"]),admin,204)
call("internet",status=403)
call("internet",remote=True,status=404)
rule=dict(router="192.168.1.1",fingerprint=pin,confirm=True)
call("internet/forward",rule,remote=True,status=404)
call("internet/forward",rule,status=403)
call("internet/forward",dict(rule,confirm=False),admin,403)
call("internet/forward",dict(rule,fingerprint="stale"),admin,409)
call("internet/forward",dict(rule,renew="HOSTIA_TEST_PERSISTENT" in os.environ),admin,400)
call("network",{},remote=True,status=404)
call("setup",{},remote=True,status=404)
call("discovery",token=admin,status=403)
call("discovery",dict(name="No"),admin,403)
info=call("library",token=admin)[0]['network']
assert info['pairing'] and info['guest']=='127.0.0.1' and info['persistent']==('HOSTIA_TEST_PERSISTENT' in os.environ)
assert (info['remaining'] is None if info['persistent'] else 0<info['remaining']<=3600)
assert call("status",remote=True)[0]["pairing"]
login('owner',expected=401)
login('writer',expected=401)
if os.name!='nt':
    # Use a second loopback source address, without touching a real adapter.
    c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),source_address=('127.0.0.2',0),timeout=5)
    try:c.connect()
    except (ConnectionResetError,ssl.SSLEOFError,ConnectionAbortedError):pass
    else:raise AssertionError('other source negotiated TLS')
    finally:c.close()
for wrong in [{'Host':'invalid.test'},{'Origin':'https://invalid.test'}]:
    c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=5)
    c.request('GET','/api/status',headers=wrong)
    assert c.getresponse().status==403
    c.close()
ticket=call('devices',dict(user='writer',label='Direct test'),admin)[0]
lookup=dict(id=ticket['id'])
call('invitation',lookup,status=404)
call('invitation',dict(id='unknown'),remote=True,status=410)
for _ in range(2):
    result=call('invitation',lookup,remote=True)[0]
    assert set(result)=={'user','seconds'} and result['user']=='writer' and 0<result['seconds']<=300
creds=dict(user='writer',password='dummy-test-pass',code=ticket['code'],invitation=ticket['id'])
call('login',dict(creds,invitation='bad'),remote=True,status=410)
resp,cookie=call('login',creds,remote=True)
call('invitation',lookup,remote=True,status=410)
call('login',creds,remote=True,status=410)
assert 'Secure' in cookie
assert call('library',token=resp['token'],remote=True)[0]['network'] is None
call('internet',token=resp['token'],status=403)
path='internet/guests'
rule2=dict(ip="127.0.0.2",action="add",viewer=True,fingerprint=pin)
call(path,rule2,remote=True,status=404)
call(path,rule2,status=403)
call(path,dict(rule2,fingerprint='old'),admin,409)
call(path,dict(rule2,ip="10.1.1.1"),admin,400)
call(path,rule2,admin,204)
call(path,rule2,admin,409)
def pause_direct():
    # Both timed and persistent fixtures run this with two allowed source IPs.
    endpoint='network/pause'
    pause=dict(paused=True,fingerprint=pin)
    client=resp['token']
    guest=call('status',token=client,remote=True)[0]
    assert guest['profile']['user']=='writer' and guest['sharingId'] is None
    call(endpoint,pause,client,404,remote=True)
    pending=call('tv/request',{},remote=True)[0]
    assert [r['id'] for r in call('tv/requests',token=admin)[0]['rows']]==[pending['id']]
    before=call('library',token=admin)[0]['network']
    closed=(ConnectionResetError,ConnectionAbortedError,ssl.SSLEOFError,BrokenPipeError)
    # Leave TLS idle before the first HTTP request, unlike the keep-alive in pairing.py.
    idle=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=5)
    try:
        idle.connect()
        assert hashlib.sha256(idle.sock.getpeercert(True)).digest().hex(':').upper()==pin
        call(endpoint,pause,admin,204)
        try:assert idle.sock.recv(1)==b''
        except closed:pass
    finally:idle.close()
    paused=call('status',token=admin)[0]
    assert paused['sharing'] and paused['paused'] is True and paused['sharingId']==pin
    for source in ([None] if os.name=='nt' else [None,(rule2['ip'],0)]):
        blocked=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),
                                          source_address=source,timeout=5)
        try:blocked.connect()
        except closed:pass
        else:raise AssertionError('paused direct sharing negotiated TLS')
        finally:blocked.close()
    call(endpoint,dict(pause,paused=False),admin,204)
    active=call('status',token=admin)[0]
    assert active['sharing'] and active['paused'] is False and active['sharingId']==pin
    after=call('library',token=admin)[0]['network']
    assert after['guests']==before['guests'] and after['persistent']==before['persistent']
    if before['persistent']:assert after['remaining'] is None
    else:assert 0<after['remaining']<=before['remaining']
    assert not call('tv/requests',token=admin)[0]['rows']
    call('tv/poll',pending,remote=True,status=410)
    call('library',token=client,remote=True)
    print('Direct pause cleared TV requests and retained permissions, expiry and signed-in client')
pause_direct()
call("internet/forward",dict(rule,renew=info['persistent']),admin,409)
call('devices',dict(user='writer',label='Missing IP'),admin,409)
second=call('devices',dict(user='writer',label='Guest 2',ip=rule2['ip']),admin)[0]
call('invitation',dict(id=second['id']),remote=True,status=410)
login('writer',second['code'],expected=401)
if os.name!='nt':
    other=dict(remote=True,source=rule2['ip'])
    call('library',token=resp['token'],status=403,**other)
    call('login',dict(user='writer',password='dummy-test-pass'),cookie=cookie,status=401,**other)
    second_token=call('login',dict(user='writer',password='dummy-test-pass',code=second['code']),**other)[0]['token']
    assert call('status',token=second_token,**other)[0]['profile']['role']=='viewer'
    call('chat',dict(room=1,body='test',nonce='b'*32),second_token,403,**other)
    call('library',token=second_token,status=403,remote=True)
call(path,dict(rule2,action='permission',viewer=False),admin,204)
if os.name!='nt':call('library',token=second_token,status=403,**other)
assert all(r['ip']=='127.0.0.1' for r in call('devices',token=admin)[0])
if os.name!='nt':
    third=call('devices',dict(user='writer',label='Re-pair 2',ip=rule2['ip']),admin)[0]
    token3=call('login',dict(user='writer',password='dummy-test-pass',code=third['code']),**other)[0]['token']
    assert call('status',token=token3,**other)[0]['profile']['role']=='member'
call(path,dict(rule2,action='remove'),admin,204)
if os.name!='nt':
    try:call('status',**other)
    except (ConnectionResetError,ssl.SSLEOFError,ConnectionAbortedError):pass
    else:raise AssertionError('removed IP negotiated TLS')
    call(path,rule2,admin,204)
    call('library',token=token3,status=403,**other)
    call(path,dict(rule2,action='remove'),admin,204)
    print('Two source IPs, viewer cap, cookie isolation, re-pair and revocation passed')
call('library',token=resp['token'],remote=True)
call(path,dict(rule2,action='remove',ip='127.0.0.1'),admin,409)
call('security',remote=True,status=404)
call('security',dict(locked=True),remote=True,status=404)
report=call('security',token=admin)[0]
assert report['mode']=='Direct' and report['addresses']==1 and report['remote_sessions']==1 and report['failed_remote_logins']>=1
call('security',dict(locked=True),admin,204)
assert call('security',token=admin)[0]['locked']
assert call('security',token=admin)[0]['remote_sessions']==0
assert not call('library',token=admin)[0]['network']
call('security',dict(locked=False,password='dummy-test-pass'),admin,204)
assert call('security',token=admin)[0]['mode']=='Off'
call('security',dict(locked=True),admin,204)
assert not call('status',token=admin)[0]['sharing']
print('Direct guest, pairing, certificate, host, origin and stop passed')
