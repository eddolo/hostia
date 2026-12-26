"""Rebuild Windows preview and package the reviewed guide alongside the executables."""
from pathlib import Path
import json, os, shutil, subprocess, zipfile
root=Path(__file__).resolve().parents[1]
os.chdir(root)
from windows_env import configure
configure()
version=json.loads(Path("desktop/tauri.conf.json").read_text())["version"]
def run(*args,**kw):
    subprocess.run(args,check=True,**kw)
run("npm.cmd","run","build")
print("The wrong-passphrase test intentionally triggers a SQLCipher page error.",flush=True)
run("cargo","test","--locked","-j","3")
run("cargo","build","--locked","-j","3")
run("cargo","test","--locked","-j","3","--manifest-path","desktop/Cargo.toml",
    env={**os.environ,"CARGO_PROFILE_DEV_DEBUG":"0"})
run("cargo","build","--locked","-j","3","--manifest-path","desktop/Cargo.toml",
    env={**os.environ,"CARGO_PROFILE_DEV_DEBUG":"0"})
run("python","tests/backups.py")
portable=root/"portable"
portable.mkdir(exist_ok=True)
output=root/"releases"
output.mkdir(exist_ok=True)
for exe in [Path("target/debug/hostia-hub.exe"),Path("desktop/target/debug/hostia-desktop.exe")]:
    shutil.copy2(exe,portable/exe.name)
run(Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe",
    "/nologo","/target:winexe","/platform:x64","/optimize+","/win32icon:"+str(root/"desktop/icons/icon.ico"),
    "/out:"+str(portable/"Hostia.exe"),root/"tools/Hostia.cs")
guide="Hostia-Guide.html"
run("python","tools/notices.py")
for folder in [portable,output]:
    shutil.copyfile(Path("dist")/guide,folder/guide)
shutil.copyfile("README.md",portable/"README.txt")
for name in ["Start Hostia.cmd","Start Hardened.cmd","Start Cinema.cmd","Protect Hostia.cmd","Check backup.cmd","Restore backup.cmd","LICENSE","STORAGE-NOTICES.txt"]:
    shutil.copyfile(root/name,portable/name)
browser=root/"tools/browser"
run("npm.cmd","ci","--ignore-scripts","--no-fund","--no-audit",cwd=browser)
remote_files=["manifest.json","remote.js","popup.html","popup.js"]
(portable/"Cast-Remote").mkdir(exist_ok=True)
for file in remote_files:shutil.copyfile(root/"cast-remote"/file,portable/"Cast-Remote"/file)
runtime=portable/"TV-Browser"
runtime.mkdir(exist_ok=True)
shutil.copy2(browser/"node_modules/node-win-x64/bin/node.exe",runtime/"node.exe")
for name in ("NODE-LICENSE.txt","browser.cjs"):
    shutil.copy2(browser/name,runtime/name)
pw=browser/"node_modules/playwright-core"
for file in pw.rglob("*"):
    if file.is_file():
        target=runtime/file.relative_to(browser)
        target.parent.mkdir(exist_ok=True,parents=True)
        shutil.copy2(file,target)
package=output/f"Hostia-{version}-Windows.zip"
prefix=f"Hostia-{version}/"
with zipfile.ZipFile(package,"w",zipfile.ZIP_DEFLATED) as z:
    for n in ["Hostia.exe","hostia-hub.exe","hostia-desktop.exe","README.txt","Start Hostia.cmd","Start Hardened.cmd","Start Cinema.cmd","Protect Hostia.cmd","Check backup.cmd","Restore backup.cmd","LICENSE","STORAGE-NOTICES.txt","QR-NOTICES.txt",guide]:
        z.write(portable/n,prefix+n)
    for n in remote_files:z.write(portable/"Cast-Remote"/n,prefix+"Cast-Remote/"+n)
    for file in [runtime/"node.exe",runtime/"NODE-LICENSE.txt",runtime/"browser.cjs",*(runtime/"node_modules/playwright-core").rglob("*")]:
        if file.is_file():z.write(file,prefix+file.relative_to(portable).as_posix())
with zipfile.ZipFile(package) as z:
    assert z.testzip() is None
    assert z.read(prefix+guide)==(output/guide).read_bytes()
print(f"{package.name} and {guide} verified")
