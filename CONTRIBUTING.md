# Contributing

Use a branch and describe your tests in the pull request. Keep examples synthetic. Check SECURITY.md before filing a public report. Review the [Hostia Personal Use License](LICENSE) before contributing. Discuss licensing with the maintainer before submitting code for inclusion in personal and commercial releases.

## Local build

Use Node.js 22, npm, Python 3, Rust 1.91 or later, C/C++ tools, make and Perl. On Ubuntu 24.04 install build-essential, pkg-config, Perl and Python 3. On Windows use MSVC Rust, Visual Studio C++ Build Tools, the Windows SDK, native Perl, Python on PATH and WebView2. Keep port 47831 free. Test in a disposable account without Hostia environment overrides.

```sh
npm ci
npm run build
cargo test --locked
cargo build --locked
python3 tests/backups.py
python3 tests/drive.py
```

Use python instead of python3 on Windows. Build the Windows dashboard with `cargo build --locked --manifest-path desktop/Cargo.toml`. Both programs embed the web interface. The Linux package script requires Docker Engine. Run `sh tools/linux.sh` after the UI build. See [mobile and ARM builds](tools/MOBILE-BUILD.md) for cross-compilation and signing.

## Changes

Follow AGENTS.md. Update guide/content.html whenever behavior changes, review it, then run `npm run guide:review` and commit guide/review.json. Check desktop and narrow layouts, offline guide search and recovery instructions. Keep signing material outside the source tree. On Windows run `npm run release`. Test upgrades and fresh encrypted and unencrypted profiles.

## Publishing the hub update listing

After public packages and SHA-256 files are available, run the generator from the repository root. For example, the original listing used the following command.

```
python tools/update-feed.py 0.54.0 0.54.0 --checksums Hostia-checksums-v054.txt
```

Use the public hub version first and the Mac preview version second. The two releases can advance independently. The generator downloads the Windows, Linux, Android, Docker and Mac files anonymously, checks the published digests and writes `docs/updates.json` only after all checks pass. Never advertise a candidate before publication. Review the diff, deploy via Pages, then check from the preceding package in Control Centre → Settings. Verify a downloaded file and rehearse the upgrade on a disposable profile. The listing checks file integrity and is not a signing mechanism.
