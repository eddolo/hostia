"""Exercise the linked Cinema folder with disposable data only."""
import time
import tempfile
import subprocess
import os
import json
import http.client
from pathlib import Path
from contextlib import contextmanager

def api(path, token='', body=None, status=200, *, method=None):
    c = http.client.HTTPConnection('127.0.0.1', 47831, timeout=12)
    c.request(method or ('POST' if body is not None else 'GET'), '/api/'+path,
              json.dumps(body) if body is not None else None,
              {'Origin':'http://127.0.0.1:47831','Authorization':'Bearer '+token,
               'Content-Type':'application/json','Range':'bytes=0-1'})
    r = c.getresponse()
    b = r.read()
    c.close()
    assert r.status == status, (path,r.status,b[:80])
    if b and status in (200,206):
        return b if status==206 or 'subtitle/' in path else json.loads(b)

@contextmanager
def server(guest=''):
    env = {**os.environ,'LOCALAPPDATA':tmp,'XDG_DATA_HOME':tmp,
           'HOSTIA_MEDIA_DIR':str(folder),'HOSTIA_MEDIA_GUEST':guest}
    env.pop('HOSTIA_DATA_DIR',None)
    mode = 'release' if env.get('HOSTIA_TEST_RELEASE') else 'debug'
    exe = Path('target',mode,'hostia-hub'+('.exe' if os.name=='nt' else ''))
    p = subprocess.Popen([exe],env=env,stdout=subprocess.PIPE,
                         creationflags=getattr(subprocess,'CREATE_NO_WINDOW',0))
    try:
        assert b'Hostia running' in p.stdout.readline()
        yield
    finally:
        p.terminate()
        p.wait()

def catalog(token,refresh=False):
    if refresh:
        # Match Cinema's bodyless Scan now request. This route never reads JSON.
        api('cinema/media',token,status=202,method='POST')
    for _ in range(100):
        d = api('cinema/media',token)
        if not d['scanning']:
            return d
        time.sleep(.05)
    raise AssertionError('scan timeout')

