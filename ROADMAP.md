# Hostia 1.0 release checklist

The starting point is hub 0.54.0 and TV 0.1.20. A personal hub should survive an upgrade, stay accessible to the right devices and be recoverable by its owner. A checked box requires evidence. Record the commit, environment, result and any limitations for each candidate.

## Baseline

- [x] [Windows and Linux checks](https://github.com/eddolo/hostia/actions/runs/51995361067) passed on 1a6d06a. The main workflow runs Drive and media tests on both hosts and backup tests on Linux.
- [x] [Mac preview builds](https://github.com/eddolo/hostia/actions/runs/51991439550) passed on Intel and Apple silicon. The preview database is unencrypted. Interactive first launch still needs testing.
- [x] Ran ReadAheadTest and SeekRampTest on JDK 17 with assertions enabled. These cover TV buffering and seeking logic only.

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
