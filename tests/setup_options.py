"""Run the NSIS component logic on Windows with disposable paths and INI storage."""
from pathlib import Path
import subprocess, tempfile, sys, re

root = Path(__file__).resolve().parents[1]
compiler = Path(sys.argv[1]).resolve()
with tempfile.TemporaryDirectory() as tmp:
    profile = Path(tmp)
    source = (root / "tools/setup.nsi").read_text()
    for token in ("LOCALAPPDATA", "SMSTARTUP", "DESKTOP", "SMPROGRAMS"):
        folder = profile / token
        folder.mkdir()
        source = source.replace("$" + token, str(folder))
    key = '"' + str(profile / "state.ini") + '" "Hostia"'
    source = source.replace('HKCU "${KEY}"', key)
    for old, new in [("WriteRegDWORD","WriteINIStr"), ("WriteRegStr","WriteINIStr"),
                     ("ReadRegDWORD","ReadINIStr"), ("DeleteRegValue","DeleteINIStr"),
                     ("DeleteRegKey","DeleteINISec")]:
        source = source.replace(old, new)
    if re.search(r"HKCU|HKLM|\$(LOCALAPPDATA|SMSTARTUP|DESKTOP|SMPROGRAMS)|(?:Write|Read|Delete)Reg", source):
        raise RuntimeError("Unexpected Windows profile access")
    payload = profile / "Hostia-test"
    payload.mkdir()
    (payload / "LICENSE").write_text("Test")
    (payload / "Hostia.exe").write_bytes(b"Dummy file")
    (profile / "remove.nsh").write_text('Delete "$INSTDIR\\Hostia.exe"\nDelete "$INSTDIR\\LICENSE"\n')
    link = profile / "SMSTARTUP/Hostia Hub.lnk"

    def install(selection=""):
        # Simulate checking or clearing the component immediately after .onInit.
        choice = "" if not selection else "!insertmacro " + selection + "Section ${Login}\n"
        script = source.replace("FunctionEnd", choice + "FunctionEnd", 1)
        (profile / "test.nsi").write_text(script, encoding="utf-8-sig")
        exe = profile / "OptionsFixture.exe"
        subprocess.run([compiler,"/V2","/DVER=test",f"/DOUTPUT={exe}",
                        f"/DICON={root/'desktop/icons/icon.ico'}","test.nsi"],cwd=profile,check=True)
        subprocess.run([exe,"/S"], cwd=profile,check=True,timeout=15,creationflags=subprocess.CREATE_NO_WINDOW)

    def uninstall():
        folder = profile / "LOCALAPPDATA/Programs/Hostia"
        subprocess.run([folder / "Uninstall.exe","/S",f"_?={folder}"],cwd=profile,
                       check=True,timeout=15,creationflags=subprocess.CREATE_NO_WINDOW)
        assert not (folder / "Hostia.exe").exists()

    install()
    assert not link.exists()
    install("Select")
    shortcut = link.read_bytes()
    assert "Hostia.exe".encode("utf-16-le") in shortcut
    install()
    assert link.read_bytes() == shortcut
    install("Unselect")
    assert not link.exists()
    link.write_bytes(b"Personal")
    install()
    assert link.read_bytes() == b"Personal"
    uninstall()
    assert link.read_bytes() == b"Personal"
    link.unlink()
    install("Select")
    assert link.is_file()
    uninstall()
    assert not link.exists()
    print("Setup startup default, opt-in, upgrade, opt-out, collision and uninstall passed")
