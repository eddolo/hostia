"""Run from an extracted Linux release with a spare localhost port 47831.
Use a disposable user unit and temporary sources for both home bind mounts.
The service sees its normal /home layout only in its own mount namespace.
"""
from pathlib import Path
import tempfile,subprocess as sp,os,uuid,shutil,json,time,urllib.request
runtime=Path('/run/user')/str(os.getuid())
os.environ.update(XDG_RUNTIME_DIR=str(runtime),DBUS_SESSION_BUS_ADDRESS='unix:path='+str(runtime)+'/bus')
folder=runtime/'systemd/user'
folder.mkdir(exist_ok=True)
unit=folder/('hostia-test-'+uuid.uuid4().hex+'.service')
def ctl(*args):return sp.check_output(['systemctl','--user',*args],text=True,timeout=30).strip()
def api(endpoint,body=None):
    r=urllib.request.Request('http://127.0.0.1:47831/api/'+endpoint,headers={'Origin':'http://127.0.0.1:47831','Content-Type':'application/json'},data=json.dumps(body).encode() if body else None)
    return json.load(urllib.request.urlopen(r,timeout=12))
with tempfile.TemporaryDirectory(dir="/var/tmp") as home:
    h=Path(home)
    tmp=str(h/'.local/share')
    binary=h/'.local/lib/hostia/hostia-hub'
    binary.parent.mkdir(parents=True)
    shutil.copy2('hostia-hub',binary)
    marker=h/'.config/systemd/user/hostia.service'
    marker.parent.mkdir(parents=True)
    marker.write_text("dummy")
    (h/'personal').write_text("dummy")
    dropin=unit.with_name(unit.name+'.d')
    target="/home/hostia-test-"+uuid.uuid4().hex
    profile=dropin/'hostia-isolation.conf'
    settings=(Path('hostia-isolation.conf').read_text().replace('%h',target)
        .replace('BindReadOnlyPaths=',f'BindReadOnlyPaths={binary}:')
        .replace('BindPaths=',f'BindPaths={tmp}/hostia:')+f"""
ExecStartPre=/usr/bin/test ! -e {target}/personal
ExecStartPre=/usr/bin/test ! -w {target}/.local/lib/hostia/hostia-hub
ExecStartPre=/usr/bin/test -f {target}/.local/share/hostia/hub.sqlite3
ExecStartPre=/usr/bin/test ! -e {home}/personal
ExecStartPre=/usr/bin/test ! -w {binary}
ExecStartPre=/usr/bin/test ! -e {tmp}/hostia/hub.sqlite3
""")
    exe=str(binary)
    env={**os.environ,'XDG_DATA_HOME':tmp}
    assert sp.run([exe,'--service'],env=env).returncode==78
    p=sp.Popen([exe],env=env,stdout=sp.PIPE)
    try:
        assert p.stdout.readline()
        assert api('status')['version']==Path('README.md').read_text().split()[2]
        assert api('setup',dict(name='Test',user='owner',password='dummy-only-password'))['token']
    finally:p.terminate();p.wait()
    dropin.mkdir()
    profile.write_text(settings)
    unit.write_text(Path('hostia.service').read_text().replace('%h',target)+'\n')
    try:
        ctl('daemon-reload')
        ctl('start',unit.name)
        time.sleep(1)
        limits=ctl('show',unit.name,'-p','TasksMax','-p','CPUQuotaPerSecUSec','-p','MemoryMax')
        print(limits)
        assert 'TasksMax=128' in limits and 'MemoryMax=536870912' in limits
        info=api('status')
        assert info['configured'] and not info['sharing'] and info['pid']==int(ctl('show',unit.name,'-p','MainPID','--value'))
        token=api('login',dict(user='owner',password='dummy-only-password'))['token']
        req=urllib.request.Request('http://127.0.0.1:47831/api/files?name=test.txt',headers={'Origin':'http://127.0.0.1:47831','Authorization':'Bearer '+token,'Content-Type':'application/octet-stream'},data=b'isolated')
        assert urllib.request.urlopen(req).status==201
        print('Isolation preflight, login and file write passed')
        ctl('kill','--signal=KILL','--kill-whom=main',unit.name)
        time.sleep(7)
        nxt=api('status')
        assert nxt['configured'] and not nxt['sharing'] and nxt['pid']!=info['pid']
        ctl('stop',unit.name)
        time.sleep(6)
        assert int(ctl('show',unit.name,'-p','MainPID','--value'))==0
        print('Service start, crash restart, local-only and intentional shutdown passed')
    except Exception:
        sp.run(['journalctl','--user','-u',unit.name,'-n','12','--no-pager'])
        raise
    finally:
        profile.unlink()
        dropin.rmdir()
        ctl('stop',unit.name)
        unit.unlink()
        ctl('daemon-reload')
