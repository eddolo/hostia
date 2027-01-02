# Hostia TV 1.0 physical device checklist

Run each check with the release APK, an isolated test hub, synthetic media and
two disposable Viewer accounts with different libraries. Use the supplied remote.
Record the APK hash, hub version, device model, OS build, date, network and any
failures. Remove credentials, addresses, pairing codes and personal data from evidence.

## 0.9.6 preview

TV code 33, SHA-256
`c86c077625474a95be13bd42338b99bbd1660852d80c82ae1b70b59e59dce489`. Hub 2.0.8.

- The Android 9 emulator accepted an in-place upgrade from signed 0.9.5 to signed 0.9.6 and launched Cinema.
- A separate emulator build with a synthetic viewer and simulated receiver showed More and Cast. D-pad Down reached Cast and the playback switches. OK changed both switches in place. Up returned to More.
- Live Cast, audio timing, viewer retention and physical Fire TV remote behavior remain unverified for this build.

## 0.9.5 preview

TV code 32, SHA-256
`505cb5d10be24feb833f42b1550bb7a2d90d455373b53a4370c290b259b789f4`. Hub 2.0.5.

- The Android 9 emulator installed the signed 0.9.5 APK over the published 0.9.4 APK. The remembered viewer loaded a playlist created after the update. The hub still listed exactly one TV session.
- `tests/tv_upgrade.py --wake` disconnected only the disposable emulator’s test route. Deleting one digit in the hub address cancelled the retry and preserved the edit when the route returned. On a second launch without the route, the emulator pressed Home during a pending retry. After the retry deadline passed, the test restored the route and brought the same activity and process forward. Home and the expected video appeared without pressing Connect, changing the viewer or requesting approval.
- The test uses an emulator background transition. Hardware sleep and real Wi-Fi recovery remain open. Dashboard Help, offline and disconnected Help, and site checks passed at five viewport sizes.

## 0.9.4 preview

TV code 31, SHA-256
`59f2972a29447e7b8f27512ae5e2a20751865e9d7a4f13e474c8d6e598ed818a`. Hub 2.0.5.

All the runs below used synthetic media and disposable accounts on an Android 9 emulator. Physical results are recorded separately in the matrix at the end.

- On the first signed 0.9.4 build, `tests/tv_upgrade.py --short` upgraded from 0.9.3, retained the trusted viewer through cold start and played a three-minute synthetic movie without seeking. It recorded 12 advancing checkpoints. The last was at 170.1 seconds and the final timed subtitle appeared at 170 seconds. At 181 seconds the TV had returned to Details with Play, a three-minute duration and no remaining saved position.
- The first 0.9.4 build exposed lost input focus when opening Search from the album grid with Menu. The revised build lets the remote release Menu before opening the field and explicitly requests focus.
- With `HOSTIA_TV_LARGE_MUSIC=1`, the revised build loaded 4,096 synthetic tracks in 512 albums. Menu gave the search field focus without a tap. The test opened an untagged album, found a long title, selected the right artist out of two identically titled albums, checked the saved Like against the hub, then verified Refresh picked up another session’s change and Back restored the same selection.
- With `HOSTIA_TV_MUSIC_TRANSPORT=1`, pausing a delayed open left the track at 0:00 with only one stream request. Repeated explicit Play and Pause held their intended states. Play, Pause, Play/Pause, Next and Previous worked with Folders open, and the test verified the current song, elapsed time and stream counts after each action.
- With `HOSTIA_TV_DRIVE=1`, a deep directory triggered the partial scan notice while the same titles remained visible. Temporarily renaming the disposable media root hid its unavailable tracks. Reconnecting it and choosing Refresh restored the album and left focus on Refresh.
- Java checks covered 4,096 songs in 512 albums, permission withdrawal, status changes with identical items, subtitle association and timing, read-ahead, seeking, Cast timing and input, and temporary links. The Cast reference clip passed all 15 marker checks. This checks the source file only.
- Dashboard Help, disconnected Help, the offline guide and website passed 30 checks across five viewport sizes.

## 0.9.3 preview

Signed TV code 30, SHA-256
`5491cebf608a830e3799978176a5d51dfacf55b2d1af86d8471857ea362d4d18`. Hub 2.0.5.

