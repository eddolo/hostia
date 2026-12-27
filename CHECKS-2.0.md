# Hostia 2.0 release checks

## Signed TV update and Android packages · 27 December 2026

The Windows build host assembled and verified TV 0.2.0 (code 24) and Android hub 2.0.0 (code 200). Both APKs match the previous release certificate and contain the reviewed standalone guide. The TV APK fits the 8 MiB updater limit. The Android hub includes optimized, stripped binaries for ARM64, ARMv7 and x86-64.

On a headless, read-only Android 9 x86-64 emulator at 1280 × 720, paired a synthetic viewer on the published TV 0.1.22 APK from 54e9860. After an in-place update to 0.2.0 followed by a cold start, exactly one remembered viewer session remained. A private playlist created after the update appeared without a second sign-in.

With fresh app data the signed build reached Home in 18.5 seconds on a prepared fixture after matching the fingerprint and approving the request. This excludes initial hub setup. The TV retained access during an interrupted Music refresh, displayed a new playlist after reconnecting and returned to sign-in on revocation. Timeline seeking, playlist navigation, portrait playback with subtitles, Back and AVI conversion passed. Two empty accessibility snapshots retried during the run.

## Linux and Docker

[Package and upgrade runs](https://github.com/eddolo/hostia/actions/runs/52111828010) passed from the published 1.1.0 baselines on Ubuntu 24.04 x86-64 and ARM64, including plain and protected recovery. The x86-64 job also loaded the new Docker archive and upgraded a 1.1.0 volume. Both Linux archives and the separate CI guide matched the locally built standalone HTML byte for byte.

## Earlier development checks

## Session recovery and photo scans · 27 December 2026

The updated TV app survived removal of its emulator port forwarding while refreshing Music. After forwarding returned it loaded a newly created playlist with no additional sign-in. Revoking the device from the hub closed the viewer's open playlist grid and returned to the sign-in screen. The combined test also repeated the video and Music checks below.

In the dedicated headless Chromium build at 1280 and 390 px, Apps search, keyboard dismissal, direct Music entry and reopening Music after reconnect passed. A first Photos run used an older browser bundle with the new test. With the updated app script served over the isolated package the rerun passed. Among 33 eligible photos the next check read only the added file, and Scan now reread all 33. The test excluded .nomedia and dot folders. After dropping the first upload chunk the next run counted the unfinished copy and uploaded another photo. The separate packaged candidate still needs to repeat these tests.

Android camera scan logic passed its synthetic JVM fixture. Android API 35 Java and DEX compilation passed. Actual Android folder permissions and battery restrictions need a device test.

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
