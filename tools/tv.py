"""Assemble a signed APK for the standalone TV client."""
import os,sys,subprocess as sp,tempfile,zipfile,shutil
from pathlib import Path
root=Path(__file__).resolve().parent.parent
os.chdir(root)
sdk=Path(os.environ['ANDROID_HOME'])
tools=sdk/'build-tools/35.0.1'
jar=sdk/'platforms/android-35/android.jar'
src=root/'tv'
keystore,out=map(lambda x:Path(x).resolve(),sys.argv[1:])
def run(*args):
    sp.run(list(map(str,args)),check=True)
run("node","tools/guide.mjs")
with tempfile.TemporaryDirectory() as tmp:
    t=Path(tmp)
    import hashlib, urllib.request
    aar=t/'conscrypt.aar'
    urllib.request.urlretrieve('https://repo.maven.apache.org/maven2/org/conscrypt/conscrypt-android/2.10.0/conscrypt-android-2.10.0.aar',aar)
    if hashlib.sha256(aar.read_bytes()).hexdigest()!='ac0f6c1b6ae6625603b8f68bb1dd5b9120115d97f2428e98679bf97c3e520551':
        raise ValueError("Unexpected Conscrypt archive")
    qr=t/'zxing-core.jar'
    urllib.request.urlretrieve('https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar',qr)
    if hashlib.sha256(qr.read_bytes()).hexdigest()!='8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82':
        raise ValueError("Unexpected ZXing archive")
    provider=t/'conscrypt.jar'
    with zipfile.ZipFile(aar) as lib:
        provider.write_bytes(lib.read('classes.jar'))
    classes=t/'classes'
    classes.mkdir()
    (t/'gen').mkdir()
    assets=t/'assets'
    assets.mkdir()
    for f in ['LICENSE','dist/Hostia-Guide.html','tv/Conscrypt-LICENSE.txt','tv/ZXing-LICENSE.txt']:
        shutil.copy(f,assets)
    run(tools/'aapt2.exe','compile','--dir',src/'res','-o',t/'res.zip')
    run(tools/'aapt2.exe','link','-I',jar,'--manifest',src/'AndroidManifest.xml','-A',assets,'--java',t/'gen','-o',t/'app.apk',t/'res.zip')
    run('javac','-encoding','UTF-8','-source','8','-target','8','-classpath',os.pathsep.join(map(str,[jar,provider,qr])),'-d',classes,*src.glob('*.java'),*(t/'gen').rglob('*.java'))
    run('jar','cf',t/'classes.jar','-C',classes,'.')
    run('java','-cp',tools/'lib/d8.jar','com.android.tools.r8.D8','--min-api','24','--lib',jar,'--output',t,t/'classes.jar',provider,qr)
    with zipfile.ZipFile(t/'app.apk','a',zipfile.ZIP_DEFLATED) as z:
        z.write(t/'classes.dex','classes.dex')
        with zipfile.ZipFile(aar) as lib:
            for abi in ('armeabi-v7a','arm64-v8a','x86','x86_64'):
                so=abi+'/libconscrypt_jni.so'
                z.writestr('lib/'+so,lib.read('jni/'+so))
    run(tools/'zipalign.exe','-f','4',t/'app.apk',t/'aligned.apk')
    signer=['java','-jar',tools/'lib/apksigner.jar']
    run(*signer,'sign','--ks',keystore,'--ks-pass','env:HOSTIA_STORE_PASS','--out',out,t/'aligned.apk')
    run(*signer,'verify','--print-certs',out)
