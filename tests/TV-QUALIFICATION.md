# Hostia TV 1.0 physical device checklist

Run each check with the release APK, an isolated test hub, synthetic media and
two disposable Viewer accounts with different libraries. Use the supplied remote.
Record the APK hash, hub version, device model, OS build, date, network and any
failures. Remove credentials, addresses, pairing codes and personal data from evidence.

## Emulator and automated results for the 0.9.0 preview

The Android 9 x86_64 emulator was run headless with a disposable snapshot, a loopback test hub and synthetic media. The APK has version code 27 and SHA-256
`487c8dc762ac7e9d8f6a489b24b451e6738af680beeb5750d32375d9f996a143`.

- The signed 0.2.2 → 0.9.0 in-place upgrade retained the original viewer and one TV session after a cold launch. A playlist added on the hub appeared after refresh.
- 2,049 videos, 128 subfolders, folder traversal, opening and returning to a folder, switching to a second viewer without library access and restoring the original viewer passed.
- Returning from Details, sleep and wake, a cold launch while the test hub was unreachable and reconnecting without approval passed. Removing the emulator forwarding rule simulates an unreachable hub. It does not exercise a Wi-Fi radio.
- JVM checks covered 4,096 tracks in 512 album groups, playlist order, focus anchors, caption timing and matching, resume boundaries, page reads, seeking, temporary links, bounded Cast input and timing. A separate headless browser test covered navigation and playback controls.
- The on-device picture, sustained playback, audible sync, firmware installer and physical remote still require hardware checks.

To repeat, use the test executable built for loopback port 49231 in an isolated checkout. On Windows run `python tests/tv_upgrade.py --help` for the signed upgrade check and include `--stress` for two viewers and the large library. Use a blank, read-only, headless emulator. In a separate clean emulator run with the new APK installed, set `HOSTIA_TV_RECOVERY=1` and run `python tests/tv_emulator.py TEST_EXE 49231 emulator-PORT`. The latter uses a test forwarding rule and puts the emulator to sleep briefly.

## Hardware

All physical checks below are **unrun**. Record each device separately. Android TV
hardware and an Android emulator do not establish Fire OS compatibility. Keep JVM
and emulator results in a separate log. Vega OS is outside this Android APK test.

| Check and expected result | Fire TV Stick HD, Fire OS 7 | Newer Fire OS stick | Physical Android TV |
| --- | --- | --- | --- |
| Clean install from the download link. Deny install permission, retry with permission granted only to the installer, then turn it off. Verify launcher icon and offline Help. | Unrun | Unrun | Unrun |
| Upgrade the signed 0.2.2 installation in place. Exercise Check for updates, cancel once, then install. Verify the version, saved profile, valid sign-in and preferences. | Unrun | Unrun | Unrun |
| Discover the test hub, verify its fingerprint, deny a TV request and then approve a fresh request. Test manual pairing. Viewer access must stay within granted media. | Unrun | Unrun | Unrun |
| Switch profiles during playback. Check that the previous library, queue, offers and covers disappear. Forget one profile, then revoke the other on the hub. Verify sign-in is required. | Unrun | Unrun | Unrun |
| Scroll through a 4,096-song library with hundreds of albums, long names, missing tags and duplicate titles. Check search, Back, refreshed rows and focus on Like and Add to playlist. | Unrun | Unrun | Unrun |
| Play music, insert Play next, open Queue and choose a track. Check the physical media buttons, timeline seek and cancel, repeat, volume, Stop and switching to video. Listen for overlapping audio. | Unrun | Unrun | Unrun |
| Play a cleared feature-length video for at least 90 minutes. Check audio sync, subtitles and timeline at start, middle and end. Test held seek, Back, resume and completion. Record stalls, heat or crashes. | Unrun | Unrun | Unrun |
| Start an incompatible video with compatible playback enabled. Check progress, cancellation, retry, picture proportions and return to a visible selector. | Unrun | Unrun | Unrun |
| Disconnect Wi-Fi during playback and Refresh. Restore it, retry and verify a valid session survives. Pause and resume sharing separately. Check that expired access stays blocked. | Unrun | Unrun | Unrun |
| Sleep and wake during music, a movie and a network interruption. Verify a single player, responsive controls, correct position and no unexpected audio after waking. | Unrun | Unrun | Unrun |
| Cast a test tab with audio. Switch tabs, check sync and remote input with permission off and on. Stop from both ends. Verify access ends and the separate TV browser stays isolated. | Unrun | Unrun | Unrun |

Record each outcome with the observed result and a redacted evidence reference.
Flag unsupported remote keys or blocked installer flows explicitly. Leave any
untested path marked unrun.
