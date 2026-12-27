# Hostia 2.0 · Built-in apps working together

See [the 2.0 release evidence](CHECKS-2.0.md) for packaged upgrades from 1.1, browser and emulator checks, measurements and hardware gaps. The numbered checkpoints below are part of the same 2.0 release.

## 2.0 qualification

- [x] Upgrade the packaged hub from 1.1 on Windows, Linux x64 and ARM64, Docker, Android and the Mac previews. Verify installation and recovery on disposable profiles.
- [x] Check the final Android camera folder picker, nested photo scans, restart and Stop. Rehearse a signed TV update and demonstrate that Pause sharing retains an authorised viewer while revocation signs them out.
- [x] Exercise all built-in apps, interrupted operations and account boundaries. Compare fresh profile performance and verify search and troubleshooting with networking off.

## Scope

Hostia focuses on built-in apps. There is no third-party app platform or promise of personal support. Every feature should explain its own setup, limitations and recovery steps in the app and the standalone guide. Troubleshooting must work without an AI account or internet access.

## 1.2 · Everyday use

- [ ] Help a first-time owner get from installation to a paired device in five minutes without a terminal. Test on clean devices.
- [x] Show the local owner what needs attention and link each issue to the right control and offline help. Distinguish local checks from a successful guest connection.
- [x] Add clear startup and update choices, trusted-device controls and simple access expiry.
- [x] Show resource usage and active streams. Let the local owner pause or resume guest access without shutting down.
- [x] Test recovery after simulated network changes, interrupted transfers and missing drives. See the physical hardware checks below.
- [x] Make backup scheduling, retention, checking and restoration usable through the dashboard. Keep a verified copy before changes.
- [ ] Confirm recovery from physical sleep and real Wi-Fi roaming.

### Development evidence · 27 December 2026

- Windows, isolated 1.1.0 and 1.2.0 development packages on port 49231. Both upgrade paths passed, including encrypted storage, unchanged file hashes, viewer grants, progress, watchlist, trial restoration of both local and mirrored backups, damaged mirror preservation and offline recovery. The second folder was on the same physical disk.
- Chromium headless shell retained a real saved owner profile from the isolated 1.1.0 build. A second named profile kept its expiry across restart. Individual revocation signed it out without disrupting the first. Forget all, explicit sign-out and timed expiry passed. The release workflows now pin 1.1.0 assets. See [2.0 release checks](CHECKS-2.0.md) for the packaged builds.
- On an isolated Windows hub at port 49231, the local owner could enable, pause and change the backup schedule. Verified retention after a new copy and recovery from invalid settings. Separate restore and rehearsal left the source intact. The dashboard recovery test exercised setup, Help, schedule and restore at 1100 px with layout checks at 365 px. Physical TV pairing time remains unmeasured.
- Live activity counted an open video transfer until disconnect, counted audio bytes independently and refused a viewer. Checked the local dashboard at both widths. CPU is per process, one core at 100%. Check the Unix readings on their respective targets.
- Dedicated Chromium headless shell, disposable profiles, simulated release feed. Owner sign-in reopened Control Centre, checked once across two reloads after opt-in and returned to Home with no check after opt-out. Verified upgrade file selection using simulated platform reports. This tests dashboard startup, not OS startup.
- One Windows loopback rescan request failed with error 10053 after the update preferences build. Three consecutive runs of the same media suite then passed without changes. Cause unknown. Repeat under load before release.
- The same Windows socket error occurred in a separate parallel pairing test at TV request creation. A serial run of the package suite passed. Investigate before claiming network resilience.
- Early Music work, Chromium headless shell at 1280 and 390 px. The Music-only browser test selected folder 39 of 42, returned to the focused tile, distinguished two same-title albums by artist and filtered by genre. Playback continued while browsing. Seeking, queue order, repeat and stop passed with silent samples.

