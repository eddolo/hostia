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
        return b if path.startswith('cinema/cover/') or path=='cinema/preview' or path.startswith(('drive/','sync/','transfers/')) else json.loads(b)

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
        def change(action,token=None,expected=200,**kw):
            return api('drive',token or alex,dict(action=action,folder=f,**kw),expected)
        assert not api('drive',owner)['folders']
        # Cinema uses a per-session playback URL, with authorization on each read.
        def media(key, expected, span='bytes=0-1',dest='video'):
            c=http.client.HTTPConnection('127.0.0.1',47831,timeout=10)
            c.request('GET','/api/cinema/'+key,headers={'Range':span,'Sec-Fetch-Dest':dest})
            r=c.getresponse()
            data=r.read()
            assert r.status==expected, r.status
            c.close()
            return data
        song=change('upload',name='Track.WAV',size=4)['id']
        api(f'drive/{song}/0',alex,b'RIFF',204)
        track=dict(source='drive',id=song)
        api('cinema',jo,track,404)
        audio=api('cinema',alex,track)
        assert media(audio,206,dest='audio')==b'RI'
        media(audio,403,dest='document')
        media(audio,403)
        video=change('upload',name='Preview.webm',size=1048579)['id']
        info=dict(source='drive',id=video)
        api('cinema',alex,info,404)
        change('send',expected=404,id=video,user='jo',seconds=900)
        for n,part in enumerate([b'x'*1048576,b'end']):
            api(f'drive/{video}/{n}',alex,part,204)
        for target,seconds in [('jo',0),('jo',999999),('alex',900),('missing',900)]:
            change('send',expected=400,id=video,user=target,seconds=seconds)
        sent=change('send',id=video,user='jo',seconds=900)['id']
        change('send',expected=409,id=video,user='jo',seconds=3600)
        incoming=api('drive',jo)
        assert incoming['folders']==[] and len(incoming['transfers'])==1
        assert incoming['transfers']==api('drive',alex)['transfers']
        assert not api('drive',owner)['transfers']
        assert api('library',jo)['incoming']==1
        assert api('library',owner)['incoming']==api('library',alex)['incoming']==0
        assert incoming['transfers'][0]['name']=='Preview.webm'
        api(f'drive/{video}/0',jo,expected=404)
        api('cinema',jo,info,404)
        api(f'transfers/{sent}/0',owner,expected=404)
        change('cancel-transfer',token=owner,expected=404,id=sent)
        assert api(f'transfers/{sent}/0',jo)==b'x'*1048576
        change('cancel-transfer',id=sent)
        assert api('library',jo)['incoming']==0
        api(f'transfers/{sent}/1',jo,expected=404)
        again=change('send',id=video,user='jo',seconds=3600)['id']
        assert sent!=again and api(f'transfers/{again}/1',jo)==b'end'
        change('cancel-transfer',token=jo,id=again)
        assert not api('drive',alex)['transfers']
        change('send',id=song,user='jo',seconds=604800)
        preview=api('cinema',alex,info)
        assert media(audio,206,dest='audio')==b'RI'
        media(preview,403,dest='audio')
        api('cinema/stop/'+audio,alex,{},204)
        media(audio,404,dest='audio')
        assert media(preview,206)==b'xx'
        change('trash',id=song)
        assert not api('drive',jo)['transfers']
        change('purge',id=song)
        api('cinema',owner,info,404)
        api('cinema/preview',owner,info,404)
        assert api(f'sync/{video}/1',alex)==b'end'
        api(f'sync/{video}/1',jo,expected=404)
        change('sync-upload',name='PREVIEW.webm',size=1,expected=409)
        change('read',user='jo')
        change('sync-upload',name='demo.txt',size=1,expected=403)
        api(f'sync/{video}/1',alex,expected=403)
        api(f'sync/{video}/1',jo,expected=403)
        cover=f'cinema/cover/drive/{video}'
        sample=bytes([255,216,255,1,255,217])
        api(cover,jo,sample,403)
        api(cover,alex,sample,204)
        api(cover,alex,b'invalid',400)
        assert api(cover,jo)==sample
        assert api('drive',alex)['used']==1048579+len(sample)
        key=api('cinema',jo,info)
        assert api('cinema/preview',jo,info)==b'x'*524288
        assert media(key,206,'bytes=1048575-1048577')==b'xen'
        assert media(key,206,'bytes=-3')==b'end'
        auto='cinema/autoplay'
        assert api(auto,jo) is False
        api(auto,jo,b'true',204)
        assert api(auto,jo) and not api(auto,alex)
        desc=f'cinema/description/drive/{video}'
        api(desc,jo,dict(description='No'),403)
        api(desc,owner,dict(description='No'),404)
        api(desc,alex,dict(description='a'*501),400)
        api(desc,alex,dict(description='The island'),204)
        assert api('drive',jo)['folders'][0]['files'][0]['description']=='The island'
        api(desc,alex,dict(description=''),204)
        assert api('drive',jo)['folders'][0]['files'][0]['description'] is None
        saved='cinema/watchlist'
        api(saved,owner,dict(info,saved=True),404)
        api(saved,jo,dict(info,saved=True),204)
        api(saved,jo,dict(info,saved=True),204)
        assert api(saved,owner)==api(saved,alex)==[]
        assert api(saved,jo)==[f'drive{video}']
        api(saved,jo,dict(info,saved=False),204)
        assert api(saved,jo)==[]
        api(saved,jo,dict(info,saved=True),204)
        progress='cinema/progress'
        mark=dict(key=key,seconds=12.25,length=60)
        api(progress,alex,mark,403)
        api(progress,jo,dict(mark,seconds=61),400)
        api(progress,jo,mark,204)
        second=api('login',body=dict(user='jo',password=password))['token']
        assert api(progress,second)==[dict(key=f'drive{video}',seconds=12.25,length=60)]
        assert api(progress,alex)==api(progress,owner)==[]
        api('cinema/clear',owner,{},204)
        assert api(saved,second)==[f'drive{video}']
        assert len(api(progress,second))==1
        api('cinema/clear',second,{},204)
        assert api(progress,jo)==[]
        api(progress,jo,mark,204)
        api(progress,jo,dict(mark,seconds=60),204)
        assert api(progress,second)==[]
        api(progress,jo,mark,204)
        media(key,416,'bytes=1048579-')
        change('revoke',user='jo')
        assert api(progress,jo)==[]
        assert api(saved,second)==[]
        api(progress,jo,mark,404)
        print('Account isolation, second device, completion, clear and revoked progress passed')
        media(key,404)
        api(cover,jo,expected=404)
        key=api('cinema',alex,info)
        change('trash',id=video)
        media(key,404)
        change('restore',id=video)
        key=api('cinema',alex,info)
        api('cinema/stop/'+key,alex,{},204)
        media(key,404)
        api(cover,jo,expected=404)
        key=api('cinema',alex,info)
        api('logout',alex,{},204)
        media(key,404)
        alex=api('login',body=dict(user='alex',password=password))['token']
        change('trash',token=alex,id=video)
        change('purge',token=alex,id=video)
        print('Cinema ranges, privacy, incomplete upload, revoke, trash, stop and logout passed')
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
