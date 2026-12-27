"""Android emulator smoke test. Use a blank disposable emulator with the TV APK installed.
Pass a Rust test executable built by cargo test --no-run, its local port and the emulator serial.
Requires adb and FFmpeg on PATH. Uses only synthetic test media and an in-memory account database.
"""
import hashlib, http.client, json, os, re, subprocess as sp, sys, tempfile, time
from pathlib import Path
from xml.etree import ElementTree as ET

exe,port,serial=sys.argv[1:]
assert re.fullmatch('emulator-[0-9]+',serial)
port=int(port)
flags=getattr(sp,'CREATE_NO_WINDOW',0)
def adb(*args):
    return sp.check_output(['adb','-s',serial,*args],timeout=20,creationflags=flags).decode().strip()
def ui():
    # Android 9 may return a null root while an activity or input method
    # is changing. Only inspect a fresh dump, never a stale XML file.
    for attempt in range(9):
        result=adb('shell','uiautomator','dump','/sdcard/hostia-test.xml')
        if 'dumped to' in result:
            try:
                root=ET.fromstring(adb('shell','cat','/sdcard/hostia-test.xml'))
                if root.find('.//node') is not None:
                    return root
            except ET.ParseError:
                pass
        time.sleep(min(1,.25*(attempt+1)))
    raise AssertionError('No current UI tree after nine fresh dumps')
def expect(label):
    for _ in range(5):
        tree=ui()
        for node in tree.iter('node'):
            if label in [node.get('text'),node.get('content-desc')]:
                return tree,node
        time.sleep(.3)
    raise AssertionError('Expected '+label)
