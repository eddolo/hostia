"""Local integration client. Invoked by cargo test against a loopback-only TLS fixture."""
import http.client, ssl, json, sys, hashlib
from urllib.parse import urlsplit
url,expected=sys.argv[1:]
def call(path,code,body=None,token=None):
    c=http.client.HTTPSConnection(urlsplit(url).netloc,context=ssl._create_unverified_context(),timeout=10)
    c.connect()
    actual=hashlib.sha256(c.sock.getpeercert(True)).hexdigest().upper()
    assert actual==expected.replace(':','')
    headers={'Origin':url,'Content-Type':'application/json'}
    if token: headers['Authorization']='Bearer '+token
    if body is not None and not isinstance(body,bytes):body=json.dumps(body)
    c.request('POST' if body is not None else 'GET','/api/'+path,body,headers)
    res=c.getresponse()
    data=res.read()
    c.close()
    assert res.status==code,(path,res.status,data[:150])
    return data
def sign(name,status=200):
    return call('login',status,dict(user=name,password='dummy-test-pass'))
sign('owner',401)
call('setup',404,{})
reader=json.loads(sign('reader'))['token']
writer=json.loads(sign('writer'))['token']
call('sites',403)
call('sites/upload?title=test',403,b'hello',writer)
call('sites/edit',404,{},writer)
assert json.loads(call('sites',200,token=reader))==[]
call('library',403)
call('files?name=test.txt',403,b'hello',reader)
call('files?name=test.txt',201,b'hello',writer)
info=json.loads(call('library',200,token=reader))
assert not info['users'] and not info['adapters'] and info['network'] is None
assert call('files/1',200,token=reader)==b'hello'
call('quota',404,dict(quota=500),writer)
call('files?name=big',409,b'a'*1048576,writer)
call('remove/1',404,{},writer)
call('accounts',404,{},writer)
message=dict(room=1,body="Hello over TLS",nonce="a"*32,sender="owner")
call("rooms",404,dict(name="No"),writer)
call("chat?room=1",403)
call("chat",403,message,reader)
call("chat",200,message,writer)
row=json.loads(call("chat?room=1",200,token=reader))
assert not row["contacts"] and row["messages"][0]["sender"]=="writer"
call("chat?peer=owner",403,token=reader)
call("chat",200,dict(peer="owner",body="Direct",nonce="b"*32),writer)
assert len(json.loads(call("chat?room=1",200,token=reader))["messages"])==1
call('logout',204,{},reader)
call('library',403,token=reader)
