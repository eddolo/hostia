"""Exercise a disposable copy. Needs psutil, pywinpty and the compiled port free."""
import ctypes as c, os, shutil, socket, subprocess as sp, sys, tempfile, time
from pathlib import Path
import psutil
from winpty import PtyProcess

u=c.windll.user32
port=int(sys.argv[1])
with socket.socket() as check:
    check.bind(("127.0.0.1",port))

def wait(fn):
    for _ in range(150):
        result=fn()
        if result:return result
        time.sleep(.1)
    raise RuntimeError("Timed out waiting for "+str(fn))

def windows(pid,parent=0):
    handles=[]
    @c.WINFUNCTYPE(c.c_int,c.c_void_p,c.c_void_p)
    def add(hwnd,_):
        owner=c.c_ulong()
        u.GetWindowThreadProcessId(hwnd,c.byref(owner))
        if owner.value==pid and u.IsWindowVisible(hwnd):
            title=c.create_unicode_buffer(128)
            u.GetWindowTextW(hwnd,title,128)
            cls=c.create_unicode_buffer(128)
            u.GetClassNameW(hwnd,cls,128)
            handles.append((hwnd,title.value,cls.value))
        return 1
    u.EnumChildWindows(parent,add,0)
    return handles

with tempfile.TemporaryDirectory() as temp:
    d=Path(temp)
    for name in ["Hostia.exe","hostia-hub.exe","hostia-desktop.exe"]:
        shutil.copy2(Path("portable")/name,d/name)
    env={k:v for k,v in os.environ.items() if not k.upper().startswith("HOSTIA_")}
    env.update(LOCALAPPDATA=str(d/"data"),WEBVIEW2_USER_DATA_FOLDER=str(d/"wv"))
    def processes(name):
        return [p for p in psutil.process_iter(["exe","name"]) if p.info["name"]==name and p.info["exe"] and Path(p.info["exe"])==d/name]
    def run():
        return sp.Popen([d/"Hostia.exe"],env=env,cwd=d)
    def stop():
        for name in ["Hostia.exe","hostia-desktop.exe","hostia-hub.exe"]:
            for p in processes(name):
                p.terminate()
                p.wait(10)
        time.sleep(.6)
    def visible(pid):
        return next((h for h,t,_ in windows(pid) if t=="Hostia"),None)
    try:
        assert run().wait(20)==0
        hub,=processes("hostia-hub.exe")
        ui,=processes("hostia-desktop.exe")
        hwnd=wait(lambda:visible(ui.pid))
        assert not windows(hub.pid) and "--desktop" in hub.cmdline()
        time.sleep(1)
        u.PostMessageW(hwnd,0x10,0,0)
        wait(lambda:not visible(ui.pid))
        assert run().wait(10)==0
        wait(lambda:visible(ui.pid))
        assert processes("hostia-hub.exe")==[hub] and processes("hostia-desktop.exe")==[ui]
        print("Single background hub, tray hide and reopen passed",flush=True)
        stop()
        env["LOCALAPPDATA"]=str(d/"protected")
        phrase="Disposable storage 159"
        p=PtyProcess.spawn([str(d/"hostia-hub.exe"),"--protect"],env=env)
        buf=""
        for label in ["New hub passphrase:","Repeat hub passphrase:","Protection verified"]:
            while label not in buf:buf+=p.read()
            buf=""
            if label!="Protection verified":time.sleep(.2);p.write(phrase+"\r")
        wait(lambda:not p.isalive())
        for attempt in [None,"Disposable wrong 870",phrase]:
            launcher=run()
            dialog=wait(lambda:next((h for h,t,_ in windows(launcher.pid) if t=="Unlock Hostia"),None))
            if not attempt:u.PostMessageW(dialog,0x10,0,0)
            else:
                controls=windows(launcher.pid,dialog)
                field=next(h for h,t,cls in controls if "EDIT" in cls.upper())
                u.SendMessageW(field,12,0,c.c_wchar_p(attempt))
                u.PostMessageW(next(h for h,t,_ in controls if t=="Unlock"),245,0,0)
                if attempt!=phrase:
                    err=wait(lambda:next((h for h,t,_ in windows(launcher.pid) if t=="Hostia"),None))
                    u.PostMessageW(err,0x10,0,0)
            launcher.wait(15)
            if attempt!=phrase:
                wait(lambda:not processes("hostia-hub.exe"))
                assert not processes("hostia-desktop.exe")
            else:
                assert len(processes("hostia-hub.exe"))==1 and len(processes("hostia-desktop.exe"))==1
        print("Cancel, wrong unlock and protected start passed")
    finally:stop()
