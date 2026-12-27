# Hostia

## 1.2.0 in development

Android hosts can include camera subfolders and request a scan. The TV app retains sign-in after a failed Music refresh and clears viewer data on confirmed revocation. Windows and Mac packages now use optimized Rust binaries.

Photos skips folders marked with .nomedia, reports unfinished copies without blocking later photos and avoids rereading unchanged images every minute. Scan now forces a fresh check.

Find an app from the Apps menu on desktop or phone. Open Music directly or choose it as the local owner's startup screen.

TV Music now shows the artist and album alongside the current song when tags are available. Press Menu to focus the timeline, use Left or Right to preview a seek and OK to apply it.

The dashboard rechecks the hub on return to the tab or network. After an outage it reopens the last section for the same signed-in account and fetches fresh content.

Windows Setup can open Hostia at Windows sign-in for the current user. This is opt-in, survives an upgrade and still prompts for protected storage. See Control Centre → Settings → Windows sign-in to pause it or change the installation.

Hostia Cast on the updated TV app shows the remote connection state in Menu. When controls disconnect, playback keeps streaming and the TV stops sending commands until the browser reconnects.

The local owner can start TV or phone setup directly from Home without enabling sharing automatically. The local owner can use Control Centre → Hub check for sharing advice, guest session counts, storage limits and backup status. Troubleshooting opens the relevant offline help topic. Backups can run every six hours to weekly with a choice of 3–30 local automatic copies. Owners can rehearse a restore and keep a separate recovered database on desktop. Control Centre shows live media transfers, hub CPU and memory, and available space on the database drive. Local owners can label, expire or revoke one saved sign-in at a time. Music on desktop and phone now groups tagged songs by artist, album and genre alongside folders. Published downloads remain on 1.1.0.

## 1.1.0

This update includes a newer SQLite and SQLCipher build. Verify your backup before upgrading. Existing accounts keep their storage passphrase and start without a recovery kit.

Music has a folder filter. Cinema explains disconnected drives and conversion. Cast identifies the source type and parties show when reconnecting. Updated esbuild to 0.28.2.

Drive adds one-click transfer retry and clearer sharing labels. Files checks duplicate names. Photos shows batch position, Chat retries on reconnect and Sites identifies the page before publication.

Hub updates distinguish installed Windows Setup from portable ZIPs and show package size and source. Check the SHA-256 before running the unsigned installer.

Security adds password changes and an optional one-use owner recovery kit for an unlocked local hub. Owners can reset other accounts in People. Password changes revoke that account’s sessions. Storage encryption and two-step login remain separate.

Self-host a personal media library, files and backups on Windows, Linux, Docker or Android. Hostia Cinema brings videos, music and watch parties to a browser or Fire TV.