- On the Android 9 emulator, a filter with one artist kept focus on that result. Up highlighted the active category, Left and Right moved between tabs and OK kept focus on the newly opened tab. Search stayed accessible with no results. Close, reopening the filtered folder and Back from its songs retained the filter.
- Reproduce with `HOSTIA_TV_SHELF=1` and `HOSTIA_TV_SHELF_SHOTS` set to a new folder outside the checkout when running `tests/tv_emulator.py`. On a 16:9 emulator run `python tests/tv_music_focus.py FOLDER` with Pillow. All seven captures passed. A previous test build reported correct focus to Android while the card had no visible border. The screenshot test rejected that build.
- Run the same emulator test with only `HOSTIA_TV_DEEP_SHELF=1` enabled for the 26-folder case. Holding Up stopped at the tabs. Two ten-item jumps and Down reached the final folder. Back restored it, and switching away and back opened the same track on OK.
- The signed app played a 90-minute synthetic movie from start to finish in 5,402.4 seconds on API 28. The test saw 345 distinct checkpoints, the last at 5,262.8 seconds, the final subtitle cue at 5,390 seconds and an empty Continue watching at the end. The remembered viewer remained signed in.
- More → Updates also installed the public APK over 0.9.2 on a fresh emulator after cancelling the permission prompt and the installer once each. The installed bytes matched the published hash. The changed motion preview setting and remembered viewer survived.
- The signed 0.9.2 → 0.9.3 upgrade retained the same remembered viewer across a cold start. A new private playlist loaded without signing in again. The 2,049-video stress test passed navigation, second-profile isolation and return to the original library.
- The same signed app passed the two-viewer party run, including lobby film selection, an incoming message while typing, reactions, companion QR display, playback and return to chat, code-only join from a different movie, cancellation during preparation and removing a saved position from Details.
- With `HOSTIA_TV_RECOVERY=1` the emulator passed sleep and wake, interrupted forwarding and reconnection, profile and tab focus, playlist refresh, likes, transport, captioned portrait MP4, direct and timeline seeking, removal from Home, compatible AVI and revocation while browsing Music.
- `tests/tv_upgrade.py --finish` seeded the same viewer's position at 87 minutes on 0.9.2, upgraded in place to 0.9.3 and resumed the 90-minute synthetic film. Three checkpoints advanced to 5,269.9 seconds. History cleared in the final two minutes. The last cue was 5,390 seconds and the title returned to Details with Play after 182.4 seconds. The final history was empty and the original viewer session was still remembered. This covers the ending separately from a full unattended `--soak` run.
- Standalone and in-app Help, disconnected and signed-in dashboard checks and the public site templates passed 30 checks across five viewport sizes.
- The emulator used an isolated loopback fixture with separate host ports during the long playback test. The app used the same device-facing port. These are emulator results. On hardware, check remote selection after text entry, empty results, holding Up and returning to a folder below the first screen.

## 0.9.2 preview

Signed TV code 29, SHA-256
`b905d0b13edf7f88bbc26ee84563d0132d60ae9c74a3fd986eb085fa2a4e32dc`.