with tempfile.TemporaryDirectory() as tmp:
    # macOS TMPDIR starts at /var, a symlink. Use a real directory for the allowed case.
    tmp = str(Path(tmp).resolve())
    folder = Path(tmp,'library')
    sub = folder/'season'
    sub.mkdir(parents=True)
    video = sub/'Trip.webm'
    with video.open('wb') as f:
        f.write(b'ab')
        f.truncate(64*1024*1024)
    for name in ['Trip.en.srt','private.srt','.hidden.mp4','other.txt']:
        (sub/name).write_bytes(b'caption')
    os.link(sub/'other.txt',sub/'linked.mp4')
    if os.name!='nt':
        (sub/'shortcut.mp4').symlink_to(video)
    password = 'temporary example only'
    def login(user):
        return api('login',body=dict(user=user,password=password))['token']
    with server():
        owner = api('setup',body=dict(user='owner',password=password,name='Cinema'))['token']
        for u in ('alex','jo'):
            api('accounts',owner,dict(user=u,role='viewer',enabled=True,password=password),204)
        d = catalog(owner)
        assert d['online'] and d['settings']['path']==str(folder) and tmp not in str(d['items']), d
        items = {e['name']:e['id'] for e in d['items']}
        assert sorted(items)==['Trip.en.srt','Trip.webm'],d
        movie = dict(source='disk',id=items['Trip.webm'])
        assert not catalog(login('alex'))['configured']
    with server('alex'):
        owner,alex,jo = map(login,('owner','alex','jo'))
        assert not catalog(jo)['configured']
        assert len(catalog(alex)['items'])==2
        api('cinema/media',alex,status=403,method='POST')
        assert not api('cinema/media?refresh=true',jo)['configured']
        added=sub/'New arrival.mp4'
        added.write_bytes(b'new film')
        d=api('cinema/media?refresh=true',alex)
        assert d['settings'] is None and any(e['name']==added.name for e in d['items'])
        added.unlink()
        for _ in range(100):
            if not any(e['name']==added.name for e in catalog(alex)['items']):break
            time.sleep(.2)
        else:raise AssertionError('deleted video still listed after automatic scan')
        api('cinema',jo,movie,404)
        suburl = 'cinema/subtitle/'+str(items['Trip.en.srt'])
        api(suburl,jo,status=404)
        assert api(suburl,alex)==b'caption'
        api('cinema/compatibility',alex,dict(enabled=True),403)
        api('cinema/compatible',alex,movie,409)
        api('cinema/compatibility',owner,dict(enabled=True),204)
        api('cinema/compatible',jo,movie,404)
        assert catalog(owner)['settings']['compatible']
        cache=Path(tmp,'Hostia' if os.name=='nt' else 'hostia','cinema-cache')
        prepared=cache/(str(movie['id'])+'.mp4')
        prepared.write_bytes(b'cached')
        ready=api('cinema/compatible',alex,movie)
        assert ready['size']==6 and api('cinema/'+ready['key'],status=206)==b'ca'
        api('cinema/compatibility',owner,dict(enabled=False),204)
        assert not prepared.exists()
        api('cinema/'+ready['key'],status=409)
        key = api('cinema',alex,movie)
        api('resources',alex,status=403)
        baseline=api('resources',owner)
        assert baseline['free_bytes']>0 and baseline['memory_bytes']>0
        assert baseline['cpu_us']>=0 and baseline['video']==baseline['music']==0
        assert set(baseline)=={'video','music','uptime_ms','free_bytes','memory_bytes','peak_memory','cpu_us','video_bytes','music_bytes'}
        assert api('cinema/'+key,status=206)==b'ab'
        assert api('resources',owner)['video_bytes']==baseline['video_bytes']+2
        # A slow client holds a real response open. Dropping it must release the guard.
        slow=http.client.HTTPConnection('127.0.0.1',47831,timeout=12)
        slow.request('GET','/api/cinema/'+key,headers={'Origin':'http://127.0.0.1:47831'})
        response=slow.getresponse()
        try:
            assert response.status==200 and response.read(2)==b'ab'
            live=api('resources',owner)
            assert live['video']==1 and live['music']==0
        finally:
            response.close()
            slow.close()
        for _ in range(100):
            if not api('resources',owner)['video']:break
            time.sleep(.05)
        else:raise AssertionError('abandoned stream still counted')
        if os.environ.get('HOSTIA_TEST_CONCURRENT')=='1':
            from concurrent.futures import ThreadPoolExecutor
            from threading import Barrier
            # A fresh loopback connection for each request. Never retry a failed write.
            start=Barrier(6,timeout=15)
            def exercise(worker):
                start.wait()
                for _ in range(40):
                    if worker==0:
                        assert catalog(owner,True)['online']
                    elif worker==1:
                        assert api('status',alex)['profile']['user']=='alex'
                    elif worker==2:
                        assert not api('cinema/media',jo)['configured']
                    elif worker==3:
                        assert api('cinema/media',alex)['settings'] is None
                    else:
                        assert api('cinema/'+key,status=206)==b'ab'
            with ThreadPoolExecutor(max_workers=6) as pool:
                list(pool.map(exercise,range(6)))
            print('40 concurrent rounds of rescans, status, private catalog and playback passed')
        assert api('drive',owner)['used']==0
        label = 'disk'+str(movie['id'])
        note = 'cinema/description/disk/'+str(movie['id'])
        api(note,alex,dict(description='denied'),403)
        api(note,owner,dict(description='Travel'),204)
        assert any(i['description']=='Travel' for i in catalog(alex)['items'])
        api('cinema/watchlist',alex,dict(movie,saved=True),204)
        api('cinema/progress',alex,dict(key=key,seconds=12,length=60),204)
        assert api('cinema/watchlist',alex)==[label]
        assert api('cinema/progress',alex)==[dict(key=label,seconds=12,length=60)]
        assert not api('cinema/progress',owner)
        folder.rename(Path(tmp,'detached'))
        api('cinema',alex,movie,404)
        assert not catalog(owner,True)['online']
        Path(tmp,'detached').rename(folder)
        assert catalog(owner,True)['online']
        api('cinema',alex,movie)
        assert api('cinema/watchlist',alex)==[label]
        assert api('cinema/progress',alex)[0]['seconds']==12
        video.write_bytes(b'new')
        api('cinema',alex,movie,404)
        assert movie['id'] not in [e['id'] for e in catalog(owner,True)['items']]
        assert not api('cinema/watchlist',alex)
        assert not api('cinema/progress',alex)
        assert video.read_bytes()==b'new'
        assert catalog(alex)['settings'] is None and tmp not in str(catalog(alex))
        matches=['Coast (ENG Subs)-en.srt','Coast (1996).en-US.forced.vtt','Coast (1996).it.sdh.srt']
        unrelated=['Coast (1997).en.srt','Coastline.en.srt','Coast notes.srt','Coast (1996).en-.srt']
        for name in matches+unrelated+['Coast (1996).mp4']:
            (sub/name).write_bytes(b'abc')
        (folder/'Coast (1996).en.srt').write_bytes(b'private')
        data=catalog(owner,True)['items']
        film=next(f for f in data if f['name']=='Coast (1996).mp4')
        path='cinema/captions/'+str(film['id'])
        assert sorted(f['name'] for f in data if f.get('video_id')==film['id'])==sorted(matches)
        assert not any(f['name'] in unrelated+['Coast (1996).en.srt'] for f in data)
        api(path,jo,status=404)
        assert [f['name'] for f in api(path,alex)]==sorted(matches)
        (sub/'Coast (2001).mp4').write_bytes(b'abc')
        catalog(owner,True)
        assert [f['name'] for f in api(path,alex)]==sorted(matches[1:])
        album=folder/'Music'/'Album'
        album.mkdir(parents=True)
        (album/'song.mp3').write_bytes(b'abc')
        # ID3v2.3 frames with empty MPEG payloads. No external track or encoder.
        def tag(key,text):
            value=bytes([0])+text.encode('ascii')
            return key+len(value).to_bytes(4,'big')+bytes(2)+value
        tags=tag(b'TPE1','Player')+tag(b'TPE2','Artist')+tag(b'TALB','Voyage')+tag(b'TCON','Jazz')
        assert len(tags)<128
        tagged=b'ID3'+bytes([3,0,0,0,0,0,len(tags)])+tags+(bytes.fromhex('fffb9064')+bytes(413))*4
        (album/'tagged.mp3').write_bytes(tagged)
        (album/'ignored.mp4').write_bytes(b'ab')
        (folder/'unshared.mp3').write_bytes(b'ab')
        Path(tmp,'outside.mp4').write_bytes(b'ab')
        catalog(owner,True)
        tracks=catalog(alex)['items']
        track=next(f for f in tracks if f['name']=='song.mp3')
        assert 'tags' not in track
        assert next(f for f in tracks if f['name']=='tagged.mp3')['tags']==dict(artist='Artist',album='Voyage',genre='Jazz')
        assert (album/'tagged.mp3').read_bytes()==tagged
        assert track['folder']=='Music/Album' and not any(f['name'] in ['ignored.mp4','unshared.mp3','outside.mp4'] for f in tracks)
        song=api('cinema',alex,dict(source='disk',id=track['id']))
        lists='cinema/playlists'
        ids=[track['id'],next(f['id'] for f in tracks if f['name']=='tagged.mp3')]
        create=dict(action='create',name='  Road trip ',tracks=ids)
        for change in [dict(name=' '),dict(name='a'*65),dict(tracks=ids*2),dict(tracks=[movie['id']]),dict(tracks=[-1])]:
            api(lists,alex,dict(create,**change),400)
        api(lists,alex,create,204)
        saved,=api(lists,alex)
        assert saved['tracks']==ids and saved['name']=='Road trip' and saved['missing']==0
        assert api(lists,owner)==[]
        update=dict(saved,action='update',tracks=ids[::-1],name='Drive')
        api(lists,owner,update,409)
        api(lists,alex,update,204)
        api(lists,alex,update,409)
        changed,=api(lists,alex)
        assert changed['tracks']==ids[::-1] and changed['revision']==2
        api(lists,owner,dict(changed,action='delete'),409)
        api(lists,owner,create,204)
        before=api('resources',owner)
        assert api('cinema/'+song,status=206)==b'ab'
        after=api('resources',owner)
        assert after['music_bytes']==before['music_bytes']+2 and after['video_bytes']==before['video_bytes']
        endpoint = 'cinema/folder'
        api(endpoint,alex,dict(action='disconnect',revision=0),403)
        api(endpoint,owner,dict(action='share',guest='unknown',revision=0),400)
        api(endpoint,owner,dict(action='share',guest='jo',revision=0),204)
        api(endpoint,owner,dict(action='disconnect',revision=0),409)
        assert not catalog(alex)['configured']
        assert catalog(jo)['configured']
        hidden,=api(lists,alex)
        assert hidden['tracks']==[] and hidden['missing']==2
        api(lists,alex,dict(hidden,action='update'),409)
        api(lists,alex,create,400)
        assert not api(lists,jo)
    with server('alex'):
        owner = login('owner')
        assert catalog(owner)['guest']=='jo'
        persisted,=api(lists,owner)
        assert persisted['tracks']==ids
        api(lists,owner,dict(persisted,action='delete'),204)
        assert not api(lists,owner)
        api(endpoint,owner,dict(action='share',revision=0),204)
        assert not catalog(login('jo'))['configured']
        api(endpoint,owner,dict(action='disconnect',revision=1),204)
        assert not catalog(owner)['configured']
    with server():
        owner = login('owner')
        assert not catalog(owner)['configured']
        api(endpoint,owner,dict(action='link',path=tmp,revision=0),400)
        api(endpoint,owner,dict(action='link',path=str(folder),revision=0),400 if os.name=='nt' else 204)
        if os.name!='nt':
            assert catalog(owner)['online'] and catalog(owner)['guest'] is None
        assert video.read_bytes()==b'new'
    print('Linked folder and settings checks passed')
