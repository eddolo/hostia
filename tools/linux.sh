#!/bin/sh
# Run from the repository root after npm ci && npm run build.
set -eu
TOOLS_DIR=$(dirname "$0")
version=$(grep '^version=' Cargo.toml | cut -d '"' -f 2)
test -n "$version"
case "$(uname -m)" in
  x86_64) arch=x86_64 ;;
  aarch64) arch=arm64 ;;
  *) echo "Unsupported Linux CPU" >&2; exit 1 ;;
esac
grep -Fq "image: hostia-hub:$version" compose.yaml
cargo test --locked --release
cargo build --locked --release
HOSTIA_TEST_RELEASE=1 python3 tests/backups.py
mkdir -p releases
dir=$(mktemp -d)
name=Hostia-$version-Linux-$arch
mkdir "$dir/$name"
cp target/release/hostia-hub dist/Hostia-Guide.html README.md LICENSE hostia.service hostia-isolation.conf hostia-isolated.sh Dockerfile compose.yaml STORAGE-NOTICES.txt "$dir/$name/"
python3 "$TOOLS_DIR/notices.py"
cp portable/QR-NOTICES.txt "$dir/$name/"
strip "$dir/$name/hostia-hub"
tar -C "$dir" -czf "releases/$name.tar.gz" "$name"
if [ "$arch" = arm64 ]; then exit 0; fi
docker build -t "hostia-hub:$version" "$dir/$name"
docker save -o "$dir/image.tar" "hostia-hub:$version"
gzip -c "$dir/image.tar" > "releases/Hostia-$version-Docker-amd64.tar.gz"
printf 'Build directory %s\n' "$dir"
