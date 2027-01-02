# Release history

**2.0.8 · Cinema** — Keep the browser list readable and playback switches dark inside the owner dashboard. Hide the empty library prompt in More while scanning.

**2.0.7 · Cinema** — Redesigned More with a source picker, TV status, a shortcut to Sharing settings and separate playback and folder controls. Fixed narrow columns and clipped browser selection.

**2.0.6 · Windows Cast** — In Cinema → More → Hostia Cast, choose Chrome or Edge and select **Choose tab** beside a ready TV. The browser opens a Cast-only page with audio, Change tab and Stop casting. No second owner login is needed. Window sharing remains available.


## TV 0.9.6 preview

- Cinema → More groups Cast, playback and device controls to match the desktop. Autoplay and motion previews switch in place with visible remote focus.
- Cast shows separate tab and window instructions. Source selection stays on the PC. The hub remains at 2.0.8.

## TV 0.9.5 preview · Reconnect after sleep

- If the hub is unavailable when you open a remembered profile, the TV now shows when it will retry. A pending attempt resumes when you return to Hostia after sleep or pressing Home.
- Moving around the form or editing the address stops automatic retries. Choose Connect to try again. Temporary links and revoked sessions still require a new sign-in.

## TV 0.9.4 preview · Music playback and library status

- Release Menu in a Music category to focus the search field. The remote finishes the button press before the field opens.
- Pause while a song loads and it stays paused. Press Play to start the same stream. Play, Pause, Play/Pause, Next and Previous work in Music even with the folder browser, search or queue open.
- Check Music or More to see whether the linked folder is scanning, offline or missing some files. Returning media keeps its place in the recent video list after a drive disconnects.
- Install over the existing TV app through More → Updates. The hub stays on 2.0.5.

## TV 0.9.3 preview · Music library navigation

- A solid mint highlight shows where the remote is. An underline marks the open category. Moving to the tabs or search removes the outline from the last card.
- Press Up from the first row to reach the current tab. Press OK to switch and stay on that tab, then Down to browse. Each category keeps its search and position. Empty results leave search and the other tabs accessible.
- Install over the previous TV app. No hub upgrade is required for this change.

## 2.0.5 · TV 0.9.2 preview

- Open More → Watch party on TV to pick a film or enter a ten-digit invite. The hub checks access and finds the film. The host chooses when to start.
- Press Down during a party for live chat, reactions and a private phone QR. The host can manage guest playback controls and calls.
- Remove from Continue watching now sits beside Resume in TV Details. Confirm Remove to clear the saved time for your account. Back cancels.
- TV and web Cinema show progress for compatible playback. Back leaves an active conversion running. The starting session or local owner can stop the copy for everyone waiting. The original stays unchanged.

## TV 0.9.1 preview