- The Android 9 emulator and a second synthetic viewer opened the lobby, switched films without starting a conversion, joined a paused room, exchanged messages and a reaction, displayed the companion QR, started playback and reopened controls with Down. Live chat retained the text field during an incoming message and Back returned to Chat. Entering a code from a different movie selected the invited title on hub 2.0.5.
- The emulator cancelled and confirmed removal beside Resume in Details. It also selected Stop conversion via Right and OK during party preparation and returned to the lobby without a finished copy or partial file. Run `tests/tv_emulator.py` with `HOSTIA_TV_PARTY=1` on a blank test emulator with this signed APK and the isolated TV fixture.
- The Windows compatibility test exercised both native FFmpeg and the Chocolatey launcher. The initiating viewer and local owner could stop a conversion, another session could not. Original and unrelated cached files survived cancellation and re-encoding. Stopping a disposable test hub also stopped its encoder.
- The new web cancellation test passed at 320 and 1,280 pixels. Guide, Help and Pages passed 30 checks across five viewport sizes.
- In-place signed 0.9.1 → 0.9.2 passed. One remembered viewer session survived a cold start. Refresh saw a new private playlist, and the upgraded app passed the 2,049-video folder grid and two-viewer isolation test.
- The signed app passed profile switching, focus after sleep and reconnect, Music likes, queue, playlist and transport, subtitle display, timeline commit and cancellation, Home removal and compatible AVI playback. Removing access returned the Music viewer to sign-in.
- The interruption proxy cut a synthetic video response at 131,418 bytes and held traffic for 1.5 seconds. The decoder played beyond the 16 MiB maximum cache, receiving 13 fresh ranges. It reached 90 seconds and resumed to 95 seconds. The demand retry counter stayed at zero, so the test verifies sustained decoding and transfer rather than claiming a specific network retry mechanism.
- Synthetic Cast redrew two scenes, handled playback commands, switched to pointer input when playback permission was withdrawn and processed clicks, scrolling and Back. This does not measure physical audio sync.
- A separate headless mobile browser test used a synthetic TV ticket over loopback HTTPS. The companion claimed once, sent chat, obeyed control permissions and lost access after unlinking. Reusing the ticket was denied.
- All eight release jobs passed on commit 22f4129, including Windows upgrades, Linux, ARM64, Docker, both Mac architectures and the TV unit tests.
- During an uninterrupted 90-minute run on 0.9.2 the test observed 347 distinct saved positions through 5,274.4 seconds. Continue watching cleared in the final two minutes. The final 5,390-second subtitle cue appeared at 5,397.9 seconds of elapsed time. The TV returned to the 1:30:00 title with Play and Watchlist. The test then mistook the normal Playback settings button for an error and exited before checking the final session. This was a partial run. The detector now excludes only that exact label from its playback error check.
- The physical checklist below remains open. The TV test confirmed QR display. The browser test supplied the pass directly. Test scanning on a separate phone, chat and calls, including room expiry, using disposable accounts.

## 0.9.1 preview

Signed APK version code 28, SHA-256
`20b376f835f691824f5629b4c9cd63185352380af02e9e1e0cf767d07ed1db60`.