- Personal Music playlists passed on the isolated Windows package at 1280 and 390 px, including create, add, reorder, playback, remove, rename and delete. The phone queue obscured playlist tiles after Stop in the first run. After the fix both widths passed. Linked-folder tests covered restart, lost access, account separation and conflicting edits. The TLS pairing fixture verified a paired viewer could read and save its lists, then got HTTP 403 after revocation.
- Android 35 build tools compiled and dexed the TV client. MusicLibraryTest ran on JDK 17 with the Android JSON library and checked duplicate names, list order, missing tracks, large track IDs and likes. Physical TV navigation and audio playback still need testing.

- Subtitle refresh passed with generated WebM videos at 1280 and 390 px on the isolated Windows package. Added a UTF-8 sidecar after playback began, selected it, read an active cue, checked unchanged stream URL and advancing playback, then turned it off. The hub rejected other folders, unrelated titles, ambiguous years and unauthorised requests. Android compilation and JVM track association checks passed. TV menu focus and rendering need a device test.

- Single-file transfers passed on isolated Windows. Covered the exact expiry boundary with a test clock value, interrupted access between chunks, recipient decline, bin cancellation, folder privacy, wrong accounts and Cinema-only sessions. The browser suite sent a real generated image from a 390 px member session to a 360 px viewer, verified downloaded bytes and cancelled access. Repeated plain and protected 1.1.0 upgrades and verified encrypted restoration retained the file and cleared transfer rights.

- Private Drive sync passed against the isolated Windows package. Chromium headless used its origin-private filesystem in place of the OS folder picker and manually advanced the minute callback. Verified both directions, exact multi-chunk bytes, two conflicting originals and their separate copies, dot-file exclusion, local deletion, automatic additions and interrupted upload resume. Server tests rejected shared-folder sync and name collisions. Check real directory permissions and browser sleep separately.

- Photos, Windows package and dedicated headless Chromium. The gallery test used 32 generated images, a simulated picker backed by real browser storage and an accelerated second scan. Verified top-level default, opt-in nested backup, hidden directory exclusion, duplicates, late arrival, search, filename sorting, deep selection, keyboard, synthetic swipe and focus return at 390 px. Real mobile touch and OS background scheduling remain untested.

- Integrated Home transfer count, per-account Drive search and same-folder navigation passed at phone width. The viewer found an authorised file by name and could not find the private child folder. The isolated failure fixture verified a quota refusal, aborted chunk write, successful retry and two abrupt process exits. This is a process-level test, not a physical power cut.

- [Fresh profile benchmarks and atomic setup](CHECKS-2.0.md). The post-change plain and encrypted 1.1 upgrades, account recovery, saved owner profiles and offline Help passed on Windows. One initial upgrade rehearsal failed to bind the test port immediately after the wrong-phrase fixture. Added a bounded exclusive bind check to the Windows test before relaunch. The cause of the transient conflict is unconfirmed.

- Cast on the Windows development package passed the paired HTTPS receiver test for waiting, connected and pointer status with and without new pictures. Android API 35 compilation and Java status and timing fixtures passed. The isolated Chromium sender passed still-frame reuse, delayed timers, tab switching and stop with simulated capture. Physical remote input and sound still need a device check.

- Windows Setup startup options. Tested the NSIS script with temporary folders, INI stand-ins for the registry and an inert payload. Confirmed default off, opt-in, upgrade retention, removal, preservation of a pre-existing personal shortcut and uninstall. With the isolated package, confirmed the installed Windows instructions appear only on Windows and verified owner preferences, expiry, recovery and offline Help. Windows sign-in and the system Settings window still need an interactive check.

- In a headless Chromium network interruption, the dashboard hid private content, Help still worked, and Control Centre reopened after reconnection. The app suite and both 1.1.0 upgrade paths passed with the isolated Windows package. The linked-folder test simulated detaching a disk by renaming the directory and confirmed progress and watchlist recovery. Three consecutive runs with six concurrent workers each passed 40 rounds of status, rescan, allowed and denied catalog reads and range playback. Socket error 10053 did not reproduce. Physical sleep, Wi-Fi roaming and disk removal remain unverified.

- [TV app test on Android 9](CHECKS-2.0.md) verified pairing, viewer playlists, remote seeking, subtitle display, two-step Back and AVI conversion on a prepared isolated hub. A pointer-to-remote focus bug was found and fixed. Physical device qualification remains open.

## 1.3 to 1.5 · Included in 2.0

