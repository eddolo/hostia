"""Build GitHub Pages update metadata only from verified public downloads."""
import argparse
import hashlib
import json
from pathlib import Path
import re
from urllib.request import urlopen

def version(s):
    if not re.fullmatch(r'(?:0|[1-9][0-9]{0,4})(?:\.(?:0|[1-9][0-9]{0,4})){2}',s):
        raise argparse.ArgumentTypeError("Use a numeric release version")
    return s

def download(tag,name,limit):
    url=f'https://github.com/eddolo/hostia/releases/download/v{tag}/{name}'
    with urlopen(url,timeout=90) as response:
        data=response.read(limit+1)
    if not data or len(data)>limit:
        raise ValueError(name)
    return data

def release(tag,checksum,packages):
    lines=download(tag,checksum,16384).decode('utf-8-sig').splitlines()
    hashes={}
    for line in lines:
        digest,name=line.split()
        if name in hashes or not re.fullmatch('[0-9a-f]{64}',digest):
            raise ValueError(line)
        hashes[name]=digest
    files={}
    for target,name in packages.items():
        data=download(tag,name,128*1024*1024)
        digest=hashlib.sha256(data).hexdigest()
        if digest!=hashes[name]:
            raise ValueError(f"Checksum mismatch for {name}")
        files[target]={"bytes":len(data),"sha256":digest}
        print("Verified",name,len(data),flush=True)
    return files

if __name__=="__main__":
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("hub",type=version)
    parser.add_argument("mac",type=version)
    parser.add_argument("--checksums",required=True)
    args=parser.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9_.-]+\.txt',args.checksums):
        parser.error("Expected a checksum filename")
    v=args.hub
    files=release(v,args.checksums,{
        "setup":f"Hostia-{v}-Setup.exe",
        "windows":f"Hostia-{v}-Windows.zip",
        "linux":f"Hostia-{v}-Linux-x86_64.tar.gz",
        "arm":f"Hostia-{v}-Linux-arm64.tar.gz",
        "android":f"Hostia-{v}.apk",
        "docker":f"Hostia-{v}-Docker-amd64.tar.gz",
        "compose":f"compose-{v}.yaml",
    })
    files.update(release(args.mac+'-mac-preview','Hostia-macOS.sha256',{
        "apple":"Hostia-macOS-arm64.zip","intel":"Hostia-macOS-x86_64.zip"
    }))
    out=Path(__file__).resolve().parents[1]/"docs"/"updates.json"
    record={"schema":1,"hub":v,"mac":args.mac,"files":files}
    if out.exists():
        old=json.loads(out.read_text())
        for key in ["hub","mac"]:
            if list(map(int,record[key].split('.')))<list(map(int,old[key].split('.'))):
                raise ValueError(f"Refusing to downgrade {key}")
    out.write_text(json.dumps(record,indent=2)+'\n',encoding='utf8',newline='\n')

