"""Run on a Windows desktop after npm run release, using disposable binaries and data."""
import sys,sqlite3,json,http.client
from pathlib import Path
import subprocess as sp,os,time,ctypes as c,tempfile,shutil
root=Path('portable').resolve()
port=int(sys.argv[1])
u=c.windll.user32
with tempfile.TemporaryDirectory() as tmp:
 d=Path(tmp)
 for f in ['hostia-desktop.exe','hostia-hub.exe']:shutil.copy2(root/f,d/f)
 src=Path("src/tray_event.rs").resolve()
 (d/'probe.rs').write_text('#[path=r"'+str(src)+'"]mod e; fn main(){assert!(e::signal("stop"));}')
 lib=max(Path('target/debug/deps').glob("libwindows_sys-*.rlib"),key=lambda a:a.stat().st_size)
 sp.run(["rustc","--edition=2024",str(d/'probe.rs'),"-L",str(lib.parent),"--extern","windows_sys="+str(lib),"-o",d/'probe.exe'],check=True)
 def start(name):
  return sp.Popen([d/(name+'.exe')],cwd=d,env={**{k:v for k,v in os.environ.items() if not k.upper().startswith('HOSTIA_')},"LOCALAPPDATA":str(d/'data'),"WEBVIEW2_USER_DATA_FOLDER":str(d/'wv')},stdout=sp.PIPE,creationflags=sp.CREATE_NO_WINDOW)
 def window(pid):
  found=[]
  @c.WINFUNCTYPE(c.c_int,c.c_void_p,c.c_void_p)
  def visit(hwnd,_):
   n=c.c_ulong();u.GetWindowThreadProcessId(hwnd,c.byref(n))
   if n.value==pid and u.IsWindowVisible(hwnd):
    title=c.create_unicode_buffer(180);u.GetWindowTextW(hwnd,title,180)
    if title.value=='Hostia': found.append(hwnd)
   return 1
  u.EnumWindows(visit,0)
  return found
 h=start('hostia-hub');a=start('hostia-desktop')
 try:
  origin=f'http://127.0.0.1:{port}'
  assert f'Hostia running at {origin} '.encode() in h.stdout.readline()
  def post(path,body,token=''):
   assert h.poll() is None
   con=http.client.HTTPConnection('127.0.0.1',port,timeout=6)
   con.request('POST','/api/'+path,json.dumps(body),{'Origin':origin,'Content-Type':'application/json','Authorization':'Bearer '+token})
   response=con.getresponse()
   data=response.read()
   con.close()
   assert response.status in (200,202),response.status
   return json.loads(data or b'null')
  token=post('setup',dict(name='Disposable',user='owner',password='tray-test-password'))['token']
  for _ in range(80):
   if window(a.pid):break
   time.sleep(.25)
  time.sleep(2)
  hwnd=window(a.pid)[0];u.PostMessageW(hwnd,0x10,0,0);time.sleep(1)
  assert a.poll()==None and not window(a.pid) and h.poll()==None
  print("X hid test dashboard, hub remained active")
  b=start('hostia-desktop')
  try:assert b.wait(timeout=6)==0
  finally:
   if b.poll()==None:b.terminate()
  time.sleep(.7);assert window(a.pid)
  print("second invocation restored hidden dashboard")
  other=d/'other'
  other.mkdir()
  shutil.copy2(d/'probe.exe',other/'probe.exe')
  assert sp.run([other/'probe.exe'],stderr=sp.DEVNULL).returncode!=0
  assert h.poll() is None
  # Block the snapshot's reader while requesting a stop.
  data=d/'data'/'Hostia'
  db=sqlite3.connect(data/'hub.sqlite3')
  try:
   db.execute('BEGIN EXCLUSIVE')
   post('backups',{},token)
   for _ in range(40):
    if list((data/'Backups').glob('*.partial')):break
    time.sleep(.05)
   assert list((data/'Backups').glob('*.partial'))
   sp.run([d/'probe.exe'],check=True)
   time.sleep(1)
   assert h.poll() is None
  finally:
   db.close()
  assert h.wait(timeout=5)==0
  copies=list((data/'Backups').glob('manual-*.sqlite3'))
  assert len(copies)==1
  db=sqlite3.connect(copies[0])
  try:assert db.execute('SELECT user FROM owner').fetchone()==('owner',)
  finally:db.close()
  print('Other installation ignored. Matching hub stopped after completing backup.')
 finally:
  for p in [h,a]:
   if p.poll()==None:p.terminate();p.wait()
  time.sleep(3)
