#!/bin/bash
set -euo pipefail
app="dist/Hostia.app"
bin="$app/Contents/MacOS"
res="$app/Contents/Resources"
mkdir -p "$bin" "$res" dist/Hostia.iconset releases
swiftc -swift-version 5 -O -framework AppKit mac/Hostia.swift -o "$bin/Hostia"
cargo build --locked --release
cp target/release/hostia-hub "$bin/"
strip -x "$bin/hostia-hub"
python3 tools/notices.py
cp LICENSE dist/Hostia-Guide.html portable/QR-NOTICES.txt "$res/"
for n in 16 32 128 256 512; do
    sips -z "$n" "$n" mac/icon.png --out "dist/Hostia.iconset/icon_${n}x${n}.png" >/dev/null
    sips -z "$((n*2))" "$((n*2))" mac/icon.png --out "dist/Hostia.iconset/icon_${n}x${n}@2x.png" >/dev/null
done
iconutil -c icns dist/Hostia.iconset -o "$res/Hostia.icns"
version=$(node -p "require('./desktop/tauri.conf.json').version")
cat > "$app/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<plist version="1.0"><dict>
<key>CFBundleIdentifier</key><string>local.hostia.mac</string>
<key>CFBundleName</key><string>Hostia</string>
<key>CFBundleExecutable</key><string>Hostia</string>
<key>CFBundleIconFile</key><string>Hostia</string>
<key>CFBundlePackageType</key><string>APPL</string>
<key>CFBundleVersion</key><string>$version</string>
<key>CFBundleShortVersionString</key><string>$version</string>
<key>LSUIElement</key><true/>
<key>LSMinimumSystemVersion</key><string>15.0</string>
<key>NSLocalNetworkUsageDescription</key><string>Share your hub with devices you choose on the local network.</string>
</dict></plist>
EOF
plutil -lint "$app/Contents/Info.plist"
codesign --force --sign - "$bin/hostia-hub"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
arch=$(uname -m)
lipo "$bin/Hostia" -verify_arch "$arch"
lipo "$bin/hostia-hub" -verify_arch "$arch"
python3 - <<'PY'
import subprocess, tempfile, os, urllib.request, json, plistlib
from pathlib import Path
version=plistlib.loads(Path('dist/Hostia.app/Contents/Info.plist').read_bytes())['CFBundleShortVersionString']
with tempfile.TemporaryDirectory() as d:
 env={k:v for k,v in os.environ.items() if not k.upper().startswith('HOSTIA_')}
 env.update(XDG_DATA_HOME=d,HOME=d)
 p=subprocess.Popen(['dist/Hostia.app/Contents/MacOS/hostia-hub'],env=env,stdout=subprocess.PIPE)
 try:
  assert b'Hostia running at' in p.stdout.readline()
  assert json.load(urllib.request.urlopen("http://127.0.0.1:47831/api/status",timeout=5))['version']==version
 finally:
  p.terminate()
  p.wait(timeout=10)
PY
ditto -c -k --keepParent "$app" "releases/Hostia-macOS-$arch.zip"