def tap(label):
    _,node=expect(label)
    x,y,r,b=map(int,re.findall(r'\d+',node.get('bounds')))
    adb('shell','input','tap',str((x+r)//2),str((y+b)//2))
    time.sleep(.45)
def key(code):
    adb('shell','input','keyevent',str(code))
    time.sleep(.4)
def api(path,data=None,token=''):
    c=http.client.HTTPConnection('127.0.0.1',port,timeout=10)
    try:
        c.request('GET' if data is None else 'POST','/api/'+path,json.dumps(data) if data is not None else None,
                  {'Origin':f'http://127.0.0.1:{port}','Content-Type':'application/json','Authorization':'Bearer '+token})
        r=c.getresponse()
        assert r.status in (200,204), (path,r.status)
        return json.loads(r.read() or b'null')
    finally:
        c.close()

def check_recovery(owner):
    # Only disconnect the disposable emulator's forwarding rule. Never touch
    # the PC's adapters or any other device's network settings.
    def same_viewer():
        device,=[row for row in api('devices',token=owner) if row['user']=='reader' and row['sessions']==1]
        assert not api('tv/requests',token=owner)['rows']
        return device['id']
    before=same_viewer()
    tap('More')
    tap('Switch profile')
    tap('Add profile')
    expect('Saved profiles')
    key(4)
    tree,_=expect('Add profile')
    saved=next(n.get('text') for n in tree.iter('node') if n.get('text','').startswith('reader '))
    tap(saved)
    expect('Alpine')
    assert same_viewer()==before
    # Use the D-pad to move into the second cover and return from Details.
    key(20)
    key(22)
    key(23)
    expect('Playback settings')
    key(4)
    def current_tile():
        tree=ui()
        tile=next(n for n in tree.iter('node') if n.get('focused')=='true')
        return [n.get('text') for n in tile.iter('node') if n.get('text')]
    assert 'Harbour' in current_tile()
    key(26)
    time.sleep(1)
    key(224)
    adb('shell','wm','dismiss-keyguard')
    expect('Harbour')
    assert 'Harbour' in current_tile()
    key(21)
    key(19)
    adb('reverse','--remove','tcp:47832')
    try:
        adb('shell','am','force-stop','local.hostia.tv')
        adb('shell','am','start','-W','-n','local.hostia.tv/.Cinema')
        expect('Saved profiles')
    finally:
        adb('reverse','--no-rebind','tcp:47832','tcp:47832')
    expect('Alpine')
    assert same_viewer()==before
    tap('More')
    tap('Connection check')
    expect('Check again')
    tap('Done')
    tap('Back to Home')
    print('Profile switching, return focus, emulator sleep, lost hub and reconnect passed',flush=True)

def check_header_navigation():
    up,down,left,right,ok=19,20,21,22,23
    play='▶   Play'
    tabs=('Home','Movies','Series','Folders','Music')
    # The marker proves that OK opened the new screen, independent of focus.
    markers={'Home':play,'Movies':'android.widget.GridView','Series':'All episodes','Folders':'All videos','Music':'First'}
    def labels(node):
        return (node.get('text'),node.get('content-desc'))
    def focused(label,marker=None):
        for _ in range(3):
            nodes=[n for n in ui().iter('node') if n.get('package')=='local.hostia.tv']
            focus=next((n for n in nodes if n.get('focused')=='true'),None)
            if focus is not None and label in labels(focus) and (
                    marker is None or any(marker in labels(n) or marker==n.get('class') for n in nodes)):
                return
            time.sleep(.15)
        raise AssertionError(('Expected focus',label,'on',marker,'got',labels(focus) if focus is not None else None))
    def move(direction,label):
        key(direction)
        focused(label)
    move(up,'Home')
    for tab in tabs:
        if tab!='Home':
            move(right,tab)
        key(ok)
        focused(tab,markers[tab])
        if tab=='Movies':
            key(down)
            tree,_=expect('Alpine')
            grid=next((n for n in tree.iter('node') if n.get('package')=='local.hostia.tv'
                       and n.get('class')=='android.widget.GridView' and n.get('focused')=='true'),None)
            assert grid is not None and len(grid)>0,'Down from Movies did not enter the grid'
            # Some Fire OS builds omit selected on GridView children. The
            # spotlight above the grid independently mirrors the current title.
            tiles=set(grid.iter('node'))
            assert any('Alpine' in labels(n) for n in grid[0].iter('node')),'First movie was not Alpine'
            assert any(n not in tiles and 'Alpine' in labels(n) for n in tree.iter('node')),'Wrong movie selected'
            move(up,'Movies')
    for tab in reversed(tabs[:-1]):
        move(left,tab)
    key(ok)
    focused('Home',play)
    move(down,play)
    print('D-pad header activation, adjacent tabs, Movies grid and return to Home Play passed',flush=True)

def check_party(owner, items):
    # Observe the real application's invite and chat using a second signed-in
    # synthetic participant. No one gets access by presenting a code alone.
    film=next(f for f in items if f['name']=='Alpine.mp4')
    ref=dict(source='disk',id=film['id'])
    cache=library.parent/'store'/'cinema-cache'
    tap('Details')
    tap('Watch party')
    expect('Start watch party')
    tap('Change video')
    tap('Harbour')
    expect('Start watch party')
    assert not cache.exists() or not list(cache.iterdir()),'Picker started a conversion'
    tap('Change video')
    tap('Alpine')
    tap('Start watch party')
    tree,_=expect('Play together')
    code=next(n.get('text').replace(' ','') for n in tree.iter('node') if re.fullmatch(r'\d{5} \d{5}',n.get('text','')))
    def party(action,**kwargs):
        return api('party',dict(action=action,code=code,**kwargs),owner)
    assert party('resolve')['movie']==ref
    playback=api('cinema',ref,owner)
    assert not party('join')['playing']
    # Keep the second participant active while Android resolves focus or an IME.
    import threading
    def heartbeat(room):
        while True:
            time.sleep(5)
            try:api('party',dict(action='poll',code=room),owner)
            except (OSError,AssertionError):return
    threading.Thread(target=heartbeat,args=(code,),daemon=True).start()
    print('TV host chose a different title, created a paused invite and second client joined',flush=True)
    # Exercise actual remote focus while the party polls.
    key(20)
    if expect('Chat')[1].get('focused')!='true':
        key(20)
    assert expect('Chat')[1].get('focused')=='true'
    key(23)
    expect('Party chat')
    party('chat',text='Ready to watch')
    expect('owner   ·   Ready to watch')
    assert expect('Message the party')[1].get('focused')=='true'
    tap('Message the party')
    adb('shell','input','text','Ready')
    if 'mInputShown=true' in adb('shell','dumpsys','input_method'):key(4)
    tap('Send')
    expect('Party chat')
    assert party('poll')['messages'][-1]['text']=='Ready'
    tap('♥')
    expect('Party chat')
    assert party('poll')['messages'][-1]['text']=='♥'
    key(4)
    assert expect('Chat')[1].get('focused')=='true'
    key(20)
    assert expect('Connect phone')[1].get('focused')=='true'
    key(23)
    expect('New code')
    tap('Done')
    tap('Play together')
    time.sleep(2)
    assert party('poll')['playing']
    key(20)
    expect('Chat')
    tap('End party')
    print('Live incoming chat, TV message and reaction, phone QR screen, play and Down passed',flush=True)
    key(85)
    expect('Paused')
    key(4)
    key(4)
    tree,remove=expect('Remove from Continue watching')
    resume=next(n for n in tree.iter('node') if n.get('text')=='▶   Resume')
    bounds=lambda n:list(map(int,re.findall(r'\d+',n.get('bounds'))))
    assert abs(bounds(resume)[1]-bounds(remove)[1])<12
    tap('Remove from Continue watching')
    key(4)
    expect('▶   Resume')
    tap('Remove from Continue watching')
    tap('Remove')
    expect('▶   Play')
    key(4)
    tap('Harbour')
    tap('Watch party')
    tap('Party code')
    code=api('party',dict(action='create',position=0),owner)['code']
    threading.Thread(target=heartbeat,args=(code,),daemon=True).start()
    adb('shell','input','text',code)
    if 'mInputShown=true' in adb('shell','dumpsys','input_method'):key(4)
    tap('Join party')
    tree,_=expect('Leave party')
    assert any(n.get('text')=='Alpine' for n in tree.iter('node'))
    assert len(party('poll')['people'])==2
    tap('Leave party')
    party('leave')
    api('cinema/stop/'+playback,{},owner)
    print('Details removal + cancel and code-only join from another movie passed',flush=True)
    key(19)
    key(4)
    key(4)
    expect('Watch party')
    key(4)
    tap('Harbour')
    tap('Watch party')
    tap('Start watch party')
    expect('Stop conversion')
    key(22)
    tree,stop=expect('Stop conversion')
    assert stop.get('focused')=='true'
    key(23)
    expect('Start watch party')
    assert not list(cache.glob('*.mp4')) and not list(cache.glob('*.partial'))
    print('Party preparation cancelled on TV without publishing a partial video',flush=True)


def test():
    owner=api('login',dict(user='owner',password='dummy-test-pass'))['token']
    info=api('library',token=owner)['network']
    reader=api('login',dict(user='reader',password='dummy-test-pass'))['token']
    items=api('cinema/media',token=reader)['items']
    songs=sorted((f for f in items if f['name'].endswith('.mp3')),key=lambda f:f['name'])
    assert len(songs)==2
    api('cinema/playlists',dict(action='create',name='Road trip',tracks=[s['id'] for s in songs]),reader)
    api('cinema/compatibility',dict(enabled=True),owner)
    start=time.monotonic()
    adb('shell','am','start','-W','-n','local.hostia.tv/.Cinema')
    tap('Enter hub IP or temporary link')
    adb('shell','input','text','127.0.0.1:47832')
    if 'mInputShown=true' in adb('shell','dumpsys','input_method'):key(4)
    tap('Connect')
    tree,_=expect('Fingerprints match')
    text=''.join(n.get('text','') for n in tree.iter('node'))
    assert all(info['fingerprint'][i:i+23] in text for i in range(0,96,24))
    tap('Fingerprints match')
    tap('Request access')
    tree,_=expect('Approve on the owner dashboard')
    digits=next(n.get('text') for n in tree.iter('node') if re.fullmatch(r'\d{3} \d{3}',n.get('text','')))
    req,=api('tv/requests',token=owner)['rows']
    assert req['digits']==digits.replace(' ','')
    api('tv/requests',dict(**req,action='approve',user='reader',hour=False),owner)
    expect('Music')
    print('Verified fingerprint, matching request and approval to Home in %.1fs'%(time.monotonic()-start),flush=True)
    if os.getenv('HOSTIA_TV_PARTY'):
        check_party(owner,items)
        return
    if os.getenv('HOSTIA_TV_RECOVERY'):
        check_recovery(owner)
    check_header_navigation()
    if not os.getenv('HOSTIA_VIDEO_ONLY'):
        check_music(reader)
    expect('Alpine')
    tap('▶   Play')
    time.sleep(4)
    key(85)
    tree,_=expect('Paused')
    assert any(n.get('text')=='Portrait sample cue' for n in tree.iter('node'))
    key(82)
    key(22)
    assert any(n.get('text','').startswith('Timeline') for n in ui().iter('node'))
    key(4)
    key(19)
    expect('Paused')
    key(82)
    key(22)
    key(23)
    expect('Paused')
    key(22)
    time.sleep(1)
    tree,_=expect('Paused')
    times=next(n.get('text') for n in tree.iter('node') if '  /  ' in n.get('text','') and ':' in n.get('text',''))
    assert int(times.split(':')[1].split()[0])>=10,times
    key(4)
    hidden,_=expect('Portrait sample cue')
    assert all(n.get('text')!='Paused' for n in hidden.iter('node'))
    key(4)
    expect('Alpine')
    expect('Remove from Continue watching')
    key(4)
    # Remove directly from the row. Back must keep the resume point.
    tap('Home')
    expect('Continue watching')
    expect('Remove from Continue watching')
    key(20)
    key(20)
    key(82)
    expect('Remove from Continue watching?')
    key(4)
    expect('▶   Resume')
    key(82)
    expect('Remove from Continue watching?')
    key(23)
    home,_=expect('▶   Play')
    assert all(n.get('text')!='Continue watching' for n in home.iter('node'))
    assert any(n.get('text')=='Alpine' for n in home.iter('node'))
    assert any(n.get('focused')=='true' and any(c.get('text')=='Alpine' for c in n.iter('node')) for n in home.iter('node'))
    tap('More')
    tap('Refresh')
    home,_=expect('Alpine')
    assert all(n.get('text')!='Continue watching' for n in home.iter('node'))
    print('D-pad remove, cancellation and refresh left the original title in the library',flush=True)
    print('Portrait playback, caption, seek and Back passed',flush=True)
    original=hashlib.sha256((library/'Harbour.avi').read_bytes()).digest()
    tap('Harbour')
    tap('▶   Play')
    time.sleep(10)
    key(85)
    tree,_=expect('Paused')
    assert any(n.get('text')=='Harbour' for n in tree.iter('node'))
    assert list((library.parent/'store'/'cinema-cache').glob('*.mp4'))
    assert hashlib.sha256((library/'Harbour.avi').read_bytes()).digest()==original
    print('Compatible AVI playback passed',flush=True)
    if not os.getenv('HOSTIA_VIDEO_ONLY'):
        key(4)
        key(4)
        expect('Harbour')
        key(4)
        tap('Music')
        expect('First')
        tap('Playlists')
        expect('Road trip')
        device,=[row for row in api('devices',token=owner) if row['user']=='reader' and row['sessions']==1]
        api('revoke',dict(id=device['id']),owner)
        deadline=time.monotonic()+25
        while time.monotonic()<deadline:
            tree=ui()
            texts={n.get('text') for n in tree.iter('node')}
            if 'Sign in to Cinema' in texts:
                assert 'Road trip' not in texts and 'First' not in texts
                break
            time.sleep(1)
        else:raise AssertionError('Revoked Music viewer still shown')
        print('Revocation closed the Music browser and returned to sign-in',flush=True)

def check_music(reader):
    def focused(label,selected=None):
        tree=ui()
        focus=next((n for n in tree.iter('node') if n.get('focused')=='true'),None)
        assert focus is not None and focus.get('content-desc')==label,(label,None if focus is None else focus.attrib)
        if selected is not None:
            assert focus.get('selected')==str(selected).lower(),focus.attrib
    tap('Music')
    expect('First')
    adb('reverse','--remove','tcp:47832')
    try:
        tap('Refresh')
        expect('First')
        api('cinema/playlists',dict(action='create',name='While away',tracks=[]),reader)
    finally:
        adb('reverse','--no-rebind','tcp:47832','tcp:47832')
    tap('Refresh')
    expect('First')
    focused('Refresh')
    tap('Playlists')
    expect('While away')
    print('Music refresh survived interrupted forwarding and found a new playlist after reconnection',flush=True)
    expect('Road trip')
    key(21)  # leave touch mode after tapping the sidebar
    key(23)
    expect('First')
    key(22)
    focused('Play next First')
    key(22)
    focused('Add to playlist First')
    key(22)
    focused('Like First',False)
    key(23)
    focused('Like First',True)
    key(20)
    focused('Like Second',False)
    key(19)
    key(23)
    focused('Like First',False)
    key(21)
    key(23)
    expect('While away')
    key(20)  # New playlist -> Road trip
    key(20)  # Road trip -> While away
    key(23)
    focused('Add to playlist First')
    playlists={p['name']:p['tracks'] for p in api('cinema/playlists',token=reader)}
    assert playlists['While away']==playlists['Road trip'][:1],playlists
    key(21)
    key(21)
    key(23)
    time.sleep(3)
    key(85)
    focused('First')
    tree,_=expect('Play')
    def elapsed(tree):
        clock=next(n.get('text') for n in tree.iter('node') if re.fullmatch(r'\d+:\d\d',n.get('text','')))
        m,s=map(int,clock.split(':'))
        return 60*m+s
    before=elapsed(tree)
    assert before>0
    assert any(n.get('text')=='North  ·  Journey' for n in tree.iter('node'))
    key(82)
    assert expect('Seek in song')[1].get('focused')=='true'
    key(22)
    key(23)
    tree,_=expect('Seek in song')
    assert 4<=elapsed(tree)-before<=6,(before,elapsed(tree))
    key(20)
    focused('Play')
    key(21)
    focused('Previous')
    key(21)
    focused('First')
    key(20)
    key(22)
    key(23)
    focused('Play next Second')
    key(22)
    key(22)
    key(22)
    focused('Seek in song')
    key(20)
    key(22)
    focused('Next')
    key(22)
    key(23)
    focused('Repeat song',True)
    key(23)
    focused('Repeat song',False)
    key(22)
    focused('Stop')
    key(20)
    focused('Queue')
    key(23)
    expect('Play queue')
    key(4)
    focused('Queue')
    key(21)
    focused('Volume up')
    key(21)
    key(23)
    focused('Volume down')
    key(22)
    key(23)
    focused('Volume up')
    print('Music D-pad focus, likes, playlist add, play next, queue and transport controls passed',flush=True)
    print('Music pause and timeline passed',flush=True)
    key(87)
    time.sleep(3)
    key(85)
    focused('Volume up')
    tree,_=expect('Play')
    assert elapsed(tree)>0
    assert sum(n.get('text')=='Second' for n in tree.iter('node'))==2
    tap('Stop')
    key(4)
    expect('Road trip')
    key(4)
    tap('Home')
    print('Playlist, transport and Back passed',flush=True)

with tempfile.TemporaryDirectory() as tmp:
    library=Path(tmp).resolve()/'media'
    album=library/'Music'/'Records'
    album.mkdir(parents=True)
    def ff(*args):
        sp.run(['ffmpeg','-v','error','-n','-nostdin',*args],cwd=library,check=True,creationflags=flags)
    ff('-f','lavfi','-i','testsrc2=size=180x320:rate=15:duration=120','-c:v','libx264','-preset','ultrafast','Alpine.mp4')
    if os.getenv('HOSTIA_TV_PARTY'):
        ff('-f','lavfi','-i','testsrc2=size=960x540:rate=24:duration=5','-c:v','mpeg4','sample.avi')
        ff('-stream_loop','119','-i','sample.avi','-c','copy','Harbour.avi')
        (library/'sample.avi').unlink()
    else:
        ff('-f','lavfi','-i','testsrc2=size=320x180:rate=15:duration=120','-c:v','mpeg4','Harbour.avi')
    (library/'Alpine.en.srt').write_text('1\n00:00:00,000 --> 00:01:59,000\nPortrait sample cue\n')
    for name in ['First','Second']:
        ff('-f','lavfi','-i','anullsrc=r=44100:cl=stereo','-t','180','-metadata','artist=North',
           '-metadata','album=Journey','-metadata','genre=Jazz','-c:a','libmp3lame','Music/Records/'+name+'.mp3')
    env={k:v for k,v in os.environ.items() if not k.startswith('HOSTIA_')}
    env.update(HOSTIA_TEST_TV='1',HOSTIA_TEST_TV_STORE=str(library.parent/'store'),HOSTIA_MEDIA_DIR=str(library),
               HOSTIA_MEDIA_GUEST='reader',LOCALAPPDATA=tmp,XDG_DATA_HOME=tmp)
    hub=sp.Popen([exe,'--ignored','network::browser_fixture','--nocapture'],env=env,stdout=sp.PIPE,creationflags=flags)
    try:
        assert any(b'Browser test ready' in line for line in hub.stdout)
        adb('reverse','--no-rebind','tcp:47832','tcp:47832')
        try:test()
        finally:adb('reverse','--remove','tcp:47832')
    finally:
        hub.terminate()
        hub.wait(timeout=10)
