"""Assemble a signed APK from stripped Rust executables in ABI directories."""
import os,sys,subprocess as sp,tempfile,zipfile,shutil
from pathlib import Path
root=Path(__file__).resolve().parent.parent
os.chdir(root)
sdk=Path(os.environ['ANDROID_HOME'])
tools=sdk/'build-tools/35.0.1'
jar=sdk/'platforms/android-35/android.jar'
src=root/'android'
libs,keystore,out=map(lambda x:Path(x).resolve(),sys.argv[1:])
def run(*args):
    sp.run(list(map(str,args)),check=True)
with tempfile.TemporaryDirectory() as tmp:
    t=Path(tmp)
    classes=t/'classes'
    classes.mkdir()
    (t/'gen').mkdir()
    assets=t/'assets'
    assets.mkdir()
    for f in ['LICENSE','dist/Hostia-Guide.html','portable/QR-NOTICES.txt','STORAGE-NOTICES.txt']:
        shutil.copy(f,assets)
    run(tools/'aapt2.exe','compile','--dir',src/'res','-o',t/'res.zip')
    run(tools/'aapt2.exe','link','-I',jar,'--manifest',src/'AndroidManifest.xml','-A',assets,'--java',t/'gen','-o',t/'app.apk',t/'res.zip')
    run('javac','-encoding','UTF-8','-source','8','-target','8','-classpath',jar,'-d',classes,*src.glob('*.java'),*(t/'gen').rglob('*.java'))
    run('jar','cf',t/'classes.jar','-C',classes,'.')
    run('java','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--min-api','24','--lib',jar,'--output',t,t/'classes.jar')
    with zipfile.ZipFile(t/'app.apk','a',zipfile.ZIP_DEFLATED) as z:
        z.write(t/'classes.dex','classes.dex')
        for abi in ['x86_64','arm64-v8a','armeabi-v7a']:
            if os.environ.get('HOSTIA_EMULATOR_ONLY') and abi!='x86_64':continue
            z.write(libs/abi/'libhostia.so','lib/'+abi+'/libhostia.so')
    run(tools/'zipalign.exe','-f','4',t/'app.apk',t/'aligned.apk')
    signer=['java','-jar',tools/'lib/apksigner.jar']
    run(*signer,'sign','--ks',keystore,'--ks-pass','env:HOSTIA_STORE_PASS','--out',out,t/'aligned.apk')
    run(*signer,'verify','--print-certs',out)
