# Hostia 1.0 release checklist

The starting point is hub 0.54.0 and TV 0.1.20. A personal hub should survive an upgrade, stay accessible to the right devices and be recoverable by its owner. A checked box requires evidence. Record the commit, environment, result and any limitations for each candidate.

## Baseline

- [x] [Windows and Linux checks](https://github.com/eddolo/hostia/actions/runs/51995361067) passed on 1a6d06a. The main workflow runs Drive and media tests on both hosts and backup tests on Linux.
- [x] [Mac preview builds](https://github.com/eddolo/hostia/actions/runs/51991439550) passed on Intel and Apple silicon. The preview database is unencrypted. Interactive first launch still needs testing.
- [x] Ran ReadAheadTest and SeekRampTest on JDK 17 with assertions enabled. These cover TV buffering and seeking logic only.

## 0.55.0 development checks

- [x] On Windows, rehearsed both upgrade paths from 0.54.0 to 4778d55 with disposable profiles and builds configured for loopback port 49231. The linked folder, viewer permissions, watchlist, progress and SHA-256 hashes survived. A separate restored profile did not reopen the linked folder. The [packaged Windows upgrade and recovery checks](https://github.com/eddolo/hostia/actions/runs/52000028086) also passed from the public ZIP to 4d36c41.
- [x] On the same build, verified encrypted local and second copies. A one-byte change in the second copy was detected. Neither file was overwritten and a retry succeeded after the damaged copy was moved aside. Verified recovery of Drive data, chat, Cinema progress and autoplay.
- [x] Checked the dashboard on Windows at 375 and 1060 pixels. A truncated backup was rejected. Tested Help before login, after login and offline, including standalone search with scripts enabled and manual expansion with scripts disabled.
- [x] On an isolated Windows build, tested saved local sign-in in Edge with two profiles. Verified automatic return after process restart, one dropped request, bounded retries, explicit sign-out, timed sign-out and revocation across profiles. The Rust test for remembered viewers passed with a simulated restart. The physical TV check remains open.
- [x] With the published TV 0.1.20 APK on an Android emulator and an isolated Windows hub, approved a matching six-digit request, remembered the device across TV and hub restarts, then revoked access and confirmed that the next launch required sign-in.
- [x] Verified the [Mac parent-directory fix](https://github.com/eddolo/hostia/actions/runs/51999916706) on both architectures. Repeat the full checklist below for the 1.0 candidate.

## 1. Protect existing hubs

- [ ] Upgrade disposable 0.54.0 hubs with encryption on and off. Check accounts, permissions, media links, watch progress and file hashes before and after restart.
- [ ] Restore to a clean profile. Check damaged backups, wrong passphrases, insufficient space and interruption. Keep the working data intact on failure and document recovery.
- [ ] Verify account separation, linked-folder boundaries, lost-device revocation and expiry. Test TV, browser and local owner independently, including a hub restart.

## 2. Make the everyday workflows dependable

- [ ] Complete first setup, connect a phone, approve or deny a TV, change sharing and session timers, update and recover using the interface. Check narrow and desktop layouts and offline Help.
- [ ] Exercise Drive, Photos, Chat, Sites and Files with owner and guest accounts. Confirm what is private, shared or published and what changes when access is removed.
- [ ] On browser and TV check folders, covers, subtitles, direct and converted video, seeking, resume, autoplay, music queue and focus after Back. Record physical Fire TV playback separately from emulator results.
- [ ] Test Cast with tab switching, remote controls and audio sync. Check watch party join, reconnect and end.

## 3. Qualify and publish the candidate

- [ ] Record fresh install, upgrade, restart and uninstall results for Windows, Linux x64 and ARM64, Docker, Android host, Mac and TV. Label preview capabilities and hardware gaps in the download page and guide.
- [ ] Resolve reproducible data loss, unintended access, failed recovery, broken upgrades and critical workflow regressions before tagging. Re-run affected checks against the packaged candidate.
- [ ] Verify in-app and offline Help, website, release notes, licenses and migration instructions. Preserve package identities and check the TV updater against signed artifacts.
- [ ] Publish 1.0 packages and checksums. Download each public asset, compare hashes, check installation links and verify update discovery.