**[Mac preview downloads and setup](https://eddolo.github.io/hostia/#mac)** · macOS 15 or later on Apple silicon or Intel. Move Hostia to Applications and launch it. The menu bar controls the hub and opens the browser dashboard. This preview lacks Apple notarization and database encryption. Use test data. [Illustrated Mac guide](https://eddolo.github.io/hostia/guide.html#mac).

**Personal edition · Hub 1.1.0 · TV 0.1.22 · Cast Remote 0.2.1**

[Website](https://eddolo.github.io/hostia/) · [Hub downloads and checksums](https://github.com/eddolo/hostia/releases/tag/v1.1.0) · [Fire TV APK](https://eddolo.github.io/hostia/tv.apk) · [TV installation and Cast](https://eddolo.github.io/hostia/tv/) · [Offline guide](https://eddolo.github.io/hostia/guide.html)

For Fire TV, enter **eddolo.github.io/hostia/tv.apk** in Downloader. Keep the app installed when updating. The Android hub APK runs a server and is a separate download.

### Windows setup

[Download Windows Setup](https://github.com/eddolo/hostia/releases/download/v1.1.0/Hostia-1.1.0-Setup.exe) · [Verify SHA-256](https://github.com/eddolo/hostia/releases/download/v1.1.0/Hostia-1.1.0-Setup.sha256)

Run Hostia Setup on Windows x64 to install for your account. Launch **Hostia** from Start or the desktop. The server runs in the background. Use the H beside the clock to reopen the dashboard or stop the hub. A protected hub asks for its storage passphrase in a dialog. The original portable 1.0.0 ZIP uses Start Hostia.cmd and keeps a console open.

### Earlier changes in 1.0.0

Before upgrading, verify a backup and keep your original media. Stop the old hub and preserve its data folder or volume. [Release checks and remaining hardware tests](ROADMAP.md). Android host and TV upgrades were tested on emulators. Check Cast timing on your own device.

Hub 1.2 development applies database setup in a single transaction. If schema setup fails, the hub rolls back the incomplete changes before it serves requests. Verify your backup before upgrading.

Home shows the number of transfers waiting for your account. Search Drive across folders you can access. Jump between a Photos album and its Drive folder without changing permissions. Automatic photo backup can include subfolders by request and warns about incomplete copies. Photos in 1.2 development has a continuous gallery, filename search and sorting. Move through a filtered album with arrow keys or a horizontal swipe and close the viewer to return to the grid.

In 1.2 development, preview two-way file sync between a private Drive folder and a chosen browser directory. Copy missing files once or check every minute while open. Conflicts require review, and deletions stay local. See the offline guide for supported types, permission requirements and interrupted copies.

Drive in 1.2 development can send an individual file to a hub account for 15 minutes through 7 days. Both parties can end the transfer. Folder access stays unchanged.

In 1.2 development, refresh linked subtitles during playback on desktop, phone or an updated TV. The hub matches language, region and accessibility suffixes and checks for conflicting releases in the same folder.

In 1.2 development, save ordered playlists per account in Music on desktop or phone. Updated TV builds can browse and play them. Song access follows current folder sharing. See the guide for limits and missing tracks.

TV 0.1.22 adds a Music grid for folders, artists, albums and genres. The hub reads embedded tags locally and shares those labels with authorised library viewers. Cast keeps sending audio over a still picture and switches to the new tab as soon as its first frame is ready. TV 0.1.22 measures the current audio queue during Cast so an earlier burst of sound cannot keep delaying new pictures after it has played. After updating, try Menu → Audio sync → Reset to automatic.

On Windows, closing the dashboard hides it beside the clock. Click the Hostia H to reopen it or right-click to maximise, exit the dashboard alone or stop the matching hub after confirmation. Stop waits for active backup work. Finish transfers first.

Backup creation, verification and restore now check Drive folders and file parts. Missing or misnumbered parts and incorrect lengths fail the check. Valid uploads in progress can still be backed up.

In a browser watch party, skipping ten seconds preserves the current play or pause state while controls refresh.

On the host, open **Control Centre → Settings → Hub updates** to check for a public version and verify a downloaded package locally. Checks are manual by default. Dashboard startup lets the owner choose a landing screen and opt into a daily check at sign-in on this device. Verify a backup before upgrading. Installation and restarts stay under your control.

The Mac preview now explains its unencrypted storage during setup and in Backups. The menu bar app cannot unlock encrypted hubs.

Windows users can run **Restore backup.cmd** from the extracted folder. Linux and Windows also accept `hostia-hub --restore-backup`. Stop the hub, preserve the entire old data folder and use an empty default profile. Select only a trusted completed backup. Confirm the destination and type `RESTORE`. If interrupted, preserve the incomplete folder separately and retry with the original backup. See Help → Recovery before enabling sharing.

On a fresh Android installation choose **Restore encrypted backup** before starting a new hub. Select your encrypted export and enter the original storage phrase. Check the restored accounts and files before sharing again. Existing hubs cannot be overwritten. Keep linked media and off-phone backups separately.

The connected-drive H now appears across the dashboard, Cinema, Music and Help. The dashboard retries interrupted saved sign-ins and identifies both versions when the dashboard and hub differ. Local owners can verify saved snapshots in Control Centre → Backups without stopping the hub. When a scheduled encrypted backup already exists on the second drive, Hostia compares its contents with the local snapshot. A mismatch leaves both files in place. Check both copies before restoring. See **Copy encrypted backups to a second drive** in Help.

### What changed

- Viewer invitations now default to single-use instant sign-in. Share the QR or link privately. It expires after five minutes.
- Cast a Windows browser window or a single Chrome or Edge tab. Switch sources, check the preview and adjust audio sync from the TV remote.
- [Cast Remote](https://github.com/eddolo/hostia/releases/download/v1.1.0/Hostia-Cast-Remote.zip) adds optional playback controls and a page pointer. For pages that ignore scripted input, the separate [Browser Input](https://eddolo.github.io/hostia/browser-input.html) extension uses Chromium debugging permission. Only use it on a trusted page. Install one extension at a time.

### Cinema setup

Compatible playback can automatically prepare a cached MP4 for unsupported linked files on Windows or Linux with FFmpeg. Enable it in Cinema → More → Manage video folder. See the guide for storage limits and supported inputs.

Control Centre → Settings lets the local owner set independent timers for sign-in and sharing. Both default to Never. Temporary internet windows and guest sign-in rules still apply.

On Android servers, Import video or song makes an app-private copy outside hub encryption and backups. Keep originals. Put videos inside the linked Cinema folder or its subfolders. For music create a Music subfolder directly inside that folder and add MP3, M4A, AAC, FLAC, Ogg, Opus or WAV tracks there. Albums can be nested inside Music. This audio-only folder shares the same audience as the videos. Check it before upgrading. Refresh Cinema and open Music. Drive and Shared Files are separate. Copy wanted titles into the linked folder yourself. No originals are moved or deleted.

An owner may explicitly extend a single paired LAN viewer session until it ends. Revoke it from Guest activity.

Hostia Together adds synchronized watch parties, private room codes, TV chat, reactions, QR phone controls and optional direct browser calls. TV gains a featured backdrop and folder browsing.

TV 0.1.8 adds per-video picture shape, automatic folder subtitles, track selection and one-time HTTPS captions. It loads stills while browsing and adds Playback settings, Previous, Next and optional eight-second autoplay.

Paired TVs can open More → Cast and wait for the owner to select the TV in Cinema → More → Hostia Cast. No extra Cast code is needed. In the Windows desktop app, Share browser window mirrors a selected window with optional system audio (other apps may be heard) and follows tab changes on the PC. All visible window contents are shared. Change window keeps the same TV. In Chrome or Edge, Choose tab mirrors a Chrome or Edge tab with optional audio. Click Share in the browser. Check the preview and use Change tab to switch without reconnecting. Cancelling leaves the previous tab live. Start TV browser runs a separate, silent Edge or Chrome session on the Windows x64 hub. Keep the whole Windows package together and leave the owner panel open. The PC reports its sending rate for new frames, up to 60 fps. The TV may display fewer. For optional playback and scrolling load the Cast-Remote folder as an unpacked extension in Chrome or Edge. Select Allow TV playback controls during mirroring, then click Hostia Cast Remote on the intended page within 90 seconds. Reload the unpacked extension after upgrades. Choose Playback only or Page pointer on the video page. Pointer mode allows the TV to click as you on that page. Hold OK for options. Reload Cast Remote 0.2.1 to scroll nested panels and reach supported embedded videos. On TV choose Menu → Audio sync for fine adjustment. Confirm connection on the PC. If the extension disconnects or the invitation expires the checkbox clears. Other pages stay outside its controls. See the guide for limitations.

Windows release builds install pinned dependencies under tools/browser. The TV-Browser folder contains Node.js and Playwright Core with their own licenses. A system installation of Edge or Chrome is required for interactive browsing.

**Free for personal, noncommercial use.** Business use requires a separate written license. [Read the terms](LICENSE).
**A private hub for files, photos, chat and backups.** Run Hostia on a PC, a Linux machine or a spare Android phone. Sign in from a browser. Your hub stores your data and checks login codes locally.

[Website](https://eddolo.github.io/hostia/) · [Releases](https://github.com/eddolo/hostia/releases) · [Guide](https://eddolo.github.io/hostia/guide.html) · [Report a bug](https://github.com/eddolo/hostia/issues/new/choose) · [Security](SECURITY.md)

![Hostia dashboard with demonstration data](docs/dashboard.png)

> **Personal edition.** Start with test files and keep independent backups. Hostia has not had an independent security audit. Leave internet sharing off while evaluating it.

## Run your first hub

| Platform | Start here |
| --- | --- |
| Windows x64 | Run Setup, then open Hostia. For encryption from the first launch, deselect Launch Hostia and run `Protect Hostia.cmd` from the installation folder first. The original ZIP uses `Start Hardened.cmd` or `Start Hostia.cmd` and keeps a console open. The dashboard uses WebView2. |
| Linux x86-64 or ARM64 | Extract the matching archive on a compatible Ubuntu 24.04 system. Run `./hostia-hub --protect` for encryption, then `./hostia-hub`. |
| Docker on Linux amd64 | Run `docker load -i Hostia-1.1.0-Docker-amd64.tar.gz`. Save the supplied Compose file as `compose.yaml`. Run `docker compose run --rm hub --protect` for encryption and then `docker compose run --rm hub`. Preserve the named volume. |
| Android 7+ | Verify the APK, install it and create a storage phrase. Tap **Start hub** and **Open dashboard** on the phone. This is a separately signed preview. |

1. Open http://127.0.0.1:47831 on the host. Use **Open dashboard** for first setup on Android. Choose a hub name and create the owner.
2. In **Drive**, create a private folder, upload a test file and check a downloaded copy.
3. In **Security**, configure an authenticator and save your recovery codes. Make a snapshot in **Backups** and copy it off the host.
4. To share, create a member or viewer under **People**. Use **Connect** and verify the HTTPS certificate fingerprint with the owner before signing in.

## Remember this PC

In the Windows desktop app or a browser on the hub PC, choose Stay signed in on this PC when signing in as owner. Set Settings → Sign me out to Never. Anyone using that app or browser profile on the unlocked computer can enter the dashboard. Sign out to forget this profile. Settings → Forget all saved owner sign-ins clears saved access on all profiles and ends other local owner sessions.

## Phone sign-in

Instant access is the default for Viewer invitations in Browser pairing. Opening the QR or private link signs in the first browser as that Viewer. The link expires after five minutes or one use. Choose Password required for manual codes, Members and two-step accounts. Existing manual pairing and TV approval remain separate.

## Hostia TV 0.1.22

Home scrolls continuously from Continue watching into All videos. Look for the mint H formed by two upright drives. TV Music keeps playback in the right column. Choose Queue to see the play order. Select the list-plus icon to play a song next.

Cinema Home and Details share a wide layout on desktop and TV. The mint underline marks Home even when you move to the videos. Open Details for Watchlist and nearby episodes. On a narrow screen, controls wrap to leave room for touch.

[Download the Fire TV APK](https://eddolo.github.io/hostia/tv.apk) · [Installation and troubleshooting](https://eddolo.github.io/hostia/tv/)

Use Downloader by AFTVnews on an Android-based Fire TV Stick. Type https://eddolo.github.io/hostia/tv.apk and install or update in place. The Android hub APK is a separate server application. Vega OS is unsupported.

Cinema Home has a featured title and vertical grids. Open Music for a persistent player, generated sleeves, folder filters, likes and shuffle. On the web use Play next to reorder the queue. Open Details for other videos in the folder. More includes optional silent motion previews, Cast, Updates and Sign out. Tap Left or Right to skip ten seconds, or hold and release to seek faster. Back hides the time bar before leaving playback. Back on Home backgrounds the app.

Start Network sharing with pairing enabled. In Cinema → More, link a dedicated folder and share it with a Viewer. On TV enter the hub address or select Find hubs while Network → Nearby discovery → Show for 10 minutes is active. Verify the entire fingerprint with the owner. Select Request access. Check the six digits on the owner dashboard against the TV, choose the same Viewer and press Approve TV. Deny unexpected requests. No typing or phone required for approval.

On a private phone, sign in once as the paired Viewer in a normal browser. On the PC open Network → Guest activity, find that phone with exactly one active session and select Allow TV approvals → Allow this phone. Scan the TV QR with that same browser. Verify the hub address, certificate and matching six digits and choose Approve TV. The phone can grant only its viewer’s Cinema and Music access. It gets no admin privileges. Stop TV approvals disables future requests. Revoke previously approved TVs separately. This permission ends at sign-out, expiry or hub restart.

The TV build includes SHA-256 pinned ZXing Core 3.5.3 for QR generation and its Apache 2.0 license.

Hub 0.41.0 watches linked directories for changes. TV Refresh asks for a scan, and the library checks for updates while browsing. Stay signed in optionally restores a valid session on the paired TV. The owner can select Remember for 30 days under Guest activity to let that LAN viewer reconnect after a hub restart. Manual Stop sharing ends this access.

TV adapts its in-memory buffer to the bitrate, transfer speed and app heap, shows a live timeline with Up and opens a cover and details page for each title. On supported files the TV can generate a temporary still when no artwork was assigned.

Fire OS 7 and Android 7–9 use bundled Conscrypt for hub TLS 1.3. The build downloads a SHA-256 pinned Conscrypt Android 2.10.0 AAR from Maven Central. Its license is included in the APK.

On launch, TV checks the GitHub Pages APK once per day after a successful check. Check for updates on Connect or Sign in, or More > Updates on Home, checks immediately. Update Hostia TV opens the system installer for a newer build signed with the same key. Upgrade 0.1.0 in place with Downloader first. Keep the signing key and increment versionCode for each release.

The separate native Android TV / Fire OS client in tv connects to a shared Hostia hub. Verify the fingerprint, then sign in with a Viewer or Member account. See Help → Hostia TV for remote controls and troubleshooting. This is a local preview. Vega OS requires a different build.

For a signed TV build on Windows, use the Android 35 SDK, build tools 35.0.1, JDK 17 and a signing keystore. After building the guide, set ANDROID_HOME and HOSTIA_STORE_PASS and run `python tools/tv.py <keystore> <destination.apk>`. Keep the key outside this repository.

## Find your way around

Sign in to open Home. Switch with Apps, use Security for your account and open Control Centre for local owner tools. My hubs saves nicknames and HTTPS IP addresses on this device for the current site. Other hubs open separately with their own sign-in. Use Open once on shared devices.

## What you can do

- **Cinema** opens a full-window home with a featured title, vertical grids and keyboard navigation. Add shared descriptions and optionally enable episode autoplay per account. Cinema streams videos from the linked folder. Search, seek and resume on another device using the same account. Title covers are automatic. The hub owner can use a video frame or upload artwork and add a custom title. Browser codec support varies. Use names like `Coast.S01E02.mp4` to detect series. Save videos to a private watchlist and load matching SRT or VTT captions. For optional offline conversion with a local FFmpeg, run `./hostia-hub --convert "Coast.mov" "Coast.webm"` on Linux or `.\hostia-hub.exe --convert "Coast.mov" "Coast.webm"` in Windows PowerShell.

- **Drive and Photos** support private folders, selected recipients, a recycle bin and resumable uploads. The separate **Files** space is visible to every signed-in account.
- **Android camera backup** copies supported photos from a selected folder into the phone hub while the server is running. Keep another backup off the phone.
- **Chat and Sites** provide rooms, direct messages and self-contained HTML pages. Chat is not end-to-end encrypted. Sites run in the browser with scripts off by default.
- **Backups** include manual and daily snapshots. Manual desktop launches can copy encrypted snapshots to another drive.
- **Connectivity** starts on loopback. LAN and direct access require explicit setup. Direct internet use depends on network reachability. Hostia supplies no relay or managed tunnel.

![Drive on a narrow screen](docs/drive.png)

## Link an existing video library

Sign in as local owner and open Cinema → More → Link a video folder. Choose a folder on Windows or enter a server path on Linux. Docker needs a read-only bind mount. Use Manage video folder to share with one account, change folders or disconnect. Changes persist immediately. Keep separate backups of your videos. See Help for permissions and recovery.

## Before upgrading

Stop the old hub and save a full copy of its data folder or volume. Keep the original until you verify the upgrade. Use **Help** or open the standalone guide offline. See [release history](CHANGELOG.md).

## Build and contribute

See [CONTRIBUTING.md](CONTRIBUTING.md) for prerequisites, tests and guide checks. Use only synthetic data in reports. Report security problems privately.

## License

This edition is distributed under the [Hostia Personal Use License 1.0](LICENSE). You may run a private home hub for family and friends for free. Internal business use, resale and paid hosting require a separate written license. For commercial licensing, contact [the maintainer](https://github.com/eddolo). Third-party components retain their own licenses. See [storage notices](STORAGE-NOTICES.txt) and the notices bundled with each package.
