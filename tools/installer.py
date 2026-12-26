"""Build a current-user Windows setup from the tested ZIP with NSIS 3."""
import json, subprocess, sys, tempfile, zipfile
from pathlib import Path
root=Path(__file__).resolve().parents[1]
version=json.loads((root/"desktop/tauri.conf.json").read_text())["version"]
prefix=f"Hostia-{version}/"
base=root/"releases"
compiler=Path(sys.argv[1]).resolve()
with tempfile.TemporaryDirectory() as tmp:
    work=Path(tmp)
    with zipfile.ZipFile(base/f"Hostia-{version}-Windows.zip") as z:
        assert z.testzip() is None and prefix+"Hostia.exe" in z.namelist()
        assert z.read(prefix+"Hostia-Guide.html")== (root/"dist/Hostia-Guide.html").read_bytes()
        z.extractall(work)
    files=sorted(p.relative_to(work/prefix) for p in (work/prefix).rglob("*") if p.is_file())
    dirs={a for f in files for a in f.parents if a!=Path(".")}
    # Remove only the paths that this build supplied. Never recursively remove a user directory.
    if any(any(c in str(f) for c in '$"\r\n') for f in files):raise ValueError("Unsafe package name")
    uninstall=[f'Delete "$INSTDIR\\{p}"' for p in files]
    uninstall.extend(f'RMDir "$INSTDIR\\{p}"' for p in sorted(dirs,key=lambda x:len(x.parts),reverse=True))
    (work/"remove.nsh").write_text("\n".join(uninstall)+"\n",encoding="utf-8-sig")
    (work/"setup.nsi").write_bytes((root/"tools/setup.nsi").read_bytes())
    out=base/f"Hostia-{version}-Setup.exe"
    subprocess.run([compiler,"/V2",f"/DVER={version}",f"/DOUTPUT={out}",
                    f"/DICON={root/'desktop/icons/icon.ico'}","setup.nsi"],cwd=work,check=True)
    print(out.name,out.stat().st_size)
