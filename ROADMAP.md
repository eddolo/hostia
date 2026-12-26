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
- [x] [Linux packages and Docker](https://github.com/eddolo/hostia/actions/runs/52002079103) at dfc0c60 passed on native x86_64 and ARM64 runners. Both upgraded the public 0.54.0 hub with and without existing encryption and restored a backup. On x86_64 the published Docker image and the saved candidate image retained the owner and shared file across container replacement and restart on a disposable volume.
- [x] [Mac preview](https://github.com/eddolo/hostia/actions/runs/52002750263) at 0399ae4 passed on Apple silicon and Intel. Checked bundle signatures, offline guide equality, fresh setup and two starts after upgrading a public preview profile. These checks run the extracted hub binary. Interactive menu bar, Gatekeeper and physical hardware checks remain open.
- [x] The [app regression suite](https://github.com/eddolo/hostia/actions/runs/52001890681) at 9588534 checked Drive sharing and revocation, private photo backup permissions, room and direct chat, unpublished drafts, hiding a live site, Files permissions, party leave and rejoin, and disabled sessions on disposable Windows and Linux hubs. It checks server responses. Browser and device interactions still need coverage.
- [x] Android host at 0399ae4 on a disposable API 36 x86_64 emulator. Installed the public 0.54.0 APK, created the owner via Open dashboard in Chrome, saved a chat message and made an encrypted backup. Upgraded in place with the same preview signing certificate. The wrong phrase failed. The correct phrase restored access to the same account, chat and backup listing after upgrade and after a forced app restart. Stopped and uninstalled the test app. Verified all three native binaries and the embedded guide against the build inputs. Candidate APK SHA-256 `9a958a6bbe867caa89ac7a1987dff65d785026296201687b488510c350c7cea0`. Physical ARM devices remain open.
- [x] Exported the encrypted test database through the 0.54.0 Android document picker, checked it offline on Windows and restored a copy to an empty Android 0.55.0 profile on API 36 x86_64. A wrong phrase failed before a successful retry. The original owner and chat survived, the SHA-256 of both export files stayed unchanged and Restore disappeared on the stopped existing hub. The signed universal APK reopened that same profile after the x86_64 test installation. SHA-256 `16246ae077cfbcaadfad5d4a22ec6c769d62a527b79f8389c948c06f3e54b6ff`. Test older Android kernels and low-storage interruption separately.
- [x] On Windows at 7731eab, ran [Cinema in Edge](tests/cinema_browser.cjs) with a disposable loopback package at 1280 and 390 pixels. Tested portrait MP4, SRT and WebVTT cues, saved stills, seek and resume, autoplay, AVI conversion with the original unchanged, and Music queue and timeline controls. Two browser profiles joined a party, paused, synchronized a seek within one second, exchanged a message, left, rejoined and ended the party. Narrow Edge does not establish physical phone compatibility.
- [x] With the published TV 0.1.20 APK on API 28 x86_64 and the Windows test hub at 7731eab (isolated ports and test media enabled), checked approval, portrait framing, SRT, seeking, two-stage Back, resume, the same-folder countdown into a converted AVI, WebVTT and visible Home focus after playback. Three Right presses on the Music timeline moved from 0:39 to 0:54. Selected the second song from the queue and paused it. The test tracks were silent.
- [x] On that emulator, cast a green Edge tab with a moving clock and switched to a purple tab without pairing again. Verified both images at the receiver and the return to Home on Stop. The clock updated ten times per second. This test covers neither maximum frame rate nor audio sync, remote input or physical Fire TV hardware.
- [x] Rehearsed recovery at 4ad1fce on [Linux x64, Linux ARM64 and Docker x64](https://github.com/eddolo/hostia/actions/runs/52009043637). The Linux packages rejected a wrong phrase and restored the encrypted snapshot on retry without changing its hash. A 32 KiB Docker destination returned OS error 28. Neither a partial file nor a live database remained. A separate 16 MiB destination succeeded and the source hash matched.
- [x] [Both Mac architectures](https://github.com/eddolo/hostia/actions/runs/52009046001) at 4ad1fce passed plain database recovery, cancellation, interruption, retry and overwrite refusal with the command-line hub. This does not test interactive menu bar startup or support for unlocking encrypted data.
- [x] On Windows, ran the 4ad1fce package with disposable profiles on port 49231. Verified interrupted restore blocks fresh setup, the two 0.54.0 upgrade paths, backup preservation on wrong passphrase and retry, and offline and disconnected Help. Exercised the PowerShell launcher with simulated picker replies and a filename containing spaces, an apostrophe and an ampersand. Native picker interaction remains open.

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