- [x] **1.3** Updated Music categories, personal playlists, TV navigation, subtitle refresh and Cast remote status. See the TV emulator and browser results above.
- [x] **1.4** Added private Drive folder sync, automatic photo backup, a continuous gallery and expiring transfers. Desktop folder access requires a compatible browser. Its recurring checks run only while the page stays open.
- [x] **1.5** Linked Drive and Photos, surfaced pending transfers on Home, added app search and direct Music entry, and checked mobile layouts and reconnects.
- [ ] Check physical Fire TV sound, playback, Cast timing and remote input. Measure setup from installation through first connection on clean hardware. Confirm Android ARM camera access, sleep and battery behaviour. Record results separately from emulator and headless runs.

# Hostia 1.1

See the [release checks and outstanding device tests](CHECKS-1.1.md). Partially verified items remain open.

The first milestone is a complete recovery rehearsal on a disposable hub. A person who loses their account password should know what they can recover, which devices will be signed out and what to do next. Keep the 1.0 evidence below as the baseline.

## 1. Account recovery and internal security review

Start with [the recovery acceptance tests](RECOVERY-PLAN.md). These describe the planned 1.1 behaviour. Version 1.0 has no forgotten owner password reset.

- [x] Add password change and an optional offline owner recovery kit. Require owner reauthentication to create or replace it. Explain the difference between password, authenticator recovery codes and storage passphrase during setup and in Settings.
- [x] Test recovery on an unlocked local hub. Reject missing, invalid, reused and replaced recovery credentials. Preserve two-step verification, invalidate existing logins and pending approvals, and confirm the owner can sign in again after restart. Check that logs and backups handle recovery state as documented. Keep secrets out of logs.
- [x] Let owners reset a member or viewer password without revealing the old one. Show which sessions and devices will lose access before confirmation.
- [x] Review permissions, invitations, revocation, file boundaries, Cast controls, backup handling, logging, dependencies and release integrity. Track fixes privately where necessary and add regression tests. Record the scope, build and limitations of this internal review.

## 2. Setup, updates and reliability

- [x] Make the hub updater offer the right package for installed and portable users. Show the download source, version, size and SHA-256. Explain the unsigned Windows installer before download.
- [ ] Rehearse setup, phone connection, TV approval and denial, timer changes, restart, update, rollback and recovery through the interface. Confirm the tray remains discoverable and no console appears on ordinary startup.
- [ ] Test power loss, interrupted transfers, missing media drives and low storage using disposable profiles. Explain the next safe step in the app and the offline guide.
- [ ] Measure 1.0 startup, idle CPU and memory, scan time, search latency, first playable frame and Cast timing on fixed fixtures. Compare 1.1 on the same devices and publish the measured differences.

## 3. Everyday apps and physical devices

- [ ] Cinema and Music. Check subtitle matching, conversion progress, covers, folder navigation, queue, timeline, watch parties and focus after Back. Measure Cast sound and picture sync and test remote clicks, scrolling and tab switching on a physical Fire TV.
- [x] Drive, Files and Photos. Improve upload progress, retry, duplicate handling, privacy labels and recovery. Confirm what each account sees after a share is revoked.
- [x] Chat and Sites. Check reconnects, unread messages, draft visibility, publishing and removal on desktop and narrow phone screens.
- [ ] Rehearse real phone QR pairing, Android ARM hosting, Wi-Fi interruption and sleep. Record fresh install, update and uninstall on each supported platform. Track Mac encryption, notarization and first launch separately while it remains a preview.
- [x] Keep the in-app, standalone and website guides aligned. Test release packages, verify the public downloads and archive superseded builds.

# Hostia 1.0 release checklist

The starting point is hub 0.54.0 and TV 0.1.20. A personal hub should survive an upgrade, stay accessible to the right devices and be recoverable by its owner. A checked box requires evidence. Record the commit, environment, result and any limitations for each candidate.

## 1.0.0 release checks

