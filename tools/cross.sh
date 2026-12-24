#!/bin/bash
set -eu
for target in "$@"; do
  case "$target" in
    aarch64-unknown-linux-gnu) cc=aarch64-linux-gnu-gcc; ar=aarch64-linux-gnu-ar;;
    aarch64-linux-android|x86_64-linux-android|armv7-linux-androideabi)
      cc=${target/armv7-/armv7a-}24-clang; ar=llvm-ar
      ;;
    *) exit 1;;
  esac
  key=${target//-/_}
  export "CC_$key=$cc" "AR_$key=$ar" "CARGO_TARGET_${key^^}_LINKER=$cc"
  if [[ $target == *android* ]]; then
    export "CARGO_TARGET_${key^^}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
  fi
  cargo build --locked --release --target "$target" -j 5
done
