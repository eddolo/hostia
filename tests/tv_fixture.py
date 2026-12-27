"""Build the disposable Windows TV test hub in an isolated directory.

Run npm run build first. This script never starts the binary. Only the
loopback dashboard port and the ignored test's lifetime are different.
"""
import argparse
from pathlib import Path
import json
import os
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def build(out, cache):
    if os.name != "nt":
        raise RuntimeError("This fixture runner currently requires Windows")
    if out.exists() or ROOT in out.parents:
        raise ValueError("Choose a new fixture directory outside the repository")
    if ROOT in cache.parents or cache == ROOT:
        raise ValueError("Use a separate Cargo target directory outside the repository")
    with tempfile.TemporaryDirectory(prefix="tv-src-") as tmp:
        root = Path(tmp)
        for f in ("Cargo.lock", "Cargo.toml", "LICENSE"):
            shutil.copyfile(ROOT/f, root/f)
        shutil.copytree(ROOT/"src", root/"src")
        (root/"dist").mkdir()
        for f in ("index.html", "app.js", "app.css"):
            shutil.copyfile(ROOT/"dist"/f, root/"dist"/f)
        main = root/"src/main.rs"
        code = main.read_text(encoding="utf8")
        if code.count("127.0.0.1:47831") != 2:
            raise RuntimeError("Review dashboard address and origin")
        main.write_text(code.replace("127.0.0.1:47831","127.0.0.1:49231"),encoding="utf8")
        network = root/"src/network.rs"
        code = network.read_text(encoding="utf8")
        before = "let timeout=if tv{900}else{120};"
        after = ('let timeout=if tv && std::env::var_os("HOSTIA_TEST_TV_SOAK").is_some()'
                 '{7200}else if tv{900}else{120};')
        if code.count(before) != 1:
            raise RuntimeError("Review test timeout")
        network.write_text(code.replace(before,after),encoding="utf8")
        result = subprocess.run(["cargo","test","--locked","--no-run","--message-format=json",
                                 "--target-dir",cache,"-j","2"],check=False,cwd=root,
                                stdout=subprocess.PIPE,creationflags=subprocess.CREATE_NO_WINDOW)
        binaries = []
        for row in result.stdout.splitlines():
            obj = json.loads(row)
            if obj.get("reason")=="compiler-message" and obj["message"]["level"]=="error":
                print(obj["message"]["rendered"])
            if (obj.get("reason")=="compiler-artifact" and obj.get("executable")
                    and "bin" in obj["target"]["kind"] and obj["profile"]["test"]):
                binaries.append(Path(obj["executable"]))
        result.check_returncode()
        exe, = binaries
        out.mkdir(parents=True, exist_ok=False)
        print(shutil.copyfile(exe,out/exe.name))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out",type=Path,required=True)
    parser.add_argument("--target-dir",type=Path,required=True,help="dedicated Cargo test cache")
    args=parser.parse_args()
    build(args.out.resolve(),args.target_dir.resolve())
