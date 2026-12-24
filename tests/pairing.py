"""Only connects to the in-memory test fixture, using its pinned certificate."""
import socket, hashlib, http.client, json, ssl, sys
from urllib.parse import urlsplit
url, pin, local = sys.argv[1:]
assert urlsplit(url).hostname == '127.0.0.1' and local.startswith('127.0.0.1:')
def call(path,data=None,token=None,status=200,remote=False,cookie=None):
    if remote:
        c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=10)
        c.connect()
        assert hashlib.sha256(c.sock.getpeercert(True)).hexdigest().upper()==pin.replace(':','')
        headers={'Origin':url}
    else:
        c=http.client.HTTPConnection(local,timeout=10)
        headers={'Host':'127.0.0.1:47831','Origin':'http://127.0.0.1:47831'}
    headers['Content-Type']='application/json'
    if token: headers['Authorization']='Bearer '+token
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
issue('reader')
call('network',dict(ip=None),admin,204)
call('devices',token=admin,status=409)
call('discovery',dict(name='Studio'),admin,409)
assert not call('status',token=admin)[0]['sharing']
print('Single use, cancellation, password, cookie scope, role change, revoke and sharing shutdown passed')
