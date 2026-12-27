# Hostia 2.0 release checks

## 2.0.3 and TV 0.2.2

All 15 [release downloads](https://github.com/eddolo/hostia/releases/tag/v2.0.3) and four [Mac preview downloads](https://github.com/eddolo/hostia/releases/tag/v2.0.3-mac-preview) matched their staged SHA-256 digests and GitHub asset records. The updater uses the verified public files. The TV APK on Pages matches the signed release.

The [Windows, Linux and TV checks](https://github.com/eddolo/hostia/actions/runs/52140080373), [Linux upgrades and Docker](https://github.com/eddolo/hostia/actions/runs/52140077687) and [Mac preview builds](https://github.com/eddolo/hostia/actions/runs/52140077305) used commit `187e8d5`. All 146 payload files in Windows Setup matched the portable ZIP. A clean build from the lockfile reproduced the JavaScript and CSS embedded in the Windows hub. The standalone guide matched the bundled copies and passed offline search and navigation checks at 365 and 1100 pixels.

Temporary link tests used simulated providers. The Windows Cloudflare download matched the pinned size and digest. Live public connectivity, provider limits and sustained streaming over a real tunnel remain unverified. TV navigation was exercised in an Android emulator. Physical Fire TV testing is still needed.

## 2.0.0 release downloads

Downloaded all 15 files from [Hostia 2.0.0](https://github.com/eddolo/hostia/releases/tag/v2.0.0) and the four [Mac preview files](https://github.com/eddolo/hostia/releases/tag/v2.0.0-mac-preview) over HTTPS after publication. Each matched the local staged file and the GitHub SHA-256 digest. The updater metadata was regenerated from the public downloads. The TV APK, both Android signing identities, setup links and package checksums were checked against the release. The Linux, Mac and Android builds used be30948. The Windows release and tags use 5629c84, which changes only the media test.

## Windows on an isolated port

[Windows release checks](https://github.com/eddolo/hostia/actions/runs/52118413112) built the portable archive and current-user installer. On Windows Server 2022 the tests downloaded the released 1.1.0 archive and checked its digest before upgrading plain and protected profiles. Recovery, installation, upgrade and uninstall passed. Edge checks covered saved sign-ins after restart, separate member and viewer profiles, built-in apps, watch parties, subtitles, Music and Cast Remote input. Windows Setup is unsigned.

The local Windows checks ran with a compiled dashboard port of 49231 and disposable data folders. Both plain and protected 1.1.0 upgrades passed with the 2.0.0 release code. They retained the file digests, linked library identity, viewer grants, watchlist and playback position. During restoration the hub rejected an incorrect passphrase, retained the undamaged backup, restored the document and cleared transfer permissions. Checks also covered saved profiles and revocation, sign-in expiry, update metadata and offline recovery at desktop and phone widths.

The final isolated hub passed folder sync and interruption, photo scans and the gallery, expiring transfers, Files, Chat and Sites. At 1280 and 390 pixels the Music and subtitle checks passed. Cast switched and stopped a simulated capture. A further six-client test passed on this build. The recovery workflow confirmed offline Help, Help before sign-in, on the dashboard and during disconnection at 1100 and 365 pixels.

### 2.0.0 measurements

The same Windows benchmark described below ran three times per version with an isolated, empty profile and 200 generated videos, alternating the order of the builds. The table gives medians. The clock for startup ends at the server ready message. Results on one PC are not minimum system requirements or a forecast for large media libraries.

| Hub | Startup ms | Scan ms | Idle CPU % | RSS MiB | Search ms | First frame ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1.1.0 | 408.12 | 46.96 | 0 | 19.68 | 14.09 | 51.4 |
| 2.0.0 | 89.58 | 63.86 | 0 | 15.31 | 16.27 | 48.3 |

Startup and resident memory fell in this sample. Scan and search medians were higher, with overlapping ranges. Scanning took 45.88–81.53 ms in 1.1 and 44.66–73.94 ms in 2.0.

## Stress test for Scan now

Two earlier Windows CI runs reported a connection reset during concurrent media refreshes. On an isolated Windows development build, six workers sent 700 requests with an extra JSON body and 700 without it, alternating batches of 350. There were 75 resets with the extra body and zero without. The scan route takes no input. The test now sends the same bodyless POST as Cinema, including the check that a member cannot start a scan. Three local runs each passed 40 rounds of six concurrent clients with no retries. This comparison concerns the refresh endpoint only. It does not explain all Windows connection errors.

## Offline Help

With networking disabled, headless Chromium opened the separate 2.0.0 HTML guide from the release folder at widths of 1060, 390 and 320 pixels. Searches for Pause sharing, Mac preview and HOSTIA_DATA_DIR found the relevant topics. The pause instructions opened and closed, the page fit each width and no network requests were made. The hosted and offline builds passed the search and expand tests. The in-app test verified opening Help from Hub check, keyboard focus, Escape, a failed check and retry.

## Pause and resume · 27 December 2026

With the local owner signed in, the dashboard paused and resumed sharing at 1060, 390 and 320 px without horizontal overflow. Signing out hid the control. A separate headless test simulated the Windows tray connection, sent both actions and verified an outdated Resume callback had no effect. The Windows desktop build passed three tests. Selecting the native tray entry on a physical PC remains unverified.

The home and direct connection tests check that a guest cannot pause the hub, that active and idle connections close, that new remote requests are rejected during the pause and that an authorised viewer can reconnect afterwards. The local isolated Windows suite passed 29 hub tests on a rerun. Earlier local runs during compilation saw intermittent connection resets (Windows error 10053) in the TLS tests. The cause is unconfirmed. The interactive browser fixture runs separately.

## Mac preview

[Apple silicon and Intel CI](https://github.com/eddolo/hostia/actions/runs/52116313352) passed package and upgrade checks. A restore test now compares resolved paths because the same macOS temporary folder can appear under /var or /private/var. The preview is limited to unencrypted test data. First launch through Gatekeeper and the physical menu bar remain unverified.

## Signed TV update and Android packages · 27 December 2026

The Windows build host assembled and verified TV 0.2.0 (code 24) and Android hub 2.0.0 (code 200). Both APKs match the previous release certificate and contain the reviewed standalone guide. The TV APK fits the 8 MiB updater limit. The Android hub includes optimized, stripped binaries for ARM64, ARMv7 and x86-64.

On a read-only Android 16 x86-64 emulator, the installed Android APK matched the signed release byte for byte. The in-place update from 1.1.0 kept the owner and test message. The encrypted hub rejected the wrong phrase, accepted the correct one and allowed account recovery. Recovery revoked the previous session. An initial post-recovery relaunch under load was inconclusive. On a fresh emulator the full signed upgrade and recovery ran again with each test input cleared and checked. After a force-stop and relaunch, the original storage phrase unlocked the upgraded hub on the first verified attempt. Signing in with the recovered credentials reopened the original message.

On a separate fresh profile in the same emulator, Android Files granted access to the chosen folder. The default check collected one photo. Enabling subfolders brought the total to three and a manual scan found a fourth. The grant survived a restart and the next automatic check found a fifth. All five digests matched. Hidden files, .nomedia folders, siblings and duplicates were excluded. After stopping backup and restarting again a sixth photo stayed out of the hub. Physical ARM phones and battery restrictions remain untested.

On a headless, read-only Android 9 x86-64 emulator at 1280 × 720, paired a synthetic viewer on the published TV 0.1.22 APK from 54e9860. After an in-place update to 0.2.0 followed by a cold start, exactly one remembered viewer session remained. A private playlist created after the update appeared without a second sign-in.

A comparison of the signed TV packages before and after adding Pause sharing found just one changed payload file, the offline guide. The executable code was identical.

The final signed 0.2.0 APK also passed a separate end-to-end check of Pause sharing on Android 9. The installed APK hash matched the staged release. With the network path still connected, a local owner paused access. A refresh on the TV showed cached Music data but did not fetch a newly created playlist. Resume restored access to the new playlist through the same viewer session. Music transport, seeking, subtitles, portrait playback, Back and compatible AVI playback passed. Revoking the TV while Music was open returned it to sign-in.

With fresh app data the earlier signed build reached Home in 18.5 seconds on a prepared fixture after matching the fingerprint and approving the request. This excludes initial hub setup. The TV retained access during an interrupted Music refresh, displayed a new playlist after reconnecting and returned to sign-in on revocation. Timeline seeking, playlist navigation, portrait playback with subtitles, Back and AVI conversion passed. Two empty accessibility snapshots retried during the run.

## Linux and Docker

[Package and upgrade runs](https://github.com/eddolo/hostia/actions/runs/52116318557) passed from the published 1.1.0 baselines on Ubuntu 24.04 x86-64 and ARM64, including plain and protected recovery. The x86-64 job also loaded the new Docker archive and upgraded a 1.1.0 volume. Both Linux archives and the separate CI guide matched the locally built standalone HTML byte for byte.

## Earlier development checks

## Session recovery and photo scans · 27 December 2026

The updated TV app survived removal of its emulator port forwarding while refreshing Music. After forwarding returned it loaded a newly created playlist with no additional sign-in. Revoking the device from the hub closed the viewer's open playlist grid and returned to the sign-in screen. The combined test also repeated the video and Music checks below.

In the dedicated headless Chromium build at 1280 and 390 px, Apps search, keyboard dismissal, direct Music entry and reopening Music after reconnect passed. A first Photos run used an older browser bundle with the new test. With the updated app script served over the isolated package the rerun passed. Among 33 eligible photos the next check read only the added file, and Scan now reread all 33. The test excluded .nomedia and dot folders. After dropping the first upload chunk the next run counted the unfinished copy and uploaded another photo. See the Windows package checks above for the release run.

Android camera scan logic passed its synthetic JVM fixture. Android API 35 Java and DEX compilation passed. See the Android 16 emulator results above for the real system picker. Battery restrictions need a physical device test.

## TV app on Android 9 · 27 December 2026

Ran [the TV emulator test](tests/tv_emulator.py) on a disposable, read-only x86-64 Android 9 emulator at 1280 × 720, density 160. The development APK was signed with a temporary test key. The in-memory Rust fixture used port 49231 and emulator forwarding to loopback HTTPS on 47832. It generated two silent tagged MP3 tracks, a portrait H.264 MP4 with an English SRT and an MPEG-4 AVI.

- The final combined run took 13.8 seconds from launching the installed app to Home with a prepared server and scripted approval. The test compared the certificate fingerprint and all six digits before approving a viewer account. This excludes installation and first-time owner setup.
- Music opened a viewer playlist created through the hub API. It displayed artist and album, played, paused, advanced the paused position by five seconds, switched tracks, stopped and returned to the playlist grid. The first seek attempt before the focus fix stayed at three seconds after pointer input. The rerun checked Menu focus explicitly.
- Cinema paused the MP4 with its subtitle visible. Seeking advanced the clock past ten seconds. Back hid controls while the subtitle remained, then returned to details. The second video played from an MP4 cache generated on the hub. The original AVI hash was unchanged.
- The fixture retries empty Android accessibility dumps. Playback checks sample paused screens to avoid waiting for a constantly changing clock to go idle. No user media was used. This does not test actual Fire OS, live Wi-Fi, audio fidelity or sync, frame rate, visual aspect ratio, APK updates or physical remote ergonomics.

To repeat, start a clean disposable emulator with the updated TV APK installed. Put adb and FFmpeg on PATH. Build the test binary with `cargo test --locked --no-run` in a separate checkout. Run `python tests/tv_emulator.py TEST_EXECUTABLE LOCAL_PORT EMULATOR_SERIAL` with the compiled dashboard port and both that port and 47832 free. The fixture fails if its listeners cannot start. Do not run it against a live hub or personal device.

## Fresh Windows profile performance · 27 December 2026

The [benchmark](tests/performance.cjs) used a separate Windows data folder per run, loopback port 49231, 200 generated 320 × 180 WebM videos, a five-second process CPU sample and Chromium headless shell. Both executables were isolated test packages. These results describe the hub on one PC. They do not measure the desktop window, unlocking an encrypted profile, large libraries, Wi-Fi, hardware TV playback or Cast latency.

Startup ends at the hub ready message. Scan ends when the catalog reports all 200 files after a refresh. Search is the median of five searches until the matching button appears. Playback measures Play to a running video with nonzero dimensions and elapsed time. Times include browser automation overhead.

| Build in run order | Startup ms | Scan ms | Idle CPU % | RSS MiB | Search ms | Playback ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1.1.0 | 834.71 | 48.16 | 0 | 19.70 | 11.55 | 47.4 |
| 1.2 development | 589.52 | 65.81 | 0 | 19.38 | 10.13 | 35.6 |
| 1.2 development | 76.84 | 43.95 | 0.3 | 19.41 | 11.11 | 45.9 |
| 1.1.0 | 387.63 | 66.75 | 0 | 19.68 | 9.87 | 47.2 |
| 1.1.0 | 390.20 | 66.23 | 0 | 19.73 | 11.04 | 37.8 |
| 1.2 development | 74.25 | 68.24 | 0 | 19.39 | 14.43 | 52.4 |

Median startup fell from 390.20 to 76.84 ms. Both builds had a slower first run. Median search was 11.04 and 11.11 ms respectively. With three samples per build the small differences in search and playback do not establish a trend. Repeat with the release candidate on each supported platform.

### Before batching database setup

| Build in run order | Startup ms | Scan ms | Idle CPU % | RSS MiB | Search ms | Playback ms |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1.1.0 | 417.22 | 44.31 | 0 | 19.65 | 10.20 | 50.4 |
| 8dddaf4 | 479.59 | 40.03 | 0 | 19.32 | 9.67 | 40.2 |
| 8dddaf4 | 479.58 | 43.03 | 0.3 | 19.38 | 10.22 | 43.9 |
| 1.1.0 | 388.10 | 41.57 | 0 | 19.69 | 10.75 | 47.3 |
| 1.1.0 | 564.96 | 46.77 | 0 | 19.72 | 11.51 | 50.1 |
| 8dddaf4 | 470.69 | 43.82 | 0 | 19.23 | 10.74 | 48.7 |

The initial 1.2 median was 479.58 ms. The hub now commits schema setup and backfills together. The schema_failure_preserves_existing_data test injects an incompatible Sites view, checks that earlier changes rolled back and verifies a retry preserves an existing row. The serial Windows package suite passed 28 hub and three desktop tests. One interactive browser fixture was excluded.