- On the Android 9 emulator, moving across Home, Movies, Series, Folders and Music and pressing OK kept focus on the chosen tab. Down entered the Movies grid, Up returned to Movies and Down from Home reached Play.
- The signed 0.9.0 → 0.9.1 upgrade retained one remembered session and loaded a newly created playlist after cold start. The 2,049-video fixture passed Search and More focus checks and retained the folder position on Back.
- Playback passed with the portrait MP4, captions, direct arrow skips, timeline commit and cancel, Back and compatible AVI. The emulator cancelled removal using Back, reopened the confirmation, approved with OK and verified the saved time stayed cleared after a refresh while the original title remained in All videos.
- Profile switching, return to the same cover, sleep and wake, disconnected forwarding and reconnection, Music navigation, likes, playlists, queue and transport controls and session revocation passed on the same synthetic fixture.
- The standalone guide, dashboard Help and site passed 30 checks at five viewport sizes. The [Cast test clip](https://eddolo.github.io/hostia/tv/#cast-sync) passed `python tests/tv_sync.py --verify` for all 15 click positions. This measures the file and cannot establish playback sync on a TV.
- Physical 0.9.1 results are pending. To repeat the focus check, press OK on Movies, then Right. The highlight should move to Series. On Home, highlight an unfinished cover, press Menu (☰) and Back to cancel. Repeat with Remove, refresh and check the title remains in All videos without a saved time.

## Emulator and automated results for the 0.9.0 preview

The Android 9 x86_64 emulator was run headless with a disposable snapshot, a loopback test hub and synthetic media. The APK has version code 27 and SHA-256
`487c8dc762ac7e9d8f6a489b24b451e6738af680beeb5750d32375d9f996a143`.

- The signed 0.2.2 → 0.9.0 in-place upgrade retained the original viewer and one TV session after a cold launch. A playlist added on the hub appeared after refresh.
- 2,049 videos, 128 subfolders, folder traversal, opening and returning to a folder, switching to a second viewer without library access and restoring the original viewer passed.
- Returning from Details, sleep and wake, a cold launch while the test hub was unreachable and reconnecting without approval passed. Removing the emulator forwarding rule simulates an unreachable hub. It does not exercise a Wi-Fi radio.
- JVM checks covered 4,096 tracks in 512 album groups, playlist order, focus anchors, caption timing and matching, resume boundaries, page reads, seeking, temporary links, bounded Cast input and timing. A separate headless browser test covered navigation and playback controls.
- The signed app passed Music focus, playback, seeking, likes, Play next, playlist insertion, queue, volume and revocation checks. Portrait MP4 playback, subtitle display, timeline cancellation and commit, resume removal, and compatible AVI playback with the original unchanged passed. The Help activity opened the bundled 0.9.0 instructions with no hub connected.
- Installing the published 0.2.2 APK on the emulator separately detected the public update. After installation through the Android package installer, the app reported version 0.9.0, code 27, and opened again. Install permission was turned off afterwards.
- The public APK, release asset and updater download matched the digest above. The public offline HTML also matched the file in the APK. The guide and website passed 30 checks at five viewport sizes.
- The on-device picture, sustained playback, audible sync and physical remote still require hardware checks.

To repeat, use the test executable built for loopback port 49231 in an isolated checkout. On Windows run `python tests/tv_upgrade.py --help` for the signed upgrade check and include `--stress` for two viewers and the large library. Use a blank, read-only, headless emulator. In a separate clean emulator run with the new APK installed, set `HOSTIA_TV_RECOVERY=1` and run `python tests/tv_emulator.py TEST_EXE 49231 emulator-PORT`. The latter uses a test forwarding rule and puts the emulator to sleep briefly.

## Hardware

A Fire TV Stick user confirmed on 27 December 2026 that updating to 0.9.0 reopened the app with the existing viewer signed in. Like and Queue also worked on that Stick. The user reported that selecting a top tab moved focus into the page and the removal action was hard to find. These are user reports. The previous version, exact OS build, cancelled installation flow and preference retention were not independently verified.

Record each device separately. Android TV
hardware and an Android emulator do not establish Fire OS compatibility. Keep JVM
and emulator results in a separate log. Vega OS is outside this Android APK test.

| Check and expected result | Fire TV Stick HD, Fire OS 7 | Newer Fire OS stick | Physical Android TV |
| --- | --- | --- | --- |
| Clean install from the download link. Deny install permission, retry with permission granted only to the installer, then turn it off. Verify launcher icon and offline Help. | Unrun | Unrun | Unrun |
| Upgrade the signed 0.2.2 installation in place. Exercise Check for updates, cancel once, then install. Verify the version, saved profile, valid sign-in and preferences. | Partial · in-place update and retained viewer confirmed | Unrun | Unrun |
| Discover the test hub, verify its fingerprint, deny a TV request and then approve a fresh request. Test manual pairing. Viewer access must stay within granted media. | Unrun | Unrun | Unrun |
| Play music, return to Cinema and switch profiles. Check that the previous library, queue, offers and covers disappear. Forget one profile, then revoke the other on the hub. Verify sign-in is required. | Unrun | Unrun | Unrun |
| Scroll through a 4,096-song library with hundreds of albums, long names, missing tags and duplicate titles. Check search, Back, refreshed rows and focus on Like and Add to playlist. | Partial · Like confirmed on 0.9.0 | Unrun | Unrun |
| Play music, insert Play next, open Queue and choose a track. Check the physical media buttons, timeline seek and cancel, repeat, volume, Stop and switching to video. Listen for overlapping audio. | Partial · Queue confirmed on 0.9.0 | Unrun | Unrun |
| Play a cleared feature-length video for at least 90 minutes. Check audio sync, subtitles and timeline at start, middle and end. Test held seek, Back, resume and completion. Record stalls, heat or crashes. | Unrun | Unrun | Unrun |
| Start an incompatible video with compatible playback enabled. Check progress, cancellation, retry, picture proportions and return to a visible selector. | Unrun | Unrun | Unrun |
| Disconnect Wi-Fi during playback and Refresh. Restore it, retry and verify a valid session survives. Pause and resume sharing separately. Check that expired access stays blocked. | Unrun | Unrun | Unrun |
| Sleep and wake during music, a movie and a network interruption. Verify a single player, responsive controls, correct position and no unexpected audio after waking. | Unrun | Unrun | Unrun |
| Cast the [click and marker check](https://eddolo.github.io/hostia/tv/#cast-sync) with tab audio. Switch tabs, check sync and remote input with permission off and on. Stop from both ends. Verify access ends and the separate TV browser stays isolated. | Unrun | Unrun | Unrun |

Record each outcome with the observed result and a redacted evidence reference.
Flag unsupported remote keys or blocked installer flows explicitly. Leave any
untested path marked unrun.
