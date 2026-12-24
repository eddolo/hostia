# Hostia

**Free for personal, noncommercial use.** Business use requires a separate written license. [Read the terms](LICENSE).
**A private hub for files, photos, chat and backups.** Run Hostia on a PC, a Linux machine or a spare Android phone. Sign in from a browser. Your hub stores your data and checks login codes locally.

[Website](https://eddolo.github.io/hostia/) · [Public alpha releases](https://github.com/eddolo/hostia/releases) · [Guide](https://eddolo.github.io/hostia/guide.html) · [Report a bug](https://github.com/eddolo/hostia/issues/new/choose) · [Security](SECURITY.md)

![Hostia dashboard with demonstration data](docs/dashboard.png)

> **Public alpha.** Start with test files and keep independent backups. Hostia has not had an independent security audit. Leave internet sharing off while evaluating it.

## Run your first hub

| Platform | Start here |
| --- | --- |
| Windows x64 | Extract the ZIP. For encryption, run `Protect Hostia.cmd` first. Use `Start Hardened.cmd` or `Start Hostia.cmd`. Keep the console open. The dashboard uses WebView2. |
| Linux x86-64 or ARM64 | Extract the matching archive on a compatible Ubuntu 24.04 system. Run `./hostia-hub --protect` for encryption, then `./hostia-hub`. |
| Docker on Linux amd64 | Run `docker load -i Hostia-0.30.0-Docker-amd64.tar.gz`. Save the supplied Compose file as `compose.yaml`. Run `docker compose run --rm hub --protect` for encryption and then `docker compose run --rm hub`. Preserve the named volume. |
| Android 7+ | Verify the APK, install it and create a storage phrase. Tap **Start hub** and **Open dashboard** on the phone. This is a separately signed preview. |

1. Open http://127.0.0.1:47831 on the host. Use **Open dashboard** for first setup on Android. Choose a hub name and create the owner.
2. In **Drive**, create a private folder, upload a test file and check a downloaded copy.
3. In **Security**, configure an authenticator and save your recovery codes. Make a snapshot in **Backups** and copy it off the host.
4. To share, create a member or viewer under **People**. Use **Connect** and verify the HTTPS certificate fingerprint with the owner before signing in.

## What you can do

- **Drive and Photos** support private folders, selected recipients, a recycle bin and resumable uploads. The separate **Files** space is visible to every signed-in account.
- **Android camera backup** copies supported photos from a selected folder into the phone hub while the server is running. Keep another backup off the phone.
- **Chat and Sites** provide rooms, direct messages and self-contained HTML pages. Chat is not end-to-end encrypted. Sites run in the browser with scripts off by default.
- **Backups** include manual and daily snapshots. Manual desktop launches can copy encrypted snapshots to another drive.
- **Connectivity** starts on loopback. LAN and direct access require explicit setup. Direct internet use depends on network reachability. Hostia supplies no relay or managed tunnel.

![Drive on a narrow screen](docs/drive.png)

## Before upgrading

Stop the old hub and save a full copy of its data folder or volume. Keep the original until you verify the upgrade. Use **Help** or open the standalone guide offline. See [release history](CHANGELOG.md).

## Build and contribute

See [CONTRIBUTING.md](CONTRIBUTING.md) for prerequisites, tests and guide checks. Use only synthetic data in reports. Report security problems privately.

## License

This edition is distributed under the [Hostia Personal Use License 1.0](LICENSE). You may run a private home hub for family and friends for free. Internal business use, resale and paid hosting require a separate written license. For commercial licensing, contact [the maintainer](https://github.com/eddolo). Third-party components retain their own licenses. See [storage notices](STORAGE-NOTICES.txt) and the notices bundled with each package.