- The selected top tab keeps the remote highlight after OK. Down enters the page and Up from the first movie row returns to the active tab.
- Remove an unfinished title from Home or press Menu (☰) on its cover and confirm Remove. Back cancels. The saved time resets for this viewer and the video stays in the library.
- Added a [Cast audio timing check](https://eddolo.github.io/hostia/tv/#cast-sync) to the TV page.

## TV 0.9.0 preview

- Keep separate profiles for up to eight viewers or hubs. Update in place to keep a valid remembered viewer. Temporary links remain session-only.
- Home remembers the selected tile, adds newly seen videos and offers grid sizes and sorting. Music remembers the highlighted track and action, with multi-word search across tags and folders.
- Press Menu to scrub a video. Up shows recent read speed and retries. Short read interruptions retry and overlapping subtitle cues stay visible.
- Cast handles sound separately from picture decoding, limits queued input and lets the pointer scroll at the edges.
- This preview targets Android-based Fire TV and Android TV. See the [hardware checklist](tests/TV-QUALIFICATION.md) for outstanding tests. The hub remains at 2.0.4.

## 2.0.4

- The dashboard badge and footer now show the same full version before and after sign-in. While disconnected, they show the dashboard build. TV remains at 0.2.2.

## 2.0.3 · TV 0.2.2

- Temporary link supports Cloudflare Quick Tunnels and ngrok, an address-only QR, one-use Viewer pairing codes, pause and stop. Access ends within one hour. Windows x64 owners can install the verified Cloudflare helper from Internet.
- Browsers use the public HTTPS origin. TV accepts supported provider hostnames after confirmation and platform certificate checks. Home IP connections retain fingerprint verification.

### Included from the 2.0.2 and TV 0.2.1 previews

- Share through an existing private VPN with one paired guest for up to an hour. Check the selected route and stop when it disappears.
- TV Cinema gives more space to covers. Titles with missing artwork or black previews get illustrated backgrounds.
- Clear a resume point from Details. Completed playback clears progress and the TV omits the final 5% of a title, up to two minutes, from Continue watching.
- TV Music highlights the focused action, keeps the current row after liking and adds a playlist picker alongside Play next.

### Included from the 2.0.1 preview

- The local owner dashboard separates sharing availability, remembered devices and recent guest activity. TV requests awaiting collection no longer count as active sessions in Guest activity.

## 2.0.0 · Hostia TV 0.2.0

- Local owners can pause or resume sharing from the dashboard or Windows tray. Pausing cuts active remote connections and keeps valid sign-ins.
- Home guides owners through pairing. Hub check links to local advice, resource usage, active streams and backup status. Manage expiry and revocation for each saved owner profile.
- Choose optional Windows sign-in startup, a dashboard landing screen and daily release checks. The dashboard rechecks the session on reconnect. Database setup rolls back on failure.
- Set backup schedules and retention, rehearse restoration and recover to a separate database on desktop. Verify a backup before upgrading from 1.1.
- Search built-in apps, create private Music playlists and browse tagged music. TV supports saved playlists, timeline seeking and clearer Cast status. Refresh subtitles without leaving the video.
- Sync a private folder in compatible desktop browsers. Share individual files with an account for a limited time. Search Drive, browse and filter Photos and optionally include camera subfolders in backups.
- Windows and Mac builds use optimized Rust binaries. Windows Setup remains unsigned. The Mac preview uses unencrypted storage and is intended for disposable data.

## 1.1.0

Updated the native database dependencies and included a regression check for spare-code preservation after an interrupted password change.

Music has a folder filter. Cinema explains disconnected drives and conversion. Cast identifies the source type and parties show when reconnecting. Updated esbuild to 0.28.2.

Drive adds one-click transfer retry and clearer sharing labels. Files checks duplicate names. Photos shows batch position, Chat retries on reconnect and Sites identifies the page before publication.

Hub updates distinguish installed Windows Setup from portable ZIPs and show package size and source. Check the SHA-256 before running the unsigned installer.

Security adds password changes and an optional one-use owner recovery kit for an unlocked local hub. Owners can reset other accounts in People. Password changes revoke that account’s sessions. Storage encryption and two-step login remain separate.

## Windows Setup for 1.0.0

Hostia.exe starts the hub without a terminal, prompts for protected storage in a Windows dialog and reopens the existing dashboard. Windows Setup adds shortcuts and a per-user uninstaller. The original portable ZIP remains available.

## Hub 1.0.0 · Personal edition · 26 December 2026

TV 0.1.22 adds a Music grid for folders, artists, albums and genres. The hub reads embedded tags locally and shares those labels with authorised library viewers. Cast keeps sending audio over a still picture and switches to the new tab as soon as its first frame is ready. TV 0.1.22 measures the current audio queue during Cast so an earlier burst of sound cannot keep delaying new pictures after it has played. After updating, try Menu → Audio sync → Reset to automatic.

On Windows, closing the dashboard hides it beside the clock. Click the Hostia H to reopen it or right-click to maximise, exit the dashboard alone or stop the matching hub after confirmation. Stop waits for active backup work. Finish transfers first.

Backup creation, verification and restore now check Drive folders and file parts. Missing or misnumbered parts and incorrect lengths fail the check. Valid uploads in progress can still be backed up.

Watch party skips in the web player now preserve the room’s current playback state when a pause and skip arrive between polls.

Local owners can check for platform-specific hub releases in Settings and verify the size and SHA-256 of downloads without uploading them. The checker does not install files or stop the running hub.

Mac setup and Backups now explain the preview storage limits and omit incompatible encryption instructions.

Windows and Linux can restore a checked backup into an empty profile. Windows includes a file picker in Restore backup.cmd. An interrupted restore blocks accidental first setup until the incomplete folder is moved aside.

Android can restore an encrypted export on a fresh installation. Hostia checks the copy and removes remembered device access before installing the recovered database. Existing hubs and the source document are preserved.

The dashboard, Cinema, Music and Help now share the connected-drive H. The dashboard retries interrupted saved sign-ins up to three times. Version warnings now identify the running hub and dashboard. Owners can check a local or mirrored snapshot read-only in Control Centre → Backups. Daily backup retries compare both copies even when their sizes match. A mismatch is reported without overwriting either file.

## Hub 0.54.0 and TV 0.1.20

Video preparation reports queue status and conversion progress. TV Music puts the player on the right and the queue behind a button. A white underline and dot show remote focus across categories.

## TV 0.1.19

Home and Details scroll through one continuous list. Short sections take only the rows they need.

## TV 0.1.18

Two upright drives form the new Hostia TV mark. Music uses the desktop layout with a library sidebar, numbered tracks, artwork, Up next and a bottom player. Choose Play next, adjust volume or scrub the timeline using the remote.

## Hub 0.53.0 and TV 0.1.17

Music gets a persistent player, generated sleeves and a browsable library. The web player includes a queue and Play next. Cinema shows multiple rows of videos with vertical navigation.

## Hub 0.52.0, TV 0.1.16 and Cast Remote 0.2.1

Cast accounts for queued audio and provides 50 ms sync adjustments. Point at scrolling panels or hold an arrow at a page edge to scroll. Playback supports open shadow roots and accessible same-origin frames.

## Hub 0.51.0, TV 0.1.15 and Cast Remote 0.2.0

Opt in to a page pointer with accelerated directional movement, clicking and search field entry. Playback-only access stays available separately. The dashboard reports waiting, connected, expired and disconnected states.

## Hub 0.50.0 and TV 0.1.14

Window and tab mirroring follow incoming frames at up to 60 fps. The TV polls sooner and can reuse connections. Optional Hostia Cast Remote enables play/pause, ten-second seeking, mute and scrolling for one approved page. It requires local installation in Chrome or Edge and separate consent during each cast.

## Hub 0.49.0

On Windows, Share browser window follows the selected PC window as you switch tabs. System audio is optional where available and may include other apps. Use the browser dashboard for one tab with audio.

Tab mirroring reads frames independently of audio startup. Check the preview in Cinema → More → Hostia Cast and choose Change tab to switch on the same TV. The previous tab stays live until the new tab produces a picture. Cancelling leaves it live.

## Hub 0.48.0

Instant access is the default for Viewer invitations in Browser pairing. Opening the QR or private link signs in the first browser as that Viewer. The link expires after five minutes or one use. Choose Password required for manual codes, Members and two-step accounts. Existing manual pairing and TV approval remain separate.

## Hub 0.47.0 and TV 0.1.13

Hostia TV 0.1.13 adds Request access. On the owner dashboard compare the six digits, select the Viewer who has access to the linked folder, then choose Approve TV or Deny. A trusted phone browser can also approve by scanning the TV QR after the owner explicitly enables TV approvals for that session. No owner login is exposed remotely.

Cinema on PC and TV now lists only the linked folder and its subfolders. Place audio in Music inside that folder. Drive and Shared Files stay intact and disappear from Cinema, including existing test videos. Check the Music subfolder before sharing. This release also includes optional saved owner sign-in on the hub PC.

## Hub 0.46.0

In the Windows desktop app or a browser on the hub PC, choose Stay signed in on this PC when signing in as owner. Set Settings → Sign me out to Never. Anyone using that app or browser profile on the unlocked computer can enter the dashboard. Sign out to forget this profile. Settings → Forget all saved owner sign-ins clears saved access on all profiles and ends other local owner sessions.

## Hub 0.45.0 and TV 0.1.12

Paired TVs can open More → Cast and wait for the owner to select the TV in Cinema → More → Hostia Cast. No extra Cast code is needed. Choose tab mirrors a Chrome or Edge tab with optional audio. Click Share in the browser. Start TV browser runs a separate, silent Edge or Chrome session on the Windows x64 hub. Keep the whole Windows package together and leave the owner panel open. The TV remote cannot control a mirrored personal tab.

TV now retries saved sessions when the hub restarts. Install over the current app to preserve local settings.

## Hub 0.44.0 and TV 0.1.11

- Cinema Home and Details now share the TV layout on desktop. Look for full episode names, the season row, matching artwork and progress, and a persistent underline on Home.
- In Details, use Watchlist to save a title and Previous or Next to play a nearby video when available. The PC keeps mouse controls and host tools under More.

## Hub 0.43.0 and TV 0.1.10

- TV adds season navigation, muted video previews, seek thumbnails, playback speed and compatible quality selection. LAN Cast offers opt-in tab audio.

- Optional 30-day restart recovery for an individually approved home viewer. Internet sessions remain temporary.
- Home invitations last 30 minutes and TV phone approval lasts ten minutes with both updates.
- Desktop and browser Cinema add speed controls and ten-second skips. Opening Cinema no longer selects its logo.

## Hub 0.42.0

- Desktop and web Cinema share the TV navigation, featured artwork, title details and folder rows. Find Cast and folder management under More.

## Hostia TV 0.1.9

- New Cinema Home and title pages, horizontal browsing rows, silent motion previews and remote-friendly navigation.
- Tap to skip ten seconds or hold either direction to scan faster. Back dismisses the time bar before leaving playback.

## Hostia 0.41.0 and Hostia TV 0.1.8

- Automatically retry unsupported linked-folder videos using an optional local FFmpeg cache. Originals stay untouched. TV adds audio track selection and more video extensions.

## Hostia 0.40.0 and Hostia TV 0.1.7

- Local owners can set independent sign-in and sharing timers in Control Centre → Settings. Neither ends automatically by default. Guest and temporary internet limits still apply.
- Browser and TV input and playback count toward idle timers. Background checks do not.

## 0.39.0 · Music and TV 0.1.6

- Browse your own Drive and Shared Files audio inside Cinema. Search, filter folders, like songs across devices, shuffle, repeat, seek and play a queue.
- Keep music playing while browsing. Movie playback pauses the song. Separate session keys keep previews from displacing music.

## Hostia 0.38.0 and Hostia TV 0.1.5

An owner may explicitly extend a single paired LAN viewer session until it ends. Revoke it from Guest activity.

Hostia Together adds synchronized watch parties, private room codes, TV chat, reactions, QR phone controls and optional direct browser calls. TV gains a featured backdrop and folder browsing.

TV 0.1.5 adds per-video picture shape, automatic folder subtitles, track selection and one-time HTTPS captions. It loads stills while browsing and adds Playback settings, Previous, Next and optional eight-second autoplay.

Hostia Cast preview in Cinema shares one browser tab silently from the owner’s local Chrome or Edge browser to a signed-in LAN TV with an eight-digit code. Press Back or Stop casting to end.


- Adapt the rolling TV buffer to video bitrate, transfer time and app memory, without storing a movie on disk.
- Add local QR sign-in with a separate TV confirmation number and single-use delivery.

- Detect changes in linked video directories, rescan on TV Refresh and update the library while browsing.
- Optionally resume a still-valid TV session on a trusted device.

## Hostia TV 0.1.3

- Buffer video ahead of the decoder, retain nearby ranges, update the playhead while visible and show title artwork, metadata and resume controls.

## Hostia TV 0.1.2

- Add TLS 1.3 for older Android and Fire OS 7 clients and distinguish connection errors.

## Hostia TV 0.1.1

- Check for signed TV updates at launch and on demand, then let the viewer confirm installation in place.

- Keep the entered address on connection failures, remove the misleading sample IP and default to port 47832 for home connections.

## Hostia TV 0.1.0 · Companion preview for hub 0.37.0

- Native Android TV and Fire OS Cinema player with certificate verification, account pairing, remote navigation, watchlist and progress.

## 0.37.0 · Home and app navigation

- Home, mobile app switching, recent shared files and a separate owner Control Centre. My hubs opens saved addresses in the browser.

## 0.36.0 · Cinema folder controls

- Link, change, share and disconnect a video folder inside Cinema. Saved settings survive restarts. Windows uses a native folder picker.

## 0.35.0 · Linked Cinema folder

- Stream videos and matching captions from one read-only folder on Windows, Linux or Docker. Includes automatic scans, manual rescans and optional sharing with one account.

## 0.34.0 · Cinema home

- Featured title, scrolling rows, fullscreen control and keyboard navigation.
- Shared descriptions and per-account autoplay with a five-second cancellation window.
- Updated in-app and offline guides.

## 0.33.0 · Cinema library

- Browse series and seasons by filename, jump to the next episode and bookmark videos per account.
- Load subtitles from the same folder or a private local file. Optionally convert original videos to WebM from the Windows or Linux terminal with FFmpeg.
- Updated in-app and offline instructions.

## 0.32.0 · Cinema progress

- Resume up to 100 unfinished videos per account across devices. Clear progress on the hub and refresh Cinema to sync.
- Updated the in-app guide and the standalone HTML guide.

## 0.31.0 · Cinema preview

- Browse, filter, play and resume videos from Drive and Files. The server rechecks access as it reads each chunk.
- Set shared covers from stills or uploaded images. Optional title overlays and frame previews run on the client.
- Updated the offline and in-app troubleshooting guide.

## 0.30.0 · Personal edition

- Updated distribution terms, package notices and licensing guidance. The hub and data format are unchanged.

## 0.30.0 · Public alpha

- Optional background import from a selected folder on the Android host.
- Dashboard setup shortcuts, an updated offline guide and a public build workflow.
- Existing Drive data and permissions remain in place. Back up before upgrading.

## Photos, larger transfers and backup copies in 0.26

Photos uses Drive folders as albums. Add multiple JPEG, PNG or WebP files, or check a local folder every minute from a supported desktop browser while Photos stays open. Use a private album for automatic copies. Subfolders have separate grants and limits. The maximum Drive file is 8 GiB. Downloads above 128 MiB need browser Save As access. Raise the hub quota only after checking disk capacity and backup space.

On a manually launched encrypted Windows or Linux hub, set HOSTIA_BACKUP_DIR to an existing private directory on a second drive that supports hard links. Completed manual and daily snapshots are copied and checked before publication. No automatic pruning occurs on the second drive. See Help for retry behavior and recovery.

## Drive and storage in 0.25

The Drive tab creates private folders with explicit read or upload grants, folder limits and a recycle bin. Uploads reserve their full size and use 1 MiB parts, up to 8 GiB per file. Resume by reselecting the original file. Drive data lives in the hub database with Files and Sites. The original Files area is still shared with all signed-in users.

For manual Windows and Linux launches, HOSTIA_DATA_DIR can point to an absolute folder containing an existing hub.sqlite3. Use a stopped, backed-up copy. See Help before switching storage. Avoid connecting the same database to more than one process.

## Per-account two-step login in 0.24

Open Security → Set up authenticator. Use Google Authenticator or another TOTP app, save all eight single-use recovery codes separately and confirm with a current code. Hostia verifies codes locally. A paired device still needs the second factor. Existing accounts stay password-only until enrolled. Keep clocks accurate and protect the database and backups, which contain authenticator secrets. Restoring a backup also restores its login settings. Read Help before enrolling.

## Hardened launch options in 0.23

Windows users can choose Start Hardened.cmd to limit the server to one process and 512 MiB of committed memory and restrict executable code loading. This leaves account file permissions unchanged. Use a dedicated standard account for a separate hub. The dashboard is a separate process.

Linux users with an encrypted hub can now run bash ./hostia-isolated.sh from an extracted release after installing the matching server binary at ~/.local/lib/hostia/hostia-hub. Use an interactive terminal, a standard /home account and the default data folder. The isolated launcher uses systemd-run and the adjacent hostia-isolation.conf. It never supplies a saved passphrase. See Help for startup checks and shutdown.

## Optional Linux isolation in 0.22

Both Linux archives include hostia-isolation.conf. Install only for the documented systemd user service with the default storage path under /home and an existing unencrypted hub. Follow Help → Isolate the Linux service for installation, verification and rollback. This profile hides home files except the executable and hub data, restricts devices and system calls, and retains network access. It does not protect hub data from the hub process itself.

## Site permissions and hub limits in 0.21

Each upload starts with scripts off, including legacy drafts and published pages on upgrade. To use the timer, choose Allow scripts for this draft and then Run scripts in the viewer. Publishing copies this permission with the draft. Disable scripts revokes the saved copy’s permission for new opens. Close old views and refresh clients after upgrading. Uploaded HTML never runs on the server.

Compose and the supplied systemd user unit request 512 MiB, 150% CPU and 128 tasks per hub. Check enforcement on your host. Compose keeps the root filesystem read-only and uses the named data volume. See Help for limits and recovery.

## Security and lockdown in 0.20
The local owner can inspect sharing, pairing, database encryption, sessions and rejected remote login counts. Security → Lock down hub stops sharing and clears all other sessions, approvals and invitations. The database flag survives restarts. Unlock with the owner account password. Restoring a backup restores its own flag. Older versions do not enforce lockdown. Inspect manual router and firewall rules separately. This is a Hostia access control, not operating system isolation or intrusion detection.

## Sites in 0.19
The local owner can stage, preview, publish, update, unpublish and remove self-contained UTF-8 HTML browser apps. Try Sites → Use example → Save draft. Published pages are available to every signed-in hub account. The browser opens them in a sandboxed frame without same-origin access. Use only trusted files. External assets, server code and public anonymous sites are outside this preview. The 32-site limit and 2 MiB per version share the Files quota. Saved pages and drafts live in the hub database and backups. See Help for recovery steps.

## Guided connections and activity in 0.18
Connect guides the owner through route selection, accounts, sharing and invitations. The guided LAN flow requires pairing. Existing sharing opens directly at Guests. Guest activity refreshes approximately every four seconds and shows recent authenticated requests, approvals, invitations and session counts per paired browser. Background requests count as contact. End sessions keeps approval, while Revoke also removes it. No activity history is written to disk. See Help for limitations and recovery.

## Guest networks in 0.17
Direct access supports up to eight exact same-family public source IPs. Each guest address can follow account permissions or cap access at Viewer. The owner selects a source when issuing an invitation. Changing permissions or revoking an address clears its sessions, invitations and approvals. Use separate restricted manual rules for multiple addresses. Automatic PCP forwarding remains single-address only.

## Continuous direct access in 0.16
Access duration defaults to One hour. Until stopped keeps the same listener running across dashboard closure and sign-out, only for this hub process. One-hour login sessions and short invitations are unchanged. On a trusted private IPv4 network, Request forwarding in this mode also authorizes automatic renewal of filtered PCP leases. A failed renewal stops renewal attempts and requests cleanup. The listener remains active. Stop direct access and inspect the router before restarting. Sharing never resumes automatically after a server restart. The server also drains small rejected requests so TLS clients can receive the HTTP error.

## Temporary forwarding in 0.15
After starting direct access behind a private IPv4 router, the local owner can request a single filtered PCP mapping on a trusted on-link gateway. Enter Router local IPv4, review the addresses and choose Request forwarding. This requires PCP MAP, FILTER and PREFER_FAILURE. There is no fallback to unrestricted forwarding. Stop direct access before shutting down and verify removal on the router. A lease may survive a crash or lost reply. The manual route and firewall instructions still apply when PCP is unavailable.

## Network setup in 0.14
Under Internet, enter Guest public IP and choose Find adapter for the operating system’s outgoing route. Confirm the network or choose manually. Check route now tries a local TCP bind without listening. The result cannot confirm inbound connectivity. Checking a route leaves router and firewall settings unchanged. See Help for busy ports, VPNs and address changes.

## Guest invitations in 0.13
Create a pairing code under Network or Internet and select Copy invitation. Share privately. The QR and copied link open the same single-use invitation. The guest confirms the account and full certificate fingerprint with the owner, then enters a separate password. A pending link lets a reachable guest see the account name. Invitations last up to five minutes and end sooner if sharing stops. Cancel a pending invitation or revoke the resulting approval if shared accidentally. See Pairing in Help for manual sign-in and clipboard troubleshooting.

## Direct internet preview in 0.12
Internet on the owner dashboard lists adapter addresses and checks the WAN address you supply locally. No external lookup or relay. Forwarding requires a separate owner action. A possible route still needs a test from a separate network. Choose LAN or direct sharing, one at a time. Direct mode accepts approved public guest source IPs on TCP 47834, requires browser pairing and a Member or Viewer password, and stops after one hour by default. Never publish 47831 or 47832. Verify the full HTTPS certificate SHA-256 fingerprint over a trusted channel before exchanging credentials or pairing codes. Stop direct access and undo any routing or firewall rule you added. See Internet in Help before use. This preview has not been independently security audited. Use only non-sensitive test data.

## Background hosting in 0.11
Android can keep the CPU awake on external power while the server runs. A separate optional boot notification reminds you to unlock. Both switches default to off. Network availability during sleep still depends on the phone.
Linux packages include hostia.service for optional systemd user startup and limited crash retries. The --service mode requires an existing unencrypted database with an owner. See Platforms in the guide before enabling. Network sharing always starts off.

## Phone and Linux servers
Android 7+ supports encrypted hosting on arm64-v8a, armeabi-v7a and x86_64. Save the storage phrase, start the hub and use Open dashboard to create the owner. Use Export latest backup after Back up now and verify off-device before uninstalling. Android can suspend or stop the hub. There is no automatic restart or in-app restore.
Linux x86-64 and ARM64 packages target Ubuntu 24.04. Run ./hostia-hub as a regular user. Optional ./hostia-hub --protect enables encryption. Open http://127.0.0.1:47831 locally or through SSH. Data lives in $XDG_DATA_HOME/hostia or ~/.local/share/hostia. Linux amd64 Docker Engine users can load the image and run docker compose run --rm hub using the provided compose.yaml. Preserve the hostia-hub-data volume. The Platforms chapter covers setup and recovery.
All hosts start with local access only. Any compatible browser can connect after sharing on a trusted private subnet and verifying the HTTPS fingerprint.

## Nearby discovery
After starting sharing on a trusted private subnet, the owner can announce a nickname from Network for ten minutes. Discovery defaults to off. Hide now ends announcements while HTTPS stays active. Stop sharing ends both. The nickname travels in clear text over UDP multicast to 239.255.47.83 port 47833 with TTL 1 on the selected adapter.
On another Windows PC open hostia-desktop.exe and choose Find hubs. It listens on private IPv4 adapters for four seconds without needing a local server. Open in browser uses the sender IP on HTTPS port 47832 for up to a minute. Anyone can imitate an announcement. Verify the entire browser SHA-256 certificate fingerprint with the owner before entering a pairing code or password. For phones or networks blocking multicast, use the owner’s QR invitation or HTTPS address. No automatic firewall changes or public discovery.

## Help and backups
Open Hostia-Guide.html directly in a browser, even if the app cannot run. In the desktop or web app, select Help or press F1. See Recovery for a full restore procedure. Always preserve the previous data folder.
The owner can create integrity-checked SQLite copies in %LOCALAPPDATA%\Hostia\Backups. Daily copies are optional while running. Keep an off-device copy. Backups include all messages, files and account hashes. New copies use the active database protection setting. Run Check backup.cmd to verify any completed copy without restoring it.

## Optional storage encryption
For a fresh protected hub, run Protect Hostia.cmd before first launch. To upgrade an existing hub, stop it first, save a separate copy of the data folder, then run Protect Hostia.cmd. Existing owners confirm their account password. Choose and save a separate 16–128 character passphrase outside the hub. This is required on every server restart and to restore protected backups. There is no reset. See Recovery in Hostia-Guide.html before conversion.

After conversion, verify the data, create and check a protected backup, then move the plaintext before-protection-*.sqlite3 rollback file and any older unencrypted copies to protected storage.