The release uses c4b1db6, with the same reviewed standalone guide in all seven Windows, Linux, Mac and Android packages. Use the [personal release](https://github.com/eddolo/hostia/releases/tag/v1.0.0) or the separate [Mac preview](https://github.com/eddolo/hostia/releases/tag/v1.0.0-mac-preview).

- [Windows, Linux and TV checks](https://github.com/eddolo/hostia/actions/runs/52017138117) passed. Windows upgraded from the verified public 0.54.0 ZIP with and without encryption. Separate Edge profiles covered owner recovery, session expiry, shared files, photo privacy, chat, published sites, Cinema playback, parties and Music.
- [Linux x64 and ARM64 and Docker AMD64](https://github.com/eddolo/hostia/actions/runs/52017138727) passed packaged upgrade and recovery tests with disposable profiles. [Mac preview checks](https://github.com/eddolo/hostia/actions/runs/52017144093) passed on both architectures. Test Mac with disposable data only. Interactive Gatekeeper and menu bar checks remain open.
- On an Android API 36 x86_64 emulator, completed initial setup through Open dashboard, saved chat and an encrypted backup, then upgraded the 0.54.0 app in place to 1.0.0. A wrong phrase failed. Correct unlock, owner sign-in, chat and backup listing passed after upgrade and forced restart. Uninstalled the test app.
- On API 28 x86_64 with a disposable Windows fixture, matched the TV request on 0.1.20, approved and remembered the viewer, upgraded in place to 0.1.22, reopened Cinema, force-stopped, reopened signed in and uninstalled. Verified the TV package identity, increasing version code, matching signing certificate and size within the updater limit.
- Physical Fire TV audio sync, Android ARM hardware, interactive uninstall on desktop operating systems, QR camera scanning and a complete physical remote session remain field checks. See the evidence below for individual workflow coverage. No independent security audit has taken place.

### Public delivery · 26 December 2026

- [x] Downloaded all 13 main release assets and four Mac preview files. Each matched its local staged file and GitHub SHA-256 digest. Regenerated the hub update feed using eight verified public downloads.
- [x] Checked the [Pages deployment](https://github.com/eddolo/hostia/actions/runs/52018740133) over HTTPS. Home, Features, Cinema, the guide, update JSON, TV APK and TV checksum all matched the checkout byte for byte.
- [x] In a fresh read-only API 28 emulator, installed the archived 0.1.20 APK, selected Check for updates, then Update Hostia TV. Allowed installs for Hostia TV on the test device, accepted the Android installer and verified 0.1.22 opened. Removed the test installation and discarded the emulator session.
- [x] Archived four superseded local outputs, verified the current Windows ZIP, both APKs and standalone guide, then rechecked for obsolete outputs. Zero remained in releases.

## Baseline

### Windows Setup for 1.0.0

On a disposable Windows profile and isolated port, checked the background launcher, repeated launch, tray hide and restore, cancelled unlock, incorrect storage phrase and successful unlock. Both plain and encrypted upgrade checks and offline Help passed. Tested silent installation and removal in a new folder with an unrelated file, checked shortcut preservation and verified the installed guide. A second installation opened one dashboard and a background server. The installer is unsigned. The original portable ZIP remains available.

- [x] [Windows and Linux checks](https://github.com/eddolo/hostia/actions/runs/51995361067) passed on 1a6d06a. The main workflow runs Drive and media tests on both hosts and backup tests on Linux.
- [x] [Mac preview builds](https://github.com/eddolo/hostia/actions/runs/51991439550) passed on Intel and Apple silicon. The preview database is unencrypted. Interactive first launch still needs testing.
- [x] Ran ReadAheadTest and SeekRampTest on JDK 17 with assertions enabled. These cover TV buffering and seeking logic only.

## 0.55.0 development checks

- [x] At 383d106 the [Windows, Linux and Java checks](https://github.com/eddolo/hostia/actions/runs/52015048428) and [both Mac previews](https://github.com/eddolo/hostia/actions/runs/52015051269) passed. Verified embedded album, album artist and genre tags on synthetic files, including an unchanged source hash.
- [x] On API 28 x86_64, paired TV 0.1.20 and installed the signed 0.1.22 test build in place. The remembered viewer returned. Checked the Music grid with 24 tagged silent tracks and two untagged tracks. Back returned to Voyage 19. The genre counts were 24 Jazz and two unknown. An Edge tab switch reached the receiver, its 24 kHz audio track was active and the 50 ms picture delay appeared. The emulator had no audio output. Physical sync and throughput remain unverified.
- [x] In the next Windows package rehearsal, [a delayed encoder test](tests/cast_static.cjs) verified audio during a frozen picture, switching and stopping. In Edge with a simulated receiver and a 950 ms delay every 40th encode, the sender packed 1,987 of 1,991 captured audio blocks across two tabs. This measures packet creation only. Rechecked browser parties, subtitles, conversion, Music, both upgrade paths, backup and Help.

- [x] [Mac preview on Intel and Apple silicon](https://github.com/eddolo/hostia/actions/runs/52013552281) passed at c31859c with the new Drive recovery checks. The earlier source review mismatch was resolved by regenerating the guide review and checking a clean staged archive.
- [x] Ran `tools/tidy-releases.ps1` against the Windows maintainer checkout at public hub 0.54.0 and TV 0.1.20. Verified the active Windows ZIP, host APK, TV APK and guide. A second pass found zero obsolete outputs. Include the same cleanup after publication.

- [x] On Windows, ran `python tests/tray_windows.py 49231` with the isolated 0.55.0 package. Closing hid the dashboard and left the hub online. Launching the same dashboard again surfaced the original window. A stop signal from a different installation failed. Held an exclusive SQLite lock, requested a backup and sent the matching tray event. The hub waited, completed a readable backup after lock release and exited. This exercises the event directly. Manual menu interaction remains open.

- [x] Windows loopback rehearsal, Drive backup validation. Reproduced a missing file part that passed SQLite integrity checks and the earlier Hostia inspection. The new Rust test rejects seven structurally valid but inconsistent cases, including missing records and misplaced or truncated parts, while accepting a valid partial upload. In the Windows package, a copy claiming seven received bytes with no stored part failed the owner's check and offline restore. The source stayed unchanged and no live database appeared. This checks part layout and lengths. Compare actual content with originals separately.

- [x] [Windows, Linux and TV regression checks](https://github.com/eddolo/hostia/actions/runs/52010722897) passed at 98162c1, including delayed watch party controls and the packaged Windows upgrade. [Both Mac preview builds](https://github.com/eddolo/hostia/actions/runs/52010726015) passed.
- [x] Tested Cast Remote 0.2.1 with `tests/remote_browser.cjs` in Edge. Verified pointer clicks, scrolling inside a same-origin frame, search input, media-only click suppression, play, pause, seeking and navigation cleanup. The extension grant and command transport are simulated. Audio sync and the end-to-end physical remote still need testing.

- [x] Packaged Windows hub, 5a78708, disposable Edge profiles. Ran `tests/apps_browser.cjs` twice with desktop owner, 390 px member and 360 px viewer. Verified private photo albums, full image decoding, nested Drive sharing in both directions, revocation, recycling and recovery. Interrupted a multi-chunk upload, checked that a viewer could not see the partial file, rejected a different first chunk with the same name and size, then resumed and compared every byte. Also checked room and private messages, viewer restrictions, site draft, published iframe and removal, shared file download and deletion, and disabled viewer sign-out.
- [x] Android Chrome, API 36 x86_64 emulator, Windows 0.55.0 loopback fixture. Verified the TLS fingerprint and opened a member invitation by its URL. Sent a room message in landscape. After Chrome restarted, the password worked without a second code. Created a private Drive folder at 412 CSS pixels with no horizontal overflow. Owner revocation returned the open page to sign-in and the same password alone was rejected. Camera scanning and physical LAN discovery remain untested.

- [x] On Windows, rehearsed both upgrade paths from 0.54.0 to 4778d55 with disposable profiles and builds configured for loopback port 49231. The linked folder, viewer permissions, watchlist, progress and SHA-256 hashes survived. A separate restored profile did not reopen the linked folder. The [packaged Windows upgrade and recovery checks](https://github.com/eddolo/hostia/actions/runs/52000028086) also passed from the public ZIP to 4d36c41.
- [x] On the same build, verified encrypted local and second copies. A one-byte change in the second copy was detected. Neither file was overwritten and a retry succeeded after the damaged copy was moved aside. Verified recovery of Drive data, chat, Cinema progress and autoplay.
- [x] Checked the dashboard on Windows at 375 and 1060 pixels. A truncated backup was rejected. Tested Help before login, after login and offline, including standalone search with scripts enabled and manual expansion with scripts disabled.
- [x] On an isolated Windows build, tested saved local sign-in in Edge with two profiles. Verified automatic return after process restart, one dropped request, bounded retries, explicit sign-out, timed sign-out and revocation across profiles. The Rust test for remembered viewers passed with a simulated restart. The physical TV check remains open.
- [x] With the published TV 0.1.20 APK on an Android emulator and an isolated Windows hub, approved a matching six-digit request, remembered the device across TV and hub restarts, then revoked access and confirmed that the next launch required sign-in.
- [x] Verified the [Mac parent-directory fix](https://github.com/eddolo/hostia/actions/runs/51999916706) on both architectures. Repeat the full checklist below for the 1.0 candidate.
- [x] [Linux packages and Docker](https://github.com/eddolo/hostia/actions/runs/52002079103) at dfc0c60 passed on native x86_64 and ARM64 runners. Both upgraded the public 0.54.0 hub with and without existing encryption and restored a backup. On x86_64 the published Docker image and the saved candidate image retained the owner and shared file across container replacement and restart on a disposable volume.
- [x] [Mac preview](https://github.com/eddolo/hostia/actions/runs/52002750263) at 0399ae4 passed on Apple silicon and Intel. Checked bundle signatures, offline guide equality, fresh setup and two starts after upgrading a public preview profile. These checks run the extracted hub binary. Interactive menu bar, Gatekeeper and physical hardware checks remain open.
- [x] The [app regression suite](https://github.com/eddolo/hostia/actions/runs/52001890681) at 9588534 checked Drive sharing and revocation, private photo backup permissions, room and direct chat, unpublished drafts, hiding a live site, Files permissions, party leave and rejoin, and disabled sessions on disposable Windows and Linux hubs. It checks server responses. See the separate browser and emulator checks above.
- [x] Android host at 0399ae4 on a disposable API 36 x86_64 emulator. Installed the public 0.54.0 APK, created the owner via Open dashboard in Chrome, saved a chat message and made an encrypted backup. Upgraded in place with the same preview signing certificate. The wrong phrase failed. The correct phrase restored access to the same account, chat and backup listing after upgrade and after a forced app restart. Stopped and uninstalled the test app. Verified all three native binaries and the embedded guide against the build inputs. Candidate APK SHA-256 `9a958a6bbe867caa89ac7a1987dff65d785026296201687b488510c350c7cea0`. Physical ARM devices remain open.
- [x] Exported the encrypted test database through the 0.54.0 Android document picker, checked it offline on Windows and restored a copy to an empty Android 0.55.0 profile on API 36 x86_64. A wrong phrase failed before a successful retry. The original owner and chat survived, the SHA-256 of both export files stayed unchanged and Restore disappeared on the stopped existing hub. The signed universal APK reopened that same profile after the x86_64 test installation. SHA-256 `16246ae077cfbcaadfad5d4a22ec6c769d62a527b79f8389c948c06f3e54b6ff`. Test older Android kernels and low-storage interruption separately.
- [x] On Windows at 7731eab, ran [Cinema in Edge](tests/cinema_browser.cjs) with a disposable loopback package at 1280 and 390 pixels. Tested portrait MP4, SRT and WebVTT cues, saved stills, seek and resume, autoplay, AVI conversion with the original unchanged, and Music queue and timeline controls. Two browser profiles joined a party, paused, synchronized a seek within one second, exchanged a message, left, rejoined and ended the party. Narrow Edge does not establish physical phone compatibility.
- [x] With the published TV 0.1.20 APK on API 28 x86_64 and the Windows test hub at 7731eab (isolated ports and test media enabled), checked approval, portrait framing, SRT, seeking, two-stage Back, resume, the same-folder countdown into a converted AVI, WebVTT and visible Home focus after playback. Three Right presses on the Music timeline moved from 0:39 to 0:54. Selected the second song from the queue and paused it. The test tracks were silent.
- [x] On that emulator, cast a green Edge tab with a moving clock and switched to a purple tab without pairing again. Verified both images at the receiver and the return to Home on Stop. The clock updated ten times per second. This test covers neither maximum frame rate nor audio sync, remote input or physical Fire TV hardware.
- [x] Rehearsed recovery at 4ad1fce on [Linux x64, Linux ARM64 and Docker x64](https://github.com/eddolo/hostia/actions/runs/52009043637). The Linux packages rejected a wrong phrase and restored the encrypted snapshot on retry without changing its hash. A 32 KiB Docker destination returned OS error 28. Neither a partial file nor a live database remained. A separate 16 MiB destination succeeded and the source hash matched.
- [x] [Both Mac architectures](https://github.com/eddolo/hostia/actions/runs/52009046001) at 4ad1fce passed plain database recovery, cancellation, interruption, retry and overwrite refusal with the command-line hub. This does not test interactive menu bar startup or support for unlocking encrypted data.
- [x] On Windows, ran the 4ad1fce package with disposable profiles on port 49231. Verified interrupted restore blocks fresh setup, the two 0.54.0 upgrade paths, backup preservation on wrong passphrase and retry, and offline and disconnected Help. Exercised the PowerShell launcher with simulated picker replies and a filename containing spaces, an apostrophe and an ampersand. Native picker interaction remains open.
- [x] At 98162c1 on an isolated Windows package, verified the [public listing](https://eddolo.github.io/hostia/updates.json) in Edge and the native WebView2 dashboard. Both detected the newer development build. The release generator downloaded all eight 0.54.0 public files and matched their published hashes. Edge rejected invalid version data, a wrong size and a same-sized invalid sample. Both clients verified a matching synthetic file. Linux, Docker, Android and Mac link selection used simulated platform reports. Test the actual candidate download and upgrade before release.
- [x] Reproduced [the intermittent watch party failure](https://github.com/eddolo/hostia/actions/runs/52009042720) on Windows by delaying a host poll. A skip resumed playback while the guest was paused. The same delay at 98162c1 preserved pause and the two browsers aligned to within one second. Rechecked guest leave, rejoin, shared controls and room shutdown. The hub API tests reject unauthorized commands and ignore stale playback reports.

## 1. Protect existing hubs

- [x] Upgrade disposable 0.54.0 hubs with encryption on and off. Check accounts, permissions, media links, watch progress and file hashes before and after restart.
- [x] Restore to a clean profile. Check damaged backups, wrong passphrases, insufficient space and interruption. Keep the working data intact on failure and document recovery.
- [x] Verify account separation, linked-folder boundaries, lost-device revocation and expiry. Test TV, browser and local owner independently, including a hub restart.

## 2. Make the everyday workflows dependable

- [ ] Complete first setup, connect a phone, approve or deny a TV, change sharing and session timers, update and recover using the interface. Check narrow and desktop layouts and offline Help.
- [x] Exercise Drive, Photos, Chat, Sites and Files with owner and guest accounts. Confirm what is private, shared or published and what changes when access is removed.
- [ ] On browser and TV check folders, covers, subtitles, direct and converted video, seeking, resume, autoplay, music queue and focus after Back. Record physical Fire TV playback separately from emulator results.
- [ ] Test Cast with tab switching, remote controls and audio sync. Check watch party join, reconnect and end.

## 3. Qualify and publish the candidate

- [ ] Record fresh install, upgrade, restart and uninstall results for Windows, Linux x64 and ARM64, Docker, Android host, Mac and TV. Label preview capabilities and hardware gaps in the download page and guide.
- [x] Resolve reproducible data loss, unintended access, failed recovery, broken upgrades and critical workflow regressions before tagging. Re-run affected checks against the packaged candidate.
- [x] Verify in-app and offline Help, website, release notes, licenses and migration instructions. Preserve package identities and check the TV updater against signed artifacts.
- [x] Publish 1.0 packages and checksums. Download each public asset, compare hashes, check installation links and verify update discovery.
